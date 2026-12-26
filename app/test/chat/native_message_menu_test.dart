import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/widgets/message_menu.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsTile;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../shell/native_action_harness.dart';
import 'support/harness.dart';

const _reply = '是**超时重试**多发了一次请求：第一次在 30 秒时超时，客户端重试，而服务端其实已经处理完了第一次。';

Future<void> _host(
  WidgetTester tester,
  Future<Object?> Function(BuildContext context) open, {
  String os = 'android',
  List<Object?>? result,
}) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Scaffold(
        body: Builder(
          builder: (context) => Center(
            child: TextButton(
              onPressed: () async {
                final selected = await open(context);
                result?.add(selected);
              },
              child: const Text('打开'),
            ),
          ),
        ),
      ),
      overrides: [operatingSystemProvider.overrideWithValue(os)],
    ),
  );
  await tester.tap(find.text('打开'));
  await tester.pumpAndSettle();
}

void main() {
  setUpAll(loadTestFonts);
  late NativeActionHarness native;
  Map model() => native.panel;
  List<Map> groups() => (model()['groups'] as List).cast<Map>();
  List<String> labels(int group) => [for (final row in native.rows(group)) row['label'] as String];
  Future<void> pick(WidgetTester tester, int group, int index, {int? revision}) async {
    await native.pick(index, group: group, revision: revision);
    await tester.pump();
  }

  testWidgets('native preview, action order, fork group, empty-group filtering and natural height', (tester) async {
    final result = <Object?>[];
    native = NativeActionHarness(tester);
    await _host(
      tester,
      (context) => showMessageMenu(
        context,
        text: _reply,
        actions: const [
          MessageAction.branch,
          MessageAction.share,
          MessageAction.copy,
          MessageAction.regenerate,
          MessageAction.quote,
          MessageAction.selectText,
        ],
        extra: [
          MenuGroup(
            title: '插件',
            items: [MenuItem(icon: Icons.bolt, label: '插件动作', onTap: () {})],
          ),
          const MenuGroup(title: '空组', items: []),
        ],
      ),
      result: result,
    );
    expect(find.byType(AndroidView), findsOneWidget);
    expect(model()['preview'], menuPreview(_reply));
    expect(model()['revision'], isA<int>());
    expect(model()['revision'], greaterThan(0));
    expect(model()['busy'], isFalse);
    for (final key in ['fg', 'muted', 'accent', 'danger', 'card', 'divider']) {
      expect(model()[key], isA<int>(), reason: key);
    }
    expect(groups(), hasLength(3));
    expect(labels(0), ['复制', '选择文字', '引用', '分享']);
    expect(labels(1), ['重新回答', '从这里分叉']);
    expect(groups()[2]['title'], '插件');
    expect(labels(2), ['插件动作']);
    for (final group in groups()) {
      for (final row in (group['rows'] as List).cast<Map>()) {
        expect(row['label'], isA<String>());
        expect(row['enabled'], isTrue);
        expect(row['danger'], isFalse);
        expect(row['icon'], isA<int>());
        expect(row.containsKey('sessionId'), isFalse);
        expect(row.containsKey('action'), isFalse);
      }
    }

    await native.resize(212.5);
    await tester.pump();
    expect(tester.getSize(find.byType(AndroidView)).height, 212.5);
    await pick(tester, 1, 0);
    await tester.pumpAndSettle();
    expect(result, [MessageAction.regenerate]);
  });

  testWidgets('plugin actions run once and stale, invalid or duplicate picks are inert', (tester) async {
    var calls = 0;
    native = NativeActionHarness(tester);
    await _host(
      tester,
      (context) => showMessageMenu(
        context,
        text: '插件菜单',
        actions: const [MessageAction.copy],
        extra: [
          MenuGroup(
            title: '插件',
            items: [MenuItem(icon: Icons.bolt, label: '执行一次', onTap: () => calls++)],
          ),
        ],
      ),
    );
    expect(groups(), hasLength(2));
    expect(labels(0), ['复制']);
    expect(labels(1), ['执行一次']);
    final revision = model()['revision'] as int;
    for (final call in [
      () => pick(tester, 1, 0, revision: revision - 1),
      () => pick(tester, -1, 0),
      () => pick(tester, 99, 0),
      () => pick(tester, 1, -1),
      () => pick(tester, 1, 99),
    ]) {
      await call();
    }
    expect(calls, 0);
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester, 1, 0);
    await tester.pumpAndSettle();
    expect(calls, 1);
    await pick(tester, 1, 0);
    expect(calls, 1);
  });

  testWidgets('cancelling the sheet runs neither a message action nor a plugin action', (tester) async {
    var calls = 0;
    final result = <Object?>[];
    native = NativeActionHarness(tester);
    await _host(
      tester,
      (context) => showMessageMenu(
        context,
        text: '取消菜单',
        actions: const [MessageAction.copy],
        extra: [
          MenuGroup(
            title: '插件',
            items: [MenuItem(icon: Icons.bolt, label: '不应执行', onTap: () => calls++)],
          ),
        ],
      ),
      result: result,
    );
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(calls, 0);
    expect(result, [null]);
    expect(find.byType(AndroidView), findsNothing);
  });

  testWidgets('non-Android keeps the original Flutter menu and action result', (tester) async {
    final result = <Object?>[];
    native = NativeActionHarness(tester);
    await _host(
      tester,
      (context) =>
          showMessageMenu(context, text: _reply, actions: const [MessageAction.copy, MessageAction.selectText]),
      os: 'ohos',
      result: result,
    );
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SheetGroup), findsOneWidget);
    expect(find.widgetWithText(SettingsTile, '复制'), findsOneWidget);
    await tester.tap(find.widgetWithText(SettingsTile, '复制'));
    await tester.pumpAndSettle();
    expect(result, [MessageAction.copy]);
  });
}
