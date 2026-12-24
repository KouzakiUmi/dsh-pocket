// Android mirror of 酒馆 › 历史版本. Dart keeps the version future, restore
// confirmation, operation identity, receipts, notices, invalidation and every
// stale callback fence. Kotlin only renders stable positional settings rows; a
// native failure never falls back to the old Flutter page.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_authoring.dart';
import '../../tavern/tavern_provider.dart';
import '../../tavern/tavern_tool_turns.dart' show tavernNewId;
import '../bots/bot_format.dart' show shortTime;
import '../common/app_dialog.dart';
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';

typedef _HistoryRouteTicket = ({
  int generation,
  TavernAuthoringSource source,
  String physicalResourceId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _HistoryTicket = ({
  _HistoryRouteTicket route,
  int revision,
  int overlay,
  bool busy,
  Future<List<TavernAuthoringRevisionSummary>> future,
  List<TavernAuthoringRevisionSummary>? versions,
  int? position,
  TavernAuthoringRevisionSummary? version,
  TavernAuthoringRevisionSummary? current,
});

class _HistoryRestore {
  _HistoryRestore(this.ticket, this.serial, this.operationId);

  final _HistoryTicket ticket;
  final int serial;
  final String operationId;
}

/// The native Android draft-history page. The public [TavernDraftHistoryPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernDraftHistoryPage extends ConsumerStatefulWidget {
  const NativeTavernDraftHistoryPage({super.key, required this.source});

  final TavernAuthoringSource source;

  @override
  ConsumerState<NativeTavernDraftHistoryPage> createState() => _NativeTavernDraftHistoryPageState();
}

class _NativeTavernDraftHistoryPageState extends ConsumerState<NativeTavernDraftHistoryPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  late Future<List<TavernAuthoringRevisionSummary>> _versions;
  List<TavernAuthoringRevisionSummary>? _loadedVersions;
  Object? _loadError;
  var _loading = true;
  var _readSerial = 0;
  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlay = 0;
  var _overlayOpen = false;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  Route<dynamic>? _route;
  String? _operation;
  var _busy = false;
  _HistoryRestore? _restoreOperation;
  String? _notice;
  var _noticeIsError = false;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    final routeChanged = !identical(_route, route);
    if (routeChanged) {
      _resetOwnership(closeOverlays: true, replaceRoute: true, route: route);
    }
    // The restore confirmation is the only covered route this page owns. Its
    // returning result is accepted explicitly; every other return retires the
    // closures captured before that route.
    if (!routeChanged && !_routeCurrent && current && !_overlayOpen) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) _retire();
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernDraftHistoryPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.source, widget.source) ||
        oldWidget.source.physicalResourceId != widget.source.physicalResourceId) {
      _retire();
    }
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _readSerial++;
    _serial++;
    _overlay++;
    _overlayOpen = false;
    _restoreOperation = null;
    _operation = null;
    _busy = false;
    super.dispose();
  }

  void _resetOwnership({bool closeOverlays = false, bool replaceRoute = false, Route<dynamic>? route}) {
    final retiringRoute = _route;
    _generation++;
    _revision++;
    _readSerial++;
    _serial++;
    _overlay++;
    _overlayOpen = false;
    _skipRouteRetire = false;
    _restoreOperation = null;
    _operation = null;
    _busy = false;
    _notice = null;
    _noticeIsError = false;
    if (replaceRoute) _route = route;
    _versions = _read();
    if (closeOverlays) _closeOverlays(retiringRoute);
  }

  void _retire() {
    if (!mounted) return;
    setState(() => _resetOwnership());
    _closeOverlays();
  }

  void _closeOverlays([Route<dynamic>? route]) {
    // A non-null final local, so the callback below keeps it promoted.
    final owner = route ?? _route;
    if (owner == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !owner.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == owner) return true;
        if (remaining.remove(candidate)) return false;
        // Never remove a replacement route pushed above an old confirmation.
        return true;
      });
    });
  }

  _HistoryRouteTicket _routeTicket() => (
    generation: _generation,
    source: widget.source,
    physicalResourceId: widget.source.physicalResourceId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  bool _contextOwns(_HistoryRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        identical(ticket.source, widget.source) &&
        ticket.physicalResourceId == widget.source.physicalResourceId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  Future<List<TavernAuthoringRevisionSummary>> _read() {
    final ticket = _routeTicket();
    final serial = ++_readSerial;
    _loadedVersions = null;
    _loadError = null;
    _loading = true;
    return ticket.tavern
        .listAuthoringRevisions(ticket.physicalResourceId)
        .then<List<TavernAuthoringRevisionSummary>>(
          (versions) {
            if (_contextOwns(ticket) && serial == _readSerial) {
              setState(() {
                _loadedVersions = versions;
                _loading = false;
              });
            }
            return versions;
          },
          onError: (Object error, StackTrace stackTrace) {
            if (_contextOwns(ticket) && serial == _readSerial) {
              setState(() {
                _loadError = error;
                _loading = false;
              });
            }
            return const [];
          },
        );
  }

  _HistoryTicket _ticket({int? position, TavernAuthoringRevisionSummary? version}) {
    final versions = _loadedVersions;
    return (
      route: _routeTicket(),
      revision: _revision,
      overlay: _overlay,
      busy: _busy,
      future: _versions,
      versions: versions,
      position: position,
      version: version,
      current: versions == null || versions.isEmpty ? null : versions.first,
    );
  }

  bool _baseOwns(_HistoryTicket ticket) => _contextOwns(ticket.route) && ticket.route.generation == _generation;

  bool _dataOwns(_HistoryTicket ticket) {
    if (!identical(ticket.future, _versions) || !identical(ticket.versions, _loadedVersions)) return false;
    final versions = _loadedVersions;
    if (!identical(versions, ticket.versions)) return false;
    final position = ticket.position;
    if (position != null) {
      if (versions == null ||
          position < 0 ||
          position >= versions.length ||
          !identical(versions[position], ticket.version)) {
        return false;
      }
      final version = ticket.version!;
      if (version.physicalResourceId != ticket.route.physicalResourceId) return false;
    }
    final current = ticket.current;
    if (current == null) return versions == null || versions.isEmpty;
    return versions != null &&
        versions.isNotEmpty &&
        identical(versions.first, current) &&
        current.physicalResourceId == ticket.route.physicalResourceId;
  }

  bool _rowOwns(_HistoryTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.overlay == _overlay &&
      !_overlayOpen &&
      !ticket.busy &&
      !_busy &&
      _dataOwns(ticket);

  /// A returning confirmation consumed its overlay token and revision, but must
  /// still own the same route, source, connection and version snapshots.
  bool _resultOwns(_HistoryTicket ticket) => _baseOwns(ticket) && _dataOwns(ticket);

  bool _operationOwns(_HistoryRestore operation) {
    final ticket = operation.ticket;
    return mounted &&
        _busy &&
        operation.serial == _serial &&
        identical(_restoreOperation, operation) &&
        operation.operationId == _operation &&
        _baseOwns(ticket) &&
        _route?.isCurrent == true &&
        ticket.revision == _revision &&
        ticket.overlay == _overlay &&
        !_overlayOpen &&
        ticket.busy &&
        _dataOwns(ticket);
  }

  int _beginOverlay() {
    _skipRouteRetire = false;
    setState(() {
      _overlayOpen = true;
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || !_overlayOpen || overlay != _overlay) return;
    setState(() {
      _overlayOpen = false;
      _revision++;
      if (!_routeCurrent && _route?.isCurrent == true) _skipRouteRetire = true;
    });
  }

  Future<void> _restore(_HistoryTicket ticket) async {
    if (_busy || !_rowOwns(ticket)) return;
    final version = ticket.version;
    final current = ticket.current;
    if (version == null || current == null || ticket.position == 0) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    bool? accepted;
    try {
      accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          _overlayRoutes.add(route);
          if (!mounted || overlay != _overlay) _closeOverlays();
        },
        builder: (dialog) => AlertDialog(
          title: Text(l10n.tavernDraftRestoreTitle(version.revision)),
          content: Text(l10n.tavernDraftRestoreBody),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(
              key: const ValueKey('tavern-draft-history-restore-confirm'),
              onPressed: () => Navigator.pop(dialog, true),
              child: Text(l10n.tavernDraftRestore),
            ),
          ],
        ),
      );
    } finally {
      if (dialogRoute != null) _overlayRoutes.remove(dialogRoute!);
      _endOverlay(overlay);
    }
    if (accepted != true ||
        !mounted ||
        overlay != _overlay ||
        _busy ||
        _route?.isCurrent != true ||
        !_resultOwns(ticket)) {
      return;
    }
    final operationId = _operation ??= tavernNewId();
    setState(() {
      _busy = true;
      _notice = null;
      _noticeIsError = false;
      _revision++;
    });
    final operation = _HistoryRestore(_ticket(position: ticket.position, version: version), ++_serial, operationId);
    _restoreOperation = operation;
    String notice;
    var noticeIsError = false;
    var retainOperation = false;
    try {
      final receipt = await operation.ticket.route.tavern.restoreAuthoringRevision(
        operation.ticket.route.physicalResourceId,
        revision: TavernAuthorityRevision(domainId: version.domainId, revision: version.revision),
        expectedAuthorityRevision: TavernAuthorityRevision(domainId: current.domainId, revision: current.revision),
        operationId: operationId,
      );
      if (!_operationOwns(operation)) return;
      notice = switch (receipt.committed) {
        true => l10n.tavernDraftRestored(version.revision),
        false => l10n.tavernDraftNotApplied(receipt.issue?.message ?? ''),
        null => l10n.tavernDraftUnconfirmed,
      };
      ref.invalidate(tavernCharacterDetailProvider);
    } on TavernAuthoringException catch (e) {
      if (!_operationOwns(operation)) return;
      notice = e.code == 'authority_conflict' ? l10n.tavernDraftRestoreMoved : e.message;
      noticeIsError = true;
    } on Object catch (e) {
      if (!_operationOwns(operation)) return;
      // An unknown outcome keeps the operation id, exactly like the Flutter
      // page: a later attempt continues this operation instead of repeating it.
      notice = l10n.tavernDraftApplyUnknown('$e'.split('\n').first);
      noticeIsError = true;
      retainOperation = true;
    }
    if (!_operationOwns(operation)) return;
    showBriefNotice(context, notice);
    setState(() {
      _notice = notice;
      _noticeIsError = noticeIsError;
      if (!retainOperation) _operation = null;
      _busy = false;
      _restoreOperation = null;
      _serial++;
      _revision++;
      _versions = _read();
    });
  }

  void _refresh(_HistoryTicket ticket) {
    if (_busy ||
        _overlayOpen ||
        ticket.overlay != _overlay ||
        !_baseOwns(ticket) ||
        ticket.revision != _revision ||
        _route?.isCurrent != true) {
      return;
    }
    setState(() {
      _revision++;
      _notice = null;
      _noticeIsError = false;
      _versions = _read();
    });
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
    final page = _ticket();
    final editable = _rowOwns(page);
    final versions = _loadedVersions ?? const <TavernAuthoringRevisionSummary>[];
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    if (_notice case final notice?) {
      groups.add(
        data.group('tavern-draft-history-notice-group', '', [
          {
            ...data.info('tavern-draft-history-notice', l10n.tavernDraftHistory, notice),
            'icon': _noticeIsError ? AppIcons.error.codePoint : AppIcons.history.codePoint,
            if (_noticeIsError) 'detailColor': danger,
          },
        ]),
      );
    }

    if (_loading) {
      groups.add(
        data.group('tavern-draft-history-state', '', [
          data.info('tavern-draft-history-loading', l10n.commonInProgress, ''),
        ]),
      );
    } else if (_loadError case final error?) {
      groups.add(
        data.group('tavern-draft-history-state', '', [
          {
            ...data.info('tavern-draft-history-empty', l10n.tavernDraftHistoryEmpty, '$error'),
            'icon': AppIcons.history.codePoint,
            'detailColor': danger,
          },
          data.link('tavern-draft-history-retry', l10n.commonRetry, editable ? () => _refresh(page) : null),
        ]),
      );
    } else if (versions.isEmpty) {
      groups.add(
        data.group('tavern-draft-history-state', '', [
          {
            ...data.info('tavern-draft-history-empty', l10n.tavernDraftHistoryEmpty, ''),
            'icon': AppIcons.history.codePoint,
          },
        ]),
      );
    } else {
      groups.add(
        data.group('tavern-draft-history-list', '', [
          for (final (index, version) in versions.indexed) ...[
            {
              ...data.info(
                'tavern-draft-history-version-$index',
                l10n.tavernDraftVersion(version.revision),
                [if (index == 0) l10n.tavernDraftVersionCurrent, shortTime(version.at.toLocal())].join(' · '),
              ),
              'icon': index == 0 ? AppIcons.done.codePoint : AppIcons.history.codePoint,
            },
            if (index != 0)
              () {
                final ticket = _ticket(position: index, version: version);
                return data.link(
                  'tavern-draft-history-restore-$index',
                  l10n.tavernDraftRestore,
                  _rowOwns(ticket) ? () => unawaited(_restore(ticket)) : null,
                  detail: l10n.tavernDraftVersion(version.revision),
                );
              }(),
          ],
        ], footer: l10n.tavernDraftHistoryNote),
      );
    }

    if (_busy) {
      groups.add(
        data.group('tavern-draft-history-busy-group', '', [
          data.info('tavern-draft-history-busy', l10n.commonInProgress, ''),
        ]),
      );
    }

    return NativeSettingsPage(
      title: l10n.tavernDraftHistory,
      subtitle: tavernDraftSourceName(l10n, widget.source),
      data: data,
      groups: groups,
      scope: (page, versions, _loading, _loadError, _busy, _operation, _notice, _noticeIsError),
      onCancel: _cancel,
    );
  }
}
