// Android 解除限制 uses the shared native settings page. Dart keeps policy
// reads, task guards, the Flutter hold-to-confirm route, writes, notices and
// stale-callback ownership. Non-Android keeps the original Flutter page.

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/phone/app_rules_page.dart';
import 'package:dsh_app/ui/phone/hold_to_confirm.dart';
import 'package:dsh_app/ui/phone/phone_unlock_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart' show fakeConnection;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'support.dart';

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _testConnectionProvider = StateProvider<AsyncValue<HostConnection?>>(
  (ref) => const AsyncData<HostConnection?>(null),
);

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  FakePhoneNative? native,
  _Host? host,
  String os = 'android',
  bool failNative = false,
  bool pushRoute = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  tester.view.viewPadding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final fake = native ?? FakePhoneNative();
  fake.install();
  final runtime = PhoneTestRuntime(LocalRuntimeState(loaded: true, status: runningRuntime));
  await tester.pumpWidget(
    goldenApp(
      home: pushRoute
          ? Builder(
              builder: (context) => Scaffold(
                body: Center(
                  child: FilledButton(
                    key: const ValueKey('open-unlock'),
                    onPressed: () =>
                        Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const PhoneUnlockPage())),
                    child: const Text('open'),
                  ),
                ),
              ),
            )
          : const PhoneUnlockPage(),
      brightness: Brightness.light,
      overrides: [
        localRuntimeProvider.overrideWith(() => runtime),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        hostsProvider.overrideWith(FixedHosts.new),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_testConnectionProvider)),
        operatingSystemProvider.overrideWithValue(os),
      ],
    ),
  );
  await _settle(tester, 10);
  return views;
}

Map<String, Object?> _policies({Set<PhoneUnlock> unlocks = const {}, Map<String, String> labels = const {}}) => {
  ...defaultPolicies(),
  'unlocks': {for (final unlock in unlocks) unlock.name: true},
  if (labels.isNotEmpty) 'labels': labels,
};

List<Object?> _writes(FakePhoneNative native) => [
  for (final call in native.callsOf('setPolicies')) (call.arguments as Map)['unlocks'],
];

