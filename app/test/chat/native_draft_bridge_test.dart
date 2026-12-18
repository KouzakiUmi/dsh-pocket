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
  }, skip: classpath == null || classpath.isEmpty ? 'DSH_DRAFT_CLASSPATH is not set' : null);
}
