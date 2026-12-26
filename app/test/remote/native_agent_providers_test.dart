// The Android Agent 登录 page (pi's services) as the native settings viewport:
// translations and positional ids only reach Kotlin, while Dart keeps the auth
// RPCs, defaults reset, refresh/invalidation, dialogs, busy state and every
// stale target/view callback. Non-Android keeps the Flutter page.
//
//   flutter test test/remote/native_agent_providers_test.dart

import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/remote/agent_api_keys_page.dart';
import 'package:dsh_app/ui/remote/agent_providers_page.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_app/ui/remote/native_agent_provider_login_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../agents/fake_agent_server.dart';
import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

typedef _SocketHandler = void Function(_DeferredSocket socket, Map<String, Object?> request);

/// A socket whose close is a no-op, so a reply can arrive after a page
/// retired its old channel and the stale-result guard is really exercised.
class _DeferredSocket extends StreamView<dynamic> implements WebSocket {
  factory _DeferredSocket(_SocketHandler onRequest) => _DeferredSocket._(StreamController<dynamic>(), onRequest);
  _DeferredSocket._(this._controller, this.onRequest) : super(_controller.stream);

  final StreamController<dynamic> _controller;
  final _SocketHandler onRequest;
  final requests = <Map<String, Object?>>[];

  void reply(Map<String, Object?> request, Object? result) {
    if (!_controller.isClosed) {
      _controller.add(jsonEncode({'id': request['id'], 'ok': true, 'result': result}));
    }
  }

  void fail(Map<String, Object?> request, String message, {String code = 'failed'}) {
    if (!_controller.isClosed) {
      _controller.add(
        jsonEncode({
          'id': request['id'],
          'ok': false,
          'error': {'code': code, 'message': message},
        }),
      );
    }
  }

  void shutdown() {
    if (!_controller.isClosed) unawaited(_controller.close());
  }

  @override
  void add(dynamic data) {
    final request = (jsonDecode(data as String) as Map).cast<String, Object?>();
    requests.add(request);
    onRequest(this, request);
  }

  @override
  Future<void> close([int? code, String? reason]) async {}

  @override
  Duration? pingInterval;

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _ScriptedConnection extends DshConnection {
  _ScriptedConnection(this.onRequest) : super(Uri.parse('http://127.0.0.1:9'));

  final _SocketHandler onRequest;
  final sockets = <_DeferredSocket>[];

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async {
    final socket = _DeferredSocket(onRequest);
    sockets.add(socket);
    return socket;
  }
}

class _Launcher extends StatelessWidget {
  const _Launcher({required this.choose});

  final bool choose;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: FilledButton(
        key: const ValueKey('open-providers'),
        onPressed: () => Navigator.of(context).push(
          MaterialPageRoute<void>(
            builder: (_) => AgentProvidersPage(backendId: 'acp:pi', choose: choose),
          ),
        ),
        child: const Text('open'),
      ),
    ),
  );
}

class _Rig {
  _Rig({required this.views, required this.container, required this.connection, required this.host});

  final NativePageViews views;
  final ProviderContainer container;
  final StateProvider<AsyncValue<HostConnection?>> connection;
  final _Host host;
}

Map<String, Object?> _provider({
  required String id,
  required String name,
  String? signIn,
  String? apiKey,
  bool ready = false,
  String? via,
  String? source,
}) => {
  'id': id,
  'name': name,
  if (signIn != null) 'signIn': signIn,
  if (apiKey != null) 'apiKey': apiKey,
  if (ready) 'state': 'ready',
  if (via != null) 'via': via,
  if (source != null) 'source': source,
};

List<Map<String, Object?>> _providers({bool copilotReady = false, bool deepseekReady = true}) => [
  _provider(
    id: 'deepseek',
    name: 'DeepSeek',
    apiKey: 'DeepSeek API key',
    ready: deepseekReady,
    via: deepseekReady ? 'api_key' : null,
    source: deepseekReady ? 'stored' : null,
  ),
  _provider(id: 'google', name: 'Google', signIn: 'Google account', ready: true, via: 'oauth', source: 'GOOGLE_HOST'),
  _provider(
    id: 'github-copilot',
    name: 'GitHub Copilot',
    signIn: 'GitHub account',
    ready: copilotReady,
    via: copilotReady ? 'oauth' : null,
    source: copilotReady ? 'stored' : null,
  ),
  _provider(id: 'openai', name: 'OpenAI', apiKey: 'OpenAI API key'),
  _provider(id: 'anthropic', name: 'Anthropic', apiKey: 'Anthropic API key'),
  _provider(id: 'mistral', name: 'Mistral', apiKey: 'Mistral API key'),
  _provider(id: 'groq', name: 'Groq', apiKey: 'Groq API key'),
];

