// The Android per-service Agent sign-in: Dart owns every RPC, timer, answer,
// clipboard and stale-callback fence; Kotlin gets translated rows only.
//
//   flutter test test/remote/native_agent_provider_login_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/common/masked_text_controller.dart';
import 'package:dsh_app/ui/remote/agent_providers_page.dart';
import 'package:dsh_app/ui/remote/native_agent_provider_login_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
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

const _provider = AgentAuthProvider(id: 'github-copilot', name: 'GitHub Copilot', signIn: 'GitHub account');

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Launcher extends StatelessWidget {
  const _Launcher({required this.onResult, this.type = 'oauth'});
  final ValueChanged<bool?> onResult;
  final String type;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: FilledButton(
        key: const ValueKey('open-login'),
        onPressed: () async {
          final result = await Navigator.of(context)
              .push<bool>(agentProviderLoginRoute(backendId: 'acp:pi', provider: _provider, type: type));
          onResult(result);
        },
        child: const Text('open'),
      ),
    ),
  );
}

class _Rig {
  _Rig(this.views, this.server, this.host, this.connection, this.result);
  final NativePageViews views;
  final FakeAgentServer server;
  final _Host host;
  final StateProvider<AsyncValue<HostConnection?>> connection;
  final ValueNotifier<bool?> result;
}

Map<String, Object?> _view({
  String? state = 'waiting',
  String loginId = 'login-1',
  String? url,
  String? code,
  String? message,
  String? error,
  List<String> tail = const [],
  Map<String, Object?>? prompt,
}) => {
  'backend': 'acp:pi',
  'method': 'providers',
  'command': 'pi auth login',
  'login': true,
  'state': state,
  'loginId': loginId,
  'provider': 'github-copilot',
  if (url != null) 'url': url,
  if (code != null) 'code': code,
  if (message != null) 'message': message,
  if (error != null) 'error': error,
  'tail': tail,
  if (prompt != null) 'prompt': prompt,
};

Map<String, Object?> _prompt(
  String type, {
  String message = 'Enter it',
  String? placeholder,
  List<Map<String, Object?>> options = const [],
}) => {'type': type, 'message': message, if (placeholder != null) 'placeholder': placeholder, 'options': options};

void _reply(FakeAgentSocket socket, Map<String, Object?> request, Object? result) =>
    socket.push({'id': request['id'], 'ok': true, 'result': result});

void _fail(FakeAgentSocket socket, Map<String, Object?> request, String message, {String code = 'failed'}) =>
    socket.push({
      'id': request['id'],
      'ok': false,
      'error': {'code': code, 'message': message},
    });

void _serve(
  FakeAgentServer server,
  Map<String, Object?> Function() login, {
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onLogin,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onStatus,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onSubmit,
  void Function(FakeAgentSocket socket, Map<String, Object?> request)? onCancel,
}) {
  server.handlers['auth'] = (request, socket) {
    switch (request['action']) {
      case 'login':
        if (onLogin != null) {
          onLogin(socket, request);
        } else {
          _reply(socket, request, login());
        }
      case 'status':
        if (onStatus != null) {
          onStatus(socket, request);
        } else {
          _reply(socket, request, login());
        }
      case 'submit':
        if (onSubmit != null) {
          onSubmit(socket, request);
        } else {
          _reply(socket, request, login());
        }
      case 'cancel':
        if (onCancel != null) {
          onCancel(socket, request);
        } else {
          _reply(socket, request, login());
        }
      default:
        _fail(socket, request, 'unexpected auth action: ${request['action']}');
    }
  };
}

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump();
  }
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 1)));
  await tester.pump();
}

Future<void> _pumpUntil(WidgetTester tester, bool Function() ready, [int frames = 40]) async {
  for (var i = 0; i < frames && !ready(); i++) {
    await tester.pump();
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 1)));
  }
  expect(ready(), isTrue);
}

Future<void> _routeFrame(WidgetTester tester) async {
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 350));
  await _settle(tester);
}

