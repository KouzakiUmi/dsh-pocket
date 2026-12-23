/// Unit tests for message actions, plus an opt-in live group against a
/// throwaway `dsh web` (no real model needed):
/// ```sh
/// DSH_LIVE_URL='http://127.0.0.1:3080/?token=...' DSH_LIVE_CWD=/tmp/x \
///   dart test test/messages_api_test.dart
/// ```
/// Without credentials every turn fails but the prompts are still recorded;
/// the reply branch and feedback checks need a model (any Anthropic-Messages
/// endpoint behind `DEEPSEEK_BASE_URL` will do) and are skipped otherwise.
library;

import 'dart:async';
import 'dart:io';

import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

/// Unary calls only: a scripted Host behind [DshClient.withCarrier].
class _RpcCarrier extends DshCarrier {
  final Map<String, RpcResult Function(Map<String, Object?> request)> handlers = {};
  final List<(String, Map<String, Object?>)> calls = [];

  @override
  String get kind => 'memory';

  @override
  DshTracer? get tracer => null;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    final request = (args['request'] as Map).cast<String, Object?>();
    calls.add((endpoint, request));
    return handlers[endpoint]?.call(request) ?? const RpcError(DshRemoteException('gateway/not-found', 'missing'));
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => throw UnsupportedError('no streams in this test');

  @override
  Future<void> close() async {}

  List<String> get endpoints => [for (final (endpoint, _) in calls) endpoint];
}

// Observe content reads without relying on wall-clock timings.
class _ObservedReply extends Message {
  _ObservedReply()
    : super(
        id: 'observed',
        role: MessageRole.assistant,
        parts: const [TextPart('answer')],
        source: const MessageSource('assistant', {}),
      );

  int reads = 0;

  @override
  List<Part> get parts {
    reads++;
    return super.parts;
  }
}

/// One `SessionWireEvent`.
SessionLogEvent _event(int seq, String type, [Map<String, Object?> data = const {}]) =>
    SessionLogEvent.fromJson({'seq': seq, 'time': 1760000000000 + seq, 'type': type, 'data': data});

SessionLogEvent _prompt(int seq, String text) => _event(seq, 'user/message', {
  'id': 'u$seq',
  'role': 'user',
  'content': [
    {'type': 'text', 'text': text},
  ],
  'source': {'kind': 'user', 'rpcId': 'r$seq'},
});

SessionLogEvent _reply(int seq, String text, {int turn = 1, bool toolCall = false, bool interrupted = false}) =>
    _event(seq, 'assistant/message', {
      'turn': turn,
      'step': 1,
      if (interrupted) 'interrupted': true,
      'message': {
        'id': 'm$seq',
        'role': 'assistant',
        'content': [
          if (text.isNotEmpty) {'type': 'text', 'text': text},
          if (toolCall) {'type': 'toolCall', 'id': 'c$seq', 'name': 'bash', 'arguments': <String, Object?>{}},
        ],
        'source': {'kind': 'assistant'},
      },
    });

SessionLogEvent _turnEnd(int seq, String kind, {int turn = 1}) => _event(seq, 'turn/end', {
  'turn': turn,
  'reason': {'kind': kind},
});

/// The shape DSH 0.2.1-rc.2 writes for two idle-sent prompts (captured live,
/// bookkeeping events kept so the walk has to step over them).
List<SessionLogEvent> _twoTurns() => [
  _event(0, 'permission/preset', {'preset': 'workspace-write'}),
  _event(1, 'sandbox/mode', {'mode': 'workspace-write'}),
  _event(2, 'approval/policy', {'policy': 'ask'}),
  _event(3, 'agent/inbox/spliced', {'target': 'next-turn', 'start': 0, 'inserted': <Object?>[]}),
  _event(4, 'turn/start', {'turn': 1}),
  _event(5, 'agent/inbox/spliced', {'target': 'next-turn', 'start': 0, 'removedCount': 1, 'inserted': <Object?>[]}),
  _event(6, 'step/start', {'turn': 1, 'step': 1}),
  _event(7, 'system/message', {'turn': 1, 'step': 1}),
  _prompt(8, 'first prompt'),
  _event(9, 'request/header'),
  _event(10, 'session/title', {'title': '测试'}),
  _reply(11, '这是测试回复。'),
  _event(12, 'step/end', {'turn': 1, 'step': 1}),
  _turnEnd(13, 'completed'),
  _event(14, 'session/title', {'title': '测试标题'}),
  _event(15, 'agent/inbox/spliced', {'target': 'next-turn', 'start': 0, 'inserted': <Object?>[]}),
  _event(16, 'turn/start', {'turn': 2}),
  _event(17, 'agent/inbox/spliced', {'target': 'next-turn', 'start': 0, 'removedCount': 1, 'inserted': <Object?>[]}),
  _event(18, 'step/start', {'turn': 2, 'step': 1}),
  _prompt(19, 'second prompt'),
  _reply(20, '第二个回复', turn: 2),
  _event(21, 'step/end', {'turn': 2, 'step': 1}),
  _turnEnd(22, 'completed', turn: 2),
];

