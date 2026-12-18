import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/native_draft_replay.dart';
import 'package:dsh_app/state/native_live_draft.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

// Cross-end regression for reconnect and live drafts. Instead of a Dart
// mock that re-implements the merge, the raw StandardMethodCodec bytes are
// forwarded to a real JVM harness (`DraftBridge`, no package) supplied through
// DSH_DRAFT_CLASSPATH. Each stdin/stdout line carries one base64 codec message;
// the literal `detach` unbinds the plugin (ack `detached`), an unbound or absent
// reply is `missing`, and closing stdin (EOF) exits the harness. The whole group
// is skipped when the classpath is not configured.
const _channelName = 'dsh/native/draft_replay';

Map<String, Object> _run(String text, {int index = 0, int count = 64, String type = 'text'}) => {
  'type': '$type-chunks',
  'time0': 1000,
  'index': index,
  'texts': List.filled(count, text),
  'dt': List.filled(count - 1, 1),
};

// Minimal follow frames for the live-ordering comparison. Both codecs tolerate
// absent header/projections, so a snapshot only needs cursor, records and the
// assistantStream baseline. Shapes mirror follow_approval_with_resync.jsonl.
Map<String, Object?> _snap({
  required int cursor,
  List<Object?> records = const [],
  Map<String, Object?>? activeAttempt,
  int revision = 0,
}) => {
  'type': 'snapshot',
  'cursor': cursor,
  'records': records,
  'hasMore': false,
  'assistantStream': {'revision': revision, 'activeAttempt': ?activeAttempt},
};

Map<String, Object?> _ev(String type, int seq, Map<String, Object?> data) => {
  'type': 'event',
  'event': {'type': type, 'seq': seq, 'time': 1000 + seq, 'data': data},
};

Map<String, Object?> _start(String attempt, int revision, int turn, int step, int after) => {
  'type': 'assistant-stream',
  'frame': {
    'type': 'start',
    'attemptId': attempt,
    'revision': revision,
    'turn': turn,
    'step': step,
    'startedAfterSeq': after,
  },
};

Map<String, Object?> _chunk(String attempt, int revision, int index, Map<String, Object?> chunk) => {
  'type': 'assistant-stream',
  'frame': {
    'type': 'chunk',
    'attemptId': attempt,
    'revision': revision,
    'index': index,
    'time': 1000 + revision,
    'chunk': chunk,
  },
};

Map<String, Object?> _end(String attempt, int revision, int index, Map<String, Object?> outcome) => {
  'type': 'assistant-stream',
  'frame': {'type': 'end', 'attemptId': attempt, 'revision': revision, 'index': index, 'outcome': outcome},
};

Map<String, Object?> _msg(int seq, int turn, int step, String text, {String reasoning = ''}) =>
    _ev('assistant/message', seq, {
      'turn': turn,
      'step': step,
      'message': {
        'role': 'assistant',
        'content': [
          if (reasoning.isNotEmpty) {'type': 'reasoning', 'text': reasoning},
          {'type': 'text', 'text': text},
        ],
        'source': {'kind': 'model'},
        'id': 'msg$seq',
      },
    });

// The row projection the JVM bridge returns for the Kotlin transcript.
List<List<Object?>> _rows(ChatTranscript transcript) => [
  for (final item in transcript.items)
    [
      item.key,
      if (item is AssistantChatItem) ...[item.text, item.reasoning, item.streaming, item.interrupted],
      if (item is ToolChatItem) ...[
        item.status.name.toLowerCase(),
        item.approvalOutcome?.name.toLowerCase() ?? '',
        item.resultText,
      ],
    ],
];

class _DraftBridge {
  _DraftBridge(this._process)
    : _lines = StreamIterator<String>(_process.stdout.transform(utf8.decoder).transform(const LineSplitter()));

  final Process _process;
  final StreamIterator<String> _lines;

  // Optional hook to corrupt an otherwise valid native result before it is
  // handed back to Dart, exercising the whole-batch fallback on a lossy reply.
  Object? Function(Object? result)? transform;
  int calls = 0;

  static Future<_DraftBridge> start(String classpath) async {
    final process = await Process.start('java', ['-cp', classpath, 'DraftBridge']);
    unawaited(process.stderr.drain<void>());
    return _DraftBridge(process);
  }

