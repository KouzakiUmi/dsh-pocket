import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/ui/hive/hive_map.dart';
import 'package:dsh_app/ui/hive/hive_motion.dart';
import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import 'hive_sample.dart';

Widget _host({
  required HiveModel model,
  Brightness brightness = Brightness.light,
  double width = 390,
  String? picked,
  bool disableAnimations = false,
  bool tickerEnabled = true,
}) {
  return MaterialApp(
    theme: testTheme(brightness),
    locale: const Locale('zh', 'CN'),
    supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    builder: (context, child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(disableAnimations: disableAnimations),
      child: child!,
    ),
    home: TickerMode(
      enabled: tickerEnabled,
      child: Scaffold(
        body: Center(
          child: SizedBox(
            width: width,
            child: HiveMap(model: model, height: 320, picked: picked),
          ),
        ),
      ),
    ),
  );
}

Future<void> _pumpFrames(WidgetTester tester, int count, {int stepMs = 30}) async {
  for (var i = 0; i < count; i++) {
    await tester.pump(Duration(milliseconds: stepMs));
  }
}

void main() {
  setUpAll(loadTestFonts);
  setUp(HiveMap.resetDebugCounters);

  testWidgets('caches hex path metrics, waiting glyph layouts, and skips steady mark rebuilds', (tester) async {
    final model = HiveModel.of(hiveSample());
    final busyCount = model.cells.values.where((c) => c.busy && !c.waiting).length;
    expect(busyCount, greaterThan(0));
    expect(model.cells.values.any((c) => c.waiting), isTrue);

    await tester.pumpWidget(_host(model: model));
    await _pumpFrames(tester, 4);

    expect(HiveMap.debugComputeMetricsCount, busyCount);
    expect(HiveMap.debugWaitingTextLayoutCount, 1);
    expect(SchedulerBinding.instance.transientCallbackCount, greaterThan(0));

    HiveMap.resetDebugCounters();
    await _pumpFrames(tester, 20);

    expect(HiveMap.debugComputeMetricsCount, 0, reason: 'steady busy frames reuse cached PathMetric');
    expect(HiveMap.debugWaitingTextLayoutCount, 0, reason: 'steady waiting frames reuse cached ? TextPainter');
    expect(HiveMap.debugMarkBuildCount, 0, reason: 'unrelated ticks must not rebuild stationary _Mark widgets');

    // Layout resize invalidates geometry cache and recomputes once per busy cell for the new layout.
    await tester.pumpWidget(_host(model: model, width: 540));
    await _pumpFrames(tester, 2);
    expect(HiveMap.debugComputeMetricsCount, busyCount);

    HiveMap.resetDebugCounters();
    await _pumpFrames(tester, 10);
    expect(HiveMap.debugComputeMetricsCount, 0);

    // Switching brightness re-renders the waiting ? glyph for the new theme and caches it again.
    await tester.pumpWidget(_host(model: model, width: 540, brightness: Brightness.dark));
    // MaterialApp interpolates the theme. Measure reuse only after its final
    // colour is painted, while the busy cell ticker is still running.
    await tester.pump(kThemeAnimationDuration);
    await tester.pump();
    expect(HiveMap.debugWaitingTextLayoutCount, greaterThanOrEqualTo(1));

    HiveMap.resetDebugCounters();
    await _pumpFrames(tester, 10);
    expect(HiveMap.debugWaitingTextLayoutCount, 0);
  });

  testWidgets('picking a cell fades only non-mate marks and stops rebuilding marks once settled', (tester) async {
    final model = HiveModel.of(hiveSample());
    final pickedId = model.cells.values.firstWhere((c) => c.busy && !c.waiting).id;
    await tester.pumpWidget(_host(model: model));
    await _pumpFrames(tester, 3);

    HiveMap.resetDebugCounters();
    await tester.pumpWidget(_host(model: model, picked: pickedId));
    await _pumpFrames(tester, 20, stepMs: 40);
    expect(HiveMap.debugMarkBuildCount, greaterThan(0));

    // After the 110ms opacity fade converges, ongoing busy/waiting ticks cause zero mark rebuilds.
    HiveMap.resetDebugCounters();
    await _pumpFrames(tester, 15, stepMs: 30);
    expect(HiveMap.debugMarkBuildCount, 0);
  });

  testWidgets('pauses ticker when animations are disabled (even with picked) and wakes cleanly on re-enable', (
    tester,
  ) async {
    final model = HiveModel.of(hiveSample());
    final pickedId = model.cells.values.firstWhere((c) => c.busy && !c.waiting).id;
    await tester.pumpWidget(_host(model: model, picked: pickedId, disableAnimations: true));
    await _pumpFrames(tester, 3);
    expect(SchedulerBinding.instance.transientCallbackCount, 0);

    // Re-enabling animations resumes ticker for busy/waiting/picked cells.
    await tester.pumpWidget(_host(model: model, picked: pickedId, disableAnimations: false));
    await _pumpFrames(tester, 2);
    expect(SchedulerBinding.instance.transientCallbackCount, greaterThan(0));

    // Covering / offstage TickerMode pauses ticks cleanly and unmounts without leaks.
    await tester.pumpWidget(_host(model: model, picked: pickedId, disableAnimations: false, tickerEnabled: false));
    await _pumpFrames(tester, 3);
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });

  test('HiveMotion scoped shownListenable notifies only when opacity actually changes and disposes cleanly', () {
    final motion = HiveMotion();
    var c1Notified = 0;
    var c3Notified = 0;
    motion.shownListenable('c1').addListener(() => c1Notified++);
    motion.shownListenable('c3').addListener(() => c3Notified++);

    motion.tick(16, const {'c1': 0.2, 'c3': 0.0}, null);
    expect(c1Notified, 0);
    expect(c3Notified, 0);

    // Picking c1 keeps c1 at 1.0 and fades non-mate c3 toward 0.32.
    motion.tick(32, const {'c1': 0.2, 'c3': 0.0}, const {'c1'});
    expect(c1Notified, 0);
    expect(c3Notified, 1);

    // Converge to steady 0.32 and confirm further ticks stay quiet.
    for (var i = 2; i < 60; i++) {
      motion.tick(16.0 * i, const {'c1': 0.2, 'c3': 0.0}, const {'c1'});
    }
    final settledCount = c3Notified;
    motion.tick(1000, const {'c1': 0.2, 'c3': 0.0}, const {'c1'});
    expect(c3Notified, settledCount);

    motion.dispose();
  });
}
