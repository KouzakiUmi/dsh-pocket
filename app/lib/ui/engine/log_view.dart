import 'dart:async';

import 'package:flutter/foundation.dart' show Factory, kIsWeb, mapEquals, visibleForTesting;
import 'package:flutter/gestures.dart' show EagerGestureRecognizer;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart' show MatrixUtils, RenderBox, SelectedContent;
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:share_plus/share_plus.dart';

import '../../diagnostics/ansi.dart';
import '../../l10n/l10n.dart';
import '../../runtime/runtime_state.dart' show PublishedLogLines;
import '../../state/android_features.dart' show operatingSystemProvider;
import '../terminal/terminal_palette.dart';
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import '../theme/theme.dart';
import '../common/brief_notice.dart';

export '../../diagnostics/ansi.dart';

/// Minimal delta from one log snapshot to the next: a ring trim drops lines
/// from the front and appends only the new tail instead of resending history.
@visibleForTesting
Map<String, Object?>? nativeLogDelta(List<String> previous, List<String> next) {
  if (identical(previous, next)) return null;
  final overlap = previous is PublishedLogLines && next is PublishedLogLines
      ? next.overlapWith(previous)
      : _matchingTail(previous, next);
  if (overlap == previous.length && overlap == next.length) return null;
  final reset = overlap == 0 && previous.isNotEmpty && next.isNotEmpty;
  return {'reset': reset, 'drop': reset ? 0 : previous.length - overlap, 'lines': next.sublist(overlap)};
}

// Non-runtime lists have no sequence. Match suffix to prefix in linear time
// even if a process prints hundreds of identical lines in succession.
int _matchingTail(List<String> previous, List<String> next) {
  if (previous.isEmpty || next.isEmpty) return 0;
  final prefix = List<int>.filled(next.length, 0);
  int advance(int count, String line) {
    while (count > 0 && (count == next.length || next[count] != line)) {
      count = prefix[count - 1];
    }
    return next[count] == line ? count + 1 : count;
  }

  for (var i = 1; i < next.length; i++) {
    prefix[i] = advance(prefix[i - 1], next[i]);
  }
  return previous.fold<int>(0, advance);
}

List<String> _capture(List<String> lines) => lines is PublishedLogLines ? lines : List<String>.of(lines);

/// Localized labels and colors for the Android log view.
@visibleForTesting
Map<String, Object?> nativeLogStyleFor({required BuildContext context, required bool terminal, String? emptyText}) {
  final l10n = context.l10n;
  final colors = terminal ? TerminalCard.colorsOf(context) : DshColors.of(context);
  final accent = terminal ? TerminalPalette.of(context).accent : Theme.of(context).colorScheme.primary;
  final background = terminal ? TerminalPalette.of(context).background : colors.codeWellBg;
  final textSizePx = MediaQuery.textScalerOf(context).scale(12) * MediaQuery.devicePixelRatioOf(context);
  return {
    'emptyText': emptyText ?? l10n.phoneLogEmpty,
    'terminal': terminal,
    'textColor': colors.codeWellFg.toARGB32(),
    'accentColor': accent.toARGB32(),
    'dangerColor': colors.danger.toARGB32(),
    'emptyColor': colors.textTertiary.toARGB32(),
    'background': background.toARGB32(),
    'borderColor': colors.codeWellBorder.toARGB32(),
    'borderWidth': terminal ? 0.0 : 0.5,
    'cornerRadius': AppShape.md,
    if (!terminal) ...nativeCodeWellFields(context),
    'textSizePx': textSizePx,
  };
}

/// Live log well: monospace 12/1.5 in the code-well material, pinned to the newest
/// line. Built as a reversed list, so it stays at the bottom without jump logic
/// while the user hasn't scrolled up.
///
/// [terminal] draws it as a bare dark terminal (dark palette in both themes,
/// no well of its own) for [TerminalCard].
class LogView extends ConsumerWidget {
  const LogView({super.key, required this.lines, this.emptyText, this.terminal = false, this.filter});

  final List<String> lines;
  final String? emptyText;
  final bool terminal;

