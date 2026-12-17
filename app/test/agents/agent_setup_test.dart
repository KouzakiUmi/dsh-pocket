import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/terminal_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_empty_state.dart';
import 'package:dsh_app/ui/remote/agent_backend_section.dart';
import 'package:dsh_app/ui/remote/agent_settings_page.dart';
import 'package:dsh_app/ui/remote/agent_sign_in_page.dart';
import 'package:dsh_app/ui/remote/agents_page.dart';
import 'package:dsh_app/ui/terminal/terminal_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../terminal/support.dart' show FakeTerminalBackend, infoJson, terminalOverrides;

// The ACP presets have no Host-side auth operation. Codex does.
class _Host extends DshConnection {
  _Host() : super(Uri.parse('http://127.0.0.1:9'));

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async => _Socket(StreamController<dynamic>());
}

class _Socket extends StreamView<dynamic> implements WebSocket {
  _Socket(this.out) : super(out.stream);
  final StreamController<dynamic> out;

  @override
  void add(dynamic data) {
    final request = jsonDecode(data as String) as Map;
    final native = request['backend'] == 'codex';
    out.add(
      jsonEncode({
        'id': request['id'],
        'ok': native,
        if (native)
          'result': {'backend': 'codex', 'method': 'device-code', 'login': true, 'auth': 'missing'}
        else
          'error': {'code': 'unsupported', 'message': 'this backend has no host login'},
      }),
    );
  }

  @override
  Future<void> close([int? code, String? reason]) async => unawaited(out.close());

  @override
  Duration? pingInterval;

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  late FakeTerminalBackend terminal;
  late String? copied;
  late int refreshes;

