import 'dart:convert';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/ui/settings/media/media_service_detail_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/native_settings_view.dart';
import '../engine_settings/support.dart';

final _testHostProvider = StateProvider<HostConnection?>((ref) => null);

Map<String, Object?> _model(String id, String label, String kind, String profile) => {
  'id': id,
  'label': label,
  'kind': kind,
  'profile': profile,
};

Map<String, Object?> _preset({
  required String id,
  required String label,
  required String labelEn,
  required String provider,
  required String profile,
  required String baseUrl,
  String responseFormat = '',
  required String kind,
  required List<String> models,
  required String keyGroup,
}) => {
  'id': id,
  'label': label,
  'labelEn': labelEn,
  'provider': provider,
  'profile': profile,
  'baseUrl': baseUrl,
  'responseFormat': responseFormat,
  'models': models,
  'kind': kind,
  'keyGroup': keyGroup,
};

Map<String, Object?> _catalog({bool duplicateModel = false}) => {
  'v': 1,
  'contract': 'dsh-go/media/catalog',
  'capabilities': {'image': true, 'video': true},
  'models': [
    _model('doubao-seedream-5-0-pro', 'Seedream 5.0', 'image', 'ark-image'),
    _model('doubao-seedream-4-5', 'Seedream 4.5', 'image', 'ark-image'),
    if (duplicateModel) _model('doubao-seedream-5-0-pro', 'Seedream 5.0 Dup', 'image', 'ark-image'),
    _model('doubao-seedance-2-0', 'Seedance 2.0', 'video', 'ark-video'),
    _model('gemini-2.5-flash-image', 'Gemini 2.5 Flash Image', 'image', 'openai-compatible'),
  ],
  'presets': [
    _preset(
      id: 'ark-image',
      label: '火山方舟 · 图片',
      labelEn: 'Volcengine Ark · Image',
      provider: 'ark',
      profile: 'ark-image',
      baseUrl: 'https://ark.cn-beijing.volces.com',
      kind: 'image',
      models: const ['doubao-seedream-5-0-pro'],
      keyGroup: 'ark',
    ),
    _preset(
      id: 'ark-video',
      label: '火山方舟 · 视频',
      labelEn: 'Volcengine Ark · Video',
      provider: 'ark',
      profile: 'ark-video',
      baseUrl: 'https://ark.cn-beijing.volces.com',
      kind: 'video',
      models: const ['doubao-seedance-2-0'],
      keyGroup: 'ark',
    ),
    _preset(
      id: 'gemini-image',
      label: 'Gemini · 图片',
      labelEn: 'Gemini · Image',
      provider: 'gemini',
      profile: 'openai-compatible',
      baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai',
      responseFormat: 'b64_json',
      kind: 'image',
      models: const ['gemini-2.5-flash-image'],
      keyGroup: 'gemini',
    ),
  ],
};

Map<String, Object?> _service({
  String id = 'ark_image',
  String label = '火山方舟',
  bool enabled = true,
  String provider = 'ark',
  String baseUrl = 'https://ark.cn-beijing.volces.com',
  String profile = 'ark-image',
  String responseFormat = '',
  String models = 'doubao-seedream-5-0-pro',
  String keyRef = 'DSH_MEDIA_ARK_API_KEY',
}) => {
  'id': id,
  'label': label,
  'enabled': enabled,
  'provider': provider,
  'baseUrl': baseUrl,
  'profile': profile,
  'responseFormat': responseFormat,
  'models': models,
  'keyRef': keyRef,
};

Map<String, Object?> _string([String? defaultValue]) => {
  'type': 'string',
  'meta': {'default': ?defaultValue},
};

