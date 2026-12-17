// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter/material.dart';

import '../../l10n/l10n.dart';
import '../theme/app_icons.dart';
import '../theme/semantic_colors.dart';

/// DSH 工具名 → 视觉类别 / 图标 / 默认中文动词。
///
/// 名字来自 `@deepseek-ai/dsh` 0.2.0-rc.2 内置工具包:
/// dsh-tool-bash、-pwsh、-jobs、-fs、-fs-search、-str-replace-editor、-web、
/// -todo、-goal、-ask-user、-subagent、-subagent-control、-workflow、-skill、
/// -present、-ralph。MCP 工具形如 `mcp__server__tool`。
abstract final class ToolGlyphs {
  static ToolTone toneFor(String name) => switch (name) {
    'bash' ||
    'pwsh' ||
    'job_output' ||
    'job_list' ||
    'job_kill' ||
    'user_terminal_read' ||
    'user_terminal_list' => ToolTone.terminal,
    'enter_worktree' || 'exit_worktree' => ToolTone.edit,
    'document_render' => ToolTone.read,
    'document_convert' || 'document_recalculate' => ToolTone.edit,
    'read' || 'read_image' || 'present' => ToolTone.read,
    'write' || 'edit' || 'apply_patch' || 'str_replace_editor' => ToolTone.edit,
    'grep' || 'glob' => ToolTone.search,
    'session_search' || 'session_event_search' => ToolTone.search,
    'cordis_inspect' || 'session_event_read' || 'session_event_trace' || 'session_trace' => ToolTone.read,
    'session_send_message' => ToolTone.agent,
    'web_fetch' || 'web_search' => ToolTone.web,
    'subagent' ||
    'subagent_fork' ||
    'list_agents' ||
    'wait_agent' ||
    'team_task_create' ||
    'team_task_update' ||
    'team_task_get' ||
    'team_task_list' ||
    'send_message' ||
    'interrupt_agent' ||
    'list_subagent_models' ||
    'workflow' ||
    'ralph' ||
    'skill' ||
    'peers' ||
    'peers_send' ||
    'peers_wait' ||
    'peers_read' ||
    'peers_work' => ToolTone.agent,
    'todo_write' || 'create_goal' || 'get_goal' || 'update_goal' || 'ask_user_question' => ToolTone.plan,
    'timeline_tree' || 'timeline_tasks' || 'timeline_pull' || 'timeline_read' || 'timeline_reply' => ToolTone.plan,
    _ => ToolTone.neutral,
  };

  static IconData iconFor(String name) => switch (name) {
    'bash' || 'pwsh' || 'user_terminal_read' || 'user_terminal_list' => AppIcons.terminal,
    'enter_worktree' || 'exit_worktree' => AppIcons.folderOpen,
    'job_output' || 'job_list' || 'job_kill' => AppIcons.jobs,
    'read' || 'document_render' || 'document_convert' || 'document_recalculate' => AppIcons.document,
    'read_image' => AppIcons.image,
    'present' => AppIcons.artifacts,
    'write' || 'edit' || 'apply_patch' || 'str_replace_editor' => AppIcons.edit,
    'grep' => AppIcons.search,
    'glob' => AppIcons.folderOpen,
    'session_search' || 'session_event_search' => AppIcons.search,
    'session_send_message' => AppIcons.subagents,
    'cordis_inspect' => AppIcons.plugin,
    'session_event_trace' || 'session_event_read' || 'session_trace' => AppIcons.document,
    'web_fetch' => AppIcons.web,
    'web_search' => AppIcons.webSearch,
    'team_task_create' || 'team_task_update' || 'team_task_get' || 'team_task_list' => AppIcons.team,
    'subagent' ||
    'subagent_fork' ||
    'list_agents' ||
    'wait_agent' ||
    'send_message' ||
    'interrupt_agent' ||
    'peers' ||
    'peers_send' ||
    'peers_wait' ||
    'peers_read' ||
    'peers_work' => AppIcons.subagents,
    'workflow' || 'ralph' => AppIcons.workflow,
    'skill' => AppIcons.skill,
    'todo_write' => AppIcons.todo,
    'create_goal' || 'get_goal' || 'update_goal' => AppIcons.goal,
    'ask_user_question' => AppIcons.question,
    _ when name.startsWith('mcp__') => AppIcons.plugin,
    'timeline_tree' || 'timeline_tasks' || 'timeline_pull' || 'timeline_read' || 'timeline_reply' => AppIcons.todo,
    _ => AppIcons.tool,
  };

