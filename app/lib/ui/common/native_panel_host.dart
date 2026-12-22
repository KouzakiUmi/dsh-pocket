import '../../platform/native_panel.dart';
import '../theme/app_icons.dart';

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
  }) : super(errorIcon: AppIcons.offline);
}
