import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/ui/hive/hive_bits.dart';
import 'package:dsh_app/ui/hive/hive_how.dart';
import 'package:dsh_app/ui/hive/hive_map.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import 'hive_sample.dart';

Widget _app(ThemeData theme, Widget child) => MaterialApp(
  theme: theme,
  themeAnimationDuration: Duration.zero,
  locale: const Locale('zh', 'CN'),
  supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
  localizationsDelegates: GlobalMaterialLocalizations.delegates,
  home: Scaffold(body: child),
);

void main() {
  setUpAll(loadTestFonts);

  const packA = ThemePack(
    id: 'hive-a',
    name: 'Hive A',
    palette: ThemePaletteSpec(
      dark: ThemeColorOverrides(
        primary: 0xFF33AA77,
        cardFill: 0xFF1A2B24,
        hairline: 0xFF55BB88,
        composerFill: 0xFF13221C,
        composerBorder: 0xFF44AA66,
        sendButton: 0xFF228855,
        onSendButton: 0xFFEEFFEE,
      ),
    ),
    shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, cardRadius: 12),
    components: ThemeComponentSpec(
      sendButtonStyle: ThemeSendButtonStyle.outlined,
      sendButtonShape: ThemeSendButtonShape.squircle,
    ),
  );

  const packB = ThemePack(
    id: 'hive-b',
    name: 'Hive B',
    palette: ThemePaletteSpec(
      dark: ThemeColorOverrides(primary: 0xFF33AA77, cardFill: 0xFF2E1E28, hairline: 0xFFCC7799),
    ),
    shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.round, cardRadius: 14),
  );

  testWidgets('default theme keeps original HiveTint colors and active pack overrides them', (tester) async {
    late HiveTint defaultTint;
    late HiveTint packTintA;
    late HiveTint packTintB;

    await tester.pumpWidget(
      _app(
        buildDarkTheme(),
        Builder(
          builder: (context) {
            defaultTint = HiveTint.of(context);
            return const SizedBox();
          },
        ),
      ),
    );
    expect(defaultTint.honey, const Color(0xFFF0B548));
    expect(defaultTint.ghost, const Color(0xFFBECDFF));
    expect(defaultTint.solid, const Color(0xFF262A36));

    await tester.pumpWidget(
      _app(
        buildDarkTheme(themePack: packA),
        Builder(
          builder: (context) {
            packTintA = HiveTint.of(context);
            return const SizedBox();
          },
        ),
      ),
    );
    expect(packTintA.plate, const Color(0xFF1A2B24));
    expect(packTintA.cell, packTintA.plate);
    final surfaces = buildDarkTheme(themePack: packA).extension<DshSurfaces>()!;
    expect(packTintA.solid, Color.alphaBlend(surfaces.chrome.fill, surfaces.backdropTop.withValues(alpha: 1)));
    expect(packTintA.rim, const Color(0xFF55BB88));
    expect(packTintA.honey, isNot(const Color(0xFFF0B548)));
    expect(packTintA.ghost, isNot(const Color(0xFFBECDFF)));

    await tester.pumpWidget(
      _app(
        buildDarkTheme(themePack: packB),
        Builder(
          builder: (context) {
            packTintB = HiveTint.of(context);
            return const SizedBox();
          },
        ),
      ),
    );
    // Same brightness and same primary color, but card/plate/rim changed.
    expect(packTintB.dark, packTintA.dark);
    expect(packTintB.accent, packTintA.accent);
    expect(packTintB, isNot(equals(packTintA)));
  });

  testWidgets('HivePane, HiveKey, HiveHow and HiveInput adopt active DshThemeStyle and DshSurfaces', (tester) async {
    final theme = buildDarkTheme(themePack: packA);
    await tester.pumpWidget(
      _app(
        theme,
        Column(
          children: [
            const HivePane(child: Text('pane')),
            HiveKey(label: 'all', onTap: () {}),
            HiveHow(each: false, on: false, onTap: () {}),
            HiveInput(hint: 'msg', onSend: (_) async => true),
          ],
        ),
      ),
    );
    await tester.pumpAndSettle();

    final paneMaterial = tester.widget<Material>(
      find.ancestor(of: find.text('pane'), matching: find.byType(Material)).first,
    );
    expect(paneMaterial.color, const Color(0xFF1A2B24));
    expect((paneMaterial.shape! as BeveledRectangleBorder).borderRadius, BorderRadius.circular(6));

    final keyMaterial = tester.widget<Material>(
      find.ancestor(of: find.text('all'), matching: find.byType(Material)).first,
    );
    expect(keyMaterial.shape, isA<BeveledRectangleBorder>());

    final howDecoration =
        tester
                .widget<AnimatedContainer>(
                  find.descendant(of: find.byType(HiveHow), matching: find.byType(AnimatedContainer)),
                )
                .decoration!
            as ShapeDecoration;
    expect(howDecoration.color, const Color(0xFF1A2B24));
    expect(howDecoration.shape, isA<BeveledRectangleBorder>());

    final field = tester.widget<TextField>(find.byType(TextField));
    expect(field.decoration?.fillColor, const Color(0xFF13221C));
    expect((field.decoration?.enabledBorder as OutlineInputBorder).borderSide.color, const Color(0xFF44AA66));

    // Entering text activates the custom send button colors and shape.
    await tester.enterText(find.byType(TextField), 'hello');
    await tester.pump();
    final sendDecoration =
        tester
                .widget<AnimatedContainer>(
                  find.descendant(of: find.byType(HiveInput), matching: find.byType(AnimatedContainer)),
                )
                .decoration!
            as ShapeDecoration;
    expect(sendDecoration.color, const Color(0xFF228855));
    expect(sendDecoration.shape, isA<SquircleBorder>());
    final sendIcon = tester.widget<Icon>(find.byIcon(AppIcons.send).first);
    expect(sendIcon.color, const Color(0xFFEEFFEE));
  });

  testWidgets('same-brightness ThemePack switch re-renders native Android hive ground texture', (tester) async {
    const channel = MethodChannel('dsh/native/hive_ground');
    final model = HiveModel.of(hiveSample());
    final renders = <Map>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'render') {
        renders.add(call.arguments as Map);
        return 77;
      }
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

    await tester.pumpWidget(
      _app(buildDarkTheme(themePack: packA), SizedBox(width: 390, child: HiveMap(model: model, height: 320))),
    );
    await tester.pump();
    expect(renders, hasLength(1));
    expect(renders.last['plate'], 0xFF1A2B24);

    await tester.pumpWidget(
      _app(buildDarkTheme(themePack: packB), SizedBox(width: 390, child: HiveMap(model: model, height: 320))),
    );
    await tester.pump();
    expect(renders, hasLength(2));
    expect(renders.last['dark'], renders.first['dark']);
    expect(renders.last['plate'], 0xFF2E1E28);
  });
}
