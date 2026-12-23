// Work-count guard for external agents' streaming rows: a long conversation's
// historical rows and their widgets stay put while only the trailing draft
// changes. Counts, not frame times.

import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/chat_list.dart' show ChatRowList;
import 'package:dsh_app/ui/chat/chat_rows.dart' show PeerTalkRow, ToolCallRow, debugDeriveRowsCount;
import 'package:dsh_app/ui/chat/widgets/assistant_message.dart';
import 'package:dsh_app/ui/chat/widgets/tool_row.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';
import 'support/sample_chat.dart';

const _historyPairs = 300;

List<ChatItem> _history() => [
  for (var i = 0; i < _historyPairs; i++) ...[
    user(i * 2 + 1, 'Question $i'),
    assistant(i * 2 + 2, 'History answer $i'),
  ],
];

class _Probe extends StatefulWidget {
  const _Probe({super.key, required this.items});
  final List<ChatItem> Function(int token) items;

  @override
  State<_Probe> createState() => _ProbeState();
}

class _ProbeState extends State<_Probe> {
  var token = 0;
  ValueChanged<String>? quote;

  void tick() => setState(() => token++);

  void setQuote(ValueChanged<String>? value) => setState(() => quote = value);

  @override
  Widget build(BuildContext context) => Scaffold(
    body: AgentChatList(items: widget.items(token), turns: const [], running: true, onQuote: quote),
  );
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('agent stream deltas derive no rows and rebuild no historical row', (tester) async {
    usePhoneView(tester);
    final durable = _history();
    List<ChatItem> items(int token) => [...durable, assistant(99999, 'Token $token', streaming: true)];
    final key = GlobalKey<_ProbeState>();
    await tester.pumpWidget(
      testApp(
        _Probe(key: key, items: items),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    expect(tester.takeException(), isNull);

    var historicalBuilds = 0;
    var liveBuilds = 0;
    final previous = debugOnRebuildDirtyWidget;
    debugOnRebuildDirtyWidget = (element, builtOnce) {
      previous?.call(element, builtOnce);
      if (element.widget case AssistantMessage(:final item)) {
        item.streaming ? liveBuilds++ : historicalBuilds++;
      }
    };
    final derived = debugDeriveRowsCount;
    try {
      for (var token = 1; token <= 20; token++) {
        key.currentState!.tick();
        await tester.pump(const Duration(milliseconds: 32));
      }
    } finally {
      debugOnRebuildDirtyWidget = previous;
    }
    debugPrint(
      '[GUARD] agent stream history=${durable.length} deltas=20: '
      'historical builds=$historicalBuilds live builds=$liveBuilds deriveRows=${debugDeriveRowsCount - derived}',
    );
    expect(tester.takeException(), isNull);
    expect(liveBuilds, greaterThan(0), reason: 'the reply being written rebuilds');
    expect(historicalBuilds, 0, reason: 'historical rows must not rebuild while a reply streams');
    expect(debugDeriveRowsCount - derived, 0, reason: 'text deltas must reuse the historical rows');
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.streaming && w.item.text == 'Token 20'),
      findsOneWidget,
    );
  });

  testWidgets('agent snapshots with hidden history update a draft before a steer and reset on switch', (tester) async {
    usePhoneView(tester);
    final transcript = AgentTranscript()..reset([
      for (var i = 0; i < 300; i++)
        {'type': 'assistant.message', 'attemptId': 'a$i', 'seq': i + 1, 'blocks': [
          {'type': 'text', 'text': i.isEven ? '' : 'history $i'},
        ]},
      {'type': 'assistant.delta', 'attemptId': 'draft', 'delta': {'kind': 'text', 'text': 'first'}},
      {'type': 'user.message', 'seq': 301, 'id': 'steer', 'text': 'next'},
    ]);
    final initial = transcript.items;
    final key = GlobalKey<_ProbeState>();
    await tester.pumpWidget(testApp(
      _Probe(key: key, items: (_) => transcript.items),
      overrides: [settingsProvider.overrideWith(() => TestSettings())],
    ));
    await pumpFrames(tester, 4);
    List<String> replies() => tester.widgetList<AssistantMessage>(find.byType(AssistantMessage))
        .map((w) => w.item.text).toList();
    expect(replies(), contains('first'));
    expect(replies(), isNot(contains('')));
    final derives = debugDeriveRowsCount;
    for (var i = 0; i < 5; i++) {
      transcript.apply([
        {'type': 'assistant.delta', 'attemptId': 'draft', 'delta': {'kind': 'text', 'text': '$i'}},
      ]);
      key.currentState!.tick();
      await tester.pump(const Duration(milliseconds: 32));
    }
    expect(debugDeriveRowsCount, derives);
    expect(replies(), contains('first01234'));
    expect((initial[initial.length - 2] as AssistantChatItem).text, 'first');
    transcript.reset([
      {'type': 'assistant.delta', 'attemptId': 'draft', 'delta': {'kind': 'text', 'text': 'new session'}},
    ]);
    key.currentState!.tick();
    await pumpFrames(tester, 4);
    expect(replies(), ['new session']);
  });

