import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/media_generation.dart';
import 'package:dsh_app/ui/settings/media_settings_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' hide sampleBundles;
import '../shell/golden_harness.dart';

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));
  testWidgets('non-Android keeps Flutter MediaSettingsPage implementation', (tester) async {
    usePhoneSurface(tester);
    final client = await fakeClient(FakeSettingsHost());
    await tester.pumpWidget(
      goldenApp(
        home: const MediaSettingsPage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          ...engineOverrides(client),
          mediaPluginProvider.overrideWithValue(MediaPluginState.absent),
        ],
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(MediaInstallPrompt), findsOneWidget);
  });
}
