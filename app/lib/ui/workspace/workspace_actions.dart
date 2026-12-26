// What can be done to a workspace, shared by the drawer's switcher and the
// management page: add one (folder picker → `workspace/create`), and the
// per-workspace sheet (rename, pin, group, new conversation there, remove).

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/connection_state.dart';
import '../../state/deepseek_import_state.dart';
import '../../state/hosts_state.dart';
import '../../state/sessions_state.dart';
import '../../state/workspaces_state.dart';
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/list_page_row.dart';
import '../common/native_action_panel.dart';
import '../common/sheet_navigator.dart';
import '../common/sheet_title_bar.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'deepseek_import_pane.dart';
import 'directory_picker.dart';
import 'text_prompt.dart';
import 'workspace_format.dart';
import '../common/brief_notice.dart';

bool usesNativeWorkspaceUi(BuildContext context) =>
    !kIsWeb && ProviderScope.containerOf(context, listen: false).read(operatingSystemProvider) == 'android';

// Host-local workspace IDs may be reused on another computer. Keep the
// originating connection through directory selection and confirmation dialogs.
bool Function() _workspaceOwner(ProviderContainer container) {
  final host = container.read(activeHostProvider);
  final client = container.read(activeConnectionProvider).value?.client;
  return () =>
      container.read(activeHostProvider) == host &&
      identical(container.read(activeConnectionProvider).value?.client, client);
}

// Returning to the original host must not revalidate an unanswered dialog.
Future<T?> _workspaceAnswer<T>(ProviderContainer container, Future<T?> Function() ask) async {
  var retired = false;
  final host = container.listen(activeHostProvider, (_, _) => retired = true);
  final connection = container.listen(
    activeConnectionProvider.select((state) => state.value?.client),
    (_, _) => retired = true,
  );
  try {
    final result = await ask();
    return retired ? null : result;
  } finally {
    connection.close();
    host.close();
  }
}

/// Picks a folder and registers it as a workspace, then shows that
/// workspace in the drawer. Returns it, or null when dismissed or failed.
Future<Workspace?> addWorkspace(BuildContext context) async {
  final l10n = context.l10n;
  final container = ProviderScope.containerOf(context, listen: false);
  final messenger = ScaffoldMessenger.maybeOf(context);
  final current = _workspaceOwner(container);
  final path = await _workspaceAnswer(
    container,
    () => showDirectoryPicker(context, title: l10n.remoteWorkspaceAdd, confirmLabel: l10n.commonAdd),
  );
  if (path == null || !context.mounted || !current()) return null;
  try {
    final workspace = await container.read(workspacesProvider.notifier).add(path);
    if (!context.mounted || !current()) return null;
    final prefs = container.read(workspacePrefsProvider.notifier);
    if (parentFolder(path) case final parent?) await prefs.remember(parent);
    if (!context.mounted || !current()) return null;
    await prefs.select(workspace.workspaceId);
    messenger?.showBriefNotice(l10n.remoteWorkspaceAdded(workspaceTitle(workspace)));
    return workspace;
  } catch (e) {
    messenger?.showSnackBar(SnackBar(content: Text(workspaceErrorText(e, fallback: l10n.remoteWorkspaceErrAdd))));
    return null;
  }
}

/// Conversation counts per workspace among the drawer's conversations.
final workspaceCountsProvider = Provider<Map<String, int>>((ref) {
  final visible = [for (final s in ref.watch(sessionsProvider).value ?? const <SessionSummary>[]) s.sessionId];
  return {
    for (final w in ref.watch(workspacesProvider).workspaces) w.workspaceId: workspaceConversationCount(w, visible),
  };
});

/// 「N 个对话」, or 「没有对话」.
String conversationCountLabel(int n) => n == 0 ? appL10n.remoteWorkspaceNoChats : appL10n.remoteWorkspaceChatCount(n);

