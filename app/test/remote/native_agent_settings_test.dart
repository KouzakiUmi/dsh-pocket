// Android Agent settings mirror: translated rows and stable positional ids reach
// Kotlin, while Dart retains every provider write, dialog, child route, busy
// state and stale host/connection/snapshot fence.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/remote/agent_api_keys_page.dart';
import 'package:dsh_app/ui/remote/agent_custom_page.dart';
import 'package:dsh_app/ui/remote/agent_inventory_pages.dart';
import 'package:dsh_app/ui/remote/agent_settings_page.dart';
import 'package:dsh_app/ui/remote/agent_sign_in_page.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_app/ui/remote/native_agent_settings_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../agents/fake_agent_server.dart';
import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

class _Hosts extends ActiveHostController {
  _Hosts(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _FailingAvailability extends DisabledAgentBackends {
  @override
  Future<Set<String>> build() async => const {};

  @override
  Future<void> setDisabled(String backend, bool disabled) async => throw StateError('rejected');
}

class _Chat extends AgentChatController {
  @override
  AgentChatView build() => AgentChatView(backendId: 'claude');
}

class _Launcher extends StatelessWidget {
  const _Launcher({required this.backendId});
  final String backendId;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: FilledButton(
        key: const ValueKey('open-agent-settings'),
        onPressed: () => Navigator.of(context).push(AgentSettingsPage.route(backendId)),
        child: const Text('open'),
      ),
    ),
  );
}

class _Rig {
  _Rig(this.views, this.container, this.hosts, this.connection);
  final NativePageViews views;
  final ProviderContainer container;
  final _Hosts hosts;
  final StateProvider<AsyncValue<HostConnection?>> connection;
}

const _claude = AgentBackendInfo(
  id: 'claude',
  label: 'Claude Agent',
  acp: false,
  installed: true,
  auth: 'ok',
  version: '2.1.0',
);

AgentBackendsSnapshot _snapshot(AgentBackendInfo backend) => AgentBackendsSnapshot(backends: [backend], live: const []);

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
  FakeAgentServer? server,
  String backendId = 'claude',
  FutureOr<AgentBackendsSnapshot?> Function()? backends,
  FutureOr<AgentApiKeys?> Function()? keys,
  FutureOr<ModelChannels?> Function()? channels,
  FutureOr<AgentInventory?> Function()? inventory,
  bool failingAvailability = false,
  bool pushRoute = false,
  bool failSettings = false,
  String os = 'android',
  HostConnection? connectionOverride,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final hosts = _Hosts(HostRef.local);
  final connection = StateProvider<AsyncValue<HostConnection?>>(
    (ref) => AsyncData(
      connectionOverride ?? (server == null ? fakeConnection : HostConnection(client: server.client(), isLocal: true)),
    ),
  );
  final views = NativePageViews(tester)..failSettings = failSettings;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      pushRoute ? _Launcher(backendId: backendId) : AgentSettingsPage(backendId: backendId),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => hosts),
        activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
        agentBackendsProvider.overrideWith((ref) async {
          ref.watch(agentBackendsRefreshProvider);
          return backends?.call() ?? _snapshot(_claude);
        }),
        agentApiKeysProvider.overrideWith((ref, id) async => keys?.call()),
        modelChannelsProvider.overrideWith((ref) async => channels?.call()),
        agentInventoryProvider.overrideWith((ref, id) async => inventory?.call() ?? const AgentInventory()),
        agentChatProvider.overrideWith(_Chat.new),
        if (failingAvailability) disabledAgentBackendsProvider.overrideWith(_FailingAvailability.new),
      ],
    ),
  );
  await _settle(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  if (pushRoute) {
    await tester.tap(find.byKey(const ValueKey('open-agent-settings')));
    await _settle(tester);
  }
  return _Rig(views, container, hosts, connection);
}

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage).first).data.actions);

void _reply(FakeAgentSocket socket, Map<String, Object?> request, Object? result) =>
    socket.push({'id': request['id'], 'ok': true, 'result': result});

