// Android mirror of the gameplay-pack composition preview. Dart keeps the
// resolution request, every source/definition/conflict/state line and the
// recursive plain formatter. Kotlin only renders stable positional settings
// rows; definition diagnostics keep the original Flutter sheet. A native
// failure never falls back to the old Flutter page.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_packs.dart';
import '../../tavern/tavern_provider.dart';
import '../settings/native_settings_page.dart';
import 'tavern_pack_widgets.dart';

typedef _PreviewRouteTicket = ({
  int generation,
  TavernGameplayContext gameplayContext,
  String characterId,
  String? chatId,
  String proposedKey,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _PreviewTicket = ({_PreviewRouteTicket route, int revision, TavernGameplayResolution? resolution});

class _PreviewRequest {
  _PreviewRequest(this.serial, this.ticket, this.proposed);

  final int serial;
  final _PreviewTicket ticket;
  final List<TavernPackScopePreview> proposed;
}

class _PreviewOverlay {
  _PreviewOverlay(this.token);

  final int token;
  final routes = <Route<dynamic>>{};
  bool covered = false;
}

/// The native Android composition preview. [TavernPackPreviewPage] dispatches
/// here directly and deliberately has no Flutter-page fallback.
class NativeTavernPackPreviewPage extends ConsumerStatefulWidget {
  const NativeTavernPackPreviewPage({super.key, required this.gameplayContext, this.proposed = const []});

  final TavernGameplayContext gameplayContext;
  final List<TavernPackScopePreview> proposed;

  @override
  ConsumerState<NativeTavernPackPreviewPage> createState() => _NativeTavernPackPreviewPageState();
}

class _NativeTavernPackPreviewPageState extends ConsumerState<NativeTavernPackPreviewPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  _PreviewRequest? _request;
  _PreviewOverlay? _overlay;
  TavernGameplayResolution? _resolution;
  Object? _loadError;
  var _loading = true;
  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlaySerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  late TavernGameplayContext _contextSnapshot;
  late String _proposedSnapshot;

  @override
  void initState() {
    super.initState();
    _contextSnapshot = widget.gameplayContext;
    _proposedSnapshot = _proposedKey(widget.proposed);
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _contextChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _contextChanged());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _contextChanged());
    ref.listenManual(tavernProvider, (_, _) => _contextChanged());
  }

  @override
  void didUpdateWidget(NativeTavernPackPreviewPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final contextChanged = !_sameContext(_contextSnapshot, widget.gameplayContext);
    final proposedChanged = _proposedSnapshot != _proposedKey(widget.proposed);
    _contextSnapshot = widget.gameplayContext;
    _proposedSnapshot = _proposedKey(widget.proposed);
    if (contextChanged || proposedChanged) {
      _contextChanged();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    // A clean sheet return can finish after the route becomes current again.
    // Its skip flag must never waive retirement for the next unrelated route.
    if (!current) _skipRouteRetire = false;
    if (!identical(_route, route)) {
      _resetOwnership(clear: true, route: route);
      _closeOverlays();
      _scheduleLoad();
    } else if (!_routeCurrent && current && _overlay == null) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      // Only a clean return from our own issues sheet keeps the resolution.
      if (!ownReturn) {
        _resetOwnership(clear: true);
        _scheduleLoad();
      }
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _serial++;
    _overlay++;
    _request = null;
    _overlay = null;
    _overlayRoutes.clear();
    super.dispose();
  }

  void _resetOwnership({bool clear = false, Route<dynamic>? route}) {
    _generation++;
    _revision++;
    _serial++;
    _request = null;
    _overlay = null;
    _skipRouteRetire = false;
    if (route != null) _route = route;
    if (clear) {
      _resolution = null;
      _loadError = null;
      _loading = true;
    }
  }

  void _contextChanged() {
    if (!mounted) return;
    setState(() => _resetOwnership(clear: true));
    _closeOverlays();
    _scheduleLoad();
  }

  void _scheduleLoad() {
    final generation = _generation;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && generation == _generation && _route?.isActive != false) unawaited(_load());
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

  _PreviewOverlay _beginOverlay() {
    final overlay = _PreviewOverlay(++_overlaySerial);
    _skipRouteRetire = false;
    setState(() {
      _overlay = overlay;
      _revision++;
    });
    return overlay;
  }

  void _trackOverlay(_PreviewOverlay overlay, ModalRoute<Object?> route, Route<dynamic>? nextRoute) {
    if (!mounted || !identical(_overlay, overlay)) return;
    overlay.routes.add(route);
    _overlayRoutes.add(route);
    if (nextRoute != null) overlay.covered = true;
  }

  void _endOverlay(_PreviewOverlay overlay, _PreviewTicket ticket) {
    for (final route in overlay.routes) {
      _overlayRoutes.remove(route);
    }
    if (!mounted || !identical(_overlay, overlay)) return;
    if (!_baseOwns(ticket.route) || !identical(ticket.resolution, _resolution)) {
      _contextChanged();
      return;
    }
    if (overlay.covered) {
      // The preview may never have become current between the covering route
      // and this sheet closing, so didChangeDependencies cannot retire it.
      _contextChanged();
      return;
    }
    final current = ModalRoute.isCurrentOf(context) != false;
    setState(() {
      _overlay = null;
      _revision++;
      if (current && !overlay.covered) _skipRouteRetire = true;
    });
  }

  static bool _sameContext(TavernGameplayContext a, TavernGameplayContext b) =>
      a.characterId == b.characterId && a.chatId == b.chatId;

  static String _proposedKey(List<TavernPackScopePreview> proposed) => jsonEncode([
    for (final scope in proposed)
      {
        'scope': scope.scope.name,
        'targetId': scope.targetId,
        'bindings': [
          for (final binding in scope.bindings)
            {
              'bindingId': binding.bindingId,
              'installedPackId': binding.packRef.installedPackId,
              'packVersion': binding.packRef.packVersion,
              'enabled': binding.enabled,
              'aliases': {for (final key in binding.aliases.keys.toList()..sort()) key: binding.aliases[key]},
            },
        ],
      },
  ]);

  static List<TavernPackScopePreview> _copyProposed(List<TavernPackScopePreview> proposed) => [
    for (final scope in proposed)
      TavernPackScopePreview(
        scope: scope.scope,
        targetId: scope.targetId,
        bindings: [
          for (final binding in scope.bindings)
            TavernPackBindingPreview(
              bindingId: binding.bindingId,
              packRef: binding.packRef,
              enabled: binding.enabled,
              aliases: Map.unmodifiable(binding.aliases),
            ),
        ],
      ),
  ];

  _PreviewRouteTicket _routeTicket() => (
    generation: _generation,
    gameplayContext: widget.gameplayContext,
    characterId: widget.gameplayContext.characterId,
    chatId: widget.gameplayContext.chatId,
    proposedKey: _proposedKey(widget.proposed),
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  bool _baseOwns(_PreviewRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        _sameContext(ticket.gameplayContext, widget.gameplayContext) &&
        ticket.characterId == widget.gameplayContext.characterId &&
        ticket.chatId == widget.gameplayContext.chatId &&
        ticket.proposedKey == _proposedKey(widget.proposed) &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive != false &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  _PreviewTicket _ticket() => (route: _routeTicket(), revision: _revision, resolution: _resolution);

  bool _rowOwns(_PreviewTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent != false &&
      ticket.revision == _revision &&
      _overlay == null &&
      !_loading &&
      _loadError == null &&
      identical(ticket.resolution, _resolution) &&
      ticket.resolution != null;

  bool _canRetry(_PreviewTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent != false &&
      ticket.revision == _revision &&
      _overlay == null &&
      !_loading;

  bool _requestOwns(_PreviewRequest request) =>
      mounted &&
      identical(_request, request) &&
      request.serial == _serial &&
      _route?.isActive != false &&
      _baseOwns(request.ticket.route);

  Future<void> _load() async {
    if (!mounted || _request != null || _overlay != null || _route?.isActive == false) return;
    final request = _PreviewRequest(++_serial, _ticket(), _copyProposed(widget.proposed));
    final ticket = request.ticket.route;
    setState(() {
      _request = request;
      _resolution = null;
      _loadError = null;
      _loading = true;
      _revision++;
    });
    try {
      final resolution = await ticket.tavern.resolveGameplayConfig(
        ticket.gameplayContext,
        proposedScopes: request.proposed,
        validateCurrentState: ticket.chatId != null,
      );
      if (!_requestOwns(request)) return;
      setState(() {
        _resolution = resolution;
        _loadError = null;
        _loading = false;
        _revision++;
      });
    } on Object catch (error) {
      if (!_requestOwns(request)) return;
      setState(() {
        _resolution = null;
        _loadError = error;
        _loading = false;
        _revision++;
      });
    } finally {
      _finish(request);
    }
  }

  void _finish(_PreviewRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _serial++;
      _revision++;
    });
  }

  Future<void> _showIssues(
    _PreviewTicket ticket, {
    required String title,
    required List<Map<String, Object?>> issues,
  }) async {
    if (issues.isEmpty || !_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    try {
      await showTavernPackIssues(
        context,
        title: title,
        issues: issues,
        onRouteChanged: (route, next) => _trackOverlay(overlay, route, next),
      );
    } finally {
      _endOverlay(overlay, ticket);
    }
  }

  void _retry(_PreviewTicket ticket) {
    if (!_canRetry(ticket)) return;
    setState(() => _revision++);
    unawaited(_load());
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  /// A row's plain fields as `key: value`, exactly as the Flutter page: a
  /// nested winner is parenthesised and shadowed sources follow on one line.
  static String _plain(Map<String, Object?> row) => [
    for (final e in row.entries)
      if (e.value case final v? when v is! Map && v is! List)
        '${e.key}: $v'
      else if (e.value case {'installedPackId': _, 'packVersion': final version})
        '${e.key}: $version'
      else if (e.value case final Map<String, Object?> source when e.key == 'winner')
        '${e.key}: (${_plain(source)})'
      else if (e.value case final List<Object?> sources when e.key == 'shadowed' && sources.isNotEmpty)
        '${e.key}: ${[for (final s in sources.whereType<Map<String, Object?>>()) '(${_plain(s)})'].join(' ')}',
  ].join(' · ');

  // Kotlin requires a non-blank title; the marker keeps the original row's
  // entire value in the selectable monospaced detail rather than duplicating it.
  static NativeRow _line(NativeSettingsData data, String id, String text) => {
    ...data.info(id, '·', text, mono: true),
    'selectable': true,
  };

  static NativeRow _issue(NativeSettingsData data, String id, Map<String, Object?> issue, int errorColor) => {
    ..._line(data, id, '${tavernPackIssueBlocking(issue) ? '✕ ' : '· '}${tavernPackIssueLine(issue)}'),
    if (tavernPackIssueBlocking(issue)) 'detailColor': errorColor,
  };

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final page = _ticket();
    final editable = _rowOwns(page);
    final retryable = _canRetry(page);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final errorColor = Theme.of(context).colorScheme.error.toARGB32();

    if (_loading) {
      groups.add(
        data.group('tavern-pack-preview-loading', '', [
          _line(data, 'tavern-pack-preview-loading-row', l10n.commonInProgress),
        ]),
      );
    } else if (_loadError case final error?) {
      groups.add(
        data.group('tavern-pack-preview-error', '', [
          {
            ...data.info(
              'tavern-pack-preview-error-row',
              l10n.commonFailedTryAgain,
              tavernPackErrorText(l10n, error),
              mono: true,
            ),
            'detailColor': errorColor,
          },
          data.link('tavern-pack-preview-retry', l10n.commonRetry, retryable ? () => _retry(page) : null),
        ]),
      );
    } else if (_resolution case final resolution?) {
      final state = resolution.currentState;
      groups.add(
        data.group('tavern-pack-preview-sources', l10n.tavernPackPreviewSources, [
          for (final (index, source) in resolution.sources.indexed)
            _line(data, 'tavern-pack-preview-source-$index', _plain(source)),
        ]),
      );
      groups.add(
        data.group('tavern-pack-preview-definitions', l10n.tavernPackPreviewDefinitions, [
          for (final (index, definition) in resolution.definitions.indexed)
            () {
              final issues = [
                for (final issue in definition['issues'] as List<Object?>? ?? const []) issue! as Map<String, Object?>,
              ];
              final title = '${definition['domain'] ?? definition['path'] ?? ''}';
              final summary = _plain({
                for (final entry in definition.entries)
                  if (entry.key != 'domain' && entry.key != 'path') entry.key: entry.value,
              });
              return data.link(
                'tavern-pack-preview-definition-$index',
                title.isEmpty ? '·' : title,
                editable && issues.isNotEmpty
                    ? () => unawaited(_showIssues(ticket: page, title: title, issues: issues))
                    : null,
                detail: [
                  if (summary.isNotEmpty) summary,
                  if (issues.isNotEmpty) l10n.tavernPackIssueCount(issues.length),
                ].join(' · '),
              );
            }(),
        ]),
      );
      groups.add(
        data.group(
          'tavern-pack-preview-conflicts',
          l10n.tavernPackPreviewConflicts,
          resolution.conflicts.isEmpty
              ? [_line(data, 'tavern-pack-preview-conflicts-empty', l10n.tavernPackNothingNoted)]
              : [
                  for (final (index, conflict) in resolution.conflicts.indexed)
                    _issue(data, 'tavern-pack-preview-conflict-$index', conflict, errorColor),
                ],
        ),
      );
      if (resolution.fieldSources.isNotEmpty) {
        groups.add(
          data.group('tavern-pack-preview-fields', l10n.tavernPackPreviewFields, [
            for (final (index, field) in resolution.fieldSources.indexed)
              _line(data, 'tavern-pack-preview-field-$index', _plain(field)),
          ]),
        );
      }
      if (resolution.resources.isNotEmpty) {
        groups.add(
          data.group('tavern-pack-preview-resources', l10n.tavernPackResources, [
            for (final (index, resource) in resolution.resources.indexed)
              _line(data, 'tavern-pack-preview-resource-$index', _plain(resource)),
          ]),
        );
      }
      if (page.route.gameplayContext.chatId != null) {
        groups.add(
          data.group('tavern-pack-preview-state', l10n.tavernPackPreviewState, [
            _line(
              data,
              'tavern-pack-preview-state-value',
              state == null
                  ? l10n.tavernPackStateUnavailable
                  : !state.validated
                  ? l10n.tavernPackStateNotValidated
                  : state.issues.isEmpty
                  ? l10n.tavernPackStateValid
                  : l10n.tavernPackStateInvalid,
            ),
            if (state != null) ...[
              if (!state.valueExists) _line(data, 'tavern-pack-preview-state-missing', l10n.tavernPackStateMissing),
              for (final (index, issue) in state.issues.indexed)
                _issue(data, 'tavern-pack-preview-state-issue-$index', issue, errorColor),
            ],
          ]),
        );
      }
      groups.add(
        data.group('tavern-pack-preview-note', '', [
          _line(data, 'tavern-pack-preview-note-row', l10n.tavernPackPreviewNote),
        ]),
      );
    }

    return NativeSettingsPage(
      title: l10n.tavernPackPreview,
      subtitle: l10n.tavernPackPreviewSubtitle,
      data: data,
      groups: groups,
      scope: (page, _resolution, _loading, _loadError, _overlay),
      onCancel: _cancel,
    );
  }
}
