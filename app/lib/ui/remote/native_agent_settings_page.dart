// Android mirror of AgentSettingsPage. Dart keeps every provider read, write,
// confirmation, child route and stale-callback fence. Kotlin only renders
// translated rows under stable positional ids; host ids, keys and paths never
// cross the settings channel.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_install_state.dart';
import '../../state/agent_known_state.dart' show acpDshBackendId;
import '../../state/agent_live_state.dart';
import '../../state/agent_settings_state.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/model_channels_state.dart';
import '../../state/models_state.dart' show modelSelectionScopeProvider;
import '../../state/pi_channel_models.dart';
import '../chat/agent/agent_mode_sheet.dart' show agentModeSubtitle;
import '../chat/agent/agent_model_sheet.dart' show agentShortModel;
import '../chat/model_sheet.dart' show effortLabel;
import '../chat/session_model_picker.dart';
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/list_page_row.dart';
import '../common/risk_notice.dart';
import '../common/sheet_title_bar.dart';
import '../common/status_dot.dart' show StatusDot, StatusTone;
import '../features/feature_format.dart';
import '../features/native_feature_page.dart' show FeatureRows;
import '../features/schedule_editor/schedule_pickers.dart';
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_api_keys_page.dart';
import 'agent_custom_page.dart';
import 'agent_inventory_pages.dart';
import 'agent_providers_page.dart' show agentSignsInPerService;
import 'agent_setup.dart';
import 'agent_settings_page.dart' show agentBackendStatus;
import 'agent_sign_in_page.dart'
    show AgentCommandBox, AgentSignInPage, agentApiKeyHint, agentSignInSummary, agentTakesKeys;
import 'channels/channel_bits.dart' show agentRouteLabel;
import 'channels/channel_ops.dart' show openChannelForm;
import 'model_channels_page.dart';

// Legacy Hosts omit `install` for an installed agent. This set only keeps
// their update/Pi-repair actions usable; a missing agent always needs the
// Host's explicit `install.version` capability before we offer installation.
const _installable = {'claude', 'codex', 'acp:pi', 'acp:agy'};

typedef _SettingsTicket = ({
  int generation,
  String backendId,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  AsyncValue<AgentBackendsSnapshot?> backends,
  AgentBackendInfo backend,
  AsyncValue<AgentApiKeys?>? keys,
  AsyncValue<ModelChannels?> channels,
  AsyncValue<Set<String>> availability,
  String? choice,
  AgentChatDefaults? defaults,
});

typedef _ModelPick = ({String? id, String? shown, Object source, AsyncValue<ModelChannels?> channels});

/// Android mirror of [AgentSettingsPage]. The independent sign-in, keys,
/// providers, custom-agent, inventory, instruction and channel pages remain the
/// existing Dart routes (several already choose their own native mirror).
class NativeAgentSettingsPage extends ConsumerStatefulWidget {
  const NativeAgentSettingsPage({super.key, required this.backendId});

  final String backendId;

  @override
  ConsumerState<NativeAgentSettingsPage> createState() => _NativeAgentSettingsPageState();
}

class _NativeAgentSettingsPageState extends ConsumerState<NativeAgentSettingsPage> {
  final _busy = <String>{};
  var _defaultsBusy = false;
  var _codexBusy = false;
  bool? _codexOptimistic;
  var _generation = 0;

  String get _id => widget.backendId;

  @override
  void initState() {
    super.initState();
    // A->B->A retires A's first callbacks too, even when its identity returns.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  @override
  void didUpdateWidget(NativeAgentSettingsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.backendId != widget.backendId) _retire();
  }

  void _retire() {
    _generation++;
    _busy.clear();
    _defaultsBusy = false;
    _codexBusy = false;
    _codexOptimistic = null;
  }

  bool get _currentRoute => ModalRoute.of(context)?.isCurrent == true;

