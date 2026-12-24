import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agent_settings_state.dart' show agentOpUnsupported;
import '../../state/hive_state.dart';
import '../chat/session_model_picker.dart';
import '../common/app_sheet.dart';
import '../common/sheet_title_bar.dart';

/// A room can have several members using the same agent. Only the member's
/// own connected host and exact room/seat binding identify a live session.
typedef HiveModelTarget = ({DshClient client, String node, String key});

HiveModelTarget? hiveModelTarget(HiveModel hive, String roomId, String seatId) {
  final room = hive.room(roomId);
  final seat = room?.view.seats[seatId];
  if (room == null || seat == null || seat.node.isEmpty || room.source.watch == null) return null;
  final hosts = hive.devices.where((source) => source.direct && source.view.id == seat.node);
  if (hosts.length != 1) return null;
  final source = hosts.single;
  final client = source.client;
  if (client == null || !client.canReachAgentBackends) return null;
  final sessions = source.view.sessions.where(
    (session) =>
        session.room == roomId &&
        session.seat == seatId &&
        session.agent == seat.agent &&
        session.key.startsWith('${seat.agent}/') &&
        session.key.length > seat.agent.length + 1,
  );
  if (sessions.length != 1) return null;
  return (client: client, node: seat.node, key: sessions.single.key);
}

Future<void> showHiveSeatModelSheet(BuildContext context, {required String roomId, required String seatId}) =>
    showAppSheet<void>(
      context,
      isScrollControlled: true,
      builder: (_) => Consumer(
        builder: (context, ref, _) {
          final hive = ref.watch(hiveProvider);
          final room = hive.room(roomId);
          final seat = room?.view.seats[seatId];
          final target = hiveModelTarget(hive, roomId, seatId);
          final member = seat == null ? seatId : hiveSeatName(seat);
          final cell = hive.who(room?.cells[seatId]);
          final dormant = cell != null && cell.device >= 0 && cell.session == null;
          return _MemberModels(
            key: ValueKey(target),
            target: target,
            member: member,
            dormant: dormant,
            // Recheck the binding even between a provider notification and the next frame.
            stillHere: () => hiveModelTarget(ref.read(hiveProvider), roomId, seatId) == target,
          );
        },
      ),
    );

/// The confirmed model belongs to the session. A route change must not
/// promote the new channel's default to the current selection.
class _MemberCatalog {
  _MemberCatalog(
    this.caps, {
    this.channelId,
    this.channelName,
    this.restart = false,
    Iterable<AgentOption>? directory,
  }) {
    final live = {
      for (final option in caps.models)
        if (option.id.isNotEmpty) option.id: option,
    };
    currentLabel = live[caps.model]?.label ?? caps.model;
    for (final option in directory ?? live.values) {
      final offered = live[option.id];
      if (!restart && offered != null) {
        choices[option.id] = offered;
      } else {
        unavailable.add(option);
      }
    }
  }

  final AgentSessionCapabilities caps;
  final String? channelId, channelName;
  final bool restart;
  late final String? currentLabel;
  final choices = <String, AgentOption>{};
  final unavailable = <AgentOption>[];
}

