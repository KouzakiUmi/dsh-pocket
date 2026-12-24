// The Android capsule that lets this visit message a continuable subagent. It
// replaces the full-width switch row: a fixed 34-high native view, 140–190 wide,
// so it fits a narrow screen above the keyboard and while a turn is running.

import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../../common/native_panel_host.dart';

class NativeSubagentGrant extends StatefulWidget {
  const NativeSubagentGrant({super.key, required this.owner, required this.allowed, required this.onChanged});

  /// Identifies the visit that owns the grant. A different owner is a new
  /// visit, and events aimed at the previous one are dropped.
  final Object owner;
  final bool allowed;
  final ValueChanged<bool> onChanged;

  static const height = 34.0;
  static const minWidth = 140.0;
  static const maxWidth = 190.0;
  static const viewType = 'dsh/native/subagent_grant';

  @override
  State<NativeSubagentGrant> createState() => _NativeSubagentGrantState();
}

class _NativeSubagentGrantState extends State<NativeSubagentGrant> {
  int _revision = 1;
  int _lastEvent = 0;

  @override
  void didUpdateWidget(NativeSubagentGrant oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.owner, widget.owner)) {
      _revision++;
      _lastEvent = 0;
    } else if (oldWidget.allowed != widget.allowed) {
      _revision++;
    }
  }

  @override
  Widget build(BuildContext context) {
    final label = context.l10n.chatAllowSubagentMessages;
    return LayoutBuilder(
      builder: (context, box) {
        final width = box.hasBoundedWidth
            ? box.maxWidth.clamp(NativeSubagentGrant.minWidth, NativeSubagentGrant.maxWidth)
            : NativeSubagentGrant.maxWidth;
        return SizedBox(
          width: width,
          height: NativeSubagentGrant.height,
          child: NativePanelHost(
            viewType: NativeSubagentGrant.viewType,
            inlineRetry: true,
            retryKey: const ValueKey('native-subagent-grant-retry'),
            onRetry: () => _lastEvent = 0,
            model: {'revision': _revision, 'allowed': widget.allowed, 'label': label},
            onAction: (call) async {
              if (!mounted || call.method != 'toggle') return;
              if (call.arguments case {'revision': int version, 'allowed': bool value, 'event': int event}) {
                if (version != _revision || event <= _lastEvent) return;
                _lastEvent = event;
                widget.onChanged(value);
              }
            },
          ),
        );
      },
    );
  }
}
