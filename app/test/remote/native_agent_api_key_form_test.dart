// The Android Agent API key form: stable positional rows reach Kotlin, while
// Dart keeps the presets, masked Flutter field dialogs, validation, discard
// guard, save RPC and stale host/connection/route fences.
//
//   flutter test test/remote/native_agent_api_key_form_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/common/masked_text_controller.dart';
import 'package:dsh_app/ui/remote/agent_api_key_form_page.dart';
import 'package:dsh_app/ui/remote/native_agent_api_key_form_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../clipboard/fake_paste.dart';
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

class _Launcher extends ConsumerWidget {
  const _Launcher({required this.backend, required this.saved, this.existing, required this.onResult});
  final String backend;
  final AgentApiKeys saved;
  final AgentApiKey? existing;
  final ValueChanged<AgentApiKeys?> onResult;

  @override
  Widget build(BuildContext context, WidgetRef ref) => Scaffold(
    body: Center(
      child: FilledButton(
        key: const ValueKey('open-form'),
        onPressed: () async {
          final result = await Navigator.of(context).push<AgentApiKeys>(
            MaterialPageRoute(
              builder: (_) => AgentApiKeyFormPage(
                backend: backend,
                saved: saved,
                existing: existing,
                target: ref.read(agentSettingsTargetProvider),
              ),
            ),
          );
          onResult(result);
        },
        child: const Text('open'),
      ),
    ),
  );
}

class _Rig {
  _Rig(this.views, this.server, this.host, this.connection, this.container, this.onResult);
  final NativePageViews views;
  final FakeAgentServer server;
  final _Host host;
  final StateProvider<AsyncValue<HostConnection?>> connection;
  final ProviderContainer container;
  final ValueNotifier<AgentApiKeys?> onResult;
}

const _saved = AgentApiKeys(
  backend: 'claude',
  active: 'one',
  keys: [AgentApiKey(id: 'one', name: 'Anthropic', keyTail: 'abcd', model: 'claude')],
);
const _existing = AgentApiKey(
  id: 'old',
  name: 'Anthropic',
  keyTail: 'wxyz',
  baseUrl: 'https://api.anthropic.com',
  model: 'claude-opus',
);

Map<String, Object?> _keys(String backend, {String name = 'Anthropic', String? model, String? baseUrl, String? api}) =>
    {
      'backend': backend,
      'active': 'saved',
      'keys': [
        {
          'id': 'saved',
          'name': name,
          'keyTail': 'tail',
          if (model != null) 'model': model,
          if (baseUrl != null) 'baseUrl': baseUrl,
          if (api != null) 'api': api,
        },
      ],
    };

void _reply(FakeAgentSocket socket, Map<String, Object?> request, Object? result) =>
    socket.push({'id': request['id'], 'ok': true, 'result': result});

void _fail(FakeAgentSocket socket, Map<String, Object?> request, String code, String message) => socket.push({
  'id': request['id'],
  'ok': false,
  'error': {'code': code, 'message': message},
});

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Rig> _pump(
  WidgetTester tester, {
  String backend = 'claude',
  AgentApiKeys saved = _saved,
  AgentApiKey? existing,
  FakeAgentServer? server,
  String os = 'android',
  bool pushRoute = false,
  bool failSettings = false,
}) async {
  // Each invocation gets its own provider container, route stack and platform view.
  await tester.pumpWidget(const SizedBox.shrink());
  final host = _Host(HostRef.local);
  final fake = server ?? FakeAgentServer();
  final client = fake.client();
  addTearDown(client.close);
  final connection = StateProvider<AsyncValue<HostConnection?>>(
    (ref) => AsyncData(HostConnection(client: client, isLocal: true)),
  );
  final result = ValueNotifier<AgentApiKeys?>(null);
  addTearDown(result.dispose);
  final views = NativePageViews(tester)..failSettings = failSettings;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      pushRoute
          ? _Launcher(backend: backend, saved: saved, existing: existing, onResult: (value) => result.value = value)
          : AgentApiKeyFormPage(backend: backend, saved: saved, existing: existing),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
      ],
    ),
  );
  await _settle(tester);
  if (pushRoute) {
    await tester.tap(find.byKey(const ValueKey('open-form')));
    await _settle(tester);
  }
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  return _Rig(views, fake, host, connection, container, result);
}

