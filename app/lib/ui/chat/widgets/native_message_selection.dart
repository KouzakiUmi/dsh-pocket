part of 'message_menu.dart';

class _NativeMessageSelection extends StatefulWidget {
  const _NativeMessageSelection({required this.sheet});
  final _SelectTextSheet sheet;

  @override
  State<_NativeMessageSelection> createState() => _NativeMessageSelectionState();
}

class _NativeMessageSelectionState extends State<_NativeMessageSelection> {
  int _revision = 0;
  bool _closing = false;

  @override
  Widget build(BuildContext context) {
    final sheet = widget.sheet;
    final l = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final revision = ++_revision;
    final body = _SelectionDocument(context);
    if (sheet.markdown) {
      body.nodes(Plusparse.parse(sheet.text).children, separator: '\n\n');
    } else {
      body.out.write(sheet.text);
    }
    final text = body.out.toString();
    final size = AppType.chatBody(context, color: colors.onSurface).fontSize;
    return SafeArea(
      top: false,
      child: NativePanelHost(
        viewType: 'dsh/native/message_selection',
        retryKey: const ValueKey('message-selection-retry'),
        eagerGestures: true,
        onCancel: () => Navigator.of(context).maybePop(),
        model: {
          'revision': revision,
          'title': l.chatSelectText,
          'closeLabel': l.commonClose,
          'copyAllLabel': l.chatCopyAll,
          if (sheet.onQuote != null) 'quoteLabel': l.chatQuote,
          'closeIcon': AppIcons.close.codePoint,
          'text': text,
          'size': size ?? 16.0,
          'fg': colors.onSurface.toARGB32(),
          'muted': colors.onSurfaceVariant.toARGB32(),
          'accent': colors.primary.toARGB32(),
          ...nativeCardFields(context, colors.surfaceContainerHigh),
          'spans': body.spans,
        },
        onAction: (call) async {
          final args = call.arguments;
          if (_closing ||
              !mounted ||
              revision != _revision ||
              args is! Map ||
              args['revision'] is! int ||
              args['revision'] != revision) {
            return;
          }
          switch (call.method) {
            case 'close':
              _closing = true;
              Navigator.of(context).pop();
            case 'copyAll':
              _closing = true;
              sheet.onCopyAll();
            case 'quote':
              final start = args['start'];
              final end = args['end'];
              final quote = sheet.onQuote;
              if (quote == null || start is! int || end is! int || start < 0 || end <= start || end > text.length) {
                return;
              }
              // Android and Dart both use UTF-16 offsets. Never accept broken surrogate pairs.
              bool boundary(int i) => i == text.length || (text.codeUnitAt(i) & 0xfc00) != 0xdc00;
              if (!boundary(start) || !boundary(end)) return;
              final selected = text.substring(start, end);
              if (selected.trim().isEmpty) return;
              _closing = true;
              quote(selected);
          }
        },
      ),
    );
  }
}

/// Keep one selectable document across paragraphs, tables and code. Only
/// rendered characters have offsets. Markdown source stays with Copy All.
class _SelectionDocument {
  _SelectionDocument(this.context);
  final BuildContext context;
  final out = StringBuffer();
  final spans = <Map<String, Object>>[];
  late final colors = Theme.of(context).colorScheme;
  late final dsh = DshColors.of(context);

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
      nodes(item.children, separator: '\n');
    }
  }

  void _node(MdNode node) {
    final start = out.length;
    void mark(Map<String, Object> style) {
      if (out.length > start) spans.add({'start': start, 'end': out.length, ...style});
    }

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
        mark({'bg': colors.primaryContainer.toARGB32(), 'color': colors.onPrimaryContainer.toARGB32()});
      case MdSubscript(:final children) || MdSuperscript(:final children):
        nodes(children);
        mark({'scale': 0.85});
      case MdCodeBlock(code: final text) || MdInlineCode(:final text):
        out.write(text);
        mark({'mono': true, 'color': dsh.codeWellFg.toARGB32(), 'bg': dsh.codeWellBg.toARGB32()});
      case MdInlineLatex(:final tex) || MdBlockLatex(:final tex):
        out.write(tex);
        mark({'mono': true});
      case MdLink(:final children):
        nodes(children);
        mark({'underline': true, 'color': colors.primary.toARGB32()});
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
