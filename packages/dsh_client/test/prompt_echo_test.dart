import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

SessionLogEvent _event(int seq, String type, Map<String, Object?> data) =>
    SessionLogEvent.fromJson({'seq': seq, 'time': 1000 + seq, 'type': type, 'data': data});

UserMessageEvent _user(
  int seq, {
  String kind = 'user',
  String? rpcId,
  bool includeRawRpcId = false,
  Object? rawRpcId,
  bool includePrincipal = false,
  Object? principal,
  String text = 'hello',
}) {
  final source = <String, Object?>{
    if (kind.isNotEmpty) 'kind': kind,
    if (includeRawRpcId) 'rpcId': rawRpcId else 'rpcId': ?rpcId,
    if (includePrincipal) 'principal': principal,
  };
  return _event(seq, 'user/message', {
    'id': 'u$seq',
    'role': 'user',
    'source': source,
    'content': [
      {'type': 'text', 'text': text},
    ],
  }) as UserMessageEvent;
}

SessionSnapshotEvent _snapshot(
  List<SessionLogEvent> events, {
  bool isResync = false,
  bool hasMore = false,
  int? cursor,
}) => SessionSnapshotEvent(
  sessionId: 's',
  header: SessionHeader.fromJson({'id': 's', 'version': 4, 'createdAt': 1000}),
  cursor: cursor ?? (events.isEmpty ? -1 : events.last.seq),
  events: events,
  hasMore: hasMore,
  projections: SessionProjections.empty,
  assistantRevision: 0,
  isResync: isResync,
);

UserMessageEvent? _oracle(ChatTranscript transcript, String requestId, {bool excludePrincipal = false}) {
  for (final event in transcript.events) {
    if (event is! UserMessageEvent || !event.isHumanPrompt) continue;
    if (event.requestId != requestId) continue;
    if (excludePrincipal && event.message.source.raw.containsKey('principal')) continue;
    return event;
  }
  return null;
}

void _expectMatchesOracle(ChatTranscript transcript, Iterable<String> requestIds, {String? reason}) {
  for (final id in requestIds) {
    final expectedAll = _oracle(transcript, id);
    final expectedNoPrincipal = _oracle(transcript, id, excludePrincipal: true);
    expect(transcript.promptEcho(id), same(expectedAll), reason: '$reason [$id default]');
    expect(
      transcript.promptEcho(id, excludePrincipal: false),
      same(expectedAll),
      reason: '$reason [$id excludePrincipal: false]',
    );
    expect(
      transcript.promptEcho(id, excludePrincipal: true),
      same(expectedNoPrincipal),
      reason: '$reason [$id excludePrincipal: true]',
    );
  }
}

