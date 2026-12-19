import 'dart:async';
import 'dart:io';

import 'package:dsh_app/state/native_draft_replay.dart';
import 'package:dsh_app/state/native_live_draft.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/session_sync_host.dart';

const _channel = MethodChannel('dsh/native/draft_replay');
const _start = AssistantStreamStarted('private', 1, turn: 1, step: 1, startedAfterSeq: 0);

AssistantChunkEvent _delta(int i, {StreamChunk? chunk, int? revision, String id = 'private'}) => AssistantChunkEvent(
  id,
  revision ?? i + 2,
  index: i,
  time: DateTime.utc(2026),
  chunk: chunk ?? TextDeltaChunk(7, '$i/'),
);

Object _reduce(MethodCall call) {
  final row = (call.arguments as List).single as Map;
  return [
    {
      'index': 0,
      'type': row['type'] == 'text-chunks' ? 'text-delta' : 'reasoning-delta',
      'text': (row['texts'] as List).join(),
    },
  ];
}

void main() {
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  late NativeLiveDraft live;
  late ChatTranscript transcript;
  late List<DshEvent> applied;
  late List<MethodCall> calls;
  setUp(() {
    calls = [];
    bus.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      return _reduce(call);
    });
    applied = [];
    transcript = ChatTranscript()..apply(_start);
    live = NativeLiveDraft((event) {
      applied.add(event);
      return transcript.apply(event);
    });
  });
  tearDown(() {
    bus.setMockMethodCallHandler(_channel, null);
    NativeDraftReplay.debugEnabled = null;
    // Check after dispatch. Assertions inside an async mock would be caught
    // by the same fallback that handles a platform error.
    for (final call in calls) {
      expect(call.method, 'reduce');
      final row = (call.arguments as List).single as Map;
      expect(row.keys, unorderedEquals(['type', 'index', 'texts']));
      expect(row['index'], 0);
      expect(row['texts'], hasLength(64));
    }
  });

  AssistantChatItem draft() => transcript.items.whereType<AssistantChatItem>().single;

  test('only consecutive accepted deltas merge, and the tail keeps its absolute index', () async {
    live.apply(_delta(0));
    expect(draft().text, '0/');
    for (var i = 1; i < 68; i++) {
      live.apply(_delta(i));
    }
    await Future<void>.delayed(Duration.zero);
    expect(applied, hasLength(1));
    live.flush();
    expect(calls, hasLength(1));
    expect(applied.whereType<AssistantChunkEvent>().map((e) => e.index), [0, 64, 65, 66, 67]);
    expect((applied[1] as AssistantChunkEvent).revision, 66);
    expect(draft().text, List.generate(68, (i) => '$i/').join());
    expect(live.apply(_delta(67, revision: 70)), isFalse);
    for (var i = 68; i <= 132; i++) {
      live.apply(_delta(i, revision: i + 3, chunk: const ReasoningDeltaChunk(9, '思🌱')));
    }
    await Future<void>.delayed(Duration.zero);
    live.flush();
    expect(calls, hasLength(2));
    expect(draft().reasoning, '思🌱' * 65);
    expect(draft().key, 'm1.1');
    expect(applied.last, isA<AssistantChunkEvent>().having((e) => e.index, 'index', 132));
  });

  test('gaps, other attempts, block changes and tools interrupt short runs', () async {
    for (var i = 0; i < 63; i++) {
      live.apply(_delta(i));
    }
    expect(live.apply(_delta(63, id: 'unknown')), isFalse);
    live.apply(_delta(64, chunk: const TextDeltaChunk(8, 'end')));
    live.apply(_delta(65, chunk: const ReasoningDeltaChunk(9, 'why')));
    live.apply(
      _delta(
        66,
        chunk: const ToolCallDeltaChunk(10, id: 't', name: 'search', argumentsDelta: '{}'),
      ),
    );
    expect(draft().text, endsWith('62/end'));
    expect(draft().reasoning, 'why');
    expect(transcript.items.whereType<ToolChatItem>().single.arguments, '{}');
    for (var i = 67; i < 147; i++) {
      live.apply(_delta(i, revision: i + (i < 110 ? 2 : 3)));
    }
    live.flush();
    await Future<void>.delayed(Duration.zero);
    expect(calls, isEmpty);
    expect(applied, hasLength(147));
  });

  test('immediate publication or cancellation skips dispatch without losing the next burst', () async {
    for (var i = 0; i < 256; i++) {
      live.apply(_delta(i));
    }
    live.flush();
    expect(draft().text, List.generate(256, (i) => '$i/').join());
    for (var i = 256; i <= 320; i++) {
      live.apply(_delta(i));
    }
    live.apply(const AssistantStreamEnded('private', 323, index: 321, committed: false));
    expect(transcript.items, isEmpty);
    live.apply(_start);
    for (var i = 0; i < 70; i++) {
      live.apply(_delta(i, chunk: ReasoningDeltaChunk(5, 'next$i/')));
    }
    await Future<void>.delayed(Duration.zero);
    live.flush();
    final record = (calls.single.arguments as List).single as Map;
    expect(record['type'], 'reasoning-chunks');
    expect(record['texts'], List.generate(64, (i) => 'next${i + 1}/'));
    expect(draft().reasoning, List.generate(70, (i) => 'next$i/').join());
  });

  test('a pending merge never blocks approval or overwrites a replacement attempt', () async {
    final reply = Completer<void>();
    bus.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      await reply.future;
      return _reduce(call);
    });
    for (var i = 0; i <= 64; i++) {
      live.apply(_delta(i));
    }
    await Future<void>.delayed(Duration.zero);
    expect(calls, hasLength(1));
    live.apply(const ApprovalRequestedEvent(ApprovalRequest(eventId: 'ask', sessionId: 's', toolName: 'test')));
    expect(transcript.pendingApprovals, contains('ask'));
    expect(draft().text, endsWith('64/'));
    live.apply(const HostRequestCancelledEvent('ask'));
    live.apply(const AssistantStreamEnded('private', 67, index: 65, committed: false));
    expect(transcript.items, isEmpty);
    live.apply(_start);
    for (var i = 0; i <= 64; i++) {
      live.apply(_delta(i, chunk: const TextDeltaChunk(7, 'new')));
    }
    reply.complete();
    await Future<void>.delayed(Duration.zero);
    live.flush();
    expect(calls, hasLength(1));
    expect(draft().text, 'new' * 65);
    expect(transcript.pendingApprovals, isEmpty);
  });

  testWidgets('a timed-out reply cannot replace a resynced draft or block another merge', (tester) async {
    final late = Completer<void>();
    bus.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      if (calls.length == 1) await late.future;
      return _reduce(call);
    });
    for (var i = 0; i <= 64; i++) {
      live.apply(_delta(i));
    }
    await tester.pump();
    expect(calls, hasLength(1));
    live.apply(
      SessionSnapshotEvent.fromJson('s', {
        'assistantStream': {
          'revision': 100,
          'activeAttempt': {
            'attemptId': 'private',
            'turn': 1,
            'step': 1,
            'nextIndex': 80,
            'stream': [
              {
                'type': 'text-chunks',
                'index': 7,
                'texts': ['new/'],
              },
            ],
          },
        },
      }, isResync: true),
    );
    expect(draft().text, 'new/');
    expect(live.apply(_delta(79, revision: 101)), isFalse);
    await tester.pump(const Duration(milliseconds: 501));
    for (var i = 80; i <= 144; i++) {
      live.apply(_delta(i, revision: i + 22));
    }
    await tester.pump();
    late.complete();
    await tester.pump();
    live.flush();
    expect(calls, hasLength(2));
    expect(applied.whereType<AssistantChunkEvent>().map((e) => e.index).skip(65), [79, 80, 144]);
    expect(draft().text, 'new/${List.generate(65, (i) => '${i + 80}/').join()}');
  });

  test('corrupt results replay original frames, oversize text never enters the channel', () async {
    bus.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      return [
        {'type': 'text-delta', 'index': 0, 'text': 'wrong'},
      ];
    });
    for (var i = 0; i <= 64; i++) {
      live.apply(_delta(i));
    }
    await Future<void>.delayed(Duration.zero);
    live.flush();
    expect(applied, hasLength(65));
    expect(draft().text, List.generate(65, (i) => '$i/').join());
    for (var i = 65; i < 135; i++) {
      live.apply(_delta(i, chunk: TextDeltaChunk(7, 'x' * 4001)));
    }
    live.flush();
    await Future<void>.delayed(Duration.zero);
    expect(calls, hasLength(1));
    expect(applied, hasLength(135));
  });

  test(
    'real follow publishes a live burst even when Android never answers before the next frame',
    () => HttpOverrides.runWithHttpOverrides(() async {
      NativeDraftReplay.debugEnabled = true;
      final reply = Completer<void>();
      bus.setMockMethodCallHandler(_channel, (call) async {
        calls.add(call);
        await reply.future;
        return _reduce(call);
      });
      // Socket delivery can span several UI frames on a loaded runner. Hold
      // the first publication until the test has a native call in flight,
      // then let the real publication timer run without waiting for its reply.
      final publish = Completer<void>();
      final h = await runZoned(
        () => SyncHarness.start(),
        zoneSpecification: ZoneSpecification(
          createTimer: (self, parent, zone, duration, callback) {
            if (duration != const Duration(milliseconds: 32) || publish.isCompleted) {
              return parent.createTimer(zone, duration, callback);
            }
            return parent.createTimer(zone, duration, () => publish.future.then((_) => callback()));
          },
        ),
      );
      try {
        final follow = h.follows.single;
        void send(Map<String, Object> frame) =>
            follow.socket.item(follow.id, {'type': 'assistant-stream', 'frame': frame});
        send({'type': 'start', 'attemptId': 'private', 'revision': 1, 'turn': 1, 'step': 1, 'startedAfterSeq': 0});
        for (var i = 0; i < 256; i++) {
          // A single socket delivery can flush two full batches before the
          // async merge starts. Establish the held call before sending the tail.
          if (i == 128) {
            await waitSync(() => calls.isNotEmpty, 'live merge dispatched');
            publish.complete();
          }
          send({
            'type': 'chunk',
            'attemptId': 'private',
            'revision': i + 2,
            'index': i,
            'time': 100 + i,
            'chunk': {'type': 'text-delta', 'index': 7, 'text': 'x'},
          });
        }
        await waitSync(
          () => h.state.items.whereType<AssistantChatItem>().firstOrNull?.text.length == 256,
          'live burst',
        );
        expect(calls, isNotEmpty);
        expect(h.follows, hasLength(1));
        send({
          'type': 'end',
          'attemptId': 'private',
          'revision': 258,
          'index': 256,
          'outcome': {'kind': 'aborted'},
        });
        await waitSync(() => h.state.items.whereType<AssistantChatItem>().isEmpty, 'aborted draft');
        reply.complete();
        await Future<void>.delayed(Duration.zero);
        expect(h.state.items.whereType<AssistantChatItem>(), isEmpty);
        expect(h.boundary, isEmpty);
      } finally {
        if (!publish.isCompleted) publish.complete();
        if (!reply.isCompleted) reply.complete();
        await h.close();
      }
    }, RealSyncHttp()),
  );
}
