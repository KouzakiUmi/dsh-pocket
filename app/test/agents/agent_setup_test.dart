import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_install_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/terminal_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_empty_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_mark.dart';
import 'package:dsh_app/ui/common/list_page_row.dart';
import 'package:dsh_app/ui/remote/agent_backend_section.dart';
import 'package:dsh_app/ui/remote/agent_custom_page.dart';
import 'package:dsh_app/ui/remote/agent_providers_page.dart';
import 'package:dsh_app/ui/remote/agent_settings_page.dart';
import 'package:dsh_app/ui/remote/agent_setup.dart';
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
  _Host(this.answer, {this.installProgress}) : super(Uri.parse('http://127.0.0.1:9'));

  final FutureOr<Map<String, Object?>> Function(Map)? answer;
  final String? installProgress;

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async =>
      _Socket(StreamController<dynamic>(), answer, installProgress: installProgress);
}

class _Socket extends StreamView<dynamic> implements WebSocket {
  _Socket(this.out, this.answer, {this.installProgress}) : super(out.stream);
  final StreamController<dynamic> out;
  final FutureOr<Map<String, Object?>> Function(Map)? answer;
  final String? installProgress;

  @override
  void add(dynamic data) {
    final request = jsonDecode(data as String) as Map;
    if (request['op'] == 'install' && installProgress != null) {
      out.add(
        jsonEncode({
          'op': 'install-progress',
          'backend': request['backend'],
          'requestId': request['id'],
          'stage': 'output',
          'text': installProgress,
        }),
      );
    }
    if (answer case final custom?) {
      unawaited(
        Future.sync(() => custom(request)).then((result) {
          if (!out.isClosed) out.add(jsonEncode({'id': request['id'], 'ok': true, 'result': result}));
        }),
      );
      return;
    }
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
  // Rebuilds the scope from [open] with another connection, as a host switch does.
  late Future<void> Function(HostConnection) switchHost;

  Future<void> open(
    WidgetTester tester,
    Widget page,
    String id, {
    String label = 'Example',
    String? hint,
    String? auth,
    String? oauth,
    String? oauthAfterRefresh,
    bool cliConfigured = false,
    bool installed = false,
    bool unchecked = false,
    String? installVersion,
    String? installProgress,
    bool Function()? installedAfterRefresh,
    bool Function()? uncheckedAfterRefresh,
    FutureOr<AgentApiKeys?> Function()? keys,
    bool isLocal = true,
    FutureOr<Map<String, Object?>> Function(Map)? answer,
  }) async {
    await tester.pumpWidget(const SizedBox.shrink());
    usePhoneView(tester);
    copied = null;
    refreshes = 0;
    terminal = FakeTerminalBackend();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') copied = (call.arguments as Map)['text'] as String;
      return null;
    });
    final host = HostConnection(
      client: DshClient(_Host(answer, installProgress: installProgress)),
      isLocal: isLocal,
    );
    overridesFor(HostConnection host) => [
      operatingSystemProvider.overrideWithValue('ios'),
      activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(host)),
      agentBackendsProvider.overrideWith((ref) async {
        final refresh = ref.watch(agentBackendsRefreshProvider);
        refreshes = refresh;
        final reportedOauth = refresh > 0 ? oauthAfterRefresh ?? oauth : oauth;
        final detected = installed || (refresh > 0 && (installedAfterRefresh?.call() ?? true));
        return AgentBackendsSnapshot.fromJson({
          'backends': [
            {
              'id': id,
              'kind': id.startsWith('acp:') ? 'acp' : 'native',
              'label': label,
              'installed': detected,
              'unknown': refresh > 0 ? uncheckedAfterRefresh?.call() ?? unchecked : unchecked,
              if (!detected && installVersion != null) 'install': {'kind': 'host', 'version': installVersion},
              'hint': hint,
              'auth': auth ?? (id == 'codex' ? 'missing' : 'unknown'),
              if (reportedOauth != null) 'oauth': reportedOauth,
              'cliConfigured': cliConfigured,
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
      agentApiKeysProvider.overrideWith((ref, id) async => keys == null ? null : await keys()),
      modelChannelsProvider.overrideWith((ref) async => null),
      agentLiveProvider.overrideWith((ref) async => const []),
      agentHostSettingsProvider.overrideWith((ref) async => null),
      hostTerminalsProvider.overrideWith((ref) async => true),
      ...terminalOverrides(terminal),
    ];
    // The same override list each time, so the scope only updates values.
    switchHost = (next) => tester.pumpWidget(testApp(page, overrides: overridesFor(next)));
    await tester.pumpWidget(testApp(page, overrides: overridesFor(host)));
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

  testWidgets('host switcher only detects on expansion and keeps later actions stationary', (tester) async {
    final completion = Completer<AgentBackendsSnapshot?>();
    var calls = 0;
    usePhoneView(tester);
    final host = HostConnection(client: DshClient(_Host(null)), isLocal: true);
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SingleChildScrollView(child: Column(children: [HostAgentDisclosure(), Text('manage')])),
        ),
        overrides: [
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(host)),
          agentBackendsProvider.overrideWith((ref) {
            calls++;
            return completion.future;
          }),
        ],
      ),
    );
    await pumpFrames(tester);
    expect(calls, 0);
    final header = find.text('Agent 引擎');
    final collapsed = tester.getTopLeft(find.text('manage'));
    await tester.tap(header);
    await pumpFrames(tester);
    expect(calls, 1);
    final pending = tester.getTopLeft(find.text('manage'));
    completion.complete(
      AgentBackendsSnapshot.fromJson({
        'backends': [
          for (var i = 0; i < 12; i++) {'id': 'acp:custom-$i', 'label': 'Test $i', 'installed': true},
        ],
      }),
    );
    await pumpFrames(tester);
    expect(find.text('Test 0'), findsOneWidget);
    expect(tester.getTopLeft(find.text('manage')), pending);
    await tester.tap(header);
    await pumpFrames(tester);
    expect(find.byType(AgentBackendSection), findsNothing);
    expect(tester.getTopLeft(find.text('manage')), collapsed);
  });

  testWidgets('ACP shortcuts only prefill until Add and send an executable plus arguments', (tester) async {
    final saved = <Object?>[];
    await open(
      tester,
      const AgentCustomAgentsPage(),
      'acp:custom-demo',
      answer: (request) {
        if (request['op'] == 'custom-agent-add') {
          saved.add(request['agent']);
          return {'id': 'acp:custom-demo', ...Map<String, Object?>.from(request['agent'] as Map)};
        }
        return {'agents': []};
      },
    );
    await tester.tap(find.text('添加 Agent'));
    await pumpFrames(tester);
    for (final (name, command) in [
      ('Kiro CLI', 'kiro-cli acp'),
      ('WorkBuddy Code CLI', 'codebuddy --acp'),
      ('WorkBuddy Code IDE 5+', 'buddy --acp'),
      ('Qoder CLI', 'qodercli --acp'),
      ('MiniMax Code', 'mcode acp'),
      ('Devin', 'devin acp'),
      ('Perch', 'perch acp'),
      ('Kimi', 'kimi acp'),
      ('Cursor', 'cursor-agent acp'),
      ('Mistral Vibe', 'vibe-acp'),
      ('Cline', 'cline --acp'),
      ('Kilo Code', 'kilo acp'),
      ('Goose', 'goose acp'),
      ('GitHub Copilot', 'copilot --acp'),
      ('TRAE CLI', 'traecli acp serve'),
    ]) {
      await tester.ensureVisible(find.text(name).first);
      await tester.tap(find.text(name).first);
      await tester.pump();
      expect(tester.widgetList<TextField>(find.byType(TextField)).map((f) => f.controller!.text), [name, command]);
      expect(saved, isEmpty);
    }
    await tester.tap(find.text('添加'));
    await pumpFrames(tester);
    expect(saved, [
      {
        'label': 'TRAE CLI',
        'command': 'traecli',
        'args': ['acp', 'serve'],
      },
    ]);
  });

  for (final (id, name, package, login) in [
    ('acp:opencode', 'OpenCode', 'opencode-ai', 'opencode auth login'),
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

  testWidgets('built-in CLI marks use bundled assets by exact id, not by display name', (tester) async {
    for (final name in ['kiro', 'perch', 'devin']) {
      final mark = agentMarkOf('acp:$name')!;
      expect(mark.asset, 'assets/agents/$name.png');
      expect(mark.mono, name == 'devin');
      expect(agentMarkOf('acp:custom-$name', label: name), isNull);
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: Row(
              children: [
                AgentMark(id: 'acp:$name', label: name),
                AgentGlyph(id: 'acp:$name', label: name),
              ],
            ),
          ),
          brightness: Brightness.dark,
        ),
      );
      await pumpFrames(tester);
      final images = tester
          .widgetList<Image>(find.byType(Image))
          .where((image) => image.image == AssetImage(mark.asset));
      expect(images, hasLength(2));
      for (final image in images) {
        expect(image.color != null, mark.mono);
      }
      expect(tester.takeException(), isNull);
    }
  });

