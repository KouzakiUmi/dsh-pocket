import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/device_hub_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/ui/remote/devices_page.dart';
import 'package:dsh_client/dsh_client.dart' show DeviceBrowserInfo, DeviceHubList, DeviceInfo;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

final _zh = lookupL10n(AppLocale.zhCN);

DeviceInfo _device({String kind = 'unknown', String? model, DeviceBrowserInfo? browser}) =>
    DeviceInfo(id: 'd', kind: kind, secure: true, states: const [], model: model, browser: browser);

void main() {
  setUpAll(loadTestFonts);

  test('a device is named by its model, then its browser, then its kind', () {
    expect(deviceName(_zh, _device(kind: 'phone', model: 'iPhone 17 Pro')), 'iPhone 17 Pro');
    expect(
      deviceName(_zh, _device(kind: 'browser', browser: const DeviceBrowserInfo(name: 'Chrome', version: '142'))),
      'Chrome 142',
    );
    expect(deviceName(_zh, _device(kind: 'browser', browser: const DeviceBrowserInfo(name: 'Safari'))), 'Safari');
    expect(deviceName(_zh, _device(kind: 'desktop')), _zh.devicesKindDesktop);
    expect(deviceName(_zh, _device(kind: 'plugin-supplied')), _zh.devicesKindOther);
  });

  testWidgets('iOS shows sign-out only on other devices and flags the insecure browser', (tester) async {
    SharedPreferences.setMockInitialValues({});
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const DevicesPage(),
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          readListLiveConnectionProvider.overrideWithValue(fakeConnection),
          hostNameProvider.overrideWith((ref, host) => '书房主机'),
          deviceHubProvider.overrideWith(
            (ref) async => const DeviceHubList(
              hostId: 'host',
              currentDeviceId: 'me',
              devices: [
                DeviceInfo(id: 'web', kind: 'browser', secure: false, states: []),
                DeviceInfo(id: 'mac', kind: 'desktop', secure: true, states: []),
                DeviceInfo(id: 'me', kind: 'phone', secure: true, states: [], model: 'Pixel 10'),
              ],
              pollIntervalMs: 600000,
            ),
          ),
        ],
      ),
    );
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(_zh.devicesTitle), findsWidgets);
    expect(find.text('Pixel 10'), findsOneWidget);
    expect(find.text(_zh.devicesSignOutShort), findsNWidgets(2));
    expect(find.text(_zh.devicesInsecure), findsOneWidget);
  });
}
