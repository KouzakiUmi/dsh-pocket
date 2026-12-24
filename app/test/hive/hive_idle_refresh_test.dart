import 'package:dsh_app/state/agent_backend_state.dart' show agentNewChatCwdProvider;
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/hive/hive_page.dart';
import 'package:dsh_app/ui/hive/hive_timeline.dart';
import 'package:dsh_app/ui/hive/room_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import 'hive_sample.dart';

class _More extends Notifier<int> {
  @override
  int build() => 0;

  void tell() => state++;
}

final _more = NotifierProvider<_More, int>(_More.new);

class _Settings extends SettingsController {
  @override
  AppSettings build() => const AppSettings(loaded: true, hiveAcross: true);
}

Widget _app({
  required int Function() clock,
  Widget home = const HivePage(),
  List<HiveSource> Function(Ref)? sources,
  GlobalKey<NavigatorState>? navKey,
  ValueNotifier<bool>? tickerEnabled,
}) {
  final app = MaterialApp(
    navigatorKey: navKey,
    theme: testTheme(Brightness.light),
    locale: const Locale('zh', 'CN'),
    supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    home: home,
  );
  return ProviderScope(
    overrides: [
      hiveSourcesProvider.overrideWith(sources ?? (_) => hiveSample(more: 1)),
      settingsProvider.overrideWith(_Settings.new),
      hiveClockProvider.overrideWithValue(clock),
      agentNewChatCwdProvider.overrideWithValue('/work/dsh-app'),
    ],
    child: tickerEnabled == null
        ? app
        : ValueListenableBuilder<bool>(
            valueListenable: tickerEnabled,
            builder: (_, enabled, child) => TickerMode(enabled: enabled, child: child!),
            child: app,
          ),
  );
}

Future<void> _pumpSteps(WidgetTester tester, int milliseconds, {int step = 500}) async {
  for (var passed = 0; passed < milliseconds; passed += step) {
    await tester.pump(Duration(milliseconds: step));
  }
}

Future<void> _goBackground(WidgetTester tester, {bool pause = true}) async {
  tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
  await tester.pump();
  tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
  await tester.pump();
  if (pause) {
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();
  }
}

