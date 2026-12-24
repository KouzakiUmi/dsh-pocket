// Native mirror of the official 自动化任务 page (`dsh-client-ui-schedule`):
// the Host's task catalog with an 全部 / 已开启 / 已结束 filter, 「新建」, and a
// detail page with the rule, the instruction, 编辑 (name, instruction, run
// time: `schedule/update`), 立即运行, the run history and delete. A new task
// is created by its conversation's model (`schedule_create`), from the exact
// request the editor writes (schedule_editor/).

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/connection_state.dart';
import '../../state/features_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart' show readListConnection;
import '../../state/schedule_editor_state.dart';
import '../../state/sessions_state.dart';
import '../common/app_dialog.dart';
import '../common/feature_tile.dart';
import '../common/list_page_row.dart';
import 'native_feature_page.dart';
import '../common/page_hero.dart';
import '../common/search_capsule.dart';
import '../common/segmented_pill.dart';
import '../settings/native_offline_row.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'feature_format.dart';
import 'feature_kit.dart';
import 'feature_widgets.dart';
import '../common/smooth_size.dart';
import 'schedule_editor/schedule_editor_page.dart';
import 'schedule_editor/schedule_pickers.dart' show zoneLabel;
import '../common/brief_notice.dart';

enum ScheduleFilter { all, active, ended }

class SchedulesPage extends ConsumerStatefulWidget {
  const SchedulesPage({super.key, this.now});

  /// Clock override (tests).
  final DateTime? now;

  @override
  ConsumerState<SchedulesPage> createState() => _SchedulesPageState();
}

class _SchedulesPageState extends ConsumerState<SchedulesPage> {
  ScheduleFilter _filter = ScheduleFilter.all;
  final _search = TextEditingController();
  String _query = '';

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  /// Like the official list: the stored name, the instruction and the rule.
  bool _matches(ScheduleTask t) {
    final q = _query.trim().toLowerCase();
    if (q.isEmpty) return true;
    return t.title.toLowerCase().contains(q) ||
        t.prompt.toLowerCase().contains(q) ||
        scheduleRule(t).toLowerCase().contains(q);
  }

  Future<void> _open(ScheduleTask task) => Navigator.of(context).push(
    MaterialPageRoute<void>(
      builder: (_) => ScheduleDetailPage(task: task, now: widget.now),
    ),
  );

