// The Android single-account Agent sign-in: Dart owns the channel, status
// check, login job, polling, pasted code, clipboard, browser, key switches,
// terminal handoff and every stale-callback fence; Kotlin gets translated rows.
//
//   flutter test test/remote/native_agent_sign_in_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/terminal_state.dart';
import 'package:dsh_app/ui/remote/agent_api_keys_page.dart';
import 'package:dsh_app/ui/remote/agent_providers_page.dart';
import 'package:dsh_app/ui/remote/agent_sign_in_page.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_app/ui/remote/native_agent_sign_in_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/terminal/terminal_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../agents/fake_agent_server.dart';
import '../chat/support/harness.dart';
import '../support/native_page_views.dart';
import '../terminal/support.dart' show FakeTerminalBackend, terminalOverrides;

const _devicePage = 'https://auth.openai.com/codex/device';
const _googlePage = 'https://accounts.google.com/o/oauth2/v2/auth?state=fake';

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Launcher extends StatelessWidget {
  const _Launcher({required this.backendId, this.choose = false});
  final String backendId;
  final bool choose;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: FilledButton(
        key: const ValueKey('open-sign-in'),
        onPressed: () => Navigator.of(context).push(AgentSignInPage.route(backendId, choose: choose)),
        child: const Text('open'),
      ),
    ),
  );
}

class _Rig {
  _Rig(this.views, this.host, this.connection, this.container, this.terminal);
  final NativePageViews views;
  final _Host host;
  final StateProvider<AsyncValue<HostConnection?>> connection;
  final ProviderContainer container;
  final FakeTerminalBackend terminal;
}

typedef _Held = ({FakeAgentSocket socket, Map<String, Object?> request});

AgentBackendInfo _backend(String id, {String label = 'Codex', String? auth = 'missing', AgentApiKey? apiKey}) =>
    AgentBackendInfo(id: id, label: label, acp: id.startsWith('acp:'), installed: true, auth: auth, apiKey: apiKey);

Map<String, Object?> _codex({String auth = 'missing'}) => {
  'backend': 'codex',
  'method': 'device-code',
  'login': true,
  'auth': auth,
};

Map<String, Object?> _codexJob({String state = 'waiting', String loginId = 'job-1', List<String> tail = const []}) => {
  ..._codex(),
  'loginId': loginId,
  'state': state,
  if (state == 'waiting') 'url': _devicePage,
  if (state == 'waiting') 'code': 'ABCD-0123',
  'tail': tail,
};

Map<String, Object?> _agy() => {
  'backend': 'acp:agy',
  'method': 'paste-code',
  'command': 'agy acp --login',
  'login': true,
  'auth': 'missing',
};

Map<String, Object?> _agyJob({String state = 'waiting'}) => {
  ..._agy(),
  'loginId': 'job-1',
  'state': state,
  if (state == 'waiting') 'url': _googlePage,
  if (state == 'waiting') 'input': 'code',
};

void _reply(FakeAgentSocket socket, Map<String, Object?> request, Object? result) =>
    socket.push({'id': request['id'], 'ok': true, 'result': result});

void _fail(FakeAgentSocket socket, Map<String, Object?> request, String message, {String code = 'failed'}) =>
    socket.push({
      'id': request['id'],
      'ok': false,
      'error': {'code': code, 'message': message},
    });

/// `status` without a login id is the page's check; with one it is a poll.
void _serve(
  FakeAgentServer server, {
  required Map<String, Object?> Function() status,
  Map<String, Object?> Function()? login,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onLogin,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onPoll,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onSubmit,
}) {
  server.handlers['auth'] = (request, socket) {
    switch (request['action']) {
      case 'status' when request['loginId'] == null:
        _reply(socket, request, status());
      case 'status':
        if (onPoll != null) {
          onPoll(socket, request);
        } else {
          _reply(socket, request, login?.call() ?? status());
        }
      case 'login':
        if (onLogin != null) {
          onLogin(socket, request);
        } else {
          _reply(socket, request, login?.call() ?? status());
        }
      case 'submit':
        if (onSubmit != null) {
          onSubmit(socket, request);
        } else {
          _reply(socket, request, login?.call() ?? status());
        }
      case 'cancel':
        _reply(socket, request, {..._codex(), 'loginId': request['loginId'], 'state': 'cancelled'});
      default:
        _reply(socket, request, status());
    }
  };
}

List<Map<String, Object?>> _requests(FakeAgentServer server, String action) => [
  for (final request in server.requests)
    if (request['op'] == 'auth' && request['action'] == action) request,
];

List<Map<String, Object?>> _checks(FakeAgentServer server) =>
    _requests(server, 'status').where((r) => r['loginId'] == null).toList();

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions);

bool _rowsMention(NativePageViews views, String text) =>
    views.settingsRows.any((row) => row.values.any((value) => value is String && value.contains(text)));

class _Clipboard {
  _Clipboard(WidgetTester tester) {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') {
        writes.add((call.arguments as Map)['text'] as String);
      } else if (call.method == 'Clipboard.getData') {
        return {'text': read};
      }
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
  }
  final writes = <String>[];
  String? read;
}

List<String> _browser(WidgetTester tester) {
  const channel = MethodChannel('plugins.flutter.io/url_launcher');
  final calls = <String>[];
  tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
    if (call.method == 'launch') calls.add((call.arguments as Map)['url'] as String);
    return true;
  });
  addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
  return calls;
}

