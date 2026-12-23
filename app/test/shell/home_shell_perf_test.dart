import 'package:dsh_app/desktop/platform.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/shell/home_shell.dart';
import 'package:dsh_app/ui/shell/quick_panel.dart';
import 'package:dsh_app/ui/shell/sessions_drawer.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart' show testTheme;
import '../desktop/support.dart' show desktopOverrides, useDesktop;
import 'golden_harness.dart';

void main() {
  testWidgets('HomeShell drawer and quick-panel swipes do not rebuild chatBuilder on frame 1', (tester) async {
    usePhoneSurface(tester);
    var chatBuilds = 0;
    VoidCallback? openDrawer;

    await tester.pumpWidget(
      goldenApp(
        home: HomeShell(
          chatBuilder: (open) {
            chatBuilds++;
            openDrawer = open;
            return const SizedBox.expand(child: Center(child: Text('chat-body')));
          },
        ),
        brightness: Brightness.light,
        overrides: [
          localRuntimeProvider.overrideWith(
            () => FakeRuntime(const LocalRuntimeState(loaded: true, status: runningStatus)),
          ),
          settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
          sessionsProvider.overrideWith(() => FakeSessions(sampleSessions())),
        ],
      ),
    );
    await tester.pump();
    expect(openDrawer, isNotNull);
    final initialBuilds = chatBuilds;

    // Opening the sessions drawer via callback crosses 0 -> >0 without rebuilding chatBuilder.
    openDrawer!();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 120));
    await tester.pumpAndSettle();
    expect(chatBuilds, initialBuilds);

    // Dragging the drawer closed crosses >0 -> 0 without rebuilding chatBuilder.
    await tester.drag(find.byType(HomeShell), const Offset(-260, 0));
    await tester.pumpAndSettle();
    expect(chatBuilds, initialBuilds);

    // Dragging left to pull open QuickPanel crosses 0 -> >0 without rebuilding chatBuilder.
    await tester.drag(find.byType(HomeShell), const Offset(-180, 0));
    await tester.pump();
    await tester.pumpAndSettle();
    expect(chatBuilds, initialBuilds);

    // Dragging right closes QuickPanel without rebuilding chatBuilder.
    await tester.drag(find.byType(HomeShell), const Offset(220, 0));
    await tester.pumpAndSettle();
    expect(chatBuilds, initialBuilds);
    expect(tester.takeException(), isNull);
  });

  testWidgets('HomeShell toggling AppMotion.fluid preserves chat child State identity', (tester) async {
    usePhoneSurface(tester);
    var inits = 0;
    var disposes = 0;
    final disableAnimations = ValueNotifier<bool>(false);
    addTearDown(disableAnimations.dispose);

    await tester.pumpWidget(
      ValueListenableBuilder<bool>(
        valueListenable: disableAnimations,
        builder: (context, disabled, _) => MediaQuery(
          data: MediaQueryData(size: const Size(390, 844), disableAnimations: disabled),
          child: goldenApp(
            home: HomeShell(
              chatBuilder: (_) => _StatefulChatProbe(onInit: () => inits++, onDispose: () => disposes++),
            ),
            brightness: Brightness.light,
            overrides: [
              localRuntimeProvider.overrideWith(
                () => FakeRuntime(const LocalRuntimeState(loaded: true, status: runningStatus)),
              ),
              settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
              sessionsProvider.overrideWith(() => FakeSessions(sampleSessions())),
            ],
          ),
        ),
      ),
    );
    await tester.pump();
    expect(inits, 1);
    expect(disposes, 0);

    // Toggle fluid motion off and back on: chat child State must never unmount.
    disableAnimations.value = true;
    await tester.pump();
    disableAnimations.value = false;
    await tester.pump();
    expect(inits, 1, reason: 'toggling motion mode must not unmount and recreate ChatScreen');
    expect(disposes, 0);
  });

  testWidgets('HomeShell on desktop does not rebuild chatBuilder during window resize', (tester) async {
    useDesktop(tester, const Size(1280, 800));
    var chatBuilds = 0;

    await tester.pumpWidget(
      ProviderScope(
        overrides: desktopOverrides(),
        child: MaterialApp(
          theme: testTheme(Brightness.light),
          locale: AppLocale.zhCN,
          supportedLocales: AppLocale.supported,
          localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
          home: HomeShell(
            chatBuilder: (_) {
              chatBuilds++;
              return const SizedBox.expand(child: Center(child: Text('desktop-chat')));
            },
          ),
        ),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(isDesktop, isTrue);
    final initialBuilds = chatBuilds;
    expect(initialBuilds, greaterThan(0));

    for (final size in const [Size(1180, 760), Size(1024, 700), Size(1440, 900), Size(960, 680)]) {
      tester.view.physicalSize = size;
      await tester.pump();
    }
    expect(chatBuilds, initialBuilds, reason: 'desktop window resize must not rebuild HomeShell or chatBuilder');
    expect(tester.takeException(), isNull);
  });

  testWidgets('HomeShell prewarms drawer offscreen on touch and restores Offstage on release', (tester) async {
    usePhoneSurface(tester);
    var chatInits = 0, chatDisposes = 0;
    VoidCallback? openDrawer;

    await tester.pumpWidget(
      goldenApp(
        home: HomeShell(
          chatBuilder: (open) {
            openDrawer = open;
            return _StatefulChatProbe(onInit: () => chatInits++, onDispose: () => chatDisposes++);
          },
        ),
        brightness: Brightness.light,
        overrides: [
          localRuntimeProvider.overrideWith(
            () => FakeRuntime(const LocalRuntimeState(loaded: true, status: runningStatus)),
          ),
          settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
          sessionsProvider.overrideWith(() => FakeSessions(sampleSessions())),
        ],
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    final drawerType = find.byType(SessionsDrawer);
    final mountedDrawer = find.byType(SessionsDrawer, skipOffstage: false);
    expect(drawerType, findsNothing, reason: 'idle closed drawer stays offstage and skipped by finders');
    expect(mountedDrawer, findsOneWidget, reason: 'drawer state stays mounted (maintainState)');
    bool tickerEnabled() => TickerMode.valuesOf(tester.element(mountedDrawer)).enabled;
    final drawerState = tester.state(mountedDrawer);
    bool hitsDrawer(Offset point) {
      final drawerRenders = <RenderObject>{};
      void collect(Element element) {
        final render = element.renderObject;
        if (render != null) drawerRenders.add(render);
        element.visitChildElements(collect);
      }

      collect(tester.element(mountedDrawer));
      return tester.hitTestOnBinding(point).path.any((entry) => drawerRenders.contains(entry.target));
    }

    expect(tickerEnabled(), isFalse);
    expect(
      find.ancestor(of: mountedDrawer, matching: find.byWidgetPredicate((w) => w is Offstage && w.offstage)),
      findsWidgets,
    );
    // Closed full-screen scrim and panel must not leak semantics or pointer events.
    // Visibility(maintainState: true) wraps the panel's IgnorePointer in Offstage,
    // so opt out of the predicate finder's default skipOffstage to see them.
    expect(
      find.ancestor(
        of: mountedDrawer,
        matching: find.byWidgetPredicate((w) => w is IgnorePointer && w.ignoring, skipOffstage: false),
      ),
      findsWidgets,
    );
    expect(
      find.ancestor(
        of: mountedDrawer,
        matching: find.byWidgetPredicate((w) => w is ExcludeSemantics && w.excluding, skipOffstage: false),
      ),
      findsWidgets,
    );
    expect(hitsDrawer(const Offset(10, 400)), isFalse, reason: 'closed offstage drawer receives no hit');

    // Finger touches the menu/left-edge zone: prewarm starts before progress > 0.
    final gesture = await tester.startGesture(const Offset(30, 140));
    await tester.pump();
    expect(drawerType, findsOneWidget, reason: 'prewarm unhides Offstage ahead of drag progress');
    final prewarmRect = tester.getRect(drawerType);
    expect(prewarmRect.right, lessThanOrEqualTo(0), reason: 'prewarmed drawer stays fully outside the viewport');
    expect(tickerEnabled(), isTrue, reason: 'drawer data/tickers warm before sliding in');
    expect(
      find.ancestor(of: mountedDrawer, matching: find.byWidgetPredicate((w) => w is IgnorePointer && w.ignoring)),
      findsWidgets,
      reason: 'prewarmed panel is not interactive',
    );
    expect(
      find.ancestor(of: mountedDrawer, matching: find.byWidgetPredicate((w) => w is ExcludeSemantics && w.excluding)),
      findsWidgets,
      reason: 'prewarmed panel is excluded from semantics',
    );
    expect(hitsDrawer(const Offset(10, 400)), isFalse, reason: 'prewarmed offscreen drawer still receives no hit');

    // Release without opening: returns to offstage, unticked, non-hit-test state.
    await gesture.up();
    await tester.pump();
    await tester.pump();
    expect(drawerType, findsNothing);
    expect(tickerEnabled(), isFalse);
    expect(tester.state(mountedDrawer), same(drawerState));

    // Quick consecutive open/cancel and open/close cycles keep chat and drawer State identity.
    for (var i = 0; i < 3; i++) {
      openDrawer!();
      await tester.pump(const Duration(milliseconds: 25));
      await tester.drag(find.byType(HomeShell), const Offset(-220, 0), warnIfMissed: false);
      await tester.pump(const Duration(milliseconds: 20));
    }
    await tester.pumpAndSettle();

    expect(drawerType, findsNothing);
    expect(tester.state(mountedDrawer), same(drawerState));
    expect(chatInits, 1);
    expect(chatDisposes, 0);
    expect(tester.takeException(), isNull);
    expect(openDrawer, isNotNull);
    // Closed QuickPanel overlay follows the same Offstage contract.
    expect(find.byType(QuickPanel), findsNothing);
    expect(tickerEnabled(), isFalse);
  });
}

class _StatefulChatProbe extends StatefulWidget {
  const _StatefulChatProbe({required this.onInit, required this.onDispose});
  final VoidCallback onInit;
  final VoidCallback onDispose;

  @override
  State<_StatefulChatProbe> createState() => _StatefulChatProbeState();
}

class _StatefulChatProbeState extends State<_StatefulChatProbe> {
  @override
  void initState() {
    super.initState();
    widget.onInit();
  }

  @override
  void dispose() {
    widget.onDispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => const SizedBox.expand();
}
