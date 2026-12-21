import 'dart:async';
import 'dart:math' as math;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart' show WidgetRef;

import '../../l10n/l10n.dart';
import '../../state/android_features.dart' show operatingSystemProvider;
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import '../theme/semantic_colors.dart';
import '../theme/theme_style.dart';

/// All Android catalogs use the same native view, regardless of their length.
bool usesAndroidModelPicker(WidgetRef ref) => !kIsWeb && ref.watch(operatingSystemProvider) == 'android';

enum ModelCardLayout { dsh, agent, hive }

typedef _ThemeFont = ({String id, String file, int revision});

_ThemeFont? _themeFont(DshThemeStyle style) {
  final file = style.typography.uiFont;
  if (style.folderPath == null || !style.loadedFonts.containsKey(file)) return null;
  return (id: style.pack!.id, file: file, revision: style.assetRevision);
}

/// DSH measures every name at its selected weight, including the odd last
/// entry. Search and the platform view use exactly the same width budget.
typedef ModelCardMetrics = ({TextStyle title, TextStyle detail, TextScaler scaler, TextDirection direction});

ModelCardMetrics modelCardMetrics(BuildContext context) {
  final text = Theme.of(context).textTheme;
  return (
    title: (text.titleSmall ?? const TextStyle(fontSize: 14)).copyWith(
      height: 1.3,
      fontWeight: MediaQuery.boldTextOf(context) ? FontWeight.bold : FontWeight.w600,
    ),
    detail: text.bodySmall ?? const TextStyle(fontSize: 12),
    scaler: MediaQuery.textScalerOf(context),
    direction: Directionality.of(context),
  );
}

({int columns, Int32List heights}) measureModelCards(
  ModelCardMetrics metrics,
  double width,
  int count,
  String Function(int) name,
  bool Function(int) hasDetail,
) {
  const horizontal = 2 * (14 + 1.5); // label padding and selection border
  const vertical = 2 * (12 + 1.5);
  final half = (width - NativeModelList.gap) / 2 - horizontal;
  final full = math.max(0.0, width - horizontal);
  final painter = TextPainter(textDirection: metrics.direction, textScaler: metrics.scaler, maxLines: 2);
  try {
    painter.text = TextSpan(text: 'Ag', style: metrics.detail);
    painter.layout();
    final detail = 3 + painter.height;
    Int32List? measure(int columns) {
      final rows = Int32List((count + columns - 1) ~/ columns);
      for (var i = 0; i < count; i++) {
        final paired = columns == 2;
        painter.text = TextSpan(text: name(i), style: metrics.title);
        painter.layout(maxWidth: paired ? half : full);
        if (paired && painter.didExceedMaxLines) return null;
        if (paired && i == count - 1 && count.isOdd) painter.layout(maxWidth: full);
        final height = (vertical + painter.height + (hasDetail(i) ? detail : 0)).ceil();
        final row = i ~/ columns;
        rows[row] = math.max(rows[row], math.max(48, height));
      }
      return rows;
    }

    final pairs = half > 0 ? measure(2) : null;
    return pairs == null ? (columns: 1, heights: measure(1)!) : (columns: 2, heights: pairs);
  } finally {
    painter.dispose();
  }
}

/// Native model options shared by the DSH, Hive and Agent sheets.
/// [visible] indexes [models] in catalog order. Each caller owns search and
/// selection policy; failures stay on this native view with an explicit retry.
class NativeModelList extends StatelessWidget {
  static const double gap = 12;
  static const double compactHeight = 52;
  static const double rowHeightDpBase = 68.0;
  static const double maxHeightDp = 340.0;
  static const double largeMaxHeightDp = 400.0;
  static const double minTextScale = 0.8;
  static const double maxTextScale = 3.0;
  static const double largeTextScaleThreshold = 1.375;

  static double effectiveTextScale(BuildContext context) {
    final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
    return scale.isFinite ? scale.clamp(minTextScale, maxTextScale) : 1.0;
  }

  static double rowHeightDp(double textScale, {bool agentCards = false}) {
    final scale = textScale.isFinite ? textScale.clamp(minTextScale, maxTextScale) : 1.0;
    final lines = scale > largeTextScaleThreshold ? 2 : 1;
    final content = 16.0 + 3.0 + (15.0 * lines + 12.0 * (agentCards ? 2 : lines)) * 1.3 * scale;
    return math.max(rowHeightDpBase, content.ceilToDouble());
  }

