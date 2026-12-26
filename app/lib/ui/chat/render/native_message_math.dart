import 'dart:collection';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:val_latex_flutter/val_latex_flutter.dart' as latex;

import '../../common/native_panel_host.dart';
import '../native_cache_memory.dart';
import '../horizontal_drag_region.dart';
import '../../../platform/native_panel.dart' show defaultMaxNativePanelPayloadBytes, nativePayloadFits;
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';
import 'markdown_math.dart' show mathScale;

/// The same TeX parser, fonts and layout as the inline renderer. Send
/// outlines to Android, never a bitmap of a Flutter widget.
class NativeMessageMath extends StatefulWidget {
  const NativeMessageMath({
    super.key,
    required this.tex,
    required this.style,
    required this.onTap,
    required this.source,
    this.maxPayloadBytes = defaultMaxNativePanelPayloadBytes,
  });

  final String tex;
  final TextStyle style;
  final VoidCallback? onTap;
  final WidgetBuilder source;
  final int maxPayloadBytes;

  @override
  State<NativeMessageMath> createState() => _NativeMessageMathState();
}

class _NativeMessageMathState extends State<NativeMessageMath> {
  (String, double, int, double)? _key;
  _Drawing? _drawing;
  int _revision = 0;
  Map<String, Object>? _model;
  String? _font;

  @override
  Widget build(BuildContext context) {
    final em = MediaQuery.textScalerOf(context).scale((widget.style.fontSize ?? 16) * mathScale);
    final ink = (widget.style.color ?? Theme.of(context).colorScheme.onSurface).toARGB32();
    final ratio = MediaQuery.devicePixelRatioOf(context);
    final key = (widget.tex, em, ink, ratio);
    if (key != _key) {
      _key = key;
      _model = null;
      _drawing = _formula(widget.tex, em, ink, ratio);
    }
    final drawing = _drawing;
    if (drawing == null) return widget.source(context);
    final theme = DshThemeStyle.of(context);
    final role = theme.components.useReadingFontForReply ? theme.typography.readingFont : 'system';
    final fontFields = nativeUiFontFields(theme, role: role, family: widget.style.fontFamily);
    final fontKey = fontFields.toString();
    final tap = widget.onTap != null;
    if (_model == null || _model!['tap'] != tap || _font != fontKey) {
      _font = fontKey;
      _model = {
        'revision': ++_revision,
        'label': widget.tex,
        'width': drawing.width,
        'height': drawing.height,
        'ops': drawing.ops,
        'uiFont': fontFields,
        'tap': tap,
      };
    }
    final revision = _revision;
    if (!nativePayloadFits(_model, widget.maxPayloadBytes)) return widget.source(context);
    return LayoutBuilder(
      builder: (context, constraints) {
        final panel = NativePanelHost(
          key: ValueKey(drawing.height),
          viewType: 'dsh/native/message_math',
          model: _model!,
          initialHeight: drawing.height,
          horizontalDrag: true,
          textGestures: tap,
          maxPayloadBytes: widget.maxPayloadBytes,
          inlineRetry: true,
          retryKey: const ValueKey('message-math-retry'),
          onAction: (call) async {
            if (!mounted || call.method != 'tap' || revision != _revision) return;
            if (call.arguments case {'revision': final int current} when current == revision) widget.onTap?.call();
          },
        );
        return HorizontalDragRegion(enabled: drawing.width > constraints.maxWidth, child: panel);
      },
    );
  }
}

typedef _Drawing = ({double width, double height, List<Map<String, Object>> ops});

/// Formula shaping is expensive and independent of the mounted platform view.
/// Reuse settled drawings when a long conversation scrolls them back in, with
/// both entry and retained-byte bounds so formula-heavy chats cannot grow the
/// cache without limit.
const _maxNativeMathCacheEntries = 24;
const _maxNativeMathCacheBytes = 4 * 1024 * 1024;
final _nativeMathCache = LinkedHashMap<(String, double, int, double), ({_Drawing drawing, int weight})>();
int _nativeMathCacheWeight = 0;
bool _nativeMathWatchFonts = false;

