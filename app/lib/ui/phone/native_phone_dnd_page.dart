import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_state.dart';
import '../common/app_dialog.dart';
import '../common/brief_notice.dart';
import '../common/risk_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'background_preview.dart';
import 'dnd_mode_page.dart';
import 'restricted_settings_guide.dart' show RomFamily;

/// Page generation, host and connection identity a callback was built for.
typedef _Ticket = ({int generation, HostRef host, Object? connection});

/// Root and Sui: under 更多连接方式, folded until asked for.
bool _rare(PhonePrivilegedMode mode) => mode == PhonePrivilegedMode.root || mode == PhonePrivilegedMode.sui;

/// The Shizuku app (or a binder it serves), not Sui speaking its interface.
bool _shizukuInstalled(ShizukuStatus s) => s.provider == 'shizuku' || (s.appInstalled ?? s.installed);

/// Android mirror of the Flutter 不打扰模式 page. Dart keeps `phoneProvider`,
/// every [PhoneController] call, the busy/error state, the root risk notice,
/// the ADB pairing/connection dialogs, the background preview dialog and every
/// stale-callback check; Kotlin only renders translated display fields under
/// stable `dnd-…` row ids (channel names, never package names or task ids).
///
/// As on the Flutter page, a channel row only unfolds its channel; only the
/// action inside picks, authorizes or connects it. Opening the page, a status
/// refresh or a fold never picks, authorizes, keeps or runs su.
///
/// The Flutter folds (更换连接方式, 更多连接方式, 更多设置 and the ADB help) are
/// fold rows whose open state lives here in [_unfolded].
class NativePhoneDndPage extends ConsumerStatefulWidget {
  const NativePhoneDndPage({super.key});

  @override
  ConsumerState<NativePhoneDndPage> createState() => _NativePhoneDndPageState();
}

class _NativePhoneDndPageState extends ConsumerState<NativePhoneDndPage> {
  /// The channel unfolded under its row: null until a row is tapped (till then
  /// the one in use unfolds while it isn't ready), off for none.
  PhonePrivilegedMode? _open;

  /// Fold ids currently unfolded; replaced, never mutated in place.
  Set<String> _unfolded = const {};
  bool _busy = false;

  /// A turn-off request in flight: not held back by [_busy], only by itself.
  bool _closing = false;
  bool _previewOpen = false;
  String? _error;
  int _generation = 0;
  late final AppLifecycleListener _lifecycle;

  PhoneController get _phone => ref.read(phoneProvider.notifier);
  bool get _ready => ref.read(phoneProvider).status.ready;

