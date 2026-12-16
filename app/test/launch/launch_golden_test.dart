// Golden and geometry checks for the still launch mark, in both color schemes.
//
//   flutter test --update-goldens test/launch/launch_golden_test.dart

import 'dart:ui' as ui;

import 'package:dsh_app/launch/launch_state.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

void main() {
  for (final dark in [false, true]) {
    final mode = dark ? 'dark' : 'light';

    Future<LaunchController> handedOver(WidgetTester tester) async {
      usePhone(tester);
      final ui.Image icon = (await tester.runAsync(() => shippedIcon(320)))!;
      final c = LaunchController(
        snapshot: snapshotFor(icon: icon, dark: dark),
        channel: FakeLaunchChannel(),
      );
      await tester.pumpWidget(launchApp(c, brightness: dark ? Brightness.dark : Brightness.light));
      final handing = c.handOver(const Rect.fromLTWH(115, 342, 160, 160));
      await tester.pump();
      await tester.pump();
      await tester.pump();
      await handing;
      await tester.pump();
      return c;
    }

    Future<void> finish(WidgetTester tester, LaunchController c) async {
      c
        ..skip()
        ..ready();
      await tester.pump(const Duration(seconds: 1));
      await tester.pump(const Duration(seconds: 1));
    }

    testWidgets('hand-over frame ($mode)', (tester) async {
      final c = await handedOver(tester);
      await expectLater(find.byType(MaterialApp), matchesGoldenFile('goldens/launch_handover_$mode.png'));
      await finish(tester, c);
    });

    for (final ms in [120, 420, 780, 1120, 1480, 1800, 2080, 3050, 4300]) {
      testWidgets('the launch mark stays still at $ms ms ($mode)', (tester) async {
        final c = await handedOver(tester);
        final mark = find.byKey(const ValueKey('launch-icon'));
        final initial = rectOf(tester, mark);
        await tester.pump(Duration(milliseconds: ms));
        expect(rectOf(tester, mark), initial);
        expect(whaleCanvas, findsNothing);
        expect(c.holds, isFalse);
        await finish(tester, c);
      });
    }
  }
}
