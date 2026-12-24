// Android mirror of one installed gameplay-pack version. Dart keeps the
// catalog, version selection, export, withdrawal, bindings, cast imports and
// diagnostics. Kotlin only renders stable positional settings rows; a native
// failure never falls back to the old Flutter page.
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
import '../../tavern/tavern_tool_turns.dart' show tavernNewId;
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../settings/settings_widgets.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_chat_files.dart' show tavernChatFileName;
import 'tavern_pack_bindings_page.dart';
import 'tavern_pack_widgets.dart';
import 'tavern_widgets.dart' show kTavernSheetMargin, tavernCardSinkProvider;

typedef _PackRouteTicket = ({
  int generation,
  String installedPackId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _PackTicket = ({
  _PackRouteTicket route,
  int revision,
  AsyncValue<List<TavernPackVersion>> packs,
  List<TavernPackVersion>? list,
  int? position,
  TavernPackVersion? version,
  String versionName,
  String domainId,
  int availability,
});

typedef _PackRequest = ({int serial, _PackTicket ticket, String phase});

class _PackOverlay {
  _PackOverlay(this.token);

  final int token;
  final routes = <Route<dynamic>>{};
  bool covered = false;
}

/// The native Android gameplay-pack detail page. The public `TavernPackPage`
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernPackPage extends ConsumerStatefulWidget {
  const NativeTavernPackPage({super.key, required this.packRef});

  final TavernPackVersionRef packRef;

  @override
  ConsumerState<NativeTavernPackPage> createState() => _NativeTavernPackPageState();
}

class _NativeTavernPackPageState extends ConsumerState<NativeTavernPackPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  ProviderSubscription<AsyncValue<List<TavernPackVersion>>>? _packsSubscription;
  Route<dynamic>? _route;
  _PackRequest? _request;
  _PackOverlay? _overlay;
  late String _version = widget.packRef.packVersion;

  /// A withdrawal not answered yet goes again with its own id.
  String? _removal;

  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlaySerial = 0;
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
    _packsSubscription = ref.listenManual(tavernPacksProvider(true), (previous, next) {
      // The initial snapshot (including its loading states) establishes rows.
      if (previous == null || identical(previous, next)) return;
      // Any later replacement, invalidation, error or tombstone round trip
      // retires closures, even when the old objects eventually return.
      _retire(closeOverlays: false);
    });
  }

  @override
  void didUpdateWidget(NativeTavernPackPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.packRef.installedPackId != widget.packRef.installedPackId ||
        oldWidget.packRef.packVersion != widget.packRef.packVersion) {
      _version = widget.packRef.packVersion;
      _retire(notify: false);
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!identical(_route, route)) {
      _resetOwnership();
      _closeOverlays();
    }
    if (!_routeCurrent && current) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      // The file picker is not used here. Returning from a version/issue sheet,
      // confirmation or bindings page retires every callback captured before it.
      if (!ownReturn) _resetOwnership(closeOverlays: true);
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
    _overlay = null;
    _request = null;
    _overlayRoutes.clear();
    super.dispose();
  }

  void _resetOwnership({bool closeOverlays = false}) {
    _generation++;
    _revision++;
    _serial++;
    _request = null;
    _overlay = null;
    _removal = null;
    if (closeOverlays) _closeOverlays();
  }

  void _retire({bool notify = true, bool closeOverlays = true}) {
    if (!mounted) return;
    if (notify) {
      setState(() => _resetOwnership(closeOverlays: closeOverlays));
    } else {
      _resetOwnership(closeOverlays: closeOverlays);
    }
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

  _PackOverlay _beginOverlay() {
    final overlay = _PackOverlay(++_overlaySerial);
    _skipRouteRetire = false;
    setState(() {
      _overlay = overlay;
      _revision++;
    });
    return overlay;
  }

  void _trackOverlay(_PackOverlay overlay, ModalRoute<Object?> route, Route<dynamic>? nextRoute) {
    if (!mounted || !identical(_overlay, overlay)) return;
    overlay.routes.add(route);
    _overlayRoutes.add(route);
    // A route above our own helper is not a clean return, even if it later
    // reveals the same helper before that helper closes.
    if (nextRoute != null) overlay.covered = true;
  }

  bool _endOverlay(_PackOverlay overlay) {
    for (final route in overlay.routes) {
      _overlayRoutes.remove(route);
    }
    if (!mounted || !identical(_overlay, overlay)) return false;
    final current = ModalRoute.isCurrentOf(context) != false;
    setState(() {
      _overlay = null;
      _revision++;
      // Leave _routeCurrent to didChangeDependencies, which consumes this
      // clean return on the next frame and cannot leave a stale skip behind.
      if (current && !overlay.covered) _skipRouteRetire = true;
    });
    return !overlay.covered;
  }

  _PackRouteTicket _routeTicket() => (
    generation: _generation,
    installedPackId: widget.packRef.installedPackId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _PackTicket _ticket(AsyncValue<List<TavernPackVersion>> packs, {TavernPackVersion? version}) {
    final list = packs.value;
    final position = version == null ? null : list?.indexOf(version);
    return (
      route: _routeTicket(),
      revision: _revision,
      packs: packs,
      list: list,
      position: position,
      version: version,
      versionName: version?.ref.packVersion ?? _version,
      domainId: version?.availability.domainId ?? '',
      availability: version?.availability.revision ?? -1,
    );
  }

  bool _baseOwns(_PackRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.installedPackId == widget.packRef.installedPackId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _dataOwns(_PackTicket ticket) {
    final packs = ref.read(tavernPacksProvider(true));
    if (!identical(ticket.packs, packs) || !identical(ticket.list, packs.value)) return false;
    final version = ticket.version;
    if (version == null) return ticket.position == null;
    final position = ticket.position;
    final list = packs.value;
    return position != null &&
        position >= 0 &&
        position < (list?.length ?? 0) &&
        identical(list?[position], version) &&
        version.ref.installedPackId == ticket.route.installedPackId &&
        version.ref.packVersion == ticket.versionName &&
        version.availability.domainId == ticket.domainId &&
        version.availability.revision == ticket.availability &&
        version.ref.packVersion == _version;
  }

  bool _selectionOwns(_PackTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      _overlay == null &&
      _dataOwns(ticket);

  bool _rowOwns(_PackTicket ticket) => _selectionOwns(ticket) && !_busy;

  bool _requestOwns(_PackRequest request) =>
      mounted &&
      identical(_request, request) &&
      request.serial == _serial &&
      _route?.isCurrent == true &&
      _baseOwns(request.ticket.route) &&
      _dataOwns(request.ticket);

  _PackRequest? _begin(_PackTicket ticket, String phase) {
    if (!_rowOwns(ticket)) return null;
    final request = (serial: ++_serial, ticket: ticket, phase: phase);
    setState(() {
      _request = request;
      _revision++;
    });
    return request;
  }

  void _finish(_PackRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _serial++;
      _revision++;
    });
  }

  Future<void> _export(_PackTicket ticket) async {
    final version = ticket.version;
    if (version == null) return;
    final request = _begin(ticket, 'export');
    if (request == null) return;
    final l10n = context.l10n;
    final sink = ref.read(tavernCardSinkProvider);
    try {
      final bytes = await request.ticket.route.tavern.exportInstalledGameplayPack(version.ref);
      if (!_requestOwns(request)) return;
      final name = tavernChatFileName('${tavernPackTitle(version)} ${version.ref.packVersion}', extension: 'dshpack');
      await sink(name, bytes, 'application/zip');
    } on Object catch (e) {
      if (_requestOwns(request)) showBriefNotice(context, tavernPackErrorText(l10n, e));
    } finally {
      _finish(request);
    }
  }

  Future<void> _withdraw(_PackTicket ticket) async {
    final version = ticket.version;
    if (version == null || version.removed) return;
    final request = _begin(ticket, 'withdraw');
    if (request == null) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    var confirmed = false;
    try {
      confirmed = await tavernPackConfirm(
        context,
        title: l10n.tavernPackWithdrawTitle(version.ref.packVersion),
        message: l10n.tavernPackWithdrawNote,
        action: l10n.tavernPackWithdraw,
        onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
      );
    } finally {
      _endOverlay(overlay);
    }
    if (!confirmed || !_requestOwns(request)) return;
    final container = ProviderScope.containerOf(context, listen: false);
    try {
      await request.ticket.route.tavern.removeGameplayPackVersion(
        version.ref,
        expected: version.availability,
        operationId: _removal ??= tavernNewId(),
      );
      if (!_requestOwns(request)) return;
      _removal = null;
    } on TavernGameplayException catch (e) {
      // Refused: a new try is a new intent, against what is there now.
      if (!_requestOwns(request)) return;
      _removal = null;
      showBriefNotice(context, tavernPackErrorText(l10n, e));
    } on Object catch (e) {
      if (_requestOwns(request)) showBriefNotice(context, tavernPackErrorText(l10n, e));
    }
    if (!_requestOwns(request)) return;
    // The list behind this page refreshes even if this page is left meanwhile.
    container.invalidate(tavernPacksProvider);
  }

  Future<void> _pickVersion(_PackTicket ticket) async {
    if (!_selectionOwns(ticket)) return;
    final versions = [
      for (final version in ticket.list ?? const <TavernPackVersion>[])
        if (version.ref.installedPackId == ticket.route.installedPackId) version,
    ];
    if (versions.length < 2) return;
    final overlay = _beginOverlay();
    try {
      await showAppSheet<void>(
        context,
        builder: (sheet) => SafeArea(
          top: false,
          child: SingleChildScrollView(
            child: SheetGroup(
              margin: kTavernSheetMargin,
              children: [
                for (final version in versions.reversed)
                  SettingsTile(
                    key: ValueKey('tavern-pack-version-${version.ref.packVersion}'),
                    tinted: false,
                    title: version.ref.packVersion,
                    value: version.removed ? Text(context.l10n.tavernPackWithdrawnLabel) : null,
                    trailing: version.ref.packVersion == _version ? const Icon(AppIcons.selected, size: 20) : null,
                    chevron: false,
                    onTap: () {
                      Navigator.of(sheet).pop();
                      if (!mounted ||
                          !identical(_overlay, overlay) ||
                          overlay.covered ||
                          !_baseOwns(ticket.route) ||
                          !_dataOwns(ticket)) {
                        return;
                      }
                      // Another version is another withdrawal, with its own id.
                      setState(() {
                        if (version.ref.packVersion != _version) _removal = null;
                        _version = version.ref.packVersion;
                        _generation++;
                        _revision++;
                        _serial++;
                      });
                    },
                  ),
              ],
            ),
          ),
        ),
        onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
      );
    } finally {
      _endOverlay(overlay);
    }
  }

  Future<void> _importCast(_PackTicket ticket, TavernPackCast member) async {
    final version = ticket.version;
    if (version == null || version.removed) return;
    final request = _begin(ticket, 'cast');
    if (request == null) return;
    final overlay = _beginOverlay();
    try {
      await importTavernPackCast(
        context,
        ref,
        version.ref,
        member,
        tavern: request.ticket.route.tavern,
        owns: () => _requestOwns(request),
        onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
        waitForIssues: true,
      );
    } finally {
      _endOverlay(overlay);
      _finish(request);
    }
  }

  Future<void> _showIssues(
    _PackTicket ticket, {
    required String title,
    required List<Map<String, Object?>> issues,
    String? note,
  }) async {
    if (issues.isEmpty || !_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    try {
      await showTavernPackIssues(
        context,
        title: title,
        note: note,
        issues: issues,
        onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
      );
    } finally {
      _endOverlay(overlay);
    }
  }

  Future<void> _openGlobal(_PackTicket ticket) async {
    final version = ticket.version;
    if (version == null || version.removed || !_rowOwns(ticket)) return;
    final route = TavernPackBindingsPage.route((kind: TavernGameplayScope.global, targetId: null), adding: version.ref);
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    final navigator = _route?.navigator;
    if (navigator == null) {
      _endOverlay(overlay);
      return;
    }
    try {
      if (!_baseOwns(ticket.route) || !_dataOwns(ticket) || _route?.isCurrent != true) return;
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  void _refresh(_PackTicket ticket) {
    if (_busy || !_baseOwns(ticket.route) || _route?.isCurrent != true) return;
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
    final packs = ref.watch(tavernPacksProvider(true));
    final versions = [
      for (final version in packs.value ?? const <TavernPackVersion>[])
        if (version.ref.installedPackId == widget.packRef.installedPackId) version,
    ];
    final version = versions.where((version) => version.ref.packVersion == _version).firstOrNull;
    final page = _ticket(packs, version: version);
    final editable = _rowOwns(page);
    final selectable = _selectionOwns(page);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    if (version == null) {
      if (packs.isLoading) {
        groups.add(data.group('tavern-pack-state', '', [data.info('tavern-pack-loading', l10n.commonInProgress, '')]));
      } else {
        groups.add(
          data.group('tavern-pack-state', '', [
            {...data.info('tavern-pack-not-found', l10n.tavernPackVersionNotFound, ''), 'icon': AppIcons.zip.codePoint},
          ]),
        );
      }
      if (packs.hasError) {
        final error = tavernPackErrorText(l10n, packs.error!);
        groups.add(
          data.group('tavern-pack-error', '', [
            {
              ...data.info('tavern-pack-load-error', l10n.commonFailedTryAgain, error),
              'icon': AppIcons.error.codePoint,
              'detailColor': danger,
            },
            data.link('tavern-pack-retry', l10n.commonRetry, editable ? () => _refresh(page) : null),
          ]),
        );
      }
    } else {
      final cast = tavernPackCast(version);
      final resources = tavernPackResources(version);
      final dshgo = version.inspection['dshgo'];
      final declarationIssues = [
        if (dshgo is Map<String, Object?>) ...[
          for (final issue in dshgo['issues'] as List<Object?>? ?? const []) issue! as Map<String, Object?>,
          for (final block in dshgo['blocks'] as List<Object?>? ?? const [])
            if (block case {'status': final status} when status != 'executable' && status != 'absent')
              block as Map<String, Object?>,
        ],
      ];
      final title = tavernPackTitle(version);
      groups.add(
        data.group('tavern-pack-version-group', '', [
          data.link(
            'tavern-pack-version',
            l10n.tavernPackVersion,
            selectable && versions.length > 1 ? () => unawaited(_pickVersion(page)) : null,
            detail: version.removed ? l10n.tavernPackWithdrawnShort(_version) : _version,
          ),
          if (!version.removed)
            data.link(
              'tavern-pack-global',
              l10n.tavernPackAddGlobal,
              editable ? () => unawaited(_openGlobal(page)) : null,
            ),
        ], footer: version.removed ? null : l10n.tavernPackAddNote),
      );
      if (cast.isNotEmpty) {
        groups.add(
          data.group('tavern-pack-cast-group', l10n.tavernPackCast, [
            for (final (index, member) in cast.indexed)
              data.link(
                'tavern-pack-cast-$index',
                member.name,
                editable && !version.removed ? () => unawaited(_importCast(page, member)) : null,
                detail: [if (member.resource) l10n.tavernPackCastFromCard, l10n.tavernPackCastImportAction].join(' · '),
              ),
          ], footer: l10n.tavernPackCastNote),
        );
      }
      if (resources.isNotEmpty) {
        groups.add(
          data.group('tavern-pack-resources-group', l10n.tavernPackResources, [
            for (final (index, resource) in resources.indexed)
              () {
                final issues = tavernPackResourceIssues(version, resource['localId']! as String);
                return data.link(
                  'tavern-pack-resource-$index',
                  resource['localId']! as String,
                  editable && issues.isNotEmpty
                      ? () => unawaited(_showIssues(page, title: resource['localId']! as String, issues: issues))
                      : null,
                  detail: [
                    '${resource['kind']} · ${resource['path']}',
                    if (issues.isNotEmpty) l10n.tavernPackIssueCount(issues.length),
                  ].join(' · '),
                );
              }(),
          ]),
        );
      }
      groups.add(
        data.group('tavern-pack-actions', '', [
          {
            ...data.link(
              'tavern-pack-declaration',
              l10n.tavernPackDeclaration,
              editable && declarationIssues.isNotEmpty
                  ? () => unawaited(
                      _showIssues(
                        page,
                        title: l10n.tavernPackDeclaration,
                        note: l10n.tavernPackDeclarationNote,
                        issues: declarationIssues,
                      ),
                    )
                  : null,
              detail: declarationIssues.isEmpty
                  ? l10n.tavernPackNothingNoted
                  : l10n.tavernPackIssueCount(declarationIssues.length),
            ),
            'icon': AppIcons.diagnostics.codePoint,
          },
          {
            ...data.link(
              'tavern-pack-export',
              l10n.tavernPackExportOriginal,
              editable ? () => unawaited(_export(page)) : null,
            ),
            'icon': AppIcons.share.codePoint,
          },
          if (!version.removed)
            {
              ...data.link(
                'tavern-pack-withdraw',
                l10n.tavernPackWithdraw,
                editable ? () => unawaited(_withdraw(page)) : null,
              ),
              'icon': AppIcons.archive.codePoint,
              'tint': danger,
            },
        ]),
      );
    }

    if (_busy) {
      groups.add(data.group('tavern-pack-busy-group', '', [data.info('tavern-pack-busy', l10n.commonInProgress, '')]));
    }

    return NativeSettingsPage(
      title: version == null ? l10n.tavernPacks : tavernPackTitle(version),
      subtitle: version == null || tavernPackTitle(version) == version.externalPackId ? null : version.externalPackId,
      data: data,
      groups: groups,
      scope: (page, _version, _busy, _serial, _overlay),
      onCancel: _cancel,
    );
  }
}
