import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/status_chip.dart';
import '../../providers/provider_widgets.dart' show FormSmallButton;
import '../../shell/page_frame.dart';
import '../../theme/theme.dart';
import '../agent_chat_list.dart';
import '../tool_view.dart';
import 'agent_sheet_owner.dart';

/// A subagent's own conversation (Claude's Agent tool, Codex's collab
/// agents): what it was asked, what it ran and said, how it ended.
class AgentLanePage extends ConsumerStatefulWidget {
  const AgentLanePage({super.key, required this.callId});

  final String callId;

  static Route<void> route(String callId) => MaterialPageRoute<void>(builder: (_) => AgentLanePage(callId: callId));

  @override
  ConsumerState<AgentLanePage> createState() => _AgentLanePageState();
}

class _AgentLanePageState extends ConsumerState<AgentLanePage> {
  /// The subagent's saved conversation, read when a resumed session has none
  /// of it: the pages so far, oldest first.
  final _events = <Map<String, Object?>>[];
  AgentSubagentPage? _page;
  AgentTranscript? _saved;
  var _loading = false;

  /// The conversation this page was opened on. Another one taking the screen
  /// may hold a lane under the same [callId]: it is not this page's.
  late final HostRef _host;
  late final String _backendId;
  late final int _conversation;
  String? _conversationId;

  /// The subagent whose lane this page reads, and the lane itself: read anew
  /// under the same call id with another subagent, it is not shown what was
  /// read for the earlier one.
  String? _agentId;
  AgentLane? _lane;
  var _ownerLost = false;

  /// The saved conversation was to be read on opening, and has not been yet.
  var _wanted = false;

  String get callId => widget.callId;

  @override
  void initState() {
    super.initState();
    final view = ref.read(agentChatProvider);
    _host = ref.read(activeHostProvider);
    _backendId = view.backendId;
    _conversation = view.conversation;
    _conversationId = view.sessionId;
    final lane = view.transcript.lanes[callId];
    _agentId = lane?.agentId;
    _lane = lane;
    if (lane != null && lane.transcript.items.isEmpty) {
      _wanted = true;
      unawaited(_load());
    }
  }

  /// Whether the screen still shows the conversation this page was opened on.
  /// Once it does not, it stays so: a switch away and back loads the
  /// conversation anew, and what this page asked for belongs to the first visit.
  bool _owner() {
    if (_ownerLost) return false;
    final view = ref.read(agentChatProvider);
    // A conversation not known at opening (nothing was shown yet) is the first
    // one to arrive; the page is not locked while nothing is loaded.
    final own =
        ref.read(activeHostProvider) == _host &&
        view.backendId == _backendId &&
        view.conversation == _conversation &&
        (_conversationId ??= view.sessionId) == view.sessionId;
    if (!own) _ownerLost = true;
    return own;
  }

  /// A host, connection or conversation change: show what is still this
  /// page's, and ask for what could not be asked while the Host was away.
  /// Losing and finding the Host again, or its session ending, keeps the
  /// conversation: the page goes on with it.
  void _changed() {
    if (!mounted) return;
    if (_owner() && _wanted) unawaited(_load());
    setState(() {});
  }

  Future<void> _load() async {
    if (!_owner()) return;
    final view = ref.read(agentChatProvider);
    final lane = view.transcript.lanes[callId];
    final agentId = lane?.agentId;
    if (agentId == null || _loading || !view.connected) return;
    _loading = true;
    final page = await ref.read(agentChatProvider.notifier).subagentHistory(agentId, before: _page);
    if (!mounted) return;
    _loading = false;
    // The Host answered late: only the conversation and the subagent that
    // asked may show it. A lane re-keyed where it is (its call id becoming
    // the subagent's own id) is still the one that asked.
    if (page == null || !_owner()) return;
    final now = ref.read(agentChatProvider).transcript.lanes[callId];
    if (!identical(now, lane) && now?.agentId != agentId) return;
    _wanted = false;
    if (page.events.isEmpty) return;
    setState(() {
      _page = page;
      _events.insertAll(0, page.events);
      _saved = AgentTranscript(lane: true)..reset(_events);
    });
  }

