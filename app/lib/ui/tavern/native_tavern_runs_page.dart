// Android mirror of 酒馆 › 后台记录. Dart keeps the audit read, every family
// label/icon/line rule, the raw record and all stale-callback fences. Kotlin
// only renders stable positional settings rows; native failure has no Flutter
// fallback.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_agent_runs.dart';
import '../../tavern/tavern_provider.dart';
import '../bots/bot_format.dart' show shortTime;
import '../common/app_sheet.dart';
import '../common/sheet_title_bar.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_runs_page.dart' show TavernRunsPage;

typedef _RunsRouteTicket = ({
  int generation,
  String chatId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _RunsTicket = ({
  _RunsRouteTicket route,
  int revision,
  List<TavernAgentRun>? runs,
  int? position,
  TavernAgentRun? run,
  String? id,
  String? nodeId,
});

/// The native Android audit page. [TavernRunsPage] dispatches here directly.
class NativeTavernRunsPage extends ConsumerStatefulWidget {
  const NativeTavernRunsPage({super.key, required this.chatId});

  final String chatId;

  @override
  ConsumerState<NativeTavernRunsPage> createState() => _NativeTavernRunsPageState();
}

class _NativeTavernRunsPageState extends ConsumerState<NativeTavernRunsPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  List<TavernAgentRun>? _runs;
  Object? _loadError;
  var _loading = true;
  var _generation = 0;
  var _revision = 0;
  var _readSerial = 0;
  var _overlay = 0;
  var _overlayOpen = false;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  Route<dynamic>? _route;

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
    } else if (!_routeCurrent && current && !_overlayOpen) {
      // Covering and returning retires callbacks captured before that route.
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) _resetOwnership();
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernRunsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.chatId != widget.chatId) {
      setState(() => _resetOwnership(closeOverlays: true));
    }
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _readSerial++;
    _overlay++;
    _overlayOpen = false;
    _skipRouteRetire = false;
    _overlayRoutes.clear();
    super.dispose();
  }

  void _resetOwnership({bool closeOverlays = false, bool replaceRoute = false, Route<dynamic>? route}) {
    final retiringRoute = _route;
    _generation++;
    _revision++;
    _readSerial++;
    _overlay++;
    _overlayOpen = false;
    _runs = null;
    _loadError = null;
    _loading = true;
    if (replaceRoute) _route = route;
    unawaited(_read());
    if (closeOverlays) _closeOverlays(retiringRoute);
  }

  void _retire() {
    if (!mounted) return;
    setState(() => _resetOwnership(closeOverlays: true));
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
        // Never pop a replacement route above an old raw-record sheet.
        return true;
      });
    });
  }

  _RunsRouteTicket _routeTicket() => (
    generation: _generation,
    chatId: widget.chatId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  bool _baseOwns(_RunsRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.chatId == widget.chatId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive != false &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  Future<void> _read() async {
    final ticket = _routeTicket();
    final serial = ++_readSerial;
    try {
      final runs = await ticket.tavern.readAgentRuns(ticket.chatId, limit: TavernRunsPage.limit);
      if (!_requestOwns(ticket, serial)) return;
      setState(() {
        _runs = runs;
        _loadError = null;
        _loading = false;
        _revision++;
      });
    } on Object catch (error) {
      if (!_requestOwns(ticket, serial)) return;
      setState(() {
        _runs = null;
        _loadError = error;
        _loading = false;
        _revision++;
      });
    }
  }

  bool _requestOwns(_RunsRouteTicket ticket, int serial) =>
      mounted && serial == _readSerial && _route?.isCurrent != false && _baseOwns(ticket);

  _RunsTicket _ticket({int? position, TavernAgentRun? run}) => (
    route: _routeTicket(),
    revision: _revision,
    runs: _runs,
    position: position,
    run: run,
    id: run?.id,
    nodeId: run?.nodeId,
  );

  bool _dataOwns(_RunsTicket ticket) {
    final runs = _runs;
    if (!identical(runs, ticket.runs)) return false;
    final position = ticket.position;
    if (position == null) return ticket.run == null;
    final run = ticket.run;
    return runs != null &&
        position >= 0 &&
        position < runs.length &&
        identical(runs[position], run) &&
        run != null &&
        run.id == ticket.id &&
        run.nodeId == ticket.nodeId &&
        run.chatId == ticket.route.chatId;
  }

  bool _rowOwns(_RunsTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent != false &&
      ticket.revision == _revision &&
      !_overlayOpen &&
      _dataOwns(ticket);

  bool _resultOwns(_RunsTicket ticket) => _baseOwns(ticket.route) && _dataOwns(ticket);

  static String _label(TavernRunFamily family, String kind, L10n l10n) => switch (family) {
    TavernRunFamily.user => l10n.tavernRunUser,
    TavernRunFamily.model => l10n.tavernRunModel,
    TavernRunFamily.rules => l10n.tavernRunRules,
    TavernRunFamily.stopped => l10n.tavernRunStopped,
    TavernRunFamily.director => l10n.tavernRunDirector,
    TavernRunFamily.directorFailed => l10n.tavernRunDirectorFailed,
    TavernRunFamily.event => l10n.tavernRunEvent,
    TavernRunFamily.story => l10n.tavernRunStory,
    TavernRunFamily.secret => l10n.tavernRunSecret,
    TavernRunFamily.other => kind,
  };

  static IconData _icon(TavernRunFamily family) => switch (family) {
    TavernRunFamily.user => AppIcons.edit,
    TavernRunFamily.model => AppIcons.model,
    TavernRunFamily.rules => AppIcons.workflow,
    TavernRunFamily.stopped => AppIcons.stopped,
    TavernRunFamily.director => AppIcons.askAi,
    TavernRunFamily.directorFailed => AppIcons.failed,
    TavernRunFamily.event => AppIcons.announcement,
    TavernRunFamily.story => AppIcons.article,
    TavernRunFamily.secret => AppIcons.lock,
    TavernRunFamily.other => AppIcons.history,
  };

  static String _line(TavernAgentRun run, L10n l10n) {
    final changes = tavernRunChanges(run);
    final issue = tavernRunIssue(run);
    return [
      if (changes.isNotEmpty)
        [...changes.take(3), if (changes.length > 3) l10n.tavernRunMore(changes.length - 3)].join('；')
      else
        ?issue,
      if (!tavernRunKept(run))
        changes.isNotEmpty && issue != null ? '${l10n.tavernRunNotKept}：$issue' : l10n.tavernRunNotKept,
      if (run.nodeId == null) l10n.tavernRunGone,
      shortTime(run.at),
    ].join(' · ');
  }

  Future<void> _open(_RunsTicket ticket) async {
    if (ticket.position == null || !_rowOwns(ticket)) return;
    final run = ticket.run!;
    final label = _label(tavernRunFamily(run.kind), run.kind, context.l10n);
    final whole = const JsonEncoder.withIndent('  ').convert({
      'kind': run.kind,
      'at': run.at.toIso8601String(),
      'nodeId': run.nodeId,
      'usage': ?run.usage,
      'result': run.result,
    });
    final overlay = ++_overlay;
    setState(() {
      _overlayOpen = true;
      _skipRouteRetire = false;
      _revision++;
    });
    Route<dynamic>? sheetRoute;
    try {
      await showAppSheet<void>(
        context,
        isScrollControlled: true,
        onRouteChanged: (route, _) {
          if (route != null) {
            sheetRoute = route;
            _overlayRoutes.add(route);
          }
          if (!mounted || overlay != _overlay) _closeOverlays();
        },
        builder: (sheet) => SafeArea(
          top: false,
          child: ConstrainedBox(
            constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(sheet).height * 0.75),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SheetTitleBar(label),
                Flexible(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 12, 0, SheetTitleBar.inset + 12, 16),
                    child: SelectableText(
                      whole,
                      key: const ValueKey('tavern-run-whole'),
                      style: Theme.of(sheet).textTheme.bodySmall?.copyWith(fontFamily: 'monospace', height: 1.5),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      );
    } finally {
      if (sheetRoute != null) _overlayRoutes.remove(sheetRoute!);
      // Returning from our own sheet still requires the same run snapshot.
      if (mounted && _overlayOpen && overlay == _overlay && _resultOwns(ticket)) {
        setState(() {
          _overlayOpen = false;
          if (!_routeCurrent && _route?.isCurrent == true) _skipRouteRetire = true;
          _revision++;
        });
      } else if (mounted && _overlayOpen && overlay == _overlay) {
        _retire();
      }
    }
  }

  void _refresh(_RunsTicket ticket) {
    if (_loading || _overlayOpen || ticket.revision != _revision || !_baseOwns(ticket.route)) return;
    setState(() {
      _revision++;
      unawaited(_read());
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
    final editable = _baseOwns(page.route) && _route?.isCurrent != false && !_overlayOpen;
    final runs = _runs ?? const <TavernAgentRun>[];
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    if (_loading) {
      groups.add(data.group('tavern-runs-state', '', [data.info('tavern-runs-loading', l10n.commonInProgress, '')]));
    } else if (_loadError case final error?) {
      groups.add(
        data.group('tavern-runs-state', '', [
          {
            ...data.info('tavern-runs-empty', l10n.tavernRunsEmpty, '$error'),
            'icon': AppIcons.history.codePoint,
            'detailColor': danger,
          },
          data.link('tavern-runs-retry', l10n.commonRetry, editable ? () => _refresh(page) : null),
        ]),
      );
    } else if (runs.isEmpty) {
      groups.add(
        data.group('tavern-runs-state', '', [
          {
            ...data.info('tavern-runs-empty', l10n.tavernRunsEmpty, l10n.tavernRunsEmptyMessage),
            'icon': AppIcons.history.codePoint,
          },
        ]),
      );
    } else {
      groups.add(
        data.group('tavern-runs-list', '', [
          for (final (index, run) in runs.indexed)
            () {
              final family = tavernRunFamily(run.kind);
              final ticket = _ticket(position: index, run: run);
              final isDanger = !tavernRunKept(run) || family == TavernRunFamily.directorFailed;
              return {
                ...data.link(
                  'tavern-run-$index',
                  _label(family, run.kind, l10n),
                  _rowOwns(ticket) ? () => unawaited(_open(ticket)) : null,
                  detail: _line(run, l10n),
                ),
                'icon': _icon(family).codePoint,
                if (isDanger) 'tint': danger,
              };
            }(),
        ], footer: l10n.tavernRunsNote),
      );
    }

    return NativeSettingsPage(
      title: l10n.tavernRuns,
      data: data,
      groups: groups,
      scope: (page, _runs, _loading, _loadError, _overlayOpen),
      onCancel: _cancel,
    );
  }
}