// Use the member's own connection, not the phone's current settings provider.
// The ACP session can retain its original model options after a channel switch.
Future<_MemberCatalog> _readCatalog(AgentChannel channel, String key) async {
  final caps = await channel.sessionCapabilities(key);
  const backend = 'acp:agy';
  if (!key.startsWith('$backend/')) return _MemberCatalog(caps);
  const timeout = Duration(seconds: 12);
  ModelChannels channels;
  try {
    channels = ModelChannels.fromJson(await channel.request('channels', {}, timeout: timeout));
  } on DshRemoteException catch (error) {
    if (agentOpUnsupported(error)) return _MemberCatalog(caps);
    rethrow;
  }
  final active = channels.targets.where((t) => t.backend == backend).firstOrNull?.active;
  final route = active == null ? channels.usedBy(backend) : channels.channels.where((c) => c.id == active).firstOrNull;
  if (active != null && route == null) throw const FormatException('Missing active AGY channel');
  final ids = <String>{?route?.modelSlots['default'], ...?route?.models}..removeWhere((id) => id.trim().isEmpty);
  final directory = <String, AgentOption>{for (final id in ids) id: AgentOption(id: id, label: id)};
  if (directory.isEmpty) {
    // An account or a channel without an explicit list can still have a new
    // CLI catalog. Do not borrow the last locally remembered agent defaults.
    try {
      final result = await channel.request('agy-models', {}, timeout: const Duration(seconds: 15));
      if (result case {'models': final List rows}) {
        final liveIds = caps.models.map((m) => m.id).toSet();
        for (final row in rows.whereType<Map>()) {
          final option = AgentOption.fromJson(row);
          if (option.id.trim().isEmpty) continue;
          // Legacy AGY sessions combine model and effort in one ACP option.
          // Only expose combined IDs actually offered by this session.
          final efforts = row['efforts'];
          if (!liveIds.contains(option.id) && efforts is List) {
            final combined = efforts.whereType<String>().map((level) => '${option.id}-$level').where(liveIds.contains);
            if (combined.isNotEmpty) {
              for (final id in combined) {
                directory[id] = AgentOption(id: id, label: id);
              }
              continue;
            }
          }
          directory[option.id] = option;
        }
      }
      if (directory.isEmpty) throw const FormatException('Missing AGY model catalog');
    } on DshRemoteException catch (error) {
      if (!agentOpUnsupported(error)) rethrow;
    }
  }
  final snapshot = AgentBackendsSnapshot.fromJson(
    await channel.request('list', {'only': const <String>[]}, timeout: timeout),
  );
  final live = snapshot.live.where((s) => s.key == key && s.backendId == backend).firstOrNull;
  if (live == null) throw const FormatException('AGY session no longer live');
  final restart =
      live.viaGateway != null &&
      (live.activeChannel?.id != route?.id || (route != null && live.viaGateway != (route.transport == 'gateway')));
  return _MemberCatalog(
    caps,
    channelId: route?.id,
    channelName: route?.name,
    restart: restart,
    directory: directory.isEmpty ? null : directory.values,
  );
}

typedef _ModelResult = ({_MemberCatalog? catalog, bool refused, bool unconfirmed});

/// Only pending RPCs outlive their sheet. A different client, node or session
/// never joins them and a later visit always fetches fresh capabilities.
typedef _MemberRequest = ({_MemberCatalog? previous, Future<_ModelResult> result});
final _memberRequests = Provider((_) => <HiveModelTarget, _MemberRequest>{});

Future<_ModelResult> _requestModels(
  HiveModelTarget target,
  String? pick,
  _MemberCatalog? previous,
  bool Function() canWrite,
) async {
  // Do not attach to the member's chat or depend on the original route still
  // being mounted when a write needs its readback.
  AgentChannel? channel;
  var accepted = false;
  try {
    channel = target.client.openAgentChannel();
    if (pick != null) {
      if (target.key.startsWith('acp:agy/')) {
        final fresh = await _readCatalog(channel, target.key);
        if (!canWrite() || fresh.channelId != previous?.channelId || !fresh.choices.containsKey(pick)) {
          return (catalog: fresh, refused: true, unconfirmed: false);
        }
        if (fresh.caps.model == pick) return (catalog: fresh, refused: false, unconfirmed: false);
      }
      accepted = await channel.setModel(target.key, pick);
    }
    final latest = await _readCatalog(channel, target.key);
    return (catalog: latest, refused: pick != null && !accepted, unconfirmed: accepted && latest.caps.model != pick);
  } catch (_) {
    return (
      catalog: pick != null && !accepted ? previous : null,
      refused: pick != null && !accepted,
      unconfirmed: accepted,
    );
  } finally {
    if (channel != null) unawaited(channel.dispose());
  }
}

