import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/engine_settings/general_settings_page.dart';
import 'package:dsh_app/ui/engine_settings/runtime_settings_pages.dart';
import 'package:dsh_app/ui/engine_settings/web_search_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/native_settings_view.dart';
import 'support.dart';

void main() {
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  late MethodChannel channel;
  late Map model;
  late FakeSettingsHost host;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    host = FakeSettingsHost();
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
    });
  });

  Future<void> open(WidgetTester tester, Widget page) async {
    final client = DshClient.withCarrier(host);
    addTearDown(client.close);
    await pumpPage(
      tester,
      page,
      overrides: [operatingSystemProvider.overrideWithValue('android'), ...engineOverrides(client)],
    );
    expect(find.byType(AndroidView), findsOneWidget);
  }

  Map row(String id) =>
      (model['groups'] as List).expand((g) => g['rows'] as List).singleWhere((r) => r['id'] == id) as Map;

  Future<void> submit(WidgetTester tester, String id, Object value, {int? epoch}) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('row', {'id': id, 'value': value, 'viewEpoch': epoch ?? model['viewEpoch']}),
      ),
      (_) {},
    );
    await flush(tester);
  }

  testWidgets('command limits display seconds, validate, save milliseconds and reset', (tester) async {
    await open(tester, const ShellSettingsPage());
    const id = 'bash-sandbox:timeoutMs';
    expect(num.parse(row(id)['value'] as String), 60);
    expect(row(id)['integer'], isFalse);
    await submit(tester, id, 'NaN');
    await submit(tester, id, 'Infinity');
    await submit(tester, id, '1.5', epoch: 0);
    expect(host.mutates(), isEmpty);
    await submit(tester, id, '1.5');
    expect(host.mutates().last['ops'], [
      {
        'op': 'set',
        'path': ['timeoutMs'],
        'value': 1500,
      },
    ]);
    await submit(tester, id, {'reset': true});
    expect(host.mutates().last['ops'], [
      {
        'op': 'unset',
        'path': ['timeoutMs'],
      },
    ]);
  });

  testWidgets('web settings keep both provider changes together and never echo a key', (tester) async {
    final ns = host.namespaces['web-search-deepseek']!;
    ns.base = {...ns.base, 'apiKeyEnv': 'SEARCH_KEY'};
    host.credentials['SEARCH_KEY'] = 'not-for-a-view';
    await open(tester, const WebSearchSettingsPage());
    expect(row('web-search-deepseek:apiKey')['kind'], 'action');
    expect(model.toString(), isNot(contains('not-for-a-view')));
    expect(model.toString(), isNot(contains('SEARCH_KEY')));
    await submit(tester, 'search-provider', true);
    expect(host.mutates().single['ops'], [
      {
        'op': 'set',
        'path': ['searchProvider'],
        'value': 'deepseek-search-api',
      },
      {
        'op': 'set',
        'path': ['fetchProvider'],
        'value': 'deepseek-fetch-api',
      },
    ]);
    expect(row('web-deepseek-api:count')['kind'], 'number');
    await submit(tester, 'web-deepseek-api:count', '51');
    await submit(tester, 'web-search-deepseek:maxUses', '3');
    expect(host.mutates(), hasLength(1));
  });

  testWidgets('general preferences reject invalid indices and respect host locks', (tester) async {
    host.writable = false;
    await open(tester, const GeneralSettingsPage());
    expect(row('ui-settings:enabled')['enabled'], isFalse);
    await submit(tester, 'ui-settings:enabled', false);
    await submit(tester, 'ui-chat:linkOpening', -1);
    expect(host.mutates(), isEmpty);
  });

  testWidgets('agent persona uses multiline editing and preserves line breaks', (tester) async {
    host.namespaces['system-prompt'] = FakeNamespace(
      ns: 'system-prompt',
      schemaJson: {
        'uid': 2,
        'refs': {
          '1': {
            'type': 'string',
            'meta': {'default': ''},
          },
          '2': {
            'type': 'object',
            'meta': {'default': {}},
            'dict': {'personaPrefix': 1, 'personaSuffix': 1},
          },
        },
      },
      base: {'personaPrefix': '', 'personaSuffix': ''},
    );
    await open(tester, const AgentLoopSettingsPage());
    const id = 'system-prompt:personaPrefix';
    expect(row(id)['multiline'], isTrue);
    await submit(tester, id, 'first\nsecond');
    expect(host.mutates().last['ops'], [
      {
        'op': 'set',
        'path': ['personaPrefix'],
        'value': 'first\nsecond',
      },
    ]);
  });
}
