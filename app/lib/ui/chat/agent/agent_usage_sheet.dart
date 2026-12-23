// An external agent's 用量, from the ＋ panel, a limit bar or /context:
// DSH's usage sheet with what the agent reports.
//
// ```
//                    ───
//   用量                                   (×)
//     上下文
//   ╭──────────────────────────────────╮
//   │ 34%                  68K / 200K │
//   │ ▰▰▰▰▰▰▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱ │
//   │ 系统提示词                    3K │
//   │ 消息                        52K │
//   │ ⊞ 压缩上下文                      │
//   ╰──────────────────────────────────╯
//     用量限制
//   ╭ 5 小时          86% · 重置于 18:00 ╮
//   ╰ ▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▰▱▱▱▱▱ ╯
//   ╭ 本会话花费                   $0.42 ╮
// ```

import 'dart:async';
import 'dart:math' as math;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/app_dialog.dart';
import '../../common/app_sheet.dart';
import '../../common/expand_reveal.dart';
import '../../common/native_action_panel.dart';
import '../../common/sheet_title_bar.dart';
import '../../common/smooth_size.dart';
import '../../features/feature_format.dart' show formatWhen;
import '../../providers/provider_widgets.dart' show FormSmallButton;
import '../../settings/settings_widgets.dart' show InfoRow, SettingsTile;
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../usage_sheet.dart' show UsageBar, UsageFigure, contextTone, formatPercent, formatTokens;
import 'agent_sheet_owner.dart';

/// A rate-limit window's name: 「5 小时」「7 天 · Opus」; unknown ones as sent.
String agentRateWindowLabel(L10n l10n, String name) => switch (name) {
  'five_hour' => l10n.agentControlWindowFiveHour,
  'seven_day' => l10n.agentControlWindowWeekly,
  'seven_day_opus' => l10n.agentControlWindowWeeklyOpus,
  'seven_day_sonnet' => l10n.agentControlWindowWeeklySonnet,
  _ => name,
};

/// `$0.42`; under a cent `<$0.01`.
String agentMoney(({double amount, String currency}) cost) {
  final symbol = switch (cost.currency) {
    'USD' => r'$',
    'CNY' => '¥',
    'EUR' => '€',
    final code => '$code ',
  };
  if (cost.amount > 0 && cost.amount < 0.01) return '<${symbol}0.01';
  return '$symbol${cost.amount.toStringAsFixed(2)}';
}

/// Claude's context categories in the reader's language; others as sent.
String agentContextCategory(L10n l10n, String name) {
  const suffix = ' (deferred)';
  final deferred = name.endsWith(suffix);
  final base = deferred ? name.substring(0, name.length - suffix.length) : name;
  final label = switch (base) {
    'System prompt' => l10n.agentContextSystemPrompt,
    'System tools' => l10n.agentContextSystemTools,
    'MCP tools' => l10n.agentContextMcpTools,
    'Custom agents' => l10n.agentContextCustomAgents,
    'Memory files' => l10n.agentContextMemoryFiles,
    'Skills' => l10n.agentContextSkills,
    'Messages' => l10n.agentContextMessages,
    'Autocompact buffer' => l10n.agentContextAutocompact,
    'Free space' => l10n.agentContextFree,
    _ => null,
  };
  if (label == null) return name;
  return deferred ? l10n.agentContextDeferred(label) : label;
}

Object _usageOwner(ProviderContainer container) {
  final view = container.read(agentChatProvider);
  final connection = container.read(activeConnectionProvider).value;
  final mux = connection?.client.mux;
  return (
    container.read(activeHostProvider),
    connection,
    mux?.generation,
    mux?.lastReadyGenerationNumber,
    view.backendId,
    view.conversation,
    view.conversationKey,
    view.started,
    view.connected,
  );
}