  testWidgets('agent streaming tool arguments rebuild only the live tool row', (tester) async {
    usePhoneView(tester);
    final durable = _history();
    List<ChatItem> items(int token) => [
      ...durable,
      assistant(99999, 'Answer $token', reasoning: 'Think', streaming: true),
      ToolChatItem(
        callId: 'live-call',
        name: 'bash',
        arguments: '{"command": "echo ${'x' * token}',
        status: ToolStatus.streaming,
      ),
    ];
    final key = GlobalKey<_ProbeState>();
    await tester.pumpWidget(
      testApp(
        _Probe(key: key, items: items),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    var historicalBuilds = 0;
    var liveBuilds = 0;
    final previous = debugOnRebuildDirtyWidget;
    debugOnRebuildDirtyWidget = (element, builtOnce) {
      previous?.call(element, builtOnce);
      if (element.widget case AssistantMessage(:final item)) {
        item.streaming ? liveBuilds++ : historicalBuilds++;
      }
    };
    final derived = debugDeriveRowsCount;
    try {
      for (var i = 1; i <= 20; i++) {
        key.currentState!.tick();
        await tester.pump(const Duration(milliseconds: 32));
      }
    } finally {
      debugOnRebuildDirtyWidget = previous;
    }
    expect(tester.takeException(), isNull);
    expect(debugDeriveRowsCount - derived, 0, reason: 'tool argument deltas must reuse the historical rows');
    expect(historicalBuilds, 0, reason: 'historical rows must not rebuild while drafts stream');
    expect(liveBuilds, greaterThan(0));
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.streaming && w.item.text == 'Answer 20'),
      findsOneWidget,
    );
    final live = tester.widgetList<ToolRow>(find.byType(ToolRow)).where((row) => row.item.callId == 'live-call').single;
    expect(live.item.arguments, endsWith('x' * 20));
  });

