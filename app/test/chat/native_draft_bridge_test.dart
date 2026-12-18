import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/native_draft_replay.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

// Cross-end regression for the reconnect draft reduction. Instead of a Dart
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
  'assistantStream': {
    'revision': revision,
    if (activeAttempt != null) 'activeAttempt': activeAttempt,
  },
};

Map<String, Object?> _ev(String type, int seq, Map<String, Object?> data) => {
  'type': 'event',
  'event': {'type': type, 'seq': seq, 'time': 1000 + seq, 'data': data},
};

Map<String, Object?> _start(String attempt, int revision, int turn, int step, int after) => {
  'type': 'assistant-stream',
  'frame': {'type': 'start', 'attemptId': attempt, 'revision': revision, 'turn': turn, 'step': step, 'startedAfterSeq': after},
};

Map<String, Object?> _chunk(String attempt, int revision, int index, Map<String, Object?> chunk) => {
  'type': 'assistant-stream',
  'frame': {'type': 'chunk', 'attemptId': attempt, 'revision': revision, 'index': index, 'time': 1000 + revision, 'chunk': chunk},
};

Map<String, Object?> _end(String attempt, int revision, int index, Map<String, Object?> outcome) => {
  'type': 'assistant-stream',
  'frame': {'type': 'end', 'attemptId': attempt, 'revision': revision, 'index': index, 'outcome': outcome},
};

