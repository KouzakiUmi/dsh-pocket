import 'dart:async';

import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_app/state/native_session_provider.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('dsh/native/session');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  test('visiting diagnostics never creates a bridge or attaches a lifetime', () async {
    for (final (enabled, remoteEnabled) in [(false, false), (true, false), (false, true), (true, true)]) {
      final container = ProviderContainer(
        overrides: [
          nativeSessionEnabledProvider.overrideWithValue(enabled),
          nativeRemoteSessionEnabledProvider.overrideWithValue(remoteEnabled),
        ],
      );
      addTearDown(container.dispose);
      expect(await container.read(nativeSessionStatsProvider.future), 0);
      expect(container.exists(nativeSessionBridgeProvider), isFalse);
    }
  });

  test('remote-only launches share the existing bridge subscription count', () async {
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'attach') return {'lifetime': 1, 'generation': 2};
      if (call.method == 'stats') {
        expect(call.arguments, {'lifetime': 1});
        return {'lifetime': 1, 'generation': 2, 'subscriptions': 4};
      }
      return null;
    });
    final container = ProviderContainer(
      overrides: [
        nativeSessionEnabledProvider.overrideWithValue(false),
        nativeRemoteSessionEnabledProvider.overrideWithValue(true),
      ],
    );
    addTearDown(container.dispose);
    final bridge = container.read(nativeSessionBridgeProvider);
    await bridge.attach();
    expect(await container.read(nativeSessionStatsProvider.future), 4);
    await bridge.dispose();
  });

  test('reports only a non-negative count from the current lifetime and generation', () async {
    final calls = <String>[];
    Object? result;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'attach') return {'lifetime': 1, 'generation': 2};
      if (call.method == 'stats') {
        expect(call.arguments, {'lifetime': 1});
        if (result is Exception) throw result!;
        return result;
      }
      return null;
    });
    final container = ProviderContainer(overrides: [nativeSessionEnabledProvider.overrideWithValue(true)]);
    addTearDown(container.dispose);
    final bridge = container.read(nativeSessionBridgeProvider);
    Future<int?> sample(Object? reply) {
      result = reply;
      return container.refresh(nativeSessionStatsProvider.future);
    }

    expect(await sample(null), 0);
    expect(calls, isEmpty);
    await bridge.attach();
    final valid = {'lifetime': 1, 'generation': 2, 'subscriptions': 3};
    expect(
      await sample({
        ...valid,
        'sessions': ['private'],
      }),
      3,
    );
    for (final field in ['lifetime', 'generation', 'subscriptions']) {
      expect(await sample({...valid, field: -1}), isNull);
    }
    expect(await sample({...valid, 'subscriptions': '3'}), isNull);
    expect(await sample(PlatformException(code: 'stale_lifetime')), isNull);
    expect(await sample(valid), 3);
    expect(calls.where((name) => name != 'stats'), ['attach']);
    await bridge.dispose();
  });

  test('a late diagnostic reply cannot overwrite the generation of the new host', () async {
    final requested = Completer<void>();
    final stats = Completer<Object?>();
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'attach') return {'lifetime': 1, 'generation': 1};
      if (call.method == 'open') return {'generation': 2, 'registration': 4};
      if (call.method == 'stats') {
        if (requested.isCompleted) return {'lifetime': 1, 'generation': 2, 'subscriptions': 1};
        requested.complete();
        return stats.future;
      }
      return null;
    });
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final pending = bridge.subscriptionCount();
    await requested.future;
    await bridge.open(binding: 2, host: 'https://two.example', session: 's');
    stats.complete({'lifetime': 1, 'generation': 1, 'subscriptions': 9});
    expect(await pending, isNull);
    expect(await bridge.subscriptionCount(), 1);
  });
}
