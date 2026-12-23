import 'dart:ui' as ui;

import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/widgets/disclosure_column.dart';
import 'package:dsh_app/ui/chat/widgets/stream_row.dart';
import 'package:dsh_app/ui/chat/widgets/tool_row.dart';
import 'package:dsh_app/ui/chat/widgets/turn_process.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';
import 'support/sample_chat.dart';

const _backdrop = Color(0xff88ccdd);

Future<Color?> _pixel(WidgetTester tester, GlobalKey key, int x, int y) => tester.runAsync(() async {
  final boundary = key.currentContext!.findRenderObject()! as RenderRepaintBoundary;
  final image = await boundary.toImage(pixelRatio: 1);
  try {
    final bytes = (await image.toByteData(format: ui.ImageByteFormat.rawRgba))!;
    final i = 4 * (y * image.width + x);
    return Color.fromARGB(bytes.getUint8(i + 3), bytes.getUint8(i), bytes.getUint8(i + 1), bytes.getUint8(i + 2));
  } finally {
    image.dispose();
  }
});

void main() {
  setUpAll(loadTestFonts);

  for (final brightness in Brightness.values) {
    testWidgets('a long command result pins without replacing the chat background: $brightness', (tester) async {
      final controller = ScrollController();
      addTearDown(controller.dispose);
      final key = GlobalKey();
      final theme = testTheme(brightness);
      final surface = brightness == Brightness.dark ? Colors.black : Colors.white;
      Future<void> show(ToolStatus status) async {
        await tester.pumpWidget(
          testApp(
            Scaffold(
              body: Theme(
                data: theme.copyWith(colorScheme: theme.colorScheme.copyWith(surface: surface)),
                child: SizedBox(
                  width: 360,
                  height: 200,
                  child: RepaintBoundary(
                    key: key,
                    child: ColoredBox(
                      color: _backdrop,
                      child: SingleChildScrollView(
                        controller: controller,
                        padding: const EdgeInsets.symmetric(horizontal: 16),
                        child: ToolRow(
                          item: tool(
                            'command',
                            'bash',
                            {'command': 'pwd'},
                            status: status,
                            result: status == ToolStatus.running ? '' : 'result\n' * 50,
                          ),
                          onRespond: (_, _) async {},
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
            brightness: brightness,
          ),
        );
        await pumpFrames(tester);
      }

      await show(ToolStatus.running);
      await tester.tap(find.byType(StreamRowFrame));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      expect(await _pixel(tester, key, 230, 12), _backdrop);
      await show(ToolStatus.succeeded);
      expect(controller.position.maxScrollExtent, greaterThan(40));
      controller.jumpTo(40);
      await tester.pump();
      expect(tester.getTopLeft(find.byType(StreamRowFrame)).dy, 0);
      expect(await _pixel(tester, key, 230, 12), _backdrop);
      expect(await _pixel(tester, key, 230, 60), isNot(_backdrop));
      controller.jumpTo(0);
      await tester.pump();
      expect(await _pixel(tester, key, 230, 12), _backdrop);
      await tester.tap(find.byType(StreamRowFrame));
      await tester.pumpAndSettle();
      expect(find.byType(ToolDetail), findsNothing);
    });
  }

  testWidgets('only the body is clipped: the pinned action and next row remain reachable', (tester) async {
    final controller = ScrollController();
    addTearDown(controller.dispose);
    final key = GlobalKey();
    var taps = 0;
    await tester.pumpWidget(
      MaterialApp(
        home: RepaintBoundary(
          key: key,
          child: ColoredBox(
            color: _backdrop,
            child: SingleChildScrollView(
              controller: controller,
              child: Column(
                children: [
                  DisclosureColumn(
                    expanded: true,
                    children: [
                      GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () => taps++,
                        child: const SizedBox(height: 32),
                      ),
                      const RepaintBoundary(
                        child: ColoredBox(color: Colors.red, child: SizedBox(height: 120)),
                      ),
                    ],
                  ),
                  const ColoredBox(
                    color: Colors.green,
                    child: SizedBox(height: 800, width: double.infinity),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
    controller.jumpTo(44);
    await tester.pump();
    expect(await _pixel(tester, key, 10, 10), _backdrop);
    expect((await _pixel(tester, key, 10, 32))?.toARGB32(), Colors.red.toARGB32());
    await tester.tapAt(const Offset(10, 10));
    expect(taps, 1);
    controller.jumpTo(140);
    await tester.pump();
    expect(await _pixel(tester, key, 10, 10), _backdrop);
    expect((await _pixel(tester, key, 10, 12))?.toARGB32(), Colors.green.toARGB32());
    controller.jumpTo(0);
    await tester.pump();
    expect((await _pixel(tester, key, 10, 32))?.toARGB32(), Colors.red.toARGB32());
  });

  // 待 CI 验证: long expanded turns keep their collapse control on screen.
  testWidgets('an expanded TurnProcess keeps its summary header pinned for re-collapse', (tester) async {
    final controller = ScrollController();
    addTearDown(controller.dispose);
    final trace = TurnTrace(
      turn: 1,
      startSeq: 1,
      start: DateTime(2026),
      endSeq: 9,
      end: DateTime(2026),
      endReason: const TurnEndReason('completed'),
      spans: const [],
    );
    final row = TurnProcessRow(
      trace,
      [
        ToolCallRow(tool('c1', 'bash', {'command': 'echo hi'}, result: 'out\n' * 60)),
      ],
      toolCalls: 1,
      messages: 0,
    );
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            height: 220,
            child: SingleChildScrollView(
              controller: controller,
              child: TurnProcess(
                row: row,
                buildRow: (child) => switch (child) {
                  ToolCallRow(:final item) => ToolRow(item: item, onRespond: (_, _) async {}),
                  _ => const SizedBox.shrink(),
                },
                gapBefore: (_, _) => 0,
              ),
            ),
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    await tester.tap(find.byType(StreamRowFrame).first);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    // Expanding the turn only reveals collapsed ToolRows; open the tool output
    // so the body is taller than the 220px viewport and actually scrolls.
    await tester.ensureVisible(find.byType(StreamRowFrame).at(1));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(StreamRowFrame).at(1));
    await tester.pump();
    await tester.pumpAndSettle();
    expect(controller.position.maxScrollExtent, greaterThan(40));
    controller.jumpTo(60);
    await tester.pump();
    expect(controller.position.pixels, 60);
    expect(tester.getTopLeft(find.byType(StreamRowFrame).first).dy, 0);
    await tester.tap(find.byType(StreamRowFrame).first);
    await tester.pumpAndSettle();
    expect(find.byType(ToolRow), findsNothing);
  });

  testWidgets('an expanded ToolGroup keeps its header pinned for re-collapse', (tester) async {
    final controller = ScrollController();
    addTearDown(controller.dispose);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            height: 220,
            child: SingleChildScrollView(
              controller: controller,
              child: ToolGroup(
                tools: [
                  tool('a', 'bash', {'command': 'one'}, result: 'one\n' * 30),
                  tool('b', 'read', {'file_path': 'a'}, result: 'two\n' * 30),
                  tool('c', 'bash', {'command': 'three'}, result: 'three\n' * 30),
                ],
                onRespond: (_, _) async {},
              ),
            ),
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    await tester.tap(find.byType(StreamRowFrame).first);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    // Group headers expand to collapsed ToolRows by default; expand one result
    // so the group overflows the 220px viewport before testing the pinned header.
    await tester.ensureVisible(find.byType(StreamRowFrame).at(1));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(StreamRowFrame).at(1));
    await tester.pump();
    await tester.pumpAndSettle();
    expect(controller.position.maxScrollExtent, greaterThan(40));
    controller.jumpTo(60);
    await tester.pump();
    expect(controller.position.pixels, 60);
    expect(tester.getTopLeft(find.byType(StreamRowFrame).first).dy, 0);
    await tester.tap(find.byType(StreamRowFrame).first);
    await tester.pumpAndSettle();
    expect(find.byType(ToolRow), findsNothing);
  });
}
