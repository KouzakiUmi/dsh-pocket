import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/settings/media/media_service_detail_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine_settings/support.dart';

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
