import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

typedef Event = Map<String, Object?>;

Event user(int seq, String text, {String id = 'c1', String source = 'user'}) => {
  'type': 'user.message',
  'id': id,
  'anchor': id,
  'seq': seq,
  'time': 1,
  'source': source,
  'text': text,
  'blocks': [],
};

Event call(int seq, String callId, String name, Object args, {Object? presentation, String? parent}) => {
  'type': 'tool.call',
  'seq': seq,
  'turn': 1,
  'step': 1,
  'callId': callId,
  'name': name,
  'argsJson': jsonEncode(args),
  'presentation': ?presentation,
  'parentCallId': ?parent,
  'time': 2,
};

Event result(int seq, String callId, {String text = '', bool error = false, Object? presentation}) => {
  'type': 'tool.result',
  'seq': seq,
  'turn': 1,
  'step': 1,
  'callId': callId,
  'isError': error,
  'time': 3,
  'content': [],
  'text': text,
  'errorText': ?(error ? text : null),
  'presentation': ?presentation,
};

Event turnStart([int turn = 1]) => {'type': 'turn.start', 'turn': turn, 'origin': 'user', 'time': 1};

Event turnEnd(String kind, [int turn = 1]) => {
  'type': 'turn.end',
  'turn': turn,
  'time': 9,
  'reason': {'kind': kind},
};

T only<T>(AgentTranscript transcript) => transcript.items.whereType<T>().single;

