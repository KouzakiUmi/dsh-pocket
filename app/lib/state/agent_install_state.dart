// Agent installs running on the active Host. Kept here rather than in a page
// so an install outlives the sheet or page that started it (agy is a 100 MB
// download) and every surface listing the agent shows the same progress.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/l10n.dart';
import 'agent_backend_state.dart';
import 'agent_settings_state.dart';
import 'connection_state.dart';
import 'hosts_state.dart';
import 'model_channels_state.dart';

/// By backend id: the installer's latest line, '' before its first.
class AgentInstalls extends Notifier<Map<String, String>> {
  /// The Host these installs run on; one started on another Host no longer
  /// reports here.
  Object _host = Object();

  @override
  Map<String, String> build() {
    ref.watch(activeHostProvider);
    // A reconnect retires the old channel's progress and completion, including
    // an A->B->A round trip that lands on the same client object again.
    ref.watch(activeConnectionProvider);
    _host = Object();
    return const {};
  }

  /// Installs [backend] and looks for it again. Null when it is there
  /// afterwards, else what went wrong in a line ('' when the Host gave none).
  /// A second call while one runs returns null at once.
  Future<String?> install(AgentBackendInfo backend) async {
    final connection = ref.read(activeConnectionProvider).value;
    if (connection == null || state.containsKey(backend.id)) return null;
    final host = _host;
    bool current() =>
        ref.mounted && identical(host, _host) && identical(connection, ref.read(activeConnectionProvider).value);
    void put(String? line) {
      if (!ref.mounted || !identical(host, _host)) return;
      state = line == null ? ({...state}..remove(backend.id)) : {...state, backend.id: line};
    }

    put('');
    String? failure;
    try {
      failure = await installAgentBackend(connection.client, backend.id, onLine: put);
    } catch (error) {
      failure = switch (error) {
        DshRemoteException(code: 'agent-backends/unsupported') => appL10n.agentSettingsUpdateUnsupported(backend.label),
        TimeoutException() ||
        DshTransportException(message: 'agent channel: install timed out') => appL10n.agentOpenTimeout,
        DshException(:final message) => message,
        _ => '$error',
      };
    }
    put(null);
    if (current()) {
      ref.invalidate(modelChannelsProvider);
      ref.read(agentBackendsRefreshProvider.notifier).refresh(include: backend.id);
    }
    return failure;
  }
}

final agentInstallsProvider = NotifierProvider<AgentInstalls, Map<String, String>>(AgentInstalls.new);

/// Mirrors only removals initiated on the current connection.
class AgentUninstalls extends Notifier<Set<String>> {
  Object _host = Object();

  @override
  Set<String> build() {
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    _host = Object();
    return const {};
  }

  Future<void> uninstall(String backend, DshClient client) async {
    if (!identical(ref.read(activeConnectionProvider).value?.client, client) || state.contains(backend)) {
      throw StateError('The agent host changed or removal is already running.');
    }
    final host = _host;
    state = {...state, backend};
    final channel = client.openAgentChannel();
    try {
      await channel.uninstallBackend(backend);
      if (!ref.mounted ||
          !identical(_host, host) ||
          !identical(ref.read(activeConnectionProvider).value?.client, client)) {
        return;
      }
      ref.invalidate(modelChannelsProvider);
      if (ref.read(agentBackendChoiceProvider) == backend) {
        await ref.read(agentBackendChoiceProvider.notifier).select(null);
      }
    } finally {
      unawaited(channel.dispose());
      if (ref.mounted && identical(_host, host)) {
        state = {...state}..remove(backend);
        ref.read(agentBackendsRefreshProvider.notifier).refresh();
      }
    }
  }
}

final agentUninstallsProvider = NotifierProvider<AgentUninstalls, Set<String>>(AgentUninstalls.new);
