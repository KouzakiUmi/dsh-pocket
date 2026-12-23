// 「历史会话」: the external agent's saved sessions on this Host, in every
// folder; a pick opens it in the chat. The drawer's list (its kept copy at
// once, the Host's behind it), newest first.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/app_sheet.dart';
import '../../common/empty_view.dart';
import '../../common/native_action_panel.dart' show nativeActionsProvider;
import '../../common/native_option_list.dart';
import '../../common/sheet_title_bar.dart';
import '../../common/status_dot.dart';
import '../../settings/settings_widgets.dart' show SettingsTile;
import '../../shell/drawer/agent_session_list.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';

typedef _HistoryChatOwner = ({String backendId, int conversation, String? conversationKey});

typedef _HistoryTarget = ({
  HostRef host,
  HostConnection? connection,
  Object? generation,
  String backend,
  String chatBackend,
  int conversation,
  String? conversationKey,
});

_HistoryTarget? _historyTarget({
  required HostRef host,
  required HostConnection? connection,
  required String? backend,
  required _HistoryChatOwner chat,
}) {
  if (backend == null) return null;
  return (
    host: host,
    connection: connection,
    generation: connection?.client.mux.generation,
    backend: backend,
    chatBackend: chat.backendId,
    conversation: chat.conversation,
    conversationKey: chat.conversationKey,
  );
}

_HistoryTarget? _readContainerTarget(ProviderContainer container) {
  final chat = container.read(agentChatProvider);
  return _historyTarget(
    host: container.read(activeHostProvider),
    connection: container.read(activeConnectionProvider).value,
    backend: container.read(activeAgentBackendProvider),
    chat: (backendId: chat.backendId, conversation: chat.conversation, conversationKey: chat.conversationKey),
  );
}

bool _sameHistoryTarget(_HistoryTarget a, _HistoryTarget b) =>
    a.host == b.host &&
    identical(a.connection, b.connection) &&
    identical(a.generation, b.generation) &&
    a.backend == b.backend &&
    a.chatBackend == b.chatBackend &&
    a.conversation == b.conversation &&
    a.conversationKey == b.conversationKey;

NativeOptionRow _nativeSessionRow({
  required L10n l10n,
  required AgentSessionRow row,
  required int busyColor,
  required VoidCallback? pick,
}) {
  final title = row.session.title.isEmpty ? l10n.commonNewChat : row.session.title;
  final detail = [
    if (row.running) l10n.shellCurrentlyRunning,
    if (agentSessionDetail(row.session, path: true) case final info when info.isNotEmpty) info,
  ].join(' · ');
  return NativeOptionRow({
    'kind': 'item',
    'title': title,
    if (detail.isNotEmpty) 'detail': detail,
    if (row.running) ...{'icon': AppIcons.running.codePoint, 'iconTint': busyColor},
    'selected': row.current,
  }, pick: pick);
}

/// The history of the agent on screen, [label] its name. [onPicked] runs once a
/// session is picked and the sheet has closed.
Future<void> showAgentHistorySheet(BuildContext context, {required String label, VoidCallback? onPicked}) async {
  final container = ProviderScope.containerOf(context, listen: false);
  final initial = _readContainerTarget(container);
  if (initial == null) return;
  var picked = false;
  await showAppSheet<void>(
    context,
    isScrollControlled: true,
    builder: (sheet) => AgentHistorySheet(
      label: label,
      onPick: (summary) {
        if (picked) return;
        final current = _readContainerTarget(container);
        if (current == null || !_sameHistoryTarget(initial, current)) {
          if (sheet.mounted) unawaited(Navigator.of(sheet).maybePop());
          return;
        }
        picked = true;
        Navigator.of(sheet).pop();
        unawaited(container.read(agentChatProvider.notifier).resume(summary));
        onPicked?.call();
      },
    ),
  );
}

class AgentHistorySheet extends ConsumerStatefulWidget {
  const AgentHistorySheet({super.key, required this.label, required this.onPick});

  final String label;
  final ValueChanged<AgentSessionSummary> onPick;

  @override
  ConsumerState<AgentHistorySheet> createState() => _AgentHistorySheetState();
}

class _AgentHistorySheetState extends ConsumerState<AgentHistorySheet> {
  late final _HistoryTarget? _initialTarget;
  bool _ownerLost = false;
  bool _picked = false;

  _HistoryTarget? _readTarget() {
    final chat = ref.read(agentChatProvider);
    return _historyTarget(
      host: ref.read(activeHostProvider),
      connection: ref.read(activeConnectionProvider).value,
      backend: ref.read(activeAgentBackendProvider),
      chat: (backendId: chat.backendId, conversation: chat.conversation, conversationKey: chat.conversationKey),
    );
  }

  bool _checkLiveTarget() {
    final initial = _initialTarget;
    if (_ownerLost || initial == null) return false;
    final current = _readTarget();
    if (current != null && _sameHistoryTarget(initial, current)) return true;
    _ownerLost = true;
    return false;
  }

  void _retireIfChanged(Object? _, Object? _) {
    if (_ownerLost) return;
    _checkLiveTarget();
  }

  void _pick(AgentSessionSummary summary) {
    if (!mounted || _picked || ModalRoute.of(context)?.isCurrent == false) return;
    if (!_checkLiveTarget()) return;
    _picked = true;
    widget.onPick(summary);
  }

