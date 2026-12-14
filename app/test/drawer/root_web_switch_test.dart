import 'package:dsh_app/personal_build.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_app/ui/modes/mode_switch.dart';
import 'package:dsh_app/ui/shell/sessions_drawer.dart';
import 'package:dsh_app/ui/web/mode_home.dart';
import 'package:dsh_app/ui/web/web_handle.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

void main() {
  testWidgets('drawer switches the same conversation to Web and the web handle switches back', (tester) async {
    SharedPreferences.setMockInitialValues({UiModeController.key: 'native'});
    tester.view.physicalSize = const Size(720, 1600);
    tester.view.devicePixelRatio = 2;
    addTearDown(tester.view.reset);
    var closed = 0;
    await tester.pumpWidget(
      testApp(
        ModeHome(
          native: Scaffold(
            body: SizedBox(
              width: 304,
              child: SessionsDrawer(
                onClose: () => closed++,
                onOpen: (_) => fail('the switch should not push a separate web preview'),
              ),
            ),
          ),
          web: (target) => Scaffold(
            body: Column(
              children: [
                Text('target ${target?.sessionId}'),
                Consumer(
                  builder: (context, ref, _) =>
                      WebHandleButton(size: 44, onNative: () => ref.read(uiModeProvider.notifier).set(UiMode.native)),
                ),
              ],
            ),
          ),
        ),
        overrides: [currentSessionProvider.overrideWith(() => FixedSession('original'))],
      ),
    );
    await tester.pumpAndSettle();
    final shortcut = find.byKey(const ValueKey('drawer-web-switch'));
    if (!workOnly) {
      expect(find.byType(ModeKey), findsOneWidget);
      expect(shortcut, findsNothing);
      return;
    }
    expect(find.byType(ModeKey), findsNothing);
    expect(shortcut, findsOneWidget);
    expect(find.byTooltip('切换到网页界面'), findsOneWidget);
    final create = find.byType(NewChatButton);
    expect(tester.getRect(shortcut).right, lessThanOrEqualTo(tester.getRect(create).left));
    expect(tester.getCenter(shortcut).dy, closeTo(tester.getCenter(create).dy, 1));
    final container = ProviderScope.containerOf(tester.element(shortcut), listen: false);
    await tester.tap(shortcut);
    await tester.pumpAndSettle();
    expect(closed, 1);
    expect(container.read(uiModeProvider).mode, UiMode.web);
    expect(find.text('target original'), findsOneWidget);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString(UiModeController.key), 'web');
    await tester.tap(find.byType(WebHandleButton));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('web-handle-native')));
    await tester.pumpAndSettle();
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(container.read(currentSessionProvider), 'original');
    expect(prefs.getString(UiModeController.key), 'native');
    expect(shortcut, findsOneWidget);
  });
}
