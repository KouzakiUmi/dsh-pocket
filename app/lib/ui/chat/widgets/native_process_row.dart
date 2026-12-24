import 'dart:async';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../platform/native_panel.dart' show defaultMaxNativePanelPayloadBytes, nativePayloadFits;
import '../../../platform/native_panel.dart' show NativePanelResizeNotification;
import '../../common/bleed.dart';
import '../../common/native_action_panel.dart' show nativeActionsProvider;
import '../../common/native_panel_host.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';
import '../render/long_text.dart';
import 'stream_row.dart';

part 'process_row_cache.dart';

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
  bool _failed = false;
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
      if (widget.mono || widget.kind == 'command') 'monoFont': nativeMonoFontFields(style),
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
    final changed = !sameNativeField(_fields, fields);
    final version = changed ? _revision + 1 : _revision;
    final next = <String, Object?>{'revision': version, ...fields};
    if (!nativePayloadFits(next, defaultMaxNativePanelPayloadBytes)) return _withChrome(_fallbackRow());
    if (changed) {
      _fields = fields;
      _revision = version;
      _failed = false;
    }
    if (!sameNativeField(_model, next)) _model = next;
    final cache = context.findAncestorStateOfType<_ProcessRowCacheState>();
    final compact = widget.kind != 'notice' && widget.result == null && widget.action == null;
    final snapshot = compact && !widget.busy && cache != null;
    final row = Bleed(
      horizontal: StreamRow.bleed,
      child: snapshot
          ? _snapshot(cache, version)
          : NativePanelHost(
              placeholder: widget.kind == 'notice'
                  ? null
                  : Align(
                      alignment: Alignment.topCenter,
                      child: SizedBox(height: StreamRow.minHeight, child: _preview(context)),
                    ),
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
    return _withChrome(row);
  }

  Widget _withChrome(Widget row) {
    if (widget.leading == null && widget.trailing == null) return row;
    return Row(
      children: [
        if (widget.leading case final lead?) GestureDetector(onTap: widget.onTap, child: lead),
        Expanded(child: row),
        if (widget.trailing case final tail?) ...[const SizedBox(width: 8), tail],
      ],
    );
  }

  /// Oversized tool/command output stays readable and copyable without asking
  /// Android to decode an unbounded string. The full text remains available in
  /// the existing output page.
  Widget _fallbackRow() {
    final result = widget.result;
    return Bleed(
      horizontal: StreamRow.bleed,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          GestureDetector(behavior: HitTestBehavior.opaque, onTap: widget.onTap, child: _preview(context)),
          if (result != null)
            LongTextWell(
              text: result,
              style: StreamRow.detail(context) ?? const TextStyle(),
              title: widget.label,
              maxHeight: 240,
            ),
          if (widget.action case final action?) TextButton(onPressed: action.onPressed, child: Text(action.label)),
        ],
      ),
    );
  }

  Widget _snapshot(_ProcessRowCacheState cache, int version) {
    if (_failed) {
      return SizedBox(
        height: StreamRow.minHeight,
        child: TextButton(
          key: const ValueKey('process-row-retry'),
          style: TextButton.styleFrom(padding: EdgeInsets.zero),
          onPressed: () => setState(() => _failed = false),
          child: Text('${context.l10n.commonFailedTryAgain} · ${context.l10n.commonRetry}', maxLines: 1),
        ),
      );
    }
    void invoke() {
      if (!mounted || version != _revision || ModalRoute.of(context)?.isCurrent == false) return;
      widget.onTap?.call();
    }

    final tap = widget.onTap == null ? null : invoke;
    final direction = Directionality.of(context);
    final density = MediaQuery.devicePixelRatioOf(context);
    final scale = MediaQuery.textScalerOf(context).scale(14);
    final locale = Localizations.localeOf(context);
    return Semantics(
      label: widget.semantics ?? widget.label,
      expanded: widget.expanded,
      button: tap != null,
      excludeSemantics: true,
      onTap: tap,
      child: InkWell(
        key: ValueKey(version),
        onTap: tap,
        customBorder: Squircle.border(AppShape.sm),
        child: LayoutBuilder(
          builder: (context, constraints) {
            final data = <String, Object?>{
              ..._fields!,
              'revision': 1, // The detached renderer never dispatches actions.
              'widthPx': (constraints.maxWidth * density).round().clamp(1, 8192),
              'rtl': direction == TextDirection.rtl,
              'density': density,
              'scale': scale,
              'locale': locale.toLanguageTag(),
            };
            return _SnapshotBox(
              id: _RowKey(data),
              cache: cache,
              position: Scrollable.maybeOf(context, axis: Axis.vertical)?.position,
              onResize: () => const NativePanelResizeNotification().dispatch(context),
              onFailure: () {
                if (mounted && version == _revision) setState(() => _failed = true);
              },
              child: _preview(context),
            );
          },
        ),
      ),
    );
  }

  // Synchronous first frame while Android prepares fonts and draws a cold row.
  Widget _preview(BuildContext context) {
    final color = widget.fg ?? Theme.of(context).colorScheme.onSurfaceVariant;
    final muted = widget.muted ?? DshColors.of(context).textTertiary;
    return IgnorePointer(
      child: ExcludeSemantics(
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: StreamRow.bleed),
          child: Row(
            children: [
              if (widget.leading == null)
                SizedBox.square(
                  dimension: StreamRow.lead,
                  child: DecoratedBox(
                    decoration: ShapeDecoration(color: widget.iconFill, shape: Squircle.border(AppShape.sm)),
                    child: Icon(widget.icon, color: widget.iconColor, size: 15),
                  ),
                ),
              const SizedBox(width: StreamRow.gap),
              Expanded(
                child: Text.rich(
                  TextSpan(
                    text: widget.label,
                    children: [
                      if (widget.summary case final summary? when summary.isNotEmpty) ...[
                        TextSpan(
                          text: ' · ',
                          style: TextStyle(color: muted),
                        ),
                        TextSpan(
                          style: widget.mono ? AppType.mono(size: 14, color: muted) : TextStyle(color: muted),
                          children: [widget.highlight ?? TextSpan(text: summary)],
                        ),
                      ],
                    ],
                  ),
                  style: widget.kind == 'command'
                      ? AppType.mono(size: 13, color: color)
                      : TextStyle(fontSize: 14, color: color),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              if (widget.statusIcon case final icon?) Icon(icon, color: widget.statusColor, size: 16),
              if (widget.status case final status?)
                Flexible(
                  child: Text(
                    status,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(color: widget.statusColor, fontSize: 12),
                  ),
                ),
              if (widget.counts case final counts?)
                Flexible(
                  child: Text.rich(
                    TextSpan(
                      children: [
                        if (counts.added > 0 || counts.removed == 0)
                          TextSpan(
                            text: '+${counts.added}',
                            style: TextStyle(color: DshColors.of(context).success),
                          ),
                        if (counts.removed > 0)
                          TextSpan(
                            text: ' −${counts.removed}',
                            style: TextStyle(color: DshColors.of(context).danger),
                          ),
                      ],
                    ),
                    maxLines: 1,
                    style: const TextStyle(fontSize: 12),
                  ),
                ),
              if (widget.chevron case final icon?)
                RotatedBox(
                  quarterTurns: widget.expanded == true ? 2 : 0,
                  child: Icon(icon, color: muted, size: 16),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
