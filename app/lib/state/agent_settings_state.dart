// An external agent's settings on the active Host, as its settings page shows
// them: the API keys the Host keeps for it, installing it again, and what new
// chats with it start with.
//
// New-chat defaults live on this phone, per Host and agent. Keep the last
// live catalog beside the picks. Pi can also offer configured endpoints
// before its first session opens.

import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/l10n.dart';
import 'agent_backend_state.dart';
import 'connection_state.dart';
import 'hosts_state.dart';
import 'model_channels_state.dart';
import 'pi_channel_models.dart';

/// A new identity for each visit, even if a reconnect brings back the
/// same host ID. Menus and forms keep this object locally.
class AgentSettingsTarget {
  AgentSettingsTarget(this.host, this.connection);
  final HostRef host;
  final HostConnection connection;
}

final agentSettingsTargetProvider = Provider.autoDispose<AgentSettingsTarget?>((ref) {
  final host = ref.watch(activeHostProvider);
  final connection = ref.watch(activeConnectionProvider.select((c) => c.value));
  if (connection == null ||
      connection.kind != host.kind ||
      (connection.hostId != null && connection.hostId != host.id)) {
    return null;
  }
  return AgentSettingsTarget(host, connection);
});

/// [backend]'s saved API keys on the active Host; null without a connection,
/// or from a Host that predates API keys.
final agentApiKeysProvider = FutureProvider.autoDispose.family<AgentApiKeys?, String>((ref, backend) async {
  final connection = ref.watch(agentSettingsTargetProvider)?.connection;
  if (connection == null) return null;
  final channel = connection.client.openAgentChannel();
  try {
    return await channel.apiKeys(backend);
  } on DshRemoteException catch (error) {
    if (error.code == 'agent-backends/unknown-op') return null;
    rethrow;
  } finally {
    unawaited(channel.dispose());
  }
}, retry: (_, _) => null);

/// An answer from a Host older than the op it was asked.
bool agentOpUnsupported(Object? error) =>
    error is DshRemoteException &&
    (error.code == 'agent-backends/unknown-op' || error.code == 'agent-backends/unsupported');

/// A session key can be reused on a different connection or when a chat
/// is opened again. Retire menus as well as reads on each such transition.
final agentInventoryOwnerProvider = Provider.autoDispose.family<Object?, String>((ref, backend) {
  if (ref.watch(agentSettingsTargetProvider) == null) return null;
  final session = ref.watch(
    agentChatProvider.select(
      (chat) => chat.backendId == backend && chat.connected && chat.session != null
          ? (chat.conversation, chat.session!.key)
          : null,
    ),
  );
  return session == null ? null : Object();
});

/// What the open conversation with [backend] has loaded (its MCP servers,
/// skills, subagents and instruction files); null without one. Fails with
/// [agentOpUnsupported] on an older Host.
final agentInventoryProvider = FutureProvider.autoDispose.family<AgentInventory?, String>((ref, backend) async {
  if (ref.watch(agentInventoryOwnerProvider(backend)) == null) return null;
  return ref.read(agentChatProvider.notifier).inventory();
}, retry: (_, _) => null);

/// Installs [backend] on the Host (again, when it is there already). [onLine]
/// gets the installer's latest output line. Null when it worked, else the
/// last thing it said; throws when the Host would not run it.
Future<String?> installAgentBackend(DshClient client, String backend, {required ValueChanged<String> onLine}) async {
  final channel = client.openAgentChannel();
  final progress = channel.installProgress.listen((update) {
    final line = update.text?.trim();
    if (update.backend == backend && line != null && line.isNotEmpty) onLine(line);
  });
  try {
    final result = await channel.installBackend(backend);
    return result.ok ? null : (result.tail.isEmpty ? '' : result.tail.last);
  } finally {
    unawaited(progress.cancel());
    unawaited(channel.dispose());
  }
}

/// What new chats with one agent start with; null picks leave it to the agent.
@immutable
class AgentChatDefaults {
  const AgentChatDefaults({
    this.model,
    this.mode,
    this.effort,
    this.loaded = false,
    this.learned = false,
    this.models = const [],
    this.modes = const [],
    this.efforts = const [],
    this.images = false,
    this.commands = const [],
  });

