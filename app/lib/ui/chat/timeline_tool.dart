import '../../l10n/l10n.dart';

const timelineTools = {'timeline_tree', 'timeline_tasks', 'timeline_pull', 'timeline_read', 'timeline_reply'};

String timelineStatus(String value) => switch (value) {
  'pending' => appL10n.hubSessionNotStarted,
  'active' => appL10n.commonInProgress,
  'done' => appL10n.commonCompleted,
  'paused' => appL10n.commonPaused,
  'blocked' => appL10n.hubSessionBlocked,
  'retired' => appL10n.timelineRetired,
  'unfinished' => appL10n.timelineQueryUnfinished,
  _ => value,
};

String _planState(String state) => switch (state) {
  'unconfirmed' => appL10n.timelineUnconfirmed,
  'applied' => appL10n.timelineConfirmed,
  'completed' => appL10n.commonCompleted,
  'unavailable' => appL10n.timelineUnavailableControl,
  'answered' => appL10n.timelineDiscussionReplied,
  'superseded' => appL10n.timelineSuperseded,
  _ => state,
};

String? _percent(Object? value) =>
    value is num && value.isFinite && value >= 0 && value <= 1 ? '${(100 * value).round()}%' : null;

String _receiptProgress(Map value) {
  final before = _percent(value['before']), after = _percent(value['after']);
  return before == null || after == null ? '' : '$before → $after';
}

/// Alpha4 puts the applied task batch in meta.timeline. The text result
/// separately lists the next eligible work, which may be empty or unrelated.
String _describeTaskReceipt(Object? value) {
  if (value is! Map || value['version'] != 1 || value['tree'] is! String) return '';
  final title = value['title'], rows = value['tasks'], total = value['total'];
  final change = _receiptProgress(value);
  if (title is! String ||
      title.isEmpty ||
      change.isEmpty ||
      rows is! List ||
      rows.isEmpty ||
      rows.length > 6 ||
      total is! int ||
      total < rows.length) {
    return '';
  }
  final lines = [
    '$title · $change',
    if (value['branch'] case final String branch when branch.isNotEmpty) appL10n.timelineTaskParent(branch),
    appL10n.timelineChangedTasks(total),
  ];
  for (final row in rows) {
    if (row is! Map || row['id'] is! String || row['title'] is! String || row['status'] is! String) return '';
    final change = _receiptProgress(row);
    if (change.isEmpty) return '';
    lines.add("${row['title']} · ${timelineStatus(row['status'] as String)} · $change");
    if (row['note'] case final String note when note.isNotEmpty) lines.add(note);
  }
  return lines.join('\n');
}

