import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

const _launcher = MethodChannel('plugins.flutter.io/url_launcher');

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final launches = <MethodCall>[];

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    bus.setMockMethodCallHandler(_launcher, (call) async {
      launches.add(call);
      return true;
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(_launcher, null);
      launches.clear();
    });
  });

  Future<void> openReply(
    WidgetTester tester,
    String text,
  ) async {
    usePhoneView(tester);
    final item = AssistantChatItem(id: 'reply', seq: 1, text: text, reasoning: '', streaming: false);
    final harness = ChatHarness(session: 's1');
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: AgentChatList(items: [item], turns: const [], running: false),
        ),
        overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('ohos')],
      ),
    );
    await pumpFrames(tester);
  }

  testWidgets('HarmonyOS renders Markdown without launching its links', (tester) async {
    await openReply(tester, '[中文](https://example.com/secret)');
    expect(find.byType(MarkdownBody), findsOneWidget);
    expect(launches, isEmpty);
  });
}
