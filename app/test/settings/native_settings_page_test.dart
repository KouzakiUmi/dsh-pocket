import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/settings/index/spots.dart';
import 'package:dsh_app/ui/settings/personalization_page.dart';
import 'package:dsh_app/ui/settings/system_access_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../access/support.dart';
import '../phone/support.dart' show FixedActiveHost;
import '../shell/golden_harness.dart';

void main() {
  late Map model;
  late MethodChannel channel;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/settings_page');
      final created = channel = MethodChannel("dsh/native/settings_page/${args['id']}");
      messenger.setMockMethodCallHandler(created, (call) async {
        expect(call.method, 'render');
        model = call.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(created, null));
      return 600 + (args['id'] as int);
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  });

  Iterable<Map> rows() => (model['groups'] as List).expand((group) => (group['rows'] as List).cast<Map>());
  Future<void> emit(String method, Map args) =>
      messenger.handlePlatformMessage(channel.name, channel.codec.encodeMethodCall(MethodCall(method, args)), (_) {});

  testWidgets('Android system access shows shared permission status and keeps enabled items inert', (tester) async {
    usePhoneSurface(tester);
    final driver = FakeAccessDriver(readingsWith(offPhone, notifications: true));
    await tester.pumpWidget(
      goldenApp(
        home: const SystemAccessPage(),
        brightness: Brightness.dark,
        overrides: [...accessOverrides(driver), operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    final notifications = rows().where((r) => r['id'].toString().endsWith('.notifications'));
    expect(notifications.length, greaterThanOrEqualTo(2));
    for (final row in notifications) {
      expect(row['enabled'], isFalse);
      await emit('row', {'viewEpoch': model['viewEpoch'], 'id': row['id'], 'value': true});
    }
    await tester.pumpAndSettle();
    expect(driver.opened, isEmpty);
    expect(find.byType(SystemAccessPage), findsOneWidget);
    expect(rows().firstWhere((r) => r['id'] == 'voice.mic')['enabled'], isTrue);
  });

  for (final host in [HostRef.local, const HostRef.ssh('pc')]) {
    testWidgets('Android personalization keeps local settings scoped to $host and returns only once', (tester) async {
      usePhoneSurface(tester);
      await tester.pumpWidget(
        goldenApp(
          home: const Scaffold(),
          brightness: Brightness.light,
          overrides: [
            operatingSystemProvider.overrideWithValue('android'),
            activeHostProvider.overrideWith(() => FixedActiveHost(host)),
            settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
          ],
        ),
      );
      final nav = tester.state<NavigatorState>(find.byType(Navigator));
      nav.push(MaterialPageRoute<void>(builder: (_) => const PersonalizationPage()));
      await tester.pumpAndSettle();
      expect(rows().any((r) => r['id'] == Spots.visualReplies.id), host.isLocal);
      expect(rows().any((r) => r['id'] == SettingsIndex.entry(SettingsPageId.agentPresets).id), isTrue);
      await emit('back', {'viewEpoch': 0});
      expect(nav.canPop(), isTrue);
      await emit('back', {'viewEpoch': model['viewEpoch']});
      await tester.pumpAndSettle();
      expect(nav.canPop(), isFalse);
    });
  }
}
