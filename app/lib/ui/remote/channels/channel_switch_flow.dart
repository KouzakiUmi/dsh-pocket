// A gateway can switch live sessions in place. For other routes, obtain
// the user's decision before changing the host or clearing model defaults.
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_channel_switch.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/app_dialog.dart';
import '../agent_live_card.dart' show confirmEndAgentSessions;

/// False when the switch failed or either dialog was dismissed.
Future<bool> switchChannelWithNotice(
  BuildContext context,
  WidgetRef ref, {
  required String backend,
  required String agentLabel,
  ModelChannel? channel,
  String? current,
}) async {
  final l10n = context.l10n;
  final messenger = ScaffoldMessenger.maybeOf(context);
  final name = channel?.name ?? l10n.channelOfficial;
  final host = ref.read(activeHostProvider);
  final client = ref.read(activeConnectionProvider).value?.client;
  bool here() =>
      context.mounted &&
      ref.read(activeHostProvider) == host &&
      identical(ref.read(activeConnectionProvider).value?.client, client) &&
      ModalRoute.of(context)?.isCurrent != false;
  void say(String text) {
    if (here()) messenger?.showSnackBar(SnackBar(content: Text(text)));
  }
  final ModelChannelUseResult result;
  var restart = false;
  List<AgentLiveSession> live;
  try {
    live = await agentLiveSessionsOf(ref, backend);
    if (!context.mounted || !here()) return false;
    final hot = channel?.transport == 'gateway' && backend != 'acp:pi' && live.every((s) => s.viaGateway == true);
    if (live.isNotEmpty && !hot) {
      final choice = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text(l10n.channelRestartTitle),
          content: Text(l10n.channelRestartBody(agentLabel, name)),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.channelRestartLater)),
            FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.channelRestartNow)),
          ],
        ),
      );
      if (choice == null || !context.mounted || !here()) return false;
      restart = choice;
      if (restart) {
        final working = live.any((s) => s.status == 'running');
        if (!await confirmEndAgentSessions(context, count: live.length, working: working) || !here()) return false;
        // A session may have restarted, or begun a turn while the dialog
        // was open. Never end an unconfirmed process or newly started turn.
        final fresh = await agentLiveSessionsOf(ref, backend);
        if (!here()) return false;
        live = [
          for (final s in fresh)
            if (live.any(
              (old) =>
                  old.key == s.key &&
                  old.startedAt == s.startedAt &&
                  (s.status != 'running' || (old.status == 'running' && old.turn == s.turn)),
            ))
              s,
        ];
      }
    }
    result = await switchAgentChannel(ref, backend: backend, channel: channel, current: current);
  } on DshException catch (error) {
    say(l10n.agentApiKeySwitchFailed(error.message));
    return false;
  }
  if (!here()) return false;
  Feel.finished();
  if (result.hotSwitched) {
    say(l10n.channelSwitchedHot(name));
  } else if (restart && result.restartRequired && live.isNotEmpty && here()) {
    final failure = await restartAgentSessions(ref, live);
    say(failure == null ? l10n.channelRestarted(name) : l10n.agentLiveEndFailed(failure));
  } else {
    say(l10n.channelSwitchedNewChats(name));
  }
  return true;
}
