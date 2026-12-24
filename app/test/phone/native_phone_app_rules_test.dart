// Android 「应用名单」 uses the shared native settings page and action panel.
// Dart keeps policies, grouping, risk notes, writes and the add dialog, and
// owns every stale-callback check. Non-Android keeps the original Flutter page
// (phone_pages_test.dart guards its behaviour).

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/common/list_page_row.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/common/risk_notice.dart';
import 'package:dsh_app/ui/phone/app_rules_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../shell/golden_harness.dart';
import '../support/native_page_views.dart';
import 'harness.dart';
import 'support.dart';

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

const _alipay = 'com.eg.android.AlipayGphone';
const _wechat = 'com.tencent.mm';

Future<NativePageViews> _pump(
  WidgetTester tester, {
  FakePhoneNative? native,
  bool missingNative = false,
  _Host? host,
  String os = 'android',
  bool failNative = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(390, 1600) * 2;
  addTearDown(tester.view.reset);
  if (missingNative) {
    removePhoneNative();
  } else {
    (native ?? FakePhoneNative()).install();
  }
  final runtime = PhoneTestRuntime(LocalRuntimeState(loaded: true, status: runningRuntime));
  await tester.pumpWidget(
    goldenApp(
      home: const PhoneAppRulesPage(),
      brightness: Brightness.light,
      overrides: [
        localRuntimeProvider.overrideWith(() => runtime),
        hostsProvider.overrideWith(FixedHosts.new),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
        operatingSystemProvider.overrideWithValue(os),
      ],
    ),
  );
  await settlePhone(tester);
  return views;
}

List<String> _titles(NativePageViews views, String group) => [
  for (final row in (views.settingsGroups.singleWhere((g) => g['id'] == group)['rows'] as List).cast<Map>())
    row['title'] as String,
];

NativeSettingsData _data(WidgetTester tester) =>
    tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data;

Future<void> _open(WidgetTester tester, NativePageViews views, String id) async {
  await views.settingsTap(id);
  await tester.pumpAndSettle();
  expect(find.byType(NativeActionPanel), findsOneWidget);
}

Future<void> _pick(WidgetTester tester, NativePageViews views, String label, {int? revision}) async {
  await views.actionPick(label, revision: revision);
  await tester.pumpAndSettle();
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native page renders groups, positional ids and translated display fields', (tester) async {
    final native = FakePhoneNative(
      policies: {
        'denyPackages': [_alipay, 'com.example.unlisted'],
        'confirmEveryWritePackages': [_wechat],
        'labels': {'com.example.unlisted': 'Example'},
        'defaults': {
          'denyPackages': [_alipay],
          'confirmEveryWritePackages': [_wechat, 'com.taobao.taobao'],
        },
      },
    );
    final views = await _pump(tester, native: native);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.phoneAppRulesTitle);
    expect(views.settings!['subtitle'], zh.phoneAppRulesSubtitle);
    expect(views.settingsGroups.map((g) => g['id']), [
      'app-rules-deny',
      'app-rules-confirmEachStep',
      'app-rules-normal',
      'app-rules-add-group',
    ]);
    expect(views.settingsGroups.map((g) => g['title']), [
      zh.phoneAppRuleDeny,
      zh.phoneAppRuleConfirm,
      zh.phoneAppRulesChanged,
      '',
    ]);
    expect(views.settingsGroups.last['footer'], zh.phoneSensitiveActionsNote);

    expect(_titles(views, 'app-rules-deny'), ['支付宝', 'Example']);
    expect(_titles(views, 'app-rules-confirmEachStep'), ['微信']);
    expect(_titles(views, 'app-rules-normal'), ['淘宝']);
    expect(views.settingsRow('app-rule-deny-0')['detail'], _alipay);
    expect(
      views.settingsRow('app-rule-deny-1')['detail'],
      'com.example.unlisted · ${zh.phoneAppRuleDefault(zh.phoneAppRuleNormal)}',
    );
    expect(views.settingsRow('app-rule-confirmEachStep-0')['detail'], _wechat);
    expect(
      views.settingsRow('app-rule-normal-0')['detail'],
      'com.taobao.taobao · ${zh.phoneAppRuleDefault(zh.phoneAppRuleConfirm)}',
    );

    final deny = views.settingsRow('app-rule-deny-0');
    expect(deny['kind'], 'action');
    expect(deny['enabled'], isTrue);
    expect(deny['icon'], AppIcons.blocked.codePoint);
    expect(deny['tint'], isA<int>());
    expect(views.settingsRow('app-rule-confirmEachStep-0')['icon'], AppIcons.askFirst.codePoint);
    expect(views.settingsRow('app-rule-confirmEachStep-0').containsKey('tint'), isFalse);
    expect(views.settingsRow('app-rule-normal-0')['icon'], AppIcons.allowed.codePoint);

    final add = views.settingsRow('app-rules-add');
    expect(add['title'], zh.phoneAppRulesAdd);
    expect(add['detail'], zh.phoneAppRulesAddHint);
    expect(add['enabled'], isTrue);
    expect(add['icon'], AppIcons.add.codePoint);

    // Package names only ride in the visible subtitle, never as an id or any other field.
    final scrubbed = [
      for (final row in views.settingsRows) {...row}..remove('detail'),
      for (final group in views.settingsGroups) {...group}..remove('rows'),
    ].toString();
    for (final package in [_alipay, _wechat, 'com.example.unlisted', 'com.taobao.taobao']) {
      expect(scrubbed, isNot(contains(package)));
      expect(_data(tester).actions.keys.join(','), isNot(contains(package)));
    }
  });

  testWidgets('rule panel marks the current rule with hints; tightening writes back without a risk note', (
    tester,
  ) async {
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);
    expect(_titles(views, 'app-rules-deny'), ['支付宝', '云闪付', '招商银行', '中国工商银行']);

    await _open(tester, views, 'app-rule-confirmEachStep-0');
    expect(views.action!['title'], '微信');
    expect(views.action.toString(), isNot(contains(_wechat)));
    final rows = views.actionRows();
    expect(rows.map((row) => row['label']), [zh.phoneAppRuleDeny, zh.phoneAppRuleConfirm, zh.phoneAppRuleNormal]);
    expect(rows.map((row) => row['hint']), [
      zh.phoneAppRuleDenyHint,
      zh.phoneAppRuleConfirmHint,
      zh.phoneAppRuleNormalHint,
    ]);
    expect(rows.map((row) => row['selected'] == true), [false, true, false]);
    expect(rows[1]['icon'], AppIcons.selected.codePoint);

    // Picking the current rule only closes the panel.
    await _pick(tester, views, zh.phoneAppRuleConfirm);
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(native.callsOf('setPolicies'), isEmpty);

    await _open(tester, views, 'app-rule-confirmEachStep-0');
    await _pick(tester, views, zh.phoneAppRuleDeny);
    expect(find.byType(RiskNoticeSheet), findsNothing);
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect((native.callsOf('setPolicies').single.arguments as Map)['denyPackages'], contains(_wechat));
    expect(_titles(views, 'app-rules-deny'), ['支付宝', '云闪付', '招商银行', '中国工商银行', '微信']);
    expect(views.settingsGroups.map((g) => g['id']), isNot(contains('app-rules-confirmEachStep')));
  });

  testWidgets('loosening shows the existing risk sheet: cancel keeps the rule, confirm writes', (tester) async {
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);

    await _open(tester, views, 'app-rule-deny-0');
    await _pick(tester, views, zh.phoneAppRuleNormal);
    expect(find.byType(RiskNoticeSheet), findsOneWidget);
    expect(find.text(zh.phoneAppRulesLoosenTitle('支付宝')), findsOneWidget);
    expect(tester.widget<RiskNoticeSheet>(find.byType(RiskNoticeSheet)).notice.level, RiskLevel.high);
    await tester.tap(find.descendant(of: find.byType(SheetHeader), matching: find.byType(SheetIconButton)));
    await tester.pumpAndSettle();
    expect(find.byType(RiskNoticeSheet), findsNothing);
    expect(native.callsOf('setPolicies'), isEmpty);
    expect(_titles(views, 'app-rules-deny').first, '支付宝');

    await _open(tester, views, 'app-rule-deny-0');
    await _pick(tester, views, zh.phoneAppRuleNormal);
    await tester.tap(find.text(zh.phoneAppRulesAcceptRisk));
    await tester.pumpAndSettle();
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect((native.callsOf('setPolicies').single.arguments as Map)['denyPackages'], isNot(contains(_alipay)));
    // Still listed, so it can be put back.
    expect(_titles(views, 'app-rules-normal'), ['支付宝']);
    expect(views.settingsGroups.singleWhere((g) => g['id'] == 'app-rules-normal')['title'], zh.phoneAppRulesChanged);

    // WeChat: the skip-steps note, from 每一步都确认.
    await _open(tester, views, 'app-rule-confirmEachStep-0');
    await _pick(tester, views, zh.phoneAppRuleNormal);
    expect(find.text(zh.phoneAppRulesSkipStepsTitle('微信')), findsOneWidget);
  });

  testWidgets('a host round trip during the risk sheet rejects confirmation', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native, host: host);

    await _open(tester, views, 'app-rule-deny-0');
    await _pick(tester, views, zh.phoneAppRuleNormal);
    expect(find.byType(RiskNoticeSheet), findsOneWidget);
    host.switchTo(const HostRef.ssh('lab'));
    await tester.pumpAndSettle();
    host.switchTo(HostRef.local);
    await tester.pumpAndSettle();
    await tester.tap(find.text(zh.phoneAppRulesAcceptRisk));
    await tester.pumpAndSettle();
    expect(native.callsOf('setPolicies'), isEmpty);
    expect(phoneOf(tester).policies!.ruleFor(_alipay), AppRule.deny);
  });

  testWidgets('a refused write shows the existing failure notice and keeps the rule', (tester) async {
    final native = FakePhoneNative()..accept = false;
    final views = await _pump(tester, native: native);
    await _open(tester, views, 'app-rule-confirmEachStep-0');
    await _pick(tester, views, zh.phoneAppRuleDeny);
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect(find.text(zh.phoneAppRulesSaveFailed), findsOneWidget);
    expect(_titles(views, 'app-rules-confirmEachStep'), ['微信']);
    expect(views.settingsRow('app-rule-confirmEachStep-0')['enabled'], isTrue);
  });

  testWidgets('busy write disables rows and the add entry until it settles', (tester) async {
    final gate = Completer<bool>();
    final native = FakePhoneNative()..onSetPolicies = (_) => gate.future;
    final views = await _pump(tester, native: native);
    await _open(tester, views, 'app-rule-confirmEachStep-0');
    await views.actionPick(zh.phoneAppRuleDeny);
    await settlePhone(tester);
    expect(views.settingsRow('app-rule-deny-0')['enabled'], isFalse);
    expect(views.settingsRow('app-rules-add')['enabled'], isFalse);
    expect(_data(tester).actions, isEmpty);

    gate.complete(true);
    await tester.pumpAndSettle();
    expect(views.settingsRow('app-rule-deny-0')['enabled'], isTrue);
    expect(views.settingsRow('app-rules-add')['enabled'], isTrue);
    expect(_titles(views, 'app-rules-deny'), contains('微信'));
  });

  testWidgets('add keeps the Flutter dialog and its package validation', (tester) async {
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);
    await views.settingsTap('app-rules-add');
    await tester.pumpAndSettle();
    expect(find.byType(AlertDialog), findsOneWidget);

    final confirm = find.widgetWithText(FilledButton, zh.commonAdd);
    await tester.enterText(find.byType(TextField), 'not a package');
    await tester.pump();
    expect(tester.widget<FilledButton>(confirm).onPressed, isNull);
    await tester.enterText(find.byType(TextField), 'com.taobao.taobao');
    await tester.pump();
    await tester.tap(confirm);
    await tester.pumpAndSettle();
    expect((native.callsOf('setPolicies').single.arguments as Map)['denyPackages'], contains('com.taobao.taobao'));
    expect(_titles(views, 'app-rules-deny'), contains('淘宝'));

    // Cancelling writes nothing.
    await views.settingsTap('app-rules-add');
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await tester.pumpAndSettle();
    expect(native.callsOf('setPolicies'), hasLength(1));
  });

  testWidgets('unreadable policies show the unavailable row; a native view failure retries or cancels', (tester) async {
    final views = await _pump(tester, missingNative: true);
    expect(views.settingsRows.map((row) => row['id']), ['app-rules-unavailable']);
    final row = views.settingsRow('app-rules-unavailable');
    expect(row['kind'], 'info');
    expect(row['title'], zh.phoneAppRulesUnavailable);
    expect(row['detail'], zh.phoneTryLater);
    expect(views.settingsGroups.single['footer'], zh.phoneSensitiveActionsNote);
    expect(views.settings!['title'], zh.phoneAppRulesTitle);

    final failed = await _pump(tester, failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    expect(find.byType(ListPageRow), findsNothing);
    failed.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await tester.pumpAndSettle();
    expect(failed.settings, isNotNull);
    expect(failed.settingsRow('app-rules-add')['enabled'], isTrue);
  });

  testWidgets('host switches reject old epochs and captured row callbacks, even after switching back', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native, host: host);
    final oldEpoch = views.settings!['viewEpoch'] as int;
    final oldRow = _data(tester).actions['app-rule-confirmEachStep-0']!;
    final oldAdd = _data(tester).actions['app-rules-add']!;

    host.switchTo(const HostRef.ssh('lab'));
    await settlePhone(tester);
    expect(views.settings!['viewEpoch'], isNot(oldEpoch));
    await views.settingsTap('app-rule-confirmEachStep-0', epoch: oldEpoch);
    await oldRow(true);
    await oldAdd(true);
    await tester.pumpAndSettle();
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(find.byType(AlertDialog), findsNothing);

    host.switchTo(HostRef.local);
    await settlePhone(tester);
    await oldRow(true);
    await oldAdd(true);
    await tester.pumpAndSettle();
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(find.byType(AlertDialog), findsNothing);
    expect(native.callsOf('setPolicies'), isEmpty);

    // The current snapshot still works.
    await _open(tester, views, 'app-rule-confirmEachStep-0');
  });

  testWidgets('an open panel rejects old revisions, a host switch and a replaced policy snapshot', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native, host: host);

    await _open(tester, views, 'app-rule-confirmEachStep-0');
    final revision = views.action!['revision'] as int;
    await _pick(tester, views, zh.phoneAppRuleDeny, revision: revision - 1);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(native.callsOf('setPolicies'), isEmpty);

    // Another write replaces the policies the panel was opened for.
    await containerOf(tester).read(phoneProvider.notifier).setRule(_alipay, AppRule.confirmEachStep);
    await settlePhone(tester);
    expect(native.callsOf('setPolicies'), hasLength(1));
    await _pick(tester, views, zh.phoneAppRuleDeny);
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect(phoneOf(tester).policies!.ruleFor(_wechat), AppRule.confirmEachStep);

    Navigator.of(tester.element(find.byType(NativeActionPanel))).pop();
    await tester.pumpAndSettle();
    await _open(tester, views, 'app-rule-confirmEachStep-0');
    host.switchTo(const HostRef.ssh('lab'));
    await settlePhone(tester);
    await _pick(tester, views, zh.phoneAppRuleDeny);
    expect(native.callsOf('setPolicies'), hasLength(1));
    expect(phoneOf(tester).policies!.ruleFor(_wechat), AppRule.confirmEachStep);
  });

  testWidgets('non-Android keeps the Flutter page', (tester) async {
    await _pump(tester, os: 'ios');
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.text('支付宝'), findsOneWidget);
    expect(find.byType(ListPageRow), findsWidgets);
  });
}
