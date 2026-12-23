// The Android-native list of an external agent's background tasks, opened
// from the dock's task strip: the running ones first, then the ended ones
// latest first, each with its state and time, its command, error and
// progress, the tail of its output and a 「停止」 that asks first. Only
// visible text crosses the channel; task ids, the Host's output and every
// action stay on this side.
//
// Nothing falls back to Flutter: a native render that fails offers retry.
// A confirmation is fenced to the visit, the Host, the connection, the
// conversation and the very task it was opened for, so a reconnect, a switch
// of host or session, or another task that reuses the id cannot stop the
// wrong one. The elapsed time of a running task is refreshed every
// [_elapsedEvery], never once a second, so a clock never redraws the page.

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
import '../../common/native_action_panel.dart';
import '../../theme/theme.dart';
import '../dock/goal_bar.dart' show goalHeadline;
import '../output_page.dart';
import '../render/ansi_text.dart' show stripAnsi;
import '../run_info.dart' show formatClock, formatSpan;
import '../widgets/live_clock.dart' show LiveElapsed;
import 'agent_sheet_owner.dart';

/// A task's name: the first line of its description, else its command.
String agentTaskName(AgentTask task) {
  final description = goalHeadline(task.description);
  return description.isNotEmpty ? description : task.command ?? task.kind;
}

/// What a task is, apart from what it says: a later task that reuses the id
/// (after a reconnect, or in another session) is another one.
typedef _Identity = ({String id, String kind, String description, String? command, DateTime? started});

_Identity _identityOf(AgentTask task) =>
    (id: task.id, kind: task.kind, description: task.description, command: task.command, started: task.started);

String _keyOf(_Identity identity) =>
    '${identity.id}\u0000${identity.kind}\u0000${identity.description}\u0000'
    '${identity.command ?? ''}\u0000${identity.started?.microsecondsSinceEpoch ?? -1}';