@visibleForTesting
int debugNativeMathLayoutCount = 0;

@visibleForTesting
int get debugNativeMathCacheEntries => _nativeMathCache.length;

void clearNativeMessageMathCache() {
  _nativeMathCache.clear();
  _nativeMathCacheWeight = 0;
}

_Drawing? _formula(String tex, double em, int ink, double ratio) {
  watchNativeChatCacheMemory(clearNativeMessageMathCache);
  if (!_nativeMathWatchFonts) {
    _nativeMathWatchFonts = true;
    // A font that finishes loading changes glyph outlines and advances.
    PaintingBinding.instance.systemFonts.addListener(clearNativeMessageMathCache);
  }
  final key = (tex, em, ink, ratio);
  final cached = _nativeMathCache.remove(key);
  if (cached != null) {
    _nativeMathCache[key] = cached;
    return cached.drawing;
  }
  debugNativeMathLayoutCount++;
  final drawing = _layoutFormula(tex, em, ink, ratio);
  if (drawing == null) return null;
  final weight =
      tex.length * 2 +
      drawing.ops.fold<int>(64, (total, op) {
        final points = op['points'];
        final text = op['text'];
        return total +
            (points is Float32List
                ? points.lengthInBytes
                : text is String
                ? text.length * 2 + 96
                : 128);
      });
  if (weight <= _maxNativeMathCacheBytes) {
    while (_nativeMathCache.isNotEmpty &&
        (_nativeMathCache.length >= _maxNativeMathCacheEntries ||
            _nativeMathCacheWeight + weight > _maxNativeMathCacheBytes)) {
      _nativeMathCacheWeight -= _nativeMathCache.remove(_nativeMathCache.keys.first)!.weight;
    }
    _nativeMathCache[key] = (drawing: drawing, weight: weight);
    _nativeMathCacheWeight += weight;
  }
  return drawing;
}

_Drawing? _layoutFormula(String tex, double em, int ink, double ratio) {
  if (tex.trim().isEmpty || tex.length > 32768) return null;
  latex.registerValLatexLicenses();
  try {
    final parsed = latex.parseLatex(
      tex,
      options: const latex.ParseOptions(displayMode: true, strict: latex.Strict.ignore, streaming: false),
    );
    if (parsed.hasErrors) return null;
    final layout = latex.layoutFormula(
      parsed,
      options: const latex.LayoutOptions(displayMode: true),
      shaper: latex.ParagraphTextShaper(),
    );
    final ops = _FormulaOps(ratio);
    final pad = em * .25;
    var left = 0.0, right = 0.0;
    for (final n in layout.equationNumbers) {
      final space = n.box.width + 1;
      if (n.left) {
        left = math.max(left, space);
      } else {
        right = math.max(right, space);
      }
    }
    final width = (layout.width + left + right) * em + 2 * pad;
    final height = layout.box.totalHeight * em + 2 * pad;
    if (!height.isFinite ||
        !width.isFinite ||
        height <= 0 ||
        width <= 0 ||
        height * ratio > 4096 ||
        width * ratio > 1000000) {
      return null;
    }
    final baseline = pad + layout.height * em;
    ops.add(layout.items, latex.Affine(em, 0, 0, em, pad + left * em, baseline), ink);
    for (final n in layout.equationNumbers) {
      final x = n.left ? pad : width - pad - n.box.width * em;
      ops.add(n.box.items, latex.Affine(em, 0, 0, em, x, baseline + n.baseline * em), ink);
    }
    if (ops.items.isEmpty) return null;
    return (width: width, height: height, ops: ops.items);
  } on Object {
    // As for malformed TeX, preserve the source when a layout is too
    // large or depends on an external image or a custom colour font.
    return null;
  }
}

class _FormulaOps {
  _FormulaOps(this.ratio);
  final double ratio;
  final items = <Map<String, Object>>[];
  int coordinates = 0;

  void path(List<double> points, int color, {bool fill = true, double stroke = 0}) {
    if (points.isEmpty) return;
    coordinates += points.length;
    if (coordinates > 1000000 || points.any((v) => !v.isFinite)) throw const FormatException();
    items.add({'kind': 'path', 'color': color, 'fill': fill, 'stroke': stroke, 'points': Float32List.fromList(points)});
  }

