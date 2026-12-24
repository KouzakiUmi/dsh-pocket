// Android mirror of one scope's gameplay-pack bindings. Dart keeps the
// snapshot, ordered edits, save operation, cast imports and preview composition.
// Kotlin only renders stable positional settings rows; add/version/cast/order
// helpers remain Flutter sheets. A native failure never falls back to Flutter.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_packs.dart';
import '../../tavern/tavern_provider.dart';
import '../../tavern/tavern_tool_turns.dart' show tavernNewId;
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/discard_guard.dart';
import '../common/empty_view.dart';
import '../settings/native_settings_page.dart';
import '../settings/settings_widgets.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_pack_preview_page.dart';
import 'tavern_pack_widgets.dart';
import 'tavern_widgets.dart' show kTavernSheetMargin, showTavernActions;

typedef _BindingsRouteTicket = ({
  int generation,
  TavernGameplayScope kind,
  String? targetId,
  String? characterId,
  String? chatId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _BindingsTicket = ({
  _BindingsRouteTicket route,
  int revision,
  AsyncValue<List<TavernPackVersion>> packs,
  List<TavernPackVersion>? list,
  TavernPackScopeSnapshot? snapshot,
});

typedef _RowTicket = ({_BindingsTicket page, int index, _Row row, TavernPackVersionRef packRef});

class _BindingsRequest {
  _BindingsRequest(this.serial, this.ticket, this.phase);

  final int serial;
  final _BindingsTicket ticket;
  final String phase;
}

class _BindingsOverlay {
  _BindingsOverlay(this.token);

  final int token;
  final routes = <Route<dynamic>>{};
  bool covered = false;
}

/// One binding as edited here; [saved] is null for a row added here.
class _Row {
  _Row.saved(TavernPackBinding this.saved)
    : id = saved.bindingId,
      packRef = saved.packRef,
      enabled = saved.enabled,
      removed = saved.removed,
      castImports = saved.castImports;

  _Row.added(this.packRef) : id = tavernNewId(), saved = null, enabled = true, removed = false, castImports = const {};

  final String id;
  final TavernPackBinding? saved;
  TavernPackVersionRef packRef;
  bool enabled;
  bool removed;
  bool reset = false;
  Map<String, TavernCastImportRef> castImports;
}

/// The native Android scope-bindings page. The public [TavernPackBindingsPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernPackBindingsPage extends ConsumerStatefulWidget {
  const NativeTavernPackBindingsPage({super.key, required this.scope, this.adding, this.characterId, this.chatId});

  final TavernPackScopeKey scope;
  final TavernPackVersionRef? adding;
  final String? characterId;
  final String? chatId;

  @override
  ConsumerState<NativeTavernPackBindingsPage> createState() => _NativeTavernPackBindingsPageState();
}

class _NativeTavernPackBindingsPageState extends ConsumerState<NativeTavernPackBindingsPage> {
  static final _never = Listenable.merge(const []);

  final _overlayRoutes = <Route<dynamic>>{};
  ProviderSubscription<AsyncValue<List<TavernPackVersion>>>? _packsSubscription;
  Route<dynamic>? _route;
  _BindingsRequest? _request;
  _BindingsRequest? _ownCatalogChange;
  _BindingsOverlay? _overlay;
  TavernPackScopeSnapshot? _snapshot;
  Object? _loadError;
  var _rows = <_Row>[];
  var _busy = false;
  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlaySerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;

  /// The save not answered yet goes again as the same operation; any new
  /// change makes it a new one.
  String? _operation;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _contextChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _contextChanged());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _contextChanged());
    ref.listenManual(tavernProvider, (_, _) => _contextChanged());
    _listenPacks();
    _scheduleLoad(adding: widget.adding);
  }

  void _listenPacks() {
    _packsSubscription?.close();
    _packsSubscription = ref.listenManual(tavernPacksProvider(true), (previous, next) {
      if (previous == null || identical(previous, next)) return;
      if (_ownCatalogChange != null) {
        _ownCatalogChange = null;
        _revision++;
        return;
      }
      // Catalog replacement, invalidation, errors and tombstone round trips
      // retire rows and in-flight closures without throwing away local edits.
      _retire(closeOverlays: false);
      if (_snapshot == null && _loadError == null) _scheduleLoad();
    });
  }

  @override
  void didUpdateWidget(NativeTavernPackBindingsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.scope.kind != widget.scope.kind ||
        oldWidget.scope.targetId != widget.scope.targetId ||
        oldWidget.characterId != widget.characterId ||
        oldWidget.chatId != widget.chatId ||
        !_sameRef(oldWidget.adding, widget.adding)) {
      _contextChanged();
    }
  }

  static bool _sameRef(TavernPackVersionRef? a, TavernPackVersionRef? b) =>
      a == null || b == null ? identical(a, b) : tavernPackSameRef(a, b);

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!identical(_route, route)) {
      final initial = _route == null;
      _resetOwnership(clear: true);
      _closeOverlays();
      _scheduleLoad(adding: initial ? widget.adding : null);
    }
    if (!_routeCurrent && current && _overlay == null) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) {
        _retire(closeOverlays: true);
        if (_snapshot == null && _loadError == null) _scheduleLoad();
      }
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _packsSubscription?.close();
    _generation++;
    _revision++;
    _serial++;
    _request = null;
    _ownCatalogChange = null;
    _overlay = null;
    _overlayRoutes.clear();
    super.dispose();
  }

  void _resetOwnership({bool clear = false}) {
    _generation++;
    _revision++;
    _serial++;
    _request = null;
    _overlay = null;
    _busy = false;
    if (clear) {
      _snapshot = null;
      _loadError = null;
      _rows = [];
      _operation = null;
    }
  }

  void _contextChanged() {
    if (!mounted) return;
    setState(() => _resetOwnership(clear: true));
    _closeOverlays();
    _scheduleLoad();
  }

  void _retire({bool closeOverlays = true}) {
    if (!mounted) return;
    setState(() => _resetOwnership());
    if (closeOverlays) _closeOverlays();
  }

  void _scheduleLoad({TavernPackVersionRef? adding}) {
    final generation = _generation;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && generation == _generation) unawaited(_load(adding: adding));
    });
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
        // Never remove a replacement route pushed above an old helper.
        return true;
      });
    });
  }

  _BindingsOverlay _beginOverlay() {
    final overlay = _BindingsOverlay(++_overlaySerial);
    _skipRouteRetire = false;
    setState(() {
      _overlay = overlay;
      _revision++;
    });
    return overlay;
  }

  void _trackOverlay(_BindingsOverlay overlay, ModalRoute<Object?> route, Route<dynamic>? nextRoute) {
    if (!mounted || !identical(_overlay, overlay)) return;
    overlay.routes.add(route);
    _overlayRoutes.add(route);
    if (nextRoute != null) overlay.covered = true;
  }

  void _endOverlay(_BindingsOverlay overlay) {
    for (final route in overlay.routes) {
      _overlayRoutes.remove(route);
    }
    if (!mounted || !identical(_overlay, overlay)) return;
    final current = ModalRoute.isCurrentOf(context) != false;
    setState(() {
      _overlay = null;
      _revision++;
      if (current && !overlay.covered) _skipRouteRetire = true;
    });
  }

  _BindingsRouteTicket _routeTicket() => (
    generation: _generation,
    kind: widget.scope.kind,
    targetId: widget.scope.targetId,
    characterId: widget.characterId,
    chatId: widget.chatId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _BindingsTicket _ticket(AsyncValue<List<TavernPackVersion>> packs) =>
      (route: _routeTicket(), revision: _revision, packs: packs, list: packs.value, snapshot: _snapshot);

  bool _baseOwns(_BindingsRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.kind == widget.scope.kind &&
        ticket.targetId == widget.scope.targetId &&
        ticket.characterId == widget.characterId &&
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

  bool _dataOwns(_BindingsTicket ticket) {
    final packs = ref.read(tavernPacksProvider(true));
    return identical(ticket.packs, packs) &&
        identical(ticket.list, packs.value) &&
        identical(ticket.snapshot, _snapshot) &&
        _sameScope(_snapshot?.scope, ticket.route.kind, ticket.route.targetId);
  }

  bool _sameScope(TavernPackScopeTarget? scope, TavernGameplayScope kind, String? targetId) =>
      scope != null && scope.kind == kind && scope.targetId == targetId;

  bool _selectionOwns(_BindingsTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      _overlay == null &&
      _dataOwns(ticket);

  bool _rowOwns(_BindingsTicket ticket) => _selectionOwns(ticket) && !_busy;

  bool _requestOwns(_BindingsRequest request) =>
      mounted &&
      identical(_request, request) &&
      request.serial == _serial &&
      _route?.isCurrent == true &&
      _baseOwns(request.ticket.route);

  bool _requestBaseOwns(_BindingsRequest request) =>
      mounted && identical(_request, request) && request.serial == _serial && _baseOwns(request.ticket.route);

  _RowTicket _rowTicket(_BindingsTicket page, int index, _Row row) =>
      (page: page, index: index, row: row, packRef: row.packRef);

  bool _rowLeaseOwns(_RowTicket ticket) {
    final rows = _rows;
    final index = ticket.index;
    final row = ticket.row;
    return _baseOwns(ticket.page.route) &&
        _dataOwns(ticket.page) &&
        index >= 0 &&
        index < rows.length &&
        identical(rows[index], row) &&
        tavernPackSameRef(row.packRef, ticket.packRef);
  }

  bool _overlayOwns(_BindingsTicket ticket, _BindingsOverlay overlay) =>
      _baseOwns(ticket.route) && identical(_overlay, overlay) && _dataOwns(ticket);

  void _show(TavernPackScopeSnapshot snapshot) {
    _snapshot = snapshot;
    _loadError = null;
    _operation = null;
    _rows = [
      for (final binding in [...snapshot.bindings]..sort((a, b) => a.order.compareTo(b.order))) _Row.saved(binding),
    ];
    _revision++;
  }

  void _edit(VoidCallback change) {
    setState(() {
      change();
      _operation = null;
      _revision++;
    });
  }

  Future<void> _load({TavernPackVersionRef? adding}) async {
    if (!mounted || _request != null) return;
    final packs = ref.read(tavernPacksProvider(true));
    final request = _BindingsRequest(++_serial, _ticket(packs), 'load');
    setState(() {
      _request = request;
      _revision++;
    });
    try {
      final snapshot = await request.ticket.route.tavern.readGameplayBindings(
        tavernPackScopeTarget((kind: request.ticket.route.kind, targetId: request.ticket.route.targetId)),
      );
      if (!_requestOwns(request)) return;
      setState(() {
        _show(snapshot);
        if (adding != null) _rows.add(_Row.added(adding));
      });
    } on Object catch (error) {
      if (_requestOwns(request)) setState(() => _loadError = error);
    } finally {
      _finish(request);
    }
  }

  Future<void> _reloadDuringSave(_BindingsRequest request) async {
    if (!_requestBaseOwns(request)) return;
    try {
      final snapshot = await request.ticket.route.tavern.readGameplayBindings(
        tavernPackScopeTarget((kind: request.ticket.route.kind, targetId: request.ticket.route.targetId)),
      );
      if (!_requestOwns(request)) return;
      setState(() => _show(snapshot));
    } on Object catch (error) {
      if (_requestOwns(request)) setState(() => _loadError = error);
    }
  }

  void _finish(_BindingsRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _busy = false;
      _serial++;
      _revision++;
    });
  }

  List<TavernPackBindingEdit> _edits() {
    final edits = <TavernPackBindingEdit>[];
    final order = [
      for (final row in _rows)
        if (row.saved != null) row.id,
    ];
    final before = [
      for (final binding in [..._snapshot!.bindings]..sort((a, b) => a.order.compareTo(b.order))) binding.bindingId,
    ];
    if (!listEquals(order, before)) edits.add(TavernPackBindingEdit.reorder(bindingIds: order));
    for (final row in _rows) {
      final saved = row.saved;
      if (saved == null) {
        edits.add(
          TavernPackBindingEdit.create(
            clientKey: row.id,
            packRef: row.packRef,
            enabled: row.enabled,
            aliases: const {},
            castImports: row.castImports,
          ),
        );
        continue;
      }
      if (row.packRef.packVersion != saved.packRef.packVersion) {
        edits.add(TavernPackBindingEdit.selectVersion(bindingId: row.id, packVersion: row.packRef.packVersion));
      }
      if (row.removed && !saved.removed) {
        edits.add(TavernPackBindingEdit.remove(bindingId: row.id));
      } else if (row.enabled != saved.enabled || row.removed != saved.removed) {
        edits.add(TavernPackBindingEdit.setEnabled(bindingId: row.id, enabled: row.enabled));
      }
      if (row.reset) edits.add(TavernPackBindingEdit.resetOnce(bindingId: row.id));
      if (!mapEquals(row.castImports, saved.castImports)) {
        edits.add(TavernPackBindingEdit.setCastImports(bindingId: row.id, imports: row.castImports));
      }
    }
    return edits;
  }

  Future<void> _save(_BindingsTicket ticket) async {
    final snapshot = ticket.snapshot;
    if (snapshot == null || _busy || !_rowOwns(ticket)) return;
    final edits = _edits();
    if (edits.isEmpty) return;
    final operationId = _operation ??= tavernNewId();
    final request = _BindingsRequest(++_serial, ticket, 'save');
    final l10n = context.l10n;
    setState(() {
      _request = request;
      _busy = true;
      _revision++;
    });
    try {
      String? notice;
      TavernGameplayException? failure;
      var invalidate = false;
      try {
        final receipt = await ticket.route.tavern.updateGameplayBindings(
          tavernPackScopeTarget((kind: ticket.route.kind, targetId: ticket.route.targetId)),
          expected: snapshot.token,
          operationId: operationId,
          edits: edits,
        );
        if (!_requestOwns(request)) return;
        setState(() => _show(receipt.snapshot));
        notice = l10n.tavernPackSaved;
        invalidate = true;
      } on TavernGameplayCommittedException<TavernPackBindingReceipt> catch (error) {
        if (!_requestOwns(request)) return;
        setState(() => _show(error.result.snapshot));
        notice = l10n.tavernPackCommitted;
        invalidate = true;
      } on TavernGameplayException catch (error) {
        if (!_requestOwns(request)) return;
        _operation = null;
        if (error.code == 'revision_conflict') await _reloadDuringSave(request);
        if (!_requestOwns(request)) return;
        failure = error;
        invalidate = true;
      } on Object catch (error) {
        if (!_requestOwns(request)) return;
        notice = l10n.tavernPackUnanswered(tavernPackErrorText(l10n, error));
        invalidate = true;
      }
      if (!_requestOwns(request)) return;
      if (invalidate) {
        _ownCatalogChange = request;
        ref
          ..invalidate(tavernPackScopeProvider(widget.scope))
          ..invalidate(tavernPacksProvider);
      }
      if (notice != null) showBriefNotice(context, notice);
      if (failure != null) {
        if (failure.code == 'timer_policy_conflict' || failure.details.isNotEmpty) {
          final overlay = _beginOverlay();
          unawaited(
            showTavernPackIssues(
              context,
              title: tavernPackErrorText(l10n, failure),
              issues: [failure.details],
              onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
            ).whenComplete(() => _endOverlay(overlay)),
          );
        } else {
          showBriefNotice(context, tavernPackErrorText(l10n, failure));
        }
      }
    } finally {
      _finish(request);
    }
  }

  Future<void> _add(_BindingsTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final newest = <String, TavernPackVersion>{};
    for (final version in ticket.list ?? const <TavernPackVersion>[]) {
      if (!version.removed) newest[version.ref.installedPackId] = version;
    }
    final overlay = _beginOverlay();
    try {
      await showAppSheet<void>(
        context,
        onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
        builder: (sheet) => SafeArea(
          top: false,
          child: newest.isEmpty
              ? Padding(
                  padding: const EdgeInsets.all(24),
                  child: EmptyView(icon: AppIcons.zip, title: context.l10n.tavernPacksEmpty, compact: true),
                )
              : SingleChildScrollView(
                  child: SheetGroup(
                    margin: kTavernSheetMargin,
                    children: [
                      for (final version in newest.values)
                        SettingsTile(
                          key: ValueKey('tavern-pack-add-${version.ref.installedPackId}'),
                          icon: AppIcons.zip,
                          tinted: false,
                          title: tavernPackTitle(version),
                          value: Text(version.ref.packVersion),
                          chevron: false,
                          onTap: () {
                            Navigator.of(sheet).pop();
                            if (!_overlayOwns(ticket, overlay)) return;
                            _edit(() => _rows.add(_Row.added(version.ref)));
                          },
                        ),
                    ],
                  ),
                ),
        ),
      );
    } finally {
      _endOverlay(overlay);
    }
  }

  void _move(_RowTicket ticket, int step) {
    if (!_rowLeaseOwns(ticket) || _busy) return;
    final row = ticket.row;
    final live = [
      for (final row in _rows)
        if (row.saved != null && !row.removed) row,
    ];
    final at = live.indexOf(row) + step;
    if (at < 0 || at >= live.length) return;
    final i = _rows.indexOf(row);
    final j = _rows.indexOf(live[at]);
    _edit(() {
      _rows[i] = live[at];
      _rows[j] = row;
    });
  }

  Future<void> _rowActions(_RowTicket ticket) async {
    if (!_rowOwns(ticket.page)) return;
    final row = ticket.row;
    final l10n = context.l10n;
    final versions = [
      for (final version in ticket.page.list ?? const <TavernPackVersion>[])
        if (version.ref.installedPackId == row.packRef.installedPackId &&
            (!version.removed || tavernPackSameRef(version.ref, row.packRef)))
          version,
    ];
    final current = versions.where((version) => version.ref.packVersion == row.packRef.packVersion).firstOrNull;
    final overlay = _beginOverlay();
    VoidCallback? followUp;
    try {
      await showTavernActions(context, [
        if (versions.length > 1)
          (
            AppIcons.history,
            l10n.tavernPackPickVersion,
            () => followUp = () => unawaited(_pickVersion(ticket, versions)),
          ),
        if (row.saved != null && !row.removed) ...[
          (AppIcons.scrollToTop, l10n.tavernPackMoveUp, () => _move(ticket, -1)),
          (AppIcons.scrollToBottom, l10n.tavernPackMoveDown, () => _move(ticket, 1)),
        ],
        if (current != null && tavernPackCast(current).isNotEmpty)
          (AppIcons.profile, l10n.tavernPackCast, () => followUp = () => unawaited(_cast(ticket, current))),
        if (row.saved != null && !row.reset)
          (
            AppIcons.restart,
            l10n.tavernPackResetOnce,
            () {
              if (_overlayOwns(ticket.page, overlay) && _rowLeaseOwns(ticket)) {
                _edit(() => row.reset = true);
              }
            },
          ),
        if (row.removed)
          (
            AppIcons.restart,
            l10n.tavernPackRestore,
            () {
              if (!_overlayOwns(ticket.page, overlay) || !_rowLeaseOwns(ticket)) return;
              _edit(
                () => row
                  ..removed = false
                  ..enabled = true,
              );
            },
          )
        else
          (
            AppIcons.remove,
            l10n.tavernPackRemoveBinding,
            () {
              if (!_overlayOwns(ticket.page, overlay) || !_rowLeaseOwns(ticket)) return;
              _edit(() {
                if (row.saved == null) {
                  _rows.remove(row);
                } else {
                  row
                    ..removed = true
                    ..enabled = false;
                }
              });
            },
          ),
      ], onRouteChanged: (route, next) => _trackOverlay(overlay, route, next));
    } finally {
      _endOverlay(overlay);
    }
    followUp?.call();
  }

  Future<void> _pickVersion(_RowTicket ticket, List<TavernPackVersion> versions) async {
    if (!_rowLeaseOwns(ticket) || _busy) return;
    final overlay = _beginOverlay();
    await showAppSheet<void>(
      context,
      onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
      builder: (sheet) => SafeArea(
        top: false,
        child: SingleChildScrollView(
          child: SheetGroup(
            margin: kTavernSheetMargin,
            children: [
              for (final version in versions.reversed)
                SettingsTile(
                  key: ValueKey('tavern-pack-pick-${version.ref.packVersion}'),
                  tinted: false,
                  title: version.ref.packVersion,
                  trailing: version.ref.packVersion == ticket.row.packRef.packVersion
                      ? const Icon(AppIcons.selected, size: 20)
                      : null,
                  chevron: false,
                  onTap: () {
                    Navigator.of(sheet).pop();
                    if (!_rowLeaseOwns(ticket) || !_overlayOwns(ticket.page, overlay)) return;
                    _edit(() => ticket.row.packRef = version.ref);
                  },
                ),
            ],
          ),
        ),
      ),
    ).whenComplete(() => _endOverlay(overlay));
  }

  Future<void> _cast(_RowTicket ticket, TavernPackVersion version) async {
    if (!_rowLeaseOwns(ticket) || _busy) return;
    final overlay = _beginOverlay();
    var importing = false;
    await showAppSheet<void>(
      context,
      onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
      builder: (sheet) => StatefulBuilder(
        builder: (sheet, setSheet) => SafeArea(
          top: false,
          child: SingleChildScrollView(
            child: SheetGroup(
              margin: kTavernSheetMargin,
              title: context.l10n.tavernPackCastMapping,
              children: [
                for (final member in tavernPackCast(version))
                  SettingsTile(
                    key: ValueKey('tavern-pack-map-${member.localId}'),
                    icon: AppIcons.profile,
                    tinted: false,
                    title: member.name,
                    value: Text(
                      ticket.row.castImports.containsKey(member.localId)
                          ? context.l10n.tavernPackCastMapped
                          : context.l10n.tavernPackCastImportAction,
                    ),
                    chevron: false,
                    onTap: () async {
                      if (importing || !_rowLeaseOwns(ticket) || !_overlayOwns(ticket.page, overlay)) return;
                      if (ticket.row.castImports.containsKey(member.localId)) {
                        _edit(() => ticket.row.castImports = {...ticket.row.castImports}..remove(member.localId));
                      } else {
                        importing = true;
                        final mapping = await importTavernPackCast(
                          context,
                          ref,
                          version.ref,
                          member,
                          tavern: ticket.page.route.tavern,
                          owns: () => _rowLeaseOwns(ticket) && _overlayOwns(ticket.page, overlay),
                          onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
                          waitForIssues: true,
                        );
                        importing = false;
                        if (mapping == null || !_rowLeaseOwns(ticket) || !_overlayOwns(ticket.page, overlay)) return;
                        _edit(
                          () => ticket.row.castImports = {
                            ...ticket.row.castImports,
                            member.localId: TavernCastImportRef(
                              domainId: mapping.domainId,
                              operationId: mapping.operationId,
                            ),
                          },
                        );
                      }
                      if (sheet.mounted) setSheet(() {});
                    },
                  ),
              ],
            ),
          ),
        ),
      ),
    ).whenComplete(() => _endOverlay(overlay));
  }

  Future<void> _preview(_BindingsTicket ticket) async {
    final snapshot = ticket.snapshot;
    if (snapshot == null || widget.characterId == null || !_rowOwns(ticket)) return;
    final scope = TavernPackScopePreview(
      scope: widget.scope.kind,
      targetId: widget.scope.targetId,
      bindings: [
        for (final row in _rows)
          if (!row.removed)
            TavernPackBindingPreview(
              bindingId: row.id,
              packRef: row.packRef,
              enabled: row.enabled,
              aliases: row.saved?.aliases ?? const {},
            ),
      ],
    );
    final route = TavernPackPreviewPage.route(
      TavernGameplayContext(characterId: widget.characterId!, chatId: widget.chatId),
      proposed: [scope],
    );
    final navigator = _route?.navigator;
    if (navigator == null) return;
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  void _setEnabled(_RowTicket ticket, bool value) {
    if (!_rowOwns(ticket.page) || ticket.row.removed || ticket.row.enabled == value) return;
    _edit(() => ticket.row.enabled = value);
  }

  void _retry(_BindingsTicket ticket) {
    if (_busy || !_selectionOwns(ticket)) return;
    unawaited(_load());
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  String _title(L10n l10n) => switch (widget.scope.kind) {
    TavernGameplayScope.global => l10n.tavernPackScopeGlobal,
    TavernGameplayScope.character => l10n.tavernPackScopeCharacter,
    TavernGameplayScope.chat => l10n.tavernPackScopeChat,
  };

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final packs = ref.watch(tavernPacksProvider(true));
    final page = _ticket(packs);
    final editable = _rowOwns(page);
    final snapshot = _snapshot;
    final dirty = snapshot != null && _edits().isNotEmpty;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    if (snapshot == null) {
      final loading = _request?.phase == 'load' || _loadError == null;
      groups.add(
        data.group('tavern-bindings-state', '', [
          {
            ...data.info(
              'tavern-bindings-loading',
              loading ? l10n.commonInProgress : l10n.commonFailedTryAgain,
              loading ? '' : tavernPackErrorText(l10n, _loadError ?? StateError('')),
            ),
            if (!loading && _loadError != null) 'detailColor': danger,
          },
          if (!loading && _loadError != null)
            data.link('tavern-bindings-retry', l10n.commonRetry, editable ? () => _retry(page) : null),
        ]),
      );
    } else {
      if (snapshot.issues.isNotEmpty) {
        groups.add(
          data.group('tavern-bindings-issues', '', [
            for (final (index, issue) in snapshot.issues.indexed)
              data.info(
                'tavern-bindings-issue-$index',
                tavernPackIssueLine(issue).isEmpty ? l10n.tavernPackNothingNoted : tavernPackIssueLine(issue),
                '',
              ),
          ]),
        );
      }
      groups.add(
        data.group('tavern-bindings-actions', '', [
          if (widget.characterId != null)
            data.link(
              'tavern-bindings-preview',
              l10n.tavernPackPreview,
              editable ? () => unawaited(_preview(page)) : null,
            ),
          data.link('tavern-bindings-save', l10n.commonSave, dirty && editable ? () => unawaited(_save(page)) : null),
        ], footer: l10n.tavernPackBindingsSubtitle),
      );

      NativeRow rowTile(int index, _Row row) {
        final version = (page.list ?? const <TavernPackVersion>[])
            .where((candidate) => tavernPackSameRef(candidate.ref, row.packRef))
            .firstOrNull;
        final notes = [
          row.packRef.packVersion,
          if (row.saved == null) l10n.tavernPackUnsaved,
          if (version?.removed ?? false) l10n.tavernPackWithdrawnLabel,
          if (row.reset) l10n.tavernPackResetPending,
          if (row.castImports.isNotEmpty) l10n.tavernPackCastMappedCount(row.castImports.length),
          if (row.removed) l10n.tavernPackRemovedBindings,
        ];
        final ticket = _rowTicket(page, index, row);
        final enabled = _rowLeaseOwns(ticket) && !_busy && _overlay == null;
        return {
          ...data.link(
            'tavern-bindings-row-$index',
            version == null ? row.packRef.installedPackId : tavernPackTitle(version),
            enabled ? () => unawaited(_rowActions(ticket)) : null,
            detail: notes.join(' · '),
          ),
          'icon': AppIcons.zip.codePoint,
        };
      }

      final live = <NativeRow>[];
      final removed = <NativeRow>[];
      for (final (index, row) in _rows.indexed) {
        final tile = rowTile(index, row);
        if (row.removed) {
          removed.add(tile);
        } else {
          final ticket = _rowTicket(page, index, row);
          final enabled = _rowLeaseOwns(ticket) && !_busy && _overlay == null;
          live.add(tile);
          live.add(
            data.switchRow(
              'tavern-bindings-row-$index-enabled',
              tile['title']! as String,
              tile['detail']! as String,
              row.enabled,
              enabled ? (value) async => _setEnabled(ticket, value) : null,
            ),
          );
        }
      }
      groups.add(
        data.group('tavern-bindings-list', '', [
          ...live,
          data.link('tavern-bindings-add', l10n.tavernPackAdd, editable ? () => unawaited(_add(page)) : null),
        ], footer: l10n.tavernPackOrderNote),
      );
      if (removed.isNotEmpty) {
        groups.add(data.group('tavern-bindings-removed', l10n.tavernPackRemovedBindings, removed));
      }
    }

    if (_busy) {
      groups.add(
        data.group('tavern-bindings-busy', '', [data.info('tavern-bindings-busy', l10n.commonInProgress, '')]),
      );
    }

    return DiscardGuard(
      listenable: _never,
      isDirty: () => snapshot != null && _edits().isNotEmpty,
      child: NativeSettingsPage(
        title: _title(l10n),
        subtitle: l10n.tavernPackBindingsSubtitle,
        data: data,
        groups: groups,
        scope: (page, _busy, _serial, _overlay),
        onCancel: _cancel,
      ),
    );
  }
}
