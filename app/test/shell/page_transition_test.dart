// The app-wide push transition: the new page slides in from the right while
// the one underneath drifts left; the back gesture (in-app edge swipe or
// Android's predictive back) moves the page with the finger and either pops it
// or settles it back.
//
//   flutter test test/shell/page_transition_test.dart

import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/foundation.dart' show defaultTargetPlatform;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

Widget _app() => MaterialApp(
  theme: buildLightTheme(),
  home: Builder(
    builder: (context) => Scaffold(
      body: Center(
        child: TextButton(
          onPressed: () => Navigator.of(context).push(
            MaterialPageRoute<void>(
              builder: (_) => const Scaffold(body: Center(child: Text('page b'))),
            ),
          ),
          child: const Text('push'),
        ),
      ),
    ),
  ),
);

Future<void> _push(WidgetTester tester) async {
  await tester.pumpWidget(_app());
  await tester.tap(find.text('push'));
  await tester.pumpAndSettle();
  expect(find.text('page b'), findsOneWidget);
}

Future<void> _backGesture(WidgetTester tester, String method, [Map<String, dynamic>? args]) async {
  final message = const StandardMethodCodec().encodeMethodCall(MethodCall(method, args));
  await tester.binding.defaultBinaryMessenger.handlePlatformMessage('flutter/backgesture', message, (_) {});
}

