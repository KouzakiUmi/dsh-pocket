import 'package:dsh_app/ui/remote/agent_sign_in_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  AgentBackendInfo agy({String? oauth, AgentActiveChannelSummary? channel}) =>
      AgentBackendInfo(
        id: 'acp:agy',
        label: 'Antigravity',
        acp: true,
        installed: true,
        auth: 'unknown',
        oauth: oauth,
        activeChannel: channel,
      );

  test('an authoritative OAuth state wins over generic unknown ACP detection', () {
    expect(offerAgentSignIn(agy(oauth: 'ok')), isFalse);
    expect(offerAgentSignIn(agy(oauth: 'missing')), isTrue);
  });

  test('a usable channel does not ask the user for an unrelated account sign-in', () {
    const channel = AgentActiveChannelSummary(id: 'ready', name: 'Test route');
    expect(offerAgentSignIn(agy(oauth: 'missing', channel: channel)), isFalse);
  });
}
