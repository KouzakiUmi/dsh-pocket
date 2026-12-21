import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/l10n.dart';
import '../common/native_panel_host.dart';
import '../theme/native_card_theme.dart';
import 'settings_widgets.dart';

/// Inline lists acknowledge each valid tap, including taps arriving before
/// the next frame. A route returning to the foreground starts a fresh sequence.
class NativeSettingsPanel {
  const NativeSettingsPanel({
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

  Map<String, Object?> model(ColorScheme colors, int epoch, int revision) => {
    ...options,
    'viewEpoch': epoch,
    'revision': revision,
    'rows': rows,
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    'accent': colors.primary.toARGB32(),
    'divider': colors.outlineVariant.toARGB32(),
  };
}

/// Each native subpanel owns its own sequence even when hosted in a single page.
class NativePanelSequence {
  int epoch = 1;
  int _revision = 0;
  List<Object?>? _ids;

  void reset() {
    epoch++;
    _revision = 0;
  }

  Map<String, Object?> render(NativeSettingsPanel panel, ColorScheme colors) {
    final ids = [for (final row in panel.rows) row['id']];
    if (_ids != null && !listEquals(_ids, ids)) reset();
    _ids = ids;
    return panel.model(colors, epoch, _revision);
  }

  Future<void>? accept(NativeSettingsPanel panel, MethodCall call) {
    if (call.method != panel.method) return null;
    final args = call.arguments;
    if (args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != epoch) return null;
    final seq = args['seq'];
    final id = args['id'];
    if (seq is! int || seq != _revision + 1 || id is! String) return null;
    final accepted = panel.onAction(id, args);
    if (accepted != null) _revision = seq;
    return accepted;
  }
}

class NativeSettingsList extends StatefulWidget {
  const NativeSettingsList(this.panel, {super.key});

  final NativeSettingsPanel panel;

  @override
  State<NativeSettingsList> createState() => _NativeSettingsListState();
}

class _NativeSettingsListState extends State<NativeSettingsList> {
  final _sequence = NativePanelSequence();
  bool _current = true;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_current && current) _sequence.reset();
    _current = current;
  }

  Future<void> _handleAction(MethodCall call) async {
    if (!mounted || !_current) return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isActive || !route.isCurrent) return;
    final accepted = _sequence.accept(widget.panel, call);
    if (accepted == null) return;
    setState(() {});
    await accepted;
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final panel = widget.panel;
    final prefix = 'native-${panel.name.replaceAll('_', '-')}';
    return NativePanelHost(
      viewType: 'dsh/native/${panel.name}',
      autoResize: true,
      horizontalDrag: panel.segmented,
      initialHeight: panel.segmented
          ? SettingsMetrics.rowHeight
          : panel.rows.fold<double>(
              0,
              (height, row) =>
                  height + (row['detail'] == '' ? SettingsMetrics.rowHeight : SettingsMetrics.rowHeightTwoLine),
            ),
      errorKey: ValueKey('$prefix-error'),
      retryKey: ValueKey('$prefix-retry'),
      errorMessage: context.l10n.commonFailedTryAgain,
      onRetry: () => setState(_sequence.reset),
      onAction: _handleAction,
      model: {..._sequence.render(panel, colors), ...nativeSettingsFont(context)},
    );
  }
}
