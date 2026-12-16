// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../../common/expand_reveal.dart';
import '../../common/pressable.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../render/markdown_body.dart';
import 'chat_card.dart';
import 'live_clock.dart';
import 'schedule_question_body.dart';

typedef QuestionResponder = Future<void> Function(UserQuestionRequest request, List<QuestionAnswer> answers);

/// 提问卡(`ask_user_question`):[ChatCard] 的「提问」语气,与审批卡同一套
/// 解剖;选项是可选中的行(按下缩放),底部一个通栏的「提交」;能拒绝时
/// 与「不回答」左右成对,同审批卡。
class QuestionCard extends StatefulWidget {
  const QuestionCard({super.key, required this.request, required this.onAnswer, this.onReject, this.onHold, this.watchTimeout});

  final UserQuestionRequest request;
  final QuestionResponder onAnswer;

  /// Editing gesture (selecting, typing, tapping the pause button) that asks
  /// the Host to stop the blocking deadline; resolves true only when the
  /// Host confirmed the hold.
  final Future<bool> Function()? onHold;
  final Stream<Duration?> Function()? watchTimeout;

  /// Explicitly settle the Host request; never just hide an unanswered card.
  final Future<void> Function(UserQuestionRequest request)? onReject;

  @override
  State<QuestionCard> createState() => _QuestionCardState();
}

class _QuestionCardState extends State<QuestionCard> {
  StreamSubscription<Duration?>? _timeoutSub;

  /// The countdown as last broadcast: (when the frame arrived, remaining).
  /// An observed deadline never moves, so a lost stream keeps it ticking on
  /// the device clock instead of dropping the pause button.
  (DateTime, Duration)? _deadline;

  /// The Host confirmed a hold; the countdown is over for good.
  bool _held = false;

  /// A hold RPC is in flight; the next failure re-arms the next edit gesture.
  bool _holding = false;
  late final List<Set<int>> _picked = [for (final _ in widget.request.questions) <int>{}];
  late final List<TextEditingController> _custom = [for (final _ in widget.request.questions) TextEditingController()];
  late final List<bool> _customOpen = [for (final q in widget.request.questions) q.options.isEmpty];
  bool _sending = false;

  /// The in-flight action is the decline (its button shows the spinner).
  bool _declining = false;

  /// 选到一半滚出屏幕、切去别的对话再回来,选择和自填都还在:草稿记在
  /// 所在路由的 [PageStorage] 里。
  String get _draftId => 'question-${widget.request.eventId}';

  @override
  void initState() {
    super.initState();
    final watch = widget.watchTimeout;
    if (watch != null) {
      try {
        _timeoutSub = watch().listen(
          (remaining) {
            // A null frame means another client already stopped the deadline.
            if (!mounted || _held) return;
            setState(() {
              _held = remaining == null;
              _deadline = remaining == null ? null : (runClock(), remaining);
            });
          },
          // A failed stream can no longer broadcast a hold; keep the last
          // deadline. The observer does not reopen after a normal end.
          onError: (Object _) {},
          cancelOnError: true,
          onDone: () {
            // The one-shot deadline is over (it elapsed or the question is
            // settling); only errors keep the last frame.
            if (!mounted || _held) return;
            setState(() => _deadline = null);
          },
        );
      } on Object {
        // No observer, no countdown: the question itself still answers.
      }
    }
    final draft = PageStorage.maybeOf(context)?.readState(context, identifier: _draftId);
    if (draft case (List<Set<int>> picked, List<String> texts, List<bool> open)) {
      for (var i = 0; i < _picked.length; i++) {
        // 带补充条件的旧草稿不能去掉文字后直接当成授权选择。
        if (_isScheduleAuthorization(i) && open[i] && texts[i].trim().isNotEmpty) continue;
        _picked[i].addAll(picked[i]);
        _custom[i].text = texts[i];
        _customOpen[i] = open[i];
      }
    }
  }

  void _saveDraft() {
    unawaited(_holdTimeout());
    PageStorage.maybeOf(context)?.writeState(context, (
      [
        for (final picked in _picked) {...picked},
      ],
      [for (final controller in _custom) controller.text],
      [..._customOpen],
    ), identifier: _draftId);
  }

