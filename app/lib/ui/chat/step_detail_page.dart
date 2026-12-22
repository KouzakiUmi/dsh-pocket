// Layer 3 of the run information: one step of a turn in full, a tool call's
// arguments and output, or a model request's timing and token use (the
// official trajectory inspector's content, laid out for a phone).

import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/chat_state.dart';
import '../../state/hosts_state.dart' show activeHostProvider;
import '../common/native_action_panel.dart' show nativeActionsProvider;
import '../common/native_panel_host.dart';
import '../common/tool_glyph.dart';
import '../theme/native_card_theme.dart';
import '../common/app_sheet.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'diff_page.dart';
import 'output_page.dart';
import 'render/ansi_text.dart';
import 'render/code_block.dart';
import 'render/diff_view.dart';
import 'run_info.dart';
import 'tool_view.dart';
import 'trajectory_sheet.dart' show SpanGlyph, measureSpans;
import 'turn_summary.dart';
import 'usage_sheet.dart' show formatTokens;
import 'widgets/live_clock.dart';
import '../common/brief_notice.dart';

part 'native_step_detail.dart';

/// 显示的输出上限;复制拿到的永远是全文。
const _maxShownChars = 60000;

/// 一步的全貌。模型请求按步号找,工具调用(和它的审批)按 callId 找。
class StepDetailPage extends ConsumerWidget {
  const StepDetailPage({
    super.key,
    required this.sessionId,
    required this.turn,
    required this.kind,
    this.step,
    this.callId,
    this.callSeq,
  });

  final String sessionId;
  final int turn;
  final TraceKind kind;
  final int? step;
  final String? callId;
  final int? callSeq;

  static Route<void> route({required String sessionId, required int turn, required TraceSpan span}) =>
      MaterialPageRoute<void>(
        builder: (_) => StepDetailPage(
          sessionId: sessionId,
          turn: turn,
          kind: span.kind == TraceKind.approval ? TraceKind.tool : span.kind,
          step: span.step,
          callId: span.callId,
          callSeq: span.kind == TraceKind.tool || span.kind == TraceKind.question ? span.seq : null,
        ),
      );

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final trace = ref.watch(chatProvider(sessionId).select((s) => s.turns.where((t) => t.turn == turn).lastOrNull));
    final skew = ref.watch(chatProvider(sessionId).select((s) => s.clockSkew));
    if (trace == null) {
      return _StepPage(title: l10n.activityStepTitle, missing: l10n.activityStepMissing);
    }
    if (kind == TraceKind.model) {
      final span = trace.spans.where((s) => s.kind == TraceKind.model && s.step == step).lastOrNull;
      if (span == null) {
        return _StepPage(title: l10n.activityStepTitle, missing: l10n.activityStepMissing);
      }
      final items = ref.watch(chatProvider(sessionId).select((s) => s.items));
      final reply = items.whereType<AssistantChatItem>().where((a) => a.seq == span.seq).firstOrNull;
      return _ModelStep(
        sessionId: sessionId,
        trace: trace,
        span: span,
        reply: reply,
        tools: TurnTools(items).forTurn(trace),
        skew: skew,
      );
    }
    final spans = trace.spans.where((s) => callId != null && s.callId == callId && (step == null || s.step == step));
    final work = spans.where((s) => s.kind != TraceKind.approval && (callSeq == null || s.seq == callSeq)).lastOrNull;
    final wait = spans.where((s) => s.kind == TraceKind.approval).lastOrNull;
    final anchor = work ?? (callSeq == null ? wait : null);
    if (anchor == null) {
      return _StepPage(title: l10n.activityStepTitle, missing: l10n.activityStepMissing);
    }
    // Some providers reuse call IDs. Only a matching dispatch can supply
    // this step's output. Older transcripts may not record a dispatch seq.
    final item = ref.watch(
      chatProvider(sessionId).select(
        (s) => s.items.reversed
            .whereType<ToolChatItem>()
            .where((t) => t.callId == callId && (t.callSeq == null || t.callSeq == work?.seq))
            .firstOrNull,
      ),
    );
    return _ToolStep(trace: trace, work: work, wait: wait, item: item, span: anchor, skew: skew);
  }
}

