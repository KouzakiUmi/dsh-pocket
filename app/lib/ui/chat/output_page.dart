// The full text behind a clipped tool output (or a clipped section of the
// step page): every line of it, built a screenful at a time, ANSI colours
// kept, selectable, with copy-all and a jump to the end.

import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:intl/intl.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart' show operatingSystemProvider;
import '../common/brief_notice.dart';
import '../common/side_insets.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import '../theme/theme.dart';
import 'render/ansi_text.dart';

/// 千分位的整数(「12,480 行」)。
String formatCount(BuildContext context, int value) =>
    NumberFormat.decimalPattern(context.l10n.localeName).format(value);

/// 一行超过这么多字就切成几段各自排版(压成一行的 JSON 可能有几 MB;
/// 自动换行下切口看不出来)。
const _maxRowChars = 4000;

/// 行数不超过这么多时滚动条可以拖。
const _dragRows = 1500;

/// 一段长文本的全文页。
class OutputPage extends StatefulWidget {
  const OutputPage({super.key, required this.title, required this.text, this.ansi = false, this.color});

  final String title;
  final String text;

  /// 按 ANSI 着色解析;关掉时原样显示。
  final bool ansi;

  /// 文字颜色;默认代码井前景色(报错传危险色)。
  final Color? color;

  static const _nativeChannel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_output');
  static int _nextNativeOwner = 0;
  static int? _nativeHandlerOwner;

  static Route<void> route(
    BuildContext context, {
    required String title,
    required String text,
    bool ansi = false,
    Color? color,
  }) {
    if (!kIsWeb && ProviderScope.containerOf(context, listen: false).read(operatingSystemProvider) == 'android') {
      return PageRouteBuilder<void>(
        opaque: false,
        barrierColor: Colors.transparent,
        transitionDuration: Duration.zero,
        reverseTransitionDuration: Duration.zero,
        pageBuilder: (_, _, _) => _NativeOutputGate(title: title, text: text, ansi: ansi, color: color),
      );
    }
    return MaterialPageRoute<void>(
      builder: (_) => OutputPage(title: title, text: text, ansi: ansi, color: color),
    );
  }

  static void _listenForNative(int owner, L10n l10n) {
    _nativeHandlerOwner = owner;
    _nativeChannel.setMethodCallHandler((call) async {
      if (call.method == 'dismissed') {
        if (call.arguments == owner) _clearNativeHandler(owner);
        return null;
      }
      if (call.method != 'formatSummary' || _nativeHandlerOwner != owner) throw MissingPluginException();
      if (call.arguments case [final int source, final int lines, final int chars] when source == owner) {
        final numbers = NumberFormat.decimalPattern(l10n.localeName);
        return l10n.chatOutputSummary(lines, numbers.format(lines), numbers.format(chars));
      }
      return null;
    });
  }

  static void _clearNativeHandler(int owner) {
    if (_nativeHandlerOwner != owner) return;
    _nativeHandlerOwner = null;
    _nativeChannel.setMethodCallHandler(null);
  }

  static Future<void> _closeNative(int owner) async {
    try {
      await _nativeChannel.invokeMethod<void>('close', owner);
    } on Object {
      // Closing must still finish when the activity or plugin has gone away.
    }
  }

  @override
  State<OutputPage> createState() => _OutputPageState();
}

/// 每段在原文里的 [起, 止)(不含行尾换行)。长行按 [_maxRowChars] 再切,
/// 不拆代理对,也不拆转义序列。
List<int> _rowBounds(String text, {required bool ansi}) {
  final bounds = <int>[];
  var start = 0;
  while (true) {
    final nl = text.indexOf('\n', start);
    final end = nl < 0 ? text.length : nl;
    var from = start;
    while (end - from > _maxRowChars) {
      var cut = from + _maxRowChars;
      if (ansi) {
        if (ansiEscapeAround(text, cut) case (final escape, _) when escape > from) cut = escape;
      }
      if ((text.codeUnitAt(cut - 1) & 0xFC00) == 0xD800) cut--;
      bounds
        ..add(from)
        ..add(cut);
      from = cut;
    }
    bounds
      ..add(from)
      ..add(end);
    if (nl < 0) return bounds;
    start = nl + 1;
  }
}

class _OutputPageState extends State<OutputPage> {
  final _controller = ScrollController(keepScrollOffset: false);

  late final bool _coloured = widget.ansi && hasAnsi(widget.text);

  /// 排版用的文本:着色时先去掉 OSC(标题、超链接),只留颜色序列。
  late final String _source = _coloured ? stripOsc(widget.text) : widget.text;

  /// 每段的边界;段的文字用到时才切出来、才解析颜色。
  late final List<int> _bounds = _rowBounds(_source, ansi: _coloured);

  /// 着色时,每段开头还生效的颜色序列(只记非空的):一段红字跨了三行,
  /// 后两行各自解析时要先补上那个红。只扫一遍转义序列,不建 TextSpan。
  late final Map<int, String> _carried = _carry();
  int _escapeChars = 0;

