part of 'step_detail_page.dart';

/// The Android view only gets visible data and section indices. Original
/// outputs, patch targets and tool identities stay with the owning route.
class _NativeStepDetail extends ConsumerStatefulWidget {
  const _NativeStepDetail({required super.key, required this.page});
  final _StepPage page;

  @override
  ConsumerState<_NativeStepDetail> createState() => _NativeStepDetailState();
}

class _NativeStepDetailState extends ConsumerState<_NativeStepDetail> {
  int _revision = 0;
  bool _opening = false;

  @override
  Widget build(BuildContext context) {
    final page = widget.page;
    final host = ref.watch(activeHostProvider);
    final l = context.l10n;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dsh = DshColors.of(context);
    final sections = page.sections;
    // Only clocks are recomputed each second, never syntax highlighting.
    final projected = [
      for (final section in sections)
        switch (section) {
          _StepFacts() => null,
          _StepText() => _textSection(context, section),
          _StepCalls() => {
            'kind': 'calls',
            'title': l.activityStepToolCalls,
            'rows': [for (final span in section.calls) _callRow(context, span, section.tools[span.callId])],
          },
        },
    ];
    final ticking = sections
        .whereType<_StepFacts>()
        .expand((s) => s.rows)
        .map((row) => row.$2.clock)
        .whereType<TraceSpan>()
        .where((span) => span.open)
        .firstOrNull;
    final base = {
      'title': page.title,
      'subtitle': ?page.subtitle,
      'subtitleMono': page.subtitleMono,
      'missing': ?page.missing,
      'backLabel': l.commonBack,
      'backIcon': AppIcons.back.codePoint,
      'nextIcon': AppIcons.disclosure.codePoint,
      'copyIcon': AppIcons.copy.codePoint,
      'fg': colors.onSurface.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
      'wellBg': dsh.codeWellBg.toARGB32(),
      'wellFg': dsh.codeWellFg.toARGB32(),
      'wellBorder': dsh.codeWellBorder.toARGB32(),
      'ansi16': [for (final color in dsh.ansi) color.toARGB32()],
      ...nativeCardFields(context, colors.surfaceContainerLow),
    };

    Widget panel() {
      final revision = ++_revision;
      return NativePanelHost(
        viewType: 'dsh/native/step_detail',
        retryKey: const ValueKey('step-detail-retry'),
        eagerGestures: true,
        onCancel: () => Navigator.of(context).maybePop(),
        model: {
          ...base,
          'revision': revision,
          'sections': [
            for (final (i, section) in sections.indexed)
              if (section is _StepFacts)
                {
                  'kind': 'facts',
                  'title': ?section.title,
                  'rows': [
                    for (final (label, fact) in section.rows)
                      {
                        'label': label,
                        'value': fact.display(l, page.skew),
                        'mono': fact.mono,
                        'color': ?(fact.warn ? dsh.warning : fact.color)?.toARGB32(),
                      },
                  ],
                }
              else
                projected[i]!,
          ],
        },
        onAction: (call) async {
          if (!mounted || revision != _revision || _opening) return;
          final args = call.arguments;
          if (args is! Map || args['revision'] is! int || args['revision'] != revision) return;
          if (call.method == 'back') {
            await Navigator.of(context).maybePop();
            return;
          }
          if (ref.read(activeHostProvider) != host) return;
          final i = args['section'];
          if (i is! int || i < 0 || i >= sections.length) return;
          final section = sections[i];
          if (call.method == 'copy' && section is _StepText && section.copyText != null) {
            await _copySection(context, section.title, section.copyText!);
            return;
          }
          // Guard a double tap even before the next route has appeared.
          final index = args['index'];
          final VoidCallback? open;
          if (call.method == 'call' &&
              section is _StepCalls &&
              index is int &&
              index >= 0 &&
              index < section.calls.length) {
            open = () => section.open(section.calls[index]);
          } else if (call.method == 'open' && section is _StepText) {
            open = section.action(context)?.$2;
          } else {
            return;
          }
          if (open == null) return;
          _opening = true;
          try {
            open();
          } finally {
            WidgetsBinding.instance.addPostFrameCallback((_) => _opening = false);
            WidgetsBinding.instance.ensureVisualUpdate();
          }
        },
      );
    }

    return AnnotatedRegion<SystemUiOverlayStyle>(
      value: dshSystemOverlay(theme.brightness),
      child: AppBackdrop(
        child: Scaffold(
          backgroundColor: Colors.transparent,
          body: SafeArea(
            child: LiveElapsed(since: ticking?.start, skew: page.skew, builder: (_, _) => panel()),
          ),
        ),
      ),
    );
  }
}