class _Missing extends StatelessWidget {
  const _Missing();

  @override
  Widget build(BuildContext context) => SliverToBoxAdapter(
    child: Padding(
      padding: const EdgeInsets.symmetric(horizontal: 24),
      child: Text(
        context.l10n.activityStepMissing,
        style: Theme.of(context).textTheme.bodyMedium?.copyWith(color: DshColors.of(context).textTertiary),
      ),
    ),
  );
}

// -----------------------------------------------------------------------------
// 工具调用

class _ToolStep extends StatelessWidget {
  const _ToolStep({required this.trace, required this.span, required this.skew, this.work, this.wait, this.item});

  final TurnTrace trace;
  final TraceSpan span;
  final TraceSpan? work;
  final TraceSpan? wait;
  final ToolChatItem? item;
  final Duration skew;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final view = viewOfSpan(span, item);
    final tool = view.item;
    final title = span.kind == TraceKind.question ? l10n.activityStepQuestion : view.verb;
    final status = switch (tool.status) {
      _ when view.phoneResult != null => (
        view.phoneResult!.word,
        view.phoneResult!.isFault ? dsh.danger : dsh.textTertiary,
      ),
      ToolStatus.succeeded when view.searchIncomplete => (l10n.activityStepIncomplete, dsh.warning),
      ToolStatus.succeeded => (l10n.activityStepSuccess, dsh.success),
      ToolStatus.failed when view.sandboxBlocked => (l10n.activityStepNeedsPermission, dsh.textTertiary),
      ToolStatus.failed => (l10n.commonFailed, dsh.danger),
      ToolStatus.denied => (l10n.commonDeclined, dsh.warning),
      ToolStatus.cancelled => (l10n.commonCancelled, dsh.textTertiary),
      ToolStatus.awaitingApproval => (l10n.commonWaitingApproval, dsh.warning),
      ToolStatus.streaming || ToolStatus.running => (l10n.commonInProgress, theme.colorScheme.primary),
    };
    final outcome = wait?.outcome;
    final facts = <(String, _Fact)>[
      (l10n.activityTools, _Fact(tool.name, mono: true)),
      (l10n.commonStatus, _Fact(status.$1, color: status.$2)),
      if (span.dispatched ?? span.start case final at) (l10n.activityStepDispatched, _Fact(clockTime(at))),
      if (wait case final w?)
        (
          w.open ? l10n.commonWaitingApproval : l10n.activityWaitingApproval,
          _Fact.elapsed(w, suffix: outcome == null ? '' : ' · ${approvalLabel(outcome)}', warn: true),
        ),
      if (work case final w?)
        (
          span.kind == TraceKind.question ? l10n.commonWaitingAnswer : l10n.activityStepExecution,
          _Fact.elapsed(w, warn: span.kind == TraceKind.question),
        ),
      (l10n.activityStepLocation, _Fact(l10n.activityStepPosition(trace.turn, span.step))),
    ];

