import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/ui/hive/hive_model_sheet.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../agents/fake_agent_server.dart';
import '../chat/support/harness.dart';
import 'hive_sample.dart';

HiveModel roomWith(DshClient client, {List<HiveSession>? sessions, bool direct = true, List<HiveSource>? sources}) {
  final sample = sources ?? hiveSampleAcross();
  final pc = sample[1];
  return HiveModel.of([
    sample.first,
    HiveSource(
      host: pc.host,
      name: pc.name,
      phone: false,
      watch: pc.watch,
      client: client,
      direct: direct,
      view: HiveHostView(
        id: pc.view.id,
        name: pc.view.name,
        agents: pc.view.agents,
        sessions: sessions ?? pc.view.sessions,
        rooms: pc.view.rooms,
        talk: pc.view.talk,
      ),
    ),
  ]);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('binds to the exact seat and node, never another session or a relayed host', () {
    final client = FakeAgentServer().client();
    addTearDown(client.close);
    final other = hiveSession('codex/elsewhere', room: 'another');
    final live = hiveSession('codex/live', room: 'r9');
    HiveModelTarget? resolve(List<HiveSession> sessions, {bool direct = true}) =>
        hiveModelTarget(roomWith(client, sessions: sessions, direct: direct), 'r9', 'codex');
    expect(resolve([other, live]), (client: client, node: 'pc', key: 'codex/live'));
    expect(resolve([other]), isNull);
    expect(resolve([live], direct: false), isNull);
    expect(resolve([live, hiveSession('codex/duplicate', room: 'r9')]), isNull);
  });

  Future<FakeAgentServer> mountMember(
    WidgetTester tester,
    String Function() model, {
    HiveModel? Function()? replacement,
  }) async {
    usePhoneView(tester);
    final server = FakeAgentServer();
    final client = server.client();
    addTearDown(client.close);
    server.handlers['capabilities'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'models': {
          'current': model(),
          'options': [
            {'id': 'a', 'label': 'First'},
            {'id': 'b', 'label': 'Second'},
          ],
        },
      },
    });
    final hive = roomWith(client);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(
            builder: (ctx) => TextButton(
              onPressed: () => showHiveSeatModelSheet(ctx, roomId: 'r9', seatId: 'codex'),
              child: const Text('models'),
            ),
          ),
        ),
        overrides: [hiveProvider.overrideWith((ref) => replacement?.call() ?? hive)],
      ),
    );
    await pumpFrames(tester);
    return server;
  }

  testWidgets('member model selection confirms the host state without attaching or sending a message', (tester) async {
    var model = 'a';
    var ignore = true;
    final server = await mountMember(tester, () => model);
    server.handlers['model'] = (req, s) {
      if (!ignore) model = req['model'] as String;
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };
    expect(server.requests, isEmpty);
    await tester.tap(find.text('models'));
    await pumpFrames(tester);
    String? current() => tester.widget<Text>(find.byKey(const ValueKey('seat-current-model'))).data;
    expect(current(), 'First');
    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(current(), 'First');
    expect(find.text(appL10n.sessionModelMismatch), findsOneWidget);
    ignore = false;
    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(current(), 'Second');
    expect(find.text(appL10n.sessionModelMismatch), findsNothing);
    final ops = server.requests.where((r) => r['op'] != 'link');
    expect(ops.map((r) => r['op']), ['capabilities', 'model', 'capabilities', 'model', 'capabilities']);
    expect(ops.every((r) => r['key'] == 'codex/1'), isTrue);
    server.handlers['model'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'unsupported', 'message': 'unsupported'},
    });
    await tester.tap(find.byKey(const ValueKey('seat-model-a')));
    await pumpFrames(tester);
    expect(current(), 'Second');
    expect(find.text(appL10n.stateChatModelSwitchFailed), findsOneWidget);
    expect(find.text(appL10n.sessionModelMismatch), findsNothing);

    // A missing reply must not trap the user inside a modal route.
    server.handlers['model'] = (_, _) {};
    await tester.tap(find.byKey(const ValueKey('seat-model-a')));
    await tester.pump();
    await tester.tap(find.byTooltip(appL10n.commonClose));
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('seat-current-model')), findsNothing);
    await tester.pump(const Duration(seconds: 13));
    expect(server.requests.any((r) => r['op'] == 'close'), isFalse);
  });

  testWidgets('reopening mid-switch reuses the pending request and shows the host readback', (tester) async {
    var model = 'a';
    final server = await mountMember(tester, () => model);
    // Hold the switch reply so the request stays in flight across close/reopen.
    Map<String, Object?>? heldReq;
    FakeAgentSocket? heldSocket;
    server.handlers['model'] = (req, s) {
      heldReq = req;
      heldSocket = s;
    };
    String? current() => tester.widget<Text>(find.byKey(const ValueKey('seat-current-model'))).data;
    int ops(String op) => server.requests.where((r) => r['op'] == op).length;
    await tester.tap(find.text('models'));
    await pumpFrames(tester);
    expect(current(), 'First');
    expect(ops('capabilities'), 1);

    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(ops('model'), 1);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(find.byTooltip(appL10n.commonClose), findsOneWidget);
    // Selection is disabled while the switch is in flight.
    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(ops('model'), 1);

    // Close and reopen before the original reply lands.
    await tester.tap(find.byTooltip(appL10n.commonClose));
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('seat-current-model')), findsNothing);
    await tester.tap(find.text('models'));
    await pumpFrames(tester);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(find.byTooltip(appL10n.commonClose), findsOneWidget);
    // The reopen reuses the pending task: no extra model/capabilities round trips.
    expect(ops('model'), 1);
    expect(ops('capabilities'), 1);
    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(ops('model'), 1);
    expect(ops('capabilities'), 1);

    // The original switch succeeds; the host readback reports the new model.
    model = 'b';
    heldSocket!.push({
      'id': heldReq!['id'],
      'ok': true,
      'result': {'kind': 'switched'},
    });
    await pumpFrames(tester);
    expect(current(), 'Second');
    expect(find.text(appL10n.sessionModelMismatch), findsNothing);
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(ops('model'), 1);
    expect(ops('capabilities'), 2);
  });

  testWidgets('a timed-out switch can be refreshed and retried', (tester) async {
    var model = 'a';
    var hang = true;
    final server = await mountMember(tester, () => model);
    server.handlers['model'] = (req, s) {
      if (hang) return;
      model = req['model'] as String;
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };
    String? current() => tester.widget<Text>(find.byKey(const ValueKey('seat-current-model'))).data;
    int ops(String op) => server.requests.where((r) => r['op'] == op).length;
    await tester.tap(find.text('models'));
    await pumpFrames(tester);
    expect(current(), 'First');

    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    // Let the 12s config request timeout elapse.
    await tester.pump(const Duration(seconds: 13));
    await pumpFrames(tester);
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(find.text(appL10n.stateChatModelSwitchFailed), findsOneWidget);
    expect(current(), 'First');

    // Refresh is enabled again and re-reads the host without switching.
    final beforeRefresh = ops('capabilities');
    await tester.ensureVisible(find.text(appL10n.sessionModelRefresh));
    await tester.tap(find.text(appL10n.sessionModelRefresh));
    await pumpFrames(tester);
    expect(ops('capabilities'), beforeRefresh + 1);
    expect(current(), 'First');
    expect(find.text(appL10n.stateChatModelSwitchFailed), findsNothing);

    // Retrying the switch now succeeds and reads back the new model.
    hang = false;
    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(current(), 'Second');
    expect(find.text(appL10n.stateChatModelSwitchFailed), findsNothing);
    expect(find.text(appL10n.sessionModelMismatch), findsNothing);
  });

  testWidgets('a replacement host with the same seat and session key never joins an old switch', (tester) async {
    HiveModel? replacement;
    final original = await mountMember(tester, () => 'a', replacement: () => replacement);
    late VoidCallback reply;
    original.handlers['model'] = (req, socket) {
      reply = () => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'refused'},
      });
    };
    final container = ProviderScope.containerOf(tester.element(find.text('models')), listen: false);
    await tester.tap(find.text('models'));
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('seat-model-b')));
    await pumpFrames(tester);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);

    final next = FakeAgentServer();
    final client = next.client();
    addTearDown(client.close);
    next.handlers['capabilities'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'models': {'current': 'different-host'},
      },
    });
    replacement = roomWith(client);
    container.invalidate(hiveProvider);
    await pumpFrames(tester);
    expect(find.text('different-host'), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsNothing);
    reply();
    await pumpFrames(tester);
    expect(find.text('different-host'), findsOneWidget);
    expect(find.text(appL10n.stateChatModelSwitchFailed), findsNothing);
    expect(next.requests.where((r) => r['op'] != 'link').map((r) => r['op']), ['capabilities']);
  });

  group('Hive Antigravity member model catalog', () {
    const agy = 'acp:agy';
    const agyKey = 'acp:agy/1';
    const options = [
      {'id': 'a', 'label': 'First'},
      {'id': 'b', 'label': 'Second'},
    ];

    Finder model(String id) => find.byKey(ValueKey('seat-model-$id'));
    Finder unavailable(String id) => find.byKey(ValueKey('seat-unavailable-$id'));

    String? current(WidgetTester tester) => tester.widget<Text>(find.byKey(const ValueKey('seat-current-model'))).data;

    Future<FakeAgentServer> mount(WidgetTester tester, {required String Function() active, String? legacyRoute}) async {
      usePhoneView(tester);
      final server = FakeAgentServer();
      final client = server.client();
      addTearDown(client.close);
      final hive = roomWith(client, sources: hiveSample());

      void respond(String op, Map<String, Object?> Function(Map<String, Object?>) result) {
        server.handlers[op] = (req, socket) => socket.push({'id': req['id'], 'ok': true, 'result': result(req)});
      }

      // ACP keeps reporting the running session's old catalog across every
      // read, even after the gateway's active models change.
      respond(
        'capabilities',
        (req) => {
          'models': {
            'current': 'a',
            'options': req['key'] == agyKey
                ? options
                : [
                    {'id': 'a', 'label': 'DSH First'},
                    {'id': 'b', 'label': 'DSH Second'},
                  ],
          },
        },
      );
      respond(
        'channels',
        (_) => {
          'targets': [
            {'backend': agy, 'active': active()},
          ],
          'channels': [
            {
              'id': 'next',
              'name': 'Next',
              'transport': 'gateway',
              'uses': [if (active() == 'next') agy],
              'models': ['b', 'new'],
            },
            {
              'id': 'later',
              'name': 'Later',
              'transport': 'gateway',
              'uses': [if (active() == 'later') agy],
              'models': ['b', 'fresh'],
            },
            if (legacyRoute != null)
              {
                'id': legacyRoute,
                'name': 'Old',
                'transport': 'gateway',
                'uses': <String>[],
                'models': ['a', 'b'],
              },
          ],
        },
      );
      respond('list', (_) {
        final route = legacyRoute ?? active();
        return {
          'live': [
            {
              'key': agyKey,
              'backendId': agy,
              'sessionId': '1',
              'viaGateway': true,
              'activeChannel': {
                'id': route,
                'name': switch (route) {
                  'next' => 'Next',
                  'later' => 'Later',
                  _ => 'Old',
                },
                'transport': 'gateway',
              },
            },
          ],
        };
      });
      respond('model', (_) => {'kind': 'switched'});

      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: Builder(
              builder: (ctx) => Column(
                children: [
                  for (final (seat, label) in [(agy, 'AGY models'), ('dsh', 'DSH models')])
                    TextButton(
                      onPressed: () => showHiveSeatModelSheet(ctx, roomId: 'r2', seatId: seat),
                      child: Text(label),
                    ),
                ],
              ),
            ),
          ),
          overrides: [hiveProvider.overrideWith((_) => hive)],
        ),
      );
      await pumpFrames(tester);
      return server;
    }

    Future<void> open(WidgetTester tester, String label) async {
      await tester.tap(find.text(label));
      await pumpFrames(tester);
    }

    Future<void> tapRow(WidgetTester tester, Finder row) async {
      expect(row, findsOneWidget);
      await tester.ensureVisible(row);
      await tester.tap(row, warnIfMissed: false);
      await pumpFrames(tester);
    }

    testWidgets('refreshes the AGY channel catalog and leaves the other member alone', (tester) async {
      var active = 'next';
      final server = await mount(tester, active: () => active);
      Iterable<Map<String, Object?>> picks() => server.requests.where((req) => req['op'] == 'model');
      await open(tester, 'AGY models');

      expect(current(tester), 'First');
      expect(model('a'), findsNothing);
      expect(model('new'), findsNothing);
      expect(find.textContaining('Next'), findsOneWidget);
      expect(find.text(appL10n.channelSavedRestartHint), findsNothing);
      await tapRow(tester, unavailable('new'));
      expect(picks(), isEmpty);

      await tapRow(tester, model('b'));
      expect(picks(), hasLength(1));
      expect(picks().single['key'], agyKey);
      expect(picks().single['model'], 'b');
      expect(current(tester), 'First');
      expect(find.text(appL10n.sessionModelMismatch), findsOneWidget);

      // Switch the gateway route without changing what ACP reports.
      active = 'later';
      final before = server.requests.length;
      await tapRow(tester, find.text(appL10n.sessionModelRefresh));
      expect(server.requests.skip(before).map((req) => req['op']), containsAll(['channels', 'list', 'capabilities']));
      expect(current(tester), 'First');
      expect(model('a'), findsNothing);
      expect(model('b'), findsOneWidget);
      expect(unavailable('new'), findsNothing);
      expect(find.textContaining('Next'), findsNothing);
      expect(find.textContaining('Later'), findsOneWidget);
      expect(model('fresh'), findsNothing);
      expect(find.text(appL10n.sessionModelMismatch), findsNothing);
      await tapRow(tester, unavailable('fresh'));
      expect(picks(), hasLength(1));

      await tester.tap(find.byTooltip(appL10n.commonClose));
      await pumpFrames(tester);
      await open(tester, 'DSH models');
      expect(current(tester), 'DSH First');
      expect(model('a'), findsOneWidget);
      expect(model('b'), findsOneWidget);
      expect(unavailable('fresh'), findsNothing);
      expect(find.text(appL10n.channelSavedRestartHint), findsNothing);
      expect(server.requests.where((req) => req['op'] == 'capabilities').map((req) => req['key']).toSet(), {
        agyKey,
        'dsh/2',
      });
    });

    testWidgets('a route change between display and pick does not write a shared ID to the new route', (tester) async {
      var active = 'next';
      final server = await mount(tester, active: () => active);
      await open(tester, 'AGY models');
      expect(unavailable('new'), findsOneWidget);
      active = 'later';
      await tapRow(tester, model('b'));
      expect(server.requests.where((req) => req['op'] == 'model'), isEmpty);
      expect(unavailable('new'), findsNothing);
      expect(unavailable('fresh'), findsOneWidget);
      expect(current(tester), 'First');
    });

    testWidgets('without configured IDs refresh reads the seat CLI catalog and preserves legacy effort IDs', (
      tester,
    ) async {
      final server = await mount(tester, active: () => 'next');
      server.handlers['channels'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'channels': [
            {
              'id': 'next',
              'name': 'Next',
              'transport': 'gateway',
              'uses': [agy],
            },
          ],
        },
      });
      server.handlers['capabilities'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'models': {
            'current': 'a',
            'options': [
              ...options,
              {'id': 'gemini-helium-high', 'label': 'Helium High'},
            ],
          },
        },
      });
      var calls = 0;
      server.handlers['agy-models'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'models': [
            {
              'id': 'gemini-helium',
              'label': 'Helium',
              'efforts': ['high', 'low'],
            },
            {'id': 'new-${++calls}'},
          ],
        },
      });
      await open(tester, 'AGY models');
      expect(model('a'), findsNothing);
      expect(model('gemini-helium-high'), findsOneWidget);
      expect(model('gemini-helium-low'), findsNothing);
      expect(unavailable('new-1'), findsOneWidget);
      await tapRow(tester, find.text(appL10n.sessionModelRefresh));
      expect(unavailable('new-1'), findsNothing);
      expect(unavailable('new-2'), findsOneWidget);
      expect(server.requests.where((req) => req['op'] == 'model'), isEmpty);
    });

    testWidgets('a session on an old route shows the active catalog as unavailable until restart', (tester) async {
      final server = await mount(tester, active: () => 'next', legacyRoute: 'old');
      await open(tester, 'AGY models');

      expect(current(tester), 'First');
      expect(find.textContaining('Next'), findsOneWidget);
      expect(find.text(appL10n.channelSavedRestartHint), findsOneWidget);
      for (final id in ['a', 'b', 'new']) {
        expect(model(id), findsNothing);
      }
      expect(unavailable('a'), findsNothing);
      await tapRow(tester, unavailable('b'));
      await tapRow(tester, unavailable('new'));
      expect(server.requests.where((req) => req['op'] == 'model'), isEmpty);
    });
  });
}
