import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/session_detail_state.dart';
import 'package:dsh_app/ui/session/conversation_panes.dart';
import 'package:dsh_app/ui/session/session_detail_page.dart';
import 'package:dsh_client/dsh_client.dart' show TodoItem;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

class _Panels extends SessionPanelsController {
  _Panels(super.sessionId, this.initial);
  final SessionPanels initial;
  @override
  SessionPanels build() => initial;
  void update(SessionPanels value) => state = value;
}

void main() {
  setUpAll(loadTestFonts);
  final l = lookupL10n(AppLocale.zhCN);
  late _Panels panels;
  Future<void> open(WidgetTester tester, SessionPanels initial) async {
    usePhoneView(tester);
    const id = 'private-session';
    final harness = ChatHarness(
      session: id,
      states: const {
        id: ChatState(loading: false, todos: [TodoItem('日志中的待办', 'pending')]),
      },
    );
    await tester.pumpWidget(
      testApp(
        Scaffold(body: ConversationPane.ofTab(SessionTab.progress).build(id)),
        overrides: [
          ...harness.overrides,
          sessionPanelsProvider.overrideWith2((id) => panels = _Panels(id, initial)),
        ],
      ),
    );
    await pumpFrames(tester);
    addTearDown(() async => tester.pumpWidget(const SizedBox.shrink()));
  }

  testWidgets('progress prefers current todos, uses the log only when absent and respects an explicit clear', (
    tester,
  ) async {
    await open(
      tester,
      const SessionPanels(
        goal: SessionGoal(objective: '目标', phase: 'blocked', blockedReason: '等审批', roundsStarted: 2, maxRounds: 8),
        planActive: true,
        todos: [TodoItem('已读', 'completed'), TodoItem('待验证', 'in_progress')],
      ),
    );
    expect(find.text(l.hubSessionBlockedReason('等审批')), findsOneWidget);
    expect(find.text(l.hubSessionTurnOf(2, 8)), findsOneWidget);
    expect(find.text(l.hubSessionPlanMode), findsOneWidget);
    expect(find.text('已读'), findsOneWidget);
    expect(find.text('待验证'), findsOneWidget);
    expect(find.text('日志中的待办'), findsNothing);
    expect(find.textContaining('private-session'), findsNothing);
    panels.update(SessionPanels.empty);
    await pumpFrames(tester);
    expect(find.byType(TodoListSection), findsOneWidget);
    expect(find.text('日志中的待办'), findsOneWidget);
    panels.update(const SessionPanels(todos: []));
    await pumpFrames(tester);
    expect(find.byType(TodoListSection), findsNothing);
    expect(find.text(l.hubSessionNoGoal), findsOneWidget);
    expect(find.text(l.hubSessionGoalHint), findsOneWidget);
  });

  testWidgets('a pending plan by itself remains visible', (tester) async {
    await open(tester, const SessionPanels(planPending: true, todos: []));
    expect(find.byType(TodoListSection), findsNothing);
    expect(find.text(l.hubSessionPlanSwitching), findsOneWidget);
  });
}
