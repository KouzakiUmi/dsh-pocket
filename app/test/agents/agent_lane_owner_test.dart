// A subagent's lane page belongs to the conversation and the subagent it was
// opened on. Another conversation taking the screen may hold a lane under the
// same call id: its text is not shown, its subagent is not stopped, and a
// saved conversation that arrives late is dropped. Losing the Host, its
// session or the connection keeps the page usable.
//
//   flutter test test/agents/agent_lane_owner_test.dart

import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_lane_page.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/agent_chat_screen.dart';
import 'package:dsh_app/ui/chat/widgets/assistant_message.dart';
import 'package:dsh_app/ui/providers/provider_widgets.dart' show FormSmallButton;
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

const _callId = 'call-1';

const _sessionA = AgentLiveSession(key: 'claude/a', backendId: 'claude', sessionId: 'a', cwd: '/work', status: 'idle');
const _sessionB = AgentLiveSession(key: 'claude/b', backendId: 'claude', sessionId: 'b', cwd: '/work', status: 'idle');

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

/// The lane page's chat: what it shows, and what it asks the Host for.
class _Chat extends AgentChatController {
  _Chat({this.transcript, this.connected = true, this.subagents = true});

  AgentTranscript? transcript;
  AgentLiveSession? session = _sessionA;
  ({String sessionId, String cwd, String title})? saved;
  bool connected;
  bool subagents;
  bool history = true;
  int visit = 0;
  int revision = 0;

  final asked = <({String agentId, AgentSubagentPage? before})>[];
  final answers = <Completer<AgentSubagentPage?>>[];
  final stopped = <String>[];

  AgentChatView _view() => AgentChatView(
    backendId: 'claude',
    transcript: transcript ?? AgentTranscript(),
    revision: ++revision,
    session: session,
    saved: saved,
    capabilities: AgentSessionCapabilities(subagents: subagents, subagentHistory: history),
    connected: connected,
    conversation: visit,
  );

  @override
  AgentChatView build() => _view();

  /// The same conversation, shown differently.
  void update({
    AgentTranscript? transcript,
    AgentLiveSession? session,
    bool clearSession = false,
    ({String sessionId, String cwd, String title})? saved,
    bool clearSaved = false,
    bool? connected,
  }) {
    this.transcript = transcript ?? this.transcript;
    this.session = clearSession ? null : (session ?? this.session);
    this.saved = clearSaved ? null : (saved ?? this.saved);
    this.connected = connected ?? this.connected;
    state = _view();
  }

  /// Another conversation takes the screen.
  void switchTo({AgentTranscript? transcript, AgentLiveSession? session = _sessionB}) {
    visit++;
    this.transcript = transcript;
    this.session = session;
    saved = null;
    state = _view();
  }

  @override
  Future<AgentSubagentPage?> subagentHistory(String agentId, {AgentSubagentPage? before}) {
    asked.add((agentId: agentId, before: before));
    final answer = Completer<AgentSubagentPage?>();
    answers.add(answer);
    return answer.future;
  }

  @override
  Future<void> stopSubagent(String agentId) async {
    stopped.add(agentId);
  }
}

/// The conversation as the main agent ran it: the call that started a
/// subagent, and what of the subagent's own talk live traffic carried.
AgentTranscript _talk({String agentId = 'agent-a', String laneText = ''}) => AgentTranscript()
  ..reset([
    {
      'type': 'tool.call',
      'callId': _callId,
      'seq': 2,
      'turn': 1,
      'name': 'Agent',
      'argsJson': jsonEncode({'description': '审查改动', 'prompt': '检查登录流程'}),
    },
    {'type': 'subagent.start', 'agentId': agentId, 'parentCallId': _callId, 'description': '审查改动'},
    if (laneText.isNotEmpty)
      {
        'type': 'assistant.message',
        'attemptId': 'lane-$agentId',
        'seq': 40,
        'parentCallId': _callId,
        'blocks': [
          {'type': 'text', 'text': laneText},
        ],
      },
  ]);

/// A page of the subagent's saved conversation: one reply per [text].
AgentSubagentPage _page(List<String> texts, {int firstSeq = 10, bool hasOlder = false, String? cursor}) =>
    AgentSubagentPage(
      events: [
        for (var i = 0; i < texts.length; i++)
          {
            'type': 'assistant.message',
            'attemptId': 'saved-${texts[i]}',
            'seq': firstSeq + i,
            'blocks': [
              {'type': 'text', 'text': texts[i]},
            ],
          },
      ],
      hasOlder: hasOlder,
      sourceCursor: cursor,
    );

class _Rig {
  _Rig(this.tester, {AgentTranscript? transcript, bool connected = true, bool subagents = true})
    : chat = _Chat(transcript: transcript, connected: connected, subagents: subagents) {
    usePhoneView(tester);
    mockClipboard(tester);
  }

  final WidgetTester tester;
  final host = _Host(HostRef.local);
  final _Chat chat;

