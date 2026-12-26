import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/attachments.dart' show splitUploadedFiles;
import '../../state/chat_state.dart' show ChatState, CommandNotice, PendingPrompt, SendMode;
import '../../state/settings_state.dart';
import '../../state/hosts_state.dart' show activeHostProvider;
import '../common/brief_notice.dart';
import '../common/bleed.dart';
import '../features/feature_format.dart' show formatWhen;
import '../theme/theme.dart';
import 'agent/agent_cards.dart';
import 'agent/agent_images.dart';
import 'agent_item_filter.dart';
import 'chat_list.dart' show ChatRowList, StatusBarTop, replyStampOf;
import 'chat_rows.dart';
import 'chat_rows_cache.dart';
import 'native_chat_reader.dart';
import 'widgets/approval_card.dart';
import 'widgets/assistant_message.dart';
import 'widgets/attachments.dart' show HeldPicture, SentAttachments;
import 'widgets/change_card.dart';
import 'widgets/command_row.dart';
import 'widgets/message_stamp.dart';
import 'widgets/notice_row.dart';
import 'widgets/peer_message.dart';
import 'widgets/question_card.dart';
import 'widgets/tool_row.dart';
import 'widgets/turn_footnote.dart';
import 'widgets/user_bubble.dart';

/// An external agent's conversation drawn, scrolled and animated like a DSH
/// one: the same rows ([deriveRows]: tool groups, folded turns, footnotes,
/// change cards) in [ChatList]'s own list ([ChatRowList]), so a reply streams,
/// tool calls open and fold, the list follows the bottom and offers the way
/// back to it exactly as there.
class AgentChatList extends ConsumerStatefulWidget {
  const AgentChatList({
    super.key,
    required this.items,
    required this.turns,
    required this.running,
    this.transcript,
    this.approvals = const [],
    this.questions = const [],
    this.pending,
    this.onRespond,
    this.onAllowAlways,
    this.onAllowForSession,
    this.onAnswer,
    this.onDismissQuestion,
    this.onOpenSubagent,
    this.onQuote,
    this.onSecondLook,
    this.onOpenTurn,
    this.toTop,
    this.readOnly = false,
    this.scrollable = true,
    this.topPadding = 0,
    this.bottomPadding = 0,
    this.scrolledUnder,
  });

  final List<ChatItem> items;
  final List<TurnTrace> turns;
  final bool running;

  /// Compactions, command output and images come from here.
  final AgentTranscript? transcript;
  final List<ApprovalRequest> approvals;
  final List<UserQuestionRequest> questions;
  final PendingPrompt? pending;
  final ApprovalResponder? onRespond;
  final ApprovalAllowAll? onAllowAlways;
  final ApprovalAllowForSession? onAllowForSession;
  final QuestionResponder? onAnswer;
  final Future<void> Function(UserQuestionRequest request)? onDismissQuestion;
  final SubagentOpener? onOpenSubagent;

  /// 「引用」 on a message: the passage above the composer, as DSH's.
  final ValueChanged<String>? onQuote;

  /// 「叫别的 Agent 看看」, for the last reply.
  final VoidCallback? onSecondLook;

  /// A turn's footnote tapped: where the turn's steps are (DSH opens its
  /// trajectory there).
  final VoidCallback? onOpenTurn;

  /// As [ChatList.toTop].
  final StatusBarTop? toTop;

  /// A subagent's lane: nothing to answer from here.
  final bool readOnly;

  /// False: a plain column for a page that scrolls itself.
  final bool scrollable;

  /// Scrolling: the header's height, which the list runs on under (as
  /// [ChatList.topInset]); the first row starts 8 below it. Otherwise: the
  /// space above the rows.
  final double topPadding;

  /// Scrolling: how far the list reaches below the composer's top edge (as
  /// [ChatList.bottomInset], `ChatLayout.overlap` on a chat page). The list
  /// keeps its last line 8 above the composer and clear of the toolbar standing on
  /// it, and floats the jump-to-bottom button 12 above it. Otherwise: the
  /// space below the rows.
  final double bottomPadding;

  /// Set to how far content has scrolled under the header (0..1), as
  /// [ChatList.scrolledUnder].
  final ValueNotifier<double>? scrolledUnder;

  @override
  ConsumerState<AgentChatList> createState() => _AgentChatListState();
}

