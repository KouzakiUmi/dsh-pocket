import 'package:dsh_app/share_code/share_code_state.dart' show profileExportProvider;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/settings/privacy_page.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/settings/usage_stats_section.dart';
import 'package:dsh_app/share_hosted/hosted_link.dart';
import 'package:dsh_app/share_hosted/hosted_links_state.dart';
import 'package:dsh_app/ui/share_hosted/hosted_links_tile.dart';
import 'package:dsh_app/usage/usage_net.dart' show UsageBuild;
import 'package:dsh_client/dsh_client.dart' show DshClient;
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;

class _Links extends HostedLinksController {
  _Links(this.count);
  final int count;
  @override
  bool get isHarmonyOS => false;

  @override
  HostedLinksState build() => HostedLinksState(
    links: [
      for (var i = 0; i < count; i++)
        HostedLink(
          id: 'abcdefghi$i',
          key: 'key',
          deleteToken: 'token',
          title: 'Link $i',
          createdAt: DateTime.utc(2026),
          ttl: HostedTtl.forever,
        ),
    ],
    loaded: true,
  );
}

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    FlutterSecureStorage.setMockInitialValues({});
  });

  testWidgets('HarmonyOS keeps the original privacy settings', (tester) async {
    await engine.pumpPage(
      tester,
      const PrivacyPage(),
      overrides: [
        ...engine.engineOverrides(DshClient.withCarrier(engine.FakeSettingsHost())),
        operatingSystemProvider.overrideWithValue('ohos'),
        profileExportProvider.overrideWith((ref) async => null),
        hostedLinksProvider.overrideWith(() => _Links(1)),
      ],
    );

    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(UsageStatsSection), UsageBuild.blocked ? findsNothing : findsOneWidget);
    expect(find.byType(HostedLinksSettingsTile), findsOneWidget);
    expect(find.byType(SettingsSection), findsWidgets);
  });
}