void _fail(FakeAgentSocket socket, Map<String, Object?> request, String code, String message) => socket.push({
  'id': request['id'],
  'ok': false,
  'error': {'code': code, 'message': message},
});

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('native page renders status, version, sign-in, keys, defaults, inventory and stable ids', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.claude': jsonEncode({
        'model': 'vendor/model-1',
        'mode': 'plan',
        'effort': 'high',
        'learned': true,
        'models': [
          {'id': 'vendor/model-1', 'label': 'Model One'},
          {'id': 'vendor/model-2', 'label': 'Model Two'},
        ],
        'modes': [
          {'id': 'default', 'label': '默认'},
          {'id': 'plan', 'label': '计划'},
        ],
        'efforts': [
          {'id': 'low', 'label': '低'},
          {'id': 'high', 'label': '高'},
        ],
      }),
    });
    final rig = await _pump(
      tester,
      keys: () async => const AgentApiKeys(
        backend: 'claude',
        active: 'one',
        keys: [
          AgentApiKey(id: 'one', name: 'One', keyTail: '1234'),
          AgentApiKey(id: 'two', name: 'Two', keyTail: '5678'),
        ],
      ),
      inventory: () async => const AgentInventory(
        mcpServers: [(name: 'alpha', status: 'connected', toolCount: 2, scope: null)],
        skills: [(name: 'Build', description: null, scope: null)],
        subagents: [(name: 'Review', description: null)],
        instructionFiles: [(path: '/private/AGENTS.md', exists: true, scope: 'user')],
      ),
    );
    expect(find.byType(NativeAgentSettingsPage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(rig.views.settings!['title'], 'Claude Agent');
    expect(rig.views.settings!['subtitle'], '${zh.agentBackendReady} · 2.1.0');
    expect(rig.views.settingsRow('agent-settings-state')['detail'], '2.1.0');
    expect(rig.views.settingsRow('agent-settings-use')['title'], zh.agentsUse);
    expect(rig.views.settingsRow('agent-settings-enabled')['kind'], 'toggle');
    expect(rig.views.settingsRow('agent-settings-enabled')['awaitConfirmation'], isTrue);
    expect(rig.views.settingsRow('agent-settings-keys')['detail'], zh.agentSettingsKeysSaved(2));
    expect(rig.views.settingsRow('agent-settings-new-chat-model')['detail'], 'Model One');
    expect(rig.views.settingsRow('agent-settings-new-chat-effort')['detail'], '高');
    expect(rig.views.settingsRow('agent-settings-new-chat-mode')['detail'], '计划');
    expect(rig.views.settingsRow('agent-settings-inventory-mcp')['detail'], zh.agentInventoryCount(1));
    expect(rig.views.settingsRow('agent-settings-inventory-skills')['detail'], zh.agentInventoryCount(2));
    expect(rig.views.settingsRow('agent-settings-instructions')['detail'], zh.agentInventoryCount(1));
    expect(rig.views.settingsRow('agent-settings-version')['detail'], '2.1.0');
    expect(rig.views.settings.toString(), isNot(contains('local.local')));
    expect(rig.views.settings.toString(), isNot(contains('/private/AGENTS.md')));
  });

  testWidgets('ACP status and shared channel entry retain their semantics', (tester) async {
    final rig = await _pump(
      tester,
      backendId: 'acp:pi',
      backends: () =>
          _snapshot(const AgentBackendInfo(id: 'acp:pi', label: 'Pi', acp: true, installed: true, version: '1.2.3')),
      channels: () async => const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', uses: {'acp:pi'}),
        ],
        targets: [ModelChannelTarget(backend: 'acp:pi', label: 'Pi', installed: true, many: true)],
      ),
    );
    await _pumpUntil(tester, () => rig.views.settingsRows.any((row) => row['id'] == 'agent-settings-channels'));
    expect(rig.views.settings!['subtitle'], '${zh.agentBackendReady} · 1.2.3 · ${zh.agentBackendAcp}');
    expect(rig.views.settingsRow('agent-settings-channels')['detail'], 'Alpha');
    expect(rig.views.settingsRows.any((row) => row['id'] == 'agent-settings-keys'), isFalse);
    expect(rig.views.settingsRow('agent-settings-inventory-mcp')['detail'], zh.agentInventoryMcpClientOnly);
  });

  testWidgets('loading, gone, offline and detection failure states retry in place', (tester) async {
    final pending = Completer<AgentBackendsSnapshot?>();
    final loading = await _pump(tester, backends: () => pending.future);
    expect(loading.views.settingsRow('agent-settings-loading')['title'], zh.agentBackendDetecting);
    await tester.pumpWidget(const SizedBox.shrink());

    final gone = await _pump(
      tester,
      backends: () async => const AgentBackendsSnapshot(backends: [], live: []),
    );
    expect(gone.views.settingsRow('agent-settings-gone')['title'], zh.agentSettingsGone);
    await tester.pumpWidget(const SizedBox.shrink());

    var fails = true;
    final errored = await _pump(
      tester,
      backends: () async {
        if (fails) throw StateError('detect failed');
        return _snapshot(_claude);
      },
    );
    expect(errored.views.settingsRow('agent-settings-error')['title'], zh.agentBackendDetectFailed);
    fails = false;
    await errored.views.settingsTap('agent-settings-retry');
    await _settle(tester);
    expect(errored.views.settingsRow('agent-settings-use')['title'], zh.agentsUse);
    await tester.pumpWidget(const SizedBox.shrink());

    final offline = await _pump(tester, connectionOverride: null, backends: () async => null);
    offline.container.read(offline.connection.notifier).state = const AsyncData<HostConnection?>(null);
    await _settle(tester);
    expect(offline.views.settingsRows.single['id'], 'offline');
  });

  testWidgets('disabled and current agents cannot be used; missing sign-in opens choose flow', (tester) async {
    SharedPreferences.setMockInitialValues({
      DisabledAgentBackends.keyFor(HostRef.local): ['claude'],
      AgentBackendChoiceController.keyFor(HostRef.local): 'claude',
    });
    final disabled = await _pump(tester);
    expect(disabled.views.settingsRow('agent-settings-use')['title'], zh.agentsUse);
    expect(disabled.views.settingsRow('agent-settings-use')['enabled'], isFalse);
    expect(disabled.views.settingsRow('agent-settings-enabled')['value'], isFalse);
    await tester.pumpWidget(const SizedBox.shrink());

    SharedPreferences.setMockInitialValues({});
    final current = await _pump(tester);
    await current.container.read(agentBackendChoiceProvider.notifier).select('claude');
    await _settle(tester);
    expect(current.views.settingsRow('agent-settings-use')['title'], zh.agentsInUse);
    expect(current.views.settingsRow('agent-settings-use')['kind'], 'info');
    await tester.pumpWidget(const SizedBox.shrink());

    SharedPreferences.setMockInitialValues({});
    final missing = await _pump(
      tester,
      server: FakeAgentServer(),
      pushRoute: true,
      backends: () => _snapshot(
        const AgentBackendInfo(id: 'claude', label: 'Claude Agent', acp: false, installed: true, auth: 'missing'),
      ),
    );
    await missing.views.settingsTap('agent-settings-use');
    await _settle(tester);
    final signIn = tester.widget<AgentSignInPage>(find.byType(AgentSignInPage));
    expect(signIn.choose, isTrue);
    expect(missing.container.read(agentBackendChoiceProvider), isNull);
  });

  testWidgets('use selects the backend and returns to the first route', (tester) async {
    final rig = await _pump(tester, pushRoute: true);
    await rig.views.settingsTap('agent-settings-use');
    await _settle(tester, 16);
    expect(rig.container.read(agentBackendChoiceProvider), 'claude');
    expect(find.byType(NativeAgentSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-agent-settings')), findsOneWidget);
  });

  testWidgets('availability toggle writes, rolls back on failure and is disabled while checking', (tester) async {
    final rig = await _pump(tester, server: FakeAgentServer());
    await rig.views.settingsTap('agent-settings-enabled', value: false);
    await _settle(tester);
    expect(rig.container.read(disabledAgentBackendsProvider).value, {'claude'});
    expect(rig.views.settingsRow('agent-settings-enabled')['value'], isFalse);
    await rig.views.settingsTap('agent-settings-enabled', value: true);
    await _settle(tester);
    expect(rig.container.read(disabledAgentBackendsProvider).value, isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());

    final failing = await _pump(tester, failingAvailability: true);
    await failing.views.settingsTap('agent-settings-enabled', value: false);
    await _settle(tester);
    expect(find.text(zh.commonSaveFailedRetry), findsOneWidget);
    expect(failing.views.settingsRow('agent-settings-enabled')['value'], isTrue);
    await tester.pumpWidget(const SizedBox.shrink());

    var fails = false;
    final checking = await _pump(
      tester,
      backends: () async {
        if (fails) throw StateError('refresh failed');
        return _snapshot(_claude);
      },
    );
    final staleActions = _actions(tester);
    fails = true;
    checking.container.invalidate(agentBackendsProvider);
    await _settle(tester);
    expect(checking.views.settingsRow('agent-settings-error')['title'], zh.agentBackendDetectFailed);
    expect(checking.views.settingsRow('agent-settings-retry')['enabled'], isTrue);
    await staleActions['agent-settings-enabled']!(false);
    expect(checking.container.read(disabledAgentBackendsProvider).value, isEmpty);
  });

  testWidgets('a host without an installer cannot start an unsupported installation', (tester) async {
    final rig = await _pump(
      tester,
      backends: () =>
          _snapshot(const AgentBackendInfo(id: 'claude', label: 'Claude Agent', acp: false, installed: false)),
    );
    expect(
      rig.views.settingsRow('agent-settings-install-manual')['title'],
      zh.agentBackendHowToInstall('Claude Agent'),
    );
    expect(_actions(tester).containsKey('agent-settings-install'), isFalse);
  });

  testWidgets('install keeps progress, rejects duplicate callbacks and reports failure', (tester) async {
    final server = FakeAgentServer();
    final pending = Completer<void>();
    final requests = <Map<String, Object?>>[];
    var reject = true;
    server.handlers['install'] = (request, socket) {
      requests.add(request);
      socket.push({'op': 'install-progress', 'backend': 'claude', 'stage': 'install', 'text': 'downloading'});
      unawaited(
        pending.future.then((_) {
          if (reject) {
            _reply(socket, request, {
              'ok': false,
              'tail': ['install rejected'],
            });
          } else {
            _reply(socket, request, {'ok': true});
          }
        }),
      );
    };
    final rig = await _pump(
      tester,
      server: server,
      backends: () => _snapshot(
        const AgentBackendInfo(
          id: 'claude',
          label: 'Claude Agent',
          acp: false,
          installed: false,
          installVersion: '0.3.346',
        ),
      ),
    );
    final oldActions = _actions(tester);
    await rig.views.settingsTap('agent-settings-install');
    await _settle(tester);
    expect(requests, hasLength(1));
    expect(requests.single['backend'], 'claude');
    expect(rig.views.settingsRow('agent-settings-install')['detail'], 'downloading');
    expect(rig.views.settingsRow('agent-settings-install')['enabled'], isFalse);
    await oldActions['agent-settings-install']!(true);
    expect(requests, hasLength(1));
    pending.complete();
    await _settle(tester);
    expect(find.text(zh.agentBackendInstallFailed('install rejected')), findsOneWidget);
    expect(rig.views.settingsRow('agent-settings-install')['enabled'], isTrue);
    ScaffoldMessenger.maybeOf(tester.element(find.byType(NativeAgentSettingsPage)))?.clearSnackBars();
    reject = false;
    await rig.views.settingsTap('agent-settings-install');
    await _settle(tester, 16);
    expect(requests, hasLength(2));
    expect(find.text(zh.agentBackendInstalled('Claude Agent')), findsOneWidget);
  });

  testWidgets('uninstall confirms, sends exact RPC and refreshes to the install action', (tester) async {
    final server = FakeAgentServer();
    var installed = true;
    final requests = <Map<String, Object?>>[];
    server.handlers['uninstall'] = (request, socket) {
      requests.add(request);
      installed = false;
      _reply(socket, request, <String, Object?>{});
    };
    final rig = await _pump(
      tester,
      server: server,
      backends: () => _snapshot(
        AgentBackendInfo(
          id: 'claude',
          label: 'Claude Agent',
          acp: false,
          installed: installed,
          canUninstall: installed,
          installVersion: installed ? null : '0.3.346',
        ),
      ),
    );
    await rig.views.settingsTap('agent-settings-uninstall');
    await _settle(tester);
    expect(requests, isEmpty);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(requests, isEmpty);
    await rig.views.settingsTap('agent-settings-uninstall');
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.agentUninstallTitle));
    await _settle(tester, 16);
    expect(requests.single['backend'], 'claude');
    expect(requests.single['confirm'], isTrue);
    expect(rig.views.settingsRow('agent-settings-install')['title'], zh.agentSettingsInstall);
    expect(find.text(zh.agentUninstallDone), findsOneWidget);
  });

  testWidgets('uninstall stays busy and reports the host in-use failure without removing the row', (tester) async {
    final server = FakeAgentServer();
    final pending = Completer<void>();
    Map<String, Object?>? request;
    server.handlers['uninstall'] = (req, socket) {
      request = req;
      unawaited(pending.future.then((_) => _fail(socket, req, 'agent-in-use', 'busy')));
    };
    final rig = await _pump(
      tester,
      server: server,
      backends: () => _snapshot(
        const AgentBackendInfo(id: 'claude', label: 'Claude Agent', acp: false, installed: true, canUninstall: true),
      ),
    );
    await rig.views.settingsTap('agent-settings-uninstall');
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.agentUninstallTitle));
    await _settle(tester);
    expect(request?['backend'], 'claude');
    expect(rig.views.settingsRow('agent-settings-uninstall')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-settings-uninstall')['detail'], zh.commonInProgress);
    pending.complete();
    await _settle(tester, 16);
    expect(find.text(zh.agentUninstallBusy), findsOneWidget);
    expect(rig.views.settingsRow('agent-settings-uninstall')['enabled'], isTrue);
  });

  testWidgets('stale agents expose update and managed Pi exposes repair through the same installer', (tester) async {
    final server = FakeAgentServer();
    final installs = <String>[];
    server.handlers['install'] = (request, socket) {
      installs.add(request['backend'] as String);
      _reply(socket, request, {'ok': true});
    };
    final stale = await _pump(
      tester,
      server: server,
      backends: () => _snapshot(
        const AgentBackendInfo(id: 'claude', label: 'Claude Agent', acp: false, installed: true, stale: true),
      ),
    );
    expect(stale.views.settingsRow('agent-settings-update')['title'], zh.agentSettingsUpdate);
    await stale.views.settingsTap('agent-settings-update');
    await _settle(tester, 16);
    expect(installs, ['claude']);
    await tester.pumpWidget(const SizedBox.shrink());

    final pi = await _pump(
      tester,
      server: server,
      backendId: 'acp:pi',
      backends: () =>
          _snapshot(const AgentBackendInfo(id: 'acp:pi', label: 'Pi', acp: true, installed: true, canUninstall: true)),
    );
    expect(pi.views.settingsRow('agent-settings-repair')['title'], zh.agentRepairInstall);
    await pi.views.settingsTap('agent-settings-repair');
    await _settle(tester, 16);
    expect(installs, ['claude', 'acp:pi']);
  });

  testWidgets('sign-in, keys, custom and inventory entries push their existing Dart pages', (tester) async {
    final rig = await _pump(tester, server: FakeAgentServer());
    await rig.views.settingsTap('agent-settings-sign-in');
    await _settle(tester);
    expect(find.byType(AgentSignInPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(AgentSignInPage))).pop();
    await _settle(tester, 16);

    await rig.views.settingsTap('agent-settings-keys');
    await _settle(tester);
    expect(find.byType(AgentApiKeysPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(AgentApiKeysPage))).pop();
    await _settle(tester, 16);

    await rig.views.settingsTap('agent-settings-instructions');
    await _settle(tester);
    await _pumpUntil(tester, () => find.byType(AgentInventoryPage).evaluate().isNotEmpty);
    expect(find.byType(AgentInventoryPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(AgentInventoryPage))).pop();
    await _settle(tester, 16);
    await tester.pumpWidget(const SizedBox.shrink());

    final custom = await _pump(
      tester,
      server: FakeAgentServer(),
      backendId: 'acp:custom-private',
      backends: () =>
          _snapshot(const AgentBackendInfo(id: 'acp:custom-private', label: 'Private', acp: true, installed: true)),
    );
    await custom.views.settingsTap('agent-settings-custom');
    await _settle(tester);
    expect(find.byType(AgentCustomAgentsPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(AgentCustomAgentsPage))).pop();
    await _settle(tester, 16);
    await tester.pumpWidget(const SizedBox.shrink());

    final channels = await _pump(
      tester,
      channels: () async => const ModelChannels(
        targets: [ModelChannelTarget(backend: 'claude', label: 'Claude', installed: true)],
      ),
    );
    await channels.views.settingsTap('agent-settings-channels');
    await _settle(tester);
    expect(find.byType(ModelChannelsPage), findsOneWidget);
  });

  testWidgets('an uninstall confirmation from a retired host cannot send its RPC', (tester) async {
    final server = FakeAgentServer();
    final requests = <Map<String, Object?>>[];
    server.handlers['uninstall'] = (request, socket) {
      requests.add(request);
      _reply(socket, request, <String, Object?>{});
    };
    final rig = await _pump(
      tester,
      server: server,
      backends: () => _snapshot(
        const AgentBackendInfo(id: 'claude', label: 'Claude Agent', acp: false, installed: true, canUninstall: true),
      ),
    );
    await rig.views.settingsTap('agent-settings-uninstall');
    await _settle(tester);
    rig.hosts.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.agentUninstallTitle));
    await _settle(tester, 16);
    expect(requests, isEmpty);
    expect(find.text(zh.agentUninstallDone), findsNothing);
  });

  testWidgets('new-chat model, effort and risky mode keep Flutter pickers and writes', (tester) async {
    SharedPreferences.setMockInitialValues({
      'agent_defaults.local.local.claude': jsonEncode({
        'mode': 'default',
        'effort': 'high',
        'learned': true,
        'models': [
          {'id': 'vendor/one', 'label': 'One'},
          {'id': 'vendor/two', 'label': 'Two'},
        ],
        'modes': [
          {'id': 'default', 'label': '默认'},
          {'id': 'bypassPermissions', 'label': '跳过权限'},
        ],
        'efforts': [
          {'id': 'low', 'label': '低'},
          {'id': 'high', 'label': '高'},
        ],
      }),
    });
    final rig = await _pump(tester);
    await rig.views.settingsTap('agent-settings-new-chat-model');
    await _settle(tester);
    expect(find.byKey(const ValueKey('agent-default-model-clear')), findsOneWidget);
    await rig.views.modelPick('vendor/two');
    await _settle(tester);
    expect(rig.container.read(agentChatDefaultsProvider('claude')).model, 'vendor/two');

    await rig.views.settingsTap('agent-settings-new-chat-effort');
    await _settle(tester);
    await tester.tap(find.text('低'));
    await _settle(tester);
    expect(rig.container.read(agentChatDefaultsProvider('claude')).effort, 'low');

    await rig.views.settingsTap('agent-settings-new-chat-mode');
    await _settle(tester);
    await tester.tap(find.text('跳过权限'));
    await _settle(tester);
    expect(find.byKey(const ValueKey('risk-confirm')), findsOneWidget);
    expect(rig.container.read(agentChatDefaultsProvider('claude')).mode, 'default');
    await tester.tap(find.byKey(const ValueKey('risk-confirm')));
    await _settle(tester);
    expect(rig.container.read(agentChatDefaultsProvider('claude')).mode, 'bypassPermissions');
  });

  testWidgets('Codex extended context keeps host settings RPC and optimistic rollback', (tester) async {
    final server = FakeAgentServer();
    var value = false;
    var reject = false;
    final writes = <bool?>[];
    server.handlers['settings'] = (request, socket) {
      if (request.containsKey('codexExtendedContext')) {
        final next = request['codexExtendedContext'] as bool?;
        writes.add(next);
        if (reject) {
          _fail(socket, request, 'unavailable', 'write rejected');
          return;
        }
        value = next!;
      }
      _reply(socket, request, {'idleMinutes': 10, 'maxLive': 2, 'codexExtendedContext': value});
    };
    final rig = await _pump(
      tester,
      server: server,
      backendId: 'codex',
      backends: () =>
          _snapshot(const AgentBackendInfo(id: 'codex', label: 'Codex', acp: false, installed: true, version: '1.0.0')),
    );
    expect(rig.views.settingsRow('codex-extended-context')['value'], isFalse);
    await rig.views.settingsTap('codex-extended-context', value: true);
    await _settle(tester, 16);
    expect(writes, [true]);
    expect(rig.views.settingsRow('codex-extended-context')['value'], isTrue);
    reject = true;
    await rig.views.settingsTap('codex-extended-context', value: false);
    await _settle(tester, 16);
    expect(rig.views.settingsRow('codex-extended-context')['value'], isTrue);
    expect(find.textContaining('write rejected'), findsOneWidget);
  });

  testWidgets('A to B to A and a replaced connection retire old row callbacks and results', (tester) async {
    final server = FakeAgentServer();
    final pending = Completer<void>();
    final requests = <Map<String, Object?>>[];
    server.handlers['install'] = (request, socket) {
      requests.add(request);
      unawaited(pending.future.then((_) => _reply(socket, request, {'ok': true})));
    };
    final rig = await _pump(
      tester,
      server: server,
      backends: () => _snapshot(
        const AgentBackendInfo(
          id: 'claude',
          label: 'Claude Agent',
          acp: false,
          installed: false,
          installVersion: '0.3.346',
        ),
      ),
    );
    final oldActions = _actions(tester);
    final originalConnection = rig.container.read(rig.connection);
    rig.hosts.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    rig.hosts.switchTo(HostRef.local);
    await _settle(tester);
    rig.container.read(rig.connection.notifier).state = const AsyncData<HostConnection?>(null);
    await _settle(tester);
    rig.container.read(rig.connection.notifier).state = originalConnection;
    await _settle(tester);
    final refresh = rig.container.read(agentBackendsRefreshProvider);
    await oldActions['agent-settings-detect']!(true);
    await oldActions['agent-settings-install']!(true);
    expect(rig.container.read(agentBackendsRefreshProvider), refresh);
    expect(requests, isEmpty);

    await rig.views.settingsTap('agent-settings-install');
    await _settle(tester);
    expect(requests, hasLength(1));
    rig.container.read(rig.connection.notifier).state = const AsyncData<HostConnection?>(null);
    await _settle(tester);
    final retiredRefresh = rig.container.read(agentBackendsRefreshProvider);
    pending.complete();
    await _settle(tester, 16);
    expect(rig.container.read(agentBackendsRefreshProvider), retiredRefresh);
    expect(find.text(zh.agentBackendInstalled('Claude Agent')), findsNothing);
  });

  testWidgets('native view failure retries in place or cancels to the previous page', (tester) async {
    final retry = await _pump(tester, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], 'Claude Agent');
    await tester.pumpWidget(const SizedBox.shrink());

    final cancel = await _pump(tester, failSettings: true, pushRoute: true);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 16);
    expect(find.byType(NativeAgentSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-agent-settings')), findsOneWidget);
  });

  testWidgets('non-Android keeps the original Flutter settings page', (tester) async {
    final rig = await _pump(tester, os: 'ios');
    expect(find.byType(NativeAgentSettingsPage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.text('Claude Agent'), findsWidgets);
    await tester.scrollUntilVisible(find.text(zh.commonVersion), 400);
    expect(find.text('2.1.0'), findsWidgets);
    expect(rig.views.settings, isNull);
  });
}