/// Row calls must not borrow the engine-settings helper's 1.2s fake-clock
/// flush: this page owns 900ms, 1.5s and 2s timers whose boundaries are tested
/// explicitly below. Yield real async work without advancing those timers.
Future<void> _tap(NativePageViews views, String id, {Object? value = true, bool route = false}) async {
  final channel = views.settingsChannel;
  expect(channel, isNotNull);
  await views.tester.binding.defaultBinaryMessenger.handlePlatformMessage(
    channel!.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': id, 'value': value}),
    ),
    (_) {},
  );
  if (route) {
    await _routeFrame(views.tester);
  } else {
    await _settle(views.tester);
  }
}

Future<_Rig> _pump(
  WidgetTester tester, {
  required FakeAgentServer server,
  String os = 'android',
  String type = 'oauth',
  _Host? host,
  StateProvider<AsyncValue<HostConnection?>>? connection,
  bool failSettings = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final hostController = host ?? _Host(HostRef.local);
  final conn =
      connection ??
      StateProvider<AsyncValue<HostConnection?>>(
        (ref) => AsyncData(HostConnection(client: server.client(), isLocal: true)),
      );
  final result = ValueNotifier<bool?>(null);
  addTearDown(result.dispose);
  final views = NativePageViews(tester)..failSettings = failSettings;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      _Launcher(onResult: (value) => result.value = value, type: type),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => hostController),
        activeConnectionProvider.overrideWith((ref) => ref.watch(conn)),
      ],
    ),
  );
  await _settle(tester);
  await tester.tap(find.byKey(const ValueKey('open-login')));
  await _routeFrame(tester);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
  return _Rig(views, server, hostController, conn, result);
}

