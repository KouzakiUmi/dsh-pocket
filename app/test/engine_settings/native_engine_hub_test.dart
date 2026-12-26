import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/plugin_config/plugin_config_state.dart';
import 'package:dsh_app/state/plugins_state.dart';
import 'package:dsh_app/ui/engine_settings/engine_settings_hub.dart';
import 'package:dsh_app/ui/engine_settings/subagent_settings_page.dart';
import 'package:dsh_app/ui/plugins/config/plugin_config_page.dart';
import 'package:dsh_app/ui/plugins/plugin_inventory_page.dart';
import 'package:dsh_app/ui/settings/index/spot_anchor.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsSection;
import 'package:dsh_client/dsh_client.dart' show DshClient, DshRemoteException, RpcResult;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/native_settings_view.dart';
import '../plugin_config/plugin_config_memory.dart';
import 'support.dart' as engine;

class _SlowHost extends engine.FakeSettingsHost {
  _SlowHost({this.fail = false});
  final describeGate = Completer<void>();
  bool fail;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    if (endpoint == 'settings/describe') {
      await describeGate.future;
      if (fail) throw const DshRemoteException('settings/failed', 'read failed');
    }
    return super.call(endpoint, args, timeout: timeout);
  }
}

void main() {
  late Map model;
  late MethodChannel channel;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
    });
  });

  List<Map> rows() => [
    for (final group in model['groups'] as List)
      for (final row in group['rows'] as List) row as Map,
  ];

  Map rowById(String id) => rows().firstWhere((row) => row['id'] == id);

  Future<void> emit(WidgetTester tester, Map args, {bool pump = true}) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('row', args)),
      (_) {},
    );
    if (pump) await tester.pumpAndSettle();
  }

  Future<ProviderContainer> pump(
    WidgetTester tester, {
    required engine.FakeSettingsHost? host,
    String os = 'android',
    bool focus = false,
    MemoryPluginConfigApi? plugins,
  }) async {
    final client = host == null ? null : DshClient.withCarrier(host);
    if (client != null) addTearDown(client.close);
    await engine.pumpPage(
      tester,
      focus
          ? const SpotFocus(target: 'plugin:cot-translation', child: EngineSettingsHubPage())
          : const EngineSettingsHubPage(),
      overrides: [
        ...engine.engineOverrides(client),
        operatingSystemProvider.overrideWithValue(os),
        if (plugins != null) pluginConfigApiProvider.overrideWithValue(plugins),
      ],
    );
    return ProviderScope.containerOf(tester.element(find.byType(EngineSettingsHubPage)), listen: false);
  }

  testWidgets('native hub renders runtime values, plugin links and real navigation', (tester) async {
    final host = engine.FakeSettingsHost()..bundles = engine.recordedBundles();
    await pump(tester, host: host, focus: true);
    expect(find.byType(AndroidView), findsOneWidget);
    for (final id in ['page:subagent', 'page:agentLoop', 'page:shell']) {
      expect(rowById(id)['kind'], 'action');
      expect(rowById(id)['detail'], isNotNull);
    }
    expect(model['target'], 'plugin:cot-translation');
    expect(rowById('plugin:cot-translation')['spot'], model['target']);
    expect(rowById('page:pluginInventory')['kind'], 'action');
    expect(rows().any((row) => row['id'] == 'plugin:cot-translation'), isTrue);

    await emit(tester, {'viewEpoch': model['viewEpoch'], 'id': 'page:subagent', 'value': true});
    expect(find.byType(SubagentSettingsPage), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    await emit(tester, {'viewEpoch': model['viewEpoch'], 'id': 'page:pluginInventory', 'value': true});
    expect(find.byType(PluginInventoryPage), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    await emit(tester, {'viewEpoch': model['viewEpoch'], 'id': 'plugin:cot-translation', 'value': true});
    expect(find.byType(PluginConfigPage), findsOneWidget);
  });

  testWidgets('offline shows only host status while read-only still permits inspection', (tester) async {
    await pump(tester, host: null);
    expect(rows().single['id'], 'offline');
    await tester.pumpWidget(const SizedBox());
    await pump(tester, host: engine.FakeSettingsHost(writable: false));
    expect(rowById('read-only')['kind'], 'info');
    expect(rowById('page:shell')['enabled'], isTrue);
  });

  testWidgets('loading and failed reads use info rows and retry reloads the actual host', (tester) async {
    final host = _SlowHost(fail: true);
    await pump(tester, host: host);
    expect(rowById('engine-loading')['kind'], 'info');
    host.describeGate.complete();
    await tester.pumpAndSettle();
    expect(rowById('engine-error')['kind'], 'info');
    expect(rowById('engine-retry')['kind'], 'action');

    host.fail = false;
    await emit(tester, {'viewEpoch': model['viewEpoch'], 'id': 'engine-retry', 'value': true});
    expect(rows().any((row) => row['id'] == 'page:subagent'), isTrue);
  });

  testWidgets('dynamic bundles and read-only notes are rebuilt with their host state', (tester) async {
    final host = engine.FakeSettingsHost()..bundles = engine.recordedBundles();
    final plugins = MemoryPluginConfigApi([
      MemoryPluginEntry(
        ns: 'cot-translation',
        schema: host.namespaces['cot-translation']!.schemaJson,
        owner: 'optional',
        bundle: '@deepseek-ai/dsh-experimental-cot-translation-bundle',
        overridden: true,
      ),
    ]);
    final container = await pump(tester, host: host, plugins: plugins);
    expect(rows().any((row) => row['id'] == 'plugin:cot-translation' && row['detail'] != null), isTrue);

    host.bundles = const [];
    container.invalidate(installedPluginsProvider);
    container.invalidate(pluginConfigProvider);
    await tester.pumpAndSettle();
    expect(rows().any((row) => row['id'] == 'plugin:cot-translation'), isFalse);
  });

  testWidgets('an obsolete host channel cannot navigate and non-Android keeps the old tree', (tester) async {
    final first = engine.FakeSettingsHost()..bundles = engine.recordedBundles();
    await pump(tester, host: first);
    final oldChannel = channel;
    final oldEpoch = model['viewEpoch'];
    await tester.pumpWidget(const SizedBox());
    await pump(tester, host: engine.FakeSettingsHost());
    await messenger.handlePlatformMessage(
      oldChannel.name,
      oldChannel.codec.encodeMethodCall(
        MethodCall('row', {'viewEpoch': oldEpoch, 'id': 'page:subagent', 'value': true}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
    expect(find.byType(SubagentSettingsPage), findsNothing);

    await tester.pumpWidget(const SizedBox());
    await pump(tester, host: engine.FakeSettingsHost(), os: 'ohos');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSection), findsWidgets);
  });
}
