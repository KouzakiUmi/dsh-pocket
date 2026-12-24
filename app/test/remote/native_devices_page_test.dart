// Android 「已登录的设备」 renders the shared native settings page. Dart keeps
// deviceHubProvider, its poll, the sign-out dialog, the logout RPC, its
// messages and every stale-operation fence; Kotlin receives translated rows
// with positional ids only. Other platforms keep the Flutter list.
//
//   flutter test test/remote/native_devices_page_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/device_hub_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/ui/forum/forum_widgets.dart' show forumAgo;
import 'package:dsh_app/ui/remote/devices_page.dart';
import 'package:dsh_app/ui/remote/native_devices_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_app/ui/theme/semantic_colors.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

/// The logout endpoint, answered by the test; nothing else is expected.
class _Rpc extends DshRpc {
  _Rpc(super.carrier);

  final calls = <(String, Map<String, Object?>)>[];
  Future<Object?> Function(Map<String, Object?> args) answer = (args) async => _completed(args);

  @override
  Future<Object?> call(String endpoint, [Map<String, Object?> args = const {}, Duration? timeout]) {
    calls.add((endpoint, args));
    return answer(args);
  }
}

class _Client extends DshClient {
  _Client() : super(DshConnection(Uri.parse('http://127.0.0.1:9')));

  late final _scripted = _Rpc(carrier);

  @override
  _Rpc get rpc => _scripted;
}

Map<String, Object?> _completed(Map<String, Object?> args) => {
  'status': 'completed',
  'deviceId': args['deviceId'],
  'issuers': const [],
};

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

HostConnection? _initialLive;

class _Live extends Notifier<HostConnection?> {
  @override
  HostConnection? build() => _initialLive;

  void set(HostConnection? value) => state = value;
}

final _live = NotifierProvider<_Live, HostConnection?>(_Live.new);

/// The Host's directory. Each read builds a fresh snapshot, as the wire does.
class _Hub {
  int reads = 0;
  int pollMs = 10 * 60 * 1000;
  List<DeviceInfo> Function() devices = _devices;
  FutureOr<DeviceHubList?> Function()? answer;

  Future<DeviceHubList?> read() async {
    reads++;
    final custom = answer;
    if (custom != null) return custom();
    return list();
  }

  DeviceHubList list() =>
      DeviceHubList(hostId: 'host', currentDeviceId: 'secret-me-id', devices: devices(), pollIntervalMs: pollMs);
}

final _threeDaysAgo = DateTime.now().subtract(const Duration(days: 3));

/// Deliberately unsorted: the page puts this device, then online, first.
List<DeviceInfo> _devices() => [
  DeviceInfo(
    id: 'secret-firefox-id',
    kind: 'browser',
    secure: false,
    states: const [DevicePresenceState(source: 'dsh/gateway', status: 'disconnected')],
    platform: 'Linux',
    browser: const DeviceBrowserInfo(name: 'Firefox', version: '140'),
    lastLoginAt: _threeDaysAgo.millisecondsSinceEpoch,
  ),
  const DeviceInfo(
    id: 'secret-mac-id',
    kind: 'desktop',
    secure: true,
    states: [DevicePresenceState(source: 'dsh/gateway', status: 'live')],
    model: 'MacBook Pro',
    platform: 'macOS',
    platformVersion: '26',
    browser: DeviceBrowserInfo(name: 'Safari'),
  ),
  const DeviceInfo(
    id: 'secret-me-id',
    kind: 'phone',
    secure: true,
    states: [],
    model: 'Pixel 10',
    platform: 'Android',
    platformVersion: '17',
  ),
];

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  required _Hub hub,
  _Host? host,
  HostConnection? live,
  bool noLive = false,
  String os = 'android',
  bool failNative = false,
  bool pushRoute = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  usePhoneView(tester);
  _initialLive = noLive ? null : live ?? HostConnection(client: _Client(), isLocal: true);
  await tester.pumpWidget(
    testApp(
      pushRoute
          ? Builder(
              builder: (context) => Scaffold(
                body: Center(
                  child: FilledButton(
                    key: const ValueKey('open-devices'),
                    onPressed: () =>
                        Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const DevicesPage())),
                    child: const Text('open'),
                  ),
                ),
              ),
            )
          : const DevicesPage(),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWith((ref) => AsyncData<HostConnection?>(ref.watch(_live))),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_live)),
        hostNameProvider.overrideWith((ref, host) => host.isLocal ? '书房主机' : null),
        deviceHubProvider.overrideWith((ref) {
          ref.watch(readListLiveConnectionProvider);
          return hub.read();
        }),
      ],
    ),
  );
  await _settle(tester);
  return views;
}

