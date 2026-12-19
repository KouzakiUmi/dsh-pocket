import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

const _channel = MethodChannel('dsh/native/session');

class _BridgeChannel {
  final calls = <MethodCall>[];
  var generation = 0;
  var disposed = false;

  void install() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'open':
          generation++;
          disposed = false;
          return {'generation': generation};
        case 'dispose':
          disposed = true;
          return null;
        case 'stats':
          return {
            'generation': generation,
            'foreground': true,
            'sessions': <String>[],
            'subscriptions': 0,
            'connections': 0,
            'pages': 0,
            'pagesCanceled': 0,
            'publishes': 0,
            'staleDrops': 0,
            'authPauses': 0,
          };
      }
      return null;
    });
  }

  Future<void> event(String method, Map<String, Object?> args) async {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    await messenger.handlePlatformMessage(
      _channel.name,
      _channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
  });

  test('native session bridge is disabled by default', () {
    expect(NativeSessionBridge.enabled, isFalse);
  });

  test('forwards every method with the probe-compatible arguments', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    expect(await bridge.open(host: 'https://example.com', cookie: 'auth=1', session: 'a'), 1);
    await bridge.close('a');
    await bridge.background();
    await bridge.foreground();
    await bridge.resume('auth=2');
    final stats = await bridge.stats();
    await bridge.dispose();

    expect(channel.calls.map((call) => call.method), [
      'open',
      'close',
      'background',
      'foreground',
      'resume',
      'stats',
      'dispose',
    ]);
    expect(channel.calls[0].arguments, {'host': 'https://example.com', 'cookie': 'auth=1', 'session': 'a'});
    expect(channel.calls[1].arguments, {'session': 'a'});
    expect(channel.calls[2].arguments, isNull);
    expect(channel.calls[3].arguments, isNull);
    expect(channel.calls[4].arguments, {'cookie': 'auth=2'});
    expect(channel.calls[5].arguments, isNull);
    expect(channel.calls[6].arguments, isNull);
    expect(stats['generation'], 1);
    expect(channel.disposed, isTrue);
  });

  test('omits an absent cookie', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.open(host: 'https://example.com', session: 'a');
    await bridge.dispose();
    expect(channel.calls.first.arguments, {'host': 'https://example.com', 'session': 'a'});
  });

  test('ignores stale generations and malformed events', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final publishedEvents = <Object?>[];
    final authEvents = <Object?>[];
    final stoppedEvents = <Object?>[];
    final subscriptions = [
      bridge.published.listen(publishedEvents.add),
      bridge.authRequired.listen(authEvents.add),
      bridge.stopped.listen(stoppedEvents.add),
    ];
    await bridge.open(host: 'https://example.com', session: 'a');
    await channel.event('published', {'generation': 0, 'session': 'old', 'cursor': 1});
    await channel.event('authRequired', {'generation': 0});
    await channel.event('stopped', {'generation': 0, 'session': 'old', 'reason': 'closed'});
    await channel.event('published', {'generation': 1});
    expect(publishedEvents, isEmpty);
    expect(authEvents, isEmpty);
    expect(stoppedEvents, isEmpty);

    await channel.event('published', {'generation': 1, 'session': 'a', 'cursor': 7});
    await channel.event('authRequired', {'generation': 1});
    await channel.event('stopped', {'generation': 1, 'session': 'a', 'reason': 'rejected'});
    expect(publishedEvents.single, isA<NativeSessionPublished>());
    expect((publishedEvents.single as NativeSessionPublished).session, 'a');
    expect((publishedEvents.single as NativeSessionPublished).cursor, 7);
    expect(authEvents, [1]);
    expect(stoppedEvents.single, isA<NativeSessionStopped>());
    expect((stoppedEvents.single as NativeSessionStopped).session, 'a');
    expect((stoppedEvents.single as NativeSessionStopped).reason, 'rejected');
    for (final subscription in subscriptions) {
      await subscription.cancel();
    }
    await bridge.dispose();
  });

  test('advances the generation gate on host reopen and stats', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final events = <Object?>[];
    final subscription = bridge.published.listen(events.add);
    await bridge.open(host: 'https://one.example', session: 'a');
    await channel.event('published', {'generation': 1, 'session': 'a', 'cursor': 1});
    await bridge.open(host: 'https://two.example', session: 'a');
    await channel.event('published', {'generation': 1, 'session': 'a', 'cursor': 2});
    await channel.event('published', {'generation': 2, 'session': 'a', 'cursor': 3});
    channel.generation = 9;
    await bridge.stats();
    await channel.event('published', {'generation': 2, 'session': 'a', 'cursor': 4});
    await channel.event('published', {'generation': 9, 'session': 'a', 'cursor': 5});
    expect(events.map((event) => (event as NativeSessionPublished).cursor), [1, 3, 5]);
    await subscription.cancel();
    await bridge.dispose();
  });

  test('dispose removes the handler and is idempotent', () async {
    _BridgeChannel().install();
    final bridge = NativeSessionBridge();
    await bridge.dispose();
    await bridge.dispose();
    expect(() => bridge.stats(), throwsStateError);
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    await messenger.handlePlatformMessage(
      _channel.name,
      _channel.codec.encodeMethodCall(const MethodCall('published', {'generation': 1, 'session': 'a', 'cursor': 1})),
      (_) {},
    );
  });
}
