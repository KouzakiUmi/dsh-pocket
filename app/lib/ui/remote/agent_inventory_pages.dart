// What an open conversation with an external agent has loaded on the Host —
// its MCP servers, skills and subagents, the instruction files it reads — as
// a card on Agent 设置 and a page for each.
//
// ```
//     扩展与指令
//   ╭ ⧉ MCP 服务器                     3 个 › ╮
//   │ ✦ 技能与子代理                     5 个 › │
//   ╰ ▤ 指令文件                        2 个 › ╯
// ```
//
// Read from the open session (`inventory`): without one the card says when it
// will show, and a Host that predates it asks to be updated.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show DshException;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_settings_state.dart';
import '../common/app_sheet.dart';
import '../common/list_page_row.dart';
import '../common/sheet_title_bar.dart';
import '../common/status_dot.dart' show StatusTone;
import '../features/feature_format.dart';
import '../features/feature_widgets.dart';
import '../features/native_feature_page.dart';
import '../providers/provider_widgets.dart' show ProviderDot;
import '../settings/settings_widgets.dart' show SettingsTile;
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_instruction_file_page.dart';

/// The pages the card leads to.
enum AgentInventoryPart { mcp, skills, instructions }

/// 扩展与指令 on [backendId]'s settings page.
class AgentInventoryCard extends ConsumerWidget {
  const AgentInventoryCard({super.key, required this.backendId});

  final String backendId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final async = ref.watch(agentInventoryProvider(backendId));
    final inventory = async.asData?.value;
    Widget card(List<Widget> rows) => Padding(
      padding: const EdgeInsets.only(bottom: 24),
      child: ListPageCard(title: l10n.agentInventoryGroup, children: rows),
    );
    // Nothing to list yet: one quiet row saying when there will be.
    Widget quiet(String why, {VoidCallback? onTap}) => card([
      ListPageRow(
        icon: AppIcons.pluginInventory,
        iconColor: DshColors.of(context).textTertiary,
        title: l10n.agentInventoryAll,
        subtitle: why,
        onTap: onTap,
      ),
    ]);
    if (async.hasError && !async.isLoading) {
      return agentOpUnsupported(async.error)
          ? quiet(l10n.agentInventoryUpdateHost)
          : quiet(l10n.agentInventoryFailed, onTap: () => ref.invalidate(agentInventoryProvider(backendId)));
    }
    if (!async.isLoading && inventory == null) return quiet(l10n.agentInventoryLater);
    final genericAcp = backendId.startsWith('acp:');
    String? count(int? n) => switch (n) {
      null => null,
      0 => l10n.agentInventoryNone,
      final n => l10n.agentInventoryCount(n),
    };
    void open(AgentInventoryPart part) =>
        unawaited(Navigator.of(context).push(AgentInventoryPage.route(backendId, part)));
    return card([
      ListPageRow(
        icon: AppIcons.pluginInventory,
        title: l10n.agentInventoryMcp,
        subtitle: genericAcp ? l10n.agentInventoryMcpClientOnly : null,
        subtitleMaxLines: 2,
        value: genericAcp ? null : count(inventory?.mcpServers.length),
        onTap: () => open(AgentInventoryPart.mcp),
      ),
      ListPageRow(
        icon: AppIcons.skill,
        title: l10n.agentInventorySkills,
        subtitle: genericAcp ? l10n.agentInventoryCliManaged : null,
        value: genericAcp
            ? null
            : count(inventory == null ? null : inventory.skills.length + inventory.subagents.length),
        onTap: () => open(AgentInventoryPart.skills),
      ),
      ListPageRow(
        icon: AppIcons.instructions,
        title: l10n.agentInventoryInstructions,
        subtitle: genericAcp ? l10n.agentInventoryCliManaged : null,
        value: genericAcp ? null : count(inventory?.instructionFiles.where((f) => f.exists).length),
        onTap: () => open(AgentInventoryPart.instructions),
      ),
    ]);
  }
}

/// One [part] of what [backendId]'s open conversation has loaded.
class AgentInventoryPage extends ConsumerWidget {
  const AgentInventoryPage({super.key, required this.backendId, required this.part});

  static Route<void> route(String backendId, AgentInventoryPart part) => MaterialPageRoute<void>(
    builder: (_) => AgentInventoryPage(backendId: backendId, part: part),
  );

