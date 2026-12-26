import 'package:dsh_client/dsh_client.dart';

import '../../../packages/dsh_client/test/support/fake_dsh.dart';

/// Exercises the real login and mux used by the local and remote lifecycle observers.
class SessionLifecycleHost {
  SessionLifecycleHost._(this._host, this.client);

  final FakeDsh _host;
  final DshClient client;

  static Future<SessionLifecycleHost> start() async {
    final host = await FakeDsh.start();
    try {
      final client = await DshClient.connect(
        baseUri: host.baseUri,
        token: FakeDsh.token,
        muxOptions: const MuxOptions(autoReconnect: false),
      );
      return SessionLifecycleHost._(host, client);
    } catch (_) {
      await host.close();
      rethrow;
    }
  }

  void event(Map<String, Object?> value) => _host.sockets.single.event(value);

  Future<void> status({String session = 'task', bool running = false}) async {
    final receipt = client.mux.hostEventReceipts.firstWhere((r) {
      final event = r.event;
      return event is SessionStatusEvent && event.sessionId == session && event.running == running;
    });
    event({
      'type': 'emit',
      'event': 'api-session/status',
      'args': [session, running],
    });
    await receipt.timeout(const Duration(seconds: 5));
  }

  Future<void> close() async {
    try {
      await client.close();
    } finally {
      await _host.close();
    }
  }
}