  /// One in-flight hold at a time. A confirmation stops the countdown on
  /// this card at once (the stream may be gone and unable to broadcast it);
  /// a failure leaves the deadline running and the next gesture retries.
  Future<bool> _holdTimeout() async {
    final onHold = widget.onHold;
    if (onHold == null || _held || _holding) return _held;
    _holding = true;
    var confirmed = false;
    try {
      confirmed = await onHold();
    } on Object {
      // A failed hold settles nothing; the countdown keeps its deadline.
    }
    _holding = false;
    if (confirmed && mounted && !_held) {
      setState(() {
        _held = true;
        _deadline = null;
      });
    }
    return confirmed;
  }

  @override
  void dispose() {
    unawaited(_timeoutSub?.cancel());
    _timeoutSub = null;
    for (final c in _custom) {
      c.dispose();
    }
    super.dispose();
  }

  bool _isScheduleAuthorization(int i) =>
      widget.request.raw['purpose'] == 'schedule-authorization' &&
      widget.request.questions[i].id.startsWith('dsh-go-schedule-authorization-');

  // 计划授权只接受明确选择;即使草稿里有自填内容,也不能让它启用提交或随选择发出。
  bool _customActive(int i) => _customOpen[i] && !_isScheduleAuthorization(i);

  String? _customAnswer(int i) {
    if (!_customActive(i)) return null;
    final text = _custom[i].text.trim();
    return text.isEmpty ? null : text;
  }

  /// 每题都要有答案(选项或自填)才能提交。
  bool get _complete {
    for (var i = 0; i < widget.request.questions.length; i++) {
      if (_picked[i].isEmpty && _customAnswer(i) == null) return false;
    }
    return true;
  }

  void _toggle(int q, int option, bool multi) {
    setState(() {
      final picked = _picked[q];
      if (multi) {
        picked.contains(option) ? picked.remove(option) : picked.add(option);
      } else {
        picked
          ..clear()
          ..add(option);
      }
    });
    _saveDraft();
  }

  Future<void> _submit() async {
    if (!_complete || _sending) return;
    setState(() => _sending = true);
    final questions = widget.request.questions;
    final answers = [
      for (var i = 0; i < questions.length; i++)
        QuestionAnswer(
          questions[i].id,
          selected: [
            for (var j = 0; j < questions[i].options.length; j++)
              if (_picked[i].contains(j)) questions[i].options[j].label,
          ],
          custom: _customAnswer(i),
        ),
    ];
    try {
      await widget.onAnswer(widget.request, answers);
    } finally {
      if (mounted) setState(() => _sending = false);
    }
  }

