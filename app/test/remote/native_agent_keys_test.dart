// The Android Agent API key list: rows carry only what the Flutter row shows,
// a key's operations live in a native menu, and a host that is no longer the
// active one cannot act through a sheet or a row it rendered earlier.
//
//   flutter test test/remote/native_agent_keys_test.dart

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
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../agents/fake_agent_server.dart';
import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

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

Future<NativePageViews> _pump(
  WidgetTester tester, {
  String os = 'android',
  String backend = 'claude',
  Future<AgentApiKeys?> Function(String backend)? keys,
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester);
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
  return views;
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('the keys come from the native page with masked rows and the check on the one in use', (tester) async {
    final views = await _pump(tester);

    expect(find.byType(AndroidView), findsOneWidget);
    expect(views.settings!['title'], zh.agentSettingsApi);
    expect(views.settings!['subtitle'], contains(zh.agentApiKeysUses('日报 Key')));
    expect(views.settingsRows.map((r) => r['id']), ['key-0', 'key-1', 'add', 'use-account']);

    // Only what the Flutter row shows: the name, the last characters the Host
    // sent and the model, without its context-window tag or the address.
    final used = views.settingsRow('key-0');
    expect(used['title'], '日报 Key');
    expect(used['detail'], 'API Key …abcd · claude-opus-4');
    expect((used['kind'], used['icon'], used['enabled']), ('action', AppIcons.selected.codePoint, true));
    expect(views.settings.toString(), isNot(contains('private-abcd')));
    expect(views.settings.toString(), isNot(contains('k1')));
    final other = views.settingsRow('key-1');
    expect(other['kind'], 'action');
    expect(other['icon'], isNull);
    expect(views.settingsRows.map((row) => row.values.join('|')).join('|'), isNot(contains('api.example.com')));

    // The Flutter list is not built beside the native one.
    expect(find.text(zh.agentApiKeysAdd), findsNothing);
  });

  testWidgets('a key row opens its menu, which acts once, and delete still asks first', (tester) async {
    final views = await _pump(tester);

    await views.settingsTap('key-1');
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView, skipOffstage: false), findsNWidgets(2));
    final menu = views.actionRows();
    expect([for (final row in menu) row['label']], [zh.agentApiKeysUses('周报 Key'), zh.commonEdit, zh.commonDelete]);
    expect(menu.last['danger'], isTrue);

    // A row of the page behind the sheet is not the current route: it does
    // not open a second menu.
    await views.settingsTap('key-0');
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView, skipOffstage: false), findsNWidgets(2));

    // Deleting still asks, and cancelling leaves the key alone.
    await views.actionPick(zh.commonDelete);
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyRemoveTitle('周报 Key')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyRemoveTitle('周报 Key')), findsNothing);
  });

  testWidgets('the active key can be edited but an old form cannot write to a replacement host', (tester) async {
    final host = _Host(HostRef.local);
    final views = await _pump(tester, host: host);
    await views.settingsTap('key-0');
    expect(views.actionRows().map((r) => r['label']), [zh.commonEdit, zh.commonDelete]);
    await views.actionPick(zh.commonEdit);
    expect(find.byType(AgentApiKeyFormPage), findsOneWidget);
    host.switchTo(const HostRef.ssh('other'));
    await tester.pumpAndSettle();
    expect(find.text(zh.voiceScribeHostChanged), findsOneWidget);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave)).onPressed, isNull);
    host.switchTo(HostRef.local);
    await tester.pumpAndSettle();
    expect(find.text(zh.voiceScribeHostChanged), findsOneWidget);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave)).onPressed, isNull);
  });

  testWidgets('a host switch turns an open menu and an earlier row inert', (tester) async {
    final host = _Host(HostRef.local);
    final views = await _pump(tester, host: host);
    final before = views.settings!['viewEpoch'] as int;

    await views.settingsTap('key-1');
    await tester.pumpAndSettle();
    host.switchTo(const HostRef.ssh('other'));
    await tester.pumpAndSettle();

    // The menu was opened for the host that just went away: picking delete
    // there does nothing.
    await views.actionPick(zh.commonDelete);
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyRemoveTitle('周报 Key')), findsNothing);

    // Neither does a tap that was on its way from the page it rendered.
    expect(views.settings!['viewEpoch'] as int, isNot(before));
    await views.settingsTap('add', epoch: before);
    await tester.pumpAndSettle();
    expect(find.byType(AgentApiKeyFormPage), findsNothing);
  });

  testWidgets('a replacement list with the same length and active ID retires the open menu', (tester) async {
    var keys = _keys;
    final views = await _pump(tester, keys: (_) async => keys);
    await views.settingsTap('key-1');
    keys = AgentApiKeys(
      backend: 'claude',
      active: 'k1',
      keys: [
        _keys.keys.first,
        const AgentApiKey(id: 'k3', name: '周报 Key', keyTail: 'new3'),
      ],
    );
    final context = tester.element(find.byType(AgentApiKeysPage, skipOffstage: false));
    ProviderScope.containerOf(context).invalidate(agentApiKeysProvider('claude'));
    await tester.pumpAndSettle();
    await views.actionPick(zh.commonDelete);
    expect(find.byType(AlertDialog), findsNothing);
    expect(views.settingsRow('key-1')['detail'], contains('new3'));
  });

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
    final views = NativePageViews(tester);
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const AgentApiKeysPage(backendId: 'acp:pi'),
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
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
    final parentChannel = views.settingsChannelForRow('key-0')!;
    await views.settingsTap('key-0', channel: parentChannel);
    await views.actionPick(zh.commonEdit);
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
    // The closing editor may render after the covered list has refreshed.
    expect(views.settingsRowOn(parentChannel, 'key-0')['detail'], contains('org/fresh'));
    expect(saved.model, isNull);
    expect(saved.effort, isNull);
    expect(saved.models.map((m) => m.id), ['dsh-go-two/shared']);
    expect(
      catalog.read().map((m) => m.id),
      unorderedEquals(['dsh-go-two/shared', 'dsh-go-one/org/fresh', 'dsh-go-one/shared']),
    );
  });

  testWidgets('a failed read offers a retry that reads again', (tester) async {
    var reads = 0;
    final views = await _pump(
      tester,
      keys: (backend) async {
        reads++;
        if (reads == 1) throw StateError('boom');
        return _keys;
      },
    );

    expect(reads, 1);
    final retry = views.settingsRow('retry');
    expect((retry['title'], retry['enabled']), (zh.commonRetry, true));

    await views.settingsTap('retry');
    await pumpFrames(tester);
    expect(reads, 2);
    expect(views.settingsRows.map((r) => r['id']), containsAll(['key-0', 'key-1']));
  });

  testWidgets('a host without the op says so, and another OS keeps the Flutter list', (tester) async {
    final unsupported = await _pump(tester, keys: (backend) async => null);
    expect(unsupported.settingsRow('unsupported')['title'], zh.agentApiKeysUnsupported);

    final flutter = await _pump(tester, os: 'ios');
    expect(flutter.settings, isNull);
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
