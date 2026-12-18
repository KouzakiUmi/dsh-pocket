import 'native_chat_projection.dart' show nativeChatDelta;

typedef NativeChatRows = List<Map<String, Object>>;

// Stable rows reuse immutable, redacted display maps. Only skip rows
// whose identity proves they survived the trim, including duplicate text.
Map<String, Object>? _slide(NativeChatRows previous, NativeChatRows next) {
  if (previous.length < 2 || next.length < 2 || identical(previous.first, next.first)) return null;
  final drop = previous.indexWhere((row) => identical(row, next.first), 1);
  if (drop < 1) return null;
  final last = previous.length - drop - 1;
  if (last >= next.length) return null;
  for (var i = 1; i < last; i++) {
    if (!identical(previous[drop + i], next[i])) return null;
  }
  final before = previous.last, after = next[last];
  if (identical(before, after)) {
    return last + 1 < next.length ? {'drop': drop, 'rows': next.sublist(last + 1)} : null;
  }
  if (last == 0 ||
      before['author'] != after['author'] ||
      before['mine'] != after['mine'] ||
      before['text'] == after['text']) {
    return null;
  }
  return {'dropAndReplace': drop, 'rows': next.sublist(last)};
}

Map<String, Object>? nativeChatPatch(NativeChatRows previous, NativeChatRows next) =>
    _slide(previous, next) ?? nativeChatDelta(previous, next);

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
