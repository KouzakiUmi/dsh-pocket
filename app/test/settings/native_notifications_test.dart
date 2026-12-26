import 'package:dsh_app/notify/notify_channel.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/notify_state.dart' show notifyChannelProvider, notifyPrefsProvider;
import 'package:dsh_app/ui/settings/index/spot_anchor.dart' show SpotFocus;
import 'package:dsh_app/ui/settings/index/spots.dart' show Spots;
import 'package:dsh_app/ui/settings/notification_settings.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsSwitchTile;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../notify/support.dart' show FakeNotifyChannel;
import '../shell/golden_harness.dart';

class _TestNotifyChannel extends FakeNotifyChannel {
  _TestNotifyChannel({
    super.system,
    this.liveState = const LiveSystemStatus(supported: true, allowed: true, settings: true, backend: 'android16'),
  });

  final LiveSystemStatus liveState;
  int openedLiveSettings = 0;

  @override
  Future<LiveSystemStatus> liveStatus({bool fresh = false}) async => liveState;

  @override
  Future<bool> openLiveSettings() async {
    openedLiveSettings++;
    return true;
  }
}

void main() {
  late Map model;
  late MethodChannel channel;
  late bool failRender;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    failRender = false;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/settings_page');
      final created = channel = MethodChannel("dsh/native/settings_page/${args['id']}");
      messenger.setMockMethodCallHandler(created, (call) async {
        expect(call.method, 'render');
        if (failRender) throw PlatformException(code: 'render_failed');
        model = call.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(created, null));
      return 700 + (args['id'] as int);
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  });

  List<Map> rows() => [
    for (final group in model['groups'] as List)
      for (final row in group['rows'] as List) row as Map,
  ];

  Map rowById(String id) => rows().firstWhere((r) => r['id'] == id);

  bool hasRow(String id) => rows().any((r) => r['id'] == id);

  Future<void> emit(WidgetTester tester, String method, Map args, {bool pump = true}) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    if (pump) await tester.pumpAndSettle();
  }

  testWidgets('Android renders all notify spots and links master switch to children and test row', (tester) async {
    usePhoneSurface(tester);
    final notify = _TestNotifyChannel();
    await tester.pumpWidget(
      goldenApp(
        home: const NotificationSettingsPage(),
        brightness: Brightness.dark,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          notifyChannelProvider.overrideWithValue(notify),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    final spots = [
      Spots.notifyEnabled,
      Spots.notifyDone,
      Spots.notifyFailed,
      Spots.notifyApproval,
      Spots.notifyQuestion,
      Spots.notifyLive,
      Spots.notifySystem,
    ];
    for (final spot in spots) {
      final row = rowById(spot.id);
      expect(row['spot'], spot.id);
      expect(row['enabled'], isTrue);
    }
    expect(rowById('notify-test')['enabled'], isTrue);
    expect(hasRow('notify-blocked'), isFalse);
    expect(hasRow('live-blocked'), isFalse);

    final container = ProviderScope.containerOf(tester.element(find.byType(NotificationSettingsPage)));
    final epoch = model['viewEpoch'] as int;

    // Turning off master switch disables child alert switches, live switch, and test row.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyEnabled.id, 'value': false}, pump: false);
    // The old native frame may still expose both actions.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyDone.id, 'value': false}, pump: false);
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'notify-test', 'value': true});
    expect(container.read(notifyPrefsProvider).done, isTrue);
    expect(notify.shown, isEmpty);
    expect(container.read(notifyPrefsProvider).enabled, isFalse);
    expect(rowById(Spots.notifyEnabled.id)['enabled'], isTrue);
    expect(rowById(Spots.notifySystem.id)['enabled'], isTrue);
    for (final id in [
      Spots.notifyDone.id,
      Spots.notifyFailed.id,
      Spots.notifyApproval.id,
      Spots.notifyQuestion.id,
      Spots.notifyLive.id,
      'notify-test',
    ]) {
      expect(rowById(id)['enabled'], isFalse, reason: '$id should be disabled when master switch is off');
    }

    // Disabled rows must not change preferences or send test notifications.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyDone.id, 'value': false});
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyLive.id, 'value': false});
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'notify-test', 'value': true});
    expect(container.read(notifyPrefsProvider).done, isTrue);
    expect(container.read(notifyPrefsProvider).live, isTrue);
    expect(notify.shown, isEmpty);

    // Re-enabling master switch re-enables children and allows test notification + child toggles.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyEnabled.id, 'value': true});
    expect(rowById(Spots.notifyDone.id)['enabled'], isTrue);
    expect(rowById(Spots.notifyLive.id)['enabled'], isTrue);
    expect(rowById('notify-test')['enabled'], isTrue);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyDone.id, 'value': false});
    expect(container.read(notifyPrefsProvider).done, isFalse);
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'notify-test', 'value': true});
    expect(notify.shown, hasLength(1));
    expect(notify.shown.single.kind, 'test');
  });

  testWidgets('Android system blocked, channel blocked, and live blocked rows open system settings', (tester) async {
    usePhoneSurface(tester);
    final notify = _TestNotifyChannel(
      system: const NotifySystemStatus(enabled: false),
      liveState: const LiveSystemStatus(supported: true, allowed: false, settings: true, backend: 'android16'),
    );
    await tester.pumpWidget(
      goldenApp(
        home: const NotificationSettingsPage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          notifyChannelProvider.overrideWithValue(notify),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(rowById('notify-blocked')['enabled'], isTrue);
    expect(rowById('live-blocked')['enabled'], isTrue);
    final epoch = model['viewEpoch'] as int;

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'notify-blocked', 'value': true});
    expect(notify.openedSettings, [null]);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': 'live-blocked', 'value': true});
    expect(notify.openedLiveSettings, 1);

    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifySystem.id, 'value': true});
    expect(notify.openedSettings, [null, null]);

    // Turning off master switch hides both warning rows.
    await emit(tester, 'row', {'viewEpoch': epoch, 'id': Spots.notifyEnabled.id, 'value': false});
    expect(hasRow('notify-blocked'), isFalse);
    expect(hasRow('live-blocked'), isFalse);
  });

  testWidgets('Android attention channel blocked opens attention settings channel', (tester) async {
    usePhoneSurface(tester);
    final notify = _TestNotifyChannel(system: const NotifySystemStatus(enabled: true, attention: false));
    await tester.pumpWidget(
      goldenApp(
        home: const NotificationSettingsPage(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          notifyChannelProvider.overrideWithValue(notify),
        ],
      ),
    );
    await tester.pumpAndSettle();

    expect(rowById('notify-blocked')['enabled'], isTrue);
    expect(hasRow('live-blocked'), isFalse);
    await emit(tester, 'row', {'viewEpoch': model['viewEpoch'], 'id': 'notify-blocked', 'value': true});
    expect(notify.openedSettings, ['attention']);
  });

  testWidgets('Android forwards search target and ignores stale events across retry, cover, and back', (tester) async {
    usePhoneSurface(tester);
    final notify = _TestNotifyChannel();
    failRender = true;
    await tester.pumpWidget(
      goldenApp(
        home: const Scaffold(),
        brightness: Brightness.light,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          notifyChannelProvider.overrideWithValue(notify),
        ],
      ),
    );
    final nav = tester.state<NavigatorState>(find.byType(Navigator));
    nav.push(
      MaterialPageRoute<void>(
        builder: (_) => SpotFocus(target: Spots.notifyApproval.id, child: const NotificationSettingsPage()),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    final retry = find.byKey(const ValueKey('native-settings-page-retry'));
    expect(retry, findsOneWidget);

    failRender = false;
    await tester.tap(retry);
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    expect(model['target'], Spots.notifyApproval.id);
    final retryEpoch = model['viewEpoch'] as int;
    expect(retryEpoch, greaterThan(1));

    // Stale event from before retry is ignored.
    await emit(tester, 'row', {'viewEpoch': retryEpoch - 1, 'id': 'notify-test', 'value': true});
    expect(notify.shown, isEmpty);

    // Covered route ignores events and increments epoch on return.
    nav.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
    await tester.pumpAndSettle();
    await emit(tester, 'row', {'viewEpoch': retryEpoch, 'id': 'notify-test', 'value': true});
    await emit(tester, 'back', {'viewEpoch': retryEpoch});
    expect(notify.shown, isEmpty);
    expect(find.text('cover'), findsOneWidget);

    nav.pop();
    await tester.pumpAndSettle();
    final resumedEpoch = model['viewEpoch'] as int;
    expect(resumedEpoch, greaterThan(retryEpoch));

    await emit(tester, 'row', {'viewEpoch': retryEpoch, 'id': 'notify-test', 'value': true});
    await emit(tester, 'back', {'viewEpoch': 0});
    expect(notify.shown, isEmpty);
    expect(nav.canPop(), isTrue);

    await emit(tester, 'row', {'viewEpoch': resumedEpoch, 'id': 'notify-test', 'value': true});
    expect(notify.shown, hasLength(1));

    await emit(tester, 'back', {'viewEpoch': resumedEpoch});
    expect(nav.canPop(), isFalse);
  });

  for (final os in ['ios', 'ohos']) {
    testWidgets('$os keeps the Flutter notification settings page', (tester) async {
      usePhoneSurface(tester);
      final notify = _TestNotifyChannel();
      await tester.pumpWidget(
        goldenApp(
          home: const NotificationSettingsPage(),
          brightness: Brightness.light,
          overrides: [operatingSystemProvider.overrideWithValue(os), notifyChannelProvider.overrideWithValue(notify)],
        ),
      );
      await tester.pumpAndSettle();
      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(SettingsSwitchTile), findsWidgets);
    });
  }
}