/// The per-workspace sheet. [onNewConversation] starts a conversation there
/// (the caller decides where the chat is).
Future<void> showWorkspaceActions(BuildContext context, Workspace workspace, {VoidCallback? onNewConversation}) {
  final container = ProviderScope.containerOf(context, listen: false);
  final messenger = ScaffoldMessenger.maybeOf(context);
  final native = usesNativeWorkspaceUi(context);
  final current = _workspaceOwner(container);
  return showAppSheet<void>(
    context,
    isScrollControlled: true,
    builder: (sheet) {
      void closeAnd(VoidCallback run) {
        if (!context.mounted || !current()) return;
        Navigator.of(sheet).pop();
        run();
      }

      void rename() => closeAnd(() => _rename(context, container, messenger, workspace.workspaceId));
      void remove() => closeAnd(() => _remove(context, container, messenger, workspace.workspaceId));
      final create = onNewConversation == null ? null : () => closeAnd(onNewConversation);
      final navigator = SheetNavigator(
        root: (_) => native
            ? _NativeWorkspaceActions(
                workspaceId: workspace.workspaceId,
                onRename: rename,
                onRemove: remove,
                onNewConversation: create,
              )
            : _WorkspaceActions(
                workspaceId: workspace.workspaceId,
                onRename: rename,
                onRemove: remove,
                onNewConversation: create,
              ),
      );
      if (!native) return navigator;
      return Consumer(
        builder: (context, ref, _) {
          ref.watch(activeHostProvider);
          ref.watch(activeConnectionProvider);
          if (current()) return navigator;
          return NativeActionPanel(
            title: context.l10n.remoteWorkspace,
            groups: [
              PanelActionGroup([PanelAction(context.l10n.commonBack, () => Navigator.of(sheet).pop())]),
            ],
          );
        },
      );
    },
  );
}

Future<void> _rename(
  BuildContext context,
  ProviderContainer container,
  ScaffoldMessengerState? messenger,
  String id,
) async {
  final l10n = context.l10n;
  final current = container.read(workspacesProvider).byId(id);
  if (current == null || !context.mounted) return;
  final owned = _workspaceOwner(container);
  final title = await _workspaceAnswer(container, () => askWorkspaceTitle(context, workspaceTitle(current)));
  if (title == null || title.isEmpty || title == current.title || !context.mounted || !owned()) return;
  try {
    await container.read(workspacesProvider.notifier).rename(id, title);
  } catch (e) {
    messenger?.showSnackBar(SnackBar(content: Text(workspaceErrorText(e, fallback: l10n.remoteWorkspaceErrRename))));
  }
}

Future<void> _remove(
  BuildContext context,
  ProviderContainer container,
  ScaffoldMessengerState? messenger,
  String id,
) async {
  final l10n = context.l10n;
  final current = container.read(workspacesProvider).byId(id);
  if (current == null || !context.mounted) return;
  final name = workspaceTitle(current);
  final owned = _workspaceOwner(container);
  final ok = await _workspaceAnswer(container, () => confirmRemoveWorkspace(context, name));
  if (ok != true || !context.mounted || !owned()) return;
  try {
    await container.read(workspacesProvider.notifier).remove(id);
    messenger?.showBriefNotice(l10n.remoteWorkspaceRemoved(name));
  } catch (e) {
    messenger?.showSnackBar(SnackBar(content: Text(workspaceErrorText(e, fallback: l10n.remoteWorkspaceErrRemove))));
  }
}

/// 「重命名工作区」: the new title, or null.
Future<String?> askWorkspaceTitle(BuildContext context, String initial) => showTextPrompt(
  context,
  title: context.l10n.remoteWorkspaceRename,
  initial: initial,
  hint: context.l10n.remoteWorkspaceName,
  maxLength: 80,
  validate: (v) => v.isEmpty ? context.l10n.remoteWorkspaceNameRequired : null,
);