  const NativeModelList({
    super.key,
    required this.models,
    required this.visible,
    this.layout = ModelCardLayout.dsh,
    required this.current,
    required this.onPick,
  });
  final List<AgentOption> models;
  final String? current;
  final ValueChanged<String>? onPick;
  final List<int> visible;
  final ModelCardLayout layout;
  bool get agentCards => layout == ModelCardLayout.agent;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scale = effectiveTextScale(context);
    final style = DshThemeStyle.of(context);
    return LayoutBuilder(
      builder: (context, constraints) => _ModelViewport(
        picker: this,
        width: constraints.maxWidth,
        scale: scale,
        colors: theme.colorScheme,
        card: nativeCardTheme(context, modelRadius: layout == ModelCardLayout.hive ? null : style.modelRadius),
        metrics: modelCardMetrics(context),
        themeFont: _themeFont(style),
        muted: theme.extension<DshColors>()?.textTertiary ?? theme.colorScheme.onSurfaceVariant,
      ),
    );
  }
}

/// Layout changes update the existing platform view, including its revision.
/// The picker can occupy only part of the screen on a tablet or in split view.
class _ModelViewport extends StatefulWidget {
  const _ModelViewport({
    required this.picker,
    required this.width,
    required this.scale,
    required this.colors,
    required this.card,
    required this.metrics,
    required this.themeFont,
    required this.muted,
  });

  final NativeModelList picker;
  final double width;
  final double scale;
  final ColorScheme colors;
  final NativeCardTheme? card;
  final ModelCardMetrics metrics;
  final _ThemeFont? themeFont;
  final Color muted;

  @override
  State<_ModelViewport> createState() => _ModelViewportState();
}

class _ModelViewportState extends State<_ModelViewport> {
  NativeModelList get picker => widget.picker;
  late Set<String> _duplicates;
  late bool _compact;
  late int _columns;
  Int32List? _dshRowHeights;
  static const _name = 'dsh/native/session_models';
  int _attempt = 0;
  MethodChannel? _channel;
  Timer? _timeout;
  int _revision = 0;
  // Edits invalidate taps immediately, even if the platform is still drawing
  // an older revision. Only the latest state is sent after it acknowledges.
  bool _rendering = false;
  bool _failed = false;
  ({int revision, List<AgentOption> models, List<int> visible})? _acknowledged;

  @override
  void initState() {
    super.initState();
    _indexLabels();
    _layout();
    _timeout = Timer(const Duration(seconds: 4), _fail);
  }

  void _fail() {
    if (!mounted || _failed) return;
    _timeout?.cancel();
    _channel?.setMethodCallHandler(null);
    _channel = null;
    _acknowledged = null;
    _rendering = false;
    setState(() => _failed = true);
  }

  void _retry() {
    if (!mounted || !_failed) return;
    _timeout?.cancel();
    _channel?.setMethodCallHandler(null);
    _channel = null;
    _acknowledged = null;
    _rendering = false;
    _revision++;
    setState(() {
      _failed = false;
      _attempt++;
    });
    _timeout = Timer(const Duration(seconds: 4), _fail);
  }

  static String _label(AgentOption model) {
    final title = model.label.trim();
    return title.isEmpty ? model.id : title;
  }

  void _indexLabels() {
    final seen = <String>{};
    _duplicates = {};
    for (final model in picker.models) {
      final label = _label(model);
      if (!seen.add(label)) _duplicates.add(label);
    }
  }

  void _layout() {
    final large = widget.scale > NativeModelList.largeTextScaleThreshold;
    // Duplicate labels need the full ID even when search hides the other match.
    _compact =
        !large &&
        !picker.visible.any((index) {
          final model = picker.models[index];
          return (model.description?.trim().isNotEmpty ?? false) || _duplicates.contains(_label(model));
        });
    _dshRowHeights = null;
    if (picker.agentCards) {
      _columns = 1;
      return;
    }
    if (picker.layout == ModelCardLayout.dsh) {
      AgentOption model(int i) => picker.models[picker.visible[i]];
      final measured = measureModelCards(
        widget.metrics,
        widget.width,
        picker.visible.length,
        (i) => _label(model(i)),
        (i) => (model(i).description?.trim().isNotEmpty ?? false) || _duplicates.contains(_label(model(i))),
      );
      _columns = measured.columns;
      _dshRowHeights = measured.heights;
      return;
    }
    _columns = !large && _fitsPair() ? 2 : 1;
  }

