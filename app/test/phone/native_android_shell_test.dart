// Android 「Android 壳（Shizuku / ADB）」 uses the shared native settings page.
// Dart keeps the AndroidShellChannel calls, the status/busy/stopping state
// machine, the risk notice, the pairing/connection dialog and every
// stale-result check. Non-Android keeps the original Flutter page
// (android_shell/android_shell_page_test.dart guards its behaviour).

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/common/risk_notice.dart';
import 'package:dsh_app/ui/phone/android_shell_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart' show fakeConnection;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'android_shell/support.dart';
import 'harness.dart' show leaveAndResume;
import 'support.dart' show FixedHosts, phoneStatus;

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Connection extends Notifier<AsyncValue<HostConnection?>> {
  @override
  AsyncValue<HostConnection?> build() => const AsyncData<HostConnection?>(null);

  void set(HostConnection? next) => state = AsyncData<HostConnection?>(next);
}

final _connectionProvider = NotifierProvider<_Connection, AsyncValue<HostConnection?>>(_Connection.new);

class _Phone extends PhoneController {
  _Phone({this.enabled = true});

  final bool enabled;

  static PhoneState ready({bool enabled = true}) => PhoneState(
    loaded: true,
    status: PhoneStatus.fromMap(phoneStatus(enabled: enabled, a11y: false, androidOk: false)),
    policies: const PhonePolicies(confirmMode: PhoneConfirmMode.always),
  );

  @override
  PhoneState build() => ready(enabled: enabled);

  void replace(PhoneState next) => state = next;

  @override
  Future<bool> refreshStatus() async => true;
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  ShellNative? native,
  _Host? host,
  _Phone? phone,
  String os = 'android',
  bool failNative = false,
  bool pushRoute = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 3200);
  addTearDown(tester.view.reset);
  (native ?? ShellNative()).install();
  await tester.pumpWidget(
    goldenApp(
      home: pushRoute
          ? Builder(
              builder: (context) => Scaffold(
                body: Center(
                  child: FilledButton(
                    key: const ValueKey('open-shell'),
                    onPressed: () =>
                        Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const AndroidShellPage())),
                    child: const Text('open'),
                  ),
                ),
              ),
            )
          : const AndroidShellPage(),
      brightness: Brightness.light,
      overrides: [
        phoneProvider.overrideWith(() => phone ?? _Phone()),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        hostsProvider.overrideWith(FixedHosts.new),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionProvider)),
        operatingSystemProvider.overrideWithValue(os),
      ],
    ),
  );
  await _settle(tester, 10);
  return views;
}

NativeSettingsData _data(WidgetTester tester) =>
    tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data;

List<String> _ids(NativePageViews views, String group) => [
  for (final row in (views.settingsGroups.singleWhere((g) => g['id'] == group)['rows'] as List).cast<Map>())
    row['id'] as String,
];

List<String> _titles(NativePageViews views, String group) => [
  for (final row in (views.settingsGroups.singleWhere((g) => g['id'] == group)['rows'] as List).cast<Map>())
    row['title'] as String,
];

bool _has(NativePageViews views, String id) => views.settingsRows.any((row) => row['id'] == id);

String? _detail(NativePageViews views, String id) => views.settingsRow(id)['detail'] as String?;

Future<void> _tapKey(WidgetTester tester, String key) async {
  final finder = find.byKey(ValueKey(key));
  await tester.ensureVisible(finder);
  await _settle(tester, 2);
  await tester.tap(finder);
  await _settle(tester);
}

Future<void> _row(WidgetTester tester, NativePageViews views, String id, {Object? value = true}) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

