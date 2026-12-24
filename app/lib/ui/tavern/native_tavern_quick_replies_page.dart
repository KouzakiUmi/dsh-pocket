// Android mirror of 酒馆 › 快速回复. Dart keeps the preference list, every
// add/edit/remove call and all stale-callback fences. Kotlin only renders
// stable positional settings rows; a native failure never falls back to Flutter.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_provider.dart';
import '../../tavern/tavern_quick_replies.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_quick_replies_page.dart';

typedef _QuickRepliesRouteTicket = ({
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _QuickRepliesTicket = ({
  _QuickRepliesRouteTicket route,
  int generation,
  int revision,
  List<String> replies,
  int? index,
  String? initial,
});

enum _QuickRepliesKind { add, edit, remove }

class _QuickRepliesRequest {
  _QuickRepliesRequest(this.serial, this.ticket, this.kind);

  final int serial;
  final _QuickRepliesTicket ticket;
  final _QuickRepliesKind kind;

  bool writing = false;
  bool received = false;
  List<String>? expected;
}

/// The native Android quick-reply page. The public [TavernQuickRepliesPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernQuickRepliesPage extends ConsumerStatefulWidget {
  const NativeTavernQuickRepliesPage({super.key});

  @override
  ConsumerState<NativeTavernQuickRepliesPage> createState() => _NativeTavernQuickRepliesPageState();
}

class _NativeTavernQuickRepliesPageState extends ConsumerState<NativeTavernQuickRepliesPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  _QuickRepliesRequest? _request;
  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlay = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  String? _error;

  bool get _busy => _request != null;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    ref.listenManual(tavernQuickRepliesProvider, _observeReplies);
  }

  void _observeReplies(List<String>? previous, List<String> next) {
    if (identical(previous, next)) return;
    // The first data is the initial snapshot, not a replacement of a live row.
    // If the user already opened an editor, however, that snapshot still
    // invalidates the list and initial text captured by the editor.
    if (previous == null && !_busy && _overlay == 0) return;
    final request = _request;
    final expected = request?.expected;
    if (request != null && request.writing && !request.received && expected != null && _sameReplies(next, expected)) {
      // Our own write changes the list synchronously before its preference
      // receipt. Retire every old row closure, but keep this one lease so its
      // completion can clear busy without being mistaken for an external edit.
      if (!mounted) return;
      setState(() {
        request.received = true;
        _generation++;
        _revision++;
      });
      return;
    }
    _retire();
  }

  bool _sameReplies(List<String> a, List<String> b) {
    if (identical(a, b)) return true;
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (a[i] != b[i]) return false;
    }
    return true;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!identical(_route, route)) _resetOwnership();
    // Returning from our own dialog is reconciled by _endOverlay. Returning
    // from any other route retires callbacks captured before it.
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) _resetOwnership();
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    // Invalidate the dialog future even when this route has already gone away.
    _generation++;
    _revision++;
    _serial++;
    _overlay++;
    _request = null;
    super.dispose();
  }

  void _resetOwnership() {
    _generation++;
    _revision++;
    _serial++;
    _request = null;
    _error = null;
  }

  void _retire() {
    if (!mounted) return;
    setState(_resetOwnership);
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        if (remaining.remove(candidate)) return false;
        // Never remove a replacement route pushed above an old dialog.
        return true;
      });
    });
  }

  int _beginOverlay() {
    _skipRouteRetire = false;
    setState(() {
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() {
      _overlay--;
      _revision++;
      // A replacement route above the page is not an own dialog return.
      if (_overlay == 0 && !_routeCurrent && _route?.isCurrent == true) _skipRouteRetire = true;
    });
  }

  _QuickRepliesRouteTicket _routeTicket() => (
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _QuickRepliesTicket _ticket(List<String> replies, [int? index]) {
    final initial = index == null || index < 0 || index >= replies.length ? null : replies[index];
    return (
      route: _routeTicket(),
      generation: _generation,
      revision: _revision,
      replies: replies,
      index: index,
      initial: initial,
    );
  }

  bool _baseOwns(_QuickRepliesRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_QuickRepliesTicket ticket) {
    if (!_baseOwns(ticket.route) ||
        _route?.isCurrent != true ||
        _busy ||
        _overlay != 0 ||
        ticket.generation != _generation ||
        ticket.revision != _revision) {
      return false;
    }
    final replies = ref.read(tavernQuickRepliesProvider);
    if (!identical(ticket.replies, replies)) return false;
    final index = ticket.index;
    if (index == null) return true;
    return index >= 0 && index < replies.length && replies[index] == ticket.initial;
  }

  bool _operationOwns(_QuickRepliesRequest request) {
    if (!mounted ||
        !_busy ||
        request.serial != _serial ||
        !identical(_request, request) ||
        _route?.isCurrent != true ||
        !_baseOwns(request.ticket.route)) {
      return false;
    }
    final replies = ref.read(tavernQuickRepliesProvider);
    if (request.writing) {
      final expected = request.expected;
      if (expected == null) return false;
      return request.received ? _sameReplies(replies, expected) : identical(replies, request.ticket.replies);
    }
    return identical(replies, request.ticket.replies) &&
        (request.ticket.index == null ||
            (request.ticket.index! >= 0 &&
                request.ticket.index! < replies.length &&
                replies[request.ticket.index!] == request.ticket.initial));
  }

  _QuickRepliesRequest? _begin(_QuickRepliesTicket ticket, _QuickRepliesKind kind) {
    if (!_rowOwns(ticket)) return null;
    final request = _QuickRepliesRequest(++_serial, ticket, kind);
    setState(() {
      _request = request;
      _error = null;
      _revision++;
    });
    return request;
  }

  void _finish(_QuickRepliesRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _serial++;
      _revision++;
    });
  }

  List<String> _expected(_QuickRepliesRequest request, String text) {
    final before = request.ticket.replies;
    return switch (request.kind) {
      _QuickRepliesKind.add => [...before, text],
      _QuickRepliesKind.edit => [...before]..[request.ticket.index!] = text,
      _QuickRepliesKind.remove => [...before]..removeAt(request.ticket.index!),
    };
  }

  Future<void> _edit(_QuickRepliesTicket ticket) async {
    final request = _begin(ticket, ticket.index == null ? _QuickRepliesKind.add : _QuickRepliesKind.edit);
    if (request == null) return;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    String? text;
    Object? dialogFailure;
    try {
      text = await showTavernQuickReplyEditor(
        context: context,
        request.ticket.initial ?? '',
        onRouteChanged: (route) {
          dialogRoute = route;
          if (route != null) _overlayRoutes.add(route);
        },
      );
    } on Object catch (error) {
      dialogFailure = error;
    } finally {
      if (dialogRoute != null) _overlayRoutes.remove(dialogRoute!);
      _endOverlay(overlay);
    }
    if (dialogFailure case final error?) {
      if (_operationOwns(request)) setState(() => _error = '$error'.split('\n').first);
      _finish(request);
      return;
    }
    final edited = text;
    if (edited == null || edited.trim().isEmpty || !_operationOwns(request)) {
      _finish(request);
      return;
    }
    request.writing = true;
    request.expected = _expected(request, edited);
    try {
      final store = ref.read(tavernQuickRepliesProvider.notifier);
      if (request.kind == _QuickRepliesKind.add) {
        await store.add(edited);
      } else {
        await store.replaceAt(request.ticket.index!, edited);
      }
    } on Object catch (error) {
      if (_operationOwns(request)) setState(() => _error = '$error'.split('\n').first);
    } finally {
      _finish(request);
    }
  }

  Future<void> _remove(_QuickRepliesTicket ticket) async {
    final request = _begin(ticket, _QuickRepliesKind.remove);
    if (request == null) return;
    Feel.thud();
    request.writing = true;
    request.expected = _expected(request, '');
    try {
      await ref.read(tavernQuickRepliesProvider.notifier).removeAt(request.ticket.index!);
    } on Object catch (error) {
      if (_operationOwns(request)) setState(() => _error = '$error'.split('\n').first);
    } finally {
      _finish(request);
    }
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
    final replies = ref.watch(tavernQuickRepliesProvider);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final colors = DshColors.of(context);
    final danger = colors.danger.toARGB32();

    if (_error case final error?) {
      groups.add(
        data.group('tavern-qr-error-group', '', [
          {
            ...data.info('tavern-qr-error', l10n.commonSaveFailed, error),
            'icon': AppIcons.error.codePoint,
            'tint': danger,
            'detailColor': danger,
          },
        ]),
      );
    }
    if (_busy) {
      groups.add(data.group('tavern-qr-busy-group', '', [data.info('tavern-qr-busy', l10n.commonInProgress, '')]));
    }

    final addTicket = _ticket(replies);
    final canAdd = _rowOwns(addTicket);
    data.actions['tavern-qr-add'] = (_) {
      if (_rowOwns(addTicket)) {
        // The original empty-state OutlinedButton has no tap haptic; the
        // section's SettingsTile does.
        if (addTicket.replies.isNotEmpty) Feel.tap();
        unawaited(_edit(addTicket));
      }
    };
    final addRow = {
      'id': 'tavern-qr-add',
      'kind': 'action',
      'title': l10n.tavernQuickReplyAdd,
      'enabled': canAdd,
      'icon': AppIcons.add.codePoint,
    };

    if (replies.isEmpty) {
      groups.add(
        data.group('tavern-qr-empty-group', '', [
          {
            ...data.info('tavern-qr-empty', l10n.tavernQuickRepliesEmpty, l10n.tavernQuickRepliesNote),
            'icon': AppIcons.reply.codePoint,
          },
          addRow,
        ]),
      );
    } else {
      final rows = <NativeRow>[];
      for (final (index, reply) in replies.indexed) {
        final ticket = _ticket(replies, index);
        final editable = _rowOwns(ticket);
        final rowId = 'tavern-qr-row-$index';
        final deleteId = 'tavern-qr-delete-$index';
        data.actions[rowId] = (_) {
          if (_rowOwns(ticket)) {
            Feel.tap();
            unawaited(_edit(ticket));
          }
        };
        data.actions[deleteId] = (_) {
          if (_rowOwns(ticket)) unawaited(_remove(ticket));
        };
        rows.add({
          'id': rowId,
          'kind': 'action',
          'title': reply,
          'enabled': editable,
          'icon': AppIcons.reply.codePoint,
        });
        rows.add({
          'id': deleteId,
          'kind': 'action',
          'title': l10n.commonDelete,
          'enabled': editable,
          'icon': AppIcons.delete.codePoint,
          'tint': danger,
          'detailColor': danger,
        });
      }
      rows.add(addRow);
      groups.add(data.group('tavern-qr-list-group', '', rows, footer: l10n.tavernQuickRepliesNote));
    }

    return NativeSettingsPage(
      title: l10n.tavernQuickReplies,
      data: data,
      groups: groups,
      scope: (_generation, _revision, replies, _busy, _error, _serial, _overlay),
      targetRow: _error == null ? null : 'tavern-qr-error',
      onCancel: _cancel,
    );
  }
}
