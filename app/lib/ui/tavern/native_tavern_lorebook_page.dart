// Android mirror of the card's world-book list. Dart keeps the provider read,
// entry switches and child routes. Kotlin only renders stable
// positional rows; entry ids and contents never become native row ids.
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
import 'tavern_lorebook_page.dart';
import 'tavern_lorebook_test_page.dart';

typedef _BookRouteTicket = ({
  int generation,
  int revision,
  String characterId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _BookTicket = ({
  _BookRouteTicket route,
  AsyncValue<({String? name, List<TavernBookEntry> entries})> async,
  ({String? name, List<TavernBookEntry> entries})? book,
  int overlay,
});

class NativeTavernLorebookPage extends ConsumerStatefulWidget {
  const NativeTavernLorebookPage({super.key, required this.characterId});

  final String characterId;

  @override
  ConsumerState<NativeTavernLorebookPage> createState() => _NativeTavernLorebookPageState();
}

class _NativeTavernLorebookPageState extends ConsumerState<NativeTavernLorebookPage> {
  ProviderSubscription<AsyncValue<({String? name, List<TavernBookEntry> entries})>>? _bookSubscription;
  final _overlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _routeCurrent = true;
  var _writeBusy = false;
  ({int index, bool enabled, Map<String, Object?> before})? _pendingToggle;
  String? _error;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _watchBook();
  }

  void _watchBook() {
    _bookSubscription?.close();
    _bookSubscription = ref.listenManual(tavernCardBookProvider(widget.characterId), (previous, next) {
      final before = previous?.value;
      final after = next.value;
      if (identical(before, after)) return;
      // A child editor owns its document while it is open. Returning from it
      // rebuilds the list with the latest snapshot and retires pre-push rows.
      if (_overlay > 0) return;
      if (after == null) {
        if (before != null) _retire();
        return;
      }
      final pending = _pendingToggle;
      if (pending != null) {
        final current = after.entries.where((entry) => entry.index == pending.index).firstOrNull;
        if (current != null && _isOwnToggle(current.entry, pending)) return;
      }
      // Every document change retires old row closures, including A -> B -> A.
      _retire();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && _overlay == 0) _revision++;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernLorebookPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.characterId != widget.characterId) {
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

  void _retire({bool notify = true}) {
    if (!mounted) return;
    final retire = () {
      _generation++;
      _revision++;
      _writeBusy = false;
      _pendingToggle = null;
      _error = null;
    };
    if (notify) {
      setState(retire);
    } else {
      retire();
    }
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
        return true;
      });
    });
  }

  _BookRouteTicket _routeTicket() => (
    generation: _generation,
    revision: _revision,
    characterId: widget.characterId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _BookTicket _ticket(AsyncValue<({String? name, List<TavernBookEntry> entries})> async) =>
      (route: _routeTicket(), async: async, book: async.value, overlay: _overlay);

  bool _baseOwns(_BookRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.characterId == widget.characterId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_BookTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.route.revision == _revision &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      !_writeBusy &&
      identical(ticket.async, ref.read(tavernCardBookProvider(widget.characterId))) &&
      identical(ticket.book, ref.read(tavernCardBookProvider(widget.characterId)).value);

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

  Future<void> _setEnabled(_BookTicket ticket, TavernBookEntry entry, bool on) async {
    if (_writeBusy || !_rowOwns(ticket)) return;
    final operation = _ticket(ref.read(tavernCardBookProvider(widget.characterId)));
    final version = ++_revision;
    final l10n = context.l10n;
    _pendingToggle = (index: entry.index, enabled: on, before: entry.entry);
    setState(() {
      _writeBusy = true;
      _error = null;
    });
    try {
      await operation.route.tavern.updateCharacterBookEntry(operation.route.characterId, entry.index, {'enabled': on});
      if (!_baseOwns(operation.route) || version != _revision) return;
      ref.invalidate(tavernCardBookProvider(operation.route.characterId));
    } on Object {
      if (!_baseOwns(operation.route) || version != _revision) return;
      final current = _current(entry);
      if (sameTavernBookEntry(current, entry)) {
        setState(() => _error = l10n.commonSaveFailed);
      }
    } finally {
      _pendingToggle = null;
      if (mounted && _baseOwns(operation.route) && version == _revision) {
        setState(() => _writeBusy = false);
      }
    }
  }

  Future<void> _open(_BookTicket ticket, TavernBookEntry? entry) async {
    if (!_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    final route = TavernLorebookEntryPage.route(characterId: ticket.route.characterId, entry: entry);
    _overlayRoutes.add(route);
    try {
      await Navigator.of(context).push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  Future<void> _test(_BookTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    final route = TavernLorebookTestPage.route(ticket.route.characterId);
    _overlayRoutes.add(route);
    try {
      await Navigator.of(context).push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  void _refresh(_BookTicket ticket) {
    if (!_baseOwns(ticket.route)) return;
    ref.invalidate(tavernCardBookProvider(ticket.route.characterId));
  }

  List<NativeRow> _entryRows(NativeSettingsData data, _BookTicket ticket, TavernBookEntry entry, int position) {
    final l10n = data.l10n;
    final editable = _rowOwns(ticket) && sameTavernBookEntry(entry, _current(entry));
    final title = tavernBookEntryTitle(entry.entry);
    final keys = _keys(entry.entry);
    final detail = [
      if (keys.isNotEmpty) l10n.tavernLorebookKeys(keys.join('、')),
      if (entry.entry['constant'] == true) l10n.tavernLorebookConstant,
    ].join(' · ');
    final toggleId = 'tavern-lorebook-toggle-$position';
    final editId = 'tavern-lorebook-edit-$position';
    if (editable) {
      data.actions[toggleId] = (next) async {
        if (next is! bool || !_rowOwns(ticket)) return;
        await _setEnabled(ticket, entry, next);
      };
      data.actions[editId] = (next) {
        if (next == true) unawaited(_open(ticket, entry));
      };
    }
    final rows = <NativeRow>[
      {
        'id': 'tavern-lorebook-$position',
        'kind': 'info',
        'title': title,
        'detail': detail,
        'enabled': true,
        'icon': AppIcons.lorebook.codePoint,
      },
      {
        'id': toggleId,
        'kind': 'toggle',
        'title': l10n.tavernLorebookFieldEnabled,
        'detail': title,
        'value': entry.entry['enabled'] != false,
        'enabled': editable,
      },
      {'id': editId, 'kind': 'action', 'title': l10n.tavernLorebookEntryEdit, 'detail': title, 'enabled': editable},
    ];
    return rows;
  }

  TavernBookEntry _current(TavernBookEntry entry) => TavernCardBookHome(widget.characterId).currentEntry(ref, entry);

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final async = ref.watch(tavernCardBookProvider(widget.characterId));
    final ticket = _ticket(async);
    final book = async.value;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    if (book == null) {
      final error = async.hasError ? '${async.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-lorebook-state', l10n.tavernLorebook, [
          {
            ...data.info(
              'tavern-lorebook-loading',
              l10n.tavernLorebook,
              async.isLoading ? l10n.commonInProgress : error,
            ),
            if (async.hasError) 'detailColor': danger,
          },
          data.link('tavern-lorebook-refresh', l10n.commonRetry, () => _refresh(ticket)),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.tavernLorebook,
        data: data,
        groups: groups,
        scope: (ticket, async.isLoading, async.hasError),
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final editable = _rowOwns(ticket);
    final entries = book.entries;

    groups.add(
      data.group('tavern-lorebook-actions', '', [
        if (book.entries.isNotEmpty)
          data.link('tavern-lorebook-test', l10n.tavernLoreTest, editable ? () => unawaited(_test(ticket)) : null),
        data.link(
          'tavern-lorebook-add',
          l10n.tavernLorebookAdd,
          editable ? () => unawaited(_open(ticket, null)) : null,
        ),
      ]),
    );
    if (_error case final error?) {
      groups.add(
        data.group('tavern-lorebook-error', '', [
          {...data.info('tavern-lorebook-error-row', l10n.commonSaveFailed, error), 'detailColor': danger},
        ]),
      );
    }
    if (book.entries.isEmpty) {
      groups.add(
        data.group('tavern-lorebook-empty', '', [
          data.info('tavern-lorebook-empty-row', l10n.tavernLorebookEntries(0), l10n.tavernLorebookStart),
        ]),
      );
    } else {
      groups.add(
        data.group('tavern-lorebook-entries', l10n.tavernLorebookEntries(book.entries.length), [
          for (final (position, entry) in entries.indexed) ..._entryRows(data, ticket, entry, position),
        ], footer: l10n.tavernLorebookNote),
      );
    }
    return NativeSettingsPage(
      title: book.name ?? l10n.tavernLorebook,
      data: data,
      groups: groups,
      scope: (ticket, entries, _error, _writeBusy),
      targetRow: _error == null ? null : 'tavern-lorebook-error-row',
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}

List<String> _keys(Map<String, Object?> entry) => [
  if (entry['keys'] is List)
    for (final key in entry['keys'] as List)
      if (key is String && key.isNotEmpty) key,
];

bool _isOwnToggle(Map<String, Object?> current, ({int index, bool enabled, Map<String, Object?> before}) pending) {
  if (current['enabled'] != pending.enabled) return false;
  for (final MapEntry(:key, :value) in pending.before.entries) {
    if (key == 'id' || key == 'enabled') continue;
    if (jsonEncode(current[key]) != jsonEncode(value)) return false;
  }
  return true;
}