Map<String, Object?> _feedbackItem({String rating = 'positive', String version = 'v1', String? category}) => {
  'messageId': 'm11',
  'rating': rating,
  'version': version,
  'category': ?category,
  'createdAt': 1760000000000,
  'updatedAt': 1760000000001,
};

void main() {
  group('forkPointAfterReply', () {
    test('a reply that closes its turn branches at the turn/end', () {
      final events = _twoTurns();
      expect(forkPointAfterReply(events, 11), 13);
      expect(forkPointAfterReply(events, 20), 22);
    });

    test('a reply is looked up from its own event on', () {
      final transcript = ChatTranscript();
      _twoTurns().forEach(transcript.apply);
      expect(transcript.eventsFrom(20).map((event) => event.seq), [20, 21, 22]);
      expect(forkPointAfterReply(transcript.eventsFrom(20), 20), 22);
    });

    test('an aborted turn still branches after its last reply', () {
      final events = [_prompt(1, 'go'), _reply(2, 'partial'), _turnEnd(3, 'aborted')];
      expect(forkPointAfterReply(events, 2), 3);
    });

    test('not when something visible follows the reply in its turn', () {
      final tool = [
        _reply(1, 'let me look', toolCall: true),
        _event(2, 'tool/call', {'turn': 1}),
        _turnEnd(3, 'completed'),
      ];
      expect(forkPointAfterReply(tool, 1), isNull);
      final laterStep = [_reply(1, 'first'), _reply(2, 'second'), _turnEnd(3, 'completed')];
      expect(forkPointAfterReply(laterStep, 1), isNull);
      expect(forkPointAfterReply(laterStep, 2), 3);
      final failed = [_reply(1, 'text'), _turnEnd(2, 'error')];
      expect(forkPointAfterReply(failed, 1), isNull);
      final retried = [
        _reply(1, 'text'),
        _event(2, 'llm/retry', {'turn': 1, 'retry': 1}),
        _turnEnd(3, 'completed'),
      ];
      expect(forkPointAfterReply(retried, 1), isNull);
    });

    test('not for a running turn, a reply without text, or another event', () {
      expect(forkPointAfterReply([_reply(1, 'streaming done'), _event(2, 'step/end')], 1), isNull);
      expect(forkPointAfterReply([_reply(1, '', toolCall: true), _turnEnd(2, 'completed')], 1), isNull);
      expect(forkPointAfterReply(_twoTurns(), 8), isNull);
      expect(forkPointAfterReply(_twoTurns(), 99), isNull);
    });

    void checkCuts(ChatTranscript transcript, Map<int, int?> expected) {
      final plain = transcript.events.toList();
      for (final entry in expected.entries) {
        final seq = entry.key;
        expect(forkPointAfterReply(plain, seq), entry.value, reason: 'list at $seq');
        expect(forkPointAfterReply(transcript.events, seq), entry.value, reason: 'log at $seq');
      }
    }

    test('strict appends do not reread a pending or settled reply', () {
      final transcript = ChatTranscript();
      final message = _ObservedReply();
      transcript.apply(AssistantMessageEvent(1, DateTime.utc(2026), const {}, turn: 1, step: 1, message: message));
      expect(forkPointAfterReply(transcript.events, 1), isNull);
      final initialReads = message.reads;
      expect(initialReads, greaterThan(0));
      for (var seq = 2; seq <= 64; seq++) {
        transcript.apply(seq == 32 ? _turnEnd(seq, 'completed') : _event(seq, 'session/title'));
        expect(forkPointAfterReply(transcript.events, 1), seq < 32 ? null : 32);
      }
      expect(message.reads, initialReads);
      transcript.apply(_event(31, 'tool/result'));
      expect(forkPointAfterReply(transcript.events, 1), isNull);
    });

    test('an unfinished reply advances across appends without disturbing settled turns', () {
      final transcript = ChatTranscript();
      checkCuts(transcript, {11: null});
      transcript.apply(_reply(11, 'first'));
      checkCuts(transcript, {11: null});
      transcript.apply(_event(12, 'step/end'));
      checkCuts(transcript, {11: null, 12: null});
      transcript.apply(_turnEnd(13, 'completed'));
      checkCuts(transcript, {11: 13});
      transcript.apply(_reply(21, 'second', turn: 2));
      checkCuts(transcript, {11: 13, 21: null});
      transcript.apply(_reply(22, 'partial', turn: 2, interrupted: true));
      checkCuts(transcript, {22: null, 21: null, 11: 13});
      transcript.apply(_turnEnd(23, 'aborted', turn: 2));
      checkCuts(transcript, {21: null, 22: 23, 11: 13});
    });

    test('replacing events inside unchanged bounds invalidates both positive and negative cuts', () {
      final transcript = ChatTranscript();
      _twoTurns().forEach(transcript.apply);
      checkCuts(transcript, {11: 13, 20: 22});
      for (final blocker in ['tool/call', 'tool/result', 'llm/retry', 'assistant/message']) {
        transcript.apply(_event(12, blocker));
        checkCuts(transcript, {11: null, 20: 22});
        transcript.apply(_event(12, 'step/end'));
        checkCuts(transcript, {11: 13});
      }
      transcript.apply(_reply(11, ' \n\t\uFEFF\u0085 ', interrupted: true));
      checkCuts(transcript, {11: null});
      transcript.apply(_reply(11, 'restored'));
      checkCuts(transcript, {11: 13});
      transcript.apply(_turnEnd(13, 'error'));
      checkCuts(transcript, {11: null});
    });

    test('a prepended reply can close at a loaded end and an equal-range resync can revoke it', () {
      final transcript = ChatTranscript();
      final events = _twoTurns();
      events.where((event) => event.seq >= 13).forEach(transcript.apply);
      checkCuts(transcript, {11: null, 20: 22});
      transcript.prependHistory(HistoryPage(events.where((event) => event.seq < 13).toList(), false));
      checkCuts(transcript, {11: 13, 20: 22});
      final snapshot = SessionSnapshotEvent.fromJson('s', {'cursor': 22}, isResync: true);
      transcript.apply(
        snapshot.withEvents([
          for (final event in events)
            if (event.seq == 12) _event(12, 'tool/result') else event,
        ]),
      );
      checkCuts(transcript, {11: null, 20: 22});
      transcript.apply(snapshot.withEvents(events));
      checkCuts(transcript, {11: 13, 20: 22});
    });

    test('transcript.events matches plain list step by step across mutations, prepend and resync', () {
      SessionLogEvent reply(
        int seq,
        String text, {
        int turn = 1,
        int step = 1,
        bool interrupted = false,
      }) => _event(seq, 'assistant/message', {
        'turn': turn,
        'step': step,
        'interrupted': interrupted,
        'message': {
          'id': 'm$seq',
          'role': 'assistant',
          'content': [
            {'type': 'text', 'text': text},
          ],
          'source': {'kind': 'assistant'},
        },
      });

      SessionLogEvent toolResult(int seq, {int turn = 1, String callId = 'c1'}) => _event(seq, 'tool/result', {
        'turn': turn,
        'step': 1,
        'message': {
          'id': 'r$seq',
          'role': 'tool',
          'toolCallId': callId,
          'content': [
            {'type': 'text', 'text': 'ok'},
          ],
        },
      });

      SessionSnapshotEvent snapshot(
        List<SessionLogEvent> events, {
        required int cursor,
        bool hasMore = false,
        bool isResync = false,
      }) => SessionSnapshotEvent(
        sessionId: 's',
        header: SessionHeader.fromJson({'id': 's', 'version': 4, 'createdAt': 1000}),
        cursor: cursor,
        events: events,
        hasMore: hasMore,
        projections: SessionProjections.empty,
        assistantRevision: 0,
        isResync: isResync,
      );

      void checkParity(ChatTranscript transcript, List<int> seqs, Map<int, int?> expected, String stage) {
        final plain = transcript.events.toList();
        expect(transcript.events, isA<SessionLogView>(), reason: stage);
        for (final seq in seqs) {
          final fromTranscript = forkPointAfterReply(transcript.events, seq);
          final fromList = forkPointAfterReply(plain, seq);
          expect(fromTranscript, fromList, reason: '$stage at seq $seq');
          if (expected.containsKey(seq)) {
            expect(fromTranscript, expected[seq], reason: '$stage expected at seq $seq');
          }
        }
      }

      // 1. Incomplete -> completed, whitespace-only text, and interrupted reply with text.
      final transcript = ChatTranscript();
      const probed = [1, 2, 3, 4, 5, 10, 11, 12, 13, 14, 15, 20, 21, 22, 99];
      checkParity(transcript, probed, {1: null, 2: null, 99: null}, 'empty');

      transcript.apply(_prompt(10, 'q1'));
      transcript.apply(reply(11, 'answer'));
      transcript.apply(_event(12, 'step/end', {'turn': 1, 'step': 1}));
      checkParity(transcript, probed, {10: null, 11: null, 12: null}, 'incomplete reply');

      transcript.apply(_turnEnd(13, 'completed'));
      checkParity(transcript, probed, {11: 13}, 'completed reply');

      // Same-seq replacement: visible reply -> whitespace-only -> interrupted with text -> interrupted blank.
      transcript.apply(reply(11, ' \n\t\uFEFF\u0085 '));
      checkParity(transcript, probed, {11: null}, 'replaced with whitespace-only reply');

      transcript.apply(reply(11, 'partial', interrupted: true));
      transcript.apply(_turnEnd(13, 'aborted'));
      checkParity(transcript, probed, {11: 13}, 'replaced with interrupted reply with text');

      transcript.apply(reply(11, ' \uFEFF ', interrupted: true));
      checkParity(transcript, probed, {11: null}, 'replaced with interrupted blank reply');

      transcript.apply(reply(11, 'restored', interrupted: true));
      transcript.apply(_turnEnd(13, 'error'));
      checkParity(transcript, probed, {11: null}, 'turn/end replaced with error');

      transcript.apply(_turnEnd(13, 'completed'));
      checkParity(transcript, probed, {11: 13}, 'turn/end restored to completed');

      // 2. Blocking events: tool/call, tool/result, llm/retry, and same-seq swap back to bookkeeping.
      transcript.apply(_event(12, 'tool/call', {'turn': 1}));
      checkParity(transcript, probed, {11: null}, 'blocked by tool/call');

      transcript.apply(toolResult(12));
      checkParity(transcript, probed, {11: null}, 'blocked by tool/result');

      transcript.apply(_event(12, 'llm/retry', {'turn': 1, 'retry': 1}));
      checkParity(transcript, probed, {11: null}, 'blocked by llm/retry');

      transcript.apply(_event(12, 'session/title', {'title': 'ok'}));
      checkParity(transcript, probed, {11: 13}, 'blocker replaced by session/title');

      // 3. Same-seq replacement of a reply by a non-reply event and back.
      transcript.apply(_event(11, 'session/title', {'title': 'not a reply'}));
      checkParity(transcript, probed, {11: null}, 'reply replaced by title');

      transcript.apply(reply(11, 'back'));
      checkParity(transcript, probed, {11: 13}, 'title replaced back by reply');

      // 4. Prepend older history page across a turn/end already in the tail snapshot.
      final paged = ChatTranscript();
      paged.apply(
        snapshot(
          [_turnEnd(13, 'completed'), _prompt(20, 'q2'), reply(21, 'second', turn: 2), _turnEnd(22, 'completed', turn: 2)],
          cursor: 22,
          hasMore: true,
        ),
      );
      checkParity(paged, probed, {11: null, 21: 22}, 'tail snapshot before prepend');

      paged.prependHistory(
        HistoryPage(
          [
            _prompt(10, 'q1'),
            reply(11, 'first'),
            _event(12, 'step/end', {'turn': 1, 'step': 1}),
          ],
          false,
        ),
      );
      checkParity(paged, probed, {11: 13, 21: 22}, 'after prepend across turn/end');

      // 5. Same-range resync snapshot replacing events inside the loaded seq range.
      final identical = snapshot(paged.events.toList(), cursor: 22, isResync: true);
      paged.apply(identical);
      checkParity(paged, probed, {11: 13, 21: 22}, 'after identical same-range resync');

      paged.apply(
        snapshot(
          [
            _prompt(10, 'q1'),
            reply(11, 'first'),
            toolResult(12),
            _turnEnd(13, 'completed'),
            _prompt(20, 'q2'),
            reply(21, 'second partial', turn: 2, interrupted: true),
            _turnEnd(22, 'aborted', turn: 2),
          ],
          cursor: 22,
          isResync: true,
        ),
      );
      checkParity(paged, probed, {11: null, 21: 22}, 'after same-range resync introducing tool/result blocker');

      paged.apply(
        snapshot(
          [
            _prompt(10, 'q1'),
            reply(11, ' \t\n '),
            _event(12, 'llm/retry', {'turn': 1, 'retry': 1}),
            _turnEnd(13, 'completed'),
            _prompt(20, 'q2'),
            reply(21, 'second final', turn: 2),
            _turnEnd(22, 'completed', turn: 2),
          ],
          cursor: 22,
          isResync: true,
        ),
      );
      checkParity(paged, probed, {11: null, 21: 22}, 'after same-range resync with blank reply and retry');

      paged.apply(
        snapshot(
          [
            _prompt(10, 'q1'),
            reply(11, 'first again'),
            _event(12, 'step/end', {'turn': 1, 'step': 1}),
            _turnEnd(13, 'completed'),
            _prompt(20, 'q2'),
            reply(21, 'second final', turn: 2),
            _turnEnd(22, 'completed', turn: 2),
          ],
          cursor: 22,
          isResync: true,
        ),
      );
      checkParity(paged, probed, {11: 13, 21: 22}, 'after same-range resync restoring both replies');

      // 6. Another reply after seq 11 blocks the earlier reply.
      paged.apply(reply(12, 'second step', step: 2));
      checkParity(paged, probed, {11: null, 12: 13, 21: 22}, 'later assistant/message blocks seq 11');
    });
  });

  group('forkPointBeforePrompt', () {
    test('steps back over how the prompt was delivered', () {
      final events = _twoTurns();
      // The second prompt: everything through the title written after turn 1.
      expect(forkPointBeforePrompt(events, 19), 14);
      // The first prompt: the session's opening settings.
      expect(forkPointBeforePrompt(events, 8), 2);
    });

    test('a message that joined a running turn cuts after the step before it', () {
      final events = [
        _turnEnd(0, 'completed'),
        _event(1, 'turn/start', {'turn': 2}),
        _prompt(2, 'first'),
        _reply(3, 'working', turn: 2),
        _event(4, 'step/end', {'turn': 2, 'step': 1}),
        _event(5, 'step/start', {'turn': 2, 'step': 2}),
        _event(6, 'agent/inbox/spliced', {'target': 'next-step', 'start': 0, 'removedCount': 1}),
        _prompt(7, 'steer'),
      ];
      expect(forkPointBeforePrompt(events, 7), 4);
    });

    test('null when the events before the prompt are not loaded', () {
      final tail = _twoTurns().where((e) => e.seq >= 16).toList();
      expect(forkPointBeforePrompt(tail, 19), isNull);
      final gap = _twoTurns().where((e) => e.seq != 17).toList();
      expect(forkPointBeforePrompt(gap, 19), isNull);
      expect(forkPointBeforePrompt([_event(0, 'agent/inbox/spliced'), _prompt(1, 'hi')], 1), isNull);
    });

    test('SessionLogView.eventAt looks up exact seq without matching gaps', () {
      final empty = ChatTranscript();
      final emptyView = empty.events as SessionLogView;
      expect(emptyView.eventAt(0), isNull);

      final transcript = ChatTranscript();
      _twoTurns().where((e) => e.seq != 17).forEach(transcript.apply);
      final view = transcript.events as SessionLogView;
      expect(view.eventAt(-1), isNull);
      expect(view.eventAt(0)?.type, 'permission/preset');
      expect(view.eventAt(14)?.seq, 14);
      expect(view.eventAt(17), isNull);
      expect(view.eventAt(22)?.type, 'turn/end');
      expect(view.eventAt(23), isNull);
    });

    test('SessionLogView fast path matches plain Iterable across normal, gap, and tail cases', () {
      final cases = <(String, List<SessionLogEvent>, List<int>)>[
        ('two turns', _twoTurns(), [0, 1, 2, 8, 14, 15, 19, 22, 23]),
        (
          'steer in running turn',
          [
            _turnEnd(0, 'completed'),
            _event(1, 'turn/start', {'turn': 2}),
            _prompt(2, 'first'),
            _reply(3, 'working', turn: 2),
            _event(4, 'step/end', {'turn': 2, 'step': 1}),
            _event(5, 'step/start', {'turn': 2, 'step': 2}),
            _event(6, 'agent/inbox/spliced', {'target': 'next-step', 'start': 0, 'removedCount': 1}),
            _prompt(7, 'steer'),
          ],
          [0, 2, 7],
        ),
        ('missing prefix', _twoTurns().where((e) => e.seq >= 16).toList(), [16, 19]),
        ('gap in delivery chain', _twoTurns().where((e) => e.seq != 17).toList(), [8, 19]),
        ('delivery only prefix', [_event(0, 'agent/inbox/spliced'), _prompt(1, 'hi')], [1]),
        ('empty log', const [], [0, 5]),
      ];
      for (final (name, events, prompts) in cases) {
        final transcript = ChatTranscript();
        events.forEach(transcript.apply);
        expect(transcript.events, isA<SessionLogView>(), reason: name);
        for (final promptSeq in prompts) {
          expect(
            forkPointBeforePrompt(transcript.events, promptSeq),
            forkPointBeforePrompt(events, promptSeq),
            reason: '$name at seq $promptSeq',
          );
        }
      }

      // A gap right before the prompt returns null even when earlier history exists.
      final transcript = ChatTranscript();
      for (var seq = 0; seq < 200; seq++) {
        if (seq == 196) continue;
        transcript.apply(switch (seq) {
          197 => _event(seq, 'turn/start', {'turn': 10}),
          198 => _event(seq, 'step/start', {'turn': 10, 'step': 1}),
          199 => _prompt(seq, 'tail'),
          _ => _turnEnd(seq, 'completed', turn: seq),
        });
      }
      final list = transcript.events.toList();
      expect(forkPointBeforePrompt(transcript.events, 199), isNull);
      expect(forkPointBeforePrompt(list, 199), isNull);
    });
  });

  test('bumpedForkTitle counts up like the web client', () {
    expect(bumpedForkTitle('修复登录'), '修复登录 (1)');
    expect(bumpedForkTitle('修复登录 (1)'), '修复登录 (2)');
    expect(bumpedForkTitle('修复登录（9）'), '修复登录（10）');
    expect(bumpedForkTitle('v(99999999999999999999)'), 'v(100000000000000000000)');
  });

  group('forkAt', () {
    late _RpcCarrier carrier;
    late DshClient client;

    setUp(() {
      carrier = _RpcCarrier();
      client = DshClient.withCarrier(carrier);
      carrier.handlers['session/fork'] = (_) => const RpcOk({'sessionId': 'child'});
      carrier.handlers['session/updateQueue'] = (_) => const RpcOk({'accepted': true});
      carrier.handlers['session/rename'] = (request) => RpcOk({'title': request['title'], 'seq': 30});
    });

    void childProjections({String? title, List<String> queued = const []}) {
      carrier.handlers['session/projections'] = (_) => RpcOk({
        'asOfSeq': 23,
        'values': {
          'title': title,
          'inbox': {
            'next-turn': [
              for (final id in queued)
                {
                  'id': id,
                  'role': 'user',
                  'content': [
                    {'type': 'text', 'text': 'queued'},
                  ],
                  'source': {'kind': 'user-rpc'},
                },
            ],
            'next-step': <Object?>[],
          },
        },
      });
    }

    test('drops inherited queued prompts and numbers the title', () async {
      childProjections(title: '测试标题', queued: ['q1', 'q2']);
      final outcome = await client.forkAt('src', 13, sourceTitle: '我改过的标题');
      expect(outcome.sessionId, 'child');
      expect(outcome.title, '我改过的标题 (1)');
      expect(outcome.leftQueued, 0);
      expect(outcome.queueStateUnknown, isFalse);
      expect(carrier.endpoints, [
        'session/fork',
        'session/projections',
        'session/updateQueue',
        'session/updateQueue',
        'session/rename',
      ]);
      expect(carrier.calls[0].$2, {'sessionId': 'src', 'atSeq': 13});
      expect(carrier.calls[2].$2, {
        'sessionId': 'child',
        'itemId': 'q1',
        'action': {'kind': 'remove'},
      });
      expect(carrier.calls[4].$2, {'sessionId': 'child', 'title': '我改过的标题 (1)'});
    });

    test('a fork without a title keeps automatic titling', () async {
      childProjections();
      final outcome = await client.forkAt('src', 2, sourceTitle: '测试标题');
      expect(outcome.title, isNull);
      expect(carrier.endpoints, ['session/fork', 'session/projections']);
    });

    test('in-chat versions keep the current title even when the prefix lacks it', () async {
      childProjections();
      final outcome = await client.forkAt('src', 2, sourceTitle: '我改过的标题', bumpTitle: false);
      expect(outcome.title, '我改过的标题');
      expect(carrier.endpoints, ['session/fork', 'session/projections', 'session/rename']);
      expect(carrier.calls.last.$2, {'sessionId': 'child', 'title': '我改过的标题'});
    });

    test('in-chat versions do not rename an already matching title', () async {
      childProjections(title: 'T');
      final outcome = await client.forkAt('src', 13, sourceTitle: 'T', bumpTitle: false);
      expect(outcome.title, 'T');
      expect(carrier.endpoints, ['session/fork', 'session/projections']);
    });

    test('clean-up failures are reported, not thrown', () async {
      childProjections(title: 'T', queued: ['q1', 'gone']);
      carrier.handlers['session/updateQueue'] = (request) => RpcError(
        request['itemId'] == 'gone'
            ? const DshRemoteException('session/queue-item-not-found', 'already taken')
            : const DshRemoteException('gateway/internal', 'boom'),
      );
      carrier.handlers['session/rename'] = (_) => const RpcError(DshRemoteException('session/title-invalid', 'no'));
      final outcome = await client.forkAt('src', 13);
      expect(outcome.sessionId, 'child');
      expect(outcome.leftQueued, 1);
      expect(outcome.queueStateUnknown, isFalse);
      expect(outcome.title, isNull);
    });

    for (final (name, result) in <(String, RpcResult)>[
      ('fails', const RpcError(DshRemoteException('gateway/internal', 'Session projection read failed'))),
      ('returns no session', const RpcOk(null)),
    ]) {
      test('keeps the fork but reports unknown queue state when its read $name', () async {
        carrier.handlers['session/projections'] = (_) => result;
        final outcome = await client.forkAt('src', 13);
        expect(outcome.sessionId, 'child');
        expect(outcome.queueStateUnknown, isTrue);
        expect(outcome.leftQueued, 0, reason: 'unknown is not a fabricated remaining count');
        expect(carrier.endpoints, ['session/fork', 'session/projections']);
      });
    }

    test('a refused fork throws the Host error', () async {
      carrier.handlers['session/fork'] = (_) =>
          const RpcError(DshRemoteException('session/fork-unavailable', 'event 99 does not exist'));
      await expectLater(
        client.forkAt('src', 99),
        throwsA(isA<DshRemoteException>().having((e) => e.code, 'code', 'session/fork-unavailable')),
      );
      expect(carrier.endpoints, ['session/fork']);
    });
  });

  group('message feedback', () {
    late _RpcCarrier carrier;
    late DshClient client;

    setUp(() {
      carrier = _RpcCarrier();
      client = DshClient.withCarrier(carrier);
    });

    test('list parses items and skips unknown shapes', () async {
      carrier.handlers['messageFeedback/list'] = (_) => RpcOk({
        'ok': true,
        'value': {
          'items': [
            _feedbackItem(category: 'task-result'),
            {'messageId': 'x', 'rating': 'meh', 'version': 'v'},
          ],
        },
      });
      final items = await client.listMessageFeedback('s1');
      expect(items, hasLength(1));
      expect(items.single.messageId, 'm11');
      expect(items.single.rating, FeedbackRating.positive);
      expect(items.single.category, FeedbackCategory.taskResult);
      expect(carrier.calls.single.$2, {'sessionId': 's1'});
    });

    test('feedback mutations require the requested item or a confirmed absence', () async {
      carrier.handlers['messageFeedback/put'] = (_) => RpcOk({'ok': true, 'value': _feedbackItem()});
      await expectLater(client.putMessageFeedback('s1', 'other', FeedbackRating.positive, ifVersion: null),
          throwsA(isA<DshProtocolException>()));
      carrier.handlers['messageFeedback/delete'] = (_) => const RpcOk({'ok': true, 'value': {}});
      await expectLater(client.deleteMessageFeedback('s1', 'm11', ifVersion: 'v1'),
          throwsA(isA<DshProtocolException>()));
    });

    test('put sends ifVersion null to create, category and note by wire name', () async {
      carrier.handlers['messageFeedback/put'] = (_) =>
          RpcOk({'ok': true, 'value': _feedbackItem(rating: 'negative', category: 'resource-cost')});
      final item = await client.putMessageFeedback(
        's1',
        'm11',
        FeedbackRating.negative,
        ifVersion: null,
        note: '太贵了',
        category: FeedbackCategory.resourceCost,
      );
      expect(item.rating, FeedbackRating.negative);
      final request = carrier.calls.single.$2;
      expect(request, {
        'sessionId': 's1',
        'messageId': 'm11',
        'rating': 'negative',
        'note': '太贵了',
        'category': 'resource-cost',
        'ifVersion': null,
      });
      expect(request.containsKey('ifVersion'), isTrue);
    });

    test('business failures carry the code and the current item', () async {
      carrier.handlers['messageFeedback/put'] = (_) => RpcOk({
        'ok': false,
        'error': {'code': 'version-conflict', 'current': _feedbackItem(version: 'v2')},
      });
      await expectLater(
        client.putMessageFeedback('s1', 'm11', FeedbackRating.positive, ifVersion: null),
        throwsA(
          isA<MessageFeedbackException>()
              .having((e) => e.isConflict, 'conflict', isTrue)
              .having((e) => e.current?.version, 'current', 'v2'),
        ),
      );
      carrier.handlers['messageFeedback/delete'] = (_) => const RpcOk({
        'ok': false,
        'error': {'code': 'session-not-found', 'sessionId': 's1'},
      });
      await expectLater(
        client.deleteMessageFeedback('s1', 'm11', ifVersion: 'v1'),
        throwsA(isA<MessageFeedbackException>().having((e) => e.code, 'code', 'session-not-found')),
      );
    });

    test('delete sends the observed version', () async {
      carrier.handlers['messageFeedback/delete'] = (_) => const RpcOk({
        'ok': true,
        'value': {'absent': true},
      });
      await client.deleteMessageFeedback('s1', 'm11', ifVersion: 'v1');
      expect(carrier.endpoints, ['messageFeedback/delete']);
      expect(carrier.calls.single.$2, {'sessionId': 's1', 'messageId': 'm11', 'ifVersion': 'v1'});
    });
  });

  _liveGroup();
}