  final String backendId;
  final AgentInventoryPart part;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final async = ref.watch(agentInventoryProvider(backendId));
    final agent =
        ref
            .watch(agentBackendsProvider.select((s) => s.value?.backends.where((b) => b.id == backendId).firstOrNull))
            ?.label ??
        backendId;
    final title = switch (part) {
      AgentInventoryPart.mcp => l10n.agentInventoryMcp,
      AgentInventoryPart.skills => l10n.agentInventorySkills,
      AgentInventoryPart.instructions => l10n.agentInventoryInstructions,
    };
    final inventory = async.asData?.value;
    final owner = ref.watch(agentInventoryOwnerProvider(backendId));
    final caps = ref.watch(
      agentChatProvider.select(
        (chat) => (reconnect: chat.capabilities.mcpReconnect, toggle: chat.capabilities.mcpToggle),
      ),
    );
    bool ownsList() =>
        context.mounted &&
        owner != null &&
        identical(ref.read(agentInventoryOwnerProvider(backendId)), owner) &&
        identical(ref.read(agentInventoryProvider(backendId)).asData?.value, inventory);

    void openFile(String path, bool exists) {
      if (!ownsList()) return;
      unawaited(
        Navigator.of(context)
            .push(AgentInstructionFilePage.route(backendId: backendId, path: path, exists: exists, owner: owner!)),
      );
    }

    void showServer(String name, bool off) {
      if (!ownsList()) return;
      unawaited(_mcpActions(context, ref, name, off: off, ownsList: ownsList));
    }

    final empty = switch (part) {
      AgentInventoryPart.mcp => l10n.agentInventoryNoMcp,
      AgentInventoryPart.skills => l10n.agentInventoryNoSkills,
      AgentInventoryPart.instructions => l10n.agentInventoryNoInstructions,
    };
    final genericAcp = backendId.startsWith('acp:');
    bool canManage(String status) => caps.toggle || (caps.reconnect && status != 'disabled');

    Widget nativePage() {
      final data = NativeSettingsData(l10n);
      final groups = <NativeRow>[];
      if (async.hasError && !async.isLoading) {
        groups.add(
          data.group('error', '', [
            if (agentOpUnsupported(async.error))
              data.info('unsupported', l10n.agentInventoryUpdateHost, l10n.agentInventoryUpdateHostHint)
            else
              data.link(
                'retry',
                l10n.commonRetry,
                () => ref.invalidate(agentInventoryProvider(backendId)),
                detail: featureErrorText(l10n.agentInventoryFailed, async.error!),
              ),
          ]),
        );
      } else if (inventory != null) {
        switch (part) {
          case AgentInventoryPart.mcp:
            if (inventory.mcpServers.isNotEmpty) {
              groups.add(
                data.group('servers', '', [
                  for (final (index, server) in inventory.mcpServers.indexed)
                    data.entry(
                      'server-$index',
                      server.name,
                      AppIcons.pluginInventory,
                      !genericAcp && canManage(server.status)
                          ? () => showServer(server.name, server.status == 'disabled')
                          : null,
                      detail: _serverDetail(
                        l10n,
                        server.status,
                        server.toolCount,
                        server.scope,
                        acpManaged: genericAcp,
                      ),
                    ),
                ]),
              );
            }
          case AgentInventoryPart.skills:
            if (inventory.skills.isNotEmpty) {
              groups.add(
                data.group('skills', l10n.agentContextSkills, [
                  for (final (index, skill) in inventory.skills.indexed)
                    data.info('skill-$index', skill.name, skill.description ?? ''),
                ]),
              );
            }
            if (inventory.subagents.isNotEmpty) {
              groups.add(
                data.group('agents', l10n.hubTabSubagents, [
                  for (final (index, agent) in inventory.subagents.indexed)
                    data.info('agent-$index', agent.name, agent.description ?? ''),
                ]),
              );
            }
          case AgentInventoryPart.instructions:
            if (inventory.instructionFiles.isNotEmpty) {
              groups.add(
                data.group('files', '', [
                  for (final (index, file) in inventory.instructionFiles.indexed)
                    data.entry(
                      'file-$index',
                      instructionFileName(file.path),
                      file.exists ? AppIcons.instructions : AppIcons.fileNew,
                      () => openFile(file.path, file.exists),
                      detail: _fileDetail(l10n, file.path, file.exists, file.scope),
                    ),
                ]),
              );
            }
        }
      }
      final hasEntries = inventory != null && groups.isNotEmpty;
      if (groups.isEmpty) {
        final status = async.isLoading
            ? l10n.stateLoading
            : inventory == null
            ? l10n.agentInventoryLater
            : genericAcp
            ? (part == AgentInventoryPart.mcp ? l10n.agentInventoryMcpClientOnly : l10n.agentInventoryCliManaged)
            : empty;
        groups.add(data.group('state', '', [data.info('status', status, '')]));
      }
      final note = genericAcp
          ? (part == AgentInventoryPart.mcp ? l10n.agentInventoryMcpClientOnly : l10n.agentInventoryCliManaged)
          : null;
      return NativeSettingsPage(
        title: title,
        subtitle: note ?? (hasEntries ? l10n.agentInventoryNote(agent) : null),
        data: data,
        groups: groups,
        scope: (backendId, part, owner, inventory, caps, async.isLoading, async.error),
      );
    }

