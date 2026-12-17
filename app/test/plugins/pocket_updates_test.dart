import 'package:dsh_app/state/plugins_state.dart';
import 'package:dsh_app/ui/plugins/plugin_detail_sheet.dart';
import 'package:dsh_app/ui/plugins/plugin_widgets.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart';

void main() {
  test('only exact newer bundled pins can reach the local plugin command', () {
    const name = 'dsh-unified-router';
    expect(
      bundledUpdateCommand(name, '0.9.68', '0.10.2'),
      'dsh plugin --profile web add dsh-unified-router@0.10.2 --save-exact --ignore-scripts '
      '--ignore-workspace-root-check --registry=https://registry.npmjs.org/',
    );
    for (final target in [null, 'latest', '0.9.68', '0.9.67', '1.0.0-rc.1', '1.2.3; echo', '1.2.3\n']) {
      expect(bundledUpdateCommand(name, '0.9.68', target), isNull);
    }
    expect(bundledUpdateCommand('custom', '1.0.0', '2.0.0'), isNull);
    expect(bundledUpdateCommand(name, null, '2.0.0'), isNull);
  });

  testWidgets('a disabled local plugin gets an explicit pnpm command, not an uninstall', (tester) async {
    SharedPreferences.setMockInitialValues({});
    const name = 'dsh-subusage';
    final host = FakeSettingsHost()
      ..bundles = [
        {'name': name, 'version': '1.1.9', 'installed': true, 'enabled': false, 'removable': true},
      ];
    final client = DshClient.withCarrier(host);
    addTearDown(client.close);
    final bundle = PluginBundle.fromJson(host.bundles.single);
    await pumpPage(
      tester,
      Builder(
        builder: (context) => TextButton(onPressed: () => showBundleSheet(context, bundle), child: const Text('open')),
      ),
      overrides: [
        ...engineOverrides(client),
        bundledPluginUpdatesProvider.overrideWith((ref) async => {name: '1.1.12'}),
      ],
    );
    await tester.tap(find.text('open'));
    await flush(tester);
    expect(find.textContaining('更新至随包版本'), findsOneWidget);
    expect(
      tester.widget<PluginCommandBox>(find.byType(PluginCommandBox)).command,
      bundledUpdateCommand(name, '1.1.9', '1.1.12'),
    );
    expect(find.text('在终端运行'), findsOneWidget);
  });
}