    return _StepPage(
      title: title,
      subtitle: view.summary.isEmpty ? null : view.summary,
      subtitleMono: view.summaryIsCode,
      glyph: span,
      skew: skew,
      sections: [_StepFacts(facts), ..._toolBody(context, view)],
    );
  }

  Iterable<_StepText> _toolBody(BuildContext context, ToolView view) sync* {
    final l = context.l10n;
    final tool = view.item;
    final args = tool.arguments.trim();
    if (args.isNotEmpty && args != '{}') {
      yield _StepText(l.activityStepArguments, prettyJson(tool.arguments));
    }
    if (tool.status == ToolStatus.succeeded) {
      if (view.diff case final lines? when lines.isNotEmpty) {
        final change = fileChangesOf([tool]).firstOrNull;
        yield _StepText(
          l.activityStepChanges,
          change?.patch ?? lines.map((line) => line.text).join('\n'),
          diff: lines,
          change: change,
        );
      } else if (view.readWindow case final window?) {
        yield _StepText(l.activityStepReadContent, window.code, firstLine: window.firstLine, language: window.language);
      } else if (view.writtenContent case final content? when content.isNotEmpty) {
        yield _StepText(
          l.activityStepWrittenContent,
          content,
          firstLine: 1,
          language: view.path == null ? null : languageForPath(view.path!),
        );
      }
    }
    final result = view.shownResultText.trimRight();
    if (result.isNotEmpty) {
      // Phone tools may report an outcome without a fault.
      final fault = tool.status == ToolStatus.failed && (view.phoneResult?.isFault ?? true);
      yield _StepText(
        fault
            ? l.activityStepError
            : view.isTerminal
            ? l.activityOutput
            : l.activityStepResult,
        result,
        ansi: true,
        color: fault && !view.sandboxBlocked ? DshColors.of(context).danger : null,
      );
    } else if (tool.failure case final failure?) {
      yield _StepText(
        l.activityStepError,
        '${failure.name} · ${failure.code}${failure.reason == null ? '' : '\n${failure.reason}'}',
        copy: failure.reason ?? failure.code,
        color: DshColors.of(context).danger,
      );
    } else if (!view.isActive) {
      yield _StepText(
        l.activityStepResult,
        tool.status == ToolStatus.denied ? l.activityStepDeclined : l.activityStepNoOutput,
        notice: true,
        color: DshColors.of(context).textTertiary,
      );
    }
  }
}

// -----------------------------------------------------------------------------
// 模型请求

class _ModelStep extends StatelessWidget {
  const _ModelStep({
    required this.sessionId,
    required this.trace,
    required this.span,
    required this.tools,
    required this.skew,
    this.reply,
  });

  final String sessionId;
  final TurnTrace trace;
  final TraceSpan span;
  final AssistantChatItem? reply;
  final Map<String, ToolChatItem> tools;
  final Duration skew;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final label = spanLabel(span);
    final usage = span.usage;
    final speed = span.tokensPerSecond;
    final timing = <(String, _Fact)>[
      (l10n.activityStepStart, _Fact(clockTime(span.start))),
      (l10n.activityDuration, _Fact.elapsed(span)),
      if (span.ttft case final t?) (l10n.activityFirstToken, _Fact.measure(formatSpan(t))),
      if (!span.open)
        if (span.decoding case final d?) (l10n.activityStepGeneration, _Fact.measure(formatSpan(d))),
      if (speed != null)
        (l10n.activityStepSpeed, _Fact.measure(l10n.activityStepTokenSpeed(speed.toStringAsFixed(speed < 10 ? 1 : 0)))),
      if (span.retries > 0)
        (
          l10n.commonRetry,
          _Fact(
            [l10n.activityStepRetryCount(span.retries), ...span.retryFailures.take(2)].join(' · '),
            color: dsh.warning,
          ),
        ),
      if (span.model case final model?) (l10n.activityModel, _Fact(model, mono: true)),
      (l10n.activityStepLocation, _Fact(l10n.activityStepPosition(trace.turn, span.step))),
    ];

