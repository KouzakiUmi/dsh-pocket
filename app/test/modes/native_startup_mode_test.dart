// Startup mode is work-only after the removed entertainment modes. Legacy
// stored values fall back to work, and no startup selector is rendered.

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/ui/modes/mode_switch.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

Future<(ProviderContainer, List<AppMode>)> _pump(
  WidgetTester tester, {
  String platform = 'android',
  Map<String, Object> prefs = const {},
}) async {
  SharedPreferences.setMockInitialValues(prefs);
  final opened = <AppMode>[];
  await tester.pumpWidget(
    ProviderScope(
      overrides: [operatingSystemProvider.overrideWithValue(platform)],
      child: MaterialApp(
        theme: buildLightTheme(),
        home: Scaffold(
          body: ModeSheet(current: AppMode.work, onOpen: opened.add),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
  await tester.runAsync(() => SharedPreferences.getInstance());
  final container = ProviderScope.containerOf(tester.element(find.byType(ModeSheet)), listen: false);
  container.read(appModeProvider);
  await tester.pumpAndSettle();
  expect(container.read(appModeProvider).loaded, isTrue);
  return (container, opened);
}

void main() {
  for (final legacy in ['tavern', 'companion', 'pets', 'unknown']) {
    testWidgets('legacy startup $legacy falls back to work', (tester) async {
      final (container, opened) = await _pump(tester, prefs: {AppModeController.key: legacy});
      expect(container.read(appModeProvider).startup, AppMode.work);
      expect(opened, isEmpty);
      expect(find.byKey(const ValueKey('mode-row-work')), findsOneWidget);
      expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
      expect(find.byType(AndroidView), findsNothing);
    });
  }

  testWidgets('work-only sheet never creates the native startup view', (tester) async {
    final (_, opened) = await _pump(tester);
    expect(find.byKey(const ValueKey('mode-row-work')), findsOneWidget);
    expect(find.byKey(const ValueKey('mode-row-tavern')), findsNothing);
    expect(find.byKey(const ValueKey('mode-row-companion')), findsNothing);
    expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
    expect(find.byType(AndroidView), findsNothing);
    expect(opened, isEmpty);
  });

  testWidgets('non-Android also has no startup selector', (tester) async {
    await _pump(tester, platform: 'ohos');
    expect(find.byType(SettingsSegmentTile<AppMode>), findsNothing);
    expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
  });
}
