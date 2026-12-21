import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/notify/notify_channel.dart';
import 'package:dsh_app/runtime/background_protection.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/notify_state.dart' show notifyChannelProvider;
import 'package:dsh_app/ui/settings/background_guide_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/native_settings_view.dart';
import '../shell/golden_harness.dart';

class _TestBridge extends RuntimeBridge {
  _TestBridge({this.vendor = 'vivo', this.exempt = false});

  final String? vendor;
  bool exempt;
  int openedVendor = 0;
  int batteryRequests = 0;
  int openedProtection = 0;
  BackgroundProtection protection = const BackgroundProtection(supported: true);
  bool grantProtectionUpdates = true;

  @override
  Future<BackgroundSettingsInfo?> backgroundSettings() async => BackgroundSettingsInfo(vendor: vendor, label: 'DSH');

  @override
  Future<String?> openBackgroundSettings() async {
    openedVendor++;
    return 'vendor';
  }

  @override
  Future<bool?> batteryExempt() async => exempt;

  @override
  Future<bool?> requestBatteryExempt() async {
    batteryRequests++;
    return true;
  }

  @override
  Future<BackgroundProtection?> backgroundProtection() async => protection;

  @override
  Future<BackgroundProtection?> setBackgroundProtection({
    bool? audioEnabled,
    bool? locationEnabled,
    bool? taskEnabled,
  }) async {
    if (grantProtectionUpdates) {
      protection = BackgroundProtection(
        supported: protection.supported,
        audioEnabled: audioEnabled ?? protection.audioEnabled,
        locationEnabled: locationEnabled ?? protection.locationEnabled,
        locationAuthorization: protection.locationAuthorization,
      );
    }
    return protection;
  }

  @override
  Future<bool> openBackgroundProtectionSettings() async {
    openedProtection++;
    return true;
  }
}

class _TestNotify extends NotifyChannel {
  _TestNotify({this.system = const NotifySystemStatus(enabled: false)});

  NotifySystemStatus system;
  int opened = 0;

  @override
  Future<NotifySystemStatus> status() async => system;

  @override
  Future<bool> openSettings({String? channel}) async {
    opened++;
    return true;
  }
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);
  late Map model;
  late MethodChannel channel;
  late bool allowRemoteLocation;
  const remoteChannel = MethodChannel('io.github.kouzakiumi.dsh_pocket/remote_background');
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    allowRemoteLocation = false;
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
    });
    messenger.setMockMethodCallHandler(remoteChannel, (call) async {
      if (call.method == 'requestRemoteLocation') return allowRemoteLocation;
      return null;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(remoteChannel, null);
    });
  });

  List<Map> rows() => [
    for (final group in model['groups'] as List)
      for (final row in group['rows'] as List) row as Map,
  ];

  Map rowById(String id) => rows().firstWhere((r) => r['id'] == id);

  bool hasRow(String id) => rows().any((r) => r['id'] == id);

  Future<void> emit(WidgetTester tester, String method, Map args) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('Android renders vendor, battery, protection, remote, notifications, steps, and brands', (tester) async {
    usePhoneSurface(tester);
    final bridge = _TestBridge(vendor: 'vivo', exempt: false)
      ..protection = const BackgroundProtection(
        supported: true,
        locationEnabled: true,
        locationAuthorization: 'notDetermined',
      );
    final notify = _TestNotify(system: const NotifySystemStatus(enabled: false));

    await tester.pumpWidget(
      goldenApp(
        home: const BackgroundGuidePage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          runtimeBridgeProvider.overrideWithValue(bridge),
          notifyChannelProvider.overrideWithValue(notify),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    expect(rowById('vendor-settings')['kind'], 'action');
    expect(hasRow('vendor-guide:vivo'), isFalse);
    expect(hasRow('vendor-guide:xiaomi'), isTrue);
    expect(rowById('battery-optimization')['enabled'], isTrue);
    expect(rowById('background-protection-audio')['kind'], 'toggle');
    expect(rowById('background-protection-location')['kind'], 'toggle');
    expect(rowById('background-protection-status')['kind'], 'action');
    expect(rowById('remote-background-audio')['kind'], 'toggle');
    expect(rowById('remote-background-location')['kind'], 'toggle');
    expect(rowById('background-notifications')['detail'], zh.accessStateOff);
    expect(rowById('stay-step-1')['kind'], 'info');
    expect(rowById('stay-step-2')['kind'], 'info');

    final epoch = model['viewEpoch'] as int;

    // Stale epoch event is ignored.
    await emit(tester, 'row', {'viewEpoch': 0, 'id': 'vendor-settings', 'value': true});
    expect(bridge.openedVendor, 0);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'vendor-settings', 'value': true});
    expect(bridge.openedVendor, 1);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'battery-optimization', 'value': true});
    expect(bridge.batteryRequests, 1);

    // Refresh on resume disables battery optimization row once granted.
    bridge.exempt = true;
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(rowById('battery-optimization')['enabled'], isFalse);
    expect(rowById('battery-optimization')['detail'], zh.pluginsTurnedOff);
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'battery-optimization', 'value': true});
    expect(bridge.batteryRequests, 1);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'background-protection-status', 'value': true});
    expect(bridge.openedProtection, 1);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'background-notifications', 'value': true});
    expect(notify.opened, 1);
  });

  testWidgets('Android enforces remote location permission and protection readback check', (tester) async {
    usePhoneSurface(tester);
    final bridge = _TestBridge(vendor: null, exempt: true)..grantProtectionUpdates = false;
    final notify = _TestNotify(system: const NotifySystemStatus());

    await tester.pumpWidget(
      goldenApp(
        home: const BackgroundGuidePage(),
        brightness: Brightness.dark,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          runtimeBridgeProvider.overrideWithValue(bridge),
          notifyChannelProvider.overrideWithValue(notify),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(hasRow('vendor-settings'), isFalse);
    expect(hasRow('vendor-guide:vivo'), isTrue);
    expect(rowById('background-protection-status')['kind'], 'info');
    final epoch = model['viewEpoch'] as int;

    // Dismissed/denied protection update shows failure notice and keeps switch off.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'background-protection-audio', 'value': true});
    expect(rowById('background-protection-audio')['value'], isFalse);

    // Denied remote location permission refuses enabling remote-background-location.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'remote-background-location', 'value': true});
    expect(rowById('remote-background-location')['value'], isFalse);

    allowRemoteLocation = true;
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'remote-background-location', 'value': true});
    expect(rowById('remote-background-location')['value'], isTrue);
  });

  for (final os in ['ios', 'ohos', 'linux']) {
    testWidgets('$os keeps Flutter BackgroundGuidePage implementation', (tester) async {
      usePhoneSurface(tester);
      await tester.pumpWidget(
        goldenApp(
          home: const BackgroundGuidePage(),
          brightness: Brightness.light,
          overrides: [
            operatingSystemProvider.overrideWithValue(os),
            runtimeBridgeProvider.overrideWithValue(_TestBridge()),
            notifyChannelProvider.overrideWithValue(_TestNotify()),
          ],
        ),
      );
      await tester.pumpAndSettle();
      expect(find.byType(AndroidView), findsNothing);
    });
  }
}