  /// Stops the subagent this page shows, in the conversation it was opened on.
  void _stop(String agentId) {
    if (!_owner()) return;
    final view = ref.read(agentChatProvider);
    if (!view.connected || !view.capabilities.subagents) return;
    if (view.transcript.lanes[callId]?.agentId != agentId) return;
    Feel.tick();
    unawaited(ref.read(agentChatProvider.notifier).stopSubagent(agentId));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = DshColors.of(context);
    listenForAgentSheetChanges(ref, _changed);
    if (!_owner()) {
      return AppPage(
        title: l10n.agentLaneTitle,
        slivers: [
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(24, 8, 24, 32),
              child: Text(
                l10n.engineSecretTargetChanged,
                textAlign: TextAlign.center,
                style: TextStyle(color: colors.textTertiary),
              ),
            ),
          ),
        ],
      );
    }
    // Every push rebuilds the lane from the live transcript.
    ref.watch(agentChatProvider.select((v) => v.revision));
    final view = ref.read(agentChatProvider);
    final lane = view.transcript.lanes[callId];
    if (lane?.agentId case final String id when id != _agentId) {
      if (_agentId != null && !identical(lane, _lane)) {
        _page = null;
        _saved = null;
        _events.clear();
      }
      _agentId = id;
    }
    _lane = lane;
    final tool = view.items.whereType<ToolChatItem>().where((t) => t.callId == callId).firstOrNull;
    final prompt = tool == null ? null : ToolView.of(tool).arg('prompt');
    final running = lane?.status == 'running';
    final connected = view.connected;
    final (tone, state) = switch (lane?.status) {
      'running' => (StatusTone.busy, l10n.agentLaneRunning),
      'completed' => (StatusTone.ok, l10n.agentLaneDone),
      'failed' => (StatusTone.error, l10n.agentLaneFailed),
      'cancelled' => (StatusTone.idle, l10n.agentLaneCancelled),
      _ => (StatusTone.idle, l10n.agentLaneUnknown),
    };
    final facts = [
      if (lane?.model != null) lane!.model!,
      if (lane?.toolUses != null) l10n.agentLaneTools(lane!.toolUses!),
      if (lane?.tokens != null) l10n.agentLaneTokens(lane!.tokens!),
      if (lane?.durationMs != null) '${(lane!.durationMs! / 1000).toStringAsFixed(1)}s',
    ];
    final items = lane?.transcript.items ?? const <ChatItem>[];
    final saved = _saved;
    final agentId = lane?.agentId;
    final canStop = running && agentId != null && connected && view.capabilities.subagents;
    bool openLane(String id) {
      if (view.transcript.lanes[id] == null || !_owner()) return false;
      Navigator.of(context).push(AgentLanePage.route(id));
      return true;
    }

    return AppPage(
      title: lane?.description.isNotEmpty == true ? lane!.description : l10n.agentLaneTitle,
      slivers: [
        SliverToBoxAdapter(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(20, 4, 20, 8),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    AnimatedStatusDot(tone: tone, size: 7),
                    const SizedBox(width: 6),
                    Text(state, style: theme.textTheme.labelMedium?.copyWith(color: colors.textTertiary)),
                    if (facts.isNotEmpty) ...[
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          facts.join(' · '),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: AppType.tabular(theme.textTheme.labelMedium!.copyWith(color: colors.textTertiary)),
                        ),
                      ),
                    ] else
                      const Spacer(),
                    if (canStop)
                      FormSmallButton(
                        label: l10n.commonStop,
                        onPressed: () {
                          _stop(agentId);
                        },
                      ),
                  ],
                ),
                if (!connected)
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text(
                      l10n.agentBackendOffline,
                      style: theme.textTheme.labelMedium?.copyWith(color: colors.textTertiary),
                    ),
                  ),
                if (lane?.summary?.isNotEmpty == true) ...[
                  const SizedBox(height: 8),
                  Text(lane!.summary!, style: theme.textTheme.bodyMedium),
                ],
                if (_page?.hasOlder ?? false)
                  Center(
                    child: FormSmallButton(label: l10n.agentLaneEarlier, onPressed: () => unawaited(_load())),
                  ),
              ],
            ),
          ),
        ),
        if (saved != null)
          SliverToBoxAdapter(
            child: AgentChatList(
              items: saved.items,
              turns: saved.turns,
              running: false,
              transcript: saved,
              readOnly: true,
              scrollable: false,
              onOpenSubagent: openLane,
              topPadding: 8,
              bottomPadding: items.isEmpty ? 24 : 0,
            ),
          ),
        SliverToBoxAdapter(
          child: AgentChatList(
            items: [
              if (saved == null && prompt != null && prompt.trim().isNotEmpty)
                UserChatItem(
                  seq: -1,
                  time: DateTime.fromMillisecondsSinceEpoch(0),
                  text: prompt,
                  images: const [],
                  files: const [],
                ),
              ...items,
            ],
            turns: lane?.transcript.turns ?? const [],
            running: running,
            transcript: lane?.transcript,
            readOnly: true,
            scrollable: false,
            onOpenSubagent: openLane,
            topPadding: 8,
            bottomPadding: 24,
          ),
        ),
      ],
    );
  }
}