/// 「移除「name」？」 — the folder and its conversations stay.
Future<bool> confirmRemoveWorkspace(BuildContext context, String name) async {
  final l10n = context.l10n;
  final ok = await showAppDialog<bool>(
    context: context,
    builder: (dialog) => AlertDialog(
      title: Text(l10n.remoteWorkspaceRemoveTitle(name)),
      content: Text(l10n.remoteWorkspaceRemoveBody),
      actions: [
        TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
        FilledButton(
          style: FilledButton.styleFrom(
            backgroundColor: DshColors.of(dialog).danger,
            foregroundColor: DshColors.of(dialog).onDanger,
          ),
          onPressed: () => Navigator.pop(dialog, true),
          child: Text(l10n.remoteWorkspaceRemove),
        ),
      ],
    ),
  );
  return ok == true;
}

class _WorkspaceActions extends ConsumerWidget {
  const _WorkspaceActions({
    required this.workspaceId,
    required this.onRename,
    required this.onRemove,
    this.onNewConversation,
  });

  final String workspaceId;
  final VoidCallback onRename;
  final VoidCallback onRemove;
  final VoidCallback? onNewConversation;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final workspace = ref.watch(workspacesProvider.select((s) => s.byId(workspaceId)));
    final prefs = ref.watch(workspacePrefsProvider);
    final count = ref.watch(workspaceCountsProvider.select((c) => c[workspaceId] ?? 0));
    final local = ref.watch(activeConnectionProvider.select((c) => c.value?.isLocal ?? true));
    final theme = Theme.of(context);
    final colors = DshColors.of(context);
    if (workspace == null) {
      // Removed elsewhere while the sheet was open.
      return SafeArea(top: false, child: SheetTitleBar(l10n.remoteWorkspace));
    }
    final pinned = prefs.pinned.contains(workspaceId);
    final group = prefs.groups[workspaceId];
    const margin = EdgeInsets.fromLTRB(SheetTitleBar.inset, 0, SheetTitleBar.inset, 12);
    return SafeArea(
      top: false,
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(workspaceTitle(workspace)),
            // Where it is and what's in it, quietly under the title.
            Padding(
              padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 0, SheetTitleBar.inset, 16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    displayPath(workspace.path, local: local),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: AppType.monoLabel(color: theme.colorScheme.onSurfaceVariant),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    conversationCountLabel(count),
                    style: AppType.tabular(theme.textTheme.bodySmall!.copyWith(color: colors.textTertiary)),
                  ),
                ],
              ),
            ),
            SheetGroup(
              margin: margin,
              children: [
                if (onNewConversation != null)
                  ListPageRow(
                    icon: AppIcons.newChat,
                    title: l10n.remoteWorkspaceNewChatHere,
                    chevron: false,
                    onTap: onNewConversation,
                  ),
                if (ref.watch(deepSeekImportLimitsProvider).value != null)
                  ListPageRow(
                    icon: AppIcons.download,
                    title: l10n.dsImportTitle,
                    onTap: () => SheetNavigator.of(context).push((_) => DeepSeekImportPane(workspaceId: workspaceId)),
                  ),
                ListPageRow(icon: AppIcons.rename, title: l10n.commonRename, chevron: false, onTap: onRename),
                ListPageRow(
                  icon: pinned ? AppIcons.pinActive : AppIcons.pin,
                  title: pinned ? l10n.remoteWorkspaceUnpin : l10n.commonPin,
                  chevron: false,
                  onTap: () => ref.read(workspacePrefsProvider.notifier).setPinned(workspaceId, !pinned),
                ),
                ListPageRow(
                  icon: AppIcons.workspaceGroup,
                  title: l10n.remoteWorkspaceGroup,
                  value: group ?? l10n.remoteWorkspaceUngrouped,
                  onTap: () => SheetNavigator.of(context).push((_) => _GroupPicker(workspaceId: workspaceId)),
                ),
              ],
            ),
            SheetGroup(
              margin: margin,
              children: [
                ListPageRow(
                  icon: AppIcons.remove,
                  title: l10n.remoteWorkspaceRemoveAction,
                  danger: true,
                  chevron: false,
                  onTap: onRemove,
                ),
              ],
            ),
            const SizedBox(height: 4),
          ],
        ),
      ),
    );
  }
}

