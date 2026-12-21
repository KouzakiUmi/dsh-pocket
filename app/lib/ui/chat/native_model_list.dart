import 'dart:async';
import 'dart:io' show Platform;
import 'dart:math' as math;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/l10n.dart';
import '../theme/app_icons.dart';

/// Native model pills shared by the DSH, Hive and Agent sheets.
/// [visible] indexes [models] in catalog order. Each caller owns search and
/// selection policy; failures stay on this native view with an explicit retry.
class NativeModelList extends StatelessWidget {
  @visibleForTesting
  static bool? debugUseNative;

  static const double gap = 12;
  static const double compactHeight = 52;
  static const double rowHeightDpBase = 68.0;
  static const double maxHeightDp = 340.0;
  static const double largeMaxHeightDp = 400.0;
  static const double minTextScale = 0.8;
  static const double maxTextScale = 3.0;
  static const double largeTextScaleThreshold = 1.375;

  static bool supported({bool? platformOverride}) =>
      platformOverride ?? debugUseNative ?? (!kIsWeb && Platform.isAndroid);

  static double effectiveTextScale(BuildContext context) {
    final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
    return scale.isFinite ? scale.clamp(minTextScale, maxTextScale) : 1.0;
  }

  static double rowHeightDp(double textScale) {
    final scale = textScale.isFinite ? textScale.clamp(minTextScale, maxTextScale) : 1.0;
    final lines = scale > largeTextScaleThreshold ? 2 : 1;
    final content = 16.0 + 3.0 + (15.0 * lines + 12.0 * lines) * 1.3 * scale;
    return math.max(rowHeightDpBase, content.ceilToDouble());
  }

  const NativeModelList({
    super.key,
    required this.models,
    required this.visible,
    required this.current,
    required this.onPick,
  });
  final List<AgentOption> models;
  final String? current;
  final ValueChanged<String>? onPick;
  final List<int> visible;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scale = effectiveTextScale(context);
    return LayoutBuilder(
      builder: (context, constraints) => _ModelViewport(
        picker: this,
        width: constraints.maxWidth,
        scale: scale,
        colors: theme.colorScheme,
        direction: Directionality.of(context),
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
    required this.direction,
  });

  final NativeModelList picker;
  final double width;
  final double scale;
  final ColorScheme colors;
  final TextDirection direction;

  @override
  State<_ModelViewport> createState() => _ModelViewportState();
}

class _ModelViewportState extends State<_ModelViewport> {
  NativeModelList get picker => widget.picker;
  late Set<String> _duplicates;
  late bool _compact;
  late int _columns;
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
    _columns = !large && _fitsPair() ? 2 : 1;
  }

  bool _fitsPair() {
    final room = (widget.width - NativeModelList.gap) / 2 - 24;
    if (!room.isFinite) return true;
    final fontSize = (_compact ? 14 : 15) * widget.scale;
    if (room < fontSize * 6) return false;
    final lines = _compact && widget.scale <= 1.15 ? 2 : 1;
    final painter = TextPainter(textDirection: widget.direction, maxLines: lines);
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
        old.width != widget.width ||
        old.scale != widget.scale ||
        old.direction != widget.direction ||
        !listEquals(old.picker.visible, picker.visible);
    if (relayout) _layout();
    if (relayout ||
        old.colors != widget.colors ||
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
            'colors': {
              'surface': colors.brightness == Brightness.dark
                  ? Colors.white.withValues(alpha: 0.08).toARGB32()
                  : colors.onSurface.withValues(alpha: 0.06).toARGB32(),
              'primary': colors.primary.toARGB32(),
              'text': colors.onSurface.toARGB32(),
              'muted': colors.onSurfaceVariant.toARGB32(),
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
    final rowHeight = _compact ? NativeModelList.compactHeight : NativeModelList.rowHeightDp(textScale);
    final maxHeight = textScale > NativeModelList.largeTextScaleThreshold
        ? NativeModelList.largeMaxHeightDp
        : NativeModelList.maxHeightDp;
    final rows = math.max(1, (picker.visible.length + _columns - 1) ~/ _columns);
    final contentHeight = rowHeight * rows + NativeModelList.gap * (rows - 1);
    final height = math.min(maxHeight, contentHeight);
    final scrollable = contentHeight > maxHeight;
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
