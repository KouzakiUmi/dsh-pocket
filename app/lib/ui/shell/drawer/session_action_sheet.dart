import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../state/drawer_view_state.dart';
import '../../../state/session_deletion_state.dart';
import '../../../state/sessions_state.dart';
import '../../common/app_sheet.dart';
import '../../common/native_action_panel.dart';
import '../../theme/app_icons.dart';
import 'session_deletion.dart';

/// Shared by the active drawer and the archive. Capability updates replace
/// the whole snapshot, including the disabled reason and the action bindings.
class SessionActionSheet extends ConsumerWidget {
  const SessionActionSheet({
    super.key,
    required this.title,
    required this.sessionId,
    required this.owner,
    required this.rows,
    required this.onDelete,
    this.archived = false,
    this.detail,
    this.extra = const [],
  });

  final String title, sessionId;
  final SessionDeletionOwner? owner;
  final List<PanelAction> rows;
  final VoidCallback onDelete;
  final bool archived;
  final String? detail;
  final List<PanelActionGroup> extra;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final scope = ref.watch(drawerScopeProvider);
    final ids = [sessionId];
    if (archived) ref.watch(sessionsProvider);
    final reason = sessionDeletionDisabledReason(
      context,
      available: ref.watch(sessionDeletionAvailableProvider),
      busy: ref.watch(sessionDeletionBusyProvider),
      sessions: archived ? ref.read(sessionsProvider.notifier).archivedSessions : scope?.sessions ?? const [],
      ids: ids,
    );
    final current = owner?.isCurrent(ref) == true;
    final enabled = current && reason == null && scope?.readOnly == false;
    final groups = [
      PanelActionGroup([
        ...rows,
        PanelAction(
          context.l10n.shellDeletePermanently,
          enabled ? onDelete : null,
          key: const ValueKey('session-delete-action'),
          icon: AppIcons.delete,
          hint: !current ? context.l10n.shellDeleteOwnerChanged : reason ?? context.l10n.shellDeleteNoUndo,
          danger: true,
        ),
      ]),
      ...extra,
    ];
    return SafeArea(
      top: false,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.8),
        child: ref.watch(nativeActionsProvider)
            ? NativeActionPanel(title: title, detail: detail, groups: groups)
            : SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    SheetHeader(title),
                    if (detail case final text?)
                      Padding(
                        padding: const EdgeInsets.fromLTRB(kSheetGutter, 0, kSheetGutter, 8),
                        child: Text(
                          text,
                          style: Theme.of(context).textTheme.bodyMedium
                              ?.copyWith(color: Theme.of(context).colorScheme.onSurfaceVariant),
                        ),
                      ),
                    for (final group in groups)
                      SheetGroup(title: group.title, children: [for (final row in group.rows) _tile(context, row)]),
                    const SizedBox(height: 12),
                  ],
                ),
              ),
      ),
    );
  }

  Widget _tile(BuildContext context, PanelAction row) {
    final color = row.danger && row.onTap != null ? Theme.of(context).colorScheme.error : null;
    return ListTile(
      key: row.key,
      enabled: row.onTap != null,
      leading: Icon(row.icon, color: color),
      title: Text(row.label, style: row.danger ? TextStyle(color: color) : null),
      subtitle: row.hint == null ? null : Text(row.hint!),
      trailing: row.working
          ? const SizedBox.square(dimension: 16, child: CircularProgressIndicator(strokeWidth: 1.8))
          : null,
      onTap: row.onTap,
    );
  }
}