class _AgentChatListState extends ConsumerState<AgentChatList> {
  var _cache = ChatRowsCache();
  List<CommandNotice> _lastCommands = const [];
  List<TurnTrace> _lastTurns = const [];

  // The parent supplies a new closure on each build. Cached rows should still
  // call the current one without invalidating every draft update.
  void _secondLook() => widget.onSecondLook?.call();

  Future<void> _noRespond(ApprovalRequest _, ApprovalDecision _) async {}

  /// The one message whose time line shows (a tap on it), as DSH's.
  final _stamp = ValueNotifier<String?>(null);

  void _toggleStamp(String id) => _stamp.value = _stamp.value == id ? null : id;

  @override
  void dispose() {
    _reader?.close();
    _stamp.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(AgentChatList oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.readOnly != widget.readOnly || !identical(oldWidget.transcript, widget.transcript)) {
      _reader?.close();
    }
    if (oldWidget.transcript != widget.transcript ||
        oldWidget.readOnly != widget.readOnly ||
        oldWidget.onRespond != widget.onRespond ||
        oldWidget.onAllowAlways != widget.onAllowAlways ||
        oldWidget.onAllowForSession != widget.onAllowForSession ||
        oldWidget.onAnswer != widget.onAnswer ||
        oldWidget.onDismissQuestion != widget.onDismissQuestion ||
        oldWidget.onOpenSubagent != widget.onOpenSubagent ||
        oldWidget.onQuote != widget.onQuote ||
        oldWidget.onOpenTurn != widget.onOpenTurn ||
        (oldWidget.onSecondLook == null) != (widget.onSecondLook == null)) {
      _cache = ChatRowsCache();
    }
  }

  List<CommandNotice> _commands() {
    final transcript = widget.transcript;
    if (transcript == null) return const [];
    return [
      for (final c in transcript.compactions)
        CommandNotice(
          id: 'compact-${c.seq}',
          name: 'compact',
          seq: c.seq,
          done: c.done,
          success: c.ok,
          text:
              c.error ??
              c.summary ??
              (c.preTokens != null && c.postTokens != null
                  ? context.l10n.agentCompactedTokens(c.preTokens!, c.postTokens!)
                  : null),
        ),
      for (final o in transcript.outputs)
        CommandNotice(
          id: 'out-${o.seq}',
          name: o.label.replaceFirst(RegExp(r'^/'), '').isEmpty ? '!' : o.label.replaceFirst(RegExp(r'^/'), ''),
          seq: o.seq,
          done: true,
          text: o.text,
        ),
    ];
  }

  final _itemFilter = AgentItemFilter();

