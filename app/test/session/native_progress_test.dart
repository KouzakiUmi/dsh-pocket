import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/session_detail_state.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/session/conversation_panes.dart';
import 'package:dsh_app/ui/session/session_detail_page.dart';
import 'package:dsh_client/dsh_client.dart' show TodoItem;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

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
  late NativePageViews views;
  late _Panels panels;
  Future<void> open(WidgetTester tester, SessionPanels initial, {bool native = true, bool fail = false}) async {
    usePhoneView(tester);
    views = NativePageViews(tester)..failAction = fail;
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
          nativeActionsProvider.overrideWithValue(native),
        ],
      ),
    );
    await pumpFrames(tester);
    addTearDown(() async => tester.pumpWidget(const SizedBox.shrink()));
  }

  testWidgets('native progress prefers current todos, uses the log only when absent and respects an explicit clear', (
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
    final rows = views.actionRows();
    expect(rows.first['hint'], contains(l.hubSessionBlockedReason('等审批')));
    expect(rows.first['hint'], contains(l.hubSessionTurnOf(2, 8)));
    expect(rows[1]['label'], l.hubSessionPlanMode);
    expect(rows[2]['fraction'], 0.5);
    expect(rows.last['hint'], l.commonInProgress);
    expect(rows.every((r) => r['info'] == true && r['enabled'] == false), isTrue);
    expect(views.action.toString(), isNot(contains('日志中的待办')));
    expect(views.action.toString(), isNot(contains('private-session')));
    panels.update(SessionPanels.empty);
    await pumpFrames(tester);
    expect(views.actionRows().last['label'], '日志中的待办');
    panels.update(const SessionPanels(todos: []));
    await pumpFrames(tester);
    expect(views.actionRows(), isEmpty);
    expect(views.action!['title'], l.hubSessionNoGoal);
    expect(views.action!['detail'], l.hubSessionGoalHint);
  });

  testWidgets('a pending plan by itself is visible after native retry', (tester) async {
    await open(tester, const SessionPanels(planPending: true, todos: []), fail: true);
    expect(find.byType(TodoListSection), findsNothing);
    views.failAction = false;
    await tester.tap(find.byKey(const ValueKey('native-action-retry')));
    await pumpFrames(tester);
    expect(views.actionRows().single['label'], l.hubSessionPlanSwitching);
  });

  testWidgets('non-Android progress keeps its list', (tester) async {
    await open(tester, SessionPanels.empty, native: false);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(TodoListSection), findsOneWidget);
    expect(find.text('日志中的待办'), findsOneWidget);
  });
}
