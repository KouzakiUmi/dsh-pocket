import 'dart:async';

import 'package:flutter/foundation.dart' show Factory, mapEquals;
import 'package:flutter/gestures.dart'
    show EagerGestureRecognizer, HorizontalDragGestureRecognizer, LongPressGestureRecognizer;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../l10n/l10n.dart';

/// Reusable Android platform-view host for native panels (`performance`,
/// `settings_page`, `phone_records`).
///
/// Enforces a single active attempt/channel at a time so timed-out creations,
/// failed renders, or late callbacks from retired views never touch a newer
/// instance or fall back to Flutter controls.
class NativePanel extends StatefulWidget {
  const NativePanel({
    super.key,
    required this.viewType,
    required this.errorIcon,
    this.onFailure,
    this.isReady,
    required this.model,
    required this.onAction,
    this.retryKey,
    this.errorKey,
    this.errorTitle,
    this.errorMessage,
    this.initialHeight,
    this.autoResize = false,
    this.inlineRetry = false,
    this.eagerGestures = false,
    this.horizontalDrag = false,
    this.longPress = false,
    this.timeout = const Duration(seconds: 4),
    this.onRetry,
    this.onCancel,
  });

  final String viewType;
  final IconData errorIcon;
  final VoidCallback? onFailure;

  /// Some views acknowledge the first usable layout separately from render.
  /// Keep the startup deadline until the owner accepts that acknowledgement.
  final bool Function()? isReady;
  final Map<String, Object?> model;
  final Future<void> Function(MethodCall call) onAction;
  final Key? retryKey;
  final Key? errorKey;
  final String? errorTitle;
  final String? errorMessage;
  final double? initialHeight;
  final bool autoResize;

  /// A single accessible retry control for fixed-height inline tools.
  final bool inlineRetry;
  final bool eagerGestures;

  /// Let a segmented control claim horizontal motion while the page scrolls vertically.
  final bool horizontalDrag;
  final bool longPress;
  final Duration timeout;
  final VoidCallback? onRetry;

  /// Sheets can keep Cancel reachable alongside Retry even above a tall keyboard.
  final VoidCallback? onCancel;

  @override
  State<NativePanel> createState() => _NativePanelState();
}

class _NativePanelState extends State<NativePanel> {
  MethodChannel? _channel;
  Timer? _creationTimer;
  double? _height;
  int _attempt = 0;
  int _renderId = 0;
  int _lastSuccessfulRender = 0;
  bool _failed = false;

  @override
  void initState() {
    super.initState();
    _start();
  }

  void _start() {
    _detach();
    final attempt = ++_attempt;
    _failed = false;
    _height = widget.initialHeight;
    _creationTimer = Timer(widget.timeout, () {
      if (!mounted || _failed || attempt != _attempt) return;
      if (_channel == null || widget.isReady?.call() == false) _fail();
    });
  }

  void _detach() {
    _creationTimer?.cancel();
    _creationTimer = null;
    _channel?.setMethodCallHandler(null);
    _channel = null;
  }

  void _fail() {
    if (!mounted || _failed) return;
    _detach();
    setState(() => _failed = true);
    widget.onFailure?.call();
  }

  void _retry() {
    if (!mounted || !_failed) return;
    widget.onRetry?.call();
    setState(_start);
  }

  void _created(int attempt, int id) {
    if (!mounted || _failed || attempt != _attempt || _channel != null) return;
    if (widget.isReady == null) _creationTimer?.cancel();
    final channel = _channel = MethodChannel('${widget.viewType}/$id');
    channel.setMethodCallHandler((call) async {
      if (!mounted || _failed || attempt != _attempt || !identical(channel, _channel)) return null;
      if (widget.autoResize && call.method == 'height') {
        if (call.arguments case final num h when h.isFinite) {
          // Compact inline lists can be shorter than the usual panel minimum.
          final minimum = (widget.initialHeight ?? 160.0).clamp(0.0, 160.0);
          final next = h.toDouble().clamp(minimum, 2400.0);
          final current = _height ?? 0;
          if ((next - current).abs() >= 0.5) setState(() => _height = next);
        }
        return null;
      }
      if (ModalRoute.of(context)?.isCurrent == false) return null;
      await widget.onAction(call);
      if (identical(channel, _channel) && widget.isReady?.call() == true) _creationTimer?.cancel();
      return null;
    });
    // Subscribe before the first render so initial height measurements cannot be lost.
    unawaited(_render(channel, attempt));
  }

