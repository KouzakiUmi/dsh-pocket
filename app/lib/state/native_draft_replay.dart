import 'dart:io' show Platform;

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// Reduces large text runs in snapshots and live drafts for ChatController.
/// Never installed on consumers that need per-token timestamps. Live frames,
/// history, tools and the follow cursor remain owned by the existing watch.
abstract final class NativeDraftReplay {
  static const _channel = MethodChannel('dsh/native/draft_replay');

  @visibleForTesting
  static bool? debugEnabled;

  static bool get enabled => debugEnabled ?? (!kIsWeb && Platform.isAndroid);

  static Future<List<Object?>?> prepare(List<Object?> records) async {
    if (records.isEmpty || records.length > 4096) return null;
    final batch = <Map<String, Object>>[];
    var count = 0, units = 0;
    for (final (position, record) in records.indexed) {
      if (record is! Map) continue;
      final type = record['type'];
      if (type != 'text-chunks' && type != 'reasoning-chunks') continue;
      final index = record['index'];
      final texts = record['texts'];
      if (index is! int || index < 0 || texts is! List || texts.length < 64) continue;
      count += texts.length;
      if (count > 16384 || batch.length >= 128) return null;
      for (final text in texts) {
        if (text is! String) return null;
        units += text.length;
        if (units > 256000) return null;
      }
      // A block index can be reused after a block-start or block-end.
      // Use local record positions so a native merge cannot cross a boundary.
      batch.add({'type': type as String, 'index': position, 'texts': texts});
    }
    if (batch.isEmpty) return null;
    final reduced = await _reduce(batch);
    if (reduced == null) return null;
    final next = List<Object?>.of(records);
    for (final (i, request) in batch.indexed) {
      final position = request['index'] as int;
      final record = records[position] as Map;
      final type = request['type'] == 'text-chunks' ? 'text-delta' : 'reasoning-delta';
      next[position] = {
        'type': 'chunk',
        'time': record['time0'],
        'chunk': {'type': type, 'index': record['index'], 'text': reduced[i]},
      };
    }
    return next;
  }

  /// Live batches contain just one run. Never send session, attempt or
  /// original block identifiers to the platform.
  static Future<String?> mergeLive(List<String> texts, {required bool reasoning}) async {
    final result = await _reduce([
      {'type': reasoning ? 'reasoning-chunks' : 'text-chunks', 'index': 0, 'texts': texts},
    ]);
    return result?.single;
  }

  static Future<List<String>?> _reduce(List<Map<String, Object>> batch) async {
    final Object? result;
    try {
      result = await _channel.invokeMethod<Object?>('reduce', batch);
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    }
    if (result is! List || result.length != batch.length) return null;
    final reduced = <String>[];
    for (final (i, request) in batch.indexed) {
      final position = request['index'] as int;
      final delta = result[i];
      final type = request['type'] == 'text-chunks' ? 'text-delta' : 'reasoning-delta';
      if (delta is! Map || delta['index'] != position || delta['type'] != type) return null;
      final merged = delta['text'];
      if (merged is! String) return null;
      // Validate exact UTF-16 content, including fragments split inside a
      // surrogate pair. A lossy platform encoding must fall back as a unit.
      var offset = 0;
      for (final fragment in request['texts'] as List) {
        if (!merged.startsWith(fragment as String, offset)) return null;
        offset += fragment.length;
      }
      if (offset != merged.length) return null;
      reduced.add(merged);
    }
    return reduced;
  }
}