class _MemberModels extends ConsumerStatefulWidget {
  const _MemberModels({
    super.key,
    required this.target,
    required this.member,
    required this.dormant,
    required this.stillHere,
  });
  final HiveModelTarget? target;
  final String member;
  final bool dormant;
  final bool Function() stillHere;

  @override
  ConsumerState<_MemberModels> createState() => _MemberModelsState();
}

class _MemberModelsState extends ConsumerState<_MemberModels> {
  _MemberCatalog? _catalog;
  bool _busy = false;
  bool _unconfirmed = false;
  bool _refused = false;

  @override
  void initState() {
    super.initState();
    if (widget.target != null) unawaited(_load());
  }

  Future<void> _load({String? pick}) async {
    final target = widget.target;
    if (target == null || _busy || !widget.stillHere()) return;
    if (pick != null && (_catalog?.caps.model == pick || _catalog?.choices.containsKey(pick) != true)) return;
    final pending = ref.read(_memberRequests);
    final request = pending.putIfAbsent(
      target,
      () => (
        previous: _catalog,
        result:
            _requestModels(
              target,
              pick,
              _catalog,
              () => mounted && widget.stillHere() && ModalRoute.of(context)?.isCurrent != false,
            ).whenComplete(() {
              pending.remove(target);
            }),
      ),
    );
    setState(() {
      _busy = true;
      _catalog = request.previous;
      _unconfirmed = _refused = false;
    });
    final result = await request.result;
    if (!mounted || !widget.stillHere()) return;
    setState(() {
      _busy = false;
      _catalog = result.catalog;
      _refused = result.refused;
      _unconfirmed = result.unconfirmed;
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final catalog = _catalog;
    final current = catalog?.caps.model;
    final label = current == null || current.isEmpty ? l10n.sessionModelUnknown : catalog?.currentLabel ?? current;
    final error = _refused
        ? l10n.stateChatModelSwitchFailed
        : _unconfirmed
        ? l10n.sessionModelMismatch
        : null;
    return SessionModelSheet(
      children: [
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            spacing: 12,
            children: [
              Text(widget.member, style: theme.textTheme.titleMedium),
              if (_busy) const LinearProgressIndicator(),
              if (error != null) Text(error, style: TextStyle(color: theme.colorScheme.error)),
              if (catalog == null && !_busy && error == null)
                Text(widget.dormant ? l10n.sessionModelDormant : l10n.sessionModelUnavailable),
              if (catalog != null) ...[
                Text(label, key: const ValueKey('seat-current-model'), style: theme.textTheme.titleSmall),
                if (catalog.channelName case final name?) Text('${l10n.agentSettingsChannels} · $name'),
                if (catalog.restart) Text(l10n.channelSavedRestartHint),
                if (catalog.choices.isEmpty && catalog.unavailable.isEmpty)
                  Text(l10n.agentModelOwn(widget.member))
                else if (catalog.choices.isNotEmpty) ...[
                  Text(l10n.sessionModelScope, style: theme.textTheme.bodySmall),
                  SessionModelPicker(
                    key: ValueKey(('available', catalog.channelId)),
                    models: catalog.choices.values.toList(growable: false),
                    current: current,
                    keyPrefix: 'seat-model-',
                    onPick: _busy
                        ? null
                        : (id) {
                            if (mounted && identical(catalog, _catalog)) unawaited(_load(pick: id));
                          },
                  ),
                ],
                if (catalog.unavailable.isNotEmpty) ...[
                  Text(l10n.remoteUnavailable, style: theme.textTheme.bodySmall),
                  // A disabled native picker cannot scroll. Leave these read-only
                  // rows in the sheet's scroll view, including long provider IDs.
                  for (final option in catalog.unavailable)
                    Text(
                      option.label,
                      key: ValueKey('seat-unavailable-${option.id}'),
                      style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                    ),
                ],
              ],
              if (widget.target != null)
                TextButton(onPressed: _busy ? null : () => unawaited(_load()), child: Text(l10n.sessionModelRefresh)),
            ],
          ),
        ),
      ],
    );
  }
}
