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

/// Display-only Android list shared by the DSH, Hive and Agent sheets.
/// [visible] indexes [models] in catalog order. Each caller owns search and
/// selection policy; failures stay on this native view with an explicit retry.
class NativeModelList extends StatefulWidget {
  @visibleForTesting
  static bool? debugUseNative;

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
  State<NativeModelList> createState() => _NativeModelListState();
}

class _NativeModelListState extends State<NativeModelList> {
  static const _name = 'dsh/native/session_models';
  int _attempt = 0;
  MethodChannel? _channel;
  Timer? _timeout;
  int _revision = 0;
  ColorScheme? _theme;
  double? _textScale;
  // Edits invalidate taps immediately, even if the platform is still drawing
  // an older revision. Only the latest state is sent after it acknowledges.
  bool _rendering = false;
  bool _failed = false;
  ({int revision, List<AgentOption> models, List<int> visible})? _acknowledged;

  @override
  void initState() {
    super.initState();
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

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final colors = Theme.of(context).colorScheme;
    final textScale = NativeModelList.effectiveTextScale(context);
    if (_theme != colors || _textScale != textScale) {
      _theme = colors;
      _textScale = textScale;
      _scheduleRender();
    }
  }

  @override
  void didUpdateWidget(NativeModelList old) {
    super.didUpdateWidget(old);
    if (widget.current != old.current ||
        (widget.onPick == null) != (old.onPick == null) ||
        !listEquals(old.visible, widget.visible) ||
        !listEquals(old.models, widget.models)) {
      _scheduleRender();
    }
  }

  bool _isVisible(String choice) {
    final models = widget.models;
    for (final i in widget.visible) {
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
      final onPick = widget.onPick;
      if (onPick == null) return;
      final choice = args['id'];
      if (choice is String && choice.trim().isNotEmpty && choice != widget.current && _isVisible(choice)) {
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
    final colors = _theme!;
    final textScale = _textScale ?? NativeModelList.effectiveTextScale(context);
    final revision = _revision;
    final models = widget.models;
    final visible = widget.visible;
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
            'current': widget.current,
            'enabled': widget.onPick != null,
            'textScale': textScale,
            'colors': {
              'surface': colors.surface.toARGB32(),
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
    final textScale = _textScale ?? NativeModelList.effectiveTextScale(context);
    final rowHeight = NativeModelList.rowHeightDp(textScale);
    final maxHeight = textScale > NativeModelList.largeTextScaleThreshold
        ? NativeModelList.largeMaxHeightDp
        : NativeModelList.maxHeightDp;
    final height = math.min(maxHeight, rowHeight * widget.visible.length.clamp(1, 5));
    final scrollable = rowHeight * widget.visible.length > maxHeight;
    final attempt = _attempt;
    return SizedBox(
      height: height,
      // A disabled Android list must not win the gesture arena while the
      // sheet is waiting for a model switch. Let Flutter scroll or dismiss it.
      child: IgnorePointer(
        ignoring: widget.onPick == null,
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
