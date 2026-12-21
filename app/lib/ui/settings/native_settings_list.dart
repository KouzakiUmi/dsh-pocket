import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/l10n.dart';
import '../common/native_panel_host.dart';
import 'settings_widgets.dart';

/// Inline lists acknowledge each valid tap, including taps arriving before
/// the next frame. A route returning to the foreground starts a fresh sequence.
class NativeSettingsList extends StatefulWidget {
  const NativeSettingsList({
    super.key,
    required this.name,
    required this.method,
    required this.rows,
    required this.onAction,
    this.options = const {},
    this.segmented = false,
  });

  final bool segmented;
  final String name;
  final String method;
  final List<Map<String, Object?>> rows;
  final Map<String, Object?> options;

  /// Return null for an invalid action, which must not consume a sequence number.
  final Future<void>? Function(String id, Map<Object?, Object?> args) onAction;

  @override
  State<NativeSettingsList> createState() => _NativeSettingsListState();
}

class _NativeSettingsListState extends State<NativeSettingsList> {
  int _viewEpoch = 1;
  int _revision = 0;
  bool _current = true;

  void _newAttempt() {
    _viewEpoch++;
    _revision = 0;
  }

  @override
  void didUpdateWidget(NativeSettingsList oldWidget) {
    super.didUpdateWidget(oldWidget);
    // Slim mode can replace the visible startup options without changing routes.
    final rows = widget.rows;
    if (oldWidget.rows.length != rows.length ||
        rows.indexed.any((entry) => oldWidget.rows[entry.$1]['id'] != entry.$2['id'])) {
      _newAttempt();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_current && current) _newAttempt();
    _current = current;
  }

  Future<void> _handleAction(MethodCall call) async {
    if (!mounted || call.method != widget.method) return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isActive || !route.isCurrent) return;
    final args = call.arguments;
    if (args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _viewEpoch) return;
    final seq = args['seq'];
    final id = args['id'];
    if (seq is! int || seq != _revision + 1 || id is! String) return;
    final accepted = widget.onAction(id, args);
    if (accepted == null) return;
    setState(() => _revision = seq);
    await accepted;
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final prefix = 'native-${widget.name.replaceAll('_', '-')}';
    return NativePanelHost(
      viewType: 'dsh/native/${widget.name}',
      autoResize: true,
      horizontalDrag: widget.segmented,
      initialHeight: widget.segmented
          ? SettingsMetrics.rowHeight
          : widget.rows.fold<double>(
              0,
              (height, row) =>
                  height + (row['detail'] == '' ? SettingsMetrics.rowHeight : SettingsMetrics.rowHeightTwoLine),
            ),
      errorKey: ValueKey('$prefix-error'),
      retryKey: ValueKey('$prefix-retry'),
      errorMessage: context.l10n.commonFailedTryAgain,
      onRetry: () => setState(_newAttempt),
      onAction: _handleAction,
      model: {
        ...widget.options,
        'viewEpoch': _viewEpoch,
        'revision': _revision,
        'rows': widget.rows,
        'fg': colors.onSurface.toARGB32(),
        'muted': colors.onSurfaceVariant.toARGB32(),
        'accent': colors.primary.toARGB32(),
        'divider': colors.outlineVariant.toARGB32(),
      },
    );
  }
}