  factory AgentChatDefaults.fromJson(Object? json) {
    final map = json is Map ? json : const {};
    List<AgentOption> options(String name) => [
      for (final option in map[name] is List ? map[name] as List : const []) AgentOption.fromJson(option),
    ];
    String? pick(String name) => map[name] is String ? map[name] as String : null;
    return AgentChatDefaults(
      model: pick('model'),
      mode: pick('mode'),
      effort: pick('effort'),
      loaded: true,
      learned: map['learned'] == true,
      models: options('models'),
      modes: options('modes'),
      efforts: options('efforts'),
      images: map['images'] == true,
      commands: [
        for (final command in map['commands'] is List ? map['commands'] as List : const [])
          AgentCommand.fromJson(command),
      ],
    );
  }

  final String? model;
  final String? mode;
  final String? effort;

  /// True once local storage has been read (prevents syncing empty defaults before load).
  final bool loaded;

  /// A session has been open since these were first kept: empty choices then
  /// mean the agent offers none.
  final bool learned;
  final List<AgentOption> models;
  final List<AgentOption> modes;
  final List<AgentOption> efforts;

  /// The last session took pictures.
  final bool images;

  /// The agent's own "/" commands as its last session listed them, so they
  /// can be picked before the next one is running.
  final List<AgentCommand> commands;

  Map<String, Object?> toJson() {
    List<Map<String, Object?>> rows(List<AgentOption> options) => [
      for (final option in options) {'id': option.id, 'label': option.label, 'description': ?option.description},
    ];
    return {
      'model': ?model,
      'mode': ?mode,
      'effort': ?effort,
      'learned': learned,
      'models': rows(models),
      'modes': rows(modes),
      'efforts': rows(efforts),
      'images': images,
      'commands': [
        for (final command in commands)
          {'name': command.name, 'description': ?command.description, 'argumentHint': ?command.argumentHint},
      ],
    };
  }
}

/// Whether [mode] skips tool permission prompts.
bool agentModeIsBypass(String? mode) =>
    mode == 'bypassPermissions' || mode == 'full-access' || mode == 'danger-full-access';

/// The bypass permission mode id for [backendId], preferring any advertised
/// bypass option in [modes].
String agentBypassModeFor(String backendId, [List<AgentOption> modes = const []]) {
  for (final option in modes) {
    if (agentModeIsBypass(option.id)) return option.id;
  }
  return backendId == 'codex' ? 'full-access' : 'bypassPermissions';
}

/// The permission modes DSH, Claude, Codex and agy are known to offer, so one can
/// be picked for new chats before a session of theirs has listed its own.
List<AgentOption> agentKnownModes(String backend) {
  final l10n = appL10n;
  AgentOption mode(String id, String label) => AgentOption(id: id, label: label);
  return switch (backend) {
    'dsh' || 'acp:dsh' => [mode('default', l10n.commonDefault), mode('bypassPermissions', l10n.agentModeBypass)],
    'claude' => [
      mode('default', l10n.commonDefault),
      mode('acceptEdits', l10n.agentModeAcceptEdits),
      mode('plan', l10n.agentModePlan),
      mode('bypassPermissions', l10n.agentModeBypass),
    ],
    'codex' => [
      mode('read-only', l10n.agentModeReadOnly),
      mode('auto', l10n.agentModeAuto),
      mode('full-access', l10n.agentModeFullAccess),
    ],
    'acp:agy' => [
      mode('default', l10n.commonDefault),
      mode('accept-edits', l10n.agentModeAcceptEdits),
      mode('auto', l10n.agentModeAuto),
      mode('plan', l10n.agentModePlan),
      mode('bypassPermissions', l10n.agentModeBypass),
    ],
    _ => const [],
  };
}

String _defaultsKey(HostRef host, String backend) => 'agent_defaults.${host.kind.name}.${host.id}.$backend';

