// The Android task list owns one scroll surface. Only the visible preview
// crosses the panel channel; the output reader gets the original on demand.

import 'dart:async';
import 'dart:math' as math;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../common/native_action_panel.dart';
import '../dock/goal_bar.dart' show goalHeadline;
import '../output_page.dart';
import '../render/ansi_text.dart' show stripAnsi;
import '../run_info.dart' show formatClock, formatSpan;
import '../widgets/live_clock.dart' show LiveElapsed;

String agentTaskName(AgentTask task) {
  final description = goalHeadline(task.description);
  return description.isNotEmpty ? description : task.command ?? task.kind;
}

/// The sheet owns the visit and stop confirmation on both platforms.
class AgentTasksPanel extends ConsumerStatefulWidget {
  const AgentTasksPanel({
    super.key,
    required this.tasks,
    required this.current,
    required this.online,
    required this.stop,
    required this.stopping,
  });

  final List<AgentTask> tasks;
  final bool Function(AgentTask) current;
  final bool online;
  final void Function(AgentTask)? stop;
  final AgentTask? stopping;

  @override
  ConsumerState<AgentTasksPanel> createState() => _AgentTasksPanelState();
}

class _AgentTasksPanelState extends ConsumerState<AgentTasksPanel> {
  Timer? _elapsed;
  // A fresh task.start gets a fresh object, even if all its fields match.
  final _outputs = <AgentTask, ({bool done, String? text})>{};

  @override
  void dispose() {
    _elapsed?.cancel();
    super.dispose();
  }

  Future<void> _load(AgentTask task) async {
    if (!mounted || !widget.current(task) || task.output.isNotEmpty) return;
    final text = await ref.read(agentChatProvider.notifier).taskOutput(task.id);
    if (!mounted || !widget.current(task) || task.output.isNotEmpty) return;
    setState(() => _outputs[task] = (done: true, text: text));
  }

  void _openOutput(AgentTask task) {
    if (!widget.current(task)) return;
    final text = _text(task);
    if (text.isEmpty) return;
    final name = agentTaskName(task).trim();
    Feel.tick();
    unawaited(
      Navigator.of(context).push(
        OutputPage.route(context, title: name.isEmpty ? context.l10n.featuresJobOutput : name, text: text, ansi: true),
      ),
    );
  }

  String _text(AgentTask task) => task.output.isNotEmpty ? task.output : _outputs[task]?.text ?? '';

  // A bare CR redraws the line. Keep the last 20 lines, up to 400 graphemes each.
  static String _tail(String text) {
    final lines = stripAnsi(text).trimRight().split('\n');
    final kept = <String>[];
    for (final line in lines.skip(math.max(0, lines.length - 20))) {
      final clean = line.substring(line.lastIndexOf('\r', math.max(0, line.length - 2)) + 1).replaceAll('\r', '');
      final suffix = clean.length > 400 ? clean.characters.takeLast(400).toString() : clean;
      kept.add(suffix.length < clean.length ? '…$suffix' : clean);
    }
    return kept.join('\n');
  }

  void _armElapsed(bool live) {
    if (!live) {
      _elapsed?.cancel();
      _elapsed = null;
      return;
    }
    _elapsed ??= Timer.periodic(const Duration(seconds: 30), (_) {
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

  PanelActionGroup _group(L10n l, AgentTask task) {
    final name = agentTaskName(task).trim();
    final command = task.command?.trim() ?? '';
    final stop = widget.stop;
    final fetched = _outputs[task];
    final text = _text(task);
    final tail = _tail(text);
    final waiting = fetched?.done == false || (task.live && fetched?.text == '');
    return PanelActionGroup([
      PanelAction.info(name.isEmpty ? l.agentControlTasks : name, hint: _state(l, task)),
      if (task.live && stop != null)
        PanelAction(l.commonStop, () => stop(task), danger: true, working: widget.stopping == task),
      if (task.error?.trim() case final error? when error.isNotEmpty) PanelAction.info(error),
      if (task.progress?.trim() case final progress? when progress.isNotEmpty) PanelAction.info(progress),
      if (command.isNotEmpty && command != name) PanelAction.info('\$ $command'),
      if (tail.trim().isNotEmpty)
        PanelAction.info(tail, hint: l.featuresJobRecentLines('\n'.allMatches(tail).length + 1))
      else if (waiting)
        PanelAction.info(l.featuresJobOutputWaiting)
      else if (fetched != null && fetched.text == null)
        PanelAction.info(l.featuresJobOutputReadFailed)
      else
        PanelAction.info(l.featuresJobOutputEmpty),
      if (text.trim().isNotEmpty) PanelAction(l.featuresJobOutput, () => _openOutput(task)),
    ]);
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final tasks = widget.tasks;
    _armElapsed(tasks.any((task) => task.live && task.started != null));
    final current = tasks.toSet();
    _outputs.removeWhere((task, _) => !current.contains(task) || task.output.isNotEmpty);
    for (final task in tasks) {
      if (!widget.online || task.output.isNotEmpty || _outputs.containsKey(task)) continue;
      _outputs[task] = (done: false, text: null);
      scheduleMicrotask(() => unawaited(_load(task)));
    }
    return NativeActionPanel(
      scope: tasks,
      repeatable: true,
      groups: [
        if (!widget.online) PanelActionGroup([PanelAction.info(l.agentBackendOffline)]),
        if (tasks.isEmpty) PanelActionGroup([PanelAction.info(l.featuresJobsEmpty, hint: l.featuresJobsEmptyHint)]),
        for (final task in tasks) _group(l, task),
      ],
    );
  }
}
