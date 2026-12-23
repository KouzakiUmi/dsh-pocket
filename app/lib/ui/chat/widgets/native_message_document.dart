import 'package:flutter/material.dart';
import 'package:gpt_markdown/plusparse/plusparse.dart';

import '../../../l10n/l10n.dart';
import '../../theme/theme.dart';
import '../render/code_pill.dart';

/// Both Android and Dart use UTF-16 code units. Never dispatch half an emoji.
String? selectedMessageRange(String text, Map args) {
  final start = args['start'];
  final end = args['end'];
  if (start is! int || end is! int || start < 0 || end <= start || end > text.length) return null;
  bool boundary(int i) => i == text.length || (text.codeUnitAt(i) & 0xfc00) != 0xdc00;
  if (!boundary(start) || !boundary(end)) return null;
  final selected = text.substring(start, end);
  return selected.trim().isEmpty ? null : selected;
}

typedef MessageLink = ({int start, int end, String url});

/// Keep one selectable document across paragraphs, tables and code. Only
/// rendered characters have offsets. Markdown source stays with Copy All.
class NativeMessageDocument {
  NativeMessageDocument(this.context);
  final BuildContext context;
  final out = StringBuffer();
  final links = <MessageLink>[];
  final spans = <Map<String, Object>>[];
  late final colors = Theme.of(context).colorScheme;
  late final dsh = DshColors.of(context);
  late final code = inlineCodeColors(Theme.of(context), DshThemeStyle.of(context));

  // Interactive blocks, heading semantics, math and media have
  // dedicated renderers. Never flatten them inside the actual conversation.
  bool _inline = true;
  // Empty cells and title-only alerts are valid. A media-only cell is not.
  bool get supportsInline => _inline;

  void markdown(String source) => nodes(Plusparse.parse(source).children, separator: '\n\n');

  void nodes(List<MdNode> children, {String separator = ''}) {
    for (final (i, node) in children.indexed) {
      if (i > 0) out.write(separator);
      _node(node);
    }
  }

  void _list(List<MdListItem> items, {int? start}) {
    for (final (i, item) in items.indexed) {
      if (i > 0) out.writeln();
      out.write(start == null ? '• ' : '${item.number ?? start + i}. ');
      final inline = <MdNode>[];
      final nested = <MdNode>[];
      for (final node in item.children) {
        (_listInline(node) && nested.isEmpty ? inline : nested).add(node);
      }
      nodes(inline);
      if (nested.isNotEmpty) {
        if (inline.isNotEmpty) out.writeln();
        nodes(nested, separator: '\n');
      }
    }
  }

  bool _listInline(MdNode node) => switch (node) {
    MdText() ||
    MdFootnoteReference() ||
    MdBold() ||
    MdItalic() ||
    MdStrike() ||
    MdUnderline() ||
    MdInlineCode() ||
    MdInlineLatex() ||
    MdLink() ||
    MdImage() ||
    MdSourceTag() ||
    MdLineBreak() => true,
    MdSuperscript() || MdSubscript() || MdHighlight() => true,
    MdCustomBlock(:final HtmlElementData data) => !data.block,
    _ => false,
  };

  void _node(MdNode node) {
    final start = out.length;
    void mark(Map<String, Object> style) {
      if (out.length > start) spans.add({'start': start, 'end': out.length, ...style});
    }

    _inline =
        _inline &&
        switch (node) {
          MdText() ||
          MdParagraph() ||
          MdLink() ||
          MdBold() ||
          MdItalic() ||
          MdInlineCode() ||
          MdStrike() ||
          MdLineBreak() ||
          MdUnderline() ||
          MdHighlight() ||
          MdUnorderedList() ||
          MdOrderedList() => true,
          _ => false,
        };
    switch (node) {
      case MdText(:final text):
        out.write(text);
      case MdParagraph(:final children):
        nodes(children);
      case MdHeading(:final children, :final level):
        nodes(children);
        mark({
          'bold': true,
          'scale': level == 1
              ? 1.35
              : level == 2
              ? 1.2
              : 1.08,
        });
      case MdBlockQuote(:final children):
        nodes(children, separator: '\n');
        mark({'color': colors.onSurfaceVariant.toARGB32(), 'italic': true});
      case MdUnorderedList(:final items):
        _list(items);
      case MdOrderedList(:final items, :final start):
        _list(items, start: start);
      case MdCheckbox(:final checked, :final children):
        out.write(checked ? '☑ ' : '☐ ');
        nodes(children);
      case MdRadio(:final selected, :final children):
        out.write(selected ? '◉ ' : '○ ');
        nodes(children);
      case MdTable(:final header, :final rows):
        for (final (i, row) in [header, ...rows].indexed) {
          if (i > 0) out.writeln();
          for (final (j, cell) in row.cells.indexed) {
            if (j > 0) out.write('\t');
            nodes(cell.content);
          }
          if (i == 0) mark({'bold': true});
        }
      case MdBold(:final children):
        nodes(children);
        mark({'bold': true});
      case MdItalic(:final children):
        nodes(children);
        mark({'italic': true});
      case MdStrike(:final children):
        nodes(children);
        mark({'strike': true});
      case MdUnderline(:final children):
        nodes(children);
        mark({'underline': true});
      case MdHighlight(:final children):
        nodes(children);
        mark({'bg': dsh.warningContainer.toARGB32(), 'color': dsh.onWarningContainer.toARGB32()});
      case MdSubscript(:final children) || MdSuperscript(:final children):
        nodes(children);
        mark({'scale': 0.85});
      case MdCodeBlock(code: final text) || MdInlineCode(:final text):
        out.write(text);
        mark({
          'mono': true,
          if (node is MdInlineCode) 'scale': 0.875,
          'color': code.fg.toARGB32(),
          'bg': code.bg.toARGB32(),
        });
        if (node is MdInlineCode) {
          var offset = start;
          for (final token in pillSpan(context, text).children ?? const <InlineSpan>[]) {
            final end = offset + token.toPlainText().length;
            if (token.style?.color case final color? when end > offset) {
              spans.add({'start': offset, 'end': end, 'color': color.toARGB32()});
            }
            offset = end;
          }
        }
      case MdInlineLatex(:final tex) || MdBlockLatex(:final tex):
        out.write(tex);
        mark({'mono': true});
      case MdLink(:final children, :final url):
        nodes(children);
        if (out.length > start) {
          // Keep destinations in Dart. The native text only needs hit ranges.
          if (links.isNotEmpty && links.last.end > start) {
            _inline = false;
          } else {
            links.add((start: start, end: out.length, url: url));
          }
          final color = DshThemeStyle.of(context).link ?? colors.primary;
          mark({'underline': true, 'color': color.toARGB32()});
        }
      case MdImage(:final alt):
        out.write(alt.isEmpty ? context.l10n.chatImage : alt);
      case MdSourceTag(:final id):
        out.write('[$id]');
      case MdFootnoteReference(:final number):
        out.write('[$number]');
      case MdFootnoteDefinitions(:final footnotes):
        for (final (i, note) in footnotes.indexed) {
          if (i > 0) out.writeln();
          out.write('[${note.number}] ');
          nodes(note.children, separator: '\n');
        }
      case MdLineBreak():
        out.writeln();
      case MdHorizontalRule():
        out.write('───');
      case MdCustomBlock(:final body):
        out.write(body);
    }
  }
}