/// [backend]'s new-chat defaults on [host], read straight from storage (a
/// session opening cannot wait for a provider to load).
Future<AgentChatDefaults> readAgentChatDefaults(HostRef host, String backend) async {
  try {
    final stored = (await SharedPreferences.getInstance()).getString(_defaultsKey(host, backend));
    if (stored != null) {
      final defaults = AgentChatDefaults.fromJson(jsonDecode(stored));
      if (defaults.learned) return defaults;
      // Channel-backed picks can precede the first live session.
      return AgentChatDefaults(
        model: const {'acp:pi', 'acp:opencode', 'codex', 'acp:agy'}.contains(backend) ? defaults.model : null,
        effort: backend == 'acp:agy' || (backend == 'acp:pi' && defaults.model?.startsWith('dsh-go-') == true)
            ? defaults.effort
            : null,
        mode: defaults.mode,
        modes: agentKnownModes(backend),
        loaded: true,
      );
    }
  } catch (_) {}
  return AgentChatDefaults(modes: agentKnownModes(backend), loaded: true);
}

typedef AgentHostBackend = ({HostRef host, String backend});

/// Retire pending reads and picker callbacks on a successful provider change.
final agentModelScopeProvider = Provider.family<Object, AgentHostBackend>((_, _) => Object());

/// One agent's new-chat defaults on a specific Host.
class AgentHostDefaultsController extends Notifier<AgentChatDefaults> {
  AgentHostDefaultsController(this._arg);

  final AgentHostBackend _arg;

  @override
  AgentChatDefaults build() {
    unawaited(
      readAgentChatDefaults(_arg.host, _arg.backend).then((stored) {
        if (ref.mounted) state = stored;
      }),
    );
    return AgentChatDefaults(modes: agentKnownModes(_arg.backend));
  }

  /// A pick for new chats; null leaves that one to the agent.
  Future<void> pick({Object? model = _keep, Object? mode = _keep, Object? effort = _keep, PiEndpointModel? endpoint}) =>
      _update((d) {
        // Check inside the serialized update: an earlier effort write may
        // have been waiting when the model was picked.
        final nextEffort = identical(effort, _keep) ? d.effort : effort as String?;
        return AgentChatDefaults(
          model: identical(model, _keep) ? d.model : model as String?,
          mode: identical(mode, _keep) ? d.mode : mode as String?,
          effort: endpoint == null ? nextEffort : endpoint.compatibleEffort(nextEffort),
          loaded: true,
          learned: d.learned,
          models: d.models,
          modes: d.modes,
          efforts: d.efforts,
          images: d.images,
          commands: d.commands,
        );
      });

  /// The old catalog cannot be reused on another route. Pi has several
  /// simultaneous providers, so remove only the affected provider's rows.
  Future<void> resetModels({Set<String>? providers, Set<String> retained = const {}, Set<String> offOnly = const {}}) {
    ref.invalidate(agentModelScopeProvider(_arg));
    return _update((d) {
      bool affected(String id) => providers == null || providers.contains(id.split('/').first);
      final dropPick = (providers == null || (d.model != null && affected(d.model!))) && !retained.contains(d.model);
      final dropEffort = dropPick || (offOnly.contains(d.model) && d.effort != 'off');
      return AgentChatDefaults(
        loaded: true,
        learned: d.learned,
        model: dropPick ? null : d.model,
        effort: dropEffort ? null : d.effort,
        models: d.models.where((m) => !affected(m.id)).toList(),
        efforts: dropEffort ? const [] : d.efforts,
        mode: d.mode,
        modes: d.modes,
        commands: d.commands,
        images: d.images,
      );
    });
  }

  /// Keeps what an open session of this agent offers. A session that listed
  /// no commands (it may not have got to it yet) leaves the last list alone.
  Future<void> learn(AgentSessionCapabilities caps) => _update(
    (d) => AgentChatDefaults(
      model: d.model,
      mode: d.mode,
      effort: d.effort,
      loaded: true,
      learned: true,
      // ACP can announce the catalog after session creation. Keep the
      // last offered choices in settings only until that update arrives.
      models: _arg.backend.startsWith('acp:') && caps.models.isEmpty ? d.models : caps.models,
      modes: _arg.backend == 'acp:agy' && caps.modes.isEmpty ? d.modes : caps.modes,
      efforts: _arg.backend == 'acp:agy' && caps.models.isEmpty && caps.efforts.isEmpty ? d.efforts : caps.efforts,
      images: _arg.backend == 'acp:agy' && caps.models.isEmpty && !caps.images ? d.images : caps.images,
      commands: caps.commands.isEmpty ? d.commands : caps.commands,
    ),
  );