bool _canSubmit(WidgetTester tester) =>
    tester.widget<FilledButton>(find.byKey(const ValueKey('android-shell-adb-submit'))).onPressed != null;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native page renders the original structure, row ids and translated fields', (tester) async {
    final native = ShellNative(
      status: shellStatus(enabled: true, ready: true, shizukuGranted: true, uid: 2000, reasonCode: null),
    );
    final views = await _pump(tester, native: native);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.androidShellTitle);
    expect(views.settingsGroups.map((g) => g['id']), [
      'android-shell-notes',
      'android-shell-main',
      'android-shell-backend',
      'android-shell-stop-group',
      'android-shell-details',
    ]);
    expect(_titles(views, 'android-shell-notes'), [zh.androidShellConfirmationNote]);
    expect(views.settingsRow('android-shell-confirmation-note')['kind'], 'info');

    final enable = views.settingsRow('android-shell-enable');
    expect(enable['kind'], 'toggle');
    expect(enable['title'], zh.androidShellEnable);
    expect(enable['value'], isTrue);
    expect(enable['enabled'], isTrue);
    expect(enable['icon'], AppIcons.terminal.codePoint);
    expect(enable['awaitConfirmation'], isTrue);
    expect(_ids(views, 'android-shell-main'), [
      'android-shell-enable',
      'android-shell-status',
      'android-shell-refresh',
    ]);
    expect(views.settingsRow('android-shell-status')['title'], zh.androidShellStatus);
    expect(_detail(views, 'android-shell-status'), zh.androidShellReady);
    expect(views.settingsRow('android-shell-refresh')['title'], zh.androidShellRefresh);
    expect(views.settingsRow('android-shell-refresh')['enabled'], isTrue);

    final backend = views.settingsGroups.singleWhere((g) => g['id'] == 'android-shell-backend');
    expect(backend['title'], zh.androidShellBackend);
    expect(_ids(views, 'android-shell-backend'), ['android-shell-backend-shizuku', 'android-shell-backend-adb']);
    expect(_titles(views, 'android-shell-backend'), ['Shizuku', zh.androidShellAdb]);
    expect(views.settingsRow('android-shell-backend-shizuku')['kind'], 'radio');
    expect(views.settingsRow('android-shell-backend-shizuku')['value'], isTrue);
    expect(views.settingsRow('android-shell-backend-adb')['value'], isFalse);
    // The selected backend is not tappable.
    expect(_data(tester).actions.keys, isNot(contains('android-shell-backend-shizuku')));
    expect(_data(tester).actions.keys, contains('android-shell-backend-adb'));

    // Ready: neither the authorization nor the connection step is shown.
    expect(_has(views, 'android-shell-connect-shizuku'), isFalse);
    final stop = views.settingsRow('android-shell-stop');
    expect(stop['title'], zh.androidShellStop);
    expect(stop['icon'], AppIcons.stop.codePoint);
    expect(stop['tint'], isA<int>());
    expect(stop['enabled'], isTrue);

    final details = views.settingsGroups.singleWhere((g) => g['id'] == 'android-shell-details');
    expect(details['title'], zh.androidShellDetails);
    expect(_titles(views, 'android-shell-details'), [
      zh.androidShellSubtitle,
      zh.androidShellEnableHint,
      zh.androidShellShizukuHint,
      zh.androidShellUid,
      zh.androidShellLimits(30, 65536),
      zh.androidShellInstalled,
      zh.androidShellRunning,
      zh.androidShellGranted,
      zh.androidShellAuthorize,
      zh.androidShellAuthorizeHint,
      zh.androidShellStopHint,
    ]);
    expect(_detail(views, 'android-shell-uid'), '2000');
    expect(_detail(views, 'android-shell-installed'), zh.phoneReady);
    expect(_detail(views, 'android-shell-granted'), zh.phoneReady);
    expect(_has(views, 'android-shell-reason'), isFalse);
    expect(native.calls.map((call) => call.method), ['androidShellStatus']);
    expect(tester.takeException(), isNull);
  });

  testWidgets('only the needed authorization, pairing or connection step is shown', (tester) async {
    final native = ShellNative();
    final views = await _pump(tester, native: native);
    expect(_detail(views, 'android-shell-status'), zh.androidShellErrorDisabled);
    expect(_ids(views, 'android-shell-setup'), ['android-shell-authorize']);
    expect(views.settingsRow('android-shell-authorize').containsKey('detail'), isFalse);
    expect(views.settingsRow('android-shell-authorize')['enabled'], isTrue);
    expect(_has(views, 'android-shell-connect-shizuku'), isFalse);
    expect(_detail(views, 'android-shell-uid'), zh.androidShellUidUnknown);
    expect(views.settingsRow('android-shell-reason')['title'], zh.androidShellErrorCode('disabled'));

    native.status = {
      ...shellStatus(),
      'shizuku': {'installed': false, 'running': false, 'granted': false},
    };
    await _row(tester, views, 'android-shell-refresh');
    expect(_detail(views, 'android-shell-authorize'), zh.androidShellErrorShizukuMissing);
    expect(_detail(views, 'android-shell-installed'), zh.phoneNotReadyYet);
    native.status = {
      ...shellStatus(),
      'shizuku': {'installed': true, 'running': false, 'granted': false},
    };
    await _row(tester, views, 'android-shell-refresh');
    expect(_detail(views, 'android-shell-authorize'), zh.androidShellErrorShizukuStopped);

    native.status = shellStatus(enabled: true, shizukuGranted: true, reasonCode: 'notConnected');
    await _row(tester, views, 'android-shell-refresh');
    expect(views.settingsGroups.map((g) => g['id']), isNot(contains('android-shell-setup')));
    final connect = views.settingsRow('android-shell-connect-shizuku');
    expect(connect['title'], zh.androidShellConnectChannel);
    expect(connect.containsKey('detail'), isFalse);
    expect(connect['enabled'], isTrue);
    expect(_ids(views, 'android-shell-details'), contains('android-shell-authorize'));
    expect(_detail(views, 'android-shell-status'), zh.androidShellErrorNotConnected);

    native.status = shellStatus(shizukuGranted: true, reasonCode: null);
    await _row(tester, views, 'android-shell-refresh');
    expect(_detail(views, 'android-shell-connect-shizuku'), zh.androidShellErrorDisabled);
    expect(views.settingsRow('android-shell-connect-shizuku')['enabled'], isFalse);

    native.status = shellStatus(enabled: true, backend: 'adb', reasonCode: 'notConnected');
    await _row(tester, views, 'android-shell-refresh');
    expect(_ids(views, 'android-shell-setup'), ['android-shell-start-pairing', 'android-shell-pair']);
    expect(_titles(views, 'android-shell-setup'), [zh.androidShellStartPairing, zh.androidShellPair]);
    expect(_has(views, 'android-shell-connect'), isFalse);
    expect(
      _titles(views, 'android-shell-details'),
      containsAllInOrder([zh.androidShellAdbHint, zh.androidShellPaired]),
    );
    expect(_titles(views, 'android-shell-details').last, zh.androidShellStopHint);
    expect(_titles(views, 'android-shell-details'), contains(zh.androidShellPairingGuide));

    native.status = shellStatus(enabled: true, backend: 'adb', adbPaired: true, reasonCode: 'notConnected');
    await _row(tester, views, 'android-shell-refresh');
    expect(views.settingsGroups.map((g) => g['id']), isNot(contains('android-shell-setup')));
    expect(views.settingsRow('android-shell-connect')['title'], zh.androidShellConnect);
    expect(
      _ids(views, 'android-shell-details'),
      containsAllInOrder([
        'android-shell-paired',
        'android-shell-connected',
        'android-shell-start-pairing',
        'android-shell-pair',
      ]),
    );
  });

  testWidgets('every enable needs the high risk notice; dismiss skips, confirm configures, off needs none', (
    tester,
  ) async {
    final native = ShellNative();
    final views = await _pump(tester, native: native);

    await _row(tester, views, 'android-shell-enable');
    final notice = tester.widget<RiskNoticeSheet>(find.byType(RiskNoticeSheet)).notice;
    expect(notice.id, 'phone.android-shell.enable');
    expect(notice.level, RiskLevel.high);
    expect(notice.title, zh.androidShellRiskTitle);
    expect(notice.body, zh.androidShellRiskBody);
    expect(notice.action, zh.androidShellRiskAction);
    await tester.tap(find.descendant(of: find.byType(SheetHeader), matching: find.byType(SheetIconButton)));
    await _settle(tester);
    expect(find.byType(RiskNoticeSheet), findsNothing);
    expect(native.callsOf('configureAndroidShell'), isEmpty);
    expect(native.callsOf('androidShellRequestPermission'), isEmpty);
    expect(views.settingsRow('android-shell-enable')['value'], isFalse);

    for (var attempt = 0; attempt < 2; attempt++) {
      await _row(tester, views, 'android-shell-enable');
      expect(find.byType(RiskNoticeSheet), findsOneWidget);
      await _tapKey(tester, 'risk-confirm');
      expect(native.callsOf('configureAndroidShell').last.arguments, {'enabled': true, 'backend': 'shizuku'});
      expect(views.settingsRow('android-shell-enable')['value'], isTrue);

      await _row(tester, views, 'android-shell-enable', value: false);
      expect(find.byType(RiskNoticeSheet), findsNothing);
      expect(native.callsOf('configureAndroidShell').last.arguments, {'enabled': false, 'backend': 'shizuku'});
      expect(views.settingsRow('android-shell-enable')['value'], isFalse);
    }
    expect(native.callsOf('configureAndroidShell'), hasLength(4));
  });

  testWidgets('master off blocks enabling but keeps setup, disabling and stop available', (tester) async {
    final native = ShellNative();
    var views = await _pump(tester, native: native, phone: _Phone(enabled: false));
    expect(_titles(views, 'android-shell-notes'), [zh.androidShellConfirmationNote, zh.androidShellMasterOff]);
    expect(views.settingsRow('android-shell-enable')['enabled'], isFalse);
    expect(_data(tester).actions.keys, isNot(contains('android-shell-enable')));
    expect(views.settingsRow('android-shell-authorize')['enabled'], isTrue);
    await _row(tester, views, 'android-shell-backend-adb');
    expect(native.callsOf('configureAndroidShell').single.arguments, {'enabled': false, 'backend': 'adb'});
    expect(views.settingsRow('android-shell-pair')['enabled'], isTrue);
    expect(native.callsOf('androidShellConnect'), isEmpty);

    final active = ShellNative(status: shellStatus(enabled: true, ready: true, uid: 2000, reasonCode: null));
    views = await _pump(tester, native: active, phone: _Phone(enabled: false));
    expect(views.settingsRow('android-shell-enable')['enabled'], isTrue);
    await _row(tester, views, 'android-shell-enable', value: false);
    expect(find.byType(RiskNoticeSheet), findsNothing);
    expect(active.callsOf('configureAndroidShell').single.arguments, {'enabled': false, 'backend': 'shizuku'});
    await _row(tester, views, 'android-shell-stop');
    expect(active.callsOf('androidShellStop'), hasLength(1));
  });

  testWidgets('phone no longer ready after the risk notice returns disabled without configuring', (tester) async {
    final native = ShellNative();
    final phone = _Phone();
    final views = await _pump(tester, native: native, phone: phone);
    await _row(tester, views, 'android-shell-enable');
    expect(find.byType(RiskNoticeSheet), findsOneWidget);
    phone.replace(const PhoneState(loaded: true));
    await _settle(tester);
    await _tapKey(tester, 'risk-confirm');
    expect(native.callsOf('configureAndroidShell'), isEmpty);
    expect(views.settingsRow('android-shell-operation-error')['title'], zh.androidShellErrorDisabled);
    expect(views.settingsRow('android-shell-operation-error')['tint'], isA<int>());
    expect(_ids(views, 'android-shell-details'), contains('android-shell-error-code'));
    expect(views.settingsRow('android-shell-error-code')['title'], zh.androidShellErrorCode('disabled'));
    expect(views.settingsRow('android-shell-enable')['value'], isFalse);
    expect(views.settingsRow('android-shell-enable')['enabled'], isFalse);
  });

  testWidgets('backend switch, authorize, start pairing and Shizuku connect go through the channel', (tester) async {
    final native = ShellNative();
    var views = await _pump(tester, native: native);
    await _row(tester, views, 'android-shell-authorize');
    expect(native.callsOf('androidShellRequestPermission'), hasLength(1));
    expect(_has(views, 'android-shell-operation-error'), isFalse);

    await _row(tester, views, 'android-shell-backend-adb');
    expect(native.callsOf('configureAndroidShell').single.arguments, {'enabled': false, 'backend': 'adb'});
    expect(views.settingsRow('android-shell-backend-adb')['value'], isTrue);
    expect(_ids(views, 'android-shell-setup'), ['android-shell-start-pairing', 'android-shell-pair']);
    await _row(tester, views, 'android-shell-start-pairing');
    expect(native.callsOf('androidShellStartPairing'), hasLength(1));

    final connect = ShellNative(status: shellStatus(enabled: true, shizukuGranted: true, reasonCode: 'notConnected'));
    views = await _pump(tester, native: connect);
    expect(connect.calls.map((call) => call.method), ['androidShellStatus']);
    await _row(tester, views, 'android-shell-connect-shizuku');
    expect(find.byType(AlertDialog), findsNothing);
    expect(connect.callsOf('androidShellConnect').single.arguments, isEmpty);
    expect(connect.callsOf('setBackgroundMode'), isEmpty);
    expect(connect.callsOf('requestShizukuPermission'), isEmpty);
  });

  testWidgets('pairing and connection keep the Flutter dialogs and validate code and port', (tester) async {
    final native = ShellNative(
      status: shellStatus(enabled: true, backend: 'adb', reasonCode: 'notConnected'),
    );
    final views = await _pump(tester, native: native);

    await _row(tester, views, 'android-shell-pair');
    expect(find.byType(AlertDialog), findsOneWidget);
    final code = find.byKey(const ValueKey('android-shell-pair-code'));
    final port = find.byKey(const ValueKey('android-shell-pair-port'));
    expect(tester.widget<TextField>(code).obscureText, isTrue);
    expect(_canSubmit(tester), isFalse);
    await tester.enterText(code, '12345');
    await tester.pump();
    expect(_canSubmit(tester), isFalse);
    await tester.enterText(code, '123456');
    await tester.enterText(port, '65536');
    await tester.pump();
    expect(_canSubmit(tester), isFalse);
    await tester.enterText(port, '');
    await tester.pump();
    expect(_canSubmit(tester), isTrue);
    await tester.enterText(port, '37111');
    await tester.pump();
    expect(native.callsOf('androidShellPair'), isEmpty);
    await _tapKey(tester, 'android-shell-adb-submit');
    expect(native.callsOf('androidShellPair').single.arguments, {'code': '123456', 'port': 37111});
    expect(find.byType(AlertDialog), findsNothing);

    // Paired: connection uses its own form, without the code.
    await _row(tester, views, 'android-shell-connect');
    final connectPort = find.byKey(const ValueKey('android-shell-connect-port'));
    expect(find.byKey(const ValueKey('android-shell-pair-code')), findsNothing);
    expect(tester.widget<TextField>(connectPort).controller!.text, isEmpty);
    await tester.enterText(connectPort, '0');
    await tester.pump();
    expect(_canSubmit(tester), isFalse);
    await tester.enterText(connectPort, '42123');
    await tester.pump();
    await _tapKey(tester, 'android-shell-adb-submit');
    expect(native.callsOf('androidShellConnect').single.arguments, {'port': 42123});

    // Cancelling a form dispatches nothing.
    await _row(tester, views, 'android-shell-pair');
    expect(tester.widget<TextField>(code).controller!.text, isEmpty);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(native.callsOf('androidShellPair'), hasLength(1));
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getKeys(), isEmpty);
  });

  testWidgets('busy disables setup; stop stays usable during a pending connect and drops its late reply', (
    tester,
  ) async {
    final connect = Completer<Object?>();
    final stop = Completer<Object?>();
    final native = ShellNative(
      status: shellStatus(enabled: true, backend: 'adb', adbPaired: true, reasonCode: 'notConnected'),
    );
    final views = await _pump(tester, native: native);
    native.onCall = (call) {
      if (call.method == 'androidShellConnect') return connect.future;
      if (call.method == 'androidShellStop') return stop.future;
      if (call.method == 'androidShellStatus') return native.status;
      return {'ok': true};
    };

    await _row(tester, views, 'android-shell-connect');
    await _tapKey(tester, 'android-shell-adb-submit');
    expect(native.callsOf('androidShellConnect'), hasLength(1));
    expect(views.settingsRow('android-shell-enable')['enabled'], isFalse);
    expect(views.settingsRow('android-shell-backend-shizuku')['enabled'], isFalse);
    expect(views.settingsRow('android-shell-connect')['enabled'], isFalse);
    expect(views.settingsRow('android-shell-pair')['enabled'], isFalse);
    expect(views.settingsRow('android-shell-stop')['enabled'], isTrue);
    expect(_data(tester).actions.keys, isNot(contains('android-shell-backend-shizuku')));

    // Setup rows register no channel action while busy.
    await views.settingsTap('android-shell-connect');
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);

    await _row(tester, views, 'android-shell-stop');
    expect(native.callsOf('androidShellStop'), hasLength(1));
    expect(views.settingsRow('android-shell-stop')['enabled'], isFalse);
    await views.settingsTap('android-shell-stop');
    await _settle(tester);
    expect(native.callsOf('androidShellStop'), hasLength(1));

    connect.complete({'ok': false, 'errorCode': 'transportLost'});
    await _settle(tester);
    stop.complete(true);
    await _settle(tester);
    expect(_has(views, 'android-shell-operation-error'), isFalse);
    expect(views.settingsRow('android-shell-stop')['enabled'], isTrue);
    expect(views.settingsRow('android-shell-enable')['enabled'], isTrue);
    expect(views.settingsRow('android-shell-connect')['enabled'], isTrue);
  });

  testWidgets('failures show the localized stable code, never the raw native reason', (tester) async {
    final native = ShellNative()
      ..replies['configureAndroidShell'] = {
        'ok': false,
        'errorCode': 'identityChanged',
        'reason': 'private input 654321',
      };
    final views = await _pump(tester, native: native);
    await _row(tester, views, 'android-shell-backend-adb');
    expect(views.settingsRow('android-shell-backend-shizuku')['value'], isTrue);
    expect(views.settingsRow('android-shell-operation-error')['title'], zh.androidShellErrorIdentityChanged);
    expect(views.settingsRow('android-shell-error-code')['title'], zh.androidShellErrorCode('identityChanged'));
    expect(views.settings.toString(), isNot(contains('654321')));

    native.replies['androidShellStop'] = false;
    await _row(tester, views, 'android-shell-stop');
    expect(views.settingsRow('android-shell-operation-error')['title'], zh.androidShellErrorStopFailed);
    expect(views.settingsRow('android-shell-stop')['enabled'], isTrue);
    native.replies['androidShellStop'] = true;
    await _row(tester, views, 'android-shell-stop');
    expect(native.callsOf('androidShellStop'), hasLength(2));
    expect(_has(views, 'android-shell-operation-error'), isFalse);
  });

  testWidgets('refresh and resume only read status, and an older read never replaces a newer one', (tester) async {
    final native = ShellNative(
      status: shellStatus(enabled: true, ready: true, shizukuGranted: true, uid: 2000, reasonCode: null),
    );
    final views = await _pump(tester, native: native);
    native.calls.clear();
    await _row(tester, views, 'android-shell-refresh');
    await leaveAndResume(tester);
    expect(native.calls.map((call) => call.method), everyElement('androidShellStatus'));
    expect(native.calls.length, greaterThanOrEqualTo(2));

    final stale = Completer<Object?>();
    var first = true;
    native.onCall = (call) {
      if (call.method == 'androidShellStatus' && first) {
        first = false;
        return stale.future;
      }
      return native.status;
    };
    await views.settingsTap('android-shell-refresh');
    await views.settingsTap('android-shell-refresh');
    await _settle(tester);
    expect(_detail(views, 'android-shell-status'), zh.androidShellReady);
    stale.complete(shellStatus(reasonCode: 'transportLost'));
    await _settle(tester);
    expect(_detail(views, 'android-shell-status'), zh.androidShellReady);
    expect(_detail(views, 'android-shell-uid'), '2000');
  });

  testWidgets('host, connection and phone snapshot changes drop late results, old epochs and old closures', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final phone = _Phone();
    final permission = Completer<Object?>();
    final native = ShellNative();
    final views = await _pump(tester, native: native, host: host, phone: phone);
    native.onCall = (call) {
      if (call.method == 'androidShellRequestPermission') return permission.future;
      if (call.method == 'androidShellStatus') return native.status;
      if (call.method == 'androidShellStop') return true;
      return {'ok': true};
    };
    final firstEpoch = views.settings!['viewEpoch'] as int;
    final first = Map.of(_data(tester).actions);
    expect(first.keys, containsAll(['android-shell-enable', 'android-shell-authorize', 'android-shell-stop']));

    Future<void> rejected(Map<String, FutureOr<void> Function(Object?)> actions) async {
      for (final id in const [
        'android-shell-enable',
        'android-shell-refresh',
        'android-shell-backend-adb',
        'android-shell-authorize',
        'android-shell-stop',
      ]) {
        await actions[id]?.call(true);
      }
      await _settle(tester);
      expect(find.byType(RiskNoticeSheet), findsNothing);
      expect(find.byType(AlertDialog), findsNothing);
      expect(native.callsOf('androidShellRequestPermission'), hasLength(1));
      expect(native.callsOf('configureAndroidShell'), isEmpty);
      expect(native.callsOf('androidShellStop'), isEmpty);
    }

    // An authorization still pending when the host changes cannot report back.
    await _row(tester, views, 'android-shell-authorize');
    expect(native.callsOf('androidShellRequestPermission'), hasLength(1));
    host.switchTo(const HostRef.ssh('lab'));
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(firstEpoch));
    permission.complete(false);
    await _settle(tester);
    expect(_has(views, 'android-shell-operation-error'), isFalse);
    expect(views.settingsRow('android-shell-authorize')['enabled'], isTrue);

    await views.settingsTap('android-shell-stop', epoch: firstEpoch);
    await views.settingsTap('android-shell-authorize', epoch: firstEpoch);
    await rejected(first);

    // Returning to the original host still rejects closures from before.
    final second = Map.of(_data(tester).actions);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await rejected(first);
    await rejected(second);

    final third = Map.of(_data(tester).actions);
    _container(tester).read(_connectionProvider.notifier).set(fakeConnection);
    await _settle(tester);
    await rejected(third);

    final fourth = Map.of(_data(tester).actions);
    final fourthEpoch = views.settings!['viewEpoch'] as int;
    phone.replace(_Phone.ready());
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(fourthEpoch));
    await views.settingsTap('android-shell-stop', epoch: fourthEpoch);
    await rejected(fourth);

    // The current snapshot still works.
    await _row(tester, views, 'android-shell-stop');
    expect(native.callsOf('androidShellStop'), hasLength(1));
  });

  testWidgets('native view failure retries in place or cancels back without a Flutter fallback', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-shell')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.byKey(const ValueKey('android-shell-enable')), findsNothing);
    expect(find.text(zh.commonCancel), findsOneWidget);

    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(views.settings!['title'], zh.androidShellTitle);
    expect(views.settingsRow('android-shell-enable')['kind'], 'toggle');

    final failed = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-shell')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 10);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-shell')), findsOneWidget);
    expect(failed.settings, isNull);
  });

  testWidgets('non-Android keeps the original Flutter page', (tester) async {
    await _pump(tester, os: 'linux');
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(AndroidShellPage), findsOneWidget);
    expect(find.byKey(const ValueKey('android-shell-enable')), findsOneWidget);
    expect(tester.widget(find.byKey(const ValueKey('android-shell-enable'))), isA<Switch>());
  });
}
