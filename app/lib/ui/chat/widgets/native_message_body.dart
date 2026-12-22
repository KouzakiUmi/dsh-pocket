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
      final document = NativeMessageDocument(context);
      final raw = message.text;
      final theme = DshThemeStyle.of(context);
      if (promptStyle != null) {
        if (message.child is! ReferenceText ||
            findSecrets(raw).isNotEmpty ||
            parseMessageMentions(raw, labels: MentionLabels.all).isNotEmpty) {
          return message;
        }
        document.out.write(raw);
      } else {
        if (MarkdownPatterns.maybeOf(context) != null) return message;
        document.markdown(MarkdownBody.inlineSource(raw, live: message.live));
        if (!document.inline) return message;
      }

      final reading = promptStyle == null && theme.components.useReadingFontForReply;
      final base =
          promptStyle ??
          AppType.chatBody(context, color: theme.onAssistantBubble ?? Theme.of(context).colorScheme.onSurface);
      final style = reading ? theme.readingTextStyle(base) : base;
      final text = document.out.toString();
      final role = reading ? theme.typography.readingFont : 'system';
      final font = nativeFontFields(nativeThemeFont(theme, role: role), style.fontFamily);
      return LayoutBuilder(
        builder: (context, constraints) {
          final maxWidth = constraints.maxWidth;
          if (!maxWidth.isFinite || maxWidth <= 0) return message;
          // Give the row its approximate final footprint on the very first frame.
          // The native layout reports the exact height after shaping its own font.
          final painter = TextPainter(
            text: TextSpan(text: text, style: style),
            textDirection: Directionality.of(context),
            textScaler: MediaQuery.textScalerOf(context),
          )..layout(maxWidth: maxWidth);
          final width = promptStyle == null
              ? maxWidth
              : math.min(maxWidth, painter.maxIntrinsicWidth.ceilToDouble() + 3);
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
                  text: text.substring(part.start, part.end),
                  spans: parts.length == 1
                      ? document.spans
                      : [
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
                        (
                          start: math.max(0, link.start - part.start),
                          end: math.min(part.end, link.end) - part.start,
                          url: link.url,
                        ),
                  ],
                  split: parts.length > 1,
                  markdown: promptStyle == null,
                  live: message.live && part == parts.last,
                  style: style,
                  initialHeight: part.height,
                  font: font,
                ),
            ],
          );
        },
      );
    },
  );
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

class _InlineMessage extends ConsumerStatefulWidget {
  const _InlineMessage({
    required this.message,
    required this.text,
    required this.spans,
    required this.links,
    required this.split,
    required this.markdown,
    required this.live,
    required this.style,
    required this.initialHeight,
    required this.width,
    required this.font,
  });

  final MessageSelection message;
  final String text;
  final List<Map<String, Object>> spans;
  final List<MessageLink> links;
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
    if (settled && previous != null && listEquals(_destinations, widget.links)) {
      bool same(String key, Object value) {
        final old = previous[key];
        if (key == 'links') return true;
        if (value is List<String>) return listEquals(old as List<String>?, value);
        if (value is List<Map<String, Object>>) {
          return old is List<Map<String, Object>> &&
              old.length == value.length &&
              value.asMap().entries.every((e) => mapEquals(old[e.key], e.value));
        }
        if (value is Map && old is Map) {
          return mapEquals(old, value) ||
              value['themeFont'] is Map &&
                  old['themeFont'] is Map &&
                  mapEquals(old['themeFont'] as Map, value['themeFont'] as Map);
        }
        return value == old;
      }

      if (previous.length == data.length + 1 && data.entries.every((e) => same(e.key, e.value))) return previous;
    }
    data['revision'] = ++_revision;
    _settled = settled ? data : null;
    _destinations = settled ? widget.links : null;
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
    final model = _renderModel({
      'text': widget.text,
      'spans': widget.spans,
      'size': style.fontSize ?? 16.0,
      'lineHeight': style.height ?? 1.5,
      'letterSpacing': style.letterSpacing ?? 0.0,
      'fg': (style.color ?? colors.onSurface).toARGB32(),
      'accent': colors.primary.toARGB32(),
      if (widget.font.isNotEmpty) 'uiFont': widget.font,
      if (widget.links.isNotEmpty)
        'links': [
          for (final link in widget.links) {'start': link.start, 'end': link.end},
        ],
      'live': widget.live,
      'tap': message.onTap != null,
      'actions': [for (final action in actions) action.$1],
    });
    final revision = _revision;
    return NativePanelHost(
      viewType: 'dsh/native/message_body',
      autoResize: true,
      textGestures: true,
      initialHeight: widget.initialHeight,
      viewWidth: widget.width,
      inlineRetry: true,
      onFailure: () => _keepSelection(false),
      retryKey: const ValueKey('message-body-retry'),
      model: model,
      onAction: (call) async {
        if (!mounted || revision != _revision) return;
        final args = call.arguments;
        if (args is! Map || args['revision'] is! int || args['revision'] != revision) return;
        switch (call.method) {
          case 'selection':
            if (args['active'] case final bool active) _keepSelection(active);
          case 'edge':
            if (args['y'] case final num y) unawaited(_scrollEdge(y.toDouble()));
          case 'link':
            final index = args['index'];
            if (_selected || index is! int || index < 0 || index >= widget.links.length) return;
            MarkdownBody.openLink(context, widget.links[index].url);
          case 'tap':
            if (!_selected) message.onTap?.call();
          case 'select':
            final index = args['index'];
            if (index is! int || index < 0 || index >= actions.length) return;
            final selected = selectedMessageRange(widget.text, args);
            if (selected == null) return;
            _keepSelection(false);
            actions[index].$2(selected);
        }
      },
    );
  }
}
