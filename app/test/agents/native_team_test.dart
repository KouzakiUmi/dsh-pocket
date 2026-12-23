import 'package:dsh_app/l10n/l10n.dart' show appL10n;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/plugins_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/agents/lineage_sheet.dart';
import 'package:dsh_app/ui/agents/team_page.dart';
import 'package:dsh_app/ui/chat/run_info.dart' show formatSpan;
import 'package:dsh_app/ui/chat/widgets/live_clock.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_settings_view.dart';
import 'support.dart';

void main() {
  setUpAll(loadTestFonts);
  setUp(() {
    runClock = () => agentsNow;
    SharedPreferences.setMockInitialValues({});
  });
  tearDown(() => runClock = DateTime.now);
  late Map model;
  late MethodChannel channel;
  Future<ProviderContainer> open(WidgetTester tester, {bool lineage = false, bool safe = false}) async {
    mockNativeSettingsView((c, m) {
      channel = c;
      model = m;
    });
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: Text('home')),
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
          currentSessionProvider.overrideWith(() => FixedSession(parentId)),
          modelCatalogProvider.overrideWith((ref) async => testCatalog),
          localSafeModeProvider.overrideWithValue(safe),
          ...agentsOverrides(
            sampleAgentSessions(withTeam: !safe),
            installed: FakeInstalled(const [teamBundleOff]),
            team: safe ? null : sampleTeam(),
            messages: sampleMessages(),
          ),
        ],
      ),
    );
    final context = tester.element(find.text('home'));
    Navigator.of(context).push(
      MaterialPageRoute<void>(builder: (_) => lineage ? const LineageSheet(sessionId: parentId) : const TeamPage()),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    return ProviderScope.containerOf(context);
  }

  List<Map> rows() => [for (final group in model['groups']) ...(group['rows'] as List).cast<Map>()];
  Map row(String id) => rows().singleWhere((r) => r['id'] == id);
  Future<void> tap(WidgetTester tester, String id, {int? epoch}) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall(id == 'back' ? 'back' : 'row', {'viewEpoch': epoch ?? model['viewEpoch'], 'id': id, 'value': true}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('team keeps routed member selection, task facts, inbox and stale tab guards', (tester) async {
    final container = await open(tester);
    expect(row('member-0')['enabled'], false);
    expect(row('member-2')['title'], 'tester');
    expect(model.toString(), isNot(contains(testsId)));
    final initial = model['viewEpoch'] as int;
    await tap(tester, 'tasks');
    expect(row('tasks')['value'], true);
    expect(row('pending-0')['detail'], contains('task-2'));
    await tap(tester, 'in_progress-0');
    expect(row('description')['detail'], '提交中禁用按钮，请求结束再恢复。');
    expect(row('scopes')['detail'], 'lib/auth/');
    await tap(tester, 'back');
    await tap(tester, 'messages');
    expect(row('message-0')['title'], contains('reviewer → lead'));
    await tap(tester, 'message-0');
    expect(row('text')['detail'], sampleMessages().first.text);
    expect(row('text')['selectable'], true);
    await tap(tester, 'back');
    await tap(tester, 'members');
    await tap(tester, 'member-2', epoch: initial);
    expect(container.read(currentSessionProvider), parentId);
    await tap(tester, 'member-2');
    expect(container.read(currentSessionProvider), testsId);
    expect(fakeConnection.client.subagentRoute(testsId)?.parentSessionId, parentId);
    expect(find.text('home'), findsOneWidget);
  });

  testWidgets('safe mode cannot activate a disabled team plugin', (tester) async {
    await open(tester, safe: true);
    expect(rows().map((r) => r['id']), ['disabled']);
  });

  testWidgets('lineage retains hierarchy, timing and model, selecting the direct parent route', (tester) async {
    final container = await open(tester, lineage: true);
    // Native `detail` is fitted onto one compact line; full model route and timing
    // are kept intact in `semanticLabel` (lineage_sheet.dart:169-183).
    final completed = row('child-0');
    final nested = row('child-1');
    final running = row('child-2');
    expect(completed['detail'], isNotEmpty);
    expect(completed['semanticLabel'], contains(appL10n.viewModelLabel('deepseek-official / deepseek-v4-pro')));
    expect(completed['semanticLabel'], contains('deepseek-v4-pro'));
    expect(completed['semanticLabel'], contains(formatSpan(const Duration(seconds: 83))));
    expect(nested['title'], startsWith('↳'));
    expect(nested['semanticLabel'], contains(formatSpan(const Duration(seconds: 21))));
    expect(running['semanticLabel'], contains(formatSpan(const Duration(seconds: 47))));
    expect(running['semanticLabel'], contains('47'));
    await tap(tester, 'child-1');
    expect(container.read(currentSessionProvider), nestedId);
    expect(fakeConnection.client.subagentRoute(nestedId)?.parentSessionId, reviewerId);
  });
}
