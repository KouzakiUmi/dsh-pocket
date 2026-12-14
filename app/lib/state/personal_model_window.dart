import 'dart:convert';
import 'dart:math';

import 'package:dsh_client/dsh_client.dart';

typedef WindowChoice = ({String id, int tokens});
int? _tokens(Object? n) => n is int && n > 0 && n <= 0x7fffffff ? n : null;

class PersonalWindow {
  const PersonalWindow({
    this.tokens,
    this.image,
    this.choices = const [],
    this.current,
    this.revision,
    this.scope,
    this.inherited = false,
  });
  final int? tokens;
  final bool? image;
  final bool inherited;
  final List<WindowChoice> choices;
  final String? current, revision, scope;
  static const empty = PersonalWindow();

  // The host may advertise both a fixed tier and 'default' for the same
  // count. Keep the restore command regardless of the order on the wire.
  List<WindowChoice> get capacities {
    final bySize = <int, WindowChoice>{};
    for (final c in choices) {
      if (c.id == 'default' || !bySize.containsKey(c.tokens)) bySize[c.tokens] = c;
    }
    return bySize.values.toList()..sort((a, b) => a.tokens.compareTo(b.tokens));
  }

  // A split pair or an unknown/current custom count is not a selection.
  // Equal numeric overrides retain their raw id so tapping the checked number still clears them.
  bool selected(WindowChoice c) =>
      tokens == c.tokens && (current == '${c.tokens}' || choices.any((v) => v.tokens == c.tokens && v.id == current));

  factory PersonalWindow.parse(Object? raw, String provider, String model) {
    if (raw is! Map || raw['provider'] != provider || raw['model'] != model) return empty;
    final list = raw['choices'];
    final choices = <WindowChoice>[];
    if (list is List && list.length <= 18) {
      for (final e in list) {
        if (e is! Map || e['id'] is! String || _tokens(e['tokens']) == null) {
          choices.clear();
          break;
        }
        final id = e['id'] as String;
        if (id.isEmpty || id.length > 40 || choices.any((c) => c.id == id)) {
          choices.clear();
          break;
        }
        choices.add((id: id, tokens: e['tokens'] as int));
      }
    }
    return PersonalWindow(
      tokens: _tokens(raw['tokens']),
      image: raw['image'] is bool ? raw['image'] as bool : null,
      choices: choices,
      current: raw['current'] is String ? raw['current'] as String : null,
      revision: raw['revision'] is String ? raw['revision'] as String : null,
      scope: raw['scope'] is String ? raw['scope'] as String : null,
    );
  }
}

/// These are the user's individual Unified Router channels, not a protocol for other plugins.
const _routerKinds = <String, String>{
  'raccoon': 'pack',
  'raccoon-pro': 'pack',
  'qodercn': 'pack',
  'trae': 'pack',
  'sensenova-token-plan': 'plan',
  'workbuddy': 'workbuddy',
  'agnes': 'apikey',
  'unisound': 'apikey',
  'qianfan': 'apikey',
  'bailian': 'apikey',
  'stepfun': 'apikey',
  'stepfun-api': 'apikey',
  'qianfan-api': 'apikey',
  'bailian-api': 'apikey',
  'codearts': 'managed',
  'loomy': 'managed',
  'qwenwork': 'managed',
  'minimax-code': 'managed',
};
const _routerMethods = <String, (String, String)>{
  'pack': ('model.list', 'model.setParams'),
  'plan': ('plan.snapshot', 'plan.setModelParams'),
  'workbuddy': ('workbuddy.models', 'workbuddy.setModelParams'),
  'managed': ('managed.models', 'managed.setModelParams'),
  'apikey': ('apikey.snapshot', 'apikey.setModelParams'),
};

/// Same authenticated origin as the selected Host. No generic URLs, plugin-supplied operation names or redirects.
Future<Map> _router(DshClient client, String method, Map<String, Object?> payload) async {
  if (client.carrier is! DshHttpCarrier) throw StateError('unsupported carrier');
  final id = 'go-window-${Random.secure().nextInt(0x7fffffff)}-${DateTime.now().microsecondsSinceEpoch}';
  final res = await client.connection.postBytes(
    '/api/unified-router',
    utf8.encode(
      jsonEncode({
        'type': 'client-request',
        'rpcId': id,
        'method': 'unified-router',
        'payload': {'method': method, 'payload': payload},
      }),
    ),
    contentType: 'application/json',
    timeout: const Duration(seconds: 8),
    maxResponseBytes: 2 * 1024 * 1024,
    followRedirects: false,
  );
  if (res.statusCode != 200) throw StateError('router unavailable');
  final obj = jsonDecode(res.text);
  if (obj is! Map ||
      obj['type'] != 'server-response' ||
      obj['rpcId'] != id ||
      obj['result'] is! Map ||
      obj['result']['ok'] != true ||
      obj['result']['value'] is! Map) {
    throw StateError('router did not confirm');
  }
  return obj['result']['value'] as Map;
}