/// What the list was opened for: the same Host, connection, conversation and
/// session must still be in force for a confirmation to count.
///
/// Mirrors the usage sheet's owner; the shared owner in agent_sheet_owner.dart
/// replaces it once that lands on the main line.
Object _tasksOwner(ProviderContainer container) {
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

/// Everything the list shows, as one value: text streaming elsewhere in the
/// transcript must not redraw the panel.
String _signature(AgentChatView view) {
  final buffer = StringBuffer('${view.capabilities.tasks}\u0000${view.started}\u0000${view.connected}\u0000');
  for (final task in view.transcript.tasks) {
    if (!task.background) continue;
    buffer.write(
      '${task.id}\u0000${task.kind}\u0000${task.description}\u0000${task.command}\u0000'
      '${task.status}\u0000${task.error}\u0000${task.progress}\u0000'
      '${task.started?.microsecondsSinceEpoch}\u0000${task.ended?.microsecondsSinceEpoch}\u0000'
      '${task.output.length}\u0000${task.output.hashCode}\u0000',
    );
  }
  return buffer.toString();
}

/// The task list as native rows; the strip in the dock opens it.
class AgentTasksPanel extends ConsumerStatefulWidget {
  const AgentTasksPanel({super.key});

  @override
  ConsumerState<AgentTasksPanel> createState() => _AgentTasksPanelState();
}

class _AgentTasksPanelState extends ConsumerState<AgentTasksPanel> {
  /// A running task's elapsed time moves this often: often enough to read,
  /// rarely enough that the page is not redrawn for a clock.
  static const _elapsedEvery = Duration(seconds: 30);

  /// The tail of an output: this many lines, this many characters each.
  static const _tailLines = 20;
  static const _tailLineChars = 400;

  late final _container = ProviderScope.containerOf(context, listen: false);
  late Object _owner = _tasksOwner(_container);
  int _visit = 0;
  bool _confirming = false;
  Timer? _elapsed;

  /// What the Host answered for a task whose output never streamed here,
  /// keyed by the task it was asked for.
  final _outputs = <String, ({bool done, String? text})>{};
  final _asked = <String>{};
  final _stopping = <String>{};

  bool get _current =>
      mounted && _container.read(activeConnectionProvider).asData?.value != null && _owner == _tasksOwner(_container);

  @override
  void dispose() {
    _elapsed?.cancel();
    super.dispose();
  }

  /// Another Host, connection, conversation or session took the screen: what
  /// was asked, fetched or confirmed for the last one stays retired.
  void _changed() {
    setState(() {
      _visit++;
      _outputs.clear();
      _asked.clear();
      _stopping.clear();
    });
    final visit = _visit;
    scheduleMicrotask(() {
      if (!mounted || visit != _visit) return;
      setState(() => _owner = _tasksOwner(_container));
    });
  }

  /// The task in force for [identity]: exactly one, and still the same one.
  AgentTask? _taskFor(_Identity identity) {
    final matches = [
      for (final task in ref.read(agentChatProvider).transcript.tasks)
        if (task.background && task.id == identity.id) task,
    ];
    if (matches.length != 1) return null;
    final task = matches.single;
    return _identityOf(task) == identity ? task : null;
  }

  /// Ask the Host for the output of the tasks that streamed none here.
  void _ask(List<AgentTask> tasks, int visit) {
    final wanted = <_Identity>[];
    for (final task in tasks) {
      if (task.output.isNotEmpty) continue;
      final identity = _identityOf(task);
      final key = _keyOf(identity);
      if (_asked.contains(key) || _outputs.containsKey(key)) continue;
      _asked.add(key);
      wanted.add(identity);
    }
    if (wanted.isEmpty) return;
    scheduleMicrotask(() {
      if (!mounted || visit != _visit) return;
      for (final identity in wanted) unawaited(_load(identity, visit));
    });
  }

  Future<void> _load(_Identity identity, int visit) async {
    final text = await ref.read(agentChatProvider.notifier).taskOutput(identity.id);
    // A late answer belongs to the task it was asked for, in the visit it was
    // asked in; a task that took the id meanwhile keeps its own output.
    if (!mounted || visit != _visit || !_current || _taskFor(identity) == null) return;
    setState(() => _outputs[_keyOf(identity)] = (done: true, text: text));
  }

  bool _canStop(_Identity identity) {
    final view = ref.read(agentChatProvider);
    if (!view.capabilities.tasks) return false;
    final task = _taskFor(identity);
    return task != null && task.live;
  }

  Future<void> _stop(_Identity identity, String name, int visit) async {
    bool eligible() => _current && visit == _visit && ModalRoute.isCurrentOf(context) != false && _canStop(identity);
    if (_confirming || !eligible()) return;
    _confirming = true;
    final l10n = context.l10n;
    final key = _keyOf(identity);
    try {
      final ok = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text(l10n.featuresJobStopTitle),
          content: Text(name.isEmpty ? l10n.agentControlTasks : name, maxLines: 4, overflow: TextOverflow.ellipsis),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: DshColors.of(dialog).danger,
                foregroundColor: DshColors.of(dialog).onDanger,
              ),
              onPressed: () => Navigator.pop(dialog, true),
              child: Text(l10n.commonStop),
            ),
          ],
        ),
      );
      if (ok != true || !eligible()) return;
      Feel.tick();
      setState(() => _stopping.add(key));
      try {
        await ref.read(agentChatProvider.notifier).stopTask(identity.id);
      } finally {
        if (mounted) setState(() => _stopping.remove(key));
      }
    } finally {
      _confirming = false;
    }
  }

  /// The whole output, in Android's own full-screen view.
  void _openOutput(String name, String text) {
    if (!_current) return;
    final l10n = context.l10n;
    Feel.tick();
    unawaited(
      Navigator.of(context)
          .push(OutputPage.route(context, title: name.isEmpty ? l10n.featuresJobOutput : name, text: text, ansi: true)),
    );
  }

  /// The last lines of an output as a terminal leaves them, without colours.
  static String _tail(String text) {
    final lines = stripAnsi(text).trimRight().split('\n');
    final kept = <String>[];
    for (final line in lines.skip(math.max(0, lines.length - _tailLines))) {
      final clean = _cleanLine(line);
      kept.add(clean.length <= _tailLineChars ? clean : '…${clean.substring(clean.length - _tailLineChars)}');
    }
    return kept.join('\n');
  }

  /// A bare CR redraws the line: what a terminal would leave behind.
  static String _cleanLine(String line) =>
      line.substring(line.lastIndexOf('\r', math.max(0, line.length - 2)) + 1).replaceAll('\r', '');

  void _armElapsed(bool live) {
    if (!live) {
      _elapsed?.cancel();
      _elapsed = null;
      return;
    }
    _elapsed ??= Timer.periodic(_elapsedEvery, (_) {
      if (mounted) setState(() {});
    });
  }

  String _state(L10n l, AgentTask task) {
    final status = switch (task.status) {
      'running' => l.commonRunning,
      'pending' => l.agentControlTaskPending,
      'failed' => l.commonFailed,
      'stopped' => l.commonStopped,
      _ => l.commonCompleted,
    };
    final started = task.started;
    final ended = task.ended;
    if (task.live && started != null) {
      return '$status · ${l.featuresJobElapsed(formatClock(LiveElapsed.elapsedSince(started, Duration.zero)))}';
    }
    return [
      status,
      if (started != null && ended != null) l.featuresJobDuration(formatSpan(ended.difference(started))),
    ].join(' · ');
  }

  /// What a task says when it has no output to show.
  String _note(L10n l, {required bool loading, required bool failed}) {
    if (loading) return l.featuresJobOutputWaiting;
    return failed ? l.featuresJobOutputReadFailed : l.featuresJobOutputEmpty;
  }

  PanelActionGroup _group(L10n l, AgentChatView view, AgentTask task, int visit) {
    final identity = _identityOf(task);
    final key = _keyOf(identity);
    final name = agentTaskName(task).trim();
    final named = goalHeadline(task.description).isNotEmpty;
    final rows = <PanelAction>[PanelAction.info(name.isEmpty ? l.agentControlTasks : name, hint: _state(l, task))];
    if (task.live && view.capabilities.tasks) {
      rows.add(
        PanelAction(
          l.commonStop,
          () => unawaited(_stop(identity, name, visit)),
          danger: true,
          working: _stopping.contains(key),
        ),
      );
    }
    if (task.error?.trim() case final error? when error.isNotEmpty) {
      rows.add(PanelAction.info(error));
    }
    if (task.progress?.trim() case final progress? when progress.isNotEmpty) {
      rows.add(PanelAction.info(progress));
    }
    if (named && task.command?.trim() case final command? when command.isNotEmpty) {
      rows.add(PanelAction.info(r'$ $command'));
    }
    // What streamed here wins; the Host's copy is only asked for when none did.
    final streamed = task.output;
    final fetched = _outputs[key];
    final text = streamed.isNotEmpty ? streamed : fetched?.text ?? '';
    final loading = streamed.isEmpty && (fetched == null || !fetched.done);
    final failed = streamed.isEmpty && fetched != null && fetched.done && fetched.text == null;
    final tail = _tail(text);
    rows.add(
      PanelAction.info(
        tail.trim().isEmpty ? _note(l, loading: loading, failed: failed) : tail,
        hint: tail.trim().isEmpty ? null : l.featuresJobRecentLines('\n'.allMatches(tail).length + 1),
      ),
    );
    if (text.trim().isNotEmpty) {
      rows.add(PanelAction(l.featuresJobOutput, () => _openOutput(name, text)));
    }
    return PanelActionGroup(rows);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    listenForAgentSheetChanges(ref, _changed);
    if (!_current) {
      _armElapsed(false);
      return NativeActionPanel(detail: l10n.engineSecretTargetChanged);
    }
    // Only what the list shows: a streamed token elsewhere must not redraw it.
    ref.watch(agentChatProvider.select(_signature));
    final view = ref.read(agentChatProvider);
    final tasks = [
      for (final task in view.transcript.tasks)
        if (task.background) task,
    ];
    final ordered = [...tasks.where((task) => task.live), ...tasks.where((task) => !task.live).toList().reversed];
    final visit = _visit;
    _armElapsed(ordered.any((task) => task.live && task.started != null));
    _ask(ordered, visit);
    final groups = [for (final task in ordered) _group(l10n, view, task, visit)];
    if (groups.isEmpty) {
      groups.add(PanelActionGroup([PanelAction.info(l10n.featuresJobsEmpty, hint: l10n.featuresJobsEmptyHint)]));
    }
    return NativeActionPanel(key: ValueKey(visit), groups: groups, repeatable: true);
  }
}
