import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/common/capsule_chip.dart';
import 'package:dsh_app/ui/common/overview_card.dart';
import 'package:dsh_app/ui/common/search_capsule.dart';
import 'package:dsh_app/ui/common/segmented_pill.dart';
import 'package:dsh_app/ui/shell/drawer/session_tile.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

const _pack = ThemePack(
  id: 'controls',
  name: 'Controls',
  typography: ThemeTypographySpec(uiFont: 'serif'),
  palette: ThemePaletteSpec(dark: ThemeColorOverrides(cardFill: 0xff14243a, hairline: 0xff3987aa)),
  shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, codeRadius: 16, cardRadius: 12),
);

Widget _app(ThemePack? pack, Widget child) => MaterialApp(
  theme: buildDarkTheme(themePack: pack),
  themeAnimationDuration: Duration.zero,
  localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
  home: Scaffold(body: child),
);

void main() {
  testWidgets('search, filters, segments and drawer share the theme without losing a search draft', (tester) async {
    final query = TextEditingController();
    addTearDown(query.dispose);
    int? picked;
    final controls = Column(
      children: [
        SearchCapsule(controller: query, hint: 'Search', onChanged: (_) {}, onClear: query.clear),
        CapsuleChoiceChip(label: 'Filter', selected: false, onSelected: () {}),
        SegmentedPill<int>(
          segments: const [PillSegment(1, 'One'), PillSegment(2, 'Two')],
          selected: 1,
          onChanged: (v) => picked = v,
        ),
        const OverviewCard(leading: Icon(Icons.settings), title: Text('Overview')),
      ],
    );
    await tester.pumpWidget(_app(_pack, controls));
    await tester.enterText(find.byType(TextField), 'keep');
    await tester.tap(find.text('Two'));
    await tester.pump();
    expect(picked, 2);
    final context = tester.element(find.byType(Scaffold));
    expect(drawerRowShape(context), isA<BeveledRectangleBorder>());
    expect(tester.widget<ChoiceChip>(find.byType(ChoiceChip)).shape, isA<BeveledRectangleBorder>());
    expect(SearchCapsule.fillOf(context), const Color(0xff14243a));
    expect(
      tester.widget<Material>(find.ancestor(of: find.text('Overview'), matching: find.byType(Material)).first).shape,
      isA<BeveledRectangleBorder>(),
    );
    final decorations = tester.widgetList<DecoratedBox>(
      find.descendant(of: find.byType(SegmentedPill<int>), matching: find.byType(DecoratedBox)),
    );
    expect(
      decorations
          .where(
            (b) => b.decoration is ShapeDecoration && (b.decoration as ShapeDecoration).shape is BeveledRectangleBorder,
          )
          .length,
      greaterThanOrEqualTo(2),
    );
    await tester.pumpWidget(_app(null, controls));
    await tester.pumpAndSettle();
    expect(tester.widget<ChoiceChip>(find.byType(ChoiceChip)).shape, isA<StadiumBorder>());
    expect(query.text, 'keep');
    expect(drawerRowShape(context), isNot(isA<BeveledRectangleBorder>()));
  });
}
