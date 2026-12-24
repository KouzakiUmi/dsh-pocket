// Android 始终允许 uses the shared native settings page and action panel.
// Dart keeps phoneProvider, postFrame refresh, busy guard, risk confirmation,
// package input dialog, writes and stale-callback ownership. Non-Android keeps
// the original Flutter page.

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/phone/always_allow_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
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
                    key: const ValueKey('open-always'),
                    onPressed: () =>
                        Navigator.of(context)
                            .push(MaterialPageRoute<void>(builder: (_) => const PhoneAlwaysAllowPage())),
                    child: const Text('open'),
                  ),
                ),
              ),
            )
          : const PhoneAlwaysAllowPage(),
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

Map<String, Object?> _policies({
  bool enabled = false,
  List<String> packages = const [],
  Map<String, String> labels = const {},
}) => {
  ...defaultPolicies(),
  'alwaysAllowEnabled': enabled,
  'alwaysAllowPackages': packages,
  if (labels.isNotEmpty) 'labels': labels,
};

Map<String, Object?> _lastWrite(FakePhoneNative native) =>
    (native.callsOf('setPolicies').last.arguments as Map).cast<String, Object?>();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native page renders translated fields and positional ids without package ids', (tester) async {
    final native = FakePhoneNative(
      policies: _policies(
        enabled: true,
        packages: const ['com.tencent.mm', 'com.example.private'],
        labels: const {'com.example.private': '内部应用'},
      ),
    );
    // Package may be shown as visible subtitle text, but never as a row id or
    // an extra untrusted payload field.
    final views = await _pump(tester, native: native);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.phoneAlwaysAllowTitle);
    final switchRow = views.settingsRow('always-allow-row');
    expect(switchRow['kind'], 'toggle');
    expect(switchRow['title'], zh.phoneAlwaysAllowTitle);
    expect(switchRow['detail'], zh.phoneAlwaysAllowSwitchHint);
    expect(switchRow['value'], isTrue);
    expect(switchRow['enabled'], isTrue);

    final rows = views.settingsRows;
    expect(rows.map((r) => r['id']), ['always-allow-row', 'always-allow-0', 'always-allow-1', 'always-allow-add']);
    expect(views.settingsRow('always-allow-0')['title'], '微信');
    expect(views.settingsRow('always-allow-0')['detail'], 'com.tencent.mm');
    expect(views.settingsRow('always-allow-1')['title'], '内部应用');
    expect(views.settingsRow('always-allow-1')['detail'], 'com.example.private');
    expect(views.settingsRow('always-allow-add')['title'], zh.phoneAlwaysAllowAdd);
    for (final row in rows) {
      expect((row['id'] as String), isNot(contains('com.')));
      expect(row.keys, isNot(anyOf(contains('package'), contains('pkg'), contains('packages'))));
    }

    // A package without a label still uses its package text as title, with a positional id.
    native.policies = _policies(enabled: true, packages: const ['com.example.unlabeled']);
    await _container(tester).read(phoneProvider.notifier).refreshPolicies();
    await _settle(tester);
    expect(views.settingsRow('always-allow-0')['id'], 'always-allow-0');
    expect(views.settingsRow('always-allow-0')['title'], 'com.example.unlabeled');
    expect(views.settingsRow('always-allow-0')['detail'], isNull);
  });

  testWidgets('loading, off and unavailable-policies states keep the Flutter semantics', (tester) async {
    final gate = Completer<void>();
    final native = FakePhoneNative();
    native.onStatus = () => gate.future.then((_) => native.status);
    final views = await _pump(tester, native: native);

    expect(views.settingsRow('loading')['title'], zh.phoneControlLoading);
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('always-allow-row')));

    gate.complete();
    await _settle(tester, 12);
    expect(views.settingsRow('always-allow-row')['value'], isFalse);
    expect(views.settingsRow('always-allow-row')['enabled'], isTrue);
    expect(views.settingsRows.map((r) => r['id']), ['always-allow-row']);

    final noPolicies = FakePhoneNative();
    noPolicies.onGetPolicies = () async => null;
    final unavailable = await _pump(tester, native: noPolicies);
    expect(unavailable.settingsRow('always-allow-row')['enabled'], isFalse);
    expect(unavailable.settingsRow('always-allow-row')['value'], isFalse);
    expect(unavailable.settingsRows.map((r) => r['id']), ['always-allow-row']);
  });

  testWidgets('turning on confirms in the Flutter risk dialog; cancel skips write and confirm writes', (tester) async {
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);
    final actions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    final first = actions['always-allow-row']!(true);
    await _settle(tester);
    expect(find.text(zh.phoneAlwaysAllowWarning), findsOneWidget);
    expect(native.callsOf('setPolicies'), isEmpty);

    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    await first;
    expect(native.callsOf('setPolicies'), isEmpty);
    expect(views.settingsRow('always-allow-row')['value'], isFalse);

    final second = actions['always-allow-row']!(true);
    await _settle(tester);
    expect(find.text(zh.phoneAlwaysAllowWarning), findsOneWidget);
    await tester.tap(find.text(zh.phoneAlwaysAllowConfirm));
    await _settle(tester, 10);
    await second;
    expect(native.callsOf('setPolicies'), hasLength(1));
    final args = _lastWrite(native);
    expect(args['alwaysAllowEnabled'], isTrue);
    expect(args['alwaysAllowPackages'], isEmpty);
    expect(views.settingsRow('always-allow-empty')['title'], zh.phoneAlwaysAllowEmpty);
    expect(views.settingsRow('always-allow-add')['enabled'], isTrue);

    // Turning off is one tap without a confirmation dialog.
    await views.settingsTap('always-allow-row', value: false);
    await _settle(tester, 10);
    expect(find.text(zh.phoneAlwaysAllowWarning), findsNothing);
    expect(native.callsOf('setPolicies'), hasLength(2));
    expect(_lastWrite(native)['alwaysAllowEnabled'], isFalse);
  });

  testWidgets('remove uses native remove action and add reuses the package dialog validation', (tester) async {
    final native = FakePhoneNative(
      policies: _policies(enabled: true, packages: const ['com.taobao.taobao', 'com.tencent.mm']),
    );
    final views = await _pump(tester, native: native);
    expect(views.settingsRow('always-allow-0')['title'], '淘宝');
    expect(views.settingsRow('always-allow-0')['detail'], 'com.taobao.taobao');

    await views.settingsTap('always-allow-0');
    await _settle(tester);
    expect(views.action!['title'], '淘宝');
    final actionRows = views.actionRows();
    expect(actionRows, hasLength(1));
    expect(actionRows.single['label'], zh.phoneAlwaysAllowRemove);
    expect(actionRows.single['danger'], isTrue);

    await views.actionPick(zh.phoneAlwaysAllowRemove);
    await _settle(tester, 10);
    expect(_lastWrite(native)['alwaysAllowEnabled'], isTrue);
    expect(_lastWrite(native)['alwaysAllowPackages'], ['com.tencent.mm']);
    expect(views.settingsRows.map((r) => r['id']), ['always-allow-row', 'always-allow-0', 'always-allow-add']);

    // Add: the shared Flutter dialog still validates the package format.
    await views.settingsTap('always-allow-add');
    await _settle(tester);
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.enterText(find.byType(TextField), '123bad');
    await _settle(tester, 2);
    final badButton = tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonAdd));
    expect(badButton.onPressed, isNull);

    await tester.enterText(find.byType(TextField), '  com.example.newapp  ');
    await _settle(tester, 2);
    await tester.tap(find.text(zh.commonAdd));
    await _settle(tester, 10);
    expect(_lastWrite(native)['alwaysAllowPackages'], ['com.tencent.mm', 'com.example.newapp']);
    expect(_lastWrite(native)['alwaysAllowEnabled'], isTrue);

    // Duplicate package names are still ignored.
    final before = native.callsOf('setPolicies').length;
    await views.settingsTap('always-allow-add');
    await _settle(tester);
    await tester.enterText(find.byType(TextField), 'com.tencent.mm');
    await _settle(tester, 2);
    await tester.tap(find.text(zh.commonAdd));
    await _settle(tester, 8);
    expect(native.callsOf('setPolicies'), hasLength(before));
  });

  testWidgets('busy guard disables rows and rejects captured actions until the write completes', (tester) async {
    final writeGate = Completer<void>();
    final native = FakePhoneNative(policies: _policies(enabled: true, packages: const ['com.taobao.taobao']));
    native.onSetPolicies = (args) async {
      await writeGate.future;
      native.policies = {...native.policies, ...args};
      return true;
    };
    final views = await _pump(tester, native: native);
    final captured = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    final pending = captured['always-allow-row']!(false);
    await _settle(tester, 4);
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect(views.settingsRow('always-allow-row')['enabled'], isFalse);
    expect(views.settingsRow('always-allow-0')['enabled'], isFalse);
    expect(views.settingsRow('always-allow-add')['enabled'], isFalse);

    // Native channel taps (id not registered while disabled) and captured closures both fail.
    await views.settingsTap('always-allow-row', value: false);
    await views.settingsTap('always-allow-add');
    await captured['always-allow-row']!(false);
    await captured['always-allow-0']!(true);
    await _settle(tester, 4);
    expect(native.callsOf('setPolicies'), hasLength(1));

    writeGate.complete();
    await pending;
    await _settle(tester, 10);
    expect(views.settingsRow('always-allow-row')['enabled'], isTrue);
    expect(views.settingsRow('always-allow-row')['value'], isFalse);
    expect(views.settingsRows.map((row) => row['id']), ['always-allow-row']);
  });

  testWidgets('a refused write keeps policies and shows phoneAlwaysAllowSaveFailed', (tester) async {
    final native = FakePhoneNative(policies: _policies(enabled: true, packages: const ['com.tencent.mm']))
      ..accept = false;
    final views = await _pump(tester, native: native);

    await views.settingsTap('always-allow-row', value: false);
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect(views.settingsRow('always-allow-row')['value'], isTrue);
    expect(find.text(zh.phoneAlwaysAllowSaveFailed), findsOneWidget);
  });

  testWidgets('native view failure retries in place without a Flutter fallback', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    expect(views.settings, isNull);
    expect(find.byType(NativeSettingsPage), findsNothing);

    await tester.tap(find.byKey(const ValueKey('open-always')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);

    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(views.settings, isNotNull);
    expect(views.settings!['title'], zh.phoneAlwaysAllowTitle);
  });

  testWidgets('native view failure offers a working cancel button on a pushed route', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-always')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);

    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 10);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-always')), findsOneWidget);
  });

  testWidgets('host, connection and provider snapshot changes reject old epochs and captured closures', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative(policies: _policies(enabled: true, packages: const ['com.tencent.mm']));
    final views = await _pump(tester, native: native, host: host);

    final firstEpoch = views.settings!['viewEpoch'] as int;
    final firstActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

    // Provider snapshot replaced (new PhonePolicies instance) while row labels stay compatible.
    native.policies = _policies(
      enabled: true,
      packages: const ['com.tencent.mm'],
      labels: const {'com.tencent.mm': 'WeChat'},
    );
    await _container(tester).read(phoneProvider.notifier).refreshPolicies();
    await _settle(tester, 10);
    expect(views.settings!['viewEpoch'], isNot(firstEpoch));
    await views.settingsTap('always-allow-row', epoch: firstEpoch, value: false);
    await views.settingsTap('always-allow-0', epoch: firstEpoch);
    await views.settingsTap('always-allow-add', epoch: firstEpoch);
    await firstActions['always-allow-row']!(false);
    await firstActions['always-allow-0']!(true);
    await firstActions['always-allow-add']!(true);
    await _settle(tester);
    expect(native.callsOf('setPolicies'), isEmpty);
    expect(find.byType(AlertDialog), findsNothing);

    // Host switch invalidates callbacks captured after the provider refresh.
    final secondEpoch = views.settings!['viewEpoch'] as int;
    final secondActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(secondEpoch));
    await views.settingsTap('always-allow-row', epoch: secondEpoch, value: false);
    await secondActions['always-allow-row']!(false);
    await secondActions['always-allow-add']!(true);
    await _settle(tester);
    expect(native.callsOf('setPolicies'), isEmpty);

    // Returning to the original host still rejects captures from before the switch.
    host.switchTo(HostRef.local);
    await _settle(tester);
    await secondActions['always-allow-row']!(false);
    await secondActions['always-allow-0']!(true);
    await secondActions['always-allow-add']!(true);
    await _settle(tester);
    expect(native.callsOf('setPolicies'), isEmpty);
    expect(find.byType(AlertDialog), findsNothing);

    // Connection identity change invalidates callbacks captured after host switch.
    final thirdActions = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;
    final connection = fakeConnection;
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(connection);
    await _settle(tester);
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(
      HostConnection(client: connection.client, isLocal: true),
    );
    await _settle(tester);
    await thirdActions['always-allow-row']!(false);
    await thirdActions['always-allow-0']!(true);
    await _settle(tester);
    expect(native.callsOf('setPolicies'), isEmpty);
  });

  testWidgets('non-Android keeps the original Flutter page', (tester) async {
    await _pump(tester, os: 'ios');
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('always-allow-switch')), findsOneWidget);
  });
}