  Future<void> _create() async {
    final host = ref.read(activeHostProvider);
    final created = await Navigator.of(context)
        .push<ScheduleTask>(MaterialPageRoute(builder: (_) => ScheduleEditorPage(now: widget.now)));
    // A task saved after the active host changed belongs to that other host.
    if (created == null || !mounted || ref.read(activeHostProvider) != host) return;
    showBriefNotice(context, context.l10n.featuresScheduleCreated);
    unawaited(_open(created));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final tasks = ref.watch(schedulesProvider);
    final list = tasks.value;
    final online = ref.watch(activeConnectionProvider).value != null;
    final shown = [
      for (final t in list ?? const <ScheduleTask>[])
        if (_matches(t) &&
            switch (_filter) {
              ScheduleFilter.all => true,
              ScheduleFilter.active => t.active,
              ScheduleFilter.ended => !t.active,
            })
          t,
    ];
    if (ref.watch(operatingSystemProvider) == 'android') {
      return _nativePage(tasks, shown, online);
    }
    final Widget body;
    if (!online) {
      body = const FeatureOffline();
    } else if (list == null && tasks.hasError) {
      body = FeatureMessage.error(
        title: l10n.featuresSchedulesReadFailed,
        error: tasks.error!,
        onRetry: () => ref.invalidate(schedulesProvider),
      );
    } else if (list == null) {
      body = const FeatureLoading();
    } else if (list.isEmpty) {
      body = FeatureMessage(
        tile: FeatureKind.automation,
        title: l10n.featuresSchedulesEmpty,
        body: l10n.featuresSchedulesEmptyHint,
        action: (l10n.featuresScheduleNewTask, () => unawaited(_create())),
      );
    } else if (shown.isEmpty && _query.trim().isNotEmpty) {
      body = FeatureMessage(icon: AppIcons.noResults, title: l10n.featuresSchedulesNoMatch);
    } else if (shown.isEmpty) {
      body = FeatureMessage(
        icon: AppIcons.noMatches,
        title: _filter == ScheduleFilter.active ? l10n.featuresSchedulesNoActive : l10n.featuresSchedulesNoEnded,
      );
    } else {
      body = ListPageCard(
        children: [
          for (final (i, task) in shown.indexed)
            FadeSlideIn(
              index: i,
              child: _TaskRow(task: task, now: widget.now, onTap: () => unawaited(_open(task))),
            ),
        ],
      );
    }
    return AppPage.list(
      title: l10n.featuresSchedules,
      subtitle: Text(l10n.featuresSchedulesSubtitle),
      actions: [
        GlassIconButton(
          icon: AppIcons.add,
          tooltip: l10n.featuresNew,
          onPressed: online ? () => unawaited(_create()) : null,
        ),
      ],
      children: [
        // The on-device engine is suspended with the app: a remote host's tasks don't care.
        if (!ref.watch(androidSystemFeaturesProvider) && ref.watch(activeHostProvider).isLocal)
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 0, 20, 16),
            child: Text(l10n.harmonySchedulesLocal, style: Theme.of(context).textTheme.bodySmall),
          ),
        if (list != null && list.isNotEmpty) ...[
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
            child: SearchCapsule(
              hint: l10n.featuresSchedulesSearch,
              controller: _search,
              onChanged: (v) => setState(() => _query = v),
              onClear: () => setState(() {
                _search.clear();
                _query = '';
              }),
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
            child: SegmentedPill<ScheduleFilter>(
              segments: [
                PillSegment(ScheduleFilter.all, l10n.featuresSchedulesAllCount(list.length)),
                PillSegment(
                  ScheduleFilter.active,
                  l10n.featuresSchedulesActiveCount(list.where((t) => t.active).length),
                ),
                PillSegment(
                  ScheduleFilter.ended,
                  l10n.featuresSchedulesEndedCount(list.where((t) => !t.active).length),
                ),
              ],
              selected: _filter,
              onChanged: (f) => setState(() => _filter = f),
            ),
          ),
        ],
        // A filter switch cross-fades the list (and its height) instead of
        // swapping it in one frame.
        SmoothSize(
          duration: AppMotion.of(context, AppMotion.standard),
          curve: AppMotion.std,
          alignment: Alignment.topCenter,
          child: AnimatedSwitcher(
            duration: AppMotion.of(context, AppMotion.quick),
            switchInCurve: AppMotion.std,
            switchOutCurve: AppMotion.std,
            layoutBuilder: (current, previous) =>
                Stack(alignment: Alignment.topCenter, children: [...previous, ?current]),
            child: KeyedSubtree(key: ValueKey(_filter), child: body),
          ),
        ),
      ],
    );
  }

  Widget _nativePage(AsyncValue<List<ScheduleTask>?> tasks, List<ScheduleTask> shown, bool online) {
    final l = context.l10n;
    final data = NativeSettingsData(l);
    final list = tasks.value;
    final host = ref.watch(activeHostProvider);
    final client = ref.watch(activeConnectionProvider).value?.client;
    bool current() =>
        mounted &&
        ref.read(activeHostProvider) == host &&
        identical(ref.read(activeConnectionProvider).value?.client, client);
    final groups = <NativeRow>[];
    if (!online) {
      groups.add(data.group('state', '', [nativeOfflineRow(ref, data)]));
    } else {
      groups.add(
        data.group('create', '', [
          data.entry('new', list?.isEmpty == true ? l.featuresScheduleNewTask : l.featuresNew, AppIcons.add, () {
            if (current()) unawaited(_create());
          }),
        ]),
      );
      if (list == null) {
        groups.add(
          data.group('state', '', [
            if (tasks.hasError)
              data.link(
                'retry',
                l.commonRetry,
                () => ref.invalidate(schedulesProvider),
                detail: featureErrorText(l.featuresSchedulesReadFailed, tasks.error!),
              )
            else
              data.info('loading', l.stateLoading, ''),
          ]),
        );
      } else if (list.isEmpty) {
        groups.add(
          data.group('state', '', [data.info('empty', l.featuresSchedulesEmpty, l.featuresSchedulesEmptyHint)]),
        );
      } else {
        data.filter(l.featuresSchedulesSearch, _query, (query) => setState(() => _query = query));
        final active = list.where((task) => task.active).length;
        groups.add(
          data.group('filters', '', [
            for (final (filter, label) in [
              (ScheduleFilter.all, l.featuresSchedulesAllCount(list.length)),
              (ScheduleFilter.active, l.featuresSchedulesActiveCount(active)),
              (ScheduleFilter.ended, l.featuresSchedulesEndedCount(list.length - active)),
            ])
              {
                ...data.link(filter.name, label, () => setState(() => _filter = filter)),
                'kind': 'radio',
                'value': _filter == filter,
              },
          ]),
        );
        // Use the unfiltered position. While a search is in flight a tap
        // cannot be reinterpreted as the new first result.
        final visible = shown.toSet();
        groups.add(
          data.group('tasks', '', [
            if (shown.isEmpty)
              data.info(
                'no-results',
                _query.trim().isNotEmpty
                    ? l.featuresSchedulesNoMatch
                    : _filter == ScheduleFilter.active
                    ? l.featuresSchedulesNoActive
                    : l.featuresSchedulesNoEnded,
                '',
              ),
            for (final (i, task) in list.indexed)
              if (visible.contains(task))
                data.entry(
                  'task-$i',
                  task.title.isEmpty ? l.featuresScheduleUntitled : task.title,
                  task.recurring ? AppIcons.recurring : AppIcons.automation,
                  () {
                    if (current()) unawaited(_open(task));
                  },
                  detail: scheduleSummary(task, now: widget.now),
                ),
          ]),
        );
      }
    }
    return NativeSettingsPage(
      title: l.featuresSchedules,
      subtitle: l.featuresSchedulesSubtitle,
      data: data,
      groups: groups,
      scope: (host, client, list),
    );
  }
}

