import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../phone/android_shell_channel.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_state.dart';
import '../common/risk_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'android_shell_page.dart';

/// Page generation, host and connection identity a callback was built for.
typedef _Ticket = ({int generation, HostRef host, Object? connection});

/// Android mirror of the Flutter Android Shell page. Dart keeps the
/// [AndroidShellChannel] calls, the status/busy/stopping state machine, the
/// risk notice, the pairing/connection dialog and every stale-result check;
/// Kotlin only renders translated display fields under the original row ids.
class NativeAndroidShellPage extends ConsumerStatefulWidget {
  const NativeAndroidShellPage({super.key});

  @override
  ConsumerState<NativeAndroidShellPage> createState() => _NativeAndroidShellPageState();
}

class _NativeAndroidShellPageState extends ConsumerState<NativeAndroidShellPage> {
  static const _channel = AndroidShellChannel();

  late final AppLifecycleListener _lifecycle;
  AndroidShellStatus _status = const AndroidShellStatus();
  bool _loading = true;
  bool _busy = false;
  bool _stopping = false;
  String? _errorCode;
  int _read = 0;
  int _operation = 0;
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    // A host or connection change retires every captured row callback and
    // in-flight result, even when the page later returns to the same host.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    _lifecycle = AppLifecycleListener(
      onResume: () {
        unawaited(ref.read(phoneProvider.notifier).refreshStatus());
        unawaited(_refresh());
      },
    );
    unawaited(_refresh());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  /// Late replies of the old generation are dropped; read the status again
  /// after the frame (the listener may fire while providers rebuild).
  void _retire() {
    _generation++;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) unawaited(_refresh());
    });
  }

  bool _owns(_Ticket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection);

  Future<void> _refresh() async {
    final read = ++_read;
    final generation = _generation;
    final status = await _channel.status();
    if (!mounted || read != _read || generation != _generation) return;
    setState(() {
      _status = status;
      _loading = false;
    });
  }

  Future<void> _run(_Ticket ticket, Future<AndroidShellResult> Function() action) async {
    if (_busy || _stopping || !_status.supported || !_owns(ticket)) return;
    final operation = ++_operation;
    setState(() {
      _busy = true;
      _errorCode = null;
    });
    try {
      final result = await action();
      if (!mounted || operation != _operation || !_owns(ticket)) return;
      setState(() => _errorCode = result.ok ? null : result.errorCode ?? 'invalidResponse');
      await _refresh();
    } finally {
      if (mounted && operation == _operation) setState(() => _busy = false);
    }
  }

  Future<void> _toggle(_Ticket ticket, bool enabled) => _run(ticket, () async {
    if (enabled) {
      final l10n = context.l10n;
      final accepted = await confirmRisk(
        context,
        RiskNotice(
          id: 'phone.android-shell.enable',
          level: RiskLevel.high,
          title: l10n.androidShellRiskTitle,
          body: l10n.androidShellRiskBody,
          action: l10n.androidShellRiskAction,
        ),
      );
      // Not owned: [_run] drops this placeholder without touching the state.
      if (!accepted || !_owns(ticket)) return const AndroidShellResult(true);
      final phone = ref.read(phoneProvider);
      if (!phone.loaded || !phone.status.ready || !phone.status.enabled) {
        return const AndroidShellResult(false, errorCode: 'disabled');
      }
    }
    return _channel.configure(enabled: enabled, backend: _status.backend);
  });

  Future<void> _authorize(_Ticket ticket) =>
      _run(ticket, () async => AndroidShellResult(await _channel.requestPermission(), errorCode: 'permissionRequired'));

  Future<void> _adbInput(_Ticket ticket, {required bool pairing}) async {
    if (_busy || _stopping || !_owns(ticket)) return;
    final input = await showAndroidShellAdbInput(context, pairing: pairing);
    if (input == null || !_owns(ticket)) return;
    await _run(
      ticket,
      () => pairing ? _channel.pair(input.code!, port: input.port) : _channel.connect(port: input.port),
    );
  }

  /// Stop remains available while a pairing/connection request is pending.
  Future<void> _stop(_Ticket ticket) async {
    if (_stopping || !_owns(ticket)) return;
    final operation = ++_operation;
    setState(() {
      _stopping = true;
      _errorCode = null;
    });
    try {
      final stopped = await _channel.stop();
      if (!mounted || operation != _operation || !_owns(ticket)) return;
      setState(() => _errorCode = stopped ? null : 'stopFailed');
      await _refresh();
    } finally {
      if (mounted && operation == _operation) {
        setState(() {
          _stopping = false;
          _busy = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.watch(phoneSettingsObservingProvider);
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final phone = ref.watch(phoneProvider);
    final status = _status;
    final _Ticket ticket = (generation: _generation, host: host, connection: connection);
    final colors = DshColors.of(context);
    final danger = colors.danger.toARGB32();
    final data = NativeSettingsData(l10n);

    // A row belongs to this build's page generation, target, phone snapshot
    // and channel status; older closures never reach the channel or a dialog.
    bool current() => _owns(ticket) && identical(ref.read(phoneProvider), phone) && identical(_status, status);

    VoidCallback? tap(bool enabled, void Function() action) => enabled
        ? () {
            if (current()) action();
          }
        : null;

    final canSetup = !_loading && status.supported && !_busy && !_stopping;
    final canEnable = canSetup && phone.loaded && phone.status.ready && phone.status.enabled;
    final reasonCode = status.reasonCode;
    final timeout = status.limits['maxTimeoutMs'];
    final output = status.limits['maxOutputBytes'];
    final shizuku = status.backend == AndroidShellBackend.shizuku;

    NativeRow authorize() => data.link(
      'android-shell-authorize',
      l10n.androidShellAuthorize,
      tap(canSetup, () => unawaited(_authorize(ticket))),
      detail: !status.shizuku.installed
          ? l10n.androidShellErrorShizukuMissing
          : !status.shizuku.running
          ? l10n.androidShellErrorShizukuStopped
          : null,
    );
    List<NativeRow> pairing() => [
      data.link(
        'android-shell-start-pairing',
        l10n.androidShellStartPairing,
        tap(canSetup, () => unawaited(_run(ticket, _channel.startPairing))),
      ),
      data.link(
        'android-shell-pair',
        l10n.androidShellPair,
        tap(canSetup, () => unawaited(_adbInput(ticket, pairing: true))),
      ),
    ];
    NativeRow fact(String id, String title, bool ready) =>
        data.info(id, title, ready ? l10n.phoneReady : l10n.phoneNotReadyYet);
    NativeRow note(String id, String text) => data.info(id, text, '');

    final toggle = data.switchRow(
      'android-shell-enable',
      l10n.androidShellEnable,
      '',
      status.enabled,
      canEnable || (canSetup && status.enabled)
          ? (value) async {
              if (current()) unawaited(_toggle(ticket, value));
            }
          : null,
    );
    toggle['icon'] = AppIcons.terminal.codePoint;
    // Only the next channel status turns the switch on or off.
    toggle['awaitConfirmation'] = true;

    final backends = <NativeRow>[];
    for (final backend in AndroidShellBackend.values) {
      final id = 'android-shell-backend-${backend.name}';
      final selected = status.backend == backend;
      backends.add({
        'id': id,
        'kind': 'radio',
        'title': backend == AndroidShellBackend.shizuku ? 'Shizuku' : l10n.androidShellAdb,
        'value': selected,
        'enabled': canSetup,
      });
      if (canSetup && !selected) {
        data.actions[id] = (next) {
          if (next != true || !current()) return;
          Feel.tap();
          unawaited(_run(ticket, () => _channel.configure(enabled: _status.enabled, backend: backend)));
        };
      }
    }

    final groups = <NativeRow>[
      data.group('android-shell-notes', '', [
        {
          ...note('android-shell-confirmation-note', l10n.androidShellConfirmationNote),
          'icon': AppIcons.warning.codePoint,
          'tint': colors.warning.toARGB32(),
        },
        if (!phone.status.enabled)
          {...note('android-shell-master-off', l10n.androidShellMasterOff), 'icon': AppIcons.info.codePoint},
      ]),
      data.group('android-shell-main', '', [
        toggle,
        data.info(
          'android-shell-status',
          l10n.androidShellStatus,
          _loading
              ? l10n.phoneNotReadyYet
              : !status.supported
              ? androidShellErrorText(l10n, reasonCode ?? 'invalidResponse')
              : reasonCode != null
              ? androidShellErrorText(l10n, reasonCode)
              : !status.enabled
              ? l10n.androidShellErrorDisabled
              : status.ready
              ? l10n.androidShellReady
              : l10n.androidShellErrorNotConnected,
        ),
        data.link('android-shell-refresh', l10n.androidShellRefresh, tap(!_loading, () => unawaited(_refresh()))),
      ]),
      if (_errorCode case final code?)
        data.group('android-shell-operation-error-group', '', [
          {
            ...note('android-shell-operation-error', androidShellErrorText(l10n, code)),
            'icon': AppIcons.warning.codePoint,
            'tint': danger,
          },
        ]),
      data.group('android-shell-backend', l10n.androidShellBackend, backends),
      if (shizuku && !status.shizuku.granted)
        data.group('android-shell-setup', '', [authorize()])
      else if (!shizuku && !status.adb.paired)
        data.group('android-shell-setup', '', pairing()),
      if (!status.ready && (shizuku ? status.shizuku.granted : status.adb.paired))
        data.group('android-shell-connect-group', '', [
          data.link(
            shizuku ? 'android-shell-connect-shizuku' : 'android-shell-connect',
            shizuku ? l10n.androidShellConnectChannel : l10n.androidShellConnect,
            tap(
              canSetup && status.enabled,
              () => unawaited(shizuku ? _run(ticket, _channel.connect) : _adbInput(ticket, pairing: false)),
            ),
            detail: !status.enabled ? l10n.androidShellErrorDisabled : null,
          ),
        ]),
      data.group('android-shell-stop-group', '', [
        {
          // Not gated by [_busy]: stopping cancels a pending pair or connect.
          ...data.link(
            'android-shell-stop',
            l10n.androidShellStop,
            tap(!_loading && !_stopping, () => unawaited(_stop(ticket))),
          ),
          'icon': AppIcons.stop.codePoint,
          'tint': danger,
        },
      ]),
      data.group('android-shell-details', l10n.androidShellDetails, [
        note('android-shell-note-subtitle', l10n.androidShellSubtitle),
        note('android-shell-note-enable', l10n.androidShellEnableHint),
        note('android-shell-note-backend', shizuku ? l10n.androidShellShizukuHint : l10n.androidShellAdbHint),
        data.info('android-shell-uid', l10n.androidShellUid, status.uid?.toString() ?? l10n.androidShellUidUnknown),
        if (timeout != null && output != null)
          note('android-shell-limits', l10n.androidShellLimits(timeout ~/ 1000, output)),
        if (reasonCode != null) note('android-shell-reason', l10n.androidShellErrorCode(reasonCode)),
        if (_errorCode case final code?) note('android-shell-error-code', l10n.androidShellErrorCode(code)),
        if (shizuku) ...[
          fact('android-shell-installed', l10n.androidShellInstalled, status.shizuku.installed),
          fact('android-shell-running', l10n.androidShellRunning, status.shizuku.running),
          fact('android-shell-granted', l10n.androidShellGranted, status.shizuku.granted),
          if (status.shizuku.granted) authorize(),
        ] else ...[
          fact('android-shell-paired', l10n.androidShellPaired, status.adb.paired),
          fact('android-shell-connected', l10n.androidShellConnected, status.adb.connected),
          if (status.adb.paired) ...pairing(),
        ],
        note('android-shell-note-guide', shizuku ? l10n.androidShellAuthorizeHint : l10n.androidShellPairingGuide),
        note('android-shell-note-stop', l10n.androidShellStopHint),
      ]),
    ];

    return NativeSettingsPage(
      title: l10n.androidShellTitle,
      data: data,
      scope: (host, connection, status, _loading, _busy, _stopping, _errorCode, phone, _generation),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
