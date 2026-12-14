import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/personal_model_window.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/ui/chat/personal_model_footer.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

// Test the exact two different HTTP envelopes, substituting only the transport I/O.
class _RouterConnection extends DshConnection {
  _RouterConnection() : super(Uri.parse('http://127.0.0.1:1'));
  String provider = 'qodercn';
  int cap = 1048576;
  int? saved, regularWindow, maxWindow;
  bool? maxModeSaved;
  bool disabled = false, dead = false, stale = false;
  final overrides = <String, Object?>{'reasoningEffort': 'high', 'maxTokens': 8192};
  _RouterConnection.trae() : super(Uri.parse('http://127.0.0.1:1')) {
    provider = 'trae';
    maxMode = true;
    cap = 1000000;
    maxWindow = cap;
    regularWindow = 256000;
  }
  List<int>? exact;
  bool quick = true, maxMode = false, ackOnly = false;
  final writes = <Map>[];
  DshHttpResponse _response(Map v) =>
      DshHttpResponse(200, 'application/json', Uint8List.fromList(utf8.encode(jsonEncode(v))));
  @override
  Future<DshHttpResponse> postJson(String path, Object? body, {Duration? timeout}) async {
    final req = body as Map;
    expect(path, '/api/appAuth/modelWindow');
    expect(req['payload']['args'], {'provider': provider, 'model': 'm'});
    return _response({
      'type': 'server-response',
      'rpcId': req['rpcId'],
      'result': {
        'ok': true,
        'value': {'provider': provider, 'model': 'm', 'tokens': maxMode ? cap : saved ?? cap, 'image': true},
      },
    });
  }

  @override
  Future<DshHttpResponse> postBytes(
    String path,
    List<int> bytes, {
    Map<String, String>? query,
    String contentType = 'application/octet-stream',
    Duration? timeout,
    bool followRedirects = true,
    int? maxResponseBytes,
    DshHttpAbort? abort,
  }) async {
    expect(path, '/api/unified-router');
    expect(followRedirects, false);
    expect(maxResponseBytes, greaterThan(0));
    final req = jsonDecode(utf8.decode(bytes)) as Map;
    expect(req['method'], 'unified-router');
    final call = req['payload'] as Map;
    final payload = call['payload'] as Map;
    expect(payload['provider'], provider);
    final method = call['method'] as String;
    final pack = provider == 'qodercn' || provider == 'trae';
    final row = {
      'id': 'm',
      'disabled': disabled,
      'dead': dead,
      'stale': stale,
      if (regularWindow != null) 'regularContextWindow': regularWindow,
      if (maxWindow != null) 'maxModeContextWindow': maxWindow,
      'contextWindow': cap,
      'defaultContextWindow': cap,
      'maxModeCapable': maxMode,
      if (exact != null) 'contextOptions': exact,
      'params': {if (saved != null) 'contextWindow': saved},
    };
    final Map output;
    if (method.endsWith('setParams') || method.endsWith('setModelParams')) {
      writes.add(Map.of(payload));
      if (!ackOnly) {
        if (maxMode) {
          if (payload['field'] == null) overrides.clear();
          maxModeSaved = payload['params']['maxMode'] as bool;
          cap = maxModeSaved! ? maxWindow! : regularWindow!;
        } else {
          saved = payload['params']['contextWindow'] as int?;
        }
      }
      output = {};
    } else if (method == 'model.params') {
      output = {
        'contextQuickWrite': quick,
        'params': {
          'm': {
            ...overrides,
            if (saved != null) 'contextWindow': saved,
            if (maxModeSaved != null) 'maxMode': maxModeSaved,
          },
        },
      };
    } else {
      expect(method, pack ? 'model.list' : 'managed.models');
      expect(payload['snapshot'], true);
      output = {
        'models': [row],
      };
    }
    return _response({
      'type': 'server-response',
      'rpcId': req['rpcId'],
      'result': {'ok': true, 'value': output},
    });
  }
}

