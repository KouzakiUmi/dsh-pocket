import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart' show visibleForTesting;

import '../../companion/companion_reply.dart';
import '../../diagnostics/secret_mask.dart';
import '../../l10n/l10n.dart';
import '../../state/app_notes.dart';
import '../../state/attachments.dart' show splitUploadedFiles;
import 'chat_rows.dart';
import 'dsh_ui/dsh_ui_model.dart' show dshUiPlainText;
import 'media/generate_header.dart';
import 'media/media_paths.dart';
import 'widgets/peer_message.dart' show peerName;

const _maxRows = 500;
const _maxSourceRows = 2048;
const _maxScanChars = 512000;
const _maxTotalChars = 240000;
const _maxRawChars = 128000;
const _maxTextChars = 16000;

String _shorten(String text, int limit) {
  if (text.length <= limit) return text;
  var end = limit - 1;
  if (end > 0 && (text.codeUnitAt(end - 1) & 0xfc00) == 0xd800) end--;
  return '${text.substring(0, end)}…';
}

class _Part {
  _Part({required this.mine, required this.authorKind, this.author = '', required this.text, required this.truncated});

  /// [mine] selects `you` vs `assistant` for authorKind 0/1.
  final bool mine;

  /// 0 = the person (`you`), 1 = the assistant label, 2 = fixed masked author.
  final int authorKind;
  final String author;

  /// Masked, trimmed, already shortened to at most [_maxTextChars].
  final String text;

  /// The clean text was longer than [text] (before the per-projection budget).
  final bool truncated;

  int get chars => text.length + author.length;
  Map<String, Object>? _row;

  Map<String, Object> display(String label, String body) {
    final previous = _row;
    if (previous != null && previous['author'] == label && previous['text'] == body) return previous;
    return _row = Map<String, Object>.unmodifiable({'mine': mine, 'author': label, 'text': body});
  }
}

class _CacheEntry {
  _CacheEntry(ChatItem item, this.parts) : source = WeakReference(item);
  final WeakReference<ChatItem> source;
  final List<_Part> parts;
  int get chars => parts.fold(0, (n, part) => n + part.chars);
}

_Part? _preparePart(bool mine, int authorKind, String author, String body) {
  // Mask the whole body before truncating. A cut through a credential must
  // never turn it into an unrecognisable (and unmasked) prefix.
  final clean = maskSecrets(withoutAppNotes(body).trimRight(), mark: '•');
  if (clean.trimLeft().isEmpty) return null;
  final text = _shorten(clean, _maxTextChars);
  return _Part(mine: mine, authorKind: authorKind, author: author, text: text, truncated: text.length < clean.length);
}

List<_Part> _prepareUser(UserChatItem item, bool externalAgent) {
  final raw = item.text;
  final delivery = parsePeerDelivery(item.requestId, raw);
  if (delivery != null) {
    final parts = <_Part>[];
    for (final entry in delivery.entries.reversed) {
      if (entry.kind == PeerEntryKind.notice || entry.emptyReply) continue;
      final label = entry.label.isEmpty ? peerName(entry.address) : entry.label;
      final author = label.isEmpty ? appL10n.hiveTitle : label;
      final part = _preparePart(false, 2, _shorten(maskSecrets(author), 96), entry.text);
      if (part != null) parts.add(part);
    }
    return parts;
  }
  if (item.sourceKind == 'user' && !(item.requestId?.startsWith('peer-') ?? false)) {
    final sent = withoutAppNotes(externalAgent ? splitUploadedFiles(raw).text : raw);
    final body = GenerateHeader.parse(sent)?.description ?? sent;
    final part = _preparePart(true, 0, '', body);
    return part == null ? const [] : [part];
  }
  return const [];
}

/// Per-reader cache. A weak reference checks the exact immutable message, so
/// reused row IDs or a hash collision cannot return a different user's text.
/// Each pass retains only the bounded set still present in the live window.
class NativeChatProjection {
  static const _maxEntries = 512;
  static const _maxCachedChars = 1024 * 1024;
  var _entries = <int, _CacheEntry>{};
  int _cachedChars = 0;
  (bool, bool, String)? _options;

  @visibleForTesting
  int debugCacheHits = 0;

  @visibleForTesting
  int debugCacheMisses = 0;

  @visibleForTesting
  int get debugCachedEntries => _entries.length;

  @visibleForTesting
  int get debugCachedChars => _cachedChars;

  /// Drops every cached projection, e.g. when the reader switches session.
  void clear() {
    _entries.clear();
    _cachedChars = 0;
    _options = null;
  }

