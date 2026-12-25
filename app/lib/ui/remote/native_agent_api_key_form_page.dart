// Android mirror of AgentApiKeyFormPage. Dart owns the preset, protocol,
// controllers, validation, discard guard and save RPC. Kotlin receives only
// translated display rows under positional ids; the API key is edited in a
// Flutter dialog and never enters the native model, even as a draft.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_settings_state.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/providers_state.dart' show normalizeProviderKey;
import '../common/app_dialog.dart';
import '../common/discard_guard.dart';
import '../common/field_paste.dart';
import '../common/masked_text_controller.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';

typedef _Preset = ({String name, String baseUrl, String model});

const _claudeOfficial = (name: 'Anthropic', baseUrl: 'https://api.anthropic.com', model: '');
const _claudeVendors = <_Preset>[
  (name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/anthropic', model: 'deepseek-flash[1m]'),
  (name: 'Kimi', baseUrl: 'https://api.moonshot.cn/anthropic', model: 'kimi-k3[1m]'),
  (name: '智谱 GLM', baseUrl: 'https://open.bigmodel.cn/api/anthropic', model: 'glm-5.4[1m]'),
];
const _codexOfficial = (name: 'OpenAI', baseUrl: 'https://api.openai.com/v1', model: '');
const _gemini = (name: 'Gemini', baseUrl: '', model: '');
const _endpointApis = [
  (api: 'openai-completions', label: 'OpenAI'),
  (api: 'openai-responses', label: 'OpenAI Responses'),
  (api: 'anthropic-messages', label: 'Anthropic'),
  (api: 'google-generative-ai', label: 'Gemini'),
];

typedef _FormTicket = ({
  int generation,
  int revision,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  AgentSettingsTarget? target,
  String signature,
});

/// The native Android form. All field editing stays in Flutter dialogs so the
/// keyboard, paste, masking and validation behaviour is unchanged.
class NativeAgentApiKeyFormPage extends ConsumerStatefulWidget {
  const NativeAgentApiKeyFormPage({super.key, required this.backend, required this.saved, this.existing, this.target});

  final String backend;
  final AgentApiKeys saved;
  final AgentApiKey? existing;
  final AgentSettingsTarget? target;

  @override
  ConsumerState<NativeAgentApiKeyFormPage> createState() => _NativeAgentApiKeyFormPageState();
}

class _NativeAgentApiKeyFormPageState extends ConsumerState<NativeAgentApiKeyFormPage>
    with FieldPaste<NativeAgentApiKeyFormPage> {
  late final _keyOnly = widget.backend == 'acp:agy';
  late final _official = switch (widget.backend) {
    'claude' => _claudeOfficial,
    'acp:agy' => _gemini,
    _ => _codexOfficial,
  };
  late final _vendors = widget.backend == 'claude' ? _claudeVendors : const <_Preset>[];
  late final _endpoint = widget.backend == 'acp:pi';
  final _label = TextEditingController();
  late var _api = widget.existing?.api ?? _endpointApis.first.api;
  final _url = TextEditingController();
  final _key = MaskedTextController();
  final _model = TextEditingController();
  late final AgentSettingsTarget? _target;
  _Preset? _preset;
  var _saving = false;
  var _dialogOpen = false;
  var _generation = 0;
  var _revision = 0;
  var _routeCurrent = true;
  String? _urlError;
  String? _keyError;
  String? _modelError;
  String? _error;

  late final Listenable _edits = Listenable.merge([_url, _key, _model, _label]);
  late String _clean;

  String _signature() => jsonEncode([_preset?.name, _url.text, _key.text, _model.text, _label.text, _api]);

  @override
  void initState() {
    super.initState();
    _target = widget.target ?? ref.read(agentSettingsTargetProvider);
    final existing = widget.existing;
    if (_endpoint) {
      _fill(null);
      _label.text = existing?.name ?? '';
      _url.text = existing?.baseUrl ?? '';
      _model.text = existing?.model ?? '';
    } else if (existing == null) {
      _fill(_official);
    } else {
      _fill(_keyOnly ? _official : [_official, ..._vendors].where((p) => p.baseUrl == existing.baseUrl).firstOrNull);
      _url.text = existing.baseUrl ?? '';
      _model.text = existing.model ?? '';
    }
    _clean = _signature();
    // A -> B -> A retires A's first callbacks as well.
    ref.listenManual(activeHostProvider, (_, _) => _targetChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _targetChanged());
    ref.listenManual(agentSettingsTargetProvider, (_, _) => _targetChanged());
  }

  void _targetChanged() {
    if (!mounted) return;
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).value;
    final target = ref.read(agentSettingsTargetProvider);
    if (host == _target?.host && identical(connection, _target?.connection) && identical(target, _target)) return;
    _retire();
  }

  void _retire() {
    _generation++;
    _saving = false;
    _error = null;
    _urlError = null;
    _keyError = null;
    _modelError = null;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    // A field dialog is not a new form generation. Returning from another
    // route is: callbacks captured before it must stay retired.
    if (!_routeCurrent && current && !_dialogOpen) _generation++;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeAgentApiKeyFormPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.backend != widget.backend ||
        oldWidget.saved != widget.saved ||
        !identical(oldWidget.existing, widget.existing) ||
        !identical(oldWidget.target, widget.target)) {
      _retire();
    }
  }

  @override
  void dispose() {
    _generation++;
    cancelPaste();
    _url.dispose();
    _key.dispose();
    _model.dispose();
    _label.dispose();
    super.dispose();
  }

  bool get _current =>
      mounted &&
      _target != null &&
      identical(ref.read(agentSettingsTargetProvider), _target) &&
      _target!.host == ref.read(activeHostProvider) &&
      identical(_target!.connection, ref.read(activeConnectionProvider).value) &&
      identical(_target!.connection.client, ref.read(activeConnectionProvider).value?.client);

  bool _routeActive() => ModalRoute.of(context)?.isActive == true;

  _FormTicket _ticket() => (
    generation: _generation,
    revision: _revision,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    client: ref.read(activeConnectionProvider).value?.client,
    target: ref.read(agentSettingsTargetProvider),
    signature: _signature(),
  );

  bool _owns(_FormTicket ticket, {bool snapshot = true, bool route = true}) =>
      _current &&
      ticket.generation == _generation &&
      ticket.host == ref.read(activeHostProvider) &&
      identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
      identical(ticket.client, ref.read(activeConnectionProvider).value?.client) &&
      identical(ticket.target, _target) &&
      (!snapshot || (ticket.revision == _revision && ticket.signature == _signature())) &&
      (!route || _routeActive());

  bool _rowOwns(_FormTicket ticket) =>
      !_saving && !_dialogOpen && _owns(ticket) && ModalRoute.of(context)?.isCurrent == true;

  void _fill(_Preset? preset) {
    _preset = preset;
    _url.text = preset?.baseUrl ?? '';
    _model.text = preset?.model ?? '';
    _urlError = null;
    _modelError = null;
    _error = null;
  }

  void _pick(_FormTicket ticket, _Preset? preset) {
    if (!_rowOwns(ticket)) return;
    setState(() {
      _fill(preset);
      _revision++;
    });
  }

  String get _name => switch ((_endpoint && _label.text.trim().isNotEmpty ? _label.text.trim() : null) ??
      _preset?.name ??
      (_preset == null ? widget.existing?.name : null) ??
      Uri.tryParse(_url.text.trim())?.host) {
    final name? when name.isNotEmpty => name,
    _ => _url.text.trim(),
  };

  Future<void> _paste(TextEditingController editor, _FormTicket ticket) async {
    if (!mounted || !_dialogOpen || !_owns(ticket)) return;
    final text = normalizeProviderKey(await readClipboard() ?? '');
    if (text.isEmpty || !mounted || !_dialogOpen || !_owns(ticket)) return;
    editor.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
  }

  Future<void> _editField(
    _FormTicket ticket,
    TextEditingController controller, {
    required String title,
    String? helper,
    String? hint,
    bool url = false,
    bool secret = false,
  }) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final editor = secret ? MaskedTextController(text: controller.text) : TextEditingController(text: controller.text);
    var masked = true;
    String? error;
    ModalRoute<dynamic>? dialogRoute;
    setState(() => _dialogOpen = true);
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) {
            dialogRoute = ModalRoute.of(dialog);
            return AlertDialog(
              title: Text(title),
              content: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    if (helper != null) Text(helper),
                    const SizedBox(height: 8),
                    TextField(
                      controller: editor,
                      autofocus: true,
                      autocorrect: false,
                      enableSuggestions: !secret,
                      enableIMEPersonalizedLearning: !secret,
                      keyboardType: url
                          ? TextInputType.url
                          : secret
                          ? TextInputType.visiblePassword
                          : TextInputType.text,
                      style: secret
                          ? null
                          : AppType.mono(size: 15, color: Theme.of(dialog).colorScheme.onSurface, height: 1.4),
                      onChanged: (_) {
                        if (error != null) show(() => error = null);
                      },
                      decoration: InputDecoration(
                        hintText: hint,
                        errorText: error,
                        suffixIcon: secret
                            ? IconButton(
                                tooltip: masked ? l10n.engineFieldShow : l10n.commonHide,
                                icon: Icon(masked ? AppIcons.showSecret : AppIcons.hideSecret, size: 20),
                                onPressed: () => show(() {
                                  masked = !masked;
                                  (editor as MaskedTextController).masked = masked;
                                }),
                              )
                            : null,
                      ),
                    ),
                    if (secret) ...[
                      const SizedBox(height: 8),
                      Align(
                        alignment: Alignment.centerRight,
                        child: TextButton(
                          onPressed: () => unawaited(_paste(editor, ticket)),
                          child: Text(l10n.commonPaste),
                        ),
                      ),
                    ],
                  ],
                ),
              ),
              actions: [
                TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
                FilledButton(
                  onPressed: () {
                    final value = editor.text.trim();
                    String? invalid;
                    if (secret) {
                      if (normalizeProviderKey(value).isEmpty) invalid = l10n.agentApiKeyMissing;
                    } else if (url) {
                      if (value.isEmpty) invalid = l10n.agentApiKeyUrlInvalid;
                    } else if (title == l10n.agentEndpointModels) {
                      if (value.isEmpty) invalid = l10n.agentEndpointModelsMissing;
                    }
                    if (invalid != null) {
                      show(() => error = invalid);
                      return;
                    }
                    Navigator.pop(dialog, true);
                  },
                  child: Text(l10n.commonSave),
                ),
              ],
            );
          },
        ),
      );
      if (accepted != true || !mounted || !_dialogOpen || !_owns(ticket) || ModalRoute.of(context)?.isCurrent != true) {
        return;
      }
      setState(() {
        controller.text = editor.text;
        if (secret) {
          _keyError = null;
        } else if (url) {
          _urlError = null;
        } else if (title == l10n.agentEndpointModels) {
          _modelError = null;
        }
        _error = null;
        _revision++;
      });
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      if (mounted) setState(() => _dialogOpen = false);
    }
  }

  Future<void> _save(_FormTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final key = normalizeProviderKey(_key.text);
    final url = _url.text.trim();
    final model = _model.text.trim();
    final connection = _target?.connection;
    setState(() {
      _keyError = key.isEmpty ? l10n.agentApiKeyMissing : null;
      _urlError = url.isEmpty && !_keyOnly ? l10n.agentApiKeyUrlInvalid : null;
      _modelError = _endpoint && model.isEmpty ? l10n.agentEndpointModelsMissing : null;
      _error = null;
      _revision++;
    });
    if (key.isEmpty || _urlError != null || _modelError != null || connection == null) return;
    final snapshot = _ticket();
    if (!_owns(snapshot)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() => _saving = true);
    final channel = connection.client.openAgentChannel();
    try {
      final saved = await channel.saveApiKey(
        widget.backend,
        name: _keyOnly ? _gemini.name : _name,
        baseUrl: _keyOnly ? null : url,
        key: key,
        model: model.isEmpty || _keyOnly ? null : model,
        api: _endpoint ? _api : null,
      );
      if (!_owns(snapshot, route: false) || !_saving) return;
      final route = ModalRoute.of(context);
      if (route == null || !route.isActive) return;
      Feel.finished();
      if (route.isCurrent) {
        Navigator.of(context).pop(saved);
      } else {
        Navigator.of(context).removeRoute(route, saved);
      }
    } on DshException catch (error) {
      if (!_owns(snapshot, route: false) || !_saving) return;
      setState(() {
        _saving = false;
        switch (error) {
          case DshRemoteException(code: 'agent-backends/api-key-url-invalid'):
            _urlError = l10n.agentApiKeyUrlInvalid;
          case DshRemoteException(code: 'agent-backends/api-key-invalid'):
            _keyError = l10n.agentApiKeyInvalid;
          default:
            _error = l10n.agentApiKeySaveFailed(error.message);
        }
      });
    } finally {
      unawaited(channel.dispose());
      if (mounted && _saving && _owns(snapshot)) setState(() => _saving = false);
    }
  }

  NativeRow _radio(NativeSettingsData data, String id, String label, bool selected, VoidCallback? pick) {
    if (pick != null) {
      data.actions[id] = (next) async {
        if (next != true) return;
        Feel.tap();
        pick();
      };
    }
    return {'id': id, 'kind': 'radio', 'title': label, 'value': selected, 'enabled': pick != null};
  }

  NativeRow _field(
    NativeSettingsData data,
    String id,
    String title,
    TextEditingController controller, {
    String? helper,
    String? hint,
    String? error,
    bool url = false,
    bool secret = false,
    bool readOnly = false,
    _FormTicket? ticket,
  }) {
    final detail = [
      if (controller.text.isNotEmpty) (secret ? '••••' : controller.text) else ?hint,
      if (helper != null) helper,
      ?error,
    ].join('\n');
    final row = data.link(
      id,
      title,
      ticket != null && !readOnly
          ? () => unawaited(
              _editField(ticket, controller, title: title, helper: helper, hint: hint, url: url, secret: secret),
            )
          : null,
      detail: detail,
    );
    row['mono'] = !secret;
    if (error != null) row['detailColor'] = Theme.of(context).colorScheme.error.toARGB32();
    if (secret) row['icon'] = AppIcons.apiKey.codePoint;
    if (readOnly) row['tint'] = Theme.of(context).colorScheme.onSurfaceVariant.toARGB32();
    return row;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final watchedTarget = ref.watch(agentSettingsTargetProvider);
    final current = _current;
    final ticket = _ticket();
    final idle = current && !_saving && !_dialogOpen;
    final custom = _preset == null;
    final replaces = widget.saved.keys.where((key) => key.name == _name && key.keyTail != null).firstOrNull;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    VoidCallback? guarded(VoidCallback run) => idle
        ? () {
            if (_rowOwns(ticket)) run();
          }
        : null;

    if (!current) {
      groups.add(
        data.group('agent-key-state', '', [
          {
            ...data.info('agent-key-error', l10n.voiceScribeHostChanged, ''),
            'icon': AppIcons.error.codePoint,
            'tint': Theme.of(context).colorScheme.error.toARGB32(),
          },
        ]),
      );
    } else {
      final basic = <NativeRow>[];
      if (_endpoint) {
        basic.add(
          _field(
            data,
            'agent-key-label',
            l10n.agentEndpointName,
            _label,
            hint: Uri.tryParse(_url.text.trim())?.host,
            ticket: idle ? ticket : null,
          ),
        );
        for (final (index, choice) in _endpointApis.indexed) {
          basic.add(
            _radio(
              data,
              'agent-key-api-$index',
              choice.label,
              _api == choice.api,
              guarded(() {
                setState(() {
                  _api = choice.api;
                  _revision++;
                });
              }),
            ),
          );
        }
      } else {
        final presets = <_Preset?>[_official, ..._vendors, if (!_keyOnly) null];
        for (final (index, preset) in presets.indexed) {
          basic.add(
            _radio(
              data,
              'agent-key-preset-$index',
              preset?.name ?? l10n.agentApiKeyCustom,
              _preset == preset,
              guarded(() => _pick(ticket, preset)),
            ),
          );
        }
      }
      if (!_keyOnly) {
        basic.add(
          _field(
            data,
            'agent-key-model',
            _endpoint ? l10n.agentEndpointModels : l10n.agentApiKeyModel,
            _model,
            helper: _endpoint ? l10n.agentEndpointModelsHint : l10n.agentApiKeyModelHint,
            hint: _endpoint ? 'model-a, model-b' : '—',
            error: _modelError,
            ticket: idle ? ticket : null,
          ),
        );
      }
      groups.add(data.group('agent-key-basic', l10n.engineProviderBasicInfo, basic));

      groups.add(
        data.group('agent-key-connection', l10n.engineProviderConnection, [
          if (!_keyOnly)
            _field(
              data,
              'agent-key-url',
              'Base URL',
              _url,
              helper: _endpoint
                  ? null
                  : custom
                  ? (widget.backend == 'codex' ? l10n.agentApiKeyCustomCodexHint : l10n.agentApiKeyCustomClaudeHint)
                  : null,
              hint: widget.backend == 'claude' ? 'https://api.example.com' : 'https://api.example.com/v1',
              error: _urlError,
              url: true,
              readOnly: !custom,
              ticket: idle ? ticket : null,
            ),
          _field(
            data,
            'agent-key-secret',
            'API Key',
            _key,
            helper: replaces != null
                ? l10n.agentApiKeyReplaces('…${replaces.keyTail}')
                : _keyOnly
                ? l10n.agentApiKeyGeminiHelper
                : l10n.agentApiKeyStaysOnHost,
            hint: _keyOnly ? 'AIza…' : 'sk-…',
            error: _keyError,
            secret: true,
            ticket: idle ? ticket : null,
          ),
        ]),
      );

      if (_error != null) {
        groups.add(
          data.group('agent-key-error-group', '', [
            {
              ...data.info('agent-key-error', _error!, ''),
              'icon': AppIcons.error.codePoint,
              'tint': Theme.of(context).colorScheme.error.toARGB32(),
            },
          ]),
        );
      }
      groups.add(
        data.group('agent-key-save-group', '', [
          data.link(
            'agent-key-save',
            _saving ? l10n.agentApiKeySaving : l10n.commonSave,
            guarded(() => unawaited(_save(ticket))),
            detail: _saving ? l10n.commonInProgress : null,
          ),
        ]),
      );
    }
    final errorRow = _urlError != null
        ? 'agent-key-url'
        : _modelError != null
        ? 'agent-key-model'
        : _keyError != null
        ? 'agent-key-secret'
        : _error != null
        ? 'agent-key-error'
        : null;
    return DiscardGuard(
      listenable: _edits,
      isDirty: () => !_saving && _signature() != _clean,
      child: NativeSettingsPage(
        title: _endpoint
            ? (widget.existing == null ? l10n.agentEndpointsAdd : l10n.agentEndpointsEdit)
            : (widget.existing == null ? l10n.agentApiKeysAdd : l10n.agentApiKeysEdit),
        data: data,
        groups: groups,
        scope: (
          host,
          connection,
          watchedTarget,
          ticket.generation,
          ticket.revision,
          _preset?.name,
          _url.text,
          _model.text,
          _label.text,
          _key.text.isEmpty,
          _api,
          _saving,
          _dialogOpen,
          _urlError,
          _keyError,
          _modelError,
          _error,
          replaces?.id,
        ),
        targetRow: errorRow,
        onCancel: () => Navigator.of(context).maybePop(),
      ),
    );
  }
}
