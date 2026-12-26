// Android mirror of DevicesPage. Dart keeps deviceHubProvider, its poll, the
// sign-out dialog, the logout RPC and every message; Kotlin only renders
// translated rows with positional ids (never a device id).
import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show DeviceHubApi, DeviceHubList, DeviceInfo, DeviceLogoutCompleted;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart' show HostConnection, activeConnectionProvider, hostNameProvider;
import '../../state/device_hub_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../common/app_dialog.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/semantic_colors.dart';
import 'devices_page.dart';

/// What a row or dialog saw when it was offered: the route generation, the
/// host, both connection identities and the device list snapshot.
typedef _DevicesTicket = ({
  int generation,
  HostRef host,
  Object? connection,
  HostConnection? live,
  DeviceHubList? list,
});

class NativeDevicesPage extends ConsumerStatefulWidget {
  const NativeDevicesPage({super.key});

  @override
  ConsumerState<NativeDevicesPage> createState() => _NativeDevicesPageState();
}

class _NativeDevicesPageState extends ConsumerState<NativeDevicesPage> with WidgetsBindingObserver {
  Timer? _poll;

  /// The poll came due while the page was covered or the app was paused.
  bool _pollDue = false;
  bool _resumed = true;
  bool _routeCurrent = true;
  int _generation = 1;

  /// Bumped whenever [_signingOut] or [_gone] change: the sets are mutable,
  /// so the page scope needs a value that does.
  int _revision = 0;
  final _signingOut = <String>{};

  /// Signed out here: the row folds away before the next read drops it.
  final _gone = <String>{};

  bool get _active => mounted && _resumed && _routeCurrent;