void main() {
  test('empty transcript and unmatched requestIds return null', () {
    final transcript = ChatTranscript();
    expect(transcript.promptEcho('r1'), isNull);
    expect(transcript.promptEcho('r1', excludePrincipal: false), isNull);
    expect(transcript.promptEcho('r1', excludePrincipal: true), isNull);
    expect(transcript.promptEcho(''), isNull);

    transcript
      ..apply(_event(0, 'turn/start', {'turn': 1}))
      ..apply(_user(1))
      ..apply(_user(2, includeRawRpcId: true, rawRpcId: null))
      ..apply(_user(3, includeRawRpcId: true, rawRpcId: 123))
      ..apply(_user(4, rpcId: 'other'));

    for (final id in ['', 'null', '123', 'missing']) {
      expect(transcript.promptEcho(id), isNull, reason: 'id=$id default');
      expect(transcript.promptEcho(id, excludePrincipal: true), isNull, reason: 'id=$id excludePrincipal');
    }
    expect(transcript.promptEcho('other')?.seq, 4);
  });

  test('excludes synthetic user messages even when showSyntheticUserMessages is true', () {
    const syntheticKinds = [
      'runtime-context',
      'skill-catalog',
      'goal',
      'user-question-reply',
      'subagent-settled',
      'session-auto-resume',
      '', // missing kind -> parsed as 'unknown'
    ];
    for (final showSynthetic in [false, true]) {
      final transcript = ChatTranscript(showSyntheticUserMessages: showSynthetic);
      var seq = 0;
      for (final kind in syntheticKinds) {
        transcript.apply(_user(seq++, kind: kind, rpcId: 'req-human'));
      }
      expect(
        transcript.promptEcho('req-human'),
        isNull,
        reason: 'showSyntheticUserMessages=$showSynthetic should still ignore synthetic events',
      );
      expect(
        transcript.promptEcho('req-human', excludePrincipal: true),
        isNull,
        reason: 'showSyntheticUserMessages=$showSynthetic should still ignore synthetic events',
      );

      final human = _user(seq, rpcId: 'req-human', text: 'typed');
      transcript.apply(human);
      expect(transcript.promptEcho('req-human'), same(human));
      expect(transcript.promptEcho('req-human', excludePrincipal: true), same(human));
    }
  });

  test('excludePrincipal skips any source containing the principal key including null', () {
    final transcript = ChatTranscript();
    final withNull = _user(1, rpcId: 'null-only', includePrincipal: true, principal: null);
    final withString = _user(2, rpcId: 'string-only', includePrincipal: true, principal: 'agent-a');
    final withMap = _user(3, rpcId: 'map-only', includePrincipal: true, principal: {'id': 'p1'});
    final withEmpty = _user(4, rpcId: 'empty-only', includePrincipal: true, principal: '');
    final mixedNull = _user(5, rpcId: 'mixed', includePrincipal: true, principal: null);
    final mixedMap = _user(6, rpcId: 'mixed', includePrincipal: true, principal: {'id': 'p2'});
    final mixedHuman = _user(7, rpcId: 'mixed');
    final humanFirst = _user(8, rpcId: 'human-first');
    final humanFirstThenPrincipal = _user(9, rpcId: 'human-first', includePrincipal: true, principal: null);

    for (final e in [
      withNull,
      withString,
      withMap,
      withEmpty,
      mixedNull,
      mixedMap,
      mixedHuman,
      humanFirst,
      humanFirstThenPrincipal,
    ]) {
      transcript.apply(e);
    }

    expect(transcript.promptEcho('null-only'), same(withNull));
    expect(transcript.promptEcho('null-only', excludePrincipal: true), isNull);

    expect(transcript.promptEcho('string-only'), same(withString));
    expect(transcript.promptEcho('string-only', excludePrincipal: true), isNull);

    expect(transcript.promptEcho('map-only'), same(withMap));
    expect(transcript.promptEcho('map-only', excludePrincipal: true), isNull);

    expect(transcript.promptEcho('empty-only'), same(withEmpty));
    expect(transcript.promptEcho('empty-only', excludePrincipal: true), isNull);

    expect(transcript.promptEcho('mixed'), same(mixedNull));
    expect(transcript.promptEcho('mixed', excludePrincipal: true), same(mixedHuman));

    expect(transcript.promptEcho('human-first'), same(humanFirst));
    expect(transcript.promptEcho('human-first', excludePrincipal: true), same(humanFirst));
  });

  test('duplicate requestIds keep the earliest matching seq on tail append and out-of-order apply', () {
    final transcript = ChatTranscript();
    final ids = ['dup', 'other', 'missing'];

    final second = _user(10, rpcId: 'dup', text: 'second');
    transcript.apply(second);
    expect(transcript.promptEcho('dup'), same(second));

    // Later duplicate does not displace the earlier match.
    transcript.apply(_user(12, rpcId: 'dup', text: 'third'));
    expect(transcript.promptEcho('dup'), same(second));

    // Unrelated tail appends preserve the match.
    transcript
      ..apply(_event(13, 'turn/start', {'turn': 1}))
      ..apply(_user(14, kind: 'runtime-context', rpcId: 'other'))
      ..apply(
        _event(15, 'turn/end', {
          'turn': 1,
          'reason': {'kind': 'completed'},
        }),
      );
    _expectMatchesOracle(transcript, ids, reason: 'after unrelated appends');

    // Earlier principal match beats seq 10 only when excludePrincipal is false.
    final earliestPrincipal = _user(6, rpcId: 'dup', includePrincipal: true, principal: null);
    transcript.apply(earliestPrincipal);
    expect(transcript.promptEcho('dup'), same(earliestPrincipal));
    expect(transcript.promptEcho('dup', excludePrincipal: true), same(second));

    // Even earlier non-principal human match beats both.
    final earliestHuman = _user(2, rpcId: 'dup', text: 'first');
    transcript.apply(earliestHuman);
    expect(transcript.promptEcho('dup'), same(earliestHuman));
    expect(transcript.promptEcho('dup', excludePrincipal: true), same(earliestHuman));
    _expectMatchesOracle(transcript, ids, reason: 'after out-of-order inserts');
  });

  test('prependHistory updates earliest match independently for both principal modes', () {
    final transcript = ChatTranscript();
    final latestHuman = _user(10, rpcId: 'r1', text: 'latest');
    final other = _user(12, rpcId: 'r2', text: 'r2');
    transcript
      ..apply(latestHuman)
      ..apply(other);

    final ids = ['r0', 'r1', 'r2', 'r3'];
    _expectMatchesOracle(transcript, ids, reason: 'before prepend');

    // Older page has synthetic r1, principal-null r1, and a brand-new r0.
    final syntheticOlder = _user(3, kind: 'runtime-context', rpcId: 'r1');
    final principalNullOlder = _user(4, rpcId: 'r1', includePrincipal: true, principal: null);
    final brandNewOlder = _user(5, rpcId: 'r0');
    transcript.prependHistory(HistoryPage([syntheticOlder, principalNullOlder, brandNewOlder], true));

    expect(transcript.promptEcho('r1'), same(principalNullOlder));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(latestHuman));
    expect(transcript.promptEcho('r0'), same(brandNewOlder));
    expect(transcript.promptEcho('r2'), same(other));
    _expectMatchesOracle(transcript, ids, reason: 'after first prepend');

    // Second older page introduces a non-principal r1 before seq 4.
    final earliestHuman = _user(1, rpcId: 'r1', text: 'earliest');
    transcript.prependHistory(HistoryPage([earliestHuman], false));

    expect(transcript.promptEcho('r1'), same(earliestHuman));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(earliestHuman));
    _expectMatchesOracle(transcript, ids, reason: 'after second prepend');
  });

  test('same-seq replacement updates, removes, promotes, and demotes echoes accurately', () {
    final transcript = ChatTranscript();
    final ids = ['r1', 'r2', 'r3'];

    final r1First = _user(2, rpcId: 'r1', text: 'v1');
    final r1Second = _user(5, rpcId: 'r1', includePrincipal: true, principal: null);
    final r1Third = _user(8, rpcId: 'r1', text: 'v3');
    final syntheticAt1 = _user(1, kind: 'runtime-context', rpcId: 'r1');
    transcript
      ..apply(syntheticAt1)
      ..apply(r1First)
      ..apply(r1Second)
      ..apply(r1Third);

    expect(transcript.promptEcho('r1'), same(r1First));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(r1First));

    // Replace with a new instance carrying the same seq and requestId.
    final r1FirstReplaced = _user(2, rpcId: 'r1', text: 'v1-edited');
    transcript.apply(r1FirstReplaced);
    expect(transcript.promptEcho('r1'), same(r1FirstReplaced));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(r1FirstReplaced));

    // Replace seq 2 with principal: null -> excludePrincipal: true falls back to seq 8.
    final r1FirstPrincipal = _user(2, rpcId: 'r1', includePrincipal: true, principal: null);
    transcript.apply(r1FirstPrincipal);
    expect(transcript.promptEcho('r1'), same(r1FirstPrincipal));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(r1Third));

    // Replace seq 2 with a different requestId -> r1 moves to seq 5 / 8, r2 appears at seq 2.
    final seq2AsR2 = _user(2, rpcId: 'r2');
    transcript.apply(seq2AsR2);
    expect(transcript.promptEcho('r1'), same(r1Second));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(r1Third));
    expect(transcript.promptEcho('r2'), same(seq2AsR2));

    // Replace seq 1 (previously synthetic) with human r1 -> seq 1 wins both modes.
    final seq1AsHumanR1 = _user(1, rpcId: 'r1', text: 'promoted');
    transcript.apply(seq1AsHumanR1);
    expect(transcript.promptEcho('r1'), same(seq1AsHumanR1));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(seq1AsHumanR1));

    // Replace seq 1 with a synthetic event -> falls back to seq 5 / 8.
    transcript.apply(_user(1, kind: 'skill-catalog', rpcId: 'r1'));
    expect(transcript.promptEcho('r1'), same(r1Second));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(r1Third));

    // Replace seq 5 with a non-user log event -> r1 matches seq 8 in both modes.
    transcript.apply(_event(5, 'turn/start', {'turn': 1}));
    expect(transcript.promptEcho('r1'), same(r1Third));
    expect(transcript.promptEcho('r1', excludePrincipal: true), same(r1Third));

    // Replace seq 8 with a non-user event -> r1 becomes null.
    transcript.apply(
      _event(8, 'turn/end', {
        'turn': 1,
        'reason': {'kind': 'completed'},
      }),
    );
    expect(transcript.promptEcho('r1'), isNull);
    expect(transcript.promptEcho('r1', excludePrincipal: true), isNull);

    // Replace seq 2 via prependHistory with a principal-bearing r2.
    final seq2Principal = _user(2, rpcId: 'r2', includePrincipal: true, principal: {'id': 'p'});
    transcript.prependHistory(HistoryPage([seq2Principal], false));
    expect(transcript.promptEcho('r2'), same(seq2Principal));
    expect(transcript.promptEcho('r2', excludePrincipal: true), isNull);

    _expectMatchesOracle(transcript, ids, reason: 'end of replacement sequence');
  });

  test('resync snapshot merges updates while preserving older echoes outside the window', () {
    final ids = ['r1', 'r2', 'r3', 'r4'];
    final seq1R1 = _user(1, rpcId: 'r1');
    final seq4R2Principal = _user(4, rpcId: 'r2', includePrincipal: true, principal: null);
    final seq6R2Human = _user(6, rpcId: 'r2');
    final transcript = ChatTranscript()..apply(_snapshot([seq1R1, seq4R2Principal, seq6R2Human], hasMore: true));

    // Empty resync preserves existing log and echoes.
    transcript.apply(_snapshot(const [], isResync: true, cursor: 6));
    expect(transcript.promptEcho('r1'), same(seq1R1));
    expect(transcript.promptEcho('r2'), same(seq4R2Principal));
    expect(transcript.promptEcho('r2', excludePrincipal: true), same(seq6R2Human));

    // Resync replaces seq 4 (dropping principal), replaces seq 6 (r2 -> r4),
    // and adds seq 0 (r3) and seq 5 (later duplicate r1).
    final seq0R3 = _user(0, rpcId: 'r3');
    final seq4R2Human = _user(4, rpcId: 'r2', text: 'replayed-human');
    final seq5R1Later = _user(5, rpcId: 'r1', text: 'later');
    final seq6R4 = _user(6, rpcId: 'r4');
    transcript.apply(_snapshot([seq0R3, seq4R2Human, seq5R1Later, seq6R4], isResync: true));

    expect(transcript.promptEcho('r1'), same(seq1R1));
    expect(transcript.promptEcho('r2'), same(seq4R2Human));
    expect(transcript.promptEcho('r2', excludePrincipal: true), same(seq4R2Human));
    expect(transcript.promptEcho('r3'), same(seq0R3));
    expect(transcript.promptEcho('r4'), same(seq6R4));
    _expectMatchesOracle(transcript, ids, reason: 'after resync snapshot');
  });

  test('non-resync snapshot resets echoes and indexes subsequent appends cleanly', () {
    final ids = ['r1', 'r2', 'r3'];
    final oldR1 = _user(1, rpcId: 'r1');
    final oldR2 = _user(2, rpcId: 'r2', includePrincipal: true, principal: null);
    final transcript = ChatTranscript()..apply(_snapshot([oldR1, oldR2]));

    expect(transcript.promptEcho('r1'), same(oldR1));
    expect(transcript.promptEcho('r2'), same(oldR2));

    // Reset to empty snapshot clears all entries.
    transcript.apply(_snapshot(const [], isResync: false));
    for (final id in ids) {
      expect(transcript.promptEcho(id), isNull);
      expect(transcript.promptEcho(id, excludePrincipal: true), isNull);
    }

    // Reset to a populated snapshot drops old entries and serves only the new log.
    transcript.apply(_snapshot([oldR1, oldR2]));
    final newR1 = _user(20, rpcId: 'r1', text: 'new-session');
    final newR3 = _user(21, rpcId: 'r3', includePrincipal: true, principal: 'agent-b');
    transcript.apply(_snapshot([newR1, newR3], isResync: false));

    expect(transcript.promptEcho('r1'), same(newR1));
    expect(transcript.promptEcho('r2'), isNull);
    expect(transcript.promptEcho('r2', excludePrincipal: true), isNull);
    expect(transcript.promptEcho('r3'), same(newR3));
    expect(transcript.promptEcho('r3', excludePrincipal: true), isNull);

    // Subsequent append after reset resolves against the new log only.
    final appendedR3Human = _user(22, rpcId: 'r3', text: 'human-after-reset');
    transcript.apply(appendedR3Human);
    expect(transcript.promptEcho('r3'), same(newR3));
    expect(transcript.promptEcho('r3', excludePrincipal: true), same(appendedR3Human));
    _expectMatchesOracle(transcript, ids, reason: 'after reset and append');
  });

  test('matches linear oracle across a mixed lifecycle sequence', () {
    final ids = ['a', 'b', 'c', 'd', ''];
    final transcript = ChatTranscript();
    final steps = <(String, void Function())>[
      (
        'initial snapshot',
        () => transcript.apply(
          _snapshot([_user(10, rpcId: 'a'), _user(12, rpcId: 'b', includePrincipal: true, principal: null)]),
        ),
      ),
      ('append dup b human', () => transcript.apply(_user(14, rpcId: 'b'))),
      ('append synthetic a', () => transcript.apply(_user(15, kind: 'runtime-context', rpcId: 'a'))),
      (
        'append principal a',
        () => transcript.apply(_user(16, rpcId: 'a', includePrincipal: true, principal: {'id': 'p'})),
      ),
      ('out-of-order c', () => transcript.apply(_user(8, rpcId: 'c'))),
      (
        'prepend older a principal-null',
        () => transcript.prependHistory(
          HistoryPage([_user(3, rpcId: 'a', includePrincipal: true, principal: null)], true),
        ),
      ),
      ('replace seq 3 with c', () => transcript.apply(_user(3, rpcId: 'c', text: 'replaced'))),
      ('replace seq 10 with non-user', () => transcript.apply(_event(10, 'step/start', {'turn': 1, 'step': 1}))),
      (
        'resync adds earlier a human and replaces seq 12',
        () => transcript.apply(_snapshot([_user(2, rpcId: 'a'), _user(12, rpcId: 'd')], isResync: true)),
      ),
      ('replace seq 2 with synthetic', () => transcript.apply(_user(2, kind: 'goal', rpcId: 'a'))),
      (
        'reset snapshot',
        () => transcript.apply(
          _snapshot([_user(100, rpcId: 'b', includePrincipal: true, principal: null)], isResync: false),
        ),
      ),
      ('append after reset', () => transcript.apply(_user(101, rpcId: 'b'))),
    ];

    for (final (label, run) in steps) {
      run();
      _expectMatchesOracle(transcript, ids, reason: label);
    }
  });
}
