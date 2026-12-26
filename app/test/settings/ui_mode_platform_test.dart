import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_app/ui/settings/ui_mode_section.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

Future<void> _pushSettings(WidgetTester tester) async {
  final navigator = Navigator.of(tester.element(find.text('根页面')), rootNavigator: true);
  unawaited(
    navigator.push(
      MaterialPageRoute<void>(
        builder: (_) => const Scaffold(body: SingleChildScrollView(child: UiModeSection())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  expect(find.byType(UiModeSection), findsOneWidget);
}

Future<ProviderContainer> _pump(
  WidgetTester tester, {
  required String platform,
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        operatingSystemProvider.overrideWithValue(platform),
      ],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: const Scaffold(body: Text('根页面')),
      ),
    ),
  );
  await tester.pumpAndSettle();
  await _pushSettings(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(UiModeSection)), listen: false);
  expect(container.read(uiModeProvider).loaded, isTrue);
  return container;
}

Future<String?> _stored() async => (await SharedPreferences.getInstance()).getString(UiModeController.key);

void _expectRoot(WidgetTester tester) {
  expect(find.text('根页面'), findsOneWidget);
  expect(find.byType(UiModeSection), findsNothing);
  expect(Navigator.of(tester.element(find.text('根页面')), rootNavigator: true).canPop(), isFalse);
}

void main() {
  testWidgets('non-Android keeps both original rows and root-return behavior', (tester) async {
    final container = await _pump(tester, platform: 'ohos');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('ui-mode-native')), findsOneWidget);
    expect(find.byKey(const ValueKey('ui-mode-web')), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('ui-mode-native')));
    await tester.pumpAndSettle();
    expect(find.byType(UiModeSection), findsOneWidget);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(await _stored(), isNull);

    await tester.tap(find.byKey(const ValueKey('ui-mode-web')));
    await tester.pumpAndSettle();
    _expectRoot(tester);
    expect(container.read(uiModeProvider).mode, UiMode.web);
    expect(await _stored(), 'web');
  });
}