class _TaskRow extends StatelessWidget {
  const _TaskRow({required this.task, required this.onTap, this.now});

  final ScheduleTask task;
  final VoidCallback onTap;
  final DateTime? now;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    return ListPageRow(
      icon: task.recurring ? AppIcons.recurring : AppIcons.automation,
      iconColor: task.active ? null : DshColors.of(context).textTertiary,
      title: task.title.isEmpty ? l10n.featuresScheduleUntitled : task.title,
      subtitle: scheduleSummary(task, now: now),
      onTap: onTap,
    );
  }
}

/// One task: rule, prompt, run history, related conversation, delete.
class ScheduleDetailPage extends ConsumerStatefulWidget {
  const ScheduleDetailPage({super.key, required this.task, this.now});

  final ScheduleTask task;
  final DateTime? now;

  @override
  ConsumerState<ScheduleDetailPage> createState() => _ScheduleDetailPageState();
}

class _ScheduleDetailPageState extends ConsumerState<ScheduleDetailPage> {
  late ScheduleTask _task = widget.task;
  bool _busy = false;

  /// The host this page was opened on. Once another host is active the task
  /// is gone: nothing on this page may act any more.
  late final HostRef _host;
  bool _retired = false;

  @override
  void initState() {
    super.initState();
    _host = ref.read(activeHostProvider);
  }

  bool get _owned => mounted && !_retired && ref.read(activeHostProvider) == _host;

  /// A page that outlived its host leaves as soon as nothing covers it.
  void _leave() {
    if (!mounted || ModalRoute.of(context)?.isCurrent != true) return;
    if (Navigator.of(context).canPop()) Navigator.of(context).pop();
  }

