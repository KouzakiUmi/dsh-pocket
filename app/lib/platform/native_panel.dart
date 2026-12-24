import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/foundation.dart' show Factory, setEquals;
import 'package:flutter/gestures.dart'
    show
        EagerGestureRecognizer,
        HorizontalDragGestureRecognizer,
        LongPressGestureRecognizer,
        OneSequenceGestureRecognizer,
        TapGestureRecognizer;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart' show PlatformViewHitTestBehavior;
import 'package:flutter/services.dart';

import '../diagnostics/app_error_log.dart';
import '../l10n/l10n.dart';

/// Conservative per-render platform-message budget. StandardMessageCodec copies
/// the payload again on Android; keeping one render below 1 MiB leaves room for
/// those copies and for the native view's own decoded representation.
const defaultMaxNativePanelPayloadBytes = 1024 * 1024;

/// Iterative, early-stop estimate of a StandardMessageCodec value. It counts
/// UTF-16 strings and typed-data bytes, plus fixed container/scalar overhead.
/// It is deliberately conservative rather than byte-exact: unsupported values
/// and pathological depth/container counts are treated as over budget.
int nativePayloadBytes(Object? value, {int limit = 1 << 30}) {
  final pending = <(Object?, int)>[(value, 0)];
  var bytes = 0;
  var visits = 0;
  while (pending.isNotEmpty) {
    final (item, depth) = pending.removeLast();
    if (++visits > 100000 || depth > 64) return bytes > limit ? bytes : limit + 1;
    switch (item) {
      case null:
        bytes += 1;
      case bool():
        bytes += 1;
      case num():
        bytes += 8;
      case String():
        bytes += 8 + item.length * 2;
      case TypedData():
        bytes += 8 + item.lengthInBytes;
      case ByteBuffer():
        bytes += 8 + item.lengthInBytes;
      case Map():
        bytes += 16 + item.length * 16;
        if (bytes > limit) return bytes;
        for (final entry in item.entries) {
          pending.add((entry.key, depth + 1));
          pending.add((entry.value, depth + 1));
          if (pending.length > 100000) return limit + 1;
        }
      case List():
        bytes += 16 + item.length * 8;
        if (bytes > limit) return bytes;
        for (final element in item) {
          pending.add((element, depth + 1));
          if (pending.length > 100000) return limit + 1;
        }
      default:
        bytes += 64;
    }
    if (bytes > limit) return bytes;
  }
  return bytes;
}

bool nativePayloadFits(Object? value, int maxBytes) => nativePayloadBytes(value, limit: maxBytes) <= maxBytes;

/// Deep equality for the native wire format: nested rows, spans and font
/// descriptors arrive as fresh lists and maps on every build.
bool sameNativeField(Object? a, Object? b) {
  if (a == b) return true;
  if (a is List && b is List && a.length == b.length) {
    for (var i = 0; i < a.length; i++) {
      if (!sameNativeField(a[i], b[i])) return false;
    }
    return true;
  }
  if (a is Map && b is Map && a.length == b.length) {
    return a.entries.every((e) => b.containsKey(e.key) && sameNativeField(e.value, b[e.key]));
  }
  return false;
}

/// Sent before a measured height changes the panel's layout. An enclosing
/// reading list can still capture the geometry of the previous frame.
class NativePanelResizeNotification extends Notification {
  const NativePanelResizeNotification();
}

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
    this.viewWidth,
    this.autoResize = false,
    this.hybridComposition = false,
    this.onMeasuredHeight,
    this.inlineRetry = false,
    this.eagerGestures = false,
    this.horizontalDrag = false,
    this.longPress = false,
    this.textGestures = false,
    this.maxPayloadBytes = defaultMaxNativePanelPayloadBytes,
    this.timeout = const Duration(seconds: 4),
    this.onRetry,
    this.onCancel,
    this.placeholder,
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

  /// Limit only the native view. A retry for a short message needs more room.
  final double? viewWidth;
  final bool autoResize;

  /// Use a native layer for panels whose height changes can stretch a pending
  /// texture frame. Keep ordinary panels on the cheaper texture path.
  final bool hybridComposition;

  /// Reports accepted native measurements, even if the estimate was exact.
  final ValueChanged<double>? onMeasuredHeight;

  /// A single accessible retry control for fixed-height inline tools.
  final bool inlineRetry;
  final bool eagerGestures;

  /// Let a segmented control claim horizontal motion while the page scrolls vertically.
  final bool horizontalDrag;
  final bool longPress;

  /// Inline text competes with enclosing tap targets but leaves drags to the list.
  final bool textGestures;

  /// Maximum estimated StandardMessageCodec bytes for one render. Oversized
  /// models fail before crossing the channel; producers should render a
  /// content-preserving Flutter fallback instead of relying on this guard.
  final int maxPayloadBytes;
  final Duration timeout;
  final VoidCallback? onRetry;

  /// Sheets can keep Cancel reachable alongside Retry even above a tall keyboard.
  final VoidCallback? onCancel;

  /// Optional lightweight static cover shown over the platform view (at the
  /// panel's current size, starting from [initialHeight]) until the current
  /// attempt's first render succeeds. It overlays the AndroidView rather than
  /// replacing it, so removing it neither recreates the platform view nor
  /// changes its height. Never reappears on later model renders; failure or
  /// timeout removes it through the normal failure/retry path.
  final Widget? placeholder;

  @override
  State<NativePanel> createState() => _NativePanelState();
}