  /// Optional case-insensitive substring filter over the displayed (ANSI-free)
  /// lines on all platforms.
  final String? filter;

  /// Platform view type registered by `NativeLogPlugin`.
  static const nativeViewType = 'dsh/native/log';

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (!kIsWeb && ref.watch(operatingSystemProvider) == 'android') {
      return _NativeLogView(
        lines: lines,
        terminal: terminal,
        style: nativeLogStyleFor(context: context, terminal: terminal, emptyText: emptyText),
        filter: filter,
      );
    }
    return _SelectableLogView(lines: lines, terminal: terminal, emptyText: emptyText, filter: filter);
  }
}

class _SelectableLogView extends StatefulWidget {
  const _SelectableLogView({required this.lines, required this.terminal, this.emptyText, this.filter});
  final List<String> lines;
  final bool terminal;
  final String? emptyText;
  final String? filter;

  @override
  State<_SelectableLogView> createState() => _SelectableLogViewState();
}

class _SelectableLogViewState extends State<_SelectableLogView> {
  late List<String> _lines = List.of(widget.lines);
  bool _hasSelection = false;
  final _viewportKey = GlobalKey();
  final _selectionKey = GlobalKey<SelectionAreaState>();
  Offset? _menuPosition;
  int _selectionRequest = 0;

  Future<void> _selectAllAfterLayout(SelectableRegionState region, VoidCallback selectAll) async {
    final request = ++_selectionRequest;
    // SDK selectAll clears and immediately reselects offstage keep-alive rows.
    // Let the list's next layout release those rows before forwarding the action.
    region.clearSelection();
    await WidgetsBinding.instance.endOfFrame;
    // Nested SelectionContainers finish registering in post-frame microtasks.
    // Forward in the next event turn, after that queue has drained.
    await Future<void>(() {});
    if (!mounted || !region.mounted || request != _selectionRequest || _hasSelection) return;
    if (!Focus.of(region.context).hasFocus) return;
    selectAll();
  }

  Widget _buildContextMenu(BuildContext menuContext, SelectableRegionState region) {
    // A selected, kept-alive list row can lose its end geometry offstage.
    // Flutter 3.47's default contextMenuAnchors still unwraps endGlyphHeight.
    // Keep the SDK actions, but anchor to our viewport, never selection geometry.
    final media = MediaQuery.of(menuContext);
    final screen = Rect.fromLTRB(
      media.padding.left,
      media.padding.top,
      media.size.width - media.padding.right,
      media.size.height -
          (media.viewInsets.bottom > media.padding.bottom ? media.viewInsets.bottom : media.padding.bottom),
    );
    var bounds = screen;
    Offset? pointer;
    final viewport = _viewportKey.currentContext?.findRenderObject();
    if (viewport is RenderBox && viewport.attached && viewport.hasSize) {
      final rect = MatrixUtils.transformRect(viewport.getTransformTo(null), Offset.zero & viewport.size);
      if (rect.isFinite && rect.overlaps(screen)) bounds = rect.intersect(screen);
      if (_menuPosition case final position?) pointer = viewport.localToGlobal(position);
    }
    final anchor = pointer != null && pointer.isFinite ? pointer : bounds.center;
    Offset withinBounds(Offset point) =>
        Offset(point.dx.clamp(bounds.left, bounds.right), point.dy.clamp(bounds.top, bounds.bottom));
    return AdaptiveTextSelectionToolbar.buttonItems(
      buttonItems: region.contextMenuButtonItems.map((item) {
        final onPressed = item.onPressed;
        return item.type == ContextMenuButtonType.selectAll && onPressed != null
            ? item.copyWith(onPressed: () => _selectAllAfterLayout(region, onPressed))
            : item;
      }).toList(),
      anchors: TextSelectionToolbarAnchors(
        primaryAnchor: withinBounds(anchor - const Offset(0, 12)),
        secondaryAnchor: withinBounds(anchor + const Offset(0, 12)),
      ),
    );
  }