  @override
  void initState() {
    super.initState();
    final phase = WidgetsBinding.instance.lifecycleState;
    _resumed = phase == null || phase == AppLifecycleState.resumed;
    WidgetsBinding.instance.addObserver(this);
    // A host or connection change retires every row, dialog and reply that
    // was offered before it, even when the page later returns to the same one.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(deviceHubProvider, (_, next) {
      final list = next.value;
      if (list != null && !next.isLoading) _schedule(list);
    }, fireImmediately: true);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (current == _routeCurrent) return;
    _routeCurrent = current;
    if (current) _catchUp();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    final next = state == AppLifecycleState.resumed;
    if (_resumed == next) return;
    _resumed = next;
    if (next) _catchUp();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _poll?.cancel();
    super.dispose();
  }

  void _retire() {
    _generation++;
    _revision++;
    _gone.clear();
    _signingOut.clear();
  }

  /// Re-reads at the Host's own interval while the page is open and in view.
  void _schedule(DeviceHubList list) {
    _poll?.cancel();
    _pollDue = false;
    final ms = list.pollIntervalMs.clamp(5000, 10 * 60 * 1000);
    _poll = Timer(Duration(milliseconds: ms), () {
      if (!mounted) return;
      if (_active) {
        ref.invalidate(deviceHubProvider);
      } else {
        _pollDue = true;
      }
    });
  }

  /// A poll missed while hidden runs once the page is back, outside build.
  void _catchUp() {
    if (!_pollDue) return;
    scheduleMicrotask(() {
      if (!_active || !_pollDue) return;
      _pollDue = false;
      ref.invalidate(deviceHubProvider);
    });
  }

  /// Same generation, host and connection as the caller captured.
  bool _owns(_DevicesTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection) &&
      identical(ref.read(readListLiveConnectionProvider), ticket.live);

  /// A sign-out may start only from the list snapshot still shown, for a
  /// listed other device, with a live client and nothing else in flight.
  bool _canSignOut(_DevicesTicket ticket, DeviceInfo device) {
    final list = ticket.list;
    return _signingOut.isEmpty &&
        ticket.live != null &&
        list != null &&
        _owns(ticket) &&
        identical(ref.read(deviceHubProvider).value, list) &&
        device.id != list.currentDeviceId &&
        !_gone.contains(device.id) &&
        list.devices.contains(device);
  }

  Future<void> _signOut(_DevicesTicket ticket, DeviceInfo device) async {
    if (!_canSignOut(ticket, device) || ModalRoute.of(context)?.isCurrent != true) return;
    final l10n = context.l10n;
    final name = deviceName(l10n, device);
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(l10n.devicesSignOutTitle(name)),
        content: Text(l10n.devicesSignOutBody),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
          FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.devicesSignOut)),
        ],
      ),
    );
    if (!mounted) return;
    if (ok != true || !_canSignOut(ticket, device)) return;
    final client = ticket.live!.client;
    final messenger = ScaffoldMessenger.maybeOf(context);
    setState(() {
      _signingOut.add(device.id);
      _revision++;
    });
    String message;
    var completed = false;
    try {
      final result = await client.requestDeviceLogout(device.id);
      completed = result is DeviceLogoutCompleted;
      message = deviceLogoutMessage(l10n, name, result);
    } catch (_) {
      message = l10n.devicesSignOutFailed;
    }
    if (!mounted) return;
    if (!_owns(ticket)) {
      // The reply belongs to a host or connection that is gone: no message,
      // no fold, no re-read of the new list. [_retire] already freed the row.
      if (ticket.generation == _generation && _signingOut.remove(device.id)) setState(() => _revision++);
      return;
    }
    setState(() {
      _signingOut.remove(device.id);
      if (completed) _gone.add(device.id);
      _revision++;
    });
    // A failed issuer may have revoked part of it already: re-read, never guess.
    ref.invalidate(deviceHubProvider);
    messenger
      ?..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(message)));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    // Watch first: a provider recomputed here can retire the generation.
    final async = ref.watch(deviceHubProvider);
    final live = ref.watch(readListLiveConnectionProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final section = ref.watch(hostNameProvider(host)) ?? l10n.commonRemoteHost;
    final routeCurrent = ModalRoute.of(context)?.isCurrent ?? true;
    final list = async.value;
    final _DevicesTicket ticket = (generation: _generation, host: host, connection: connection, live: live, list: list);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];

    if (list != null) {
      final devices = [
        for (final device in list.devices)
          if (!_gone.contains(device.id)) device,
      ]..sort((a, b) => compareDevices(list, a, b));
      final actionable = live != null && _signingOut.isEmpty && routeCurrent;
      groups.add(
        data.group('devices', section, [
          for (final (index, device) in devices.indexed)
            _row(data, l10n, colors, 'devices-item-$index', device, list, ticket, actionable: actionable),
        ]),
      );
    } else if (async.hasError) {
      groups.add(
        data.group('state', '', [
          {
            ...data.link('devices-retry', l10n.commonRetry, () {
              if (_owns(ticket) && ModalRoute.of(context)?.isCurrent == true) ref.invalidate(deviceHubProvider);
            }, detail: l10n.devicesLoadFailed),
            'icon': AppIcons.offline.codePoint,
          },
        ]),
      );
    } else if (async.isLoading) {
      groups.add(data.group('state', section, [data.info('devices-loading', l10n.stateLoading, '')]));
    } else {
      groups.add(
        data.group('state', '', [
          {...data.info('devices-unavailable', l10n.devicesUnavailable, ''), 'icon': AppIcons.remoteHosts.codePoint},
        ]),
      );
    }

    return NativeSettingsPage(
      title: l10n.devicesTitle,
      subtitle: l10n.devicesHint,
      data: data,
      scope: (ticket, async.isLoading, async.hasError, _revision),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }

  NativeRow _row(
    NativeSettingsData data,
    L10n l10n,
    DshColors colors,
    String id,
    DeviceInfo device,
    DeviceHubList list,
    _DevicesTicket ticket, {
    required bool actionable,
  }) {
    final current = device.id == list.currentDeviceId;
    final present = current || device.live;
    final named = deviceName(l10n, device);
    // Kotlin drops a row without a title; a blank model still needs a name.
    final title = named.trim().isEmpty ? l10n.devicesKindOther : named;
    final detail = [
      if (_signingOut.contains(device.id)) l10n.devicesSignOutInProgress,
      if (!device.secure) l10n.devicesInsecure,
      ...deviceDetails(l10n, device, current: current),
    ].join(' · ');
    // This device cannot sign itself out here, as in the Flutter row.
    final row = current
        ? data.info(id, title, detail)
        : data.link(
            id,
            title,
            actionable ? () => unawaited(_signOut(ticket, device)) : null,
            detail: detail.isEmpty ? null : detail,
          );
    return {
      ...row,
      'icon': deviceIcon(device.kind).codePoint,
      'tint': (present ? colors.success : colors.textTertiary).toARGB32(),
      if (!device.secure) 'detailColor': colors.warning.toARGB32(),
    };
  }
}