  static bool _same<T>(List<T> a, List<T> b, [bool Function(T a, T b)? equal]) {
    if (identical(a, b)) return true;
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (!(equal?.call(a[i], b[i]) ?? identical(a[i], b[i]))) return false;
    }
    return true;
  }

  static bool _sameCommand(CommandNotice a, CommandNotice b) =>
      a.id == b.id &&
      a.name == b.name &&
      a.seq == b.seq &&
      a.done == b.done &&
      a.success == b.success &&
      a.text == b.text;

  static bool _sameTurn(TurnTrace a, TurnTrace b) =>
      identical(a, b) ||
      (a.turn == b.turn &&
          a.startSeq == b.startSeq &&
          a.start == b.start &&
          a.endSeq == b.endSeq &&
          a.end == b.end &&
          identical(a.endReason, b.endReason) &&
          _same(a.spans, b.spans));

  List<ChatRow> _readerRows = const [];

  NativeChatLink? _reader;

  Object _readerScope() {
    final view = ref.read(agentChatProvider);
    return (
      ref.read(activeHostProvider),
      view.backendId,
      view.conversation,
      view.conversationKey,
      widget.readOnly,
      widget.onQuote != null,
      widget.transcript,
    );
  }

  bool get _needsInput => !widget.readOnly && (widget.approvals.isNotEmpty || widget.questions.isNotEmpty);

  void _readChat() {
    if (!mounted) return;
    if (_needsInput) {
      showBriefNotice(
        context,
        widget.approvals.isNotEmpty ? context.l10n.activityWaitingApproval : context.l10n.activityWaitingAnswer,
      );
      return;
    }
    final scope = _readerScope();
    _reader = NativeChatLink.open(
      context,
      _readerRows,
      scope: scope,
      isCurrent: () => mounted && _readerScope() == scope,
      onClosed: () => _reader = null,
      onQuote: widget.readOnly || widget.onQuote == null ? null : (text) => widget.onQuote?.call(text),
      running: widget.running,
      externalAgent: true,
    );
  }

  List<ChatRow> _rowsFor({required bool fold, required bool fluid}) {
    // AgentTranscript rematerializes commands and turns even for a text
    // delta. Keep equivalent objects so the shared cache can reuse its index.
    final commands = _commands();
    if (!_same(_lastCommands, commands, _sameCommand)) _lastCommands = commands;
    if (!_same(_lastTurns, widget.turns, _sameTurn)) _lastTurns = widget.turns;
    return _cache.update(
      ChatState(
        items: _itemFilter.project(widget.items, fluid: fluid),
        approvals: widget.approvals,
        questions: widget.readOnly ? const [] : widget.questions,
        pending: [?widget.pending],
        running: widget.running,
        commands: _lastCommands,
        turns: _lastTurns,
      ),
      foldTurns: fold,
    );
  }

  @override
  Widget build(BuildContext context) {
    final rows = _rowsFor(
      fold: ref.watch(settingsProvider.select((s) => s.foldCompletedTurns)),
      fluid: AppMotion.fluid(context),
    );
    _readerRows = rows;
    _reader?.update(rows, scope: _readerScope(), running: widget.running, needsInput: _needsInput);
    if (!widget.scrollable) {
      return Padding(
        padding: EdgeInsets.only(top: widget.topPadding, bottom: widget.bottomPadding),
        child: ChatRowList(rows: rows, rowIndex: _cache.index, buildRow: _row, turns: widget.turns, scrollable: false),
      );
    }
    return ChatRowList(
      rows: rows,
      rowIndex: _cache.index,
      buildRow: _row,
      turns: widget.turns,
      waiting: widget.readOnly ? 0 : widget.approvals.length + widget.questions.length,
      topInset: widget.topPadding,
      bottomInset: widget.bottomPadding,
      scrolledUnder: widget.scrolledUnder,
      toTop: widget.toTop,
    );
  }

  /// A sent message's pictures, right-aligned above its bubble as DSH's.
  Widget? _sentAttachments(String key, List<String> files) {
    final images = widget.transcript?.imagesOf(key) ?? const [];
    if (images.isEmpty && files.isEmpty) return null;
    final session = ref.read(agentChatProvider).session?.key ?? '';
    return SentAttachments.held(
      files: [for (final path in files) FileAttachment(name: path.split(RegExp(r'[\\/]')).last)],
      <HeldPicture>[
        for (final image in images)
          (
            tag: 'agent-img-$session-${image.id}',
            name: image.name,
            width: image.width,
            height: image.height,
            watch: (ref) => ref.watch(agentImageProvider((session, image.id))),
            read: (container) => container.read(agentImageProvider((session, image.id)).future),
          ),
      ],
    );
  }

  /// [child] with the pictures of row [key] under it, in the same column
  /// before they come as after: a call whose result brings pictures keeps
  /// its state (open, easing into place).
  Widget _withImages(Widget child, String key) {
    final images = widget.transcript?.imagesOf(key) ?? const [];
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        child,
        if (images.isNotEmpty) ...[const SizedBox(height: 8), AgentImageStrip(images: images)],
      ],
    );
  }

  Widget _reply(AssistantChatItem item, {required bool showActions, TurnTrace? footnote}) {
    final stamp = replyStampOf(item);
    return AssistantMessage(
      // A reply that has not begun ([AgentItemFilter]): mounted with nothing to
      // show, so it reveals its first words, and no dots in between.
      item: item.streaming && item.text.trim().isEmpty && item.reasoning.trim().isEmpty
          ? AssistantChatItem(
              id: item.id,
              rowKey: item.rowKey,
              turn: item.turn,
              step: item.step,
              text: '',
              reasoning: '',
            )
          : item,
      showActions: showActions,
      onReadChat: nativeChatReaderAvailable ? _readChat : null,
      onQuote: widget.readOnly ? null : widget.onQuote,
      onSecondLook:
          widget.readOnly ||
              widget.running ||
              widget.onSecondLook == null ||
              !identical(widget.items.whereType<AssistantChatItem>().lastOrNull, item)
          ? null
          : _secondLook,
      footnote: footnote == null ? null : TurnFootnote(trace: footnote, onTap: widget.onOpenTurn),
      onTap: stamp == null ? null : () => _toggleStamp(item.key),
      stamp: stamp == null ? null : MessageStampLine(id: item.key, open: _stamp, label: stamp),
    );
  }

  /// The files sent with a message show as cards, not as the paths the agent reads.
  Widget _sent(UserChatItem item, String key) {
    final peer = parsePeerDelivery(item.requestId, item.text);
    if (peer != null) {
      return PeerMessages(delivery: peer, items: widget.items, attachments: _sentAttachments('u${item.seq}', const []));
    }
    final (:text, :files) = splitUploadedFiles(item.text);
    return UserBubble(
      text: text,
      onReadChat: nativeChatReaderAvailable ? _readChat : null,
      attachments: _sentAttachments('u${item.seq}', files),
      onQuote: widget.readOnly ? null : widget.onQuote,
      onTap: () => _toggleStamp(key),
      stamp: MessageStampLine(id: key, open: _stamp, label: () => formatWhen(item.time), end: true),
    );
  }

  Widget _row(ChatRow row) {
    final respond = widget.readOnly ? _noRespond : (widget.onRespond ?? _noRespond);
    return switch (row) {
      UserRow(:final item, :final key) => _sent(item, key),
      // The same bubble the agent echoes, its pictures from this phone until then.
      PendingRow(:final prompt) => UserBubble(
        text: prompt.text,
        attachments: prompt.attachments.isEmpty ? null : SentAttachments.pending(prompt.attachments),
        pendingLabel: switch (prompt.mode) {
          SendMode.steer => context.l10n.agentSendSteer,
          SendMode.queue => context.l10n.agentQueued,
          _ => context.l10n.chatSending,
        },
      ),
      AssistantRow(:final item, :final showActions, :final footnote) => _withImages(
        _reply(item, showActions: showActions, footnote: footnote),
        item.rowKey ?? item.id,
      ),
      TurnFootnoteRow(:final trace) => Bleed(
        horizontal: 8,
        child: Align(
          alignment: Alignment.centerLeft,
          child: TurnFootnote(trace: trace, onTap: widget.onOpenTurn),
        ),
      ),
      ToolCallRow(:final item, :final card) => _withImages(
        ToolRow(
          item: item,
          card: card,
          onRespond: respond,
          onAllowAlways: widget.readOnly || !(item.pendingApproval?.offersAllowAlways ?? false)
              ? null
              : widget.onAllowAlways,
          onAllowForSession: widget.readOnly ? null : widget.onAllowForSession,
          onOpenSubagent: widget.onOpenSubagent,
        ),
        item.key,
      ),
      ToolGroupRow(:final tools, :final live) => ToolGroup(
        tools: tools,
        live: live,
        onRespond: respond,
        onAllowAlways: widget.readOnly ? null : widget.onAllowAlways,
        onAllowForSession: widget.readOnly ? null : widget.onAllowForSession,
        onOpenSubagent: widget.onOpenSubagent,
      ),
      final PeerTalkRow row => PeerTalk(row: row, self: ref.read(agentChatProvider).session?.backendId ?? ''),
      // The list draws the fold itself, with this for the rows inside.
      TurnProcessRow() => const SizedBox.shrink(),
      NoticeRowData(:final item) when !widget.readOnly && item.kind == 'codex-model-stalled' => Consumer(
        builder: (context, ref, _) {
          // ChatRowList retains the row while the cancel request is in flight.
          ref.watch(agentChatProvider);
          final stop = ref.read(agentChatProvider.notifier).stallStop(item);
          return NoticeRow(
            item: item,
            action: stop == null ? null : (label: context.l10n.chatStopGenerating, onPressed: stop),
          );
        },
      ),
      NoticeRowData(:final item) => NoticeRow(item: item),
      ChangeCardRow(:final files) => ChangeCard(files: files),
      ArtifactCardRow() => const SizedBox.shrink(),
      CommandNoticeRow(:final notice) => CommandRow(notice: notice),
      ApprovalRow(:final request) => ApprovalCard(
        request: request,
        onRespond: respond,
        onAllowAlways: widget.readOnly || !request.offersAllowAlways ? null : widget.onAllowAlways,
        onAllowForSession: widget.readOnly ? null : widget.onAllowForSession,
      ),
      QuestionRow(:final request) => agentQuestionCard(
        request: request,
        onAnswer: widget.onAnswer ?? (_, _) async {},
        onDismiss: widget.onDismissQuestion ?? (_) async {},
      ),
    };
  }
}
