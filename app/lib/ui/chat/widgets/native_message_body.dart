part of 'message_selection.dart';

/// Ordinary text uses bounded native views. References, secret controls,
/// rich documents and media have their own layout and interaction models.
Widget chatMessageBody(BuildContext context, MessageSelection message, {TextStyle? promptStyle}) {
  // Standalone previews can be built without the application's provider tree.
  try {
    ProviderScope.containerOf(context, listen: false);
  } on StateError {
    return message;
  }
  return Consumer(
    builder: (context, ref, _) {
      if (!ref.watch(nativeActionsProvider)) return message;
      final raw = message.text;
      if (promptStyle != null) {
        if (message.child is! ReferenceText ||
            findSecrets(raw).isNotEmpty ||
            parseMessageMentions(raw, labels: MentionLabels.all).isNotEmpty) {
          return message;
        }
        final document = NativeMessageDocument(context);
        document.out.write(raw);
        return _nativeText(context, message, document, promptStyle, prompt: true, live: message.live);
      }
      if (MarkdownPatterns.maybeOf(context) != null) return message;
      final theme = DshThemeStyle.of(context);
      final base = AppType.chatBody(context, color: theme.onAssistantBubble ?? Theme.of(context).colorScheme.onSurface);
      final body = theme.components.useReadingFontForReply ? theme.readingTextStyle(base) : base;
      final nodes = Plusparse.parse(MarkdownBody.inlineSource(raw, live: message.live)).children;
      // A reply can contain dedicated Markdown (math, media, interactive cards)
      // and ordinary fences. Both paths share the same code block renderer.
      return ReplyCodeScope(
        render: (context, code) => _nativeCode(context, message, code),
        child: _replyBlocks(context, message, nodes, body) ?? message,
      );
    },
  );
}

bool _standaloneImage(MdNode node) => switch (node) {
  MdParagraph(children: [MdImage()]) => true,
  _ => false,
};

Widget? _replyBlocks(BuildContext context, MessageSelection message, List<MdNode> nodes, TextStyle body) {
  final theme = DshThemeStyle.of(context);
  final colors = Theme.of(context).colorScheme;
  final blocks = <Widget>[];
  for (var i = 0; i < nodes.length;) {
    final node = nodes[i++];
    final document = NativeMessageDocument(context);
    int? heading;
    MarkdownAlertType? alertType;
    var decoration = 'none';
    var style = body;
    switch (node) {
      case MdCodeBlock():
        blocks.add(MarkdownBody.replyFence(context, node, live: message.live));
        continue;
      case MdBlockLatex():
        blocks.add(
          NativeMessageMath(
            tex: node.tex,
            style: body,
            onTap: message.onTap,
            source: (context) {
              final source = NativeMessageDocument(context)..out.write(node.tex);
              final mono = AppType.mono(
                size: (body.fontSize ?? 16) * .875,
                color: DshColors.of(context).textTertiary,
                height: 1.55,
              );
              return _nativeText(context, message, source, mono, live: false, multiple: true);
            },
          ),
        );
        continue;
      case MdParagraph(children: [final MdImage image]):
        blocks.add(MarkdownBody.replyImage(image, body));
        continue;
      case MdTable():
        final table = _messageTable(context, message, node, body, live: message.live && i == nodes.length);
        if (table == null) return null;
        blocks.add(table);
        continue;
      case MdHeading(:final children, :final level):
        document.nodes(children);
        heading = level;
        style = MarkdownBody.replyHeading(context, level);
        decoration = switch (theme.components.headingStyle) {
          ThemeHeadingStyle.marker => 'marker',
          ThemeHeadingStyle.underline when level <= 2 => 'underline',
          _ => 'none',
        };
      case MdBlockQuote(:final children, :final alert):
        alertType = alert?.type;
        document.nodes(alert?.children ?? children, separator: '\n\n');
        if (alert == null) {
          style = body.copyWith(color: colors.onSurfaceVariant);
          decoration = 'quote';
        }
      case MdHorizontalRule():
        blocks.add(Divider(height: 24, thickness: .5, color: theme.rule ?? colors.outlineVariant));
        continue;
      default:
        // Preserve in-place cross-paragraph selection for consecutive prose.
        final start = i - 1;
        while (i < nodes.length &&
            nodes[i] is! MdCodeBlock &&
            nodes[i] is! MdHeading &&
            nodes[i] is! MdTable &&
            nodes[i] is! MdBlockLatex &&
            !_standaloneImage(nodes[i]) &&
            nodes[i] is! MdBlockQuote &&
            nodes[i] is! MdHorizontalRule) {
          i++;
        }
        document.nodes(nodes.sublist(start, i), separator: '\n\n');
    }
    if (!document.supportsInline || (document.out.isEmpty && alertType == null)) return null;
    blocks.add(
      _nativeText(
        context,
        message,
        document,
        style,
        heading: heading,
        alert: alertType,
        decoration: decoration,
        multiple: blocks.isNotEmpty || i < nodes.length,
        live: message.live && i == nodes.length,
      ),
    );
  }
  if (blocks.isEmpty) return null;
  // Keep the first view mounted when a streamed reply gains a second block.
  return MarkdownReplyScope(
    reply: theme.pack != null,
    child: MarkdownGalleryScope(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: MarkdownBody.replyGap(context, body),
        children: blocks,
      ),
    ),
  );
}

