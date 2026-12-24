// Android mirror of 酒馆 › 玩法包. Dart keeps the installed-pack grouping,
// per-file imports, notices, invalidation, withdrawn filter and child routes.
// Kotlin only renders stable positional settings rows; a native failure never
// falls back to the old Flutter list.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_packs.dart';
import '../../tavern/tavern_provider.dart';
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_chat_files.dart';
import 'tavern_pack_bindings_page.dart';
import 'tavern_pack_page.dart';

typedef _PacksRouteTicket = ({
  int generation,
  int contextGeneration,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _PacksTicket = ({
  _PacksRouteTicket route,
  int revision,
  AsyncValue<List<TavernPackVersion>> packs,
  List<TavernPackVersion>? list,
  bool withdrawn,
  int? position,
  TavernPackVersion? version,
});

class _PacksRequest {
  _PacksRequest(this.serial, this.ticket);

  final int serial;
  final _PacksTicket ticket;
  bool selecting = true;
  bool received = false;
  String phase = 'import';
  TavernPackVersionRef? opened;
}

/// The native Android gameplay-pack library. [TavernPacksPage] dispatches here
/// directly and deliberately has no Flutter-page fallback.
class NativeTavernPacksPage extends ConsumerStatefulWidget {
  const NativeTavernPacksPage({super.key});

  @override
  ConsumerState<NativeTavernPacksPage> createState() => _NativeTavernPacksPageState();
}

class _NativeTavernPacksPageState extends ConsumerState<NativeTavernPacksPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  ProviderSubscription<AsyncValue<List<TavernPackVersion>>>? _packsSubscription;
  Route<dynamic>? _route;
  _PacksRequest? _request;
  var _generation = 0;
  var _contextGeneration = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlay = 0;
  var _withdrawn = false;
  var _routeCurrent = true;
  var _skipRouteRetire = false;

  bool get _busy => _request != null;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _listenPacks();
  }

  void _listenPacks() {
    _packsSubscription?.close();
    _packsSubscription = ref.listenManual(tavernPacksProvider(_withdrawn), _observePacks);
  }

  void _observePacks(AsyncValue<List<TavernPackVersion>>? previous, AsyncValue<List<TavernPackVersion>> next) {
    if (identical(previous, next)) return;
    final request = _request;
    if (request != null && request.phase == 'open' && !request.received) {
      if (!mounted) return;
      if (next.hasError) {
        _retire(closeOverlays: false);
        return;
      }
      // Our post-import invalidation may expose loading-with-previous-data
      // before the refreshed catalog. Retire old rows now, but keep the one
      // lease that must reconcile the imported ref against that catalog.
      setState(() {
        _generation++;
        _revision++;
        if (!next.isLoading && next.hasValue) request.received = true;
      });
      return;
    }
    _retire(closeOverlays: false);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!identical(_route, route)) _resetOwnership();
    // The file picker is the one untracked helper an import must survive. Any
    // other covered route returning retires callbacks captured before it.
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      final pickerReturn = _request?.phase == 'import' && _request!.selecting;
      _skipRouteRetire = false;
      if (!ownReturn) {
        if (pickerReturn) {
          _generation++;
          _revision++;
        } else {
          _resetOwnership(closeOverlays: true);
        }
      }
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _packsSubscription?.close();
    _resetOwnership();
    super.dispose();
  }

  void _resetOwnership({bool closeOverlays = false}) {
    _generation++;
    _contextGeneration++;
    _revision++;
    _serial++;
    _request = null;
    if (closeOverlays) _closeOverlays();
  }

  void _retire({bool closeOverlays = true}) {
    if (!mounted) return;
    setState(() => _resetOwnership(closeOverlays: closeOverlays));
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
        // Never remove a replacement route pushed above an old child page.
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
      if (_overlay == 0 && !_routeCurrent && _route?.isCurrent == true) _skipRouteRetire = true;
    });
  }

  _PacksRouteTicket _routeTicket() => (
    generation: _generation,
    contextGeneration: _contextGeneration,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _PacksTicket _ticket(AsyncValue<List<TavernPackVersion>> packs, {int? position, TavernPackVersion? version}) => (
    route: _routeTicket(),
    revision: _revision,
    packs: packs,
    list: packs.value,
    withdrawn: _withdrawn,
    position: position,
    version: version,
  );

  bool _contextOwns(_PacksRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.contextGeneration == _contextGeneration &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _baseOwns(_PacksTicket ticket) =>
      _contextOwns(ticket.route) && ticket.route.generation == _generation && ticket.withdrawn == _withdrawn;

  bool _dataOwns(_PacksTicket ticket) {
    final packs = ref.read(tavernPacksProvider(ticket.withdrawn));
    if (!identical(ticket.packs, packs) || !identical(ticket.list, packs.value)) return false;
    final position = ticket.position;
    if (position == null) return true;
    final list = packs.value;
    return list != null &&
        position >= 0 &&
        position < list.length &&
        identical(list[position], ticket.version) &&
        ticket.version != null;
  }

  bool _rowOwns(_PacksTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      _overlay == 0 &&
      !_busy &&
      _dataOwns(ticket);

  bool _operationOwns(_PacksRequest request) {
    if (!mounted ||
        !_busy ||
        request.serial != _serial ||
        !identical(_request, request) ||
        !_contextOwns(request.ticket.route)) {
      return false;
    }
    if (request.phase == 'open') return request.received && _route?.isCurrent == true;
    // The untracked system file picker may cover this route until it answers.
    return request.selecting || _route?.isCurrent == true;
  }

  void _finish(_PacksRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _serial++;
      _revision++;
    });
  }

  Future<void> _import(_PacksTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final request = _PacksRequest(++_serial, ticket);
    final l10n = context.l10n;
    setState(() {
      _request = request;
      _revision++;
    });
    try {
      List<TavernChatFile> picked;
      try {
        picked = await ref.read(tavernChatPickerProvider)();
      } on Object catch (error) {
        if (_operationOwns(request) && _route?.isCurrent == true) {
          showBriefNotice(context, l10n.tavernImportChatsFailed('$error'.split('\n').first));
        }
        picked = const [];
      }
      request.selecting = false;
      if (picked.isEmpty || !_operationOwns(request)) return;
      final tavern = request.ticket.route.tavern;
      for (final file in picked) {
        if (!_operationOwns(request)) return;
        try {
          final result = await tavern.importGameplayPack(file.bytes);
          if (!_operationOwns(request)) return;
          final title = tavernPackTitle(result.version);
          showBriefNotice(
            context,
            result.reused
                ? l10n.tavernPackAlreadyInstalled(title, result.ref.packVersion)
                : l10n.tavernPackInstalled(title, result.ref.packVersion),
          );
          request.opened = result.ref;
        } on Object catch (error) {
          if (_operationOwns(request)) {
            showBriefNotice(context, l10n.tavernImportFileFailed(file.fileName, tavernPackErrorText(l10n, error)));
          }
        }
      }
      if (!_operationOwns(request)) return;
      request.phase = 'open';
      ref.invalidate(tavernPacksProvider);
      final List<TavernPackVersion> refreshed;
      try {
        refreshed = await ref.read(tavernPacksProvider(ticket.withdrawn).future);
      } on Object {
        // The catalog row owns the visible load error and its retry action.
        return;
      }
      if (!_operationOwns(request)) return;
      final opened = request.opened;
      if (picked.length != 1 || opened == null) return;
      final current = refreshed.where((version) => tavernPackSameRef(version.ref, opened)).firstOrNull;
      if (current == null) return;
      final packs = ref.read(tavernPacksProvider(ticket.withdrawn));
      final position = refreshed.indexOf(current);
      await _openPack(
        _ticket(packs, position: position, version: current),
        request: request,
      );
    } finally {
      _finish(request);
    }
  }

  Future<void> _openGlobal(_PacksTicket ticket) =>
      _openChild(ticket, TavernPackBindingsPage.route((kind: TavernGameplayScope.global, targetId: null)));

  Future<void> _openPack(_PacksTicket ticket, {_PacksRequest? request}) async {
    final version = ticket.version;
    if (version == null) return;
    final owned = request == null
        ? _rowOwns(ticket)
        : _operationOwns(request) && _contextOwns(ticket.route) && _dataOwns(ticket);
    final navigator = ticket.route.route?.navigator;
    if (!owned || navigator == null) return;
    // Recheck after capturing the navigator: neither a stale row nor a covered
    // route may open a pack on the newer page.
    if (request == null ? !_rowOwns(ticket) : !_operationOwns(request) || !_dataOwns(ticket)) return;
    await _openChild(ticket, TavernPackPage.route(version.ref), allowBusy: request != null);
  }

  Future<void> _openChild(_PacksTicket ticket, Route<void> route, {bool allowBusy = false}) async {
    final owned = allowBusy
        ? _contextOwns(ticket.route) && _route?.isCurrent == true && _dataOwns(ticket)
        : _rowOwns(ticket);
    final navigator = ticket.route.route?.navigator;
    if (!owned || navigator == null) return;
    final stillOwned = allowBusy
        ? _contextOwns(ticket.route) && _route?.isCurrent == true && _dataOwns(ticket)
        : _rowOwns(ticket);
    if (!stillOwned) return;
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  void _setWithdrawn(_PacksTicket ticket, bool value) {
    if (!_rowOwns(ticket) || value == _withdrawn) return;
    setState(() {
      _withdrawn = value;
      _generation++;
      _revision++;
    });
    _listenPacks();
  }

  void _refresh(_PacksTicket ticket) {
    if (_busy || !_baseOwns(ticket) || _route?.isCurrent != true) return;
    ref.invalidate(tavernPacksProvider);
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
    final packs = ref.watch(tavernPacksProvider(_withdrawn));
    final page = _ticket(packs);
    final editable = _rowOwns(page);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    groups.add(
      data.group('tavern-packs-actions', '', [
        {
          ...data.link(
            'tavern-packs-import',
            l10n.tavernPackImport,
            editable ? () => unawaited(_import(page)) : null,
            detail: _busy ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.download.codePoint,
        },
        if (_busy) data.info('tavern-packs-busy', l10n.commonInProgress, ''),
      ]),
    );
    groups.add(
      data.group('tavern-packs-scope', '', [
        data.link(
          'tavern-packs-global',
          l10n.tavernPackScopeGlobal,
          editable ? () => unawaited(_openGlobal(page)) : null,
        ),
      ], footer: l10n.tavernPacksSubtitle),
    );

    // One row per installed pack: its newest version stands for it.
    final byPack = <String, List<TavernPackVersion>>{};
    for (final version in packs.value ?? const <TavernPackVersion>[]) {
      (byPack[version.ref.installedPackId] ??= []).add(version);
    }
    if (packs.isLoading && !packs.hasValue) {
      groups.add(data.group('tavern-packs-state', '', [data.info('tavern-packs-loading', l10n.commonInProgress, '')]));
    } else if (byPack.isEmpty) {
      final error = packs.hasError ? '${packs.error}' : null;
      groups.add(
        data.group('tavern-packs-state', '', [
          {
            ...data.info('tavern-packs-empty', l10n.tavernPacksEmpty, error ?? l10n.tavernPacksEmptyNote),
            'icon': AppIcons.zip.codePoint,
            if (error != null) 'detailColor': danger,
          },
          data.link(
            'tavern-packs-empty-import',
            l10n.tavernPackImport,
            editable ? () => unawaited(_import(page)) : null,
          ),
          if (error != null)
            data.link('tavern-packs-refresh', l10n.commonRetry, editable ? () => _refresh(page) : null),
        ]),
      );
    } else {
      final rows = <NativeRow>[];
      var position = 0;
      for (final versions in byPack.values) {
        final latest = versions.last;
        final index = position++;
        final ticket = _ticket(packs, position: packs.value!.indexOf(latest), version: latest);
        final versionText = latest.removed
            ? l10n.tavernPackWithdrawnShort(latest.ref.packVersion)
            : latest.ref.packVersion;
        rows.add({
          ...data.link(
            'tavern-packs-pack-$index',
            tavernPackTitle(latest),
            _rowOwns(ticket) ? () => unawaited(_openPack(ticket)) : null,
            detail: [if (versions.length > 1) l10n.tavernPackVersionCount(versions.length), versionText].join(' · '),
          ),
          'icon': AppIcons.zip.codePoint,
        });
      }
      groups.add(data.group('tavern-packs-list', '', rows));
    }
    groups.add(
      data.group('tavern-packs-filter', '', [
        data.switchRow(
          'tavern-packs-withdrawn',
          l10n.tavernPackShowWithdrawn,
          '',
          _withdrawn,
          editable ? (value) async => _setWithdrawn(page, value) : null,
        ),
      ]),
    );

    return NativeSettingsPage(
      title: l10n.tavernPacks,
      data: data,
      groups: groups,
      scope: (page, _busy, _serial, _overlay),
      onCancel: _cancel,
    );
  }
}