  void _toast(String text) => ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));

  /// The freshest copy of the task: the catalog's, else the last one seen.
  ScheduleTask _current() {
    final live = ref.read(schedulesProvider).asData?.value?.where((t) => t.id == _task.id).firstOrNull;
    return live ?? _task;
  }

  Future<void> _openEditor() async {
    if (!_owned || _busy) return;
    final saved = await Navigator.of(context).push<ScheduleTask>(
      MaterialPageRoute(
        builder: (_) => ScheduleEditorPage(task: _current(), now: widget.now),
      ),
    );
    if (!mounted) return;
    if (!_owned) {
      _leave();
      return;
    }
    if (saved == null) return;
    setState(() => _task = saved);
    showBriefNotice(context, context.l10n.commonSaved);
  }

  Future<void> _runNow() async {
    if (!_owned || _busy) return;
    final client = readListConnection(ref.read(activeConnectionProvider), _host)?.client;
    if (client == null) return _toast(context.l10n.commonEngineUnreachable);
    final task = _current();
    setState(() => _busy = true);
    try {
      await runScheduleNow(client, task, timeZone: ref.read(deviceTimeZoneProvider).value);
      if (!mounted) return;
      if (!_owned) {
        _leave();
        return;
      }
      ScaffoldMessenger.maybeOf(context)?.showSnackBar(
        SnackBar(
          content: Text(context.l10n.featuresScheduleSent),
          persist: false,
          action: SnackBarAction(
            label: context.l10n.featuresView,
            onPressed: () {
              if (_owned) openSessionInChat(context, ref, task.sessionId);
            },
          ),
        ),
      );
    } catch (error) {
      if (!mounted) return;
      if (!_owned) {
        _leave();
        return;
      }
      final unavailable = task.usesTargetProtocol && client.isOptionalEndpointAbsent(error, 'schedule/run');
      _toast(unavailable ? context.l10n.remoteWorkspaceErrUnsupported : context.l10n.featuresSendFailed);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _delete() async {
    if (!_owned || _busy) return;
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(context.l10n.featuresScheduleDeleteTitle),
        content: Text(context.l10n.featuresScheduleDeleteHint),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(context.l10n.commonCancel)),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: DshColors.of(dialog).danger,
              foregroundColor: DshColors.of(dialog).onDanger,
            ),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(context.l10n.commonDelete),
          ),
        ],
      ),
    );
    if (!mounted) return;
    // The host may have changed while the question was up: that answer was
    // for the old one, and a retired page does not act on it.
    if (!_owned) {
      _leave();
      return;
    }
    if (ok != true) return;
    final client = readListConnection(ref.read(activeConnectionProvider), _host)?.client;
    if (client == null) return _toast(context.l10n.commonEngineUnreachable);
    Feel.thud();
    setState(() => _busy = true);
    final task = _current();
    try {
      final deleted = await client.deleteSchedule(task);
      if (!mounted) return;
      if (!_owned) {
        _leave();
        return;
      }
      ref.invalidate(schedulesProvider);
      if (deleted) {
        showBriefNotice(context, context.l10n.featuresScheduleDeleted);
      } else {
        _toast(context.l10n.featuresScheduleNotFound);
      }
      Navigator.of(context).pop();
    } catch (e) {
      if (!mounted) return;
      if (!_owned) {
        _leave();
        return;
      }
      setState(() => _busy = false);
      if (task.usesTargetProtocol && client.isOptionalEndpointAbsent(e, 'schedule/edit')) {
        _toast(context.l10n.remoteWorkspaceErrUnsupported);
      } else if (e is DshRemoteException && e.code == 'schedule_conflict') {
        ref.invalidate(schedulesProvider);
        _toast(context.l10n.featuresScheduleConflict);
      } else {
        _toast(featureErrorText(context.l10n.featuresDeleteFailed, e));
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    // A page that outlived its host leaves as soon as nothing covers it.
    ref.listen(activeHostProvider, (previous, next) {
      if (next != _host) {
        _retired = true;
        _leave();
      }
    });
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = DshColors.of(context);
    final task = ref.watch(schedulesProvider).asData?.value?.where((t) => t.id == _task.id).firstOrNull ?? _task;
    final sessions = ref.watch(sessionsProvider).value;
    final session = sessions?.where((s) => s.sessionId == task.sessionId).firstOrNull;
    final sessionTitle = session?.projections.title?.trim();
    final history = ref.watch(scheduleHistoryProvider(widget.task));
    final owned = ref.watch(activeHostProvider) == _host && !_retired;
    if (ref.watch(operatingSystemProvider) == 'android') {
      return _nativeDetail(
        context,
        task: task,
        chatOpenable: session != null,
        linkedChat: sessions == null
            ? null
            : session == null
            ? l10n.featuresScheduleChatDeleted
            : sessionTitle == null || sessionTitle.isEmpty
            ? l10n.commonUntitledChat
            : sessionTitle,
        history: history,
      );
    }
    const gap = SizedBox(height: 24);
    return AppPage(
      title: task.title.isEmpty ? l10n.featuresScheduleUntitled : task.title,
      hero: PageHero(
        leading: DecoratedBox(
          decoration: ShapeDecoration(
            color: task.active ? colors.identity[5] : theme.colorScheme.onSurface.withValues(alpha: 0.06),
            shape: const CircleBorder(),
          ),
          child: SizedBox.square(
            dimension: 56,
            child: Icon(
              task.recurring ? AppIcons.recurring : AppIcons.automation,
              size: 26,
              color: task.active ? colors.onIdentity[5] : colors.textTertiary,
            ),
          ),
        ),
        title: task.title.isEmpty ? l10n.featuresScheduleUntitled : task.title,
        subtitle: Text(task.active ? l10n.featuresScheduleActive : l10n.featuresEnded),
        stats: [
          (scheduleRule(task), l10n.featuresScheduleRun),
          if (task.active && task.scheduledAt != null)
            (formatWhen(task.scheduledAt!, now: widget.now), l10n.featuresScheduleNextRun)
          else if (task.lastDeliveredAt case final last?)
            (formatWhen(last, now: widget.now), l10n.featuresScheduleLastRun),
        ],
      ),
      slivers: [
        SliverList.list(
          children: [
            ListPageCard(
              title: l10n.featuresScheduleRule,
              children: [
                if (task.active)
                  if (task.lastDeliveredAt case final last?)
                    ListPageRow(
                      icon: AppIcons.history,
                      title: l10n.featuresScheduleLastRun,
                      value: formatWhen(last, now: widget.now),
                    ),
                if (task.timeZone case final tz?)
                  ListPageRow(
                    icon: AppIcons.timeZone,
                    title: l10n.featuresTimeZone,
                    value: zoneLabel(tz, at: widget.now),
                  ),
                ListPageRow(
                  icon: AppIcons.chat,
                  title: l10n.featuresScheduleLinkedChat,
                  subtitle: sessions == null
                      ? null
                      : session == null
                      ? l10n.featuresScheduleChatDeleted
                      : sessionTitle == null || sessionTitle.isEmpty
                      ? l10n.commonUntitledChat
                      : sessionTitle,
                  onTap: session == null || !owned ? null : () => openSessionInChat(context, ref, task.sessionId),
                ),
              ],
            ),
            gap,
            ListPageCard(
              title: l10n.featuresScheduleInstruction,
              children: [
                FeatureBlock(
                  padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
                  child: SelectableText(task.prompt, style: theme.textTheme.bodyMedium?.copyWith(height: 1.6)),
                ),
              ],
            ),
            gap,
            ListPageCard(
              children: [
                if (task.active)
                  ListPageRow(
                    icon: AppIcons.edit,
                    title: l10n.featuresScheduleEdit,
                    onTap: _busy || !owned ? null : () => unawaited(_openEditor()),
                  ),
                ListPageRow(
                  icon: AppIcons.play,
                  title: l10n.featuresScheduleRunNow,
                  chevron: false,
                  onTap: _busy || !owned ? null : () => unawaited(_runNow()),
                ),
              ],
            ),
            gap,
            ListPageCard(
              title: l10n.featuresScheduleHistory,
              children: switch (history) {
                _ when history.isLoading => [const QuietSpinner(padding: EdgeInsets.symmetric(vertical: 18))],
                AsyncData(:final value) when value.runs.isEmpty => [
                  ListPageRow(
                    icon: AppIcons.history,
                    iconColor: colors.textTertiary,
                    title: value.missing == null
                        ? l10n.featuresScheduleNeverRun
                        : l10n.featuresScheduleHistoryUnavailable,
                  ),
                ],
                AsyncData(:final value) => [
                  for (final run in value.runs)
                    ListPageRow(
                      icon: AppIcons.history,
                      title: run.deliveredAt == null ? '—' : formatWhen(run.deliveredAt!, now: widget.now),
                      subtitle: run.prompt?.split('\n').first,
                    ),
                ],
                AsyncError(:final error) => [
                  ListPageRow(
                    icon: AppIcons.error,
                    title: l10n.featuresScheduleHistoryReadFailed,
                    subtitle: featureErrorReason(error),
                    meta: l10n.commonRetry,
                    onTap: owned ? () => ref.invalidate(scheduleHistoryProvider(widget.task)) : null,
                  ),
                ],
                _ => [const QuietSpinner(padding: EdgeInsets.symmetric(vertical: 18))],
              },
            ),
            if (history.value case final h? when h.pruned && h.retentionDays != null)
              FeatureNote(
                h.retentionRecords == null
                    ? l10n.featuresScheduleRetentionUnknown(h.retentionDays!)
                    : l10n.featuresScheduleRetention(h.retentionDays!, h.retentionRecords!),
              ),
            gap,
            ListPageCard(
              children: [
                ListPageRow(
                  icon: AppIcons.delete,
                  danger: true,
                  title: l10n.featuresScheduleDelete,
                  chevron: false,
                  onTap: _busy || !owned ? null : () => unawaited(_delete()),
                ),
              ],
            ),
          ],
        ),
      ],
    );
  }

  /// The same page on Android, as the registered native settings page: the
  /// rows carry the rule, the instruction, the operations and the run
  /// history. Deleting still asks first; a row is inert while an operation
  /// runs and once the page's host is no longer the active one.
  Widget _nativeDetail(
    BuildContext context, {
    required ScheduleTask task,
    required bool chatOpenable,
    required String? linkedChat,
    required AsyncValue<ScheduleHistory> history,
  }) {
    final l10n = context.l10n;
    final data = NativeSettingsData(l10n);
    VoidCallback? when(bool ready, VoidCallback run) => ready && _owned
        ? () {
            if (_owned) run();
          }
        : null;
    String? retention;
    if (history.value case final h? when h.pruned && h.retentionDays != null) {
      retention = h.retentionRecords == null
          ? l10n.featuresScheduleRetentionUnknown(h.retentionDays!)
          : l10n.featuresScheduleRetention(h.retentionDays!, h.retentionRecords!);
    }
    return NativeSettingsPage(
      title: task.title.isEmpty ? l10n.featuresScheduleUntitled : nativeToolbarText(task.title),
      data: data,
      // The page's own host: a retired page's rows are turned off, never
      // re-armed for the host that replaced it.
      scope: (_host, task, _busy, _retired),
      subtitle: task.active ? l10n.featuresScheduleActive : l10n.featuresEnded,
      groups: [
        data.group('rule', l10n.featuresScheduleRule, [
          data.info('rule-summary', l10n.featuresScheduleRun, scheduleRule(task)),
          if (task.active && task.scheduledAt != null)
            data.info('next-run', l10n.featuresScheduleNextRun, formatWhen(task.scheduledAt!, now: widget.now)),
          if (task.lastDeliveredAt case final last?)
            data.info('last-run', l10n.featuresScheduleLastRun, formatWhen(last, now: widget.now)),
          if (task.timeZone case final tz?)
            data.info('time-zone', l10n.featuresTimeZone, zoneLabel(tz, at: widget.now)),
          data.link(
            'linked-chat',
            l10n.featuresScheduleLinkedChat,
            when(chatOpenable, () => openSessionInChat(context, ref, task.sessionId)),
            detail: linkedChat,
          ),
        ]),
        data.group('instruction', '', [
          {
            ...data.info('prompt', l10n.featuresScheduleInstruction, task.prompt.isEmpty ? '—' : task.prompt),
            'selectable': true,
          },
        ]),
        data.group('operations', '', [
          if (task.active) data.link('edit', l10n.featuresScheduleEdit, when(!_busy, () => unawaited(_openEditor()))),
          data.link('run-now', l10n.featuresScheduleRunNow, when(!_busy, () => unawaited(_runNow()))),
        ]),
        data.group('history', l10n.featuresScheduleHistory, switch (history) {
          _ when history.isLoading => [
            data.link('history-loading', l10n.featuresScheduleHistory, null, detail: '…'),
          ],
          AsyncData(:final value) when value.runs.isEmpty => [
            data.link(
              'history-empty',
              value.missing == null ? l10n.featuresScheduleNeverRun : l10n.featuresScheduleHistoryUnavailable,
              null,
            ),
          ],
          AsyncData(:final value) => [
            for (final (i, run) in value.runs.indexed)
              data.info(
                'run-$i',
                run.deliveredAt == null ? '—' : formatWhen(run.deliveredAt!, now: widget.now),
                run.prompt?.split('\n').first ?? '—',
              ),
          ],
          AsyncError(:final error) => [
            data.link(
              'history-retry',
              l10n.featuresScheduleHistoryReadFailed,
              when(true, () => ref.invalidate(scheduleHistoryProvider(widget.task))),
              detail: featureErrorReason(error),
            ),
          ],
          _ => [data.link('history-loading', l10n.featuresScheduleHistory, null, detail: '…')],
        }, footer: retention),
        data.group('delete', '', [
          data.link('delete', l10n.featuresScheduleDelete, when(!_busy, () => unawaited(_delete()))),
        ]),
      ],
    );
  }
}
