// Android 「伙伴通知」 uses the shared native settings page and action panel.
// Dart keeps status, recent apps, consent, levels, lifecycle reloads and all
// stale-callback ownership. Non-Android keeps the original Flutter page.

import 'dart:async';

import 'package:dsh_app/companion/companion_notice_channel.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/companion/companion_notices_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';
import 'companion_notice_triage_test.dart' show FakeCompanionNotices;

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Notices extends FakeCompanionNotices {
  _Notices() {
    enabled = true;
    granted = true;
    levels.clear();
  }

  final enables = <bool>[];
  final levelWrites = <(String, CompanionNoticeLevel)>[];
  final apps = <CompanionNoticeApp>[];
  int statusReads = 0;
  bool failReads = false;
  bool failWrites = false;
  Completer<void>? statusGate;
  Completer<void>? enableGate;

  @override
  Future<CompanionNoticeStatus> status() async {
    statusReads++;
    if (failReads) throw StateError('read failed');
    if (statusGate != null) await statusGate!.future;
    return super.status();
  }

  @override
  Future<List<CompanionNoticeApp>> recentApps() async {
    if (failReads) throw StateError('read failed');
    return enabled && granted ? List.of(apps) : [];
  }

  @override
  Future<CompanionNoticeStatus> setEnabled(bool value) async {
    enables.add(value);
    if (enableGate != null) await enableGate!.future;
    if (failWrites) throw StateError('write failed');
    enabled = value;
    consentEpoch++;
    return status();
  }

  @override
  Future<CompanionNoticeStatus> setLevel(String pkg, CompanionNoticeLevel level) async {
    levelWrites.add((pkg, level));
    if (failWrites) throw StateError('write failed');
    levels[pkg] = level;
    consentEpoch++;
    return status();
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  required _Notices notices,
  _Host? host,
  String os = 'android',
  bool failNative = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      const CompanionNoticesPage(),
      overrides: [
        companionNoticesProvider.overrideWithValue(notices),
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
      ],
    ),
  );
  await pumpFrames(tester);
  return views;
}

