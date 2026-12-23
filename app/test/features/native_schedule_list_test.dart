import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/features_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/sessions_state.dart';

import 'package:dsh_app/ui/common/segmented_pill.dart';
import 'package:dsh_app/ui/features/schedules_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_settings_view.dart';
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

class _Panels {
  _Panels() {
    mockNativeSettingsView((c, m) {
      channel = c;
      model = m;
    });
  }
  MethodChannel? channel;
  late Map model;
  List<Map> rows(String group) =>
      ((model['groups'] as List).firstWhere((g) => g['id'] == group)['rows'] as List).cast<Map>();
  List<String> ids(String group) => [for (final row in rows(group)) row['id'] as String];
  Map rowData(String id) =>
      [for (final g in model['groups']) ...(g['rows'] as List).cast<Map>()].singleWhere((r) => r['id'] == id);
  Future<void> row(WidgetTester tester, String id, {Object value = true, int? epoch}) async {
    final c = channel!;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      c.name,
      c.codec.encodeMethodCall(MethodCall('row', {'id': id, 'value': value, 'viewEpoch': epoch ?? model['viewEpoch']})),
      (_) {},
    );
    await tester.pumpAndSettle();
  }
}

DshClient _client() {
  final client = DshClient.withCarrier(FakePluginCarrier());
  addTearDown(client.close);
  return client;
}

Future<_Panels> _pump(
  WidgetTester tester, {
  String os = 'android',
  AsyncValue<HostConnection?>? connection,
  Future<List<ScheduleTask>?> Function()? catalog,
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final panels = _Panels();
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      SchedulesPage(now: _now),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(connection ?? AsyncData(fakeConnection)),
        sessionsProvider.overrideWith(_Sessions.new),
        schedulesProvider.overrideWith((ref) => catalog?.call() ?? Future.value(_tasks)),
        scheduleHistoryProvider.overrideWith((ref, task) async => const ScheduleHistory()),
      ],
    ),
  );
  await pumpFrames(tester);
  return panels;
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('one native page owns search, filters, tasks and task navigation', (tester) async {
    final panels = await _pump(tester, connection: AsyncData(fakeHost(_client())));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(TextField), findsNothing);
    expect(panels.model['filter']['hint'], zh.featuresSchedulesSearch);
    expect(panels.rows('filters').map((r) => r['title']), [
      zh.featuresSchedulesAllCount(3),
      zh.featuresSchedulesActiveCount(2),
      zh.featuresSchedulesEndedCount(1),
    ]);
    expect(panels.rows('tasks').map((r) => r['title']), ['日报提醒', '周报草稿', '提醒我看发布结果']);
    expect(panels.rowData('task-0')['icon'], AppIcons.recurring.codePoint);
    await panels.row(tester, 'task-0', epoch: 0);
    expect(find.byType(ScheduleDetailPage), findsNothing);
    await panels.row(tester, 'ended');
    expect(panels.rowData('ended')['value'], true);
    expect(panels.rows('tasks').single['title'], '提醒我看发布结果');
    await panels.row(tester, 'all');
    await panels.row(tester, 'filter-query', value: '没有这个');
    expect(panels.rowData('no-results')['title'], zh.featuresSchedulesNoMatch);
    await panels.row(tester, 'filter-query', value: '周报');
    expect(panels.rows('tasks').single['title'], '周报草稿');
    await panels.row(tester, 'task-0');
    expect(find.byType(ScheduleDetailPage), findsNothing);
    await panels.row(tester, 'task-1');
    expect(find.byType(ScheduleDetailPage), findsOneWidget);
    expect(panels.model['title'], '周报草稿');
  });

  testWidgets('a query narrows the tasks, shows no results, and clears again', (tester) async {
    final panels = await _pump(tester, connection: AsyncData(fakeHost(_client())));
    expect(panels.ids('tasks'), ['task-0', 'task-1', 'task-2']);

    // The row keeps its unfiltered position: a tap during a search cannot be
    // read as the new first result.
    await panels.row(tester, 'filter-query', value: '周报');
    expect(panels.ids('tasks'), ['task-1']);

    await panels.row(tester, 'filter-query', value: '没有这个任务');
    expect(panels.ids('tasks'), ['no-results']);
    expect(panels.rows('tasks').single['title'], zh.featuresSchedulesNoMatch);

    // Clearing the query brings every task back.
    await panels.row(tester, 'filter-query', value: '');
    expect(panels.ids('tasks'), ['task-0', 'task-1', 'task-2']);
  });

  testWidgets('a filter radio switches what the same page shows', (tester) async {
    final panels = await _pump(tester, connection: AsyncData(fakeHost(_client())));
    expect(panels.ids('filters'), ['all', 'active', 'ended']);

    await panels.row(tester, 'ended');
    expect(panels.rowData('ended')['value'], true);
    expect(panels.ids('tasks'), ['task-2']);

    await panels.row(tester, 'active');
    expect(panels.rowData('active')['value'], true);
    expect(panels.ids('tasks'), ['task-0', 'task-1']);

    await panels.row(tester, 'all');
    expect(panels.rowData('all')['value'], true);
    expect(panels.ids('tasks'), ['task-0', 'task-1', 'task-2']);
  });

  testWidgets('loading, empty, failed and offline states preserve retry eligibility', (tester) async {
    final loading = await _pump(tester, catalog: () => Completer<List<ScheduleTask>?>().future);
    expect(loading.rowData('loading')['title'], zh.stateLoading);
    final empty = await _pump(tester, catalog: () async => const <ScheduleTask>[]);
    expect(empty.rowData('empty')['title'], zh.featuresSchedulesEmpty);
    expect(empty.rowData('new')['enabled'], true);
    var reads = 0;
    final failed = await _pump(
      tester,
      catalog: () async {
        if (++reads == 1) throw StateError('boom');
        return _tasks;
      },
    );
    await failed.row(tester, 'retry');
    expect(reads, 2);
    expect(failed.rows('tasks'), hasLength(3));
    final offline = await _pump(tester, connection: AsyncError(StateError('down'), StackTrace.empty));
    expect(offline.rowData('engine-retry')['enabled'], true);
    final idle = await _pump(tester, connection: const AsyncData(null));
    expect(idle.rowData('offline')['title'], zh.commonEngineUnreachable);
  });

  testWidgets('another OS keeps the Flutter list', (tester) async {
    final panels = await _pump(tester, os: 'ios', connection: AsyncData(fakeHost(_client())));
    expect(panels.channel, isNull);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SegmentedPill<ScheduleFilter>), findsOneWidget);
  });

  group('a detail page whose host was replaced', () {
    late FakePluginCarrier carrier;
    late DshClient client;
    late _Host host;

    Future<_Panels> open(WidgetTester tester) async {
      carrier = FakePluginCarrier();
      client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      host = _Host(HostRef.local);
      final panels = await _pump(tester, connection: AsyncData(fakeHost(client)), host: host);
      await panels.row(tester, 'task-0');
      await tester.pumpAndSettle();
      expect(find.byType(ScheduleDetailPage), findsOneWidget);
      return panels;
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
      final panels = await open(tester);
      expect(panels.rowData('delete')['enabled'], isTrue);
      expect(panels.rowData('prompt')['selectable'], true);
      expect(panels.rowData('rule-summary')['detail'], isNotEmpty);
      expect(panels.rowData('next-run')['detail'], isNotEmpty);

      await panels.row(tester, 'delete');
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
      final panels = await open(tester);
      await panels.row(tester, 'delete');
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
