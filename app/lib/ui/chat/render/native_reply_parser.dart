import 'package:flutter/foundation.dart';
import 'package:gpt_markdown/plusparse/plusparse.dart';

/// Parses the growing native reply without reparsing every settled paragraph.
///
/// This is intentionally limited to single-line prose and heading segments
/// without inline markup. Lists, tables, fences, HTML, block maths, reference
/// definitions, soft line breaks and every inline delimiter fall back to a
/// complete parse. The fallback is sticky for the current reply: correctness is
/// never traded for a faster prefix.
final class NativeReplyParser {
  String _source = '';
  String _raw = '';
  List<MdNode> _nodes = const [];
  List<(String, List<MdNode>)> _parsed = const [];
  MarkdownSegmentCache _segments = MarkdownSegmentCache();
  bool _unsafe = false;

  @visibleForTesting
  int debugFullParseCount = 0;

  @visibleForTesting
  int debugSegmentParseCount = 0;

  List<MdNode> parse(String source, {String? raw}) {
    final original = raw ?? source;
    if (source == _source && original == _raw) return _nodes;
    if (!source.startsWith(_source) || !original.startsWith(_raw)) _reset();
    final rawFrom = _raw.length;
    if (_unsafe || source.contains('\r') || !_safeRawInline(original, rawFrom)) {
      _unsafe = true;
      return _full(source, original);
    }
    final segments = _segments.update(source);

    final previous = _parsed;
    var same = 0;
    while (same < previous.length && same < segments.length && previous[same].$1 == segments[same]) {
      same++;
    }
    // Appends can change only the last segment. If an earlier one differs,
    // discard the incremental result rather than risking a cross-block parse.
    if (same < previous.length - 1) {
      _unsafe = true;
      return _full(source, original);
    }
    for (var i = same; i < segments.length; i++) {
      if (!_safeSegment(segments[i])) {
        _unsafe = true;
        return _full(source, original);
      }
    }

    final parsed = <(String, List<MdNode>)>[];
    final nodes = <MdNode>[];
    for (var i = 0; i < segments.length; i++) {
      final segment = segments[i];
      final children = i < same ? previous[i].$2 : _parseSegment(segment);
      parsed.add((segment, children));
      nodes.addAll(children);
    }
    _source = source;
    _raw = original;
    _parsed = parsed;
    return _nodes = List.unmodifiable(nodes);
  }

  List<MdNode> _full(String source, String raw) {
    debugFullParseCount++;
    _source = source;
    _raw = raw;
    _parsed = const [];
    return _nodes = List.unmodifiable(Plusparse.parse(source).children);
  }

  List<MdNode> _parseSegment(String source) {
    debugSegmentParseCount++;
    return Plusparse.parse(source).children;
  }

  void _reset() {
    _source = '';
    _raw = '';
    _nodes = const [];
    _parsed = const [];
    _segments = MarkdownSegmentCache();
    _unsafe = false;
  }

  /// A deliberately tiny subset. A segment with any other syntax is parsed in
  /// its original document context, even when it happens to look closed now:
  /// the next delta may still change how it tokenizes.
  static bool _safeSegment(String source) {
    if (source.contains('\n') ||
        source.contains('\r') ||
        source.contains('<') ||
        source.contains('|') ||
        source.contains(r'$$') ||
        source.contains(r'\[') ||
        source.contains(r'\]') ||
        source.contains(']:') ||
        source.contains('`') ||
        source.contains('*') ||
        source.contains('_') ||
        source.contains('~') ||
        source.contains('[') ||
        source.contains(']') ||
        source.contains(r'\') ||
        source.contains(r'$') ||
        _indented.hasMatch(source) ||
        _quote.hasMatch(source) ||
        _listItem.hasMatch(source) ||
        _customBlock.hasMatch(source)) {
      return false;
    }
    return true;
  }

  /// Preparation can normalize destinations or repair a streaming tail. Check
  /// the original text too, so a delimiter that disappeared during preparation
  /// cannot make an unfinished construct look safe to reuse.
  static bool _safeRawInline(String source, int from) =>
      source.indexOf('\r', from) < 0 &&
      source.indexOf('`', from) < 0 &&
      source.indexOf('*', from) < 0 &&
      source.indexOf('_', from) < 0 &&
      source.indexOf('~', from) < 0 &&
      source.indexOf('[', from) < 0 &&
      source.indexOf(']', from) < 0 &&
      source.indexOf(r'\', from) < 0 &&
      source.indexOf(r'$', from) < 0 &&
      source.indexOf('<', from) < 0 &&
      source.indexOf('|', from) < 0;

  static final _indented = RegExp(r'^(?: {4}|\t)');
  static final _quote = RegExp(r'^ {0,3}>');
  static final _listItem = RegExp(r'^ {0,3}(?:[-+*]|\d{1,9}[.)])[ \t]');
  static final _customBlock = RegExp(r'^ {0,3}:::+');
}
