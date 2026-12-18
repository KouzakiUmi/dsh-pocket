import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/native_draft_replay.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/session_sync_host.dart';

const _channel = MethodChannel('dsh/native/draft_replay');

Map<String, Object> _run(String text, {int index = 0, int count = 64, String type = 'text'}) => {
  'type': '$type-chunks',
  'time0': 1000,
  'index': index,
  'texts': List.filled(count, text),
  'dt': List.filled(count - 1, 1),
};

List<Map<String, Object?>> _reduce(MethodCall call) {
  expect(call.method, 'reduce');
  return [
    for (final row in call.arguments as List)
      {
        'type': row['type'] == 'text-chunks' ? 'text-delta' : 'reasoning-delta',
        'index': row['index'],
        'text': (row['texts'] as List).join(),
      },
  ];
}

void main() {
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  tearDown(() {
    bus.setMockMethodCallHandler(_channel, null);
    NativeDraftReplay.debugEnabled = null;
  });

  test('compact runs stay separated by block boundaries and opaque records never cross the channel', () async {
    final records = [
      _run('思', type: 'reasoning', index: 9),
      {
        'type': 'tool-call-chunks',
        'args': ['private-tool-argument'],
      },
      _run('🌱', index: 12),
      {
        'type': 'chunk',
        'chunk': {'type': 'block-start', 'blockType': 'text', 'index': 12},
      },
      _run('new', index: 12),
      _run('short', count: 2),
    ];
    final calls = <MethodCall>[];
    bus.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      return _reduce(call);
    });
    final replay = (await NativeDraftReplay.prepare(records))!;
    final payload = calls.single.arguments as List;
    expect(payload.map((r) => r['index']), [0, 2, 4]);
    for (final row in payload) {
      expect((row as Map).keys, unorderedEquals(['type', 'index', 'texts']));
    }
    expect(identical(replay[1], records[1]), isTrue);
    expect(identical(replay[3], records[3]), isTrue);
    expect(identical(replay[5], records[5]), isTrue);
    expect(records[0]['type'], 'reasoning-chunks');
    final reduced = expandCompactStream(replay);
    expect((reduced.first.chunk as ReasoningDeltaChunk).text, '思' * 64);
    expect((reduced.first.chunk as ReasoningDeltaChunk).blockIndex, 9);
    expect((reduced[1].chunk as ToolCallDeltaChunk).argumentsDelta, 'private-tool-argument');
    expect(reduced[3].chunk, isA<BlockStartChunk>());
    expect((reduced[2].chunk as TextDeltaChunk).text, '🌱' * 64);
    expect((reduced[4].chunk as TextDeltaChunk).text, 'new' * 64);
    expect((reduced[4].chunk as TextDeltaChunk).blockIndex, 12);
  });

  test('resync fixture keeps identical assistant rows and tool status through the final reply', () async {
    bus.setMockMethodCallHandler(_channel, (call) async => _reduce(call));
    final original = ChatTranscript();
    final reduced = ChatTranscript();
    final fixture = File('../packages/dsh_client/test/fixtures/follow_approval_with_resync.jsonl');
    var prepared = 0;
    for (final line in fixture.readAsLinesSync().where((line) => line.trim().isNotEmpty)) {
      final frame = jsonDecode(line) as Map<String, dynamic>;
      final attempt = frame['assistantStream']?['activeAttempt'];
      final isResync = attempt != null;
      original.apply(parseFollowFrame('s', frame, isResync: isResync));
      if (isResync) {
        final stream = await NativeDraftReplay.prepare(attempt['stream'] as List);
        expect(stream, isNotNull);
        attempt['stream'] = stream;
        prepared++;
      }
      reduced.apply(parseFollowFrame('s', frame, isResync: isResync));
      expect(reduced.items.map((item) => item.key), original.items.map((item) => item.key));
      expect(
        reduced.items.whereType<AssistantChatItem>().map((row) => (row.text, row.reasoning, row.streaming)),
        original.items.whereType<AssistantChatItem>().map((row) => (row.text, row.reasoning, row.streaming)),
      );
      expect(
        reduced.items.whereType<ToolChatItem>().map((tool) => (tool.status, tool.approvalOutcome, tool.resultText)),
        original.items.whereType<ToolChatItem>().map((tool) => (tool.status, tool.approvalOutcome, tool.resultText)),
      );
    }
    expect(prepared, 1);
    expect(reduced.running, isFalse);
    expect(reduced.items.whereType<ToolChatItem>().single.status, ToolStatus.succeeded);
  });

  test('small and oversized runs bypass Android', () async {
    var calls = 0;
    bus.setMockMethodCallHandler(_channel, (call) async {
      calls++;
      return _reduce(call);
    });
    for (final input in [
      [_run('hi', count: 63)],
      [_run('x' * 4001)],
      [_run('x', count: 16385)],
      List.filled(129, _run('x')),
    ]) {
      expect(await NativeDraftReplay.prepare(input), isNull);
    }
    expect(calls, 0);
  });

  test('channel errors and mismatched results discard the complete native batch', () async {
    final records = [_run('a'), _run('b')];
    for (final invalid in ['text', 'type', 'index']) {
      bus.setMockMethodCallHandler(_channel, (call) async {
        final response = _reduce(call);
        response.last[invalid] = 'invalid';
        return response;
      });
      expect(await NativeDraftReplay.prepare(records), isNull);
    }
    bus.setMockMethodCallHandler(_channel, (call) async => throw PlatformException(code: 'unavailable'));
    expect(await NativeDraftReplay.prepare(records), isNull);
    bus.setMockMethodCallHandler(_channel, null);
    expect(await NativeDraftReplay.prepare(records), isNull);
  });

  for (final native in [true, false]) {
    test(
      'real follow watch restores a draft and accepts its next live index (native=$native)',
      () => HttpOverrides.runWithHttpOverrides(() async {
        NativeDraftReplay.debugEnabled = true;
        var calls = 0;
        bus.setMockMethodCallHandler(_channel, (call) async {
          calls++;
          return native ? _reduce(call) : null;
        });
        final h = await SyncHarness.start(initialSnapshot: false);
        try {
          final follow = h.follows.single;
          follow.socket.item(follow.id, {
            ...syncSnapshot(1),
            'assistantStream': {
              'revision': 84,
              'activeAttempt': {
                'attemptId': 'active',
                'turn': 1,
                'step': 1,
                'startedAfterSeq': 0,
                'nextIndex': 65,
                'stream': [
                  {
                    'type': 'chunk',
                    'time': 999,
                    'chunk': {'type': 'block-start', 'index': 0, 'blockType': 'text'},
                  },
                  _run('答'),
                ],
              },
            },
          });
          AssistantChatItem? draft() => h.state.items.whereType<AssistantChatItem>().firstOrNull;
          await waitSync(() => draft() != null, 'active draft');
          expect(calls, 1);
          expect(draft()!.text, '答' * 64);
          expect(draft()!.key, 'm1.1');
          for (final index in [64, 65]) {
            follow.socket.item(follow.id, {
              'type': 'assistant-stream',
              'frame': {
                'type': 'chunk',
                'attemptId': 'active',
                'revision': index + 21,
                'index': index,
                'time': 1100,
                'chunk': {'type': 'text-delta', 'index': 0, 'text': index == 64 ? 'duplicate' : '🌱'},
              },
            });
          }
          await waitSync(() => draft()!.text.endsWith('🌱'), 'next live chunk');
          expect(draft()!.text, '${'答' * 64}🌱');
          follow.socket.item(follow.id, {
            'type': 'event',
            'event': {
              'type': 'assistant/message',
              'seq': 1,
              'time': 1200,
              'data': {
                'turn': 1,
                'step': 1,
                'message': {
                  'role': 'assistant',
                  'content': [
                    {'type': 'text', 'text': 'committed'},
                  ],
                  'source': {'kind': 'llm'},
                },
              },
            },
          });
          await waitSync(() => draft()?.seq == 1, 'durable reply');
          expect(h.state.items.whereType<AssistantChatItem>(), hasLength(1));
          expect(draft()!.key, 'm1.1');
          expect(draft()!.text, 'committed');
          expect(draft()!.streaming, isFalse);
          expect(h.follows, hasLength(1));
          expect(calls, 1);
          expect(h.boundary, isEmpty);
        } finally {
          await h.close();
        }
      }, RealSyncHttp()),
    );
  }
}