Future<void> _goForeground(WidgetTester tester, {bool fromPaused = true}) async {
  if (fromPaused) {
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    await tester.pump();
  }
  tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
  await tester.pump();
  tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
  await tester.pump();
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('HivePage pauses 5s clock when offstage or covered and refreshes immediately on return', (tester) async {
    usePhoneView(tester);
    var nowMs = hiveNow;
    var clockReads = 0;
    final tickerEnabled = ValueNotifier<bool>(true);
    addTearDown(tickerEnabled.dispose);
    final navKey = GlobalKey<NavigatorState>();

    await tester.pumpWidget(
      _app(
        navKey: navKey,
        tickerEnabled: tickerEnabled,
        clock: () {
          clockReads++;
          return nowMs;
        },
      ),
    );
    await _pumpSteps(tester, 400, step: 100);
    await tester.dragUntilVisible(find.text('登录重构'), find.byType(CustomScrollView).first, const Offset(0, -160));
    await _pumpSteps(tester, 300, step: 100);
    expect(find.text('刚刚'), findsWidgets);

    // Visible: 5s periodic clock ticks once after 5s.
    clockReads = 0;
    nowMs += 10000;
    await _pumpSteps(tester, 5000, step: 500);
    expect(clockReads, 1);
    expect(find.text('10 秒前'), findsWidgets);

    // Offstage (e.g. DesktopFrame switched away): no periodic rebuilds over 30s.
    tickerEnabled.value = false;
    await tester.pump();
    clockReads = 0;
    nowMs += 110 * 1000;
    await _pumpSteps(tester, 30000);
    expect(clockReads, 0);

    // Switching back immediately catches up with the current clock and resumes 5s ticks.
    tickerEnabled.value = true;
    await tester.pump();
    expect(clockReads, greaterThanOrEqualTo(1));
    expect(find.text('2 分钟前'), findsWidgets);

    clockReads = 0;
    await _pumpSteps(tester, 5000, step: 500);
    expect(clockReads, 1);

    // Covered by an opaque route (e.g. RoomPage / HiveOver): pauses once covered.
    navKey.currentState!.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
    await _pumpSteps(tester, 500, step: 100);
    clockReads = 0;
    nowMs += 180 * 1000;
    await _pumpSteps(tester, 30000);
    expect(clockReads, 0);

    // Popping back immediately catches up without waiting 5s.
    navKey.currentState!.pop();
    await _pumpSteps(tester, 500, step: 100);
    expect(clockReads, greaterThanOrEqualTo(1));
    expect(find.text('5 分钟前'), findsWidgets);
  });

  testWidgets('HivePage pauses clock in background and catches up immediately on resume', (tester) async {
    usePhoneView(tester);
    var nowMs = hiveNow;
    var clockReads = 0;

    await tester.pumpWidget(
      _app(
        clock: () {
          clockReads++;
          return nowMs;
        },
      ),
    );
    await _pumpSteps(tester, 400, step: 100);
    await tester.dragUntilVisible(find.text('登录重构'), find.byType(CustomScrollView).first, const Offset(0, -160));
    await _pumpSteps(tester, 300, step: 100);
    expect(find.text('刚刚'), findsWidgets);

    // Transient inactive state keeps visible updates alive; hidden/paused stops them.
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await tester.pump();
    clockReads = 0;
    await _pumpSteps(tester, 5000, step: 500);
    expect(clockReads, 1);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();

    clockReads = 0;
    nowMs += 120 * 1000;
    await _pumpSteps(tester, 30000);
    expect(clockReads, 0);

    // Resuming from background updates timestamps immediately and restarts 5s timer.
    await _goForeground(tester, fromPaused: true);
    expect(clockReads, 1);
    expect(find.text('2 分钟前'), findsWidgets);

    clockReads = 0;
    await _pumpSteps(tester, 5000, step: 500);
    expect(clockReads, 1);
  });

  testWidgets('HivePage skips 5s clock when quiet and enables it once activity arrives', (tester) async {
    usePhoneView(tester);
    var clockReads = 0;

    await tester.pumpWidget(
      _app(
        sources: (ref) => hiveSample(quiet: ref.watch(_more) == 0),
        clock: () {
          clockReads++;
          return hiveNow;
        },
      ),
    );
    await _pumpSteps(tester, 300, step: 100);
    clockReads = 0;

    await _pumpSteps(tester, 20000);
    expect(clockReads, 0);

    ProviderScope.containerOf(tester.element(find.byType(HivePage))).read(_more.notifier).tell();
    await _pumpSteps(tester, 300, step: 100);
    clockReads = 0;

    await _pumpSteps(tester, 5000, step: 500);
    expect(clockReads, 1);
  });

  testWidgets('HivePage pauses timeline replay in background and finishes it on resume', (tester) async {
    usePhoneView(tester);
    var clockReads = 0;
    var nowMs = hiveNow;

    await tester.pumpWidget(
      _app(
        sources: (_) => hiveSample(),
        clock: () {
          clockReads++;
          return nowMs;
        },
      ),
    );
    await _pumpSteps(tester, 300, step: 100);

    final bars = tester.getRect(find.byType(HiveTimeline));
    await tester.tapAt(Offset(110, bars.bottom - 20));
    await _pumpSteps(tester, 300, step: 100);
    expect(find.textContaining('回到现在'), findsOneWidget);

    await _goBackground(tester, pause: false);
    clockReads = 0;
    await _pumpSteps(tester, 30000);
    expect(clockReads, 0);

    nowMs += 30000;
    // Resumes replay from where it paused, then settles back to live.
    await _goForeground(tester, fromPaused: false);
    expect(clockReads, greaterThanOrEqualTo(1));
    expect(find.textContaining('回到现在'), findsOneWidget);

    await _pumpSteps(tester, 30000, step: 400);
    expect(find.textContaining('回到现在'), findsNothing);

    // Resume straight to live when the paused point is outside the timeline.
    await tester.tapAt(Offset(110, bars.bottom - 20));
    await tester.pump();
    expect(find.textContaining('回到现在'), findsOneWidget);
    await _goBackground(tester);
    nowMs += const Duration(hours: 2).inMilliseconds;
    await _goForeground(tester);
    expect(find.textContaining('回到现在'), findsNothing);
    clockReads = 0;
    await _pumpSteps(tester, 5000);
    expect(clockReads, 1);
  });

  testWidgets('RoomPage pauses 10s clock when covered or backgrounded, skips missing room, and refreshes on return', (
    tester,
  ) async {
    usePhoneView(tester);
    var nowMs = hiveNow;
    var clockReads = 0;
    final navKey = GlobalKey<NavigatorState>();

    await tester.pumpWidget(
      _app(
        navKey: navKey,
        home: const RoomPage(room: 'r1'),
        clock: () {
          clockReads++;
          return nowMs;
        },
      ),
    );
    await _pumpSteps(tester, 400, step: 100);
    expect(find.textContaining('刚刚'), findsWidgets);

    // Visible: 10s periodic clock ticks once.
    clockReads = 0;
    nowMs += 10 * 1000;
    await _pumpSteps(tester, 10000, step: 500);
    expect(clockReads, 1);
    expect(find.textContaining('10 秒前'), findsWidgets);

    // Covered by an opaque route: zero clock ticks over 40s.
    navKey.currentState!.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
    await _pumpSteps(tester, 500, step: 100);
    clockReads = 0;
    nowMs += 110 * 1000;
    await _pumpSteps(tester, 40000);
    expect(clockReads, 0);

    navKey.currentState!.pop();
    await _pumpSteps(tester, 500, step: 100);
    expect(clockReads, greaterThanOrEqualTo(1));
    expect(find.textContaining('2 分钟前'), findsWidgets);

    // Backgrounded (hidden): zero clock ticks over 40s, immediate catch-up on resume.
    await _goBackground(tester, pause: false);
    clockReads = 0;
    nowMs += 180 * 1000;
    await _pumpSteps(tester, 40000);
    expect(clockReads, 0);

    await _goForeground(tester, fromPaused: false);
    expect(clockReads, 1);
    expect(find.textContaining('5 分钟前'), findsWidgets);

    // Missing room does not run the 10s clock.
    await tester.pumpWidget(
      _app(
        sources: (_) => hiveSample(),
        home: const RoomPage(room: 'missing'),
        clock: () {
          clockReads++;
          return nowMs;
        },
      ),
    );
    await _pumpSteps(tester, 300, step: 100);
    clockReads = 0;
    await _pumpSteps(tester, 30000);
    expect(clockReads, 0);
  });
}