  /// The session's commands changed (a skill was added, the list arrived late).
  Future<void> learnCommands(List<AgentCommand> commands) => _update(
    (d) => AgentChatDefaults(
      model: d.model,
      mode: d.mode,
      effort: d.effort,
      loaded: true,
      learned: d.learned,
      models: d.models,
      modes: d.modes,
      efforts: d.efforts,
      images: d.images,
      commands: commands,
    ),
  );

  // A live session can publish its catalog while a pick is being saved.
  // Serialize the entire read/modify/write per (host, agent), so learning
  // commands or capabilities never writes a stale model back over a pick.
  Future<void> _writes = Future.value();

  /// A send immediately after dismissing the picker must see the queued pick.
  Future<AgentChatDefaults> forNewChat() async {
    await _writes;
    return readAgentChatDefaults(_arg.host, _arg.backend);
  }

  Future<void> _update(AgentChatDefaults Function(AgentChatDefaults) change) =>
      _writes = _writes.then((_) => _save(change));

  Future<void> _save(AgentChatDefaults Function(AgentChatDefaults) change) async {
    final next = change(await readAgentChatDefaults(_arg.host, _arg.backend));
    try {
      await (await SharedPreferences.getInstance()).setString(
        _defaultsKey(_arg.host, _arg.backend),
        jsonEncode(next.toJson()),
      );
    } catch (_) {}
    if (ref.mounted) state = next;
  }
}

final agentHostDefaultsProvider =
    NotifierProvider.family<AgentHostDefaultsController, AgentChatDefaults, AgentHostBackend>(
      AgentHostDefaultsController.new,
    );

/// One agent's new-chat defaults on the active Host.
class AgentChatDefaultsController extends Notifier<AgentChatDefaults> {
  AgentChatDefaultsController(this._backend);

  final String _backend;
  late HostRef _host;

  @override
  AgentChatDefaults build() {
    _host = ref.watch(activeHostProvider);
    return ref.watch(agentHostDefaultsProvider((host: _host, backend: _backend)));
  }

  /// A pick for new chats; null leaves that one to the agent.
  Future<void> pick({Object? model = _keep, Object? mode = _keep, Object? effort = _keep}) {
    final endpoint = _backend == 'acp:pi' && model is String && model.startsWith('dsh-go-')
        ? ref.read(piChannelModelsProvider)?.endpointFor(model)
        : null;
    return ref
        .read(agentHostDefaultsProvider((host: _host, backend: _backend)).notifier)
        .pick(model: model, mode: mode, effort: effort, endpoint: endpoint);
  }

  /// Keeps what an open session of this agent offers. A session that listed
  /// no commands (it may not have got to it yet) leaves the last list alone.
  Future<void> learn(AgentSessionCapabilities caps) =>
      ref.read(agentHostDefaultsProvider((host: _host, backend: _backend)).notifier).learn(caps);

  /// The session's commands changed (a skill was added, the list arrived late).
  Future<void> learnCommands(List<AgentCommand> commands) =>
      ref.read(agentHostDefaultsProvider((host: _host, backend: _backend)).notifier).learnCommands(commands);
}

const _keep = Object();

final agentChatDefaultsProvider = NotifierProvider.family<AgentChatDefaultsController, AgentChatDefaults, String>(
  AgentChatDefaultsController.new,
);

/// New Pi chats combine the last live catalog with the active Host's
/// configured endpoints. Do not persist this projection as an ACP response.
final piDefaultModelsProvider = Provider.autoDispose<List<AgentOption>>((ref) {
  final learned = ref.watch(agentChatDefaultsProvider('acp:pi').select((d) => d.models));
  return ref.watch(piChannelModelsProvider)?.forNewChat(learned) ?? learned;
});

final piDefaultEffortsProvider = Provider.autoDispose<List<AgentOption>>((ref) {
  final defaults = ref.watch(agentChatDefaultsProvider('acp:pi'));
  return ref.watch(piChannelModelsProvider)?.defaultEfforts(defaults.model, defaults.efforts) ?? defaults.efforts;
});

