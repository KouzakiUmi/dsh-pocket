// Android mirror of a standalone lorebook's entries. Dart keeps the whole-book
// provider, writes, child routes and every stale-result fence. Kotlin only
// renders stable positional rows; book ids, entry ids and bodies never become
// native row ids.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_provider.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_library_book_page.dart';
import 'tavern_lorebook_page.dart';

typedef _LibraryBookRouteTicket = ({
  int generation,
  String bookId,
  TavernLibraryBookHome home,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _LibraryBookTicket = ({
  _LibraryBookRouteTicket route,
  int revision,
  AsyncValue<TavernLibraryBook?> snapshot,
  TavernLibraryBook? book,
  int overlay,
});

class NativeTavernLibraryBookPage extends ConsumerStatefulWidget {
  const NativeTavernLibraryBookPage({super.key, required this.bookId});

  final String bookId;

  @override
  ConsumerState<NativeTavernLibraryBookPage> createState() => _NativeTavernLibraryBookPageState();
}

class _NativeTavernLibraryBookPageState extends ConsumerState<NativeTavernLibraryBookPage> {
  ProviderSubscription<AsyncValue<TavernLibraryBook?>>? _bookSubscription;
  final _overlayRoutes = <Route<dynamic>>{};
  late TavernLibraryBookHome _home;
  Route<dynamic>? _route;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _routeCurrent = true;
  var _writeBusy = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _home = TavernLibraryBookHome(widget.bookId);
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _watchBook();
  }

  void _watchBook() {
    _bookSubscription?.close();
    _bookSubscription = ref.listenManual(tavernLibraryBookProvider(widget.bookId), (previous, next) {
      if (identical(previous, next)) return;
      final before = previous?.value;
      final after = next.value;
      if (identical(before, after)) return;
      // Every document replacement retires old row closures, including an
      // A -> B -> A round trip. A child editor legitimately refreshes this
      // provider before popping, so its route is left to finish normally.
      _retire(closeOverlays: false);
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    if (!identical(_route, route)) {
      _generation++;
      _revision++;
      _writeBusy = false;
      _error = null;
    }
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && _overlay == 0) {
      _generation++;
      _revision++;
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernLibraryBookPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.bookId != widget.bookId) {
      _home = TavernLibraryBookHome(widget.bookId);
      _retire(notify: false);
      _watchBook();
    }
  }

  @override
  void dispose() {
    _bookSubscription?.close();
    _generation++;
    _revision++;
    _overlay++;
    super.dispose();
  }

  void _retire({bool notify = true, bool closeOverlays = true}) {
    if (!mounted) return;
    final retire = () {
      _generation++;
      _revision++;
      _writeBusy = false;
      _error = null;
    };
    if (notify) {
      setState(retire);
    } else {
      retire();
    }
    if (closeOverlays) _closeOverlays();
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
        // Never remove a replacement route pushed above an old child.
        return true;
      });
    });
  }

  _LibraryBookRouteTicket _routeTicket() => (
    generation: _generation,
    bookId: widget.bookId,
    home: _home,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _LibraryBookTicket _ticket(AsyncValue<TavernLibraryBook?> snapshot) =>
      (route: _routeTicket(), revision: _revision, snapshot: snapshot, book: snapshot.value, overlay: _overlay);

  bool _baseOwns(_LibraryBookRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.bookId == widget.bookId &&
        identical(ticket.home, _home) &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _dataOwns(_LibraryBookTicket ticket) {
    final current = ref.read(tavernLibraryBookProvider(widget.bookId));
    return identical(ticket.snapshot, current) && identical(ticket.book, current.value);
  }

  bool _addOwns(_LibraryBookTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.overlay == _overlay &&
      _overlay == 0 &&
      !_writeBusy;

  bool _rowOwns(_LibraryBookTicket ticket) => _addOwns(ticket) && _dataOwns(ticket) && ticket.book != null;

  bool _entryOwns(_LibraryBookTicket ticket, TavernBookEntry entry) {
    if (!_rowOwns(ticket)) return false;
    return _sameEntry(_current(entry), entry);
  }

  int _beginOverlay() {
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
    });
  }

  bool _writeContextOwns(_LibraryBookTicket ticket, int version) =>
      _baseOwns(ticket.route) &&
      _writeBusy &&
      version == _revision &&
      _route?.isCurrent == true &&
      ticket.overlay == _overlay;

  bool _writeOwns(_LibraryBookTicket ticket, int version, TavernBookEntry entry) =>
      _writeContextOwns(ticket, version) && _dataOwns(ticket) && _sameEntry(_current(entry), entry);

  Future<void> _setEnabled(_LibraryBookTicket ticket, TavernBookEntry entry, bool on) async {
    if (_writeBusy || !_entryOwns(ticket, entry)) return;
    final operation = _ticket(ref.read(tavernLibraryBookProvider(widget.bookId)));
    final version = ++_revision;
    final l10n = context.l10n;
    setState(() {
      _writeBusy = true;
      _error = null;
    });
    try {
      await operation.route.home.update(operation.route.tavern, entry.index, {'enabled': on});
      if (!_writeOwns(operation, version, entry)) return;
      setState(() {
        _writeBusy = false;
        _error = null;
        _revision++;
      });
      operation.route.home.refresh(ref);
    } on Object catch (error) {
      if (!_writeOwns(operation, version, entry)) return;
      if (_sameEntry(_current(entry), entry)) {
        setState(() => _error = '$error'.split('\n').first);
      }
    } finally {
      if (mounted && _writeContextOwns(operation, version)) {
        setState(() => _writeBusy = false);
      }
    }
  }

  Future<void> _open(_LibraryBookTicket ticket, TavernBookEntry? entry) async {
    if (entry == null ? !_addOwns(ticket) : !_entryOwns(ticket, entry)) return;
    final navigator = _route?.navigator;
    if (navigator == null) return;
    final overlay = _beginOverlay();
    final route = TavernLorebookEntryPage.routeIn(ticket.route.home, entry: entry);
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  void _refresh(_LibraryBookTicket ticket) {
    if (_writeBusy ||
        _overlay != 0 ||
        !_baseOwns(ticket.route) ||
        ticket.revision != _revision ||
        _route?.isCurrent != true) {
      return;
    }
    ref.invalidate(tavernLibraryBookProvider(ticket.route.bookId));
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  TavernBookEntry _current(TavernBookEntry entry) => _home.currentEntry(ref, entry);

  bool _sameEntry(TavernBookEntry current, TavernBookEntry entry) =>
      current.index == entry.index &&
      (identical(current.entry, entry.entry) || jsonEncode(current.entry) == jsonEncode(entry.entry));

  List<NativeRow> _entryRows(NativeSettingsData data, _LibraryBookTicket ticket, TavernBookEntry entry, int position) {
    final l10n = data.l10n;
    final editable = _entryOwns(ticket, entry);
    final title = tavernBookEntryTitle(entry.entry);
    final keys = _keys(entry.entry);
    final detail = [
      if (keys.isNotEmpty) l10n.tavernLorebookKeys(keys.join('、')),
      if (entry.entry['constant'] == true) l10n.tavernLorebookConstant,
    ].join(' · ');
    final entryId = 'tavern-library-book-entry-$position';
    final toggleId = '$entryId-enabled';
    final editId = '$entryId-edit';
    return [
      {
        'id': entryId,
        'kind': 'info',
        'title': title,
        'detail': detail,
        'enabled': true,
        'icon': AppIcons.lorebook.codePoint,
      },
      data.switchRow(
        toggleId,
        l10n.tavernLorebookFieldEnabled,
        title,
        entry.entry['enabled'] != false,
        editable ? (next) => _setEnabled(ticket, entry, next) : null,
      ),
      data.link(
        editId,
        l10n.tavernLorebookEntryEdit,
        editable ? () => unawaited(_open(ticket, entry)) : null,
        detail: title,
      ),
    ];
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final snapshot = ref.watch(tavernLibraryBookProvider(widget.bookId));
    final ticket = _ticket(snapshot);
    final book = snapshot.value;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final canAdd = _addOwns(ticket);
    final canRefresh = canAdd && !snapshot.isLoading;

    groups.add(
      data.group('tavern-library-book-actions', '', [
        {
          ...data.link(
            'tavern-library-book-add',
            l10n.tavernLorebookAdd,
            canAdd ? () => unawaited(_open(ticket, null)) : null,
            detail: _writeBusy ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.add.codePoint,
        },
      ]),
    );

    if (book == null) {
      final error = snapshot.hasError ? '${snapshot.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-library-book-state', l10n.tavernLorebook, [
          {
            ...data.info(
              'tavern-library-book-loading',
              l10n.tavernLorebook,
              snapshot.isLoading ? l10n.commonInProgress : error,
            ),
            if (snapshot.hasError) 'detailColor': danger,
          },
          data.link('tavern-library-book-refresh', l10n.commonRetry, canRefresh ? () => _refresh(ticket) : null),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.tavernLorebook,
        data: data,
        groups: groups,
        scope: (ticket, snapshot.isLoading, snapshot.hasError, _writeBusy),
        onCancel: _cancel,
      );
    }

    final loadError = snapshot.hasError ? '${snapshot.error}'.split('\n').first : null;
    if (loadError != null) {
      groups.add(
        data.group('tavern-library-book-load-error', '', [
          {
            ...data.info('tavern-library-book-load-error-row', l10n.commonFailedTryAgain, loadError),
            'detailColor': danger,
          },
          data.link('tavern-library-book-load-refresh', l10n.commonRetry, canRefresh ? () => _refresh(ticket) : null),
        ]),
      );
    }
    if (_error case final error?) {
      groups.add(
        data.group('tavern-library-book-error', '', [
          {...data.info('tavern-library-book-error-row', l10n.commonSaveFailed, error), 'detailColor': danger},
        ]),
      );
    }

    final entries = book.entries;
    if (entries.isEmpty) {
      groups.add(
        data.group('tavern-library-book-empty', '', [
          data.info('tavern-library-book-empty-row', l10n.tavernLorebookEntries(0), l10n.tavernLorebookStart),
        ]),
      );
    } else {
      groups.add(
        data.group('tavern-library-book-entries', l10n.tavernLorebookEntries(entries.length), [
          for (final (position, entry) in entries.indexed) ..._entryRows(data, ticket, entry, position),
        ], footer: l10n.tavernLibraryBookNote),
      );
    }
    return NativeSettingsPage(
      title: book.name,
      data: data,
      groups: groups,
      scope: (ticket, entries, loadError, _error, _writeBusy),
      targetRow: _error != null
          ? 'tavern-library-book-error-row'
          : loadError == null
          ? null
          : 'tavern-library-book-load-error-row',
      onCancel: _cancel,
    );
  }
}

List<String> _keys(Map<String, Object?> entry) => [
  if (entry['keys'] is List)
    for (final key in entry['keys'] as List)
      if (key is String && key.isNotEmpty) key,
];
