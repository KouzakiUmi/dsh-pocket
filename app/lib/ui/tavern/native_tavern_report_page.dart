// Android mirror of the import report. Dart keeps the report snapshot, checks,
// invalidation and every stale-callback fence. Kotlin only renders stable
// settings rows; a native failure never falls back to the old Flutter page.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_provider.dart';
import '../bots/bot_format.dart' show shortTime;
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_report_page.dart';

typedef _ReportRouteTicket = ({
  int generation,
  TavernImportKind kind,
  String assetId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _ReportTicket = ({
  _ReportRouteTicket route,
  int revision,
  AsyncValue<TavernImportReport?> async,
  TavernImportReport? report,
});

typedef _ReportRequest = ({int serial, _ReportTicket ticket});

/// The native Android import report. The public [TavernImportReportPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernReportPage extends ConsumerStatefulWidget {
  const NativeTavernReportPage({super.key, required this.kind, required this.assetId, required this.name});

  final TavernImportKind kind;
  final String assetId;
  final String name;

  @override
  ConsumerState<NativeTavernReportPage> createState() => _NativeTavernReportPageState();
}

class _NativeTavernReportPageState extends ConsumerState<NativeTavernReportPage> {
  ProviderSubscription<AsyncValue<TavernImportReport?>>? _reportSubscription;
  Route<dynamic>? _route;
  _ReportRequest? _request;
  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _routeCurrent = true;
  var _checking = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _watchReport();
  }

  void _watchReport() {
    _reportSubscription?.close();
    _reportSubscription = ref.listenManual(tavernImportReportProvider((widget.kind, widget.assetId)), (previous, next) {
      if (previous == null || identical(previous, next)) return;
      final before = previous.value;
      final after = next.value;
      // The first data is the initial snapshot, not a replacement of a live row.
      if (before == null && after != null) return;
      _retire();
    });
  }

  @override
  void didUpdateWidget(NativeTavernReportPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.kind != widget.kind || oldWidget.assetId != widget.assetId) {
      _resetOwnership();
      _watchReport();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    if (!identical(_route, route)) _resetOwnership();
    _route = route;
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current) _resetOwnership();
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _reportSubscription?.close();
    _resetOwnership();
    super.dispose();
  }

  void _resetOwnership() {
    _generation++;
    _revision++;
    _serial++;
    _request = null;
    _checking = false;
    _error = null;
  }

  void _retire() {
    if (!mounted) return;
    setState(_resetOwnership);
  }

  _ReportRouteTicket _routeTicket() => (
    generation: _generation,
    kind: widget.kind,
    assetId: widget.assetId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _ReportTicket _ticket([AsyncValue<TavernImportReport?>? async]) {
    // Explicit type: `??` otherwise infers a nullable AsyncValue from the left.
    final AsyncValue<TavernImportReport?> report =
        async ?? ref.read(tavernImportReportProvider((widget.kind, widget.assetId)));
    return (route: _routeTicket(), revision: _revision, async: report, report: report.value);
  }

  bool _baseOwns(_ReportRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.kind == widget.kind &&
        ticket.assetId == widget.assetId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_ReportTicket ticket) {
    if (!_baseOwns(ticket.route)) return false;
    final async = ref.read(tavernImportReportProvider((widget.kind, widget.assetId)));
    return _route?.isCurrent == true &&
        ticket.revision == _revision &&
        !_checking &&
        identical(ticket.async, async) &&
        identical(ticket.report, async.value);
  }

  bool _requestOwns(_ReportRequest request) {
    if (!mounted ||
        !_checking ||
        request.serial != _serial ||
        !identical(_request, request) ||
        _route?.isCurrent != true ||
        !_baseOwns(request.ticket.route)) {
      return false;
    }
    final async = ref.read(tavernImportReportProvider((request.ticket.route.kind, request.ticket.route.assetId)));
    return identical(request.ticket.async, async) && identical(request.ticket.report, async.value);
  }

  _ReportRequest? _begin(_ReportTicket ticket) {
    if (_checking || !_rowOwns(ticket)) return null;
    final request = (serial: ++_serial, ticket: ticket);
    setState(() {
      _request = request;
      _checking = true;
      _error = null;
      _revision++;
    });
    return request;
  }

  void _finish(_ReportRequest request) {
    if (!mounted || !identical(_request, request)) return;
    setState(() {
      _request = null;
      _checking = false;
      _revision++;
    });
  }

  Future<void> _check(_ReportTicket ticket) async {
    final request = _begin(ticket);
    if (request == null) return;
    final kind = request.ticket.route.kind;
    final assetId = request.ticket.route.assetId;
    try {
      await request.ticket.route.tavern.recheckImport(kind, assetId);
      if (!_requestOwns(request)) return;
      _finish(request);
      ref.invalidate(tavernImportReportProvider((kind, assetId)));
    } on Object catch (error) {
      if (!_requestOwns(request)) return;
      setState(() {
        _request = null;
        _checking = false;
        _error = '$error'.split('\n').first;
        _revision++;
      });
    } finally {
      _finish(request);
    }
  }

  void _refresh(_ReportTicket ticket) {
    if (_rowOwns(ticket)) {
      ref.invalidate(tavernImportReportProvider((ticket.route.kind, ticket.route.assetId)));
    }
  }

  void _cancel() {
    if (!mounted) return;
    final route = ModalRoute.of(context);
    if (route != null && !route.isCurrent) return;
    Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final async = ref.watch(tavernImportReportProvider((widget.kind, widget.assetId)));
    final ticket = _ticket(async);
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = colors.danger.toARGB32();
    final report = async.value;

    if (_error case final error?) {
      groups.add(
        data.group('tavern-report-check-error-group', '', [
          {
            ...data.info('tavern-report-check-error', l10n.commonFailedTryAgain, error),
            'icon': AppIcons.error.codePoint,
            'tint': danger,
            'detailColor': danger,
          },
        ]),
      );
    }

    if (async.isLoading) {
      groups.add(
        data.group('tavern-report-state', '', [
          data.info('tavern-report-loading', l10n.tavernReport, l10n.commonInProgress),
        ]),
      );
    } else if (async.hasError) {
      final error = '${async.error}'.split('\n').first;
      groups.add(
        data.group('tavern-report-state', '', [
          {
            ...data.info('tavern-report-error', l10n.commonFailedTryAgain, error),
            'icon': AppIcons.error.codePoint,
            'tint': danger,
            'detailColor': danger,
          },
          data.link('tavern-report-retry', l10n.commonRetry, editable ? () => _refresh(ticket) : null),
        ]),
      );
    } else if (report == null) {
      groups.add(
        data.group('tavern-report-state', '', [
          {
            ...data.info('tavern-report-none', l10n.tavernReportNone, l10n.tavernReportNoneMessage),
            'icon': AppIcons.article.codePoint,
          },
          data.link(
            'tavern-report-check',
            l10n.tavernReportCheckNow,
            editable ? () => unawaited(_check(ticket)) : null,
          ),
        ]),
      );
    } else {
      final (verdict, verdictColor, verdictIcon) = switch (report.verdict) {
        TavernImportVerdict.usable => (tavernVerdictText(l10n, report.verdict), colors.success, AppIcons.success),
        TavernImportVerdict.partial => (tavernVerdictText(l10n, report.verdict), colors.warning, AppIcons.warning),
        TavernImportVerdict.preserveOnly => (
          tavernVerdictText(l10n, report.verdict),
          colors.textTertiary,
          AppIcons.info,
        ),
      };
      final checked = [
        l10n.tavernReportChecked(shortTime(report.checkedAt)),
        if (report.renderLevel case final level?)
          [l10n.tavernReportRender0, l10n.tavernReportRender1, l10n.tavernReportRender2][level],
      ].join(' · ');
      groups.add(
        data.group('tavern-report-verdict-group', '', [
          {
            ...data.info('tavern-report-verdict', verdict, checked),
            'icon': verdictIcon.codePoint,
            'tint': verdictColor.toARGB32(),
            'detailColor': colors.textTertiary.toARGB32(),
          },
        ]),
      );

      if (report.stale)
        groups.add(
          data.group('tavern-report-stale-group', '', [
            data.link(
              'tavern-report-stale',
              l10n.tavernReportStale,
              editable ? () => unawaited(_check(ticket)) : null,
              detail: l10n.tavernReportRecheck,
            ),
          ]),
        );

      final counts = report.counts.entries.where((entry) => entry.value > 0).toList();
      if (counts.isNotEmpty)
        groups.add(
          data.group('tavern-report-counts', l10n.tavernReportCounts, [
            for (final (index, count) in counts.indexed)
              data.info('tavern-report-count-$index', tavernReportCountName(context, count.key), '${count.value}'),
          ]),
        );

      groups.add(
        data.group('tavern-report-findings', l10n.tavernReportFindings, [
          if (report.findings.isEmpty)
            data.info('tavern-report-clean', l10n.tavernReportNoFindings, '')
          else
            for (final (index, finding) in report.findings.indexed)
              {
                ...data.info('tavern-report-finding-$index', finding.message, finding.path, mono: true),
                'icon': switch (finding.kind) {
                  TavernImportFindingKind.invalid => AppIcons.error.codePoint,
                  TavernImportFindingKind.unsupported => AppIcons.remove.codePoint,
                  _ => AppIcons.info.codePoint,
                },
              },
        ]),
      );
    }

    if (_checking)
      groups.add(
        data.group('tavern-report-busy-group', '', [data.info('tavern-report-busy', l10n.commonInProgress, '')]),
      );

    return NativeSettingsPage(
      title: '${l10n.tavernReport} · ${widget.name}',
      data: data,
      groups: groups,
      scope: (ticket, async, _error, _checking),
      targetRow: _error != null
          ? 'tavern-report-check-error'
          : async.hasError
          ? 'tavern-report-error'
          : null,
      onCancel: _cancel,
    );
  }
}
