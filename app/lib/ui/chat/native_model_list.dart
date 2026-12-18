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
  // Only reuse an acknowledged catalog. A new view or overlapping render
  // gets a complete snapshot even if an earlier render is still in flight.
  List<AgentOption>? _acknowledged;

  @override
  void initState() {
    super.initState();
    _timeout = Timer(const Duration(seconds: 4), widget.onFailure);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final colors = Theme.of(context).colorScheme;
    if (_theme != colors) {
      _theme = colors;
      if (_channel != null) unawaited(_render());
    }
  }

  @override
  void didUpdateWidget(NativeModelList old) {
    super.didUpdateWidget(old);
    if (_channel != null &&
        (widget.current != old.current ||
            (widget.onPick == null) != (old.onPick == null) ||
            !listEquals(old.visible, widget.visible) ||
            !listEquals(old.models, widget.models))) {
      unawaited(_render());
    }
  }

  void _created(int id) {
    if (!mounted) return;
    _channel?.setMethodCallHandler(null);
    _acknowledged = null;
    _channel = MethodChannel('$_name/$id')
      ..setMethodCallHandler((call) async {
        final args = call.arguments;
        if (!mounted || call.method != 'pick' || args is! Map || args['revision'] != _revision) return;
        // A second callback can arrive while the first pick dismisses the sheet.
        if (ModalRoute.of(context)?.isCurrent == false) return;
        final choice = args['id'];
        if (choice is String && choice != widget.current && widget.visible.any((i) => widget.models[i].id == choice)) {
          widget.onPick?.call(choice);
        }
      });
    unawaited(_render());
  }

  Future<void> _render() async {
    final colors = _theme!;
    final revision = ++_revision;
    final models = widget.models;
    final reuse = listEquals(_acknowledged, models);
    _acknowledged = null;
    try {
      await _channel!
          .invokeMethod<void>('render', {
            'revision': revision,
            if (reuse)
              'baseRevision': revision - 1
            else
              'models': [
                for (final m in models) {'id': m.id, 'label': m.label, 'description': ?m.description},
              ],
            if (widget.visible.length != models.length) 'visible': Int32List.fromList(widget.visible),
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
      if (!mounted || revision != _revision) return;
      _acknowledged = models;
      _timeout?.cancel();
    } on Object {
      if (mounted && revision == _revision) widget.onFailure();
    }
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
