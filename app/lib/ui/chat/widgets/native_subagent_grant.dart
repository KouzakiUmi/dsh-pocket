import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../../common/native_panel_host.dart';
import '../../theme/app_icons.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';

/// The parent owns the grant and its dimensions. Only presentation crosses the channel.
class NativeSubagentGrant extends StatefulWidget {
  const NativeSubagentGrant({
    super.key,
    required this.owner,
    required this.allowed,
    required this.onChanged,
  });

  /// Identifies the visit that owns the grant. Never sent to the platform.
  final Object owner;
  final bool allowed;
  final ValueChanged<bool> onChanged;

  static const minWidth = 140.0;
  static const maxWidth = 190.0;

  /// The scroll band itself is unbounded. Size against the viewport, reserving
  /// both 12dp gutters, a compact 60dp risk control and the 8dp gap.
  static double widthFor(double viewport) => (viewport - 24 - 60 - 8).clamp(minWidth, maxWidth).toDouble();

  @override
  State<NativeSubagentGrant> createState() => _NativeSubagentGrantState();
}

class _NativeSubagentGrantState extends State<NativeSubagentGrant> {
  int _revision = 1;
  int _lastEvent = 0;
  Map<String, Object> _model = const {};

  @override
  void didUpdateWidget(NativeSubagentGrant oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.owner != widget.owner || oldWidget.allowed != widget.allowed) {
      _revision++;
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final revision = _revision;
    final next = <String, Object>{
      'revision': revision,
      'mode': 'grant',
      'checked': widget.allowed,
      'fg': colors.onSurface.toARGB32(),
      'muted': DshColors.of(context).textTertiary.toARGB32(),
      'surface': colors.surface.toARGB32(),
      'fill': colors.surface.toARGB32(),
      'size': MediaQuery.textScalerOf(context).scale(12),
      ...nativeSettingsFont(context),
      'items': [
        {'label': context.l10n.chatAllowSubagentMessages, 'icon': AppIcons.permissions.codePoint},
      ],
    };
    if (!sameNativeField(_model, next)) _model = next;
    return NativePanelHost(
      viewType: 'dsh/native/composer_strip',
      inlineRetry: true,
      retryKey: const ValueKey('native-subagent-grant-retry'),
      model: _model,
      onRetry: () => setState(() {
        _lastEvent = 0;
        _revision++;
      }),
      onAction: (call) async {
        if (!mounted || call.method != 'pick' || revision != _revision) return;
        if (call.arguments case {'revision': int version, 'index': int index, 'event': int event}) {
          if (version != revision || index != 0 || event <= _lastEvent) return;
          // Retire this render before notifying the parent, even if a second
          // tap with a newer event arrives before the next frame.
          setState(() {
            _lastEvent = event;
            _revision++;
          });
          widget.onChanged(!widget.allowed);
        }
      },
    );
  }
}
