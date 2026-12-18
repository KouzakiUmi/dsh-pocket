import 'dart:async';

import 'package:dsh_client/dsh_client.dart';

import 'native_draft_replay.dart';

/// Coalesce only the transcript writes between existing UI publications.
/// The watch, activity meter and first-text timing still see every frame.
final class NativeLiveDraft {
  NativeLiveDraft(this._apply);

  final bool Function(DshEvent) _apply;
  static const _batchSize = 64;
  static const _maxUnits = 256000;

  AssistantChunkEvent? _last;
  final _pending = <AssistantChunkEvent>[];
  int _units = 0;
  bool _busy = false;
  _LiveMerge? _merge;

  bool apply(DshEvent event) {
    if (event is! AssistantChunkEvent) {
      flush();
      return _apply(event);
    }
    final chunk = event.chunk;
    final part = switch (chunk) {
      TextDeltaChunk(:final blockIndex, :final text) ||
      ReasoningDeltaChunk(:final blockIndex, :final text) => (blockIndex, text),
      _ => null,
    };
    if (part == null || part.$1 < 0) {
      flush();
      return _apply(event);
    }
    final last = _last;
    if (last == null ||
        last.attemptId != event.attemptId ||
        last.revision + 1 != event.revision ||
        last.index + 1 != event.index ||
        !_sameBlock(last.chunk, chunk) ||
        _pending.length >= 2 * _batchSize ||
        _units + part.$2.length > _maxUnits) {
      flush();
      // Apply the first fragment immediately. Only a fragment accepted by
      // ChatTranscript can establish a run after a snapshot or duplicate.
      final accepted = _apply(event);
      if (accepted) _last = event;
      return accepted;
    }

    _pending.add(event);
    _last = event;
    _units += part.$2.length;
    if (!_busy && _pending.length == _batchSize) {
      final merge = _merge = _LiveMerge();
      unawaited(_prepare(merge, chunk is ReasoningDeltaChunk));
    }
    return true;
  }

  static bool _sameBlock(StreamChunk a, StreamChunk b) => switch ((a, b)) {
    (TextDeltaChunk(blockIndex: final left), TextDeltaChunk(blockIndex: final right)) ||
    (ReasoningDeltaChunk(blockIndex: final left), ReasoningDeltaChunk(blockIndex: final right)) => left == right,
    _ => false,
  };

  Future<void> _prepare(_LiveMerge merge, bool reasoning) async {
    // A synchronous burst can already be published, cancelled or replaced
    // before the platform could answer. Skip encoding such batches entirely.
    await Future<void>.value();
    if (!identical(_merge, merge)) return;
    _busy = true;
    try {
      final texts = [
        // More chunks may have arrived in the same event-loop turn.
        // Only the first batch is replaced by flush().
        for (var i = 0; i < _batchSize; i++)
          switch (_pending[i].chunk) {
            TextDeltaChunk(:final text) || ReasoningDeltaChunk(:final text) => text,
            _ => throw StateError('Unexpected live draft chunk'),
          },
      ];
      // Flush drops the entire result holder. A late reply can only
      // update its original batch, never the transcript or a later run.
      merge.text = await NativeDraftReplay.mergeLive(
        texts,
        reasoning: reasoning,
      ).timeout(const Duration(milliseconds: 500));
    } on Object {
      // Original events remain available even on codec errors or timeout.
    } finally {
      _busy = false;
    }
  }

  /// Never wait for Android. A boundary or the normal frame deadline wins.
  void flush() {
    final merged = _merge?.text;
    if (merged != null) {
      final last = _pending[_batchSize - 1];
      final chunk = last.chunk;
      _apply(
        AssistantChunkEvent(
          last.attemptId,
          last.revision,
          index: last.index,
          time: last.time,
          chunk: chunk is TextDeltaChunk
              ? TextDeltaChunk(chunk.blockIndex, merged)
              : ReasoningDeltaChunk((chunk as ReasoningDeltaChunk).blockIndex, merged),
        ),
      );
    }
    for (var i = merged == null ? 0 : _batchSize; i < _pending.length; i++) {
      _apply(_pending[i]);
    }
    _pending.clear();
    _merge = null;
    _units = 0;
    _last = null;
  }
}

final class _LiveMerge {
  String? text;
}