Widget _nativeCode(BuildContext context, MessageSelection message, ReplyCode code) {
  final document = NativeMessageDocument(context);
  document.out.write(code.text);
  var offset = 0;
  void visit(TextSpan span, TextStyle parent) {
    final style = parent.merge(span.style);
    final start = offset;
    offset += span.text?.length ?? 0;
    if (offset > start &&
        (style.color != code.style.color ||
            style.backgroundColor != null ||
            (style.fontWeight?.value ?? 0) >= 600 ||
            style.fontStyle == FontStyle.italic)) {
      document.spans.add({
        'start': start,
        'end': offset,
        'color': ?style.color?.toARGB32(),
        'bg': ?style.backgroundColor?.toARGB32(),
        if ((style.fontWeight?.value ?? 0) >= 600) 'bold': true,
        if (style.fontStyle == FontStyle.italic) 'italic': true,
      });
    }
    for (final child in span.children ?? const <InlineSpan>[]) {
      if (child is TextSpan) visit(child, style);
    }
  }

  visit(code.syntax, code.style);
  if (offset != code.text.length) document.spans.clear();
  return Padding(
    padding: const EdgeInsets.symmetric(vertical: 8),
    child: _nativeText(
      context,
      message,
      document,
      code.style,
      code: code,
      multiple: true,
      live: message.live && !code.closed,
    ),
  );
}

Widget _nativeText(
  BuildContext context,
  MessageSelection message,
  NativeMessageDocument document,
  TextStyle style, {
  bool prompt = false,
  required bool live,
  bool multiple = false,
  int? heading,
  MarkdownAlertType? alert,
  String decoration = 'none',
  ReplyCode? code,
}) {
  final theme = DshThemeStyle.of(context);
  final text = document.out.toString();
  final role = heading != null
      ? theme.typography.headingFont
      : !prompt && theme.components.useReadingFontForReply
      ? theme.typography.readingFont
      : 'system';
  final font = code != null
      ? nativeMonoFontFields(theme)
      : nativeUiFontFields(theme, role: role, family: style.fontFamily);
  final colors = Theme.of(context).colorScheme;
  final fields = <String, Object>{
    if (heading != null) ...{'heading': heading, 'weight': style.fontWeight?.value ?? 600},
    if (decoration != 'none') ...{
      'decoration': decoration,
      'rule': (decoration == 'marker' ? theme.rule ?? colors.primary : colors.outlineVariant).toARGB32(),
    },
    if (code != null) ..._codeFields(context, code),
    if (alert != null) ..._alertFields(context, alert),
  };
  return LayoutBuilder(
    builder: (context, constraints) {
      final maxWidth = constraints.hasBoundedWidth ? constraints.maxWidth : MediaQuery.sizeOf(context).width;
      final inset = code != null
          ? 32.0
          : alert != null
          ? 26.0
          : decoration == 'marker'
          ? 11.0
          : decoration == 'quote'
          ? 15.0
          : 0.0;
      final wrapWidth = code != null && !code.wrap ? double.infinity : math.max(1.0, maxWidth - inset);
      // Give the row its approximate final footprint on the very first frame.
      // The native layout reports the exact height after shaping its own font.
      final painter = TextPainter(
        text: TextSpan(text: text, style: style),
        textDirection: Directionality.of(context),
        textScaler: MediaQuery.textScalerOf(context),
      )..layout(maxWidth: wrapWidth);
      // Shrink-wrap only with room for the device's own font metrics: Android
      // shapes the same text wider than this painter measured it, and a tight
      // box wraps a couple of trailing characters onto a line of their own.
      final shrink = prompt ? painter.maxIntrinsicWidth : double.infinity;
      final allowance = math.max(12.0, (style.fontSize ?? 16.0) * 1.2);
      final width = !prompt ? maxWidth : math.min(maxWidth, (shrink + allowance).ceilToDouble());
      // Leave room for differences in Android font metrics. Split after
      // Markdown parsing so references and multiline emphasis survive.
      final limit = math.min(1500.0, 3200 / MediaQuery.devicePixelRatioOf(context));
      final parts = _messageParts(painter, text, limit);
      painter.dispose();
      return Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (final part in parts)
            _InlineMessage(
              width: width,
              message: message,
              run: _messageRun(document, text, part),
              split: multiple || parts.length > 1,
              markdown: !prompt,
              live: live && part == parts.last,
              fields: fields,
              code: code,
              alert: alert != null,
              first: part == parts.first,
              style: style,
              initialHeight:
                  part.height +
                  (alert != null
                      ? (part == parts.first ? 48 : 20)
                      : code == null
                      ? 0
                      : part == parts.first
                      ? 60
                      : 24),
              font: font,
            ),
        ],
      );
    },
  );
}