class _NativeWorkspaceActions extends ConsumerStatefulWidget {
  const _NativeWorkspaceActions({
    required this.workspaceId,
    required this.onRename,
    required this.onRemove,
    this.onNewConversation,
  });

  final String workspaceId;
  final VoidCallback onRename;
  final VoidCallback onRemove;
  final VoidCallback? onNewConversation;

  @override
  ConsumerState<_NativeWorkspaceActions> createState() => _NativeWorkspaceActionsState();
}

class _NativeWorkspaceActionsState extends ConsumerState<_NativeWorkspaceActions> {
  int _revision = 0;

  void _reset() {
    if (mounted) setState(() => _revision++);
  }

  void _push(WidgetBuilder page) {
    // NativeActionPanel is one-shot. Replace it before pushing so the root
    // menu is usable again when the secondary page returns.
    _reset();
    SheetNavigator.of(context).push(page);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final workspace = ref.watch(workspacesProvider.select((s) => s.byId(widget.workspaceId)));
    if (workspace == null) return NativeActionPanel(title: l10n.remoteWorkspace);
    final prefs = ref.watch(workspacePrefsProvider);
    final count = ref.watch(workspaceCountsProvider.select((c) => c[workspace.workspaceId] ?? 0));
    final connection = ref.watch(activeConnectionProvider);
    final local = connection.value?.isLocal ?? true;
    final pinned = prefs.pinned.contains(workspace.workspaceId);
    final group = prefs.groups[workspace.workspaceId];
    return NativeActionPanel(
      key: ValueKey(_revision),
      title: workspaceTitle(workspace),
      detail: '${displayPath(workspace.path, local: local)} · ${conversationCountLabel(count)}',
      groups: [
        PanelActionGroup([
          if (widget.onNewConversation != null)
            PanelAction(l10n.remoteWorkspaceNewChatHere, widget.onNewConversation, icon: AppIcons.newChat),
          if (ref.watch(deepSeekImportLimitsProvider).value != null)
            PanelAction(
              l10n.dsImportTitle,
              () => _push((_) => DeepSeekImportPane(workspaceId: workspace.workspaceId)),
              icon: AppIcons.download,
            ),
          PanelAction(l10n.commonRename, widget.onRename, icon: AppIcons.rename),
          PanelAction(pinned ? l10n.remoteWorkspaceUnpin : l10n.commonPin, () async {
            await ref.read(workspacePrefsProvider.notifier).setPinned(workspace.workspaceId, !pinned);
            _reset();
          }, icon: pinned ? AppIcons.pinActive : AppIcons.pin),
          PanelAction(
            l10n.remoteWorkspaceGroup,
            () => _push((_) => _NativeGroupPicker(workspaceId: workspace.workspaceId)),
            icon: AppIcons.workspaceGroup,
            hint: group ?? l10n.remoteWorkspaceUngrouped,
          ),
        ]),
        PanelActionGroup([
          PanelAction(l10n.remoteWorkspaceRemoveAction, widget.onRemove, icon: AppIcons.remove, danger: true),
        ]),
      ],
    );
  }
}

class _NativeGroupPicker extends ConsumerStatefulWidget {
  const _NativeGroupPicker({required this.workspaceId});

  final String workspaceId;

  @override
  ConsumerState<_NativeGroupPicker> createState() => _NativeGroupPickerState();
}

class _NativeGroupPickerState extends ConsumerState<_NativeGroupPicker> {
  int _revision = 0;

