part of 'trajectory_sheet.dart';

/// Both entry points use the same display projection. The sheet owns a
/// scroll view. In session details the enclosing list owns vertical drags.
class _NativeTrajectory extends StatefulWidget {
  const _NativeTrajectory({
    required super.key,
    required this.trace,
    required this.total,
    required this.tools,
    required this.onOpen,
    required this.embedded,
  });

  final TurnTrace? trace;
  final Duration total;
  final Map<String, ToolChatItem> tools;
  final ValueChanged<TraceSpan>? onOpen;
  final bool embedded;

  @override
  State<_NativeTrajectory> createState() => _NativeTrajectoryState();
}

typedef _TraceEntry = ({Map<String, Object> row, VoidCallback? pick});

class _NativeTrajectoryState extends State<_NativeTrajectory> {
  final _expanded = <int>{};
  int _revision = 0;

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final trace = widget.trace;
    final total = widget.total;
    final embedded = widget.embedded;
    final colors = Theme.of(context).colorScheme;
    final dsh = DshColors.of(context);
    final revision = ++_revision;
    final entries = <_TraceEntry>[];
    if (trace != null) {
      for (final row in trajectoryRows(trace)) {
        switch (row) {
          case SpanRow(:final span):
            entries.add(_step(trace, span));
          case SpanGroupRow(:final spans):
            final id = spans.first.seq;
            final expanded = _expanded.contains(id);
            final count = spans.where((s) => s.failed).length;
            final label = maskSecrets(groupLabel(spans, widget.tools));
            final time = formatSpan(row.duration!);
            final (bg, fg) = dsh.tool(ToolTone.terminal);
            entries.add((
              row: {
                'title': label,
                'detail': count == 0 ? '' : '× $count',
                'time': time,
                'semantics': l.activityTraceGroupSemantics(label, time),
                'icon': AppIcons.tool.codePoint,
                'iconBg': bg.toARGB32(),
                'iconFg': fg.toARGB32(),
                'code': false,
                'failed': count > 0,
                'waiting': false,
                'group': true,
                'expanded': expanded,
                'child': false,
                'enabled': true,
                'bars': [for (final span in spans) _bar(trace, span)],
              },
              pick: () => setState(() {
                if (!_expanded.remove(id)) _expanded.add(id);
              }),
            ));
            if (expanded) {
              for (final span in spans) {
                entries.add(_step(trace, span, child: true));
              }
            }
        }
      }
    }
    final base = <String, Object>{
      'revision': revision,
      'embedded': embedded,
      'running': trace?.running ?? false,
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'danger': dsh.danger.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
      'expandIcon': AppIcons.expand.codePoint,
      ...nativeCardFields(context, colors.surfaceContainerLow),
      if (entries.isEmpty) 'empty': trace == null ? l.activityTraceNotLoaded : l.activityTraceNoSteps,
      'parts': const [],
      'stats': const [],
    };
    if (!embedded) {
      base['title'] = trace == null ? l.activityTraceTitle : l.activityTraceHeading;
      if (trace != null) {
        final (note, noteColor) = _traceNote(context, trace);
        final parts = _traceParts(context, trace);
        final sum = parts.fold(0, (ms, p) => ms + p.$2.inMilliseconds);
        final scale = math.max(1, math.max(sum, total.inMilliseconds));
        final (stats, footer) = _usageLabels(l, trace);
        base.addAll({
          'time': trace.running ? formatClock(total) : formatSpan(total),
          'note': ?note,
          'noteColor': ?noteColor?.toARGB32(),
          'parts': [
            for (final (label, time, color) in parts)
              {'label': '$label ${formatSpan(time)}', 'ratio': time.inMilliseconds / scale, 'color': color.toARGB32()},
          ],
          'stats': [
            for (final (label, value) in stats) {'label': label, 'value': value},
          ],
          'footer': footer,
        });
      }
    }