void _liveGroup() {
  final url = Platform.environment['DSH_LIVE_URL'];
  final cwd = Platform.environment['DSH_LIVE_CWD'];
  group('live dsh web', tags: ['live'], skip: url == null ? 'set DSH_LIVE_URL to run live tests' : null, () {
    late DshClient client;

    setUpAll(() async {
      final launch = DshLaunchUrl.tryParse(url!)!;
      client = await DshClient.connect(baseUri: launch.baseUri, token: launch.token);
    });

    tearDownAll(() async => client.close());

    Future<SessionSnapshotEvent> snapshot(String sessionId) async =>
        await client
                .watch(sessionId, options: const WatchOptions(turnWindow: TurnWindow(400, 100), maxMessages: 400))
                .firstWhere((e) => e is SessionSnapshotEvent)
            as SessionSnapshotEvent;

    /// Waits until [turns] turns have ended and the inbox holds [queued] items.
    Future<List<SessionLogEvent>> settle(String sessionId, int turns, {int queued = 0}) async {
      for (var i = 0; i < 120; i++) {
        final snap = await snapshot(sessionId);
        final ended = snap.events.whereType<TurnEndedEvent>().length;
        final inbox = snap.projections.queuedMessages.length;
        if (ended >= turns &&
            inbox == queued &&
            !snap.events.any(
              (e) => e is TurnStartedEvent && e.seq > snap.events.whereType<TurnEndedEvent>().last.seq,
            )) {
          return snap.events;
        }
        await Future<void>.delayed(const Duration(milliseconds: 250));
      }
      fail('session $sessionId did not settle');
    }

    test('edit and resend: fork just before a prompt', () async {
      final source = (await client.createSession(cwd: cwd)).sessionId;
      await client.prompt(source, 'first prompt');
      await settle(source, 1);
      await client.prompt(source, 'second prompt');
      final events = await settle(source, 2);
      final second = events.whereType<UserMessageEvent>().lastWhere((e) => e.message.text == 'second prompt');
      final cut = forkPointBeforePrompt(events, second.seq);
      expect(cut, isNotNull);
      expect(events.firstWhere((e) => e.seq == cut), isNot(isA<InboxSplicedEvent>()));

      final outcome = await client.forkAt(source, cut!);
      final child = await snapshot(outcome.sessionId);
      final inherited = child.events.where((e) => e.seq <= cut).map((e) => (e.seq, e.type)).toList();
      expect(inherited, [for (final e in events.where((e) => e.seq <= cut)) (e.seq, e.type)]);
      expect(child.events.map((e) => e.type), contains('session/end-seed'));
      expect(child.events.whereType<UserMessageEvent>().map((e) => e.message.text), isNot(contains('second prompt')));
      expect(child.projections.queuedMessages, isEmpty);
      expect(
        child.events.whereType<TurnStartedEvent>().where((e) => e.seq > cut),
        isEmpty,
        reason: 'no turn runs by itself',
      );

      // The first prompt: a fork of the session's opening settings only.
      final first = events.whereType<UserMessageEvent>().firstWhere((e) => e.message.text == 'first prompt');
      final opening = forkPointBeforePrompt(events, first.seq)!;
      final blank = await client.forkAt(source, opening, sourceTitle: 'ignored');
      expect(blank.title, isNull, reason: 'no inherited title: automatic titling stays on');
      final blankEvents = (await snapshot(blank.sessionId)).events;
      expect(
        [for (final e in blankEvents.where((e) => e.seq <= opening)) [e.seq, e.time, e.type, e.data]],
        [for (final e in events.where((e) => e.seq <= opening)) [e.seq, e.time, e.type, e.data]],
      );
      final endSeed = blankEvents.singleWhere((e) => e.type == 'session/end-seed');
      expect(endSeed.seq, opening + 1);
      expect(endSeed.data['inherited'], isTrue);
      expect(blankEvents.whereType<UserMessageEvent>(), isEmpty);

      final listed = await client.listSessions();
      final populated = listed.firstWhere((s) => s.sessionId == outcome.sessionId);
      expect(populated.blank, isFalse);
      expect(populated.isSubagent, isFalse);
      expect(populated.parentSessionId, isNull);
      final row = listed.firstWhere((s) => s.sessionId == blank.sessionId);
      expect(row.isSubagent, isFalse);
      expect(row.parentSessionId, isNull, reason: 'an ordinary fork inherits events without a subagent parent');
      expect(row.blank, isTrue);
    });

    test('a fork drops prompts it inherited from the inbox', () async {
      final source = (await client.createSession(cwd: cwd)).sessionId;
      // B and C reach the inbox while A's turn is open.
      await Future.wait([client.prompt(source, 'A'), client.prompt(source, 'B'), client.prompt(source, 'C')]);
      await Future<void>.delayed(const Duration(seconds: 2));
      final events = (await snapshot(source)).events;
      final firstEnd = events.whereType<TurnEndedEvent>().first;
      final insertsBefore = events.whereType<InboxSplicedEvent>().where(
        (e) => e.seq < firstEnd.seq && e.inserted.isNotEmpty,
      );
      expect(insertsBefore.length, greaterThan(1), reason: 'B/C were queued during turn 1');

      final outcome = await client.forkAt(source, firstEnd.seq);
      expect(outcome.leftQueued, 0);
      final child = await snapshot(outcome.sessionId);
      expect(child.projections.queuedMessages, isEmpty);
    });

    test('branch from a reply, and rate it', () async {
      final source = (await client.createSession(cwd: cwd)).sessionId;
      await client.prompt(source, 'hello');
      final events = await settle(source, 1);
      final replies = events.whereType<AssistantMessageEvent>().where((e) => e.message.text.trim().isNotEmpty);
      if (replies.isEmpty) {
        markTestSkipped('no model answered (no credentials): reply branch and feedback not checked');
        return;
      }
      final reply = replies.last;
      final cut = forkPointAfterReply(events, reply.seq);
      final end = events.whereType<TurnEndedEvent>().last;
      expect(cut, end.seq);

      final title = (await client.projections(source))?.title;
      final outcome = await client.forkAt(source, cut!, sourceTitle: title);
      if (title != null) expect(outcome.title, bumpedForkTitle(title));
      final child = await snapshot(outcome.sessionId);
      expect(child.events.whereType<AssistantMessageEvent>().map((e) => e.message.id), contains(reply.message.id));
      expect(child.events.where((e) => e.seq <= cut).last.type, 'turn/end');

      // Feedback targets the reply's message id.
      expect(await client.listMessageFeedback(source), isEmpty);
      final liked = await client.putMessageFeedback(source, reply.message.id, FeedbackRating.positive, ifVersion: null);
      expect(liked.rating, FeedbackRating.positive);
      final disliked = await client.putMessageFeedback(
        source,
        reply.message.id,
        FeedbackRating.negative,
        ifVersion: liked.version,
        category: FeedbackCategory.taskResult,
        note: '测试反馈',
      );
      expect(disliked.version, isNot(liked.version));
      final listed = await client.listMessageFeedback(source);
      expect(listed.single.category, FeedbackCategory.taskResult);
      expect(listed.single.note, '测试反馈');
      await expectLater(
        client.putMessageFeedback(source, reply.message.id, FeedbackRating.positive, ifVersion: liked.version),
        throwsA(isA<MessageFeedbackException>().having((e) => e.current?.version, 'current', disliked.version)),
      );
      final prompt = events.whereType<UserMessageEvent>().firstWhere((e) => e.isHumanPrompt);
      await expectLater(
        client.putMessageFeedback(source, prompt.message.id, FeedbackRating.positive, ifVersion: null),
        throwsA(isA<MessageFeedbackException>().having((e) => e.code, 'code', 'target-not-found')),
      );
      // A fork starts without the parent's feedback.
      expect(await client.listMessageFeedback(outcome.sessionId), isEmpty);
      await client.deleteMessageFeedback(source, reply.message.id, ifVersion: disliked.version);
      expect(await client.listMessageFeedback(source), isEmpty);
    });
  });
}