List<Map<String, Object?>> _rows(Map<String, Object?> model) => [
  for (final group in (model['groups'] as List).cast<Map>())
    for (final row in (group['rows'] as List).cast<Map>()) Map<String, Object?>.from(row),
];

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('native page renders translated status, ordered apps and display-only row ids', (tester) async {
    final notices = _Notices()
      ..received = 5
      ..said = 1
      ..levels['com.tencent.mm'] = CompanionNoticeLevel.glance
      ..levels['com.sf.activity'] = CompanionNoticeLevel.remember
      ..apps.addAll([
        (pkg: 'com.example.busy', name: 'Busy', count: 9, icon: null),
        (pkg: 'com.tencent.mobileqq', name: 'QQ', count: 1, icon: null),
        (pkg: 'com.tencent.mm', name: '微信', count: 3, icon: null),
      ]);
    final views = await _pump(tester, notices: notices);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.companionNotices);
    final groups = views.settingsGroups;
    expect(groups.firstWhere((g) => g['id'] == 'overview')['footer'], zh.companionNoticesToday(5, 1));
    expect(groups.firstWhere((g) => g['id'] == 'apps')['footer'], zh.companionNoticesFooter);
    expect(views.settingsRow('notices-switch')['value'], isTrue);
    expect(views.settingsRow('notices-switch')['detail'], zh.companionNoticesHint);

    final rows = _rows(views.settings!);
    final appRows = rows.where((row) => (row['id'] as String).startsWith('notice-app-')).toList();
    expect(appRows.map((row) => row['id']), ['notice-app-0', 'notice-app-1', 'notice-app-2', 'notice-app-3']);
    expect(appRows.map((row) => row['title']), ['微信', 'QQ', 'Busy', 'com.sf.activity']);
    expect(appRows.first['detail'], '${zh.companionNoticesAppCount(3)} · ${zh.companionNoticeLevelGlance}');
    expect(appRows.last['detail'], '${zh.companionNoticesQuiet} · ${zh.companionNoticeLevelRemember}');
    expect(views.settings!.toString(), isNot(contains('com.tencent.mm')));
  });

  testWidgets('switch, grant entry and level pick write back through Dart and refresh', (tester) async {
    final notices = _Notices()
      ..enabled = false
      ..granted = false
      ..apps.add((pkg: 'com.tencent.mm', name: '微信', count: 3, icon: null));
    final views = await _pump(tester, notices: notices);

    await views.settingsTap('notices-switch', value: true);
    await pumpFrames(tester, 8);
    expect(notices.enables, [true]);
    expect(views.settingsRow('notices-switch')['detail'], zh.companionNoticesNeedsAccess);
    expect(views.settingsRow('notices-allow')['enabled'], isTrue);
    expect(views.settingsRow('apps-empty')['title'], zh.companionNoticesAppsEmpty);

    await views.settingsTap('notices-allow');
    await pumpFrames(tester, 8);
    expect(notices.enables, [true, true]);

    notices.granted = true;
    notices.events.add(notices.epoch);
    await pumpFrames(tester, 8);
    expect(views.settingsRows.map((row) => row['id']), isNot(contains('notices-allow')));
    expect(views.settingsRow('notice-app-0')['title'], '微信');

    await views.settingsTap('notice-app-0');
    await pumpFrames(tester, 8);
    expect(views.action!['title'], '微信');
    expect(views.actionRows().map((row) => row['label']), [
      zh.companionNoticeLevelOff,
      zh.companionNoticeLevelGlance,
      zh.companionNoticeLevelRemember,
    ]);
    expect(views.actionRows().first['selected'], isTrue);
    expect(views.actionRows().first['hint'], zh.companionNoticeLevelOffHint);

    await views.actionPick(zh.companionNoticeLevelRemember);
    await pumpFrames(tester, 8);
    expect(notices.levelWrites, [('com.tencent.mm', CompanionNoticeLevel.remember)]);
    expect(views.settingsRow('notice-app-0')['detail'], contains(zh.companionNoticeLevelRemember));
  });

  testWidgets('read failure retries in place and native view failure offers retry and cancel', (tester) async {
    final notices = _Notices()..failReads = true;
    final views = await _pump(tester, notices: notices);
    expect(views.settingsRow('retry')['enabled'], isTrue);
    expect(views.settingsRow('retry')['detail'], zh.companionNoticesFailed);

    notices.failReads = false;
    await views.settingsTap('retry');
    await pumpFrames(tester, 8);
    expect(views.settingsRows.map((row) => row['id']), contains('notices-switch'));

    await tester.pumpWidget(const SizedBox.shrink());
    final failedViews = await _pump(tester, notices: notices, failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    failedViews.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await pumpFrames(tester, 8);
    expect(failedViews.settings, isNotNull);
  });

  testWidgets('busy guard coalesces repeated switch writes', (tester) async {
    final notices = _Notices()..enableGate = Completer<void>();
    final views = await _pump(tester, notices: notices);
    await views.settingsTap('notices-switch', value: false);
    await pumpFrames(tester);
    expect(views.settingsRow('notices-switch')['enabled'], isFalse);
    await views.settingsTap('notices-switch', value: false);
    await pumpFrames(tester);
    expect(notices.enables, [false]);
    notices.enableGate!.complete();
    await pumpFrames(tester, 8);
    expect(views.settingsRow('notices-switch')['enabled'], isTrue);
  });

  testWidgets('resume reloads and signals during one read merge into one follow-up read', (tester) async {
    final notices = _Notices()..statusGate = Completer<void>();
    await _pump(tester, notices: notices);
    expect(notices.statusReads, 1);

    notices.events.add(notices.epoch);
    notices.events.add(notices.epoch);
    await pumpFrames(tester);
    expect(notices.statusReads, 1);
    notices.statusGate!.complete();
    await pumpFrames(tester, 8);
    expect(notices.statusReads, 2);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await pumpFrames(tester, 8);
    expect(notices.statusReads, 3);
  });

  testWidgets('failed writes keep the mirrored state and show the existing failure notice', (tester) async {
    final notices = _Notices()..failWrites = true;
    final views = await _pump(tester, notices: notices);
    await views.settingsTap('notices-switch', value: false);
    await pumpFrames(tester, 8);
    expect(notices.enables, [false]);
    expect(views.settingsRow('notices-switch')['value'], isTrue);
    expect(find.text(zh.companionNoticesFailed), findsOneWidget);
  });

  testWidgets('host switches and rebuilt snapshots reject old epochs and captured callbacks', (tester) async {
    final host = _Host(HostRef.local);
    final notices = _Notices();
    final views = await _pump(tester, notices: notices, host: host);
    final oldEpoch = views.settings!['viewEpoch'] as int;
    final oldSwitch = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['notices-switch']!;

    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    expect(views.settings!['viewEpoch'], isNot(oldEpoch));
    await views.settingsTap('notices-switch', epoch: oldEpoch, value: false);
    await oldSwitch(false);
    await pumpFrames(tester);
    expect(notices.enables, isEmpty);

    final rebuiltEpoch = views.settings!['viewEpoch'] as int;
    final rebuiltSwitch = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['notices-switch']!;
    notices.events.add(notices.epoch);
    await pumpFrames(tester, 8);
    expect(views.settings!['viewEpoch'], isNot(rebuiltEpoch));
    await views.settingsTap('notices-switch', epoch: rebuiltEpoch, value: false);
    await rebuiltSwitch(false);
    await pumpFrames(tester);
    expect(notices.enables, isEmpty);
  });

  testWidgets('non-Android keeps the Flutter page', (tester) async {
    await _pump(tester, notices: _Notices(), os: 'ios');
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byKey(const ValueKey('notices-switch')), findsOneWidget);
  });
}