  void _retry() {
    if (!mounted || _picked || ModalRoute.of(context)?.isCurrent == false) return;
    if (!_checkLiveTarget()) return;
    unawaited(ref.read(agentSessionsProvider(null).notifier).refresh());
  }

  @override
  void initState() {
    super.initState();
    _initialTarget = _readTarget();
    // What is kept shows at once; the Host's list comes in behind it.
    final sessions = ref.read(agentSessionsProvider(null).notifier);
    scheduleMicrotask(() {
      if (mounted && _checkLiveTarget()) sessions.refreshIfStale();
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    final native = ref.watch(nativeActionsProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider.select((c) => c.value));
    final backend = ref.watch(activeAgentBackendProvider);
    final chat = ref.watch(
      agentChatProvider.select(
        (v) => (backendId: v.backendId, conversation: v.conversation, conversationKey: v.conversationKey),
      ),
    );
    ref.listen(activeHostProvider, _retireIfChanged);
    ref.listen(activeConnectionProvider.select((c) => c.value), _retireIfChanged);
    ref.listen(activeAgentBackendProvider, _retireIfChanged);
    ref.listen(
      agentChatProvider.select(
        (v) => (backendId: v.backendId, conversation: v.conversation, conversationKey: v.conversationKey),
      ),
      _retireIfChanged,
    );
    final initial = _initialTarget;
    final target = _historyTarget(host: host, connection: connection, backend: backend, chat: chat);
    if (!_ownerLost && (initial == null || target == null || !_sameHistoryTarget(initial, target))) {
      _ownerLost = true;
    }
    final sameOwner = !_ownerLost;
    final list = ref.watch(agentSessionsProvider(null));
    final rows = ref.watch(agentSessionRowsProvider(null));
    final Widget body;
    if (native) {
      final List<NativeOptionRow> nativeRows;
      if (!sameOwner) {
        nativeRows = [
          NativeOptionRow({'kind': 'empty', 'title': l10n.agentBackendHistoryEmpty, 'icon': AppIcons.empty.codePoint}),
        ];
      } else if (rows.isNotEmpty) {
        final busyColor = StatusDot.colorFor(context, StatusTone.busy).toARGB32();
        nativeRows = [
          for (final row in rows)
            _nativeSessionRow(
              l10n: l10n,
              row: row,
              busyColor: busyColor,
              pick: _picked ? null : () => _pick(row.session),
            ),
        ];
      } else if (!list.loaded && !list.failed) {
        nativeRows = [
          NativeOptionRow({'kind': 'loading', 'title': l10n.shellLoadingChatsEllipsis}),
        ];
      } else if (list.failed) {
        nativeRows = [
          NativeOptionRow({
            'kind': 'empty',
            'title': l10n.agentBackendHistoryFailed,
            'icon': AppIcons.offline.codePoint,
          }),
          NativeOptionRow({
            'kind': 'item',
            'title': l10n.commonRetry,
            'icon': AppIcons.retry.codePoint,
          }, pick: _picked ? null : _retry),
        ];
      } else {
        nativeRows = [
          NativeOptionRow({'kind': 'empty', 'title': l10n.agentBackendHistoryEmpty, 'icon': AppIcons.empty.codePoint}),
        ];
      }
      final rowIds = sameOwner ? [for (final row in rows) '${row.session.id.length}:${row.session.id}'].join(',') : '';
      body = NativeOptionList(
        id: 'agent-history',
        scope: (_initialTarget, target, sameOwner, list.loaded, list.failed, rowIds),
        rows: nativeRows,
      );
    } else if (!sameOwner) {
      body = Padding(
        padding: const EdgeInsets.fromLTRB(24, 8, 24, 32),
        child: Text(
          l10n.agentBackendHistoryEmpty,
          textAlign: TextAlign.center,
          style: TextStyle(color: colors.textTertiary),
        ),
      );
    } else if (rows.isNotEmpty) {
      body = SingleChildScrollView(
        child: SheetGroup(
          margin: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 0, SheetTitleBar.inset, 12),
          children: [
            for (final row in rows)
              SettingsTile(
                key: ValueKey(row.session.id),
                title: row.session.title.isEmpty ? l10n.commonNewChat : row.session.title,
                titleMaxLines: 2,
                subtitle: switch (agentSessionDetail(row.session, path: true)) {
                  '' => null,
                  final detail => detail,
                },
                value: row.running ? const StatusDot(tone: StatusTone.busy, size: 7) : null,
                onTap: _picked ? null : () => _pick(row.session),
              ),
          ],
        ),
      );
    } else if (!list.loaded && !list.failed) {
      body = const AgentSessionSkeleton(shrinkWrap: true);
    } else if (list.failed) {
      body = Padding(
        padding: const EdgeInsets.only(bottom: 16),
        child: EmptyView(
          compact: true,
          icon: AppIcons.offline,
          title: l10n.agentBackendHistoryFailed,
          actionLabel: l10n.commonRetry,
          onAction: _retry,
        ),
      );
    } else {
      body = Padding(
        padding: const EdgeInsets.fromLTRB(24, 8, 24, 32),
        child: Text(
          l10n.agentBackendHistoryEmpty,
          textAlign: TextAlign.center,
          style: TextStyle(color: colors.textTertiary),
        ),
      );
    }
    return SafeArea(
      top: false,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.8),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(l10n.agentBackendHistoryTitle(widget.label)),
            Flexible(child: body),
            if (native) const SizedBox(height: 4),
          ],
        ),
      ),
    );
  }
}