void main() {
  test('a reply streams as a draft and settles into the durable message', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        user(1, 'hi'),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
        {
          'type': 'assistant.delta',
          'attemptId': 'a1',
          'index': 0,
          'time': 2,
          'delta': {'kind': 'text', 'text': 'On it.'},
        },
      ]);
    expect(transcript.running, isTrue);
    final draft = only<AssistantChatItem>(transcript);
    expect((draft.text, draft.streaming), ('On it.', true));
    expect((draft.turn, draft.step), (1, 1));

    transcript.apply([
      {
        'type': 'assistant.message',
        'seq': 2,
        'anchor': 'm',
        'attemptId': 'a1',
        'time': 3,
        'canonical': true,
        'blocks': [
          {'type': 'reasoning', 'text': ''},
          {'type': 'text', 'text': 'Done.'},
        ],
        'usage': {'input': 10, 'output': 4},
      },
      turnEnd('completed'),
    ]);
    final reply = only<AssistantChatItem>(transcript);
    expect((reply.text, reply.streaming), ('Done.', false));
    expect((reply.turn, reply.step), (1, 1));
    final turn = transcript.turns.single;
    expect(turn.endReason?.isCompleted, isTrue);
    expect(turn.usage.output, 4);
    // The opening prompt sits before the turn, not inside it as a steer.
    expect(only<UserChatItem>(transcript).seq, lessThan(turn.startSeq));
    expect(reply.seq, inInclusiveRange(turn.startSeq, turn.endSeq!));
    expect(reply.key, draft.key);
  });

  test('steers precede their reserved replies during streaming and history replay', () {
    Event start(String id) => {'type': 'assistant.attempt.start', 'attemptId': id, 'turn': 1};
    Event answer(String id, int seq) => {
      'type': 'assistant.message',
      'attemptId': id,
      'seq': seq,
      'canonical': true,
      'blocks': [
        {'type': 'text', 'text': 'reply $id'},
      ],
    };
    final first = [turnStart(), start('a'), user(1, 'first'), answer('a', 2)];
    final second = [
      call(3, 't', 'Bash', {'command': 'pwd'}),
      result(4, 't'),
      start('b'),
    ];
    final steer = user(5, 'second', id: 'c2');
    final transcript = AgentTranscript()..reset([...first, ...second]);
    final key = transcript.items.last.key;
    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'b',
        'delta': {'kind': 'reasoning', 'text': 'thinking'},
      },
      steer,
      steer,
    ]);
    expect(transcript.items.last.key, key);
    expect((transcript.items.last as AssistantChatItem).reasoning, 'thinking');
    final end = [answer('b', 6), turnEnd('completed')];
    transcript.apply(end);
    for (final view in [
      transcript,
      AgentTranscript()..reset([...first, ...second, steer, ...end]),
    ]) {
      expect(view.items, [
        isA<UserChatItem>().having((row) => row.text, 'first prompt', 'first'),
        isA<AssistantChatItem>().having((row) => row.text, 'first reply', 'reply a'),
        isA<ToolChatItem>(),
        isA<UserChatItem>().having((row) => row.text, 'steer', 'second'),
        isA<AssistantChatItem>().having((row) => row.key, 'draft key', key),
      ]);
      expect((view.items.first as UserChatItem).seq, lessThan(view.turns.single.startSeq));
      expect((view.items.last as AssistantChatItem).text, 'reply b');
    }
  });

  test('steering after visible assistant text does not move the text', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {
          'type': 'assistant.delta',
          'attemptId': 'a',
          'delta': {'kind': 'text', 'text': 'already shown'},
        },
        user(2, 'steer'),
      ]);
    expect((transcript.items.first as AssistantChatItem).text, 'already shown');
    expect((transcript.items.last as UserChatItem).text, 'steer');
  });

  test('a reply that names no model carries the session\'s at the time', () {
    Map<String, Object?> reply(int seq, [String? model]) => {
      'type': 'assistant.message',
      'seq': seq,
      'attemptId': 'a$seq',
      'time': seq,
      'blocks': [
        {'type': 'text', 'text': 'ok'},
      ],
      'model': ?model,
    };
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'session.ready', 'model': 'gemini-pro'},
        reply(1),
        {'type': 'model.changed', 'model': 'gemini-flash'},
        reply(2),
        reply(3, 'named'),
      ]);
    expect(
      [for (final item in transcript.items.whereType<AssistantChatItem>()) item.model],
      ['gemini-pro', 'gemini-flash', 'named'],
    );
  });

  test('a call keeps its row from streamed arguments to its result', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
        {
          'type': 'assistant.delta',
          'attemptId': 'a1',
          'time': 2,
          'delta': {'kind': 'tool-args', 'callId': 't', 'name': 'Bash', 'partialJson': '{"command": "l'},
        },
      ]);
    final key = only<ToolChatItem>(transcript).key;
    transcript.apply([
      call(2, 't', 'Bash', {'command': 'ls'}),
    ]);
    expect(only<ToolChatItem>(transcript).key, key);
    transcript.apply([result(3, 't', text: 'a')]);
    expect(only<ToolChatItem>(transcript).key, key);
  });

  group('tools use DSH names and arguments', () {
    ToolChatItem fold(List<Event> events) => only<ToolChatItem>(AgentTranscript()..reset([turnStart(), ...events]));

    test('Claude Bash is a command with its output', () {
      final tool = fold([
        call(2, 't', 'Bash', {'command': 'ls', 'description': 'List'}),
        result(3, 't', text: 'a\nb', presentation: {'card': 'terminal', 'output': 'a\nb', 'exitCode': 0}),
      ]);
      expect((tool.name, jsonDecode(tool.arguments)['command'], tool.resultText), ('bash', 'ls', 'a\nb'));
    });

    test('Codex shell takes its command from the card title; a failing exit is kept', () {
      final tool = fold([
        call(
          2,
          't',
          'shell',
          {
            'command': ['bash', '-lc', 'make'],
          },
          presentation: {'card': 'terminal', 'title': 'make', 'cwd': '/w'},
        ),
        result(3, 't', presentation: {'card': 'terminal', 'output': 'boom', 'exitCode': 2}),
      ]);
      expect((tool.name, jsonDecode(tool.arguments)['command']), ('bash', 'make'));
      expect(tool.resultText, 'boom\n[exit 2]');
    });

    test('a Codex patch becomes old/new blocks per hunk', () {
      final tool = fold([
        call(
          2,
          't',
          'apply_patch',
          {},
          presentation: {
            'card': 'diff',
            'title': 'a.dart',
            'diffs': [
              {'path': 'a.dart', 'patch': '@@ -1,2 +1,2 @@\n keep\n-old\n+new\n', 'change': 'update'},
            ],
          },
        ),
      ]);
      expect(tool.name, 'edit');
      expect(jsonDecode(tool.arguments)['file_path'], 'a.dart');
      expect((tool.meta! as Map)['diffs'], [
        {'oldText': 'keep\nold', 'newText': 'keep\nnew'},
      ]);
    });

    test('a Claude Read result becomes the numbered read window', () {
      final tool = fold([
        call(2, 't', 'Read', {'file_path': '/w/a.txt'}),
        result(
          3,
          't',
          presentation: {
            'card': 'read',
            'path': '/w/a.txt',
            'content': [
              {'type': 'text', 'text': '     1→first\n     2→second'},
            ],
          },
        ),
      ]);
      expect(tool.name, 'read');
      expect((tool.meta! as Map)['lines'], [
        {'number': 1, 'text': 'first'},
        {'number': 2, 'text': 'second'},
      ]);
    });

    test('ACP diffs ride in structured', () {
      final tool = fold([
        call(2, 't', 'Write file', {}),
        {
          ...result(3, 't'),
          'structured': {
            'diffs': [
              {'path': 'n.txt', 'oldText': null, 'newText': 'hello'},
            ],
          },
        },
      ]);
      expect((tool.meta! as Map)['diffs'], [
        {'newText': 'hello'},
      ]);
    });

    test("Claude's task list is the dock's, not a row", () {
      final transcript = AgentTranscript()
        ..reset([
          turnStart(),
          call(2, 't', 'TaskCreate', {'subject': 'x'}),
          {
            'type': 'todo.write',
            'items': [
              {'content': 'x', 'status': 'pending'},
            ],
          },
        ]);
      expect(transcript.items, isEmpty);
      expect(transcript.todos.single.content, 'x');
    });
  });

  test('a permission waits on its tool row and is declined', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        call(2, 't', 'Bash', {'command': 'rm -rf build'}),
        {
          'type': 'permission.request',
          'request': {
            'requestId': 'p1',
            'toolName': 'Bash',
            'callId': 't',
            'options': [
              {'id': 'y', 'kind': 'allow-once'},
              {'id': 'n', 'kind': 'reject'},
            ],
          },
        },
      ]);
    final waiting = only<ToolChatItem>(transcript);
    expect(waiting.status, ToolStatus.awaitingApproval);
    expect(waiting.pendingApproval?.eventId, 'p1');

    transcript.apply([
      {'type': 'permission.settled', 'requestId': 'p1', 'outcome': 'rejected'},
      result(3, 't', text: 'denied', error: true),
    ]);
    final settled = only<ToolChatItem>(transcript);
    expect((settled.status, settled.pendingApproval), (ToolStatus.denied, null));
    expect(transcript.approvals, isEmpty);
  });

  test('a plan review keeps its intent and detail', () {
    final transcript = AgentTranscript()
      ..reset([
        {
          'type': 'question.request',
          'request': {
            'requestId': 'q',
            'questions': [
              {
                'question': 'Ready to code?',
                'detail': '# Plan',
                'options': [
                  {'label': 'Yes'},
                  {'label': 'Keep planning'},
                ],
                'intent': {'kind': 'plan-review', 'approve': 'Yes', 'decline': 'Keep planning'},
              },
            ],
          },
        },
      ]);
    final question = transcript.questions.single.questions.single;
    expect((question.id, question.detail, question.intent?['kind']), ('q0', '# Plan', 'plan-review'));
  });

  test("a subagent's events fill its lane, not the main list", () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        call(2, 'call1', 'Agent', {'description': 'Explore', 'prompt': 'look'}),
        // Claude names the lane by its call, then reports a separate task id.
        {
          'type': 'subagent.start',
          'agentId': 'task9',
          'parentCallId': 'call1',
          'description': 'Explore',
          'model': 'haiku',
          'background': false,
          'time': 2,
        },
        call(3, 'inner', 'Grep', {'pattern': 'TODO'}, parent: 'call1'),
        {'type': 'subagent.progress', 'agentId': 'task9', 'parentCallId': 'call1', 'lastTool': 'Grep', 'time': 3},
        {
          'type': 'subagent.end',
          'agentId': 'task9',
          'parentCallId': 'call1',
          'status': 'completed',
          'summary': 'found 3',
          'time': 4,
        },
      ]);
    final row = only<ToolChatItem>(transcript);
    expect((row.name, (row.meta! as Map)['subagentId']), ('subagent', 'call1'));
    final lane = transcript.lanes['call1']!;
    expect(
      (lane.agentId, lane.model, lane.lastTool, lane.status, lane.summary),
      ('task9', 'haiku', 'Grep', 'completed', 'found 3'),
    );
    expect(lane.transcript.items.whereType<ToolChatItem>().single.name, 'grep');
  });

  test('subagents form a tree under the one that sent them out', () {
    Map<String, Object?> start(String call, String agent, {String? parent}) => {
      'type': 'subagent.start',
      'agentId': agent,
      'parentCallId': call,
      'description': agent,
      'parentAgentId': ?parent,
      'depth': parent == null ? 1 : 2,
      'time': 1,
    };
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        start('c1', 'scout'),
        start('c2', 'tester'),
        start('c3', 'scout-child', parent: 'scout'),
        // Its sender is not listed: it stands at the top.
        start('c4', 'stray', parent: 'gone'),
      ]);
    expect(
      [for (final row in transcript.laneTree) (row.lane.agentId, row.indent)],
      [('scout', 0), ('scout-child', 1), ('tester', 0), ('stray', 0)],
    );
  });

  test('a queued message that was let go keeps its words until they go out', () {
    Map<String, Object?> queue(List<String> texts, {List<String> dropped = const []}) => {
      'type': 'pending.changed',
      'items': [
        for (final text in texts) {'id': 'id-$text', 'text': text, 'placement': 'followup'},
      ],
      'dropped': dropped,
    };
    final transcript = AgentTranscript()
      ..reset([
        queue(['a', 'b']),
        queue(['b'], dropped: ['id-a']),
        queue([]),
      ]);
    expect([for (final q in transcript.queued) (q.text, q.dropped)], [('a', true)]);
    transcript.apply([
      {'type': 'user.message', 'id': 'again', 'seq': 9, 'text': 'a'},
    ]);
    expect(transcript.queued, isEmpty);
  });

  test('a message between agents is told twice and keeps its text', () {
    Map<String, Object?> told(Map<String, Object?> message) => {
      'type': 'agent.message',
      'message': {'messageId': 'm1', 'via': 'agent-relay', 'observedAt': 5, ...message},
    };
    final transcript = AgentTranscript()
      ..reset([
        told({'from': 'scout', 'to': 'tester', 'text': 'look in auth/', 'state': 'issued'}),
        told({'text': '', 'state': 'delivered'}),
      ]);
    final relay = transcript.relays.single;
    expect((relay.from, relay.to, relay.text, relay.state), ('scout', 'tester', 'look in auth/', 'delivered'));
  });

  test('a plan stays on record once its card is answered', () {
    final transcript = AgentTranscript()
      ..reset([
        {
          'type': 'question.request',
          'time': 1000,
          'request': {
            'requestId': 'q',
            'questions': [
              {
                'question': 'Ready?',
                'detail': '# Plan',
                'intent': {'kind': 'plan-review'},
              },
            ],
          },
        },
      ]);
    expect(transcript.plans.single.open, isTrue);
    transcript.apply([
      {'type': 'question.settled', 'requestId': 'q'},
    ]);
    final plan = transcript.plans.single;
    expect((plan.text, plan.open, plan.time?.millisecondsSinceEpoch), ('# Plan', false, 1000));
    expect(transcript.questions, isEmpty);
  });

  test("only a Codex spawn opens a lane; agy's step list is not a row", () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        call(2, 'spawn', 'collab_agent', {'tool': 'spawnAgent', 'prompt': 'look'}),
        call(3, 'wait', 'collab_agent', {'tool': 'wait'}),
        call(4, 'steps', 'update_steps', {'steps': <Object?>[]}),
      ]);
    expect(
      [for (final row in transcript.items.whereType<ToolChatItem>()) (row.callId, (row.meta as Map?)?['subagentId'])],
      [('spawn', 'spawn'), ('wait', null)],
    );
  });

  test('a live session names its running turn for a cancel', () {
    final running = AgentLiveSession.fromJson({
      'key': 'codex/s1',
      'instanceId': 'i1',
      'activeTurn': {'turn': 3, 'turnToken': 7},
    });
    expect(running.turn, (instanceId: 'i1', turnToken: 7));
    expect(AgentLiveSession.fromJson({'key': 'codex/s1', 'instanceId': 'i1', 'activeTurn': null}).turn, isNull);
  });

  test('an input the backend claims without a user message is recorded', () {
    final transcript = AgentTranscript()
      ..reset([
        {
          'type': 'pending.changed',
          'items': [],
          'claimed': ['m1'],
        },
      ]);
    expect((transcript.recorded('m1'), transcript.recorded('m2')), (true, false));
  });

  test('a full reset leaves nothing of the previous session', () {
    final transcript = AgentTranscript()
      ..reset([
        {
          'type': 'goal.change',
          'goal': {'objective': 'ship it', 'phase': 'active'},
        },
        {'type': 'context.usage', 'used': 10, 'max': 100},
        {
          'type': 'todo.write',
          'items': [
            {'content': 'a', 'status': 'pending'},
          ],
        },
      ]);
    expect(transcript.contextUsed, 10);
    transcript.reset(const []);
    expect((transcript.goal, transcript.contextUsed, transcript.contextMax, transcript.cost), (null, null, null, null));
    expect(transcript.todos, isEmpty);
  });

  test('compaction, command output and background tasks are kept aside', () {
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'compaction.start', 'trigger': 'manual', 'cancellable': false, 'time': 1},
        {'type': 'compaction.end', 'ok': true, 'preTokens': 9000, 'postTokens': 1200, 'time': 2},
        user(3, 'Summary of the work so far', id: 'k', source: 'compaction'),
        user(4, 'diff --git', id: 'o', source: 'command-output'),
        {
          'type': 'task.start',
          'taskId': 'job',
          'kind': 'shell',
          'description': 'dev server',
          'background': true,
          'time': 5,
        },
        {'type': 'task.output', 'taskId': 'job', 'text': 'listening', 'time': 6},
      ]);
    expect(transcript.items, isEmpty);
    final compaction = transcript.compactions.single;
    expect((compaction.done, compaction.summary, transcript.contextUsed), (true, 'Summary of the work so far', 1200));
    expect(transcript.outputs.single.text, 'diff --git');
    final task = transcript.tasks.single;
    expect((task.live, task.output), (true, 'listening'));
  });

  test('a new background task with a recycled id does not inherit previous output or errors', () {
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'task.start', 'taskId': 'x', 'time': 1},
        {'type': 'task.output', 'taskId': 'x', 'text': 'old'},
        {
          'type': 'task.update',
          'taskId': 'x',
          'patch': {'error': 'old error'},
        },
        {'type': 'task.end', 'taskId': 'x', 'summary': 'done', 'time': 2},
      ]);
    final original = transcript.tasks.single;
    final revision = transcript.tasksRevision;
    transcript.apply([
      {'type': 'context.capacity', 'contextWindow': 4000},
    ]);
    expect(transcript.tasksRevision, revision);
    expect(transcript.ownsTask(original), isTrue);
    transcript.apply([
      {'type': 'task.start', 'taskId': 'x', 'time': 3},
    ]);
    final next = transcript.tasks.single;
    expect(next, isNot(same(original)));
    expect(transcript.ownsTask(original), isFalse);
    expect(transcript.tasksRevision, greaterThan(revision));
    expect((next.output, next.error, next.progress, next.ended), ('', null, null, null));
    expect(next.live, isTrue);
  });

  test('an unfinished Pi compaction closes on a failed turn and keeps its error', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'compaction.start', 'trigger': 'auto', 'time': 2},
        {
          'type': 'turn.end',
          'turn': 1,
          'time': 3,
          'reason': {'kind': 'error', 'message': 'network down'},
        },
      ]);
    expect(transcript.compacting, isNull);
    expect(transcript.status, 'idle');
    final compaction = transcript.compactions.single;
    expect((compaction.done, compaction.ok, compaction.error), (true, false, 'network down'));
  });

  for (final kind in ['aborted', 'interrupted']) {
    test('an unfinished compaction closes on a $kind turn', () {
      final transcript = AgentTranscript()
        ..reset([
          turnStart(),
          {'type': 'compaction.start', 'trigger': 'auto', 'time': 2},
          {
            'type': 'turn.end',
            'turn': 1,
            'time': 3,
            'reason': {'kind': kind},
          },
        ]);
      expect(transcript.compacting, isNull);
      final compaction = transcript.compactions.single;
      expect((compaction.done, compaction.ok, compaction.error), (true, false, kind));
    });
  }

  test('an unfinished compaction closes when the session is disposed', () {
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'compaction.start', 'trigger': 'auto', 'time': 1},
        {'type': 'session.status', 'status': 'disposed', 'time': 2},
      ]);
    expect(transcript.compacting, isNull);
    expect(transcript.status, 'disposed');
    final compaction = transcript.compactions.single;
    expect((compaction.done, compaction.ok, compaction.error), (true, false, 'disposed'));

    final withError = AgentTranscript()
      ..reset([
        {'type': 'compaction.start', 'trigger': 'auto', 'time': 1},
        {'type': 'session.status', 'status': 'disposed', 'error': 'pipe closed', 'time': 2},
      ]);
    expect(withError.compactions.single.error, 'pipe closed');
  });

  test('a later failed turn does not overwrite an explicitly successful compaction', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'compaction.start', 'trigger': 'manual', 'time': 2},
        {'type': 'compaction.end', 'ok': true, 'preTokens': 900, 'postTokens': 100, 'time': 3},
        {
          'type': 'turn.end',
          'turn': 1,
          'time': 4,
          'reason': {'kind': 'error', 'message': 'late failure'},
        },
      ]);
    expect(transcript.compacting, isNull);
    final compaction = transcript.compactions.single;
    expect((compaction.done, compaction.ok, compaction.error), (true, true, null));
  });

  test('a normal compaction spanning turns is not closed by a completed or unrelated failed turn', () {
    for (final startedInTurn in [true, false]) {
      final transcript = AgentTranscript()
        ..reset([
          if (startedInTurn) turnStart(1),
          {'type': 'compaction.start', 'trigger': 'auto', 'time': 2},
          turnEnd('completed', 1),
        ]);
      expect(transcript.compacting, isNotNull);
      transcript.apply([
        turnStart(2),
        {
          'type': 'turn.end',
          'turn': 2,
          'time': 4,
          'reason': {'kind': 'error', 'message': 'unrelated'},
        },
      ]);
      expect(transcript.compacting, isNotNull);
      transcript.apply([
        {'type': 'compaction.end', 'ok': true, 'time': 5},
      ]);
      expect(transcript.compacting, isNull);
      final compaction = transcript.compactions.single;
      expect((compaction.done, compaction.ok, compaction.error), (true, true, null));
    }
  });

  test('newer stable Codex hides only the validation list warning on replay and live delivery', () {
    final drift = {'type': 'notice', 'key': 'codex-drift', 'level': 'warning', 'text': 'version'};
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'session.ready', 'backendVersion': '0.179.0'},
        drift,
      ]);
    expect(transcript.items, isEmpty);
    transcript.apply([
      drift,
      {...drift, 'key': 'codex-bwrap', 'text': 'sandbox'},
      {...drift, 'level': 'error', 'text': 'failed'},
    ]);
    expect(transcript.items.whereType<NoticeChatItem>().map((row) => row.text), ['sandbox', 'failed']);
    for (final version in ['0.176.0', '0.179.0-alpha.1', 'unknown']) {
      transcript.reset([
        {'type': 'session.ready', 'backendVersion': version},
        drift,
      ]);
      expect(only<NoticeChatItem>(transcript).text, 'version');
    }
  });

  test('a Codex stall is actionable once per live notice, not after progress or replay', () {
    const warning = {'type': 'notice', 'level': 'warning', 'key': 'codex-model-stalled', 'text': '模型长时间无响应，可按 Esc 中断'};
    final transcript = AgentTranscript()..reset([turnStart(), warning]);
    final old = only<NoticeChatItem>(transcript);
    expect(old.text, '模型长时间无响应');
    expect(transcript.isStallNotice(old), isTrue);
    transcript.apply([
      {...warning, 'text': 'Still waiting; press Esc to interrupt'},
    ]);
    expect(transcript.isStallNotice(old), isFalse);
    expect(only<NoticeChatItem>(transcript).text, 'Still waiting');
    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'a',
        'index': 0,
        'delta': {'kind': 'text', 'text': 'ok'},
      },
    ]);
    expect(transcript.items.whereType<NoticeChatItem>(), isEmpty);
    transcript.reset([turnStart(), warning, turnEnd('completed'), turnStart()]);
    expect(transcript.items.whereType<NoticeChatItem>(), isEmpty);
    transcript.apply([
      {...warning, 'key': 'unrelated'},
    ]);
    expect(transcript.isStallNotice(only<NoticeChatItem>(transcript)), isFalse);
  });

  test('a cancelled turn closes the draft and leaves one notice; keyed notices replace', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
        {'type': 'notice', 'level': 'warning', 'text': 'retry 1', 'key': 'retry'},
        {'type': 'notice', 'level': 'warning', 'text': 'retry 2', 'key': 'retry'},
        turnEnd('interrupted'),
      ]);
    final draft = only<AssistantChatItem>(transcript);
    expect((draft.streaming, draft.interrupted), (false, true));
    final notices = transcript.items.whereType<NoticeChatItem>().toList();
    expect(notices.map((n) => (n.kind, n.text)), [('warning', 'retry 2'), ('interrupted', '')]);
    expect(transcript.items.map((i) => i.key).toSet(), hasLength(transcript.items.length));
  });

  test('a stop the person asked for says stopped, not that the engine restarted', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
        {'type': 'turn.cancel.request', 'cancelId': 'c1', 'cause': 'user', 'turn': 1, 'time': 3},
        turnEnd('interrupted'),
      ]);
    expect(only<NoticeChatItem>(transcript).kind, 'aborted');
    expect(transcript.turns.single.endReason?.kind, 'aborted');
    expect(transcript.turns.single.endReason?.isAborted, isTrue);
  });

  test('an interrupted turn nobody stopped still blames the engine', () {
    final transcript = AgentTranscript()..reset([turnStart(), turnEnd('interrupted')]);
    expect(only<NoticeChatItem>(transcript).kind, 'interrupted');
    expect(transcript.turns.single.endReason?.kind, 'interrupted');

    // A stop of another turn cannot vouch for this one, and a settled turn's
    // cancel is not kept around for the next one either.
    final other = AgentTranscript()
      ..reset([
        turnStart(1),
        {'type': 'turn.cancel.request', 'cancelId': 'c1', 'cause': 'user', 'turn': 1, 'time': 2},
        turnEnd('completed', 1),
        turnStart(2),
        turnEnd('interrupted', 2),
      ]);
    expect(other.turns.last.endReason?.kind, 'interrupted');
  });

  test('an aborted reason stays stopped even with no cancel event in history', () {
    final transcript = AgentTranscript()..reset([turnStart(), turnEnd('aborted')]);
    expect(only<NoticeChatItem>(transcript).kind, 'aborted');
    expect(transcript.turns.single.endReason?.kind, 'aborted');
  });

  test('permission options read label with fallback to name and expose allowAlwaysLabel', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        call(2, 't1', 'Bash', {'command': 'npm test'}),
        {
          'type': 'permission.request',
          'request': {
            'requestId': 'p1',
            'toolName': 'Bash',
            'callId': 't1',
            'options': [
              {'id': 'once', 'kind': 'allow-once', 'label': 'Allow once'},
              {'id': 'always', 'kind': 'allow-always', 'label': 'Always allow npm test'},
              {'id': 'legacy', 'kind': 'reject', 'name': 'Deny legacy'},
            ],
          },
        },
        call(3, 't2', 'Bash', {'command': 'rm -rf tmp'}),
        {
          'type': 'permission.request',
          'request': {
            'requestId': 'p2',
            'toolName': 'Bash',
            'callId': 't2',
            'options': [
              {'id': 'once', 'kind': 'allow-once', 'label': 'Allow once'},
              {'id': 'always-blank', 'kind': 'allow-always', 'label': '   '},
            ],
          },
        },
      ]);
    final p1 = transcript.approvals.singleWhere((a) => a.eventId == 'p1');
    final p2 = transcript.approvals.singleWhere((a) => a.eventId == 'p2');
    expect(p1.agentOptions, [
      (id: 'once', kind: 'allow-once', label: 'Allow once'),
      (id: 'always', kind: 'allow-always', label: 'Always allow npm test'),
      (id: 'legacy', kind: 'reject', label: 'Deny legacy'),
    ]);
    expect(p1.offersAllowAlways, isTrue);
    expect(p1.allowAlwaysLabel, 'Always allow npm test');
    expect(p2.offersAllowAlways, isTrue);
    expect(p2.allowAlwaysLabel, isNull);
  });

  test('transcript tracks syntheticBypass across session.ready, mode.changed, and reset', () {
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'session.ready', 'permissionMode': 'bypassPermissions', 'syntheticBypass': true},
      ]);
    expect((transcript.mode, transcript.syntheticBypass), ('bypassPermissions', true));

    transcript.apply([
      {'type': 'mode.changed', 'modeId': 'default'},
    ]);
    expect((transcript.mode, transcript.syntheticBypass), ('default', false));

    transcript.apply([
      {'type': 'mode.changed', 'modeId': 'bypassPermissions', 'synthetic': true},
    ]);
    expect((transcript.mode, transcript.syntheticBypass), ('bypassPermissions', true));

    // Also tolerates `mode` key on `mode.changed`.
    transcript.apply([
      {'type': 'mode.changed', 'mode': 'plan'},
    ]);
    expect((transcript.mode, transcript.syntheticBypass), ('plan', false));

    transcript.reset(const []);
    expect((transcript.mode, transcript.syntheticBypass), (null, false));
  });

  test('partial streaming tool arguments skip JSON decoding until complete', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
      ]);
    final before = debugAgentTranscriptJsonDecodes;
    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'a1',
        'time': 2,
        'delta': {
          'kind': 'tool-args',
          'callId': 'w1',
          'name': 'Write',
          'partialJson': '{"file_path":"/tmp/a.txt","content":"',
        },
      },
    ]);
    expect(debugAgentTranscriptJsonDecodes, before);
    var tool = only<ToolChatItem>(transcript);
    expect((tool.name, tool.status), ('write', ToolStatus.streaming));
    expect(tool.arguments, '{"file_path":"/tmp/a.txt","content":"');

    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'a1',
        'time': 2,
        'delta': {
          'kind': 'tool-args',
          'callId': 'w1',
          'name': 'Write',
          'partialJson': '{"file_path":"/tmp/a.txt","content":"hello"}',
        },
      },
    ]);
    expect(debugAgentTranscriptJsonDecodes, before + 1);
    tool = only<ToolChatItem>(transcript);
    expect(tool.name, 'write');
    expect(tool.arguments, jsonEncode({'file_path': '/tmp/a.txt', 'content': 'hello'}));
  });

  test('consecutive streamed chunks coalesce without crossing boundaries', () {
    Event delta(String kind, String text) => {
      'type': 'assistant.delta',
      'attemptId': 'a1',
      'time': 2,
      'delta': {'kind': kind, 'text': text},
    };
    final transcript = AgentTranscript()
      ..reset([
        turnStart(),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
      ]);
    final writes = debugAgentTranscriptTextWrites;
    final firstBatch = [
      delta('text', 'Hel'),
      delta('text', 'lo'),
      delta('reasoning', 'Th'),
      delta('reasoning', 'ink'),
      delta('text', '!'),
    ];
    transcript.apply(firstBatch);
    expect(debugAgentTranscriptTextWrites - writes, 3, reason: 'one write per contiguous kind run');
    var draft = only<AssistantChatItem>(transcript);
    expect((draft.text, draft.reasoning), ('Hello!', 'Think'));
    // Coalesced copies never alter input events.
    expect((firstBatch[0]['delta']! as Map)['text'], 'Hel');

    final boundaryWrites = debugAgentTranscriptTextWrites;
    transcript.apply([delta('text', ' more'), user(3, 'steer', id: 'c2'), delta('text', ' after')]);
    expect(debugAgentTranscriptTextWrites - boundaryWrites, 2, reason: 'the steer breaks the run');
    expect(only<AssistantChatItem>(transcript).text, 'Hello! more after');

    transcript.apply([delta('text', 'x'), delta('text', 'y'), turnEnd('interrupted')]);
    draft = only<AssistantChatItem>(transcript);
    expect((draft.streaming, draft.interrupted, draft.text), (false, true, 'Hello! more afterxy'));
    expect(transcript.items.whereType<NoticeChatItem>().single.kind, 'interrupted');
  });

  test('long history snapshots reuse items and turns while a live draft streams', () {
    final events = <Event>[
      for (var i = 0; i < 120; i++) ...[
        {'type': 'turn.start', 'turn': i + 1, 'origin': 'user', 'time': i * 10},
        user(i * 2 + 1, 'question $i', id: 'u$i'),
        {
          'type': 'assistant.message',
          'attemptId': 'a$i',
          'seq': i * 2 + 2,
          'time': i * 2 + 2,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': 'answer $i'},
          ],
        },
        turnEnd('completed', i + 1),
      ],
      turnStart(121),
      {'type': 'assistant.attempt.start', 'attemptId': 'live', 'turn': 121, 'step': 1, 'time': 9000},
    ];
    final transcript = AgentTranscript()..reset(events);
    final turnsBuilds = debugAgentTranscriptTurnsBuilds;
    final itemBuilds = debugAgentTranscriptItemSnapshotBuilds;
    final items = transcript.items;
    final turns = transcript.turns;
    expect(debugAgentTranscriptItemSnapshotBuilds, itemBuilds + 1);
    expect(debugAgentTranscriptTurnsBuilds, turnsBuilds + 1);
    expect(identical(transcript.items, items), isTrue);
    expect(identical(transcript.turns, turns), isTrue);

    for (var i = 0; i < 20; i++) {
      transcript.apply([
        {
          'type': 'assistant.delta',
          'attemptId': 'live',
          'delta': {'kind': 'text', 'text': '$i'},
        },
      ]);
      expect(identical(transcript.turns, turns), isTrue, reason: 'turns did not change');
      expect(debugAgentTranscriptItemSnapshotBuilds, itemBuilds + 1, reason: 'only the live slot is patched');
      expect(identical(transcript.items.first, items.first), isTrue);
    }
    expect(transcript.items.whereType<AssistantChatItem>().last.text, List.generate(20, (i) => '$i').join());

    // A structural event (new turn/user row) rebuilds the base snapshot once.
    transcript.apply([user(10000, 'new steer', id: 'new')]);
    final after = transcript.items;
    expect(debugAgentTranscriptItemSnapshotBuilds, itemBuilds + 2);
    expect(identical(after.first, items.first), isTrue);
    expect(after.length, items.length + 1);
  });

  test('items views report their first changed index across patches and snapshots', () {
    Event delta(String text) => {
      'type': 'assistant.delta',
      'attemptId': 'live',
      'delta': {'kind': 'text', 'text': text},
    };
    final events = <Event>[
      turnStart(),
      user(1, 'question', id: 'u1'),
      call(2, 't1', 'Bash', {'command': 'ls'}),
      {'type': 'assistant.attempt.start', 'attemptId': 'live', 'turn': 1, 'step': 1, 'time': 3},
      delta('start'),
    ];
    final transcript = AgentTranscript()..reset(events);
    final initial = transcript.items as AgentItemsView;
    expect(transcript.items, isA<AgentItemsView>());
    expect(identical(transcript.items, initial), isTrue);
    expect(initial.firstChangedIndex(initial), initial.length);

    final toolIndex = initial.indexWhere((item) => item is ToolChatItem && item.callId == 't1');
    final draftIndex = initial.indexWhere((item) => item is AssistantChatItem && item.streaming);
    expect(toolIndex, isNonNegative);
    expect(draftIndex, isNonNegative);
    expect(toolIndex, isNot(draftIndex));
    final initialDraft = initial[draftIndex];
    final initialLength = initial.length;

    transcript.apply([result(3, 't1', text: 'out')]);
    final afterResult = transcript.items as AgentItemsView;
    expect(afterResult.firstChangedIndex(initial), toolIndex);
    expect(initial.firstChangedIndex(afterResult), toolIndex);
    expect(identical(afterResult[toolIndex], initial[toolIndex]), isFalse);

    transcript.apply([delta(' one')]);
    final afterDelta = transcript.items as AgentItemsView;
    expect(afterDelta.firstChangedIndex(afterResult), draftIndex);
    final firstPatched = toolIndex < draftIndex ? toolIndex : draftIndex;
    expect(afterDelta.firstChangedIndex(initial), firstPatched);

    var previous = afterDelta;
    for (var i = 0; i < 4; i++) {
      transcript.apply([delta('$i')]);
      final current = transcript.items as AgentItemsView;
      expect(identical(transcript.items, current), isTrue);
      expect(current.firstChangedIndex(previous), draftIndex);
      expect(previous.firstChangedIndex(current), draftIndex);
      expect(current.firstChangedIndex(current), current.length);
      expect(previous.firstChangedIndex(previous), previous.length);
      previous = current;
    }

    // A structural change starts a new base list, so old views cannot be diffed.
    final beforeStructural = previous;
    transcript.apply([user(4, 'later', id: 'u2')]);
    final afterStructural = transcript.items as AgentItemsView;
    expect(afterStructural.length, beforeStructural.length + 1);
    expect(afterStructural.firstChangedIndex(beforeStructural), isNull);
    expect(beforeStructural.firstChangedIndex(afterStructural), isNull);

    // Old snapshots keep their rows and length after later updates.
    expect((initial[draftIndex] as AssistantChatItem).text, 'start');
    expect(initial[draftIndex], same(initialDraft));
    expect(initial.length, initialLength);
    expect(beforeStructural[draftIndex], isA<AssistantChatItem>());

    // A different transcript or a reset conversation never shares a base.
    final other = AgentTranscript()..reset(events);
    final otherView = other.items as AgentItemsView;
    expect(otherView.firstChangedIndex(initial), isNull);
    expect(initial.firstChangedIndex(otherView), isNull);
    transcript.reset(events);
    final reopened = transcript.items as AgentItemsView;
    expect(reopened.firstChangedIndex(afterStructural), isNull);
    expect(afterStructural.firstChangedIndex(reopened), isNull);
  });

  test('turn.start enters running from disposed and non-idle statuses while preserving requires-action', () {
    final transcript = AgentTranscript()
      ..reset([
        {'type': 'session.status', 'status': 'disposed'},
      ]);
    expect(transcript.running, isFalse);

    transcript.apply([turnStart(1)]);
    expect((transcript.status, transcript.running), ('running', true));

    transcript.apply([
      {'type': 'session.status', 'status': 'requires-action'},
      turnStart(2),
    ]);
    expect((transcript.status, transcript.running), ('requires-action', true));

    transcript.apply([turnEnd('completed', 2)]);
    expect((transcript.status, transcript.running), ('idle', false));
  });

  test('active streaming and tool events recover running after trimmed turn.start or out-of-order idle', () {
    // Mid-turn reset whose log was trimmed past turn.start: streaming draft restores running.
    final trimmed = AgentTranscript()
      ..reset([
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 2, 'time': 2},
        {
          'type': 'assistant.delta',
          'attemptId': 'a1',
          'index': 0,
          'time': 3,
          'delta': {'kind': 'reasoning', 'text': 'thinking...'},
        },
      ]);
    expect((trimmed.status, trimmed.running), ('running', true));
    trimmed.apply([turnEnd('completed', 1)]);
    expect((trimmed.status, trimmed.running), ('idle', false));

    // Out-of-order session.status: idle while turn keeps streaming deltas / tools recovers immediately.
    final transcript = AgentTranscript()
      ..reset([
        turnStart(1),
        {'type': 'session.status', 'status': 'idle'},
      ]);
    expect(transcript.running, isFalse);

    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'a2',
        'index': 0,
        'time': 4,
        'delta': {'kind': 'reasoning', 'text': 'still going'},
      },
    ]);
    expect((transcript.status, transcript.running), ('running', true));

    transcript.apply([
      {'type': 'session.status', 'status': 'idle'},
      call(5, 't1', 'Bash', {'command': 'ls'}),
    ]);
    expect((transcript.status, transcript.running), ('running', true));

    transcript.apply([
      {'type': 'session.status', 'status': 'idle'},
      {'type': 'tool.output', 'callId': 't1', 'text': 'out'},
    ]);
    expect((transcript.status, transcript.running), ('running', true));

    transcript.apply([
      {'type': 'session.status', 'status': 'idle'},
      {
        'type': 'assistant.delta',
        'attemptId': 'a3',
        'index': 0,
        'time': 6,
        'delta': {'kind': 'tool-args', 'callId': 't2', 'name': 'Write', 'partialJson': '{"file_path":"a.dart"'},
      },
    ]);
    expect((transcript.status, transcript.running), ('running', true));

    transcript.apply([turnEnd('completed', 1)]);
    expect((transcript.status, transcript.running), ('idle', false));
  });

  test('settled, late, background, subagent, and disposed events never cause false running', () {
    final transcript = AgentTranscript()
      ..reset([
        turnStart(1),
        {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'turn': 1, 'step': 1, 'time': 2},
        {
          'type': 'assistant.message',
          'seq': 1,
          'attemptId': 'a1',
          'time': 3,
          'canonical': true,
          'blocks': [
            {'type': 'text', 'text': 'done'},
          ],
        },
        call(2, 't1', 'Bash', {'command': 'echo ok'}),
        result(3, 't1', text: 'ok'),
        turnEnd('completed', 1),
      ]);
    expect(transcript.running, isFalse);

    // Late deltas/output on settled rows, background task output, and subagent lane calls stay idle.
    transcript.apply([
      {
        'type': 'assistant.delta',
        'attemptId': 'a1',
        'index': 0,
        'time': 4,
        'delta': {'kind': 'text', 'text': 'late'},
      },
      {
        'type': 'assistant.delta',
        'attemptId': 'a1',
        'index': 0,
        'time': 5,
        'delta': {'kind': 'tool-args', 'callId': 't1', 'name': 'Bash', 'partialJson': '{}'},
      },
      {'type': 'tool.output', 'callId': 't1', 'text': 'late output'},
      {'type': 'task.start', 'taskId': 'bg1', 'kind': 'shell', 'description': 'watch', 'time': 6},
      {'type': 'task.output', 'taskId': 'bg1', 'text': 'tick', 'time': 7},
      call(4, 'sub1', 'Read', {'file_path': 'a.dart'}, parent: 'lane1'),
    ]);
    expect((transcript.status, transcript.running), ('idle', false));

    // Explicit session.status: idle without turn.end (e.g. backend systemError) settles to idle.
    transcript.apply([
      turnStart(2),
      {'type': 'session.status', 'status': 'idle'},
    ]);
    expect((transcript.status, transcript.running), ('idle', false));

    // requires-action and disposed are not clobbered by streaming deltas.
    transcript.apply([
      {'type': 'session.status', 'status': 'requires-action'},
      {'type': 'assistant.attempt.start', 'attemptId': 'a2', 'turn': 2, 'step': 1, 'time': 8},
    ]);
    expect(transcript.status, 'requires-action');

    transcript.apply([
      {'type': 'session.status', 'status': 'disposed'},
      {
        'type': 'assistant.delta',
        'attemptId': 'a2',
        'index': 0,
        'time': 9,
        'delta': {'kind': 'text', 'text': 'late after dispose'},
      },
    ]);
    expect((transcript.status, transcript.running), ('disposed', false));
  });
}