Future<void> _edit(WidgetTester tester, NativePageViews views, String id, String text) async {
  await views.settingsTap(id);
  await tester.pumpAndSettle();
  await tester.enterText(find.byType(TextField).last, text);
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).commonSave));
  await tester.pumpAndSettle();
}

Future<void> _secret(WidgetTester tester, NativePageViews views, String text) =>
    _edit(tester, views, 'agent-key-secret', text);

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('claude, codex, agy and pi render their own native title, presets and fields', (tester) async {
    final claude = await _pump(tester);
    expect(claude.views.settings!['title'], zh.agentApiKeysAdd);
    expect(
      claude.views.settingsRows.map((r) => r['title']),
      containsAll(['Anthropic', 'DeepSeek', 'Kimi', '智谱 GLM', zh.agentApiKeyCustom]),
    );
    expect(claude.views.settingsRow('agent-key-preset-0')['value'], true);
    expect(claude.views.settingsRow('agent-key-url')['enabled'], false);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(TextField), findsNothing);

    final codex = await _pump(tester, backend: 'codex');
    expect(codex.views.settings!['title'], zh.agentApiKeysAdd);
    expect(codex.views.settingsRows.map((r) => r['title']), [
      'OpenAI',
      zh.agentApiKeyCustom,
      zh.agentApiKeyModel,
      'Base URL',
      'API Key',
      zh.commonSave,
    ]);

    final agy = await _pump(tester, backend: 'acp:agy');
    expect(agy.views.settings!['title'], zh.agentApiKeysAdd);
    expect(agy.views.settingsRows.map((r) => r['id']), ['agent-key-preset-0', 'agent-key-secret', 'agent-key-save']);

    final pi = await _pump(tester, backend: 'acp:pi');
    expect(pi.views.settings!['title'], zh.agentEndpointsAdd);
    expect(pi.views.settingsRows.map((r) => r['id']), [
      'agent-key-label',
      'agent-key-api-0',
      'agent-key-api-1',
      'agent-key-api-2',
      'agent-key-api-3',
      'agent-key-model',
      'agent-key-url',
      'agent-key-secret',
      'agent-key-save',
    ]);
  });

  testWidgets('existing keys prefill non-secret fields and show the replacement hint', (tester) async {
    final rig = await _pump(
      tester,
      saved: const AgentApiKeys(backend: 'claude', active: 'old', keys: [_existing]),
      existing: _existing,
    );
    expect(rig.views.settings!['title'], zh.agentApiKeysEdit);
    expect(rig.views.settingsRow('agent-key-model')['detail'], contains('claude-opus'));
    expect(rig.views.settingsRow('agent-key-url')['detail'], contains('https://api.anthropic.com'));
    expect(rig.views.settingsRow('agent-key-secret')['detail'], contains(zh.agentApiKeyReplaces('…wxyz')));
    expect(rig.views.settingsRow('agent-key-secret')['detail'], 'sk-…\n${zh.agentApiKeyReplaces('…wxyz')}');
    expect(rig.views.settingsRow('agent-key-secret'), isNot(contains('value')));

    final pi = await _pump(
      tester,
      backend: 'acp:pi',
      existing: const AgentApiKey(
        id: 'p',
        name: 'Mine',
        keyTail: '1234',
        baseUrl: 'https://pi.example/v1',
        model: 'one, two',
        api: 'google-generative-ai',
      ),
    );
    expect(pi.views.settings!['title'], zh.agentEndpointsEdit);
    expect(pi.views.settingsRow('agent-key-label')['detail'], contains('Mine'));
    expect(pi.views.settingsRow('agent-key-url')['detail'], contains('https://pi.example/v1'));
    expect(pi.views.settingsRow('agent-key-model')['detail'], contains('one, two'));
    expect(pi.views.settingsRow('agent-key-api-3')['value'], true);
  });

  testWidgets('preset switching resets URL/model and errors; pi keeps its protocol list', (tester) async {
    final rig = await _pump(tester);
    await rig.views.settingsTap('agent-key-preset-4');
    await rig.views.settingsTap('agent-key-save');
    expect(rig.views.settingsRow('agent-key-url')['detail'], contains(zh.agentApiKeyUrlInvalid));
    await rig.views.settingsTap('agent-key-preset-1');
    await tester.pumpAndSettle();
    expect(rig.views.settingsRow('agent-key-url')['detail'], contains('https://api.deepseek.com/anthropic'));
    expect(rig.views.settingsRow('agent-key-url')['detail'], isNot(contains(zh.agentApiKeyUrlInvalid)));
    expect(rig.views.settingsRow('agent-key-model')['detail'], contains('deepseek-flash[1m]'));

    await _pump(tester, backend: 'acp:pi');
    final rows = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).groups.first['rows'] as List;
    final radios = rows.whereType<Map>().where((r) => r['kind'] == 'radio');
    expect(radios.map((r) => r['title']), ['OpenAI', 'OpenAI Responses', 'Anthropic', 'Gemini']);
  });

  testWidgets('URL, model and missing-key validation stay on their field rows', (tester) async {
    final rig = await _pump(tester, backend: 'acp:pi');
    await rig.views.settingsTap('agent-key-save');
    expect(rig.views.settingsRow('agent-key-url')['detail'], contains(zh.agentApiKeyUrlInvalid));
    expect(rig.views.settingsRow('agent-key-model')['detail'], contains(zh.agentEndpointModelsMissing));
    expect(rig.views.settingsRow('agent-key-secret')['detail'], contains(zh.agentApiKeyMissing));
    expect(rig.server.requests, isEmpty);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'agent-key-url');
  });

  testWidgets('the key dialog masks, reveals, pastes normalized text and validates empty input', (tester) async {
    final rig = await _pump(tester);
    final open = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions['agent-key-secret']!;
    await rig.views.settingsTap('agent-key-secret');
    await tester.pumpAndSettle();
    open(true);
    await tester.pumpAndSettle();
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(find.byType(TextField), findsOneWidget);
    var field = tester.widget<TextField>(find.byType(TextField));
    expect(field.controller, isA<MaskedTextController>());
    expect((field.controller! as MaskedTextController).masked, true);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyMissing), findsOneWidget);

    await tester.enterText(find.byType(TextField), 'sk-first');
    await tester.tap(find.byIcon(AppIcons.showSecret));
    await tester.pump();
    expect((tester.widget<TextField>(find.byType(TextField)).controller! as MaskedTextController).masked, false);
    await tester.tap(find.byIcon(AppIcons.hideSecret));
    await tester.pump();
    expect((tester.widget<TextField>(find.byType(TextField)).controller! as MaskedTextController).masked, true);

    final paste = FakePaste(tester, flutterText: '  sk-paste d\n');
    await tester.tap(find.widgetWithText(TextButton, zh.commonPaste));
    await tester.pumpAndSettle();
    field = tester.widget<TextField>(find.byType(TextField));
    expect(field.controller!.text, 'sk-pasted');
    expect(field.controller!.value.selection.baseOffset, 9);
    expect(paste.flutterReads, 1);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await tester.pumpAndSettle();
    expect(rig.views.settingsRow('agent-key-secret')['detail'], contains('••••'));
    expect(rig.views.settings.toString(), isNot(contains('sk-pasted')));
  });

  testWidgets('cancelling a key dialog restores the previous value', (tester) async {
    final rig = await _pump(tester);
    await _secret(tester, rig.views, 'sk-original');
    await rig.views.settingsTap('agent-key-secret');
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'sk-replacement');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await tester.pumpAndSettle();
    await rig.views.settingsTap('agent-key-secret');
    await tester.pumpAndSettle();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'sk-original');
  });

  testWidgets('save sends the unchanged RPC shape and pops with saved', (tester) async {
    final rig = await _pump(tester, pushRoute: true);
    rig.server.handlers['api-key-save'] = (request, socket) => _reply(
      socket,
      request,
      _keys('claude', model: 'deepseek-flash[1m]', baseUrl: 'https://api.deepseek.com/anthropic'),
    );
    await rig.views.settingsTap('agent-key-preset-1');
    await _secret(tester, rig.views, ' sk-test ');
    await rig.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    final request = rig.server.requests.singleWhere((r) => r['op'] == 'api-key-save');
    expect(request['backend'], 'claude');
    expect(request['name'], 'DeepSeek');
    expect(request['baseUrl'], 'https://api.deepseek.com/anthropic');
    expect(request['key'], 'sk-test');
    expect(request['model'], 'deepseek-flash[1m]');
    expect(request.containsKey('api'), false);
    expect(rig.onResult.value?.current?.name, 'Anthropic');
    expect(find.byType(NativeAgentApiKeyFormPage), findsNothing);
  });

  testWidgets('pi save uses label, URL, models and selected protocol in order', (tester) async {
    final rig = await _pump(tester, backend: 'acp:pi', pushRoute: true);
    rig.server.handlers['api-key-save'] = (request, socket) => _reply(socket, request, _keys('acp:pi'));
    await _edit(tester, rig.views, 'agent-key-label', 'Mine');
    await rig.views.settingsTap('agent-key-api-1');
    await _edit(tester, rig.views, 'agent-key-url', 'https://pi.example/v1');
    await _edit(tester, rig.views, 'agent-key-model', 'one, two');
    await _secret(tester, rig.views, 'sk-pi');
    await rig.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    final request = rig.server.requests.singleWhere((r) => r['op'] == 'api-key-save');
    expect(request['name'], 'Mine');
    expect(request['baseUrl'], 'https://pi.example/v1');
    expect(request['model'], 'one, two');
    expect(request['api'], 'openai-responses');
  });

  testWidgets('agy and custom or legacy names keep the original save naming rules', (tester) async {
    final agy = await _pump(tester, backend: 'acp:agy', pushRoute: true);
    agy.server.handlers['api-key-save'] = (request, socket) =>
        _reply(socket, request, _keys('acp:agy', name: 'Gemini'));
    await _secret(tester, agy.views, 'AIza-test');
    await agy.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    final gemini = agy.server.requests.singleWhere((r) => r['op'] == 'api-key-save');
    expect(gemini['name'], 'Gemini');
    expect(gemini.containsKey('baseUrl'), false);
    expect(gemini.containsKey('model'), false);
    expect(gemini.containsKey('api'), false);

    final codex = await _pump(tester, backend: 'codex', pushRoute: true);
    codex.server.handlers['api-key-save'] = (request, socket) => _reply(socket, request, _keys('codex'));
    await codex.views.settingsTap('agent-key-preset-1');
    await _edit(tester, codex.views, 'agent-key-url', 'https://relay.example/v1');
    await _secret(tester, codex.views, 'sk-codex');
    await codex.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    expect(codex.server.requests.last['name'], 'relay.example');

    final legacy = await _pump(
      tester,
      pushRoute: true,
      existing: const AgentApiKey(
        id: 'legacy',
        name: '日报',
        keyTail: 'wxyz',
        baseUrl: 'https://legacy.example/v1',
        model: 'old-model',
      ),
    );
    legacy.server.handlers['api-key-save'] = (request, socket) => _reply(socket, request, _keys('claude'));
    await _secret(tester, legacy.views, 'sk-legacy');
    await legacy.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    expect(legacy.server.requests.last['name'], '日报');
  });

  testWidgets('native back keeps the discard guard for edited fields', (tester) async {
    final rig = await _pump(tester, pushRoute: true);
    await _secret(tester, rig.views, 'sk-unsaved');
    await rig.views.settingsBack();
    await tester.pumpAndSettle();
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.text(zh.botsKeepEditing));
    await tester.pumpAndSettle();
    expect(find.byType(NativeAgentApiKeyFormPage), findsOneWidget);
    await rig.views.settingsBack();
    await tester.pumpAndSettle();
    await tester.tap(find.text(zh.botsDiscard));
    await tester.pumpAndSettle();
    expect(find.byType(NativeAgentApiKeyFormPage), findsNothing);
  });

  testWidgets('a late success removes only its own non-current active route with saved', (tester) async {
    final rig = await _pump(tester, pushRoute: true);
    late FakeAgentSocket socket;
    rig.server.handlers['api-key-save'] = (request, channel) => socket = channel;
    await _secret(tester, rig.views, 'sk-late');
    await rig.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    final navigator = Navigator.of(tester.element(find.byType(NativeAgentApiKeyFormPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover')))));
    await tester.pumpAndSettle();
    _reply(socket, rig.server.requests.last, _keys('claude'));
    await tester.pumpAndSettle();
    expect(find.text('cover'), findsOneWidget);
    expect(find.byType(NativeAgentApiKeyFormPage, skipOffstage: false), findsNothing);
    expect(rig.onResult.value?.backend, 'claude');
    navigator.pop();
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('open-form')), findsOneWidget);
  });

  testWidgets('save errors map to fields, clear busy and reject a duplicate save', (tester) async {
    final rig = await _pump(tester);
    await _secret(tester, rig.views, 'sk-bad');
    final page = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage));
    final action = page.data.actions['agent-key-save']!;
    late FakeAgentSocket socket;
    rig.server.handlers['api-key-save'] = (request, channel) => socket = channel;
    action(true);
    action(true);
    await tester.pumpAndSettle();
    expect(rig.server.requests.where((r) => r['op'] == 'api-key-save'), hasLength(1));
    expect(rig.views.settingsRow('agent-key-save')['enabled'], false);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).groups.last['rows'], isA<List>());
    // AgentChannel adds the agent-backends/ namespace to the wire code.
    _fail(socket, rig.server.requests.last, 'api-key-url-invalid', 'bad url');
    await tester.pumpAndSettle();
    expect(rig.views.settingsRow('agent-key-url')['detail'], contains(zh.agentApiKeyUrlInvalid));
    expect(rig.views.settingsRow('agent-key-save')['enabled'], true);

    rig.server.handlers['api-key-save'] = (request, channel) => _fail(channel, request, 'api-key-invalid', 'bad key');
    await rig.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    expect(rig.views.settingsRow('agent-key-secret')['detail'], contains(zh.agentApiKeyInvalid));

    rig.server.handlers['api-key-save'] = (request, channel) => _fail(channel, request, 'failed', 'offline');
    await rig.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    expect(rig.views.settingsRow('agent-key-error')['title'], zh.agentApiKeySaveFailed('offline'));
    expect(rig.views.settingsRow('agent-key-save')['enabled'], true);
  });

  testWidgets('host A-B-A and connection replacement retire old rows, dialogs and late saves', (tester) async {
    final rig = await _pump(tester);
    final oldSave = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions['agent-key-save']!;
    await rig.views.settingsTap('agent-key-secret');
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'sk-stale-dialog');
    rig.host.switchTo(const HostRef.ssh('other'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await tester.pumpAndSettle();
    rig.host.switchTo(HostRef.local);
    await tester.pumpAndSettle();
    expect(rig.views.settingsRow('agent-key-error')['title'], zh.voiceScribeHostChanged);
    expect(rig.views.settingsRows.map((row) => row['id']), ['agent-key-error']);
    expect(rig.views.settings.toString(), isNot(contains('sk-stale-dialog')));
    oldSave(true);
    await tester.pumpAndSettle();
    expect(rig.server.requests, isEmpty);

    final replacement = await _pump(tester);
    await _secret(tester, replacement.views, 'sk-old-connection');
    late FakeAgentSocket socket;
    replacement.server.handlers['api-key-save'] = (request, channel) => socket = channel;
    await replacement.views.settingsTap('agent-key-save');
    await tester.pumpAndSettle();
    final other = FakeAgentServer();
    final client = other.client();
    addTearDown(client.close);
    replacement.container.read(replacement.connection.notifier).state = AsyncData(
      HostConnection(client: client, isLocal: true),
    );
    await tester.pumpAndSettle();
    _reply(socket, replacement.server.requests.last, _keys('claude'));
    await tester.pumpAndSettle();
    expect(replacement.onResult.value, isNull);
    expect(replacement.views.settingsRow('agent-key-error')['title'], zh.voiceScribeHostChanged);
  });

  testWidgets('a clipboard reply after host retirement cannot fill the key dialog', (tester) async {
    final rig = await _pump(tester);
    final read = Completer<Map<String, Object?>?>();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.getData') return read.future;
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
    await rig.views.settingsTap('agent-key-secret');
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(TextButton, zh.commonPaste));
    await tester.pump();
    rig.host.switchTo(const HostRef.ssh('other'));
    await tester.pumpAndSettle();
    read.complete({'text': 'sk-stale-paste'});
    await tester.pumpAndSettle();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
  });

  testWidgets('native view failure retries in place or cancels to the previous page', (tester) async {
    final rig = await _pump(tester, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    rig.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(rig.views.settingsRow('agent-key-save')['title'], zh.commonSave);

    await _pump(tester, failSettings: true, pushRoute: true);
    await tester.tap(find.text(zh.commonCancel));
    await tester.pumpAndSettle();
    expect(find.byType(NativeAgentApiKeyFormPage), findsNothing);
    expect(find.byKey(const ValueKey('open-form')), findsOneWidget);
  });

  testWidgets('non-Android keeps the complete Flutter form', (tester) async {
    await _pump(tester, os: 'ios');
    expect(find.byType(NativeAgentApiKeyFormPage), findsNothing);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(TextField), findsNWidgets(3));
    expect(find.widgetWithText(FilledButton, zh.commonSave), findsOneWidget);
  });
}
