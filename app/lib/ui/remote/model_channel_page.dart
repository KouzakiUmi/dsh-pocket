// 添加 / 编辑一个模型渠道. A preset fills the form and nothing is locked by it:
// name, addresses (several protocols for an aggregator, one key for all its
// agents), key, models (asked of the service, or typed when it will not list
// them) and a connection test up front; how agents reach it and the rest are
// folded under 高级配置; who runs on it at the end. A new channel is handed
// to the agents ticked once it is saved; an existing one's switches act at
// once. The Host keeps the key: after saving only its last characters come
// back. DSH keeps its keys itself, so it takes the channel only while the key
// is typed here.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' hide SettingsSection;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/android_features.dart' show operatingSystemProvider;
import '../../state/connection_state.dart' show activeConnectionProvider, HostConnection;
import '../../state/agent_channel_switch.dart';
import '../../state/model_channels_state.dart';
import '../../state/providers_state.dart' show normalizeProviderKey;
import '../common/discard_guard.dart';
import '../common/field_paste.dart';
import '../common/list_page_row.dart';
import '../common/smooth_size.dart';
import '../providers/provider_widgets.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'channels/channel_draft.dart';
import 'channels/dsh_credential_picker.dart';
import 'channels/channel_form_advanced.dart';
import 'channels/channel_form_basics.dart';
import 'channels/channel_form_models.dart';
import 'channels/channel_form_users.dart';
import 'channels/channel_ops.dart' show removeChannelWithConfirm;
import 'channels/channel_switch_flow.dart';
import 'native_model_channel_page.dart';

/// Add or edit a model channel. Android uses the native settings mirror;
/// every other platform keeps the original Flutter form below.
class ModelChannelPage extends ConsumerWidget {
  const ModelChannelPage({super.key, this.existing, required this.all, this.forBackend, this.focusPiModel});

  /// The channel being edited; its key is typed again only to change it.
  final ModelChannel? existing;

  /// The Host's channels and agents as the center had them.
  final ModelChannels all;

  /// The agent the channel is being added for: ticked from the start.
  final String? forBackend;

  /// Opened from the thinking-depth picker for this exact channel model.
  final String? focusPiModel;

  @override
  Widget build(BuildContext context, WidgetRef ref) => ref.watch(operatingSystemProvider) == 'android'
      ? NativeModelChannelPage(existing: existing, all: all, forBackend: forBackend, focusPiModel: focusPiModel)
      : _FlutterModelChannelPage(existing: existing, all: all, forBackend: forBackend, focusPiModel: focusPiModel);
}

class _FlutterModelChannelPage extends ConsumerStatefulWidget {
  const _FlutterModelChannelPage({super.key, this.existing, required this.all, this.forBackend, this.focusPiModel});

  final ModelChannel? existing;
  final ModelChannels all;
  final String? forBackend;
  final String? focusPiModel;

  @override
  ConsumerState<_FlutterModelChannelPage> createState() => _FlutterModelChannelPageState();
}