  Future<void> _reject() async {
    final reject = widget.onReject;
    if (_sending || reject == null) return;
    setState(() => _sending = _declining = true);
    try {
      await reject(widget.request);
    } finally {
      if (mounted) setState(() => _sending = _declining = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final questions = widget.request.questions;

    const button = Size(0, 44);
    Widget spinner(Color color) => SizedBox.square(
      key: const ValueKey('sending'),
      dimension: 16,
      child: CircularProgressIndicator(strokeWidth: 2, color: color),
    );
    final complete = _complete;
    final submit = FilledButton(
      onPressed: complete && !_sending ? _submit : null,
      style: FilledButton.styleFrom(minimumSize: button, tapTargetSize: MaterialTapTargetSize.shrinkWrap),
      child: AnimatedSwitcher(
        duration: AppMotion.of(context, AppMotion.quick),
        child: _sending && !_declining
            ? spinner(theme.colorScheme.onPrimary)
            : Text(l10n.chatSubmit, key: const ValueKey('submit')),
      ),
    );
    return ChatCard(
      icon: AppIcons.question,
      title: questions.length > 1 ? l10n.chatQuestionsTitle(questions.length) : l10n.chatOneQuestion,
      tone: ChatCardTone.ask,
      trailing: switch (_deadline) {
        null => null,
        final deadline => LiveElapsed(
            since: deadline.$1,
            builder: (context, elapsed) {
              final left = (deadline.$2 - elapsed!).inMilliseconds;
              if (left <= 0) return const SizedBox.shrink();
              return TextButton(
                onPressed: widget.onHold == null ? null : () => unawaited(_holdTimeout()),
                child: Text('${l10n.viewUiTimerPause} · ${l10n.viewTimerAlarmSeconds((left + 999) ~/ 1000)}'),
              );
            },
          ),
      },
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(ChatCard.inset, 4, ChatCard.inset, ChatCard.inset),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              for (var i = 0; i < questions.length; i++) ...[
                if (i > 0) const SizedBox(height: 24),
                _QuestionBlock(
                  question: questions[i],
                  scheduleAuthorization: _isScheduleAuthorization(i),
                  index: questions.length > 1 ? i + 1 : null,
                  picked: _picked[i],
                  controller: _custom[i],
                  customOpen: _customActive(i),
                  enabled: !_sending,
                  onToggle: (option) => _toggle(i, option, questions[i].multiSelect),
                  onToggleCustom: () {
                    setState(() => _customOpen[i] = !_customOpen[i]);
                    _saveDraft();
                  },
                  onTextChanged: () {
                    if (complete != _complete) setState(() {});
                    _saveDraft();
                  },
                ),
              ],
              const SizedBox(height: 16),
              // With a decline: the approval card's pair, mirrored halves.
              if (widget.onReject == null)
                submit
              else
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton(
                        onPressed: _sending ? null : _reject,
                        style: OutlinedButton.styleFrom(
                          minimumSize: button,
                          tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                          side: BorderSide(color: theme.colorScheme.outline.withValues(alpha: 0.5)),
                        ),
                        child: AnimatedSwitcher(
                          duration: AppMotion.of(context, AppMotion.quick),
                          child: _declining
                              ? spinner(theme.colorScheme.onSurfaceVariant)
                              : Text(l10n.chatDeclineQuestion, key: const ValueKey('decline')),
                        ),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(child: submit),
                  ],
                ),
            ],
          ),
        ),
      ],
    );
  }
}

class _QuestionBlock extends StatelessWidget {
  const _QuestionBlock({
    required this.question,
    required this.scheduleAuthorization,
    required this.index,
    required this.picked,
    required this.controller,
    required this.customOpen,
    required this.enabled,
    required this.onToggle,
    required this.onToggleCustom,
    required this.onTextChanged,
  });

  final UserQuestion question;
  final bool scheduleAuthorization;
  final int? index;
  final Set<int> picked;
  final TextEditingController controller;
  final bool customOpen;
  final bool enabled;
  final ValueChanged<int> onToggle;
  final VoidCallback onToggleCustom;
  final VoidCallback onTextChanged;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dsh = DshColors.of(context);
    final header = question.header?.trim();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (index != null || (header != null && header.isNotEmpty) || question.multiSelect)
          Padding(
            padding: const EdgeInsets.only(bottom: 4),
            child: Text(
              [
                if (index != null) '$index',
                if (header != null && header.isNotEmpty) header,
                if (question.multiSelect) l10n.chatMultipleChoices,
              ].join(' · '),
              style: AppType.eyebrow(color: dsh.textTertiary),
            ),
          ),
        if (scheduleAuthorization)
          ScheduleQuestionBody(text: question.question)
        else
          Text(question.question, style: theme.textTheme.bodyLarge?.copyWith(color: colors.onSurface, height: 1.5)),
        if (question.detail case final detail? when detail.trim().isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: DefaultTextStyle.merge(
              style: TextStyle(color: colors.onSurfaceVariant),
              child: MarkdownBody(text: detail.trim(), selectable: false),
            ),
          ),
        const SizedBox(height: 4),
        for (var i = 0; i < question.options.length; i++)
          _OptionRow(
            option: question.options[i],
            selected: picked.contains(i),
            multi: question.multiSelect,
            enabled: enabled,
            onTap: () => onToggle(i),
          ),
        if (!scheduleAuthorization && question.options.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                onPressed: enabled ? onToggleCustom : null,
                icon: AnimatedRotation(
                  // ＋ 转 45° 成 ×:同一个图形,不换图标。
                  turns: customOpen ? 0.125 : 0,
                  duration: AppMotion.of(context, AppMotion.standard),
                  curve: AppMotion.std,
                  child: const Icon(AppIcons.add, size: 18),
                ),
                label: Text(l10n.chatCustomAnswer),
                style: TextButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 8),
                  minimumSize: const Size(0, 36),
                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                ),
              ),
            ),
          ),
        ExpandReveal(
          open: customOpen,
          child: Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Builder(
              builder: (context) {
                final hasWallpaper = DshSurfaces.maybeOf(context)?.hasWallpaper ?? false;
                final InputDecoration decoration;
                if (hasWallpaper) {
                  final dark = theme.brightness == Brightness.dark;
                  const radius = BorderRadius.all(Radius.circular(12));
                  final restingBorder = OutlineInputBorder(
                    borderRadius: radius,
                    borderSide: BorderSide(color: colors.onSurface.withValues(alpha: dark ? 0.14 : 0.12), width: 0.8),
                  );
                  decoration = InputDecoration(
                    isDense: true,
                    hintText: l10n.chatCustomAnswerHint,
                    contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 12),
                    filled: true,
                    fillColor: dark
                        ? Colors.white.withValues(alpha: 0.05)
                        : NeutralTones.current(context).shadowInk.withValues(alpha: 0.04),
                    border: restingBorder,
                    enabledBorder: restingBorder,
                    disabledBorder: restingBorder,
                    focusedBorder: OutlineInputBorder(
                      borderRadius: radius,
                      borderSide: BorderSide(color: colors.primary, width: 1.5),
                    ),
                  );
                } else {
                  decoration = InputDecoration(
                    isDense: true,
                    hintText: l10n.chatCustomAnswerHint,
                    contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 12),
                  );
                }
                return TextField(
                  controller: controller,
                  enabled: enabled,
                  minLines: 1,
                  maxLines: 4,
                  onChanged: (_) => onTextChanged(),
                  decoration: decoration,
                );
              },
            ),
          ),
        ),
      ],
    );
  }
}