  /// 工具行标题的默认动词。业务层有更具体的摘要时可以覆盖。
  static String labelFor(String name) => switch (name) {
    'bash' || 'pwsh' => appL10n.botsGlyphRun,
    'job_output' => appL10n.botsGlyphJobOutput,
    'enter_worktree' => appL10n.coreEnterWorktree,
    'exit_worktree' => appL10n.coreExitWorktree,
    'user_terminal_read' => appL10n.coreReadUserTerminal,
    'user_terminal_list' => appL10n.coreListUserTerminals,
    'job_list' => appL10n.botsGlyphJobs,
    'job_kill' => appL10n.botsGlyphStopJob,
    'read' => appL10n.botsGlyphRead,
    'document_render' => appL10n.activityDocumentRender,
    'document_convert' => appL10n.activityDocumentConvert,
    'document_recalculate' => appL10n.activityDocumentRecalculate,
    'read_image' => appL10n.botsGlyphImage,
    'present' => appL10n.botsGlyphDeliver,
    'write' => appL10n.botsGlyphWrite,
    'edit' || 'apply_patch' || 'str_replace_editor' => appL10n.commonEdit,
    'grep' => appL10n.botsGlyphSearch,
    'glob' => appL10n.botsGlyphFindFiles,
    'web_fetch' => appL10n.botsGlyphOpenWeb,
    'web_search' => appL10n.botsGlyphWebSearch,
    'subagent' => appL10n.botsGlyphSubagent,
    'subagent_fork' => appL10n.teamToolFork,
    'list_agents' => appL10n.teamToolList,
    'wait_agent' => appL10n.teamToolWait,
    'team_task_create' => appL10n.teamToolCreate,
    'team_task_list' => appL10n.teamToolBoard,
    'team_task_get' => appL10n.teamToolGet,
    'team_task_update' => appL10n.teamToolUpdate,
    'send_message' => appL10n.botsGlyphMessageAgent,
    'interrupt_agent' => appL10n.botsGlyphInterruptAgent,
    'list_subagent_models' => appL10n.botsGlyphListModels,
    'workflow' => appL10n.botsGlyphWorkflow,
    'ralph' => appL10n.botsGlyphLoop,
    'skill' => appL10n.botsGlyphSkill,
    'todo_write' => appL10n.botsGlyphTodo,
    'create_goal' => appL10n.botsGlyphSetGoal,
    'get_goal' => appL10n.botsGlyphViewGoal,
    'update_goal' => appL10n.botsGlyphUpdateGoal,
    'timeline_tree' => appL10n.timelineChooseTree,
    'timeline_tasks' => appL10n.timelineUpdateTasks,
    'timeline_pull' => appL10n.timelineNextWork,
    'timeline_read' => appL10n.timelineReadPlan,
    'timeline_reply' => appL10n.timelineReply,
    'ask_user_question' => appL10n.botsGlyphAsk,
    'session_search' || 'session_event_search' => appL10n.coreToolSessionSearch,
    'session_trace' || 'session_event_trace' => appL10n.coreToolSessionTrace,
    'session_event_read' => appL10n.coreToolSessionRead,
    'session_send_message' => appL10n.coreToolSessionSend,
    'cordis_inspect' => appL10n.coreToolInspect,
    'change_host' => appL10n.coreToolHost,
    'peers' => appL10n.peersToolList,
    'peers_send' => appL10n.peersToolSend,
    'peers_wait' => appL10n.peersToolWait,
    'peers_read' => appL10n.peersToolRead,
    'peers_work' => appL10n.peersWorkLook,
    _ when name.startsWith('mcp__') => name.split('__').last,
    _ => name,
  };
}

/// 工具类别小图标块:连续圆角方块 + 类别色。
///
/// 方块而不是圆:圆形头像是"人"的语言,工具是"操作"。
/// 尺寸默认 22,对齐 DSH 官方 24px 单行工具行;卡片头可以用 32。
class ToolGlyph extends StatelessWidget {
  const ToolGlyph({super.key, required this.name, this.size = 22});

  /// DSH 工具名(如 `bash`、`str_replace_editor`、`mcp__github__search`)。
  final String name;
  final double size;

  @override
  Widget build(BuildContext context) {
    final (background, foreground) = DshColors.of(context).tool(ToolGlyphs.toneFor(name));
    return SizedBox.square(
      dimension: size,
      child: DecoratedBox(
        decoration: ShapeDecoration(
          color: background,
          shape: RoundedSuperellipseBorder(borderRadius: BorderRadius.all(Radius.circular(size * 0.32))),
        ),
        child: Icon(ToolGlyphs.iconFor(name), size: size * 0.6, color: foreground),
      ),
    );
  }
}
