import 'dart:async';

import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_client/dsh_client.dart' show AssistantMessageEvent, HistoryPage, SessionLogEvent, UserMessageEvent;
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

const _channel = MethodChannel('dsh/native/session');

class _BridgeChannel {
  final calls = <MethodCall>[];
  var lifetime = 0;
  var generation = 0;
  var registration = 0;
  var detached = false;
  Object? openResult;
  Map<String, Object?>? rowsResult;
  Map<String, Object?>? syncResult;
  Map<String, Object?>? historyResult;
  Map<String, Object?> Function(Map)? historyReply;
  Completer<void>? attachGate;
  Completer<void>? openGate;
  Completer<void>? statsGate;
  int? statsLifetime;
  Completer<void>? rowsGate;
  Completer<void>? syncGate;
  bool rejectDetach = false;
  bool rejectAttach = false;

  void install() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      if (call.method == 'attach') {
        if (rejectAttach) throw PlatformException(code: 'interrupted');
        lifetime++;
        generation = 0;
        detached = false;
        final reply = {'lifetime': lifetime, 'generation': generation};
        final gate = attachGate;
        if (gate != null) await gate.future;
        return reply;
      }
      final args = call.arguments as Map?;
      // Rows may be held in flight; native checks the lifetime when it answers.
      if (call.method == 'rows') await rowsGate?.future;
      if (call.method == 'sync') await syncGate?.future;
      if (args?['lifetime'] != lifetime || detached) {
        throw PlatformException(code: 'stale_lifetime', message: 'stale');
      }
      switch (call.method) {
        case 'open':
          final gate = openGate;
          generation++;
          registration++;
          final reply = openResult ?? {'generation': generation, 'registration': registration};
          if (gate != null) await gate.future;
          return reply;
        case 'close':
          return args!['registration'] == registration;
        case 'detach':
          if (rejectDetach) throw PlatformException(code: 'interrupted', message: 'detach failed');
          detached = true;
          return null;
        case 'stats':
          final gate = statsGate;
          final reply = {
            'lifetime': statsLifetime ?? lifetime,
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
          if (gate != null) await gate.future;
          return reply;
        case 'rows':
          return rowsResult;
        case 'sync':
          return syncResult;
        case 'history':
          return historyReply?.call(args!) ?? historyResult;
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

  test('forwards every method with the probe-compatible arguments', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final attached = await bridge.attach();
    expect((attached.lifetime, attached.generation), (1, 0));
    expect(bridge.lifetime, 1);
    final opened = await bridge.open(
      binding: 4,
      host: 'http://127.0.0.1:9',
      hostHeader: '127.0.0.1:22',
      cookie: 'auth=1',
      session: 'a',
      quiet: true,
    );
    expect((opened.generation, opened.registration), (1, 1));
    expect(await bridge.close('a', 1), isTrue);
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
    channel.syncResult = {
      'generation': 1,
      'registration': 1,
      'baseline': true,
      'cursor': 7,
      'events': <Object?>[],
      'snapshot': {'type': 'snapshot', 'cursor': 7, 'isResync': true, 'records': <Object?>[]},
      'draft': {'durableCursor': 7, 'items': <Object?>[], 'truncated': false},
    };
    final sync = await bridge.sync('a', 1, sinceSeq: 6, baseline: true);
    expect((sync.baseline, sync.cursor, sync.draft.durableCursor), (true, 7, 7));
    expect(() => sync.snapshot!.clear(), throwsA(isA<UnsupportedError>()));
    await bridge.dispose();

    expect(channel.calls.map((call) => call.method), [
      'attach',
      'open',
      'close',
      'background',
      'foreground',
      'resume',
      'stats',
      'rows',
      'sync',
      'detach',
    ]);
    expect(channel.calls[0].arguments, isNull);
    expect(channel.calls[1].arguments, {
      'lifetime': 1,
      'binding': 4,
      'host': 'http://127.0.0.1:9',
      'hostHeader': '127.0.0.1:22',
      'cookie': 'auth=1',
      'session': 'a',
      'quiet': true,
    });
    expect(channel.calls[2].arguments, {'lifetime': 1, 'session': 'a', 'registration': 1});
    expect(channel.calls[3].arguments, {'lifetime': 1});
    expect(channel.calls[4].arguments, {'lifetime': 1});
    expect(channel.calls[5].arguments, {'lifetime': 1, 'cookie': 'auth=2'});
    expect(channel.calls[6].arguments, {'lifetime': 1});
    expect(channel.calls[7].arguments, {'lifetime': 1, 'session': 'a'});
    expect(channel.calls[8].arguments, {
      'lifetime': 1,
      'session': 'a',
      'registration': 1,
      'sinceSeq': 6,
      'baseline': true,
    });
    expect(channel.calls[9].arguments, {'lifetime': 1});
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
    expect(channel.detached, isTrue);
    expect(bridge.lifetime, isNull);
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
            'turn': 2,
            'step': 3,
            'seq': null,
            'text': 'answer',
            'reasoning': 'think',
            'streaming': true,
            'interrupted': false,
            'isFinalAnswer': true,
            'model': 'model-a',
            'time': 4567,
            'screenLine': true,
            'usage': {
              'inputTokens': 12,
              'outputTokens': 20,
              'totalTokens': 32,
              'cacheReadTokens': 5,
              'cacheWriteTokens': 2,
              'reasoningTokens': 3,
            },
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
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    final rows = await bridge.rows('a');
    expect(channel.calls.last.method, 'rows');
    expect(channel.calls.last.arguments, {'lifetime': 1, 'session': 'a'});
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
    expect(user.images, isEmpty);
    expect(user.files, isEmpty);
    final assistant = rows.items[1] as NativeSessionAssistantRow;
    expect(assistant.key, 'm1.1');
    expect(assistant.id, 'draft');
    expect((assistant.turn, assistant.step), (2, 3));
    expect(assistant.seq, isNull);
    expect(assistant.text, 'answer');
    expect(assistant.reasoning, 'think');
    expect(assistant.streaming, isTrue);
    expect(assistant.interrupted, isFalse);
    expect(assistant.isFinalAnswer, isTrue);
    expect(assistant.model, 'model-a');
    expect(assistant.time, DateTime.fromMillisecondsSinceEpoch(4567));
    expect(assistant.screenLine, isTrue);
    expect(assistant.usage, (
      inputTokens: 12,
      outputTokens: 20,
      totalTokens: 32,
      cacheReadTokens: 5,
      cacheWriteTokens: 2,
      reasoningTokens: 3,
    ));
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
    expect(tool.callSeq, isNull);
    expect(tool.failure, isNull);
    expect(notice.details, isNull);
    expect(notice.detailsTruncated, isFalse);

    final raw = channel.rowsResult!['items'] as List;
    (raw[0] as Map)['requestId'] = 'request-1';
    (raw[2] as Map).addAll(<String, Object>{
      'callSeq': 4,
      'phoneRunId': 'run-4',
      'approvalOutcome': 'REJECTED',
      'status': 'DENIED',
      'failure': {'name': 'Failure', 'code': 'BLOCKED', 'reason': 'short…', 'reasonTruncated': true},
    });
    (raw[3] as Map).addAll(<String, Object>{
      'details': 'partial…',
      'detailsTruncated': true,
      'senderSessionId': 'child',
      'failure': {'code': 'RATE', 'message': 'retry later', 'status': 429},
    });
    final enriched = (await bridge.rows('a')).items;
    expect((enriched[0] as NativeSessionUserRow).requestId, 'request-1');
    final call = enriched[2] as NativeSessionToolRow;
    expect((call.seq, call.callSeq, call.phoneRunId, call.approvalOutcome), (3, 4, 'run-4', 'REJECTED'));
    expect(call.failure, (name: 'Failure', code: 'BLOCKED', reason: 'short…', reasonTruncated: true));
    final settled = enriched[3] as NativeSessionNoticeRow;
    expect((settled.senderSessionId, settled.details, settled.detailsTruncated), ('child', 'partial…', true));
    expect(settled.failure, (code: 'RATE', message: 'retry later', status: 429, messageTruncated: false));

    (raw[1] as Map).remove('turn');
    (raw[1] as Map).remove('step');
    final legacy = (await bridge.rows('a')).items[1] as NativeSessionAssistantRow;
    expect((legacy.turn, legacy.step), (null, null));
    for (final bad in <Object>['1', 1.5, true]) {
      (raw[1] as Map)['turn'] = bad;
      await expectLater(bridge.rows('a'), throwsFormatException);
    }
    (raw[1] as Map)['turn'] = 2;
    (raw[1] as Map)['step'] = '3';
    await expectLater(bridge.rows('a'), throwsFormatException);
    (raw[1] as Map).remove('turn');
    (raw[1] as Map).remove('step');

    (raw[3] as Map)['failure'] = {'code': 'RATE', 'message': 'retry later', 'status': '429'};
    await expectLater(bridge.rows('a'), throwsFormatException);
    (raw[3] as Map).remove('failure');
    (raw[2] as Map)['failure'] = {'code': 500};
    await expectLater(bridge.rows('a'), throwsFormatException);

    await bridge.dispose();
  });

  test('user rows expose only immutable, typed attachment metadata', () async {
    const image = {'attachmentId': 'i1', 'mediaType': 'image/png'};
    final user = <String, Object?>{
      'type': 'user',
      'key': 'u1',
      'seq': 1,
      'time': 1234,
      'text': '',
      'sourceKind': 'user',
      'images': [
        {...image, 'bytes': 202, 'width': 32, 'height': 16, 'name': '图.png', 'data': 'ignored'},
        {'attachmentId': 'i2', 'mediaType': 'image/jpeg'},
      ],
      'files': [
        {'attachmentId': 'f1', 'name': 'notes.txt', 'bytes': 4294967296, 'path': 'ignored'},
        <String, Object?>{},
      ],
    };
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    channel.rowsResult = {
      'generation': 0,
      'session': 'a',
      'cursor': 1,
      'revision': 1,
      'ready': true,
      'durableLength': 1,
      'totalLength': 1,
      'windowStart': 0,
      'truncated': false,
      'items': [user],
    };
    final row = (await bridge.rows('a')).items.single as NativeSessionUserRow;
    expect(row.images, [
      (attachmentId: 'i1', mediaType: 'image/png', bytes: 202, width: 32, height: 16, name: '图.png'),
      (attachmentId: 'i2', mediaType: 'image/jpeg', bytes: null, width: null, height: null, name: null),
    ]);
    expect(row.files, [
      (attachmentId: 'f1', name: 'notes.txt', bytes: 4294967296),
      (attachmentId: null, name: null, bytes: null),
    ]);
    expect(row.images.clear, throwsUnsupportedError);
    expect(row.files.clear, throwsUnsupportedError);

    Future<void> reject(String field, Object invalid) async {
      user[field] = invalid;
      await expectLater(bridge.rows('a'), throwsFormatException, reason: '$field: $invalid');
      user.remove(field);
    }

    expect(row.attachmentsTruncated, isFalse);
    user
      ..remove('images')
      ..remove('files')
      ..['attachmentsTruncated'] = true;
    final omitted = (await bridge.rows('a')).items.single as NativeSessionUserRow;
    expect(omitted.attachmentsTruncated, isTrue);
    expect(omitted.images, isEmpty);
    expect(omitted.files, isEmpty);
    await reject('attachmentsTruncated', 1);
    await reject('images', 'not a list');
    await reject('files', false);
    for (final invalid in <Object?>[
      null,
      {'mediaType': 'image/png'},
      {'attachmentId': 'i1'},
      {'attachmentId': 1, 'mediaType': 'image/png'},
      {'attachmentId': 'i1', 'mediaType': false},
      {...image, 'width': '32'},
      {...image, 'height': 16.5},
      {...image, 'bytes': '202'},
      {...image, 'name': false},
    ]) {
      await reject('images', [invalid]);
    }
    for (final invalid in <Object>[
      'not a map',
      {'attachmentId': 1},
      {'name': 1},
      {'bytes': 1.5},
    ]) {
      await reject('files', [invalid]);
    }
  });

  test('rejects stale rows generations and wrong session ownership', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://one.example', session: 'a');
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
    await bridge.open(binding: 2, host: 'https://two.example', session: 'a');
    channel.rowsResult = Map<String, Object?>.from(channel.rowsResult!)..['generation'] = 1;
    await expectLater(bridge.rows('a'), throwsStateError);
    await bridge.dispose();
  });