Future<void> showAgentUsageSheet(BuildContext context) {
  final container = ProviderScope.containerOf(context, listen: false);
  final owner = _usageOwner(container);
  return showAppSheet<void>(
    context,
    isScrollControlled: true,
    builder: (sheet) {
      final body = AgentUsageBody(
        inset: SheetTitleBar.inset,
        sheetOwner: owner,
        onCompacting: () => Navigator.of(sheet).pop(),
      );
      final title = SheetTitleBar(sheet.l10n.activityUsage);
      return SafeArea(
        top: false,
        child: container.read(nativeActionsProvider)
            ? Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  title,
                  Flexible(child: body),
                ],
              )
            : SingleChildScrollView(
                padding: const EdgeInsets.only(bottom: 20),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  mainAxisSize: MainAxisSize.min,
                  children: [title, body],
                ),
              ),
      );
    },
  );
}

/// 上下文, 用量限制 and what the session has cost: the usage sheet's body, and
/// 用量 in the conversation's detail.
class AgentUsageBody extends ConsumerStatefulWidget {
  const AgentUsageBody({super.key, required this.inset, this.onCompacting, this.sheetOwner});

  /// A modal is pinned to the opening visit. The embedded pane follows navigation.
  final Object? sheetOwner;

  /// The cards' side inset.
  final double inset;

  /// Compaction was confirmed and is starting.
  final VoidCallback? onCompacting;

  @override
  ConsumerState<AgentUsageBody> createState() => _AgentUsageBodyState();
}

class _AgentUsageBodyState extends ConsumerState<AgentUsageBody> {
  EdgeInsets get _margin => EdgeInsets.symmetric(horizontal: widget.inset);

  late final _container = ProviderScope.containerOf(context, listen: false);
  late Object _owner = widget.sheetOwner ?? _usageOwner(_container);
  int _visit = 0;
  int _request = 0;
  bool _expanded = false;
  bool _confirming = false;

  bool get _current =>
      mounted &&
      (widget.sheetOwner == null || _visit == 0) &&
      _container.read(activeConnectionProvider).asData?.value != null &&
      _owner == _usageOwner(_container);

  void _changed() {
    setState(() {
      _visit++;
      _request++;
      _usage = null;
      _expanded = false;
    });
    if (widget.sheetOwner != null) return;
    final visit = _visit;
    scheduleMicrotask(() {
      if (!mounted || visit != _visit) return;
      setState(() => _owner = _usageOwner(_container));
      unawaited(_readUsage());
    });
  }

  /// What fills the context, read as the sheet opens and again as a turn ends:
  /// the figure above it moves with every response, the parts with this.
  AgentContextUsage? _usage;

  @override
  void initState() {
    super.initState();
    unawaited(_readUsage());
  }

  Future<void> _readUsage() async {
    if (!_current) return;
    final view = ref.read(agentChatProvider);
    if (!view.started || !view.connected || !view.capabilities.context) return;
    final request = ++_request;
    final usage = await ref.read(agentChatProvider.notifier).contextUsage();
    if (_current && request == _request && usage != null) setState(() => _usage = usage);
  }

  bool _canCompact(AgentChatView view) =>
      view.started &&
      view.connected &&
      !view.opening &&
      view.capabilities.compact &&
      view.transcript.compacting == null;

