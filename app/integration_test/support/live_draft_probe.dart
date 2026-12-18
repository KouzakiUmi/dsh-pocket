import 'package:dsh_app/state/native_draft_replay.dart';
import 'package:dsh_app/state/native_live_draft.dart';
import 'package:dsh_client/dsh_client.dart';

/// Identical inputs for the Android profile entry and the JVM codec harness.
/// Measures synchronous transcript work, not a Flutter frame. In the JVM
/// harness [drain] keeps the serial stdin bridge out of the next measurement.
Future<void> probeLiveDraft({
  required void Function(Map<String, Object> row) report,
  Future<void> Function()? drain,
  int samples = 40,
}) async {
  const warmup = 10;
  const text = '中文🌱abc';
  final parts = List.filled(64, text);
  final rtt = <int>[];
  for (var i = -warmup; i < samples; i++) {
    final clock = Stopwatch()..start();
    final result = await NativeDraftReplay.mergeLive(parts, reasoning: false).timeout(const Duration(seconds: 3));
    clock.stop();
    if (result != text * 64) throw StateError('Missing draft plugin or incorrect response');
    if (i >= 0) rtt.add(clock.elapsedMicroseconds);
  }
  report({'samples': samples, 'roundTripUs': _times(rtt)});

  for (final (size, deadlineMs) in const [(8, 0), (64, 0), (65, 0), (128, 0), (256, 0), (65, 32), (128, 32)]) {
    final input = [
      for (var i = 0; i < size; i++)
        AssistantChunkEvent('probe', i + 2, index: i, time: DateTime.utc(2026), chunk: TextDeltaChunk(0, '$text$i')),
    ];
    final expected = List.generate(size, (i) => '$text$i').join();
    final direct = <int>[];
    final native = <int>[];
    var merged = 0;
    for (var i = -warmup; i < samples; i++) {
      // Reverse which path goes first on alternating iterations.
      for (final enabled in i.isEven ? const [true, false] : const [false, true]) {
        final transcript = ChatTranscript()
          ..apply(const AssistantStreamStarted('probe', 1, turn: 1, step: 1, startedAfterSeq: 0));
        var writes = 0;
        bool apply(DshEvent event) {
          writes++;
          return transcript.apply(event);
        }

        final live = enabled ? NativeLiveDraft(apply) : null;
        final add = live?.apply ?? apply;
        final clock = Stopwatch()..start();
        for (final event in input) {
          add(event);
        }
        // Include deferred dispatch work when Android gets a chance to run.
        if (deadlineMs != 0) await Future<void>.value();
        clock.stop();
        if (enabled && deadlineMs != 0) {
          final remaining = deadlineMs * 1000 - clock.elapsedMicroseconds;
          if (remaining > 0) await Future<void>.delayed(Duration(microseconds: remaining));
        }
        clock.start();
        live?.flush();
        final row = transcript.items.single as AssistantChatItem;
        clock.stop();
        if (row.text != expected || !row.streaming || row.key != 'm1.1') throw StateError('Draft mismatch at $size');
        if (i >= 0) {
          (enabled ? native : direct).add(clock.elapsedMicroseconds);
          if (enabled && writes < input.length) merged++;
        }
        if (enabled && drain != null) await drain();
      }
    }
    report({
      'chunks': size,
      'deadlineMs': deadlineMs,
      'samples': samples,
      'windowsMerged': merged,
      'directSyncUs': _times(direct),
      'nativeSyncUs': _times(native),
    });
  }
}

Map<String, int> _times(List<int> observations) {
  observations.sort();
  int percentile(double p) => observations[(observations.length * p).ceil() - 1];
  return {'p50': percentile(.5), 'p95': percentile(.95)};
}