class _NativePanelState extends State<NativePanel> {
  MethodChannel? _channel;
  Timer? _creationTimer;
  double? _height;
  bool _measured = false;
  int _attempt = 0;
  int _renderId = 0;
  int _lastSuccessfulRender = 0;
  MethodChannel? _renderInFlight;
  bool _renderPending = false;
  bool _failed = false;
  bool _placeholderVisible = false;

  @override
  void initState() {
    super.initState();
    _start();
  }

  void _start() {
    _detach();
    final attempt = ++_attempt;
    _failed = false;
    _measured = false;
    _placeholderVisible = widget.placeholder != null;
    _height = widget.initialHeight;
    _creationTimer = Timer(widget.timeout, () {
      if (!mounted || _failed || attempt != _attempt) return;
      if (_channel == null || widget.isReady?.call() == false) _fail();
    });
  }

  void _detach() {
    _creationTimer?.cancel();
    _creationTimer = null;
    _renderPending = false;
    _channel?.setMethodCallHandler(null);
    _channel = null;
  }

  void _fail() {
    if (!mounted || _failed) return;
    _detach();
    if (widget.inlineRetry) const NativePanelResizeNotification().dispatch(context);
    setState(() {
      _placeholderVisible = false;
      _failed = true;
    });
    widget.onFailure?.call();
  }