  @override
  void didUpdateWidget(_SelectableLogView oldWidget) {
    super.didUpdateWidget(oldWidget);
    // Reversed indices change meaning on every append (and on log-ring trimming).
    // Keep selectable paragraphs intact until the user clears/copies the selection;
    // collection and the card's copy-all/share actions still use the latest logs.
    if (!_hasSelection) _lines = List.of(widget.lines);
  }

  void _selectionChanged(SelectedContent? content) {
    final hasSelection = content != null && content.plainText.isNotEmpty;
    if (hasSelection) _selectionRequest++;
    if (_hasSelection == hasSelection) return;
    _hasSelection = hasSelection;
    if (!hasSelection) setState(() => _lines = List.of(widget.lines));
  }

  @override
  Widget build(BuildContext context) {
    final query = widget.filter?.trim().toLowerCase() ?? '';
    final lines = query.isEmpty
        ? _lines
        : [
            for (final line in _lines)
              if (stripAnsi(line).toLowerCase().contains(query)) line,
          ];
    final terminal = widget.terminal;
    final l10n = context.l10n;
    final colors = terminal ? TerminalCard.colorsOf(context) : DshColors.of(context);
    final accent = terminal ? TerminalPalette.of(context).accent : Theme.of(context).colorScheme.primary;
    final base = AppType.monoSmall(color: colors.codeWellFg);
    final body = lines.isEmpty
        ? Center(
            child: Text(widget.emptyText ?? l10n.phoneLogEmpty, style: base.copyWith(color: colors.textTertiary)),
          )
        : Actions(
            actions: {
              SelectAllTextIntent: CallbackAction<SelectAllTextIntent>(
                onInvoke: (_) {
                  final region = _selectionKey.currentState?.selectableRegion;
                  if (region != null) {
                    _selectAllAfterLayout(region, () => region.selectAll(SelectionChangedCause.keyboard));
                  }
                  return null;
                },
              ),
            },
            child: Focus(
              canRequestFocus: false,
              onFocusChange: (hasFocus) {
                if (!hasFocus) _selectionRequest++;
              },
              onKeyEvent: (_, event) {
                _menuPosition = null; // Keyboard selection has no current pointer.
                if (event is! KeyUpEvent) _selectionRequest++;
                return KeyEventResult.ignored;
              },
              child: Listener(
                key: _viewportKey,
                // Viewport-local, not row-local: scrolling/virtualization cannot
                // invalidate this point. The SDK owns overlay tracking/disposal.
                onPointerDown: (event) {
                  _selectionRequest++;
                  _menuPosition = event.localPosition;
                },
                onPointerMove: (event) => _menuPosition = event.localPosition,
                onPointerCancel: (_) => _menuPosition = null,
                child: SelectionArea(
                  key: _selectionKey,
                  selectionControls: glassSelectionControls,
                  contextMenuBuilder: _buildContextMenu,
                  onSelectionChanged: _selectionChanged,
                  child: ListView.builder(
                    reverse: true,
                    padding: terminal
                        ? const EdgeInsets.fromLTRB(16, 4, 16, 14)
                        : const EdgeInsets.fromLTRB(14, 12, 14, 12),
                    itemCount: lines.length,
                    itemBuilder: (context, index) {
                      final line = stripAnsi(lines[lines.length - 1 - index]);
                      final Color color;
                      if (line.startsWith('[dsh-app]')) {
                        color = accent;
                      } else if (_looksLikeError(line)) {
                        color = colors.danger;
                      } else {
                        color = colors.codeWellFg;
                      }
                      return Text(line, style: base.copyWith(color: color));
                    },
                  ),
                ),
              ),
            ),
          );
    if (terminal) return body;
    return DecoratedBox(
      decoration: ShapeDecoration(
        color: colors.codeWellBg,
        shape: AppShape.outlined(colors.codeWellBorder, width: 0.5),
      ),
      child: ClipRSuperellipse(borderRadius: AppShape.radiusMd, child: body),
    );
  }

  static bool _looksLikeError(String line) {
    final lower = line.toLowerCase();
    return lower.contains('error') || lower.contains('fatal') || lower.contains('exception');
  }
}

