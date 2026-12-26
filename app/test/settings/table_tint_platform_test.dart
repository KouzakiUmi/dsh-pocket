import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/table_tint_state.dart';
import 'package:dsh_app/ui/settings/table_tint_section.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

Future<ProviderContainer> _pump(
  WidgetTester tester, {
  required String platform,
  ThemeData? theme,
  Widget child = const TableTintSection(),
}) async {
  await tester.pumpWidget(
    ProviderScope(
      overrides: [operatingSystemProvider.overrideWithValue(platform)],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: theme ?? buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: Scaffold(body: SingleChildScrollView(child: child)),
      ),
    ),
  );
  await tester.pumpAndSettle();
  return ProviderScope.containerOf(tester.element(find.byType(TableTintSection)), listen: false);
}

Future<String?> _stored() async => (await SharedPreferences.getInstance()).getString(TableTintController.key);

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('non-Android keeps the original three settings rows and saves', (tester) async {
    final container = await _pump(tester, platform: 'ohos');
    expect(find.byType(AndroidView), findsNothing);
    for (final tint in TableTint.values) {
      expect(find.byKey(ValueKey('table-tint-${tint.name}')), findsOneWidget);
    }

    await tester.tap(find.byKey(const ValueKey('table-tint-fill')));
    await tester.pumpAndSettle();
    expect(container.read(tableTintProvider), TableTint.fill);
    expect(await _stored(), 'fill');
    await tester.tap(find.byKey(const ValueKey('table-tint-none')));
    await tester.pumpAndSettle();
    expect(container.read(tableTintProvider), TableTint.none);
    expect(await _stored(), 'none');
  });
}
