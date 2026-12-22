// Permanent deletion is separate from archive and never has an undo window.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show SessionSummary;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/drawer_view_state.dart';
import '../../../state/session_deletion_state.dart';
import '../../../state/sessions_state.dart';
import '../../common/app_dialog.dart';
import '../../common/native_action_panel.dart';
import '../../theme/theme.dart';
import '../sessions_drawer.dart' show sessionTitle;

/// A disabled destructive control always explains why it cannot be used.
///
/// Three distinct situations, three different answers: still finding out
/// ("checking" / "temporarily unavailable"), the Host's own refusal, and a
/// deletion that is fine to offer. "Not answered yet" is never reported as
/// "this host does not support it".
String? sessionDeletionDisabledReason(
  BuildContext context, {
  required AsyncValue<SessionDeletionSupport> available,
  required bool busy,
  required Iterable<SessionSummary> sessions,
  required Iterable<String> ids,
}) {
  final l10n = context.l10n;
  if (busy) return l10n.shellDeletingChats;
  if (available.hasError) return l10n.shellDeleteUnavailable;
  if (available.isLoading) return l10n.shellDeleteChecking;
  // Exhaustive on purpose: a new capability state must decide its copy here,
  // and "not asked yet" can never quietly borrow the Host's refusal.
  final String? capability = switch (available.value) {
    null || SessionDeletionSupport.unknown =>
      // No live connection or no ready mux generation: nothing was asked, so
      // say "try again once connected", not "unsupported".
      l10n.shellDeleteUnavailable,
    SessionDeletionSupport.supported => null,
    SessionDeletionSupport.unsupported => l10n.shellDeleteUnsupported,
  };
  if (capability != null) return capability;
  final rows = {for (final row in sessions) row.sessionId: row};
  if (ids.any((id) => rows[id] == null)) return l10n.shellDeleteInventoryChanged;
  if (ids.any((id) => rows[id]!.running)) return l10n.shellDeleteRunning;
  return null;
}

Widget _actionDialog(Key key, NativeActionPanel panel) => Dialog(
  key: key,
  child: ConstrainedBox(
    constraints: const BoxConstraints(maxWidth: 440),
    child: Padding(padding: const EdgeInsets.only(top: 12), child: panel),
  ),
);

Future<void> deleteSelectionFlow(BuildContext context, WidgetRef ref) async {
  final chosen = ref.read(drawerSelectionProvider);
  if (chosen == null || chosen.isEmpty) return;
  final owner = captureSessionDeletionOwner(ref);
  if (owner == null) return;
  try {
    await deleteSessionsFlow(context, ref, chosen.toList(), owner: owner, selection: chosen);
  } finally {
    owner.close();
  }
}

