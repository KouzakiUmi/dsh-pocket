// The left-swipe 快捷入口 on Android: the destinations come from the native
// action panel, and Dart still opens what a row stands for.
//
//   flutter test test/shell/quick_panel_native_test.dart

import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/quick_panel_state.dart';
import 'package:dsh_app/ui/shell/drawer/drawer_destination.dart';
import 'package:dsh_app/ui/shell/quick_panel.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

/// One native panel the page created, by its channel.
class _Panel {
  _Panel(this.channel);

  final MethodChannel channel;
  Map? model;

  List<Map> rows(int group) => ((model!['groups'] as List)[group]['rows'] as List).cast<Map>();
}

/// Only Android platform view creation and picks are emulated.
class _Panels {
  _Panels(WidgetTester tester) : messenger = tester.binding.defaultBinaryMessenger {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      if (!answer) return Completer<int>().future;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/action_panel');
      final channel = MethodChannel('dsh/native/action_panel/${args['id']}');
      final panel = _Panel(channel);
      all.add(panel);
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        panel.model = render.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final TestDefaultBinaryMessenger messenger;
  final all = <_Panel>[];
  bool answer = true;
  _Panel get last => all.last;

  Future<void> pick(WidgetTester tester, _Panel panel, int group, int index, {int? revision}) async {
    await messenger.handlePlatformMessage(
      panel.channel.name,
      panel.channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': revision ?? panel.model!['revision'], 'group': group, 'index': index}),
      ),
      (_) {},
    );
    await tester.pump();
  }
}

Future<void> _pump(WidgetTester tester, String os, List<DrawerDestination> opened) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Scaffold(
        body: QuickPanel(motion: const AlwaysStoppedAnimation<double>(1), onOpen: opened.add),
      ),
      overrides: [operatingSystemProvider.overrideWithValue(os)],
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('the destinations come from the native panel and a pick opens its page', (tester) async {
    final panels = _Panels(tester);
    final opened = <DrawerDestination>[];
    await _pump(tester, 'android', opened);

    expect(panels.all, hasLength(1));
    final panel = panels.last;
    expect(panel.model!['busy'], isFalse);
    final rows = panel.rows(0);
    expect(rows, hasLength(QuickPanelPrefs.defaultItems.length));
    for (final row in rows) {
      expect(row['label'], isA<String>());
      expect(row['icon'], isA<int>());
      expect(row['enabled'], isTrue);
      expect(row['danger'], isFalse);
    }

    await panels.pick(tester, panel, 0, 0);
    expect(opened, [QuickPanelPrefs.defaultItems.first]);
  });

  testWidgets('picks repeat while the panel stays mounted; stale and out-of-range ones are inert', (tester) async {
    final panels = _Panels(tester);
    final opened = <DrawerDestination>[];
    await _pump(tester, 'android', opened);

    final panel = panels.last;
    final revision = panel.model!['revision'] as int;
    for (final call in [
      () => panels.pick(tester, panel, 0, 0, revision: revision - 1),
      () => panels.pick(tester, panel, -1, 0),
      () => panels.pick(tester, panel, 1, 0),
      () => panels.pick(tester, panel, 0, -1),
      () => panels.pick(tester, panel, 0, 99),
    ]) {
      await call();
    }
    expect(opened, isEmpty);

    await panels.pick(tester, panel, 0, 0);
    await panels.pick(tester, panel, 0, 1);
    expect(opened, [QuickPanelPrefs.defaultItems[0], QuickPanelPrefs.defaultItems[1]]);
  });

  testWidgets('another OS keeps the Flutter rows', (tester) async {
    final panels = _Panels(tester);
    await _pump(tester, 'ios', <DrawerDestination>[]);

    expect(panels.all, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(ValueKey('quick-panel-${QuickPanelPrefs.defaultItems.first.name}')), findsOneWidget);
  });

  testWidgets('a view that never arrives offers Retry only, and a pick opens once it renders', (tester) async {
    final panels = _Panels(tester)..answer = false;
    final opened = <DrawerDestination>[];
    await _pump(tester, 'android', opened);

    // The creation deadline passes with no view: Retry, and no Cancel, because
    // the panel is not a route and a Cancel would pop the chat behind it.
    await tester.pump(const Duration(seconds: 5));
    expect(find.byKey(const ValueKey('native-quick-panel-retry')), findsOneWidget);
    expect(find.byType(TextButton), findsNothing);
    expect(panels.all, isEmpty);
    expect(opened, isEmpty);

    panels.answer = true;
    await tester.tap(find.byKey(const ValueKey('native-quick-panel-retry')));
    await tester.pumpAndSettle();
    expect(panels.all, hasLength(1));

    await panels.pick(tester, panels.last, 0, 0);
    expect(opened, [QuickPanelPrefs.defaultItems.first]);
  });
}