Map<String, Object> _callRow(BuildContext context, TraceSpan span, ToolChatItem? tool) {
  final label = spanLabel(span, tool);
  final dsh = DshColors.of(context);
  final name = span.toolName ?? '';
  final question = span.kind == TraceKind.question;
  final (bg, fg) = question ? (dsh.warningContainer, dsh.onWarningContainer) : dsh.tool(ToolGlyphs.toneFor(name));
  return {
    'label': label.title,
    'detail': label.detail,
    'time': span.duration == null ? '' : formatSpan(span.duration!),
    'mono': label.detailIsCode,
    'icon': (question ? AppIcons.question : ToolGlyphs.iconFor(name)).codePoint,
    'iconFg': fg.toARGB32(),
    'iconBg': bg.toARGB32(),
  };
}

Map<String, Object> _textSection(BuildContext context, _StepText section) {
  final spans = <Map<String, Object>>[];
  final dsh = DshColors.of(context);
  final theme = Theme.of(context);
  final preview = _preview(context, section.text, prose: section.prose);
  final shown = StringBuffer();
  void append(String text, Color fg, {Color? bg, bool bold = false, bool italic = false}) {
    if (text.isEmpty) return;
    final start = shown.length;
    shown.write(text);
    spans.add({
      'start': start,
      'end': shown.length,
      'color': fg.toARGB32(),
      'bg': ?bg?.toARGB32(),
      if (bold) 'bold': true,
      if (italic) 'italic': true,
    });
  }

  if (section.diff case final lines?) {
    for (final line in lines) {
      if (shown.isNotEmpty) shown.writeln();
      if (shown.length >= _maxShownChars) {
        shown.write('…');
        break;
      }
      final (fg, bg) = switch (line.kind) {
        DiffLineKind.add => (dsh.diffAddFg, dsh.diffAddBg),
        DiffLineKind.del => (dsh.diffDelFg, dsh.diffDelBg),
        DiffLineKind.hunk => (dsh.diffHunkFg, dsh.codeWellHeader),
        DiffLineKind.meta => (theme.colorScheme.onSurfaceVariant, null),
        DiffLineKind.context => (dsh.codeWellFg, null),
      };
      append(_preview(context, line.text), fg, bg: bg);
    }
  } else if (section.firstLine case final first?) {
    final syntax = DshThemeStyle.of(context).syntax;
    final code = highlightCode(
      preview,
      section.language,
      theme.brightness,
      accent: DshSurfaces.of(context).accent,
      syntax: syntax,
    );
    var line = first;
    var startOfLine = true;
    void visit(TextSpan span, TextStyle parent) {
      final style = parent.merge(span.style);
      final text = span.text ?? '';
      for (var i = 0; i < text.length;) {
        if (startOfLine) append('${line++}  ', theme.colorScheme.onSurfaceVariant);
        final newline = text.indexOf('\n', i);
        final end = newline < 0 ? text.length : newline + 1;
        append(
          text.substring(i, end),
          style.color ?? dsh.codeWellFg,
          bold: (style.fontWeight?.value ?? 0) >= FontWeight.w600.value,
          italic: style.fontStyle == FontStyle.italic,
        );
        i = end;
        startOfLine = newline >= 0;
      }
      for (final child in span.children ?? const <InlineSpan>[]) {
        if (child is TextSpan) visit(child, style);
      }
    }

    visit(code, const TextStyle());
  } else {
    shown.write(preview);
  }
  return {
    'kind': 'text',
    'title': section.title,
    'text': shown.toString(),
    'prose': section.prose || section.notice,
    'ansi': section.ansi,
    'color': ?section.color?.toARGB32(),
    if (section.copyText != null) 'copyLabel': context.l10n.activityStepCopySection(section.title),
    'openLabel': ?section.action(context)?.$1,
    if (spans.isNotEmpty) 'spans': spans,
  };
}