/// [owner] must predate every sheet in the intent (including a row's action
/// sheet). Its irrevocable lease prevents A -> B -> A from reviving consent.
Future<void> deleteSessionsFlow(
  BuildContext context,
  WidgetRef ref,
  List<String> ids, {
  required SessionDeletionOwner owner,
  Set<String>? selection,
  bool archived = false,
}) async {
  // A selection is an intent. Recreating it with the same ids does not
  // transfer the user's consent to the new selection.
  bool canConfirm(WidgetRef ref) {
    if (!owner.isCurrent(ref)) return false;
    if (selection != null && !identical(ref.read(drawerSelectionProvider), selection)) return false;
    final scope = ref.read(drawerScopeProvider);
    if (scope == null || scope.readOnly) return false;
    final reason = sessionDeletionDisabledReason(
      ref.context,
      available: ref.read(sessionDeletionAvailableProvider),
      busy: ref.read(sessionDeletionBusyProvider),
      sessions: archived ? ref.read(sessionsProvider.notifier).archivedSessions : scope.sessions,
      ids: ids,
    );
    return reason == null;
  }

  if (ids.isEmpty || !canConfirm(ref)) return;
  final rows = archived
      ? ref.read(sessionsProvider.notifier).archivedSessions
      : ref.read(drawerScopeProvider)!.sessions;
  final titles = {for (final row in rows) row.sessionId: sessionTitle(row)};
  final native = ref.read(nativeActionsProvider);
  final confirmed = await showAppDialog<bool>(
    context: context,
    builder: (dialog) => Consumer(
      builder: (context, ref, _) {
        // Rebuild on capability/connection changes; confirmation itself still
        // checks the lease synchronously immediately before it returns consent.
        final available = ref.watch(sessionDeletionAvailableProvider);
        final busy = ref.watch(sessionDeletionBusyProvider);
        final scope = ref.watch(drawerScopeProvider);
        final reason = sessionDeletionDisabledReason(
          context,
          available: available,
          busy: busy,
          sessions: archived
              ? ref.read(sessionsProvider.notifier).archivedSessions
              : scope?.sessions ?? const <SessionSummary>[],
          ids: ids,
        );
        if (archived) ref.watch(sessionsProvider);
        final current =
            owner.isCurrent(ref) && (selection == null || identical(ref.watch(drawerSelectionProvider), selection));
        final title = ids.length == 1
            ? context.l10n.shellDeleteChatConfirmation(titles[ids.single] ?? ids.single)
            : context.l10n.shellDeleteChatsConfirmation(ids.length);
        final warning = current
            ? [context.l10n.shellDeleteWarning, ?reason].join('\n\n')
            : context.l10n.shellDeleteOwnerChanged;
        final enabled = current && reason == null && scope?.readOnly == false;
        void confirm() => Navigator.pop(dialog, canConfirm(ref));
        void cancel() => Navigator.pop(dialog, false);
        const key = ValueKey('session-delete-confirmation');
        if (native) {
          return _actionDialog(
            key,
            NativeActionPanel(
              title: title,
              detail: warning,
              groups: [
                PanelActionGroup([
                  PanelAction(context.l10n.commonCancel, cancel),
                  PanelAction(context.l10n.shellDeletePermanently, enabled ? confirm : null, danger: true),
                ]),
              ],
            ),
          );
        }
        return AlertDialog(
          key: key,
          title: Text(title),
          content: SingleChildScrollView(child: Text(warning)),
          actions: [
            TextButton(onPressed: cancel, child: Text(context.l10n.commonCancel)),
            FilledButton(
              key: const ValueKey('session-delete-confirm'),
              style: FilledButton.styleFrom(backgroundColor: Theme.of(context).colorScheme.error),
              onPressed: enabled ? confirm : null,
              child: Text(context.l10n.shellDeletePermanently),
            ),
          ],
        );
      },
    ),
  );
  if (!context.mounted || confirmed != true || !canConfirm(ref)) return;
  // One thud for the lot, however many were picked.
  Feel.thud();
  final navigator = Navigator.of(context, rootNavigator: true);
  final progress = DialogRoute<void>(
    context: context,
    barrierDismissible: false,
    builder: (context) => PopScope(
      canPop: false,
      child: native
          ? _actionDialog(
              const ValueKey('session-delete-progress'),
              NativeActionPanel(busy: true, detail: context.l10n.shellDeletingChats),
            )
          : AlertDialog(
              key: const ValueKey('session-delete-progress'),
              content: Row(
                children: [
                  const SizedBox.square(dimension: 24, child: CircularProgressIndicator(strokeWidth: 2)),
                  const SizedBox(width: 16),
                  Expanded(child: Text(context.l10n.shellDeletingChats)),
                ],
              ),
            ),
    ),
  );
  unawaited(navigator.push(progress));
  List<String> deleted;
  Map<String, String> failures;
  try {
    final result = await ref.read(sessionDeletionProvider.notifier).delete(ids, owner: owner);
    if (!context.mounted || result.retired || !owner.isCurrent(ref)) return;
    deleted = result.deleted;
    failures = result.failures;
  } catch (_) {
    if (!context.mounted || !owner.isCurrent(ref)) return;
    deleted = const [];
    failures = {for (final id in ids) id: 'failed'};
  } finally {
    // Remove only our own route, never a host switcher's or another dialog.
    if (navigator.mounted && progress.isActive) navigator.removeRoute(progress);
  }
  if (!context.mounted || !owner.isCurrent(ref)) return;
  if (selection != null) {
    if (!identical(ref.read(drawerSelectionProvider), selection)) return;
    final notifier = ref.read(drawerSelectionProvider.notifier);
    if (failures.isEmpty) {
      notifier.end();
    } else {
      // Successful rows disappear only after server acknowledgement. Failed
      // rows stay selected so they can be inspected or explicitly retried.
      notifier.setAll(failures.keys);
    }
    if (!context.mounted || !owner.isCurrent(ref)) return;
    final current = ref.read(drawerSelectionProvider);
    final selectionChanged = failures.isEmpty
        ? current != null
        : current == null || current.length != failures.length || !current.containsAll(failures.keys);
    if (selectionChanged) return;
  }
  if (failures.isEmpty) {
    _showDeletionReceipt(context, deleted.length);
    return;
  }
  await showAppDialog<void>(
    context: context,
    builder: (dialog) => native
        ? _actionDialog(
            const ValueKey('session-delete-failures'),
            NativeActionPanel(
              title: context.l10n.shellDeletePartial(deleted.length, failures.length),
              detail: [
                for (final entry in failures.entries)
                  '${titles[entry.key]}\n${sessionDeletionFailureText(context, entry.value)} (${entry.value})',
              ].join('\n\n'),
              groups: [
                PanelActionGroup([PanelAction(context.l10n.commonDone, () => Navigator.pop(dialog))]),
              ],
            ),
          )
        : AlertDialog(
            key: const ValueKey('session-delete-failures'),
            title: Text(context.l10n.shellDeletePartial(deleted.length, failures.length)),
            content: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  for (final entry in failures.entries)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 12),
                      child: Text(
                        '${titles[entry.key] ?? entry.key}\n${entry.key}\n${sessionDeletionFailureText(context, entry.value)} (${entry.value})',
                      ),
                    ),
                ],
              ),
            ),
            actions: [TextButton(onPressed: () => Navigator.pop(dialog), child: Text(context.l10n.commonDone))],
          ),
  );
}

