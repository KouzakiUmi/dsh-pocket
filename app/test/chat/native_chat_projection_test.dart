import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/native_chat_patch.dart' show nativeChatPatch, nativeChatWireDelta;
import 'package:dsh_app/ui/chat/native_chat_projection.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

UserRow sent(String text, {String? id, String source = 'user', int seq = 1}) => UserRow(
  UserChatItem(
    seq: seq,
    time: DateTime.utc(2026),
    text: text,
    images: const [],
    files: const [],
    requestId: id,
    sourceKind: source,
  ),
);

AssistantRow reply(String text, {String id = 'a1', int? seq, bool streaming = false, String? rowKey}) => AssistantRow(
  AssistantChatItem(id: id, rowKey: rowKey, seq: seq, text: text, reasoning: 'private reasoning', streaming: streaming),
);

List<Map<String, Object>> applyDelta(List<Map<String, Object>> previous, Map<String, Object>? delta) {
  if (delta == null) return previous;
  final start = delta['start'] as int;
  final delete = delta['delete'] as int;
  final rows = (delta['rows'] as List).cast<Map<String, Object>>();
  return [...previous.sublist(0, start), ...rows, ...previous.sublist(start + delete)];
}

void main() {
  test('live anchors follow durable messages and individual peer entries without exposing source IDs', () {
    final projection = NativeChatProjection(trackAnchors: true);
    List<Map<String, Object>> project(List<ChatRow> rows) =>
        projection.project(rows, you: 'You', assistant: 'DSH').rows;
    UserRow peers() => sent(
      'A note from DSH (dsh/private):\nsame\n\nDSH (dsh/private) answered a3:\n\nsame',
      id: 'peer-private',
      seq: 73591,
    );
    final first = project([
      peers(),
      reply('same', id: 'private-id', rowKey: 'm1.0', seq: 73592),
      reply('same', id: 'draft', streaming: true),
    ]);
    expect(first, hasLength(4));
    final ids = first.take(3).map((r) => r['anchorId']);
    expect(ids, everyElement(isA<int>().having((n) => n, 'positive', greaterThan(0))));
    expect(ids.toSet(), hasLength(3));
    expect(first.last, isNot(contains('anchorId')));
    expect(first.toString(), isNot(contains('private')));
    expect(first.toString(), isNot(contains('7359')));

    final next = project([
      reply('same', id: 'old', rowKey: 'm1.0', seq: 73590),
      peers(),
      reply('corrected', id: 'private-id', seq: 73592),
    ]);
    expect(next.skip(1).map((r) => r['anchorId']), ids);
    expect(ids, isNot(contains(next.first['anchorId'])));
    final replaced = project([reply('corrected', id: 'replacement', seq: 73592)]);
    expect(replaced.single['anchorId'], isNot(next.last['anchorId']));
    projection.clear();
    expect(project([peers()]).map((r) => r['anchorId']), isNot(contains(anyOf(ids))));
  });

  test('append can extend the same anchor but cannot transfer it across a replacement or draft commit', () {
    final projection = NativeChatProjection(trackAnchors: true);
    List<Map<String, Object>> project(AssistantRow row) => projection.project([row], you: 'You', assistant: 'DSH').rows;
    final draft = project(reply('hel', streaming: true));
    final first = project(reply('hello', seq: 91));
    final next = project(reply('hello!', seq: 91));
    final other = project(reply('hello!!', seq: 92));
    for (final (before, after) in [(draft, first), (next, other)]) {
      final patch = nativeChatWireDelta(nativeChatPatch(before, after), before);
      expect(patch, isNot(contains('append')));
      expect(applyDelta(before, patch), after);
    }
    expect(nativeChatWireDelta(nativeChatPatch(first, next), first), {'start': 0, 'append': '!'});
  });

  test('anchors only survive while the row stays in the bounded reader window', () {
    final projection = NativeChatProjection(trackAnchors: true);
    final rows = [for (var i = 0; i <= 500; i++) sent('same', seq: i + 1)];
    List<Map<String, Object>> project(List<ChatRow> source) =>
        projection.project(source, you: 'You', assistant: 'DSH').rows;
    final first = project(rows.sublist(0, 500));
    final next = project(rows);
    expect(next.first, same(first[1]));
    expect(next.map((r) => r['anchorId']).toSet(), hasLength(500));
    expect(nativeChatPatch(first, next), {
      'drop': 1,
      'rows': [next.last],
    });
    final back = project(rows.sublist(0, 500));
    expect(back.first['anchorId'], isNot(first.first['anchorId']));
    expect(back.last, same(first.last));
  });

  test('snapshot keeps peer delivery left and leaves app notes, reasoning and hidden rows out', () {
    final snapshot = nativeChatSnapshot(
      [
        sent('<dsh-note>persona</dsh-note>\nquestion'),
        sent('A note from Codex (codex/1):\nmessage', id: 'peer-1-x'),
        sent('private notification', source: 'notification'),
        reply(''),
        reply('answer'),
      ],
      you: 'You',
      assistant: 'DSH',
    );
    expect(snapshot.limited, isFalse);
    expect(snapshot.rows, [
      {'mine': true, 'author': 'You', 'text': 'question'},
      {'mine': false, 'author': 'Codex', 'text': 'message'},
      {'mine': false, 'author': 'DSH', 'text': 'answer'},
    ]);
  });

  test('snapshot omits attachment paths and masks credentials before truncating', () {
    const secret = 'sk-4c1f0e7b9a2d4e6f8a1b3c5d7e9fa3f9';
    final snapshot = nativeChatSnapshot(
      [sent('hello\n\nAttached file: /private/video'), reply('token: $secret')],
      you: 'You',
      assistant: 'Agent',
      externalAgent: true,
    );
    expect(snapshot.rows.first['text'], 'hello');
    expect(snapshot.rows.last['text'], isNot(contains(secret)));
    expect(snapshot.rows.toString(), isNot(contains('private')));
  });

  test('snapshot bounds newest rows, strings and total text without splitting emoji', () {
    final short = nativeChatSnapshot(List.generate(502, (i) => reply('$i')), you: 'You', assistant: 'DSH');
    expect(short.limited, isTrue);
    expect(short.rows, hasLength(500));
    expect(short.rows.first['text'], '2');
    expect(short.rows.last['text'], '501');
    final long = nativeChatSnapshot(List.filled(17, reply('${'x' * 15998}🌱end')), you: 'You', assistant: 'DSH');
    expect(long.limited, isTrue);
    expect(long.rows.last['text'], '${'x' * 15998}…');
    expect(long.rows.map((r) => r['text']).join().length, lessThanOrEqualTo(240000));
  });

  test('projection reuses stable rows while the live tail and metadata change', () {
    final projection = NativeChatProjection();
    final user = sent('old question', seq: 1);
    final oldAnswer = reply('old answer', id: 'a1', seq: 2);
    final draft = reply('hel', id: 'd1', streaming: true);
    final first = projection.project([user, oldAnswer, draft], you: 'You', assistant: 'DSH');
    expect(first.rows.last['text'], 'hel');
    expect(projection.debugCacheMisses, 2);
    expect(projection.debugCacheHits, 0);

    final draft2 = reply('hello', id: 'd1', streaming: true);
    final second = projection.project([user, oldAnswer, draft2], you: 'You', assistant: 'DSH');
    expect(second.rows.last['text'], 'hello');
    expect(second.rows.first, same(first.rows.first));
    expect(second.rows[1], same(first.rows[1]));
    expect(projection.debugCacheHits, 2);
    expect(projection.debugCacheMisses, 2);

    final newAnswer = reply('fresh answer', id: 'a2', seq: 3);
    final third = projection.project([user, oldAnswer, newAnswer], you: 'You', assistant: 'DSH');
    expect(third.rows, nativeChatSnapshot([user, oldAnswer, newAnswer], you: 'You', assistant: 'DSH').rows);
    expect(projection.debugCacheHits, 4);
    expect(projection.debugCacheMisses, 3);

    // Changing you/assistant only changes authors; bodies stay cached.
    final labels = projection.project([user, oldAnswer, newAnswer], you: 'Me', assistant: 'Bot');
    expect(labels.rows, nativeChatSnapshot([user, oldAnswer, newAnswer], you: 'Me', assistant: 'Bot').rows);
    expect(projection.debugCacheHits, 7);
    expect(projection.debugCacheMisses, 3);
  });

  test('companion, images, external-agent and peer metadata invalidate the right rows', () {
    const userWithFile = 'hello\n\nAttached file: /private/video';
    final user = sent(userWithFile, seq: 1);
    final companionReply = reply('[表情:开心]Hi [动作:挥手]', id: 'a1', seq: 2);
    var shown = <String>{'generated/cat.png'};
    final imageReply = reply('before\n![](generated/cat.png)\nafter', id: 'a2', seq: 3);
    final projection = NativeChatProjection();

    final plain = projection.project(
      [user, companionReply, imageReply],
      you: 'You',
      assistant: 'DSH',
      shownImages: () => shown,
    );
    expect(
      plain.rows,
      nativeChatSnapshot(
        [user, companionReply, imageReply],
        you: 'You',
        assistant: 'DSH',
        shownImages: () => shown,
      ).rows,
    );
    expect(plain.rows.last['text'], 'before\n\nafter');

    final companionOn = projection.project(
      [user, companionReply, imageReply],
      you: 'You',
      assistant: 'DSH',
      companion: true,
      shownImages: () => shown,
    );
    expect(
      companionOn.rows,
      nativeChatSnapshot(
        [user, companionReply, imageReply],
        you: 'You',
        assistant: 'DSH',
        companion: true,
        shownImages: () => shown,
      ).rows,
    );
    expect(companionOn.rows[1]['text'], 'Hi');

    final externalOn = projection.project(
      [user, companionReply, imageReply],
      you: 'You',
      assistant: 'DSH',
      externalAgent: true,
      companion: true,
      shownImages: () => shown,
    );
    expect(externalOn.rows.first['text'], 'hello');
    expect(externalOn.rows.last['text'], 'before\n\nafter');

    shown = <String>{};
    final imagesRestored = projection.project(
      [user, companionReply, imageReply],
      you: 'You',
      assistant: 'DSH',
      externalAgent: true,
      companion: true,
      shownImages: () => shown,
    );
    expect(imagesRestored.rows.last['text'], contains('![](generated/cat.png)'));
    expect(
      imagesRestored.rows,
      nativeChatSnapshot(
        [user, companionReply, imageReply],
        you: 'You',
        assistant: 'DSH',
        externalAgent: true,
        companion: true,
        shownImages: () => shown,
      ).rows,
    );
  });

  test('new session content clears cached rows and clear() drops everything', () {
    final projection = NativeChatProjection();
    final a = [sent('A question', seq: 1), reply('A answer', id: 'a1', seq: 2)];
    final b = [sent('B question', seq: 1), reply('B answer', id: 'a1', seq: 2)];
    expect(
      projection.project(a, you: 'You', assistant: 'DSH').rows,
      nativeChatSnapshot(a, you: 'You', assistant: 'DSH').rows,
    );
    expect(projection.debugCachedEntries, 2);
    final afterB = projection.project(b, you: 'You', assistant: 'DSH');
    expect(afterB.rows, nativeChatSnapshot(b, you: 'You', assistant: 'DSH').rows);
    expect(projection.debugCachedEntries, 2);
    expect(projection.debugCacheMisses, 4);
    expect(projection.debugCacheHits, 0);
    projection.clear();
    expect(projection.debugCachedEntries, 0);
    expect(projection.debugCachedChars, 0);
  });

  test('projection cache and output stay bounded on long histories', () {
    final rows = [for (var i = 0; i < 600; i++) reply('message $i ${'x' * 80}', id: 'a$i', seq: i + 1)];
    final projection = NativeChatProjection();
    final result = projection.project(rows, you: 'You', assistant: 'DSH');
    expect(result.limited, isTrue);
    expect(result.rows, hasLength(500));
    expect(result.rows.first['text'], startsWith('message 100 '));
    expect(projection.debugCachedEntries, lessThanOrEqualTo(512));
    expect(projection.debugCachedChars, lessThanOrEqualTo(1024 * 1024));
    expect(result.rows, nativeChatSnapshot(rows, you: 'You', assistant: 'DSH').rows);
  });

  test('nativeChatDelta returns minimal content-based splices that reconstruct next', () {
    Map<String, Object> row(String text) => {'mine': false, 'author': 'DSH', 'text': text};

    final a = row('a');
    final b = row('b');
    final c = row('c');
    final d = row('d');
    final cases = <(List<Map<String, Object>>, List<Map<String, Object>>, Map<String, Object>?)>[
      ([a, b], [row('a'), row('b')], null),
      ([], [], null),
      (
        [],
        [a, b],
        {
          'start': 0,
          'delete': 0,
          'rows': [a, b],
        },
      ),
      ([a, b], [], {'start': 0, 'delete': 2, 'rows': <Map<String, Object>>[]}),
      (
        [a, b],
        [a, b, c],
        {
          'start': 2,
          'delete': 0,
          'rows': [c],
        },
      ),
      ([a, b, c], [a, b], {'start': 2, 'delete': 1, 'rows': <Map<String, Object>>[]}),
      (
        [a, b, c],
        [a, d, c],
        {
          'start': 1,
          'delete': 1,
          'rows': [d],
        },
      ),
      (
        [a, b, c],
        [d, b, c],
        {
          'start': 0,
          'delete': 1,
          'rows': [d],
        },
      ),
      (
        [a, b, c],
        [b, c, d],
        {
          'start': 0,
          'delete': 3,
          'rows': [b, c, d],
        },
      ),
      (
        [a, b],
        [c, d],
        {
          'start': 0,
          'delete': 2,
          'rows': [c, d],
        },
      ),
      ([a, a, b, a], [a, b, a], {'start': 1, 'delete': 1, 'rows': <Map<String, Object>>[]}),
    ];
    for (final (previous, next, expected) in cases) {
      final delta = nativeChatDelta(previous, next);
      expect(delta, expected);
      expect(applyDelta(previous, delta), next);
    }

    // Content comparison, not identity or map insertion order.
    final left = <String, Object>{
      'mine': false,
      'author': 'DSH',
      'text': 'nested',
      'extra': [
        'x',
        {'k': 1},
      ],
    };
    final right = <String, Object>{
      'extra': [
        'x',
        {'k': 1},
      ],
      'text': 'nested',
      'author': 'DSH',
      'mine': false,
    };
    expect(nativeChatDelta([left], [right]), isNull);
    final changed = <String, Object>{
      ...right,
      'extra': [
        'x',
        {'k': 2},
      ],
    };
    expect(nativeChatDelta([left], [changed]), {
      'start': 0,
      'delete': 1,
      'rows': [changed],
    });
  });

  test('512 newer empty stable rows do not evict visible stable rows from cache', () {
    final visibleUser = sent('visible question', seq: 1);
    final visibleReply = reply('visible answer', id: 'a-visible', seq: 2);
    final empties = [for (var i = 0; i < 512; i++) sent('notice $i', source: 'notification', seq: 3 + i)];
    final projection = NativeChatProjection();

    final first = projection.project(
      [visibleUser, visibleReply, ...empties, reply('hel', id: 'draft', streaming: true)],
      you: 'You',
      assistant: 'DSH',
    );
    expect(first.rows.map((r) => r['text']), ['visible question', 'visible answer', 'hel']);
    expect(projection.debugCachedEntries, 512);
    expect(projection.debugCachedChars, lessThanOrEqualTo(1024 * 1024));
    expect(projection.debugCacheHits, 0);
    expect(projection.debugCacheMisses, 514);

    final second = projection.project(
      [visibleUser, visibleReply, ...empties, reply('hello', id: 'draft', streaming: true)],
      you: 'You',
      assistant: 'DSH',
    );
    expect(second.rows.first, same(first.rows.first));
    expect(second.rows[1], same(first.rows[1]));
    expect(second.rows.last['text'], 'hello');
    expect(projection.debugCachedEntries, 512);
    expect(projection.debugCachedChars, lessThanOrEqualTo(1024 * 1024));
    // All 510 retained empty rows plus both visible rows hit; only 2 empty rows miss.
    expect(projection.debugCacheHits, 512);
    expect(projection.debugCacheMisses, 516);
  });

  test('empty stable projections are reused when cache slots remain', () {
    final visibleReply = reply('visible answer', id: 'a-visible', seq: 1);
    final empties = [for (var i = 0; i < 10; i++) sent('notice $i', source: 'notification', seq: 2 + i)];
    final projection = NativeChatProjection();

    final first = projection.project(
      [visibleReply, ...empties, reply('a', id: 'draft', streaming: true)],
      you: 'You',
      assistant: 'DSH',
    );
    expect(first.rows.map((r) => r['text']), ['visible answer', 'a']);
    expect(projection.debugCachedEntries, 11);
    expect(projection.debugCacheMisses, 11);
    expect(projection.debugCacheHits, 0);

    final second = projection.project(
      [visibleReply, ...empties, reply('ab', id: 'draft', streaming: true)],
      you: 'You',
      assistant: 'DSH',
    );
    expect(second.rows.first, same(first.rows.first));
    expect(second.rows.last['text'], 'ab');
    expect(projection.debugCachedEntries, 11);
    expect(projection.debugCacheMisses, 11);
    expect(projection.debugCacheHits, 11);
  });
}
