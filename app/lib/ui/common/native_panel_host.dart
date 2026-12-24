import '../../platform/native_panel.dart';
import '../theme/app_icons.dart';

// The wire format contains nested rows, spans and font descriptors.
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

/// App-styled host for a native panel with retry and optional cancellation.
class NativePanelHost extends NativePanel {
  const NativePanelHost({
    super.key,
    required super.viewType,
    required super.model,
    required super.onAction,
    super.retryKey,
    super.errorKey,
    super.errorTitle,
    super.errorMessage,
    super.initialHeight,
    super.viewWidth,
    super.autoResize,
    super.hybridComposition,
    super.onMeasuredHeight,
    super.inlineRetry,
    super.eagerGestures,
    super.horizontalDrag,
    super.longPress,
    super.textGestures,
    super.onFailure,
    super.timeout,
    super.onRetry,
    super.onCancel,
    super.placeholder,
  }) : super(errorIcon: AppIcons.offline);
}
