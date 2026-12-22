import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'connection_state.dart';
import 'hosts_state.dart';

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