Future<void> _hold(WidgetTester tester, Duration how) async {
  final gesture = await tester.startGesture(tester.getCenter(find.byType(HoldToConfirmButton)));
  await tester.pump();
  await tester.pump(how);
  await gesture.up();
  await _settle(tester, 10);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native page renders title, subtitle, three policy rows, icons, banks and footer', (tester) async {
    final native = FakePhoneNative(policies: _policies(unlocks: {PhoneUnlock.secretFields, PhoneUnlock.ownApp}));
    final views = await _pump(tester, native: native);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.phoneUnlockTitle);
    expect(views.settings!['subtitle'], zh.phoneUnlockSubtitle);
    expect(views.settingsRows.map((row) => row['id']), [
      'unlock-systemPages',
      'unlock-secretFields',
      'unlock-ownApp',
      'unlock-banks',
    ]);
    for (final unlock in PhoneUnlock.values) {
      final row = views.settingsRow('unlock-${unlock.name}');
      expect(row['kind'], 'toggle');
      expect(row['title'], unlock.label(zh));
      expect(row['detail'], unlock.hint(zh));
      expect(row['icon'], unlock.icon.codePoint);
      expect(row['value'], unlock != PhoneUnlock.systemPages);
      expect(row['enabled'], isTrue);
      expect(row['awaitConfirmation'], isTrue);
    }
    expect(views.settingsRow('unlock-systemPages').containsKey('tint'), isFalse);
    expect(views.settingsRow('unlock-secretFields').containsKey('tint'), isTrue);
    final banks = views.settingsRow('unlock-banks');
    expect(banks['kind'], 'action');
    expect(banks['title'], zh.phoneUnlockBanks);
    expect(banks['detail'], zh.phoneUnlockBanksHint);
    expect(banks['icon'], AppIcons.appRules.codePoint);
    expect(banks['enabled'], isTrue);
    expect(views.settingsGroups.last['footer'], zh.phoneUnlockFootnote);
  });

  testWidgets('loading and unavailable policies keep rows disabled and off', (tester) async {
    final gate = Completer<void>();
    final native = FakePhoneNative();
    native.onStatus = () => gate.future.then((_) => native.status);
    final views = await _pump(tester, native: native);
    expect(views.settingsRow('loading')['title'], zh.phoneControlLoading);
    expect(views.settingsRows.map((row) => row['id']), ['loading']);

    gate.complete();
    await _settle(tester, 12);
    for (final unlock in PhoneUnlock.values) {
      final row = views.settingsRow('unlock-${unlock.name}');
      expect(row['value'], isFalse);
      expect(row['enabled'], isTrue);
    }

    final noPolicies = FakePhoneNative()..onGetPolicies = () async => null;
    final unavailable = await _pump(tester, native: noPolicies);
    for (final unlock in PhoneUnlock.values) {
      final row = unavailable.settingsRow('unlock-${unlock.name}');
      expect(row['value'], isFalse);
      expect(row['enabled'], isFalse);
      expect(row['awaitConfirmation'], isTrue);
    }
    expect(unavailable.settingsRow('unlock-banks')['enabled'], isTrue);
    expect(unavailable.settingsGroups.last['footer'], zh.phoneUnlockFootnote);
    await unavailable.settingsTap('unlock-banks');
    await _settle(tester, 10);
    expect(find.byType(PhoneAppRulesPage), findsOneWidget);
  });

  testWidgets('enabling opens the Flutter confirmation; cancel writes nothing and confirm reads back', (tester) async {
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);
    final actions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    final first = actions['unlock-secretFields']!(true);
    await _settle(tester);
    expect(find.byType(PhoneUnlockConfirmPage), findsOneWidget);
    expect(find.byType(HoldToConfirmButton), findsOneWidget);
    expect(find.text(zh.phoneUnlockConfirmSecretsTitle), findsWidgets);
    expect(_writes(native), isEmpty);

    Navigator.of(tester.element(find.byType(PhoneUnlockConfirmPage))).pop();
    await _settle(tester, 10);
    await first;
    expect(find.byType(PhoneUnlockConfirmPage), findsNothing);
    expect(_writes(native), isEmpty);
    expect(views.settingsRow('unlock-secretFields')['value'], isFalse);

    final second = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['unlock-secretFields']!(true);
    await _settle(tester);
    expect(find.byType(PhoneUnlockConfirmPage), findsOneWidget);
    await _hold(tester, const Duration(milliseconds: 1600));
    await second;
    expect(_writes(native), [
      {'secretFields': true},
    ]);
    expect((native.callsOf('setPolicies').single.arguments as Map).keys, ['unlocks']);
    expect(find.byType(PhoneUnlockConfirmPage), findsNothing);
    expect(views.settingsRow('unlock-secretFields')['value'], isTrue);
    expect(views.settingsRow('unlock-systemPages')['value'], isFalse);
    expect(find.text(zh.phoneUnlockOnNotice(PhoneUnlock.secretFields.label(zh))), findsOneWidget);
  });

  testWidgets('a refused enable stays on the confirmation page and shows the save failure', (tester) async {
    final native = FakePhoneNative()..accept = false;
    final views = await _pump(tester, native: native);
    final action = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions['unlock-ownApp']!;

    final pending = action(true);
    await _settle(tester);
    expect(find.byType(PhoneUnlockConfirmPage), findsOneWidget);
    await _hold(tester, const Duration(milliseconds: 1600));
    expect(_writes(native), [
      {'ownApp': true},
    ]);
    expect(find.byType(PhoneUnlockConfirmPage), findsOneWidget);
    expect(find.text(zh.phoneConfirmSaveFailed), findsOneWidget);
    expect(views.settingsRow('unlock-ownApp')['value'], isFalse);
    Navigator.of(tester.element(find.byType(PhoneUnlockConfirmPage))).pop();
    await _settle(tester, 10);
    await pending;
  });

  testWidgets('disabling writes immediately and shows the off notice', (tester) async {
    final native = FakePhoneNative(policies: _policies(unlocks: {PhoneUnlock.systemPages}));
    final views = await _pump(tester, native: native);

    await views.settingsTap('unlock-systemPages', value: false);
    expect(find.byType(PhoneUnlockConfirmPage), findsNothing);
    expect(_writes(native), [
      {'systemPages': false},
    ]);
    expect(views.settingsRow('unlock-systemPages')['value'], isFalse);
    expect(find.text(zh.phoneUnlockOffNotice(PhoneUnlock.systemPages.label(zh))), findsOneWidget);
  });

  testWidgets('a refused disable keeps the policy and shows phoneConfirmSaveFailed', (tester) async {
    final native = FakePhoneNative(policies: _policies(unlocks: {PhoneUnlock.ownApp}))..accept = false;
    final views = await _pump(tester, native: native);

    await views.settingsTap('unlock-ownApp', value: false);
    expect(_writes(native), [
      {'ownApp': false},
    ]);
    expect(views.settingsRow('unlock-ownApp')['value'], isTrue);
    expect(find.text(zh.phoneConfirmSaveFailed), findsOneWidget);
  });

  testWidgets('busyTask warns and blocks only enabling; disabling still writes', (tester) async {
    final native = FakePhoneNative(
      status: phoneStatus(a11y: true, taskActive: true, taskApp: '设置'),
      policies: _policies(unlocks: {PhoneUnlock.ownApp}),
    );
    final views = await _pump(tester, native: native);
    expect(views.settingsRow('unlock-busy')['title'], zh.phoneUnlockBusy);
    expect(views.settingsRows.map((row) => row['id']), [
      'unlock-busy',
      'unlock-systemPages',
      'unlock-secretFields',
      'unlock-ownApp',
      'unlock-banks',
    ]);
    final busyActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    await views.settingsTap('unlock-systemPages', value: true);
    expect(find.byType(PhoneUnlockConfirmPage), findsNothing);
    expect(find.text(zh.phoneUnlockBusy), findsOneWidget);
    expect(_writes(native), isEmpty);

    await views.settingsTap('unlock-ownApp', value: false);
    await _settle(tester, 10);
    expect(_writes(native), [
      {'ownApp': false},
    ]);
    expect(views.settingsRow('unlock-ownApp')['value'], isFalse);

    native.push(phoneStatus(a11y: true));
    await _settle(tester, 10);
    expect(views.settingsRows.map((row) => row['id']), isNot(contains('unlock-busy')));
    await busyActions['unlock-systemPages']!(true);
    await _settle(tester);
    expect(find.byType(PhoneUnlockConfirmPage), findsNothing);
  });

  testWidgets('a write disables rows and rejects captured callbacks until it completes', (tester) async {
    final gate = Completer<void>();
    final native = FakePhoneNative(policies: _policies(unlocks: {PhoneUnlock.systemPages, PhoneUnlock.ownApp}));
    native.onSetPolicies = (args) async {
      await gate.future;
      native.policies = {...native.policies, ...args};
      return true;
    };
    final views = await _pump(tester, native: native);
    final captured = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    final pending = captured['unlock-systemPages']!(false);
    await _settle(tester, 4);
    expect(_writes(native), hasLength(1));
    for (final unlock in PhoneUnlock.values) {
      expect(views.settingsRow('unlock-${unlock.name}')['enabled'], isFalse);
    }
    expect(views.settingsRow('unlock-banks')['enabled'], isFalse);

    await views.settingsTap('unlock-ownApp', value: false);
    await captured['unlock-ownApp']!(false);
    await captured['unlock-banks']!(true);
    await _settle(tester);
    expect(_writes(native), hasLength(1));
    expect(find.byType(PhoneAppRulesPage), findsNothing);

    gate.complete();
    await pending;
    await _settle(tester, 10);
    for (final unlock in PhoneUnlock.values) {
      expect(views.settingsRow('unlock-${unlock.name}')['enabled'], isTrue);
    }
    expect(views.settingsRow('unlock-banks')['enabled'], isTrue);
  });

  testWidgets('bank entry opens the existing app rules page', (tester) async {
    final views = await _pump(tester);
    await views.settingsTap('unlock-banks');
    await _settle(tester, 10);
    expect(find.byType(PhoneAppRulesPage), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
  });

  testWidgets('policy replacement, host round-trip and connection changes reject old epochs and closures', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative(policies: _policies(unlocks: {PhoneUnlock.systemPages}));
    final views = await _pump(tester, native: native, host: host);
    final firstEpoch = views.settings!['viewEpoch'] as int;
    final firstActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    native.policies = _policies(unlocks: {PhoneUnlock.systemPages}, labels: {'com.tencent.mm': 'WeChat'});
    await _container(tester).read(phoneProvider.notifier).refreshPolicies();
    await _settle(tester, 10);
    expect(views.settings!['viewEpoch'], isNot(firstEpoch));
    await views.settingsTap('unlock-systemPages', epoch: firstEpoch, value: false);
    await views.settingsTap('unlock-banks', epoch: firstEpoch);
    await firstActions['unlock-systemPages']!(false);
    await firstActions['unlock-banks']!(true);
    await _settle(tester);
    expect(_writes(native), isEmpty);
    expect(find.byType(PhoneAppRulesPage), findsNothing);

    final secondEpoch = views.settings!['viewEpoch'] as int;
    final secondActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(secondEpoch));
    await views.settingsTap('unlock-systemPages', epoch: secondEpoch, value: false);
    await secondActions['unlock-systemPages']!(false);
    await secondActions['unlock-banks']!(true);
    await _settle(tester);
    expect(_writes(native), isEmpty);

    host.switchTo(HostRef.local);
    await _settle(tester);
    await secondActions['unlock-systemPages']!(false);
    await secondActions['unlock-banks']!(true);
    await _settle(tester);
    expect(_writes(native), isEmpty);
    expect(find.byType(PhoneAppRulesPage), findsNothing);

    final thirdActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;
    final connection = fakeConnection;
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(connection);
    await _settle(tester);
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(
      HostConnection(client: connection.client, isLocal: true),
    );
    await _settle(tester);
    await thirdActions['unlock-systemPages']!(false);
    await thirdActions['unlock-banks']!(true);
    await _settle(tester);
    expect(_writes(native), isEmpty);
    expect(find.byType(PhoneAppRulesPage), findsNothing);
  });

  testWidgets('confirmation return is rejected after host or policy snapshot changes', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native, host: host);
    final actions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    final first = actions['unlock-secretFields']!(true);
    await _settle(tester);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    Navigator.of(tester.element(find.byType(PhoneUnlockConfirmPage))).pop(true);
    await _settle(tester, 10);
    await first;
    expect(find.text(zh.phoneUnlockOnNotice(PhoneUnlock.secretFields.label(zh))), findsNothing);
    expect(_writes(native), isEmpty);

    host.switchTo(HostRef.local);
    await _settle(tester, 10);
    final second = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['unlock-secretFields']!(true);
    await _settle(tester);
    native.policies = _policies(unlocks: {PhoneUnlock.systemPages});
    await _container(tester).read(phoneProvider.notifier).refreshPolicies();
    await _settle(tester);
    Navigator.of(tester.element(find.byType(PhoneUnlockConfirmPage))).pop(true);
    await _settle(tester, 10);
    await second;
    expect(find.text(zh.phoneUnlockOnNotice(PhoneUnlock.secretFields.label(zh))), findsNothing);
    expect(_writes(native), isEmpty);
  });

  testWidgets('native view failure retries in place without a Flutter fallback', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    expect(views.settings, isNull);
    expect(find.byType(NativeSettingsPage), findsNothing);

    await tester.tap(find.byKey(const ValueKey('open-unlock')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);

    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(views.settings!['title'], zh.phoneUnlockTitle);
  });

  testWidgets('native view failure offers a working cancel on a pushed route', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-unlock')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);

    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 10);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-unlock')), findsOneWidget);
  });

  testWidgets('non-Android keeps the original Flutter page and keys', (tester) async {
    await _pump(tester, os: 'ios');
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    for (final unlock in PhoneUnlock.values) {
      expect(find.byKey(ValueKey('unlock-${unlock.name}')), findsOneWidget);
    }
    expect(find.text(zh.phoneUnlockFootnote), findsOneWidget);
  });
}