  Future<void> _compact(int visit) async {
    bool eligible() =>
        _current &&
        visit == _visit &&
        ModalRoute.isCurrentOf(context) != false &&
        _canCompact(ref.read(agentChatProvider));
    if (_confirming || !eligible()) return;
    _confirming = true;
    final l10n = context.l10n;
    try {
      final ok = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text(l10n.agentControlCompactTitle),
          content: Text(l10n.agentControlCompactBody),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.agentControlCompactConfirm)),
          ],
        ),
      );
      if (ok != true || !eligible()) return;
      Feel.tick();
      final action = ref.read(agentChatProvider.notifier).compact();
      widget.onCompacting?.call();
      await action;
    } finally {
      _confirming = false;
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    listenForAgentSheetChanges(ref, _changed);
    ref.listen(
      agentChatProvider.select((v) => (v.running, v.transcript.compacting != null, v.model, v.capabilities.context)),
      (previous, now) {
        if (previous?.$3 != now.$3 || previous?.$4 != now.$4) {
          _request++;
          setState(() {
            _expanded = false;
            _usage = null;
          });
        }
        if (!now.$1 && !now.$2) unawaited(_readUsage());
      },
    );
    final native = ref.watch(nativeActionsProvider);
    if (!_current) {
      return native
          ? NativeActionPanel(detail: l10n.engineSecretTargetChanged, canCancel: widget.sheetOwner != null)
          : Text(l10n.engineSecretTargetChanged, textAlign: TextAlign.center);
    }
    // Don't rebuild the native list for each streamed token.
    ref.watch(
      agentChatProvider.select(
        (v) => (
          v.transcript.contextUsed,
          v.transcript.contextMax,
          v.transcript.rateLimits,
          v.transcript.cost,
          v.transcript.compacting != null,
          v.capabilities.compact,
          v.opening,
        ),
      ),
    );
    final view = ref.read(agentChatProvider);
    final transcript = view.transcript;
    final compacting = transcript.compacting != null;
    final visit = _visit;
    final compact = _canCompact(view) ? () => unawaited(_compact(visit)) : null;
    if (native) return _native(view, compact);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        SheetSectionLabel(l10n.activityUsageContext, inset: widget.inset),
        SheetGroup(
          margin: _margin,
          children: [
            _ContextCard(
              used: transcript.contextUsed ?? _usage?.used,
              max: transcript.contextMax ?? _usage?.max,
              categories: _usage?.categories ?? const [],
              detail: _usage,
            ),
            if (view.capabilities.compact)
              SettingsTile(
                icon: AppIcons.compact,
                tinted: false,
                title: l10n.agentControlCompact,
                subtitle: compacting ? l10n.agentControlCompacting : l10n.agentControlCompactHint,
                chevron: false,
                onTap: compact,
              ),
          ],
        ),
        if (transcript.rateLimits.isNotEmpty) ...[
          const SizedBox(height: 16),
          SheetSectionLabel(l10n.agentControlLimits, inset: widget.inset),
          SheetGroup(
            margin: _margin,
            children: [for (final window in transcript.rateLimits) _LimitRow(window: window)],
          ),
        ],
        if (transcript.cost case final cost?) ...[
          const SizedBox(height: 16),
          SheetGroup(
            margin: _margin,
            children: [InfoRow(label: l10n.agentControlCost, value: agentMoney(cost))],
          ),
        ],
      ],
    );
  }

  Widget _native(AgentChatView view, VoidCallback? compact) {
    final l = context.l10n;
    final transcript = view.transcript;
    final used = transcript.contextUsed ?? _usage?.used;
    final max = transcript.contextMax ?? _usage?.max;
    final rows = <PanelAction>[];
    final groups = <PanelActionGroup>[PanelActionGroup(rows, title: l.activityUsageContext)];
    if (used == null || max == null || max <= 0) {
      rows.add(PanelAction.info(l.activityUsageWaiting));
    } else {
      final fraction = (used / max).clamp(0.0, 1.0);
      rows.add(
        PanelAction.info(
          formatPercent(fraction),
          hint: '${formatTokens(used)} / ${formatTokens(max)}',
          meter: (fraction, contextTone(context, fraction)),
        ),
      );
      if (_usage case final usage?) {
        PanelAction figure(String label, int tokens) =>
            PanelAction.info('${label.trim().isEmpty ? '—' : label} · ${formatTokens(tokens)}');
        for (final part in usage.categories) {
          if (part.tokens > 0) rows.add(figure(agentContextCategory(l, part.name), part.tokens));
        }
        final details = _detailGroups(l, usage);
        if (details.isNotEmpty) {
          final expand = !_expanded;
          rows.add(
            PanelAction(expand ? l.agentContextDetail : l.commonCollapse, () {
              if (!_current || _expanded == expand || !identical(usage, _usage)) return;
              Feel.tick();
              setState(() => _expanded = expand);
            }),
          );
          if (_expanded) {
            for (final (title, entries) in details) {
              groups.add(
                PanelActionGroup([
                  for (final (label, tokens) in _detailRows(l, entries)) figure(label, tokens),
                ], title: title),
              );
            }
          }
        }
      }
    }
    if (view.capabilities.compact) {
      rows.add(
        PanelAction(
          l.agentControlCompact,
          compact,
          icon: AppIcons.compact,
          hint: transcript.compacting != null ? l.agentControlCompacting : l.agentControlCompactHint,
        ),
      );
    }
    if (transcript.rateLimits.isNotEmpty) {
      final limits = <PanelAction>[];
      for (final window in transcript.rateLimits) {
        final value = window.utilization.clamp(0.0, 1.0);
        final color = value >= 0.8 ? DshColors.of(context).warning : Theme.of(context).colorScheme.primary;
        final name = agentRateWindowLabel(l, window.name);
        limits.add(
          PanelAction.info(
            name.trim().isEmpty ? l.agentControlLimits : name,
            hint: _limitDetail(l, window),
            meter: (value, color),
          ),
        );
      }
      groups.add(PanelActionGroup(limits, title: l.agentControlLimits));
    }
    if (transcript.cost case final cost?) {
      groups.add(PanelActionGroup([PanelAction.info(l.agentControlCost, hint: agentMoney(cost))]));
    }
    return NativeActionPanel(
      key: ValueKey(_visit),
      groups: groups,
      repeatable: true,
      canCancel: widget.sheetOwner != null,
    );
  }
}

