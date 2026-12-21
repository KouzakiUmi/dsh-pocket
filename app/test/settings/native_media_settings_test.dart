import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/media_generation.dart';
import 'package:dsh_app/state/plugins_state.dart';
import 'package:dsh_app/ui/settings/media/media_service_detail_page.dart';
import 'package:dsh_app/ui/settings/media_settings_page.dart';
import 'package:dsh_app/update/version.dart';
import 'package:dsh_client/dsh_client.dart' show DshClient;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/native_settings_view.dart';
import '../engine_settings/support.dart' hide sampleBundles;
import '../phone/support.dart' show FixedActiveHost;
import '../plugins/support/fake_plugin_host.dart';
import '../shell/golden_harness.dart';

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

  Map rowById(String id) => rows().firstWhere((r) => r['id'] == id);

  bool hasRow(String id) => rows().any((r) => r['id'] == id);

  Future<void> emit(WidgetTester tester, String method, Map args) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('Android install prompt uses NativeSettingsPage and installs the official media package', (tester) async {
    usePhoneSurface(tester);
    final carrier = FakePluginCarrier();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    carrier.handlers['pluginManager/listBundles'] = (_) => sampleBundles;
    carrier.handlers['pluginManager/installBundle'] = (_) => installResult(target: '@dsh-go/media');

    await tester.pumpWidget(
      goldenApp(
        home: const MediaSettingsPage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          ...pluginOverrides(
            fakeHost(client),
            official: () async => officialFixtureMarket(),
            npmIntegrity: (name, _) async => officialFixtureMarket().byName[name]?.listing?.integrity,
          ),
          appVersionProvider.overrideWithValue(AppVersion.tryParse('1.0.2')!),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    expect(rowById('media-install-info')['kind'], 'info');
    expect(rowById('media-install-action')['kind'], 'action');

    await emit(tester, 'row', {'viewEpoch': model['viewEpoch'], 'id': 'media-install-action', 'value': true});
    expect(carrier.argsOf('pluginManager/installBundle').single['spec'], '@dsh-go/media@0.2.0');
  });

  testWidgets('Android media home renders defaults, services, and budget without leaking credentials', (tester) async {
    usePhoneSurface(tester);
    final describe = recordedDescribe();
    final m0 = jsonDecode(File('test/media/fixtures/settings_describe_media_m0.json').readAsStringSync()) as Map;
    final media = Map<String, Object?>.of(((m0['namespaces'] as List).single as Map).cast<String, Object?>())
      ..['ns'] = 'media-lab';
    final host = FakeSettingsHost(
      describe: {
        ...describe,
        'namespaces': [...(describe['namespaces']! as List), media],
      },
    );
    host.namespaces['media-lab']!.base['defaults'] = {'serviceId': 'gone', 'modelId': 'removed-model'};
    final client = await fakeClient(host);

    await tester.pumpWidget(
      goldenApp(
        home: const MediaSettingsPage(),
        brightness: Brightness.dark,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          activeHostProvider.overrideWith(() => FixedActiveHost(HostRef.local)),
          ...engineOverrides(client),
          mediaPluginProvider.overrideWithValue(MediaPluginState.ready),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    final serialized = jsonEncode(model);
    expect(serialized, isNot(contains('DSH_MEDIA_SLOT_1_API_KEY')));
    expect(serialized, isNot(contains('DSH_MEDIA_')));
    expect(serialized, isNot(contains('sk-')));

    expect(rowById('default-legacy')['kind'], 'choice');
    expect(rowById('default-legacy')['value'], -1);
    expect(rowById('default-legacy')['detail'], contains('removed-model'));
    expect(rowById('service-enabled:office')['kind'], 'toggle');
    expect(rowById('service-detail:office')['kind'], 'action');
    expect(hasRow('add-service'), isTrue);
    expect(hasRow('media-limits'), isTrue);

    final epoch = model['viewEpoch'] as int;
    // Stale epoch callback is ignored.
    await emit(tester, 'row', {'viewEpoch': 0, 'id': 'service-enabled:office', 'value': false});
    expect(rowById('service-enabled:office')['value'], isTrue);

    // Current epoch toggle writes through engineSettingsProvider.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'service-enabled:office', 'value': false});
    expect(rowById('service-enabled:office')['value'], isFalse);

    // Detail action pushes MediaServiceDetailPage.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'service-detail:office', 'value': true});
    expect(find.byType(MediaServiceDetailPage), findsOneWidget);
  });

  testWidgets('non-Android keeps Flutter MediaSettingsPage implementation', (tester) async {
    usePhoneSurface(tester);
    final client = await fakeClient(FakeSettingsHost());
    await tester.pumpWidget(
      goldenApp(
        home: const MediaSettingsPage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          ...engineOverrides(client),
          mediaPluginProvider.overrideWithValue(MediaPluginState.absent),
        ],
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(MediaInstallPrompt), findsOneWidget);
  });
}
