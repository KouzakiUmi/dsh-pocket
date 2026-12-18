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

HiveModel roomWith(DshClient client, {List<HiveSession>? sessions, bool direct = true}) {
  final sources = hiveSampleAcross();
  final pc = sources[1];
  return HiveModel.of([
    sources.first,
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
}