Map<String, Object?> _piStatus(List<Map<String, Object?>> providers, {String? state, String? provider}) => {
  'backend': 'acp:pi',
  'method': 'providers',
  'command': 'pi auth login',
  'login': true,
  'auth': providers.any((p) => p['state'] == 'ready') ? 'ready' : 'missing',
  'providers': providers,
  if (state != null) 'state': state,
  if (provider != null) 'provider': provider,
};

void _reply(FakeAgentSocket socket, Map<String, Object?> request, Object? result) =>
    socket.push({'id': request['id'], 'ok': true, 'result': result});

void _fail(FakeAgentSocket socket, Map<String, Object?> request, String message, {String code = 'failed'}) =>
    socket.push({
      'id': request['id'],
      'ok': false,
      'error': {'code': code, 'message': message},
    });

void _serveAuth(
  FakeAgentServer server,
  Map<String, Object?> Function() view, {
  void Function(Map<String, Object?> request)? onLogin,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onLogout,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onStatus,
}) {
  server.handlers['auth'] = (request, socket) {
    if (request['action'] == 'status') {
      if (onStatus != null) {
        onStatus(socket, request);
      } else {
        _reply(socket, request, view());
      }
      return;
    }
    if (request['action'] == 'login') {
      onLogin?.call(request);
      _reply(socket, request, _piStatus(const [], state: 'failed', provider: request['provider'] as String?));
      return;
    }
    if (request['action'] == 'logout') {
      if (onLogout != null) {
        onLogout(socket, request);
      } else {
        _reply(socket, request, view());
      }
      return;
    }
    _reply(socket, request, view());
  };
}

StateProvider<AsyncValue<HostConnection?>> _connection(FakeAgentServer server) =>
    StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData<HostConnection?>(HostConnection(client: server.client(), isLocal: true)),
    );

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 1)));
  await tester.pump();
}

Future<void> _pumpUntil(WidgetTester tester, bool Function() ready, [int frames = 40]) async {
  for (var i = 0; i < frames && !ready(); i++) {
    await tester.pump(const Duration(milliseconds: 100));
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 1)));
  }
  expect(ready(), isTrue);
}