  Future<void> open(WidgetTester tester, Widget page, String id, {String? hint, bool installed = false}) async {
    usePhoneView(tester);
    copied = null;
    refreshes = 0;
    terminal = FakeTerminalBackend();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') copied = (call.arguments as Map)['text'] as String;
      return null;
    });
    final host = HostConnection(client: DshClient(_Host()), isLocal: true);
    await tester.pumpWidget(
      testApp(
        page,
        overrides: [
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(host)),
          agentBackendsProvider.overrideWith((ref) async {
            refreshes = ref.watch(agentBackendsRefreshProvider);
            return AgentBackendsSnapshot.fromJson({
              'backends': [
                {
                  'id': id,
                  'kind': id.startsWith('acp:') ? 'acp' : 'native',
                  'label': 'Example',
                  'installed': installed || refreshes > 0,
                  'hint': hint,
                  'auth': id == 'codex' ? 'missing' : 'unknown',
                  'loginInSession': true,
                },
              ],
            });
          }),
          agentInventoryProvider.overrideWith((ref, id) async => null),
          agentChatControlsProvider.overrideWithValue((view: AgentChatView(backendId: id), unknown: true)),
          agentNewChatCwdProvider.overrideWithValue('/project'),
          selectedWorkspaceProvider.overrideWithValue(null),
          settingsProvider.overrideWith(TestSettings.new),
          agentApiKeysProvider.overrideWith((ref, id) async => null),
          modelChannelsProvider.overrideWith((ref) async => null),
          agentLiveProvider.overrideWith((ref) async => const []),
          agentHostSettingsProvider.overrideWith((ref) async => null),
          hostTerminalsProvider.overrideWith((ref) async => true),
          ...terminalOverrides(terminal),
        ],
      ),
    );
    await pumpFrames(tester);
  }

  Future<void> checkCommand(WidgetTester tester, String expected) async {
    expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, expected);
    await tester.tap(find.byIcon(AppIcons.copy));
    await tester.pump();
    expect(copied, expected);
    expect(terminal.attaches, isEmpty);
    await tester.tap(find.text('在终端运行'));
    await pumpFrames(tester, 10);
    expect(tester.widget<TerminalPage>(find.byType(TerminalPage)).input, expected);
    expect(terminal.attaches, hasLength(1), reason: terminal.calls.toString());
    expect(terminal.attaches.single.written, expected); // No description, newline or implicit Enter.
  }

  for (final (id, name, package, login) in [
    ('acp:opencode', 'OpenCode', 'opencode-ai', 'opencode auth login'),
    ('acp:gemini', 'Gemini CLI', '@google/gemini-cli', 'gemini'),
    ('acp:qwen', 'Qwen Code', '@qwen-code/qwen-code', 'qwen'),
  ]) {
    testWidgets('$name: only the npm command reaches the clipboard and shell; returning refreshes detection', (
      tester,
    ) async {
      final command = 'npm i -g $package';
      await open(tester, AgentSettingsPage(backendId: id), id, hint: 'Install $name: $command');
      await checkCommand(tester, command);
      Navigator.of(tester.element(find.byType(TerminalPage))).pop();
      await pumpFrames(tester);
      expect(refreshes, 1);
      expect(find.text('登录'), findsOneWidget);
    });

    testWidgets('$name: sign in from the list with unknown auth and no host login RPC', (tester) async {
      await open(tester, const AgentsPage(), id, installed: true);
      expect(find.text('登录'), findsOneWidget);
      await tester.tap(find.text('登录'));
      await pumpFrames(tester);
      expect(find.byType(AgentSignInPage), findsOneWidget);
      if (login != 'opencode auth login') expect(find.textContaining('/auth'), findsOneWidget);
      await checkCommand(tester, login);
    });
  }

  testWidgets('custom ACP instructions never become executable input', (tester) async {
    const id = 'acp:custom-demo';
    const hint = 'Read the setup guide:\nnpm i -g unrelated\necho extra';
    await open(tester, const AgentSettingsPage(backendId: id), id, hint: hint);
    expect(find.text(hint), findsOneWidget);
    expect(find.byType(AgentCommandBox), findsNothing);
  });

  testWidgets('a detection timeout keeps re-check and the manual install command one expansion away', (tester) async {
    const id = 'acp:gemini';
    const command = 'npm i -g @google/gemini-cli';
    await open(tester, const AgentSettingsPage(backendId: id), id, hint: 'detection timed out');
    // Collapsed: still nothing executable, and the timeout copy replaces 「未安装」.
    expect(find.byType(AgentCommandBox), findsNothing);
    expect(find.text('未安装'), findsNothing);
    expect(find.textContaining('检测超时 · '), findsOneWidget);
    expect(find.text('重新检测'), findsOneWidget);
    await tester.ensureVisible(find.text('手动安装'));
    await tester.tap(find.text('手动安装'));
    await pumpFrames(tester);
    await checkCommand(tester, command);
    // Back on the page, running it in the terminal has re-checked detection.
    Navigator.of(tester.element(find.byType(TerminalPage))).pop();
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(find.text('登录'), findsOneWidget);
  });

  testWidgets('a timed-out custom agent offers re-check but never a command', (tester) async {
    const id = 'acp:custom-demo';
    await open(tester, const AgentSettingsPage(backendId: id), id, hint: 'detection timed out');
    expect(find.text('重新检测'), findsOneWidget);
    expect(find.text('手动安装'), findsNothing);
    expect(find.byType(AgentCommandBox), findsNothing);
    expect(find.textContaining('npm'), findsNothing);
  });

  testWidgets('a timed-out host-sheet row opens settings instead of re-checking', (tester) async {
    const id = 'acp:qwen';
    await open(
      tester,
      Scaffold(
        body: Builder(
          builder: (context) => TextButton(
            onPressed: () => showModalBottomSheet<void>(
              context: context,
              builder: (_) => const SingleChildScrollView(child: AgentBackendSection()),
            ),
            child: const Text('Open sheet'),
          ),
        ),
      ),
      id,
      hint: 'detection timed out',
    );
    await tester.tap(find.text('Open sheet'));
    await pumpFrames(tester);
    expect(find.text('检测超时'), findsOneWidget);
    await tester.tap(find.text('Example'));
    await pumpFrames(tester);
    expect(refreshes, 0);
    expect(find.byType(AgentSettingsPage), findsOneWidget);
    expect(find.text('重新检测'), findsOneWidget);
    await tester.tap(find.text('重新检测'));
    await pumpFrames(tester);
    expect(refreshes, 1);
  });

  for (final state in ['running', 'exited']) {
    testWidgets('setup creates its own shell beside a $state terminal', (tester) async {
      const id = 'acp:qwen';
      await open(tester, const AgentSettingsPage(backendId: id), id, hint: '安装：npm i -g @qwen-code/qwen-code');
      terminal.host['existing'] = infoJson('existing', state: state);
      await tester.tap(find.text('在终端运行'));
      await pumpFrames(tester, 10);
      expect(terminal.attachOf('existing').written, isEmpty);
      expect(terminal.created, hasLength(1));
      expect(terminal.attachOf(terminal.created.single['id'] as String).written, 'npm i -g @qwen-code/qwen-code');
    });
  }

  testWidgets('manual re-check bypasses old detection after installing elsewhere', (tester) async {
    const id = 'acp:gemini';
    await open(tester, const AgentSettingsPage(backendId: id), id, hint: 'npm install -g @google/gemini-cli');
    await tester.tap(find.text('重新检测'));
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(find.byType(AgentCommandBox), findsNothing);
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, 'gemini');
  });

  testWidgets('Codex still offers native sign-in and API keys', (tester) async {
    await open(tester, const AgentSignInPage(backendId: 'codex'), 'codex', installed: true);
    expect(find.textContaining('用账号登录'), findsOneWidget);
    expect(find.textContaining('API Key'), findsWidgets);
    expect(find.byType(AgentCommandBox), findsNothing);
  });

  testWidgets('new agent chat offers sign-in before sending a message', (tester) async {
    const id = 'acp:opencode';
    await open(
      tester,
      Scaffold(
        body: AgentEmptyState(
          backendId: id,
          label: 'OpenCode',
          opening: false,
          onSuggestion: (_) => fail('no prompts expected'),
        ),
      ),
      id,
      installed: true,
    );
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, 'opencode auth login');
    expect(terminal.calls, isEmpty);
  });

  test('sign-in shortcut respects existing accounts, keys and unsupported custom agents', () {
    AgentBackendInfo agent(String id, {String? auth, bool installed = true, AgentApiKey? key}) => AgentBackendInfo(
      id: id,
      label: 'Demo',
      acp: id.startsWith('acp:'),
      installed: installed,
      auth: auth,
      apiKey: key,
    );
    expect(offerAgentSignIn(agent('claude', auth: 'ok')), isFalse);
    expect(
      offerAgentSignIn(
        agent(
          'codex',
          auth: 'missing',
          key: const AgentApiKey(id: '1', name: 'work'),
        ),
      ),
      isFalse,
    );
    expect(offerAgentSignIn(agent('acp:custom-demo', auth: 'unknown')), isFalse);
    expect(offerAgentSignIn(agent('acp:gemini', installed: false)), isFalse);
    expect(offerAgentSignIn(agent('acp:pi', auth: 'unknown')), isTrue);
    expect(offerAgentSignIn(agent('acp:agy', auth: 'missing')), isTrue);
  });
}
