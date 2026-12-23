import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_lane_page.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/session/agent_conversation_panel.dart';
import 'package:dsh_app/ui/session/session_detail_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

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
  late NativePageViews views;
  late _Chat chat;
  late _Host host;
  late _Pane pane;
  Future<void> open(
    WidgetTester tester,
    String tab,
    List<Map<String, Object?>> events, {
    bool native = true,
    bool fail = false,
  }) async {
    usePhoneView(tester);
    views = NativePageViews(tester)..failAction = fail;
    host = _Host();
    pane = _Pane(tab);
    chat = _Chat()..log.reset(events);
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: AgentConversationPanel()),
        overrides: [
          activeHostProvider.overrideWith(() => host),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
          agentBackendsProvider.overrideWith((ref) async => null),
          agentChatProvider.overrideWith(() => chat),
          agentPaneProvider.overrideWith(() => pane),
          nativeActionsProvider.overrideWithValue(native),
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

  testWidgets('native progress reports blocked reason, budget and todos without repainting on unrelated pushes', (
    tester,
  ) async {
    await open(tester, AgentConversationPanel.progress, progress);
    expect(find.byType(GoalCard), findsNothing);
    final rows = views.actionRows();
    expect(rows.first['hint'], contains('等测试'));
    expect(rows.first['hint'], contains('80 / 200'));
    expect(rows[1]['fraction'], 0.25);
    expect(rows.skip(2).map((r) => r['hint']), [
      l.commonCompleted,
      l.commonInProgress,
      l.hubSessionNotStarted,
      l.hubSessionNotStarted,
    ]);
    expect(
      rows.every((r) => r['info'] == true && r['enabled'] == false && (r['label'] as String).trim().isNotEmpty),
      isTrue,
    );
    final original = views.action;
    chat.push();
    await pumpFrames(tester);
    expect(views.action, same(original));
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
    expect(views.actionRows()[1]['fraction'], 1);
    expect(views.actionRows().last['label'], '结束');
  });

  testWidgets('latest plan is open, retired picks cannot toggle it and the native reader gets the whole document', (
    tester,
  ) async {
    await open(tester, AgentConversationPanel.progress, [
      _plan('private-old', '# 旧计划\n\n不应预览'),
      {'type': 'question.settled', 'requestId': 'private-old'},
      _plan('private-new', '# 新计划\n\n- **准备** `run`\n\n${'🙂' * 400}最后一段'),
    ]);
    final first = views.action!['revision'] as int;
    expect(views.actionRows().first['hint'], contains(l.agentPlanOpen));
    expect(views.actionRows()[1]['hint'], contains('准备 run'));
    expect(views.action.toString(), isNot(contains('最后一段')));
    expect(views.action.toString(), isNot(contains('不应预览')));
    expect(views.action.toString(), isNot(contains('private-')));
    await views.actionPick('新计划');
    expect(views.actionRows(), hasLength(2));
    await views.actionPick('旧计划', revision: first);
    expect(views.actionRows(), hasLength(2));
    await views.actionPick('新计划');
    Map? full;
    views.messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/message_selection');
      final channel = MethodChannel('dsh/native/message_selection/${args['id']}');
      views.messenger.setMockMethodCallHandler(channel, (call) async {
        full = call.arguments as Map;
        return null;
      });
      addTearDown(() => views.messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    await views.actionPick(l.agentPlanReviewExpand);
    await pumpFrames(tester);
    expect(full?['text'], endsWith('最后一段'));
    expect(full?['spans'], isNotEmpty);
  });

  testWidgets('a single long heading cannot bypass the native preview limit', (tester) async {
    await open(tester, AgentConversationPanel.progress, [_plan('private', '# ${'🙂' * 420}全文末尾')]);
    expect(views.actionRows().first['label'], '${'🙂' * 80}…');
    expect(views.action.toString(), isNot(contains('全文末尾')));
  });

  testWidgets('an unknown relay endpoint does not expose an internal id', (tester) async {
    await open(tester, AgentConversationPanel.subagents, [
      _lane('something', '检查'),
      {
        'type': 'agent.message',
        'message': {'messageId': 'test', 'from': 'private-missing', 'text': '问候'},
      },
    ]);
    expect(views.actionRows().last['hint'], contains(l.agentLaneTitle));
    expect(views.action.toString(), isNot(contains('private-missing')));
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
    final rows = views.actionRows();
    expect(rows.map((r) => r['label']), ['另一项', '主任务', '↳ 检查', '已通知']);
    expect(rows[2]['hint'], contains(l.agentLaneTools(3)));
    expect(rows[2]['hint'], contains('Bash'));
    expect(rows.last['hint'], contains(l.agentRelayDelivered));
    expect(views.action.toString(), isNot(contains('private-')));
    await views.actionPick('已通知');
    expect(find.byType(AgentLanePage), findsNothing);
    await views.actionPick('↳ 检查');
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

  testWidgets('same labels cannot reuse a pick after replacement or same-frame host round trip', (tester) async {
    final events = [_lane('private', '同名')];
    await open(tester, AgentConversationPanel.subagents, events);
    final revision = views.action!['revision'] as int;
    chat.log.reset(events);
    chat.push();
    await pumpFrames(tester);
    expect(views.action!['revision'], greaterThan(revision));
    await views.actionPick('同名', revision: revision);
    final before = views.action!['revision'] as int;
    host.select(const HostRef.ssh('away'));
    host.select(HostRef.local);
    await views.actionPick('同名', revision: before);
    expect(find.byType(AgentLanePage), findsNothing);
  });

  testWidgets('an outgoing tab no longer opens lanes, even before the next frame', (tester) async {
    await open(tester, AgentConversationPanel.subagents, [...progress, _lane('one', '查找')]);
    pane.select(AgentConversationPanel.progress);
    await views.actionPick('查找');
    await pumpFrames(tester);
    expect(find.byType(AgentLanePage), findsNothing);
    expect(views.actionRows().first['label'], '上线准备');
  });

  testWidgets('failure offers a native retry, not a second progress implementation', (tester) async {
    await open(tester, AgentConversationPanel.progress, progress, fail: true);
    expect(find.byType(GoalCard), findsNothing);
    views.failAction = false;
    await tester.tap(find.byKey(const ValueKey('native-action-retry')));
    await pumpFrames(tester);
    expect(views.actionRows().first['label'], '上线准备');
  });

  testWidgets('non-Android progress and lanes still use their Flutter controls', (tester) async {
    await open(tester, AgentConversationPanel.progress, [...progress, _lane('test', '查找')], native: false);
    expect(find.byType(GoalCard), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('agent-pane-subagents')));
    await pumpFrames(tester);
    expect(find.text('查找'), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);
  });
}
