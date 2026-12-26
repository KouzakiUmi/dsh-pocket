// Android 不打扰模式 uses the shared native settings page. Dart keeps the
// phoneProvider status, every PhoneController call, busy/error, the root risk
// notice, the ADB pairing/connection dialogs, the background preview dialog and
// stale-callback ownership. Non-Android keeps the original Flutter page.

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/common/risk_notice.dart';
import 'package:dsh_app/ui/phone/background_preview.dart';
import 'package:dsh_app/ui/phone/dnd_mode_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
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
                    key: const ValueKey('open-dnd'),
                    onPressed: () =>
                        Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const PhoneDndPage())),
                    child: const Text('open'),
                  ),
                ),
              ),
            )
          : const PhoneDndPage(),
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

/// Calls that would pick a channel, ask for a permission or start su.
const _acting = {'setBackgroundMode', 'prepareRoot', 'requestShizukuPermission', 'grantSecureSettings'};

Iterable<String> _actingCalls(FakePhoneNative native) => native.methods.where(_acting.contains);

List<Object?> _ids(NativePageViews views) => [for (final row in views.settingsRows) row['id']];

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions);

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, {Object? value = true}) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

/// Emits a row tap without the long settle used by ordinary assertions, so a
/// transient success notice is still visible when the test checks it.
Future<void> _tapNotice(WidgetTester tester, NativePageViews views, String id) async {
  final channel = views.settingsChannel!;
  await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': id, 'value': true}),
    ),
    (_) {},
  );
  await tester.pump();
  await tester.pump();
}

Map<String, Object?> _readyShizuku() =>
    privilegedStatus(recommended: 'shizuku', shizukuApp: true, provider: 'shizuku', running: true, granted: true);

/// [status] from a native module that also reports background capacity.
Map<String, Object?> _withCapacity(Map<String, Object?> status, {int configured = 1, String? reason}) => {
  ...status,
  'parallelLimit': 1,
  'taskProtocol': 1,
  'tasks': [
    {'id': 8, 'active': true, 'backgroundSlot': true},
  ],
  'background': {
    ...(status['background'] as Map).cast<String, Object?>(),
    'parallelism': {
      'v': 1,
      'configuredLimit': configured,
      'effectiveLimit': configured,
      'heldSlots': 0,
      'reason': reason,
    },
    'viewport': {'v': 1, 'preset': 'portrait'},
  },
};

