typedef NativeChatRows = List<Map<String, Object>>;

bool _sameValue(Object? a, Object? b) {
  if (identical(a, b)) return true;
  if (a is Map && b is Map) {
    if (a.length != b.length) return false;
    for (final entry in a.entries) {
      if (!b.containsKey(entry.key) || !_sameValue(entry.value, b[entry.key])) return false;
    }
    return true;
  }
  if (a is List && b is List) {
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (!_sameValue(a[i], b[i])) return false;
    }
    return true;
  }
  return a == b;
}

bool _sameRow(Map<String, Object> a, Map<String, Object> b) => _sameValue(a, b);

Map<String, Object>? _spliceDelta(NativeChatRows previous, NativeChatRows next) {
  final limit = previous.length < next.length ? previous.length : next.length;
  var start = 0;
  while (start < limit && _sameRow(previous[start], next[start])) {
    start++;
  }
  if (start == previous.length && start == next.length) return null;
  var previousEnd = previous.length;
  var nextEnd = next.length;
  while (previousEnd > start && nextEnd > start && _sameRow(previous[previousEnd - 1], next[nextEnd - 1])) {
    previousEnd--;
    nextEnd--;
  }
  return {'start': start, 'delete': previousEnd - start, 'rows': next.sublist(start, nextEnd)};
}

// Stable messages reuse their immutable, redacted display maps. Prove
// identity before comparing by content so even identical consecutive
// messages can advance the window. Fall back on any edit or cache miss.
Map<String, Object>? nativeChatWindowSlide(NativeChatRows previous, NativeChatRows next) {
  if (previous.length < 2 || next.length < 2 || identical(previous.first, next.first)) return null;
  final drop = previous.indexWhere((row) => identical(row, next.first), 1);
  if (drop < 1) return null;
  final retained = previous.length - drop;
  if (retained >= next.length) return null;
  for (var i = 1; i < retained; i++) {
    if (!identical(previous[drop + i], next[i])) return null;
  }
  return {'drop': drop, 'rows': next.sublist(retained)};
}

// When the head slides off and only the previous last row was updated in place
// (same author, same side, changed text), emit `dropAndReplace` as long as at
// least one middle row is retained by exact object identity and `rows` is
// non-empty (replacement for old last row plus any newly appended rows).
Map<String, Object>? nativeChatDropAndReplace(NativeChatRows previous, NativeChatRows next) {
  if (previous.length < 3 || next.length < 2 || identical(previous.first, next.first)) return null;
  final drop = previous.indexWhere((row) => identical(row, next.first), 1);
  if (drop < 1) return null;
  final retained = previous.length - drop - 1;
  if (retained < 1 || next.length <= retained) return null;
  for (var i = 1; i < retained; i++) {
    if (!identical(previous[drop + i], next[i])) return null;
  }
  final oldLast = previous.last;
  final newMatch = next[retained];
  if (oldLast['author'] != newMatch['author'] ||
      oldLast['mine'] != newMatch['mine'] ||
      oldLast['text'] == newMatch['text']) {
    return null;
  }
  return {'dropAndReplace': drop, 'rows': next.sublist(retained)};
}

/// Returns `null` when [previous] and [next] have equal content. Otherwise
/// prefers a pure window slide (`drop`), then `dropAndReplace`, and falls back
/// to a content-based splice (`start`, `delete`, `rows`).
Map<String, Object>? nativeChatPatch(NativeChatRows previous, NativeChatRows next) =>
    nativeChatWindowSlide(previous, next) ??
    nativeChatDropAndReplace(previous, next) ??
    _spliceDelta(previous, next);

// Compute prefixes only on already redacted, displayable content. Changes to
// masks, roles, truncation or earlier words always replace the affected rows.
Map<String, Object> nativeChatWireDelta(Map<String, Object>? delta, NativeChatRows previous) {
  if (delta == null) return const {'start': 0, 'delete': 0, 'rows': []};
  final rows = delta['rows'] as NativeChatRows;
  if (delta['delete'] == 1 && rows.length == 1) {
    final start = delta['start'] as int;
    final old = previous[start], next = rows.single;
    final before = old['text'] as String, after = next['text'] as String;
    if (old['author'] == next['author'] &&
        old['mine'] == next['mine'] &&
        after.length > before.length &&
        after.startsWith(before)) {
      return {'start': start, 'append': after.substring(before.length)};
    }
  }
  return delta;
}
