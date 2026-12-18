import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Shared client for the real JVM draft harness (`DraftBridge`, no package)
/// supplied through DSH_DRAFT_CLASSPATH. Each stdin/stdout line carries one
/// base64 StandardMethodCodec message; a JSON line projects a follow frame
/// through the Kotlin transcript. The literal `detach` unbinds the plugin
/// (ack `detached`), an unbound or absent reply is `missing`, and closing
/// stdin (EOF) exits the harness. Extracted verbatim from the cross-end
/// regression so benchmark and regression cases drive the same bridge.
class DraftBridge {
  DraftBridge(this._process)
    : _lines = StreamIterator<String>(_process.stdout.transform(utf8.decoder).transform(const LineSplitter()));

  final Process _process;
  final StreamIterator<String> _lines;

  // Optional hook to corrupt an otherwise valid native result before it is
  // handed back to Dart, exercising the whole-batch fallback on a lossy reply.
  Object? Function(Object? result)? transform;
  int calls = 0;

  static Future<DraftBridge> start(String classpath) async {
    final process = await Process.start('java', ['-cp', classpath, 'DraftBridge']);
    unawaited(process.stderr.drain<void>());
    return DraftBridge(process);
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