/// Android platform-view host for [LogView]. Creation params carry one full
/// snapshot; later updates carry only a delta plus changed style/filter.
/// Failures stay on this native host with an explicit retry.
class _NativeLogView extends StatefulWidget {
  const _NativeLogView({required this.lines, required this.style, required this.terminal, this.filter});

  final List<String> lines;
  final Map<String, Object?> style;
  final bool terminal;
  final String? filter;

  @override
  State<_NativeLogView> createState() => _NativeLogViewState();
}

class _NativeLogViewState extends State<_NativeLogView> {
  static const _name = LogView.nativeViewType;
  static const _timeout = Duration(seconds: 4);
  int _attempt = 0;
  MethodChannel? _channel;
  late List<String> _sentLines;
  late Map<String, Object?> _sentStyle;
  String? _sentFilter;
  late Map<String, Object?> _creationParams;
  Timer? _creationTimeout;
  bool _canScroll = false;
  bool _failed = false;

  @override
  void initState() {
    super.initState();
    _prepareSnapshot();
    _armCreationTimeout(_attempt);
  }

  void _prepareSnapshot() {
    _sentLines = _capture(widget.lines);
    _sentStyle = Map<String, Object?>.of(widget.style);
    _sentFilter = widget.filter;
    _creationParams = {'lines': _sentLines, 'style': _sentStyle, if (widget.filter != null) 'filter': widget.filter};
  }

  void _armCreationTimeout(int attempt) {
    _creationTimeout?.cancel();
    _creationTimeout = Timer(_timeout, () {
      if (mounted && !_failed && attempt == _attempt && _channel == null) _fail();
    });
  }

  void _fail() {
    if (!mounted || _failed) return;
    _creationTimeout?.cancel();
    _channel?.setMethodCallHandler(null);
    _channel = null;
    _canScroll = false;
    setState(() => _failed = true);
  }

  void _retry() {
    if (!mounted || !_failed) return;
    _prepareSnapshot();
    setState(() {
      _failed = false;
      _attempt++;
    });
    _armCreationTimeout(_attempt);
  }

  bool _current(int attempt, MethodChannel channel) =>
      mounted && !_failed && attempt == _attempt && identical(channel, _channel);

  Future<void> _created(int attempt, int id) async {
    if (!mounted || _failed || attempt != _attempt) return;
    _creationTimeout?.cancel();
    _channel?.setMethodCallHandler(null);
    final channel = _channel = MethodChannel('$_name/$id');
    // Layout notifications can arrive before the initial query returns.
    // Once one arrives, the query can no longer describe the latest layout.
    var notified = false;
    channel.setMethodCallHandler((call) async {
      if (call.method == 'scrollable' && _current(attempt, channel)) {
        notified = true;
        _scrollable(call.arguments == true);
      }
      return null;
    });
    final probe = channel.invokeMethod<bool>('canScroll').timeout(_timeout);
    _push();
    try {
      final canScroll = await probe;
      if (!notified && _current(attempt, channel)) _scrollable(canScroll == true);
    } on Object {
      if (!notified && _current(attempt, channel)) _fail();
    }
  }

  void _scrollable(bool value) {
    if (value != _canScroll) setState(() => _canScroll = value);
  }

  void _push() {
    final channel = _channel;
    if (_failed || channel == null) return;
    final update = nativeLogDelta(_sentLines, widget.lines);
    final styleChanged = !mapEquals(_sentStyle, widget.style);
    final filterChanged = _sentFilter != widget.filter;
    if (update == null && !styleChanged && !filterChanged) return;
    final payload = <String, Object?>{
      ...?update,
      if (styleChanged) 'style': widget.style,
      if (filterChanged) 'filter': widget.filter,
    };
    _sentLines = _capture(widget.lines);
    _sentStyle = Map<String, Object?>.of(widget.style);
    _sentFilter = widget.filter;
    unawaited(_invoke(_attempt, channel, payload));
  }