  Future<ByteData?> call(ByteData? message) async {
    if (message == null) return null;
    calls++;
    final bytes = message.buffer.asUint8List(message.offsetInBytes, message.lengthInBytes);
    _process.stdin.writeln(base64.encode(bytes));
    await _process.stdin.flush();
    if (!await _lines.moveNext()) return null;
    final line = _lines.current;
    if (line == 'missing') return null;
    var envelope = ByteData.sublistView(Uint8List.fromList(base64.decode(line)));
    final hook = transform;
    if (hook != null) {
      final result = const StandardMethodCodec().decodeEnvelope(envelope);
      envelope = const StandardMethodCodec().encodeSuccessEnvelope(hook(result));
    }
    return envelope;
  }

  Future<Object?> project(Map<String, dynamic> frame) async {
    _process.stdin.writeln(jsonEncode(frame));
    await _process.stdin.flush();
    expect(await _lines.moveNext(), isTrue);
    return jsonDecode(_lines.current);
  }

  Future<void> detach() async {
    _process.stdin.writeln('detach');
    await _process.stdin.flush();
    expect(await _lines.moveNext(), isTrue);
    expect(_lines.current, 'detached');
  }

  Future<void> close() async {
    await _process.stdin.close();
    await _lines.cancel();
    expect(await _process.exitCode, 0);
  }
}