  testWidgets('agent draft reuse invalidates on a structural row change', (tester) async {
    usePhoneView(tester);
    final durable = _history();
    var finalReply = false;
    List<ChatItem> items(int _) => [
      ...durable,
      if (finalReply)
        assistant(99999, 'Final answer', isFinalAnswer: true)
      else
        assistant(99999, 'Token', streaming: true),
    ];
    final key = GlobalKey<_ProbeState>();
    await tester.pumpWidget(
      testApp(
        _Probe(key: key, items: items),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    final derived = debugDeriveRowsCount;
    finalReply = true;
    key.currentState!.tick();
    await tester.pump(const Duration(milliseconds: 32));
    expect(tester.takeException(), isNull);
    expect(debugDeriveRowsCount - derived, 1, reason: 'a committed reply is a structural change');
    expect(find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Final answer'), findsOneWidget);
  });

  testWidgets('agent stream reuses rows across transcript snapshots and refreshes the last reply action', (
    tester,
  ) async {
    usePhoneView(tester);
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'turn.start', 'turn': 1, 'origin': 'user', 'time': 1},
        {'type': 'user.message', 'id': 'u1', 'seq': 1, 'time': 1, 'text': 'Hello'},
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
      ]);
    void delta(String text) => transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'a1',
        'delta': {'kind': 'text', 'text': text},
      },
    ]);
    delta('One');
    final revision = ValueNotifier(0);
    addTearDown(revision.dispose);
    int? invoked;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ValueListenableBuilder<int>(
            valueListenable: revision,
            builder: (_, value, _) => AgentChatList(
              transcript: transcript,
              items: transcript.items,
              turns: transcript.turns,
              running: transcript.running,
              onSecondLook: () => invoked = value,
            ),
          ),
        ),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    AssistantMessage reply() => tester.widget<AssistantMessage>(find.byType(AssistantMessage));
    final derived = debugDeriveRowsCount;
    delta(' two');
    revision.value++;
    await tester.pump();
    expect(reply().item.text, 'One two');
    expect(reply().onSecondLook, isNull);
    expect(debugDeriveRowsCount, derived);

    transcript.apply([
      {
        'type': 'assistant.message',
        'attemptId': 'a1',
        'seq': 2,
        'time': 3,
        'blocks': [
          {'type': 'text', 'text': 'Complete'},
        ],
      },
      {
        'type': 'turn.end',
        'turn': 1,
        'time': 4,
        'reason': {'kind': 'completed'},
      },
    ]);
    revision.value++;
    await tester.pump();
    expect(reply().item.text, 'Complete');
    final committed = debugDeriveRowsCount;
    revision.value++;
    await tester.pump();
    reply().onSecondLook!();
    expect(invoked, revision.value);
    expect(debugDeriveRowsCount, committed);
  });

  testWidgets('a renamed streaming tool can become a peer conversation', (tester) async {
    usePhoneView(tester);
    final key = GlobalKey<_ProbeState>();
    await tester.pumpWidget(
      testApp(
        _Probe(
          key: key,
          items: (token) => [tool('call', token == 0 ? 'bash' : 'peers_send', {}, status: ToolStatus.streaming)],
        ),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    ChatRowList list() => tester.widget<ChatRowList>(find.byType(ChatRowList));
    expect(list().rows.single, isA<ToolCallRow>());
    key.currentState!.tick();
    await tester.pump();
    expect(list().rows.single, isA<PeerTalkRow>());
  });

  testWidgets('agent draft reuse invalidates when row callbacks change', (tester) async {
    usePhoneView(tester);
    final durable = _history();
    List<ChatItem> items(int _) => [...durable, assistant(99999, 'Token', streaming: true)];
    final key = GlobalKey<_ProbeState>();
    await tester.pumpWidget(
      testApp(
        _Probe(key: key, items: items),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    final derived = debugDeriveRowsCount;
    key.currentState!.setQuote((_) {});
    await tester.pump(const Duration(milliseconds: 32));
    expect(tester.takeException(), isNull);
    expect(debugDeriveRowsCount - derived, greaterThan(0), reason: 'a changed row callback rebuilds rows');
  });

  testWidgets('long transcript streams without rebuilding historical snapshots or rows', (tester) async {
    usePhoneView(tester);
    final transcript = AgentTranscript();
    final events = <Map<String, Object?>>[
      for (var i = 0; i < 120; i++) ...[
        {'type': 'turn.start', 'turn': i + 1, 'origin': 'user', 'time': i * 10},
        {
          'type': 'user.message',
          'id': 'u$i',
          'seq': i * 2 + 1,
          'time': i * 2 + 1,
          'source': 'user',
          'text': 'Question $i',
          'blocks': <Object?>[],
        },
        {
          'type': 'assistant.message',
          'attemptId': 'a$i',
          'seq': i * 2 + 2,
          'time': i * 2 + 2,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': 'Answer $i'},
          ],
        },
        {
          'type': 'turn.end',
          'turn': i + 1,
          'time': i * 2 + 3,
          'reason': {'kind': 'completed'},
        },
      ],
      {'type': 'turn.start', 'turn': 121, 'origin': 'user', 'time': 9000},
      {'type': 'assistant.attempt.start', 'attemptId': 'live', 'turn': 121, 'step': 1, 'time': 9001},
    ];
    transcript.reset(events);
    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'live',
        'delta': {'kind': 'text', 'text': 'start'},
      },
    ]);
    final revision = ValueNotifier(0);
    addTearDown(revision.dispose);
    final turns = transcript.turns;
    final turnBuilds = debugAgentTranscriptTurnsBuilds;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ValueListenableBuilder<int>(
            valueListenable: revision,
            builder: (_, _, _) => AgentChatList(
              transcript: transcript,
              items: transcript.items,
              turns: transcript.turns,
              running: transcript.running,
            ),
          ),
        ),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);
    final derived = debugDeriveRowsCount;
    final baseBuilds = debugAgentTranscriptItemSnapshotBuilds;
    final baseTurns = debugAgentTranscriptTurnsBuilds;
    expect(baseTurns, turnBuilds);
    for (var i = 0; i < 20; i++) {
      transcript.apply([
        {
          'type': 'assistant.delta',
          'attemptId': 'live',
          'delta': {'kind': 'text', 'text': '$i'},
        },
      ]);
      revision.value++;
      await tester.pump(const Duration(milliseconds: 32));
    }
    expect(tester.takeException(), isNull);
    expect(debugDeriveRowsCount, derived, reason: 'deltas patch only the live row');
    expect(debugAgentTranscriptItemSnapshotBuilds, baseBuilds, reason: 'historical item base is reused');
    expect(debugAgentTranscriptTurnsBuilds, turnBuilds, reason: 'finished turns keep their snapshot');
    expect(identical(transcript.turns, turns), isTrue);
    expect(transcript.items.whereType<AssistantChatItem>().last.text, 'start${List.generate(20, (i) => '$i').join()}');
  });

  testWidgets('real transcript with empty historical replies streams new text and keeps old snapshots stable', (
    tester,
  ) async {
    usePhoneView(tester);
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'turn.start', 'turn': 1, 'origin': 'user', 'time': 10},
        {'type': 'user.message', 'id': 'u1', 'seq': 1, 'time': 11, 'text': 'First question'},
        {
          'type': 'assistant.message',
          'attemptId': 'a1-empty',
          'seq': 2,
          'time': 12,
          'canonical': true,
          'blocks': const <Object?>[],
        },
        {
          'type': 'assistant.message',
          'attemptId': 'a1-text',
          'seq': 3,
          'time': 13,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': 'History answer 1'},
          ],
        },
        {
          'type': 'turn.end',
          'turn': 1,
          'time': 14,
          'reason': {'kind': 'completed'},
        },
        {'type': 'turn.start', 'turn': 2, 'origin': 'user', 'time': 20},
        {'type': 'user.message', 'id': 'u2', 'seq': 4, 'time': 21, 'text': 'Second question'},
        {
          'type': 'assistant.message',
          'attemptId': 'a2-empty',
          'seq': 5,
          'time': 22,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': '   '},
          ],
        },
        {'type': 'assistant.attempt.start', 'attemptId': 'live-a', 'turn': 2, 'step': 1, 'time': 23},
      ]);
    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'live-a',
        'delta': {'kind': 'text', 'text': 'Stream:'},
      },
    ]);
    final revision = ValueNotifier(0);
    addTearDown(revision.dispose);

    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ValueListenableBuilder<int>(
            valueListenable: revision,
            builder: (_, _, _) => AgentChatList(
              transcript: transcript,
              items: transcript.items,
              turns: transcript.turns,
              running: transcript.running,
            ),
          ),
        ),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);

    final oldItems = transcript.items;
    final oldTurns = transcript.turns;
    final durableIndex = oldItems.indexWhere((item) => item is AssistantChatItem && item.text == 'History answer 1');
    expect(durableIndex, greaterThanOrEqualTo(0));
    final oldDurable = oldItems[durableIndex];
    final oldLive = oldItems.whereType<AssistantChatItem>().last;
    expect(oldLive.text, 'Stream:');
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text.trim().isEmpty),
      findsNothing,
      reason: 'empty historical replies must be filtered out',
    );

    for (var i = 1; i <= 5; i++) {
      transcript.apply([
        {
          'type': 'assistant.delta',
          'attemptId': 'live-a',
          'delta': {'kind': 'text', 'text': '$i'},
        },
      ]);
      revision.value++;
      await tester.pump(const Duration(milliseconds: 32));
    }

    expect(tester.takeException(), isNull);
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.streaming && w.item.text == 'Stream:12345'),
      findsOneWidget,
    );
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text.trim().isEmpty),
      findsNothing,
    );
    expect(oldItems.whereType<AssistantChatItem>().last.text, 'Stream:', reason: 'previous items snapshot stays intact');
    expect(identical(transcript.items[durableIndex], oldDurable), isTrue);
    expect(identical(transcript.turns, oldTurns), isTrue);
  });

  testWidgets('switching transcript in AgentChatList does not leak previous history', (tester) async {
    usePhoneView(tester);
    final transcriptA = AgentTranscript()
      ..reset([
        {'type': 'turn.start', 'turn': 1, 'origin': 'user', 'time': 10},
        {'type': 'user.message', 'id': 'ua', 'seq': 1, 'time': 11, 'text': 'Alpha prompt'},
        {
          'type': 'assistant.message',
          'attemptId': 'aa-hist',
          'seq': 2,
          'time': 12,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': 'Alpha history'},
          ],
        },
        {
          'type': 'turn.end',
          'turn': 1,
          'time': 13,
          'reason': {'kind': 'completed'},
        },
        {'type': 'turn.start', 'turn': 2, 'origin': 'user', 'time': 20},
        {'type': 'assistant.attempt.start', 'attemptId': 'aa-live', 'turn': 2, 'step': 1, 'time': 21},
      ]);
    transcriptA.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'aa-live',
        'delta': {'kind': 'text', 'text': 'Alpha live'},
      },
    ]);

    final transcriptB = AgentTranscript()
      ..reset([
        {'type': 'turn.start', 'turn': 1, 'origin': 'user', 'time': 30},
        {'type': 'user.message', 'id': 'ub', 'seq': 1, 'time': 31, 'text': 'Beta prompt'},
        {
          'type': 'assistant.message',
          'attemptId': 'ab-empty',
          'seq': 2,
          'time': 32,
          'canonical': true,
          'blocks': const <Object?>[],
        },
        {
          'type': 'assistant.message',
          'attemptId': 'ab-hist',
          'seq': 3,
          'time': 33,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': 'Beta history'},
          ],
        },
        {
          'type': 'turn.end',
          'turn': 1,
          'time': 34,
          'reason': {'kind': 'completed'},
        },
        {'type': 'turn.start', 'turn': 2, 'origin': 'user', 'time': 40},
        {'type': 'assistant.attempt.start', 'attemptId': 'ab-live', 'turn': 2, 'step': 1, 'time': 41},
      ]);
    transcriptB.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'ab-live',
        'delta': {'kind': 'text', 'text': 'Beta live'},
      },
    ]);

    final active = ValueNotifier<(AgentTranscript, int)>((transcriptA, 0));
    addTearDown(active.dispose);
    final snapshotA = transcriptA.items;

    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ValueListenableBuilder<(AgentTranscript, int)>(
            valueListenable: active,
            builder: (_, state, _) {
              final transcript = state.$1;
              return AgentChatList(
                transcript: transcript,
                items: transcript.items,
                turns: transcript.turns,
                running: transcript.running,
              );
            },
          ),
        ),
        overrides: [settingsProvider.overrideWith(() => TestSettings())],
      ),
    );
    await pumpFrames(tester, 4);

    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Alpha history'),
      findsOneWidget,
    );
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Alpha live'),
      findsOneWidget,
    );

    active.value = (transcriptB, 1);
    await pumpFrames(tester, 4);

    expect(tester.takeException(), isNull);
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Alpha history'),
      findsNothing,
    );
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Alpha live'),
      findsNothing,
    );
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Beta history'),
      findsOneWidget,
    );
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text == 'Beta live'),
      findsOneWidget,
    );
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.text.trim().isEmpty),
      findsNothing,
    );

    transcriptB.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'ab-live',
        'delta': {'kind': 'text', 'text': ' updated'},
      },
    ]);
    active.value = (transcriptB, 2);
    await tester.pump(const Duration(milliseconds: 32));

    expect(tester.takeException(), isNull);
    expect(
      find.byWidgetPredicate((w) => w is AssistantMessage && w.item.streaming && w.item.text == 'Beta live updated'),
      findsOneWidget,
    );
    expect(identical(transcriptA.items, snapshotA), isTrue);
  });
}