    final sections = <_StepSection>[_StepFacts(timing, title: l10n.activityStepTiming)];
    if (usage != null) {
      final input = usage.inputTokens + (usage.cacheReadTokens ?? 0) + (usage.cacheWriteTokens ?? 0);
      final reasoning = usage.reasoningTokens;
      sections.add(
        _StepFacts([
          (l10n.activityInput, _Fact.measure(formatTokens(input))),
          (l10n.activityStepCacheHit, _Fact.measure(formatTokens(usage.cacheReadTokens ?? 0))),
          (l10n.activityStepCacheMiss, _Fact.measure(formatTokens(usage.inputTokens))),
          if ((usage.cacheWriteTokens ?? 0) > 0)
            (l10n.activityStepCacheWrite, _Fact.measure(formatTokens(usage.cacheWriteTokens!))),
          (l10n.activityOutput, _Fact.measure(formatTokens(usage.outputTokens))),
          if (reasoning != null && reasoning > 0) ...[
            (l10n.activityStepReasoning, _Fact.measure(formatTokens(reasoning))),
            (l10n.activityStepAnswer, _Fact.measure(formatTokens((usage.outputTokens - reasoning).clamp(0, 1 << 31)))),
          ],
        ], title: l10n.activityUsage),
      );
    }
    final reasoningText = reply?.reasoning.trim() ?? '';
    if (reasoningText.isNotEmpty) {
      sections.add(
        _StepText(l10n.activityStepThinking, reasoningText, prose: true, color: theme.colorScheme.onSurfaceVariant),
      );
    }
    final text = reply?.text.trim() ?? '';
    if (text.isNotEmpty) {
      sections.add(_StepText(span.toolCalls > 0 ? l10n.activityStepExplanation : l10n.commonReply, text, prose: true));
    }
    final calls = [
      for (final s in trace.spans)
        if (s.step == span.step && s.kind != TraceKind.model && s.kind != TraceKind.approval) s,
    ];
    if (calls.isNotEmpty) {
      sections.add(
        _StepCalls(
          calls,
          tools,
          (call) =>
              Navigator.of(context).push(StepDetailPage.route(sessionId: sessionId, turn: trace.turn, span: call)),
        ),
      );
    }

    return _StepPage(
      title: label.title,
      subtitle: span.open
          ? l10n.activityStepProcessing
          : (label.detail.isEmpty ? l10n.activityStepModelRequest : l10n.activityStepModelRequestDetail(label.detail)),
      skew: skew,
      sections: sections,
    );
  }
}

class _CallRow extends StatelessWidget {
  const _CallRow({required this.span, required this.onTap, this.tool});

  final TraceSpan span;
  final ToolChatItem? tool;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final label = spanLabel(span, tool);
    return InkWell(
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 12, 12, 12),
        child: Row(
          children: [
            SpanGlyph(span: span, size: 24),
            const SizedBox(width: 8),
            Text(label.title, style: theme.textTheme.bodyMedium),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                label.detail,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: label.detailIsCode
                    ? AppType.mono(size: 12, color: dsh.textTertiary, height: 1.3)
                    : theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
              ),
            ),
            if (span.duration case final d?) ...[
              const SizedBox(width: 8),
              Text(
                formatSpan(d),
                style: AppType.tabular(
                  theme.textTheme.labelSmall!.copyWith(fontSize: 12, color: theme.colorScheme.onSurfaceVariant),
                ),
              ),
            ],
            Icon(AppIcons.disclosure, size: 18, color: dsh.textTertiary),
          ],
        ),
      ),
    );
  }
}

// -----------------------------------------------------------------------------
// 共用件

/// `15:20:31`(本地时间)。
String clockTime(DateTime t) {
  final local = t.toLocal();
  String two(int n) => n.toString().padLeft(2, '0');
  return '${two(local.hour)}:${two(local.minute)}:${two(local.second)}';
}

/// 审批答复的人话。
String approvalLabel(ApprovalOutcome outcome) => switch (outcome) {
  ApprovalOutcome.allowedOnce => appL10n.activityApprovalAllowed,
  ApprovalOutcome.rejected => appL10n.commonDeclined,
  ApprovalOutcome.cancelled => appL10n.commonCancelled,
  ApprovalOutcome.unavailable => appL10n.activityApprovalUnanswered,
  ApprovalOutcome.unknown => appL10n.activityApprovalAnswered,
};

/// JSON 原文缩进排好;不是 JSON 时原样。
String prettyJson(String raw) {
  try {
    return const JsonEncoder.withIndent('  ').convert(jsonDecode(raw));
  } on FormatException {
    return raw;
  }
}