  ({List<Map<String, Object>> rows, bool limited}) project(
    List<ChatRow> source, {
    required String you,
    required String assistant,
    bool externalAgent = false,
    bool companion = false,
    Set<String> Function()? shownImages,
  }) {
    final options = (externalAgent, companion, appL10n.hiveTitle);
    final old = _options == options ? _entries : const <int, _CacheEntry>{};
    _options = options;
    _entries = {};
    _cachedChars = 0;
    final rows = <Map<String, Object>>[];
    var remaining = _maxTotalChars;
    var scanBudget = _maxScanChars;
    var limited = false;
    Set<String>? images;

    List<_Part> prepare(ChatItem item) {
      if (item is UserChatItem) return _prepareUser(item, externalAgent);
      final reply = item as AssistantChatItem;
      var body = companion ? companionWithoutMarks(reply.text, streaming: reply.streaming) : reply.text;
      if (shownImages != null && body.contains('![')) {
        body = withoutShownImages(body, images ??= shownImages()) ?? body;
      }
      final part = _preparePart(false, 1, '', dshUiPlainText(body));
      return part == null ? const [] : [part];
    }

    List<_Part> partsFor(ChatItem item, bool stable) {
      // A draft changes on each event. Image rows depend on independently
      // changing media cards, so recompute them without caching file paths.
      if (!stable || (item is AssistantChatItem && item.text.contains('!['))) return prepare(item);
      final key = identityHashCode(item);
      var entry = old[key];
      if (entry == null || !identical(entry.source.target, item)) {
        debugCacheMisses++;
        entry = _CacheEntry(item, prepare(item));
      } else {
        debugCacheHits++;
      }
      if (_entries.length < _maxEntries && !_entries.containsKey(key)) {
        final chars = entry.chars;
        if (_cachedChars + chars <= _maxCachedChars) {
          _entries[key] = entry;
          _cachedChars += chars;
        }
      }
      return entry.parts;
    }

    String? youAuthor;
    String? assistantAuthor;
    String authorFor(_Part part) => switch (part.authorKind) {
      0 => youAuthor ??= _shorten(maskSecrets(you), 96),
      1 => assistantAuthor ??= _shorten(maskSecrets(assistant), 96),
      _ => part.author,
    };

    bool addPart(_Part part) {
      if (rows.length >= _maxRows || remaining <= 1) return false;
      final text = _shorten(part.text, remaining < _maxTextChars ? remaining : _maxTextChars);
      if (part.truncated || text.length < part.text.length) limited = true;
      remaining -= text.length;
      rows.add(part.display(authorFor(part), text));
      return true;
    }

    // Bound work as well as the channel payload. Never parse a partial
    // envelope, since that could expose model-only notes or mislabel a peer.
    scan:
    for (var i = source.length - 1; i >= 0; i--) {
      if (rows.length == _maxRows || remaining <= 1 || source.length - i > _maxSourceRows) {
        limited = true;
        break;
      }
      final row = source[i];
      final ChatItem item;
      final String raw;
      switch (row) {
        case UserRow():
          item = row.item;
          raw = row.item.text;
        case AssistantRow():
          item = row.item;
          raw = row.item.text;
        default:
          continue;
      }
      if (raw.isEmpty) continue;
      if (raw.length > _maxRawChars) {
        limited = true;
        continue;
      }
      scanBudget -= raw.length;
      if (scanBudget < 0) {
        limited = true;
        break;
      }

      for (final part in partsFor(item, row.stable)) {
        if (!addPart(part)) {
          limited = true;
          break scan;
        }
      }
    }
    return (rows: rows.reversed.toList(growable: false), limited: limited);
  }
}

/// A one-shot projection of this list only. No session IDs, pending prompts,
/// tools, reasoning, file objects, room context snapshots or follow traffic.
({List<Map<String, Object>> rows, bool limited}) nativeChatSnapshot(
  List<ChatRow> source, {
  required String you,
  required String assistant,
  bool externalAgent = false,
  bool companion = false,
  Set<String> Function()? shownImages,
}) => NativeChatProjection().project(
  source,
  you: you,
  assistant: assistant,
  externalAgent: externalAgent,
  companion: companion,
  shownImages: shownImages,
);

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

/// Returns null when [previous] and [next] have equal content, otherwise one
/// splice `{'start', 'delete', 'rows'}` with equal prefix/suffix omitted.
/// Applying it to [previous] yields [next] by content.
Map<String, Object>? nativeChatDelta(List<Map<String, Object>> previous, List<Map<String, Object>> next) {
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
