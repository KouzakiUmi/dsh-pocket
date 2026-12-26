import 'dart:async';

import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/settings/index/spots.dart';
import 'package:dsh_app/ui/settings/personalization_page.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsSwitchTile, SettingsTile;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../phone/support.dart' show FixedActiveHost;
import '../shell/golden_harness.dart';

class _PendingSettings extends FakeSettings {
  _PendingSettings() : super(const AppSettings(loaded: true));

  final saved = Completer<void>();

  @override
  Future<void> setVisualReplies(bool value) {
    state = state.copyWith(visualReplies: value);
    return saved.future;
  }
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  final visual = find.byWidgetPredicate(
    (w) => w is SettingsSwitchTile && w.spot == Spots.visualReplies,
  );

  testWidgets('saving visual replies cannot offer an engine restart over a different route', (tester) async {
    usePhoneSurface(tester);
    final settings = _PendingSettings();
    await tester.pumpWidget(
      goldenApp(
        home: const PersonalizationPage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          activeHostProvider.overrideWith(() => FixedActiveHost(HostRef.local)),
          localRuntimeProvider.overrideWith(
            () => FakeRuntime(const LocalRuntimeState(loaded: true, status: runningStatus)),
          ),
          settingsProvider.overrideWith(() => settings),
        ],
      ),
    );
    await tester.pumpAndSettle();
    tester.widget<SettingsSwitchTile>(visual).onChanged!(false);
    await tester.pumpAndSettle();
    expect(tester.widget<SettingsSwitchTile>(visual).value, isFalse);
    final nav = tester.state<NavigatorState>(find.byType(Navigator));
    unawaited(nav.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('other')))));
    await tester.pumpAndSettle();
    settings.saved.complete();
    await tester.pumpAndSettle();
    expect(find.text('other'), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);
  });

  for (final host in [HostRef.local, const HostRef.ssh('pc')]) {
    testWidgets('personalization keeps local settings scoped to $host', (tester) async {
      usePhoneSurface(tester);
      await tester.pumpWidget(
        goldenApp(
          home: const Scaffold(),
          brightness: Brightness.light,
          overrides: [
            operatingSystemProvider.overrideWithValue('ios'),
            activeHostProvider.overrideWith(() => FixedActiveHost(host)),
            settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
          ],
        ),
      );
      final nav = tester.state<NavigatorState>(find.byType(Navigator));
      nav.push(MaterialPageRoute<void>(builder: (_) => const PersonalizationPage()));
      await tester.pumpAndSettle();
      expect(visual, host.isLocal ? findsOneWidget : findsNothing);
      final pageId = SettingsIndex.entry(SettingsPageId.agentPresets).id;
      expect(find.byWidgetPredicate((w) => w is SettingsTile && w.spot?.id == pageId), findsOneWidget);
      expect(nav.canPop(), isTrue);
      nav.pop();
      await tester.pumpAndSettle();
      expect(nav.canPop(), isFalse);
    });
  }
}