void main() {
  final classpath = Platform.environment['DSH_DRAFT_CLASSPATH'];
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  group('native draft bridge (JVM)', () {
    late _DraftBridge bridge;

    setUp(() async {
      bridge = await _DraftBridge.start(classpath!);
      bus.setMockMessageHandler(_channelName, bridge.call);
    });

    tearDown(() async {
      bus.setMockMessageHandler(_channelName, null);
      await bridge.close();
    });

    test('Kotlin and Dart agree at every frame of the resync fixture', () async {
      final transcript = ChatTranscript();
      final fixture = File('../packages/dsh_client/test/fixtures/follow_approval_with_resync.jsonl');
      var number = 0;
      for (final line in fixture.readAsLinesSync().where((line) => line.trim().isNotEmpty)) {
        number++;
        final frame = jsonDecode(line) as Map<String, dynamic>;
        final nativeRows = await bridge.project(frame);
        final attempt = frame['assistantStream']?['activeAttempt'];
        if (attempt != null) {
          final reduced = await NativeDraftReplay.prepare(attempt['stream'] as List);
          expect(reduced, isNotNull, reason: 'snapshot at frame $number');
          attempt['stream'] = reduced;
        }
        transcript.apply(parseFollowFrame('s', frame, isResync: attempt != null));
        expect(nativeRows, _rows(transcript), reason: 'frame $number');
      }
      expect(number, 130);
      expect(bridge.calls, 1);
      expect(transcript.running, isFalse);
    });

    test('live bursts use the JVM result at the original last index', () async {
      // Do not include JVM startup in the live request timeout.
      expect(await NativeDraftReplay.prepare([_run('warm')]), isNotNull);
      final completed = Completer<void>();
      bus.setMockMessageHandler(_channelName, (message) async {
        final response = await bridge.call(message);
        completed.complete();
        return response;
      });
      final transcript = ChatTranscript();
      final writes = <int>[];
      final live = NativeLiveDraft((event) {
        if (event is AssistantChunkEvent) writes.add(event.index);
        return transcript.apply(event);
      });
      live.apply(parseFollowFrame('s', _start('attempt', 1, 1, 1, 0)));
      final fragments = List.generate(65, (i) => '🌱第$i片');
      for (final (i, text) in fragments.indexed) {
        final frame = _chunk('attempt', i + 2, i, {'type': 'text-delta', 'index': 6, 'text': text});
        live.apply(parseFollowFrame('s', frame));
      }
      await completed.future.timeout(const Duration(seconds: 5));
      await Future<void>.delayed(Duration.zero);
      live.flush();
      expect(writes, [0, 64]);
      expect(bridge.calls, 2);
      final duplicate = _chunk('attempt', 67, 64, {'type': 'text-delta', 'index': 6, 'text': 'duplicate'});
      expect(live.apply(parseFollowFrame('s', duplicate)), isFalse);
      final row = transcript.items.whereType<AssistantChatItem>().single;
      expect((row.key, row.text, row.streaming), ('m1.1', fragments.join(), true));
    });

    test('normal text and reasoning runs merge through the JVM', () async {
      final records = [_run('答', index: 0), _run('思', type: 'reasoning', index: 1)];
      final replay = await NativeDraftReplay.prepare(records);
      expect(replay, isNotNull);
      expect(bridge.calls, 1);
      final reduced = expandCompactStream(replay!);
      expect((reduced[0].chunk as TextDeltaChunk).text, '答' * 64);
      expect((reduced[0].chunk as TextDeltaChunk).blockIndex, 0);
      expect((reduced[1].chunk as ReasoningDeltaChunk).text, '思' * 64);
      expect((reduced[1].chunk as ReasoningDeltaChunk).blockIndex, 1);
    });

    test('a corrupted native result discards the complete batch', () async {
      bridge.transform = (result) => [
        for (final row in result as List) {...(row as Map), 'text': 'corrupted'},
      ];
      final records = [_run('a'), _run('b')];
      expect(await NativeDraftReplay.prepare(records), isNull);
      expect(bridge.calls, 1);
    });

    test('a split surrogate pair in the native result falls back as a unit', () async {
      // The standard codec encodes each fragment separately. Send the two
      // halves separately and let the codec itself expose any data loss.
      final split = _run('x')..['texts'] = ['\ud83c', '\udf31', ...List.filled(62, 'x')];
      expect(await NativeDraftReplay.prepare([_run('ok'), split]), isNull);
      expect(bridge.calls, 1);
    });

    test('oversized runs bypass the JVM entirely', () async {
      for (final input in [
        [_run('x', count: 16385)],
        List.filled(129, _run('x')),
        [_run('x' * 4001)],
        List.filled(4097, _run('x')),
      ]) {
        expect(await NativeDraftReplay.prepare(input), isNull);
      }
      expect(bridge.calls, 0);
    });

    test('runs at the native limits still merge through the JVM', () async {
      final single = await NativeDraftReplay.prepare([_run('x', count: 16384)]);
      expect(single, isNotNull);
      expect((expandCompactStream(single!).single.chunk as TextDeltaChunk).text.length, 16384);

      final blocks = await NativeDraftReplay.prepare(List.filled(128, _run('x')));
      expect(blocks, isNotNull);
      expect(blocks!.length, 128);
      final sparse = List<Object?>.filled(4096, null)..last = _run('x' * 4000, index: 42);
      final atLimit = await NativeDraftReplay.prepare(sparse);
      expect(atLimit, isNotNull);
      expect((atLimit!.last as Map)['chunk']['index'], 42);
      expect((atLimit.last as Map)['chunk']['text'].length, 256000);
      expect(bridge.calls, 3);
    });

    test('detaching the plugin makes later reductions fall back', () async {
      expect(await NativeDraftReplay.prepare([_run('a')]), isNotNull);
      await bridge.detach();
      expect(await NativeDraftReplay.prepare([_run('a')]), isNull);
    });

    group('live order', () {
      const attempt = 'attempt-1';
      final durable = [
        _ev('turn/start', 0, {'turn': 1}),
        _ev('step/start', 1, {'turn': 1, 'step': 1}),
      ];
      late ChatTranscript transcript;
      late NativeLiveDraft live;
      late int number;

      // Each frame is a possible UI publication. Compare it with the
      // independent Kotlin transcript before moving on to the next one.
      Future<void> compare(Map<String, Object?> frame) async {
        final nativeRows = await bridge.project(frame);
        final active = (frame['assistantStream'] as Map?)?['activeAttempt'];
        live.apply(parseFollowFrame('s', frame, isResync: active != null));
        live.flush();
        expect(_rows(transcript), nativeRows, reason: 'frame ${++number}');
      }

      setUp(() async {
        transcript = ChatTranscript();
        live = NativeLiveDraft(transcript.apply);
        number = 0;
        await compare(_snap(cursor: 1, records: durable));
        await compare(_start(attempt, 1, 1, 1, 1));
      });

      test('reconnect redelivers the same index without duplicating text or reasoning', () async {
        final chunks = [
          _chunk(attempt, 2, 0, {'type': 'block-start', 'index': 0, 'blockType': 'reasoning'}),
          _chunk(attempt, 3, 1, {'type': 'reasoning-delta', 'index': 0, 'text': '思'}),
          _chunk(attempt, 4, 2, {'type': 'block-start', 'index': 1, 'blockType': 'text'}),
          _chunk(attempt, 5, 3, {'type': 'text-delta', 'index': 1, 'text': '答'}),
          _chunk(attempt, 6, 4, {'type': 'text-delta', 'index': 1, 'text': '案'}),
        ];
        for (final chunk in chunks) {
          await compare(chunk);
        }
        var draft = transcript.items.whereType<AssistantChatItem>().single;
        expect(draft.key, 'm1.1');
        expect(draft.text, '答案');
        expect(draft.reasoning, '思');

        // Reconnect: the resync snapshot rebuilds the same draft at nextIndex 5.
        final resync = _snap(
          cursor: 1,
          revision: 6,
          records: durable,
          activeAttempt: {
            'attemptId': attempt,
            'startedAfterSeq': 1,
            'turn': 1,
            'step': 1,
            'nextIndex': 5,
            'stream': [
              for (final chunk in chunks)
                {'type': 'chunk', 'time': (chunk['frame'] as Map)['time'], 'chunk': (chunk['frame'] as Map)['chunk']},
            ],
          },
        );
        await compare(resync);
        draft = transcript.items.whereType<AssistantChatItem>().single;
        expect(draft.text, '答案');
        expect(draft.reasoning, '思');

        // The same index 4 arrives again after reconnect and must be ignored.
        await compare(_chunk(attempt, 7, 4, {'type': 'text-delta', 'index': 1, 'text': '案'}));
        expect(transcript.items.whereType<AssistantChatItem>().single.text, '答案');
        await compare(_chunk(attempt, 8, 5, {'type': 'text-delta', 'index': 1, 'text': '。'}));
        await compare(_end(attempt, 9, 6, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2}));
        await compare(_msg(2, 1, 1, '答案。', reasoning: '思'));

        final rows = transcript.items.whereType<AssistantChatItem>().toList();
        expect(rows.single.key, 'm1.1');
        expect(rows.single.text, '答案。');
        expect(rows.single.reasoning, '思');
        expect(rows.single.streaming, isFalse);
      });

      Future<void> textBlock(String text) async {
        await compare(_chunk(attempt, 2, 0, {'type': 'block-start', 'index': 0, 'blockType': 'text'}));
        await compare(_chunk(attempt, 3, 1, {'type': 'text-delta', 'index': 0, 'text': text}));
        final row = transcript.items.whereType<AssistantChatItem>().single;
        expect((row.key, row.text, row.streaming), ('m1.1', text, true));
      }

      for (final messageFirst in [true, false]) {
        test('commit keeps one row when ${messageFirst ? 'the message' : 'stream/end'} arrives first', () async {
          await textBlock('你好');
          final message = _msg(2, 1, 1, '你好');
          final end = _end(attempt, 4, 2, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2});
          for (final frame in messageFirst ? [message, end] : [end, message]) {
            await compare(frame);
            final row = transcript.items.whereType<AssistantChatItem>().single;
            expect((row.key, row.text, row.streaming), ('m1.1', '你好', false));
            expect(transcript.items.map((item) => item.key).toSet().length, transcript.items.length);
          }
        });
      }

      test('an uncommitted end drops the draft without leaving a reply', () async {
        await textBlock('partial');
        await compare(_end(attempt, 4, 2, {'kind': 'abandoned'}));
        expect(transcript.items, isEmpty);
      });

      test('consecutive steps commit to distinct row keys without duplicates', () async {
        await compare(_chunk(attempt, 2, 0, {'type': 'text-delta', 'index': 0, 'text': '一'}));
        await compare(_msg(2, 1, 1, '一'));
        await compare(_end(attempt, 3, 1, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2}));
        await compare(_ev('step/start', 3, {'turn': 1, 'step': 2}));
        await compare(_start('a2', 4, 1, 2, 3));
        await compare(_chunk('a2', 5, 0, {'type': 'text-delta', 'index': 0, 'text': '二'}));
        await compare(_msg(4, 1, 2, '二'));
        await compare(_end('a2', 6, 1, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 4}));
        final rows = transcript.items.whereType<AssistantChatItem>();
        expect(rows.map((row) => row.key), ['m1.1', 'm1.2']);
        expect(rows.map((row) => row.text), ['一', '二']);
        expect(transcript.items.map((item) => item.key).toSet().length, transcript.items.length);
      });
    });
  }, skip: classpath == null || classpath.isEmpty ? 'DSH_DRAFT_CLASSPATH is not set' : null);
}
