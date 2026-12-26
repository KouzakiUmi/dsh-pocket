import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/agents/agent_widgets.dart' show AgentRow;
import 'package:dsh_app/ui/chat/agent/agent_cards.dart' show AgentPlanWell;
import 'package:dsh_app/ui/chat/agent/agent_lane_page.dart';
import 'package:dsh_app/ui/common/list_page_row.dart' show ListPageRow;
import 'package:dsh_app/ui/session/agent_conversation_panel.dart';
import 'package:dsh_app/ui/session/session_detail_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;
  @override
  void select(HostRef host) => state = host;
}

class _Chat extends AgentChatController {
  final log = AgentTranscript();
  int revision = 0;
  @override
  AgentChatView build() => AgentChatView(
    backendId: 'claude',
    transcript: log,
    revision: ++revision,
    session: const AgentLiveSession(
      key: 'private-key',
      sessionId: 'private-id',
      backendId: 'claude',
      cwd: '/private',
      status: 'idle',
    ),
  );
  void push() => state = build();
  @override
  Future<AgentSubagentPage?> subagentHistory(String agentId, {AgentSubagentPage? before}) async => null;
}

class _Pane extends AgentPaneController {
  _Pane(this.pane);
  final String pane;
  @override
  String build() => pane;
}

Map<String, Object?> _lane(String id, String label, {String? parent}) => {
  'type': 'subagent.start',
  'agentId': id,
  'parentCallId': 'call-$id',
  'parentAgentId': ?parent,
  'description': label,
  'kind': 'worker',
  'model': 'demo',
};

Map<String, Object?> _plan(String id, String text) => {
  'type': 'question.request',
  'request': {
    'requestId': id,
    'questions': [
      {
        'question': '继续？',
        'detail': text,
        'intent': {'kind': 'plan-review'},
      },
    ],
  },
};