  for (final (id, install, login, headless) in [
    (
      'acp:kiro',
      'curl -fsSL https://cli.kiro.dev/install | bash',
      'kiro-cli login',
      'kiro-cli login --use-device-flow',
    ),
    ('acp:perch', 'npm i -g perchai-cli', 'perch login', 'perch login'),
    (
      'acp:devin',
      'curl -fsSL https://cli.devin.ai/install.sh | bash',
      'devin auth login',
      'devin auth login --force-manual-token-flow',
    ),
  ]) {
    testWidgets('$id: listed uninstalled like agy, fixed install guidance, nothing runs by itself', (tester) async {
      await open(tester, const AgentsPage(), id);
      expect(find.text('Example'), findsOneWidget);
      await tester.tap(find.text('Example'));
      await pumpFrames(tester);
      expect(find.byType(AgentSettingsPage), findsOneWidget);
      expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, install);
      expect(terminal.attaches, isEmpty);
      expect(terminal.created, isEmpty);
    });

    testWidgets('$id: sign-in shows its own command, no Qwen /auth hint, starts only by local tap', (tester) async {
      await open(tester, const AgentsPage(), id, installed: true);
      await tester.tap(find.text('登录'));
      await pumpFrames(tester);
      expect(find.byType(AgentSignInPage), findsOneWidget);
      expect(find.textContaining('/auth'), findsNothing);
      expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, login);
      expect(agentHeadlessLoginCommand(id), headless);
      if (headless != login) {
        expect(find.byWidgetPredicate((w) => w is SelectableText && w.data == headless), findsOneWidget);
      }
      expect(terminal.attaches, isEmpty);
      await tester.tap(find.byKey(const ValueKey('agent-start-login')));
      await pumpFrames(tester, 10);
      expect(terminal.attaches.single.written, '$login\r');
    });

    testWidgets('$id: a remote host only shows the manual command', (tester) async {
      await open(tester, const AgentsPage(), id, installed: true, isLocal: false);
      await tester.tap(find.text('登录'));
      await pumpFrames(tester);
      expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
      expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, headless);
      expect(terminal.attaches, isEmpty);
      expect(terminal.created, isEmpty);
      await tester.tap(find.byIcon(AppIcons.copy));
      await tester.pump();
      expect(copied, headless);
      expect(terminal.attaches, isEmpty);
    });
  }

  test('verified accounts override stale auth and unknown AGY and Kiro accounts keep distinct shortcuts', () {
    for (final id in ['acp:agy', 'acp:qwen', 'acp:pi', 'acp:opencode', 'acp:perch', 'acp:devin', 'acp:kiro']) {
      final ok = AgentBackendInfo(
        id: id,
        label: id,
        acp: true,
        installed: true,
        auth: 'missing',
        oauth: 'ok',
        cliConfigured: true,
      );
      expect(ok.localCliReady, id != 'acp:agy' && id != 'acp:kiro');
      expect(ok.signInMissing, isFalse);
      expect(offerAgentSignIn(ok), isFalse);
      expect(agentSignInSummary(appL10n, ok).text, appL10n.agentSignInAccount);
      expect(agentBackendStatus(appL10n, ok).$2, appL10n.agentBackendReady);

      final configured = AgentBackendInfo(
        id: id,
        label: id,
        acp: true,
        installed: true,
        auth: 'unknown',
        cliConfigured: true,
      );
      expect(configured.localCliReady, id != 'acp:agy' && id != 'acp:kiro');
      expect(offerAgentSignIn(configured), id == 'acp:kiro', reason: '$id with unknown account status');
      expect(
        agentSignInSummary(appL10n, configured).text,
        id == 'acp:kiro' || id == 'acp:agy'
            ? appL10n.agentSignInUnknown
            : appL10n.agentCliConfigured,
      );
    }

    for (final id in ['acp:kiro', 'acp:perch', 'acp:devin']) {
      final missing = AgentBackendInfo(
        id: id,
        label: id,
        acp: true,
        installed: true,
        auth: 'unknown',
        oauth: 'missing',
      );
      expect(agentSignInSummary(appL10n, missing).text, appL10n.agentSignInMissing);
    }

    for (final oauth in [null, 'unknown', 'missing']) {
      final kiro = AgentBackendInfo(
        id: 'acp:kiro',
        label: 'Kiro',
        acp: true,
        installed: true,
        auth: 'unknown',
        oauth: oauth,
        cliConfigured: true,
      );
      expect(kiro.localCliReady, isFalse);
      expect(agentSignInSummary(appL10n, kiro).text, appL10n.agentSignInUnknown);
      expect(offerAgentSignIn(kiro), isTrue);
    }
    expect(agentHeadlessLoginCommand('acp:custom-kiro'), isNull);
  });

  for (final id in ['acp:perch', 'acp:devin', 'acp:kiro']) {
    testWidgets('$id with oauth ok shows signed-in account summary, not terminal confirmation', (tester) async {
      await open(
        tester,
        AgentSignInPage(backendId: id),
        id,
        installed: true,
        auth: 'missing',
        oauth: 'ok',
        cliConfigured: true,
      );
      expect(find.text(appL10n.agentAuthUnverified), findsNothing);
      expect(find.text(appL10n.agentSignInAccount), findsWidgets);
    });
  }

  testWidgets('Kiro refresh recognizes an existing login without launching a terminal', (tester) async {
    const id = 'acp:kiro';
    await open(tester, const AgentSignInPage(backendId: id), id, installed: true, oauthAfterRefresh: 'ok');
    final refresh = find.byKey(const ValueKey('kiro-refresh-login'));
    await tester.ensureVisible(refresh);
    await tester.tap(refresh);
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(terminal.attaches, isEmpty);
    expect(find.text(appL10n.agentLoginSignedIn('Example')), findsOneWidget);
    expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
  });

  testWidgets('Kiro terminal login return refreshes an open settings page and the agent list', (tester) async {
    const id = 'acp:kiro';
    await open(tester, AgentSettingsPage(backendId: id), id, installed: true, oauthAfterRefresh: 'ok');
    expect(find.text('登录'), findsOneWidget);
    expect(find.text(appL10n.agentSignInUnknown), findsOneWidget);
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('agent-start-login')));
    await pumpFrames(tester, 10);
    expect(terminal.attaches.single.written, 'kiro-cli login\r');

    Navigator.of(tester.element(find.byType(TerminalPage))).pop();
    await pumpFrames(tester);
    expect(refreshes, 1, reason: 'Returning from the CLI must ask the Host to detect again');
    expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
    expect(find.text(appL10n.agentLoginSignedIn('Example')), findsOneWidget);
    Navigator.of(tester.element(find.byType(AgentSignInPage))).pop();
    await pumpFrames(tester);
    expect(find.text(appL10n.agentSignInAccount), findsWidgets);
    expect(find.text(appL10n.agentAuthUnverified), findsNothing);

    Navigator.of(tester.element(find.byType(AgentSettingsPage))).push(AgentsPage.route());
    await pumpFrames(tester);
    expect(find.text('登录'), findsNothing);
    expect(find.text(appL10n.agentBackendNeedsLogin), findsNothing);
  });

  testWidgets('Kiro terminal login return clears the native new-chat sign-in action', (tester) async {
    const id = 'acp:kiro';
    await open(
      tester,
      Scaffold(
        body: AgentEmptyState(
          backendId: id,
          label: 'Kiro',
          opening: false,
          onSuggestion: (_) => fail('no prompts expected'),
        ),
      ),
      id,
      label: 'Kiro',
      installed: true,
      oauthAfterRefresh: 'ok',
    );
    expect(find.text('登录'), findsOneWidget);
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('agent-start-login')));
    await pumpFrames(tester, 10);
    Navigator.of(tester.element(find.byType(TerminalPage))).pop();
    await pumpFrames(tester);
    Navigator.of(tester.element(find.byType(AgentSignInPage))).pop();
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(find.text('登录'), findsNothing);
    expect(find.text(appL10n.agentAuthUnverified), findsNothing);
  });

  testWidgets('a Kiro terminal return after switching hosts cannot refresh the new host', (tester) async {
    const id = 'acp:kiro';
    final requests = <String>[];
    await open(
      tester,
      AgentSignInPage(backendId: id),
      id,
      installed: true,
      oauthAfterRefresh: 'ok',
      answer: (request) {
        requests.add(request['action'] as String);
        return {'backend': id, 'method': 'terminal', 'command': 'kiro-cli login', 'login': false, 'auth': 'unknown'};
      },
    );
    await tester.tap(find.byKey(const ValueKey('agent-start-login')));
    await pumpFrames(tester, 10);
    expect(requests, ['status']);
    final container = ProviderScope.containerOf(tester.element(find.byType(TerminalPage)), listen: false);
    await switchHost(HostConnection(client: DshClient(_Host(null)), isLocal: true));
    expect(find.byType(TerminalPage), findsOneWidget, reason: 'The switch must keep the open terminal route');
    await pumpFrames(tester);
    expect(container.read(agentBackendsRefreshProvider), 0);
    Navigator.of(tester.element(find.byType(TerminalPage))).pop();
    await pumpFrames(tester);
    expect(container.read(agentBackendsRefreshProvider), 0);
    expect(requests, ['status'], reason: 'The old Host must not be asked again after selection changed');
    expect(find.text(appL10n.agentSignInAccount), findsNothing);
  });

  testWidgets('a custom agent with the same name is not taken for a bundled engine', (tester) async {
    const id = 'acp:custom-kiro';
    await open(tester, const AgentsPage(), id, label: 'Kiro CLI');
    // It still belongs in More, but must never inherit the built-in shell actions.
    await tester.tap(find.text('Kiro CLI'));
    await pumpFrames(tester);
    expect(find.byType(AgentSettingsPage), findsOneWidget);
    expect(find.byType(AgentCommandBox), findsNothing);
    expect(terminal.attaches, isEmpty);
    expect(terminalAgentSetup.containsKey(id), isFalse);
    expect(agentLoginCommand(id), isNull);
    expect(agentAlwaysListed(id), isFalse);
  });

  testWidgets('Qwen subscription starts only by explicit local action in a new terminal', (tester) async {
    await open(tester, const AgentsPage(), 'acp:qwen', installed: true);
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    expect(terminal.attaches, isEmpty);
    await tester.tap(find.byKey(const ValueKey('agent-start-login')));
    await pumpFrames(tester, 10);
    expect(terminal.attaches.single.written, 'qwen --auth-type qwen-subscription\r');
  });

  testWidgets('remote hosts keep manual Enter for Qwen', (tester) async {
    await open(tester, const AgentsPage(), 'acp:qwen', installed: true, isLocal: false);
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
    expect(terminal.attaches, isEmpty);
  });

  testWidgets('custom ACP instructions never become executable input', (tester) async {
    const id = 'acp:custom-demo';
    const hint = 'Read the setup guide:\nnpm i -g unrelated\necho extra';
    await open(tester, const AgentSettingsPage(backendId: id), id, hint: hint);
    expect(find.text(hint), findsOneWidget);
    expect(find.byType(AgentCommandBox), findsNothing);
  });

  testWidgets('a missing Pi must be detected as installed before enabling it', (tester) async {
    const id = 'acp:pi';
    await open(tester, const AgentSettingsPage(backendId: id), id, installVersion: '1.10.0');
    final toggle = find.byKey(const ValueKey('agent-settings-enabled'));
    expect(toggle, findsNothing);
    expect(find.text('安装'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('agent-settings-detect')));
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(toggle, findsOneWidget);
    expect(find.text('安装'), findsNothing);
    expect(find.byKey(const ValueKey('agent-settings-detect')), findsOneWidget);
  });

  testWidgets('every host-installable bundled agent is listed and installs through the host, not a terminal', (
    tester,
  ) async {
    for (final (id, label) in [
      ('acp:opencode', 'OpenCode'),
      ('acp:qwen', 'Qwen Code'),
      ('acp:kiro', 'Kiro'),
      ('acp:perch', 'Perch'),
      ('acp:devin', 'Devin'),
      ('claude', 'Claude Code'),
      ('codex', 'Codex'),
      ('acp:pi', 'Pi'),
      ('acp:agy', 'Antigravity'),
    ]) {
      final requests = <Map>[];
      await open(
        tester,
        const AgentsPage(),
        id,
        label: label,
        installVersion: '1.2.3',
        oauthAfterRefresh: id == 'acp:agy' ? 'missing' : null,
        answer: (request) {
          requests.add(request);
          return {'ok': true};
        },
      );
      expect(find.text(label), findsOneWidget, reason: '$id must be listed before installation');
      expect(find.byType(AgentCommandBox), findsNothing, reason: '$id has a host installer');
      await tester.tap(find.text('安装'));
      await pumpFrames(tester);
      expect(requests, hasLength(1), reason: '$id must issue exactly one install request');
      expect(requests.single['op'], 'install');
      expect(requests.single['backend'], id);
      expect(refreshes, 1, reason: '$id must be detected again after installation');
      expect(find.text('登录'), findsOneWidget, reason: '$id must offer sign-in after detection');
      expect(terminal.attaches, isEmpty);
      expect(terminal.created, isEmpty);
      ScaffoldMessenger.maybeOf(tester.element(find.byType(AgentsPage)))?.clearSnackBars();
    }
  });

  testWidgets('AGY with an inconclusive account check remains usable despite stale missing auth', (tester) async {
    await open(tester, const AgentsPage(), 'acp:agy', installed: true, auth: 'missing', oauth: 'unknown');
    expect(find.byKey(const ValueKey('agent-use-acp:agy')), findsOneWidget);
    expect(find.text(appL10n.commonSignIn), findsNothing);
    expect(find.text(appL10n.agentSignInAccount), findsNothing);
  });

  testWidgets('a legacy agent without a host install capability keeps manual guidance instead of an install action', (
    tester,
  ) async {
    await open(tester, const AgentSettingsPage(backendId: 'claude'), 'claude');
    expect(find.byKey(const ValueKey('agent-settings-install')), findsNothing);
    expect(find.text('安装'), findsNothing);
    expect(find.text(appL10n.agentBackendHowToInstall('Example')), findsOneWidget);
    expect(find.byType(AgentCommandBox), findsNothing);
    expect(terminal.attaches, isEmpty);
  });

  testWidgets('host installation streams progress, rejects duplicate taps and refreshes detection on success', (
    tester,
  ) async {
    const id = 'acp:kiro';
    final pending = Completer<Map<String, Object?>>();
    final requests = <Map>[];
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      installVersion: '1.2.3',
      installProgress: 'downloading Kiro',
      answer: (request) {
        requests.add(request);
        return pending.future;
      },
    );
    final install = find.byKey(const ValueKey('agent-settings-install'));
    final firstTap = tester.widget<ListPageRow>(install).onTap!;
    await tester.tap(install);
    await pumpFrames(tester);
    expect(requests, hasLength(1));
    expect(find.text('downloading Kiro'), findsOneWidget);
    final row = tester.widget<ListPageRow>(find.byKey(const ValueKey('agent-settings-install')));
    expect(row.onTap, isNull);
    firstTap();
    await tester.pump();
    expect(requests, hasLength(1));
    final container = ProviderScope.containerOf(tester.element(find.byType(AgentSettingsPage)), listen: false);
    expect(container.read(agentInstallsProvider)[id], 'downloading Kiro');

    pending.complete({'ok': true});
    await pumpFrames(tester);
    expect(container.read(agentInstallsProvider), isEmpty);
    expect(find.text('登录'), findsOneWidget);
    expect(find.text('downloading Kiro'), findsNothing);
    expect(terminal.attaches, isEmpty);
  });

  testWidgets('Codex install survives an unrelated key lookup finishing after the row was built', (
    tester,
  ) async {
    const id = 'codex';
    final keys = Completer<AgentApiKeys?>();
    final pending = Completer<Map<String, Object?>>();
    final requests = <Map>[];
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      installVersion: '1.2.3',
      keys: () => keys.future,
      answer: (request) {
        requests.add(request);
        return pending.future;
      },
    );
    final install = find.byKey(const ValueKey('agent-settings-install'));
    final renderedAction = tester.widget<ListPageRow>(install).onTap!;
    final container = ProviderScope.containerOf(tester.element(find.byType(AgentSettingsPage)), listen: false);
    expect(container.read(agentApiKeysProvider(id)).isLoading, isTrue);
    keys.complete(null);
    await pumpFrames(tester);
    expect(container.read(agentApiKeysProvider(id)).isLoading, isFalse);
    renderedAction();
    await pumpFrames(tester);
    expect(requests, hasLength(1));
    expect(requests.single['op'], 'install');
    expect(requests.single['backend'], id);
    expect(tester.widget<ListPageRow>(install).onTap, isNull);

    pending.complete({'ok': true});
    await pumpFrames(tester);
    expect(find.text(appL10n.agentBackendInstalled('Example')), findsOneWidget);
    expect(terminal.attaches, isEmpty);
  });

  testWidgets('a failed host install reports its tail and can be retried without restarting the page', (tester) async {
    const id = 'acp:perch';
    final requests = <Map>[];
    var installed = false;
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      installVersion: '1.2.3',
      installedAfterRefresh: () => installed,
      answer: (request) {
        requests.add(request);
        if (requests.length == 1)
          return {
            'ok': false,
            'tail': ['registry unavailable'],
          };
        installed = true;
        return {'ok': true};
      },
    );
    await tester.tap(find.text('安装'));
    await pumpFrames(tester);
    expect(requests, hasLength(1));
    expect(find.text(appL10n.agentBackendInstallFailed('registry unavailable')), findsOneWidget);
    expect(tester.widget<ListPageRow>(find.byKey(const ValueKey('agent-settings-install'))).onTap, isNotNull);
    ScaffoldMessenger.maybeOf(tester.element(find.byType(AgentSettingsPage)))?.clearSnackBars();

    await tester.tap(find.text('安装'));
    await pumpFrames(tester);
    expect(requests, hasLength(2));
    expect(requests.map((request) => request['backend']), [id, id]);
    expect(find.text(appL10n.agentBackendInstalled('Example')), findsOneWidget);
    expect(find.text('登录'), findsOneWidget);
    expect(terminal.attaches, isEmpty);
  });

  testWidgets('a host install timeout is retryable and never automatically replayed', (tester) async {
    const id = 'acp:devin';
    final pending = Completer<Map<String, Object?>>();
    final requests = <Map>[];
    var installed = false;
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      installVersion: '1.2.3',
      installedAfterRefresh: () => installed,
      answer: (request) {
        requests.add(request);
        if (requests.length == 1) return pending.future;
        installed = true;
        return {'ok': true};
      },
    );
    await tester.tap(find.text('安装'));
    await pumpFrames(tester);
    await tester.pump(const Duration(minutes: 10));
    await pumpFrames(tester);
    expect(requests, hasLength(1), reason: 'A timeout must not replay the installer');
    expect(find.text(appL10n.agentBackendInstallFailed(appL10n.agentOpenTimeout)), findsOneWidget);
    expect(tester.widget<ListPageRow>(find.byKey(const ValueKey('agent-settings-install'))).onTap, isNotNull);
    ScaffoldMessenger.maybeOf(tester.element(find.byType(AgentSettingsPage)))?.clearSnackBars();

    await tester.tap(find.text('安装'));
    await pumpFrames(tester);
    expect(requests, hasLength(2));
    expect(find.text(appL10n.agentBackendInstalled('Example')), findsOneWidget);
  });

  testWidgets('an install completing after a host switch cannot refresh or announce success on the new host', (
    tester,
  ) async {
    const id = 'acp:qwen';
    final pending = Completer<Map<String, Object?>>();
    final requests = <Map>[];
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      installVersion: '1.2.3',
      answer: (request) {
        requests.add(request);
        return pending.future;
      },
    );
    await tester.tap(find.text('安装'));
    await pumpFrames(tester);
    expect(requests, hasLength(1));
    final container = ProviderScope.containerOf(tester.element(find.byType(AgentSettingsPage)), listen: false);
    await switchHost(HostConnection(client: DshClient(_Host(null)), isLocal: false));
    await pumpFrames(tester);
    expect(container.read(agentBackendsRefreshProvider), 0);

    pending.complete({'ok': true});
    await pumpFrames(tester);
    expect(container.read(agentBackendsRefreshProvider), 0);
    expect(find.text(appL10n.agentBackendInstalled('Example')), findsNothing);
  });

  testWidgets('a detection timeout suppresses even an advertised installer until the person checks again', (
    tester,
  ) async {
    const id = 'acp:kiro';
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      hint: 'detection timed out',
      installVersion: '1.2.3',
    );
    expect(find.byKey(const ValueKey('agent-settings-install')), findsNothing);
    expect(find.textContaining('检测超时 · '), findsOneWidget);
    expect(find.text('重新检测'), findsOneWidget);
    await tester.tap(find.text('重新检测'));
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(find.text('登录'), findsOneWidget);
  });

  testWidgets('an unchecked Codex exposes installation only after an explicit detection includes it', (tester) async {
    const id = 'codex';
    await open(
      tester,
      AgentSettingsPage(backendId: id),
      id,
      unchecked: true,
      uncheckedAfterRefresh: () => false,
      installedAfterRefresh: () => false,
      installVersion: '1.2.3',
    );
    expect(find.text('尚未检测'), findsOneWidget);
    expect(find.byKey(const ValueKey('agent-settings-install')), findsNothing);

    await tester.tap(find.text('重新检测'));
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(find.byKey(const ValueKey('agent-settings-install')), findsOneWidget);
    expect(find.text('尚未检测'), findsNothing);
  });

  testWidgets('a detection timeout keeps re-check and the manual install command one expansion away', (tester) async {
    const id = 'acp:qwen';
    const command = 'npm i -g @qwen-code/qwen-code';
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
    const id = 'acp:qwen';
    await open(tester, const AgentSettingsPage(backendId: id), id, hint: 'npm install -g @qwen-code/qwen-code');
    await tester.tap(find.text('重新检测'));
    await pumpFrames(tester);
    expect(refreshes, 1);
    expect(find.byType(AgentCommandBox), findsNothing);
    await tester.tap(find.text('登录'));
    await pumpFrames(tester);
    expect(tester.widget<AgentCommandBox>(find.byType(AgentCommandBox)).command, 'qwen');
  });

  test('sign-in methods and trusted browser destinations stay scoped to the agent', () {
    final zh = lookupL10n(AppLocale.zhCN);
    expect(agentSignsInPerService('acp:pi'), isTrue);
    expect(agentSignsInPerService('codex'), isFalse);
    expect(agentTakesKeys('codex'), isTrue);
    expect(agentTakesKeys('acp:kiro'), isFalse);
    expect(agentApiKeyHint(zh, 'acp:agy'), zh.agentApiKeyGeminiHint);

    AgentBackendAuthView job(String backend, String url, {bool device = false}) => AgentBackendAuthView.fromJson({
      'backend': backend,
      'method': device ? 'device-code' : 'paste-code',
      'login': true,
      'loginId': 'job-1',
      'state': 'waiting',
      'url': url,
      if (device) 'code': 'ABCD-0123' else 'input': 'code',
    });

    for (final (id, url, device, valid) in [
      ('codex', 'https://auth.openai.com/codex/device', true, true),
      ('codex', 'https://auth.openai.com@other.invalid/x', true, false),
      ('acp:agy', 'https://accounts.google.com/o/oauth2/v2/auth?state=fake', false, true),
      ('acp:kiro', 'https://view.awsapps.com/start/#/device?user_code=RHPH-FPSV', true, true),
      ('acp:kiro', 'https://device.sso.us-east-1.amazonaws.com/?user_code=RHPH-FPSV', true, true),
      ('acp:kiro', 'https://view.awsapps.com/start-evil/#/device', true, false),
      ('acp:kiro', 'https://app.kiro.dev/signin?state=s&redirect_uri=http%3A%2F%2Flocalhost%3A3128', false, true),
      ('acp:kiro', 'https://app.kiro.dev:8443/signin?state=s', false, false),
      ('acp:perch', 'https://app.perchai.app/api/perch-terminal/cli-auth/start?provider=google', false, true),
      ('acp:perch', 'https://app.perchai.app/other', false, false),
      ('acp:devin', 'https://app.devin.ai/auth/cli/continue?state=s', false, true),
      ('acp:devin', 'https://app.devin.ai@evil.invalid/auth/cli/continue', false, false),
    ]) {
      expect(agentLoginPageUri(id, job(id, url, device: device)), valid ? Uri.parse(url) : null, reason: url);
    }
    expect(agentLoginPageUri('claude', job('acp:agy', 'https://accounts.google.com/o/oauth2/v2/auth')), isNull);

    final uncertain = AgentBackendInfo.fromJson({
      'id': 'acp:agy',
      'installed': true,
      'auth': 'missing',
      'oauth': 'unknown',
    });
    expect(uncertain.signInMissing, isFalse);
    expect(offerAgentSignIn(uncertain), isFalse);
    expect(agentSignInSummary(zh, uncertain).text, isNot(zh.agentSignInMissing));
    expect(agentKnownAccountAuth(uncertain, checked: 'missing', justSignedIn: true), 'unknown');
    expect(
      const AgentBackendInfo(id: 'acp:agy', label: 'agy', acp: true, installed: true, auth: 'missing').signInMissing,
      isTrue,
    );
  });

  testWidgets('Pi routes to its services and opens a provider device code', (tester) async {
    const id = 'acp:pi';
    await open(
      tester,
      const Scaffold(body: Text('open')),
      id,
      label: 'Pi',
      installed: true,
      answer: (request) => {
        'backend': id,
        'method': 'providers',
        'command': 'pi auth login',
        'login': true,
        'auth': 'ready',
        if (request['action'] == 'login') ...{
          'state': 'waiting',
          'loginId': 'login-1',
          'provider': 'github-copilot',
          'code': 'FLUTTER',
        } else
          'providers': [
            {'id': 'deepseek', 'name': 'DeepSeek', 'state': 'ready', 'via': 'api_key', 'source': 'stored'},
            {'id': 'github-copilot', 'name': 'GitHub Copilot', 'signIn': 'GitHub account'},
          ],
      },
    );
    Navigator.of(tester.element(find.text('open'))).push(AgentSignInPage.route(id));
    await pumpFrames(tester);
    expect(find.byType(AgentProvidersPage), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(appL10n.agentLoginTitle('Pi')), findsWidgets);
    expect(find.text(appL10n.agentProvidersConnected), findsOneWidget);
    expect(find.text('DeepSeek'), findsWidgets);
    await tester.ensureVisible(find.text('GitHub Copilot'));
    await tester.tap(find.text('GitHub Copilot'));
    await pumpFrames(tester);
    expect(find.text(appL10n.agentProviderLoginTitle('GitHub Copilot')), findsWidgets);
    expect(find.text('FLUTTER'), findsOneWidget);
    expect(find.text(appL10n.commonContinue), findsNothing);
  });

  testWidgets('Codex still offers native sign-in and API keys', (tester) async {
    await open(tester, const AgentSignInPage(backendId: 'codex'), 'codex', installed: true, label: 'Codex');
    expect(find.text(appL10n.agentLoginTitle('Codex')), findsWidgets);
    expect(find.text(appL10n.agentApiKeyUseAccount), findsWidgets);
    expect(find.textContaining('用账号登录'), findsOneWidget);
    expect(find.textContaining('API Key'), findsWidgets);
    expect(find.byType(AgentCommandBox), findsNothing);
  });

  List<String> browserCalls(WidgetTester tester) {
    const channel = MethodChannel('plugins.flutter.io/url_launcher');
    final calls = <String>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      calls.add((call.arguments as Map)['url'] as String);
      return true;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    return calls;
  }

  const devicePage = 'https://auth.openai.com/codex/device';
  for (final (id, method, url, isLocal) in [
    ('codex', 'device-code', devicePage, true),
    ('codex', 'device-code', devicePage, false),
    ('claude', 'paste-code', 'https://claude.com/oauth/authorize?state=fake', true),
    ('acp:agy', 'paste-code', 'https://accounts.google.com/o/oauth2/v2/auth?state=fake', false),
  ]) {
    testWidgets('browser handoff once for $id (local=$isLocal)', (tester) async {
      final browser = browserCalls(tester);
      var starts = 0;
      var polls = 0;
      final base = {'backend': id, 'method': method, 'login': true, 'auth': 'missing'};
      await open(
        tester,
        AgentSignInPage(backendId: id),
        id,
        installed: true,
        isLocal: isLocal,
        answer: (args) {
          if (args['action'] == 'login') {
            starts++;
            return {...base, 'loginId': 'job-1', 'state': 'starting'};
          } else if (args['action'] == 'cancel') {
            return {...base, 'loginId': 'job-1', 'state': 'cancelled'};
          } else if (args['loginId'] == 'job-1') {
            polls++;
            return {
              ...base,
              'loginId': 'job-1',
              'state': 'waiting',
              'url': url,
              if (id == 'codex') 'code': 'ABCD-0123' else 'input': 'code',
            };
          }
          return base;
        },
      );
      expect(browser, isEmpty);
      expect(starts, 0);
      await tester.tap(find.text('登录'));
      await tester.pump();
      await tester.pump(const Duration(seconds: 2));
      await tester.pump();
      expect(polls, 1);
      expect(browser, [url]);
      await tester.pump(const Duration(seconds: 2));
      await tester.pump();
      expect(polls, 2);
      expect(starts, 1);
      expect(browser, [url]);
      expect(terminal.attaches, isEmpty);
      await tester.pumpWidget(const SizedBox());
      await tester.pump();
    });
  }

  testWidgets('rejects an untrusted Codex challenge and cancels without opening a browser', (tester) async {
    final browser = browserCalls(tester);
    final actions = <String>[];
    const base = {'backend': 'codex', 'method': 'device-code', 'login': true, 'auth': 'missing'};
    await open(
      tester,
      const AgentSignInPage(backendId: 'codex'),
      'codex',
      installed: true,
      answer: (args) {
        final action = args['action'] as String;
        actions.add(action);
        return switch (action) {
          'login' => {
            ...base,
            'loginId': 'job-1',
            'state': 'waiting',
            'code': 'ABCD-0123',
            'url': 'https://auth.openai.com@other.invalid/codex/device',
          },
          'cancel' => {...base, 'loginId': 'job-1', 'state': 'cancelled'},
          _ => base,
        };
      },
    );
    await tester.tap(find.text('登录'));
    await pumpFrames(tester, 10);
    expect(actions, ['status', 'login', 'cancel']);
    expect(browser, isEmpty);
    expect(find.text('ABCD-0123'), findsNothing);
    expect(terminal.attaches, isEmpty);
  });

  testWidgets('a cancelled login cannot open its late browser challenge', (tester) async {
    final browser = browserCalls(tester);
    final challenge = Completer<Map<String, Object?>>();
    final actions = <String>[];
    const base = {'backend': 'codex', 'method': 'device-code', 'login': true, 'auth': 'missing'};
    await open(
      tester,
      const AgentSignInPage(backendId: 'codex'),
      'codex',
      installed: true,
      answer: (args) {
        final action = args['action'] as String;
        actions.add(action);
        return switch (action) {
          'login' => challenge.future,
          'cancel' => {...base, 'loginId': 'job-1', 'state': 'cancelled'},
          _ => base,
        };
      },
    );
    await tester.tap(find.text('登录'));
    await pumpFrames(tester, 10);
    await tester.tap(find.text('取消'));
    await tester.pump();
    challenge.complete({...base, 'loginId': 'job-1', 'state': 'waiting', 'url': devicePage, 'code': 'ABCD-0123'});
    await pumpFrames(tester, 10);
    expect(actions, ['status', 'login', 'cancel']);
    expect(browser, isEmpty);
    expect(terminal.attaches, isEmpty);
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
    expect(terminalAgentSetup.containsKey('acp:gemini'), isFalse);
    expect(agentLoginCommand('acp:gemini'), isNull);
    expect(offerAgentSignIn(agent('acp:gemini', installed: true)), isFalse);
    expect(offerAgentSignIn(agent('acp:pi', auth: 'unknown')), isTrue);
    expect(offerAgentSignIn(agent('acp:agy', auth: 'missing')), isTrue);
  });

  testWidgets('Flutter automated sign-in for Kiro, Perch and Devin never opens a terminal', (tester) async {
    final browser = browserCalls(tester);
    final kiroRequests = <Map>[];
    await open(
      tester,
      const AgentSignInPage(backendId: 'acp:kiro'),
      'acp:kiro',
      label: 'Kiro CLI',
      installed: true,
      oauth: 'missing',
      answer: (request) {
        kiroRequests.add(request);
        if (request['action'] == 'login') {
          return {
            'backend': 'acp:kiro',
            'method': request['provider'] == 'portal' ? 'paste-code' : 'device-code',
            'login': true,
            'auth': 'missing',
            'loginId': 'k-1',
            'state': 'waiting',
            'url': 'https://app.kiro.dev/signin?state=s&redirect_uri=http%3A%2F%2Flocalhost%3A3128',
            'input': 'code',
          };
        }
        return {
          'backend': 'acp:kiro',
          'method': 'device-code',
          'login': true,
          'auth': 'missing',
          'providers': [
            {'id': 'portal', 'name': 'Kiro', 'signIn': 'browser'},
            {'id': 'device', 'name': 'AWS Builder ID', 'signIn': 'device-code'},
          ],
        };
      },
    );
    expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
    expect(find.text('AWS Builder ID'), findsOneWidget);
    await tester.tap(find.text(appL10n.agentApiKeyUseAccount));
    await pumpFrames(tester);
    expect(kiroRequests.last['provider'], 'portal');
    expect(browser.last, contains('https://app.kiro.dev/signin'));
    expect(terminal.attaches, isEmpty);

    await open(
      tester,
      const AgentSignInPage(backendId: 'acp:perch'),
      'acp:perch',
      label: 'Perch',
      installed: true,
      oauth: 'missing',
      answer: (request) {
        if (request['action'] == 'login') {
          return {
            'backend': 'acp:perch',
            'method': 'paste-code',
            'login': true,
            'auth': 'missing',
            'loginId': 'p-1',
            'state': 'waiting',
            'provider': request['provider'],
            'url': 'https://app.perchai.app/api/perch-terminal/cli-auth/start?provider=github',
            'input': 'code',
          };
        }
        return {
          'backend': 'acp:perch',
          'method': 'paste-code',
          'login': true,
          'auth': 'missing',
          'providers': [
            {'id': 'google', 'name': 'Google', 'signIn': 'oauth'},
            {'id': 'github', 'name': 'GitHub', 'signIn': 'oauth'},
          ],
        };
      },
    );
    expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
    await tester.tap(find.byKey(const ValueKey('agent-sign-in-method-github')));
    await pumpFrames(tester);
    expect(browser.last, contains('https://app.perchai.app/api/perch-terminal/cli-auth/start'));
    expect(terminal.attaches, isEmpty);

    await open(
      tester,
      const AgentSignInPage(backendId: 'acp:devin'),
      'acp:devin',
      label: 'Devin',
      installed: true,
      oauth: 'missing',
      answer: (request) {
        if (request['action'] == 'login') {
          return {
            'backend': 'acp:devin',
            'method': 'paste-code',
            'login': true,
            'auth': 'missing',
            'loginId': 'd-1',
            'state': 'waiting',
            'url': 'https://app.devin.ai/auth/cli/continue?state=s',
            'input': 'code',
          };
        }
        return {'backend': 'acp:devin', 'method': 'paste-code', 'login': true, 'auth': 'missing'};
      },
    );
    expect(find.byKey(const ValueKey('agent-start-login')), findsNothing);
    await tester.tap(find.text(appL10n.agentApiKeyUseAccount));
    await pumpFrames(tester);
    expect(browser.last, contains('https://app.devin.ai/auth/cli/continue'));
    expect(terminal.attaches, isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
}