void main() {
  testWidgets('push: the new page comes from the right, the old one drifts left', (tester) async {
    await tester.pumpWidget(_app());
    final width = tester.getSize(find.byType(MaterialApp)).width;
    final pushStart = tester.getCenter(find.text('push')).dx;
    await tester.tap(find.text('push'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 60));
    final incoming = tester.getCenter(find.text('page b')).dx;
    final outgoing = tester.getCenter(find.text('push')).dx;
    expect(incoming, greaterThan(width / 2), reason: 'still on its way in from the right');
    expect(outgoing, lessThan(pushStart), reason: 'the page underneath moves left');
    await tester.pumpAndSettle();
    expect(tester.getCenter(find.text('page b')).dx, closeTo(width / 2, 0.01));
  });

  testWidgets('an edge swipe past the middle pops the page', (tester) async {
    await _push(tester);
    final width = tester.getSize(find.byType(MaterialApp)).width;
    final gesture = await tester.startGesture(const Offset(6, 300));
    for (var x = 0; x < 24; x++) {
      await gesture.moveBy(Offset(width * 0.7 / 24, 0));
      await tester.pump(const Duration(milliseconds: 16));
    }
    // Mid-gesture the page follows the finger.
    expect(tester.getTopLeft(find.byType(Scaffold).last).dx, greaterThan(width * 0.5));
    await tester.pump(const Duration(milliseconds: 400));
    await gesture.up();
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsNothing);
    expect(find.text('push'), findsOneWidget);
  });

  testWidgets('a short, slow edge swipe settles the page back', (tester) async {
    await _push(tester);
    final gesture = await tester.startGesture(const Offset(6, 300));
    for (var x = 0; x < 10; x++) {
      await gesture.moveBy(const Offset(8, 0));
      await tester.pump(const Duration(milliseconds: 16));
    }
    await tester.pump(const Duration(milliseconds: 400));
    await gesture.up();
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget);
    expect(tester.getTopLeft(find.byType(Scaffold).last).dx, closeTo(0, 0.01));
  });

  testWidgets('Android fallback returns from either physical edge in both text directions and all animation tiers', (
    tester,
  ) async {
    for (final tier in [(false, false), (false, true), (true, false)]) {
      for (final direction in TextDirection.values) {
        for (final fromRight in [false, true]) {
          await tester.pumpWidget(
            MaterialApp(
              theme: buildLightTheme(instantPages: tier.$1, fluid: tier.$2),
              builder: (context, child) => Directionality(textDirection: direction, child: child!),
              home: Builder(
                builder: (context) => TextButton(
                  onPressed: () => Navigator.of(context).push(
                    MaterialPageRoute<void>(builder: (_) => const Text('next')),
                  ),
                  child: const Text('open'),
                ),
              ),
            ),
          );
          await tester.tap(find.text('open'));
          await tester.pumpAndSettle();
          final width = tester.getSize(find.byType(MaterialApp)).width;
          final finger = await tester.startGesture(Offset(fromRight ? width - 4 : 4, 200));
          final step = width * (fromRight ? -0.6 : 0.6) / 12;
          for (var i = 0; i < 12; i++) {
            await finger.moveBy(Offset(step, 0));
            await tester.pump(const Duration(milliseconds: 16));
          }
          await finger.up();
          await tester.pumpAndSettle();
          expect(find.text('next'), findsNothing, reason: '$tier / $direction / right=$fromRight');
        }
      }
    }
  });

  testWidgets('an iOS page keeps its trailing edge, and the middle stays with the page on either platform', (
    tester,
  ) async {
    await _push(tester);
    final width = tester.getSize(find.byType(MaterialApp)).width;
    await tester.dragFrom(Offset(width / 2, 300), Offset(-width * 0.4, 0));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget);
    if (defaultTargetPlatform == TargetPlatform.iOS) {
      await tester.dragFrom(Offset(width - 2, 300), Offset(-width * 0.7, 0));
      await tester.pumpAndSettle();
      expect(find.text('page b'), findsOneWidget);
    }
  }, variant: TargetPlatformVariant({TargetPlatform.android, TargetPlatform.iOS}));

  testWidgets('a horizontal control in the fallback strip keeps its drag', (tester) async {
    var value = 0.5;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildLightTheme(),
        home: Builder(
          builder: (context) => TextButton(
            onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(
              builder: (_) => Scaffold(body: Center(child: Slider(value: value, onChanged: (v) => value = v))),
            )),
            child: const Text('open'),
          ),
        ),
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    final slider = tester.getRect(find.byType(Slider));
    await tester.dragFrom(Offset(slider.right - 3, slider.center.dy), Offset(-slider.width * 0.75, 0));
    await tester.pumpAndSettle();
    expect(find.byType(Slider), findsOneWidget);
    expect(value, lessThan(0.4));
  });

  testWidgets('Android lets the system own its reserved edge until the platform commits', (tester) async {
    tester.view.systemGestureInsets = const FakeViewPadding(right: 30);
    addTearDown(tester.view.resetSystemGestureInsets);
    await _push(tester);
    final width = tester.getSize(find.byType(MaterialApp)).width;
    await tester.dragFrom(Offset(width - 2, 300), Offset(-width * 0.7, 0));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget);
    await _backGesture(tester, 'startBackGesture', {
      'touchOffset': <double>[width - 2, 300], 'progress': 0.0, 'swipeEdge': 1,
    });
    await _backGesture(tester, 'commitBackGesture');
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsNothing);
  });

  double pageLeft(WidgetTester tester) => tester.getTopLeft(find.byType(Scaffold).last).dx;

  /// Swipes from the edge [distance] across at [speed] px/s, and lets go.
  Future<void> swipe(WidgetTester tester, double distance, double speed) async {
    var time = Duration.zero;
    final step = Duration(microseconds: (distance / 24 / speed * 1e6).round());
    final gesture = await tester.startGesture(const Offset(6, 300));
    for (var x = 0; x < 24; x++) {
      time += step;
      await gesture.moveBy(Offset(distance / 24, 0), timeStamp: time);
      await tester.pump(step);
    }
    await gesture.up(timeStamp: time);
  }

  testWidgets('a fling leaves at the finger\'s speed, a slow release from a standstill', (tester) async {
    await _push(tester);
    await swipe(tester, 200, 1600);
    await tester.pump();
    var from = pageLeft(tester);
    await tester.pump(const Duration(milliseconds: 16));
    expect(pageLeft(tester) - from, greaterThan(16), reason: '1600 px/s is 25 px a frame');
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsNothing);

    await tester.tap(find.text('push'));
    await tester.pumpAndSettle();
    await swipe(tester, 500, 500);
    await tester.pump(const Duration(milliseconds: 200));
    await tester.pump();
    from = pageLeft(tester);
    await tester.pump(const Duration(milliseconds: 16));
    expect(pageLeft(tester) - from, lessThan(16));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsNothing);
  });

  testWidgets('a flick back lands on the page\'s place, with no hard stop', (tester) async {
    await _push(tester);
    final gesture = await tester.startGesture(const Offset(6, 300));
    var time = Duration.zero;
    for (var x = 0; x < 10; x++) {
      time += const Duration(milliseconds: 40);
      await gesture.moveBy(const Offset(10, 0), timeStamp: time);
      await tester.pump(const Duration(milliseconds: 40));
    }
    for (var x = 0; x < 8; x++) {
      time += const Duration(milliseconds: 4);
      await gesture.moveBy(const Offset(-4, 0), timeStamp: time);
    }
    await gesture.up(timeStamp: time);
    await tester.pump();
    var last = pageLeft(tester);
    var step = double.infinity;
    expect(last, greaterThan(0));
    while (last > 0) {
      await tester.pump(const Duration(milliseconds: 16));
      final now = pageLeft(tester);
      expect(now, greaterThanOrEqualTo(0));
      expect(last - now, lessThanOrEqualTo(step + 1), reason: 'slower every frame, all the way in');
      step = last - now;
      last = now;
    }
    await tester.pumpAndSettle();
    expect(pageLeft(tester), 0);
  });

  testWidgets('remove animations: a release lands within the frame', (tester) async {
    tester.platformDispatcher.accessibilityFeaturesTestValue = const FakeAccessibilityFeatures(disableAnimations: true);
    addTearDown(tester.platformDispatcher.clearAccessibilityFeaturesTestValue);
    await _push(tester);
    await swipe(tester, 80, 100);
    await tester.pump();
    expect(pageLeft(tester), 0);
    await swipe(tester, 300, 1600);
    await tester.pump();
    expect(find.text('page b'), findsNothing);
  });

  testWidgets('Android predictive back drives the same transition', (tester) async {
    await _push(tester);
    final width = tester.getSize(find.byType(MaterialApp)).width;
    await _backGesture(tester, 'startBackGesture', {
      'touchOffset': <double>[5.0, 300.0],
      'progress': 0.0,
      'swipeEdge': 0,
    });
    await tester.pump();
    await _backGesture(tester, 'updateBackGestureProgress', {'x': 200.0, 'y': 300.0, 'progress': 0.5, 'swipeEdge': 0});
    await tester.pump();
    // Linear while the finger is down: half way along, half way across.
    expect(tester.getTopLeft(find.byType(Scaffold).last).dx, closeTo(width / 2, 1));
    await _backGesture(tester, 'commitBackGesture');
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsNothing);
  });

  testWidgets('an external pop during edge-swipe cancellation releases the home page', (tester) async {
    await _push(tester);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator));
    final gesture = await tester.startGesture(const Offset(6, 300));
    await gesture.moveBy(const Offset(40, 0));
    await gesture.moveBy(const Offset(80, 0));
    await tester.pump();
    expect(navigator.userGestureInProgress, isTrue);

    await gesture.cancel();
    await tester.pump(const Duration(milliseconds: 16));
    expect(navigator.userGestureInProgress, isTrue, reason: 'the cancelled swipe is still settling');
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();

    expect(find.text('page b'), findsNothing);
    expect(navigator.userGestureInProgress, isFalse);
    await tester.tap(find.text('push'));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget, reason: 'the home page accepts touch again');
  });

  testWidgets('removing a route during an edge swipe releases the home page', (tester) async {
    await _push(tester);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator));
    final route = ModalRoute.of(tester.element(find.text('page b')))!;
    final gesture = await tester.startGesture(const Offset(6, 300));
    await gesture.moveBy(const Offset(40, 0));
    await gesture.moveBy(const Offset(80, 0));
    await tester.pump();
    expect(navigator.userGestureInProgress, isTrue);

    navigator.removeRoute(route);
    await tester.pumpAndSettle();
    await gesture.up();

    expect(find.text('page b'), findsNothing);
    expect(navigator.userGestureInProgress, isFalse);
    await tester.tap(find.text('push'));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget, reason: 'the home page accepts touch again');
  });

  testWidgets('removing a route during predictive back releases the home page', (tester) async {
    await _push(tester);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator));
    final route = ModalRoute.of(tester.element(find.text('page b')))!;
    await _backGesture(tester, 'startBackGesture', {
      'touchOffset': <double>[5.0, 300.0],
      'progress': 0.0,
      'swipeEdge': 0,
    });
    await _backGesture(tester, 'updateBackGestureProgress', {'progress': 0.3, 'swipeEdge': 0});
    await tester.pump();
    expect(navigator.userGestureInProgress, isTrue);

    navigator.removeRoute(route);
    await tester.pumpAndSettle();
    await _backGesture(tester, 'cancelBackGesture');

    expect(find.text('page b'), findsNothing);
    expect(navigator.userGestureInProgress, isFalse);
    await tester.tap(find.text('push'));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget, reason: 'the home page accepts touch again');
  });

  testWidgets('predictive cancellation finishes its gesture before a later pop', (tester) async {
    await _push(tester);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator));
    await _backGesture(tester, 'startBackGesture', {
      'touchOffset': <double>[5.0, 300.0],
      'progress': 0.0,
      'swipeEdge': 0,
    });
    await _backGesture(tester, 'updateBackGestureProgress', {'progress': 0.3, 'swipeEdge': 0});
    await _backGesture(tester, 'cancelBackGesture');
    await tester.pumpAndSettle();
    expect(navigator.userGestureInProgress, isFalse);
    expect(find.text('page b'), findsOneWidget);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(navigator.userGestureInProgress, isFalse);
    await tester.tap(find.text('push'));
    await tester.pumpAndSettle();
    expect(find.text('page b'), findsOneWidget);
  });

  testWidgets('disposing the navigator during a settling swipe is safe', (tester) async {
    await _push(tester);
    final gesture = await tester.startGesture(const Offset(6, 300));
    await gesture.moveBy(const Offset(40, 0));
    await gesture.moveBy(const Offset(80, 0));
    await gesture.cancel();
    await tester.pump(const Duration(milliseconds: 16));
    expect(tester.state<NavigatorState>(find.byType(Navigator)).userGestureInProgress, isTrue);

    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
    expect(tester.takeException(), isNull);
  });
}