TextStyle? _value(BuildContext context, [Color? color]) => AppType.tabular(
  Theme.of(context).textTheme.bodyMedium!.copyWith(color: color ?? Theme.of(context).colorScheme.onSurface),
);

/// 度量值(时长、token 数、速度):数字等宽,单位小一号、次级色。
Widget _measure(BuildContext context, String text) => Text.rich(
  TextSpan(children: measureSpans(text, _value(context)!, unitColor: Theme.of(context).colorScheme.onSurfaceVariant)),
);

Widget _mono(BuildContext context, String text) => SelectableText(
  text,
  style: AppType.mono(
    size: 13,
    color: Theme.of(context).colorScheme.onSurface,
    // 与左边标签(bodyMedium 14 / 1.55)同一个行高,首行文字对齐。
    height: 14 * 1.55 / 13,
  ),
);

/// 被 [_wellText] 截断的一段,在段头给一个进全文页的入口;没截断就没有。
(String, VoidCallback)? _viewAll(BuildContext context, String title, String text, {bool ansi = false, Color? color}) {
  if (text.length <= _maxShownChars) return null;
  return (
    context.l10n.chatOutputViewAll,
    () => Navigator.of(context).push(OutputPage.route(context, title: title, text: text, ansi: ansi, color: color)),
  );
}

Widget _wellText(BuildContext context, String text, {bool ansi = false, Color? color}) {
  final dsh = DshColors.of(context);
  final shown = _preview(context, text);
  final style = AppType.mono(size: 12.5, color: color ?? dsh.codeWellFg, height: 1.55);
  return Padding(
    padding: const EdgeInsets.fromLTRB(16, 4, 16, 16),
    child: SizedBox(
      width: double.infinity,
      child: ansi ? AnsiText(text: shown, style: style) : SelectableText(shown, style: style),
    ),
  );
}

/// 进行中的段落走秒,结束的写死。
class _Elapsed extends StatelessWidget {
  const _Elapsed({required this.span, required this.skew, this.suffix = '', this.warn = false});

  final TraceSpan span;
  final Duration skew;
  final String suffix;
  final bool warn;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final color = warn ? DshColors.of(context).warning : null;
    final duration = span.duration;
    if (duration != null) {
      return Text.rich(
        TextSpan(
          children: [
            ...measureSpans(formatSpan(duration), _value(context, color)!),
            if (suffix.isNotEmpty) TextSpan(text: suffix),
          ],
        ),
        style: _value(context, color),
      );
    }
    return LiveElapsed(
      since: span.start,
      skew: skew,
      builder: (context, elapsed) =>
          Text(l10n.activityStepLiveElapsed(formatClock(elapsed!), suffix), style: _value(context, color)),
    );
  }
}

/// 一组"名称 — 值"的事实,一块玻璃卡。
class FactsCard extends StatelessWidget {
  const FactsCard({super.key, required this.facts, this.title});

  final List<(String, Widget)> facts;
  final String? title;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    return SheetGroup(
      title: title,
      margin: const EdgeInsets.symmetric(horizontal: AppSpace.gutter),
      children: [
        for (final (label, value) in facts)
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // A leading space marks a part of the row above: indented,
                // quieter.
                if (label.startsWith(' ')) const SizedBox(width: 16),
                SizedBox(
                  width: label.startsWith(' ') ? 64 : 80,
                  child: Text(
                    label.trimLeft(),
                    style: theme.textTheme.bodyMedium?.copyWith(
                      color: label.startsWith(' ') ? dsh.textTertiary : theme.colorScheme.onSurfaceVariant,
                    ),
                  ),
                ),
                Expanded(child: value),
              ],
            ),
          ),
      ],
    );
  }
}

/// 带标题、复制键的一块代码井(参数、输出、diff)。[prose] 时铺成普通卡片。
class CodeSection extends StatelessWidget {
  const CodeSection({
    super.key,
    required this.title,
    required this.child,
    this.copyText,
    this.action,
    this.prose = false,
  });