Map<String, Object> _alertFields(BuildContext context, MarkdownAlertType type) {
  final alert = MarkdownBody.replyTheme(context).styleSheet.alert!.overrideFor(type)!;
  final dark = Theme.of(context).brightness == Brightness.dark;
  final theme = DshThemeStyle.of(context);
  final card = theme.pack == null
      ? null
      : nativeCardTheme(context, modelRadius: BorderRadius.circular(theme.scaleRadius(AppShape.sm)));
  return {
    'title': alert.title!,
    'icon': alert.icon!.codePoint,
    'tone': alert.color!.toARGB32(),
    'fill': (alert.backgroundColor ?? alert.color!.withValues(alpha: dark ? 0.12 : 0.08)).toARGB32(),
    if (card != null) 'cardStyle': card.style,
  };
}

Map<String, Object> _codeFields(BuildContext context, ReplyCode code) {
  final l10n = context.l10n;
  final shape = nativeCardTheme(context, modelRadius: code.radius);
  return {
    'label': code.label,
    'muted': Theme.of(context).colorScheme.onSurfaceVariant.toARGB32(),
    'headerFill': code.headerFill.toARGB32(),
    'card': code.fill.toARGB32(),
    if (shape != null)
      'cardStyle': {...shape.style, 'stroke': code.border.toARGB32(), 'width': code.borderWidth, 'rim': 0},
    'wrap': code.wrap,
    'copied': code.copied,
    'copyLabel': code.copied ? l10n.commonCopied : l10n.chatCopyCode,
    'copyIcon': (code.copied ? AppIcons.done : AppIcons.copy).codePoint,
    'wrapLabel': code.wrap ? l10n.chatUnwrapLines : l10n.chatWrapLines,
    'wrapIcon': AppIcons.wrapLines.codePoint,
    if (code.preview != null) 'previewLabel': l10n.chatPreview,
    'mermaid': code.mermaid,
  };
}

typedef _MessagePart = ({int start, int end, double height});

/// Break on measured lines, preferring paragraph boundaries. The join
/// between two stacked native views already accounts for one hard break.
List<_MessagePart> _messageParts(TextPainter painter, String text, double limit) {
  if (painter.height <= limit) {
    return [(start: 0, end: text.length, height: math.max(1.0, painter.height.ceilToDouble()))];
  }
  final parts = <_MessagePart>[];
  final lines = painter.computeLineMetrics();
  int start = 0;
  double top = 0;
  for (var i = 1; i < lines.length; i++) {
    final line = lines[i];
    final y = line.baseline - line.ascent;
    if (y - top + line.height <= limit) continue;
    final position = painter.getPositionForOffset(Offset(line.left, y + line.height / 2));
    var next = painter.getLineBoundary(position).start;
    if (next <= start || next >= text.length) continue;
    final paragraph = text.lastIndexOf('\n\n', next - 1);
    if (paragraph > start + (next - start) * .65 && paragraph + 2 <= next) {
      next = paragraph + 2;
    }
    final end = text.codeUnitAt(next - 1) == 10 ? next - 1 : next;
    if (end <= start) continue;
    final cut = painter.getOffsetForCaret(TextPosition(offset: next), Rect.zero).dy;
    parts.add((start: start, end: end, height: math.max(1.0, cut - top)));
    start = next;
    top = cut;
  }
  parts.add((start: start, end: text.length, height: math.max(1.0, painter.height - top)));
  return parts;
}

