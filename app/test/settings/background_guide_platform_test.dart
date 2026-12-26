import 'package:dsh_app/notify/notify_channel.dart';
import 'package:dsh_app/runtime/background_protection.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/notify_state.dart' show notifyChannelProvider;
import 'package:dsh_app/ui/settings/background_guide_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../shell/golden_harness.dart';

class _TestBridge extends RuntimeBridge {
  @override
  Future<BackgroundProtection?> backgroundProtection() async => const BackgroundProtection(supported: true);
}

class _TestNotify extends NotifyChannel {
  @override
  Future<NotifySystemStatus> status() async => const NotifySystemStatus(enabled: false);
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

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
      expect(find.byType(BackgroundGuidePage), findsOneWidget);
      expect(find.byType(AndroidView), findsNothing);
    });
  }
}