/// 「34%      68K / 200K」, the bar, then what fills it when the backend can
/// tell.
class _ContextCard extends StatelessWidget {
  const _ContextCard({required this.used, required this.max, required this.categories, this.detail});

  final int? used;
  final int? max;
  final List<({String name, int tokens})> categories;

  /// What each part is made of, where the agent itemizes it.
  final AgentContextUsage? detail;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final dsh = DshColors.of(context);
    final (used, max) = (this.used, this.max);
    final small = theme.textTheme.bodySmall!;
    if (used == null || max == null || max <= 0) {
      return Padding(
        padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
        child: Text(l10n.activityUsageWaiting, style: theme.textTheme.bodyMedium?.copyWith(color: dsh.textTertiary)),
      );
    }
    final fraction = (used / max).clamp(0.0, 1.0);
    final parts = [
      for (final c in categories)
        if (c.tokens > 0) c,
    ];
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.baseline,
            textBaseline: TextBaseline.alphabetic,
            children: [
              UsageFigure(
                formatPercent(fraction),
                style: theme.textTheme.headlineMedium!.copyWith(fontWeight: FontWeight.w500, height: 1.2),
                color: fraction >= 0.6 ? contextTone(context, fraction) : scheme.onSurface,
              ),
              const Spacer(),
              Text(
                '${formatTokens(used)} / ${formatTokens(max)}',
                style: AppType.tabular(small.copyWith(color: scheme.onSurfaceVariant)),
              ),
            ],
          ),
          const SizedBox(height: 10),
          UsageBar(fraction: fraction, color: contextTone(context, fraction)),
          SmoothSize(
            duration: AppMotion.of(context, AppMotion.standard),
            curve: AppMotion.std,
            alignment: Alignment.topCenter,
            child: parts.isEmpty
                ? const SizedBox(width: double.infinity)
                : Padding(
                    padding: const EdgeInsets.only(top: 10),
                    child: Column(
                      children: [
                        for (final part in parts)
                          Padding(
                            padding: const EdgeInsets.symmetric(vertical: 2),
                            child: Row(
                              children: [
                                Expanded(
                                  child: Text(
                                    agentContextCategory(l10n, part.name),
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: small.copyWith(color: scheme.onSurfaceVariant),
                                  ),
                                ),
                                const SizedBox(width: 12),
                                Text(
                                  formatTokens(part.tokens),
                                  style: AppType.tabular(small.copyWith(color: dsh.textTertiary)),
                                ),
                              ],
                            ),
                          ),
                      ],
                    ),
                  ),
          ),
          if (detail case final detail?) _ContextDetail(detail),
        ],
      ),
    );
  }
}

/// A file with the folder it is in: 「dsh-app/CLAUDE.md」, as several share a name.
String _shortPath(String path) {
  final parts = path.split(RegExp(r'[/\\]')).where((part) => part.isNotEmpty).toList();
  return parts.skip(math.max(0, parts.length - 2)).join('/');
}