  Future<void> _invoke(int attempt, MethodChannel channel, Map<String, Object?> payload) async {
    try {
      await channel.invokeMethod<void>('update', payload).timeout(_timeout);
    } on Object {
      if (_current(attempt, channel)) _fail();
    }
  }

  @override
  void didUpdateWidget(_NativeLogView oldWidget) {
    super.didUpdateWidget(oldWidget);
    _push();
  }

  @override
  void dispose() {
    _creationTimeout?.cancel();
    _channel?.setMethodCallHandler(null);
    _channel = null;
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (_failed) {
      final l10n = context.l10n;
      final theme = Theme.of(context);
      final colors = widget.terminal ? TerminalCard.colorsOf(context) : DshColors.of(context);
      final errorBody = Center(
        key: const ValueKey('native-log-error'),
        child: SingleChildScrollView(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(AppIcons.offline, size: 24, color: colors.textTertiary),
              const SizedBox(height: 8),
              Text(
                l10n.commonFailedTryAgain,
                textAlign: TextAlign.center,
                style: theme.textTheme.bodyMedium?.copyWith(color: colors.textTertiary),
              ),
              const SizedBox(height: 12),
              FilledButton.tonal(
                key: const ValueKey('native-log-retry'),
                onPressed: _retry,
                child: Text(l10n.commonRetry),
              ),
            ],
          ),
        ),
      );
      if (widget.terminal) return errorBody;
      return DecoratedBox(
        decoration: ShapeDecoration(
          color: colors.codeWellBg,
          shape: AppShape.outlined(colors.codeWellBorder, width: 0.5),
        ),
        child: ClipRSuperellipse(borderRadius: AppShape.radiusMd, child: errorBody),
      );
    }
    final attempt = _attempt;
    return AndroidView(
      key: ValueKey(attempt),
      viewType: _name,
      creationParams: _creationParams,
      creationParamsCodec: const StandardMessageCodec(),
      onPlatformViewCreated: (id) => _created(attempt, id),
      gestureRecognizers: _canScroll ? const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)} : const {},
    );
  }
}

/// A dark terminal card (dark in light mode too): a title row with a quiet
/// count and copy / share, then the live [LogView].
///
/// ```
/// ╭──────────────────────────────────────╮
/// │ 日志  14 行                  ⧉   ⇪ │
/// │ [gateway] listening on 127.0.0.1…   │
/// ╰──────────────────────────────────────╯
/// ```
class TerminalCard extends ConsumerStatefulWidget {
  const TerminalCard({
    super.key,
    required this.title,
    required this.lines,
    this.height,
    this.emptyText,
    this.command,
    this.countLabel,
    this.shareSubject,
    this.searchable = false,
  });

  final String title;
  final List<String> lines;

  /// A command shown under the title row (`\$ npm run dev`).
  final String? command;

  /// Replaces 「N 行」 next to the title.
  final String? countLabel;
  final String? shareSubject;
  final bool searchable;

  /// Fixed height; null fills the parent.
  final double? height;
  final String? emptyText;

  /// The dark semantic colours of the current palette: the card is dark in
  /// both themes, its neutrals follow the palette.
  static DshColors colorsOf(BuildContext context) =>
      DshColors.forAccent(Brightness.dark, DshSurfaces.of(context).accent);

  @override
  ConsumerState<TerminalCard> createState() => _TerminalCardState();
}

