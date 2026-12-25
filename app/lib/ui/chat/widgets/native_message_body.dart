part of 'message_selection.dart';

/// The native renderer cannot accept this model. The caller falls back to the
/// message's existing Flutter Markdown subtree, which keeps all content.
final class _NativePayloadTooLarge implements Exception {}

/// Ordinary text uses bounded native views. References, secret controls,
/// rich documents and media have their own layout and interaction models.
Widget chatMessageBody(BuildContext context, MessageSelection message, {TextStyle? promptStyle}) {
  // Standalone previews can be built without the application's provider tree.
  try {
    ProviderScope.containerOf(context, listen: false);
  } on StateError {
    return message;
  }
  return _NativeChatMessage(message: message, promptStyle: promptStyle);
}

/// Owns the incremental parser for one mounted reply. The parser is reset by
/// [NativeReplyParser] whenever the text is replaced rather than appended.
class _NativeChatMessage extends ConsumerStatefulWidget {
  const _NativeChatMessage({required this.message, this.promptStyle});

  final MessageSelection message;
  final TextStyle? promptStyle;

  @override
  ConsumerState<_NativeChatMessage> createState() => _NativeChatMessageState();
}

class _NativeChatMessageState extends ConsumerState<_NativeChatMessage> {
  var _liveParser = NativeReplyParser();

  @override
  void didUpdateWidget(_NativeChatMessage oldWidget) {
    super.didUpdateWidget(oldWidget);
    // A finished message uses the static parse cache. Do not retain a second
    // copy of its live AST and segment strings for the rest of the visit.
    if (oldWidget.message.live && !widget.message.live) _liveParser = NativeReplyParser();
  }

  @override
  Widget build(BuildContext context) {
    final message = widget.message;
    final promptStyle = widget.promptStyle;
    if (!ref.watch(nativeActionsProvider)) return message;
    final raw = message.text;
    if (!nativePayloadFits(raw, defaultMaxNativePanelPayloadBytes)) return message;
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
    try {
      final nodes = _nativeReplyNodes(raw, live: message.live, parser: _liveParser);
      // A reply can contain dedicated Markdown (math, media, interactive cards)
      // and ordinary fences. Both paths share the same code block renderer.
      return ReplyCodeScope(
        render: (context, code) => _nativeCode(context, message, code),
        child: _replyBlocks(context, message, nodes, body) ?? message,
      );
    } on _NativePayloadTooLarge {
      return message;
    }
  }
}

// Static replies are parsed again when a long conversation scrolls them out
// and back into view. Keep a small, weighted LRU so reopening a heavy message
// does not repeat Markdown normalization and parsing. Live drafts bypass it:
// their text changes on almost every frame and would only evict useful history.
const _maxNativeParseCacheBytes = 8 * 1024 * 1024;
const _maxNativeParseCacheEntries = 24;
final _nativeParseCache = LinkedHashMap<String, ({List<MdNode> nodes, int weight})>();
int _nativeParseCacheWeight = 0;

@visibleForTesting
int debugNativeReplyParseCount = 0;

@visibleForTesting
int get debugNativeParseCacheWeight => _nativeParseCacheWeight;

@visibleForTesting
void clearNativeMessageCaches() {
  _nativeParseCache.clear();
  _nativeParseCacheWeight = 0;
  clearNativeTableLayoutCache();
  clearNativeMessageMathCache();
  _clearTextLayouts();
}

List<MdNode> _nativeReplyNodes(String raw, {required bool live, required NativeReplyParser parser}) {
  watchNativeChatCacheMemory(clearNativeMessageCaches);
  if (live) {
    debugNativeReplyParseCount++;
    return parser.parse(MarkdownBody.inlineSource(raw, live: true), raw: raw);
  }
  final hit = _nativeParseCache.remove(raw);
  if (hit != null) {
    _nativeParseCache[raw] = hit;
    return hit.nodes;
  }
  debugNativeReplyParseCount++;
  final nodes = Plusparse.parse(MarkdownBody.inlineSource(raw, live: false)).children;
  final weight = raw.length * 2 + nodes.length * 64;
  if (weight <= _maxNativeParseCacheBytes) {
    while (_nativeParseCache.isNotEmpty &&
        (_nativeParseCache.length >= _maxNativeParseCacheEntries ||
            _nativeParseCacheWeight + weight > _maxNativeParseCacheBytes)) {
      _nativeParseCacheWeight -= _nativeParseCache.remove(_nativeParseCache.keys.first)!.weight;
    }
    _nativeParseCache[raw] = (nodes: nodes, weight: weight);
    _nativeParseCacheWeight += weight;
  }
  return nodes;
}

bool _standaloneImage(MdNode node) => switch (node) {
  MdParagraph(children: [MdImage()]) => true,
  _ => false,
};