  void outline(
    List<latex.PathCommand> commands,
    latex.Affine matrix,
    int color, {
    bool fill = true,
    double stroke = 0,
  }) {
    final points = <double>[];
    void point(double x, double y) {
      final (u, v) = matrix.apply(x, y);
      points
        ..add(u)
        ..add(v);
    }

    for (final c in commands) {
      switch (c) {
        case latex.MoveTo():
          points.add(0);
          point(c.x, c.y);
        case latex.LineTo():
          points.add(1);
          point(c.x, c.y);
        case latex.QuadTo():
          points.add(2);
          point(c.cx, c.cy);
          point(c.x, c.y);
        case latex.CubicTo():
          points.add(3);
          point(c.c1x, c.c1y);
          point(c.c2x, c.c2y);
          point(c.x, c.y);
        case latex.ClosePath():
          points.add(4);
      }
    }
    path(points, color, fill: fill, stroke: stroke);
  }

  void add(List<latex.DisplayItem> source, latex.Affine transform, int ink) {
    final em = transform.d;
    for (final item in source) {
      if (items.length >= 8192) throw const FormatException();
      final color = item.color?.argb ?? ink;
      switch (item) {
        case latex.GlyphItem():
          // Font outlines use a y-up coordinate system, the layout uses y-down.
          final size = item.size / item.font.unitsPerEm;
          final local = latex.Affine(
            item.flipped ? -size : size,
            0,
            0,
            -size,
            item.x + (item.flipped ? item.advance : 0),
            item.y,
          );
          outline(item.font.outline(item.glyph).commands, transform.times(local), color);
        case latex.PathItem():
          outline(item.commands, transform, color, fill: item.fill, stroke: (item.stroke ?? 0) * em);
        case latex.RectItem():
          final (x, y) = transform.apply(item.x, item.y);
          final right = x + math.max(1 / ratio, item.width * em);
          final bottom = y + math.max(1 / ratio, item.height * em);
          path([0, x, y, 1, right, y, 1, right, bottom, 1, x, bottom, 4], color);
        case latex.LineItem():
          final (sx, sy) = transform.apply(item.x1, item.y1);
          final (ex, ey) = transform.apply(item.x2, item.y2);
          final stroke = math.max(1 / ratio, item.thickness * em);
          final a = Offset(sx, sy), b = Offset(ex, ey);
          final length = (b - a).distance;
          if (length == 0) continue;
          if (!length.isFinite || length > 1000000) throw const FormatException();
          final dash = item.dashed ? stroke * 4 : length;
          final points = <double>[];
          for (var start = 0.0; start < length; start += dash * 2) {
            final p = Offset.lerp(a, b, start / length)!;
            final q = Offset.lerp(a, b, math.min(1, (start + dash) / length))!;
            points.addAll([0, p.dx, p.dy, 1, q.dx, q.dy]);
            if (points.length > 100000) throw const FormatException();
          }
          path(points, color, fill: false, stroke: stroke);
        case latex.TextItem():
          final (x, y) = transform.apply(item.x, item.y);
          if (item.glyphs case final glyphs?) {
            add(glyphs, latex.Affine(em, 0, 0, em, x, y), color);
          } else if (item.text.isNotEmpty) {
            items.add({
              'kind': 'text',
              'color': color,
              'text': item.text,
              'x': x,
              'y': y,
              'size': item.size * em,
              'width': item.width * em,
              'bold': item.font.bold,
              'italic': item.font.italic || item.font.slanted,
              'mono': item.font.family == latex.TextFamily.mono,
              'rtl': item.rtl ?? latex.ParagraphTextShaper.firstStrongDirection(item.text) == TextDirection.rtl,
              'reflected': item.reflected,
            });
          }
        case latex.FillItem(fill: latex.SolidFill(:final color)) when item.clip == null:
          outline(item.commands, transform, color?.argb ?? ink);
        case latex.FillItem() || latex.CompositeItem() || latex.ImageItem():
          throw const FormatException();
      }
    }
  }
}