// Drawer, sidebar and archive search share a single transient receipt. Keep it
// out of Scaffold layout so neither the drawer nor the composer is displaced.
final _receipts = Expando<OverlayEntry>();

void _showDeletionReceipt(BuildContext context, int count) {
  final overlay = Overlay.of(context);
  final text = context.l10n.shellChatsDeleted(count);
  _receipts[overlay]
    ?..remove()
    ..dispose();
  late final OverlayEntry entry;
  void close() {
    if (!identical(_receipts[overlay], entry)) return;
    _receipts[overlay] = null;
    entry
      ..remove()
      ..dispose();
  }

  entry = OverlayEntry(
    // Keep the expiry timer running if another route covers this one.
    maintainState: true,
    builder: (_) => _DeletionReceipt(text: text, close: close),
  );
  _receipts[overlay] = entry;
  overlay.insert(entry);
}

class _DeletionReceipt extends StatefulWidget {
  const _DeletionReceipt({required this.text, required this.close});

  final String text;
  final VoidCallback close;

  @override
  State<_DeletionReceipt> createState() => _DeletionReceiptState();
}

class _DeletionReceiptState extends State<_DeletionReceipt> {
  late final Timer _timer;

  @override
  void initState() {
    super.initState();
    _timer = Timer(const Duration(seconds: 4), widget.close);
  }

  @override
  void dispose() {
    _timer.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final chrome = DshSurfaces.maybeOf(context)?.chrome;
    return Positioned(
      top: 0,
      left: 0,
      right: 0,
      child: SafeArea(
        bottom: false,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 440),
              child: Material(
                key: const ValueKey('session-delete-receipt'),
                elevation: 4,
                color: chrome?.fallbackFill ?? theme.colorScheme.surfaceContainerHigh,
                shape: DshThemeStyle.of(context).cardShape(chrome?.hairline, chrome?.hairlineWidth),
                child: Padding(
                  padding: const EdgeInsetsDirectional.only(start: 16, end: 4),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Flexible(child: Semantics(liveRegion: true, child: Text(widget.text))),
                      const SizedBox(width: 8),
                      TextButton(onPressed: widget.close, child: Text(context.l10n.commonClose)),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

String sessionDeletionFailureText(BuildContext context, String code) => switch (code) {
  'session-active' => context.l10n.shellDeleteRunning,
  'session-related' => context.l10n.shellDeleteRelated,
  'writer-held' => context.l10n.shellDeleteWriterHeld,
  'not-found' => context.l10n.shellDeleteNotFound,
  'unavailable' => context.l10n.shellDeleteUnavailable,
  'connection-lost' => context.l10n.shellDeleteConnectionLost,
  'busy' => context.l10n.shellDeletingChats,
  'archive-pending' => context.l10n.shellDeleteArchivePending,
  'inventory-changed' => context.l10n.shellDeleteInventoryChanged,
  'protocol-error' => context.l10n.shellDeleteProtocolError,
  'not-attempted' => context.l10n.shellDeleteNotAttempted,
  _ => context.l10n.shellDeleteFailed,
};
