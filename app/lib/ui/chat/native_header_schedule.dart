part of 'header_schedule.dart';

/// The overview can describe a conversation other than the selected one. Pin
/// both the source of its tasks and the visit that opened the quick actions.
Future<void> _openNativeSchedules(
  BuildContext context,
  ProviderContainer container,
  String sessionId,
  List<ScheduleTask> tasks,
) async {
  final host = container.read(activeHostProvider);
  final connection = container.read(scheduleConnectionProvider);
  if (connection == null || !identical(connection, container.read(readListLiveConnectionProvider))) return;
  final generation = connection.client.mux.generation;
  final selection = container.read(currentSessionProvider);
  final revision = container.read(currentSessionProvider.notifier).selectionRevision;
  final backend = container.read(activeAgentBackendProvider);
  bool current() =>
      container.read(activeHostProvider) == host &&
      identical(container.read(readListLiveConnectionProvider), connection) &&
      identical(connection.client.mux.generation, generation) &&
      container.read(currentSessionProvider) == selection &&
      container.read(currentSessionProvider.notifier).selectionRevision == revision &&
      container.read(activeAgentBackendProvider) == backend;

  final origin = ModalRoute.of(context);
  if (origin?.isCurrent == false ||
      !identical(container.read(sessionSchedulesProvider((sessionId, connection))).value, tasks)) {
    return;
  }
  final navigator = Navigator.of(context);
  final manage = await navigator.push<ScheduleTask>(
    MaterialPageRoute(
      builder: (_) => _NativeHeaderSchedules(
        sessionId: sessionId,
        single: tasks.length == 1 ? tasks.single : null,
        current: current,
        connection: connection,
      ),
    ),
  );
  if (manage == null || !context.mounted || origin?.isCurrent == false || !current()) return;
  await navigator.push<void>(MaterialPageRoute(builder: (_) => ScheduleDetailPage(task: manage)));
}

/// One native viewport, including its toolbar. Returning from a detail opened
/// from the list goes back to that list. Running or managing exits both levels.
class _NativeHeaderSchedules extends ConsumerStatefulWidget {
  const _NativeHeaderSchedules({
    required this.sessionId,
    required this.single,
    required this.current,
    required this.connection,
  });

  final String sessionId;
  final ScheduleTask? single;
  final bool Function() current;
  final HostConnection connection;

  @override
  ConsumerState<_NativeHeaderSchedules> createState() => _NativeHeaderSchedulesState();
}

