// The terminal's menus on Android: real picks on the native action panel, the
// shell picker pushed from a row, and the picks that must not count.
//
//   flutter test test/terminal/terminal_actions_native_test.dart

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/common/sheet_navigator.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support.dart';

/// One native panel the page created, by its channel.
class _Panel {
  _Panel(this.channel);

  final MethodChannel channel;
  Map? model;

  List<Map> get groups => (model!['groups'] as List).cast<Map>();
  List<Map> rows(int group) => (groups[group]['rows'] as List).cast<Map>();
  List<String> labels(int group) => [for (final row in rows(group)) row['label'] as String];
}

/// Only Android platform view creation and picks are emulated; the routes and
/// the terminal workspace are the real ones.
class _Panels {
  _Panels(WidgetTester tester) : messenger = tester.binding.defaultBinaryMessenger {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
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
  _Panel get last => all.last;

  Future<void> pick(WidgetTester tester, _Panel panel, int group, int index, {int? revision}) async {
    await send(panel, group, index, revision: revision);
    await tester.pump();
  }

  Future<void> send(_Panel panel, int group, int index, {int? revision}) async {
    await messenger.handlePlatformMessage(
      panel.channel.name,
      panel.channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': revision ?? panel.model!['revision'], 'group': group, 'index': index}),
      ),
      (_) {},
    );
  }
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  Future<void> openMenu(WidgetTester tester, FakeTerminalBackend backend, String os) async {
    await pumpTerminalPage(tester, backend, overrides: [operatingSystemProvider.overrideWithValue(os)]);
    await tester.tap(find.byKey(const ValueKey('terminal-more')));
    await settleTerminal(tester);
  }

  testWidgets('the tab menu and the shell picker answer real native picks', (tester) async {
    final panels = _Panels(tester);
    final backend = FakeTerminalBackend(terminals: [infoJson('a')]);
    await openMenu(tester, backend, 'android');

    expect(panels.all, hasLength(1));
    final menu = panels.last;
    expect(menu.labels(0), [zh.botsTerminalShowKeyboard, zh.commonPaste]);
    expect(menu.labels(1), [zh.commonRename, zh.botsTerminalNew]);
    expect(menu.labels(2), [zh.botsTerminalClose]);
    expect(menu.rows(2).single['danger'], isTrue);
    expect(menu.model!['busy'], isFalse);

    // 新建终端 drills into the shell picker, which is a native panel of its own.
    await panels.pick(tester, menu, 1, 1);
    await settleTerminal(tester);
    expect(panels.all, hasLength(2));
    final picker = panels.last;
    expect(picker.labels(0), ['bash', 'fish']);
    expect(picker.rows(0).last['hint'], '/usr/bin/fish');

    // The menu it replaced answers nothing.
    await panels.pick(tester, menu, 2, 0);
    await settleTerminal(tester);
    expect(backend.calls, isNot(contains('close:a')));

    // The picker's own pick creates the terminal with that shell.
    await panels.send(picker, 0, 1);
    await panels.send(picker, 0, 0);
    await settleTerminal(tester);
    expect(backend.created.single['shellPath'], '/usr/bin/fish');
  });

  testWidgets('a menu returned to still answers; stale and out-of-range picks are inert', (tester) async {
    final panels = _Panels(tester);
    final backend = FakeTerminalBackend(terminals: [infoJson('a', state: 'exited')]);
    await openMenu(tester, backend, 'android');

    final menu = panels.last;
    // An ended shell takes no input: the keyboard group is not there.
    expect(menu.groups, hasLength(2));
    expect(menu.labels(0), [zh.commonRename, zh.botsTerminalNew]);
    expect(menu.labels(1), [zh.botsTerminalClose]);

    final revision = menu.model!['revision'] as int;
    for (final call in [
      () => panels.pick(tester, menu, 0, 0, revision: revision - 1),
      () => panels.pick(tester, menu, -1, 0),
      () => panels.pick(tester, menu, 9, 0),
      () => panels.pick(tester, menu, 0, -1),
      () => panels.pick(tester, menu, 0, 9),
    ]) {
      await call();
    }
    await settleTerminal(tester);
    expect(backend.calls, isNot(contains('rename')));

    // Push the picker: while it covers the menu, the menu answers nothing.
    final beforePush = panels.all.length;
    await panels.pick(tester, menu, 0, 1);
    await tester.pump(const Duration(milliseconds: 16));
    await tester.pump(const Duration(milliseconds: 16));
    expect(panels.all.length, greaterThan(beforePush), reason: 'the shell picker is a panel of its own');
    await panels.pick(tester, menu, 1, 0);
    await tester.pump();
    expect(backend.calls, isNot(contains('close:a')));

    // Come straight back, inside the page transition: the menu that shows still
    // answers, whichever page the sheet kept for it.
    final beforeBack = panels.all.length;
    tester.state<SheetNavigatorState>(find.byType(SheetNavigator)).pop();
    await tester.pump(const Duration(milliseconds: 16));
    final showing = panels.all.length > beforeBack ? panels.last : menu;
    await panels.pick(tester, showing, 1, 0);
    await settleTerminal(tester);
    expect(backend.calls, contains('close:a'));
  });

  testWidgets('a second native pick cannot dismiss the live terminal close confirmation', (tester) async {
    final panels = _Panels(tester);
    final backend = FakeTerminalBackend(terminals: [infoJson('a')]);
    await pumpTerminalPage(tester, backend, overrides: [operatingSystemProvider.overrideWithValue('android')]);
    await tester.longPress(find.byKey(const ValueKey('terminal-tab-a')));
    await settleTerminal(tester);
    final menu = panels.last;
    await panels.send(menu, 2, 0);
    await panels.send(menu, 2, 0);
    await settleTerminal(tester);
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(backend.calls, isNot(contains('close:a')));
    await tester.tap(find.widgetWithText(FilledButton, zh.commonClose));
    await settleTerminal(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(backend.calls.where((call) => call == 'close:a'), hasLength(1));
  });

  testWidgets('another OS keeps the Flutter menus', (tester) async {
    final panels = _Panels(tester);
    final backend = FakeTerminalBackend(terminals: [infoJson('a')]);
    await openMenu(tester, backend, 'ios');

    expect(panels.all, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
  });
}