List<Map<String, Object?>> _requests(FakeAgentServer server, String action) => [
  for (final request in server.requests)
    if (request['op'] == 'auth' && request['action'] == action) request,
];

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions);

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

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  Future<void> enterSecret(WidgetTester tester, String answer) async {
    final submit = find.widgetWithText(FilledButton, zh.commonContinue);
    expect(tester.widget<FilledButton>(submit).onPressed, isNull);
    await tester.enterText(find.byType(TextField), answer);
    await tester.pump(); // Rebuild the dialog's disabled Continue button after onChanged.
    expect(tester.widget<FilledButton>(submit).onPressed, isNotNull);
  }

  testWidgets('starting, failed retry, title, subtitle and API Key note stay Dart-owned', (tester) async {
    final server = FakeAgentServer();
    var logins = 0;
    server.handlers['auth'] = (request, socket) {
      if (request['action'] == 'login') {
        logins++;
        if (logins > 1) {
          _reply(socket, request, _view(state: 'waiting', code: 'ABCD', message: 'waiting'));
          return;
        }
      }
      _fail(socket, request, 'login refused');
    };
    final rig = await _pump(tester, server: server, type: 'api_key');
    expect(rig.views.settings!['title'], zh.agentProviderLoginTitle('GitHub Copilot'));
    expect(rig.views.settings!['subtitle'], 'API Key');
    expect(rig.views.settingsRow('agent-provider-login-status')['title'], zh.agentProviderFailed);
    expect(rig.views.settingsRow('agent-provider-login-problem')['title'], 'login refused');
    expect(rig.views.settingsRow('agent-provider-login-note')['title'], zh.agentApiKeyStaysOnHost);
    expect(rig.views.settingsRow('agent-provider-login-retry')['enabled'], isTrue);
    expect(_requests(server, 'login').single['provider'], 'github-copilot');
    expect(_requests(server, 'login').single['type'], 'api_key');

    await _tap(rig.views, 'agent-provider-login-retry');
    await _settle(tester);
    expect(logins, 2);
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], zh.agentProviderDeviceHint);
    expect(rig.views.settingsRow('agent-provider-login-note')['title'], zh.agentApiKeyStaysOnHost);
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-provider-login-close'), isFalse);
  });

  testWidgets('a pending login shows the loading semantic then waiting device code', (tester) async {
    final server = FakeAgentServer();
    final pending = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serve(server, () => _view(), onLogin: (socket, request) => pending.add((socket: socket, request: request)));
    final rig = await _pump(tester, server: server);
    expect(rig.views.settings!['subtitle'], 'GitHub account');
    expect(rig.views.settingsRow('agent-provider-login-status')['title'], zh.agentProviderStarting);
    expect(rig.views.settingsRow('agent-provider-login-status')['semanticLabel'], zh.commonInProgress);
    expect(rig.views.settingsRow('agent-provider-login-status')['icon'], AppIcons.inProgress.codePoint);
    _reply(pending.single.socket, pending.single.request, _view(code: 'ABCD-EFGH', message: 'device waiting'));
    await _settle(tester);
    await _pumpUntil(tester, () => rig.views.settingsRows.any((row) => row['id'] == 'agent-provider-login-code'));
    expect(rig.views.settingsRow('agent-provider-login-code')['title'], 'ABCD-EFGH');
    expect(rig.views.settingsRow('agent-provider-login-code')['mono'], isTrue);
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], zh.agentProviderDeviceHint);
    expect(rig.views.settingsRows.any((row) => row['id'] == 'agent-provider-login-message'), isFalse);
  });

  testWidgets('device code copies for 1.5s and Open copies then launches without auto-open', (tester) async {
    final clipboard = _Clipboard(tester);
    final launched = <String>[];
    const channel = MethodChannel('plugins.flutter.io/url_launcher');
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'launch') launched.add((call.arguments as Map)['url'] as String);
      return true;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    final server = FakeAgentServer();
    _serve(
      server,
      () => _view(code: 'ABCD', url: 'https://example.com/device'),
      // A poll replaces the immutable job view. Hold it so this test exercises
      // the copied-label timer without changing the row's ownership ticket.
      onStatus: (_, _) {},
    );
    final rig = await _pump(tester, server: server);
    expect(launched, isEmpty, reason: 'a device-code URL does not auto-open');
    await _tap(rig.views, 'agent-provider-login-copy-code');
    await _settle(tester);
    expect(clipboard.writes, ['ABCD']);
    expect(rig.views.settingsRow('agent-provider-login-code')['detail'], zh.commonCopied);
    await tester.pump(const Duration(milliseconds: 1499));
    expect(rig.views.settingsRow('agent-provider-login-code')['detail'], zh.commonCopied);
    await tester.pump(const Duration(milliseconds: 1));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-code')['detail'], '');
    await _tap(rig.views, 'agent-provider-login-open');
    await _settle(tester);
    expect(clipboard.writes, ['ABCD', 'ABCD']);
    expect(launched, ['https://example.com/device']);
  });

  testWidgets('URL-only login auto-opens once, copies HTTPS link and opens on demand', (tester) async {
    final clipboard = _Clipboard(tester);
    final launched = <String>[];
    const channel = MethodChannel('plugins.flutter.io/url_launcher');
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'launch') launched.add((call.arguments as Map)['url'] as String);
      return true;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    final server = FakeAgentServer();
    var polls = 0;
    _serve(
      server,
      () => _view(url: 'https://example.com/login', message: 'browser waiting'),
      onStatus: (socket, request) {
        polls++;
        _reply(socket, request, _view(url: 'https://example.com/login', message: 'browser waiting'));
      },
    );
    final rig = await _pump(tester, server: server);
    expect(launched, ['https://example.com/login']);
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], zh.agentProviderBrowserHint);
    expect(rig.views.settingsRow('agent-provider-login-message')['title'], 'browser waiting');
    await _tap(rig.views, 'agent-provider-login-copy-link');
    await _settle(tester);
    expect(clipboard.writes, ['https://example.com/login']);
    await _tap(rig.views, 'agent-provider-login-open');
    await _settle(tester);
    expect(launched, ['https://example.com/login', 'https://example.com/login']);
    final pollsBefore = polls;
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(polls - pollsBefore, inInclusiveRange(1, 2));
    expect(launched, hasLength(2), reason: 'polling the same URL must not auto-open it again');
  });

  testWidgets('secret dialog masks, pastes, shows/hides, cancels and restores the answer', (tester) async {
    final clipboard = _Clipboard(tester)..read = '  pasted-key  ';
    final server = FakeAgentServer();
    var job = _view(
      url: 'https://example.com/key',
      prompt: _prompt('secret', message: 'Paste your key', placeholder: 'sk-…'),
    );
    final submits = <Map<String, Object?>>[];
    _serve(
      server,
      () => job,
      onSubmit: (socket, request) {
        submits.add(request);
        job = _view(
          state: 'waiting',
          prompt: _prompt('secret', message: 'Paste your key', placeholder: 'sk-…'),
        );
        _reply(socket, request, job);
      },
    );
    final rig = await _pump(tester, server: server, type: 'api_key');
    expect(rig.views.settingsRow('agent-provider-login-prompt')['title'], 'API Key');
    expect(rig.views.settingsRow('agent-provider-login-continue')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-provider-login-note')['title'], zh.agentApiKeyStaysOnHost);
    await _tap(rig.views, 'agent-provider-login-prompt', route: true);
    await _settle(tester);
    var field = tester.widget<TextField>(find.byType(TextField));
    expect((field.controller as MaskedTextController).masked, isTrue);
    expect(field.autofocus, isTrue);
    await tester.tap(find.text(zh.commonPaste));
    await _settle(tester);
    expect((field.controller as MaskedTextController).text, 'pasted-key');
    expect(rig.views.settingsRows.any((r) => ((r['detail'] as String?) ?? '').contains('pasted-key')), isFalse);
    await tester.tap(find.byIcon(AppIcons.showSecret));
    await _settle(tester);
    expect((field.controller as MaskedTextController).masked, isFalse);
    await tester.tap(find.byIcon(AppIcons.hideSecret));
    await _settle(tester);
    expect((field.controller as MaskedTextController).masked, isTrue);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _routeFrame(tester);
    expect(submits, isEmpty);
    expect(rig.views.settingsRow('agent-provider-login-continue')['enabled'], isFalse);

    await _tap(rig.views, 'agent-provider-login-prompt', route: true);
    await _settle(tester);
    await enterSecret(tester, '  secret-answer  ');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonContinue));
    await _routeFrame(tester);
    await _pumpUntil(tester, () => submits.isNotEmpty);
    expect(submits.single['code'], 'secret-answer');
    expect(submits.single['loginId'], 'login-1');
    expect(submits.single['backend'], 'acp:pi');
    expect(rig.views.settingsRow('agent-provider-login-prompt')['enabled'], isTrue);
  });

  testWidgets('text prompt submits its trimmed answer once while busy', (tester) async {
    final server = FakeAgentServer();
    final pending = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    var job = _view(
      prompt: _prompt('text', message: 'Account name', placeholder: 'name'),
    );
    _serve(server, () => job, onSubmit: (socket, request) => pending.add((socket: socket, request: request)));
    final rig = await _pump(tester, server: server);
    expect(rig.views.settingsRow('agent-provider-login-continue')['enabled'], isTrue);
    final before = _actions(tester);
    await _tap(rig.views, 'agent-provider-login-prompt', route: true);
    await _settle(tester);
    await tester.enterText(find.byType(TextField), 'alice');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonContinue));
    await _routeFrame(tester);
    expect(pending, hasLength(1));
    expect(pending.single.request['code'], 'alice');
    expect(rig.views.settingsRow('agent-provider-login-continue')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-provider-login-continue')['detail'], zh.commonInProgress);
    await before['agent-provider-login-continue']!(true);
    expect(pending, hasLength(1));
    job = _view(
      prompt: _prompt('text', message: 'Account name', placeholder: 'name'),
    );
    _reply(pending.single.socket, pending.single.request, job);
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-continue')['enabled'], isTrue);
  });

  testWidgets('select options submit their stable ids and select has no Continue', (tester) async {
    final server = FakeAgentServer();
    final submits = <Map<String, Object?>>[];
    _serve(
      server,
      () => _view(
        prompt: _prompt(
          'select',
          message: 'Choose account',
          options: [
            {'id': 'one', 'label': 'Work', 'description': 'work account'},
            {'id': 'two', 'label': 'Personal'},
          ],
        ),
      ),
      onSubmit: (socket, request) {
        submits.add(request);
        _reply(socket, request, _view());
      },
    );
    final rig = await _pump(tester, server: server);
    expect(rig.views.settingsRow('agent-provider-login-prompt-message')['title'], 'Choose account');
    expect(rig.views.settingsRow('agent-provider-login-option-0')['title'], 'Work');
    expect(rig.views.settingsRow('agent-provider-login-option-0')['detail'], 'work account');
    expect(rig.views.settingsRow('agent-provider-login-option-1')['title'], 'Personal');
    expect(rig.views.settingsRows.any((r) => r['id'] == 'agent-provider-login-continue'), isFalse);
    await _tap(rig.views, 'agent-provider-login-option-1');
    await _settle(tester);
    expect(submits.single['code'], 'two');
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], zh.agentProviderWorking);
  });

  testWidgets('poll succeeds after 2s and done auto-pops true only after 900ms', (tester) async {
    final server = FakeAgentServer();
    final logins = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    final pending = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serve(
      server,
      () => _view(),
      onLogin: (socket, request) => logins.add((socket: socket, request: request)),
      onStatus: (socket, request) => pending.add((socket: socket, request: request)),
    );
    final rig = await _pump(tester, server: server);
    // Start the poll clock only after the route's entrance animation.
    _reply(logins.single.socket, logins.single.request, _view(message: 'working'));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], 'working');
    await tester.pump(const Duration(milliseconds: 1999));
    expect(pending, isEmpty);
    await tester.pump(const Duration(milliseconds: 1));
    await _settle(tester);
    expect(pending, hasLength(1));
    expect(pending.single.request['loginId'], 'login-1');
    _reply(pending.single.socket, pending.single.request, _view(state: 'done'));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-status')['title'], zh.agentProviderDone('GitHub Copilot'));
    expect(rig.views.settingsRow('agent-provider-login-status')['icon'], AppIcons.success.codePoint);
    expect(find.byType(NativeAgentProviderLoginPage), findsOneWidget);
    await tester.pump(const Duration(milliseconds: 899));
    expect(rig.result.value, isNull);
    await tester.pump(const Duration(milliseconds: 1));
    await _settle(tester);
    expect(rig.result.value, isTrue);
    await _routeFrame(tester); // The pop result precedes removal of the outgoing page.
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
  });

  testWidgets('poll remote failure becomes failed; cancelled pops false', (tester) async {
    final server = FakeAgentServer();
    _serve(server, () => _view(), onStatus: (socket, request) => _fail(socket, request, 'login expired'));
    final rig = await _pump(tester, server: server);
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-status')['title'], zh.agentProviderFailed);
    expect(rig.views.settingsRow('agent-provider-login-problem')['title'], 'login expired');

    await _tap(rig.views, 'agent-provider-login-close');
    await _routeFrame(tester);
    expect(rig.result.value, isFalse);

    final cancelledServer = FakeAgentServer();
    _serve(cancelledServer, () => _view(state: 'cancelled'));
    final cancelled = await _pump(tester, server: cancelledServer);
    expect(cancelled.result.value, isFalse);
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
  });

  testWidgets('submit error stays visible and polling resumes', (tester) async {
    final server = FakeAgentServer();
    final polls = <Map<String, Object?>>[];
    _serve(
      server,
      () => _view(prompt: _prompt('secret', message: 'Key')),
      onSubmit: (socket, request) => _fail(socket, request, 'wrong key'),
      onStatus: (socket, request) {
        polls.add(request);
        _reply(socket, request, _view(prompt: _prompt('secret', message: 'Key')));
      },
    );
    final rig = await _pump(tester, server: server);
    await _tap(rig.views, 'agent-provider-login-prompt', route: true);
    await _settle(tester);
    await enterSecret(tester, 'wrong');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonContinue));
    await _routeFrame(tester);
    expect(_requests(server, 'submit').single['code'], 'wrong');
    expect(rig.views.settingsRow('agent-provider-login-error')['title'], 'wrong key');
    expect(rig.views.settingsRow('agent-provider-login-prompt')['detailColor'], isNotNull);
    expect(polls, isEmpty);
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(polls, hasLength(1));
    expect(polls.single['loginId'], 'login-1');
    expect(rig.views.settingsRow('agent-provider-login-error')['title'], 'wrong key');
  });

  testWidgets('host round-trip releases waiting login and ignores its late old result', (tester) async {
    final host = _Host(HostRef.local);
    final server = FakeAgentServer();
    final cancels = <Map<String, Object?>>[];
    final pending = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serve(
      server,
      () => _view(message: 'old host'),
      onStatus: (socket, request) => pending.add((socket: socket, request: request)),
      onCancel: (socket, request) {
        cancels.add(request);
        _reply(socket, request, _view(state: 'cancelled'));
      },
    );
    final rig = await _pump(tester, server: server, host: host);
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(pending, hasLength(1));
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(cancels, hasLength(1));
    expect(cancels.single['loginId'], 'login-1');
    host.switchTo(HostRef.local);
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], 'old host');
    expect(rig.result.value, isNull);
    // The old channel was retired: even if its held response could be delivered,
    // it cannot replace the current job or pop this route.
    expect(pending.single.request['loginId'], 'login-1');
    expect(_requests(server, 'login').length, greaterThanOrEqualTo(2));
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump(const Duration(seconds: 91));
    await _settle(tester);
  });

  testWidgets('a replaced connection retires the old login result and old row callbacks', (tester) async {
    final old = FakeAgentServer();
    final pending = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serve(
      old,
      () => _view(message: 'old host', url: 'https://example.com/old'),
      onStatus: (socket, request) => pending.add((socket: socket, request: request)),
    );
    final rig = await _pump(tester, server: old);
    final oldActions = _actions(tester);
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(pending, hasLength(1));

    final next = FakeAgentServer();
    _serve(next, () => _view(message: 'new host', url: 'https://example.com/new'));
    final container = ProviderScope.containerOf(tester.element(find.byType(NativeAgentProviderLoginPage)));
    container.read(rig.connection.notifier).state = AsyncData(HostConnection(client: next.client(), isLocal: false));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-message')['title'], 'new host');
    _reply(pending.single.socket, pending.single.request, _view(state: 'done'));
    await _settle(tester);
    expect(rig.result.value, isNull);
    expect(rig.views.settingsRow('agent-provider-login-message')['title'], 'new host');
    await oldActions['agent-provider-login-open']!(true);
    await _settle(tester);
    expect(rig.views.settingsRow('agent-provider-login-message')['title'], 'new host');
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump(const Duration(seconds: 91));
    await _settle(tester);
  });

  testWidgets('a poll for another login cannot replace the current prompt or answer ownership', (tester) async {
    final server = FakeAgentServer();
    final pending = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serve(
      server,
      () => _view(prompt: _prompt('secret', message: 'Old key')),
      onStatus: (socket, request) => pending.add((socket: socket, request: request)),
      onSubmit: (socket, request) => _reply(socket, request, _view(message: 'answer accepted')),
    );
    final rig = await _pump(tester, server: server);
    await _tap(rig.views, 'agent-provider-login-prompt', route: true);
    await _settle(tester);
    await enterSecret(tester, 'old-answer');
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(pending.single.request['loginId'], 'login-1');
    _reply(
      pending.single.socket,
      pending.single.request,
      _view(
        loginId: 'login-2',
        prompt: _prompt('secret', message: 'New key'),
      ),
    );
    await _settle(tester);
    // The Host may answer a status request with a different login identity.
    // That reply is not the current job: neither the dialog nor the native row
    // may adopt its prompt, and the current answer still belongs to login-1.
    expect(find.descendant(of: find.byType(AlertDialog), matching: find.text('Old key')), findsOneWidget);
    expect(rig.views.settingsRow('agent-provider-login-prompt')['title'], 'Old key');
    expect(_requests(server, 'submit'), isEmpty);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonContinue));
    await _routeFrame(tester);
    final submits = _requests(server, 'submit');
    expect(submits.single['code'], 'old-answer');
    expect(submits.single['loginId'], 'login-1');
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], 'answer accepted');
  });

  testWidgets('a connection error reschedules polling and a later poll can finish', (tester) async {
    final server = FakeAgentServer();
    final polls = <({FakeAgentSocket socket, Map<String, Object?> request})>[];
    _serve(server, () => _view(), onStatus: (socket, request) => polls.add((socket: socket, request: request)));
    final rig = await _pump(tester, server: server);
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(polls, hasLength(1));
    unawaited(polls.single.socket.close());
    await _settle(tester, 20);
    expect(rig.views.settingsRow('agent-provider-login-hint')['title'], zh.agentProviderWorking);
    expect(polls, hasLength(1));
    await tester.pump(const Duration(seconds: 2));
    await _settle(tester);
    expect(polls, hasLength(2));
    _reply(polls.last.socket, polls.last.request, _view(state: 'done'));
    await _settle(tester);
    await tester.pump(const Duration(milliseconds: 900));
    await _settle(tester);
    expect(rig.result.value, isTrue);
    await tester.pump(const Duration(seconds: 91));
    await _settle(tester);
  });

  testWidgets('dispose cancels the waiting login and removes poll and copied timers', (tester) async {
    final clipboard = _Clipboard(tester);
    final server = FakeAgentServer();
    final cancels = <Map<String, Object?>>[];
    _serve(
      server,
      () => _view(code: 'ABCD'),
      onCancel: (socket, request) {
        cancels.add(request);
        _reply(socket, request, _view(state: 'cancelled'));
      },
    );
    final rig = await _pump(tester, server: server);
    await _tap(rig.views, 'agent-provider-login-copy-code');
    await _settle(tester);
    final before = server.requests.length;
    await tester.pumpWidget(const SizedBox.shrink());
    await _settle(tester);
    expect(cancels, hasLength(1));
    expect(cancels.single['loginId'], 'login-1');
    await tester.pump(const Duration(seconds: 3));
    expect(server.requests.length, before + 1, reason: 'only the cancellation request may be added');
    expect(clipboard.writes, ['ABCD']);
    expect(rig.result.value, isNull);
  });

  testWidgets('native view failure retries in place; cancel returns to the previous page', (tester) async {
    final server = FakeAgentServer();
    _serve(server, () => _view(code: 'ABCD'));
    final rig = await _pump(tester, server: server, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    rig.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(rig.views.settingsRow('agent-provider-login-code')['title'], 'ABCD');

    await tester.pumpWidget(const SizedBox.shrink());
    final failed = await _pump(tester, server: server, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await _routeFrame(tester);
    expect(failed.result.value, isFalse);
    expect(find.byKey(const ValueKey('open-login')), findsOneWidget);
  });

  testWidgets('non-Android keeps the complete Flutter login flow', (tester) async {
    final server = FakeAgentServer();
    _serve(server, () => _view(code: 'FLUTTER'));
    final rig = await _pump(tester, server: server, os: 'ios');
    expect(rig.views.settings, isNull);
    expect(find.byType(NativeAgentProviderLoginPage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.text(zh.agentProviderLoginTitle('GitHub Copilot')), findsWidgets);
    expect(find.text('FLUTTER'), findsOneWidget);
    expect(find.text(zh.commonContinue), findsNothing);
  });
}