  void _reset() {
    if (mounted) setState(() => _revision++);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final groups = ref.watch(workspaceGroupsProvider);
    ref.watch(activeConnectionProvider);
    final current = ref.watch(workspacePrefsProvider.select((p) => p.groups[widget.workspaceId]));
    final prefs = ref.read(workspacePrefsProvider.notifier);
    final sheet = SheetNavigator.of(context);

    Future<void> pick(String? group) async {
      if (!mounted || !sheet.canPop) return;
      await prefs.setGroup(widget.workspaceId, group);
      if (mounted && sheet.mounted && sheet.canPop) sheet.pop();
    }

    return NativeActionPanel(
      key: ValueKey(_revision),
      title: l10n.remoteWorkspaceGroup,
      groups: [
        PanelActionGroup([
          PanelAction(
            l10n.remoteWorkspaceUngrouped,
            () => pick(null),
            icon: current == null ? AppIcons.selected : AppIcons.workspace,
          ),
          for (final group in groups)
            PanelAction(group, () => pick(group), icon: current == group ? AppIcons.selected : AppIcons.workspaceGroup),
        ]),
        PanelActionGroup([
          PanelAction(l10n.remoteWorkspaceNewGroup, () async {
            final name = await askGroupName(context);
            if (!mounted) return;
            if (name == null || name.isEmpty) {
              _reset();
              return;
            }
            await pick(name);
          }, icon: AppIcons.add),
          PanelAction(l10n.commonBack, sheet.pop, icon: AppIcons.back),
        ]),
      ],
    );
  }
}

/// 「分组」: no group, the groups in use, or a new one.
class _GroupPicker extends ConsumerWidget {
  const _GroupPicker({required this.workspaceId});

  final String workspaceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final groups = ref.watch(workspaceGroupsProvider);
    final current = ref.watch(workspacePrefsProvider.select((p) => p.groups[workspaceId]));
    final scheme = Theme.of(context).colorScheme;
    final prefs = ref.read(workspacePrefsProvider.notifier);
    final sheet = SheetNavigator.of(context);

    Widget check(bool on) => on ? Icon(AppIcons.selected, size: 20, color: scheme.primary) : const SizedBox(width: 20);

    Future<void> pick(String? group) async {
      await prefs.setGroup(workspaceId, group);
      sheet.pop();
    }

    Future<void> create() async {
      final name = await askGroupName(context);
      if (name == null || name.isEmpty) return;
      await pick(name);
    }

    const margin = EdgeInsets.fromLTRB(SheetTitleBar.inset, 0, SheetTitleBar.inset, 12);
    return SafeArea(
      top: false,
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(l10n.remoteWorkspaceGroup),
            SheetGroup(
              margin: margin,
              children: [
                Semantics(
                  key: const ValueKey('workspace-group-ungrouped'),
                  selected: current == null,
                  inMutuallyExclusiveGroup: true,
                  child: ListPageRow(
                    icon: AppIcons.workspace,
                    title: l10n.remoteWorkspaceUngrouped,
                    trailing: check(current == null),
                    onTap: () => pick(null),
                  ),
                ),
                for (final g in groups)
                  Semantics(
                    key: ValueKey('workspace-group-$g'),
                    selected: current == g,
                    inMutuallyExclusiveGroup: true,
                    child: ListPageRow(
                      icon: AppIcons.workspaceGroup,
                      title: g,
                      trailing: check(current == g),
                      onTap: () => pick(g),
                    ),
                  ),
              ],
            ),
            SheetGroup(
              margin: margin,
              children: [
                ListPageRow(icon: AppIcons.add, title: l10n.remoteWorkspaceNewGroup, chevron: false, onTap: create),
              ],
            ),
            const SizedBox(height: 4),
          ],
        ),
      ),
    );
  }
}

/// 「新建分组」: the group's name, or null.
Future<String?> askGroupName(BuildContext context) => showTextPrompt(
  context,
  title: context.l10n.remoteWorkspaceNewGroup,
  hint: context.l10n.remoteWorkspaceGroupName,
  confirm: context.l10n.commonCreate,
  maxLength: 24,
  validate: (v) => v.isEmpty ? context.l10n.remoteWorkspaceNameRequired : null,
);

/// Shows [workspaceId] in the drawer and opens a new conversation (created
/// there on the first message).
void startConversationIn(WidgetRef ref, String workspaceId) {
  unawaited(ref.read(workspacePrefsProvider.notifier).select(workspaceId));
  ref.read(currentSessionProvider.notifier).select(null);
}
