// The automation task's detail page on Android: the rows come from the
// registered native settings page, and what each row does stays in Dart.
//
//   flutter test test/features/native_schedule_detail_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/features_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/features/schedule_editor/schedule_editor_page.dart';
import 'package:dsh_app/ui/features/schedules_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

/// Only Android platform view creation and row taps are emulated.
class _Panel {
  _Panel(this.channel);

  final MethodChannel channel;
  Map? model;

  List<Map> get groups => (model!['groups'] as List).cast<Map>();
  List<Map> get rows => [for (final group in groups) ...(group['rows'] as List).cast<Map>()];
  Map? row(String id) => rows.where((row) => row['id'] == id).firstOrNull;
  List<String> get ids => [for (final row in rows) row['id'] as String];
}

class _Panels {
  _Panels(WidgetTester tester) : messenger = tester.binding.defaultBinaryMessenger {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/settings_page');
      final channel = MethodChannel('dsh/native/settings_page/${args['id']}');
      final panel = _Panel(channel);
      all.add(panel);
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        panel.model = render.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final TestDefaultBinaryMessenger messenger;
  final all = <_Panel>[];
  _Panel get last => all.last;

  /// What the native page reports for a tapped row.
  Future<void> row(WidgetTester tester, _Panel panel, String id, {int? epoch, Object? value = true}) async {
    await messenger.handlePlatformMessage(
      panel.channel.name,
      panel.channel.codec.encodeMethodCall(
        MethodCall('row', {'viewEpoch': epoch ?? panel.model!['viewEpoch'], 'id': id, 'value': value}),
      ),
      (_) {},
    );
    await tester.pump();
  }
}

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

Future<_Panels> _pump(
  WidgetTester tester, {
  String os = 'android',
  Future<ScheduleHistory> Function(ScheduleTask task)? history,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final panels = _Panels(tester);
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      ScheduleDetailPage(task: _task, now: _now),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
        sessionsProvider.overrideWith(_Sessions.new),
        schedulesProvider.overrideWith((ref) async => [_task]),
        scheduleHistoryProvider.overrideWith(
          (ref, task) => history?.call(task) ?? Future.value(const ScheduleHistory()),
        ),
      ],
    ),
  );
  await pumpFrames(tester, 6);
  return panels;
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('rule, instruction, operations, history and delete come from the native page', (tester) async {
    final panels = await _pump(
      tester,
      history: (_) async => ScheduleHistory(
        runs: [ScheduleRun(scheduledAt: _now, deliveredAt: _now, prompt: '写日报\n第二行')],
      ),
    );

    expect(panels.all, hasLength(1));
    final panel = panels.last;
    expect(panel.model!['title'], '日报提醒');
    expect(panel.ids, containsAll(['time-zone', 'linked-chat', 'prompt', 'edit', 'run-now', 'run-0', 'delete']));
    expect(panel.row('time-zone')!['detail'], isNotEmpty);
    expect(panel.row('prompt')!['detail'], '写日报');
    expect(panel.row('run-0')!['detail'], '写日报');
    for (final id in ['edit', 'run-now', 'delete']) {
      expect(panel.row(id)!['enabled'], isTrue, reason: id);
    }
  });

  testWidgets('history keeps its loading, empty and retry rows', (tester) async {
    final loading = await _pump(tester, history: (_) => Completer<ScheduleHistory>().future);
    expect(loading.last.ids, contains('history-loading'));

    final empty = await _pump(tester, history: (_) async => const ScheduleHistory());
    expect(empty.last.ids, contains('history-empty'));

    final failed = await _pump(tester, history: (_) async => throw StateError('boom'));
    expect(failed.last.row('history-retry'), isNotNull);
  });

  testWidgets('the history retry row re-reads the runs', (tester) async {
    var reads = 0;
    final panels = await _pump(
      tester,
      history: (_) async {
        reads++;
        if (reads == 1) throw StateError('boom');
        // The second read is still running: the page shows its loading row.
        return Completer<ScheduleHistory>().future;
      },
    );

    final panel = panels.last;
    expect(panel.row('history-retry'), isNotNull);
    expect(reads, 1);

    await panels.row(tester, panel, 'history-retry');
    await pumpFrames(tester, 6);
    expect(reads, 2);
    expect(panels.last.ids, contains('history-loading'));
  });

  testWidgets('the edit row opens the editor for this task', (tester) async {
    final panels = await _pump(tester);
    final panel = panels.last;
    expect(panel.row('edit')!['enabled'], isTrue);

    await panels.row(tester, panel, 'edit');
    await tester.pumpAndSettle();
    expect(find.byType(ScheduleEditorPage), findsOneWidget);
    // This task's editor, not the new-task one, on the page's own clock.
    final editor = tester.widget<ScheduleEditorPage>(find.byType(ScheduleEditorPage));
    expect(editor.task?.id, 'target');
    expect(editor.task?.title, '日报提醒');
    expect(editor.now, _now);
  });

  testWidgets('delete still asks first, and a row of a retired view does nothing', (tester) async {
    final panels = await _pump(tester);
    final panel = panels.last;

    await panels.row(tester, panel, 'delete', epoch: (panel.model!['viewEpoch'] as int) - 1);
    await tester.pumpAndSettle();
    expect(find.text(zh.featuresScheduleDeleteTitle), findsNothing);

    await panels.row(tester, panel, 'delete');
    await tester.pumpAndSettle();
    expect(find.text(zh.featuresScheduleDeleteTitle), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await tester.pumpAndSettle();
    expect(find.text(zh.featuresScheduleDeleteTitle), findsNothing);
  });

  testWidgets('another OS keeps the Flutter page', (tester) async {
    final panels = await _pump(tester, os: 'ios');
    expect(panels.all, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
  });
}