void main() {
  test('TRAE uses effective Max over legacy context and only merges maxMode in both directions', () async {
    final wire = _RouterConnection.trae()..saved = 256000;
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    addTearDown(c.close);
    final first = await readPersonalWindow(c, 'trae', 'm');
    expect(first.capacities, [(id: 'regular', tokens: 256000), (id: 'max', tokens: 1000000)]);
    expect(first.current, 'max');
    expect(first.inherited, isTrue);
    expect(first.image, isTrue);
    expect(wire.writes, isEmpty);
    final regular = await choosePersonalWindow(c, 'trae', 'm', first, 'regular', owns: () => true);
    expect(regular.current, 'regular');
    expect(regular.tokens, 256000);
    expect(regular.inherited, isFalse);
    final next = await choosePersonalWindow(c, 'trae', 'm', regular, 'max', owns: () => true);
    expect(next.tokens, 1000000);
    expect((await readPersonalWindow(c, 'trae', 'm')).current, 'max');
    expect(wire.writes, [
      for (final mode in [false, true])
        {
          'provider': 'trae',
          'modelId': 'm',
          'field': 'maxMode',
          'params': {'maxMode': mode},
        },
    ]);
    expect(wire.overrides, {'maxTokens': 8192, 'reasoningEffort': 'high'});
    expect(wire.saved, 256000);
  });

  test('TRAE shared backend, bad sizes, unavailable or inconsistent rows never permit writes', () async {
    for (final wire in [
      _RouterConnection.trae()..quick = false,
      _RouterConnection.trae()..regularWindow = null,
      _RouterConnection.trae()..regularWindow = 1000000,
      _RouterConnection.trae()..maxWindow = null,
      _RouterConnection.trae()..cap = 400000,
      _RouterConnection.trae()..maxModeSaved = false,
      _RouterConnection.trae()..disabled = true,
      _RouterConnection.trae()..dead = true,
      _RouterConnection.trae()..stale = true,
    ]) {
      final c = DshClient.withCarrier(DshHttpCarrier(wire));
      final view = await readPersonalWindow(c, 'trae', 'm');
      expect(view.choices, isEmpty);
      await expectLater(choosePersonalWindow(c, 'trae', 'm', view, 'max', owns: () => true), throwsStateError);
      expect(wire.writes, isEmpty);
      await c.close();
    }
  });

  test('TRAE checks explicit saves, shared backend changes and stale selections', () async {
    final wire = _RouterConnection.trae()..ackOnly = true;
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    addTearDown(c.close);
    final first = await readPersonalWindow(c, 'trae', 'm');
    await expectLater(choosePersonalWindow(c, 'trae', 'm', first, 'max', owns: () => true), throwsStateError);
    wire.maxModeSaved = true;
    await expectLater(choosePersonalWindow(c, 'trae', 'm', first, 'regular', owns: () => true), throwsStateError);
    final updated = await readPersonalWindow(c, 'trae', 'm');
    wire.quick = false;
    await expectLater(choosePersonalWindow(c, 'trae', 'm', updated, 'regular', owns: () => true), throwsStateError);
    expect(wire.writes, hasLength(1));
  });

  testWidgets('TRAE window chips follow Web edits and preserve the chosen mode across reopen', (tester) async {
    final wire = _RouterConnection.trae();
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    addTearDown(c.close);
    final scope = Object();
    final route = ValueNotifier(const ModelInfo(provider: 'trae', id: 'm', name: 'Turbo'));
    addTearDown(route.dispose);
    Future<void> show() async {
      final harness = ChatHarness();
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: ValueListenableBuilder<ModelInfo>(
              valueListenable: route,
              builder: (_, model, _) => PersonalModelFooter(sessionId: null, scope: scope, model: model),
            ),
          ),
          overrides: [
            ...harness.overrides,
            modelSelectionScopeProvider.overrideWithValue(scope),
            readListLiveConnectionProvider.overrideWithValue(HostConnection(client: c, isLocal: true)),
          ],
        ),
      );
      await pumpFrames(tester, 5);
    }

    bool selected(String size) => tester.widget<ChoiceChip>(find.widgetWithText(ChoiceChip, size)).selected;
    await show();
    expect(selected('1M'), isTrue);
    expect(selected('256K'), isFalse);
    expect(find.textContaining('按 Max 档计费'), findsOneWidget);
    wire.cap = 256000;
    wire.maxModeSaved = false;
    route.value = const ModelInfo(provider: 'trae', id: 'm', name: 'Turbo updated');
    await pumpFrames(tester, 5);
    expect(selected('256K'), isTrue);
    expect(wire.writes, isEmpty);
    await tester.tap(find.text('1M'));
    await pumpFrames(tester, 5);
    expect(selected('1M'), isTrue);
    expect(wire.writes.single['params'], {'maxMode': true});
    await tester.pumpWidget(const SizedBox.shrink());
    await show();
    expect(selected('1M'), isTrue);
    expect(wire.writes, hasLength(1));
    await tester.pumpWidget(const SizedBox.shrink());
  });

  test('Qoder uses its own declared sizes; a scoped field write is read back before success', () async {
    final wire = _RouterConnection()..exact = [200000, 400000, 1048576];
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    final first = await readPersonalWindow(c, 'qodercn', 'm');
    expect(first.choices.map((e) => e.tokens), [200000, 400000, 1048576]);
    expect(wire.writes, isEmpty);
    final next = await choosePersonalWindow(c, 'qodercn', 'm', first, '400000', owns: () => true);
    expect(next.tokens, 400000);
    expect(wire.writes, [
      {
        'provider': 'qodercn',
        'modelId': 'm',
        'params': {'contextWindow': 400000},
        'contextOnly': true,
      },
    ]);
    await c.close();
  });
  test('shared backends and sole Max-mode owners are read-only', () async {
    final wire = _RouterConnection()..quick = false;
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    expect((await readPersonalWindow(c, 'qodercn', 'm')).choices, isEmpty);
    wire.quick = true;
    wire.maxMode = true;
    expect((await readPersonalWindow(c, 'qodercn', 'm')).tokens, 1048576);
    expect((await readPersonalWindow(c, 'qodercn', 'm')).choices, isEmpty);
    expect(wire.writes, isEmpty);
    await c.close();
  });
  test('non-exact native capacity clears an explicit equal override; an ACK without clearing is not success', () async {
    final wire = _RouterConnection()..saved = 1048576;
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    final first = await readPersonalWindow(c, 'qodercn', 'm');
    final native = first.capacities.singleWhere((v) => v.tokens == wire.cap);
    expect(native.id, 'default');
    expect(first.current, isNot(native.id));
    expect(first.selected(native), isTrue);
    expect(first.capacities.map((v) => v.tokens), [200000, 400000, 1048576]);
    wire.ackOnly = true;
    await expectLater(choosePersonalWindow(c, 'qodercn', 'm', first, native.id, owns: () => true), throwsStateError);
    wire.ackOnly = false;
    final after = await choosePersonalWindow(c, 'qodercn', 'm', first, native.id, owns: () => true);
    expect(wire.saved, isNull);
    expect(after.selected(native), isTrue);
    expect(wire.writes.last['params'], {'contextWindow': null});
    expect(wire.writes.last['contextOnly'], isTrue);
    await c.close();
  });
  test('declared exact native size remains a numeric write; a custom size is not a fake selection', () async {
    final wire = _RouterConnection()
      ..exact = [400000, 1048576, 400000]
      ..saved = 333333;
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    final first = await readPersonalWindow(c, 'qodercn', 'm');
    expect(first.capacities.map((v) => v.tokens), [400000, 1048576]);
    expect(first.tokens, 333333);
    expect(first.capacities.where(first.selected), isEmpty);
    final id = first.capacities.last.id;
    expect(id, '1048576');
    final after = await choosePersonalWindow(c, 'qodercn', 'm', first, id, owns: () => true);
    expect(after.tokens, 1048576);
    expect(wire.writes.single['params'], {'contextWindow': 1048576});
    await c.close();
  });
  test('a managed channel cannot invent undeclared exact choices or accept a stale ACK', () async {
    final wire = _RouterConnection()..provider = 'minimax-code';
    final c = DshClient.withCarrier(DshHttpCarrier(wire));
    expect((await readPersonalWindow(c, 'minimax-code', 'm')).choices, isEmpty);
    wire.exact = [400000, 1048576];
    final first = await readPersonalWindow(c, 'minimax-code', 'm');
    wire.ackOnly = true;
    await expectLater(
      choosePersonalWindow(c, 'minimax-code', 'm', first, '400000', owns: () => true),
      throwsStateError,
    );
    await expectLater(
      choosePersonalWindow(c, 'minimax-code', 'm', first, '400000', owns: () => false),
      throwsStateError,
    );
    expect(wire.writes.length, 1);
    expect(wire.writes.single.containsKey('contextOnly'), false);
    await c.close();
  });
}
