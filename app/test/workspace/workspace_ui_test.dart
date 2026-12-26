import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/common/list_page_row.dart';
import 'package:dsh_app/ui/workspace/workspace_switcher.dart';
import 'package:dsh_app/ui/workspace/workspaces_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show loadGoldenFonts;
import 'support.dart';

Future<void> _pump(WidgetTester tester, Widget home, List<Override> overrides) async {
  await engine.pumpPage(tester, home, overrides: overrides, height: 1000);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
}

Future<void> _openSwitcher(WidgetTester tester) async {
  await tester.tap(find.descendant(of: find.byType(WorkspaceSwitcher), matching: find.byType(InkWell)));
  await engine.flush(tester);
}

void main() {
  setUpAll(loadGoldenFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  tearDown(() => AppLocale.use(AppLocale.zhCN));

  testWidgets('iOS overview shows workspace cards', (tester) async {
    await _pump(tester, const WorkspacesPage(), [
      ...workspaceOverrides(sampleWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('ios'),
    ]);
    expect(find.byType(ListPageCard), findsWidgets);
    expect(find.byType(AndroidView), findsNothing);
  });

  testWidgets('iOS switcher opens the workspace sheet', (tester) async {
    await _pump(tester, Scaffold(body: WorkspaceSwitcher(onManage: () {})), [
      ...workspaceOverrides(sampleWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('ios'),
    ]);
    await _openSwitcher(tester);
    expect(find.byType(WorkspaceSheet), findsOneWidget);
    expect(find.byType(ListPageRow), findsWidgets);
    expect(find.byType(AndroidView), findsNothing);
  });
}