Future<_Rig> _pump(
  WidgetTester tester, {
  required FakeAgentServer server,
  _Host? host,
  StateProvider<AsyncValue<HostConnection?>>? connection,
  String os = 'android',
  bool choose = false,
  bool pushRoute = false,
  bool failSettings = false,
  Future<ModelChannels?> Function()? channels,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final hostController = host ?? _Host(HostRef.local);
  final conn = connection ?? _connection(server);
  final views = NativePageViews(tester)..failSettings = failSettings;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      pushRoute ? _Launcher(choose: choose) : AgentProvidersPage(backendId: 'acp:pi', choose: choose),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => hostController),
        activeConnectionProvider.overrideWith((ref) => ref.watch(conn)),
        agentBackendsProvider.overrideWith(
          (ref) async => const AgentBackendsSnapshot(
            backends: [AgentBackendInfo(id: 'acp:pi', label: 'Pi', acp: true, installed: true)],
            live: [],
          ),
        ),
        modelChannelsProvider.overrideWith((ref) => channels?.call() ?? Future.value(const ModelChannels())),
      ],
    ),
  );
  await _settle(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  if (pushRoute) {
    await tester.tap(find.byKey(const ValueKey('open-providers')));
    await _settle(tester);
  }
  return _Rig(views: views, container: container, connection: conn, host: hostController);
}

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions);

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  test('agentSignsInPerService keeps its public contract', () {
    expect(agentSignsInPerService('acp:pi'), isTrue);
    expect(agentSignsInPerService('codex'), isFalse);
  });

  testWidgets('native page renders connected, accounts, common keys, fold, custom and notes', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server);
    final views = rig.views;

    expect(find.byType(AndroidView), findsOneWidget);
    expect(views.settings!['title'], zh.agentLoginTitle('Pi'));
    expect(views.settings!['subtitle'], zh.agentProvidersReadyCount(2));
    expect(views.settingsGroups.map((g) => g['title']), [
      zh.agentProvidersConnected,
      zh.agentProvidersAccounts,
      '',
      zh.agentProvidersKeys,
      '',
    ]);
    expect(views.settingsRows.map((r) => r['id']), [
      'agent-providers-connected-0',
      'agent-providers-connected-1',
      'agent-providers-account-0',
      'agent-providers-account-1',
      'agent-providers-plan',
      'agent-providers-key-0',
      'agent-providers-key-1',
      'agent-providers-key-2',
      'agent-providers-more',
      'agent-providers-custom',
      'agent-providers-note',
    ]);
    expect(
      views.settingsRows.any(
        (row) => [
          'deepseek',
          'google',
          'openai',
          'anthropic',
          'mistral',
          'groq',
        ].any((id) => (row['id'] as String).contains(id)),
      ),
      isFalse,
    );

    final connected = views.settingsRow('agent-providers-connected-0');
    expect(connected['title'], 'DeepSeek');
    expect(connected['detail'], 'API Key');
    expect(connected['kind'], 'action');
    expect(connected['enabled'], isTrue);
    final envConnected = views.settingsRow('agent-providers-connected-1');
    expect(envConnected['title'], 'Google');
    expect(envConnected['detail'], zh.agentProvidersViaAccount);
    expect(envConnected['kind'], 'info');

    final selectedAccount = views.settingsRow('agent-providers-account-0');
    expect(selectedAccount['title'], 'Google');
    expect(selectedAccount['enabled'], isFalse);
    expect(selectedAccount['icon'], AppIcons.selected.codePoint);
    final freeAccount = views.settingsRow('agent-providers-account-1');
    expect(freeAccount['title'], 'GitHub Copilot');
    expect(freeAccount['enabled'], isTrue);
    expect(freeAccount['icon'], isNull);

    expect(views.settingsRow('agent-providers-plan')['title'], zh.agentProvidersPlan);
    expect(
      [
        views.settingsRow('agent-providers-key-0')['title'],
        views.settingsRow('agent-providers-key-1')['title'],
        views.settingsRow('agent-providers-key-2')['title'],
      ],
      ['DeepSeek', 'OpenAI', 'Anthropic'],
    );
    final more = views.settingsRow('agent-providers-more');
    expect(more['title'], zh.agentProvidersAll(2));
    expect(more['icon'], AppIcons.expand.codePoint);
    expect(views.settingsRows.any((r) => r['id'] == 'agent-providers-key-3'), isFalse);

    final custom = views.settingsRow('agent-providers-custom');
    expect(custom['title'], zh.agentProvidersCustom);
    expect(custom['detail'], zh.agentProvidersCustomHint);
    expect(custom['icon'], AppIcons.link.codePoint);
    expect(views.settingsRow('agent-providers-note')['title'], zh.agentProvidersNote);
    expect(views.settingsRows.any((r) => r['id'] == 'agent-providers-choose'), isFalse);

    await views.settingsTap('agent-providers-more');
    await _settle(tester);
    expect(views.settingsRow('agent-providers-more')['icon'], AppIcons.collapse.codePoint);
    expect(views.settingsRow('agent-providers-key-3')['title'], 'Mistral');
    expect(views.settingsRow('agent-providers-key-4')['title'], 'Groq');
    await views.settingsTap('agent-providers-more');
    await _settle(tester);
    expect(views.settingsRow('agent-providers-more')['icon'], AppIcons.expand.codePoint);
    expect(views.settingsRows.any((r) => r['id'] == 'agent-providers-key-3'), isFalse);
  });

  testWidgets('choose row selects the agent and closes the page', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server, choose: true, pushRoute: true);
    final choose = rig.views.settingsRow('agent-providers-choose');
    expect(choose['title'], zh.agentBackendUseAnyway);
    expect(choose['enabled'], isTrue);
    await rig.views.settingsTap('agent-providers-choose');
    await _settle(tester, 16);
    expect(find.byType(AgentProvidersPage), findsNothing);
    expect(find.byKey(const ValueKey('open-providers')), findsOneWidget);
    expect(rig.container.read(agentBackendChoiceProvider), 'acp:pi');
  });

  testWidgets('connect rechecks, resets models, refreshes, invalidates and chooses', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.acp:pi': jsonEncode({
        'model': 'github-copilot/model',
        'effort': 'high',
        'learned': false,
        'models': [],
      }),
    });
    final server = FakeAgentServer();
    var view = _piStatus(_providers());
    var statusRequests = 0;
    final logins = <Map<String, Object?>>[];
    server.handlers['auth'] = (request, socket) {
      if (request['action'] == 'status') {
        statusRequests++;
        _reply(socket, request, view);
        return;
      }
      if (request['action'] == 'login') {
        logins.add(request);
        view = _piStatus(_providers(copilotReady: true));
        _reply(socket, request, _piStatus(const [], state: 'failed', provider: request['provider'] as String?));
        return;
      }
      _reply(socket, request, view);
    };
    var channelReads = 0;
    final rig = await _pump(
      tester,
      server: server,
      choose: true,
      pushRoute: true,
      channels: () async {
        channelReads++;
        return const ModelChannels();
      },
    );
    final keepAlive = rig.container.listen(modelChannelsProvider, (_, _) {});
    addTearDown(keepAlive.close);
    expect(rig.views.settings!['subtitle'], zh.agentProvidersReadyCount(2));
    final readsBefore = channelReads;
    final statusBefore = statusRequests;
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);

    await rig.views.settingsTap('agent-providers-account-1');
    await _settle(tester);
    expect(logins, hasLength(1));
    expect(logins.single['backend'], 'acp:pi');
    expect(logins.single['provider'], 'github-copilot');
    expect(logins.single['type'], 'oauth');
    expect(find.byType(NativeAgentProviderLoginPage), findsOneWidget);
    expect(rig.views.settings!['title'], zh.agentProviderLoginTitle('GitHub Copilot'));

    Navigator.of(tester.element(find.byType(AgentProvidersPage, skipOffstage: false))).pop(true);
    await _settle(tester, 16);
    expect(statusRequests, statusBefore + 1);
    expect((await readAgentChatDefaults(HostRef.local, 'acp:pi')).model, isNull);
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore + 1);
    rig.container.read(modelChannelsProvider);
    expect(channelReads, greaterThan(readsBefore));
    expect(find.byType(AgentProvidersPage), findsNothing);
    expect(rig.container.read(agentBackendChoiceProvider), 'acp:pi');
  });

  testWidgets('cancelled or false login return keeps defaults, refresh and choice', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.acp:pi': jsonEncode({
        'model': 'github-copilot/model',
        'effort': 'high',
        'learned': false,
        'models': [],
      }),
    });
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    var statusRequests = 0;
    var logins = 0;
    server.handlers['auth'] = (request, socket) {
      if (request['action'] == 'status') {
        statusRequests++;
        _reply(socket, request, view);
        return;
      }
      if (request['action'] == 'login') {
        logins++;
        _reply(socket, request, _piStatus(const [], state: 'failed', provider: request['provider'] as String?));
        return;
      }
      _reply(socket, request, view);
    };
    var channelReads = 0;
    final rig = await _pump(
      tester,
      server: server,
      choose: true,
      pushRoute: true,
      channels: () async {
        channelReads++;
        return const ModelChannels();
      },
    );
    final keepAlive = rig.container.listen(modelChannelsProvider, (_, _) {});
    addTearDown(keepAlive.close);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    final readsBefore = channelReads;

    for (final result in [null, false]) {
      await rig.views.settingsTap('agent-providers-account-1');
      await _settle(tester);
      expect(logins, result == null ? 1 : 2);
      expect(find.byType(NativeAgentProviderLoginPage), findsOneWidget);
      expect(rig.views.settings!['title'], zh.agentProviderLoginTitle('GitHub Copilot'));
      final before = statusRequests;
      Navigator.of(tester.element(find.byType(AgentProvidersPage, skipOffstage: false))).pop(result);
      await _settle(tester);
      expect(statusRequests, before + 1);
      expect((await readAgentChatDefaults(HostRef.local, 'acp:pi')).model, 'github-copilot/model');
      expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore);
      rig.container.read(modelChannelsProvider);
      expect(channelReads, readsBefore);
      expect(rig.container.read(agentBackendChoiceProvider), isNull);
      expect(find.byType(AgentProvidersPage), findsOneWidget);
    }
  });

  testWidgets('login return after a connection change does not reset, refresh or choose', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.acp:pi': jsonEncode({
        'model': 'github-copilot/model',
        'effort': 'high',
        'learned': false,
        'models': [],
      }),
    });
    final first = FakeAgentServer();
    final viewA = _piStatus(_providers());
    _serveAuth(first, () => viewA);
    final second = FakeAgentServer();
    final viewB = _piStatus([
      _provider(id: 'openai', name: 'OpenAI', apiKey: 'OpenAI API key', ready: true, via: 'api_key', source: 'stored'),
    ]);
    _serveAuth(second, () => viewB);
    var channelReads = 0;
    final rig = await _pump(
      tester,
      server: first,
      choose: true,
      pushRoute: true,
      channels: () async {
        channelReads++;
        return const ModelChannels();
      },
    );
    final keepAlive = rig.container.listen(modelChannelsProvider, (_, _) {});
    addTearDown(keepAlive.close);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    final readsBefore = channelReads;

    await rig.views.settingsTap('agent-providers-account-1');
    await _settle(tester);
    expect(find.byType(NativeAgentProviderLoginPage), findsOneWidget);
    expect(rig.views.settings!['title'], zh.agentProviderLoginTitle('GitHub Copilot'));

    rig.container.read(rig.connection.notifier).state = AsyncData<HostConnection?>(
      HostConnection(client: second.client(), isLocal: false, kind: HostKind.ssh, hostId: 'other'),
    );
    await _settle(tester);

    Navigator.of(tester.element(find.byType(NativeAgentProviderLoginPage))).pop(true);
    await _settle(tester, 16);
    expect((await readAgentChatDefaults(HostRef.local, 'acp:pi')).model, 'github-copilot/model');
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore);
    rig.container.read(modelChannelsProvider);
    expect(channelReads, readsBefore);
    expect(rig.container.read(agentBackendChoiceProvider), isNull);
    expect(find.byType(AgentProvidersPage), findsOneWidget);
    expect(rig.views.settings!['subtitle'], zh.agentProvidersReadyCount(1));
    expect(rig.views.settingsRow('agent-providers-connected-0')['title'], 'OpenAI');
  });

  testWidgets('disconnect asks first; busy disables rows, then resets, refreshes and invalidates', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.acp:pi': jsonEncode({
        'model': 'deepseek/flash',
        'effort': 'high',
        'learned': false,
        'models': [],
      }),
    });
    final server = FakeAgentServer();
    var view = _piStatus(_providers());
    final logouts = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serveAuth(server, () => view, onLogout: (socket, request) => logouts.add((socket: socket, request: request)));
    var channelReads = 0;
    final rig = await _pump(
      tester,
      server: server,
      choose: true,
      pushRoute: true,
      channels: () async {
        channelReads++;
        return const ModelChannels();
      },
    );
    final keepAlive = rig.container.listen(modelChannelsProvider, (_, _) {});
    addTearDown(keepAlive.close);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    final readsBefore = channelReads;
    final before = _actions(tester);

    await rig.views.settingsTap('agent-providers-connected-0');
    await _settle(tester);
    expect(find.text(zh.agentProvidersDisconnectTitle('DeepSeek')), findsOneWidget);
    expect(find.text(zh.agentProvidersDisconnectBody), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(logouts, isEmpty);
    expect(rig.views.settingsRow('agent-providers-connected-0')['enabled'], isTrue);

    await rig.views.settingsTap('agent-providers-connected-0');
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await _settle(tester);
    expect(logouts, hasLength(1));
    final logout = logouts.single.request;
    expect(logout['backend'], 'acp:pi');
    expect(logout['provider'], 'deepseek');

    final busy = rig.views.settingsRow('agent-providers-connected-0');
    expect(busy['detail'], zh.commonInProgress);
    expect(busy['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-providers-account-1')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-providers-key-1')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-providers-custom')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-providers-choose')['enabled'], isFalse);

    // Captured rows from before the operation cannot start another request.
    await before['agent-providers-account-1']!(true);
    await before['agent-providers-custom']!(true);
    await before['agent-providers-choose']!(true);
    await _settle(tester);
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
    expect(find.byType(ModelChannelsPage), findsNothing);
    expect(find.byType(AgentProvidersPage), findsOneWidget);
    expect(logouts, hasLength(1));

    // The new view shows only the environment-provided service connected.
    view = _piStatus(_providers(deepseekReady: false));
    logouts.single.socket.push({'id': logout['id'], 'ok': true, 'result': view});
    await _settle(tester, 16);
    expect((await readAgentChatDefaults(HostRef.local, 'acp:pi')).model, isNull);
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore + 1);
    rig.container.read(modelChannelsProvider);
    expect(channelReads, greaterThan(readsBefore));
    expect(rig.views.settings!['subtitle'], zh.agentProvidersReadyCount(1));
    final connected = rig.views.settingsRow('agent-providers-connected-0');
    expect(connected['title'], 'Google');
    expect(connected['detail'], zh.agentProvidersViaAccount);
    expect(connected['kind'], 'info');
    expect(rig.views.settingsRow('agent-providers-custom')['enabled'], isTrue);
    expect(rig.views.settingsRow('agent-providers-choose')['enabled'], isTrue);

    // An earlier view's row is retired once the result replaced the view.
    await before['agent-providers-account-1']!(true);
    await _settle(tester);
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
  });

  testWidgets('disconnect failure shows its message, clears busy and keeps the view and defaults', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.acp:pi': jsonEncode({
        'model': 'deepseek/flash',
        'effort': 'high',
        'learned': false,
        'models': [],
      }),
    });
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view, onLogout: (socket, request) => _fail(socket, request, 'logout failed'));
    var channelReads = 0;
    final rig = await _pump(
      tester,
      server: server,
      channels: () async {
        channelReads++;
        return const ModelChannels();
      },
    );
    final keepAlive = rig.container.listen(modelChannelsProvider, (_, _) {});
    addTearDown(keepAlive.close);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    final readsBefore = channelReads;

    await rig.views.settingsTap('agent-providers-connected-0');
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await _settle(tester);
    expect(find.text('logout failed'), findsOneWidget);
    final row = rig.views.settingsRow('agent-providers-connected-0');
    expect(row['detail'], 'API Key');
    expect(row['enabled'], isTrue);
    expect((await readAgentChatDefaults(HostRef.local, 'acp:pi')).model, 'deepseek/flash');
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore);
    rig.container.read(modelChannelsProvider);
    expect(channelReads, readsBefore);
  });

  testWidgets('host and connection round-trips retire old row closures', (tester) async {
    final host = _Host(HostRef.local);
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server, host: host);
    final first = _actions(tester);

    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);

    await first['agent-providers-account-1']!(true);
    await _settle(tester);
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
    await first['agent-providers-custom']!(true);
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsNothing);
    expect(find.byType(AgentApiKeysPage), findsNothing);

    final second = _actions(tester);
    final oldConnection = rig.container.read(rig.connection).value!;
    rig.container.read(rig.connection.notifier).state = AsyncData<HostConnection?>(
      HostConnection(client: oldConnection.client, isLocal: oldConnection.isLocal),
    );
    await _settle(tester);
    await second['agent-providers-account-1']!(true);
    await _settle(tester);
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
    expect(rig.views.settingsRow('agent-providers-connected-0')['title'], 'DeepSeek');
  });

  testWidgets('a late status reply from a replaced connection cannot update the new page', (tester) async {
    final old = _ScriptedConnection((socket, request) {});
    final oldProvider = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData<HostConnection?>(HostConnection(client: DshClient(old), isLocal: true)),
    );
    final rig = await _pump(tester, server: FakeAgentServer(), connection: oldProvider);
    expect(rig.views.settingsRow('agent-providers-checking')['title'], zh.agentLoginChecking);
    expect(rig.views.settings!['subtitle'], isNull);
    expect(old.sockets, hasLength(1));
    final oldSocket = old.sockets.single;
    final oldRequest = oldSocket.requests.single;
    expect(oldRequest['action'], 'status');

    final next = _ScriptedConnection((socket, request) {
      if (request['action'] == 'status') {
        socket.reply(
          request,
          _piStatus([
            _provider(
              id: 'openai',
              name: 'OpenAI',
              apiKey: 'OpenAI API key',
              ready: true,
              via: 'api_key',
              source: 'stored',
            ),
          ]),
        );
      }
    });
    addTearDown(() {
      oldSocket.shutdown();
      for (final socket in next.sockets) {
        socket.shutdown();
      }
    });
    rig.container.read(rig.connection.notifier).state = AsyncData<HostConnection?>(
      HostConnection(client: DshClient(next), isLocal: true),
    );
    await _settle(tester);
    expect(rig.views.settings!['subtitle'], zh.agentProvidersReadyCount(1));
    expect(rig.views.settingsRow('agent-providers-connected-0')['title'], 'OpenAI');

    oldSocket.reply(oldRequest, _piStatus(_providers()));
    await _settle(tester);
    expect(rig.views.settings!['subtitle'], zh.agentProvidersReadyCount(1));
    expect(rig.views.settingsRow('agent-providers-connected-0')['title'], 'OpenAI');
    // The retired channel's request has no listener left; let its own timeout
    // settle so no timer outlives the test.
    await tester.pump(const Duration(seconds: 91));
    await _settle(tester);
  });

  testWidgets('a late disconnect error after a host round-trip is ignored', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.acp:pi': jsonEncode({
        'model': 'deepseek/flash',
        'effort': 'high',
        'learned': false,
        'models': [],
      }),
    });
    final host = _Host(HostRef.local);
    final logouts = <({_DeferredSocket socket, Map<String, Object?> request})>[];
    final connection = _ScriptedConnection((socket, request) {
      if (request['op'] == 'auth' && request['action'] == 'status') {
        socket.reply(request, _piStatus(_providers()));
      } else if (request['op'] == 'auth' && request['action'] == 'logout') {
        logouts.add((socket: socket, request: request));
      }
    });
    addTearDown(() {
      for (final socket in connection.sockets) {
        socket.shutdown();
      }
    });
    final connProvider = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData<HostConnection?>(HostConnection(client: DshClient(connection), isLocal: true)),
    );
    final rig = await _pump(tester, server: FakeAgentServer(), host: host, connection: connProvider);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    final readsBefore = rig.views.settings!['viewEpoch'];

    await rig.views.settingsTap('agent-providers-connected-0');
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await _settle(tester);
    expect(logouts, hasLength(1));

    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    expect(rig.views.settings!['viewEpoch'], isNot(readsBefore));
    expect(rig.views.settingsRow('agent-providers-connected-0')['enabled'], isTrue);

    logouts.single.socket.fail(logouts.single.request, 'stale disconnect');
    await _settle(tester);
    expect(find.text('stale disconnect'), findsNothing);
    expect(rig.views.settingsRow('agent-providers-connected-0')['enabled'], isTrue);
    expect((await readAgentChatDefaults(HostRef.local, 'acp:pi')).model, 'deepseek/flash');
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore);
    // The retired channel drops the late frame; its pending request times out
    // without touching the new page or showing a stale SnackBar.
    await tester.pump(const Duration(seconds: 91));
    await _settle(tester);
    expect(find.text('stale disconnect'), findsNothing);
    expect(rig.views.settingsRow('agent-providers-connected-0')['enabled'], isTrue);
  });

  testWidgets('custom endpoint opens shared channels and refreshes on return', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server, channels: () async => const ModelChannels());
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    await rig.views.settingsTap('agent-providers-custom');
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(ModelChannelsPage))).pop();
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsNothing);
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore + 1);
  });

  testWidgets('custom endpoint opens the Flutter pi key page without shared channels', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server, channels: () async => null);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    await rig.views.settingsTap('agent-providers-custom');
    await _settle(tester);
    final page = tester.widget<AgentApiKeysPage>(find.byType(AgentApiKeysPage));
    expect(page.backendId, 'acp:pi');
    Navigator.of(tester.element(find.byType(AgentApiKeysPage))).pop();
    await _settle(tester);
    expect(find.byType(AgentApiKeysPage), findsNothing);
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore + 1);
  });

  testWidgets('custom endpoint channel failure opens the shared page without a return refresh', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server, channels: () async => throw StateError('channels offline'));
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    await rig.views.settingsTap('agent-providers-custom');
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(ModelChannelsPage))).pop();
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsNothing);
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore);
  });

  testWidgets('a pending endpoint lookup from a retired target cannot push or refresh', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final pending = Completer<ModelChannels?>();
    final rig = await _pump(tester, server: server, channels: () => pending.future);
    final refreshBefore = rig.container.read(agentBackendsRefreshProvider);
    await rig.views.settingsTap('agent-providers-custom');
    await _settle(tester);
    rig.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    pending.complete(const ModelChannels());
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsNothing);
    expect(rig.container.read(agentBackendsRefreshProvider), refreshBefore);
  });

  testWidgets('offline, checking, error retry, not-installed and empty providers keep native states', (tester) async {
    // No connection at init: offline, checking is over.
    final offlineRig = await _pump(
      tester,
      server: FakeAgentServer(),
      connection: StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData<HostConnection?>(null)),
    );
    expect(offlineRig.views.settings!['title'], zh.agentLoginTitle('Pi'));
    expect(offlineRig.views.settings!['subtitle'], isNull);
    expect(offlineRig.views.settingsRow('offline')['title'], zh.commonEngineUnreachable);
    expect(offlineRig.views.settingsRows.any((r) => r['id'] == 'agent-providers-checking'), isFalse);

    // Checking while the status is pending.
    final pendingServer = FakeAgentServer();
    final pending = _ScriptedConnection((socket, request) {});
    addTearDown(() {
      for (final socket in pending.sockets) {
        socket.shutdown();
      }
    });
    final pendingProvider = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData<HostConnection?>(HostConnection(client: DshClient(pending), isLocal: true)),
    );
    final checking = await _pump(tester, server: pendingServer, connection: pendingProvider);
    await _pumpUntil(tester, () => checking.views.settingsRows.any((row) => row['id'] == 'agent-providers-checking'));
    expect(checking.views.settingsRow('agent-providers-checking')['title'], zh.agentLoginChecking);
    expect(checking.views.settings!['subtitle'], isNull);
    final pendingSocket = pending.sockets.single;
    pendingSocket.reply(pendingSocket.requests.single, _piStatus(_providers()));
    await _settle(tester);

    // Error retries in place.
    await tester.pumpWidget(const SizedBox.shrink());
    final errorServer = FakeAgentServer();
    final view = _piStatus(_providers());
    var status = 0;
    errorServer.handlers['auth'] = (request, socket) {
      if (request['action'] == 'status') {
        status++;
        if (status == 1) {
          _fail(socket, request, 'status failed');
        } else {
          _reply(socket, request, view);
        }
        return;
      }
      _reply(socket, request, view);
    };
    final error = await _pump(tester, server: errorServer);
    expect(error.views.settingsRow('agent-providers-error')['title'], zh.agentLoginFailed);
    expect(error.views.settingsRow('agent-providers-error')['detail'], 'status failed');
    expect(error.views.settingsRow('agent-providers-retry')['title'], zh.commonRetry);
    expect(error.views.settingsRow('agent-providers-retry')['enabled'], isTrue);
    await error.views.settingsTap('agent-providers-retry');
    await _settle(tester);
    expect(status, 2);
    expect(error.views.settings!['subtitle'], zh.agentProvidersReadyCount(2));
    expect(error.views.settingsRow('agent-providers-connected-0')['title'], 'DeepSeek');

    // Not installed is its own message, not the login error.
    await tester.pumpWidget(const SizedBox.shrink());
    final absentServer = FakeAgentServer();
    var absentStatus = 0;
    absentServer.handlers['auth'] = (request, socket) {
      if (request['action'] == 'status') {
        absentStatus++;
        if (absentStatus == 1) {
          _fail(socket, request, 'not installed', code: 'not-installed');
        } else {
          _reply(socket, request, view);
        }
        return;
      }
      _reply(socket, request, view);
    };
    final absent = await _pump(tester, server: absentServer);
    expect(absent.views.settingsRows.map((r) => r['id']), ['agent-providers-unavailable', 'agent-providers-retry']);
    expect(absent.views.settingsRow('agent-providers-unavailable')['title'], zh.agentProvidersUnavailable('Pi'));
    expect(absent.views.settingsRow('agent-providers-unavailable')['detail'], '');
    expect(absent.views.settings!['subtitle'], isNull);
    await absent.views.settingsTap('agent-providers-retry');
    await _settle(tester);
    expect(absentStatus, 2);
    expect(absent.views.settingsRow('agent-providers-connected-0')['title'], 'DeepSeek');

    // Empty provider list keeps the no-provider subtitle and retry.
    await tester.pumpWidget(const SizedBox.shrink());
    final emptyServer = FakeAgentServer();
    var emptyStatus = 0;
    emptyServer.handlers['auth'] = (request, socket) {
      if (request['action'] == 'status') {
        emptyStatus++;
        _reply(socket, request, emptyStatus == 1 ? _piStatus(const []) : view);
        return;
      }
      _reply(socket, request, view);
    };
    final empty = await _pump(tester, server: emptyServer);
    expect(empty.views.settings!['subtitle'], zh.agentProvidersNone);
    expect(empty.views.settingsRow('agent-providers-unavailable')['title'], zh.agentProvidersUnavailable('Pi'));
    expect(empty.views.settingsRow('agent-providers-retry')['enabled'], isTrue);
    await empty.views.settingsTap('agent-providers-retry');
    await _settle(tester);
    expect(emptyStatus, 2);
    expect(empty.views.settings!['subtitle'], zh.agentProvidersReadyCount(2));
  });

  testWidgets('native view failure retries in place and cancel returns to the previous page', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final failed = await _pump(tester, server: server, pushRoute: true, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    failed.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(failed.views.settings!['title'], zh.agentLoginTitle('Pi'));
    expect(failed.views.settingsRow('agent-providers-connected-0')['title'], 'DeepSeek');

    await tester.pumpWidget(const SizedBox.shrink());
    await _pump(tester, server: server, pushRoute: true, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-providers')), findsOneWidget);
  });

  testWidgets('non-Android keeps the Flutter provider page', (tester) async {
    final server = FakeAgentServer();
    final view = _piStatus(_providers());
    _serveAuth(server, () => view);
    final rig = await _pump(tester, server: server, os: 'ios');
    expect(rig.views.settings, isNull);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.text(zh.agentLoginTitle('Pi')), findsWidgets);
    expect(find.text(zh.agentProvidersConnected), findsOneWidget);
    expect(find.text('DeepSeek'), findsWidgets);
  });
}