class _TerminalCardState extends ConsumerState<TerminalCard> {
  String? _filter;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = TerminalCard.colorsOf(context);
    final lines = widget.lines;
    final height = widget.height;
    final query = widget.searchable ? _filter : null;
    final emptyText = (query?.trim().isNotEmpty ?? false) ? l10n.companionLogNoMatch : widget.emptyText;
    final background = TerminalPalette.of(context).background;
    final theme = Theme.of(context);
    final muted = colors.textTertiary;
    Widget action(IconData icon, String tooltip, VoidCallback? onPressed) => IconButton(
      tooltip: tooltip,
      visualDensity: VisualDensity.compact,
      style: IconButton.styleFrom(
        foregroundColor: colors.codeWellFg,
        disabledForegroundColor: colors.textDisabled,
        highlightColor: Colors.white.withValues(alpha: 0.08),
      ),
      icon: Icon(icon, size: 18),
      onPressed: onPressed,
    );
    final card = DecoratedBox(
      decoration: ShapeDecoration(
        color: background,
        shape: RoundedSuperellipseBorder(
          borderRadius: AppShape.radiusLg,
          side: BorderSide(color: Colors.white.withValues(alpha: 0.06), width: 0.5),
        ),
      ),
      child: ClipRSuperellipse(
        borderRadius: AppShape.radiusLg,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 6, 5, 0),
              child: Row(
                children: [
                  if (query != null) ...[
                    Expanded(
                      child: TextField(
                        key: const ValueKey('engine-log-filter'),
                        autofocus: true,
                        autocorrect: false,
                        enableSuggestions: false,
                        style: theme.textTheme.bodyMedium?.copyWith(color: colors.codeWellFg),
                        decoration: InputDecoration(
                          hintText: MaterialLocalizations.of(context).searchFieldLabel,
                          hintStyle: TextStyle(color: muted),
                          border: InputBorder.none,
                          isDense: true,
                        ),
                        onChanged: (value) => setState(() => _filter = value),
                      ),
                    ),
                    action(AppIcons.close, l10n.commonClose, () => setState(() => _filter = null)),
                  ] else ...[
                    Expanded(
                      child: Text(
                        widget.title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: theme.textTheme.titleSmall?.copyWith(color: colors.codeWellFg),
                      ),
                    ),
                    const SizedBox(width: 4),
                    Text(
                      widget.countLabel ?? l10n.phoneLogLineCount(lines.length),
                      style: AppType.tabular(theme.textTheme.labelSmall!.copyWith(color: muted)),
                    ),
                    if (widget.searchable)
                      action(
                        AppIcons.search,
                        MaterialLocalizations.of(context).searchFieldLabel,
                        () => setState(() => _filter = ''),
                      ),
                    action(
                      AppIcons.copy,
                      l10n.phoneLogCopyAll,
                      lines.isEmpty ? null : () => LogActions.copy(context, lines),
                    ),
                    action(
                      AppIcons.share,
                      l10n.commonShare,
                      lines.isEmpty
                          ? null
                          : () => LogActions.share(lines, subject: widget.shareSubject ?? l10n.phoneLogShareTitle),
                    ),
                  ],
                ],
              ),
            ),
            if (widget.command case final command?)
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
                child: SelectableText('\$ $command', maxLines: 3, style: AppType.monoSmall(color: colors.codeWellFg)),
              ),
            Expanded(
              // Lines scrolled up melt into the title row instead of being cut.
              child: (!kIsWeb && ref.watch(operatingSystemProvider) == 'android')
                  ? LogView(lines: lines, emptyText: emptyText, terminal: true, filter: query)
                  : ShaderMask(
                      blendMode: BlendMode.dstIn,
                      shaderCallback: (rect) => const LinearGradient(
                        begin: Alignment.topCenter,
                        end: Alignment.bottomCenter,
                        colors: [Color(0x00000000), Color(0xFF000000)],
                        stops: [0, 0.12],
                      ).createShader(rect),
                      child: LogView(lines: lines, emptyText: emptyText, terminal: true, filter: query),
                    ),
            ),
          ],
        ),
      ),
    );
    return height == null ? card : SizedBox(height: height, child: card);
  }
}

/// Copy / share helpers shared by the engine screen and the setup screen.
abstract final class LogActions {
  static String joined(List<String> lines) => lines.map(stripAnsi).join('\n');

  static Future<void> copy(BuildContext context, List<String> lines) async {
    await Clipboard.setData(ClipboardData(text: joined(lines)));
    if (!context.mounted) return;
    showBriefNotice(context, context.l10n.phoneLogCopiedLines(lines.length));
  }

  static Future<void> share(List<String> lines, {String? subject}) async {
    if (lines.isEmpty) return;
    await SharePlus.instance.share(ShareParams(text: joined(lines), subject: subject ?? appL10n.phoneLogShareTitle));
  }
}
