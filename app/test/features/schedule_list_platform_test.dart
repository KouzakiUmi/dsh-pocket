import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/features_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/common/segmented_pill.dart';
import 'package:dsh_app/ui/features/schedules_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../plugins/support/fake_plugin_host.dart' show FakePluginCarrier, fakeHost;

final _now = DateTime(2026, 10, 24, 15, 20);

ScheduleTask _task(String id, String title, {bool active = true}) => ScheduleTask(
  id: id,
  sessionId: 's1',
  kind: 'daily',
  title: title,
  prompt: '$title：整理一下',
  active: active,
  record: {'id': id, 'kind': 'daily', 'title': title},
  time: '09:00',
  timeZone: 'Asia/Shanghai',
  scheduledAt: active ? DateTime(2026, 10, 25, 9) : null,
  lastDeliveredAt: DateTime(2026, 10, 24, 9),
);

final _tasks = [_task('sch-1', '日报提醒'), _task('sch-2', '周报草稿'), _task('sch-3', '提醒我看发布结果', active: false)];

class _Sessions extends SessionsController {
  @override
  Future<List<SessionSummary>> build() async => const [];
}

/// The active host, switchable from a test.
class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

DshClient _client() {
  final client = DshClient.withCarrier(FakePluginCarrier());
  addTearDown(client.close);
  return client;
}

Future<void> _pump(
  WidgetTester tester, {
  String os = 'ios',
  AsyncValue<HostConnection?>? connection,
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      SchedulesPage(now: _now),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(connection ?? AsyncData(fakeConnection)),
        sessionsProvider.overrideWith(_Sessions.new),
        schedulesProvider.overrideWith((ref) async => _tasks),
        scheduleHistoryProvider.overrideWith((ref, task) async => const ScheduleHistory()),
      ],
    ),
  );
  await pumpFrames(tester);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('iOS shows the schedule list and filters', (tester) async {
    await _pump(tester, connection: AsyncData(fakeHost(_client())));
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SegmentedPill<ScheduleFilter>), findsOneWidget);
  });

  group('a detail page whose host was replaced', () {
    late FakePluginCarrier carrier;
    late DshClient client;
    late _Host host;

    Future<void> open(WidgetTester tester) async {
      carrier = FakePluginCarrier();
      client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      host = _Host(HostRef.local);
      await _pump(tester, connection: AsyncData(fakeHost(client)), host: host);
      await tester.tap(find.text(_tasks.first.title));
      await tester.pumpAndSettle();
      expect(find.byType(ScheduleDetailPage), findsOneWidget);
    }

    Future<void> askDelete(WidgetTester tester) async {
      final row = find.text(zh.featuresScheduleDelete);
      await tester.scrollUntilVisible(row, 200, scrollable: find.byType(Scrollable).first);
      await Scrollable.ensureVisible(tester.element(row), alignment: 0.4);
      await pumpFrames(tester);
      await tester.tap(row);
    }

    void replaceHost(WidgetTester tester) {
      final container = ProviderScope.containerOf(tester.element(find.byType(SchedulesPage, skipOffstage: false)));
      (container.read(activeHostProvider.notifier) as _Host).switchTo(const HostRef.relay('r1'));
    }

    testWidgets('leaves the page at once', (tester) async {
      await open(tester);
      replaceHost(tester);
      await tester.pumpAndSettle();
      expect(find.byType(ScheduleDetailPage), findsNothing);
      expect(find.byType(SchedulesPage), findsOneWidget);
    });

    testWidgets('does not delete on the new host after the confirmation', (tester) async {
      await open(tester);
      await askDelete(tester);
      await tester.pumpAndSettle();
      expect(find.text(zh.featuresScheduleDeleteTitle), findsOneWidget);

      // The host changes while the question is up.
      replaceHost(tester);
      await tester.pumpAndSettle();
      expect(find.text(zh.featuresScheduleDeleteTitle), findsOneWidget);

      await tester.tap(find.text(zh.commonDelete));
      await tester.pumpAndSettle();
      expect(carrier.argsOf('schedule/delete'), isEmpty);
      expect(carrier.argsOf('schedule/edit'), isEmpty);
      expect(find.byType(ScheduleDetailPage), findsNothing);
    });

    testWidgets('does not act when the question is cancelled instead', (tester) async {
      await open(tester);
      await askDelete(tester);
      await tester.pumpAndSettle();
      replaceHost(tester);
      await tester.pumpAndSettle();

      // A cancelled question leaves nothing behind either.
      await tester.tap(find.text(zh.commonCancel));
      await tester.pumpAndSettle();
      expect(find.byType(ScheduleDetailPage), findsNothing);
      expect(carrier.argsOf('schedule/delete'), isEmpty);
      expect(carrier.argsOf('schedule/edit'), isEmpty);
    });
  });
}