/// The channel reports upstream names. Only some adapters expose those
/// names as selectable session IDs (Claude, for example, selects tiers).
final singleAgentChannelProvider = Provider.autoDispose.family<ModelChannel?, String>((ref, backend) {
  if (backend == 'acp:pi' || backend == 'acp:dsh' || backend.isEmpty) return null;
  final channels = ref.watch(modelChannelsProvider).value;
  if (channels == null) return null;
  final active = channels.targets.where((target) => target.backend == backend).firstOrNull?.active;
  return active == null ? channels.usedBy(backend) : channels.channels.where((c) => c.id == active).firstOrNull;
});

/// Only project IDs the Host writes to the agent's configuration. A live
/// process must still advertise an option before we can switch to it.
final configuredAgentModelsProvider = Provider.autoDispose.family<List<AgentOption>, String>((ref, backend) {
  if (backend == 'acp:pi') return ref.watch(piChannelModelsProvider)?.forNewChat(const []) ?? const [];
  if (backend != 'codex' && backend != 'acp:opencode') return const [];
  final channel = ref.watch(singleAgentChannelProvider(backend));
  if (channel == null) return const [];
  final ids = {if (backend == 'codex' || channel.models.isEmpty) ?channel.modelSlots['default'], ...channel.models};
  final prefix = backend == 'acp:opencode' ? 'dsh-go-${channel.id}/' : '';
  return [
    for (final id in ids)
      if (id.trim().isNotEmpty) AgentOption(id: '$prefix$id', label: '$id (${channel.name})'),
  ];
});

typedef AgyCatalog = ({List<AgentOption> models, Map<String, List<AgentOption>> efforts});

/// Only queried while showing new-chat choices. Never write CLI rows over
/// live ACP capabilities, which may use the legacy combined IDs.
final agyCatalogProvider = FutureProvider.autoDispose<AgyCatalog?>((ref) async {
  final target = ref.watch(agentSettingsTargetProvider);
  if (target == null) return null;
  ref.watch(agentModelScopeProvider((host: target.host, backend: 'acp:agy')));
  final channel = target.connection.client.openAgentChannel();
  try {
    final reply = await channel.request('agy-models', {}, timeout: const Duration(seconds: 15));
    if (reply case {'models': final List rows}) {
      final models = <AgentOption>[];
      final efforts = <String, List<AgentOption>>{};
      for (final row in rows.whereType<Map>()) {
        final model = AgentOption.fromJson(row);
        if (model.id.isEmpty || efforts.containsKey(model.id)) continue;
        models.add(model);
        final levels = row['efforts'];
        efforts[model.id] = [
          for (final id in const ['low', 'medium', 'high', 'xhigh'])
            if (levels is List && levels.contains(id)) AgentOption(id: id, label: id),
        ];
      }
      if (models.isNotEmpty) return (models: models, efforts: efforts);
    }
    throw const FormatException('Missing agy catalog');
  } on DshRemoteException catch (error) {
    if (agentOpUnsupported(error)) return null;
    rethrow;
  } finally {
    unawaited(channel.dispose());
  }
}, retry: (_, _) => null);

/// Project a saved choice onto the protocol advertised by this particular
/// session. A missing Helium leaves the CLI's own default alone.
({String? model, String? effort}) agyChoice(AgentChatDefaults defaults, List<AgentOption> models) {
  final saved = defaults.model;
  final suffix = saved == null ? null : RegExp(r'-(low|medium|high|xhigh)$').firstMatch(saved);
  final base = suffix == null ? saved ?? 'gemini-helium' : saved!.substring(0, suffix.start);
  final effort = defaults.effort ?? suffix?.group(1) ?? (base == 'gemini-helium' ? 'high' : null);
  bool offers(String id) => models.any((m) => m.id == id);
  if (offers(base)) return (model: base, effort: effort);
  final combined = '$base-${effort ?? 'high'}';
  if (offers(combined)) return (model: combined, effort: null);
  return (model: saved, effort: defaults.effort);
}

final agentDefaultModelsProvider = Provider.autoDispose.family<List<AgentOption>, String>((ref, backend) {
  if (backend == 'acp:pi') return ref.watch(piDefaultModelsProvider);
  if (backend == 'acp:agy') {
    final catalog = ref.watch(agyCatalogProvider);
    if (catalog.asData?.value case final rows?) return rows.models;
    if (catalog.isLoading) return const [];
  }
  final configured = ref.watch(configuredAgentModelsProvider(backend));
  if (configured.isNotEmpty) return configured;
  final learned = ref.watch(agentChatDefaultsProvider(backend).select((d) => d.models));
  if (backend == 'acp:opencode' && ref.watch(modelChannelsProvider).value != null) {
    return learned.where((m) => !m.id.startsWith('dsh-go-')).toList(growable: false);
  }
  return learned;
});