typedef _MessageRun = ({String text, List<Map<String, Object>> spans, List<MessageLink> links});

extension on _MessageRun {
  Map<String, Object> get model => {
    'text': text,
    'spans': spans,
    if (links.isNotEmpty)
      'links': [
        for (final link in links) {'start': link.start, 'end': link.end},
      ],
  };
}

const _MessageRun _emptyRun = (text: '', spans: [], links: []);

_MessageRun _messageRun(NativeMessageDocument document, String text, _MessagePart part) {
  if (part.start == 0 && part.end == text.length) {
    return (text: text, spans: document.spans, links: document.links);
  }
  return (
    text: text.substring(part.start, part.end),
    spans: [
      for (final span in document.spans)
        if ((span['end'] as int) > part.start && (span['start'] as int) < part.end)
          {
            ...span,
            'start': math.max(0, (span['start'] as int) - part.start),
            'end': math.min(part.end, span['end'] as int) - part.start,
          },
    ],
    links: [
      for (final link in document.links)
        if (link.end > part.start && link.start < part.end)
          (start: math.max(0, link.start - part.start), end: math.min(part.end, link.end) - part.start, url: link.url),
    ],
  );
}

class _InlineMessage extends ConsumerStatefulWidget {
  const _InlineMessage({
    required this.fields,
    this.code,
    this.alert = false,
    this.cells,
    required this.first,
    required this.message,
    required this.run,
    required this.split,
    required this.markdown,
    required this.live,
    required this.style,
    required this.initialHeight,
    required this.width,
    required this.font,
  });

  final Map<String, Object> fields;
  final ReplyCode? code;
  final bool alert;
  final List<List<_MessageRun>>? cells;
  final bool first;
  final MessageSelection message;
  final _MessageRun run;
  final bool split;
  final bool markdown;
  final bool live;
  final TextStyle style;
  final double initialHeight;
  final double width;
  final Map<String, Object> font;

  @override
  ConsumerState<_InlineMessage> createState() => _InlineMessageState();
}

class _InlineMessageState extends ConsumerState<_InlineMessage> with AutomaticKeepAliveClientMixin {
  int _revision = 0;
  bool _selected = false;
  bool _stepping = false;

  // A growing reply must not resend its settled parts. Destinations take
  // part in equality even though only the ranges go across the channel.
  Map<String, Object>? _settled;
  List<MessageLink>? _destinations;

  Map<String, Object> _renderModel(Map<String, Object> data) {
    final settled = widget.split && !widget.live && widget.message.live;
    final previous = _settled;
    final destinations = widget.cells == null
        ? widget.run.links
        : [
            for (final row in widget.cells!)
              for (final cell in row) ...cell.links,
          ];
    if (settled &&
        previous != null &&
        listEquals(_destinations, destinations) &&
        previous.length == data.length + 1 &&
        data.entries.every((e) => sameNativeField(previous[e.key], e.value))) {
      return previous;
    }
    data['revision'] = ++_revision;
    _settled = settled ? data : null;
    _destinations = settled ? destinations : null;
    return data;
  }

  Future<void> _scrollEdge(double y) async {
    if (!_selected || _stepping || !y.isFinite) return;
    final scrollable = Scrollable.maybeOf(context, axis: Axis.vertical);
    if (scrollable == null) return;
    final viewport = scrollable.context.findRenderObject();
    final box = context.findRenderObject();
    if (viewport is! RenderBox ||
        box is! RenderBox ||
        !box.hasSize ||
        !viewport.hasSize ||
        y < 0 ||
        y > box.size.height) {
      return;
    }
    final transform = box.getTransformTo(viewport);
    final bounds = MatrixUtils.transformRect(transform, Offset.zero & box.size);
    final target = _selectionScrollTarget(
      scrollable,
      viewport,
      bounds,
      MatrixUtils.transformPoint(transform, Offset(0, y)).dy,
    );
    if (target == null) return;
    _stepping = true;
    try {
      await scrollable.position.animateTo(target, duration: const Duration(milliseconds: 32), curve: Curves.linear);
    } finally {
      _stepping = false;
    }
  }

  @override
  bool get wantKeepAlive => _selected;