  bool _owns(_SettingsTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ticket.backendId == _id &&
      ticket.host == ref.read(activeHostProvider) &&
      identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
      identical(ticket.client, ref.read(activeConnectionProvider).value?.client);

  bool _backendExists() {
    final backend = ref.read(agentBackendsProvider).value?.backends.where((b) => b.id == _id).firstOrNull;
    return backend != null;
  }

  bool _snapshotOwns(_SettingsTicket ticket, {AsyncValue<ModelChannels?>? shownChannels}) =>
      _owns(ticket) &&
      _currentRoute &&
      identical(ticket.backends, ref.read(agentBackendsProvider)) &&
      identical(
        ticket.backend,
        ref.read(agentBackendsProvider).value?.backends.where((b) => b.id == _id).firstOrNull,
      ) &&
      identical(shownChannels ?? ticket.channels, ref.read(modelChannelsProvider)) &&
      identical(ticket.availability, ref.read(disabledAgentBackendsProvider)) &&
      ref.read(agentBackendChoiceProvider) == ticket.choice &&
      (ticket.keys == null
          ? !agentTakesKeys(_id)
          : agentTakesKeys(_id) && identical(ticket.keys, ref.read(agentApiKeysProvider(_id))));

  bool _rowOwns(_SettingsTicket ticket) =>
      _snapshotOwns(ticket) &&
      (ticket.defaults == null || identical(ticket.defaults, ref.read(agentChatDefaultsProvider(_id))));

  // Installing does not depend on keys, channels, availability or chat
  // defaults. Those providers can finish a real async read between the native
  // render and its row callback; retiring an otherwise current install merely
  // because their AsyncValue identity changed made Codex's button a no-op.
  bool _installOwns(_SettingsTicket ticket) {
    if (!_owns(ticket) || !_currentRoute) return false;
    final current = ref.read(agentBackendsProvider).value?.backends.where((b) => b.id == _id).firstOrNull;
    if (current == null || current.unchecked || agentDetectionTimedOut(current)) return false;
    return current.installed == ticket.backend.installed &&
        current.stale == ticket.backend.stale &&
        current.canUninstall == ticket.backend.canUninstall &&
        current.installVersion == ticket.backend.installVersion;
  }

  _SettingsTicket _ticket({
    required AsyncValue<AgentBackendsSnapshot?> backends,
    required AgentBackendInfo backend,
    required AsyncValue<ModelChannels?> channels,
    required AsyncValue<Set<String>> availability,
    required String? choice,
    AsyncValue<AgentApiKeys?>? keys,
    AgentChatDefaults? defaults,
  }) => (
    generation: _generation,
    backendId: _id,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    client: ref.read(activeConnectionProvider).value?.client,
    backends: backends,
    backend: backend,
    keys: keys,
    channels: channels,
    availability: availability,
    choice: choice,
    defaults: defaults,
  );

  bool get _checkingNow =>
      ref.read(agentBackendsProvider).isLoading ||
      ref.read(agentBackendsProvider).hasError ||
      ref.read(agentInstallsProvider).containsKey(_id) ||
      ref.read(agentUninstallsProvider).contains(_id);

  bool get _operationBusy => !mounted || _busy.isNotEmpty || _defaultsBusy || _codexBusy;

  void _say(String text) {
    if (mounted && _currentRoute) {
      ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));
    }
  }

  Future<void> _refreshAfterRoute(_SettingsTicket ticket) async {
    if (!_owns(ticket) || !_currentRoute || !_backendExists()) return;
    ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _id);
    ref.invalidate(modelChannelsProvider);
    if (agentTakesKeys(_id)) ref.invalidate(agentApiKeysProvider(_id));
  }

  Future<void> _open(_SettingsTicket ticket, Route<void> route) async {
    if (_operationBusy || _checkingNow || !_rowOwns(ticket)) return;
    final navigator = Navigator.of(context);
    await navigator.push(route);
    await _refreshAfterRoute(ticket);
  }

  Future<void> _use(_SettingsTicket ticket) async {
    if (_operationBusy || !_rowOwns(ticket)) return;
    final backend = ticket.backend;
    if (_checkingNow || ref.read(disabledAgentBackendsProvider).value?.contains(_id) == true) return;
    if (backend.signInMissing) {
      await _open(ticket, AgentSignInPage.route(_id, choose: true));
      return;
    }
    final navigator = Navigator.of(context);
    setState(() => _busy.add('use'));
    try {
      Feel.tick();
      await ref.read(agentBackendChoiceProvider.notifier).select(_id, beforeSelect: () => _owns(ticket));
      if (!_owns(ticket) || !_backendExists() || ref.read(disabledAgentBackendsProvider).value?.contains(_id) == true) {
        return;
      }
      if (navigator.mounted) navigator.popUntil((route) => route.isFirst);
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _busy.remove('use'));
    }
  }

  Future<void> _setEnabled(_SettingsTicket ticket, bool enabled) async {
    if (_operationBusy || !_rowOwns(ticket)) return;
    final verified = ticket.backend.installed && !ticket.backend.unchecked && !agentDetectionTimedOut(ticket.backend);
    final canDisable = verified && !ticket.backends.hasError && _id != acpDshBackendId && _id != 'dsh';
    final checking =
        ticket.backends.isLoading ||
        ticket.backends.hasError ||
        ref.read(agentInstallsProvider).containsKey(_id) ||
        ref.read(agentUninstallsProvider).contains(_id);
    if (!canDisable || checking) return;
    final l10n = context.l10n;
    setState(() => _busy.add('enabled'));
    try {
      await ref.read(disabledAgentBackendsProvider.notifier).setDisabled(_id, !enabled);
    } catch (_) {
      if (_owns(ticket)) _say(l10n.commonSaveFailedRetry);
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _busy.remove('enabled'));
    }
  }

  Future<void> _detect(_SettingsTicket ticket) async {
    if (_operationBusy ||
        ref.read(agentBackendsProvider).isLoading ||
        ref.read(agentInstallsProvider).containsKey(_id) ||
        ref.read(agentUninstallsProvider).contains(_id) ||
        !_rowOwns(ticket)) {
      return;
    }
    ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _id);
  }

  Future<void> _install(_SettingsTicket ticket) async {
    if (_operationBusy || _checkingNow || !_installOwns(ticket)) return;
    final backend = ticket.backend;
    final l10n = context.l10n;
    setState(() => _busy.add('install'));
    try {
      final failure = await ref.read(agentInstallsProvider.notifier).install(backend);
      if (!_owns(ticket)) return;
      if (failure == null) Feel.finished();
      _say(failure == null ? l10n.agentBackendInstalled(backend.label) : l10n.agentBackendInstallFailed(failure));
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _busy.remove('install'));
    }
  }

  Future<void> _uninstall(_SettingsTicket ticket) async {
    if (_operationBusy || _checkingNow || !_rowOwns(ticket)) return;
    final backend = ticket.backend;
    final client = ticket.client;
    if (client == null) return;
    final l10n = context.l10n;
    setState(() => _busy.add('uninstall'));
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text('${l10n.agentUninstallTitle}: ${backend.label}'),
          content: Text(l10n.agentUninstallBody),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.agentUninstallTitle)),
          ],
        ),
      );
      if (accepted != true || !_rowOwns(ticket) || !identical(client, ref.read(activeConnectionProvider).value?.client))
        return;
      try {
        await ref.read(agentUninstallsProvider.notifier).uninstall(_id, client);
        if (!_owns(ticket)) return;
        Feel.finished();
        _say(l10n.agentUninstallDone);
      } on DshRemoteException catch (error) {
        if (_owns(ticket)) {
          _say(error.code == 'agent-backends/agent-in-use' ? l10n.agentUninstallBusy : l10n.agentUninstallFailed);
        }
      } on Object {
        if (_owns(ticket)) _say(l10n.agentUninstallFailed);
      }
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _busy.remove('uninstall'));
    }
  }

  Future<void> _showManualSetup(_SettingsTicket ticket, String command) async {
    if (_operationBusy || _checkingNow || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    await showAppSheet<void>(
      context,
      isScrollControlled: true,
      builder: (sheet) => SafeArea(
        top: false,
        child: SingleChildScrollView(
          padding: const EdgeInsets.only(bottom: 20),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              SheetTitleBar(l10n.agentManualSetup),
              Padding(padding: const EdgeInsets.fromLTRB(16, 0, 16, 12), child: Text(l10n.agentManualSetupHint)),
              AgentCommandBox(command: command),
            ],
          ),
        ),
      ),
    );
  }

  bool _defaultsCurrent(_SettingsTicket ticket, Object scope, {AsyncValue<ModelChannels?>? shownChannels}) =>
      _snapshotOwns(ticket, shownChannels: shownChannels) && identical(scope, ref.read(modelSelectionScopeProvider));

  Future<void> _pick({
    required _SettingsTicket ticket,
    required Object scope,
    required String title,
    required List<AgentOption> options,
    required String? current,
    required String Function(AgentOption option) labelOf,
    String? Function(AgentOption option)? subtitleOf,
    ModelChannel? thinkingChannel,
    String? automatic,
    required FutureOr<void> Function(String? picked) onPicked,
  }) async {
    if (_operationBusy || _checkingNow || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    setState(() => _defaultsBusy = true);
    try {
      final picked = await showChoiceSheet<Object>(
        context,
        title: title,
        selected: current ?? '',
        choices: [
          Choice('', l10n.commonDefault, subtitle: automatic ?? l10n.agentSettingsDefaultChoice(ticket.backend.label)),
          for (final option in options)
            Choice(
              option.id,
              labelOf(option),
              subtitle: subtitleOf != null
                  ? subtitleOf(option)
                  : switch (option.description) {
                      final description? when description.isNotEmpty => description,
                      _ => null,
                    },
            ),
          if (thinkingChannel != null)
            Choice(thinkingChannel, l10n.channelPiReasoning, icon: AppIcons.settings, subtitle: l10n.piThinkingOffOnly),
        ],
      );
      if (picked == null || picked == (current ?? '') || !_defaultsCurrent(ticket, scope)) return;
      Feel.tick();
      if (picked is ModelChannel) {
        final model = ref.read(agentChatDefaultsProvider(_id)).model;
        final all = ref.read(modelChannelsProvider).value;
        final target = ref.read(piChannelModelsProvider)?.endpointFor(model);
        if (all == null || target == null || target.channel.id != picked.id || !_defaultsCurrent(ticket, scope)) return;
        await openChannelForm(
          context,
          ref,
          all,
          channel: target.channel,
          focusPiModel: target.model,
          isCurrent: () => _defaultsCurrent(ticket, scope),
        );
        return;
      }
      if (picked is! String) return;
      await onPicked(picked.isEmpty ? null : picked);
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _defaultsBusy = false);
    }
  }

  Future<void> _pickModel(
    _SettingsTicket ticket,
    Object scope,
    Provider<Object> catalog,
    AgentChatDefaults shownDefaults,
    List<AgentOption> fallbackModels,
    String? preferredName,
  ) async {
    if (_operationBusy || _checkingNow || !_rowOwns(ticket)) return;
    final controller = ref.read(agentChatDefaultsProvider(_id).notifier);
    final l10n = context.l10n;
    setState(() => _defaultsBusy = true);
    try {
      final picked = await showAppSheet<_ModelPick>(
        context,
        isScrollControlled: true,
        builder: (sheet) => Consumer(
          builder: (_, sheetRef, _) {
            final sameHost = identical(scope, sheetRef.watch(modelSelectionScopeProvider));
            final source = sheetRef.watch(catalog);
            // The sheet stays live while the host refreshes its channels.
            // Bind the pick to the exact render, not the original settings row.
            final channels = sheetRef.watch(modelChannelsProvider);
            final shown = sameHost ? sheetRef.watch(agentChatDefaultsProvider(_id)).model : shownDefaults.model;
            void choose(String? id) {
              if (!sheet.mounted || ModalRoute.of(sheet)?.isCurrent != true) return;
              if (!identical(channels, sheetRef.read(modelChannelsProvider))) return;
              Navigator.pop(sheet, (id: id, shown: shown, source: source, channels: channels));
            }

            final models = sameHost ? sheetRef.watch(agentDefaultModelsProvider(_id)) : fallbackModels;
            return Padding(
              padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(sheet).bottom),
              child: SafeArea(
                top: false,
                child: SingleChildScrollView(
                  padding: const EdgeInsets.only(bottom: 20),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      SheetTitleBar(l10n.agentControlModel),
                      SheetGroup(
                        children: [
                          ListPageRow(
                            key: const ValueKey('agent-default-model-clear'),
                            title: l10n.commonDefault,
                            subtitle: preferredName ?? l10n.agentSettingsDefaultChoice(ticket.backend.label),
                            trailing: shown == null ? const SelectedMark() : null,
                            chevron: false,
                            onTap: () => choose(null),
                          ),
                        ],
                      ),
                      const SizedBox(height: 12),
                      Padding(
                        padding: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                        child: SessionModelPicker(
                          key: ValueKey(source),
                          agentCards: true,
                          models: models,
                          current: shown,
                          keyPrefix: 'agent-default-model-',
                          onPick: choose,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            );
          },
        ),
      );
      if (picked == null || picked.id == picked.shown || !mounted) return;
      if (!_defaultsCurrent(ticket, scope, shownChannels: picked.channels) ||
          !identical(picked.source, ref.read(catalog))) {
        return;
      }
      final latest = ref.read(agentChatDefaultsProvider(_id));
      final available = ref.read(agentDefaultModelsProvider(_id));
      if (latest.model != picked.shown || (picked.id != null && !available.any((m) => m.id == picked.id))) return;
      Feel.tick();
      await controller.pick(model: picked.id);
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _defaultsBusy = false);
    }
  }

  Provider<Object> catalogFor(String backend) =>
      agentModelScopeProvider((host: ref.read(activeHostProvider), backend: backend));

  Future<void> _pickEffort(
    _SettingsTicket ticket,
    Object scope,
    Provider<Object> catalog,
    Object revision,
    AgentChatDefaults defaults,
    List<AgentOption> efforts,
    String? automatic,
    PiEndpointModel? endpoint,
  ) => _pick(
    ticket: ticket,
    scope: scope,
    title: context.l10n.engineFieldReasoningEffort,
    options: efforts,
    automatic: automatic,
    thinkingChannel: endpoint?.reasoning == false ? endpoint?.channel : null,
    current: defaults.effort,
    labelOf: (o) => effortLabel(o.id, o.label),
    onPicked: (effort) async {
      if (!identical(revision, ref.read(catalog))) return;
      final latest = ref.read(agentChatDefaultsProvider(_id));
      if (latest.model != defaults.model || latest.effort != defaults.effort) return;
      final available = ref.read(agentDefaultEffortsProvider(_id));
      if (effort != null && !available.any((option) => option.id == effort)) return;
      await ref.read(agentChatDefaultsProvider(_id).notifier).pick(effort: effort);
    },
  );

  Future<void> _pickMode(_SettingsTicket ticket, Object scope, AgentChatDefaults defaults) => _pick(
    ticket: ticket,
    scope: scope,
    title: context.l10n.agentControlMode,
    options: defaults.modes,
    current: defaults.mode,
    labelOf: (o) => o.label,
    subtitleOf: (o) => agentModeSubtitle(context.l10n, _id, o),
    onPicked: (mode) async {
      if (agentModeIsBypass(mode) && !await confirmRisk(context, RiskNotices.fullAccess)) return;
      if (!_defaultsCurrent(ticket, scope)) return;
      await ref.read(agentChatDefaultsProvider(_id).notifier).pick(mode: mode);
    },
  );

  Future<void> _toggleCodex(_SettingsTicket ticket, bool value) async {
    if (_operationBusy || _checkingNow || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    setState(() {
      _codexBusy = true;
      _codexOptimistic = value;
    });
    try {
      final failure = await setAgentHostSettings(ref, codexExtendedContext: value, isCurrent: () => _owns(ticket));
      if (!_owns(ticket)) return;
      if (failure == null) {
        try {
          await ref.read(agentHostSettingsProvider.future);
        } catch (_) {
          // Keep the control usable if the follow-up refresh fails.
        }
      } else {
        _say(failure.isEmpty ? l10n.commonSaveFailedRetry : l10n.agentLimitsFailed(failure));
      }
    } finally {
      if (mounted && ticket.generation == _generation) {
        setState(() {
          _codexBusy = false;
          _codexOptimistic = null;
        });
      }
    }
  }

  String _defaultValue(
    L10n l10n,
    String? id,
    List<AgentOption> options,
    String Function(String id, String? label) name,
  ) => id == null ? l10n.commonDefault : name(id, options.where((o) => o.id == id).firstOrNull?.label);

  List<NativeRow> _defaultsRows(NativeSettingsData data, L10n l10n, _SettingsTicket ticket, bool checking) {
    final defaults = ref.watch(agentChatDefaultsProvider(_id));
    final channel = ref.watch(singleAgentChannelProvider(_id));
    final scopeModels = _id == 'acp:pi' ? ref.watch(piChannelModelsProvider) : null;
    final models = ref.watch(agentDefaultModelsProvider(_id));
    final efforts = ref.watch(agentDefaultEffortsProvider(_id));
    final agy = _id == 'acp:agy' ? ref.watch(agyCatalogProvider) : null;
    final choice = agy == null ? (model: defaults.model, effort: defaults.effort) : agyChoice(defaults, models);
    final unavailable =
        choice.model != null &&
        (scopeModels?.allows(choice.model!) == false ||
            (agy?.isLoading != true && !models.any((m) => m.id == choice.model)));
    final preferred = agy == null ? null : agyChoice(const AgentChatDefaults(), models).model;
    final preferredName = models.where((m) => m.id == preferred).firstOrNull?.label;
    final automaticEffort = agy != null && choice.model == 'gemini-helium' && efforts.any((e) => e.id == 'high')
        ? effortLabel('high')
        : null;
    final endpoint = scopeModels?.endpointFor(defaults.model);
    final showEffort = efforts.isNotEmpty || defaults.effort != null;
    if (agy == null &&
        channel == null &&
        !unavailable &&
        defaults.learned &&
        models.isEmpty &&
        defaults.modes.isEmpty &&
        !showEffort) {
      return const [];
    }
    final scope = ref.watch(modelSelectionScopeProvider);
    final catalogProvider = catalogFor(_id);
    final catalog = ref.watch(catalogProvider);
    final idle = !checking && !_operationBusy;
    final rows = <NativeRow>[];
    if (agy != null) {
      rows.add(
        data.entry(
          'agent-settings-new-chat-refresh',
          agy.hasError ? l10n.modelChannelsLoadFailed : l10n.sessionModelRefresh,
          AppIcons.refresh,
          idle || agy.isLoading
              ? null
              : () {
                  if (_rowOwns(ticket)) ref.invalidate(agyCatalogProvider);
                },
          detail: agy.isLoading ? l10n.commonInProgress : null,
        ),
      );
    }
    if (channel != null && models.isEmpty) {
      final ids = <String>{?channel.modelSlots['default'], ...channel.models, ...channel.modelSlots.values}.toList();
      rows.add({
        ...data.info(
          'agent-settings-new-chat-channel',
          '${l10n.agentSettingsChannels} · ${channel.name} (${ids.length})',
          ids.join(' · '),
        ),
        'selectable': true,
      });
    }
    if ((!defaults.learned || channel != null) && models.isEmpty) {
      rows.add({
        ...data.info(
          'agent-settings-new-chat-unknown',
          defaults.modes.isEmpty ? l10n.agentSettingsDefaultsUnknown : l10n.agentSettingsDefaultsUnknownModels,
          l10n.agentSettingsDefaultsLater,
        ),
        'icon': AppIcons.model.codePoint,
        'tint': DshColors.of(context).textTertiary.toARGB32(),
      });
    }
    if (models.isNotEmpty || unavailable) {
      rows.add(
        data.entry(
          'agent-settings-new-chat-model',
          l10n.agentControlModel,
          AppIcons.model,
          idle ? () => unawaited(_pickModel(ticket, scope, catalogProvider, defaults, models, preferredName)) : null,
          detail: unavailable
              ? l10n.sessionModelUnknown
              : _defaultValue(l10n, choice.model, models, (id, name) => name ?? agentShortModel(id) ?? id),
        ),
      );
    }
    if (showEffort) {
      rows.add({
        ...data.entry(
          'agent-settings-new-chat-effort',
          l10n.engineFieldReasoningEffort,
          AppIcons.generating,
          idle
              ? () => unawaited(
                  _pickEffort(ticket, scope, catalogProvider, catalog, defaults, efforts, automaticEffort, endpoint),
                )
              : null,
          detail: choice.effort != null && !efforts.any((e) => e.id == choice.effort)
              ? defaults.effort == null
                    ? l10n.commonDefault
                    : l10n.sessionModelUnknown
              : _defaultValue(l10n, choice.effort, efforts, effortLabel),
        ),
        'tint': Theme.of(context).colorScheme.onSurfaceVariant.toARGB32(),
      });
    }
    if (defaults.modes.isNotEmpty) {
      rows.add(
        data.entry(
          'agent-settings-new-chat-mode',
          l10n.agentControlMode,
          AppIcons.permissions,
          idle ? () => unawaited(_pickMode(ticket, scope, defaults)) : null,
          detail: _defaultValue(l10n, defaults.mode, defaults.modes, (id, name) => name ?? id),
        ),
      );
    }
    return [
      data.group('agent-settings-new-chat', l10n.agentSettingsDefaults, rows),
      data.group('agent-settings-new-chat-note', '', [
        data.info(
          'agent-settings-new-chat-hint',
          preferredName == null
              ? l10n.agentSettingsDefaultsHint(ticket.backend.label)
              : '${l10n.agentModelDefault} · $preferredName',
          '',
        ),
      ]),
    ];
  }

  List<NativeRow> _inventoryRows(NativeSettingsData data, L10n l10n, _SettingsTicket ticket, bool idle) {
    final async = ref.watch(agentInventoryProvider(_id));
    final inventory = async.asData?.value;
    if (async.hasError && !async.isLoading) {
      return [
        data.group('agent-settings-inventory', l10n.agentInventoryGroup, [
          {
            ...data.entry(
              'agent-settings-inventory-state',
              l10n.agentInventoryAll,
              AppIcons.pluginInventory,
              idle && !agentOpUnsupported(async.error)
                  ? () {
                      if (_rowOwns(ticket)) ref.invalidate(agentInventoryProvider(_id));
                    }
                  : null,
              detail: agentOpUnsupported(async.error) ? l10n.agentInventoryUpdateHost : l10n.agentInventoryFailed,
            ),
            'tint': DshColors.of(context).textTertiary.toARGB32(),
          },
        ]),
      ];
    }
    if (!async.isLoading && inventory == null) {
      return [
        data.group('agent-settings-inventory', l10n.agentInventoryGroup, [
          {
            ...data.info('agent-settings-inventory-state', l10n.agentInventoryAll, l10n.agentInventoryLater),
            'icon': AppIcons.pluginInventory.codePoint,
            'tint': DshColors.of(context).textTertiary.toARGB32(),
          },
        ]),
      ];
    }
    final genericAcp = _id.startsWith('acp:');
    String? count(int? n) => switch (n) {
      null => null,
      0 => l10n.agentInventoryNone,
      final n => l10n.agentInventoryCount(n),
    };
    return [
      data.group('agent-settings-inventory', l10n.agentInventoryGroup, [
        data.entry(
          'agent-settings-inventory-mcp',
          l10n.agentInventoryMcp,
          AppIcons.pluginInventory,
          idle ? () => unawaited(_open(ticket, AgentInventoryPage.route(_id, AgentInventoryPart.mcp))) : null,
          detail: genericAcp ? l10n.agentInventoryMcpClientOnly : count(inventory?.mcpServers.length),
        ),
        data.entry(
          'agent-settings-inventory-skills',
          l10n.agentInventorySkills,
          AppIcons.skill,
          idle ? () => unawaited(_open(ticket, AgentInventoryPage.route(_id, AgentInventoryPart.skills))) : null,
          detail: genericAcp
              ? l10n.agentInventoryCliManaged
              : count(inventory == null ? null : inventory.skills.length + inventory.subagents.length),
        ),
        data.entry(
          'agent-settings-instructions',
          l10n.agentInventoryInstructions,
          AppIcons.instructions,
          idle ? () => unawaited(_open(ticket, AgentInventoryPage.route(_id, AgentInventoryPart.instructions))) : null,
          detail: genericAcp
              ? l10n.agentInventoryCliManaged
              : count(inventory?.instructionFiles.where((f) => f.exists).length),
        ),
      ]),
    ];
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final snapshot = ref.watch(agentBackendsProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final generation = _generation;
    final backend = snapshot.value?.backends.where((b) => b.id == _id).firstOrNull;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    if (backend == null) {
      if (connection == null) {
        groups.add(data.group('agent-settings-state', '', [nativeOfflineRow(ref, data)]));
      } else if (snapshot.isLoading) {
        groups.add(
          data.group('agent-settings-state', '', [data.info('agent-settings-loading', l10n.agentBackendDetecting, '')]),
        );
      } else if (snapshot.hasError) {
        groups.add(
          data.group('agent-settings-state', '', [
            data.info(
              'agent-settings-error',
              l10n.agentBackendDetectFailed,
              featureErrorText(l10n.agentBackendDetectFailed, snapshot.error!),
            ),
            data.link('agent-settings-retry', l10n.commonRetry, () {
              if (mounted &&
                  generation == _generation &&
                  host == ref.read(activeHostProvider) &&
                  identical(connection, ref.read(activeConnectionProvider).value)) {
                ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _id);
              }
            }),
          ]),
        );
      } else {
        groups.add(
          data.group('agent-settings-state', '', [
            {
              ...data.info(
                'agent-settings-gone',
                snapshot.value == null ? l10n.agentSettingsUnavailable : l10n.agentSettingsGone,
                '',
              ),
              'icon': AppIcons.unsupported.codePoint,
            },
          ]),
        );
      }
      return NativeSettingsPage(
        title: l10n.agentSettingsTitle,
        data: data,
        groups: groups,
        scope: (snapshot, host, connection, generation),
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final keys = agentTakesKeys(_id) ? ref.watch(agentApiKeysProvider(_id)) : null;
    final signIn = agentSignInSummary(l10n, backend, keys: keys?.value);
    final progress = ref.watch(agentInstallsProvider)[_id];
    final installing = progress != null;
    final removing = ref.watch(agentUninstallsProvider).contains(_id);
    final channels = ref.watch(modelChannelsProvider);
    final current = ref.watch(agentBackendChoiceProvider) == _id;
    final availability = ref.watch(disabledAgentBackendsProvider);
    final disabled = availability.value?.contains(_id) ?? false;
    final verified = backend.installed && !backend.unchecked && !agentDetectionTimedOut(backend);
    final canDisable = verified && !snapshot.hasError && _id != acpDshBackendId && _id != 'dsh';
    final checking = snapshot.isLoading || snapshot.hasError || installing || removing;
    final idle = !checking && _busy.isEmpty && !_defaultsBusy && !_codexBusy;
    final ticket = _ticket(
      backends: snapshot,
      backend: backend,
      keys: keys,
      channels: channels,
      availability: availability,
      choice: ref.read(agentBackendChoiceProvider),
      defaults: verified ? ref.read(agentChatDefaultsProvider(_id)) : null,
    );
    final (tone, state) = snapshot.hasError
        ? (StatusTone.warn, l10n.agentBackendDetectFailed)
        : snapshot.isLoading
        ? (StatusTone.busy, l10n.agentBackendDetecting)
        : agentBackendStatus(l10n, backend, installing: installing);
    final statusDetail = [
      if (backend.version case final version?) version,
      if (backend.acp) l10n.agentBackendAcp,
    ].join(' · ');
    final statusColor = StatusDot.colorFor(context, tone).toARGB32();
    final canUse = verified && !disabled && idle;
    final useRow = current
        ? data.info('agent-settings-use', l10n.agentsInUse, state)
        : data.link('agent-settings-use', l10n.agentsUse, canUse ? () => unawaited(_use(ticket)) : null, detail: state);
    groups.add(
      data.group('agent-settings-state-group', '', [
        {
          ...data.info('agent-settings-state', state, statusDetail),
          'icon': AppIcons.engine.codePoint,
          'tint': statusColor,
        },
        if (current)
          {...useRow, 'icon': AppIcons.selected.codePoint, 'tint': statusColor}
        else
          {...useRow, 'icon': AppIcons.chat.codePoint},
      ]),
    );

    if (canDisable) {
      groups.add(
        data.group('agent-settings-enabled-group', '', [
          {
            ...data.switchRow(
              'agent-settings-enabled',
              l10n.engineFieldEnabled,
              _busy.contains('enabled') ? l10n.commonInProgress : '',
              !disabled,
              canDisable && !checking && !availability.isLoading && idle ? (value) => _setEnabled(ticket, value) : null,
            ),
            'awaitConfirmation': true,
            'icon': AppIcons.configure.codePoint,
          },
        ]),
      );
    }
    if (snapshot.hasError) {
      groups.add(
        data.group('agent-settings-error-group', '', [
          data.info(
            'agent-settings-error',
            l10n.agentBackendDetectFailed,
            featureErrorText(l10n.agentBackendDetectFailed, snapshot.error!),
          ),
          data.link('agent-settings-retry', l10n.commonRetry, () {
            if (_owns(ticket) && identical(ticket.backends, ref.read(agentBackendsProvider))) {
              ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _id);
            }
          }),
        ]),
      );
    }
    groups.add(
      data.group('agent-settings-detect-group', '', [
        data.entry(
          'agent-settings-detect',
          snapshot.isLoading ? l10n.agentBackendDetecting : l10n.agentCheckAgain,
          AppIcons.refresh,
          snapshot.isLoading || installing || removing || _operationBusy ? null : () => unawaited(_detect(ticket)),
        ),
      ]),
    );

    if (_id == 'acp:pi' && backend.canUninstall && !backend.stale && !backend.unchecked) {
      groups.add(
        data.group('agent-settings-repair-group', '', [
          data.entry(
            'agent-settings-repair',
            installing ? state : l10n.agentRepairInstall,
            AppIcons.refresh,
            checking || _operationBusy ? null : () => unawaited(_install(ticket)),
            detail: installing && progress.isNotEmpty ? progress : l10n.agentRepairPiHint,
          ),
        ]),
      );
    }
    if (backend.canUninstall) {
      groups.add(
        data.group('agent-settings-uninstall-group', '', [
          data.entry(
            'agent-settings-uninstall',
            l10n.agentUninstallTitle,
            AppIcons.delete,
            installing || removing || _operationBusy ? null : () => unawaited(_uninstall(ticket)),
            detail: removing || _busy.contains('uninstall') ? l10n.commonInProgress : null,
          ),
        ]),
      );
    } else if (backend.installed && _installable.contains(_id)) {
      groups.add(
        data.group('agent-settings-unmanaged-group', '', [
          data.info('agent-settings-unmanaged', l10n.agentUninstallUnmanaged, ''),
        ]),
      );
    }

    if (!backend.unchecked && !backend.installed) {
      final timedOut = agentDetectionTimedOut(backend);
      final canInstall = backend.installVersion != null;
      if (canInstall && !timedOut && !(_id == 'acp:pi' && backend.canUninstall)) {
        groups.add(
          data.group('agent-settings-install-group', '', [
            data.entry(
              'agent-settings-install',
              installing ? state : l10n.agentSettingsInstall,
              AppIcons.download,
              checking || _operationBusy ? null : () => unawaited(_install(ticket)),
              detail: installing && progress.isNotEmpty ? progress : l10n.agentsInstallHint(backend.label),
            ),
          ]),
        );
      } else if (!timedOut && !canInstall) {
        groups.add(
          data.group('agent-settings-install-help', '', [
            data.info('agent-settings-install-manual', l10n.agentBackendHowToInstall(backend.label), ''),
          ]),
        );
        if (terminalAgentSetup[_id] case final setup?) {
          groups.add(
            data.group('agent-settings-install-command-group', '', [
              data.entry(
                'agent-settings-install-command',
                l10n.agentManualSetup,
                AppIcons.command,
                checking || _operationBusy ? null : () => unawaited(_showManualSetup(ticket, setup.install)),
                detail: setup.install,
              ),
            ]),
          );
        } else if (backend.hint?.trim() case final hint? when hint.isNotEmpty) {
          groups.add(
            data.group('agent-settings-install-hint-group', '', [data.info('agent-settings-install-hint', hint, '')]),
          );
        }
      }
      if (timedOut) {
        groups.add(
          data.group('agent-settings-timeout-group', '', [
            data.info('agent-settings-timeout', l10n.agentDetectionTimeoutHint, ''),
            if (terminalAgentSetup[_id] case final setup?)
              data.entry(
                'agent-settings-manual-setup',
                l10n.agentManualSetup,
                AppIcons.command,
                checking || _operationBusy ? null : () => unawaited(_showManualSetup(ticket, setup.install)),
                detail: l10n.agentManualSetupHint,
              ),
          ]),
        );
      }
      if (!timedOut) {
        groups.add(
          data.group('agent-settings-after-install-group', '', [
            data.info('agent-settings-after-install', l10n.agentsAfterInstall, ''),
          ]),
        );
      }
    } else if (verified) {
      final authRows = <NativeRow>[
        data.entry(
          'agent-settings-sign-in',
          l10n.agentSettingsSignIn,
          AppIcons.account,
          idle ? () => unawaited(_open(ticket, AgentSignInPage.route(_id))) : null,
          detail: signIn.text,
        ),
      ];
      authRows[0]['tint'] = StatusDot.colorFor(context, signIn.tone).toARGB32();
      final target = channels.value?.targets.where((target) => target.backend == _id).firstOrNull;
      final keyHint = agentApiKeyHint(l10n, _id);
      if (target != null) {
        final used = [
          for (final channel in channels.value!.channels)
            if (channel.uses.contains(_id)) channel.name,
        ];
        authRows.add(
          data.entry(
            'agent-settings-channels',
            l10n.agentSettingsChannels,
            AppIcons.apiKey,
            idle ? () => unawaited(_open(ticket, ModelChannelsPage.route(_id))) : null,
            detail: !target.many
                ? agentRouteLabel(l10n, backend.activeChannel)
                : used.isEmpty
                ? keyHint
                : used.join('、'),
          ),
        );
      } else if (agentTakesKeys(_id)) {
        final saved = keys?.value;
        authRows.add(
          data.entry(
            'agent-settings-keys',
            l10n.agentSettingsApi,
            AppIcons.apiKey,
            idle ? () => unawaited(_open(ticket, AgentApiKeysPage.route(_id))) : null,
            detail: saved == null || saved.keys.isEmpty ? keyHint : l10n.agentSettingsKeysSaved(saved.keys.length),
          ),
        );
      } else if (agentSignsInPerService(_id)) {
        authRows.add(
          data.entry(
            'agent-settings-keys',
            l10n.agentProvidersCustom,
            AppIcons.link,
            idle ? () => unawaited(_open(ticket, AgentApiKeysPage.route(_id))) : null,
            detail: l10n.agentProvidersCustomHint,
          ),
        );
      }
      groups.add(data.group('agent-settings-sign-in-group', l10n.agentSettingsSignInGroup, authRows));
      groups.addAll(_defaultsRows(data, l10n, ticket, checking));

      if (_id == 'codex') {
        final settings = ref.watch(agentHostSettingsProvider).value;
        final value = _codexOptimistic ?? settings?.codexExtendedContext;
        if (value != null) {
          groups.add(
            data.group('agent-settings-codex-context-group', '', [
              {
                ...data.switchRow(
                  'codex-extended-context',
                  l10n.agentCodexExtendedContextTitle,
                  _codexBusy ? l10n.commonInProgress : '',
                  value,
                  idle ? (next) => _toggleCodex(ticket, next) : null,
                ),
                'awaitConfirmation': true,
                'icon': AppIcons.modes.codePoint,
              },
            ]),
          );
          groups.add(
            data.group('agent-settings-codex-context-note', '', [
              data.info('agent-settings-codex-context-hint', l10n.agentCodexExtendedContextHint, ''),
            ]),
          );
        }
      }

      groups.addAll(_inventoryRows(data, l10n, ticket, idle));
      final versionRows = <NativeRow>[
        {
          ...data.info('agent-settings-version', l10n.commonVersion, backend.version ?? '—'),
          'icon': AppIcons.info.codePoint,
        },
      ];
      if (_installable.contains(_id) && (installing || backend.stale)) {
        versionRows.add(
          data.entry(
            'agent-settings-update',
            installing ? l10n.agentSettingsUpdating : l10n.agentSettingsUpdate,
            AppIcons.refresh,
            checking || _operationBusy ? null : () => unawaited(_install(ticket)),
            detail: installing && progress.isNotEmpty ? progress : l10n.agentSettingsUpdateHint,
          ),
        );
      }
      groups.add(data.group('agent-settings-version-group', '', versionRows));
    }

    if (_id.startsWith('acp:custom-')) {
      groups.add(
        data.group('agent-settings-custom-group', '', [
          data.entry(
            'agent-settings-custom',
            l10n.agentCustomTitle,
            AppIcons.configure,
            idle ? () => unawaited(_open(ticket, AgentCustomAgentsPage.route())) : null,
            detail: l10n.agentCustomEntryHint,
          ),
        ]),
      );
    }

    return NativeSettingsPage(
      title: backend.label,
      subtitle: [state, ?backend.version, if (backend.acp) l10n.agentBackendAcp].join(' · '),
      data: data,
      groups: groups,
      scope: (
        host,
        connection,
        snapshot,
        backend,
        keys,
        channels,
        availability,
        current,
        progress,
        removing,
        _generation,
        _busy.join('|'),
        _defaultsBusy,
        _codexBusy,
        _codexOptimistic,
      ),
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
