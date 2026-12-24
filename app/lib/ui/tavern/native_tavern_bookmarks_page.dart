// Android mirror of 本局 › 书签. Dart keeps the bookmark list, branch switch,
// jump, removal and every stale-callback fence. Kotlin only renders stable
// positional settings rows; a native failure never falls back to Flutter.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_bookmarks.dart';
import '../../tavern/tavern_jump.dart';
import '../../tavern/tavern_provider.dart';
import '../bots/bot_format.dart' show shortTime;
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_bookmarks_page.dart';

typedef _BookmarkRouteTicket = ({
  int generation,
  String chatId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _BookmarkTicket = ({
  _BookmarkRouteTicket route,
  int revision,
  List<TavernBookmark> marks,
  TavernBookmark mark,
  int position,
});

enum _BookmarkOperation { jump, remove }

enum _BookmarkNotice { backingUp, gone }

class _BookmarkRequest {
  _BookmarkRequest(this.ticket, this.operation);

  final _BookmarkTicket ticket;
  final _BookmarkOperation operation;

  // A failed jump removes its stale bookmark before returning. That one known
  // list transition is owned by this request rather than a new external edit.
  bool cleanup = false;
}

/// The native Android bookmark page. The public [TavernBookmarksPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernBookmarksPage extends ConsumerStatefulWidget {
  const NativeTavernBookmarksPage({super.key, required this.chatId});

  final String chatId;

  @override
  ConsumerState<NativeTavernBookmarksPage> createState() => _NativeTavernBookmarksPageState();
}

class _NativeTavernBookmarksPageState extends ConsumerState<NativeTavernBookmarksPage> {
  ProviderSubscription<List<TavernBookmark>>? _bookmarksSubscription;
  Route<dynamic>? _route;
  _BookmarkRequest? _request;
  var _generation = 0;
  var _revision = 0;
  var _routeCurrent = true;
  var _busy = false;
  var _ownRemoval = false;
  _BookmarkNotice? _notice;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _watchBookmarks();
  }

  void _watchBookmarks() {
    _bookmarksSubscription?.close();
    _bookmarksSubscription = ref.listenManual(tavernBookmarksProvider(widget.chatId), (previous, next) {
      if (identical(previous, next)) return;
      final before = previous?.value;
      final after = next.value;
      // The first data is the initial snapshot, not a replacement of a live row.
      if (before == null && after != null) return;
      final request = _request;
      if (request != null &&
          (request.operation == _BookmarkOperation.remove || request.cleanup) &&
          _isOwnRemoval(before ?? request.ticket.marks, after, request.ticket.mark.nodeId)) {
        _ownRemoval = true;
        return;
      }
      _retire();
    });
  }

  bool _isOwnRemoval(List<TavernBookmark>? before, List<TavernBookmark>? after, String nodeId) {
    if (before == null || after == null) return false;
    if (!before.any((mark) => mark.nodeId == nodeId) || after.any((mark) => mark.nodeId == nodeId)) return false;
    final expected = [
      for (final mark in before)
        if (mark.nodeId != nodeId) mark,
    ];
    return expected.length == after.length &&
        [for (var i = 0; i < expected.length; i++) identical(expected[i], after[i])].every((same) => same);
  }

  @override
  void didUpdateWidget(NativeTavernBookmarksPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.chatId != widget.chatId) {
      _resetOwnership();
      _watchBookmarks();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    // Covering and then returning must not make an old in-flight call valid
    // again. The successful pop below has already performed its owned effects.
    if (!identical(_route, route) || current != _routeCurrent) _resetOwnership();
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _bookmarksSubscription?.close();
    _resetOwnership();
    super.dispose();
  }

  void _resetOwnership() {
    _generation++;
    _revision++;
    _request = null;
    _busy = false;
    _ownRemoval = false;
    _notice = null;
  }

  void _retire() {
    if (!mounted) return;
    setState(_resetOwnership);
  }

  _BookmarkRouteTicket _routeTicket() => (
    generation: _generation,
    chatId: widget.chatId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _BookmarkTicket _ticket(List<TavernBookmark> marks, int position, TavernBookmark mark) =>
      (route: _routeTicket(), revision: _revision, marks: marks, mark: mark, position: position);

  bool _baseOwns(_BookmarkRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.chatId == widget.chatId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_BookmarkTicket ticket) {
    if (!_baseOwns(ticket.route) || _route?.isCurrent != true || _busy || ticket.revision != _revision) {
      return false;
    }
    final marks = ref.read(tavernBookmarksProvider(widget.chatId));
    return identical(ticket.marks, marks) &&
        ticket.position >= 0 &&
        ticket.position < marks.length &&
        identical(marks[ticket.position], ticket.mark) &&
        marks[ticket.position].nodeId == ticket.mark.nodeId;
  }

  bool _requestOwns(_BookmarkRequest request) {
    if (!mounted ||
        !_busy ||
        !identical(_request, request) ||
        !_baseOwns(request.ticket.route) ||
        _route?.isCurrent != true) {
      return false;
    }
    final marks = ref.read(tavernBookmarksProvider(widget.chatId));
    if (request.operation == _BookmarkOperation.remove || request.cleanup) {
      final before = request.ticket.marks;
      if (before.any((mark) => mark.nodeId == request.ticket.mark.nodeId)) {
        final expected = [
          for (final mark in before)
            if (mark.nodeId != request.ticket.mark.nodeId) mark,
        ];
        if (_ownRemoval &&
            expected.length == marks.length &&
            [for (var i = 0; i < expected.length; i++) identical(expected[i], marks[i])].every((same) => same)) {
          return true;
        }
      }
    }
    return identical(request.ticket.marks, marks) &&
        request.ticket.position >= 0 &&
        request.ticket.position < marks.length &&
        identical(marks[request.ticket.position], request.ticket.mark) &&
        marks[request.ticket.position].nodeId == request.ticket.mark.nodeId;
  }

  _BookmarkRequest? _begin(_BookmarkTicket ticket, _BookmarkOperation operation) {
    if (_busy || !_rowOwns(ticket)) return null;
    final request = _BookmarkRequest(ticket, operation);
    setState(() {
      _request = request;
      _busy = true;
      _notice = null;
      _revision++;
    });
    return request;
  }

  void _finish(_BookmarkRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _busy = false;
      _ownRemoval = false;
      _revision++;
    });
  }

  Future<void> _go(_BookmarkTicket ticket) async {
    final request = _begin(ticket, _BookmarkOperation.jump);
    if (request == null) return;
    final route = request.ticket.route;
    final nodeId = request.ticket.mark.nodeId;
    try {
      await route.tavern.selectSibling(route.chatId, nodeId);
    } on Object catch (error) {
      if (!_requestOwns(request)) return;
      if (error case TavernModelException(kind: TavernFailure.busy, detail: 'backup_capture_in_progress')) {
        setState(() => _notice = _BookmarkNotice.backingUp);
        _finish(request);
        return;
      }
      setState(() {
        _notice = _BookmarkNotice.gone;
        request.cleanup = true;
      });
      try {
        await ref.read(tavernBookmarksProvider(route.chatId).notifier).remove(nodeId);
      } on Object {
        // The original page reports the gone line even if local cleanup fails.
      }
      _finish(request);
      return;
    }
    if (!_requestOwns(request)) return;
    Feel.tick();
    ref.read(tavernJumpProvider(route.chatId).notifier).go(nodeId);
    route.route!.navigator!.pop();
    _finish(request);
  }

  Future<void> _remove(_BookmarkTicket ticket) async {
    final request = _begin(ticket, _BookmarkOperation.remove);
    if (request == null) return;
    try {
      await ref.read(tavernBookmarksProvider(request.ticket.route.chatId).notifier).remove(request.ticket.mark.nodeId);
    } on Object {
      // Removal has always been best-effort locally; keep the remaining rows.
    }
    _finish(request);
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final marks = ref.watch(tavernBookmarksProvider(widget.chatId));
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final colors = DshColors.of(context);
    final danger = colors.danger.toARGB32();

    if (_notice case final notice?) {
      final backingUp = notice == _BookmarkNotice.backingUp;
      groups.add(
        data.group('tavern-bookmark-error-group', '', [
          {
            ...data.info('tavern-bookmark-error', backingUp ? l10n.tavernBackingUp : l10n.tavernBookmarkGone, ''),
            'icon': (backingUp ? AppIcons.info : AppIcons.error).codePoint,
            'tint': (backingUp ? colors.warning : colors.danger).toARGB32(),
            'detailColor': (backingUp ? colors.warning : colors.danger).toARGB32(),
          },
        ]),
      );
    }

    if (_busy) {
      groups.add(
        data.group('tavern-bookmarks-busy-group', '', [data.info('tavern-bookmarks-busy', l10n.commonInProgress, '')]),
      );
    }

    if (marks.isEmpty) {
      groups.add(
        data.group('tavern-bookmarks-empty-group', '', [
          {
            ...data.info('tavern-bookmarks-empty', l10n.tavernBookmarksEmpty, l10n.tavernBookmarksEmptyMessage),
            'icon': AppIcons.bookmark.codePoint,
          },
        ]),
      );
    } else {
      final rows = <NativeRow>[];
      for (final (index, mark) in marks.indexed) {
        final ticket = _ticket(marks, index, mark);
        final editable = _rowOwns(ticket);
        final id = 'tavern-bookmark-$index';
        final removeId = 'tavern-bookmark-remove-$index';
        if (editable) {
          data.actions[id] = (_) {
            if (!_rowOwns(ticket)) return;
            Feel.tap();
            unawaited(_go(ticket));
          };
          data.actions[removeId] = (_) {
            if (!_rowOwns(ticket)) return;
            Feel.tap();
            unawaited(_remove(ticket));
          };
        }
        rows.add({
          'id': id,
          'kind': 'action',
          'title': mark.preview.isEmpty ? '…' : mark.preview,
          'detail': '${mark.speaker} · ${shortTime(mark.at)}',
          'enabled': editable,
          'icon': AppIcons.bookmark.codePoint,
        });
        rows.add({
          'id': removeId,
          'kind': 'action',
          'title': l10n.tavernBookmarkRemove,
          'enabled': editable,
          'icon': AppIcons.remove.codePoint,
          'tint': danger,
          'detailColor': danger,
        });
      }
      groups.add(data.group('tavern-bookmarks-group', '', rows));
    }

    return NativeSettingsPage(
      title: l10n.tavernBookmarks,
      data: data,
      groups: groups,
      scope: (widget.chatId, _generation, _revision, marks, _busy, _notice),
      targetRow: _notice == null ? null : 'tavern-bookmark-error',
      onCancel: _cancel,
    );
  }
}