final agentDefaultEffortsProvider = Provider.autoDispose.family<List<AgentOption>, String>((ref, backend) {
  if (backend == 'acp:pi') return ref.watch(piDefaultEffortsProvider);
  final defaults = ref.watch(agentChatDefaultsProvider(backend));
  if (backend == 'acp:agy') {
    final catalog = ref.watch(agyCatalogProvider);
    if (catalog.asData?.value case final rows?) {
      return rows.efforts[agyChoice(defaults, rows.models).model] ?? const [];
    }
    if (catalog.isLoading) return const [];
  }
  return defaults.efforts;
});

/// What the chat's model, thinking-depth and mode controls show and offer: the
/// open session's own, or before one opens, what a new chat will start on (the
/// new-chat defaults, among the choices the agent's last session offered).
/// An asleep saved conversation shows its own pending/last mode rather than
/// borrowing new-chat defaults.
/// [unknown]: no session of this agent has been seen, so there is nothing to
/// offer yet for models/efforts.
final agentChatControlsProvider = Provider<({AgentChatView view, bool unknown})>((ref) {
  final view = ref.watch(agentChatProvider);
  if (view.started) return (view: view, unknown: false);
  final defaults = ref.watch(agentChatDefaultsProvider(view.backendId));
  final modes = defaults.modes.isNotEmpty ? defaults.modes : agentKnownModes(view.backendId);
  final models = view.saved != null ? view.capabilities.models : ref.watch(agentDefaultModelsProvider(view.backendId));
  final choice = view.saved == null && view.backendId == 'acp:agy'
      ? agyChoice(defaults, models)
      : (model: defaults.model, effort: defaults.effort);
  final efforts = view.saved != null
      ? view.capabilities.efforts
      : ref.watch(agentDefaultEffortsProvider(view.backendId));
  return (
    view: view.withCapabilities(
      AgentSessionCapabilities(
        model: view.saved == null ? choice.model : view.capabilities.model,
        models: models,
        mode: view.saved != null ? (view.pendingMode ?? view.transcript.mode) : defaults.mode,
        modes: modes,
        effort: view.saved != null
            ? view.capabilities.effort
            : view.backendId == 'acp:agy' && !efforts.any((e) => e.id == choice.effort)
            ? null
            : choice.effort,
        efforts: efforts,
      ),
    ),
    unknown: !defaults.learned && models.isEmpty,
  );
});

/// Picks [model] for the open session, or before one opens, for new chats
/// (applied when the session opens).
Future<void> pickAgentModel(WidgetRef ref, String model) {
  final view = ref.read(agentChatProvider);
  if (view.started) return ref.read(agentChatProvider.notifier).setModel(model);
  if (view.saved != null || view.opening) return Future.value();
  return ref.read(agentChatDefaultsProvider(view.backendId).notifier).pick(model: model);
}

/// As [pickAgentModel], for the thinking depth (null: the agent's own).
Future<void> pickAgentEffort(WidgetRef ref, String? effort) {
  final view = ref.read(agentChatProvider);
  if (view.started) return ref.read(agentChatProvider.notifier).setEffort(effort);
  if (view.saved != null || view.opening) return Future.value();
  return ref.read(agentChatDefaultsProvider(view.backendId).notifier).pick(effort: effort);
}

/// Picks the permission mode: switches a live session (returning an error
/// message on failure), stores a per-conversation pending mode on an asleep
/// chat without changing new-chat defaults, or updates new-chat defaults on a
/// fresh chat.
Future<String?> pickAgentMode(WidgetRef ref, String mode) async {
  final view = ref.read(agentChatProvider);
  if (view.started) return ref.read(agentChatProvider.notifier).setMode(mode);
  if (view.saved != null) {
    ref.read(agentChatProvider.notifier).setPendingMode(mode);
    return null;
  }
  await ref.read(agentChatDefaultsProvider(view.backendId).notifier).pick(mode: mode);
  return null;
}