  bool _fitsPair() {
    final room = (widget.width - NativeModelList.gap) / 2 - 24;
    if (!room.isFinite) return true;
    final fontSize = (_compact ? 14 : 15) * widget.scale;
    if (room < fontSize * 6) return false;
    final lines = _compact && widget.scale <= 1.15 ? 2 : 1;
    final painter = TextPainter(textDirection: widget.metrics.direction, maxLines: lines);
    final style = TextStyle(fontSize: fontSize, fontWeight: FontWeight.w600);
    try {
      // An unmatched last pill already has a full row.
      final paired = picker.visible.length ~/ 2 * 2;
      for (var i = 0; i < paired; i++) {
        final label = _label(picker.models[picker.visible[i]]);
        // Avoid shaping thousands of short catalog entries on the UI thread.
        if (label.length <= (room / fontSize).floor() * lines && !label.contains('\n')) continue;
        painter.text = TextSpan(text: label, style: style);
        painter.layout(maxWidth: room);
        if (painter.didExceedMaxLines) return false;
      }
      return true;
    } finally {
      painter.dispose();
    }
  }

  @override
  void didUpdateWidget(_ModelViewport old) {
    super.didUpdateWidget(old);
    final changed = !listEquals(old.picker.models, picker.models);
    if (changed) _indexLabels();
    final relayout =
        changed ||
        old.picker.layout != picker.layout ||
        old.metrics != widget.metrics ||
        old.themeFont != widget.themeFont ||
        old.width != widget.width ||
        old.scale != widget.scale ||
        !listEquals(old.picker.visible, picker.visible);
    if (relayout) _layout();
    if (relayout ||
        old.colors != widget.colors ||
        old.card != widget.card ||
        old.muted != widget.muted ||
        picker.current != old.picker.current ||
        (picker.onPick == null) != (old.picker.onPick == null)) {
      _scheduleRender();
    }
  }

  bool _isVisible(String choice) {
    final models = picker.models;
    for (final i in picker.visible) {
      if (i >= 0 && i < models.length && models[i].id == choice) return true;
    }
    return false;
  }

  static bool _isIdentity(List<int> visible) {
    for (var i = 0; i < visible.length; i++) {
      if (visible[i] != i) return false;
    }
    return true;
  }

  void _created(int id, int attempt) {
    if (!mounted || _failed || attempt != _attempt) return;
    _channel?.setMethodCallHandler(null);
    _acknowledged = null;
    _rendering = false;
    final channel = _channel = MethodChannel('$_name/$id');
    channel.setMethodCallHandler((call) async {
      if (!mounted || _failed || !identical(channel, _channel)) return;
      final args = call.arguments;
      if (call.method != 'pick' || args is! Map || args['revision'] != _revision) return;
      if (ModalRoute.of(context)?.isCurrent == false) return;
      final onPick = picker.onPick;
      if (onPick == null) return;
      final choice = args['id'];
      if (choice is String && choice.trim().isNotEmpty && choice != picker.current && _isVisible(choice)) {
        onPick(choice);
      }
    });
    _scheduleRender();
  }

  void _scheduleRender() {
    final channel = _channel;
    if (channel == null || _failed) return;
    _revision++;
    if (!_rendering) unawaited(_render(channel));
  }

