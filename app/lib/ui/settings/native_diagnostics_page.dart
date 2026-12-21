part of 'diagnostics_page.dart';

/// One Android scroll view. Only display values go over the channel. Consent,
/// evidence, reports and engine operations stay with their existing owners.
class _NativeDiagnosticsPage extends ConsumerStatefulWidget {
  const _NativeDiagnosticsPage({
    required this.runtime,
    required this.settings,
    required this.connection,
    required this.copyReport,
    required this.publishForAi,
  });

  final LocalRuntimeState runtime;
  final AppSettings settings;
  final String connection;
  final Future<void> Function() copyReport;
  final Future<void> Function() publishForAi;

  @override
  ConsumerState<_NativeDiagnosticsPage> createState() => _NativeDiagnosticsState();
}

class _NativeDiagnosticsState extends ConsumerState<_NativeDiagnosticsPage>
    with
        WidgetsBindingObserver,
        _DiagnosticsLifecycle,
        _AutomaticControls,
        _ImeControls,
        DiagnosticsExportControls,
        SessionDiagnosticControls,
        EngineDiagnosticControls {
  bool _publishing = false;

  Future<void> _publish() async {
    if (_publishing) return;
    setState(() => _publishing = true);
    try {
      await widget.publishForAi();
    } finally {
      if (mounted) setState(() => _publishing = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final data = NativeSettingsData(l);
    final host = ref.watch(activeHostProvider);
    final automatic = ref.watch(automaticDiagnosticsProvider);
    final evidence = _diagnostics.evidence;
    final settings = widget.settings;
    final status = widget.runtime.status;
    _watchRecoveryScope();

    NativeRow fact(String id, String label, String? text) =>
        data.info(id, label, redactDiagnostics(text ?? '—'), mono: true);

    return NativeSettingsPage(
      title: l.pluginsDiagnostics,
      subtitle: l.pluginsDiagnosticsDescription,
      data: data,
      scope: (host, automatic.reportSessionId, evidence?.capturedAt),
      groups: [
        data.group('runtime', l.pluginsRuntime, [
          data.info('runtime-status', l.commonStatus, EngineStatusView.of(widget.runtime).label),
          fact('abi', l.pluginsArchitecture, status.abi),
          fact('bundled', l.pluginsBundledVersion, shortRuntimeVersion(status.bundledVersion)),
          fact('installed', l.pluginsInstalledVersion, shortRuntimeVersion(status.installedVersion)),
          for (final (index, entry) in RuntimeLaunchFacts.entries(l, status).indexed)
            data.info('launch-$index', entry.title, redactDiagnostics(entry.detail)),
          fact('dsh', 'DSH', status.dshVersion),
          fact('node', 'Node.js', status.nodeVersion),
          if (status.error case final error?) fact('runtime-error', l.pluginsErrorLabel, error),
        ]),
        data.group('connection', l.pluginsConnection, [
          fact('address', l.pluginsAddress, status.baseUrl),
          data.info('client', l.pluginsClient, redactDiagnostics(widget.connection)),
          data.info('api-key', 'API Key', settings.hasApiKey ? l.pluginsConfigured : l.commonNotSet),
        ]),
        data.group('automatic', l.automaticDiagnosticsTitle, [
          data.switchRow(
            'automatic-enabled',
            l.automaticDiagnosticsTitle,
            l.automaticDiagnosticsHint,
            settings.automaticDiagnostics,
            _changing || !settings.loaded || (!host.isLocal && !settings.automaticDiagnostics) ? null : _change,
          ),
          data.info('automatic-status', l.commonStatus, _automaticStatus(l, automatic, settings)),
          if (automatic.failureCode == 'store_failed')
            data.link(
              'automatic-recover',
              l.automaticDiagnosticsRecover,
              host.isLocal && !_changing && !automatic.busy ? _recover : null,
              detail: l.automaticDiagnosticsRecoverHint,
            ),
          if (automatic.reportSessionId case final id?)
            data.link(
              'automatic-report',
              l.automaticDiagnosticsViewReport,
              host.isLocal ? () => _openReport(id) : null,
              detail: l.automaticDiagnosticsReportHint,
            ),
        ]),
        data.group('ime', l.systemImeTitle, [
          data.link(
            'ime-collect',
            l.systemImeCollect,
            _diagnostics.collecting ? null : _collectIme,
            detail: l.systemImePrivacy,
          ),
          data.info('ime-status', _imeStatus(l, ohos: false), l.systemImeEvidenceLimits),
          data.info('ime-count', l.systemImeEventCount, '${evidence?.events.length ?? 0} / 64'),
          if (evidence != null)
            data.info(
              'ime-time',
              l.systemImeCapturedAt,
              DateTime.fromMillisecondsSinceEpoch(evidence.capturedAt).toString().split('.').first,
            ),
          if (evidence?.code == 'unavailable')
            data.link(
              'ime-permissions',
              l.systemImePermissions,
              _openImePermissions,
              detail: l.systemImePermissionsHint,
            ),
          data.link(
            'ime-clear',
            l.systemImeClear,
            evidence != null || _diagnostics.collecting ? _diagnostics.clear : null,
            detail: l.systemImeMemory,
          ),
        ]),
        data.group('export', l.pluginsExport, [
          data.link('bundle-share', l.phoneDiagnosticsShare, exportingBundle ? null : shareBundle, detail: shareStatus),
          data.link('bundle-save', l.phoneDiagnosticsSave, exportingBundle ? null : saveBundle, detail: saveStatus),
          data.link('copy-report', l.pluginsCopyDiagnostics, widget.copyReport, detail: l.pluginsDiagnosticsContents),
          data.link(
            'publish-report',
            l.diagnosticsForAi,
            _publishing ? null : _publish,
            detail: _publishing ? l.commonInProgress : l.diagnosticsForAiHint,
          ),
        ], footer: diagnosticsBundleNote),
        sessionSettingsGroup(data),
        if (ref.watch(androidSystemFeaturesProvider)) developerSettingsGroup(data),
      ],
    );
  }
}