// Don't split a whole code block into temporary strings just to check line length.
bool _hasOversizedCodeLine(String text) {
  const limit = 64 * 1024;
  var start = 0;
  while (text.length - start > limit) {
    final end = text.indexOf('\n', start);
    if (end < 0 || end - start > limit) return true;
    start = end + 1;
  }
  return false;
}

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
        if (!nativePayloadFits(node.code, defaultMaxNativePanelPayloadBytes) || _hasOversizedCodeLine(node.code)) {
          return null;
        }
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
              // The formula source is built later, outside the reply's budget guard.
              try {
                return _nativeText(context, message, source, mono, live: false, multiple: true);
              } on _NativePayloadTooLarge {
                return LongTextWell(text: node.tex, style: mono, title: 'LaTeX', maxHeight: 240);
              }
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
  try {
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
  } on _NativePayloadTooLarge {
    return LongTextWell(text: code.text, style: code.style, title: code.label, maxHeight: 240);
  }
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
  final _MessageRun fullRun = (text: text, spans: document.spans, links: document.links);
  final fullFields = {...fields, ...fullRun.model};
  if (!nativePayloadFits(fullFields, defaultMaxNativePanelPayloadBytes)) {
    // The raw prompt may fit by itself but not with its model fields.
    if (prompt) return message;
    throw _NativePayloadTooLarge();
  }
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
      final scaler = MediaQuery.textScalerOf(context);
      // Leave room for differences in Android font metrics. Split after
      // Markdown parsing so references and multiline emphasis survive.
      final limit = math.min(1500.0, 3200 / MediaQuery.devicePixelRatioOf(context));
      // Give the row its approximate final footprint on the very first frame.
      // The native layout reports the exact height after shaping its own font.
      // Unwrapped code only breaks at its newlines: estimate those lines
      // rather than shaping one unbounded line on the UI thread.
      final layout = code != null && !code.wrap
          ? (
              parts: _lineParts(text, scaler.scale(style.fontSize ?? 13) * (style.height ?? 1.55), limit),
              shrink: double.infinity,
            )
          : _layoutText(
              text,
              style,
              scaler,
              Directionality.of(context),
              math.max(1.0, maxWidth - inset),
              limit,
              prompt: prompt,
            );
      // Shrink-wrap only with room for the device's own font metrics: Android
      // shapes the same text wider than this painter measured it, and a tight
      // box wraps a couple of trailing characters onto a line of their own.
      final allowance = math.max(12.0, (style.fontSize ?? 16.0) * 1.2);
      final width = !prompt ? maxWidth : math.min(maxWidth, (layout.shrink + allowance).ceilToDouble());
      final parts = layout.parts;
      final last = parts.length - 1;
      return Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (final (index, part) in parts.indexed)
            _LazyNativePart(
              key: ValueKey('native-part-$index'),
              lazy: parts.length > 1,
              width: width,
              height:
                  part.height +
                  (alert != null
                      ? (index == 0 ? 48 : 20)
                      : code == null
                      ? 0
                      : index == 0
                      ? 60
                      : 24),
              builder: (height, onMeasuredHeight, onSelection) {
                // Offscreen placeholders need geometry only. Copy text and clip
                // UTF-16 ranges when this part actually mounts, not at layout.
                final whole = part.start == 0 && part.end == text.length;
                final run = whole ? fullRun : _messageRun(fullRun, part);
                return _InlineMessage(
                  width: width,
                  message: message,
                  run: run,
                  split: multiple || parts.length > 1,
                  markdown: !prompt,
                  live: live && index == last,
                  fields: whole ? fullFields : {...fields, ...run.model},
                  code: code,
                  alert: alert != null,
                  first: index == 0,
                  style: style,
                  initialHeight: height,
                  onMeasuredHeight: onMeasuredHeight,
                  onSelection: onSelection,
                  font: font,
                );
              },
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

typedef _TextLayout = ({List<_MessagePart> parts, double shrink});

// Plain data only: painters and paragraphs are released right after use.
// Kept small because each entry also retains its message text.
const _textLayoutCapacity = 24;
const _maxNativeTextLayoutCacheBytes = 4 * 1024 * 1024;
final _textLayouts =
    LinkedHashMap<
      (String, TextStyle, TextScaler, TextDirection, double, double, bool),
      ({_TextLayout layout, int weight})
    >();
int _textLayoutCacheWeight = 0;
bool _textLayoutsWatchFonts = false;

@visibleForTesting
int get debugNativeTextLayoutCacheEntries => _textLayouts.length;

@visibleForTesting
int get debugNativeTextLayoutCacheWeight => _textLayoutCacheWeight;

void _clearTextLayouts() {
  _textLayouts.clear();
  _textLayoutCacheWeight = 0;
}

/// Measure [text] once per input. Rebuilds and repeated layout passes of the
/// same message reuse the split instead of shaping the whole text again.
_TextLayout _layoutText(
  String text,
  TextStyle style,
  TextScaler scaler,
  TextDirection direction,
  double wrapWidth,
  double limit, {
  required bool prompt,
}) {
  watchNativeChatCacheMemory(clearNativeMessageCaches);
  if (!_textLayoutsWatchFonts) {
    _textLayoutsWatchFonts = true;
    // A font that finishes loading changes every measurement.
    PaintingBinding.instance.systemFonts.addListener(_clearTextLayouts);
  }
  final key = (text, style, scaler, direction, wrapWidth, limit, prompt);
  final cached = _textLayouts.remove(key);
  if (cached != null) {
    _textLayouts[key] = cached;
    return cached.layout;
  }
  final painter = TextPainter(
    text: TextSpan(text: text, style: style),
    textDirection: direction,
    textScaler: scaler,
  );
  try {
    painter.layout(maxWidth: wrapWidth);
    final _TextLayout layout = (
      parts: List<_MessagePart>.unmodifiable(_messageParts(painter, text, limit)),
      shrink: prompt ? painter.maxIntrinsicWidth : double.infinity,
    );
    final weight = text.length * 2 + layout.parts.length * 32 + 128;
    if (weight <= _maxNativeTextLayoutCacheBytes) {
      while (_textLayouts.isNotEmpty &&
          (_textLayouts.length >= _textLayoutCapacity ||
              _textLayoutCacheWeight + weight > _maxNativeTextLayoutCacheBytes)) {
        _textLayoutCacheWeight -= _textLayouts.remove(_textLayouts.keys.first)!.weight;
      }
      _textLayouts[key] = (layout: layout, weight: weight);
      _textLayoutCacheWeight += weight;
    }
    return layout;
  } finally {
    painter.dispose();
  }
}

/// Split text that never soft-wraps at its hard line breaks. Each part ends
/// before a newline and the next starts after it, so joining the parts with
/// '\n' restores [text]. A newline never sits inside a surrogate pair.
List<_MessagePart> _lineParts(String text, double lineHeight, double limit) {
  final perPart = math.max(1, (limit / lineHeight).floor());
  final parts = <_MessagePart>[];
  var start = 0;
  var lines = 0;
  for (var i = 0; i < text.length - 1; i++) {
    if (text.codeUnitAt(i) != 10 || ++lines < perPart) continue;
    parts.add((start: start, end: i, height: math.max(1.0, lines * lineHeight)));
    start = i + 1;
    lines = 0;
  }
  if (text.isNotEmpty && text.codeUnitAt(text.length - 1) == 10) lines++;
  parts.add((start: start, end: text.length, height: math.max(1.0, (lines + 1) * lineHeight)));
  return parts;
}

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
    // Only the final 35% of the current part is eligible. A lastIndexOf
    // from every cut would rescan all earlier parts of a single long paragraph.
    final threshold = start + (next - start) * .65;
    for (var at = next - 1; at > threshold; at--) {
      if (text.codeUnitAt(at) != 10 || text.codeUnitAt(at + 1) != 10) continue;
      if (at + 2 <= next) next = at + 2;
      break;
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

_MessageRun _messageRun(_MessageRun source, _MessagePart part) {
  if (part.start == 0 && part.end == source.text.length) return source;
  return (
    text: source.text.substring(part.start, part.end),
    spans: [
      for (final span in source.spans)
        if ((span['end'] as int) > part.start && (span['start'] as int) < part.end)
          {
            ...span,
            'start': math.max(0, (span['start'] as int) - part.start),
            'end': math.min(part.end, span['end'] as int) - part.start,
          },
    ],
    links: [
      for (final link in source.links)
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
    this.onMeasuredHeight,
    this.onSelection,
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

  /// Native height reports, so a lazily unmounted part keeps its size.
  final ValueChanged<double>? onMeasuredHeight;

  /// An active native selection must keep this part mounted.
  final ValueChanged<bool>? onSelection;

  @override
  ConsumerState<_InlineMessage> createState() => _InlineMessageState();
}

class _InlineMessageState extends ConsumerState<_InlineMessage> with AutomaticKeepAliveClientMixin {
  int _revision = 0;
  bool _selected = false;
  bool _stepping = false;

  // Parent rebuilds and a growing reply must not resend unchanged content:
  // equal content keeps the same model instance and revision. Destinations
  // take part in equality even though only the ranges go across the channel.
  Map<String, Object>? _content;
  Map<String, Object>? _model;
  List<MessageLink>? _destinations;

  Map<String, Object> _renderModel(Map<String, Object> data) {
    final previous = _model;
    final destinations = widget.cells == null
        ? widget.run.links
        : [
            for (final row in widget.cells!)
              for (final cell in row) ...cell.links,
          ];
    if (previous != null && listEquals(_destinations, destinations) && sameNativeField(_content, data)) {
      return previous;
    }
    _content = data;
    _destinations = destinations;
    return _model = <String, Object>{'revision': ++_revision, ...data};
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
    widget.onSelection?.call(active);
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
    final panel = NativePanelHost(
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
      onMeasuredHeight: widget.onMeasuredHeight,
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
    return HorizontalDragRegion(enabled: table != null || code != null && !code.wrap, child: panel);
  }
}

typedef _PartBuilder = Widget Function(
  double initialHeight,
  ValueChanged<double> onMeasuredHeight,
  ValueChanged<bool> onSelection,
);

/// Each part of a long message is a native view with its own fonts, layout
/// and surface. Creating all of them at once while flinging through a long
/// reply stalls the list and runs the process out of memory. A lazy part
/// shows its native view only near the viewport and otherwise keeps an
/// empty box of the last known size, so the list geometry never moves.
class _LazyNativePart extends StatefulWidget {
  const _LazyNativePart({
    super.key,
    required this.lazy,
    required this.width,
    required this.height,
    required this.builder,
  });

  /// A single part mounts directly. It keeps this wrapper so a growing reply
  /// retains its first native view when the text gains a second part.
  final bool lazy;
  final double width;

  /// The estimated height before the native view measures itself.
  final double height;
  final _PartBuilder builder;

  @override
  State<_LazyNativePart> createState() => _LazyNativePartState();
}

class _LazyNativePartState extends State<_LazyNativePart> {
  ScrollableState? _scrollable;
  ScrollPosition? _position;
  late bool _native = !widget.lazy;
  bool _selected = false;
  bool _pending = false;

  /// The last height the native view reported for the current content.
  double? _measured;

  /// The rendered height when the native view was last removed.
  double? _placeholder;

  /// Starts a remounted view at its measured height instead of the estimate.
  double? _mountHeight;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _listen();
  }

  @override
  void didUpdateWidget(_LazyNativePart oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.height != widget.height || oldWidget.width != widget.width) {
      // Another estimate means other text or bounds: old sizes are stale.
      _measured = _placeholder = _mountHeight = null;
    }
    if (!widget.lazy) _native = true;
    if (oldWidget.lazy != widget.lazy) _listen();
    _schedule();
  }

  @override
  void dispose() {
    _position?.removeListener(_schedule);
    super.dispose();
  }

  void _listen() {
    final scrollable = widget.lazy ? Scrollable.maybeOf(context, axis: Axis.vertical) : null;
    final position = scrollable?.position;
    _scrollable = scrollable;
    // Outside a scroll view every part is on screen.
    if (scrollable == null) _native = true;
    if (!identical(position, _position)) {
      _position?.removeListener(_schedule);
      _position = position?..addListener(_schedule);
    }
    _schedule();
  }

  // Coalesce scroll ticks into one check after the next layout.
  void _schedule() {
    if (_pending || !widget.lazy) return;
    _pending = true;
    SchedulerBinding.instance.addPostFrameCallback((_) {
      _pending = false;
      _check();
    });
  }

  void _check() {
    if (!mounted || !widget.lazy) return;
    final near = _near();
    if (near == null || near == _native || (!near && _selected)) return;
    final box = context.findRenderObject();
    if (!near && box is RenderBox && box.hasSize) _placeholder = box.size.height;
    if (near) _mountHeight = _measured;
    setState(() => _native = near);
  }

  /// Whether the part is close enough to the viewport for a native view.
  /// Mounted parts stay longer than new ones need to come in, so a part on
  /// the edge does not flip on every frame. Null keeps the current state.
  bool? _near() {
    if (_position == null) return true;
    final viewport = _scrollable?.context.findRenderObject();
    final box = context.findRenderObject();
    if (viewport is! RenderBox ||
        box is! RenderBox ||
        !viewport.attached ||
        !box.attached ||
        !viewport.hasSize ||
        !box.hasSize) {
      return null;
    }
    final transform = box.getTransformTo(viewport);
    // A kept-alive row outside the list is not painted and has no position.
    if (transform.determinant() == 0) return null;
    final bounds = MatrixUtils.transformRect(transform, Offset.zero & box.size);
    final extent = viewport.size.height;
    final above = extent * (_native ? 1.5 : .5);
    final below = extent * (_native ? 2.5 : .75);
    return bounds.bottom >= -above && bounds.top <= extent + below;
  }

  void _selection(bool active) {
    _selected = active;
    if (!active) _schedule();
  }

  void _height(double height) => _measured = height;

  @override
  Widget build(BuildContext context) {
    if (!_native) return SizedBox(width: widget.width, height: _placeholder ?? widget.height);
    return widget.builder(_mountHeight ?? widget.height, _height, _selection);
  }
}
