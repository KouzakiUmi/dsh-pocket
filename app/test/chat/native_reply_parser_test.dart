import 'package:dsh_app/ui/chat/render/native_reply_parser.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:gpt_markdown/plusparse/plusparse.dart';

String _signature(List<MdNode> nodes) => nodes.map(_node).join('\n');

String _node(MdNode node) => switch (node) {
  MdText(:final text) => 'text($text)',
  MdParagraph(:final children) => 'paragraph(${_signature(children)})',
  MdHeading(:final level, :final children) => 'heading($level,${_signature(children)})',
  MdBlockQuote(:final children) => 'quote(${_signature(children)})',
  MdHorizontalRule() => 'rule',
  MdCodeBlock(:final language, :final code, :final closed) => 'code($language,$closed,$code)',
  MdUnorderedList(:final items) => 'bullets(${items.map(_item).join('|')})',
  MdOrderedList(:final start, :final items) => 'ordered($start,${items.map(_item).join('|')})',
  MdTable(:final aligns, :final header, :final rows) =>
    'table(${aligns.map((align) => align.name).join(',')},${_row(header)},${rows.map(_row).join('|')})',
  MdBlockLatex(:final tex) => 'math($tex)',
  MdInlineLatex(:final tex) => 'inlineMath($tex)',
  MdBold(:final children) => 'bold(${_signature(children)})',
  MdItalic(:final children) => 'italic(${_signature(children)})',
  MdStrike(:final children) => 'strike(${_signature(children)})',
  MdUnderline(:final children) => 'underline(${_signature(children)})',
  MdHighlight(:final children) => 'highlight(${_signature(children)})',
  MdSubscript(:final children) => 'subscript(${_signature(children)})',
  MdSuperscript(:final children) => 'superscript(${_signature(children)})',
  MdCheckbox(:final checked, :final children) => 'checkbox($checked,${_signature(children)})',
  MdRadio(:final selected, :final children) => 'radio($selected,${_signature(children)})',
  MdInlineCode(:final text) => 'inlineCode($text)',
  MdLink(:final children, :final url) => 'link($url,${_signature(children)})',
  MdImage(:final url, :final alt, :final width, :final height) => 'image($url,$alt,$width,$height)',
  MdSourceTag(:final id) => 'source($id)',
  MdFootnoteReference(:final number) => 'footnote($number)',
  MdFootnoteDefinitions(:final footnotes) => 'footnotes(${footnotes.length})',
  MdLineBreak() => 'break',
  MdCustomBlock(:final type, :final body, :final closed) => 'custom($type,$closed,$body)',
  _ => node.runtimeType.toString(),
};

String _item(MdListItem item) => '${item.number ?? '-'}(${_signature(item.children)})';

String _row(MdTableRow row) => row.cells.map((cell) => '[${_signature(cell.content)}]').join(',');

void main() {
  test('every appended plain-text prefix matches a complete parse and reuses settled nodes', () {
    final parser = NativeReplyParser();
    const document = '第一段🙂\n\n# 标题\n\n第三段';
    List<MdNode>? previous;
    for (var end = 0; end <= document.length; end++) {
      final source = document.substring(0, end);
      final actual = parser.parse(source);
      expect(_signature(actual), _signature(Plusparse.parse(source).children), reason: 'prefix $end');
      if (end >= document.indexOf('\n\n# 标题') + 2 && previous != null) {
        expect(identical(actual.first, previous.first), isTrue, reason: 'settled paragraph at $end');
      }
      previous = actual;
    }
    expect(parser.debugFullParseCount, 0);
    expect(parser.debugSegmentParseCount, lessThan(document.length));
  });

  test('a new paragraph parses only the new tail and keeps earlier node identities', () {
    final parser = NativeReplyParser();
    final first = parser.parse('第一段\n\n第二段');
    final second = parser.parse('第一段\n\n第二段\n\n第三段');
    expect(second, hasLength(3));
    expect(identical(second[0], first[0]), isTrue);
    expect(identical(second[1], first[1]), isTrue);
    expect(parser.debugSegmentParseCount, 3);
  });

  const unsafe = <String>[
    '未闭合 **强调',
    '已闭合 **强调**',
    '[链接](https://example.com',
    '[链接](https://example.com)',
    '`代码',
    '`代码`',
    '转义 \\',
    '软换行\n第二行',
    '硬换行  \n第二行',
    '- 列表',
    '> 引用',
    '    缩进代码',
    '- 列表一\n\n- 列表二',
    '|甲|乙|\n|---|---|\n|1|2|',
    '```dart\nfinal a = 1;\n```',
    '~~~dart\nfinal a = 1;\n~~~',
    '<mark>HTML</mark>',
    r'$$x^2$$',
    r'\[x^2\]',
    '[引用][id]\n\n[id]: https://example.com',
    '![图](https://example.com/a.png)',
    ':::warning\n自定义块\n:::',
    '第一行\r\n\r\n第二行',
  ];

  for (final source in unsafe) {
    test('falls back to the complete parse for ${source.replaceAll('\n', r'\n')}', () {
      final parser = NativeReplyParser();
      final actual = parser.parse(source);
      expect(_signature(actual), _signature(Plusparse.parse(source).children));
      expect(parser.debugFullParseCount, 1);
      expect(parser.debugSegmentParseCount, 0);
    });
  }

  test('a safe prefix followed by unsafe markup falls back and stays on the full parser', () {
    final parser = NativeReplyParser();
    parser.parse('已 settled 的段落\n\n尾部');
    final withList = parser.parse('已 settled 的段落\n\n尾部\n\n- 列表');
    expect(_signature(withList), _signature(Plusparse.parse('已 settled 的段落\n\n尾部\n\n- 列表').children));
    expect(parser.debugFullParseCount, 1);
    final appended = parser.parse('已 settled 的段落\n\n尾部\n\n- 列表\n\n后续');
    expect(_signature(appended), _signature(Plusparse.parse('已 settled 的段落\n\n尾部\n\n- 列表\n\n后续').children));
    expect(parser.debugFullParseCount, 2);
  });

  test('replacement and truncation reset the prefix and still match a complete parse', () {
    final parser = NativeReplyParser();
    final first = parser.parse('第一段\n\n第二段');
    final replacement = parser.parse('完全不同的内容');
    expect(_signature(replacement), _signature(Plusparse.parse('完全不同的内容').children));
    expect(identical(replacement.first, first.first), isFalse);
    final truncated = parser.parse('完全');
    expect(_signature(truncated), _signature(Plusparse.parse('完全').children));
    expect(identical(truncated.first, replacement.first), isFalse);
  });

  test('raw inline markup forces fallback even when preparation removes it', () {
    final parser = NativeReplyParser();
    parser.parse('prepared plain text', raw: 'plain');
    final segmentsBeforeRawMarkup = parser.debugSegmentParseCount;
    expect(segmentsBeforeRawMarkup, 1);
    final actual = parser.parse('prepared plain text', raw: 'plain`');
    expect(_signature(actual), _signature(Plusparse.parse('prepared plain text').children));
    expect(parser.debugFullParseCount, 1);
    expect(parser.debugSegmentParseCount, segmentsBeforeRawMarkup);

    const appended = 'prepared plain text\n\n后续';
    final next = parser.parse(appended, raw: 'plain`\n\n后续');
    expect(_signature(next), _signature(Plusparse.parse(appended).children));
    expect(parser.debugFullParseCount, 2, reason: 'raw-only unsafe markup keeps the full parser sticky');
    expect(parser.debugSegmentParseCount, segmentsBeforeRawMarkup);
  });
}