_Client _clientOf(WidgetTester tester) => _container(tester).read(_live)!.client as _Client;

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;

Future<void> _confirm(WidgetTester tester) async {
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).devicesSignOut));
  await _settle(tester);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() {
    AppLocale.use(AppLocale.zhCN);
    SharedPreferences.setMockInitialValues({});
  });
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('native rows: title, hint, host group, order, presence, details, insecure, icons and positions', (
    tester,
  ) async {
    final views = await _pump(tester, hub: _Hub());
    final colors = DshColors.of(tester.element(find.byType(NativeSettingsPage)));

    expect(find.byType(NativeDevicesPage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(views.settings!['title'], zh.devicesTitle);
    expect(views.settings!['subtitle'], zh.devicesHint);
    expect(views.settingsGroups.single['title'], '书房主机');
    expect(views.settingsRows.map((r) => r['id']), ['devices-item-0', 'devices-item-1', 'devices-item-2']);

    // This device first, read-only: it cannot sign itself out here.
    final me = views.settingsRow('devices-item-0');
    expect(me['title'], 'Pixel 10');
    expect(me['detail'], '${zh.devicesThisDevice} · Android 17');
    expect((me['kind'], me['icon'], me['tint']), ('info', AppIcons.thisPhone.codePoint, colors.success.toARGB32()));
    expect(me.containsKey('detailColor'), isFalse);

    // Online next, with its platform and, since a model names it, its browser.
    final mac = views.settingsRow('devices-item-1');
    expect(mac['title'], 'MacBook Pro');
    expect(mac['detail'], '${zh.devicesOnline} · macOS 26 · Safari');
    expect((mac['kind'], mac['enabled']), ('action', true));
    expect((mac['icon'], mac['tint']), (AppIcons.computer.codePoint, colors.success.toARGB32()));

    // Offline, named by its browser, with when it last signed in and the
    // insecure flag in the warning colour.
    final firefox = views.settingsRow('devices-item-2');
    expect(firefox['title'], 'Firefox 140');
    expect(firefox['detail'], '${zh.devicesInsecure} · ${zh.devicesLastSignIn(forumAgo(_threeDaysAgo))} · Linux');
    expect((firefox['kind'], firefox['enabled']), ('action', true));
    expect((firefox['icon'], firefox['tint']), (AppIcons.browser.codePoint, colors.textTertiary.toARGB32()));
    expect(firefox['detailColor'], colors.warning.toARGB32());

    // No device id crosses the channel, as an id or as any field.
    expect(views.settings.toString(), isNot(contains('secret-')));
    for (final row in views.settingsRows) {
      expect(row.keys, isNot(anyOf(contains('deviceId'), contains('device'), contains('token'))));
    }
    // The Flutter list is not built beside the native one.
    expect(find.text('Pixel 10'), findsNothing);
  });

  testWidgets('another host without a name uses the generic section title', (tester) async {
    final host = _Host(HostRef.local);
    final views = await _pump(tester, hub: _Hub(), host: host);
    host.switchTo(const HostRef.ssh('lab'));
    await _settle(tester);
    expect(views.settingsGroups.single['title'], zh.commonRemoteHost);
  });

  testWidgets('loading, a host without a list, and a failed read that retries', (tester) async {
    final gate = Completer<DeviceHubList?>();
    final hub = _Hub()..answer = () => gate.future;
    final views = await _pump(tester, hub: hub);
    expect(views.settingsRows.map((r) => r['id']), ['devices-loading']);
    expect(views.settingsRow('devices-loading')['title'], zh.stateLoading);
    expect(views.settingsGroups.single['title'], '书房主机');

    gate.complete(null);
    await _settle(tester);
    final none = views.settingsRow('devices-unavailable');
    expect(
      (none['title'], none['kind'], none['icon']),
      (zh.devicesUnavailable, 'info', AppIcons.remoteHosts.codePoint),
    );

    final failing = _Hub();
    failing.answer = () => failing.reads == 1 ? throw StateError('offline') : failing.list();
    final retry = await _pump(tester, hub: failing);
    final row = retry.settingsRow('devices-retry');
    expect((row['title'], row['detail'], row['enabled']), (zh.commonRetry, zh.devicesLoadFailed, true));
    expect(row['icon'], AppIcons.offline.codePoint);
    await retry.settingsTap('devices-retry');
    await _settle(tester);
    expect(failing.reads, 2);
    expect(retry.settingsRows.map((r) => r['id']), contains('devices-item-2'));
  });

  testWidgets('sign-out asks first; cancel sends nothing, confirm signs out, folds the row and re-reads', (
    tester,
  ) async {
    final hub = _Hub();
    final views = await _pump(tester, hub: hub);
    final client = _clientOf(tester);

    await views.settingsTap('devices-item-2');
    await _settle(tester);
    expect(find.text(zh.devicesSignOutTitle('Firefox 140')), findsOneWidget);
    expect(find.text(zh.devicesSignOutBody), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(client.rpc.calls, isEmpty);
    expect(views.settingsRows, hasLength(3));

    final reads = hub.reads;
    await views.settingsTap('devices-item-2');
    await _settle(tester);
    await _confirm(tester);
    expect(client.rpc.calls, hasLength(1));
    expect(client.rpc.calls.single.$1, 'deviceHub/requestLogout');
    expect(client.rpc.calls.single.$2, {'deviceId': 'secret-firefox-id'});
    expect(find.text(zh.devicesSignedOut('Firefox 140')), findsOneWidget);
    expect(hub.reads, reads + 1);
    // The fresh read still lists it; the row stays folded until a read drops it.
    expect(views.settingsRows.map((r) => r['id']), ['devices-item-0', 'devices-item-1']);
    expect(views.settingsRow('devices-item-1')['title'], 'MacBook Pro');
  });

  testWidgets('each outcome keeps its message; only a completed one folds the row', (tester) async {
    final hub = _Hub();
    final views = await _pump(tester, hub: hub);
    final rpc = _clientOf(tester).rpc;
    final cases = <(Future<Object?> Function(Map<String, Object?>), String)>[
      (
        (args) async => {'status': 'failed', 'deviceId': args['deviceId'], 'issuers': const []},
        zh.devicesSignOutUnconfirmed('MacBook Pro'),
      ),
      ((_) async => {'status': 'rejected', 'reason': 'not-found'}, zh.devicesSignOutNotFound),
      ((_) async => {'status': 'rejected', 'reason': 'in-progress'}, zh.devicesSignOutInProgress),
      ((_) async => {'status': 'rejected', 'reason': 'plugin-kind'}, zh.devicesSignOutUnsupported),
      ((_) async => throw StateError('offline'), zh.devicesSignOutFailed),
    ];
    for (final (answer, message) in cases) {
      rpc.answer = answer;
      final reads = hub.reads;
      await views.settingsTap('devices-item-1');
      await _settle(tester);
      await _confirm(tester);
      expect(find.text(message), findsOneWidget, reason: message);
      expect(hub.reads, reads + 1, reason: 'an uncertain outcome is re-read, never guessed');
      expect(views.settingsRow('devices-item-1')['title'], 'MacBook Pro');
      expect(views.settingsRow('devices-item-1')['enabled'], isTrue);
      await tester.pump(const Duration(seconds: 5));
      await _settle(tester);
    }
    expect(rpc.calls, hasLength(cases.length));
  });

  testWidgets('a sign-out in flight is busy and refuses another; the reply frees the rows', (tester) async {
    final gate = Completer<Object?>();
    final views = await _pump(tester, hub: _Hub());
    final rpc = _clientOf(tester).rpc..answer = (_) => gate.future;
    final before = _actions(tester);

    await views.settingsTap('devices-item-1');
    await _settle(tester);
    await _confirm(tester);
    expect(rpc.calls, hasLength(1));
    final busy = views.settingsRow('devices-item-1');
    expect(busy['detail'], startsWith(zh.devicesSignOutInProgress));
    expect(busy['enabled'], isFalse);
    expect(views.settingsRow('devices-item-2')['enabled'], isFalse);

    // Neither a native tap nor a closure captured before can start another.
    await views.settingsTap('devices-item-2');
    await before['devices-item-2']!(true);
    await before['devices-item-1']!(true);
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(rpc.calls, hasLength(1));

    gate.complete({'status': 'rejected', 'reason': 'in-progress'});
    await _settle(tester);
    expect(views.settingsRow('devices-item-1')['enabled'], isTrue);
    expect(views.settingsRow('devices-item-1')['detail'], startsWith(zh.devicesOnline));
    expect(views.settingsRow('devices-item-2')['enabled'], isTrue);
  });

  testWidgets('a new list snapshot retires rows and an open dialog; a missing client cannot sign out', (tester) async {
    final hub = _Hub();
    final views = await _pump(tester, hub: hub);
    final rpc = _clientOf(tester).rpc;
    final epoch = views.settings!['viewEpoch'] as int;
    final before = _actions(tester);

    // Same devices, fresh snapshot: rows rendered for the old one are inert.
    _container(tester).invalidate(deviceHubProvider);
    await _settle(tester);
    expect(views.settings!['viewEpoch'], isNot(epoch));
    await views.settingsTap('devices-item-2', epoch: epoch);
    await before['devices-item-2']!(true);
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);

    // A device that left the list between the dialog opening and the answer.
    await views.settingsTap('devices-item-2');
    await _settle(tester);
    expect(find.byType(AlertDialog), findsOneWidget);
    hub.devices = () => _devices().where((d) => d.id != 'secret-firefox-id').toList();
    _container(tester).invalidate(deviceHubProvider);
    await _settle(tester);
    await _confirm(tester);
    expect(rpc.calls, isEmpty);
    expect(find.byType(SnackBar), findsNothing);

    // Without a live client the list stays visible but nothing signs out.
    hub.devices = _devices;
    final offline = await _pump(tester, hub: hub, noLive: true);
    expect(offline.settingsRow('devices-item-1')['enabled'], isFalse);
    expect(offline.settingsRow('devices-item-2')['enabled'], isFalse);
    await offline.settingsTap('devices-item-1');
    await _actions(tester)['devices-item-1']?.call(true);
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
  });

  testWidgets('a host switch, even back to the same host, retires rows and an open dialog', (tester) async {
    final host = _Host(HostRef.local);
    final views = await _pump(tester, hub: _Hub(), host: host);
    final rpc = _clientOf(tester).rpc;
    final before = _actions(tester);
    final epoch = views.settings!['viewEpoch'] as int;

    host.switchTo(const HostRef.ssh('lab'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await views.settingsTap('devices-item-2', epoch: epoch);
    await before['devices-item-2']!(true);
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);

    await views.settingsTap('devices-item-2');
    await _settle(tester);
    expect(find.byType(AlertDialog), findsOneWidget);
    host.switchTo(const HostRef.ssh('lab'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await _confirm(tester);
    expect(rpc.calls, isEmpty);
    expect(find.byType(SnackBar), findsNothing);
  });

  testWidgets('a reply for a replaced connection shows nothing and does not fold the new list', (tester) async {
    final gate = Completer<Object?>();
    final hub = _Hub();
    final views = await _pump(tester, hub: hub);
    final oldRpc = _clientOf(tester).rpc..answer = (_) => gate.future;

    await views.settingsTap('devices-item-2');
    await _settle(tester);
    await _confirm(tester);
    expect(oldRpc.calls, hasLength(1));
    expect(views.settingsRow('devices-item-2')['enabled'], isFalse);

    // The client is replaced while the old request is still out.
    final replacement = HostConnection(client: _Client(), isLocal: true);
    _container(tester).read(_live.notifier).set(replacement);
    await _settle(tester);
    expect(views.settingsRow('devices-item-2')['enabled'], isTrue, reason: 'busy belonged to the old client');
    final reads = hub.reads;

    gate.complete({'status': 'completed', 'deviceId': 'secret-firefox-id', 'issuers': const []});
    await _settle(tester);
    expect(find.text(zh.devicesSignedOut('Firefox 140')), findsNothing);
    expect(find.byType(SnackBar), findsNothing);
    expect(hub.reads, reads);
    expect(views.settingsRows.map((r) => r['id']), contains('devices-item-2'));
    expect((replacement.client as _Client).rpc.calls, isEmpty);

    // An open dialog from before a connection change cannot sign out either.
    await views.settingsTap('devices-item-2');
    await _settle(tester);
    expect(find.byType(AlertDialog), findsOneWidget);
    _container(tester).read(_live.notifier).set(HostConnection(client: replacement.client, isLocal: true));
    await _settle(tester);
    await _confirm(tester);
    expect((replacement.client as _Client).rpc.calls, isEmpty);
  });

  testWidgets('a covered page does not act or poll; it catches up when shown again', (tester) async {
    final hub = _Hub()..pollMs = 100;
    final views = await _pump(tester, hub: hub);
    final rpc = _clientOf(tester).rpc;
    expect(hub.reads, 1);

    // The Host's interval is clamped to at least five seconds.
    await tester.pump(const Duration(milliseconds: 4000));
    expect(hub.reads, 1);
    await tester.pump(const Duration(milliseconds: 1500));
    await _settle(tester, 4);
    expect(hub.reads, 2);

    final before = _actions(tester);
    final navigator = Navigator.of(tester.element(find.byType(NativeSettingsPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover')))));
    await _settle(tester);
    await before['devices-item-2']!(true);
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(rpc.calls, isEmpty);

    final covered = hub.reads;
    await tester.pump(const Duration(seconds: 6));
    await _settle(tester, 4);
    expect(hub.reads, covered, reason: 'no poll while another page covers this one');

    navigator.pop();
    await _settle(tester);
    expect(hub.reads, covered + 1, reason: 'the missed poll runs once on return');
    expect(views.settingsRow('devices-item-2')['enabled'], isTrue);

    // Leaving the page stops the poll.
    await tester.pumpWidget(const SizedBox.shrink());
    final left = hub.reads;
    await tester.pump(const Duration(seconds: 12));
    expect(hub.reads, left);
  });

  testWidgets('native view failure retries in place without a Flutter fallback', (tester) async {
    final views = await _pump(tester, hub: _Hub(), failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-devices')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text('Pixel 10'), findsNothing);

    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(views.settings!['title'], zh.devicesTitle);
  });

  testWidgets('native view failure offers a working cancel button on a pushed route', (tester) async {
    await _pump(tester, hub: _Hub(), failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-devices')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);

    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 10);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-devices')), findsOneWidget);
  });

  testWidgets('another OS keeps the Flutter list', (tester) async {
    final views = await _pump(tester, hub: _Hub(), os: 'ios');
    expect(views.settings, isNull);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(NativeDevicesPage), findsNothing);
    expect(find.text(zh.devicesTitle), findsWidgets);
    expect(find.text('Pixel 10'), findsOneWidget);
    expect(find.text(zh.devicesSignOutShort), findsNWidgets(2));
    expect(find.text(zh.devicesInsecure), findsOneWidget);
  });
}
