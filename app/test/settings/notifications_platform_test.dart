import 'package:dsh_app/notify/notify_channel.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/notify_state.dart' show notifyChannelProvider;
import 'package:dsh_app/ui/settings/notification_settings.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsSwitchTile;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../notify/support.dart' show FakeNotifyChannel;
import '../shell/golden_harness.dart';

class _TestNotifyChannel extends FakeNotifyChannel {
  @override
  Future<LiveSystemStatus> liveStatus({bool fresh = false}) async =>
      const LiveSystemStatus(supported: true, allowed: true, settings: true, backend: 'android16');
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));
  for (final os in ['ios', 'ohos']) {
    testWidgets('$os keeps the Flutter notification settings page', (tester) async {
      usePhoneSurface(tester);
      final notify = _TestNotifyChannel();
      await tester.pumpWidget(
        goldenApp(
          home: const NotificationSettingsPage(),
          brightness: Brightness.light,
          overrides: [operatingSystemProvider.overrideWithValue(os), notifyChannelProvider.overrideWithValue(notify)],
        ),
      );
      await tester.pumpAndSettle();
      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(SettingsSwitchTile), findsWidgets);
    });
  }
}