/// 「明细」: the instruction files, skills, tools and prompt sections in the
/// context, each group largest first; folded until asked for.
class _ContextDetail extends StatefulWidget {
  const _ContextDetail(this.usage);

  final AgentContextUsage usage;

  @override
  State<_ContextDetail> createState() => _ContextDetailState();
}

List<(String, List<(String, int)>)> _detailGroups(L10n l10n, AgentContextUsage usage) => [
  (l10n.agentContextMemoryFiles, [for (final f in usage.files) (_shortPath(f.path), f.tokens)]),
  (l10n.agentContextSkills, [for (final s in usage.skills) (s.name, s.tokens)]),
  (
    l10n.agentContextTools,
    [for (final t in usage.tools) (t.server == null ? t.name : '${t.server} · ${t.name}', t.tokens)],
  ),
  (l10n.agentContextSystemPrompt, [for (final s in usage.sections) (s.name, s.tokens)]),
].where((group) => group.$2.isNotEmpty).toList();

Iterable<(String, int)> _detailRows(L10n l, List<(String, int)> rows) sync* {
  const shown = 12;
  final sorted = [...rows]..sort((a, b) => b.$2.compareTo(a.$2));
  yield* sorted.take(shown);
  final rest = sorted.skip(shown);
  if (rest.isNotEmpty) yield (l.agentContextMore(rest.length), rest.fold<int>(0, (sum, each) => sum + each.$2));
}

class _ContextDetailState extends State<_ContextDetail> {
  var _open = false;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final small = theme.textTheme.bodySmall!;
    final groups = _detailGroups(l10n, widget.usage);
    if (groups.isEmpty) return const SizedBox.shrink();
    Widget row(String name, int tokens) => Padding(
      padding: const EdgeInsets.symmetric(vertical: 2),
      child: Row(
        children: [
          Expanded(
            child: Text(
              name,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: small.copyWith(color: theme.colorScheme.onSurfaceVariant),
            ),
          ),
          const SizedBox(width: 12),
          Text(formatTokens(tokens), style: AppType.tabular(small.copyWith(color: dsh.textTertiary))),
        ],
      ),
    );

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: Transform.translate(
            // The button's own inset lines up with the rows above.
            offset: const Offset(-8, 0),
            child: FormSmallButton(
              label: _open ? l10n.commonCollapse : l10n.agentContextDetail,
              onPressed: () {
                Feel.tick();
                setState(() => _open = !_open);
              },
            ),
          ),
        ),
        ExpandReveal(
          open: _open,
          duration: AppMotion.standard,
          curve: AppMotion.std,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              for (final (name, rows) in groups) ...[
                Padding(
                  padding: const EdgeInsets.only(top: 8, bottom: 2),
                  child: Text(name, style: theme.textTheme.labelMedium?.copyWith(color: dsh.textTertiary)),
                ),
                for (final (label, tokens) in _detailRows(l10n, rows)) row(label, tokens),
              ],
            ],
          ),
        ),
      ],
    );
  }
}

String _limitDetail(L10n l, AgentRateWindow window) => [
  formatPercent(window.utilization.clamp(0.0, 1.0)),
  if (window.resetsAt case final at?) l.agentControlLimitResets(formatWhen(at)),
].join(' · ');

/// 「5 小时            86% · 重置于 今天 18:00」 over a thin bar; from 80% on
/// the bar and the figure turn the warning tone.
class _LimitRow extends StatelessWidget {
  const _LimitRow({required this.window});

  final AgentRateWindow window;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final used = window.utilization.clamp(0.0, 1.0);
    final high = used >= 0.8;
    final detail = _limitDetail(l10n, window);
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.baseline,
            textBaseline: TextBaseline.alphabetic,
            children: [
              Expanded(
                child: Text(
                  agentRateWindowLabel(l10n, window.name),
                  style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurface),
                ),
              ),
              const SizedBox(width: 12),
              Text(
                detail,
                style: AppType.tabular(
                  theme.textTheme.bodySmall!.copyWith(color: high ? dsh.warning : theme.colorScheme.onSurfaceVariant),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          UsageBar(fraction: used, color: high ? dsh.warning : theme.colorScheme.primary),
        ],
      ),
    );
  }
}
