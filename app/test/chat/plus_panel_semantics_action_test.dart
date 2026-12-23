import 'dart:ui' as ui;

import 'package:dsh_app/plugins/native/native_model.dart';
import 'package:dsh_app/plugins/native/native_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/widgets/plus_panel.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

Future<void> _open(WidgetTester tester, ValueChanged<PlusChoice?> onChoice) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Builder(
        builder: (context) => Scaffold(
          body: TextButton(
            onPressed: () async => onChoice(await showPlusPanel(context, generate: true)),
            child: const Text('打开'),
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('打开'));
  await pumpFrames(tester);
}

void main() {
  setUpAll(loadTestFonts);

  for (final (label, source) in <(String, AttachSource?)>[
    ('相册', AttachSource.gallery),
    ('拍照', AttachSource.camera),
    ('文件', AttachSource.files),
    ('生成', null),
  ]) {
    testWidgets('$label semantic tap returns its choice and closes the panel', (tester) async {
      final handle = tester.ensureSemantics();
      try {
        PlusChoice? choice;
        await _open(tester, (value) => choice = value);
        final node = tester.getSemantics(find.widgetWithText(PlusTile, label));
        final data = node.getSemanticsData();
        expect(data.label, label);
        expect(data.flagsCollection.isButton, isTrue);
        expect(data.hasAction(ui.SemanticsAction.tap), isTrue);

        node.owner!.performAction(node.id, ui.SemanticsAction.tap);
        await pumpFrames(tester);
        expect(find.byType(PlusTile), findsNothing);
        if (source == null) {
          expect(choice, isA<GenerateChoice>());
        } else {
          expect(choice, isA<AttachChoice>().having((value) => value.source, 'source', source));
        }
      } finally {
        handle.dispose();
      }
    });
  }

  testWidgets('a physical tap still returns generation and closes the panel', (tester) async {
    final handle = tester.ensureSemantics();
    try {
      PlusChoice? choice;
      await _open(tester, (value) => choice = value);
      await tester.tap(find.widgetWithText(PlusTile, '生成'));
      await pumpFrames(tester);
      expect(find.byType(PlusTile), findsNothing);
      expect(choice, isA<GenerateChoice>());
    } finally {
      handle.dispose();
    }
  });

  testWidgets('non-Android 5 builtins wrap on 4 aligned columns and plugin tiles keep aligned rows and taps', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(390, 844);
    addTearDown(tester.view.reset);
    const tool = NativeAction(package: 'pkg.tool', surface: NativeSurface.composerTools, id: 't1', label: '插件工具');
    PlusChoice? picked;
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () async => picked = await showPlusPanel(context, generate: true, call: true),
              child: const Text('打开'),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue('linux'),
          nativeComposerToolsProvider.overrideWith((ref) => const [tool]),
        ],
      ),
    );
    await tester.tap(find.text('打开'));
    await pumpFrames(tester);
    expect(find.byType(PlusTile), findsNWidgets(6));

    final rects = [for (var i = 0; i < 6; i++) tester.getRect(find.byType(PlusTile).at(i))];
    // Row 0: 4 builtins; row 1: 1 builtin aligned to col 0; plugins keep their
    // own block below (top 16) on the same column widths.
    for (var i = 1; i < 4; i++) {
      expect(rects[i].top, closeTo(rects[0].top, 0.01));
      expect(rects[i].width, closeTo(rects[0].width, 0.01));
    }
    expect(rects[4].left, closeTo(rects[0].left, 0.01));
    expect(rects[4].top, greaterThan(rects[0].bottom));
    final plugin = find.widgetWithText(PlusTile, '插件工具');
    expect(plugin, findsOneWidget);
    final pluginRect = tester.getRect(plugin);
    expect(pluginRect.left, closeTo(rects[0].left, 0.01));
    expect(pluginRect.width, closeTo(rects[0].width, 0.01));
    expect(pluginRect.top, greaterThan(rects[4].bottom + 8));
    expect(find.byKey(const ValueKey('plus-plugin-tools')), findsOneWidget);
    await tester.tap(plugin);
    await pumpFrames(tester);
    expect(picked, isA<NativeToolChoice>().having((v) => v.action, 'action', tool));
    expect(tester.takeException(), isNull);
  });
}
