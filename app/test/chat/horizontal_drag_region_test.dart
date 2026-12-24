import 'package:dsh_app/ui/chat/horizontal_drag_region.dart';
import 'package:dsh_app/ui/shell/drawer_drag.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

void main() {
  Future<void> pumpDrawer(
    WidgetTester tester, {
    required bool open,
    required Widget content,
    required VoidCallback onStart,
  }) async {
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            width: 400,
            height: 300,
            child: RawGestureDetector(
              behavior: HitTestBehavior.deferToChild,
              gestures: {
                DrawerDragRecognizer: GestureRecognizerFactoryWithHandlers<DrawerDragRecognizer>(
                  () => DrawerDragRecognizer(isOpen: () => open, onStart: onStart, onDelta: (_) {}, onEnd: (_) {}),
                  (_) {},
                ),
              },
              child: Stack(
                children: [
                  const SizedBox.expand(child: ColoredBox(color: Colors.transparent)),
                  Positioned(left: 20, top: 20, width: 200, height: 200, child: content),
                ],
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pump();
  }

  Future<void> drag(WidgetTester tester, Offset start, Offset delta) async {
    final gesture = await tester.startGesture(start);
    for (var i = 1; i <= 8; i++) {
      await gesture.moveBy(Offset(delta.dx * i / 8, delta.dy * i / 8));
      await tester.pump();
    }
    await gesture.up();
    await tester.pump();
  }

  testWidgets('closed drawer yields both horizontal directions and taps inside a content region', (tester) async {
    var drawerStarts = 0;
    var contentDrags = 0;
    var taps = 0;
    await pumpDrawer(
      tester,
      open: false,
      onStart: () => drawerStarts++,
      content: HorizontalDragRegion(
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: () => taps++,
          onHorizontalDragStart: (_) => contentDrags++,
          child: const SizedBox.expand(),
        ),
      ),
    );

    await tester.tapAt(const Offset(100, 100));
    await tester.pump();
    expect(taps, 1);
    expect(drawerStarts, 0);

    await drag(tester, const Offset(100, 100), const Offset(60, 0));
    await drag(tester, const Offset(100, 100), const Offset(-60, 0));
    expect(contentDrags, 2);
    expect(drawerStarts, 0);
  });

  testWidgets('closed drawer keeps its opening swipe outside content regions', (tester) async {
    var drawerStarts = 0;
    await pumpDrawer(
      tester,
      open: false,
      onStart: () => drawerStarts++,
      content: HorizontalDragRegion(child: const SizedBox.expand()),
    );
    await drag(tester, const Offset(320, 100), const Offset(60, 0));
    expect(drawerStarts, 1);
  });

  testWidgets('open drawer keeps its reverse swipe even inside a content region', (tester) async {
    var drawerStarts = 0;
    await pumpDrawer(
      tester,
      open: true,
      onStart: () => drawerStarts++,
      content: HorizontalDragRegion(child: const SizedBox.expand()),
    );
    await drag(tester, const Offset(100, 100), const Offset(-60, 0));
    expect(drawerStarts, 1);
  });

  testWidgets('a region on a covered route does not ghost-hit the current page', (tester) async {
    final contentKey = GlobalKey();
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: HorizontalDragRegion(child: SizedBox(key: contentKey, width: 200, height: 200)),
        ),
      ),
    );
    final position = tester.getCenter(find.byKey(contentKey));
    expect(isInHorizontalDragRegion(position), isTrue);

    Navigator.of(tester.element(find.byKey(contentKey)))
        .push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: SizedBox.expand())));
    await tester.pumpAndSettle();
    expect(isInHorizontalDragRegion(position), isFalse);
  });
}