  final String title;
  final Widget child;
  final String? copyText;
  final (String, VoidCallback)? action;
  final bool prose;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final dsh = DshColors.of(context);
    final header = Padding(
      padding: const EdgeInsets.fromLTRB(16, 4, 4, 0),
      child: Row(
        children: [
          Expanded(
            child: Text(title, style: AppType.eyebrow(color: dsh.textTertiary).copyWith(fontSize: 11)),
          ),
          if (action case (final label, final onTap)) TextButton(onPressed: onTap, child: Text(label)),
          if (copyText case final text?)
            IconButton(
              tooltip: l10n.activityStepCopySection(title),
              iconSize: 18,
              style: IconButton.styleFrom(minimumSize: const Size(40, 40), foregroundColor: dsh.textTertiary),
              onPressed: () => _copySection(context, title, text),
              icon: const Icon(AppIcons.copy),
            ),
        ],
      ),
    );
    final body = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [header, child],
    );
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: AppSpace.gutter),
      child: prose
          ? GlassSurface(tier: GlassTier.card, borderRadius: AppShape.radiusLg, child: body)
          : DecoratedBox(
              // 与上面的事实卡同一圆角(20):整页的块是一家。
              decoration: ShapeDecoration(
                color: dsh.codeWellBg,
                shape: RoundedSuperellipseBorder(
                  borderRadius: AppShape.radiusLg,
                  side: BorderSide(color: dsh.codeWellBorder, width: 0.5),
                ),
              ),
              child: Squircle.clip(radius: AppShape.lg, child: body),
            ),
    );
  }
}

// Project facts and sections once. Both renderers share the labels, actions,
// full copy source and the distinction between an empty result and an error.
class _Fact {
  const _Fact(this.value, {this.mono = false, this.color}) : measure = false, clock = null, warn = false;
  const _Fact.measure(this.value) : measure = true, mono = false, color = null, clock = null, warn = false;
  const _Fact.elapsed(this.clock, {String suffix = '', this.warn = false})
    : value = suffix,
      measure = false,
      mono = false,
      color = null;
  final String value;
  final bool mono;
  final Color? color;
  final bool measure;
  final TraceSpan? clock;
  final bool warn;

  Widget widget(BuildContext context, Duration skew) {
    if (clock case final span?) return _Elapsed(span: span, skew: skew, suffix: value, warn: warn);
    if (mono) return _mono(context, value);
    if (measure) return _measure(context, value);
    return Text(value, style: _value(context, color));
  }

  String display(L10n l, Duration skew) {
    final span = clock;
    if (span == null) return value;
    if (span.duration case final d?) return '${formatSpan(d)}$value';
    return l.activityStepLiveElapsed(formatClock(LiveElapsed.elapsedSince(span.start, skew)), value);
  }
}

sealed class _StepSection {
  Widget widget(BuildContext context, Duration skew);
}

class _StepFacts extends _StepSection {
  _StepFacts(this.rows, {this.title});
  final String? title;
  final List<(String, _Fact)> rows;

  @override
  Widget widget(BuildContext context, Duration skew) =>
      FactsCard(title: title, facts: [for (final (label, fact) in rows) (label, fact.widget(context, skew))]);
}

class _StepCalls extends _StepSection {
  _StepCalls(this.calls, this.tools, this.open);
  final List<TraceSpan> calls;
  final Map<String, ToolChatItem> tools;
  final ValueChanged<TraceSpan> open;

  @override
  Widget widget(BuildContext context, Duration skew) => SheetGroup(
    title: context.l10n.activityStepToolCalls,
    margin: const EdgeInsets.symmetric(horizontal: AppSpace.gutter),
    children: [for (final call in calls) _CallRow(span: call, tool: tools[call.callId], onTap: () => open(call))],
  );
}