/// Two background holders, the selected MAIN task and an ended one.
Map<String, Object?> _previewStatus({bool modern = true}) {
  final base = phoneStatus(mode: 'adb', backgroundReady: true, taskActive: true, taskId: 7);
  return {
    ...base,
    'taskProtocol': 1,
    'selectedTaskId': 9,
    'tasks': [
      {'id': 7, 'active': true, if (modern) 'backgroundSlot': true, 'app': 'First'},
      {'id': 8, 'active': true, if (modern) 'backgroundSlot': true, 'app': 'Second'},
      {'id': 9, 'active': true, if (modern) 'backgroundSlot': false, 'app': 'Main'},
      {'id': 10, 'active': false, if (modern) 'backgroundSlot': true},
    ],
    'background': {
      ...(base['background'] as Map),
      'preview': {'v': 1, 'enabled': true},
      if (modern) 'parallelism': {'v': 1, 'configuredLimit': 3, 'effectiveLimit': 3, 'heldSlots': 3, 'reason': null},
    },
  };
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('a first visit lists the common channels and folds; unfolding never acts', (tester) async {
    final native = FakePhoneNative(status: privilegedStatus());
    final views = await _pump(tester, native: native);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.phoneDndTitle);
    expect(views.settings!['subtitle'], zh.phoneDndSubtitle);
    expect(_ids(views), ['dnd-channel-shizuku', 'dnd-channel-adb', 'dnd-fold-more-channels', 'dnd-fold-options']);
    expect(views.settingsGroups.first['id'], 'dnd-choices');
    expect(views.settingsGroups.first['title'], zh.phoneDndChannels);
    final shizuku = views.settingsRow('dnd-channel-shizuku');
    expect(shizuku['kind'], 'action');
    expect(shizuku['title'], 'Shizuku');
    expect(shizuku.containsKey('detail'), isFalse);
    expect(shizuku['icon'], AppIcons.expand.codePoint);
    expect(views.settingsRow('dnd-channel-adb')['title'], zh.phoneDndDirectAdb);
    expect(native.methods, ['status', 'getPolicies', 'actionLog']);

    await _tap(tester, views, 'dnd-fold-more-channels');
    expect(views.settingsRow('dnd-fold-more-channels')['icon'], AppIcons.collapse.codePoint);
    expect(_ids(views), containsAllInOrder(['dnd-channel-sui', 'dnd-channel-root']));

    await _tap(tester, views, 'dnd-channel-root');
    final root = views.settingsRow('dnd-channel-root');
    expect(root['detail'], zh.phonePrivilegedRootUnchecked);
    expect(root['detailColor'], isA<int>());
    expect(views.settingsRow('dnd-root-for')['title'], zh.phoneDndRootFor);
    expect(views.settingsRow('dnd-root-next')['title'], zh.phonePrivilegedRootDescription);
    expect(views.settingsRow('dnd-root-use')['title'], zh.phoneDndEnableWith('root'));
    expect(views.settingsRow('dnd-root-use')['enabled'], isTrue);

    await _tap(tester, views, 'dnd-fold-options');
    expect(views.settingsGroups.map((group) => group['id']), contains('dnd-requirements'));
    expect(views.settingsGroups.singleWhere((g) => g['id'] == 'dnd-requirements')['title'], zh.phoneDndRequirements);
    expect(views.settingsRow('dnd-requirement-unlocked')['title'], zh.phoneDndKeepUnlocked);
    expect(views.settingsRow('dnd-requirement-reactivate')['title'], zh.phoneDndReactivate);
    expect(views.settingsRow('dnd-requirement-debugging')['title'], zh.phoneDndKeepDebugging);
    expect(_ids(views), isNot(contains('dnd-keep')));

    // Tapping the open row folds it again; still nothing picked.
    await _tap(tester, views, 'dnd-channel-root');
    expect(_ids(views), isNot(contains('dnd-root-use')));
    expect(_actingCalls(native), isEmpty);
  });

  testWidgets('android-unsupported phones say so first', (tester) async {
    final views = await _pump(tester, native: FakePhoneNative(status: privilegedStatus(androidOk: false)));
    expect(views.settingsGroups.first['id'], 'dnd-unsupported-group');
    final row = views.settingsRow('dnd-unsupported');
    expect(row['title'], zh.phoneDndUnsupported);
    expect(row['icon'], AppIcons.warning.codePoint);
  });

  testWidgets('root is picked only after its risk notice; cancelling picks nothing', (tester) async {
    final native = FakePhoneNative(status: privilegedStatus());
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'dnd-fold-more-channels');
    await _tap(tester, views, 'dnd-channel-root');

    await _tap(tester, views, 'dnd-root-use');
    expect(find.byType(RiskNoticeSheet), findsOneWidget);
    await tester.tap(find.descendant(of: find.byType(SheetHeader), matching: find.byType(SheetIconButton)));
    await _settle(tester);
    expect(find.byType(RiskNoticeSheet), findsNothing);
    expect(_actingCalls(native), isEmpty);

    await _tap(tester, views, 'dnd-root-use');
    expect(_actingCalls(native), isEmpty);
    await tester.tap(find.byKey(const ValueKey('risk-confirm')));
    await _settle(tester, 10);
    expect(native.callsOf('setBackgroundMode').single.arguments, {'mode': 'root'});
    expect(native.callsOf('prepareRoot'), isEmpty);
    expect(find.text(zh.phoneDndEnabled), findsOneWidget);
    final using = views.settingsRow('dnd-using');
    expect(using['title'], zh.phoneDndUsing(PhonePrivilegedMode.root.label(zh)));
    expect(using['detail'], zh.phoneReady);
    expect(using['icon'], AppIcons.dndMode.codePoint);
  });

  testWidgets('a risk confirmation cannot dispatch after status becomes unavailable or the host changes', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative(status: {...privilegedStatus(), 'statusRevision': 1});
    final views = await _pump(tester, native: native, host: host);
    await _tap(tester, views, 'dnd-fold-more-channels');
    await _tap(tester, views, 'dnd-channel-root');

    await _tap(tester, views, 'dnd-root-use');
    expect(find.byType(RiskNoticeSheet), findsOneWidget);
    native.onStatus = () async => throw PlatformException(code: 'offline');
    expect(await _container(tester).read(phoneProvider.notifier).refreshStatus(), isFalse);
    await tester.tap(find.byKey(const ValueKey('risk-silence')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('risk-confirm')));
    await _settle(tester, 10);
    expect(_actingCalls(native), isEmpty);

    native.onStatus = null;
    native.push({...privilegedStatus(), 'statusRevision': 2});
    await _settle(tester);
    await _tap(tester, views, 'dnd-root-use');
    expect(find.byType(RiskNoticeSheet), findsOneWidget);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    await tester.tap(find.byKey(const ValueKey('risk-confirm')));
    await _settle(tester, 10);
    expect(_actingCalls(native), isEmpty);
  });

  testWidgets('a ready Shizuku is used only by its button; then it is the channel in use and 关闭 turns it off', (
    tester,
  ) async {
    final native = FakePhoneNative(status: _readyShizuku());
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'dnd-channel-shizuku');
    expect(views.settingsRow('dnd-channel-shizuku')['detail'], zh.phoneDndStateUsable);
    expect(views.settingsRow('dnd-shizuku-for')['title'], zh.phoneDndShizukuFor);
    expect(views.settingsRow('dnd-shizuku-next')['title'], zh.phoneDndShizukuAllSet);
    expect(views.settingsRow('dnd-shizuku-use')['title'], zh.phoneDndEnableWith('shizuku'));
    expect(_actingCalls(native), isEmpty);

    await _tapNotice(tester, views, 'dnd-shizuku-use');
    expect(native.callsOf('setBackgroundMode').single.arguments, {'mode': 'shizuku'});
    expect(find.text(zh.phoneDndEnabled), findsOneWidget);
    await _settle(tester);
    expect(views.settingsRow('dnd-using')['title'], zh.phoneDndUsing('Shizuku'));
    expect(views.settingsGroups.singleWhere((g) => g['id'] == 'dnd-current')['title'], zh.phoneDndChannels);
    // Folded back once it works; the others wait under 更换连接方式.
    expect(_ids(views), isNot(contains('dnd-shizuku-next')));
    expect(_ids(views), isNot(contains('dnd-channel-adb')));
    expect(views.settingsRow('dnd-fold-channels')['title'], zh.phoneDndChangeChannel);
    await _tap(tester, views, 'dnd-fold-channels');
    expect(_ids(views), contains('dnd-channel-adb'));
    expect(views.settingsGroups.singleWhere((g) => g['id'] == 'dnd-choices')['title'], '');

    native.calls.clear();
    await _tapNotice(tester, views, 'dnd-close');
    expect(native.callsOf('setBackgroundMode').single.arguments, {'mode': 'off'});
    expect(find.text(zh.phoneDndDisabled), findsOneWidget);
    await _settle(tester);
    expect(_ids(views), isNot(contains('dnd-using')));
  });

  testWidgets('switching from a working channel names the switch', (tester) async {
    final views = await _pump(
      tester,
      native: FakePhoneNative(
        status: privilegedStatus(
          mode: 'adb',
          ready: true,
          provider: 'sui',
          running: true,
          granted: true,
          wirelessDebugging: true,
          paired: true,
          adbConnected: true,
        ),
      ),
    );
    await _tap(tester, views, 'dnd-fold-channels');
    await _tap(tester, views, 'dnd-fold-more-channels');
    await _tap(tester, views, 'dnd-channel-sui');
    expect(views.settingsRow('dnd-sui-use')['title'], zh.phoneDndSwitchTo('sui'));
    expect(views.settingsRow('dnd-sui-use')['enabled'], isTrue);
  });

  testWidgets('Sui asks through its own dialog; a refused grant shows the Sui failure', (tester) async {
    final native = FakePhoneNative(
      status: privilegedStatus(recommended: 'sui', provider: 'sui', shizukuApp: true, running: true),
    );
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'dnd-channel-shizuku');
    expect(views.settingsRow('dnd-shizuku-next')['title'], zh.phoneDndShizukuViaSui);
    expect(_ids(views), isNot(contains('dnd-shizuku-use')));

    await _tap(tester, views, 'dnd-fold-more-channels');
    await _tap(tester, views, 'dnd-channel-sui');
    expect(views.settingsRow('dnd-sui-next')['title'], zh.phonePrivilegedSuiDescription);
    expect(views.settingsRow('dnd-sui-grant')['title'], zh.phoneDndGrantShizuku);
    await _tap(tester, views, 'dnd-sui-grant');
    expect(native.callsOf('requestShizukuPermission').single.arguments, {'provider': 'sui'});
    expect(native.callsOf('setBackgroundMode'), isEmpty);
    expect(_ids(views), isNot(contains('dnd-error')));

    native.grantPermission = false;
    await _tap(tester, views, 'dnd-sui-grant');
    expect(native.callsOf('requestShizukuPermission'), hasLength(2));
    expect(views.settingsRow('dnd-error')['title'], zh.phoneDndSuiPermissionFailed);
    expect(native.callsOf('setBackgroundMode'), isEmpty);
  });

  testWidgets('missing Shizuku offers its site; a refused Shizuku grant shows the Shizuku failure', (tester) async {
    final native = FakePhoneNative(status: privilegedStatus());
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'dnd-channel-shizuku');
    expect(views.settingsRow('dnd-channel-shizuku')['detail'], zh.phoneDndStateNotInstalled);
    expect(views.settingsRow('dnd-shizuku-next')['title'], zh.phoneDndInstallShizuku);
    expect(views.settingsRow('dnd-shizuku-site')['title'], zh.phoneDndOpenShizukuSite);
    expect(views.settingsRow('dnd-shizuku-site')['icon'], AppIcons.openExternal.codePoint);

    native.push(privilegedStatus(shizukuApp: true, provider: 'shizuku', running: true));
    await _settle(tester);
    expect(views.settingsRow('dnd-shizuku-next')['title'], zh.phoneDndGrantShizukuHint);
    native.grantPermission = false;
    await _tap(tester, views, 'dnd-shizuku-grant');
    expect(native.callsOf('requestShizukuPermission').single.arguments, {'provider': 'shizuku'});
    expect(views.settingsRow('dnd-error')['title'], zh.phoneDndShizukuPermissionFailed);
  });

  testWidgets('a failing channel shows its own reason once and stays picked', (tester) async {
    const reason = 'root 通道已断开，请重新选择以连接';
    final native = FakePhoneNative(
      status: privilegedStatus(
        mode: 'root',
        reason: reason,
        root: {'checked': true, 'available': true, 'reasonCode': 'rootDisconnected'},
        provider: 'shizuku',
        shizukuApp: true,
        running: true,
        granted: true,
      ),
    );
    final views = await _pump(tester, native: native);
    expect(views.settingsRow('dnd-using')['title'], zh.phoneDndUsing('Root'));
    expect(views.settingsRow('dnd-using')['detail'], '');
    expect(views.settingsRow('dnd-reason')['title'], reason);
    expect(views.settingsRow('dnd-reason')['icon'], AppIcons.warning.codePoint);
    // Unfolded on its own to the one fix, which is asked for, not taken.
    expect(views.settingsRow('dnd-channel-root')['detail'], zh.phoneDndStateNotReady);
    expect(views.settingsRow('dnd-root-use')['title'], zh.phoneDndRootRetry);
    expect(_ids(views), isNot(contains('dnd-channel-shizuku')));
    expect(_actingCalls(native), isEmpty);

    native.results['setBackgroundMode'] = {'ok': false, 'reason': reason};
    await _tap(tester, views, 'dnd-root-use');
    await tester.tap(find.byKey(const ValueKey('risk-silence')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('risk-confirm')));
    await _settle(tester, 10);
    expect(native.callsOf('setBackgroundMode').single.arguments, {'mode': 'root'});
    // The same reason is not repeated as an error.
    expect(_ids(views), isNot(contains('dnd-error')));
    expect(views.settingsRow('dnd-reason')['title'], reason);

    native.results['setBackgroundMode'] = {'ok': false, 'reason': 'root 管理器拒绝了授权'};
    await _tap(tester, views, 'dnd-root-use');
    await tester.tap(find.byKey(const ValueKey('risk-confirm')));
    await _settle(tester, 10);
    expect(views.settingsRow('dnd-error')['title'], 'root 管理器拒绝了授权');
  });

  testWidgets('waiting for the root manager is not a failure, and 关闭 works while another write is busy', (
    tester,
  ) async {
    final gate = Completer<Map<String, Object?>>();
    final native = FakePhoneNative(
      status: _withCapacity(
        privilegedStatus(mode: 'root', reason: '正在等待 root 授权', root: {'checked': true, 'starting': true}),
      ),
    )..onSetBackgroundParallelLimit = (_) => gate.future;
    final views = await _pump(tester, native: native);
    expect(views.settingsRow('dnd-using')['detail'], '正在等待 root 授权');
    expect(_ids(views), isNot(contains('dnd-reason')));
    expect(views.settingsRow('dnd-channel-root')['detail'], zh.phoneDndStateWaiting);
    expect(views.settingsRow('dnd-root-next')['title'], zh.phoneDndRootWaiting);
    expect(_ids(views), isNot(contains('dnd-root-use')));

    await _tap(tester, views, 'dnd-fold-options');
    final before = _actions(tester);
    await _tap(tester, views, 'dnd-parallel-limit-2');
    expect(native.callsOf('setBackgroundParallelLimit').single.arguments, {'limit': 2});
    // Busy: writes are disabled and an old captured callback is refused.
    expect(views.settingsRow('dnd-parallel-limit-3')['enabled'], isFalse);
    expect(views.settingsRow('dnd-keep')['enabled'], isFalse);
    await before['dnd-parallel-limit-3']!(true);
    await views.settingsTap('dnd-parallel-limit-3');
    await _settle(tester);
    expect(native.callsOf('setBackgroundParallelLimit'), hasLength(1));

    expect(views.settingsRow('dnd-close')['enabled'], isTrue);
    await _tap(tester, views, 'dnd-close');
    expect(native.callsOf('setBackgroundMode').single.arguments, {'mode': 'off'});

    gate.complete({'ok': true});
    await _settle(tester);
    expect(views.settingsRow('dnd-parallel-limit-3')['enabled'], isTrue);
  });

  testWidgets('保持 is the in-use channel switch; reconnect progress is shown outside the fold', (tester) async {
    final native = FakePhoneNative(
      status: privilegedStatus(mode: 'root', ready: true, root: {'checked': true, 'connected': true}),
    );
    final views = await _pump(tester, native: native);
    expect(_ids(views), isNot(contains('dnd-keep')));
    await _tap(tester, views, 'dnd-fold-options');
    final keep = views.settingsRow('dnd-keep');
    expect(keep['kind'], 'toggle');
    expect(keep['title'], zh.phoneKeepTitle('root'));
    expect(keep['detail'], zh.phoneKeepRootDescription);
    expect(keep['value'], isFalse);
    expect(keep['awaitConfirmation'], isTrue);
    expect(native.callsOf('setBackgroundKeep'), isEmpty);
    await _tap(tester, views, 'dnd-keep', value: true);
    expect(native.callsOf('setBackgroundKeep').map((c) => c.arguments), [
      {'mode': 'root', 'enabled': true},
    ]);
    expect(_actingCalls(native), isEmpty);

    final waiting = FakePhoneNative(
      status: privilegedStatus(
        mode: 'adb',
        paired: true,
        keep: {'enabled': true, 'mode': 'adb', 'phase': 'waiting', 'reasonCode': 'networkUnavailable'},
      ),
    );
    final second = await _pump(tester, native: waiting);
    final status = second.settingsRow('dnd-keep-status');
    expect(status['title'], zh.phoneKeepWaitingNetwork);
    expect(status['icon'], AppIcons.info.codePoint);
    await _tap(tester, second, 'dnd-fold-options');
    expect(second.settingsRow('dnd-keep')['value'], isTrue);
    expect(second.settingsRow('dnd-keep')['title'], zh.phoneKeepTitle('adb'));
    expect(_ids(second), isNot(contains('dnd-requirement-reactivate')));

    final failed = FakePhoneNative(
      status: privilegedStatus(
        mode: 'sui',
        reason: '特权通道未就绪',
        provider: 'sui',
        running: true,
        granted: true,
        keep: {'enabled': true, 'mode': 'sui', 'phase': 'failed', 'reasonCode': 'connectFailed'},
      ),
    );
    final third = await _pump(tester, native: failed);
    expect(third.settingsRow('dnd-keep-status')['title'], zh.phoneKeepFailed);
    expect(third.settingsRow('dnd-keep-status')['icon'], AppIcons.warning.codePoint);
    expect(third.settingsRow('dnd-reason')['title'], '特权通道未就绪');
  });

  testWidgets('ADB pairing: start, help steps and the code dialog with its validation', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative(status: privilegedStatus(wirelessDebugging: true));
    final views = await _pump(tester, native: native, host: host);
    await _tap(tester, views, 'dnd-channel-adb');
    expect(views.settingsRow('dnd-channel-adb')['detail'], zh.phoneDndStateNotPaired);
    expect(views.settingsRow('dnd-adb-for')['title'], zh.phoneDndAdbFor);
    expect(views.settingsRow('dnd-adb-next')['title'], zh.phoneDndPairNext);
    await _tapNotice(tester, views, 'dnd-adb-start-pairing');
    expect(native.callsOf('adbStartPairing'), hasLength(1));
    expect(find.text(zh.phoneDndPairingNotificationSent), findsOneWidget);
    await _settle(tester);

    expect(_ids(views), isNot(contains('dnd-adb-manual-pair')));
    await _tap(tester, views, 'dnd-fold-adb-pairing-help');
    expect(views.settingsRow('dnd-adb-step-0')['title'], '1. ${zh.phoneDndDeveloperOptionsStep}');
    expect(views.settingsRow('dnd-adb-step-4')['title'], '5. ${zh.phoneDndEnterPairingCodeStep}');
    expect(views.settingsRow('dnd-adb-manual-hint')['title'], zh.phoneDndManualEntryHint);
    expect(_ids(views), isNot(contains('dnd-adb-xiaomi')));

    // Cancelling the dialog pairs nothing.
    await _tap(tester, views, 'dnd-adb-manual-pair');
    expect(find.text(zh.phoneDndEnterCodeTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(native.callsOf('adbPair'), isEmpty);

    await _tap(tester, views, 'dnd-adb-manual-pair');
    FilledButton pair() => tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.phoneDndPair));
    await tester.enterText(find.byType(TextField).at(0), '12345');
    await tester.pump();
    expect(pair().onPressed, isNull);
    await tester.enterText(find.byType(TextField).at(0), '123456');
    await tester.enterText(find.byType(TextField).at(1), '37000');
    await tester.pump();
    expect(pair().onPressed, isNotNull);
    await tester.tap(find.widgetWithText(FilledButton, zh.phoneDndPair));
    await _settle(tester, 10);
    expect(native.callsOf('adbPair').single.arguments, {'code': '123456', 'port': 37000});
    expect(find.text(zh.phoneDndPairedConnect), findsOneWidget);

    // A dialog submitted after a host switch writes nothing.
    await _tap(tester, views, 'dnd-adb-manual-pair');
    await tester.enterText(find.byType(TextField).at(0), '654321');
    await tester.pump();
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.phoneDndPair));
    await _settle(tester, 10);
    expect(native.callsOf('adbPair'), hasLength(1));
  });

  testWidgets('ADB connect: the plain connect, its error and the port dialog', (tester) async {
    final native = FakePhoneNative(status: privilegedStatus(wirelessDebugging: true, paired: true));
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'dnd-channel-adb');
    expect(views.settingsRow('dnd-channel-adb')['detail'], zh.phoneDndPaired);
    expect(views.settingsRow('dnd-adb-next')['title'], zh.phoneDndPairedConnect);
    await _tapNotice(tester, views, 'dnd-adb-connect');
    expect(native.callsOf('adbConnect').single.arguments, isNull);
    expect(find.text(zh.phoneDndConnected), findsOneWidget);
    await _settle(tester);

    native.results['adbConnect'] = {'ok': false, 'reason': '无线调试连接失败'};
    await _tap(tester, views, 'dnd-adb-connect');
    expect(views.settingsRow('dnd-error')['title'], '无线调试连接失败');
    expect(views.settingsRow('dnd-error')['icon'], AppIcons.warning.codePoint);

    native.results.remove('adbConnect');
    await _tap(tester, views, 'dnd-fold-adb-connect-help');
    expect(views.settingsRow('dnd-adb-manual-connect')['title'], zh.phoneDndManualConnect);
    expect(views.settingsRow('dnd-adb-manual-pair')['title'], zh.phoneDndManualEntry);
    await _tap(tester, views, 'dnd-adb-manual-connect');
    FilledButton connect() => tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.phoneDndConnect));
    await tester.enterText(find.byKey(const ValueKey('adb-connect-port')), '0');
    await tester.pump();
    expect(connect().onPressed, isNull);
    await tester.enterText(find.byKey(const ValueKey('adb-connect-port')), '5555');
    await tester.pump();
    expect(connect().onPressed, isNotNull);
    await tester.tap(find.widgetWithText(FilledButton, zh.phoneDndConnect));
    await _settle(tester, 10);
    expect(native.callsOf('adbConnect').last.arguments, {'port': 5555});
    // A successful write clears the earlier error.
    expect(_ids(views), isNot(contains('dnd-error')));
  });

  testWidgets('preview: switch, active background holders only, the Flutter dialog and stale holders', (tester) async {
    final native = FakePhoneNative(status: _previewStatus());
    final views = await _pump(tester, native: native);
    final preview = views.settingsRow('dnd-preview');
    expect(preview['kind'], 'toggle');
    expect(preview['title'], zh.phonePreviewTitle);
    expect(preview['detail'], zh.phonePreviewDescription);
    expect(preview['value'], isTrue);
    expect(preview['awaitConfirmation'], isTrue);
    expect(views.settingsRow('dnd-preview-task-0')['title'], zh.phonePreviewTask('7'));
    expect(views.settingsRow('dnd-preview-task-0')['detail'], 'First');
    expect(views.settingsRow('dnd-preview-task-1')['title'], zh.phonePreviewTask('8'));
    expect(views.settingsRow('dnd-preview-task-1')['detail'], 'Second');
    expect(_ids(views), isNot(contains('dnd-preview-task-2')));
    native.calls.clear();

    // A holder retired after the build cannot open its preview.
    final stale = _actions(tester);
    final retired = _previewStatus();
    retired['tasks'] = [
      {'id': 7, 'active': true, 'backgroundSlot': true},
      {'id': 8, 'active': false, 'backgroundSlot': true},
    ];
    native.push(retired);
    await _settle(tester);
    await stale['dnd-preview-task-1']!(true);
    await _settle(tester);
    expect(find.byType(PhoneBackgroundPreviewDialog), findsNothing);
    expect(_ids(views), isNot(contains('dnd-preview-task-1')));

    native.push(_previewStatus());
    await _settle(tester);
    await _tap(tester, views, 'dnd-preview-task-1');
    expect(tester.widget<PhoneBackgroundPreviewDialog>(find.byType(PhoneBackgroundPreviewDialog)).taskId, 8);
    expect(native.methods, isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());
    await _settle(tester);
  });

  testWidgets('the preview switch writes only when tapped; an old module keeps one entry', (tester) async {
    final native = FakePhoneNative(status: _previewStatus());
    final views = await _pump(tester, native: native);
    native.calls.clear();
    await _tap(tester, views, 'dnd-preview', value: false);
    expect(native.callsOf('setBackgroundPreview').single.arguments, {'enabled': false});

    final legacy = await _pump(tester, native: FakePhoneNative(status: _previewStatus(modern: false)));
    final entries = [
      for (final id in _ids(legacy))
        if ('$id'.startsWith('dnd-preview-task-')) id,
    ];
    expect(entries, ['dnd-preview-task-0']);
    expect(legacy.settingsRow('dnd-preview-task-0')['title'], zh.phonePreviewOpen);
  });

  testWidgets('capacity and viewport radios write only an explicit new choice and show failures', (tester) async {
    final native = FakePhoneNative(status: _withCapacity(_readyShizuku()));
    final views = await _pump(tester, native: native);
    expect(_ids(views), isNot(contains('dnd-parallel-status')));
    await _tap(tester, views, 'dnd-fold-options');
    final groups = views.settingsGroups;
    expect(groups.singleWhere((g) => g['id'] == 'dnd-parallel')['title'], zh.phoneBackgroundParallelTitle);
    expect(groups.singleWhere((g) => g['id'] == 'dnd-viewport')['title'], zh.phoneViewportTitle);
    final capacity = views.settingsRow('dnd-parallel-status');
    expect(capacity['title'], zh.phoneBackgroundParallelStatus(1, 1, 0));
    expect(capacity['detail'], zh.phoneBackgroundParallelDescription);
    for (final limit in [1, 2, 3]) {
      final row = views.settingsRow('dnd-parallel-limit-$limit');
      expect(row['kind'], 'radio');
      expect(row['title'], zh.phoneBackgroundParallelChoice(limit));
      expect(row['value'], limit == 1);
      expect(row['enabled'], isTrue);
    }
    expect(_actions(tester).containsKey('dnd-parallel-limit-1'), isFalse);
    expect(views.settingsRow('dnd-viewport-description')['title'], zh.phoneViewportDescription);
    expect(views.settingsRow('dnd-viewport-portrait')['value'], isTrue);
    expect(views.settingsRow('dnd-viewport-landscape')['title'], zh.phoneViewportLandscape);
    native.calls.clear();

    await _tap(tester, views, 'dnd-parallel-limit-1');
    expect(native.callsOf('setBackgroundParallelLimit'), isEmpty);
    await _tap(tester, views, 'dnd-parallel-limit-3', value: false);
    expect(native.callsOf('setBackgroundParallelLimit'), isEmpty);
    await _tap(tester, views, 'dnd-parallel-limit-3');
    expect(native.callsOf('setBackgroundParallelLimit').single.arguments, {'limit': 3});
    expect(views.settingsRow('dnd-parallel-limit-3')['value'], isTrue);

    await _tap(tester, views, 'dnd-viewport-landscape');
    expect(native.callsOf('setBackgroundViewport').single.arguments, {'preset': 'landscape'});
    expect(views.settingsRow('dnd-viewport-landscape')['value'], isTrue);

    native.results['setBackgroundParallelLimit'] = {'ok': false, 'reason': 'Capacity save refused'};
    await _tap(tester, views, 'dnd-parallel-limit-2');
    expect(views.settingsRow('dnd-parallel-limit-3')['value'], isTrue);
    expect(views.settingsRow('dnd-error')['title'], 'Capacity save refused');
    expect(_actingCalls(native), isEmpty);

    // Unavailable status hides capacity, as on the Flutter page.
    native.onStatus = () async => throw PlatformException(code: 'offline');
    await _container(tester).read(phoneProvider.notifier).refreshStatus();
    await _settle(tester);
    expect(_ids(views), isNot(contains('dnd-parallel-status')));
  });

  testWidgets('status snapshots, host round-trips and connection changes retire old epochs and closures', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative(status: _readyShizuku());
    final views = await _pump(tester, native: native, host: host);
    await _tap(tester, views, 'dnd-channel-shizuku');
    final firstEpoch = views.settings!['viewEpoch'] as int;
    final first = _actions(tester);
    expect(first.containsKey('dnd-shizuku-use'), isTrue);

    native.push(_readyShizuku());
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(firstEpoch));
    await views.settingsTap('dnd-shizuku-use', epoch: firstEpoch);
    await first['dnd-shizuku-use']!(true);
    await first['dnd-channel-shizuku']!(true);
    await _settle(tester);
    expect(_actingCalls(native), isEmpty);
    expect(_ids(views), contains('dnd-shizuku-use'));

    native.policies = {
      ...defaultPolicies(),
      'labels': {'com.tencent.mm': 'WeChat'},
    };
    final beforePolicies = _actions(tester);
    await _container(tester).read(phoneProvider.notifier).refreshPolicies();
    await _settle(tester);
    await beforePolicies['dnd-shizuku-use']!(true);
    await _settle(tester);
    expect(_actingCalls(native), isEmpty);

    final secondEpoch = views.settings!['viewEpoch'] as int;
    final second = _actions(tester);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(secondEpoch));
    await views.settingsTap('dnd-shizuku-use', epoch: secondEpoch);
    await second['dnd-shizuku-use']!(true);
    await _settle(tester);
    expect(_actingCalls(native), isEmpty);

    host.switchTo(HostRef.local);
    await _settle(tester);
    await second['dnd-shizuku-use']!(true);
    await _settle(tester);
    expect(_actingCalls(native), isEmpty);

    final third = _actions(tester);
    final connection = fakeConnection;
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(connection);
    await _settle(tester);
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(
      HostConnection(client: connection.client, isLocal: true),
    );
    await _settle(tester);
    await third['dnd-shizuku-use']!(true);
    await _settle(tester);
    expect(_actingCalls(native), isEmpty);

    // The current row still works.
    await _tap(tester, views, 'dnd-shizuku-use');
    expect(native.callsOf('setBackgroundMode').single.arguments, {'mode': 'shizuku'});
  });

  testWidgets('a write that lands after a host switch clears busy without its error', (tester) async {
    final host = _Host(HostRef.local);
    final gate = Completer<Map<String, Object?>>();
    final native = FakePhoneNative(status: _withCapacity(_readyShizuku()))
      ..onSetBackgroundParallelLimit = (_) => gate.future;
    final views = await _pump(tester, native: native, host: host);
    await _tap(tester, views, 'dnd-fold-options');
    await _tap(tester, views, 'dnd-parallel-limit-2');
    expect(views.settingsRow('dnd-parallel-limit-3')['enabled'], isFalse);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    gate.complete({'ok': false, 'reason': 'Capacity save refused'});
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    expect(_ids(views), isNot(contains('dnd-error')));
    expect(views.settingsRow('dnd-parallel-limit-3')['enabled'], isTrue);
  });

  testWidgets('native view failure retries in place without a Flutter fallback', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-dnd')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    expect(find.byKey(const ValueKey('phone-dnd-options')), findsNothing);

    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(views.settings!['title'], zh.phoneDndTitle);
  });

  testWidgets('native view failure offers a working cancel on a pushed route', (tester) async {
    await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-dnd')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 10);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-dnd')), findsOneWidget);
  });

  testWidgets('non-Android keeps the original Flutter page and keys', (tester) async {
    await _pump(
      tester,
      os: 'ios',
      native: FakePhoneNative(status: privilegedStatus()),
    );
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('phone-dnd-options')), findsOneWidget);
    expect(find.byKey(const ValueKey('phone-dnd-more-channels')), findsOneWidget);
    expect(find.text(zh.phoneDndTitle), findsWidgets);
  });
}