Future<_Rig> _pump(
  WidgetTester tester, {
  required FakeAgentServer server,
  String backendId = 'codex',
  List<AgentBackendInfo> Function()? backends,
  FutureOr<AgentApiKeys?> Function()? keys,
  FutureOr<ModelChannels?> Function()? channels,
  String os = 'android',
  bool choose = false,
  bool failSettings = false,
  _Host? host,
  StateProvider<AsyncValue<HostConnection?>>? connection,
}) async {
  final hostController = host ?? _Host(HostRef.local);
  final conn =
      connection ??
      StateProvider<AsyncValue<HostConnection?>>(
        (ref) => AsyncData<HostConnection?>(HostConnection(client: server.client(), isLocal: true)),
      );
  final terminal = FakeTerminalBackend();
  final views = NativePageViews(tester)..failSettings = failSettings;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      _Launcher(backendId: backendId, choose: choose),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => hostController),
        activeConnectionProvider.overrideWith((ref) => ref.watch(conn)),
        agentBackendsProvider.overrideWith((ref) async {
          ref.watch(agentBackendsRefreshProvider);
          return AgentBackendsSnapshot(backends: backends?.call() ?? [_backend(backendId)], live: const []);
        }),
        agentApiKeysProvider.overrideWith((ref, id) async => keys?.call()),
        modelChannelsProvider.overrideWith((ref) async => channels?.call()),
        hostTerminalsProvider.overrideWith((ref) async => true),
        settingsProvider.overrideWith(TestSettings.new),
        ...terminalOverrides(terminal),
      ],
    ),
  );
  await _settle(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  await tester.tap(find.byKey(const ValueKey('open-sign-in')));
  await _settle(tester);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
  return _Rig(views, hostController, conn, container, terminal);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  test('public helpers keep their contracts', () {
    expect(agentTakesKeys('codex'), isTrue);
    expect(agentTakesKeys('acp:kiro'), isFalse);
    expect(agentApiKeyHint(zh, 'acp:agy'), zh.agentApiKeyGeminiHint);
    final job = AgentBackendAuthView.fromJson(_codexJob());
    expect(agentLoginPageUri('codex', job), Uri.parse(_devicePage));
    final hostile = AgentBackendAuthView.fromJson({..._codexJob(), 'url': 'https://auth.openai.com@other.invalid/x'});
    expect(agentLoginPageUri('codex', hostile), isNull);
    final agy = AgentBackendAuthView.fromJson(_agyJob());
    expect(agentLoginPageUri('acp:agy', agy), Uri.parse(_googlePage));
    expect(agentLoginPageUri('claude', agy), isNull);

    // Kiro device-code and browser portal URLs.
    final kiroDevice = AgentBackendAuthView.fromJson({
      'backend': 'acp:kiro',
      'method': 'device-code',
      'login': true,
      'loginId': 'k1',
      'state': 'waiting',
      'url': 'https://view.awsapps.com/start/#/device?user_code=RHPH-FPSV',
      'code': 'RHPH-FPSV',
    });
    expect(agentLoginPageUri('acp:kiro', kiroDevice)?.host, 'view.awsapps.com');
    final kiroSso = AgentBackendAuthView.fromJson({
      'backend': 'acp:kiro',
      'method': 'device-code',
      'login': true,
      'loginId': 'k2',
      'state': 'waiting',
      'url': 'https://device.sso.us-east-1.amazonaws.com/?user_code=RHPH-FPSV',
      'code': 'RHPH-FPSV',
    });
    expect(agentLoginPageUri('acp:kiro', kiroSso)?.host, 'device.sso.us-east-1.amazonaws.com');
    final kiroBadDevice = AgentBackendAuthView.fromJson({
      'backend': 'acp:kiro',
      'method': 'device-code',
      'login': true,
      'loginId': 'k3',
      'state': 'waiting',
      'url': 'https://view.awsapps.com/start-evil/#/device',
      'code': 'RHPH-FPSV',
    });
    expect(agentLoginPageUri('acp:kiro', kiroBadDevice), isNull);
    final kiroPortal = AgentBackendAuthView.fromJson({
      'backend': 'acp:kiro',
      'method': 'paste-code',
      'login': true,
      'loginId': 'k4',
      'state': 'waiting',
      'url': 'https://app.kiro.dev/signin?state=s&redirect_uri=http%3A%2F%2Flocalhost%3A3128',
      'input': 'code',
    });
    expect(agentLoginPageUri('acp:kiro', kiroPortal)?.host, 'app.kiro.dev');
    final kiroBadPortal = AgentBackendAuthView.fromJson({
      'backend': 'acp:kiro',
      'method': 'paste-code',
      'login': true,
      'loginId': 'k5',
      'state': 'waiting',
      'url': 'https://app.kiro.dev:8443/signin?state=s',
      'input': 'code',
    });
    expect(agentLoginPageUri('acp:kiro', kiroBadPortal), isNull);

    // Perch and Devin URLs.
    final perch = AgentBackendAuthView.fromJson({
      'backend': 'acp:perch',
      'method': 'paste-code',
      'login': true,
      'loginId': 'p1',
      'state': 'waiting',
      'url': 'https://app.perchai.app/api/perch-terminal/cli-auth/start?provider=google',
      'input': 'code',
    });
    expect(agentLoginPageUri('acp:perch', perch)?.host, 'app.perchai.app');
    final perchSpoof = AgentBackendAuthView.fromJson({
      'backend': 'acp:perch',
      'method': 'paste-code',
      'login': true,
      'loginId': 'p2',
      'state': 'waiting',
      'url': 'https://app.perchai.app/other',
      'input': 'code',
    });
    expect(agentLoginPageUri('acp:perch', perchSpoof), isNull);
    final devin = AgentBackendAuthView.fromJson({
      'backend': 'acp:devin',
      'method': 'paste-code',
      'login': true,
      'loginId': 'd1',
      'state': 'waiting',
      'url': 'https://app.devin.ai/auth/cli/continue?state=s',
      'input': 'code',
    });
    expect(agentLoginPageUri('acp:devin', devin)?.host, 'app.devin.ai');
    final devinSpoof = AgentBackendAuthView.fromJson({
      'backend': 'acp:devin',
      'method': 'paste-code',
      'login': true,
      'loginId': 'd2',
      'state': 'waiting',
      'url': 'https://app.devin.ai@evil.invalid/auth/cli/continue',
      'input': 'code',
    });
    expect(agentLoginPageUri('acp:devin', devinSpoof), isNull);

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
    expect(_backend('acp:agy').signInMissing, isTrue);
  });

  testWidgets('checking, title, summary, account and key rows, and the new-chats note', (tester) async {
    final server = FakeAgentServer();
    final held = <_Held>[];
    server.handlers['auth'] = (request, socket) => held.add((socket: socket, request: request));
    final rig = await _pump(tester, server: server);
    expect(find.byType(NativeAgentSignInPage), findsOneWidget);
    expect(rig.views.settings!['title'], zh.agentLoginTitle('Codex'));
    expect(rig.views.settings!['subtitle'], isNull);
    expect(rig.views.settingsRow('agent-sign-in-checking')['title'], zh.agentLoginChecking);
    expect(held.single.request['action'], 'status');
    expect(held.single.request['backend'], 'codex');

    _reply(held.single.socket, held.single.request, _codex());
    await _settle(tester);
    expect(rig.views.settings!['subtitle'], zh.agentSignInMissing);
    expect(rig.views.settingsRows.map((r) => r['id']), [
      'agent-sign-in-method-account',
      'agent-sign-in-keys',
      'agent-sign-in-note',
    ]);
    final account = rig.views.settingsRow('agent-sign-in-method-account');
    expect(account['title'], zh.agentApiKeyUseAccount);
    expect(account['detail'], zh.agentApiKeyAccountBrowser);
    expect(account['enabled'], isTrue);
    expect(account['icon'], AppIcons.account.codePoint);
    final keys = rig.views.settingsRow('agent-sign-in-keys');
    expect(keys['title'], zh.agentApiKeyUse);
    expect(keys['detail'], zh.agentApiKeyCodexHint);
    expect(rig.views.settingsRow('agent-sign-in-note')['title'], zh.agentApiKeyNewChatsOnly);
  });

  testWidgets('a failed status check retries in place', (tester) async {
    final server = FakeAgentServer();
    var fail = true;
    _serve(server, status: _codex);
    final serve = server.handlers['auth']!;
    server.handlers['auth'] = (request, socket) {
      if (fail && request['action'] == 'status') {
        _fail(socket, request, 'status broke');
      } else {
        serve(request, socket);
      }
    };
    final rig = await _pump(tester, server: server);
    expect(rig.views.settingsRow('agent-sign-in-error')['title'], zh.agentLoginFailed);
    expect(rig.views.settingsRow('agent-sign-in-error')['detail'], 'status broke');
    fail = false;
    await rig.views.settingsTap('agent-sign-in-check-retry');
    await _settle(tester);
    expect(_checks(server), hasLength(2));
    expect(rig.views.settingsRow('agent-sign-in-method-account')['title'], zh.agentApiKeyUseAccount);
  });

  testWidgets('a missing backend and no connection keep native states', (tester) async {
    final server = FakeAgentServer();
    _serve(server, status: _codex);
    final gone = await _pump(tester, server: server, backends: () => const []);
    expect(gone.views.settingsRow('agent-sign-in-gone')['title'], zh.agentSettingsGone);
    await tester.pumpWidget(const SizedBox.shrink());

    final offline = await _pump(
      tester,
      server: FakeAgentServer(),
      connection: StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData<HostConnection?>(null)),
    );
    expect(offline.views.settingsRow('offline')['title'], zh.commonEngineUnreachable);
    expect(offline.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-checking'), isFalse);
  });

  testWidgets('Codex device code opens once, copies for 1.5s, polls every 2s and finishes', (tester) async {
    final clipboard = _Clipboard(tester);
    final browser = _browser(tester);
    final server = FakeAgentServer();
    final polls = <Map<String, Object?>>[];
    var done = false;
    _serve(
      server,
      status: _codex,
      login: _codexJob,
      onPoll: (socket, request) {
        polls.add(request);
        _reply(socket, request, done ? _codexJob(state: 'completed') : _codexJob());
      },
    );
    final rig = await _pump(tester, server: server);
    await rig.views.settingsTap('agent-sign-in-method-account');
    final login = _requests(server, 'login').single;
    expect(login['backend'], 'codex');
    expect(login.containsKey('force'), isFalse);
    expect(browser, [_devicePage]);
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginEnterCode);
    expect(rig.views.settingsRow('agent-sign-in-copy-code')['title'], 'ABCD-0123');
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isFalse);

    await rig.views.settingsTap('agent-sign-in-copy-code');
    expect(clipboard.writes, ['ABCD-0123']);
    expect(rig.views.settingsRow('agent-sign-in-copy-code')['detail'], zh.commonCopied);
    await tester.pump(const Duration(milliseconds: 1500));
    await tester.pump();
    expect(rig.views.settingsRow('agent-sign-in-copy-code')['detail'], zh.agentLoginTapToCopy);

    await rig.views.settingsTap('agent-sign-in-copy-link');
    expect(clipboard.writes.last, _devicePage);
    await rig.views.settingsTap('agent-sign-in-open');
    expect(clipboard.writes.last, 'ABCD-0123');
    expect(browser, [_devicePage, _devicePage]);

    expect(polls, isNotEmpty);
    expect(polls.every((p) => p['loginId'] == 'job-1'), isTrue);
    final before = polls.length;
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(polls, hasLength(before + 1));
    expect(browser, hasLength(2), reason: 'polling the same challenge never reopens the browser');

    done = true;
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginSignedIn('Codex'));
    expect(rig.container.read(agentBackendsRefreshProvider), greaterThan(0));
  });

  testWidgets('cancel releases the starting login and its late challenge cannot open', (tester) async {
    final browser = _browser(tester);
    final server = FakeAgentServer();
    final held = <_Held>[];
    _serve(server, status: _codex, onLogin: (socket, request) => held.add((socket: socket, request: request)));
    final rig = await _pump(tester, server: server);
    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginStarting);
    await rig.views.settingsTap('agent-sign-in-cancel');
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-flow-status'), isFalse);
    _reply(held.single.socket, held.single.request, _codexJob());
    await _settle(tester);
    expect(_requests(server, 'cancel').single['loginId'], 'job-1');
    expect(browser, isEmpty);
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-copy-code'), isFalse);
  });

  testWidgets('agy code is edited in a Flutter dialog, never in native rows; invalid then accepted', (tester) async {
    final browser = _browser(tester);
    final server = FakeAgentServer();
    final submits = <Map<String, Object?>>[];
    _serve(
      server,
      status: _agy,
      login: _agyJob,
      onSubmit: (socket, request) {
        submits.add(request);
        if (submits.length == 1) {
          _fail(socket, request, 'bad code', code: 'bad-request');
        } else {
          _reply(socket, request, _agyJob(state: 'completed'));
        }
      },
    );
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'acp:agy',
      backends: () => [
        AgentBackendInfo(
          id: 'acp:agy',
          label: 'Antigravity',
          acp: true,
          installed: true,
          auth: 'missing',
          oauth: submits.length < 2 ? 'missing' : 'ok',
        ),
      ],
    );
    expect(rig.views.settingsRow('agent-sign-in-method-account')['title'], zh.agentSignInGoogle);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['detail'], zh.agentSignInGoogleHint);
    expect(rig.views.settingsRow('agent-sign-in-keys')['title'], zh.agentApiKeyUseGemini);
    expect(rig.views.settingsRow('agent-sign-in-method-terminal')['title'], zh.agentSignInTerminal);

    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(browser, [_googlePage]);
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentSignInGooglePaste);
    expect(rig.views.settingsRow('agent-sign-in-code')['detail'], '4/0A…');
    expect(rig.views.settingsRow('agent-sign-in-done')['enabled'], isFalse);

    await rig.views.settingsTap('agent-sign-in-code');
    final field = tester.widget<TextField>(find.byType(TextField));
    expect(field.autocorrect, isFalse);
    expect(field.enableIMEPersonalizedLearning, isFalse);
    await tester.enterText(find.byType(TextField), '4/secret-code');
    await tester.pump();
    expect(_rowsMention(rig.views, '4/secret-code'), isFalse);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDone));
    await _settle(tester);
    expect(submits.single['code'], '4/secret-code');
    expect(submits.single['loginId'], 'job-1');
    expect(submits.single['backend'], 'acp:agy');
    expect(rig.views.settingsRow('agent-sign-in-code-error')['title'], zh.agentSignInGoogleCodeInvalid);
    expect(rig.views.settingsRow('agent-sign-in-code')['detail'], '••••\n${zh.agentSignInGoogleCodeInvalid}');
    expect(rig.views.settingsRow('agent-sign-in-code')['detailColor'], isNotNull);
    expect(_rowsMention(rig.views, '4/secret-code'), isFalse);

    await rig.views.settingsTap('agent-sign-in-done');
    await _settle(tester);
    expect(submits, hasLength(2));
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginSignedIn('Antigravity'));
    // The independent inventory now sees the login. The previous per-page
    // check still says missing and must not open a second browser challenge.
    expect(rig.views.settings!['subtitle'], zh.agentSignInAccount);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isFalse);
    await rig.views.settingsTap('agent-sign-in-agy-refresh');
    await _settle(tester);
    expect(rig.views.settings!['subtitle'], zh.agentSignInAccount);
    expect(browser, hasLength(1));
  });

  testWidgets('back from the browser fills the code without submitting it', (tester) async {
    final clipboard = _Clipboard(tester)..read = '4/0Apasted-code';
    _browser(tester);
    final server = FakeAgentServer();
    _serve(server, status: _agy, login: _agyJob);
    final rig = await _pump(tester, server: server, backendId: 'acp:agy', backends: () => [_backend('acp:agy')]);
    await rig.views.settingsTap('agent-sign-in-method-account');
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await _settle(tester);
    expect(rig.views.settingsRow('agent-sign-in-code')['detail'], '••••');
    expect(rig.views.settingsRow('agent-sign-in-done')['enabled'], isTrue);
    expect(_requests(server, 'submit'), isEmpty);
    expect(_rowsMention(rig.views, clipboard.read!), isFalse);
  });

  testWidgets('Claude on an older Host shows the command, copies it and types it into the terminal', (tester) async {
    final clipboard = _Clipboard(tester);
    final server = FakeAgentServer();
    server.handlers['auth'] = (request, socket) => _fail(socket, request, 'old host', code: 'unknown-op');
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'claude',
      backends: () => [_backend('claude', label: 'Claude Code')],
    );
    final account = rig.views.settingsRow('agent-sign-in-method-account');
    expect(account['detail'], zh.agentSignInRunOnHost('claude login'));
    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginOnHost('Claude Code'));
    expect(rig.views.settingsRow('agent-sign-in-host-command')['title'], 'claude login');

    await rig.views.settingsTap('agent-sign-in-host-command');
    expect(clipboard.writes, ['claude login']);
    expect(find.text(zh.commonCopied), findsOneWidget);

    await rig.views.settingsTap('agent-sign-in-terminal');
    await _settle(tester);
    expect(find.byType(TerminalPage), findsOneWidget);
    expect(rig.terminal.attaches.single.written, 'claude login', reason: 'typed, never run');
    Navigator.of(tester.element(find.byType(TerminalPage))).pop();
    await _settle(tester);
    expect(rig.container.read(agentBackendsRefreshProvider), 1);
  });

  testWidgets('Kiro starts its login in the Host terminal and re-checks on return (legacy Host fallback)', (
    tester,
  ) async {
    final server = FakeAgentServer();
    const status = {'backend': 'acp:kiro', 'method': 'terminal', 'command': 'kiro-cli login', 'login': false};
    _serve(server, status: () => {...status, 'auth': 'unknown'});
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'acp:kiro',
      backends: () => [_backend('acp:kiro', label: 'Kiro', auth: 'unknown')],
    );
    expect(rig.views.settingsRow('agent-sign-in-start')['title'], zh.agentStartLogin);
    expect(rig.views.settingsRow('agent-sign-in-start')['detail'], zh.agentLoginLinkHint);
    expect(rig.views.settingsRow('agent-sign-in-terminal-hint')['detail'], zh.agentSignInTerminalRun);
    expect(rig.views.settingsRow('agent-sign-in-host-command')['title'], 'kiro-cli login');
    expect(rig.views.settingsRow('agent-sign-in-headless')['detail'], 'kiro-cli login --use-device-flow');
    expect(rig.views.settingsRow('agent-sign-in-kiro-refresh')['title'], zh.engineAccountRefresh);
    final checks = _checks(server).length;

    await rig.views.settingsTap('agent-sign-in-start');
    await _settle(tester);
    expect(find.byType(TerminalPage), findsOneWidget);
    expect(rig.terminal.attaches.single.written, 'kiro-cli login\r');
    Navigator.of(tester.element(find.byType(TerminalPage))).pop();
    await _settle(tester);
    expect(rig.container.read(agentBackendsRefreshProvider), 1);
    expect(_checks(server), hasLength(checks + 1));
    expect(rig.views.settingsRow('agent-sign-in-start')['enabled'], isTrue);
  });

  testWidgets('back to the account from a key: busy, duplicate refused, failure and success', (tester) async {
    final server = FakeAgentServer();
    _serve(server, status: () => _codex(auth: 'ok'));
    final uses = <_Held>[];
    server.handlers['api-key-use'] = (request, socket) => uses.add((socket: socket, request: request));
    const keys = AgentApiKeys(
      backend: 'codex',
      active: 'k1',
      keys: [AgentApiKey(id: 'k1', name: 'work', keyTail: 'abcd')],
    );
    final rig = await _pump(
      tester,
      server: server,
      keys: () => keys,
      backends: () => [_backend('codex', auth: 'ok')],
    );
    expect(rig.views.settings!['subtitle'], 'API Key …abcd · work');
    expect(rig.views.settingsRow('agent-sign-in-keys')['icon'], AppIcons.selected.codePoint);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['icon'], AppIcons.account.codePoint);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isTrue);
    final stale = _actions(tester);

    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(uses, hasLength(1));
    expect(uses.single.request['backend'], 'codex');
    expect(uses.single.request.containsKey('keyId'), isTrue);
    expect(uses.single.request['keyId'], isNull);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['detail'], zh.commonInProgress);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-sign-in-keys')['enabled'], isFalse);
    await stale['agent-sign-in-method-account']!(true);
    await _settle(tester);
    expect(uses, hasLength(1));

    _fail(uses.single.socket, uses.single.request, 'nope');
    await _settle(tester);
    expect(find.text(zh.agentApiKeySwitchFailed('nope')), findsOneWidget);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isTrue);
    ScaffoldMessenger.maybeOf(tester.element(find.byType(NativeAgentSignInPage)))?.clearSnackBars();
    await _settle(tester);

    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(uses, hasLength(2));
    _reply(uses.last.socket, uses.last.request, {'backend': 'codex'});
    await _settle(tester);
    expect(find.text(zh.agentSignInUsesAccount), findsOneWidget);
    expect(_requests(server, 'login'), isEmpty);
  });

  testWidgets('switching accounts confirms before a forced Codex sign-in', (tester) async {
    _browser(tester);
    final server = FakeAgentServer();
    _serve(
      server,
      status: () => _codex(auth: 'ok'),
      login: _codexJob,
    );
    final rig = await _pump(
      tester,
      server: server,
      backends: () => [_backend('codex', auth: 'ok')],
    );
    expect(rig.views.settingsRow('agent-sign-in-method-account')['icon'], AppIcons.selected.codePoint);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-sign-in-switch')['detail'], zh.agentSignInSwitchCodex);

    await rig.views.settingsTap('agent-sign-in-switch');
    expect(find.text(zh.agentSignInSwitchTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(_requests(server, 'login'), isEmpty);

    await rig.views.settingsTap('agent-sign-in-switch');
    await tester.tap(find.widgetWithText(FilledButton, zh.agentSignInSwitchConfirm));
    await _settle(tester);
    expect(_requests(server, 'login').single['force'], isTrue);
    expect(rig.views.settingsRow('agent-sign-in-copy-code')['title'], 'ABCD-0123');
  });

  testWidgets('a failed login shows its reason and Host lines; close and retry', (tester) async {
    final server = FakeAgentServer();
    var logins = 0;
    _serve(
      server,
      status: _codex,
      onLogin: (socket, request) {
        logins++;
        if (logins == 1) {
          _fail(socket, request, 'busy', code: 'auth-busy');
        } else {
          _reply(socket, request, _codexJob(state: 'failed', tail: ['line one', 'line two']));
        }
      },
    );
    final rig = await _pump(tester, server: server);
    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginBusy);
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['icon'], AppIcons.error.codePoint);
    await rig.views.settingsTap('agent-sign-in-retry');
    expect(logins, 2);
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginFailed);
    expect(rig.views.settingsRow('agent-sign-in-tail')['detail'], 'line one\nline two');
    await rig.views.settingsTap('agent-sign-in-close');
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-flow-status'), isFalse);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['enabled'], isTrue);
  });

  testWidgets('a host round-trip cancels the waiting login and old results and rows are ignored', (tester) async {
    final clipboard = _Clipboard(tester);
    _browser(tester);
    final host = _Host(HostRef.local);
    final server = FakeAgentServer();
    final polls = <_Held>[];
    _serve(
      server,
      status: _codex,
      login: _codexJob,
      onPoll: (socket, request) => polls.add((socket: socket, request: request)),
    );
    final rig = await _pump(tester, server: server, host: host);
    await rig.views.settingsTap('agent-sign-in-method-account');
    final old = _actions(tester);
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(polls, hasLength(1));
    final checks = _checks(server).length;

    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(_requests(server, 'cancel').single['loginId'], 'job-1');
    host.switchTo(HostRef.local);
    await _settle(tester);
    expect(_checks(server).length, greaterThan(checks));
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-copy-code'), isFalse);

    _reply(polls.single.socket, polls.single.request, _codexJob(state: 'completed'));
    await _settle(tester);
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-flow-status'), isFalse);
    await old['agent-sign-in-copy-code']!(true);
    await old['agent-sign-in-cancel']!(true);
    await _settle(tester);
    expect(clipboard.writes, isEmpty);
    expect(_requests(server, 'cancel'), hasLength(1));
    expect(_requests(server, 'login'), hasLength(1));
    expect(rig.container.read(agentBackendsRefreshProvider), 0);
    // The retired channel cannot route the held poll reply to its request.
    // Let that request's own timeout expire before the binding checks timers.
    await tester.pump(const Duration(seconds: 91));
    await _settle(tester);
  });

  testWidgets('a replaced connection releases the old login once its reply lands', (tester) async {
    final browser = _browser(tester);
    final old = FakeAgentServer();
    final held = <_Held>[];
    _serve(old, status: _codex, onLogin: (socket, request) => held.add((socket: socket, request: request)));
    final rig = await _pump(tester, server: old);
    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginStarting);

    final next = FakeAgentServer();
    _serve(next, status: _codex);
    rig.container.read(rig.connection.notifier).state = AsyncData(
      HostConnection(client: next.client(), isLocal: false),
    );
    await _settle(tester);
    expect(_checks(next), hasLength(1));
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-flow-status'), isFalse);

    _reply(held.single.socket, held.single.request, _codexJob());
    await _settle(tester);
    expect(_requests(old, 'cancel').single['loginId'], 'job-1');
    expect(browser, isEmpty);
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-copy-code'), isFalse);
    expect(_requests(next, 'login'), isEmpty);
  });

  testWidgets('dispose cancels the waiting login and removes poll and copied timers', (tester) async {
    final clipboard = _Clipboard(tester);
    _browser(tester);
    final server = FakeAgentServer();
    _serve(server, status: _codex, login: _codexJob);
    final rig = await _pump(tester, server: server);
    await rig.views.settingsTap('agent-sign-in-method-account');
    await rig.views.settingsTap('agent-sign-in-copy-code');
    final before = server.requests.length;
    await tester.pumpWidget(const SizedBox.shrink());
    await _settle(tester);
    expect(_requests(server, 'cancel').single['loginId'], 'job-1');
    await tester.pump(const Duration(seconds: 3));
    expect(server.requests.length, before + 1, reason: 'only the cancellation may be sent');
    expect(clipboard.writes, ['ABCD-0123']);
  });

  testWidgets('choose: a completed login selects the agent and closes; 仍然使用 does so at once', (tester) async {
    final server = FakeAgentServer();
    _serve(
      server,
      status: _codex,
      login: () => _codexJob(state: 'completed'),
    );
    final rig = await _pump(tester, server: server, choose: true);
    expect(rig.views.settingsRow('agent-sign-in-use-anyway')['title'], zh.agentBackendUseAnyway);
    await rig.views.settingsTap('agent-sign-in-method-account');
    await _settle(tester);
    expect(rig.container.read(agentBackendChoiceProvider), 'codex');
    expect(find.byType(NativeAgentSignInPage), findsNothing);
    expect(find.byKey(const ValueKey('open-sign-in')), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());

    SharedPreferences.setMockInitialValues({});
    final anyway = await _pump(tester, server: server, choose: true);
    await anyway.views.settingsTap('agent-sign-in-use-anyway');
    await _settle(tester);
    expect(anyway.container.read(agentBackendChoiceProvider), 'codex');
    expect(find.byType(NativeAgentSignInPage), findsNothing);
  });

  testWidgets('choose: an API key set on the keys page selects the agent on return', (tester) async {
    final server = FakeAgentServer();
    _serve(server, status: _codex);
    AgentApiKeys? keys;
    final rig = await _pump(tester, server: server, choose: true, keys: () => keys);
    await rig.views.settingsTap('agent-sign-in-keys');
    await _settle(tester);
    expect(find.byType(AgentApiKeysPage), findsOneWidget);
    keys = const AgentApiKeys(
      backend: 'codex',
      active: 'k1',
      keys: [AgentApiKey(id: 'k1', name: 'work')],
    );
    rig.container.invalidate(agentApiKeysProvider('codex'));
    Navigator.of(tester.element(find.byType(AgentApiKeysPage))).pop();
    await _settle(tester, 16);
    expect(rig.container.read(agentBackendChoiceProvider), 'codex');
    expect(find.byType(NativeAgentSignInPage), findsNothing);
    expect(find.byKey(const ValueKey('open-sign-in')), findsOneWidget);
  });

  testWidgets('Host channels for the agent replace the key row and open the channels page', (tester) async {
    final server = FakeAgentServer();
    _serve(server, status: _codex);
    final rig = await _pump(
      tester,
      server: server,
      channels: () => const ModelChannels(
        targets: [ModelChannelTarget(backend: 'codex', label: 'Codex')],
      ),
    );
    expect(rig.views.settingsRow('agent-sign-in-channels')['title'], zh.channelSignInRow);
    expect(rig.views.settingsRow('agent-sign-in-channels')['detail'], zh.channelSignInRowHint);
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-keys'), isFalse);
    await rig.views.settingsTap('agent-sign-in-channels');
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsOneWidget);
  });

  testWidgets('native view failure retries in place; cancel returns to the previous page', (tester) async {
    final server = FakeAgentServer();
    _serve(server, status: _codex);
    final rig = await _pump(tester, server: server, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    rig.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['title'], zh.agentApiKeyUseAccount);

    await tester.pumpWidget(const SizedBox.shrink());
    await _pump(tester, server: server, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-sign-in')), findsOneWidget);
  });

  testWidgets('pi keeps its service list page', (tester) async {
    final server = FakeAgentServer();
    await _pump(
      tester,
      server: server,
      backendId: 'acp:pi',
      backends: () => [_backend('acp:pi', label: 'Pi')],
    );
    expect(find.byType(AgentProvidersPage), findsOneWidget);
    expect(find.byType(NativeAgentSignInPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter sign-in page', (tester) async {
    final server = FakeAgentServer();
    _serve(server, status: _codex);
    final rig = await _pump(tester, server: server, os: 'ios');
    expect(rig.views.settings, isNull);
    expect(find.byType(AgentSignInPage), findsOneWidget);
    expect(find.byType(NativeAgentSignInPage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.text(zh.agentLoginTitle('Codex')), findsWidgets);
    expect(find.text(zh.agentApiKeyUseAccount), findsWidgets);
  });

  testWidgets('Kiro automated sign-in uses portal/device flows with no terminal rows and force switches accounts', (
    tester,
  ) async {
    final browser = _browser(tester);
    final server = FakeAgentServer();
    const portalUrl = 'https://app.kiro.dev/signin?state=s1&redirect_uri=http%3A%2F%2Flocalhost%3A3128';
    const deviceUrl = 'https://view.awsapps.com/start/#/device?user_code=RHPH-FPSV';
    var authState = 'missing';
    final loginCalls = <Map<String, Object?>>[];
    Map<String, Object?> kiroStatus() => {
      'backend': 'acp:kiro',
      'method': 'device-code',
      'command': 'kiro-cli login --use-device-flow',
      'login': true,
      'auth': authState,
      'providers': [
        {'id': 'portal', 'name': 'Kiro', 'signIn': 'browser'},
        {'id': 'device', 'name': 'AWS Builder ID', 'signIn': 'device-code'},
      ],
    };
    _serve(
      server,
      status: kiroStatus,
      onLogin: (socket, request) {
        loginCalls.add(request);
        if (request['provider'] == 'device') {
          _reply(socket, request, {
            ...kiroStatus(),
            'loginId': 'kiro-dev-1',
            'state': 'waiting',
            'provider': 'device',
            'url': deviceUrl,
            'code': 'RHPH-FPSV',
          });
        } else {
          _reply(socket, request, {
            ...kiroStatus(),
            'method': 'paste-code',
            'loginId': 'kiro-portal-1',
            'state': 'waiting',
            'provider': 'portal',
            'url': portalUrl,
            'input': 'code',
          });
        }
      },
      onPoll: (socket, request) {
        if (request['loginId'] == 'kiro-dev-1') {
          _reply(socket, request, {
            ...kiroStatus(),
            'loginId': 'kiro-dev-1',
            'state': 'waiting',
            'provider': 'device',
            'url': deviceUrl,
            'code': 'RHPH-FPSV',
          });
        } else {
          _reply(socket, request, {
            ...kiroStatus(),
            'method': 'paste-code',
            'loginId': 'kiro-portal-1',
            'state': 'waiting',
            'provider': 'portal',
            'url': portalUrl,
            'input': 'code',
          });
        }
      },
      onSubmit: (socket, request) {
        authState = 'ok';
        _reply(socket, request, {
          ...kiroStatus(),
          'method': 'paste-code',
          'loginId': request['loginId'],
          'state': 'completed',
        });
      },
    );
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'acp:kiro',
      backends: () => [
        AgentBackendInfo(
          id: 'acp:kiro',
          label: 'Kiro CLI',
          acp: true,
          installed: true,
          auth: 'unknown',
          oauth: authState,
        ),
      ],
    );
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-start'), isFalse);
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-method-terminal'), isFalse);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['title'], zh.agentApiKeyUseAccount);
    expect(rig.views.settingsRow('agent-sign-in-method-device')['title'], 'AWS Builder ID');

    // Portal flow launches browser and submits callback URL without leaking it to native rows.
    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(loginCalls.last['provider'], 'portal');
    expect(browser.last, portalUrl);
    await rig.views.settingsTap('agent-sign-in-code');
    await tester.enterText(find.byType(TextField), 'http://localhost:3128/oauth/callback?code=secret-kiro&state=s1');
    await tester.pump();
    expect(_rowsMention(rig.views, 'secret-kiro'), isFalse);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDone));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginSignedIn('Kiro CLI'));

    // Switching via AWS Builder ID confirms force: true and displays the device code.
    await rig.views.settingsTap('agent-sign-in-method-device');
    expect(find.text(zh.agentSignInSwitchTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, zh.agentSignInSwitchConfirm));
    await _settle(tester);
    expect(loginCalls.last['provider'], 'device');
    expect(loginCalls.last['force'], isTrue);
    expect(rig.views.settingsRow('agent-sign-in-copy-code')['title'], 'RHPH-FPSV');
    expect(browser.last, deviceUrl);
  });

  testWidgets('Perch automated sign-in supports Google/GitHub and clipboard callback auto-fill', (tester) async {
    final clipboard = _Clipboard(tester);
    final browser = _browser(tester);
    final server = FakeAgentServer();
    const perchUrl = 'https://app.perchai.app/api/perch-terminal/cli-auth/start?provider=github&redirect_to=http%3A%2F%2F127.0.0.1%3A42000%2Fcallback';
    final loginCalls = <Map<String, Object?>>[];
    const status = {
      'backend': 'acp:perch',
      'method': 'paste-code',
      'command': 'perch login',
      'login': true,
      'auth': 'missing',
      'providers': [
        {'id': 'google', 'name': 'Google', 'signIn': 'oauth'},
        {'id': 'github', 'name': 'GitHub', 'signIn': 'oauth'},
      ],
    };
    _serve(
      server,
      status: () => status,
      onLogin: (socket, request) {
        loginCalls.add(request);
        _reply(socket, request, {
          ...status,
          'loginId': 'perch-1',
          'state': 'waiting',
          'provider': request['provider'],
          'url': perchUrl,
          'input': 'code',
        });
      },
      onPoll: (socket, request) => _reply(socket, request, {
        ...status,
        'loginId': 'perch-1',
        'state': 'waiting',
        'url': perchUrl,
        'input': 'code',
      }),
    );
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'acp:perch',
      backends: () => [
        const AgentBackendInfo(
          id: 'acp:perch',
          label: 'Perch',
          acp: true,
          installed: true,
          auth: 'unknown',
          oauth: 'missing',
        ),
      ],
    );
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-start'), isFalse);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['title'], zh.agentSignInGoogle);
    expect(rig.views.settingsRow('agent-sign-in-method-github')['title'], zh.githubSignInTitle);

    await rig.views.settingsTap('agent-sign-in-method-github');
    expect(loginCalls.single['provider'], 'github');
    expect(browser, [perchUrl]);
    clipboard.read = 'http://127.0.0.1:42000/callback?code=perch-secret-code-123456';
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await _settle(tester);
    expect(rig.views.settingsRow('agent-sign-in-code')['detail'], '••••');
    expect(rig.views.settingsRow('agent-sign-in-done')['enabled'], isTrue);
    expect(_rowsMention(rig.views, 'perch-secret-code'), isFalse);
  });

  testWidgets('Devin automated sign-in opens browser and submits code via dialog without leaking to native rows', (
    tester,
  ) async {
    final browser = _browser(tester);
    final server = FakeAgentServer();
    const devinUrl = 'https://app.devin.ai/auth/cli/continue?state=s1';
    final submits = <Map<String, Object?>>[];
    const status = {
      'backend': 'acp:devin',
      'method': 'paste-code',
      'command': 'devin auth login --force-manual-token-flow',
      'login': true,
      'auth': 'missing',
    };
    _serve(
      server,
      status: () => status,
      login: () => {
        ...status,
        'loginId': 'devin-1',
        'state': 'waiting',
        'url': devinUrl,
        'input': 'code',
      },
      onSubmit: (socket, request) {
        submits.add(request);
        _reply(socket, request, {...status, 'loginId': 'devin-1', 'state': 'completed'});
      },
    );
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'acp:devin',
      backends: () => [
        const AgentBackendInfo(
          id: 'acp:devin',
          label: 'Devin',
          acp: true,
          installed: true,
          auth: 'unknown',
          oauth: 'missing',
        ),
      ],
    );
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-sign-in-start'), isFalse);
    expect(rig.views.settingsRow('agent-sign-in-method-account')['title'], zh.agentApiKeyUseAccount);
    await rig.views.settingsTap('agent-sign-in-method-account');
    expect(browser, [devinUrl]);
    await rig.views.settingsTap('agent-sign-in-code');
    await tester.enterText(find.byType(TextField), 'devin-secret-code');
    await tester.pump();
    expect(_rowsMention(rig.views, 'devin-secret-code'), isFalse);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDone));
    await _settle(tester);
    expect(submits.single['code'], 'devin-secret-code');
    expect(rig.views.settingsRow('agent-sign-in-flow-status')['title'], zh.agentLoginSignedIn('Devin'));
  });
}