Map<String, Object?> _msg(int seq, int turn, int step, String text, {String reasoning = ''}) => _ev('assistant/message', seq, {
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

// Feed one frame to the Kotlin transcript (bridge.project) and the Dart
// transcript, then require identical rows. Resync is keyed on activeAttempt,
// exactly as the bridge derives it.
Future<void> _compare(_DraftBridge bridge, ChatTranscript transcript, Map<String, Object?> frame, int number) async {
  final nativeRows = await bridge.project(frame);
  final attempt = (frame['assistantStream'] as Map?)?['activeAttempt'];
  transcript.apply(parseFollowFrame('s', frame, isResync: attempt != null));
  expect(nativeRows, _rows(transcript), reason: 'frame $number');
}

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
        final rows = [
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
        expect(nativeRows, rows, reason: 'frame $number');
      }
      expect(number, 130);
      expect(bridge.calls, 1);
      expect(transcript.running, isFalse);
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

    test('reconnect redelivers the same index without duplicating text or reasoning', () async {
      final transcript = ChatTranscript();
      const attempt = 'attempt-1';
      final durable = [_ev('turn/start', 0, {'turn': 1}), _ev('step/start', 1, {'turn': 1, 'step': 1})];
      final chunks = [
        _chunk(attempt, 2, 0, {'type': 'block-start', 'index': 0, 'blockType': 'reasoning'}),
        _chunk(attempt, 3, 1, {'type': 'reasoning-delta', 'index': 0, 'text': '思'}),
        _chunk(attempt, 4, 2, {'type': 'block-start', 'index': 1, 'blockType': 'text'}),
        _chunk(attempt, 5, 3, {'type': 'text-delta', 'index': 1, 'text': '答'}),
        _chunk(attempt, 6, 4, {'type': 'text-delta', 'index': 1, 'text': '案'}),
      ];
      var n = 0;
      await _compare(bridge, transcript, _snap(cursor: 1, records: durable), ++n);
      await _compare(bridge, transcript, _start(attempt, 1, 1, 1, 1), ++n);
      for (final chunk in chunks) {
        await _compare(bridge, transcript, chunk, ++n);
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
      await _compare(bridge, transcript, resync, ++n);
      draft = transcript.items.whereType<AssistantChatItem>().single;
      expect(draft.text, '答案');
      expect(draft.reasoning, '思');

      // The same index 4 arrives again after reconnect and must be ignored.
      await _compare(bridge, transcript, _chunk(attempt, 7, 4, {'type': 'text-delta', 'index': 1, 'text': '案'}), ++n);
      expect(transcript.items.whereType<AssistantChatItem>().single.text, '答案');
      await _compare(bridge, transcript, _chunk(attempt, 8, 5, {'type': 'text-delta', 'index': 1, 'text': '。'}), ++n);
      await _compare(bridge, transcript, _end(attempt, 9, 6, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2}), ++n);
      await _compare(bridge, transcript, _msg(2, 1, 1, '答案。', reasoning: '思'), ++n);

      final rows = transcript.items.whereType<AssistantChatItem>().toList();
      expect(rows.single.key, 'm1.1');
      expect(rows.single.text, '答案。');
      expect(rows.single.reasoning, '思');
      expect(rows.single.streaming, isFalse);
    });

    test('durable message landing before stream/end keeps a single row key', () async {
      final transcript = ChatTranscript();
      const attempt = 'attempt-1';
      var n = 0;
      await _compare(bridge, transcript, _snap(cursor: 1, records: [_ev('turn/start', 0, {'turn': 1}), _ev('step/start', 1, {'turn': 1, 'step': 1})]), ++n);
      await _compare(bridge, transcript, _start(attempt, 1, 1, 1, 1), ++n);
      await _compare(bridge, transcript, _chunk(attempt, 2, 0, {'type': 'block-start', 'index': 0, 'blockType': 'text'}), ++n);
      await _compare(bridge, transcript, _chunk(attempt, 3, 1, {'type': 'text-delta', 'index': 0, 'text': '你好'}), ++n);
      expect(transcript.items.whereType<AssistantChatItem>().single.key, 'm1.1');

      // The durable message commits while the draft is still streaming.
      await _compare(bridge, transcript, _msg(2, 1, 1, '你好'), ++n);
      var rows = transcript.items.whereType<AssistantChatItem>().toList();
      expect(rows.single.key, 'm1.1');
      expect(rows.single.streaming, isFalse);
      expect(rows.single.text, '你好');

      // The later stream/end is a no-op because the draft already committed.
      await _compare(bridge, transcript, _end(attempt, 4, 2, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2}), ++n);
      rows = transcript.items.whereType<AssistantChatItem>().toList();
      expect(rows.single.key, 'm1.1');
      expect(transcript.items.map((item) => item.key).toSet().length, transcript.items.length);
    });

    test('stream/end arriving before the durable message keeps the same row key', () async {
      final transcript = ChatTranscript();
      const attempt = 'attempt-1';
      var n = 0;
      await _compare(bridge, transcript, _snap(cursor: 1, records: [_ev('turn/start', 0, {'turn': 1}), _ev('step/start', 1, {'turn': 1, 'step': 1})]), ++n);
      await _compare(bridge, transcript, _start(attempt, 1, 1, 1, 1), ++n);
      await _compare(bridge, transcript, _chunk(attempt, 2, 0, {'type': 'block-start', 'index': 0, 'blockType': 'text'}), ++n);
      await _compare(bridge, transcript, _chunk(attempt, 3, 1, {'type': 'text-delta', 'index': 0, 'text': '你好'}), ++n);

      // end first: committed seq 2 is not in the log yet, so the draft stays.
      await _compare(bridge, transcript, _end(attempt, 4, 2, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2}), ++n);
      final draft = transcript.items.whereType<AssistantChatItem>().single;
      expect(draft.key, 'm1.1');
      expect(draft.streaming, isFalse);
      expect(draft.text, '你好');

      // The durable message then replaces the draft on the same row key.
      await _compare(bridge, transcript, _msg(2, 1, 1, '你好'), ++n);
      final rows = transcript.items.whereType<AssistantChatItem>().toList();
      expect(rows.single.key, 'm1.1');
      expect(rows.single.streaming, isFalse);
      expect(rows.single.text, '你好');
      expect(transcript.items.map((item) => item.key).toSet().length, transcript.items.length);
    });

    test('an uncommitted end drops the draft without leaving a reply', () async {
      final transcript = ChatTranscript();
      const attempt = 'attempt-1';
      var n = 0;
      await _compare(bridge, transcript, _snap(cursor: 1, records: [_ev('turn/start', 0, {'turn': 1}), _ev('step/start', 1, {'turn': 1, 'step': 1})]), ++n);
      await _compare(bridge, transcript, _start(attempt, 1, 1, 1, 1), ++n);
      await _compare(bridge, transcript, _chunk(attempt, 2, 0, {'type': 'block-start', 'index': 0, 'blockType': 'text'}), ++n);
      await _compare(bridge, transcript, _chunk(attempt, 3, 1, {'type': 'text-delta', 'index': 0, 'text': 'partial'}), ++n);
      expect(transcript.items.whereType<AssistantChatItem>().single.text, 'partial');

      await _compare(bridge, transcript, _end(attempt, 4, 2, {'kind': 'abandoned'}), ++n);
      expect(transcript.items.whereType<AssistantChatItem>(), isEmpty);
      expect(transcript.items, isEmpty);
    });

    test('consecutive steps commit to distinct row keys without duplicates', () async {
      final transcript = ChatTranscript();
      var n = 0;
      await _compare(bridge, transcript, _snap(cursor: 1, records: [_ev('turn/start', 0, {'turn': 1}), _ev('step/start', 1, {'turn': 1, 'step': 1})]), ++n);
      await _compare(bridge, transcript, _start('a1', 1, 1, 1, 1), ++n);
      await _compare(bridge, transcript, _chunk('a1', 2, 0, {'type': 'text-delta', 'index': 0, 'text': '一'}), ++n);
      await _compare(bridge, transcript, _msg(2, 1, 1, '一'), ++n);
      await _compare(bridge, transcript, _end('a1', 3, 1, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 2}), ++n);

      await _compare(bridge, transcript, _ev('step/start', 3, {'turn': 1, 'step': 2}), ++n);
      await _compare(bridge, transcript, _start('a2', 4, 1, 2, 3), ++n);
      await _compare(bridge, transcript, _chunk('a2', 5, 0, {'type': 'text-delta', 'index': 0, 'text': '二'}), ++n);
      await _compare(bridge, transcript, _msg(4, 1, 2, '二'), ++n);
      await _compare(bridge, transcript, _end('a2', 6, 1, {'kind': 'committed', 'eventType': 'assistant/message', 'seq': 4}), ++n);

      final rows = transcript.items.whereType<AssistantChatItem>().toList();
      expect(rows.map((row) => row.key), ['m1.1', 'm1.2']);
      expect(rows.map((row) => row.text), ['一', '二']);
      expect(transcript.items.map((item) => item.key).toSet().length, transcript.items.length);
    });
  }, skip: classpath == null || classpath.isEmpty ? 'DSH_DRAFT_CLASSPATH is not set' : null);
}
