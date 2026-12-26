import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/features_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/features/schedules_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

class _Sessions extends SessionsController {
  @override
  Future<List<SessionSummary>> build() async => [];
}

final _task = ScheduleTask.fromJson({
  'id': 'target',
  'kind': 'daily',
  'title': '日报提醒',
  'prompt': '写日报',
  'target': {'kind': 'session', 'sessionId': 's1'},
  'time': '09:00',
  'timeZone': 'Asia/Shanghai',
  'status': 'active',
})!;

final _now = DateTime(2026, 10, 24, 9);

Future<void> _pump(
  WidgetTester tester, {
  required String os,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      ScheduleDetailPage(task: _task, now: _now),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
        sessionsProvider.overrideWith(_Sessions.new),
        schedulesProvider.overrideWith((ref) async => [_task]),
        scheduleHistoryProvider.overrideWith((ref, task) async => const ScheduleHistory()),
      ],
    ),
  );
  await pumpFrames(tester, 6);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  testWidgets('iOS shows the schedule details', (tester) async {
    await _pump(tester, os: 'ios');
    expect(find.byType(ScheduleDetailPage), findsOneWidget);
    expect(find.text(_task.title), findsWidgets);
    expect(find.byType(AndroidView), findsNothing);
  });
}
