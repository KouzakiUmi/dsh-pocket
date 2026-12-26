import 'dart:async';

import 'package:dsh_app/runtime/phone_session_lifecycle.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

import 'session_lifecycle_host.dart';

void main() {
  test('reports current local turn starts and authoritative removals, including text-only turns', () async {
    final host = await SessionLifecycleHost.start();
    addTearDown(host.close);
    final client = host.client;
    final signals = <(int, String, bool)>[];
    final close = observePhoneSessionLifecycle(client.mux, () async => 7, (launch, session, removed) async {
      signals.add((launch, session, removed));
    });
    addTearDown(close);
    await host.status(session: 'chat', running: true);
    await host.status(session: 'chat', running: true);
    await host.status(session: 'chat');
    await host.status(session: 'chat', running: true);
    final receipt = client.mux.hostEventReceipts.firstWhere((r) => r.event is SessionRemovedEvent);
    host.event({
      'type': 'emit',
      'event': 'api-session/removed',
      'args': ['chat'],
    });
    await receipt;
    await Future<void>.delayed(Duration.zero);
    expect(signals, [(7, 'chat', false), (7, 'chat', false), (7, 'chat', true)]);
  });

  for (final dropMux in [false, true]) {
    test('drops an earlier removal while the native generation is pending (dropMux=$dropMux)', () async {
      final host = await SessionLifecycleHost.start();
      addTearDown(host.close);
      final client = host.client;
      final launch = Completer<int?>();
      final signals = <String>[];
      final close = observePhoneSessionLifecycle(client.mux, () => launch.future, (_, session, _) async {
        signals.add(session);
      });
      final receipt = client.mux.hostEventReceipts.firstWhere((r) => r.event is SessionRemovedEvent);
      host.event({
        'type': 'emit',
        'event': 'api-session/removed',
        'args': ['old'],
      });
      await receipt;
      if (dropMux) {
        await client.mux.close();
      } else {
        close();
      }
      launch.complete(19);
      await Future<void>.delayed(Duration.zero);
      expect(signals, isEmpty);
      if (dropMux) close();
    });
  }
}