/// Values from the timeline tools' JSON content. Unknown output keeps the normal raw detail.
String describeTimelineTool(String name, Map<String, Object?>? data, {bool input = false, Object? receipt}) {
  final applied = name == 'timeline_tasks' && !input ? _describeTaskReceipt(receipt) : '';
  if (data == null) return applied;
  final lines = <String>[];
  String text(Object? v) => v is String ? v.trim() : '';
  void add(Object? v) {
    final s = text(v);
    if (s.isNotEmpty) lines.add(s);
  }

  void progress(Object? value) {
    if (value is! Map) return;
    final n = value['progress'];
    final status = text(value['status']);
    final state = [
      if (status.isNotEmpty) timelineStatus(status),
      if (n is num && n.isFinite && n >= 0 && n <= 1) '${(100 * n).round()}%',
    ].join(' · ');
    add(state);
  }

  void task(Object? raw) {
    if (raw is! Map) return;
    final title = text(raw['title']).isEmpty ? text(raw['id']) : text(raw['title']);
    if (title.isEmpty) return;
    final done = raw['done'];
    final state = text(raw['status']);
    final priority = text(raw['effectivePriority'] ?? raw['priority']);
    add(
      [
        title,
        if (state.isNotEmpty) timelineStatus(state),
        if (priority.isNotEmpty) appL10n.timelinePriorityLabel(priority),
        if (raw.containsKey('parent') && raw['parent'] == null) appL10n.timelineRootTask,
        if (raw['parent'] case final String parent when parent.isNotEmpty) appL10n.timelineTaskParent(parent),
        if (raw['weight'] case final num weight) appL10n.timelineTaskWeight(weight),
        if (raw['subtree'] == true) appL10n.timelineIncludeDescendants,
        if (done is List && done.length == 2 && done.every((x) => x is num))
          '${done[0]}/${done[1]}'
        else if (_percent(raw['progress']) case final String fraction)
          fraction,
        if (raw['openAnnotations'] case final int open when open > 0) appL10n.timelineOpenDiscussions(open),
        if (text(raw['note']).isNotEmpty) text(raw['note']),
      ].join(' · '),
    );
    add(raw['description']);
    add(raw['details']);
  }

  void tasks(Object? values) {
    if (values is! List) return;
    for (final entry in values.take(24)) {
      task(entry);
    }
    if (values.length > 24) add(appL10n.commonItemCount(values.length));
  }

  void annotation(Object? value) {
    if (value is! Map) return;
    add(value['text']);
    final target = value['target'];
    if (target is Map) add(target['task'] ?? target['tree'] ?? target['report']);
    final control = value['control'];
    if (control is Map) {
      final action = switch (control['action']) {
        'pause' => appL10n.timelineControlPause,
        'resume' => appL10n.timelineControlResume,
        _ => '',
      };
      final delivery = switch (control['delivery']) {
        'sending' => appL10n.timelineDeliverySending,
        'accepted' => appL10n.timelineDeliveryAccepted,
        'unknown' => appL10n.timelineDeliveryUnknown,
        _ => '',
      };
      final outcome = control['outcome'];
      add(
        [
          if (action.isNotEmpty) action,
          if (delivery.isNotEmpty) delivery,
          if (outcome is Map && outcome['status'] is String)
            _planState(outcome['status'] as String)
          else if (outcome == null)
            appL10n.timelineUnconfirmed,
        ].join(' · '),
      );
    }
    final reply = value['reply'];
    if (reply is Map && text(reply['text']).isNotEmpty) {
      add(appL10n.timelineReply);
      add(reply['text']);
    }
  }

  void report(Object? value) {
    if (value is! Map) return;
    final summary = value['summary'];
    if (summary is Map) {
      for (final key in ['progress', 'uncertainties', 'userActions']) {
        final entries = summary[key];
        if (entries is List && entries.isNotEmpty) {
          add(switch (key) {
            'progress' => appL10n.timelineProgress,
            'uncertainties' => appL10n.timelineUncertainties,
            _ => appL10n.timelineUserActions,
          });
          for (final entry in entries) {
            add(entry);
          }
        }
      }
    }
  }

  void otherTrees(Object? value, Object? selectedId) {
    if (value is! List) return;
    final names = [
      for (final t in value.whereType<Map>())
        if (t['id'] != selectedId && text(t['title']).isNotEmpty) text(t['title']),
    ];
    if (names.isNotEmpty) {
      add(appL10n.timelineOtherTrees);
      lines.addAll(names);
    }
  }

  void treeSummary(Map value) {
    add(value['title']);
    add(value['description']);
    progress(value['progress']);
  }

  final tree = data['tree'];
  if (input) {
    if (name == 'timeline_tree') {
      if (data['action'] == 'start') add(appL10n.timelineStartTree);
      if (data['action'] == 'select') add(appL10n.timelineChooseTree);
    }
    add(data['title'] ?? tree ?? data['id']);
    add(data['description']);
    add(data['task'] ?? data['annotation'] ?? data['report']);
    add(data['text']);
    if (text(data['status']).isNotEmpty) add(timelineStatus(text(data['status'])));
    if (data['limit'] case final int limit) add(appL10n.timelineQueryLimit(limit));
    tasks(data['tasks']);
    return lines.join('\n');
  }
  if (applied.isNotEmpty) {
    add(applied);
    final priorities = data['priorities'];
    if (priorities is List && priorities.isNotEmpty) {
      add(appL10n.timelineNextWork);
      tasks(priorities);
    }
  } else if (name == 'timeline_tree') {
    final trees = data['trees'];
    if (trees is List) {
      final match = trees.whereType<Map>().where((t) => t['id'] == data['activeTree']).firstOrNull;
      add(match?['title'] ?? data['activeTree']);
      otherTrees(trees, data['activeTree']);
    }
  } else if (name == 'timeline_reply') {
    if (data['resolved'] == true) add(appL10n.timelineDiscussionResolved);
    if (data['replied'] == true) {
      add(appL10n.timelineDiscussionReplied);
      final state = text(data['planState']);
      if (state.isNotEmpty) {
        add(_planState(state));
      }
    }
  } else {
    if (tree is Map) {
      treeSummary(tree);
    } else {
      add(tree);
    }
    progress(data['progress']);
    final next = text(data['next']);
    if (next.isNotEmpty) {
      add(switch (next) {
        'work' => appL10n.timelineNextWork,
        'recheck-blocked' => appL10n.timelineNextBlocked,
        'plan' => appL10n.timelineNoTasks,
        'paused' => appL10n.commonPaused,
        'done' => appL10n.commonCompleted,
        _ => next,
      });
    }
    final counts = data['counts'];
    if (counts is Map) {
      final countsByStatus = [
        for (final status in ['active', 'pending', 'blocked', 'paused', 'done'])
          if (counts[status] case final int n) '${timelineStatus(status)} $n',
      ];
      if (countsByStatus.isNotEmpty) add('${appL10n.timelineTaskCounts} · ${countsByStatus.join(' · ')}');
    }
    otherTrees(data['trees'], tree is Map ? tree['id'] : tree);
    task(data['task']);
    tasks(data['tasks'] ?? (tree is Map ? tree['tasks'] : null));
    tasks(data['priorities']);
    if (name == 'timeline_read' && data.containsKey('tree') && tree == null && data['error'] == null) {
      add(appL10n.timelineNoTrees);
    }
    if (data['hasMore'] == true && data['total'] is int) add(appL10n.commonItemCount(data['total'] as int));
    annotation(data['annotation']);
    final context = data['context'];
    if (context is Map) {
      add(appL10n.hubTabContext);
      if (context.containsKey('summary')) {
        report(context);
      } else if (context.containsKey('tasks')) {
        treeSummary(context);
        tasks(context['tasks']);
      } else {
        task(context);
      }
    }
    report(data['report']);
    add(data['error']);
    final notes = data['annotations'];
    if (notes is List) {
      for (final note in notes.take(8)) {
        annotation(note);
      }
    }
    final reports = data['reports'];
    if (reports is Map && reports['recent'] is List) {
      for (final entry in reports['recent'] as List) {
        report(entry);
      }
    }
  }
  return lines.join('\n');
}