  void _keepSelection(bool active) {
    if (_selected == active || !mounted) return;
    _selected = active;
    updateKeepAlive();
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
    final message = widget.message;
    final style = widget.style;
    final colors = Theme.of(context).colorScheme;
    final extra = message.extraActions;
    final plugins = extra != null && NativeComposerScope.of(context) != null
        ? ref.watch(nativeMessageActionsProvider)
        : null;
    final actions = <(String, ValueChanged<String>)>[
      if (message.onEdit case final edit?) (MessageAction.edit.label, (_) => edit()),
      if (message.onQuote case final quote?) (MessageAction.quote.label, quote),
      (
        MessageAction.readAloud.label,
        (text) {
          final spoken = speakableSelection(text, message.text);
          if (spoken.isNotEmpty) readAloudReply(context, 'selection:$text', spoken);
        },
      ),
      if (widget.split)
        (
          MessageAction.selectText.label,
          (_) => showSelectTextSheet(context, message.text, markdown: widget.markdown, onQuote: message.onQuote),
        ),
      if (message.onMore case final more?) (context.l10n.commonMore, (_) => more()),
    ];
    if (extra != null && plugins != null && plugins.isNotEmpty) {
      final items = extra('', () {});
      for (final (index, item) in items.indexed) {
        final label = item.label;
        if (label == null || label.trim().isEmpty) continue;
        actions.add((
          label,
          (text) {
            if (!identical(plugins, ref.read(nativeMessageActionsProvider))) return;
            final current = extra(text, () {});
            if (index < current.length && current[index].label == label) {
              current[index].onPressed?.call();
            }
          },
        ));
      }
    }
    final code = widget.code;
    final table = widget.cells;
    final kind = table != null
        ? 'table'
        : widget.alert
        ? 'alert'
        : code != null
        ? 'code'
        : 'body';
    final model = _renderModel({
      ...widget.fields,
      if (code != null || widget.alert) 'header': widget.first,
      if (table == null) ...widget.run.model,
      'size': style.fontSize ?? 16.0,
      'lineHeight': style.height ?? 1.5,
      'letterSpacing': style.letterSpacing ?? 0.0,
      'fg': (style.color ?? colors.onSurface).toARGB32(),
      'accent': colors.primary.toARGB32(),
      if (widget.font.isNotEmpty) 'uiFont': widget.font,
      'live': widget.live,
      'tap': message.onTap != null,
      'actions': [for (final action in actions) action.$1],
    });
    final revision = _revision;
    return NativePanelHost(
      key: ValueKey(kind),
      viewType: 'dsh/native/message_$kind',
      // Compose the same native view before and after a wrap toggle. The
      // previous one-line texture must never fill the new multiline bounds.
      hybridComposition: code != null && !code.mermaid,
      horizontalDrag: table != null || code != null && !code.wrap,
      autoResize: true,
      textGestures: true,
      initialHeight: widget.initialHeight,
      viewWidth: widget.width,
      inlineRetry: true,
      onFailure: () => _keepSelection(false),
      retryKey: ValueKey('message-$kind-retry'),
      model: model,
      onAction: (call) async {
        if (!mounted || revision != _revision) return;
        final args = call.arguments;
        if (args is! Map || args['revision'] is! int || args['revision'] != revision) return;
        var links = widget.run.links;
        var text = widget.run.text;
        if (table != null) {
          final row = args['row'];
          final column = args['column'];
          if (row is! int ||
              row < 0 ||
              row >= table.length ||
              column is! int ||
              column < 0 ||
              column >= table[row].length) {
            return;
          }
          final cell = table[row][column];
          links = cell.links;
          text = cell.text;
        }
        switch (call.method) {
          case 'copy':
            if (widget.first) code?.copy();
          case 'wrap':
            if (widget.first && code != null && !code.mermaid) code.toggleWrap();
          case 'preview':
            if (widget.first) code?.preview?.call();
          case 'selection':
            if (args['active'] case final bool active) _keepSelection(active);
          case 'edge':
            if (args['y'] case final num y) unawaited(_scrollEdge(y.toDouble()));
          case 'link':
            final index = args['index'];
            if (_selected || index is! int || index < 0 || index >= links.length) return;
            MarkdownBody.openLink(context, links[index].url);
          case 'tap':
            if (!_selected) message.onTap?.call();
          case 'select':
            final index = args['index'];
            if (index is! int || index < 0 || index >= actions.length) return;
            final selected = selectedMessageRange(text, args);
            if (selected == null) return;
            _keepSelection(false);
            actions[index].$2(selected);
        }
      },
    );
  }
}
