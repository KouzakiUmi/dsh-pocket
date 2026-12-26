import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/common/masked_text_controller.dart';
import 'package:dsh_app/ui/remote/agent_api_key_form_page.dart';
import 'package:dsh_app/ui/remote/agent_api_keys_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../agents/fake_agent_server.dart';
import '../chat/support/harness.dart';

/// The active host, switchable from a test.
class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

const _keys = AgentApiKeys(
  backend: 'claude',
  active: 'k1',
  keys: [
    AgentApiKey(
      id: 'k1',
      name: '日报 Key',
      keyTail: 'private-abcd',
      model: 'claude-opus-4 [1m]',
      baseUrl: 'https://api.example.com',
    ),
    AgentApiKey(id: 'k2', name: '周报 Key', keyTail: 'wxyz', model: 'deepseek-chat'),
  ],
);

Future<void> _pump(
  WidgetTester tester, {
  String os = 'ios',
  String backend = 'claude',
  Future<AgentApiKeys?> Function(String backend)? keys,
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      AgentApiKeysPage(backendId: backend),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
        agentBackendsProvider.overrideWith((ref) async => null),
        agentApiKeysProvider.overrideWith((ref, id) => keys?.call(id) ?? Future.value(_keys)),
      ],
    ),
  );
  await pumpFrames(tester);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('editing a legacy Pi endpoint drops its retired default without clearing another provider', (
    tester,
  ) async {
    final server = FakeAgentServer();
    final client = server.client();
    addTearDown(client.close);
    var models = 'old, shared';
    void answer(Map<String, Object?> request, FakeAgentSocket socket) {
      if (request['op'] == 'api-key-save') models = request['model'] as String;
      socket.push({
        'id': request['id'],
        'ok': true,
        'result': {
          'backend': 'acp:pi',
          'keys': [
            {
              'id': 'one',
              'name': 'One',
              'model': models,
              'baseUrl': 'https://one.example/v1',
              'api': 'openai-completions',
            },
            {'id': 'two', 'name': 'Two', 'model': 'shared'},
          ],
        },
      });
    }

    server.handlers['api-keys'] = answer;
    server.handlers['api-key-save'] = answer;
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const AgentApiKeysPage(backendId: 'acp:pi'),
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          activeHostProvider.overrideWith(() => _Host(HostRef.local)),
          activeConnectionProvider.overrideWithValue(AsyncData(HostConnection(client: client, isLocal: true))),
          agentBackendsProvider.overrideWith((ref) async => null),
          modelChannelsProvider.overrideWith((ref) async => null),
        ],
      ),
    );
    await tester.pumpAndSettle();
    final container = ProviderScope.containerOf(tester.element(find.byType(AgentApiKeysPage)), listen: false);
    final defaults = container.read(agentChatDefaultsProvider('acp:pi').notifier);
    await defaults.learn(
      const AgentSessionCapabilities(
        models: [
          AgentOption(id: 'dsh-go-one/old', label: 'Old'),
          AgentOption(id: 'dsh-go-two/shared', label: 'Other provider'),
        ],
      ),
    );
    await defaults.pick(model: 'dsh-go-one/old', effort: 'high');
    // A model picker underneath the edit route stays subscribed through the reload.
    final catalog = container.listen(piDefaultModelsProvider, (_, _) {});
    addTearDown(catalog.close);
    await tester.pumpAndSettle();
    expect(catalog.read().map((m) => m.id), contains('dsh-go-one/old'));
    await tester.tap(find.byTooltip(zh.commonMore).first);
    await tester.pumpAndSettle();
    await tester.tap(find.text(zh.commonEdit));
    await tester.pumpAndSettle();
    final modelsField = find.byWidgetPredicate((widget) => widget is TextField && widget.controller?.text == models);
    await tester.enterText(modelsField, 'org/fresh, shared');
    final secret = find.byType(TextField).last;
    await tester.ensureVisible(secret);
    await tester.enterText(secret, 'test-only-key');
    await tester.pump();
    expect((tester.widget<TextField>(secret).controller! as MaskedTextController).masked, isTrue);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await tester.pumpAndSettle();
    expect(find.byType(AgentApiKeyFormPage), findsNothing);
    expect(server.requests.where((r) => r['op'] == 'api-key-save'), hasLength(1));
    expect(models, 'org/fresh, shared');
    final saved = await container
        .read(agentHostDefaultsProvider((host: HostRef.local, backend: 'acp:pi')).notifier)
        .forNewChat();
    final refreshed = await container.read(agentApiKeysProvider('acp:pi').future);
    await tester.pumpAndSettle();
    expect(refreshed!.keys.first.model, models);
    expect(saved.model, isNull);
    expect(saved.effort, isNull);
    expect(saved.models.map((m) => m.id), ['dsh-go-two/shared']);
    expect(
      catalog.read().map((m) => m.id),
      unorderedEquals(['dsh-go-two/shared', 'dsh-go-one/org/fresh', 'dsh-go-one/shared']),
    );
  });
  testWidgets('unsupported hosts show a hint and connected hosts allow adding a key', (tester) async {
    await _pump(tester, keys: (backend) async => null);
    expect(find.text(zh.agentApiKeysUnsupported), findsOneWidget);

    await _pump(tester, os: 'ios');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(zh.agentApiKeysAdd), findsOneWidget);
    await tester.ensureVisible(find.text(zh.agentApiKeysAdd));
    await tester.tap(find.text(zh.agentApiKeysAdd));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(TextField), findsNWidgets(3));
    expect(find.widgetWithText(FilledButton, zh.commonSave), findsOneWidget);
  });
}