  test('omits an absent cookie', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.open(binding: 3, host: 'https://example.com', session: 'a');
    await bridge.dispose();
    expect(channel.calls[1].arguments, {'lifetime': 1, 'binding': 3, 'host': 'https://example.com', 'session': 'a'});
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
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    await channel.event('published', {
      'lifetime': 1,
      'generation': 0,
      'session': 'old',
      'cursor': 1,
      'registration': 1,
    });
    await channel.event('authRequired', {'lifetime': 1, 'generation': 0});
    await channel.event('stopped', {
      'lifetime': 1,
      'generation': 0,
      'session': 'old',
      'reason': 'closed',
      'registration': 1,
    });
    await channel.event('published', {'lifetime': 1, 'generation': 1});
    expect(publishedEvents, isEmpty);
    expect(authEvents, isEmpty);
    expect(stoppedEvents, isEmpty);

    await channel.event('published', {'lifetime': 1, 'generation': 1, 'session': 'a', 'cursor': 7, 'registration': 1});
    await channel.event('published', {
      'lifetime': 1,
      'generation': 1.9,
      'session': 'a',
      'cursor': 8,
      'registration': 1,
    });
    await channel.event('published', {
      'lifetime': 1,
      'generation': double.nan,
      'session': 'a',
      'cursor': 9,
      'registration': 1,
    });
    await channel.event('published', {'lifetime': 1, 'generation': 1, 'session': '', 'cursor': 10, 'registration': 1});
    await channel.event('published', {'lifetime': 1, 'generation': 1, 'session': 'a', 'cursor': 11});
    await channel.event('authRequired', {'lifetime': 1, 'generation': 1});
    await channel.event('stopped', {
      'lifetime': 1,
      'generation': 1,
      'session': 'a',
      'reason': 'rejected',
      'registration': 1,
      'code': 'session/not-found',
    });
    await channel.event('stopped', {
      'lifetime': 1,
      'generation': 1,
      'session': 'a',
      'reason': 'rejected',
      'registration': 1,
      'code': 7,
    });
    await channel.event('stopped', {'lifetime': 1, 'generation': 1, 'session': 'a', 'reason': '', 'registration': 1});
    await channel.event('stopped', {'lifetime': 1, 'generation': 1, 'session': 'a', 'reason': 'rejected'});
    expect(publishedEvents.single, isA<NativeSessionPublished>());
    expect((publishedEvents.single as NativeSessionPublished).session, 'a');
    expect((publishedEvents.single as NativeSessionPublished).cursor, 7);
    expect((publishedEvents.single as NativeSessionPublished).registration, 1);
    expect(authEvents, [1]);
    expect(stoppedEvents.single, isA<NativeSessionStopped>());
    expect((stoppedEvents.single as NativeSessionStopped).session, 'a');
    expect((stoppedEvents.single as NativeSessionStopped).reason, 'rejected');
    expect((stoppedEvents.single as NativeSessionStopped).registration, 1);
    expect((stoppedEvents.single as NativeSessionStopped).code, 'session/not-found');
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
    Future<void> publish(int generation, int cursor) => channel.event('published', {
      'lifetime': 1,
      'generation': generation,
      'session': 'a',
      'cursor': cursor,
      'registration': 1,
    });
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://one.example', session: 'a');
    await publish(1, 1);
    await bridge.open(binding: 2, host: 'https://two.example', session: 'a');
    await publish(1, 2);
    await publish(2, 3);
    channel.generation = 9;
    await bridge.stats();
    await publish(2, 4);
    await publish(9, 5);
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
      _channel.codec.encodeMethodCall(
        const MethodCall('published', {'lifetime': 1, 'generation': 1, 'session': 'a', 'cursor': 1, 'registration': 1}),
      ),
      (_) {},
    );
  });

  test('rejects non-integer generations and empty rows sessions', () async {
    final channel = _BridgeChannel()
      ..install()
      ..openResult = {'generation': 1.9, 'registration': 1};
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await expectLater(bridge.open(binding: 1, host: 'https://example.com', session: 'a'), throwsFormatException);
    channel.openResult = {'generation': 1};
    await expectLater(bridge.open(binding: 1, host: 'https://example.com', session: 'a'), throwsFormatException);
    channel.openResult = null;
    expect((await bridge.open(binding: 1, host: 'https://example.com', session: 'a')).generation, 3);
    await expectLater(bridge.rows(''), throwsArgumentError);
    await bridge.dispose();
  });

  test('drops events from other lifetimes and before attach', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final events = <NativeSessionPublished>[];
    final auth = <int>[];
    final subscriptions = [bridge.published.listen(events.add), bridge.authRequired.listen(auth.add)];
    Future<void> publish(Object? lifetime, int cursor) => channel.event('published', {
      'lifetime': ?lifetime,
      'generation': 1,
      'session': 'a',
      'cursor': cursor,
      'registration': 1,
    });
    await publish(0, 1);
    await expectLater(bridge.stats(), throwsStateError);
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    await publish(null, 2);
    await publish(1.0, 3);
    await publish(2, 4);
    await channel.event('authRequired', {'lifetime': 0, 'generation': 1});
    await publish(1, 5);

    // A second attach (for example after an isolate restart) retires lifetime 1.
    final next = await bridge.attach();
    expect((next.lifetime, next.generation), (2, 0));
    await publish(1, 6);
    await channel.event('authRequired', {'lifetime': 1, 'generation': 1});
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    await publish(2, 7);
    await bridge.detach();
    expect(bridge.lifetime, isNull);
    await publish(2, 8);
    expect(events.map((event) => event.cursor), [5, 7]);
    expect(auth, isEmpty);
    await expectLater(bridge.open(binding: 1, host: 'https://example.com', session: 'a'), throwsStateError);
    expect((await bridge.attach()).lifetime, 3);
    for (final subscription in subscriptions) {
      await subscription.cancel();
    }
    await bridge.dispose();
  });

  test('stale_lifetime retires only the lifetime the call named', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final events = <NativeSessionPublished>[];
    final subscription = bridge.published.listen(events.add);
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    // Another bridge instance attaches natively behind this one's back.
    channel.lifetime = 2;
    await expectLater(
      bridge.close('a', 1),
      throwsA(isA<NativeSessionStaleLifetime>().having((error) => error.lifetime, 'lifetime', 1)),
    );
    expect(bridge.lifetime, isNull);
    await channel.event('published', {'lifetime': 1, 'generation': 1, 'session': 'a', 'cursor': 1, 'registration': 1});
    await channel.event('published', {'lifetime': 2, 'generation': 1, 'session': 'a', 'cursor': 2, 'registration': 1});
    expect(events, isEmpty);
    await expectLater(bridge.stats(), throwsStateError);
    // detach of an already replaced lifetime is a no-op, not an error.
    await bridge.detach();
    expect(channel.calls.where((call) => call.method == 'detach'), isEmpty);

    // A stale reply that lands after a newer attach must not clear the new lifetime.
    expect((await bridge.attach()).lifetime, 3);
    channel.rowsGate = Completer<void>();
    final staleRows = bridge.rows('a');
    await Future<void>.delayed(Duration.zero);
    final newer = await bridge.attach();
    channel.rowsGate!.complete();
    await expectLater(
      staleRows,
      throwsA(isA<NativeSessionStaleLifetime>().having((error) => error.lifetime, 'lifetime', 3)),
    );
    expect(bridge.lifetime, newer.lifetime);
    expect(newer.lifetime, 4);
    channel.rowsGate = null;
    await subscription.cancel();
    await bridge.dispose();
  });

  test('rows reply from a replaced lifetime is rejected', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    channel.rowsResult = {
      'generation': 0,
      'session': 'a',
      'cursor': 1,
      'revision': 0,
      'ready': true,
      'durableLength': 0,
      'totalLength': 0,
      'windowStart': 0,
      'truncated': false,
      'items': <Object?>[],
    };
    channel.rowsGate = Completer<void>();
    final pending = bridge.rows('a');
    await Future<void>.delayed(Duration.zero);
    // The bridge re-attaches while the read is in flight; even if native
    // answered it (the plugin fails it as stale_lifetime), Dart rejects it.
    final mock = channel.lifetime;
    await bridge.attach();
    channel.lifetime = mock;
    channel.rowsGate!.complete();
    await expectLater(pending, throwsStateError);
    channel.rowsGate = null;
    await bridge.dispose();
  });

  test('close reports whether the registration still held the session', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    final older = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    final newer = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    expect(newer.registration, greaterThan(older.registration));
    expect(await bridge.close('a', older.registration), isFalse);
    expect(await bridge.close('a', newer.registration), isTrue);
    expect(channel.calls.last.arguments, {'lifetime': 1, 'session': 'a', 'registration': newer.registration});
    await bridge.dispose();
  });

  test('stale lifetime retires an unconfirmed cleanup marker', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.abandon('a', 1);
    expect(bridge.needsCleanup('a'), isTrue);
    channel.detached = true;
    expect(await bridge.confirmRetired('a'), isTrue);
    expect(bridge.needsCleanup('a'), isFalse);
    await bridge.dispose();
  });

  test('successful detach retires an unconfirmed cleanup marker', () async {
    _BridgeChannel().install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.abandon('a', 1);
    expect(bridge.needsCleanup('a'), isTrue);
    await bridge.detach();
    expect(await bridge.confirmRetired('a'), isTrue);
    await bridge.dispose();
  });

  test('failed detach keeps an unconfirmed cleanup marker', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.abandon('a', 1);
    channel.rejectDetach = true;
    await expectLater(bridge.detach(), throwsA(isA<PlatformException>()));
    expect(await bridge.confirmRetired('a'), isFalse);
    channel.rejectDetach = false;
    await bridge.detach();
    expect(await bridge.confirmRetired('a'), isTrue);
    await bridge.dispose();
  });

  test('a failed replacement cannot confirm cleanup left by a failed detach', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    await bridge.abandon('a', 1);
    channel.rejectDetach = true;
    await expectLater(bridge.detach(), throwsA(isA<PlatformException>()));
    channel.rejectAttach = true;
    await expectLater(bridge.attach(), throwsA(isA<PlatformException>()));
    await bridge.abandon('a', 1);
    expect(await bridge.confirmRetired('a'), isFalse);
    channel.rejectDetach = false;
    await bridge.detach();
    expect(channel.calls.last.arguments, {'lifetime': 1});
    expect(await bridge.confirmRetired('a'), isTrue);
  });

  test('bindings change for a new client even on the same host', () {
    final bindings = NativeSessionBindings();
    final client = Object();
    final restarted = Object();
    final first = bindings.of('local', client);
    expect(bindings.of('local', client), first);
    final second = bindings.of('local', restarted);
    expect(second, greaterThan(first));
    final third = bindings.of('ssh', restarted);
    expect(third, greaterThan(second));
    expect(bindings.of('local', client), greaterThan(third));
    final login = bindings.of('local', client, cookie: 'auth=first');
    expect(bindings.of('local', client, cookie: 'auth=first'), login);
    expect(bindings.of('local', client, cookie: 'auth=second'), greaterThan(login));
  });

  for (final detach in [false, true]) {
    test('late attach cannot revive an old lifetime (explicit detach: $detach)', () async {
      final channel = _BridgeChannel()..install();
      final bridge = NativeSessionBridge();
      addTearDown(bridge.dispose);
      final gate = channel.attachGate = Completer<void>();
      final old = bridge.ensureAttached();
      await Future<void>.delayed(Duration.zero);
      channel.attachGate = null;
      if (detach) await bridge.detach();
      final fresh = detach ? bridge.ensureAttached() : bridge.attach();
      final shared = bridge.ensureAttached();
      expect((await fresh).lifetime, 2);
      expect((await shared).lifetime, 2);
      final rejected = expectLater(old, throwsStateError);
      gate.complete();
      await rejected;
      expect(bridge.lifetime, 2);
      expect(channel.calls.map((call) => call.method), ['attach', 'attach', 'detach']);
      expect(channel.calls.last.arguments, {'lifetime': 1});
      expect((await bridge.stats())['lifetime'], 2);
    });
  }

  test('a timed-out older attach cannot invalidate a newer attach still waiting', () async {
    final calls = <MethodCall>[];
    final firstGate = Completer<void>();
    final secondGate = Completer<void>();
    final firstDetached = Completer<void>();
    var lifetime = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      if (call.method == 'attach') {
        final issued = ++lifetime;
        await (issued == 1 ? firstGate.future : secondGate.future);
        return {'lifetime': issued, 'generation': 0};
      }
      final args = call.arguments as Map?;
      if (call.method == 'detach') {
        if (args?['lifetime'] == 1 && !firstDetached.isCompleted) firstDetached.complete();
        if (args?['lifetime'] != lifetime) throw PlatformException(code: 'stale_lifetime', message: 'stale');
        return null;
      }
      if (call.method == 'stats') {
        if (args?['lifetime'] != lifetime) throw PlatformException(code: 'stale_lifetime', message: 'stale');
        return {'lifetime': lifetime, 'generation': 0};
      }
      return null;
    });
    final bridge = NativeSessionBridge();
    addTearDown(() async {
      if (!firstGate.isCompleted) firstGate.complete();
      if (!secondGate.isCompleted) secondGate.complete();
      await bridge.dispose();
    });

    final first = bridge.attach();
    final firstTimeout = expectLater(first, throwsA(isA<TimeoutException>()));
    await Future<void>.delayed(const Duration(milliseconds: 500));
    final second = bridge.attach();

    // Wait until the first attach hits its 3s deadline while the second is still in flight.
    await firstTimeout;

    // The newer attach completes after the first timed out and must still become active.
    secondGate.complete();
    final attached = await second;
    expect((attached.lifetime, attached.generation), (2, 0));
    expect(bridge.lifetime, 2);

    // The late reply from the timed-out first attach only retires lifetime 1.
    firstGate.complete();
    await firstDetached.future.timeout(const Duration(seconds: 2));
    expect(calls.map((call) => call.method), ['attach', 'attach', 'detach']);
    expect(calls.last.arguments, {'lifetime': 1});
    expect((await bridge.stats())['lifetime'], 2);
  });

  test('dispose during cold attach retires the delayed lifetime without reviving the bridge', () async {
    final attached = Completer<Object?>();
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      if (call.method == 'attach') return attached.future;
      return null;
    });
    final bridge = NativeSessionBridge();
    final opening = bridge.ensureAttached();
    await bridge.dispose();
    attached.complete({'lifetime': 7, 'generation': 1});
    await expectLater(opening, throwsStateError);
    expect(bridge.lifetime, isNull);
    expect(calls.map((call) => call.method), ['attach', 'detach']);
    expect(calls.last.arguments, {'lifetime': 7});
  });

  test('a delayed detach cannot remove a replacement bridge handler', () async {
    final channel = _BridgeChannel()..install();
    final first = NativeSessionBridge();
    await first.attach();
    final detaching = first.dispose();
    final second = NativeSessionBridge();
    addTearDown(second.dispose);
    await detaching;
    final attached = await second.attach();
    final events = <NativeSessionPublished>[];
    final subscription = second.published.listen(events.add);
    addTearDown(subscription.cancel);
    await channel.event('published', {
      'lifetime': attached.lifetime,
      'generation': attached.generation,
      'session': 'a',
      'cursor': 1,
      'registration': 1,
    });
    expect(events.single.cursor, 1);
  });

  test('dispose detaches the attached lifetime', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.dispose();
    expect(channel.calls.map((call) => call.method), ['attach', 'detach']);
    expect(channel.calls.last.arguments, {'lifetime': 1});
    expect(channel.detached, isTrue);
    await expectLater(bridge.attach(), throwsStateError);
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

  test('parses incremental sync events and the typed draft tail', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    channel.syncResult = {
      'generation': 1,
      'registration': 1,
      'baseline': false,
      'cursor': 8,
      'events': [
        {
          'seq': 7,
          'time': 1007,
          'type': 'test/7',
          'data': {'value': null},
        },
        {
          'seq': 8,
          'time': 1008,
          'type': 'test/8',
          'data': {'value': 'kept'},
          'sourceEventSeqs': [7],
        },
      ],
      'snapshot': null,
      'draft': {
        'durableCursor': 8,
        'truncated': false,
        'items': [
          {
            'type': 'assistant',
            'key': 'm2.1',
            'id': 'draft',
            'text': 'live',
            'reasoning': 'think',
            'streaming': true,
            'interrupted': false,
            'isFinalAnswer': false,
          },
        ],
      },
    };
    final sync = await bridge.sync('a', 1, sinceSeq: 6);
    expect((sync.generation, sync.registration, sync.session), (1, 1, 'a'));
    expect((sync.baseline, sync.cursor, sync.snapshot), (false, 8, null));
    expect(sync.events.map((event) => event['seq']), [7, 8]);
    expect(sync.events.last['sourceEventSeqs'], [7]);
    expect((sync.events.first['data'] as Map)['value'], isNull);
    expect(sync.draft.durableCursor, 8);
    expect(sync.draft.truncated, isFalse);
    final draft = sync.draft.items.single as NativeSessionAssistantRow;
    expect((draft.text, draft.reasoning, draft.streaming), ('live', 'think', true));
    expect(() => sync.events.clear(), throwsA(isA<UnsupportedError>()));
    expect(() => (sync.events.first as Map).clear(), throwsA(isA<UnsupportedError>()));
    expect(() => sync.draft.items.clear(), throwsA(isA<UnsupportedError>()));
    await bridge.dispose();
  });

  test('optional speed samples are bounded, immutable and independent of durable sync', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Future<List<NativeRateSample>> samples(Object? pulse) async {
      channel.syncResult = {
        'generation': 1,
        'registration': 1,
        'baseline': false,
        'cursor': 0,
        'events': <Object?>[],
        'draft': {'durableCursor': 0, 'items': <Object?>[], 'truncated': false},
        'pulse': ?pulse,
      };
      return (await bridge.sync('a', 1, sinceSeq: 0)).pulse;
    }

    const text = {'attemptId': 'a', 'index': 0, 'time': 123, 'units': 9};
    final parsed = await samples([
      text,
      {'attemptId': 'a', 'index': 1, 'outputTokens': 8},
      {'attemptId': 'a', 'index': 2, 'ended': true},
      {...text, 'index': -1},
      {...text, 'time': '123'},
      {...text, 'units': 0},
      {...text, 'text': 'bad'},
      {...text, 'time': 9223372036854775807},
      null,
    ]);
    expect(parsed, hasLength(3));
    expect((parsed.first.attemptId, parsed.first.index, parsed.first.time, parsed.first.units), ('a', 0, 123, 9));
    expect(parsed[1].outputTokens, 8);
    expect(parsed.last.ended, isTrue);
    expect(parsed.clear, throwsUnsupportedError);
    expect(await samples(null), isEmpty);
    expect(await samples(List.filled(257, text)), isEmpty);
  });

  test('rejects malformed sync envelopes and cursor sequences', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Map<String, Object?> valid() => {
      'generation': 1,
      'registration': 1,
      'baseline': false,
      'cursor': 7,
      'events': [
        {'seq': 7, 'time': 1007, 'type': 'test/7', 'data': <String, Object?>{}},
      ],
      'snapshot': null,
      'draft': {'durableCursor': 7, 'items': <Object?>[], 'truncated': false},
    };
    final malformed = <Map<String, Object?>>[
      {...(valid()..remove('baseline'))},
      {...(valid()..remove('events'))},
      {...(valid()..remove('draft'))},
      {...valid(), 'baseline': 'false'},
      {...valid(), 'cursor': 8},
      {...valid(), 'snapshot': <String, Object?>{}},
      {
        ...valid(),
        'events': [
          {'seq': 8, 'time': 1008, 'type': 'test/8'},
        ],
      },
      {
        ...valid(),
        'events': [
          {'seq': 7, 'time': 1008},
        ],
      },
      {
        ...valid(),
        'draft': {'durableCursor': 6, 'items': <Object?>[], 'truncated': false},
      },
      {
        ...valid(),
        'draft': {
          'durableCursor': 7,
          'items': [
            {'type': 'unknown', 'key': 'x'},
          ],
          'truncated': false,
        },
      },
      {...valid(), 'baseline': true},
      {
        ...valid(),
        'baseline': true,
        'events': <Object?>[],
        'snapshot': {'cursor': 7, 'isResync': true},
      },
      {
        ...valid(),
        'baseline': true,
        'events': <Object?>[],
        'snapshot': {'cursor': 7, 'isResync': false, 'records': <Object?>[]},
      },
    ];
    for (final result in malformed) {
      channel.syncResult = result;
      await expectLater(bridge.sync('a', 1, sinceSeq: 6), throwsFormatException);
    }
    channel.syncResult = {...valid(), 'generation': 2};
    await expectLater(bridge.sync('a', 1, sinceSeq: 6), throwsStateError);
    channel.syncResult = {...valid(), 'registration': 2};
    await expectLater(bridge.sync('a', 1, sinceSeq: 6), throwsStateError);
    await bridge.dispose();
  });

  test('sync reply from a replaced lifetime cannot retire the newer one', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    channel.syncResult = {
      'generation': 0,
      'registration': 1,
      'baseline': false,
      'cursor': -1,
      'events': <Object?>[],
      'snapshot': null,
      'draft': {'durableCursor': -1, 'items': <Object?>[], 'truncated': false},
    };
    channel.syncGate = Completer<void>();
    final pending = bridge.sync('a', 1, sinceSeq: -1);
    await Future<void>.delayed(Duration.zero);
    final newer = await bridge.attach();
    channel.syncGate!.complete();
    await expectLater(
      pending,
      throwsA(isA<NativeSessionStaleLifetime>().having((error) => error.lifetime, 'lifetime', 1)),
    );
    expect(bridge.lifetime, newer.lifetime);
    channel.syncGate = null;
    await bridge.dispose();
  });

  test('rejects invalid sync arguments before invoking native', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    await expectLater(bridge.sync('', 1, sinceSeq: -1), throwsArgumentError);
    await expectLater(bridge.sync('a', 0, sinceSeq: -1), throwsArgumentError);
    await expectLater(bridge.sync('a', 1, sinceSeq: -2), throwsArgumentError);
    expect(channel.calls.map((call) => call.method), ['attach']);
    await bridge.dispose();
  });

  test('a mismatched stats lifetime cannot advance the event generation', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    channel.statsLifetime = 8;
    channel.generation = 9;
    await expectLater(bridge.stats(), throwsStateError);
    expect((await bridge.ensureAttached()).generation, 0);
  });

  test('stale open and stats replies cannot roll back a newer generation', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final events = <NativeSessionPublished>[];
    final subscription = bridge.published.listen(events.add);
    Future<void> publish(int lifetime, int generation, int cursor) => channel.event('published', {
      'lifetime': lifetime,
      'generation': generation,
      'session': 'a',
      'cursor': cursor,
      'registration': 1,
    });

    await bridge.attach();
    final openGate = channel.openGate = Completer<void>();
    final staleOpen = bridge.open(binding: 1, host: 'https://one.example', session: 'a');
    await Future<void>.delayed(Duration.zero);
    channel.openGate = null;

    final newerOpen = await bridge.open(binding: 2, host: 'https://two.example', session: 'a');
    expect(newerOpen.generation, 2);
    final staleOpenCheck = expectLater(staleOpen, throwsStateError);
    openGate.complete();
    await staleOpenCheck;

    await publish(1, 1, 1);
    await publish(1, 2, 2);
    expect(events.map((event) => event.cursor), [2]);

    final statsGate = channel.statsGate = Completer<void>();
    final staleStats = bridge.stats();
    await Future<void>.delayed(Duration.zero);
    channel.statsGate = null;

    final latestOpen = await bridge.open(binding: 3, host: 'https://three.example', session: 'a');
    expect(latestOpen.generation, 3);
    final staleStatsCheck = expectLater(staleStats, throwsStateError);
    statsGate.complete();
    await staleStatsCheck;

    await publish(1, 2, 3);
    await publish(1, 3, 4);
    expect(events.map((event) => event.cursor), [2, 4]);

    await subscription.cancel();
    await bridge.dispose();
  });

  test('stale open and stats replies after re-attach cannot alter the new lifetime gate', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    final events = <NativeSessionPublished>[];
    final subscription = bridge.published.listen(events.add);
    Future<void> publish(int lifetime, int generation, int cursor) => channel.event('published', {
      'lifetime': lifetime,
      'generation': generation,
      'session': 'a',
      'cursor': cursor,
      'registration': 1,
    });

    await bridge.attach();
    final openGate = channel.openGate = Completer<void>();
    final staleOpen = bridge.open(binding: 1, host: 'https://one.example', session: 'a');
    await Future<void>.delayed(Duration.zero);
    channel.openGate = null;

    final reattached = await bridge.attach();
    expect((reattached.lifetime, reattached.generation), (2, 0));
    final staleOpenCheck = expectLater(staleOpen, throwsStateError);
    openGate.complete();
    await staleOpenCheck;

    await publish(1, 1, 1);
    await publish(2, 1, 2);
    await publish(2, 0, 3);
    expect(events.map((event) => event.cursor), [3]);

    final secondOpen = await bridge.open(binding: 2, host: 'https://two.example', session: 'a');
    expect(secondOpen.generation, 1);
    final statsGate = channel.statsGate = Completer<void>();
    final staleStats = bridge.stats();
    await Future<void>.delayed(Duration.zero);
    channel.statsGate = null;

    final nextAttached = await bridge.attach();
    expect((nextAttached.lifetime, nextAttached.generation), (3, 0));
    final staleStatsCheck = expectLater(staleStats, throwsStateError);
    statsGate.complete();
    await staleStatsCheck;

    await publish(2, 1, 4);
    await publish(3, 1, 5);
    await publish(3, 0, 6);
    expect(events.map((event) => event.cursor), [3, 6]);

    await subscription.cancel();
    await bridge.dispose();
  });

  test('rows and sync reject responses carrying an older generation', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://one.example', session: 'a');
    expect(opened.generation, 1);

    Map<String, Object?> rowsPayload(int generation) => {
      'generation': generation,
      'session': 'a',
      'cursor': 7,
      'revision': 0,
      'ready': true,
      'durableLength': 0,
      'totalLength': 0,
      'windowStart': 0,
      'truncated': false,
      'items': <Object?>[],
    };
    Map<String, Object?> syncPayload(int generation) => {
      'generation': generation,
      'registration': opened.registration,
      'baseline': false,
      'cursor': 7,
      'events': [
        {'seq': 7, 'time': 1007, 'type': 'test/7', 'data': <String, Object?>{}},
      ],
      'snapshot': null,
      'draft': {'durableCursor': 7, 'items': <Object?>[], 'truncated': false},
    };

    channel.rowsResult = rowsPayload(0);
    await expectLater(bridge.rows('a'), throwsStateError);
    channel.syncResult = syncPayload(0);
    await expectLater(bridge.sync('a', opened.registration, sinceSeq: 6), throwsStateError);

    channel.rowsResult = rowsPayload(1);
    channel.syncResult = syncPayload(1);
    final rowsGate = channel.rowsGate = Completer<void>();
    final syncGate = channel.syncGate = Completer<void>();
    final staleRows = bridge.rows('a');
    final staleSync = bridge.sync('a', opened.registration, sinceSeq: 6);
    await Future<void>.delayed(Duration.zero);

    channel.generation = 2;
    final stats = await bridge.stats();
    expect(stats['generation'], 2);

    final rowsCheck = expectLater(staleRows, throwsStateError);
    final syncCheck = expectLater(staleSync, throwsStateError);
    rowsGate.complete();
    syncGate.complete();
    await rowsCheck;
    await syncCheck;

    channel.rowsGate = null;
    channel.syncGate = null;
    await bridge.dispose();
  });

  test('native message layout is optional, bounded and scoped to the current drain', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Map<String, Object?> entry(int seq, [Object? parts = 't']) => {'seq': seq, 'parts': parts};
    Future<NativeSessionSync> drain(Object? layout) async {
      channel.syncResult = {
        'generation': opened.generation,
        'registration': opened.registration,
        'baseline': false,
        'cursor': 8,
        'events': [
          _historyAssistantMessage(7, id: 'first', text: 'first'),
          _historyAssistantMessage(8, id: 'second', text: 'second'),
        ],
        'draft': {'durableCursor': 8, 'items': [], 'truncated': false},
        'assistantDisplay': [_historyDisplay(7, time: 1234, screenLine: false, isFinalAnswer: true)],
        'messageLayout': ?layout,
      };
      return bridge.sync('a', opened.registration, sinceSeq: 6);
    }

    AssistantMessageEvent project(NativeSessionSync sync, int index) =>
        sync.project(SessionLogEvent.fromJson(sync.events[index])) as AssistantMessageEvent;

    final valid = await drain([entry(7), entry(8)]);
    expect(project(valid, 0).displayParts?.text, 'first');
    expect(project(valid, 0).display?.isFinalAnswer, isTrue);
    expect(project(valid, 1).displayParts?.text, 'second');
    expect(() => valid.messageLayout.clear(), throwsUnsupportedError);
    expect(valid.events.first, isNot(contains('messageLayout')));

    for (final invalid in [
      null,
      't',
      [entry(6), entry(7)],
      [entry(7), entry(9)],
      [entry(7), entry(7)],
      [entry(8), entry(7)],
      [entry(7), entry(8, '')],
      [entry(7), entry(8, false)],
      [entry(7), entry(8, 't' * 8192)],
    ]) {
      final sync = await drain(invalid);
      expect(sync.messageLayout, isEmpty);
      final event = project(sync, 0);
      expect(event.displayParts, isNull);
      expect(event.display?.isFinalAnswer, isTrue);
      expect(event.message.text, 'first');
    }
    // A mismatched block kind cannot turn text into private reasoning.
    final mismatch = await drain([entry(7, 'r'), entry(8)]);
    expect(project(mismatch, 0).displayParts, isNull);
    expect(project(mismatch, 1).displayParts?.text, 'second');
  });

  test('page projections cannot expose injected prompts or refer to a different page', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Future<HistoryPage> page(int first) {
      channel.historyResult = {
        'generation': opened.generation,
        'session': 'a',
        'registration': opened.registration,
        'beforeSeq': 6,
        'hasMore': true,
        'events': [
          {
            'seq': 4,
            'time': 1004,
            'type': 'user/message',
            'data': {
              'role': 'user',
              'source': {'kind': 'runtime-context'},
              'content': [
                {'type': 'text', 'text': 'hidden'},
              ],
            },
          },
          _historyAssistantMessage(5, id: 'reply', text: 'visible'),
        ],
        'messageLayout': [
          {'seq': first, 'parts': 't'},
          {'seq': 5, 'parts': 't'},
        ],
      };
      return bridge.history('a', opened.registration, before: 6, through: 8);
    }

    final valid = await page(4);
    expect((valid.events.first as UserMessageEvent).displayParts, isNull);
    expect((valid.events.last as AssistantMessageEvent).displayParts?.text, 'visible');
    final outside = await page(3);
    expect((outside.events.last as AssistantMessageEvent).displayParts, isNull);
  });

  for (final invalid in ['offset', 'transfer', 'registration', 'owner', 'truncated']) {
    test('rejects a changed or incomplete history continuation ($invalid)', () async {
      final channel = _BridgeChannel()..install();
      final bridge = NativeSessionBridge();
      addTearDown(bridge.dispose);
      await bridge.attach();
      final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
      var current = true;
      var calls = 0;
      channel.historyReply = (args) {
        final last = ++calls == 2;
        if (last && invalid == 'owner') current = false;
        return {
          'session': 'a',
          'generation': opened.generation,
          'registration': last && invalid == 'registration' ? 999 : opened.registration,
          'beforeSeq': 4,
          'transfer': last && invalid == 'transfer' ? 'other' : 'original',
          'offset': last && invalid != 'offset' ? 131072 : 0,
          'chunk': last ? (invalid == 'truncated' ? ' ' : ']') : '[${' ' * 131071}',
          'done': last,
          'hasMore': false,
        };
      };
      await expectLater(
        bridge.history('a', opened.registration, before: 4, through: 3, receiptLookup: true, stillCurrent: () => current),
        invalid == 'registration' || invalid == 'owner' ? throwsStateError : throwsFormatException,
      );
      expect(calls, 2);
      final args = channel.calls.last.arguments as Map;
      expect((args['throughSeq'], args['receiptLookup'], args['transfer'], args['offset']), (3, true, 'original', 131072));
    });
  }

  test('receipt pages pin the snapshot cursor even with no records in the initial window', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Future<HistoryPage> receipts(int before, int through, {bool fork = false}) => bridge.history(
      'a',
      opened.registration,
      before: before,
      through: through,
      receiptLookup: true,
      lookupOnly: fork,
    );
    await expectLater(receipts(0, 3), throwsArgumentError);
    await expectLater(receipts(5, 3), throwsArgumentError);
    await expectLater(receipts(3, 3, fork: true), throwsArgumentError);
    expect(channel.calls.where((call) => call.method == 'history'), isEmpty);
    channel.historyResult = {
      'generation': opened.generation,
      'session': 'a',
      'registration': opened.registration,
      'beforeSeq': 4,
      'hasMore': true,
      'events': [_historyAssistantMessage(3, id: 'screen:one', text: 'heard')],
    };
    expect((await receipts(4, 3)).events.single.seq, 3);
    final args = channel.calls.last.arguments as Map;
    expect(args['receiptLookup'], isTrue);
    expect(args.containsKey('lookupOnly'), isFalse);
    expect(args['throughSeq'], 3);
    channel.historyResult!['beforeSeq'] = 3;
    await expectLater(receipts(3, 3), throwsFormatException);
    channel.historyResult!['events'] = [];
    await expectLater(receipts(3, 3), throwsFormatException);
    channel.historyResult!['hasMore'] = false;
    expect((await receipts(3, 3)).events, isEmpty);
  });

  test('fork lookups require a single positive prompt boundary and reject missing events', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Future<HistoryPage> lookup(int before, int through) =>
        bridge.history('a', opened.registration, before: before, through: through, lookupOnly: true);
    await expectLater(lookup(0, 0), throwsArgumentError);
    await expectLater(lookup(2, 3), throwsArgumentError);
    expect(channel.calls.where((call) => call.method == 'history'), isEmpty);
    channel.historyResult = {
      'generation': opened.generation,
      'session': 'a',
      'registration': opened.registration,
      'beforeSeq': 3,
      'hasMore': false,
      'events': [_historyAssistantMessage(1, id: 'reply', text: 'answer')],
    };
    await expectLater(lookup(3, 3), throwsFormatException);
    expect((channel.calls.last.arguments as Map)['lookupOnly'], isTrue);
    channel.historyResult!['events'] = [];
    await expectLater(lookup(3, 3), throwsFormatException);
    final end = await bridge.history('a', opened.registration, before: 3, through: 3);
    expect(end.events, isEmpty);
    expect(end.hasMore, isFalse);
    channel.historyResult!['events'] = [_historyAssistantMessage(2, id: 'reply', text: 'answer')];
    expect((await lookup(3, 3)).events.single.seq, 2);
  });

  test('history parses optional assistantDisplay and falls back on invalid metadata', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    Future<HistoryPage> load(int before, List<Map<String, Object?>> events, {Object? assistantDisplay}) async {
      channel.historyResult = {
        'generation': opened.generation,
        'session': 'a',
        'registration': opened.registration,
        'beforeSeq': before,
        'hasMore': true,
        'events': events,
        'assistantDisplay': ?assistantDisplay,
      };
      final page = await bridge.history('a', opened.registration, before: before, through: before);
      expect(channel.calls.last.method, 'history');
      expect(channel.calls.last.arguments, {
        'lifetime': 1,
        'session': 'a',
        'registration': opened.registration,
        'beforeSeq': before,
        'throughSeq': before,
      });
      return page;
    }

    final valid = await load(
      10,
      [
        _historyAssistantMessage(7, id: 'screen:reply', text: 'first'),
        _historyAssistantMessage(8, id: 'reply', text: 'second'),
        {
          'type': 'turn/end',
          'seq': 9,
          'time': 1009,
          'data': {
            'turn': 1,
            'reason': {'kind': 'completed'},
          },
        },
      ],
      assistantDisplay: [
        _historyDisplay(7, time: 7000, screenLine: true, isFinalAnswer: true),
        _historyDisplay(8, time: 8000, screenLine: false, isFinalAnswer: false),
      ],
    );
    expect(valid.hasMore, isTrue);
    expect(valid.events.map((event) => event.seq), [7, 8, 9]);
    final first = valid.events[0] as AssistantMessageEvent;
    expect((first.message.id, first.message.text), ('screen:reply', 'first'));
    expect(first.time, DateTime.fromMillisecondsSinceEpoch(1007));
    expect(first.display, (time: DateTime.fromMillisecondsSinceEpoch(7000), screenLine: true, isFinalAnswer: true));
    expect(first.data.containsKey('assistantDisplay'), isFalse);
    final second = valid.events[1] as AssistantMessageEvent;
    expect((second.message.id, second.message.text), ('reply', 'second'));
    expect(second.time, DateTime.fromMillisecondsSinceEpoch(1008));
    expect(second.display, (time: DateTime.fromMillisecondsSinceEpoch(8000), screenLine: false, isFinalAnswer: false));
    expect(valid.events[2].type, 'turn/end');

    final events = [
      _historyAssistantMessage(7, id: 'reply', text: 'kept-7'),
      _historyAssistantMessage(8, id: 'screen:brief', text: 'kept-8'),
    ];
    final valid7 = _historyDisplay(7, time: 7000, screenLine: false, isFinalAnswer: true);
    final valid8 = _historyDisplay(8, time: 8000, screenLine: true, isFinalAnswer: false);
    Future<void> fallback(Object? assistantDisplay, {required String reason}) async {
      final page = await load(9, events, assistantDisplay: assistantDisplay);
      expect(page.events.map((event) => event.seq), [7, 8], reason: reason);
      final messages = page.events.whereType<AssistantMessageEvent>().toList();
      expect(messages.map((event) => event.display), [null, null], reason: reason);
      expect(messages.map((event) => event.message.text), ['kept-7', 'kept-8'], reason: reason);
      expect(messages.map((event) => event.message.id), ['reply', 'screen:brief'], reason: reason);
    }

    await fallback(null, reason: 'missing');
    for (final invalid in <String, Object?>{
      'non-list': 'bad',
      'malformed entry': [
        valid7,
        {'seq': 8, 'time': 8000, 'screenLine': true},
      ],
      'wrong field type': [
        valid7,
        {'seq': 8, 'time': 8000, 'screenLine': 1, 'isFinalAnswer': false},
      ],
      'negative time': [valid7, _historyDisplay(8, time: -1, screenLine: true, isFinalAnswer: false)],
      'duplicate seq': [valid7, valid7, valid8],
      'seq beyond page': [valid7, _historyDisplay(10, time: 10000, screenLine: false, isFinalAnswer: true)],
      'seq before page': [valid7, _historyDisplay(6, time: 6000, screenLine: false, isFinalAnswer: false)],
    }.entries) {
      await fallback(invalid.value, reason: invalid.key);
    }

    final many = await load(
      501,
      List.generate(501, (seq) => _historyAssistantMessage(seq, id: 'm$seq', text: 't$seq')),
      assistantDisplay: List.generate(
        501,
        (seq) => _historyDisplay(seq, time: 1000 + seq, screenLine: false, isFinalAnswer: false),
      ),
    );
    expect(many.events, hasLength(501));
    final manyMessages = many.events.whereType<AssistantMessageEvent>().toList();
    expect(manyMessages.map((event) => event.message.text).take(2), ['t0', 't1']);
    expect(manyMessages.every((event) => event.display == null), isTrue);
  });

  test('history screenLine conflicts fall back one row without dropping messages', () async {
    final channel = _BridgeChannel()..install();
    final bridge = NativeSessionBridge();
    addTearDown(bridge.dispose);
    await bridge.attach();
    final opened = await bridge.open(binding: 1, host: 'https://example.com', session: 'a');
    channel.historyResult = {
      'generation': opened.generation,
      'session': 'a',
      'registration': opened.registration,
      'beforeSeq': 10,
      'hasMore': false,
      'events': [
        _historyAssistantMessage(7, id: 'plain', text: 'kept-7'),
        _historyAssistantMessage(8, id: 'screen:brief', text: 'kept-8'),
        _historyAssistantMessage(9, id: 'screen:valid', text: 'kept-9'),
      ],
      'assistantDisplay': [
        _historyDisplay(7, time: 7000, screenLine: true, isFinalAnswer: true),
        _historyDisplay(8, time: 8000, screenLine: false, isFinalAnswer: true),
        _historyDisplay(9, time: 9000, screenLine: true, isFinalAnswer: true),
      ],
    };
    final page = await bridge.history('a', opened.registration, before: 10, through: 10);
    expect(page.hasMore, isFalse);
    expect(page.events.map((event) => event.seq), [7, 8, 9]);
    final messages = page.events.whereType<AssistantMessageEvent>().toList();
    expect(messages.map((event) => (event.message.id, event.message.text)), [
      ('plain', 'kept-7'),
      ('screen:brief', 'kept-8'),
      ('screen:valid', 'kept-9'),
    ]);
    expect(messages[0].display, isNull);
    expect(messages[1].display, isNull);
    expect(messages[0].time, DateTime.fromMillisecondsSinceEpoch(1007));
    expect(messages[1].time, DateTime.fromMillisecondsSinceEpoch(1008));
    expect(messages[2].display, (
      time: DateTime.fromMillisecondsSinceEpoch(9000),
      screenLine: true,
      isFinalAnswer: true,
    ));
    expect(messages[2].time, DateTime.fromMillisecondsSinceEpoch(1009));
  });
}

Map<String, Object?> _historyAssistantMessage(int seq, {required String id, required String text}) => {
  'type': 'assistant/message',
  'seq': seq,
  'time': 1000 + seq,
  'data': {
    'turn': 1,
    'step': 1,
    'message': {
      'id': id,
      'role': 'assistant',
      'content': [
        {'type': 'text', 'text': text},
      ],
      'source': {'kind': 'model'},
    },
  },
};

Map<String, Object?> _historyDisplay(
  int seq, {
  required int time,
  required bool screenLine,
  required bool isFinalAnswer,
}) => {'seq': seq, 'time': time, 'screenLine': screenLine, 'isFinalAnswer': isFinalAnswer};