    Widget panel(int offset, int length) {
      final batch = entries.sublist(offset, offset + length);
      return NativePanelHost(
        viewType: 'dsh/native/trajectory',
        initialHeight: embedded ? math.max(48.0, length * 52.0) : 144,
        autoResize: true,
        eagerGestures: !embedded,
        retryKey: ValueKey('trajectory-retry-$offset'),
        onCancel: embedded ? null : () => Navigator.of(context).maybePop(),
        model: {
          ...base,
          'rows': [for (final entry in batch) entry.row],
        },
        onAction: (call) async {
          if (!mounted || call.method != 'pick' || _revision != revision) return;
          if (call.arguments case {'revision': int version, 'index': int index}) {
            if (version != revision || index < 0 || index >= batch.length) return;
            batch[index].pick?.call();
          }
        },
      );
    }

    // The embedded platform view has a finite height budget even when the
    // surrounding scrollable is unbounded. Keep long, expanded runs reachable.
    const chunk = 12;
    if (!embedded || entries.isEmpty) return panel(0, entries.length);
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        for (int start = 0; start < entries.length; start += chunk)
          panel(start, math.min(chunk, entries.length - start)),
      ],
    );
  }

  Duration _duration(TurnTrace trace, TraceSpan span) {
    final elapsed = (span.end ?? trace.start.add(widget.total)).difference(span.start);
    return elapsed.isNegative ? Duration.zero : elapsed;
  }

  Map<String, Object> _bar(TurnTrace trace, TraceSpan span) {
    final scale = math.max(1, widget.total.inMicroseconds);
    final duration = _duration(trace, span).inMicroseconds;
    final ttft = span.ttft;
    final color = switch (span.kind) {
      TraceKind.model => Theme.of(context).colorScheme.primary,
      TraceKind.approval || TraceKind.question => DshColors.of(context).warning,
      TraceKind.tool => toolBarColor(context, ToolGlyphs.toneFor(span.toolName ?? '')),
    };
    return {
      'start': (span.start.difference(trace.start).inMicroseconds / scale).clamp(0.0, 1.0),
      'length': (duration / scale).clamp(0.0, 1.0),
      if (ttft != null && duration > 0) 'head': (ttft.inMicroseconds / duration).clamp(0.0, 1.0),
      'open': span.open,
      'color': color.toARGB32(),
    };
  }

  _TraceEntry _step(TurnTrace trace, TraceSpan span, {bool child = false}) {
    final label = spanLabel(span, widget.tools[span.callId]);
    final duration = _duration(trace, span);
    final colors = Theme.of(context).colorScheme;
    final dsh = DshColors.of(context);
    final name = span.toolName ?? '';
    final (bg, fg) = switch (span.kind) {
      TraceKind.tool => dsh.tool(ToolGlyphs.toneFor(name)),
      TraceKind.approval || TraceKind.question => (dsh.warningContainer, dsh.onWarningContainer),
      TraceKind.model => (colors.primaryContainer, colors.onPrimaryContainer),
    };
    final icon = switch (span.kind) {
      TraceKind.tool => ToolGlyphs.iconFor(name),
      TraceKind.approval => AppIcons.approval,
      TraceKind.question => AppIcons.question,
      TraceKind.model => span.toolCalls == 0 && span.hasText ? AppIcons.chat : AppIcons.model,
    };
    final open = widget.onOpen;
    final title = maskSecrets(label.title);
    final detail = maskSecrets(label.detail);
    return (
      row: {
        'title': title,
        'detail': detail,
        'time': span.open ? formatClock(duration) : formatSpan(duration),
        'semantics': context.l10n.activityTraceSpanSemantics(title, detail, formatSpan(duration)),
        'icon': icon.codePoint,
        'iconBg': bg.toARGB32(),
        'iconFg': fg.toARGB32(),
        'code': label.detailIsCode,
        'failed': span.failed || (span.cutShort && span.kind == TraceKind.tool),
        'waiting': span.waiting,
        'group': false,
        'child': child,
        'expanded': false,
        'enabled': open != null,
        'bars': [_bar(trace, span)],
      },
      pick: open == null ? null : () => open(span),
    );
  }
}