/// 可选中的选项行:选中 = 主色浅底 + 主色细线 + 实心勾;按下轻轻缩放。
class _OptionRow extends StatelessWidget {
  const _OptionRow({
    required this.option,
    required this.selected,
    required this.multi,
    required this.enabled,
    required this.onTap,
  });

  final QuestionOption option;
  final bool selected;
  final bool multi;
  final bool enabled;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final fg = selected ? colors.onPrimaryContainer : colors.onSurface;
    final icon = selected
        ? (multi ? AppIcons.checkboxOn : AppIcons.radioOn)
        : (multi ? AppIcons.checkboxOff : AppIcons.radioOff);
    final duration = AppMotion.of(context, AppMotion.quick);
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Pressable(
        enabled: enabled,
        behavior: HitTestBehavior.translucent,
        child: AnimatedContainer(
          duration: duration,
          curve: AppMotion.std,
          decoration: ShapeDecoration(
            color: selected ? colors.primaryContainer : colors.onSurface.withValues(alpha: 0.03),
            shape: Squircle.border(
              12,
              side: BorderSide(
                color: selected ? colors.primary.withValues(alpha: 0.5) : colors.outlineVariant.withValues(alpha: 0.8),
              ),
            ),
          ),
          child: Material(
            type: MaterialType.transparency,
            shape: Squircle.border(12),
            clipBehavior: Clip.antiAlias,
            child: InkWell(
              onTap: enabled ? onTap : null,
              // 读屏:选中态和单选组读在这一行自己的节点上。
              child: Semantics(
                checked: selected,
                inMutuallyExclusiveGroup: multi ? null : true,
                enabled: enabled,
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      AnimatedSwitcher(
                        duration: duration,
                        child: Icon(
                          icon,
                          key: ValueKey(selected),
                          size: 20,
                          color: selected ? colors.primary : colors.onSurfaceVariant,
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              option.label,
                              style: theme.textTheme.bodyMedium?.copyWith(
                                color: fg,
                                height: 1.43,
                                fontWeight: selected ? FontWeight.w600 : FontWeight.w400,
                              ),
                            ),
                            if (option.description case final d? when d.trim().isNotEmpty)
                              Text(
                                d.trim(),
                                style: theme.textTheme.bodySmall?.copyWith(
                                  color: selected ? colors.onPrimaryContainer : colors.onSurfaceVariant,
                                ),
                              ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
