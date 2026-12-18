import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/state/risk_notice_store.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/hive/hive_mode_badge.dart';
import 'package:dsh_app/ui/hive/hive_page.dart' show hiveClockProvider;
import 'package:dsh_app/ui/hive/hive_panel.dart';
import 'package:dsh_app/ui/hive/hive_recipient.dart' show HiveDial;
import 'package:dsh_app/ui/hive/room_page.dart';
import 'package:dsh_app/ui/hive/room_side.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import 'hive_sample.dart';

class _TestRiskStore implements RiskNoticeStore {
  @override
  Future<bool> silenced(String id) async => false;

  @override
  Future<void> silence(String id) async {}
}

class _Settings extends SettingsController {
  @override
  AppSettings build() => const AppSettings(loaded: true, hiveAcross: true);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('RoomMemberRow shows model button beside HiveModeBadge, handles narrow width, and excludes self', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 2;
    tester.view.physicalSize = const Size(640, 1600); // 320dp narrow screen
    addTearDown(tester.view.reset);

    var modelTapped = 0;
    var modeTapped = 0;
    const member = HiveCell(
      id: 'pc:codex',
      device: 1,
      agent: 'codex',
      name: 'Codex Ultra Long Member Name',
      session: null, // dormant / asleep
      mode: 'auto',
    );
    const self = HiveCell(id: 'you', device: 0, agent: 'you', name: 'You');

    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Column(
            children: [
              RoomMemberRow(
                cell: member,
                place: '书房电脑',
                now: hiveNow,
                onModeTap: () => modeTapped++,
                onModelTap: () => modelTapped++,
              ),
              RoomMemberRow(
                cell: self,
                place: '这台手机',
                now: hiveNow,
                onModeTap: () => modeTapped++,
                onModelTap: () => modelTapped++,
              ),
            ],
          ),
        ),
      ),
    );
    await pumpFrames(tester);

    expect(tester.takeException(), isNull);
    expect(find.byType(HiveModeBadge), findsOneWidget);
    expect(find.byType(HiveSeatModelButton), findsOneWidget);
    expect(find.byKey(const ValueKey('room-member-model-pc:codex')), findsOneWidget);
    expect(find.byKey(const ValueKey('room-member-model-you')), findsNothing);
    expect(find.text(appL10n.shellPanelModel), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('room-member-model-pc:codex')));
    await pumpFrames(tester);
    expect(modelTapped, 1);
    expect(modeTapped, 0);

    await tester.tap(find.byType(HiveModeBadge));
    await pumpFrames(tester);
    expect(modeTapped, 1);
  });

  testWidgets('RoomPage members sheet, RoomSide, and HivePanel expose model entry for active and dormant members', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 2;
    tester.view.physicalSize = const Size(640, 1688); // 320dp narrow screen
    addTearDown(tester.view.reset);

    final watch = HiveWatch(AgentChannel(() => throw const DshClosedException('test')));
    final base = hiveSampleAcross(watch: watch);
    final pc = base[1];
    // Keep claude active (session != null) and leave codex dormant (no session).
    final sources = [
      base[0],
      HiveSource(
        host: pc.host,
        name: pc.name,
        phone: pc.phone,
        watch: watch,
        view: HiveHostView(
          id: pc.view.id,
          name: pc.view.name,
          agents: pc.view.agents,
          sessions: [hiveSession('claude/1', room: 'r9', mode: 'acceptEdits')],
          rooms: pc.view.rooms,
          talk: pc.view.talk,
        ),
      ),
    ];

    await tester.pumpWidget(
      testApp(
        overrides: [
          hiveSourcesProvider.overrideWith((ref) => sources),
          settingsProvider.overrideWith(_Settings.new),
          hiveClockProvider.overrideWithValue(() => hiveNow),
          riskNoticeStoreProvider.overrideWithValue(_TestRiskStore()),
        ],
        const RoomPage(room: 'r9'),
      ),
    );
    await pumpFrames(tester);

    // 1) RoomPage members sheet: active (dsh, claude) and dormant (codex) get model buttons beside HiveModeBadge.
    await tester.tap(find.byType(HiveDial));
    await pumpFrames(tester);
    expect(tester.takeException(), isNull);
    expect(find.byType(RoomMemberRow), findsNWidgets(3));
    expect(find.byType(HiveModeBadge), findsNWidgets(3));
    expect(find.byType(HiveSeatModelButton), findsNWidgets(3));
    Navigator.of(tester.element(find.byType(RoomMemberRow).first)).pop();
    await pumpFrames(tester);

    // 2) RoomSide: active and dormant members get model buttons without crowding out HiveModeBadge.
    await tester.tap(find.text('出差 App 上线'));
    await pumpFrames(tester);
    expect(tester.takeException(), isNull);
    expect(find.descendant(of: find.byType(RoomSide), matching: find.byType(HiveModeBadge)), findsNWidgets(3));
    expect(find.descendant(of: find.byType(RoomSide), matching: find.byType(HiveSeatModelButton)), findsNWidgets(3));

    // The panel harness has a different set of ProviderScope overrides.
    await tester.pumpWidget(const SizedBox.shrink());
    // 3) HivePanel: dormant room member keeps both HiveModeBadge and HiveSeatModelButton; standalone cell has none.
    final model = HiveModel.of(sources);
    final dormantCodex = model.cells.values.firstWhere((c) => c.agent == 'codex' && c.session == null);
    final standaloneAgy = model.cells.values.firstWhere((c) => c.agent == 'acp:agy');
    expect(model.room('r9')?.cells.values, contains(dormantCodex.id));

    await tester.pumpWidget(
      testApp(
        overrides: [
          hiveSourcesProvider.overrideWith((ref) => sources),
          riskNoticeStoreProvider.overrideWithValue(_TestRiskStore()),
        ],
        Scaffold(
          body: Stack(
            children: [
              HivePanel(model: model, cell: dormantCodex.id, device: null, now: hiveNow, onClose: () {}),
            ],
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    expect(tester.takeException(), isNull);
    expect(find.descendant(of: find.byType(HivePanel), matching: find.byType(HiveModeBadge)), findsOneWidget);
    expect(
      find.byKey(ValueKey('hive-panel-model-${dormantCodex.id}')),
      findsOneWidget,
    );

    await tester.pumpWidget(
      testApp(
        overrides: [
          hiveSourcesProvider.overrideWith((ref) => sources),
          riskNoticeStoreProvider.overrideWithValue(_TestRiskStore()),
        ],
        Scaffold(
          body: Stack(
            children: [
              HivePanel(model: model, cell: standaloneAgy.id, device: null, now: hiveNow, onClose: () {}),
            ],
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    expect(tester.takeException(), isNull);
    expect(find.descendant(of: find.byType(HivePanel), matching: find.byType(HiveSeatModelButton)), findsNothing);
  });
}
