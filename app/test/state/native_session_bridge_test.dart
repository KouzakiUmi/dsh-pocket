import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

const _channel = MethodChannel('dsh/native/session');

class _BridgeChannel {
  final calls = <MethodCall>[];
  var generation = 0;
  var disposed = false;
  Object? openResult;
  Map<String, Object?>? rowsResult;

  void install() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'open':
          generation++;
          disposed = false;
          return openResult ?? {'generation': generation};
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
        case 'rows':
          return rowsResult;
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
    channel.rowsResult = {
      'generation': 1,
      'session': 'a',
      'cursor': 7,
      'revision': 3,
      'ready': true,
      'durableLength': 4,
      'totalLength': 4,
      'windowStart': 4,
      'truncated': true,
      'items': <Object?>[],
    };
    final rows = await bridge.rows('a');
    await bridge.dispose();

    expect(channel.calls.map((call) => call.method), [
      'open',
      'close',
      'background',
      'foreground',
      'resume',
      'stats',
      'rows',
      'dispose',
    ]);
    expect(channel.calls[0].arguments, {'host': 'https://example.com', 'cookie': 'auth=1', 'session': 'a'});
    expect(channel.calls[1].arguments, {'session': 'a'});
    expect(channel.calls[2].arguments, isNull);
    expect(channel.calls[3].arguments, isNull);
    expect(channel.calls[4].arguments, {'cookie': 'auth=2'});
    expect(channel.calls[5].arguments, isNull);
    expect(channel.calls[6].arguments, {'session': 'a'});
    expect(channel.calls[7].arguments, isNull);
    expect(stats['generation'], 1);
    expect(rows.generation, 1);
    expect(rows.session, 'a');
    expect(rows.cursor, 7);
    expect(rows.revision, 3);
    expect(rows.ready, isTrue);
    expect(rows.durableLength, 4);
    expect(rows.totalLength, 4);
    expect(rows.windowStart, 4);
    expect(rows.windowDurableLength, 0);
    expect(rows.truncated, isTrue);
    expect(rows.items, isEmpty);
    expect(channel.disposed, isTrue);
  });

  test('maps every native row type without importing the client transcript', () async {
    final channel = _BridgeChannel()
      ..install()
      ..rowsResult = {
        'generation': 1,
        'session': 'a',
        'cursor': 9,
        'revision': 2,
        'ready': true,
        'durableLength': 4,
        'totalLength': 4,
        'windowStart': 0,
        'truncated': false,
        'items': [
          {
            'type': 'user',
            'key': 'u1',
            'seq': 1,
            'time': 1234,
            'text': 'hello',
            'sourceKind': 'user',
            'textTruncated': true,
          },
          {
            'type': 'assistant',
            'key': 'm1.1',
            'id': 'draft',
            'seq': null,
            'text': 'answer',
            'reasoning': 'think',
            'streaming': true,
            'interrupted': false,
            'isFinalAnswer': true,
            'model': 'model-a',
            'reasoningTruncated': true,
          },
          {
            'type': 'tool',
            'key': 'tool-call:3:call',
            'callId': 'call',
            'name': 'read',
            'arguments': '{}',
            'status': 'SUCCEEDED',
            'resultText': 'result',
            'seq': 3,
            'argumentsTruncated': true,
            'resultTruncated': true,
          },
          {'type': 'notice', 'key': 'n4', 'seq': 4, 'kind': 'aborted', 'text': 'Stopped', 'textTruncated': true},
        ],
      };
    final bridge = NativeSessionBridge();
    await bridge.open(host: 'https://example.com', session: 'a');
    final rows = await bridge.rows('a');
    expect(channel.calls.last.method, 'rows');
    expect(channel.calls.last.arguments, {'session': 'a'});
    expect(rows.items, hasLength(4));
    expect(rows.ready, isTrue);
    expect(rows.totalLength, 4);
    expect(rows.windowStart, 0);
    expect(rows.windowDurableLength, 4);

    final user = rows.items[0] as NativeSessionUserRow;
    expect(user.key, 'u1');
    expect(user.seq, 1);
    expect(user.time, DateTime.fromMillisecondsSinceEpoch(1234));
    expect(user.text, 'hello');
    expect(user.sourceKind, 'user');
    expect(user.textTruncated, isTrue);
    final assistant = rows.items[1] as NativeSessionAssistantRow;
    expect(assistant.key, 'm1.1');
    expect(assistant.id, 'draft');
    expect(assistant.seq, isNull);
    expect(assistant.text, 'answer');
    expect(assistant.reasoning, 'think');
    expect(assistant.streaming, isTrue);
    expect(assistant.interrupted, isFalse);
    expect(assistant.isFinalAnswer, isTrue);
    expect(assistant.model, 'model-a');
    expect(assistant.reasoningTruncated, isTrue);
    final tool = rows.items[2] as NativeSessionToolRow;
    expect(tool.key, 'tool-call:3:call');
    expect(tool.callId, 'call');
    expect(tool.name, 'read');
    expect(tool.arguments, '{}');
    expect(tool.status, 'SUCCEEDED');
    expect(tool.resultText, 'result');
    expect(tool.seq, 3);
    expect(tool.argumentsTruncated, isTrue);
    expect(tool.resultTruncated, isTrue);
    final notice = rows.items[3] as NativeSessionNoticeRow;
    expect(notice.key, 'n4');
    expect(notice.seq, 4);
    expect(notice.kind, 'aborted');
    expect(notice.text, 'Stopped');
    expect(notice.textTruncated, isTrue);
    expect(() => rows.items.clear(), throwsUnsupportedError);
    await bridge.dispose();
  });

  test('rejects stale rows generations and wrong session ownership', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.open(host: 'https://one.example', session: 'a');
    channel.rowsResult = {
      'generation': 0,
      'session': 'a',
      'cursor': 1,
      'revision': 0,
      'ready': false,
      'durableLength': 0,
      'totalLength': 0,
      'windowStart': 0,
      'truncated': false,
      'items': <Object?>[],
    };
    await expectLater(bridge.rows('a'), throwsStateError);
    channel.rowsResult = Map<String, Object?>.from(channel.rowsResult!)..['generation'] = 1;
    await expectLater(bridge.rows('b'), throwsStateError);
    final notReady = await bridge.rows('a');
    expect(notReady.ready, isFalse);
    await bridge.open(host: 'https://two.example', session: 'a');
    channel.rowsResult = Map<String, Object?>.from(channel.rowsResult!)..['generation'] = 1;
    await expectLater(bridge.rows('a'), throwsStateError);
    await bridge.dispose();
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
    await channel.event('published', {'generation': 1.9, 'session': 'a', 'cursor': 8});
    await channel.event('published', {'generation': double.nan, 'session': 'a', 'cursor': 9});
    await channel.event('published', {'generation': 1, 'session': '', 'cursor': 10});
    await channel.event('authRequired', {'generation': 1});
    await channel.event('stopped', {'generation': 1, 'session': 'a', 'reason': 'rejected'});
    await channel.event('stopped', {'generation': 1, 'session': 'a', 'reason': ''});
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

  test('rejects non-integer generations and empty rows sessions', () async {
    final channel = _BridgeChannel()
      ..install()
      ..openResult = {'generation': 1.9};
    final bridge = NativeSessionBridge();
    await expectLater(bridge.open(host: 'https://example.com', session: 'a'), throwsFormatException);
    channel.openResult = null;
    expect(await bridge.open(host: 'https://example.com', session: 'a'), 2);
    await expectLater(bridge.rows(''), throwsArgumentError);
    await bridge.dispose();
  });

  test('dispose closes other streams while a published subscriber is paused', () async {
    _BridgeChannel().install();
    final bridge = NativeSessionBridge();
    final paused = bridge.published.listen((_) {});
    paused.pause();
    var stoppedDone = false;
    final stopped = bridge.stopped.listen((_) {}, onDone: () => stoppedDone = true);
    final disposing = bridge.dispose();
    await Future<void>.delayed(Duration.zero);
    expect(stoppedDone, isTrue);
    expect(identical(disposing, bridge.dispose()), isTrue);
    paused.resume();
    await disposing;
    await stopped.cancel();
  });
}
