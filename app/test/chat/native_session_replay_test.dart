import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Only registration is simulated. Each sync response crosses the real
/// Kotlin -> StandardMethodCodec -> Dart boundary, including nested maps.
void main() {
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  const codec = StandardMethodCodec();
  const name = 'dsh/native/session';
  final classpath = Platform.environment['DSH_DRAFT_CLASSPATH'];
  final skip = classpath == null || classpath.isEmpty ? 'DSH_DRAFT_CLASSPATH is not set' : null;

  for (final fixture in [
    'approval_with_resync',
    'blank_session',
    'cancel',
    'presented',
    'reply_ok',
    'reply_ok_no_assistant_stream',
    'tool_call_identity',
    'tool_pruned',
  ]) {
    test('native sync envelopes match the Dart transcript for $fixture', () async {
      final file = File('../packages/dsh_client/test/fixtures/follow_$fixture.jsonl');
      final lines = file.readAsLinesSync().where((line) => line.trim().isNotEmpty);
      final String id = jsonDecode(lines.first)['header']['id'] as String;
      final server = await Process.start('java', ['-cp', classpath!, 'SessionSyncReplay', id]);
      final output = StreamIterator<String>(server.stdout.transform(utf8.decoder).transform(const LineSplitter()));
      final errors = server.stderr.transform(utf8.decoder).join();
      final bridge = NativeSessionBridge();
      addTearDown(() async {
        await bridge.dispose();
        bus.setMockMessageHandler(name, null);
        await server.stdin.close();
        await output.cancel();
        expect(await server.exitCode, 0, reason: await errors);
      });
      bus.setMockMessageHandler(name, (data) async {
        final call = codec.decodeMethodCall(data!);
        if (call.method == 'sync') {
          if (!await output.moveNext()) throw StateError('missing JVM response');
          return ByteData.sublistView(base64.decode(output.current));
        }
        return codec.encodeSuccessEnvelope(switch (call.method) {
          'attach' => {'lifetime': 1, 'generation': 0},
          'open' => {'generation': 1, 'registration': 1},
          'detach' => null,
          _ => throw StateError('unexpected call ${call.method}'),
        });
      });

      final transcript = ChatTranscript();
      var samples = 0;
      var displays = 0;
      var cursor = -1;
      await bridge.attach();
      await bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: id);
      for (final (index, line) in lines.indexed) {
        server.stdin.writeln(line);
        await server.stdin.flush();
        final result = await bridge.sync(id, 1, sinceSeq: cursor);
        final frame = jsonDecode(line) as Map<String, dynamic>;
        transcript.apply(parseFollowFrame(id, frame, isResync: cursor >= 0));
        cursor = result.cursor;
        expect(cursor, transcript.cursor, reason: 'frame $index');
        expect(result.draft.durableCursor, cursor);
        final rows = transcript.items.whereType<AssistantChatItem>();
        for (final entry in result.assistantDisplay.entries) {
          final row = rows.singleWhere((row) => row.seq == entry.key);
          expect(
            (entry.value.time, entry.value.screenLine, entry.value.isFinalAnswer),
            (row.time, row.screenLine, row.isFinalAnswer),
            reason: 'frame $index',
          );
          displays++;
        }
        samples += result.pulse.length;
      }
      if (fixture == 'approval_with_resync') {
        expect(samples, greaterThan(0));
        expect(displays, greaterThan(0));
      }
    }, skip: skip);
  }
}