  @override
  void initState() {
    super.initState();
    // A host or connection change retires every captured row callback and
    // in-flight result, even when the page later returns to the same host.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    _lifecycle = AppLifecycleListener(onResume: () => unawaited(_phone.refreshStatus()));
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  /// The build watches both providers, so the next frame renders the new target.
  void _retire() {
    _generation++;
    _error = null;
  }

  bool _owns(_Ticket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection);

  void _toast(String text) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  /// One write at a time. A result that lands after a host or connection
  /// change only clears [_busy]: its error and notice belong to the old target.
  Future<bool> _run(_Ticket ticket, Future<PhoneResult> Function() action, {String? done}) async {
    if (!_ready || _busy || !_owns(ticket)) return false;
    setState(() {
      _busy = true;
      _error = null;
    });
    final result = await action();
    if (!mounted) return false;
    final owned = _owns(ticket);
    setState(() {
      _busy = false;
      if (owned) _error = result.ok ? null : (result.reason ?? context.l10n.phoneActionFailedLater);
    });
    if (!owned) return false;
    if (result.ok && done != null) showBriefNotice(context, done);
    return result.ok;
  }

  /// The explicit choice. Root still requires its risk notice and the manager prompt.
  Future<void> _use(_Ticket ticket, PhonePrivilegedMode mode) async {
    if (!_ready || _busy || !_owns(ticket)) return;
    if (mode == PhonePrivilegedMode.root && !await confirmRisk(context, RiskNotices.rootChannel)) return;
    if (!mounted || !_owns(ticket)) return;
    // Folded back once it works: the row says 使用中.
    if (await _run(ticket, () => _phone.setPrivilegedMode(mode), done: context.l10n.phoneDndEnabled) && mounted) {
      setState(() => _open = null);
    }
  }

  /// Not held back by a choice still pending: turning off is how a root
  /// prompt left unanswered is cancelled.
  Future<void> _close(_Ticket ticket) async {
    if (!_ready || _closing || !_owns(ticket)) return;
    final l10n = context.l10n;
    setState(() => _closing = true);
    final result = await _phone.setPrivilegedMode(PhonePrivilegedMode.off);
    if (!mounted) return;
    setState(() => _closing = false);
    if (!_owns(ticket)) return;
    if (result.ok) {
      showBriefNotice(context, l10n.phoneDndDisabled);
    } else {
      setState(() => _error = result.reason ?? l10n.phoneActionFailedLater);
    }
  }

  /// Shizuku's or Sui's own permission dialog.
  Future<void> _authorize(_Ticket ticket, PhonePrivilegedMode mode) async {
    if (!_ready || _busy || !_owns(ticket)) return;
    final l10n = context.l10n;
    setState(() {
      _busy = true;
      _error = null;
    });
    final ok = await _phone.requestPrivilegedPermission(mode);
    if (!mounted) return;
    setState(() => _busy = false);
    if (!_owns(ticket)) return;
    if (!ok) {
      setState(
        () => _error = mode == PhonePrivilegedMode.sui
            ? l10n.phoneDndSuiPermissionFailed
            : l10n.phoneDndShizukuPermissionFailed,
      );
    }
  }

  Future<void> _openShizukuSite() async {
    var ok = false;
    try {
      ok = await launchUrl(Uri.parse(shizukuDownloadUrl), mode: LaunchMode.externalApplication);
    } catch (_) {}
    if (!ok && mounted) {
      _toast(context.l10n.phoneDndBrowserFailed(shizukuDownloadUrl));
    }
  }

  Future<void> _manualPair(_Ticket ticket) async {
    if (!_ready || _busy || !_owns(ticket)) return;
    final l10n = context.l10n;
    final entered = await showDndPairDialog(context);
    if (entered == null || !mounted || !_owns(ticket)) return;
    await _run(ticket, () => _phone.adbPair(entered.$1, port: entered.$2), done: l10n.phoneDndPairedConnect);
  }

  Future<void> _manualConnect(_Ticket ticket) async {
    if (!_ready || _busy || !_owns(ticket)) return;
    final l10n = context.l10n;
    final port = await showDndConnectDialog(context);
    if (port == null || !mounted || !_owns(ticket)) return;
    await _run(ticket, () => _phone.adbConnect(port: port), done: l10n.phoneDndConnected);
  }

  bool _hasSlotMetadata(PhoneStatus status) =>
      status.background.parallelism != null ||
      status.task.backgroundSlot != null ||
      status.tasks.any((task) => task.backgroundSlot != null);

  Iterable<PhoneTaskStatus> _previewTasks(PhoneStatus status) {
    final modern = _hasSlotMetadata(status);
    return (modern ? status.tasks : [status.task]).where(
      (task) => task.active && task.id != null && task.id! > 0 && (!modern || task.backgroundSlot == true),
    );
  }

  Future<void> _showPreview(_Ticket ticket, int taskId) async {
    final status = ref.read(phoneProvider).status;
    if (_previewOpen ||
        !_owns(ticket) ||
        !status.ready ||
        !status.background.previewEnabled ||
        !_previewTasks(status).any((task) => task.id == taskId)) {
      return;
    }
    _previewOpen = true;
    try {
      await showAppDialog<void>(
        context: context,
        builder: (_) => Consumer(
          builder: (_, ref, _) => PhoneBackgroundPreviewDialog(
            channel: ref.read(phoneChannelProvider),
            taskId: taskId,
            enabled: ref.watch(phoneProvider.select((s) => s.status.ready)),
          ),
        ),
      );
    } finally {
      _previewOpen = false;
    }
  }

  /// Native's own fixed reason codes; anything else is plain waiting. The bool
  /// marks a failure (warning tone).
  (String?, bool) _keepStatus(L10n l10n, PhonePrivilegedKeepStatus keep) => switch (keep.phase) {
    PhoneKeepPhase.restoring => (l10n.phoneKeepRestoring, false),
    PhoneKeepPhase.waiting => (
      switch (keep.reasonCode) {
        'serviceUnavailable' || 'providerChanged' => l10n.phoneKeepWaitingService,
        'permissionRequired' => l10n.phoneKeepWaitingPermission,
        'networkUnavailable' => l10n.phoneKeepWaitingNetwork,
        'notPaired' => l10n.phoneKeepNotPaired,
        _ => l10n.phoneKeepWaiting,
      },
      false,
    ),
    PhoneKeepPhase.failed => (l10n.phoneKeepFailed, true),
    _ => (null, false),
  };

  /// A channel's state word: the accent for the one in use, green for one that
  /// would work now, quiet otherwise. Root not tried yet is 尚未检查, never a
  /// failure: su only runs once it is picked.
  (String, Color) _state(L10n l10n, PhonePrivilegedMode mode, PhoneBackgroundStatus bg) {
    final colors = DshColors.of(context);
    final accent = Theme.of(context).colorScheme.primary;
    final quiet = colors.textTertiary;
    final waiting = (l10n.phoneDndStateWaiting, accent);
    if (mode == bg.effectiveMode) {
      if (bg.effectiveReady) return (l10n.phoneDndStateInUse, accent);
      if (mode == PhonePrivilegedMode.root && bg.root.starting) return waiting;
      return (l10n.phoneDndStateNotReady, colors.warning);
    }
    final shared = bg.shizuku;
    return switch (mode) {
      PhonePrivilegedMode.off => (l10n.phoneDisabled, quiet),
      PhonePrivilegedMode.shizuku when shared.provider == 'sui' => (l10n.phoneDndStateViaSui, quiet),
      PhonePrivilegedMode.shizuku when !_shizukuInstalled(shared) => (l10n.phoneDndStateNotInstalled, quiet),
      PhonePrivilegedMode.sui when shared.provider != 'sui' => (l10n.phoneDndStateNotFound, quiet),
      PhonePrivilegedMode.shizuku ||
      PhonePrivilegedMode.sui when !shared.running => (l10n.phoneDndStateNotRunning, quiet),
      PhonePrivilegedMode.shizuku ||
      PhonePrivilegedMode.sui when !shared.granted => (l10n.phoneDndStateNeedsGrant, quiet),
      PhonePrivilegedMode.shizuku || PhonePrivilegedMode.sui => (l10n.phoneDndStateUsable, colors.success),
      PhonePrivilegedMode.root => switch (bg.root) {
        PhoneRootStatus(connected: true) => (l10n.phoneDndConnected, colors.success),
        PhoneRootStatus(starting: true) => waiting,
        PhoneRootStatus(checked: false) => (l10n.phonePrivilegedRootUnchecked, quiet),
        _ => (l10n.phoneDndStateDisconnected, quiet),
      },
      PhonePrivilegedMode.adb => switch (bg.adb) {
        AdbStatus(connected: true) => (l10n.phoneDndConnected, colors.success),
        AdbStatus(paired: true) => (l10n.phoneDndPaired, quiet),
        _ => (l10n.phoneDndStateNotPaired, quiet),
      },
    };
  }

  @override
  Widget build(BuildContext context) {
    ref.watch(phoneSettingsObservingProvider);
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final phone = ref.watch(phoneProvider);
    final status = phone.status;
    final policies = phone.policies;
    final bg = status.background;
    final ready = status.ready;
    final _Ticket ticket = (generation: _generation, host: host, connection: connection);
    final data = NativeSettingsData(l10n);
    final colors = DshColors.of(context);
    final accent = Theme.of(context).colorScheme.primary.toARGB32();
    final warning = colors.warning.toARGB32();

    // A row belongs to this build's page generation, target and phone
    // status/policies snapshot; older closures never reach a channel or dialog.
    bool current() =>
        _owns(ticket) &&
        identical(ref.read(phoneProvider).status, status) &&
        identical(ref.read(phoneProvider).policies, policies);

    VoidCallback? tap(bool enabled, void Function() action) => enabled
        ? () {
            if (current()) action();
          }
        : null;

    NativeRow line(String id, String text) => data.info(id, text, '');
    NativeRow note(String id, String text, {bool warn = true}) => {
      ...data.info(id, text, ''),
      'icon': (warn ? AppIcons.warning : AppIcons.info).codePoint,
      'tint': warn ? warning : accent,
    };
    NativeRow fold(String id, String title) {
      final open = _unfolded.contains(id);
      return {
        ...data.link(
          'dnd-fold-$id',
          title,
          tap(true, () => setState(() => _unfolded = open ? ({..._unfolded}..remove(id)) : {..._unfolded, id})),
        ),
        'icon': (open ? AppIcons.collapse : AppIcons.expand).codePoint,
      };
    }

    bool unfolded(String id) => _unfolded.contains(id);

    final using = bg.effectiveMode;
    final waiting = using == PhonePrivilegedMode.root && bg.root.starting;
    final open = _open ?? (bg.effectiveReady ? PhonePrivilegedMode.off : using);
    final hasSlotMetadata = _hasSlotMetadata(status);
    final previewTasks = _previewTasks(status).toList();

    /// 用 X 开启, or 改用 X while another channel is in use.
    NativeRow useButton(PhonePrivilegedMode mode) => {
      ...data.link(
        'dnd-${mode.name}-use',
        bg.effectiveMode == mode
            ? l10n.phoneGateRetest
            : bg.effectiveMode == PhonePrivilegedMode.off
            ? l10n.phoneDndEnableWith(mode.name)
            : l10n.phoneDndSwitchTo(mode.name),
        tap(ready && bg.androidOk && !_busy, () => unawaited(_use(ticket, mode))),
      ),
      'tint': accent,
    };

    NativeRow grantButton(PhonePrivilegedMode mode) => {
      ...data.link(
        'dnd-${mode.name}-grant',
        l10n.phoneDndGrantShizuku,
        tap(ready && !_busy, () => unawaited(_authorize(ticket, mode))),
      ),
      'tint': accent,
    };

    List<NativeRow> shizuku() {
      final s = bg.shizuku;
      // Sui answers the Shizuku interface first; two names can't switch binders.
      if (s.provider == 'sui') return [line('dnd-shizuku-next', l10n.phoneDndShizukuViaSui)];
      final sdk = status.device.sdkInt;
      return [
        if (!_shizukuInstalled(s)) ...[
          line('dnd-shizuku-next', l10n.phoneDndInstallShizuku),
          {
            ...data.link(
              'dnd-shizuku-site',
              l10n.phoneDndOpenShizukuSite,
              tap(true, () => unawaited(_openShizukuSite())),
            ),
            'icon': AppIcons.openExternal.codePoint,
          },
        ] else if (!s.running)
          line('dnd-shizuku-next', l10n.phoneDndStartShizuku)
        else if (!s.granted) ...[
          line('dnd-shizuku-next', l10n.phoneDndGrantShizukuHint),
          grantButton(PhonePrivilegedMode.shizuku),
        ] else ...[
          line('dnd-shizuku-next', l10n.phoneDndShizukuAllSet),
          if (!(bg.effectiveMode == PhonePrivilegedMode.shizuku && bg.effectiveReady))
            useButton(PhonePrivilegedMode.shizuku),
        ],
        if ((sdk ?? 0) >= 37) line('dnd-shizuku-fine', l10n.phoneDndShizukuCompatibility),
      ];
    }

    List<NativeRow> sui() {
      final s = bg.shizuku;
      if (s.provider != 'sui') return [line('dnd-sui-next', l10n.phoneDndSuiMissing)];
      return [
        if (!s.running)
          line('dnd-sui-next', l10n.phoneDndSuiStopped)
        else if (!s.granted) ...[
          line('dnd-sui-next', l10n.phonePrivilegedSuiDescription),
          grantButton(PhonePrivilegedMode.sui),
        ] else ...[
          line('dnd-sui-next', l10n.phoneDndSuiAllSet),
          if (!(bg.effectiveMode == PhonePrivilegedMode.sui && bg.effectiveReady)) useButton(PhonePrivilegedMode.sui),
        ],
      ];
    }

    List<NativeRow> root() {
      final r = bg.root;
      final inUse = bg.effectiveMode == PhonePrivilegedMode.root;
      // A lost connection says why above the picker; here it is only asked for again.
      final text = r.starting
          ? l10n.phoneDndRootWaiting
          : !inUse
          ? l10n.phonePrivilegedRootDescription
          : r.connected
          ? (bg.keep.enabled ? l10n.phoneDndRootConnectedKept : l10n.phoneDndRootConnected)
          : null;
      final button = !(r.starting || (inUse && r.connected && bg.effectiveReady));
      return [
        if (text != null) line('dnd-root-next', text),
        if (button)
          inUse
              ? {
                  ...data.link(
                    'dnd-root-use',
                    r.connected ? l10n.phoneGateRetest : l10n.phoneDndRootRetry,
                    tap(ready && bg.androidOk && !_busy, () => unawaited(_use(ticket, PhonePrivilegedMode.root))),
                  ),
                  'tint': accent,
                }
              : useButton(PhonePrivilegedMode.root),
      ];
    }

    List<NativeRow> adb() {
      final a = bg.adb;
      final usable = ready && bg.androidOk;
      final xiaomi = RomFamily.of(status.device.manufacturer) == RomFamily.xiaomi;
      NativeRow manualPair() => data.link(
        'dnd-adb-manual-pair',
        l10n.phoneDndManualEntry,
        tap(usable && !_busy, () => unawaited(_manualPair(ticket))),
      );
      if (!a.paired) {
        return [
          line('dnd-adb-next', l10n.phoneDndPairNext),
          data.link(
            'dnd-adb-start-pairing',
            l10n.phoneDndStartPairing,
            tap(
              usable && !_busy,
              () => unawaited(_run(ticket, _phone.adbStartPairing, done: l10n.phoneDndPairingNotificationSent)),
            ),
          ),
          fold('adb-pairing-help', l10n.phoneDndPairingHelp),
          if (unfolded('adb-pairing-help')) ...[
            for (final (i, step) in [
              l10n.phoneDndDeveloperOptionsStep,
              l10n.phoneDndWirelessDebuggingStep,
              l10n.phoneDndStartPairingStep,
              l10n.phoneDndGetPairingCodeStep,
              l10n.phoneDndEnterPairingCodeStep,
            ].indexed)
              line('dnd-adb-step-$i', '${i + 1}. $step'),
            line('dnd-adb-manual-hint', l10n.phoneDndManualEntryHint),
            manualPair(),
            if (xiaomi) line('dnd-adb-xiaomi', l10n.phoneDndXiaomiUsbHint),
          ],
        ];
      }
      if (!a.connected) {
        return [
          line('dnd-adb-next', l10n.phoneDndPairedConnect),
          data.link(
            'dnd-adb-connect',
            l10n.phoneDndConnect,
            tap(
              usable && !_busy,
              () => unawaited(_run(ticket, () => _phone.adbConnect(), done: l10n.phoneDndConnected)),
            ),
          ),
          fold('adb-connect-help', l10n.phoneDndConnectHelp),
          if (unfolded('adb-connect-help')) ...[
            data.link(
              'dnd-adb-manual-connect',
              l10n.phoneDndManualConnect,
              tap(usable && !_busy, () => unawaited(_manualConnect(ticket))),
            ),
            manualPair(),
            if (xiaomi) line('dnd-adb-xiaomi', l10n.phoneDndXiaomiUsbHint),
          ],
        ];
      }
      if (bg.effectiveMode != PhonePrivilegedMode.adb || !bg.effectiveReady) {
        return [useButton(PhonePrivilegedMode.adb)];
      }
      return const [];
    }

    List<NativeRow> panel(PhonePrivilegedMode mode) => switch (mode) {
      PhonePrivilegedMode.off => const [],
      PhonePrivilegedMode.shizuku => shizuku(),
      PhonePrivilegedMode.sui => sui(),
      PhonePrivilegedMode.root => root(),
      PhonePrivilegedMode.adb => adb(),
    };

    /// The channel row and, while unfolded, what it needs next.
    List<NativeRow> channel(PhonePrivilegedMode mode) {
      final isOpen = open == mode;
      final (state, color) = _state(l10n, mode, bg);
      final purpose = switch (mode) {
        PhonePrivilegedMode.off => null,
        PhonePrivilegedMode.shizuku => l10n.phoneDndShizukuFor,
        PhonePrivilegedMode.sui => l10n.phoneDndSuiFor,
        PhonePrivilegedMode.root => l10n.phoneDndRootFor,
        PhonePrivilegedMode.adb => l10n.phoneDndAdbFor,
      };
      return [
        {
          ...data.link(
            'dnd-channel-${mode.name}',
            mode.label(l10n),
            tap(true, () => setState(() => _open = isOpen ? PhonePrivilegedMode.off : mode)),
            detail: isOpen ? state : null,
          ),
          'icon': (isOpen ? AppIcons.collapse : AppIcons.expand).codePoint,
          if (isOpen) 'detailColor': color.toARGB32(),
        },
        if (isOpen) ...[if (purpose != null) line('dnd-${mode.name}-for', purpose), ...panel(mode)],
      ];
    }

    final others = [
      for (final mode in bg.supportedModes)
        if (mode != PhonePrivilegedMode.off && mode != using) mode,
    ];
    final common = others.where((mode) => !_rare(mode)).toList();
    final more = others.where(_rare).toList();
    // The channels not in use; Root and Sui fold in as its last rows.
    final choices = common.isEmpty && more.isEmpty
        ? null
        : data.group('dnd-choices', using == PhonePrivilegedMode.off ? l10n.phoneDndChannels : '', [
            for (final mode in common) ...channel(mode),
            if (more.isNotEmpty) ...[
              fold('more-channels', l10n.phoneDndMoreChannels),
              if (unfolded('more-channels'))
                for (final mode in more) ...channel(mode),
            ],
          ]);

    // What is in use and what is wrong: first, and never folded away.
    final keepStatus = _keepStatus(l10n, bg.keep);
    final notes = <NativeRow>[
      // The channel's own reason, whole: a failure never quietly becomes another channel.
      if (using != PhonePrivilegedMode.off && !bg.effectiveReady && !waiting)
        note('dnd-reason', (bg.effectiveReason?.isNotEmpty ?? false) ? bg.effectiveReason! : l10n.phoneNotReadyYet),
      if (_error case final error? when error != bg.effectiveReason && error.isNotEmpty) note('dnd-error', error),
      if (bg.keep.enabled && keepStatus.$1 != null) note('dnd-keep-status', keepStatus.$1!, warn: keepStatus.$2),
    ];

    final usingRows = <NativeRow>[
      {
        ...data.info(
          'dnd-using',
          l10n.phoneDndUsing(using.label(l10n)),
          bg.effectiveReady ? l10n.phoneReady : (waiting ? bg.effectiveReason ?? '' : ''),
        ),
        'icon': AppIcons.dndMode.codePoint,
        'tint': accent,
      },
      // Not gated by [_busy]: turning off cancels a root prompt still pending.
      {
        ...data.link('dnd-close', l10n.commonClose, tap(ready && !_closing, () => unawaited(_close(ticket)))),
        'icon': AppIcons.close.codePoint,
      },
      if (bg.previewVersion == 1) ...[
        {
          ...data.switchRow(
            'dnd-preview',
            l10n.phonePreviewTitle,
            l10n.phonePreviewDescription,
            bg.previewEnabled,
            !ready || _busy
                ? null
                : (enabled) async {
                    if (current()) {
                      unawaited(_run(ticket, () async => PhoneResult(await _phone.setBackgroundPreview(enabled))));
                    }
                  },
          ),
          // Only the next status turns the switch on or off.
          'awaitConfirmation': true,
        },
        if (bg.previewEnabled)
          for (final (index, candidate) in previewTasks.indexed)
            data.link(
              'dnd-preview-task-$index',
              !hasSlotMetadata ? l10n.phonePreviewOpen : l10n.phonePreviewTask(candidate.id!.toString()),
              tap(ready, () => unawaited(_showPreview(ticket, candidate.id!))),
              detail: candidate.app,
            ),
      ],
    ];

    /// 保持 for the channel in use, off until the person turns it on: this
    /// switch is the only thing that writes it.
    NativeRow keepRow(PhonePrivilegedMode mode, PhonePrivilegedKeepStatus keep) => {
      ...data.switchRow(
        'dnd-keep',
        l10n.phoneKeepTitle(mode.name),
        switch (mode) {
          PhonePrivilegedMode.root => l10n.phoneKeepRootDescription,
          PhonePrivilegedMode.adb => l10n.phoneKeepAdbDescription,
          _ => l10n.phoneKeepSharedDescription,
        },
        keep.enabled,
        !ready || _busy
            ? null
            : (on) async {
                if (current()) unawaited(_run(ticket, () => _phone.setBackgroundKeep(mode, on)));
              },
      ),
      'awaitConfirmation': true,
    };

    NativeRow radio(String id, String title, bool selected, void Function() pick) {
      final enabled = ready && !_busy;
      if (enabled && !selected) {
        data.actions[id] = (next) {
          if (next != true || !current()) return;
          Feel.tap();
          pick();
        };
      }
      return {'id': id, 'kind': 'radio', 'title': title, 'value': selected, 'enabled': enabled};
    }

    // 更多设置: each group of the Flutter fold, in its order.
    final options = <NativeRow>[
      if (using != PhonePrivilegedMode.off && bg.privileged != null)
        data.group('dnd-keep-group', '', [keepRow(using, bg.keep)]),
      if (bg.parallelism case final capacity? when ready)
        data.group('dnd-parallel', l10n.phoneBackgroundParallelTitle, [
          data.info(
            'dnd-parallel-status',
            l10n.phoneBackgroundParallelStatus(capacity.configuredLimit, capacity.effectiveLimit, capacity.heldSlots),
            switch (capacity.reason) {
              'off' => l10n.phoneBackgroundParallelOff,
              'unsupported' => l10n.phoneBackgroundParallelUnsupported,
              'connectionRequired' => l10n.phoneBackgroundParallelConnection,
              'busy' => l10n.phoneBackgroundParallelBusy,
              'transportSerial' => l10n.phoneBackgroundParallelSerial,
              _ => l10n.phoneBackgroundParallelDescription,
            },
          ),
          for (final limit in const [1, 2, 3])
            radio(
              'dnd-parallel-limit-$limit',
              l10n.phoneBackgroundParallelChoice(limit),
              capacity.configuredLimit == limit,
              () => unawaited(_run(ticket, () => _phone.setBackgroundParallelLimit(limit))),
            ),
        ]),
      if (bg.viewport case final viewport? when bg.androidOk)
        data.group('dnd-viewport', l10n.phoneViewportTitle, [
          line('dnd-viewport-description', l10n.phoneViewportDescription),
          for (final preset in PhoneBackgroundViewport.values)
            radio(
              'dnd-viewport-${preset.name}',
              preset == PhoneBackgroundViewport.portrait ? l10n.phoneViewportPortrait : l10n.phoneViewportLandscape,
              viewport == preset,
              () => unawaited(_run(ticket, () => _phone.setBackgroundViewport(preset))),
            ),
        ]),
      data.group('dnd-requirements', l10n.phoneDndRequirements, [
        line('dnd-requirement-unlocked', l10n.phoneDndKeepUnlocked),
        if (!bg.keep.enabled) line('dnd-requirement-reactivate', l10n.phoneDndReactivate),
        if (using == PhonePrivilegedMode.off ||
            using == PhonePrivilegedMode.shizuku ||
            using == PhonePrivilegedMode.adb)
          line('dnd-requirement-debugging', l10n.phoneDndKeepDebugging),
      ]),
    ];

    final groups = <NativeRow>[
      if (!bg.androidOk) data.group('dnd-unsupported-group', '', [note('dnd-unsupported', l10n.phoneDndUnsupported)]),
      if (using != PhonePrivilegedMode.off) data.group('dnd-using-group', '', usingRows),
      if (notes.isNotEmpty) data.group('dnd-notes', '', notes),
      // 连接方式: the channel in use with the others folded under 更换连接方式, or the choices themselves.
      if (using != PhonePrivilegedMode.off) ...[
        data.group('dnd-current', l10n.phoneDndChannels, channel(using)),
        data.group('dnd-change', '', [fold('channels', l10n.phoneDndChangeChannel)]),
        if (unfolded('channels') && choices != null) choices,
      ] else if (choices != null)
        choices,
      data.group('dnd-options', '', [fold('options', l10n.phoneControlAdvanced)]),
      if (unfolded('options')) ...options,
    ];

    return NativeSettingsPage(
      title: l10n.phoneDndTitle,
      subtitle: l10n.phoneDndSubtitle,
      data: data,
      scope: (host, connection, status, policies, _busy, _closing, _generation),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
