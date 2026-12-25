import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/ui/modes/mode_switch.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/test_fonts.dart';

Widget _app(Widget home) => ProviderScope(
  key: UniqueKey(),
  child: MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: withTestFonts(buildLightTheme()),
    locale: const Locale('zh', 'CN'),
    supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    home: home,
  ),
);

void main() {
  testWidgets('legacy removed startup modes fall back to work', (tester) async {
    for (final legacy in ['tavern', 'companion', 'pets', 'unknown']) {
      SharedPreferences.setMockInitialValues({AppModeController.key: legacy});
      await tester.pumpWidget(_app(const ModeLaunch(child: Text('工作首页'))));
      await tester.pumpAndSettle();
      expect(find.text('工作首页'), findsOneWidget);
      final container = ProviderScope.containerOf(tester.element(find.byType(ModeLaunch)));
      expect(container.read(appModeProvider).startup, AppMode.work);
    }
  });

  testWidgets('work as the startup mode shows the home and opens nothing', (tester) async {
    SharedPreferences.setMockInitialValues({});
    await tester.pumpWidget(_app(const ModeLaunch(child: Text('工作首页'))));
    await tester.pumpAndSettle();
    expect(find.text('工作首页'), findsOneWidget);
  });

  testWidgets('the 模式 sheet lists only work and opens no removed page', (tester) async {
    SharedPreferences.setMockInitialValues({});
    AppMode? opened;
    await tester.pumpWidget(
      _app(
        Scaffold(
          body: ModeSheet(current: AppMode.work, onOpen: (mode) => opened = mode),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('mode-row-work')), findsOneWidget);
    expect(find.byKey(const ValueKey('mode-row-tavern')), findsNothing);
    expect(find.byKey(const ValueKey('mode-row-companion')), findsNothing);
    expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
    await tester.tap(find.byKey(const ValueKey('mode-row-work')));
    await tester.pumpAndSettle();
    expect(opened, isNull);
  });
}
