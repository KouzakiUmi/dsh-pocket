import 'dart:ui' as ui;

import 'package:dsh_app/ui/chat/agent/agent_effort_picker.dart';
import 'package:dsh_app/ui/common/segmented_pill.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  Finder segmentedFinder() => find.byWidgetPredicate((w) => w is SegmentedPill);
  Finder pillKey(String? id) => find.byKey(ValueKey(('agent-effort', id)));

  Future<void> pumpPicker(
    WidgetTester tester, {
    required List<AgentOption> efforts,
    String? selected,
    ValueChanged<String?>? onChanged,
    bool includeDefault = true,
    double width = 350,
    double textScale = 1.0,
    Brightness brightness = Brightness.light,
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
        brightness: brightness,
      ),
    );
    await tester.pumpAndSettle();
  }

  test('disambiguateEffortChoices appends raw id only on duplicate display labels', () {
    final choices = disambiguateEffortChoices([
      (value: null, label: '默认'),
      (value: 'low', label: '低'),
      (value: 'off', label: '关闭'),
      (value: 'none', label: '关闭'),
      (value: 'xhigh', label: '超高'),
      (value: 'extra', label: '超高'),
      (value: 'default', label: '默认'),
    ]);
    expect(choices, [
      (value: null, label: '默认'),
      (value: 'low', label: '低'),
      (value: 'off', label: '关闭 (off)'),
      (value: 'none', label: '关闭 (none)'),
      (value: 'xhigh', label: '超高 (xhigh)'),
      (value: 'extra', label: '超高 (extra)'),
      (value: 'default', label: '默认 (default)'),
    ]);
  });

  testWidgets('few short options keep SegmentedPill and emit raw ids', (tester) async {
    final picked = <String?>[];
    await pumpPicker(
      tester,
      efforts: const [
        AgentOption(id: 'low', label: 'Low'),
        AgentOption(id: 'medium', label: 'Medium'),
        AgentOption(id: 'high', label: 'High'),
      ],
      selected: null,
      onChanged: picked.add,
      width: 350,
    );
    expect(segmentedFinder(), findsOneWidget);
    await tester.tap(find.text('高'));
    await tester.pumpAndSettle();
    expect(picked, ['high']);
  });

  testWidgets('Codex 8 efforts wrap into readable pills, distinguish duplicates, and emit raw ids', (tester) async {
    final picked = <String?>[];
    await pumpPicker(
      tester,
      efforts: const [
        AgentOption(id: 'off', label: 'Off'),
        AgentOption(id: 'none', label: 'None'),
        AgentOption(id: 'minimal', label: 'Minimal'),
        AgentOption(id: 'low', label: 'Low'),
        AgentOption(id: 'medium', label: 'Medium'),
        AgentOption(id: 'high', label: 'High'),
        AgentOption(id: 'xhigh', label: '超高'),
        AgentOption(id: 'ultra', label: '超高'),
        AgentOption(id: 'persistent', label: 'persistent'),
      ],
      selected: 'low',
      onChanged: picked.add,
      width: 350,
      brightness: Brightness.dark,
    );
    expect(segmentedFinder(), findsNothing);
    expect(find.descendant(of: find.byType(AgentEffortPicker), matching: find.byType(FittedBox)), findsNothing);
    expect(find.text('不思考 (off)'), findsOneWidget);
    expect(find.text('不思考 (none)'), findsOneWidget);
    expect(find.text('超高 (xhigh)'), findsOneWidget);
    expect(find.text('超高 (ultra)'), findsOneWidget);
    expect(find.text('persistent'), findsOneWidget);

    // Wraps across more than one row instead of squeezing into one.
    final firstTop = tester.getRect(pillKey(null)).top;
    final persistentTop = tester.getRect(pillKey('persistent')).top;
    expect(persistentTop, greaterThan(firstTop));

    await tester.tap(pillKey('ultra'));
    await tester.tap(pillKey('none'));
    await tester.tap(pillKey('persistent'));
    await tester.tap(pillKey(null));
    await tester.tap(pillKey('low')); // already selected -> no-op
    await tester.pumpAndSettle();

    expect(picked, ['ultra', 'none', 'persistent', null]);
    expect(tester.takeException(), isNull);
  });

  testWidgets('narrow width or large font scale switches short options to wrapping pills', (tester) async {
    final efforts = const [
      AgentOption(id: 'low', label: 'Low'),
      AgentOption(id: 'medium', label: 'Medium'),
      AgentOption(id: 'high', label: 'High'),
      AgentOption(id: 'xhigh', label: 'Extra High'),
    ];
    await pumpPicker(tester, efforts: efforts, selected: 'low', onChanged: (_) {}, width: 350, textScale: 2.0);
    expect(segmentedFinder(), findsNothing);
    expect(tester.takeException(), isNull);

    await pumpPicker(tester, efforts: efforts, selected: 'low', onChanged: (_) {}, width: 220, textScale: 1.0);
    expect(segmentedFinder(), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('disabled wrap picker dims pills, disables semantics, and ignores taps', (tester) async {
    await pumpPicker(
      tester,
      efforts: const [
        AgentOption(id: 'off', label: 'Off'),
        AgentOption(id: 'minimal', label: 'Minimal'),
        AgentOption(id: 'low', label: 'Low'),
        AgentOption(id: 'medium', label: 'Medium'),
        AgentOption(id: 'high', label: 'High'),
        AgentOption(id: 'persistent', label: 'persistent'),
      ],
      selected: 'high',
      includeDefault: false,
      onChanged: null,
      width: 350,
    );
    expect(pillKey(null), findsNothing);
    expect(
      tester
          .widget<Opacity>(find.descendant(of: find.byType(AgentEffortPicker), matching: find.byType(Opacity)))
          .opacity,
      0.5,
    );
    expect(tester.getSemantics(pillKey('low')).getSemanticsData().flagsCollection.isEnabled, ui.Tristate.isFalse);
    await tester.tap(pillKey('low'));
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
  });
}
