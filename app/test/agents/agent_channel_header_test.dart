import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/ui/chat/agent_chat_screen.dart';
import 'package:dsh_app/ui/chat/chat_header.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

class _Chat extends AgentChatController {
  @override
  AgentChatView build() => AgentChatView(backendId: 'claude');

  void show(AgentLiveSession? session) => state = AgentChatView(backendId: 'claude', session: session);
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('the Agent header follows each live route and only uses the new default for new chats', (tester) async {
    SharedPreferences.setMockInitialValues({});
    usePhoneView(tester);
    mockClipboard(tester);
    final chat = _Chat();
    final snapshot = AgentBackendsSnapshot.fromJson({
      'backends': [
        {
          'id': 'claude',
          'label': 'Claude',
          'activeChannel': {'id': 'new', 'name': 'New route'},
        },
      ],
      'live': [
        {
          'backendId': 'claude',
          'key': 'claude/one',
          'sessionId': 'one',
          'viaGateway': true,
          'activeChannel': {'id': 'old', 'name': 'Old route'},
        },
        {'backendId': 'claude', 'key': 'claude/two', 'sessionId': 'two', 'viaGateway': false, 'activeChannel': null},
      ],
    });
    final harness = ChatHarness(
      extra: [agentBackendsProvider.overrideWith((ref) async => snapshot), agentChatProvider.overrideWith(() => chat)],
    );
    await tester.pumpWidget(testApp(const AgentChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    String detail() => tester.widget<ChatHeader>(find.byType(ChatHeader)).detail ?? '';
    expect(detail(), contains('New route'));
    chat.show(snapshot.live.first);
    await pumpFrames(tester);
    expect(detail(), contains('Old route'));
    expect(detail(), isNot(contains('New route')));
    chat.show(snapshot.live.last);
    await pumpFrames(tester);
    expect(detail(), isNot(contains('route')));
    chat.show(null);
    await pumpFrames(tester);
    expect(detail(), contains('New route'));
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
