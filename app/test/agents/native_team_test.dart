import 'package:dsh_app/l10n/l10n.dart' show appL10n;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/agents/lineage_sheet.dart';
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
  Future<ProviderContainer> open(WidgetTester tester) async {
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
          ...agentsOverrides(sampleAgentSessions(withTeam: true), team: sampleTeam(), messages: sampleMessages()),
        ],
      ),
    );
    final context = tester.element(find.text('home'));
    Navigator.of(context).push(
      MaterialPageRoute<void>(builder: (_) => const LineageSheet(sessionId: parentId)),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    return ProviderScope.containerOf(context);
  }

  List<Map> rows() => [for (final group in model['groups']) ...(group['rows'] as List).cast<Map>()];
  Map row(String id) => rows().singleWhere((r) => r['id'] == id);
  Future<void> tap(WidgetTester tester, String id) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('row', {'viewEpoch': model['viewEpoch'], 'id': id, 'value': true}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('lineage retains hierarchy, timing and model, selecting the direct parent route', (tester) async {
    final container = await open(tester);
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
