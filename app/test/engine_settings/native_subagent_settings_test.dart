import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/ui/engine_settings/subagent_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/native_settings_view.dart';
import 'support.dart';

final _testHostProvider = StateProvider<HostConnection?>((ref) => null);

void main() {
  late Map model;
  late MethodChannel channel;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
    });
  });

  List<Map> groups() => (model['groups'] as List).cast<Map>();
  Iterable<Map> rows() => groups().expand((g) => (g['rows'] as List).cast<Map>());
  Map groupById(String id) => groups().singleWhere((g) => g['id'] == id);
  Map rowById(String id) => rows().singleWhere((r) => r['id'] == id);
  Future<void> emit(String method, Map args) =>
      messenger.handlePlatformMessage(channel.name, channel.codec.encodeMethodCall(MethodCall(method, args)), (_) {});

  testWidgets('Android subagent settings enforces atomic first model, keeps last model, and renders limits', (
    tester,
  ) async {
    final host = FakeSettingsHost();
    final client = DshClient.withCarrier(host);
    await pumpPage(
      tester,
      const SubagentSettingsPage(),
      overrides: [...engineOverrides(client), operatingSystemProvider.overrideWithValue('android')],
    );

    expect(find.byType(AndroidView), findsOneWidget);
    final limitGroup = groups().singleWhere((g) => g['title'] == '运行限制');
    final limitTitles = (limitGroup['rows'] as List).cast<Map>().map((r) => r['title']).toList();
    expect(limitTitles, ['最大递归深度', '同时运行上限']);

    expect(rowById('subagent-model-selection:enabled')['value'], isFalse);
    expect(rows().where((r) => r['id'].toString().startsWith('subagent-model:')), isEmpty);

    // Turning on with no models selected keeps pending state and sends no mutate.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    expect(host.mutates(), isEmpty);
    expect(rowById('subagent-model-selection:enabled')['value'], isTrue);
    expect(groupById('subagent-model-selection')['footer'], '选一个模型后生效');

    // Duplicate on event while already pending does not write or error.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    expect(host.mutates(), isEmpty);

    // Picking the first model writes enabled + allowedModels atomically.
    const firstId = 'subagent-model:deepseek-official/deepseek-v4-pro';
    const secondId = 'subagent-model:custom-mygw/qwen3-coder';
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': firstId, 'value': true});
    await flush(tester);
    expect(host.mutates(), hasLength(1));
    expect(host.mutates().single['ns'], 'subagent-model-selection-settings');
    expect(host.mutates().single['ops'], [
      {
        'op': 'set',
        'path': ['enabled'],
        'value': true,
      },
      {
        'op': 'set',
        'path': ['allowedModels'],
        'value': [
          {'provider': 'deepseek-official', 'model': 'deepseek-v4-pro'},
        ],
      },
    ]);
    expect(groupById('subagent-model-selection')['footer'], isNull);
    expect(rowById(firstId)['value'], isTrue);

    // Add second model, remove second model, refuse removing the last one.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': secondId, 'value': true});
    await flush(tester);
    expect(host.mutates(), hasLength(2));
    expect(((host.mutates().last['ops']! as List).single as Map)['value'], hasLength(2));

    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': secondId, 'value': false});
    await flush(tester);
    expect(host.mutates(), hasLength(3));
    expect(((host.mutates().last['ops']! as List).single as Map)['value'], hasLength(1));

    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': firstId, 'value': false});
    await flush(tester);
    expect(host.mutates(), hasLength(3));
    expect(groupById('subagent-model-selection')['footer'], '至少保留一个模型');
    expect(rowById(firstId)['value'], isTrue);

    // Turning off clears enabled (back to inherited default) and hides candidates.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-model-selection:enabled', 'value': false});
    await flush(tester);
    expect(host.mutates().last['ops'], [
      {
        'op': 'unset',
        'path': ['enabled'],
      },
    ]);
    expect(rows().where((r) => r['id'].toString().startsWith('subagent-model:')), isEmpty);
  });

  testWidgets('Android subagent model and group IDs stay unique with slashes, duplicates, and same names', (
    tester,
  ) async {
    final host = FakeSettingsHost()
      ..namespaces['subagent-model-selection-settings']!.user = {
        'enabled': true,
        'allowedModels': [
          {'provider': 'a/b', 'model': 'c'},
        ],
      }
      ..modelCatalog = {
        'routableProviders': ['a/b', 'a'],
        'groups': [
          {
            'id': 'a/b',
            'name': 'Gateway',
            'models': [
              {'id': 'c', 'name': 'Model One'},
              {'id': 'c', 'name': 'Model One Duplicate'},
            ],
          },
          {
            'id': 'a',
            'name': 'Gateway',
            'models': [
              {'id': 'b/c', 'name': 'Model Two'},
            ],
          },
        ],
        'failures': <Object?>[],
      };
    await pumpPage(
      tester,
      const SubagentSettingsPage(),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );

    final groupIds = groups().map((g) => g['id']).toList();
    expect(groupIds.toSet(), hasLength(groupIds.length));

    final rowIds = rows().map((r) => r['id']).toList();
    expect(rowIds.toSet(), hasLength(rowIds.length));
    expect(rowById('subagent-model:a%2Fb/c')['value'], isTrue);
    expect(rowById('subagent-model:a/b%2Fc')['value'], isFalse);
  });

  testWidgets('stale viewEpoch and host switch drop pending state and isolate writes', (tester) async {
    final hostA = FakeSettingsHost();
    final hostB = FakeSettingsHost();
    final clientA = DshClient.withCarrier(hostA);
    final clientB = DshClient.withCarrier(hostB);
    await pumpPage(
      tester,
      const SubagentSettingsPage(),
      overrides: [
        ...engineOverrides(clientA).skip(1),
        _testHostProvider.overrideWith((ref) => fakeConnection(clientA, local: false)),
        activeConnectionProvider.overrideWith((ref) => AsyncData(ref.watch(_testHostProvider))),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );

    final oldEpoch = model['viewEpoch'] as int;
    // Wrong viewEpoch is ignored.
    await emit('row', {'viewEpoch': oldEpoch - 1, 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    expect(rowById('subagent-model-selection:enabled')['value'], isFalse);
    expect(hostA.mutates(), isEmpty);

    // Enable pending state on host A.
    await emit('row', {'viewEpoch': oldEpoch, 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    expect(rowById('subagent-model-selection:enabled')['value'], isTrue);
    expect(groupById('subagent-model-selection')['footer'], '选一个模型后生效');

    // Switch to host B: pending state resets and stale host A event cannot write host B.
    final container = ProviderScope.containerOf(tester.element(find.byType(SubagentSettingsPage)));
    container.read(_testHostProvider.notifier).state = fakeConnection(clientB, local: false);
    await flush(tester);
    expect(rowById('subagent-model-selection:enabled')['value'], isFalse);
    expect(groupById('subagent-model-selection')['footer'], isNull);

    await emit('row', {'viewEpoch': oldEpoch, 'id': 'subagent-model:deepseek-official/deepseek-v4-pro', 'value': true});
    await flush(tester);
    expect(hostA.mutates(), isEmpty);
    expect(hostB.mutates(), isEmpty);
  });

  testWidgets('Android subagent catalog loading renders native info row', (tester) async {
    final host = FakeSettingsHost();
    await pumpPage(
      tester,
      const SubagentSettingsPage(),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
        modelCatalogProvider.overrideWith((ref) => Completer<ModelCatalog?>().future),
      ],
    );
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    final loading = rowById('subagent-models:loading');
    expect(loading['kind'], 'info');
    expect(loading['detail'], '正在加载');
  });

  testWidgets('Android subagent catalog error renders retry link and reloads', (tester) async {
    final host = FakeSettingsHost();
    var shouldFail = true;
    await pumpPage(
      tester,
      const SubagentSettingsPage(),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
        modelCatalogProvider.overrideWith((ref) async {
          if (shouldFail) throw StateError('catalog down');
          return ModelCatalog.fromJson(sampleCatalog);
        }),
      ],
    );
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    final retry = rowById('subagent-models:retry');
    expect(retry['kind'], 'action');
    expect(retry['title'], '没能读取模型');
    expect(retry['detail'], '重试');

    shouldFail = false;
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-models:retry', 'value': true});
    await flush(tester);
    expect(rows().any((r) => r['id'] == 'subagent-model:deepseek-official/deepseek-v4-pro'), isTrue);
  });

  testWidgets('Android subagent empty catalog renders connect link', (tester) async {
    final emptyHost = FakeSettingsHost()
      ..modelCatalog = {'routableProviders': <Object?>[], 'groups': <Object?>[], 'failures': <Object?>[]};
    await pumpPage(
      tester,
      const SubagentSettingsPage(),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(emptyHost)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'subagent-model-selection:enabled', 'value': true});
    await flush(tester);
    final connect = rowById('subagent-models:connect');
    expect(connect['kind'], 'action');
    expect(connect['title'], '还没有可选的模型');
    expect(connect['detail'], '接入模型');
  });

  testWidgets('non-Android keeps Flutter subagent settings page without AndroidView', (tester) async {
    for (final os in ['ios', 'linux']) {
      final host = FakeSettingsHost();
      await pumpPage(
        tester,
        const SubagentSettingsPage(),
        overrides: [...engineOverrides(DshClient.withCarrier(host)), operatingSystemProvider.overrideWithValue(os)],
      );
      expect(find.byType(AndroidView), findsNothing, reason: 'os=$os');
      expect(find.text('运行限制'), findsOneWidget, reason: 'os=$os');
      expect(find.text('允许 AI 给子代理选模型'), findsOneWidget, reason: 'os=$os');
    }
  });
}
