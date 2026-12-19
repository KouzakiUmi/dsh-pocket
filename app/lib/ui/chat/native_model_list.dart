import 'dart:async';
import 'dart:io' show Platform;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// Display-only Android list shared by the DSH, Hive and Agent sheets.
/// [visible] indexes [models] in catalog order. Each caller owns search,
/// selection policy and the Flutter fallback for its sheet.
class NativeModelList extends StatefulWidget {
  @visibleForTesting
  static bool? debugUseNative;

  static bool supported(BuildContext context, {bool? platformOverride}) =>
      (platformOverride ?? debugUseNative ?? (!kIsWeb && Platform.isAndroid)) &&
      MediaQuery.textScalerOf(context).scale(16) <= 22;

  const NativeModelList({
    super.key,
    required this.models,
    required this.visible,
    required this.current,
    required this.onPick,
    required this.onFailure,
  });
  final List<AgentOption> models;
  final String? current;
  final ValueChanged<String>? onPick;
  final VoidCallback onFailure;
  final List<int> visible;
  @override
  State<NativeModelList> createState() => _NativeModelListState();
}

class _NativeModelListState extends State<NativeModelList> {
  static const _name = 'dsh/native/session_models';
  MethodChannel? _channel;
  Timer? _timeout;
  int _revision = 0;
  ColorScheme? _theme;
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
    _failed = true;
    _timeout?.cancel();
    widget.onFailure();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final colors = Theme.of(context).colorScheme;
    if (_theme != colors) {
      _theme = colors;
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

  void _created(int id) {
    if (!mounted || _failed) return;
    _channel?.setMethodCallHandler(null);
    _acknowledged = null;
    _rendering = false;
    final channel = _channel = MethodChannel('$_name/$id');
    channel.setMethodCallHandler((call) async {
      if (!mounted || _failed || !identical(channel, _channel)) return;
      final args = call.arguments;
      if (call.method != 'pick' || args is! Map || args['revision'] != _revision) return;
      if (ModalRoute.of(context)?.isCurrent == false) return;
      final choice = args['id'];
      if (choice is String && choice != widget.current && widget.visible.any((i) => widget.models[i].id == choice)) {
        widget.onPick?.call(choice);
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
    final revision = _revision;
    final models = widget.models;
    final visible = widget.visible;
    final base = _acknowledged;
    final reuse = base != null && listEquals(base.models, models);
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
            if (visible.length != models.length)
              if (reuse && listEquals(base.visible, visible))
                'reuseVisible': true
              else
                'visible': Int32List.fromList(visible),
            'current': widget.current,
            'enabled': widget.onPick != null,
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
  Widget build(BuildContext context) => SizedBox(
    height: 68.0 * widget.visible.length.clamp(1, 5),
    // A disabled Android list must not win the gesture arena while the
    // sheet is waiting for a model switch. Let Flutter scroll or dismiss it.
    child: IgnorePointer(
      ignoring: widget.onPick == null,
      child: AndroidView(
        viewType: _name,
        onPlatformViewCreated: _created,
        gestureRecognizers: widget.visible.length > 5
            ? const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)}
            : const {},
      ),
    ),
  );
}