    if (ref.watch(nativeActionsProvider)) return nativePage();

    final List<Widget> children;
    if (async.hasError && !async.isLoading) {
      children = [
        if (agentOpUnsupported(async.error))
          FeatureMessage(
            icon: AppIcons.checkUpdate,
            title: l10n.agentInventoryUpdateHost,
            body: l10n.agentInventoryUpdateHostHint,
          )
        else
          FeatureMessage.error(
            title: l10n.agentInventoryFailed,
            error: async.error!,
            onRetry: () => ref.invalidate(agentInventoryProvider(backendId)),
          ),
      ];
    } else if (inventory == null) {
      children = [
        if (async.isLoading)
          const FeatureLoading()
        else
          FeatureMessage(icon: AppIcons.pluginInventory, title: l10n.agentInventoryLater),
      ];
    } else {
      final rows = switch (part) {
        AgentInventoryPart.mcp => _mcp(context, inventory.mcpServers, showServer, canManage, genericAcp: genericAcp),
        AgentInventoryPart.skills => _skills(context, inventory.skills, inventory.subagents),
        AgentInventoryPart.instructions => _instructions(context, inventory.instructionFiles, openFile),
      };
      final note = genericAcp
          ? (part == AgentInventoryPart.mcp ? l10n.agentInventoryMcpClientOnly : l10n.agentInventoryCliManaged)
          : null;
      children = rows.isEmpty
          ? [FeatureMessage(icon: AppIcons.pluginInventory, title: note ?? empty)]
          : [...rows, if (note != null) FeatureNote(note) else FeatureNote(l10n.agentInventoryNote(agent))];
    }
    return AppPage.list(title: title, children: children);
  }

  /// A server's actions in the open session: reconnect it, turn it on or off.
  Future<void> _mcpActions(
    BuildContext context,
    WidgetRef ref,
    String name, {
    required bool off,
    required bool Function() ownsList,
  }) async {
    final l10n = context.l10n;
    final caps = ref.read(agentChatProvider).capabilities;
    final native = ref.read(nativeActionsProvider);
    final choices = [
      if (caps.mcpReconnect && !off) (reconnect: true, icon: AppIcons.refresh, title: l10n.agentMcpReconnect),
      if (caps.mcpToggle)
        (
          reconnect: false,
          icon: off ? AppIcons.completed : AppIcons.stopped,
          title: off ? l10n.agentMcpEnable : l10n.agentMcpDisable,
        ),
    ];
    if (choices.isEmpty) return;
    final reconnect = await showAppSheet<bool>(
      context,
      builder: (sheet) => SafeArea(
        top: false,
        child: native
            ? NativeActionPanel(
                title: name,
                groups: [
                  PanelActionGroup([
                    for (final item in choices)
                      PanelAction(item.title, () => Navigator.pop(sheet, item.reconnect), icon: item.icon),
                  ]),
                ],
              )
            : Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  SheetTitleBar(name),
                  SheetGroup(
                    margin: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                    children: [
                      for (final item in choices)
                        SettingsTile(
                          icon: item.icon,
                          tinted: false,
                          chevron: false,
                          title: item.title,
                          onTap: () => Navigator.pop(sheet, item.reconnect),
                        ),
                    ],
                  ),
                  const SizedBox(height: 20),
                ],
              ),
      ),
    );
    if (reconnect == null || !context.mounted || !ownsList() || ModalRoute.of(context)?.isCurrent != true) return;
    final current = ref.read(agentChatProvider).capabilities;
    if (reconnect ? !current.mcpReconnect : !current.mcpToggle) return;
    final controller = ref.read(agentChatProvider.notifier);
    try {
      if (reconnect) {
        await controller.reconnectMcp(name);
      } else {
        await controller.setMcpEnabled(name, enabled: off);
      }
    } on DshException catch (error) {
      if (context.mounted && ownsList() && ModalRoute.of(context)?.isCurrent == true) {
        ScaffoldMessenger.maybeOf(context)
            ?.showSnackBar(SnackBar(content: Text(l10n.agentMcpActionFailed(error.message))));
      }
    }
    if (ownsList()) ref.invalidate(agentInventoryProvider(backendId));
  }

  List<Widget> _mcp(
    BuildContext context,
    List<({String name, String status, int? toolCount, String? scope})> servers,
    void Function(String, bool) showServer,
    bool Function(String) canManage, {
    bool genericAcp = false,
  }) {
    final l10n = context.l10n;
    if (servers.isEmpty) return const [];
    return [
      ListPageCard(
        children: [
          for (final server in servers)
            ListPageRow(
              icon: AppIcons.pluginInventory,
              title: server.name,
              subtitle: _serverDetail(l10n, server.status, server.toolCount, server.scope, acpManaged: genericAcp),
              onTap: !genericAcp && canManage(server.status)
                  ? () => showServer(server.name, server.status == 'disabled')
                  : null,
              trailing: ProviderDot(switch (server.status) {
                'connected' => StatusTone.ok,
                'failed' => StatusTone.error,
                'needs-auth' => StatusTone.warn,
                'disabled' || 'unknown' => StatusTone.idle,
                // Generic ACP reports unknown/unmapped (legacy pending) statuses as unreported, not busy.
                _ when genericAcp => StatusTone.idle,
                _ => StatusTone.busy,
              }),
            ),
        ],
      ),
    ];
  }

  List<Widget> _skills(
    BuildContext context,
    List<({String name, String? description, String? scope})> skills,
    List<({String name, String? description})> subagents,
  ) {
    final l10n = context.l10n;
    ListPageRow row(IconData icon, String name, String? description) =>
        ListPageRow(icon: icon, title: name, subtitle: description, subtitleMaxLines: 2);
    return [
      if (skills.isNotEmpty)
        ListPageCard(
          title: l10n.agentContextSkills,
          children: [for (final skill in skills) row(AppIcons.skill, skill.name, skill.description)],
        ),
      if (skills.isNotEmpty && subagents.isNotEmpty) const SizedBox(height: 24),
      if (subagents.isNotEmpty)
        ListPageCard(
          title: l10n.hubTabSubagents,
          children: [for (final agent in subagents) row(AppIcons.subagents, agent.name, agent.description)],
        ),
    ];
  }

  List<Widget> _instructions(
    BuildContext context,
    List<({String path, String scope, bool exists})> files,
    void Function(String, bool) openFile,
  ) {
    final l10n = context.l10n;
    if (files.isEmpty) return const [];
    return [
      ListPageCard(
        children: [
          for (final file in files)
            ListPageRow(
              icon: file.exists ? AppIcons.instructions : AppIcons.fileNew,
              title: instructionFileName(file.path),
              subtitle: _fileDetail(l10n, file.path, file.exists, file.scope),
              chevron: true,
              onTap: () => openFile(file.path, file.exists),
            ),
        ],
      ),
    ];
  }
}

String? _scope(L10n l10n, String? scope) => switch (scope) {
  'project' => l10n.agentScopeProject,
  'user' => l10n.agentScopeUser,
  'local' => l10n.agentScopeLocal,
  _ => null,
};

String _serverDetail(L10n l10n, String status, int? toolCount, String? scope, {bool acpManaged = false}) => [
  switch (status) {
    'connected' => l10n.agentMcpConnected,
    'failed' => l10n.agentMcpFailed,
    'needs-auth' => l10n.agentMcpNeedsAuth,
    'disabled' => l10n.agentMcpDisabled,
    'unknown' => l10n.agentInventoryMcpStatusUnreported,
    _ when acpManaged => l10n.agentInventoryMcpStatusUnreported,
    _ => l10n.agentMcpPending,
  },
  if (toolCount != null) l10n.agentMcpTools(toolCount),
  ?_scope(l10n, scope),
].join(' · ');

String _fileDetail(L10n l10n, String path, bool exists, String scope) =>
    [?_scope(l10n, scope), exists ? path : l10n.agentInstructionNew].join(' · ');
