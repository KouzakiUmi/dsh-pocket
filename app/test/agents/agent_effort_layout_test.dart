import 'dart:ui' as ui;

import 'package:dsh_app/ui/chat/agent/agent_effort_picker.dart';
import 'package:dsh_app/ui/common/segmented_pill.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  const codexEfforts = [
    AgentOption(id: 'medium', label: 'Medium'),
    AgentOption(id: 'high', label: 'High'),
    AgentOption(id: 'xhigh', label: '超高'),
    AgentOption(id: 'max', label: 'Max'),
    AgentOption(id: 'ultra', label: '超高'),
    AgentOption(id: 'persistent', label: 'persistent'),
  ];

  Finder pillKey(String? id) => find.byKey(ValueKey(('agent-effort', id)));
  Finder segmentedPillFinder() => find.byWidgetPredicate((widget) => widget is SegmentedPill);

  Future<void> pumpPicker(
    WidgetTester tester, {
    List<AgentOption> efforts = codexEfforts,
    String? selected = 'high',
    ValueChanged<String?>? onChanged,
    bool includeDefault = true,
    double width = 350,
    double textScale = 1.0,
  }) async {
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Center(
            child: SizedBox(
              width: width,
              child: AgentEffortPicker(
                efforts: efforts,
                selected: selected,
                includeDefault: includeDefault,
                defaultLabel: '默认',
                onChanged: onChanged,
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('non-Android Codex depths stay horizontal capsules with highlighted selection and disambiguated labels', (
    tester,
  ) async {
    final picked = <String?>[];
    await pumpPicker(tester, onChanged: picked.add);

    // Horizontal pill wrap, never a vertical option list (no ListView / Column of rows).
    final wrapFinder = find.descendant(of: find.byType(AgentEffortPicker), matching: find.byType(Wrap));
    expect(wrapFinder, findsOneWidget);
    expect(tester.widget<Wrap>(wrapFinder).direction, Axis.horizontal);
    expect(find.descendant(of: find.byType(AgentEffortPicker), matching: find.byType(ListView)), findsNothing);

    // Duplicate display labels stay distinguishable and keep raw ids.
    expect(find.text('超高 (xhigh)'), findsOneWidget);
    expect(find.text('超高 (ultra)'), findsOneWidget);
    expect(find.text('persistent'), findsOneWidget);

    // The selected pill is highlighted (selected semantics, primary border, non-dimmed).
    expect(tester.getSemantics(pillKey('high')).getSemanticsData().flagsCollection.isSelected, ui.Tristate.isTrue);
    expect(tester.getSemantics(pillKey('medium')).getSemanticsData().flagsCollection.isSelected, ui.Tristate.isFalse);
    expect(
      tester
          .widget<Opacity>(find.descendant(of: find.byType(AgentEffortPicker), matching: find.byType(Opacity)))
          .opacity,
      1,
    );

    await tester.tap(pillKey('xhigh'));
    await tester.tap(pillKey('ultra'));
    await tester.tap(pillKey('high')); // already selected -> no-op
    await tester.pumpAndSettle();
    expect(picked, ['xhigh', 'ultra']);
    expect(tester.takeException(), isNull);
  });

  testWidgets('non-Android locked picker dims, disables semantics and ignores native/user taps', (tester) async {
    await pumpPicker(tester, selected: 'high', onChanged: null, includeDefault: false);
    expect(pillKey(null), findsNothing); // includeDefault: false (live Pi) omits the default choice
    expect(
      tester
          .widget<Opacity>(find.descendant(of: find.byType(AgentEffortPicker), matching: find.byType(Opacity)))
          .opacity,
      0.5,
    );
    expect(tester.getSemantics(pillKey('medium')).getSemanticsData().flagsCollection.isEnabled, ui.Tristate.isFalse);
    await tester.tap(pillKey('medium'), warnIfMissed: false);
    await tester.tap(pillKey('ultra'), warnIfMissed: false);
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
  });

  testWidgets('non-Android Pi includeDefault=false emits only option ids and never null', (tester) async {
    final picked = <String?>[];
    await pumpPicker(
      tester,
      efforts: const [
        AgentOption(id: 'off', label: 'Off'),
        AgentOption(id: 'high', label: 'High'),
      ],
      selected: 'high',
      includeDefault: false,
      onChanged: picked.add,
    );
    expect(segmentedPillFinder(), findsOneWidget);
    await tester.tap(find.text('不思考'));
    await tester.pumpAndSettle();
    expect(picked, ['off']);
    expect(picked, isNot(contains(null)));
  });
}
