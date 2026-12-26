import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/widgets/message_menu.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsTile;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

const _reply = '是**超时重试**多发了一次请求：第一次在 30 秒时超时，客户端重试，而服务端其实已经处理完了第一次。';

Future<void> _host(
  WidgetTester tester,
  Future<Object?> Function(BuildContext context) open, {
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
      overrides: [operatingSystemProvider.overrideWithValue('ohos')],
    ),
  );
  await tester.tap(find.text('打开'));
  await tester.pumpAndSettle();
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('HarmonyOS returns the selected message action', (tester) async {
    final result = <Object?>[];
    await _host(
      tester,
      (context) =>
          showMessageMenu(context, text: _reply, actions: const [MessageAction.copy, MessageAction.selectText]),
      result: result,
    );
    expect(find.byType(SheetGroup), findsOneWidget);
    expect(find.widgetWithText(SettingsTile, '复制'), findsOneWidget);
    await tester.tap(find.widgetWithText(SettingsTile, '复制'));
    await tester.pumpAndSettle();
    expect(result, [MessageAction.copy]);
  });
}