void main() {
  setUpAll(loadTestFonts);
  final l = lookupL10n(AppLocale.zhCN);
  late _Chat chat;
  Future<void> open(
    WidgetTester tester,
    String tab,
    List<Map<String, Object?>> events,
  ) async {
    usePhoneView(tester);
    chat = _Chat()..log.reset(events);
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: AgentConversationPanel()),
        overrides: [
          activeHostProvider.overrideWith(_Host.new),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
          agentBackendsProvider.overrideWith((ref) async => null),
          agentChatProvider.overrideWith(() => chat),
          agentPaneProvider.overrideWith(() => _Pane(tab)),
        ],
      ),
    );
    await pumpFrames(tester);
    addTearDown(() async {
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
    });
  }

  final progress = <Map<String, Object?>>[
    {
      'type': 'goal.change',
      'goal': {
        'objective': '上线准备',
        'phase': 'blocked',
        'blockedReason': {'message': '等测试'},
        'budget': {'tokensUsed': 80, 'tokenBudget': 200, 'timeUsedSeconds': 90},
      },
    },
    {
      'type': 'todo.write',
      'items': [
        {'status': 'completed', 'content': '构建'},
        {'status': 'in_progress', 'content': '验证'},
        {'status': 'pending', 'content': '发布'},
        {'status': 'pending', 'content': '  '},
      ],
    },
  ];

  testWidgets('progress reports blocked reason, budget and updated todos', (
    tester,
  ) async {
    await open(tester, AgentConversationPanel.progress, progress);
    final goal = tester.widget<GoalCard>(find.byType(GoalCard));
    expect(goal.blockedReason, '等测试');
    expect(goal.meta, contains(l.agentControlGoalBudget('80', '200')));
    final todos = tester.widget<TodoListSection>(find.byType(TodoListSection)).todos;
    expect(todos.take(3).map((item) => item.status), ['completed', 'in_progress', 'pending']);
    chat.log.apply([
      {
        'type': 'todo.write',
        'items': [
          {'content': '结束', 'status': 'completed'},
        ],
      },
    ]);
    chat.push();
    await pumpFrames(tester);
    expect(tester.widget<TodoListSection>(find.byType(TodoListSection)).todos.single.status, 'completed');
    expect(find.text('结束'), findsOneWidget);
  });

  testWidgets('the latest plan starts open and the earlier plan can be opened separately', (
    tester,
  ) async {
    await open(tester, AgentConversationPanel.progress, [
      _plan('private-old', '# 旧计划\n\n不应预览'),
      {'type': 'question.settled', 'requestId': 'private-old'},
      _plan('private-new', '# 新计划\n\n- **准备** `run`\n\n${'🙂' * 400}最后一段'),
    ]);
    final well = find.byType(AgentPlanWell);
    expect(tester.widget<AgentPlanWell>(well).text, endsWith('最后一段'));
    expect(find.textContaining('private-'), findsNothing);
    await tester.tap(find.text('新计划').first);
    await pumpFrames(tester);
    expect(well, findsNothing);
    await tester.tap(find.text('旧计划'));
    await pumpFrames(tester);
    expect(tester.widget<AgentPlanWell>(well).text, endsWith('不应预览'));
  });

  testWidgets('an unknown relay endpoint does not expose an internal id', (tester) async {
    await open(tester, AgentConversationPanel.subagents, [
      _lane('something', '检查'),
      {
        'type': 'agent.message',
        'message': {'messageId': 'test', 'from': 'private-missing', 'text': '问候'},
      },
    ]);
    expect(find.textContaining(l.agentLaneTitle), findsWidgets);
    expect(find.textContaining('private-missing'), findsNothing);
  });

  testWidgets('newest families stay together, relay rows are read-only and a child opens its own conversation', (
    tester,
  ) async {
    await open(tester, AgentConversationPanel.subagents, [
      _lane('private-one', '主任务'),
      _lane('private-two', '另一项'),
      _lane('private-three', '检查', parent: 'private-one'),
      {
        'type': 'subagent.progress',
        'agentId': 'private-three',
        'lastTool': 'Bash',
        'usage': {'toolUses': 3},
      },
      {
        'type': 'agent.message',
        'message': {
          'messageId': 'private-relay',
          'from': 'private-one',
          'to': 'private-three',
          'state': 'delivered',
          'text': '已通知',
        },
      },
    ]);
    final rows = tester.widgetList<AgentRow>(find.byType(AgentRow));
    expect(rows.map((r) => r.title), ['另一项', '主任务', '检查']);
    expect(find.textContaining(l.agentLaneTools(3)), findsOneWidget);
    expect(find.textContaining('Bash'), findsOneWidget);
    final relay = tester.widget<ListPageRow>(find.widgetWithText(ListPageRow, '已通知'));
    expect(relay.onTap, isNull);
    expect(find.textContaining(l.agentRelayDelivered), findsOneWidget);
    expect(find.textContaining('private-'), findsNothing);
    await tester.tap(find.text('检查'));
    await pumpFrames(tester);
    expect(tester.widget<AgentLanePage>(find.byType(AgentLanePage)).callId, 'call-private-three');
  });

  testWidgets('replacement between push and the first frame cannot claim the opened page', (tester) async {
    final events = [_lane('private', '同名')];
    await open(tester, AgentConversationPanel.subagents, events);
    final context = tester.element(find.byType(AgentConversationPanel));
    expect(AgentLanePage.open(context, 'call-private'), isTrue);
    chat.log.reset(events);
    chat.push();
    await pumpFrames(tester);
    expect(find.text(l.botsFullTextChanged), findsOneWidget);
  });

  testWidgets('a replaced subagent with the same label cannot reuse an old tap', (tester) async {
    final events = [_lane('private', '同名')];
    await open(tester, AgentConversationPanel.subagents, events);
    final openOld = tester.widget<AgentRow>(find.byType(AgentRow)).onTap!;
    chat.log.reset(events);
    chat.push();
    await pumpFrames(tester);
    openOld();
    await pumpFrames(tester);
    expect(find.byType(AgentLanePage), findsNothing);
  });

  testWidgets('progress and subagents can be opened in the same conversation', (tester) async {
    await open(tester, AgentConversationPanel.progress, [...progress, _lane('test', '查找')]);
    expect(find.byType(GoalCard), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('agent-pane-subagents')));
    await pumpFrames(tester);
    expect(find.text('查找'), findsOneWidget);
  });
}