  late final int _lines = '\n'.allMatches(widget.text).length + 1;

  Map<int, String> _carry() {
    if (!_coloured) return const {};
    final carried = <int, String>{};
    final carry = SgrCarry(_source);
    for (var row = 0; row * 2 < _bounds.length; row++) {
      final prefix = carry.prefix;
      if (prefix.isNotEmpty) carried[row] = prefix;
      carry.advanceTo(_bounds[row * 2 + 1]);
    }
    _escapeChars = carry.escapeChars;
    return carried;
  }

  /// 从末尾往回排(列表反向)。列表按需建行、行高不定,要滚到很远的地方只能
  /// 把途中每一行都排一遍,几万行就卡死了;所以「跳到末尾」不滚,而是换成
  /// 从最后一行排起的列表,和行数无关。
  bool _fromEnd = false;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _toggleEnd() {
    // 一屏就放得下:没有可跳的,反向排还会让内容沉到底。
    if (!_fromEnd && _controller.hasClients && _controller.position.maxScrollExtent <= 0) return;
    Feel.tick();
    setState(() => _fromEnd = !_fromEnd);
  }

  Future<void> _copyAll() async {
    final l10n = context.l10n;
    final messenger = ScaffoldMessenger.maybeOf(context);
    Feel.tap();
    await Clipboard.setData(ClipboardData(text: widget.ansi ? stripAnsi(widget.text) : widget.text));
    messenger?.showBriefNotice(l10n.chatOutputCopied);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final padding = MediaQuery.paddingOf(context);
    final style = AppType.mono(size: 12.5, color: widget.color ?? dsh.codeWellFg, height: 1.55);

    final source = _source;
    final carried = _carried;
    final palette = dsh.ansi;
    final rows = _bounds.length ~/ 2;
    // 字数不算颜色控制符。
    final chars = source.length - _escapeChars;
    InlineSpan rowAt(int i) {
      final text = source.substring(_bounds[i * 2], _bounds[i * 2 + 1]);
      if (!_coloured) return TextSpan(text: text);
      final prefix = carried[i];
      return parseAnsi(prefix == null ? text : prefix + text, style, palette);
    }

    return AnnotatedRegion<SystemUiOverlayStyle>(
      value: dshSystemOverlay(theme.brightness),
      child: AppBackdrop(
        child: Scaffold(
          backgroundColor: Colors.transparent,
          body: SideSafeArea(
            child: Column(
              children: [
                SizedBox(height: padding.top),
                SizedBox(
                  height: 56,
                  child: BackdropGroup(
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      child: Row(
                        children: [
                          GlassIconButton(
                            icon: AppIcons.back,
                            tooltip: l10n.commonBack,
                            onPressed: () => Navigator.of(context).maybePop(),
                          ),
                          const SizedBox(width: 12),
                          Expanded(
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  widget.title,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: theme.textTheme.titleMedium?.copyWith(height: 1.25),
                                ),
                                Text(
                                  l10n.chatOutputSummary(
                                    _lines,
                                    formatCount(context, _lines),
                                    formatCount(context, chars),
                                  ),
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: theme.textTheme.labelSmall?.copyWith(fontSize: 12, color: dsh.textTertiary),
                                ),
                              ],
                            ),
                          ),
                          GlassIconButton(
                            icon: _fromEnd ? AppIcons.scrollToTop : AppIcons.scrollToBottom,
                            tooltip: _fromEnd ? l10n.chatOutputToStart : l10n.chatOutputToEnd,
                            onPressed: _toggleEnd,
                          ),
                          const SizedBox(width: 8),
                          GlassIconButton(icon: AppIcons.copy, tooltip: l10n.chatOutputCopyAll, onPressed: _copyAll),
                        ],
                      ),
                    ),
                  ),
                ),
                const SizedBox(height: 4),
                Expanded(
                  child: Padding(
                    padding: EdgeInsets.fromLTRB(16, 0, 16, math.max(padding.bottom, 16)),
                    child: DecoratedBox(
                      decoration: ShapeDecoration(
                        color: dsh.codeWellBg,
                        shape: RoundedSuperellipseBorder(
                          borderRadius: AppShape.radiusMd,
                          side: BorderSide(color: dsh.codeWellBorder, width: 0.5),
                        ),
                      ),
                      child: Squircle.clip(
                        radius: AppShape.md,
                        child: SelectionArea(
                          selectionControls: glassSelectionControls,
                          child: Scrollbar(
                            controller: _controller,
                            // 拖滑块等于滚到很远的地方,行多了同样会卡。
                            interactive: rows <= _dragRows,
                            child: ListView.builder(
                              // 换方向就是换一个列表,从它自己的起点开始。
                              key: ValueKey(_fromEnd),
                              controller: _controller,
                              reverse: _fromEnd,
                              padding: const EdgeInsets.fromLTRB(14, 12, 14, 16),
                              itemCount: rows,
                              itemBuilder: (context, i) => Text.rich(rowAt(_fromEnd ? rows - 1 - i : i), style: style),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Opens Android's native fullscreen output dialog. Failures stay in this
/// small gate with retry and close actions; the Flutter document page is only
/// used on non-Android platforms.
class _NativeOutputGate extends StatefulWidget {
  const _NativeOutputGate({required this.title, required this.text, required this.ansi, this.color});

  final String title;
  final String text;
  final bool ansi;
  final Color? color;

  @override
  State<_NativeOutputGate> createState() => _NativeOutputGateState();
}

class _NativeOutputGateState extends State<_NativeOutputGate> {
  int? _owner;
  bool _opening = false;
  bool _failed = false;
  bool _handedOff = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || _handedOff) return;
      unawaited(_openNative());
    });
  }

  Future<void> _openNative() async {
    if (_handedOff || _opening) return;
    // A timed-out attempt may still have a queued dismissal or summary.
    final owner = _owner = ++OutputPage._nextNativeOwner;
    setState(() => _opening = true);
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dark = theme.brightness == Brightness.dark;
    final dsh = theme.extension<DshColors>() ?? (dark ? DshColors.dark : DshColors.light);
    final surfaces = theme.extension<DshSurfaces>();

    // The gate closes as soon as Android shows its dialog. Retain only the
    // locale, never the route, its context or the potentially huge document.
    OutputPage._listenForNative(owner, l10n);

    final args = <String, Object?>{
      'owner': owner,
      'title': widget.title,
      'text': widget.text,
      'ansi': widget.ansi,
      'backTooltip': l10n.commonBack,
      'toEndTooltip': l10n.chatOutputToEnd,
      'toStartTooltip': l10n.chatOutputToStart,
      'copyAllTooltip': l10n.chatOutputCopyAll,
      'copiedNotice': l10n.chatOutputCopied,
      'dark': dark,
      'bgTop': (surfaces?.backdropTop ?? (dark ? DshPalette.nightTop : DshPalette.mistTop)).toARGB32(),
      'bgBottom': (surfaces?.backdropBottom ?? (dark ? DshPalette.nightBottom : DshPalette.mistBottom)).toARGB32(),
      'titleColor': theme.colorScheme.onSurface.toARGB32(),
      'summaryColor': dsh.textTertiary.toARGB32(),
      'buttonBg': (surfaces?.chrome.fill ?? (dark ? const Color(0x1AFFFFFF) : const Color(0xB8FFFFFF))).toARGB32(),
      'buttonBorder': (surfaces?.chrome.hairline ?? (dark ? const Color(0x24FFFFFF) : const Color(0x14000000)))
          .toARGB32(),
      'buttonFg': theme.colorScheme.onSurface.toARGB32(),
      ...nativeCodeWellFields(context),
      if (DshThemeStyle.of(context).pack != null) ...{
        'noticeBg': theme.colorScheme.inverseSurface.toARGB32(),
        'noticeFg': theme.colorScheme.onInverseSurface.toARGB32(),
      },
      'wellBg': dsh.codeWellBg.toARGB32(),
      'wellBorder': dsh.codeWellBorder.toARGB32(),
      'textColor': (widget.color ?? dsh.codeWellFg).toARGB32(),
      'ansiPalette': [for (final c in dsh.ansi) c.toARGB32()],
    };

    var opened = false;
    try {
      opened =
          await OutputPage._nativeChannel.invokeMethod<bool>('open', args).timeout(const Duration(seconds: 4)) ?? false;
    } on TimeoutException {
      // The native channel processes open and close in order. Only close
      // this attempt, even if another output has already taken its place.
      unawaited(OutputPage._closeNative(owner));
    } on Object {
      opened = false;
    }

    if (!mounted) {
      if (opened) await OutputPage._closeNative(owner);
      return;
    }
    final route = ModalRoute.of(context);
    final navigator = Navigator.of(context);
    if (route == null || !route.isActive) {
      if (opened) await OutputPage._closeNative(owner);
      return;
    }

    if (opened) {
      _handedOff = true;
      navigator.removeRoute(route);
      return;
    }
    OutputPage._clearNativeHandler(owner);
    setState(() {
      _opening = false;
      _failed = true;
    });
  }

  @override
  void dispose() {
    final owner = _owner;
    if (!_handedOff && owner != null) {
      OutputPage._clearNativeHandler(owner);
      unawaited(OutputPage._closeNative(owner));
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (!_failed) return const SizedBox.shrink();
    final l10n = context.l10n;
    return ColoredBox(
      color: Colors.black54,
      child: Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: AlertDialog(
            scrollable: true,
            title: Text(widget.title, maxLines: 1, overflow: TextOverflow.ellipsis),
            content: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(l10n.commonFailedTryAgain),
                if (_opening) const Padding(padding: EdgeInsets.only(top: 16), child: LinearProgressIndicator()),
              ],
            ),
            actions: [
              TextButton(onPressed: () => Navigator.of(context).maybePop(), child: Text(l10n.commonClose)),
              FilledButton(onPressed: _opening ? null : _openNative, child: Text(l10n.commonRetry)),
            ],
          ),
        ),
      ),
    );
  }
}