  Future<void> _render(MethodChannel channel, int attempt) async {
    final id = ++_renderId;
    try {
      await channel.invokeMethod<void>('render', widget.model).timeout(widget.timeout);
      if (id > _lastSuccessfulRender) _lastSuccessfulRender = id;
    } on Object {
      // Each render sends a complete model. Only a confirmed newer render
      // supersedes this failure, so a stalled stream still times out.
      if (id < _lastSuccessfulRender) return;
      if (mounted && !_failed && attempt == _attempt && identical(channel, _channel)) _fail();
    }
  }

  @override
  void didUpdateWidget(NativePanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.viewType != widget.viewType) {
      _start();
      return;
    }
    if (oldWidget.initialHeight != widget.initialHeight && _height == oldWidget.initialHeight) {
      _height = widget.initialHeight;
    }
    if (!_failed && !mapEquals(oldWidget.model, widget.model)) {
      final channel = _channel;
      if (channel != null) unawaited(_render(channel, _attempt));
    }
  }

  @override
  void dispose() {
    _detach();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (_failed) {
      final l10n = context.l10n;
      if (widget.inlineRetry) {
        final label = '${widget.errorMessage ?? l10n.commonFailedTryAgain} · ${l10n.commonRetry}';
        return Tooltip(
          key: widget.errorKey,
          message: label,
          child: InkWell(
            key: widget.retryKey,
            onTap: _retry,
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Icon(widget.errorIcon, size: 16),
                const SizedBox(width: 4),
                Flexible(child: Text(l10n.commonRetry, maxLines: 1, overflow: TextOverflow.ellipsis)),
              ],
            ),
          ),
        );
      }
      final theme = Theme.of(context);
      final colors = theme.colorScheme;
      return Center(
        key: widget.errorKey,
        child: SingleChildScrollView(
          padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              if (widget.errorTitle case final title?) ...[
                Text(title, style: theme.textTheme.titleSmall?.copyWith(color: colors.onSurfaceVariant)),
                const SizedBox(height: 16),
              ],
              Icon(widget.errorIcon, size: 24, color: colors.onSurfaceVariant),
              const SizedBox(height: 8),
              Text(
                widget.errorMessage ?? l10n.commonFailedTryAgain,
                textAlign: TextAlign.center,
                style: theme.textTheme.bodyMedium?.copyWith(color: colors.onSurfaceVariant),
              ),
              const SizedBox(height: 12),
              FilledButton.tonal(key: widget.retryKey, onPressed: _retry, child: Text(l10n.commonRetry)),
              if (widget.onCancel case final cancel?) TextButton(onPressed: cancel, child: Text(l10n.commonCancel)),
            ],
          ),
        ),
      );
    }
    final attempt = _attempt;
    final view = AndroidView(
      key: ValueKey(attempt),
      viewType: widget.viewType,
      onPlatformViewCreated: (id) => _created(attempt, id),
      gestureRecognizers: widget.eagerGestures
          ? const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)}
          : widget.horizontalDrag
          ? const {Factory<HorizontalDragGestureRecognizer>(HorizontalDragGestureRecognizer.new)}
          : widget.longPress
          ? const {Factory<LongPressGestureRecognizer>(LongPressGestureRecognizer.new)}
          : const {},
    );
    final height = _height;
    return height == null ? view : SizedBox(height: height, child: view);
  }
}
