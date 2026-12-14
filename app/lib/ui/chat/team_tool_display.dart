import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';

import '../../l10n/l10n.dart';

/// The task board uses JSON tool results. Agent control tools render most
/// receipts as text; an activation also carries its registered name in meta.
class TeamToolDisplay {
  const TeamToolDisplay(this.headline, this.input, this.output);

  final String headline;
  final String? input;
  final String? output;

  static const _names = {
    'subagent',
    'subagent_fork',
    'send_message',
    'interrupt_agent',
    'list_agents',
    'wait_agent',
    'team_task_list',
    'team_task_create',
    'team_task_update',
    'team_task_get',
  };

  static TeamToolDisplay? read(ToolChatItem item, Map<String, Object?>? Function() arguments) {
    if (!_names.contains(item.name)) return null;
    final a = arguments();
    final fields = <String>[];
    final l = appL10n;
    void field(String label, Object? value) {
      if (value is List) value = value.join(', ');
      if (value != null && value.toString().isNotEmpty) fields.add('$label · $value');
    }

    if (a != null) {
      field(l.teamToolName, a['name']);
      field(l.teamToolTarget, a['agent'] ?? a['agent_id']);
      field(l.botsTaskId, a['task_id']);
      field(l.teamToolPrompt, a['description']);
      field(l.teamToolPrompt, a['prompt']);
      field(l.botsMessages, a['message']);
      field(l.botsTasks, a['subject']);
      if (a['action'] case final String action) field(l.teamToolTaskAction, _action(action));
      if (a['status'] case final String status) field(l.commonStatus, _status(status));
      field(l.botsOwner, a['owner']);
      if (a['unowned'] case final bool unowned) field(l.botsOwner, unowned ? l.botsUnassigned : l.teamToolOwned);
      if (a['ready'] case final bool ready) fields.add(ready ? l.teamToolReady : l.teamToolBlocked);
      field(l.botsDependencies, a['blocked_by']);
      field(l.botsWriteScopes, a['write_scopes']);
      field(l.teamToolRevision, a['expected_revision']);
      if (a['timeout_ms'] case final int timeout) field(l.teamToolWindow, '$timeout ms');
      field(l.teamToolNext, a['cursor']);
      field(l.teamToolSize, a['limit']);
      for (final key in const ['provider', 'model', 'reasoning_effort', 'agent_preset', 'preset']) {
        field(key, a[key]);
      }
    }

    String? output;
    var headline = (a?['subject'] ?? a?['agent'] ?? a?['agent_id'] ?? a?['description'] ?? a?['task_id'] ?? '')
        .toString();
    if (item.status == ToolStatus.succeeded) {
      final text = item.resultText.trim();
      if (item.name == 'list_agents') {
        final lines = text.split('\n');
        final cap = RegExp(r'^Subagent capacity: running=(\d+), limit=(\d+)$').firstMatch(lines.first);
        final row = RegExp(r'^(.+?) \[(running|inactive|corrupt|unsupported|unavailable)\](?: — (.*))?$');
        if (cap != null) {
          headline = l.teamToolCapacity(int.parse(cap[1]!), int.parse(cap[2]!));
          output = [
            headline,
            for (final line in lines.skip(1))
              if (row.firstMatch(line) case final m?)
                [m[1], _status(m[2]!), m[3]].whereType<String>().join(' · ')
              else
                line,
          ].join('\n');
        }
      } else if (item.name.startsWith('team_task_') || item.name == 'wait_agent') {
        final map = _result(text);
        if (item.name == 'wait_agent' && map?['timedOut'] is bool) {
          headline = map!['timedOut'] == true ? l.teamToolTimedOut : l.teamToolPendingInput;
          output = headline;
        } else if (item.name == 'team_task_list' && map?['tasks'] is List) {
          final rows = map!['tasks'] as List;
          final tasks = rows.map(_task).whereType<TeamTask>().toList();
          if (tasks.length == rows.length) {
            headline = l.teamToolCount(tasks.length);
            output = [
              if (tasks.isEmpty) l.botsNoTasks,
              for (final task in tasks) _taskText(task),
              if (map['nextCursor'] case final int cursor) l.teamToolCursor(cursor),
            ].join('\n\n');
          }
        } else if (_task(map) case final task?) {
          headline = '${task.subject} · ${_status(task.status)}';
          output = _taskText(task);
        }
      } else if (item.meta case {'kind': 'activation', 'name': final String name}) {
        headline = name;
        output = '${l.teamToolName} · $name';
      }
    }
    return TeamToolDisplay(headline, a == null || (a.isNotEmpty && fields.isEmpty) ? null : fields.join('\n'), output);
  }

  static Map<String, Object?>? _result(String text) {
    if (!text.startsWith('{')) return null;
    try {
      final value = jsonDecode(text);
      return value is Map<String, Object?> ? value : null;
    } on FormatException {
      return null;
    }
  }

  static TeamTask? _task(Object? row) {
    if (row is! Map || row['subject'] is! String || row['status'] is! String) return null;
    return TeamTask.fromJson(row, includeDeleted: true);
  }

  static String _taskText(TeamTask t) {
    final l = appL10n;
    return [
      '${t.id} · ${t.subject} · ${_status(t.status)}',
      if (t.description.isNotEmpty) t.description,
      '${l.botsOwner} · ${t.ownerName ?? l.botsUnassigned}',
      if (t.status == 'pending') t.ready ? l.teamToolReady : l.teamToolBlocked,
      if (t.blockedBy.isNotEmpty) '${l.botsDependencies} · ${t.blockedBy.join(', ')}',
      if (t.writeScopes.isNotEmpty) '${l.botsWriteScopes} · ${t.writeScopes.join(', ')}',
      for (final warning in t.warnings) '${l.botsWriteOverlap} · $warning',
      '${l.teamToolRevision} · ${t.revision}',
    ].join('\n');
  }

  static String _status(String s) => switch (s) {
    'pending' => appL10n.botsTodo,
    'in_progress' => appL10n.commonInProgress,
    'completed' => appL10n.commonCompleted,
    'deleted' => appL10n.teamToolDeleted,
    'running' => appL10n.commonRunning,
    'inactive' => appL10n.stateNotRunning,
    'corrupt' => appL10n.teamToolCorrupt,
    'unsupported' => appL10n.teamToolUnsupported,
    'unavailable' => appL10n.teamToolUnavailable,
    _ => s,
  };

  static String _action(String action) => switch (action) {
    'claim' => appL10n.teamToolClaim,
    'release' => appL10n.teamToolRelease,
    'edit' => appL10n.teamToolEdit,
    'set_dependencies' => appL10n.teamToolDependencies,
    'complete' => appL10n.teamToolComplete,
    'reopen' => appL10n.teamToolReopen,
    'reassign' => appL10n.teamToolReassign,
    'delete' => appL10n.teamToolDelete,
    _ => action,
  };
}