String _preview(BuildContext context, String source, {bool prose = false}) {
  if (source.length <= _maxShownChars) return source;
  var end = _maxShownChars;
  if ((source.codeUnitAt(end - 1) & 0xfc00) == 0xd800) end--;
  final text = source.substring(0, end);
  return prose ? '$text\n…' : context.l10n.activityStepTruncated(text, _maxShownChars ~/ 1000);
}

class _StepText extends _StepSection {
  _StepText(
    this.title,
    this.text, {
    this.color,
    this.prose = false,
    this.notice = false,
    this.ansi = false,
    this.firstLine,
    this.language,
    this.diff,
    this.change,
    String? copy,
  }) : copyText = notice ? null : copy ?? text;

  final String title;
  final String text;
  final String? copyText;
  final Color? color;
  final bool prose, notice, ansi;
  final int? firstLine;
  final String? language;
  final List<DiffLine>? diff;
  final FileChange? change;

  (String, VoidCallback)? action(BuildContext context) {
    if (change case final file?) {
      return (context.l10n.activityStepFullScreen, () => Navigator.of(context).push(ChangeDiffPage.route([file])));
    }
    return _viewAll(context, title, text, ansi: ansi, color: color);
  }

  @override
  Widget widget(BuildContext context, Duration skew) {
    final theme = Theme.of(context);
    final Widget child;
    if (diff case final lines?) {
      child = DiffView(lines: lines, embedded: true);
    } else if (firstLine case final first?) {
      child = CodeBlock(code: text, language: language, showLineNumbers: true, firstLineNumber: first, embedded: true);
    } else if (notice) {
      child = Padding(
        padding: const EdgeInsets.fromLTRB(14, 10, 14, 12),
        child: Text(text, style: theme.textTheme.bodySmall?.copyWith(color: color)),
      );
    } else if (prose) {
      child = Padding(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 16),
        child: SelectableText(
          _preview(context, text, prose: true),
          style: theme.textTheme.bodyMedium?.copyWith(color: color ?? theme.colorScheme.onSurface, height: 1.6),
        ),
      );
    } else {
      child = _wellText(context, text, ansi: ansi, color: color);
    }
    return CodeSection(title: title, copyText: copyText, action: action(context), prose: prose, child: child);
  }
}

class _StepPage extends ConsumerWidget {
  const _StepPage({
    required this.title,
    this.subtitle,
    this.subtitleMono = false,
    this.glyph,
    this.missing,
    this.skew = Duration.zero,
    this.sections = const [],
  });
  final String title;
  final String? subtitle, missing;
  final bool subtitleMono;
  final TraceSpan? glyph;
  final Duration skew;
  final List<_StepSection> sections;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (ref.watch(nativeActionsProvider)) {
      return _NativeStepDetail(key: ValueKey(ref.watch(activeHostProvider)), page: this);
    }
    if (missing != null) return AppPage(title: title, slivers: const [_Missing()]);
    final theme = Theme.of(context);
    final muted = theme.colorScheme.onSurfaceVariant;
    return AppPage(
      title: title,
      subtitle: subtitle == null
          ? null
          : glyph == null
          ? Text(subtitle!, style: theme.textTheme.bodyMedium?.copyWith(color: muted))
          : Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SpanGlyph(span: glyph!, size: 20),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    subtitle!,
                    maxLines: 3,
                    overflow: TextOverflow.ellipsis,
                    style: subtitleMono ? AppType.mono(size: 13, color: muted, height: 1.45) : null,
                  ),
                ),
              ],
            ),
      slivers: [
        SliverList.list(
          children: [
            for (final (i, section) in sections.indexed) ...[
              if (i > 0) const SizedBox(height: 12),
              section.widget(context, skew),
            ],
          ],
        ),
      ],
    );
  }
}

Future<void> _copySection(BuildContext context, String title, String text) async {
  final messenger = ScaffoldMessenger.maybeOf(context);
  final notice = context.l10n.activityStepCopiedSection(title);
  Feel.tap();
  await Clipboard.setData(ClipboardData(text: text));
  if (messenger != null && messenger.mounted) messenger.showBriefNotice(notice);
}
