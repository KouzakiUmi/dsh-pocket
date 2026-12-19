import 'package:flutter/foundation.dart';

/// A single catalog in display order. Each picker supplies its two searchable
/// fields (Agent ID and name, or DSH name and description).
class ModelSearchIndex {
  ModelSearchIndex(this._length, this._fields);

  final int _length;
  final (String, String?) Function(int index) _fields;
  late final _all = List<int>.generate(_length, (i) => i, growable: false);
  late final _keys = List.generate(_length, (i) {
    final (first, second) = _fields(i);
    return (first.toLowerCase(), second?.toLowerCase());
  }, growable: false);

  String _query = '';
  late List<int> _hits = _all;

  @visibleForTesting
  int lastScanCount = 0;

  /// Indices always refer to the original catalog. Never mutate a previously
  /// returned list: a platform view may still be acknowledging that render.
  List<int> visible(String text) {
    final query = text.trim().toLowerCase();
    lastScanCount = 0;
    if (query == _query) return _hits;
    final candidates = query.startsWith(_query) ? _hits : _all;
    _query = query;
    if (query.isEmpty) return _hits = _all;
    lastScanCount = candidates.length;
    return _hits = [
      for (final i in candidates)
        if (_keys[i].$1.contains(query) || (_keys[i].$2?.contains(query) ?? false)) i,
    ];
  }
}