class _NativeHeaderSchedulesState extends ConsumerState<_NativeHeaderSchedules>
    with ScheduleRetick<_NativeHeaderSchedules> {
  late ScheduleTask? _selected = widget.single;
  bool _retired = false;
  bool _sending = false;
  final _sentIds = <String>{};
  String? _error;

  bool get _here {
    if (!mounted || _retired || ModalRoute.of(context)?.isCurrent != true) return false;
    if (widget.current()) return true;
    // Reselecting the same id advances the selection revision without a
    // provider notification. Retire even when no rebuild has been scheduled.
    setState(() => _retired = true);
    return false;
  }

  Future<void> _run(ScheduleTask task) async {
    final client = widget.connection.client;
    if (_sentIds.contains(task.id) || _sending || !_here || !identical(task, _selected)) return;
    setState(() {
      _sending = true;
      _error = null;
    });
    try {
      await runScheduleNow(client, task, timeZone: ref.read(deviceTimeZoneProvider).value);
      _sentIds.add(task.id);
      if (!_here || _selected == null) return;
      Feel.tick();
      Navigator.of(context).pop();
    } catch (error) {
      if (!mounted || !widget.current()) return;
      setState(() {
        _error = task.usesTargetProtocol && client.isOptionalEndpointAbsent(error, 'schedule/run')
            ? appL10n.remoteWorkspaceErrUnsupported
            : appL10n.viewScheduleSendFailed;
      });
    } finally {
      if (mounted) setState(() => _sending = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final data = NativeSettingsData(l);
    ref.watch(activeHostProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(currentSessionProvider);
    ref.watch(activeAgentBackendProvider);
    if (!widget.current()) _retired = true;
    if (_retired) {
      stopRetick();
      return NativeSettingsPage(
        title: l.viewScheduleTitle,
        data: data,
        scope: 'unavailable',
        groups: [
          data.group('status', '', [data.info('offline', l.voiceScribeHostChanged, '')]),
        ],
      );
    }

    final source = sessionSchedulesProvider((widget.sessionId, widget.connection));
    final read = ref.watch(source);
    final tasks = read.value;
    final now = ref.watch(scheduleClockProvider)();
    final zone = ref.watch(deviceTimeZoneProvider).value;
    final groups = <NativeRow>[];
    var title = l.viewScheduleTitle;
    String? subtitle;
    var wait = untilNextDay(now);
    void tickAt(DateTime? at) {
      if (at == null) return;
      final change = scheduleRelativeChangesIn(at, now);
      if (change < wait) wait = change;
    }

    // Recheck before the next frame too. A catalog invalidation can replace a
    // task without changing its title or its ordinal in the rendered list.
    bool valid() => _here && !_sending && identical(ref.read(source), read);
    final fresh = tasks != null && !read.isLoading && !read.hasError;
    if (read.isLoading || read.hasError || tasks == null) {
      groups.add(
        data.group('status', '', [
          if (read.isLoading)
            data.info('loading', l.stateLoading, '')
          else
            data.link('retry', read.hasError ? l.viewScheduleRefreshFailed : l.commonEngineUnreachable, () {
              if (valid()) ref.invalidate(source);
            }, detail: l.commonRetry),
        ]),
      );
    }

    if (_selected case final selected?) {
      final live = tasks?.where((task) => task.id == selected.id).firstOrNull;
      final task = live ?? selected;
      _selected = task;
      final ended = fresh && live == null;
      title = task.title.isEmpty ? l.viewScheduleUntitled : nativeToolbarText(task.title);
      subtitle = nativeToolbarText(scheduleRuleLine(task, deviceZone: zone, at: now));
      if (ended) {
        groups.add(data.group('state', '', [data.info('ended', l.viewScheduleEnded, '')]));
      } else {
        final runs = scheduleNextRuns(task, deviceZone: zone ?? task.timeZone ?? 'UTC');
        tickAt(runs.firstOrNull);
        if (runs.isNotEmpty) {
          groups.add(
            data.group('upcoming', l.viewScheduleUpcoming, [
              for (final (i, at) in runs.indexed)
                data.info('next-$i', scheduleStamp(at, now), i == 0 ? scheduleRelative(at, now) : ''),
            ]),
          );
        }
      }
      groups.add(
        data.group('actions', '', [
          if (_error case final message?) data.info('send-error', message, ''),
          if (_sentIds.contains(task.id))
            data.info('sent', l.featuresScheduleSent, '')
          else
            data.link(
              'run-now',
              _sending ? l.viewScheduleSending : l.viewScheduleRunNow,
              !fresh || ended || _sending
                  ? null
                  : () {
                      if (valid()) unawaited(_run(task));
                    },
            ),
          data.link(
            'manage',
            l.viewScheduleManage,
            !fresh || _sending
                ? null
                : () {
                    if (valid()) Navigator.of(context).pop(task);
                  },
          ),
        ]),
      );
    } else if (tasks != null) {
      final rows = <NativeRow>[];
      if (_sending) rows.add(data.info('sending', l.viewScheduleSending, ''));
      if (_error case final error?) rows.add(data.info('send-error', error, ''));
      if (fresh && tasks.isEmpty) rows.add(data.info('empty', l.viewScheduleNone, ''));
      for (final (i, task) in tasks.indexed) {
        tickAt(task.scheduledAt);
        rows.add(
          data.entry(
            'task-$i',
            task.title.isEmpty ? l.viewScheduleUntitled : task.title,
            task.recurring ? AppIcons.recurring : AppIcons.automation,
            _sending
                ? null
                : () {
                    if (!valid() || _selected != null) return;
                    setState(() {
                      _selected = task;
                      _error = null;
                    });
                  },
            detail: _sentIds.contains(task.id) ? l.featuresScheduleSent : _scheduleSummary(context, task, now, zone),
          ),
        );
      }
      if (rows.isNotEmpty) groups.add(data.group('tasks', '', rows));
    }
    retickIn(wait);
    final nested = widget.single == null && _selected != null;
    return PopScope<ScheduleTask>(
      canPop: !nested,
      onPopInvokedWithResult: (popped, _) {
        if (popped || !nested || !mounted) return;
        if (!widget.current()) {
          if (ModalRoute.of(context)?.isCurrent == true) Navigator.of(context).pop();
          return;
        }
        setState(() {
          _selected = null;
          _error = null;
        });
      },
      child: NativeSettingsPage(
        title: title,
        subtitle: subtitle,
        data: data,
        groups: groups,
        scope: (tasks, _selected, _sending, _sentIds.length, read.isLoading, read.hasError),
      ),
    );
  }
}