Map<String, Object?> _describe({
  required List<Map<String, Object?>> services,
  Map<String, Object?> defaults = const {},
  Map<String, Object?>? catalog,
}) {
  final value = <String, Object?>{
    'services': services,
    'defaults': {
      'serviceId': '',
      'modelId': '',
      'imageServiceId': '',
      'imageModelId': '',
      'videoServiceId': '',
      'videoModelId': '',
      ...defaults,
    },
  };
  return {
    'writable': true,
    'hasDocument': true,
    'namespaces': [
      {
        'ns': 'dsh-media',
        'autoGenerate': true,
        'schema': {
          'type': 'object',
          'meta': {},
          'dict': {
            'services': {
              'type': 'transform',
              'meta': {
                'default': <Object?>[],
                'extra': {'dsh-go/media/catalog': catalog ?? _catalog()},
              },
              'inner': {
                'type': 'array',
                'meta': {},
                'inner': {
                  'type': 'object',
                  'meta': {},
                  'dict': {
                    for (final key in [
                      'id',
                      'label',
                      'provider',
                      'baseUrl',
                      'profile',
                      'responseFormat',
                      'models',
                      'keyRef',
                    ])
                      key: _string(),
                    'enabled': {'type': 'boolean', 'meta': {}},
                  },
                },
              },
            },
            'defaults': {
              'type': 'object',
              'meta': {},
              'dict': {
                for (final key in [
                  'serviceId',
                  'modelId',
                  'imageServiceId',
                  'imageModelId',
                  'videoServiceId',
                  'videoModelId',
                ])
                  key: _string(''),
              },
            },
          },
        },
        'value': value,
        'base': value,
        'revision': 1,
      },
    ],
  };
}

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
  Map rowById(String id) => rows().singleWhere((r) => r['id'] == id);
  Future<void> emit(String method, Map args) =>
      messenger.handlePlatformMessage(channel.name, channel.codec.encodeMethodCall(MethodCall(method, args)), (_) {});

  testWidgets('Android media detail keeps key write-only, never leaks plaintext, and renders mono service id', (
    tester,
  ) async {
    final host = FakeSettingsHost(describe: _describe(services: [_service()]))
      ..credentials['DSH_MEDIA_ARK_API_KEY'] = 'sk-secret-value';
    await pumpPage(
      tester,
      const Scaffold(body: Text('home')),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );
    final nav = tester.state<NavigatorState>(find.byType(Navigator));
    nav.push(
      MaterialPageRoute<void>(
        builder: (_) => const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'ark_image'),
      ),
    );
    await flush(tester);

    expect(find.byType(AndroidView), findsOneWidget);
    expect(jsonEncode(model), isNot(contains('sk-secret-value')));

    final keyRow = rowById('media-service:key');
    expect(keyRow['enabled'], isTrue);
    expect(keyRow['detail'], contains('已保存 · 未验证'));
    expect(keyRow['detail'], contains('DSH_MEDIA_ARK_API_KEY'));

    final idRow = rowById('media-service:id');
    expect(idRow['kind'], 'info');
    expect(idRow['detail'], 'ark_image');
    expect(idRow['mono'], isTrue);

    expect(rows().any((r) => r['id'] == 'media-service:response-format'), isFalse);

    // Owned key row opens the secret sheet and writes through credentials/set.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:key', 'value': true});
    await settle(tester);
    await tester.enterText(find.byKey(const ValueKey('secret-input')), 'sk-new-secret-value');
    await tester.pump();
    await tester.tap(find.text('完成'));
    await flush(tester);
    expect(host.credentials['DSH_MEDIA_ARK_API_KEY'], 'sk-new-secret-value');
    expect(jsonEncode(model), isNot(contains('sk-new-secret-value')));
  });

  testWidgets('external key stays read-only and openai-compatible shows response format', (tester) async {
    final host = FakeSettingsHost(
      describe: _describe(
        services: [
          _service(
            id: 'gemini_1',
            provider: 'gemini',
            profile: 'openai-compatible',
            baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai',
            responseFormat: 'b64_json',
            models: 'gemini-2.5-flash-image',
            keyRef: 'OPENAI_API_KEY',
          ),
        ],
      ),
    )..credentials['OPENAI_API_KEY'] = 'sk-ext-secret';
    await pumpPage(
      tester,
      const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'gemini_1'),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );

    expect(jsonEncode(model), isNot(contains('sk-ext-secret')));
    final keyRow = rowById('media-service:key');
    expect(keyRow['enabled'], isFalse);
    expect(keyRow['detail'], contains('由其它设置管理，这里只引用'));

    final formatRow = rowById('media-service:response-format');
    expect(formatRow['detail'], 'Base64');
  });

  testWidgets('reusing a key across origins asks confirmation before mutating', (tester) async {
    final host = FakeSettingsHost(
      describe: _describe(
        services: [
          _service(id: 'ark_image', baseUrl: 'https://ark.cn-beijing.volces.com', keyRef: 'DSH_MEDIA_ARK_API_KEY'),
          _service(id: 'ark_other', baseUrl: 'https://other.example.com', keyRef: 'DSH_MEDIA_ARK_OTHER_KEY'),
        ],
      ),
    );
    await pumpPage(
      tester,
      const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'ark_other'),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );

    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:reuse', 'value': true});
    await settle(tester);
    await tester.tap(find.textContaining('DSH_MEDIA_ARK_API_KEY'));
    await settle(tester);
    expect(find.text('将密钥用于不同目标？'), findsOneWidget);

    await tester.tap(find.text('取消'));
    await flush(tester);
    expect(host.mutates(), isEmpty);

    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:reuse', 'value': true});
    await settle(tester);
    await tester.tap(find.textContaining('DSH_MEDIA_ARK_API_KEY'));
    await settle(tester);
    await tester.tap(find.text('信任目标并继续'));
    await flush(tester);
    expect(host.mutates(), hasLength(1));
  });

  testWidgets('duplicate model ids invalidate the catalog without losing the existing selection', (tester) async {
    final host = FakeSettingsHost(
      describe: _describe(services: [_service()], catalog: _catalog(duplicateModel: true)),
    );
    final client = DshClient.withCarrier(host);
    addTearDown(client.close);
    await pumpPage(
      tester,
      const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'ark_image'),
      overrides: [...engineOverrides(client), operatingSystemProvider.overrideWithValue('android')],
    );
    final models = rows().where((r) => (r['id'] as String).startsWith('media-service-model:'));
    expect(models.single['id'], 'media-service-model:doubao-seedream-5-0-pro');
    expect(models.single['enabled'], isFalse);
    expect(models.single['value'], isTrue);
    expect(host.mutates(), isEmpty);
  });

  testWidgets('models enforce unique IDs and keep one model; delete clears matching defaults', (tester) async {
    final host = FakeSettingsHost(
      describe: _describe(
        services: [_service()],
        defaults: {'imageServiceId': 'ark_image', 'imageModelId': 'doubao-seedream-5-0-pro'},
      ),
    );
    await pumpPage(
      tester,
      const Scaffold(body: Text('home')),
      overrides: [
        ...engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );
    final nav = tester.state<NavigatorState>(find.byType(Navigator));
    nav.push(
      MaterialPageRoute<void>(
        builder: (_) => const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'ark_image'),
      ),
    );
    await flush(tester);

    final allIds = rows().map((r) => r['id']).toList();
    expect(allIds.toSet(), hasLength(allIds.length));

    final lastModelRow = rowById('media-service-model:doubao-seedream-5-0-pro');
    expect(lastModelRow['enabled'], isFalse);
    expect(lastModelRow['detail'], contains('至少保留一个模型'));

    // Add a second model, then verify the first becomes editable.
    expect(rowById('media-service-model:doubao-seedream-4-5')['enabled'], isTrue);
    await emit('row', {
      'viewEpoch': model['viewEpoch'],
      'id': 'media-service-model:doubao-seedream-4-5',
      'value': true,
    });
    await flush(tester);
    expect(host.mutates(), hasLength(1));
    expect(rowById('media-service-model:doubao-seedream-5-0-pro')['enabled'], isTrue);

    // Check dialog and URL sheet open cleanly.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:check', 'value': true});
    await settle(tester);
    expect(find.text('检查已保存配置'), findsOneWidget);
    await tester.tap(find.text('完成'));
    await settle(tester);

    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:base-url', 'value': true});
    await settle(tester);
    expect(find.byKey(const ValueKey('media-url-input')), findsOneWidget);
    await tester.binding.handlePopRoute();
    await settle(tester);
    expect(find.byKey(const ValueKey('media-url-input')), findsNothing);

    // Delete confirmation: cancel keeps service, confirm writes services + cleared defaults.
    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:delete', 'value': true});
    await settle(tester);
    await tester.tap(find.text('取消'));
    await flush(tester);
    expect(host.mutates(), hasLength(1));

    await emit('row', {'viewEpoch': model['viewEpoch'], 'id': 'media-service:delete', 'value': true});
    await settle(tester);
    await tester.tap(find.text('删除'));
    await flush(tester);
    expect(host.mutates(), hasLength(2));
    final ops = (host.mutates().last['ops']! as List).cast<Map>();
    expect(ops.any((op) => op['path'] is List && (op['path'] as List).single == 'services'), isTrue);
    expect(ops.any((op) => op['path'] is List && (op['path'] as List).single == 'defaults'), isTrue);
  });

  testWidgets('missing service renders gone info row and host switch isolates writes', (tester) async {
    final hostA = FakeSettingsHost(describe: _describe(services: [_service()]));
    final hostB = FakeSettingsHost(describe: _describe(services: const []));
    final clientA = DshClient.withCarrier(hostA);
    final clientB = DshClient.withCarrier(hostB);
    await pumpPage(
      tester,
      const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'ark_image'),
      overrides: [
        ...engineOverrides(clientA).skip(1),
        _testHostProvider.overrideWith((ref) => fakeConnection(clientA, local: false)),
        activeConnectionProvider.overrideWith((ref) => AsyncData(ref.watch(_testHostProvider))),
        operatingSystemProvider.overrideWithValue('android'),
      ],
    );

    final oldEpoch = model['viewEpoch'] as int;
    await emit('row', {'viewEpoch': oldEpoch - 1, 'id': 'media-service:enabled', 'value': false});
    await flush(tester);
    expect(hostA.mutates(), isEmpty);

    // Switch to host B where the service does not exist.
    final container = ProviderScope.containerOf(tester.element(find.byType(MediaServiceDetailPage)));
    container.read(_testHostProvider.notifier).state = fakeConnection(clientB, local: false);
    await flush(tester);
    final gone = rowById('media-service:gone');
    expect(gone['kind'], 'info');
    expect(gone['title'], '这个服务已经不在了');

    await emit('row', {'viewEpoch': oldEpoch, 'id': 'media-service:enabled', 'value': false});
    await flush(tester);
    expect(hostA.mutates(), isEmpty);
    expect(hostB.mutates(), isEmpty);
  });

  testWidgets('non-Android keeps Flutter media service detail page without AndroidView', (tester) async {
    for (final os in ['ios', 'linux']) {
      final host = FakeSettingsHost(describe: _describe(services: [_service()]));
      await pumpPage(
        tester,
        const MediaServiceDetailPage(ns: 'dsh-media', serviceId: 'ark_image'),
        overrides: [...engineOverrides(DshClient.withCarrier(host)), operatingSystemProvider.overrideWithValue(os)],
      );
      expect(find.byType(AndroidView), findsNothing, reason: 'os=$os');
      expect(find.text('API Key'), findsOneWidget, reason: 'os=$os');
      expect(find.text('删除服务'), findsOneWidget, reason: 'os=$os');
    }
  });
}
