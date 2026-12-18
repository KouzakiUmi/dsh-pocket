import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/ui/hive/hive_model_sheet.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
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

  testWidgets('member model selection confirms the host state without attaching or sending a message', (tester) async {
    usePhoneView(tester);
    final server = FakeAgentServer();
    final client = server.client();
    addTearDown(client.close);
    var model = 'a';
    var ignore = true;
    server.handlers['capabilities'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'models': {
          'current': model,
          'options': [
            {'id': 'a', 'label': 'First'},
            {'id': 'b', 'label': 'Second'},
          ],
        },
      },
    });
    server.handlers['model'] = (req, s) {
      if (!ignore) model = req['model'] as String;
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };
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
        overrides: [hiveProvider.overrideWith((ref) => hive)],
      ),
    );
    await pumpFrames(tester);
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
}
