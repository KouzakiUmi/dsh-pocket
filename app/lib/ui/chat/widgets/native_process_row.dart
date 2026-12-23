import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../common/bleed.dart';
import '../../common/native_action_panel.dart' show nativeActionsProvider;
import '../../common/native_panel_host.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';
import 'stream_row.dart';

// Gallery previews outside the application have no platform binding.
bool nativeProcessRows(BuildContext context) {
  final ProviderContainer container;
  try {
    container = ProviderScope.containerOf(context);
  } on StateError {
    return false;
  }
  return container.read(nativeActionsProvider);
}

/// Keep session IDs, tool arguments and business callbacks on the Dart side.
class NativeProcessRow extends StatefulWidget {
  const NativeProcessRow({
    super.key,
    required this.kind,
    required this.label,
    required this.icon,
    required this.iconColor,
    this.iconFill = Colors.transparent,
    this.semantics,
    this.fg,
    this.muted,
    this.summary,
    this.highlight,
    this.mono = false,
    this.busy = false,
    this.expanded,
    this.chevron,
    this.status,
    this.statusIcon,
    this.statusColor,
    this.counts,
    this.onTap,
    this.action,
    this.result,
    this.leading,
    this.trailing,
  });

  final String kind;
  final String label;
  final IconData icon;
  final Color iconColor;
  final Color iconFill;
  final String? semantics;
  final Color? fg;
  final Color? muted;
  final String? summary;
  final TextSpan? highlight;
  final bool mono;
  final bool busy;
  final bool? expanded;
  final IconData? chevron;
  final String? status;
  final IconData? statusIcon;
  final Color? statusColor;
  final ({int added, int removed})? counts;
  final VoidCallback? onTap;
  final ({String label, VoidCallback onPressed})? action;
  final String? result;
  final Widget? leading;
  final Widget? trailing;

  @override
  State<NativeProcessRow> createState() => _NativeProcessRowState();
}

class _NativeProcessRowState extends State<NativeProcessRow> {
  int _revision = 0;
  Map<String, Object?>? _fields;
  Map<String, Object?>? _model;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final style = DshThemeStyle.of(context);
    final font = nativeSettingsFont(context);
    final counts = widget.counts;
    final spans = <int>[];
    var offset = 0;
    for (final span in widget.highlight?.children?.whereType<TextSpan>() ?? const <TextSpan>[]) {
      final end = offset + (span.text?.length ?? 0);
      if (span.style?.color case final color?) spans.addAll([offset, end, color.toARGB32()]);
      offset = end;
    }
    final fields = <String, Object?>{
      ...font,
      if (widget.mono || widget.kind == 'command')
        'monoFont': nativeFontFields(nativeThemeFont(style, role: style.typography.codeFont), AppType.monoFamily),
      'cardStyle': ?nativeCardTheme(context, modelRadius: BorderRadius.circular(AppShape.sm))?.style,
      'kind': widget.kind,
      'label': widget.label,
      'icon': widget.icon.codePoint,
      'iconColor': widget.iconColor.toARGB32(),
      'iconFill': widget.iconFill.toARGB32(),
      'fg': (widget.fg ?? theme.colorScheme.onSurfaceVariant).toARGB32(),
      'muted': (widget.muted ?? dsh.textTertiary).toARGB32(),
      'accent': theme.colorScheme.primary.toARGB32(),
      'danger': dsh.danger.toARGB32(),
      'success': dsh.success.toARGB32(),
      'semantics': widget.semantics ?? widget.label,
      'externalIcon': widget.leading != null,
      'tappable': widget.onTap != null,
      'expanded': ?widget.expanded,
      if (widget.expanded case final open?) 'state': open ? context.l10n.commonCollapse : context.l10n.shellExpand,
      'chevron': ?widget.chevron?.codePoint,
      'summary': ?widget.summary,
      'mono': widget.mono,
      if (spans.isNotEmpty) 'highlights': spans,
      'busy': widget.busy,
      'status': ?widget.status,
      'statusIcon': ?widget.statusIcon?.codePoint,
      'statusColor': ?widget.statusColor?.toARGB32(),
      if (counts != null) ...{'added': counts.added, 'removed': counts.removed},
      'result': ?widget.result,
      'actionLabel': ?widget.action?.label,
    };
    // A row rebuild (a neighbor finishing, a duplicate completion or a resync)
    // that changes nothing the native view shows must keep the same revision and
    // model map: otherwise NativePanel re-renders Android and discards in-flight taps.
    if (!sameNativeField(_fields, fields)) {
      _fields = fields;
      _revision++;
    }
    final version = _revision;
    final next = <String, Object?>{'revision': version, ...fields};
    if (!sameNativeField(_model, next)) _model = next;
    final row = Bleed(
      horizontal: StreamRow.bleed,
      child: NativePanelHost(
        viewType: 'dsh/native/process_row',
        autoResize: true,
        initialHeight: StreamRow.minHeight,
        textGestures: true,
        inlineRetry: true,
        retryKey: const ValueKey('process-row-retry'),
        model: _model!,
        onAction: (call) async {
          if (!mounted || version != _revision) return;
          if (call.arguments case {'revision': int revision} when revision == version) {
            switch (call.method) {
              case 'tap':
                widget.onTap?.call();
              case 'action':
                widget.action?.onPressed();
            }
          }
        },
      ),
    );
    if (widget.leading == null && widget.trailing == null) return row;
    return Row(
      children: [
        if (widget.leading case final lead?) GestureDetector(onTap: widget.onTap, child: lead),
        Expanded(child: row),
        if (widget.trailing case final tail?) ...[const SizedBox(width: 8), tail],
      ],
    );
  }
}