  void _retry() {
    if (!mounted || !_failed) return;
    widget.onRetry?.call();
    if (widget.inlineRetry) const NativePanelResizeNotification().dispatch(context);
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
          final minimum = widget.textGestures ? 1.0 : (widget.initialHeight ?? 160.0).clamp(0.0, 160.0);
          final next = h.toDouble().clamp(minimum, 2400.0);
          _measured = true;
          final current = _height ?? 0;
          if ((next - current).abs() >= 0.5) {
            const NativePanelResizeNotification().dispatch(context);
            setState(() => _height = next);
          }
          if (h > 0) widget.onMeasuredHeight?.call(next);
        }
        return null;
      }
      // A native selection may end when navigation hides the row. Release
      // its keep-alive even then, without dispatching actions off-route.
      if (ModalRoute.of(context)?.isCurrent == false && !(widget.textGestures && call.method == 'selection')) {
        return null;
      }
      await widget.onAction(call);
      if (identical(channel, _channel) && widget.isReady?.call() == true) _creationTimer?.cancel();
      return null;
    });
    // Subscribe before the first render so initial height measurements cannot be lost.
    unawaited(_render(channel, attempt));
  }

  Future<void> _render(MethodChannel channel, int attempt) async {
    // Native message panels share one serial worker. Queueing every streamed
    // model there retains every full text/image payload until the previous
    // render finishes. Keep only the latest update while one render is active.
    if (identical(_renderInFlight, channel)) {
      _renderPending = true;
      return;
    }
    _renderInFlight = channel;
    final id = ++_renderId;
    try {
      final bytes = nativePayloadBytes(widget.model, limit: widget.maxPayloadBytes);
      if (bytes > widget.maxPayloadBytes) {
        appErrorLog.record(
          AppErrorSource.platform,
          StateError('Native panel payload budget exceeded: ${widget.viewType} >$bytes bytes'),
          StackTrace.current,
        );
        if (mounted && !_failed && attempt == _attempt && identical(channel, _channel)) _fail();
        return;
      }
      await channel.invokeMethod<void>('render', widget.model).timeout(widget.timeout);
      if (id > _lastSuccessfulRender) _lastSuccessfulRender = id;
      if (mounted && !_failed && attempt == _attempt && identical(channel, _channel) && _placeholderVisible) {
        setState(() => _placeholderVisible = false);
      }
    } on Object {
      // Each render sends a complete model. Only a confirmed newer render
      // supersedes this failure, so a stalled stream still times out.
      if (id < _lastSuccessfulRender) return;
      if (mounted && !_failed && attempt == _attempt && identical(channel, _channel)) _fail();
    } finally {
      if (identical(_renderInFlight, channel)) {
        _renderInFlight = null;
        final pending = _renderPending;
        _renderPending = false;
        if (pending && mounted && !_failed && attempt == _attempt && identical(channel, _channel)) {
          unawaited(_render(channel, attempt));
        }
      }
    }
  }

  @override
  void didUpdateWidget(NativePanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.viewType != widget.viewType || oldWidget.hybridComposition != widget.hybridComposition) {
      _start();
      return;
    }
    if ((!widget.textGestures || !_measured) &&
        oldWidget.initialHeight != widget.initialHeight &&
        _height == oldWidget.initialHeight) {
      _height = widget.initialHeight;
    }
    // Owners rebuild their models from scratch. Only a real content change
    // may resend the whole model to the native view.
    if (!_failed && !sameNativeField(oldWidget.model, widget.model)) {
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
    final Set<Factory<OneSequenceGestureRecognizer>> gestures = widget.eagerGestures
        ? const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)}
        : widget.textGestures
        ? {
            const Factory<TapGestureRecognizer>(TapGestureRecognizer.new),
            const Factory<LongPressGestureRecognizer>(LongPressGestureRecognizer.new),
            if (widget.horizontalDrag)
              const Factory<HorizontalDragGestureRecognizer>(HorizontalDragGestureRecognizer.new),
          }
        : widget.horizontalDrag
        ? const {Factory<HorizontalDragGestureRecognizer>(HorizontalDragGestureRecognizer.new)}
        : widget.longPress
        ? const {Factory<LongPressGestureRecognizer>(LongPressGestureRecognizer.new)}
        : const {};
    final view = widget.hybridComposition
        ? _hybridView(attempt, gestures)
        : AndroidView(
            key: ValueKey(attempt),
            viewType: widget.viewType,
            onPlatformViewCreated: (id) => _created(attempt, id),
            gestureRecognizers: gestures,
          );
    final height = _height;
    // Keep AndroidView's ancestor chain and sibling position fixed when a
    // placeholder is configured so removing the cover never detaches the view.
    final Widget child = widget.placeholder == null
        ? view
        : Stack(
            fit: height == null && widget.viewWidth == null ? StackFit.loose : StackFit.expand,
            children: [
              view,
              if (_placeholderVisible) Positioned.fill(child: widget.placeholder!),
            ],
          );
    return height == null && widget.viewWidth == null
        ? child
        : SizedBox(width: widget.viewWidth, height: height, child: child);
  }

  Widget _hybridView(int attempt, Set<Factory<OneSequenceGestureRecognizer>> gestures) {
    final direction = Directionality.of(context);
    return _PanelGestures(
      gestures: gestures,
      child: PlatformViewLink(
        key: ValueKey(attempt),
        viewType: widget.viewType,
        onCreatePlatformView: (params) {
          final controller = PlatformViewsService.initExpensiveAndroidView(
            id: params.id,
            viewType: params.viewType,
            layoutDirection: direction,
            onFocus: () => params.onFocusChanged(true),
          );
          controller.addOnPlatformViewCreatedListener(params.onPlatformViewCreated);
          controller.addOnPlatformViewCreatedListener((id) => _created(attempt, id));
          unawaited(
            controller.create().catchError((Object _) {
              if (attempt == _attempt) _fail();
            }),
          );
          return controller;
        },
        surfaceFactory: (_, controller) => Builder(
          builder: (context) => AndroidViewSurface(
            controller: controller as AndroidViewController,
            hitTestBehavior: PlatformViewHitTestBehavior.opaque,
            gestureRecognizers: context.dependOnInheritedWidgetOfExactType<_PanelGestures>()!.gestures,
          ),
        ),
      ),
    );
  }
}

// PlatformViewLink caches its surface. Update the gesture arena when wrapping
// changes without replacing the native view, selection or action channel.
class _PanelGestures extends InheritedWidget {
  const _PanelGestures({required this.gestures, required super.child});
  final Set<Factory<OneSequenceGestureRecognizer>> gestures;

  @override
  bool updateShouldNotify(_PanelGestures oldWidget) => !setEquals(gestures, oldWidget.gestures);
}
