// Android-native host for 「后台运行」 settings and vendor guidance.
//
// Renders a single top-level `NativeSettingsPage` (never nested) reusing the
// existing battery exemption, background protection, remote background, and
// notification providers, permission checks, and disabled states.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../remote/remote_background.dart';
import '../../runtime/background_net.dart';
import '../../runtime/background_protection.dart';
import '../../runtime/runtime_state.dart';
import '../../state/app_info.dart';
import '../../state/notify_state.dart';
import '../common/brief_notice.dart';
import 'background_guide_page.dart' show backgroundVendorList, backgroundVendorSwitches, formatAudioAndLocationStatus;
import 'native_settings_page.dart';

class NativeBackgroundGuidePage extends ConsumerStatefulWidget {
  const NativeBackgroundGuidePage({super.key});

  @override
  ConsumerState<NativeBackgroundGuidePage> createState() => _NativeBackgroundGuidePageState();
}

class _NativeBackgroundGuidePageState extends ConsumerState<NativeBackgroundGuidePage> {
  late final AppLifecycleListener _lifecycle;
  bool _updating = false;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      onResume: () {
        ref.invalidate(batteryExemptProvider);
        ref.invalidate(backgroundProtectionProvider);
        ref.invalidate(notifySystemStatusProvider);
      },
    );
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  Future<void> _setProtection({bool? audioEnabled, bool? locationEnabled}) async {
    if (_updating) return;
    setState(() => _updating = true);
    var failed = false;
    try {
      final result = await ref
          .read(runtimeBridgeProvider)
          .setBackgroundProtection(audioEnabled: audioEnabled, locationEnabled: locationEnabled);
      failed = result == null || !result.supported;
    } catch (_) {
      failed = true;
    }
    if (!mounted) return;
    // A request is not a grant, including when the system dialog was dismissed.
    try {
      final actual = await ref.refresh(backgroundProtectionProvider.future);
      failed =
          failed ||
          actual == null ||
          !actual.supported ||
          (audioEnabled != null && actual.audioEnabled != audioEnabled) ||
          (locationEnabled != null && actual.locationEnabled != locationEnabled);
    } catch (_) {
      failed = true;
    }
    if (!mounted) return;
    setState(() => _updating = false);
    if (failed) showBriefNotice(context, context.l10n.backgroundProtectionUpdateFailed);
  }

  Future<void> _openProtectionSettings() async {
    final opened = await ref.read(runtimeBridgeProvider).openBackgroundProtectionSettings();
    if (!mounted) return;
    ref.invalidate(backgroundProtectionProvider);
    if (!opened) showBriefNotice(context, context.l10n.accessOpenFailed);
  }

  Future<void> _openNotifications() async {
    final opened = await ref.read(notifyChannelProvider).openSettings();
    if (!mounted) return;
    ref.invalidate(notifySystemStatusProvider);
    if (!opened) showBriefNotice(context, context.l10n.accessOpenFailed);
  }

  Future<void> _setRemote(Future<void> Function() change) async {
    try {
      await change();
    } catch (_) {
      if (mounted) showBriefNotice(context, context.l10n.backgroundProtectionUpdateFailed);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final data = NativeSettingsData(l10n);
    final protection = ref.watch(backgroundProtectionProvider);
    final actual = protection.value;
    final exempt = ref.watch(batteryExemptProvider).value;
    final settings = ref.watch(backgroundSettingsProvider).value;
    final remote = ref.watch(remoteBackgroundOptionsProvider).value;
    final systemNotify = ref.watch(notifySystemStatusProvider).value;
    final notifications = systemNotify == null || !systemNotify.native ? null : systemNotify.allOpen;

    final app = settings?.label ?? AppInfo.name;
    final vendor = settings?.vendor;
    final mine = backgroundVendorSwitches(l10n)[vendor];
    String named(String text) => text.replaceAll('{app}', app);

    final groups = <NativeRow>[
      if (mine != null)
        data.group('vendor', mine.name, [
          data.link(
            'vendor-settings',
            mine.key,
            () => unawaited(ref.read(runtimeBridgeProvider).openBackgroundSettings()),
            detail: named(mine.path),
          ),
        ]),
      if (exempt != null)
        data.group('battery', l10n.pluginsSystem, [
          data.link(
            'battery-optimization',
            l10n.pluginsSystemBatteryOptimization,
            exempt
                ? null
                : () async {
                    await ref.read(runtimeBridgeProvider).requestBatteryExempt();
                    if (mounted) ref.invalidate(batteryExemptProvider);
                  },
            detail: exempt ? l10n.pluginsTurnedOff : l10n.pluginsNotTurnedOff,
          ),
        ]),
      if (actual != null && actual.supported) _protectionGroup(data, l10n, actual, readFailed: protection.hasError),
      data.group('remote', l10n.remoteBackgroundProtectionTitle, [
        data.switchRow(
          'remote-background-audio',
          l10n.backgroundProtectionAudio,
          l10n.remoteBackgroundAudioHint,
          remote?.audio ?? false,
          remote == null
              ? null
              : (v) => _setRemote(() => ref.read(remoteBackgroundOptionsProvider.notifier).setAudio(v)),
        ),
        data.switchRow(
          'remote-background-location',
          l10n.backgroundProtectionLocation,
          l10n.remoteBackgroundLocationHint,
          remote?.location ?? false,
          remote == null
              ? null
              : (v) => _setRemote(() async {
                  if (v && !await requestRemoteBackgroundLocation()) {
                    if (mounted) showBriefNotice(this.context, l10n.remoteBackgroundLocationPermission);
                    return;
                  }
                  if (mounted) await ref.read(remoteBackgroundOptionsProvider.notifier).setLocation(v);
                }),
        ),
      ]),
      data.group('notifications', l10n.pluginsNotifications, [
        data.link(
          'background-notifications',
          l10n.pluginsNotifications,
          () => unawaited(_openNotifications()),
          detail: notifications == null ? null : (notifications ? l10n.accessStateOn : l10n.accessStateOff),
        ),
      ]),
      data.group('stay-online', l10n.pluginsStayOnline, [
        data.info('stay-step-1', '1', l10n.pluginsKeepEngineNotification),
        data.info('stay-step-2', '2', l10n.pluginsLockInRecents(app)),
      ]),
      data.group('brands', mine == null ? l10n.pluginsPhoneBrands : l10n.pluginsOtherBrands, [
        for (final (keys, label, steps) in backgroundVendorList(l10n))
          if (!keys.contains(vendor))
            data.info('vendor-guide:${keys.first}', label, [for (final s in steps) named(s)].join('\n')),
      ]),
    ];

    return NativeSettingsPage(
      title: l10n.pluginsBackgroundTitle,
      subtitle: l10n.pluginsBackgroundDescription,
      data: data,
      groups: groups,
    );
  }

  NativeRow _protectionGroup(
    NativeSettingsData data,
    L10n l10n,
    BackgroundProtection protection, {
    required bool readFailed,
  }) {
    final servicesOff = protection.error == 'android_background_location_services_disabled';
    final locationIssue = switch ((protection.locationEnabled, servicesOff, protection.locationAuthorization)) {
      (true, true, _) => l10n.backgroundProtectionLocationServicesOff,
      (true, false, 'notDetermined') => l10n.androidBackgroundProtectionNeedsLocation,
      (true, false, 'authorizedWhenInUse') => l10n.androidBackgroundProtectionNeedsAlways,
      _ => null,
    };
    final issues = [?locationIssue, if (protection.hasError && !servicesOff) l10n.backgroundProtectionUnavailable];
    final issue = issues.isEmpty ? null : issues.join(' · ');
    final canOpenSettings = !readFailed && locationIssue != null && !_updating;
    final statusText = readFailed
        ? l10n.backgroundProtectionUnavailable
        : formatAudioAndLocationStatus(l10n, protection, issue);

    return data.group('protection', l10n.androidBackgroundProtectionTitle, [
      data.switchRow(
        'background-protection-audio',
        l10n.backgroundProtectionAudio,
        l10n.androidBackgroundProtectionAudioHint,
        protection.audioEnabled,
        _updating ? null : (value) => _setProtection(audioEnabled: value),
      ),
      data.switchRow(
        'background-protection-location',
        l10n.backgroundProtectionLocation,
        l10n.androidBackgroundProtectionLocationHint,
        protection.locationEnabled,
        _updating ? null : (value) => _setProtection(locationEnabled: value),
      ),
      if (canOpenSettings)
        data.link(
          'background-protection-status',
          l10n.backgroundProtectionStatus,
          () => unawaited(_openProtectionSettings()),
          detail: statusText,
        )
      else
        data.info('background-protection-status', l10n.backgroundProtectionStatus, statusText),
    ], footer: l10n.backgroundProtectionDescription);
  }
}