class _FlutterModelChannelPageState extends ConsumerState<_FlutterModelChannelPage>
    with FieldPaste<_FlutterModelChannelPage> {
  late ModelChannel? _channel = widget.existing;
  late final _draft = ChannelDraft(widget.existing);
  late String _clean;

  /// A new channel: who gets it once it is saved.
  final _staged = <String>{};

  /// An existing one: the switch that is being flipped.
  static const _credentials = MethodChannel('dsh/native/credential_import');
  String? _credential;
  HostConnection? _importHost;
  bool _selecting = false;
  String? _busy;
  var _saving = false;
  String? _badProtocol;
  String? _endpointError;
  String? _keyError;
  String? _modelError;
  String? _error;

  bool get _new => _channel == null;

  /// A new channel, or one whose key the Host has lost: a key has to be typed.
  bool get _needsKey => _new || !_channel!.hasKey;
  List<ModelChannelTarget> get _targets => widget.all.targets;

  @override
  void initState() {
    super.initState();
    _clean = _draft.signature();
    if (_new) {
      // pi holds many: a new channel goes to it as well, unless unticked.
      for (final target in _targets) {
        final wanted = target.backend == widget.forBackend || (target.many && target.installed);
        if (wanted && _couldServe(target)) _staged.add(target.backend);
      }
    }
    _draft.addListener(_edited);
  }

  @override
  void dispose() {
    _draft.removeListener(_edited);
    _draft.dispose();
    super.dispose();
  }

  bool _couldServe(ModelChannelTarget target) => channelCouldServe(
    target,
    endpoints: _draft.endpointMap,
    transport: _draft.transport,
    models: _draft.models,
    modelSlots: _draft.slotMap,
    piProvider: _draft.piProvider,
  );

  void _edited() => setState(() {
    if (_draft.badEndpoint != _badProtocol) _endpointError = null;
    if (_draft.models.isNotEmpty) _modelError = null;
    _error = null;
  });

  void _say(String text) => ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));

  bool _sameHost(HostConnection? owner) =>
      mounted && owner?.isLocal == true && identical(ref.read(activeConnectionProvider).value, owner);

  Future<void> _pickCredential() async {
    final host = ref.read(activeConnectionProvider).value;
    if (_selecting || _saving || !_new || !_sameHost(host)) return;
    setState(() => _selecting = true);
    try {
      final names = await _credentials.invokeListMethod<String>('names');
      if (!_sameHost(host) || !mounted) return;
      final selected = await pickDshCredential(context, names ?? const []);
      if (selected == null || !_sameHost(host)) return;
      _draft.key.clear();
      _draft.fill(selected.preset);
      setState(() {
        _credential = selected.ref;
        _importHost = host;
        _staged.clear();
        _keyError = _error = _endpointError = _modelError = null;
      });
    } on PlatformException {
      if (mounted) _say(context.l10n.dshCredentialFailed);
    } on MissingPluginException {
      if (mounted) _say(context.l10n.dshCredentialFailed);
    } finally {
      if (mounted) setState(() => _selecting = false);
    }
  }

  void _clearCredential() => setState(() {
    _credential = null;
    _importHost = null;
    _staged.clear();
    _error = null;
  });

  Future<void> _paste() async {
    final text = normalizeProviderKey(await readClipboard(say: (message) => setState(() => _keyError = message)) ?? '');
    if (text.isEmpty || !mounted || _credential != null || _selecting) return;
    _draft.key.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    setState(() => _keyError = null);
  }

  String _labelOf(String backend) =>
      backend == channelDshId ? 'DSH' : _targets.where((t) => t.backend == backend).firstOrNull?.label ?? backend;

  Future<void> _save() async {
    final l10n = context.l10n;
    final credential = _credential;
    final key = credential == null ? _draft.typedKey : '';
    final endpoints = _draft.endpointMap;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _keyError = credential == null && _needsKey && key.isEmpty ? l10n.agentApiKeyMissing : null;
      _badProtocol = _draft.badEndpoint;
      _endpointError = _badProtocol == null ? null : l10n.agentApiKeyUrlInvalid;
      // A known service's agents know its models; an address of one's own has to name them.
      _modelError = presetOfEndpoints(endpoints) == null && _draft.models.isEmpty ? l10n.channelModelsMissing : null;
      _error = null;
    });
    if (_keyError != null || _endpointError != null || _modelError != null) return;
    setState(() => _saving = true);
    final actions = ref.read(modelChannelActionsProvider);
    final staged = {..._staged};
    try {
      String? ticket;
      if (credential != null) {
        if (!_new || !_sameHost(_importHost)) {
          setState(() {
            _saving = false;
            _error = l10n.dshCredentialFailed;
          });
          return;
        }
        staged.retainAll(_targets.where((t) => t.installed && _couldServe(t)).map((t) => t.backend));
        if (staged.isEmpty) {
          setState(() {
            _saving = false;
            _error = l10n.dshCredentialChooseAgents;
          });
          return;
        }
        if (endpoints.entries.any((e) {
          if (e.key == 'gemini' && e.value.isEmpty) return false;
          final uri = Uri.tryParse(e.value);
          return uri == null ||
              uri.scheme != 'https' ||
              uri.host.isEmpty ||
              uri.userInfo.isNotEmpty ||
              uri.hasQuery ||
              uri.hasFragment;
        })) {
          setState(() {
            _saving = false;
            _error = l10n.agentApiKeyUrlInvalid;
          });
          return;
        }
        final signature = _draft.signature();
        final approved = await confirmDshCredential(
          context,
          ref: credential,
          endpoints: endpoints,
          agents: staged.map(_labelOf).toList(),
        );
        if (!mounted) return;
        if (!approved) {
          setState(() => _saving = false);
          return;
        }
        try {
          if (!_sameHost(_importHost) || signature != _draft.signature()) throw StateError('changed');
          ticket = await _credentials.invokeMethod<String>('approve', {
            'ref': credential,
            'name': _draft.resolvedName,
            'endpoints': endpoints,
          });
          if (!_sameHost(_importHost) ||
              signature != _draft.signature() ||
              ticket == null ||
              !RegExp(r'^[a-f0-9]{32}$').hasMatch(ticket)) {
            throw StateError('changed');
          }
        } catch (_) {
          if (mounted) {
            setState(() {
              _saving = false;
              _error = l10n.dshCredentialFailed;
            });
          }
          return;
        }
      }
      var saved = await actions.save(
        id: _channel?.id,
        name: _draft.resolvedName,
        endpoints: endpoints,
        models: _draft.models,
        piReasoningModels: _draft.piReasoningModelList,
        key: key.isEmpty ? null : key,
        dshImport: ticket,
        piProvider: _draft.piProvider,
        note: _draft.note.text.trim(),
        modelSlots: _draft.slotMap,
        authHeader: _draft.authHeader,
        headers: ChannelDraft.pairsOf(_draft.headers),
        extraEnv: ChannelDraft.pairsOf(_draft.extraEnv),
        transport: _draft.transport,
        fallbackIds: [..._draft.fallbackIds],
      );
      final failed = <String>[];
      var restart = false;
      for (final target in _targets.where((t) => staged.contains(t.backend))) {
        if (credential != null && !_sameHost(_importHost)) {
          failed.add(target.label);
          continue;
        }
        // Offered here, refused by the Host: said, not skipped silently.
        if (!saved.fits.contains(target.backend)) {
          if (_couldServe(target)) failed.add(target.label);
          continue;
        }
        try {
          if (target.many) {
            saved = await actions.use(saved.id, target.backend, on: true);
          } else {
            final result = await switchAgentChannel(ref, backend: target.backend, channel: saved);
            restart = restart || result.restartRequired;
          }
        } on DshException {
          failed.add(target.label);
        }
      }
      // DSH's route follows the channel: made when asked for, renewed with a new key.
      if (key.isNotEmpty &&
          (staged.contains(channelDshId) || saved.dsh != null) &&
          channelFitsDsh(endpoints, saved.models)) {
        try {
          saved = await actions.giveToDsh(saved, key);
        } on Object {
          failed.add('DSH');
        }
      }
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
      Feel.finished();
      if (!mounted) return;
      if (failed.isNotEmpty) {
        _say(l10n.modelChannelGiveFailed(failed.join('、')));
      } else if (restart) {
        _say(l10n.channelSavedRestartHint);
      }
      Navigator.of(context).pop();
    } on DshException catch (error) {
      if (!mounted) return;
      setState(() {
        _saving = false;
        switch (error) {
          case DshRemoteException(code: 'agent-backends/api-key-url-invalid'):
            _badProtocol = endpoints.keys.first;
            _endpointError = l10n.agentApiKeyUrlInvalid;
          case DshRemoteException(code: 'agent-backends/api-key-invalid'):
            _keyError = l10n.agentApiKeyInvalid;
          default:
            _error = l10n.agentApiKeySaveFailed(error.message);
        }
      });
    }
  }

  /// A new channel's switch is only remembered; an existing one's acts at once.
  Future<void> _toggle(String backend, bool on) async {
    if (_new) {
      Feel.tick();
      setState(() => on ? _staged.add(backend) : _staged.remove(backend));
      return;
    }
    final channel = _channel!;
    final l10n = context.l10n;
    final actions = ref.read(modelChannelActionsProvider);
    final key = _draft.typedKey;
    if (backend == channelDshId && on && key.isEmpty) {
      setState(() => _keyError = l10n.modelChannelDshNeedsKey);
      return;
    }
    final target = _targets.where((t) => t.backend == backend).firstOrNull;
    setState(() => _busy = backend);
    try {
      if (backend == channelDshId) {
        _channel = on ? await actions.giveToDsh(channel, key) : await actions.takeFromDsh(channel);
      } else if (target != null && target.many) {
        _channel = await actions.use(channel.id, backend, on: on);
      } else {
        final current = target?.active ?? widget.all.usedBy(backend)?.id;
        final switched = await switchChannelWithNotice(
          context,
          ref,
          backend: backend,
          agentLabel: _labelOf(backend),
          channel: on ? channel : null,
          current: on ? current : channel.id,
        );
        if (!mounted || !switched) return;
        final all = await ref.read(modelChannelsProvider.future).catchError((_) => null);
        _channel = all?.channels.where((c) => c.id == channel.id).firstOrNull ?? _channel;
      }
      Feel.tick();
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
    } on Object catch (error) {
      if (mounted) _say(l10n.agentApiKeySwitchFailed(error is DshException ? error.message : '$error'));
    } finally {
      if (mounted) setState(() => _busy = null);
    }
  }

  Future<void> _remove() async {
    setState(() => _saving = true);
    final gone = await removeChannelWithConfirm(context, ref, _channel!);
    if (!mounted) return;
    if (gone) {
      Navigator.of(context).pop();
    } else {
      setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final colors = DshColors.of(context);
    final channel = _channel;
    final enabled = !_saving && !_selecting;
    final canImport =
        _new &&
        ref.watch(operatingSystemProvider) == 'android' &&
        ref.watch(activeConnectionProvider).value?.isLocal == true;

    final page = AppPage.list(
      title: _new ? l10n.modelChannelsAdd : channel!.name,
      subtitle: _new
          ? null
          : Text(
              !channel!.hasKey
                  ? l10n.channelKeyLostShort
                  : channel.keyTail?.isNotEmpty == true
                  ? 'API Key …${channel.keyTail}'
                  : 'API Key',
            ),
      children: [
        Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (canImport || _credential != null)
              ListPageCard(
                children: [
                  ListPageRow(
                    key: const ValueKey('channel-import-dsh'),
                    icon: AppIcons.apiKey,
                    title: l10n.dshCredentialImport,
                    subtitle: _credential,
                    onTap: enabled && canImport ? _pickCredential : null,
                    trailing: _credential == null
                        ? null
                        : IconButton(
                            tooltip: l10n.commonClear,
                            onPressed: enabled ? _clearCredential : null,
                            icon: const Icon(Icons.close),
                          ),
                    chevron: _credential == null,
                  ),
                ],
              ),
            ChannelBasicsSection(
              draft: _draft,
              importing: _credential != null,
              enabled: enabled,
              isNew: _new,
              keyLost: !_new && !channel!.hasKey,
              keyTail: channel?.keyTail,
              badProtocol: _badProtocol,
              endpointError: _endpointError,
              keyError: _keyError,
              onPaste: () => unawaited(_paste()),
              onKeyEdited: () {
                if (_keyError != null) setState(() => _keyError = null);
              },
            ),
            ChannelModelsSection(
              draft: _draft,
              enabled: enabled,
              // The saved key is used while none is typed, when the Host still has it.
              channelId: channel != null && channel.hasKey ? channel.id : null,
              modelError: _modelError,
              onModelsEdited: () => setState(() => _modelError = null),
            ),
            ChannelAdvancedSection(
              focusPiModel: widget.focusPiModel,
              draft: _draft,
              enabled: enabled,
              others: [
                for (final other in widget.all.channels)
                  if (other.id != channel?.id) other,
              ],
              initiallyOpen:
                  channel != null &&
                  (channel.modelSlots.isNotEmpty || channel.headers.isNotEmpty || channel.piReasoningModels.isNotEmpty),
            ),
            ChannelUsersSection(
              allowDsh: _credential == null,
              draft: _draft,
              targets: _targets,
              channel: channel,
              staged: _staged,
              busy: _busy,
              enabled: enabled,
              onToggle: (backend, on) => unawaited(_toggle(backend, on)),
            ),
            SmoothSize(
              duration: AppMotion.of(context, AppMotion.standard),
              curve: AppMotion.std,
              alignment: Alignment.topCenter,
              child: _error == null
                  ? const SizedBox(width: double.infinity)
                  : Padding(
                      padding: const EdgeInsets.fromLTRB(24, 12, 24, 0),
                      child: Semantics(
                        liveRegion: true,
                        child: Text(_error!, style: theme.textTheme.bodySmall?.copyWith(color: colors.danger)),
                      ),
                    ),
            ),
            if (!_new) ...[
              const SizedBox(height: 24),
              ListPageCard(
                children: [
                  ListPageRow(
                    key: const ValueKey('channel-remove'),
                    icon: AppIcons.delete,
                    title: l10n.modelChannelRemove,
                    danger: true,
                    chevron: false,
                    onTap: enabled ? () => unawaited(_remove()) : null,
                  ),
                ],
              ),
            ],
            const SizedBox(height: FormBottomBar.height),
          ],
        ),
      ],
    );

    return DiscardGuard(
      listenable: _draft,
      isDirty: () => !_saving && (_credential != null || _draft.signature() != _clean),
      child: Stack(
        children: [
          page,
          Positioned(
            left: 0,
            right: 0,
            bottom: MediaQuery.viewInsetsOf(context).bottom,
            child: FormBottomBar(
              child: FilledButton(
                key: const ValueKey('channel-save'),
                onPressed: enabled ? _save : null,
                child: _saving
                    ? Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          SizedBox.square(
                            dimension: 16,
                            child: CircularProgressIndicator(strokeWidth: 2, color: scheme.onPrimary),
                          ),
                          const SizedBox(width: 10),
                          Text(l10n.agentApiKeySaving),
                        ],
                      )
                    : Text(l10n.commonSave),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
