import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/ui/settings/direct_engine_settings.dart';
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
      final data = nativeEnginePanelModel(context, const LocalRuntimeState());
      if (current == null) {
        expect(data.containsKey('cardStyle'), isFalse);
        expect(data.containsKey('switchStyle'), isFalse);
        expect(data['card'], theme.colorScheme.surfaceContainerLowest.toARGB32());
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
}
