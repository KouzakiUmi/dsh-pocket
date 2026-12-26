import 'dart:async';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agents_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/composer_insert.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/features_state.dart';
import 'package:dsh_app/state/session_export.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/features/agent_presets_page.dart';
import 'package:dsh_app/ui/features/all_features_page.dart';
import 'package:dsh_app/ui/features/feature_catalog.dart';
import 'package:dsh_app/ui/features/jobs_page.dart';
import 'package:dsh_app/ui/features/session_export_page.dart';
import 'package:dsh_app/ui/features/skills_page.dart';
import 'package:dsh_app/ui/plugins/seats/seat_probe.dart';
import 'package:dsh_app/ui/web/web_target.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_settings_view.dart';

const _session = 'private-session';

class _Current extends CurrentSessionController {
  @override
  String? build() => _session;
}

class _Sessions extends SessionsController {
  @override
  Future<List<SessionSummary>> build() async => [];
}

class _Exporter extends SessionLogExporter {
  _Exporter() : super(connection: fakeConnection, channel: FilesChannel());
  final calls = <String>[];
  final gate = Completer<void>();
  @override
  bool get supported => true;
  @override
  Future<void> share(String sessionId) {
    calls.add('share $sessionId');
    return gate.future;
  }

  @override
  Future<String> saveToDownloads(String sessionId) async {
    calls.add('save $sessionId');
    return 'downloads';
  }
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  late Map model;
  late MethodChannel channel;

  Future<ProviderContainer> show(WidgetTester tester, Widget page, List<Override> overrides) async {
    mockNativeSettingsView((c, m) {
      channel = c;
      model = m;
    });
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        page,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
          ...overrides,
        ],
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    return ProviderScope.containerOf(tester.element(find.byType(AndroidView)));
  }

  List<Map> rows() => [for (final g in model['groups']) ...(g['rows'] as List).cast<Map>()];
  Map row(String id) => rows().singleWhere((r) => r['id'] == id);
  Future<void> tap(WidgetTester tester, String id, {int? epoch}) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('row', {'id': id, 'value': true, 'viewEpoch': epoch ?? model['viewEpoch']}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  for (final external in [false, true]) {
    testWidgets('catalog preserves Web and plugin routes, external agent = $external', (tester) async {
      final web = <DshWebTarget>[];
      final opened = <String?>[];
      final sections = [
        FeatureSection('section', [
          FeatureItem(
            id: 'private-plugin',
            title: 'tool',
            summary: 'test',
            icon: Icons.build,
            needsSession: true,
            action: (_, _, id) => opened.add(id),
            webInSession: true,
            web: const DshWebTarget(),
          ),
        ], id: settingsFeatureSection),
      ];
      await show(tester, AllFeaturesPage(sections: sections), [
        activeAgentBackendProvider.overrideWithValue(external ? 'external' : null),
        currentSessionProvider.overrideWith(_Current.new),
        sessionsProvider.overrideWith(_Sessions.new),
        dshWebOpenerProvider.overrideWithValue((_, _, target) => web.add(target)),
      ]);
      expect(find.byType(SeatProbe), findsOneWidget);
      expect(row('entry-0-0')['enabled'], !external);
      expect(row('all-settings')['enabled'], true);
      expect(model.toString(), isNot(contains(_session)));
      expect(model.toString(), isNot(contains('private-plugin')));
      await tap(tester, 'entry-0-0-web');
      await tap(tester, 'entry-0-0');
      expect(opened, external ? [] : [_session]);
      expect(web.map((e) => e.sessionId), external ? [] : [_session]);
    });
  }

  for (final subagent in [false, true]) {
    testWidgets('skill details preserve composer routing, subagent = $subagent', (tester) async {
      final container = await show(tester, const SkillsPage(sessionId: _session), [
        skillsProvider.overrideWith(
          (ref, id) async => const [
            SkillInfo(name: 'review', description: 'details', whenToUse: 'usage', modelInvocable: false),
            SkillInfo(name: 'phone-task-0123456789abcdef0123456789abcdef', description: 'phone'),
          ],
        ),
        hostSessionsProvider.overrideWithValue({
          if (subagent)
            _session: SessionSummary(
              sessionId: _session,
              updatedAt: DateTime(2026),
              running: false,
              blank: false,
              agentAvailable: true,
              cwd: '/',
              origin: 'subagent',
            ),
        }),
      ]);
      expect(row('skill-0')['title'], '/review');
      await tap(tester, 'skill-1');
      expect(rows().any((r) => r['id'] == 'review'), !subagent);
      await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall('back', {'viewEpoch': model['viewEpoch']})),
        (_) {},
      );
      await tester.pumpAndSettle();
      await tap(tester, 'skill-0');
      expect(row('description')['detail'], contains('usage'));
      expect(row('fresh')['enabled'], true);
      expect(rows().any((r) => r['id'] == 'here'), !subagent);
      await tap(tester, 'here');
      expect(
        container.read(composerInsertProvider),
        subagent ? null : const ComposerInsert.skill('review', sessionId: _session),
      );
    });
  }

  testWidgets('retry loads jobs grouped by state, dropping old generations', (tester) async {
    var attempts = 0;
    await show(tester, const JobsPage(sessionId: _session), [
      jobsProvider.overrideWith((ref, id) {
        if (++attempts == 1) return Stream.error(StateError('offline'));
        return Stream.value([
          const JobInfo(id: 'private-job', kind: 'bash', label: 'done', status: 'completed'),
          const JobInfo(id: 'running-job', kind: 'bash', label: 'run', status: 'running'),
        ]);
      }),
    ]);
    final epoch = model['viewEpoch'] as int;
    await tap(tester, 'retry');
    expect(rows().map((r) => r['title']), ['run', 'done']);
    expect(model.toString(), isNot(contains('private-job')));
    await tap(tester, 'job-0', epoch: epoch);
    expect(find.byType(JobOutputPage), findsNothing);
  });

  testWidgets('export serializes operations and keeps the session identifier in Dart', (tester) async {
    final exporter = _Exporter();
    await show(tester, const SessionExportPage(sessionId: _session), [
      sessionLogExporterProvider.overrideWithValue(exporter),
    ]);
    expect(model.toString(), isNot(contains(_session)));
    final epoch = model['viewEpoch'] as int;
    await tap(tester, 'share');
    expect(row('save')['enabled'], false);
    await tap(tester, 'save');
    exporter.gate.complete();
    await tester.pumpAndSettle();
    await tap(tester, 'save', epoch: epoch);
    expect(exporter.calls, ['share $_session']);
    await tap(tester, 'save');
    expect(exporter.calls, ['share $_session', 'save $_session']);
  });

  testWidgets('presets preserve creator eligibility and a selectable document', (tester) async {
    await show(tester, const AgentPresetsPage(), [
      agentPresetsProvider.overrideWith(
        (ref) async => const [AgentPresetInfo(id: 'standard', isDefault: true), AgentPresetInfo(id: 'cordis')],
      ),
      agentPresetDocumentProvider.overrideWith(
        (ref, id) async => AgentPresetDocument(id: id, content: 'name: standard'),
      ),
    ]);
    expect(row('new')['enabled'], true);
    await tap(tester, 'preset-0');
    expect(row('default')['enabled'], false);
    expect(row('duplicate')['enabled'], true);
    expect(rows().any((r) => r['id'] == 'delete'), false);
    await tap(tester, 'view');
    expect(row('document')['selectable'], true);
    expect(row('document')['detail'], 'name: standard');
  });
}
