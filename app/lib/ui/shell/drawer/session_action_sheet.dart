import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../state/drawer_view_state.dart';
import '../../../state/session_deletion_state.dart';
import '../../../state/sessions_state.dart';
import '../../common/app_sheet.dart';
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
  final List<Widget> rows;
  final VoidCallback onDelete;
  final bool archived;
  final String? detail;
  final List<SheetGroup> extra;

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
      SheetGroup(children: [
        ...rows,
        sessionActionTile(
          context,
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
        child: SingleChildScrollView(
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
              ...groups,
              const SizedBox(height: 12),
            ],
          ),
        ),
      ),
    );
  }
}

Widget sessionActionTile(
  BuildContext context,
  String label,
  VoidCallback? onTap, {
  required IconData icon,
  Key? key,
  String? hint,
  bool danger = false,
  bool working = false,
}) {
  final color = danger && onTap != null ? Theme.of(context).colorScheme.error : null;
  return ListTile(
    key: key,
    enabled: onTap != null,
    leading: Icon(icon, color: color),
    title: Text(label, style: danger ? TextStyle(color: color) : null),
    subtitle: hint == null ? null : Text(hint),
    trailing: working ? const SizedBox.square(dimension: 16, child: CircularProgressIndicator(strokeWidth: 1.8)) : null,
    onTap: onTap,
  );
}
