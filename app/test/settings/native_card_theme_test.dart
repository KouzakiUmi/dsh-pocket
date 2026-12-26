import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/theme/native_card_theme.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  const pack = ThemePack(
    id: 'custom',
    name: 'Custom',
    palette: ThemePaletteSpec(
      dark: ThemeColorOverrides(cardFill: 0x50123840, hairline: 0x99778899, onPrimary: 0xFF010203, danger: 0xFFCD3400),
    ),
    shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, cornerScale: 0.5),
  );

  testWidgets('developer options share the active glass finish and switch, then reset to stock', (tester) async {
    for (final current in [pack, null]) {
      final theme = buildDarkTheme(themePack: current);
      await tester.pumpWidget(
        MaterialApp(
          theme: theme,
          themeAnimationDuration: Duration.zero,
          localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
          home: const Scaffold(),
        ),
      );
      await tester.pumpAndSettle();
      final context = tester.element(find.byType(Scaffold));
      final data = nativeCardFields(context, theme.colorScheme.surfaceContainerLow);
      if (current == null) {
        expect(data.containsKey('cardStyle'), isFalse);
        expect(data.containsKey('switchStyle'), isFalse);
        expect(data['card'], theme.colorScheme.surfaceContainerLow.toARGB32());
        continue;
      }
      final radius = DshThemeStyle.of(context).groupRadius;
      final finish = GlassSurface(tier: GlassTier.card, borderRadius: radius).resolveFinish(context);
      final style = data['cardStyle'] as Map;
      expect(data['card'], finish.fill.toARGB32());
      expect(style['shape'], 'bevel');
      expect(style['radius'], 5);
      expect(style['stroke'], finish.style.hairline.toARGB32());
      expect(style['rim'], finish.style.rim.toARGB32());
      expect(data['onAccent'], 0xFF010203);
      expect(data['danger'], 0xFFCD3400);
      final switches = data['switchStyle'] as Map;
      expect(switches['onTrack'], theme.colorScheme.primary.toARGB32());
      expect(switches['check'], isNotNull);
    }
  });

  testWidgets('native font fields follow user font priority over pack roles', (tester) async {
    const serifPack = ThemePack(
      id: 'user-serif',
      name: 'Serif',
      typography: ThemeTypographySpec(uiFont: 'serif', codeFont: 'monospace'),
    );
    Future<BuildContext> contextFor(UiFontChoice ui, MonoFontChoice mono) async {
      AppType.configureFonts(ui, mono);
      final theme = buildLightTheme(themePack: serifPack);
      await tester.pumpWidget(
        MaterialApp(
          theme: theme,
          home: Scaffold(
            body: Builder(
              builder: (context) {
                return const SizedBox(key: ValueKey('probe'));
              },
            ),
          ),
        ),
      );
      return tester.element(find.byKey(const ValueKey('probe')));
    }

    addTearDown(() => AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme));

    final follow = await contextFor(UiFontChoice.followTheme, MonoFontChoice.followTheme);
    expect(nativeCardFields(follow, Colors.white)['uiFont'], {'family': 'serif'});
    expect(nativeMonoFontFields(DshThemeStyle.of(follow)), {'family': 'monospace'});

    final explicit = await contextFor(UiFontChoice.system, MonoFontChoice.maple);
    expect(nativeCardFields(explicit, Colors.white)['uiFont'], {'family': 'system'});
    expect(nativeSettingsFont(explicit), {
      'uiFont': {'family': 'system'},
    });
    expect(nativeMonoFontFields(DshThemeStyle.of(explicit)), {'family': 'MapleMonoNF'});
  });
}