  Future<void> _render(MethodChannel channel) async {
    _rendering = true;
    final colors = widget.colors;
    final card = widget.card;
    final dark = colors.brightness == Brightness.dark;
    final surface = card == null
        ? (dark ? Colors.white.withValues(alpha: 0.08) : colors.onSurface.withValues(alpha: 0.06))
        : Color(card.fill);
    final revision = _revision;
    final models = picker.models;
    final visible = picker.visible;
    final base = _acknowledged;
    final reuse = base != null && listEquals(base.models, models);
    final allVisible = visible.length == models.length && _isIdentity(visible);
    try {
      await channel
          .invokeMethod<void>('render', {
            'revision': revision,
            if (reuse)
              'baseRevision': base.revision
            else
              'models': [
                for (final m in models) {'id': m.id, 'label': m.label, 'description': ?m.description},
              ],
            if (!allVisible)
              if (reuse && listEquals(base.visible, visible))
                'reuseVisible': true
              else
                'visible': Int32List.fromList(visible),
            'current': picker.current,
            'enabled': picker.onPick != null,
            'textScale': widget.scale,
            'compact': _compact,
            'columns': _columns,
            if (picker.agentCards) 'agentCards': true,
            'dshRowHeights': ?_dshRowHeights,
            'colors': {
              'surface': surface.toARGB32(),
              'cardStyle': ?card?.style,
              if (widget.themeFont case final font?)
                'themeFont': {'id': font.id, 'file': font.file, 'revision': font.revision}
              else if (widget.metrics.title.fontFamily case final family?)
                if (const {'NotoSansSC', 'serif', 'monospace', 'JetBrainsMono', 'MapleMonoNF'}.contains(family))
                  'family': family,
              if (card != null) ...{
                'selectedFill': Color.alphaBlend(
                  colors.primary.withValues(alpha: dark ? 0.18 : 0.10),
                  surface,
                ).toARGB32(),
                'selectedStroke': colors.primary.withValues(alpha: dark ? 0.70 : 0.55).toARGB32(),
              },
              'primary': colors.primary.toARGB32(),
              'text': colors.onSurface.toARGB32(),
              'muted': widget.muted.toARGB32(),
              'outline': colors.outlineVariant.toARGB32(),
            },
          })
          .timeout(const Duration(seconds: 4));
    } on Object {
      if (identical(channel, _channel)) _fail();
      return;
    }
    if (!mounted || _failed || !identical(channel, _channel)) return;
    _timeout?.cancel();
    _acknowledged = (revision: revision, models: models, visible: visible);
    _rendering = false;
    if (revision != _revision) unawaited(_render(channel));
  }

  @override
  void dispose() {
    _timeout?.cancel();
    _channel?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (_failed) {
      final l10n = context.l10n;
      final theme = Theme.of(context);
      final colors = theme.colorScheme;
      return Padding(
        key: const ValueKey('native-model-error'),
        padding: const EdgeInsets.symmetric(vertical: 20, horizontal: 12),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(AppIcons.offline, size: 24, color: colors.onSurfaceVariant),
            const SizedBox(height: 8),
            Text(
              l10n.viewModelLoadFailed,
              textAlign: TextAlign.center,
              style: theme.textTheme.bodyMedium?.copyWith(color: colors.onSurfaceVariant),
            ),
            const SizedBox(height: 12),
            FilledButton.tonal(
              key: const ValueKey('native-model-retry'),
              onPressed: _retry,
              child: Text(l10n.commonRetry),
            ),
          ],
        ),
      );
    }
    final textScale = widget.scale;
    final rowHeight = _compact
        ? NativeModelList.compactHeight
        : NativeModelList.rowHeightDp(textScale, agentCards: picker.agentCards);
    final maxHeight = textScale > NativeModelList.largeTextScaleThreshold
        ? NativeModelList.largeMaxHeightDp
        : NativeModelList.maxHeightDp;
    final rows = math.max(1, (picker.visible.length + _columns - 1) ~/ _columns);
    // Keep small grids in the outer scroll view. Long catalogs open on
    // complete rows, including when only some cards have a description.
    final fitSheet = !picker.agentCards && rows <= 6 && textScale <= NativeModelList.largeTextScaleThreshold;
    var height = 0.0;
    var scrollable = false;
    for (var i = 0; i < rows; i++) {
      final heights = _dshRowHeights;
      final h = heights == null || heights.isEmpty ? rowHeight : heights[i].toDouble();
      final next = height + h + (i == 0 ? 0 : NativeModelList.gap);
      if (!fitSheet && i > 0 && next > maxHeight) {
        scrollable = true;
        break;
      }
      height = next;
    }
    final attempt = _attempt;
    return SizedBox(
      height: height,
      // A disabled Android list must not win the gesture arena while the
      // sheet is waiting for a model switch. Let Flutter scroll or dismiss it.
      child: IgnorePointer(
        ignoring: picker.onPick == null,
        child: AndroidView(
          key: ValueKey(_attempt),
          viewType: _name,
          onPlatformViewCreated: (id) => _created(id, attempt),
          gestureRecognizers: scrollable
              ? const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)}
              : const {},
        ),
      ),
    );
  }
}
