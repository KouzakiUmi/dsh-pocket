import 'package:dsh_app/companion/companion_appearance.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/companion/companion_backdrop.dart';
import 'package:dsh_app/ui/settings/appearance/font_picker.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/share/share_card.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

Future<ProviderContainer> _pump(WidgetTester tester) async {
  await tester.pumpWidget(
    ProviderScope(
      child: MaterialApp(
        locale: Locale('zh', 'CN'),
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        home: Scaffold(body: FontPickers()),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(FontPickers)));
  expect(container.read(settingsProvider).loaded, isTrue);
  return container;
}

Finder _sheetOption(String label) =>
    find.descendant(of: find.byType(SheetGroup), matching: find.widgetWithText(ListTile, label));

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    FlutterSecureStorage.setMockInitialValues({});
    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.jetBrains);
  });

  tearDown(() => AppType.configureFonts(UiFontChoice.system, MonoFontChoice.jetBrains));

  test('selected families drive the interface theme and monospace styles', () {
    AppType.configureFonts(UiFontChoice.sourceHan, MonoFontChoice.maple);
    final theme = buildLightTheme();
    expect(theme.textTheme.bodyLarge?.fontFamily, 'NotoSansSC');
    expect(theme.textTheme.titleMedium?.fontFamily, 'NotoSansSC');
    expect(AppType.mono().fontFamily, 'MapleMonoNF');

    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.system);
    final system = buildDarkTheme();
    expect(system.textTheme.bodyLarge?.fontFamily, isNot('NotoSansSC'));
    expect(AppType.mono().fontFamily, 'monospace');
  });

  test('theme packs keep explicit system mono while the default role follows the code font', () {
    final base = ThemePack.builtInById('terminal-noir')!;
    final explicitSystem = base.copyWith(typography: base.typography.copyWith(codeFont: 'monospace'));
    final followCode = base.copyWith(typography: base.typography.copyWith(codeFont: 'JetBrainsMono'));
    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.maple);
    expect(DshThemeStyle(pack: explicitSystem).codeTextStyle(const TextStyle()).fontFamily, 'monospace');
    expect(DshThemeStyle(pack: followCode).codeTextStyle(const TextStyle()).fontFamily, 'MapleMonoNF');
  });

  test('companion and share theme caches include the selected font families', () {
    const appearance = CompanionAppearance();
    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.jetBrains);
    companionRoomTheme(
      appearance: appearance,
      appAccent: AppAccent.mist,
      platformBrightness: Brightness.light,
      blur: true,
      fluid: false,
    );
    ShareCard.themeFor(ShareTemplate.light);

    AppType.configureFonts(UiFontChoice.sourceHan, MonoFontChoice.maple);
    final room = companionRoomTheme(
      appearance: appearance,
      appAccent: AppAccent.mist,
      platformBrightness: Brightness.light,
      blur: true,
      fluid: false,
    );
    final share = ShareCard.themeFor(ShareTemplate.light);
    expect(room.textTheme.bodyLarge?.fontFamily, 'NotoSansSC');
    expect(share.textTheme.bodyLarge?.fontFamily, 'NotoSansSC');
  });

  testWidgets('both font choices open a preview sheet and persist the selection', (tester) async {
    final container = await _pump(tester);
    final prefs = await SharedPreferences.getInstance();

    await tester.tap(find.byKey(SpotKey(Spots.uiFont.id)));
    await tester.pumpAndSettle();
    expect(find.text('Ag 永 01'), findsNWidgets(2));
    await tester.tap(_sheetOption('思源黑体 · Noto Sans SC'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).uiFont, UiFontChoice.sourceHan);
    expect(prefs.getString('ui_font'), 'sourceHan');

    await tester.tap(find.byKey(SpotKey(Spots.monoFont.id)));
    await tester.pumpAndSettle();
    expect(find.text('Ag 永 01'), findsNWidgets(3));
    await tester.tap(_sheetOption('Maple Mono NF CN'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.maple);
    expect(prefs.getString('mono_font'), 'maple');
  });

  testWidgets('malformed saved font names fall back without rewriting preferences', (tester) async {
    SharedPreferences.setMockInitialValues({'ui_font': 'missing', 'mono_font': 'missing'});
    final container = await _pump(tester);
    final prefs = await SharedPreferences.getInstance();
    expect(container.read(settingsProvider).uiFont, UiFontChoice.system);
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.jetBrains);
    expect(prefs.getString('ui_font'), 'missing');
    expect(prefs.getString('mono_font'), 'missing');
  });

  for (final value in [1, true]) {
    testWidgets('non-string font preference $value falls back without rewriting', (tester) async {
      SharedPreferences.setMockInitialValues({'ui_font': value, 'mono_font': value});
      final container = await _pump(tester);
      final prefs = await SharedPreferences.getInstance();
      expect(container.read(settingsProvider).uiFont, UiFontChoice.system);
      expect(container.read(settingsProvider).monoFont, MonoFontChoice.jetBrains);
      expect(prefs.get('ui_font'), value);
      expect(prefs.get('mono_font'), value);
    });
  }
}
