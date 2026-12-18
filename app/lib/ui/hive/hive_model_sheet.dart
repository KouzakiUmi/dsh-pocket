import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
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

typedef _ModelResult = ({AgentSessionCapabilities? caps, bool refused, bool unconfirmed});

/// Only pending RPCs outlive their sheet. A different client, node or session
/// never joins them and a later visit always fetches fresh capabilities.
typedef _MemberRequest = ({AgentSessionCapabilities? previous, Future<_ModelResult> result});
final _memberRequests = Provider((_) => <HiveModelTarget, _MemberRequest>{});

Future<_ModelResult> _requestModels(HiveModelTarget target, String? pick, AgentSessionCapabilities? previous) async {
  // Do not attach to the member's chat or depend on the original route still
  // being mounted when a write needs its readback.
  AgentChannel? channel;
  var accepted = false;
  try {
    channel = target.client.openAgentChannel();
    if (pick != null) {
      accepted = await channel.setModel(target.key, pick);
    }
    final latest = await channel.sessionCapabilities(target.key);
    return (caps: latest, refused: pick != null && !accepted, unconfirmed: accepted && latest.model != pick);
  } catch (_) {
    return (
      caps: pick != null && !accepted ? previous : null,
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
  AgentSessionCapabilities? _caps;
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
    if (pick != null && (_caps?.model == pick || !_caps!.models.any((m) => m.id == pick))) return;
    final pending = ref.read(_memberRequests);
    final request = pending.putIfAbsent(
      target,
      () => (
        previous: _caps,
        result: _requestModels(target, pick, _caps).whenComplete(() {
          pending.remove(target);
        }),
      ),
    );
    setState(() {
      _busy = true;
      _caps = request.previous;
      _unconfirmed = _refused = false;
    });
    final result = await request.result;
    if (!mounted || !widget.stillHere()) return;
    setState(() {
      _busy = false;
      _caps = result.caps;
      _refused = result.refused;
      _unconfirmed = result.unconfirmed;
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final caps = _caps;
    final current = caps?.model;
    final models = {
      for (final m in caps?.models ?? const <AgentOption>[])
        if (m.id.isNotEmpty) m.id: m,
    };
    final label = current == null || current.isEmpty ? l10n.sessionModelUnknown : models[current]?.label ?? current;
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
              if (caps == null && !_busy && error == null)
                Text(widget.dormant ? l10n.sessionModelDormant : l10n.sessionModelUnavailable),
              if (caps != null) ...[
                Text(label, key: const ValueKey('seat-current-model'), style: theme.textTheme.titleSmall),
                if (models.isEmpty)
                  Text(l10n.agentModelOwn(widget.member))
                else ...[
                  Text(l10n.sessionModelScope, style: theme.textTheme.bodySmall),
                  SessionModelPicker(
                    models: models.values.toList(growable: false),
                    current: current,
                    keyPrefix: 'seat-model-',
                    onPick: _busy ? null : (id) => unawaited(_load(pick: id)),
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
