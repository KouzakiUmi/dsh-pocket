import 'dart:io' show Platform;

import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../state/android_features.dart';
import '../common/native_panel_host.dart';
import '../theme/theme.dart';

/// Standalone previews may be mounted without the app's provider scope.
bool usesNativeComposer(BuildContext context) {
  if (kIsWeb) return false;
  final scope = context.findAncestorWidgetOfExactType<UncontrolledProviderScope>();
  return scope == null ? Platform.isAndroid : scope.container.read(operatingSystemProvider) == 'android';
}

/// The native key receives only presentation and the current action generation.
class NativeComposerKey extends StatefulWidget {
  const NativeComposerKey({
    super.key,
    required this.mode,
    required this.icon,
    required this.iconSize,
    required this.label,
    required this.fill,
    required this.foreground,
    required this.onPressed,
    this.onLongPress,
    this.enabled = true,
    this.busy = false,
    this.outline = BorderSide.none,
    this.scope,
    this.size = 36,
  });

  final String mode;
  final IconData icon;
  final double iconSize;
  final String label;
  final bool enabled, busy;
  final Color fill, foreground;
  final BorderSide outline;
  final VoidCallback onPressed;
  final VoidCallback? onLongPress;
  final Object? scope;
  final double size;

  @override
  State<NativeComposerKey> createState() => _NativeComposerKeyState();
}

class _NativeComposerKeyState extends State<NativeComposerKey> {
  int _revision = 1;
  int _lastEvent = 0;

  @override
  void didUpdateWidget(NativeComposerKey oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.mode != widget.mode ||
        oldWidget.scope != widget.scope ||
        oldWidget.enabled != widget.enabled ||
        oldWidget.busy != widget.busy ||
        (oldWidget.onLongPress == null) != (widget.onLongPress == null)) {
      _revision++;
    }
  }

  @override
  Widget build(BuildContext context) {
    final shape = DshThemeStyle.of(context).components.sendButtonShape;
    final enabled = widget.enabled && !widget.busy;
    return SizedBox.square(
      dimension: widget.size,
      child: NativePanelHost(
        viewType: 'dsh/native/composer_key',
        inlineRetry: true,
        eagerGestures: widget.onLongPress != null,
        retryKey: const ValueKey('native-composer-key-retry'),
        onRetry: () => _lastEvent = 0,
        model: {
          'revision': _revision,
          'mode': widget.mode,
          'icon': widget.icon.codePoint,
          'iconSize': widget.iconSize,
          'label': widget.label,
          'enabled': enabled,
          'busy': widget.busy,
          'options': enabled && widget.onLongPress != null,
          'fill': widget.fill.toARGB32(),
          'fg': widget.foreground.toARGB32(),
          'shape': shape.name,
          'outline': widget.outline.color.toARGB32(),
          'outlineWidth': widget.outline.width,
        },
        onAction: (call) async {
          if (!mounted || !enabled) return;
          if (call.arguments case {'revision': int version, 'mode': String mode, 'event': int event}) {
            if (version != _revision || mode != widget.mode || event <= _lastEvent) return;
            final callback = switch (call.method) {
              'pick' => widget.onPressed,
              'options' => widget.onLongPress,
              _ => null,
            };
            if (callback == null) return;
            _lastEvent = event;
            callback();
          }
        },
      ),
    );
  }
}
