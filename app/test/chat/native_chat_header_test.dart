import 'package:dsh_app/desktop/platform.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/chat_header.dart';
import 'package:dsh_app/ui/common/status_dot.dart' show StatusTone;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

Widget _host(Widget header) => Scaffold(
  body: Align(alignment: Alignment.topCenter, child: header),
);

void main() {
  setUpAll(loadTestFonts);

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    debugDesktop = false;
  });

  tearDown(() {
    debugDesktop = null;
  });

  testWidgets('iOS header keeps its actions and spoken status', (tester) async {
    usePhoneView(tester);
    final semantics = tester.ensureSemantics();
    try {
      final harness = ChatHarness(session: 's1');
      var call = 0, fresh = 0;

      await tester.pumpWidget(
        testApp(
          _host(
            ChatHeader(
              title: '旧版顶栏标题',
              status: const HeaderStatus(StatusTone.warn, '等待审批', spoken: '有一项删除审批等待处理'),
              onOpenDrawer: () {},
              onCall: () => call++,
              onNewChat: () => fresh++,
            ),
          ),
          overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('ios')],
        ),
      );
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey('chat-title-pill')), findsOneWidget);
      expect(find.byKey(const ValueKey('chat-new-chat')), findsOneWidget);
      expect(find.byKey(const ValueKey('chat-call')), findsOneWidget);
      expect(find.text('旧版顶栏标题'), findsWidgets);

      final live = find.descendant(
        of: find.byType(ChatHeader),
        matching: find.byWidgetPredicate((w) => w is Semantics && w.properties.liveRegion == true),
      );
      expect(live, findsWidgets);
      expect(tester.getSemantics(live.first).getSemanticsData().label, '有一项删除审批等待处理');

      await tester.tap(find.byKey(const ValueKey('chat-call')));
      await pumpFrames(tester, 3);
      await tester.tap(find.byKey(const ValueKey('chat-new-chat')));
      await pumpFrames(tester, 3);
      expect(call, 1);
      expect(fresh, 1);
      expect(tester.takeException(), isNull);
    } finally {
      semantics.dispose();
    }
  });
}