Future<PersonalWindow> _readRouter(DshClient client, String provider, String model, PersonalWindow fallback) async {
  final kind = _routerKinds[provider]!, method = _routerMethods[kind]!.$1;
  final data = await _router(client, method, {'provider': provider, 'snapshot': true});
  final items = data['models'];
  if (items is! List) return fallback;
  final row = items.whereType<Map>().where((r) => r['id'] == model).firstOrNull;
  if (row == null || row['enabled'] == false || row['disabled'] == true || row['dead'] == true) return fallback;
  final pack = kind == 'pack' ? await _router(client, 'model.params', {'provider': provider}) : null;
  final params = kind == 'pack' ? (pack?['params'] is Map ? pack!['params'][model] : null) : row['params'];
  final override = params is Map ? _tokens(params['contextWindow']) : null;
  final cap =
      _tokens(kind == 'pack' ? row['contextWindow'] : row['defaultContextWindow']) ?? _tokens(row['contextWindow']);
  // TRAE's adapter resolves the per-model override, global switch and legacy
  // contextWindow. The old numeric override can survive an explicit Max switch.
  final maxMode = row['maxModeCapable'] == true;
  final window = maxMode ? cap : override ?? cap;
  if (window == null || (fallback.tokens != null && fallback.tokens != window)) return fallback;
  final info = PersonalWindow(tokens: window, image: fallback.image);
  // Shared UR backends strip 'field', making a partial write a replacement.
  if (cap == null || (kind == 'pack' && pack?['contextQuickWrite'] != true)) return info;
  if (maxMode) {
    final regular = _tokens(row['regularContextWindow']);
    final extended = _tokens(row['maxModeContextWindow']);
    final saved = params is Map ? params['maxMode'] : null;
    if (provider != 'trae' ||
        row['stale'] == true ||
        regular == null ||
        extended == null ||
        extended <= regular ||
        (cap != regular && cap != extended) ||
        (saved != null && saved != (cap == extended))) {
      return info;
    }
    return PersonalWindow(
      tokens: cap,
      image: fallback.image,
      choices: [(id: 'regular', tokens: regular), (id: 'max', tokens: extended)],
      current: cap == extended ? 'max' : 'regular',
      revision: jsonEncode(['max-mode', provider, model, regular, extended, cap, saved]),
      scope: 'max-mode',
      inherited: saved == null,
    );
  }
  final raw = row['contextOptions'];
  final exact = raw is List;
  if (exact && (raw.isEmpty || raw.length > 16 || raw.any((n) => _tokens(n) == null) || !raw.contains(cap))) {
    return info;
  }
  if (provider == 'minimax-code' && !exact) return info;
  final reserve =
      (params is Map ? _tokens(params['maxTokens']) : null) ??
      _tokens(row['defaultMaxOutputLength']) ??
      _tokens(row['defaultMaxTokens']) ??
      _tokens(row['maxOutputLength']);
  final defaults = provider == 'qodercn'
      ? const [(200000, 262144), (400000, 524288)]
      : const [(256000, 262144), (500000, 524288)];
  final ns = exact
      ? raw.cast<int>().toSet()
      : {
          for (final tier in defaults)
            if (cap > tier.$2) tier.$1,
          cap,
        };
  final choices = <WindowChoice>[
    for (final n in ns.toList()..sort())
      if (reserve == null || n > reserve) (id: !exact && n == cap ? 'default' : '$n', tokens: n),
  ];
  if (choices.length < 2) return info;
  final current = !exact && override == null ? 'default' : '$window';
  final revision = jsonEncode([kind, model, cap, override, reserve, choices.map((v) => v.id).toList()]);
  return PersonalWindow(
    tokens: window,
    image: fallback.image,
    choices: choices,
    current: current,
    revision: revision,
    scope: 'model',
  );
}

Future<PersonalWindow> readPersonalWindow(DshClient c, String provider, String model) async {
  var base = PersonalWindow.empty;
  if (c.supportsEndpoint('appAuth/modelWindow')) {
    try {
      base = PersonalWindow.parse(
        await c.rpc.call('appAuth/modelWindow', {'provider': provider, 'model': model}, const Duration(seconds: 9)),
        provider,
        model,
      );
    } catch (_) {
      /* Older hosts have no personal bridge. */
    }
  }
  if (!_routerKinds.containsKey(provider) || c.carrier is! DshHttpCarrier) return base;
  try {
    return await _readRouter(c, provider, model, base);
  } catch (_) {
    return base;
  }
}

Future<PersonalWindow> choosePersonalWindow(
  DshClient c,
  String provider,
  String model,
  PersonalWindow shown,
  String id, {
  required bool Function() owns,
}) async {
  if (!owns() || shown.revision == null || !shown.choices.any((x) => x.id == id)) throw StateError('stale window');
  final kind = _routerKinds[provider];
  if (kind == null) {
    final next = PersonalWindow.parse(
      await c.rpc.call('appAuth/selectModelWindow', {
        'provider': provider,
        'model': model,
        'revision': shown.revision,
        'choice': id,
      }, const Duration(seconds: 12)),
      provider,
      model,
    );
    if (!owns() ||
        next.revision == null ||
        next.current != id ||
        !next.choices.any((c) => c.id == id && c.tokens == next.tokens)) {
      throw StateError('unconfirmed');
    }
    return next;
  }
  final before = await readPersonalWindow(c, provider, model);
  if (!owns() || before.revision != shown.revision || !before.choices.any((x) => x.id == id)) {
    throw StateError('stale window');
  }
  await _router(c, _routerMethods[kind]!.$2, {
    'provider': provider,
    'modelId': model,
    if (before.scope == 'max-mode') ...{
      'field': 'maxMode',
      'params': {'maxMode': id == 'max'},
    } else ...{
      'params': {'contextWindow': id == 'default' ? null : int.parse(id)},
      if (kind == 'pack') 'contextOnly': true,
    },
  });
  if (!owns()) throw StateError('retired');
  final after = await readPersonalWindow(c, provider, model);
  if (!owns() ||
      after.inherited ||
      after.current != id ||
      !after.choices.any((x) => x.id == id && x.tokens == after.tokens)) {
    throw StateError('unconfirmed');
  }
  return after;
}