  Future<void> open() async {
    await tester.pumpWidget(
      testApp(
        const AgentLanePage(callId: _callId),
        overrides: [
          activeHostProvider.overrideWith(() => host),
          activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
          agentBackendsProvider.overrideWith((ref) async => null),
          modelChannelsProvider.overrideWith((ref) async => null),
          agentChatProvider.overrideWith(() => chat),
          settingsProvider.overrideWith(() => TestSettings()),
        ],
      ),
    );
    await pumpFrames(tester);
    addTearDown(() async {
      await tester.pumpWidget(const SizedBox.shrink());
      for (final answer in chat.answers) {
        if (!answer.isCompleted) answer.complete(null);
      }
    });
  }

  List<String> get replies =>
      tester.widgetList<AssistantMessage>(find.byType(AssistantMessage)).map((w) => w.item.text).toList();
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  Finder notice() => find.text(zh.botsFullTextChanged);

  testWidgets('chat keeps its opener across pushes, but not across conversations', (tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    final chat = _Chat(transcript: _talk(laneText: 'first'));
    final harness = ChatHarness(
      extra: [
        agentChatProvider.overrideWith(() => chat),
        agentBackendsProvider.overrideWith((ref) async => null),
        modelChannelsProvider.overrideWith((ref) async => null),
      ],
    );
    await tester.pumpWidget(testApp(const AgentChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    addTearDown(() async => tester.pumpWidget(const SizedBox.shrink()));
    AgentChatList list() => tester.widget<AgentChatList>(find.byType(AgentChatList));
    final first = list().onOpenSubagent!;
    chat.update();
    await pumpFrames(tester);
    expect(list().onOpenSubagent, same(first));
    chat.switchTo(transcript: _talk(laneText: 'second'));
    expect(first(_callId), isFalse);
    await pumpFrames(tester);
    expect(list().onOpenSubagent!(_callId), isTrue);
    await pumpFrames(tester);
    expect(find.byType(AgentLanePage), findsOneWidget);
    expect(notice(), findsNothing);
  });

  testWidgets('a lane reads its saved conversation in order and pages older on request', (tester) async {
    final rig = _Rig(tester, transcript: _talk());
    await rig.open();
    expect(rig.chat.asked.map((a) => a.agentId), ['agent-a']);
    expect(rig.chat.asked.single.before, isNull);

    final recent = _page(['saved recent'], hasOlder: true, cursor: 'c1');
    rig.chat.answers.single.complete(recent);
    await pumpFrames(tester);
    expect(rig.replies, ['saved recent']);
    expect(notice(), findsNothing);

    await tester.tap(find.text(zh.agentLaneEarlier));
    await pumpFrames(tester);
    expect(rig.chat.asked, hasLength(2));
    expect(rig.chat.asked.last.before, same(recent));

    rig.chat.answers.last.complete(_page(['saved oldest'], firstSeq: 2));
    await pumpFrames(tester);
    expect(rig.replies, ['saved oldest', 'saved recent']);
    expect(find.text(zh.agentLaneEarlier), findsNothing);

    // What live traffic carries afterwards shows below what was saved.
    rig.chat.update(transcript: _talk(laneText: 'live reply'));
    await pumpFrames(tester);
    expect(rig.replies, ['saved oldest', 'saved recent', 'live reply']);
    expect(notice(), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a saved conversation that arrives after another conversation took the screen is not shown', (
    tester,
  ) async {
    final rig = _Rig(tester, transcript: _talk());
    await rig.open();
    expect(rig.chat.asked, hasLength(1));

    // Same call id and subagent id, another conversation.
    rig.chat.switchTo(transcript: _talk(laneText: 'lane of the other conversation'));
    await pumpFrames(tester);
    expect(notice(), findsOneWidget);
    expect(rig.replies, isEmpty);

    rig.chat.answers.single.complete(_page(['late page of the first conversation']));
    await pumpFrames(tester);
    expect(rig.replies, isEmpty);
    expect(find.text('lane of the other conversation'), findsNothing);
    expect(rig.chat.asked, hasLength(1));

    // Back on the first conversation: the first visit stays retired.
    rig.chat.switchTo(
      transcript: _talk(laneText: 'lane of the first conversation'),
      session: _sessionA,
    );
    await pumpFrames(tester);
    expect(notice(), findsOneWidget);
    expect(rig.replies, isEmpty);
    expect(tester.takeException(), isNull);
  });

  testWidgets('stop reaches only the subagent the page was opened on', (tester) async {
    final rig = _Rig(tester, transcript: _talk(laneText: 'working'));
    await rig.open();
    expect(rig.chat.asked, isEmpty);
    await tester.tap(find.text(zh.commonStop));
    await pumpFrames(tester);
    expect(rig.chat.stopped, ['agent-a']);

    final stop = tester.widget<FormSmallButton>(find.byType(FormSmallButton)).onPressed!;
    rig.chat.switchTo(transcript: _talk(laneText: 'other conversation subagent'));
    stop();
    await pumpFrames(tester);
    expect(find.text(zh.commonStop), findsNothing);
    expect(find.text('other conversation subagent'), findsNothing);
    expect(rig.chat.stopped, ['agent-a']);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a reconnect retires the original history request without blocking the new one', (tester) async {
    final rig = _Rig(tester, transcript: _talk());
    await rig.open();
    final old = rig.chat.answers.single;
    rig.chat.update(connected: false);
    rig.chat.update(connected: true);
    await pumpFrames(tester);
    expect(rig.chat.answers, hasLength(2));
    rig.chat.answers.last.complete(_page(['current']));
    old.complete(_page(['stale']));
    await pumpFrames(tester);
    expect(rig.replies, ['current']);
  });

  testWidgets('revoking history retires a read even if restored before the next frame', (tester) async {
    final rig = _Rig(tester, transcript: _talk());
    await rig.open();
    final old = rig.chat.answers.single;
    rig.chat
      ..history = false
      ..update();
    rig.chat
      ..history = true
      ..update();
    await pumpFrames(tester);
    expect(rig.chat.answers, hasLength(2));
    old.complete(_page(['retired']));
    rig.chat.answers.last.complete(_page(['restored']));
    await pumpFrames(tester);
    expect(rig.replies, ['restored']);
  });

  testWidgets('old stop cannot act after completion, reconnect or same-id lane replacement', (tester) async {
    final talk = _talk(laneText: 'working');
    final rig = _Rig(tester, transcript: talk);
    await rig.open();
    final stop = tester.widget<FormSmallButton>(find.byType(FormSmallButton)).onPressed!;
    talk.lanes[_callId]!.status = 'completed';
    stop();
    talk.lanes[_callId]!.status = 'running';
    rig.chat.update(connected: false);
    rig.chat.update(connected: true);
    stop();
    await pumpFrames(tester);
    final current = tester.widget<FormSmallButton>(find.byType(FormSmallButton)).onPressed!;
    rig.chat.update(transcript: _talk(laneText: 'replaced'));
    current();
    expect(rig.chat.stopped, isEmpty);
  });

  testWidgets('no stop while the Host is away', (tester) async {
    final rig = _Rig(tester, transcript: _talk(laneText: 'working'), connected: false);
    await rig.open();
    expect(find.text(zh.commonStop), findsNothing);
    expect(find.text(zh.agentBackendOffline), findsOneWidget);
    expect(rig.replies, ['working']);
    expect(notice(), findsNothing);

    rig.chat.update(connected: true);
    await pumpFrames(tester);
    expect(find.text(zh.commonStop), findsOneWidget);
    expect(find.text(zh.agentBackendOffline), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('losing the Host or its session does not lock the page', (tester) async {
    final rig = _Rig(tester, transcript: _talk(laneText: 'saved on the phone'));
    await rig.open();

    // The session ended on the Host: the conversation and its lane stay.
    rig.chat.update(clearSession: true, saved: (sessionId: 'a', cwd: '/work', title: ''));
    await pumpFrames(tester);
    expect(notice(), findsNothing);
    expect(rig.replies, ['saved on the phone']);

    rig.host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    expect(notice(), findsOneWidget);
    expect(rig.replies, isEmpty);

    // Away and back is a new visit, not the one this page was opened on.
    rig.host.switchTo(HostRef.local);
    await pumpFrames(tester);
    expect(notice(), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a saved conversation is asked for once the Host is back', (tester) async {
    final rig = _Rig(tester, transcript: _talk(), connected: false);
    await rig.open();
    expect(rig.chat.asked, isEmpty);
    expect(notice(), findsNothing);

    rig.chat.update(connected: true);
    await pumpFrames(tester);
    expect(rig.chat.asked.map((a) => a.agentId), ['agent-a']);
    rig.chat.answers.single.complete(_page(['saved after reconnect']));
    await pumpFrames(tester);
    expect(rig.replies, ['saved after reconnect']);
    expect(notice(), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('another subagent under the same call id is not shown the earlier one\'s conversation', (tester) async {
    final rig = _Rig(tester, transcript: _talk());
    await rig.open();
    rig.chat.answers.single.complete(_page(['earlier subagent work']));
    await pumpFrames(tester);
    expect(rig.replies, ['earlier subagent work']);

    rig.chat.update(
      transcript: _talk(agentId: 'agent-b', laneText: 'new subagent'),
    );
    await pumpFrames(tester);
    expect(rig.replies, ['new subagent']);
    expect(notice(), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a lane re-keyed where it is keeps its saved conversation and stops its subagent', (tester) async {
    final talk = _talk();
    final rig = _Rig(tester, transcript: talk);
    await rig.open();
    rig.chat.answers.single.complete(_page(['saved before the re-key']));
    await pumpFrames(tester);
    expect(rig.chat.asked.single.agentId, 'agent-a');

    // The lane's call id becomes the subagent's own id: the same lane.
    talk.apply([
      {'type': 'subagent.start', 'agentId': 'task-9', 'parentCallId': _callId, 'description': '审查改动'},
    ]);
    rig.chat.update();
    await pumpFrames(tester);
    expect(rig.replies, ['saved before the re-key']);
    expect(notice(), findsNothing);

    await tester.tap(find.text(zh.commonStop));
    await pumpFrames(tester);
    expect(rig.chat.stopped, ['task-9']);
    expect(tester.takeException(), isNull);
  });
}
