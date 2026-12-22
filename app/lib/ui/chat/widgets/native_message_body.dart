part of 'message_selection.dart';

/// Ordinary inline text uses one native view. References, secret controls,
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
        final source = MarkdownBody.inlineSource(raw, live: message.live);
        if (source == null) return message;
        document.markdown(source);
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
          final height = painter.height.ceilToDouble();
          painter.dispose();
          // Long documents need the block renderer: a single Android texture
          // cannot grow without limit, especially with large accessibility fonts.
          if (height > math.min(1700, 3600 / MediaQuery.devicePixelRatioOf(context))) return message;
          return _InlineMessage(
            width: width,
            message: message,
            text: text,
            spans: document.spans,
            style: style,
            initialHeight: math.max(1, height),
            font: font,
          );
        },
      );
    },
  );
}

class _InlineMessage extends ConsumerStatefulWidget {
  const _InlineMessage({
    required this.message,
    required this.text,
    required this.spans,
    required this.style,
    required this.initialHeight,
    required this.width,
    required this.font,
  });

  final MessageSelection message;
  final String text;
  final List<Map<String, Object>> spans;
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
    final revision = ++_revision;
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
    return NativePanelHost(
      viewType: 'dsh/native/message_body',
      autoResize: true,
      textGestures: true,
      initialHeight: widget.initialHeight,
      viewWidth: widget.width,
      inlineRetry: true,
      onFailure: () => _keepSelection(false),
      retryKey: const ValueKey('message-body-retry'),
      model: {
        'revision': revision,
        'text': widget.text,
        'spans': widget.spans,
        'size': style.fontSize ?? 16.0,
        'lineHeight': style.height ?? 1.5,
        'letterSpacing': style.letterSpacing ?? 0.0,
        'fg': (style.color ?? colors.onSurface).toARGB32(),
        'accent': colors.primary.toARGB32(),
        if (widget.font.isNotEmpty) 'uiFont': widget.font,
        'live': message.live,
        'tap': message.onTap != null,
        'actions': [for (final action in actions) action.$1],
      },
      onAction: (call) async {
        if (!mounted || revision != _revision) return;
        final args = call.arguments;
        if (args is! Map || args['revision'] is! int || args['revision'] != revision) return;
        switch (call.method) {
          case 'selection':
            if (args['active'] case final bool active) _keepSelection(active);
          case 'edge':
            if (args['y'] case final num y) unawaited(_scrollEdge(y.toDouble()));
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
