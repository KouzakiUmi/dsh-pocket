import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/native_chat_reader.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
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

AssistantRow reply(String text) =>
    AssistantRow(AssistantChatItem(id: 'a1', text: text, reasoning: 'private reasoning'));

void main() {
  test('peer delivery stays left and app notes, reasoning and hidden context stay out', () {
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

  test('agent snapshot omits attachment paths and masks credentials before copying', () {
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

  test('bounds the newest rows, individual strings and total text without splitting emoji', () {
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

  testWidgets('opens a text-only dialog request and keeps the conversation when Android declines', (tester) async {
    const channel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_chat_reader');
    final messenger = tester.binding.defaultBinaryMessenger;
    MethodCall? opened;
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'open') opened = call;
      return false;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('conversation'))));
    final context = tester.element(find.text('conversation'));
    NativeChatLink.open(
      context,
      [sent('hi'), reply('hey')],
      scope: 1,
      isCurrent: () => true,
      onClosed: () {},
      running: false,
    );
    await tester.pump();
    expect(opened?.method, 'open');
    final args = opened!.arguments as Map;
    expect(args.keys, unorderedEquals(['token', 'rows', 'labels', 'colors']));
    expect((args['rows'] as List).last['text'], 'hey');
    expect(find.text('conversation'), findsOneWidget);
    expect(find.text(context.l10n.nativeReaderUnavailable), findsOneWidget);
    await tester.pumpAndSettle();
  });
  const channel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_chat_reader');
  Future<void> closeFromAndroid(WidgetTester tester, int token, Map<String, Object?> args) =>
      tester.binding.defaultBinaryMessenger.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall('closed', {'token': token, ...args})),
        null,
      );

  testWidgets('coalesces while opening and serializes revisions over slow Android renders', (tester) async {
    final opened = Completer<bool>(), applied = Completer<bool>();
    final updates = <Map>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'open') return opened.future;
      if (call.method == 'update') {
        updates.add(call.arguments as Map);
        if (updates.length == 1) return applied.future;
      }
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    final context = tester.element(find.text('chat'));
    final link = NativeChatLink.open(
      context,
      [sent('hi')],
      scope: 1,
      isCurrent: () => true,
      onClosed: () {},
      running: true,
    )!;
    void append(String text, {bool running = true}) =>
        link.update([sent('hi'), reply(text)], scope: 1, running: running, needsInput: false);
    append('a');
    append('ab');
    await tester.pump(const Duration(milliseconds: 200));
    expect(updates, isEmpty);
    opened.complete(true);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(updates.single['revision'], 1);
    expect(updates.single['start'], 1);
    expect(updates.single['delete'], 0);
    expect((updates.single['rows'] as List).single['text'], 'ab');
    append('abc');
    append('abcd', running: false);
    await tester.pump(const Duration(milliseconds: 200));
    expect(updates, hasLength(1));
    applied.complete(true);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(updates.last['revision'], 2);
    expect(updates.last['start'], 1);
    expect(updates.last['append'], 'cd');
    expect(updates.last.containsKey('rows'), isFalse);
    expect(updates.last['subtitle'], contains(context.l10n.agentLiveIdle));
    append('abcd', running: false);
    await tester.pump(const Duration(milliseconds: 100));
    expect(updates, hasLength(2));
    link.close();
    await tester.pump();
  });

  testWidgets('prepending history reassigns the shared row key but preserves the original reply anchor', (
    tester,
  ) async {
    final opened = <Map>[];
    final updates = <Map>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'open') opened.add(call.arguments as Map);
      if (call.method == 'update') updates.add(call.arguments as Map);
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    AssistantRow durableReply(String id, int seq, String text, {String? rowKey}) => AssistantRow(
      AssistantChatItem(id: id, seq: seq, turn: 1, step: 1, rowKey: rowKey, text: text, reasoning: 'private reasoning'),
    );

    final oldReply = durableReply('a2-private-old', 7, 'same reply', rowKey: 'm1.1');
    expect(oldReply.item.key, 'm1.1');
    final link = NativeChatLink.open(
      tester.element(find.text('chat')),
      [oldReply],
      scope: 1,
      isCurrent: () => true,
      onClosed: () {},
      running: true,
    )!;
    await tester.pump();
    expect(opened, hasLength(1));
    List<Map> checkedRows(Map payload) {
      expect(payload.toString(), isNot(contains('private')));
      expect(payload.toString(), isNot(contains('m1.1')));
      final rows = (payload['rows'] as List).cast<Map>();
      for (final row in rows) {
        expect(row.keys, unorderedEquals(['mine', 'author', 'text', 'anchorId']));
      }
      return rows;
    }

    final oldAnchor = checkedRows(opened.single).single['anchorId'];
    expect(oldAnchor, isA<int>().having((id) => id, 'positive', greaterThan(0)));

    // The one-shot snapshot API stays unchanged: dialog-local anchors do not leak into it.
    final snapshot = nativeChatSnapshot([oldReply], you: 'You', assistant: 'DSH');
    expect(snapshot.rows.every((row) => !row.containsKey('anchorId')), isTrue);

    final first = sent('question', seq: 5, id: 'private-question');
    final earlier = durableReply('a0-private-new', 6, 'same reply', rowKey: 'm1.1');
    final reassigned = durableReply('a2-private-old', 7, 'same reply');
    expect(earlier.item.key, 'm1.1');
    expect(reassigned.item.key, 'a2-private-old');
    expect((earlier.item.turn, earlier.item.step), (reassigned.item.turn, reassigned.item.step));
    expect(earlier.item.text, reassigned.item.text);
    link.update([first, earlier, reassigned], scope: 1, running: true, needsInput: false);
    await tester.pump(const Duration(milliseconds: 100));
    expect(updates, hasLength(1));
    final inserted = updates.single;
    expect(inserted['revision'], 1);
    expect(inserted['start'], 0);
    expect(inserted['delete'], 0);
    expect(inserted.containsKey('append'), isFalse);
    final insertedRows = checkedRows(inserted);
    expect(insertedRows, hasLength(2));
    expect(insertedRows.first['text'], 'question');
    expect(insertedRows.last['text'], 'same reply');
    final newAnchor = insertedRows.last['anchorId'];
    expect(newAnchor, isA<int>().having((id) => id, 'positive', greaterThan(0)));
    expect(newAnchor, isNot(oldAnchor));

    // Editing the old reply later resends its row with the original anchor,
    // even though its shared row key moved to the prepended message.
    final edited = durableReply('a2-private-old', 7, 'different reply');
    link.update([first, earlier, edited], scope: 1, running: true, needsInput: false);
    await tester.pump(const Duration(milliseconds: 100));
    expect(updates, hasLength(2));
    final editedPatch = updates.last;
    expect(editedPatch['revision'], 2);
    expect(editedPatch['start'], 2);
    expect(editedPatch['delete'], 1);
    final editedRow = checkedRows(editedPatch).single;
    expect(editedRow['text'], 'different reply');
    expect(editedRow['anchorId'], oldAnchor);
    link.close();
    await tester.pump();
  });

  testWidgets('a sliding 500-row dialog sends only its new tail even for repeated text', (tester) async {
    final updates = <Map>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'update') updates.add(call.arguments as Map);
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    final rows = [for (var i = 0; i < 500; i++) sent('same', id: 'private-$i', seq: i + 1)];
    final link = NativeChatLink.open(
      tester.element(find.text('chat')),
      rows,
      scope: 1,
      isCurrent: () => true,
      onClosed: () {},
      running: true,
    )!;
    await tester.pump();
    Future<void> update(List<ChatRow> next) async {
      link.update(next, scope: 1, running: true, needsInput: false);
      await tester.pump(const Duration(milliseconds: 100));
    }

    final more = [...rows, sent('same', seq: 501), sent('same', seq: 502)];
    await update(more);
    expect(updates.single.keys, unorderedEquals(['token', 'revision', 'subtitle', 'drop', 'rows']));
    expect(updates.single['drop'], 2);
    expect(updates.single['rows'], hasLength(2));
    expect(updates.single.toString(), isNot(contains('private-')));
    final latest = [...more, sent('latest', seq: 503)];
    await update(latest);
    expect(updates.last['revision'], 2);
    expect(updates.last['drop'], 1);
    expect((updates.last['rows'] as List).single['text'], 'latest');

    // An edit inside the overlap invalidates the slide, even when most
    // rows and the first retained map are still the same.
    final edited = [...latest, sent('next', seq: 504)]..[20] = sent('changed', seq: 21);
    await update(edited);
    expect(updates.last['revision'], 3);
    expect(updates.last.containsKey('drop'), isFalse);
    // Every position shifts, even where the text is identical. The edited
    // message at index 20 is now at index 16 in the 500-row window.
    expect(updates.last['start'], 0);
    expect(updates.last['delete'], 500);
    expect((updates.last['rows'] as List)[16]['text'], 'changed');
    link.close();
    await tester.pump();
  });

  testWidgets('a sliding 500-row dialog can replace its changed last row before appending', (tester) async {
    const secret = 'sk-4c1f0e7b9a2d4e6f8a1b3c5d7e9fa3f9';
    final updates = <Map>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'update') updates.add(call.arguments as Map);
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    final initial = [for (var i = 0; i < 500; i++) sent('same', id: 'private-$i', seq: i + 1)];
    final link = NativeChatLink.open(
      tester.element(find.text('chat')),
      initial,
      scope: 1,
      isCurrent: () => true,
      onClosed: () {},
      running: true,
    )!;
    await tester.pump();
    Future<void> update(List<ChatRow> next) async {
      link.update(next, scope: 1, running: true, needsInput: false);
      await tester.pump(const Duration(milliseconds: 100));
    }

    final source = [...initial];
    source[499] = sent('same token: $secret', id: 'private-499', seq: 500);
    source.addAll([sent('same', id: 'private-500', seq: 501), sent('same', id: 'private-501', seq: 502)]);
    await update(source);
    expect(updates.single.keys, unorderedEquals(['token', 'revision', 'subtitle', 'dropAndReplace', 'rows']));
    expect(updates.single['revision'], 1);
    expect(updates.single['dropAndReplace'], 2);
    final replaced = updates.single['rows'] as List;
    expect(replaced, hasLength(3));
    expect(replaced[0]['text'], isNot(contains(secret)));
    expect(replaced[0]['text'], contains('same token: '));
    expect(replaced[0]['text'], contains('•'));
    expect(replaced[1]['text'], 'same');
    expect(replaced[2]['text'], 'same');
    expect(updates.single.toString(), isNot(contains(secret)));
    expect(updates.single.toString(), isNot(contains('private-')));

    final appended = [...source];
    appended[appended.length - 1] = sent('same more', id: 'private-501', seq: 502);
    await update(appended);
    expect(updates.last['revision'], 2);
    expect(updates.last['start'], 499);
    expect(updates.last['append'], ' more');
    expect(updates.last.containsKey('rows'), isFalse);
    expect(updates.last.containsKey('dropAndReplace'), isFalse);

    final edited = [...appended, sent('same', id: 'private-502', seq: 503), sent('same', id: 'private-503', seq: 504)];
    edited[20] = sent('changed', id: 'private-20', seq: 21);
    await update(edited);
    expect(updates.last['revision'], 3);
    expect(updates.last.containsKey('dropAndReplace'), isFalse);
    expect(updates.last.containsKey('drop'), isFalse);
    expect(updates.last.containsKey('append'), isFalse);
    expect(updates.last.containsKey('start'), isTrue);
    expect(updates.last.containsKey('delete'), isTrue);
    expect((updates.last['rows'] as List).any((row) => row['text'] == 'changed'), isTrue);
    link.close();
    await tester.pump();
  });

  testWidgets('inactive dialog stays live, background stops work, pending approval returns to original page', (
    tester,
  ) async {
    final methods = <String>[];
    final patches = <Map>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      methods.add(call.method);
      if (call.method == 'update') patches.add(call.arguments as Map);
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    var closed = 0;
    final link = NativeChatLink.open(
      tester.element(find.text('chat')),
      [sent('hi')],
      scope: 1,
      isCurrent: () => true,
      onClosed: () => closed++,
      running: true,
    )!;
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    link.update([sent('hi'), reply('live')], scope: 1, running: true, needsInput: false);
    await tester.pump(const Duration(milliseconds: 100));
    expect(methods, ['open', 'update']);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    link.update([sent('hi'), reply('done')], scope: 1, running: false, needsInput: false);
    await tester.pump(const Duration(milliseconds: 300));
    expect(patches, hasLength(1));
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump(const Duration(milliseconds: 100));
    expect((patches.last['rows'] as List).single['text'], 'done');
    expect(patches.last.containsKey('append'), isFalse);
    link.update([], scope: 1, running: true, needsInput: true);
    await tester.pump();
    expect(methods, ['open', 'update', 'update', 'close']);
    expect(closed, 1);
  });

  testWidgets('stale events and cross-host changes cannot quote or close a different dialog', (tester) async {
    final tokens = <int>[];
    final quotes = <String>[];
    var closed = 0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'open') {
        final args = call.arguments as Map;
        tokens.add(args['token'] as int);
        expect((args['labels'] as Map)['quote'], isNotEmpty);
        expect(args.toString(), isNot(contains('private-host')));
      }
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    final context = tester.element(find.text('chat'));
    NativeChatLink open() => NativeChatLink.open(
      context,
      [reply('visible')],
      scope: 'private-host',
      isCurrent: () => true,
      onClosed: () => closed++,
      onQuote: quotes.add,
      running: true,
    )!;
    final old = open();
    await tester.pump();
    final current = open();
    await tester.pump();
    old.close();
    await closeFromAndroid(tester, tokens.first, {'quote': 'visible'});
    expect(closed, 1);
    expect(quotes, isEmpty);
    await closeFromAndroid(tester, tokens.last, {'quote': 'visible'});
    expect(closed, 2);
    expect(quotes, ['visible']);
    current.close();
    open().update([sent('other')], scope: 'other-host', running: false, needsInput: false);
    await tester.pump();
    expect(closed, 3);
    open();
    await tester.pump();
    await closeFromAndroid(tester, tokens.last, {'quote': 'unknown'});
    expect(quotes, ['visible']);
    expect(closed, 4);
  });

  // Every closed event retires the dialog, including rejected selections.
  // Replay each tap with a fresh window and independently controlled acknowledgement.
  for (final (name, patches, pending, revision, index, expected) in [
    ('initial redacted row', 0, false, 0, 1, 'old'),
    ('old text before acknowledgement', 1, true, 0, 1, 'old'),
    ('new text before acknowledgement', 1, true, 1, 1, 'new'),
    ('old revision expires on acknowledgement', 1, false, 0, 1, null),
    ('new text after acknowledgement', 1, false, 1, 1, 'new'),
    ('two revisions back during prepend', 2, true, 0, 1, null),
    ('previous window before prepend acknowledgement', 2, true, 1, 1, 'new'),
    ('new window before prepend acknowledgement', 2, true, 2, 1, 'before'),
    ('previous window expires after prepend', 2, false, 1, 1, null),
    ('shifted row after prepend', 2, false, 2, 2, 'new'),
  ]) {
    testWidgets('indexed reader quote: $name', (tester) async {
      const secret = 'sk-4c1f0e7b9a2d4e6f8a1b3c5d7e9fa3f9';
      final messenger = tester.binding.defaultBinaryMessenger;
      final ack = Completer<bool>();
      final updates = <Map>[];
      final quotes = <String>[];
      var closed = 0;
      late Map opened;
      messenger.setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'open') opened = call.arguments as Map;
        if (call.method == 'update') {
          updates.add(call.arguments as Map);
          if (pending && updates.length == patches) return ack.future;
        }
        return true;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
      final before = sent('before', seq: 2);
      final link = NativeChatLink.open(
        tester.element(find.text('chat')),
        [before, sent('old token: $secret', seq: 3)],
        scope: 1,
        isCurrent: () => true,
        onClosed: () => closed++,
        onQuote: quotes.add,
        running: true,
      )!;
      addTearDown(link.close);
      await tester.pump();
      expect(opened['quoteByIndex'], isTrue);
      expect(opened.toString(), isNot(contains(secret)));
      final displayed = <String, String>{'before': 'before', 'old': opened['rows'][1]['text'] as String};
      final revised = [before, sent('new token: $secret', seq: 3)];
      for (var i = 1; i <= patches; i++) {
        link.update(i == 1 ? revised : [sent('earlier'), ...revised], scope: 1, running: true, needsInput: false);
        await tester.pump(const Duration(milliseconds: 100));
        expect(updates, hasLength(i));
        expect(updates.last['revision'], i);
        expect(updates.last.toString(), isNot(contains(secret)));
        if (i == 1) displayed['new'] = (updates.single['rows'] as List).single['text'] as String;
      }
      expect(displayed['old'], contains('•'));
      if (patches > 0) expect(displayed['new'], startsWith('new token: '));
      await closeFromAndroid(tester, opened['token'] as int, {'revision': revision, 'quoteIndex': index});
      expect(closed, 1);
      expect(quotes, [if (expected != null) displayed[expected]]);
      if (pending) {
        ack.complete(true);
        await tester.pump();
        expect(closed, 1);
      }
    });
  }

  testWidgets('rejects malformed or out-of-window indexed quotes even when quote text is present', (tester) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    late int token;
    final quotes = <String>[];
    var closed = 0;
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'open') token = (call.arguments as Map)['token'] as int;
      return true;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('chat'))));
    Future<void> open() async {
      NativeChatLink.open(
        tester.element(find.text('chat')),
        [sent('visible')],
        scope: 1,
        isCurrent: () => true,
        onClosed: () => closed++,
        onQuote: quotes.add,
        running: true,
      );
      await tester.pump();
    }

    final invalid = <Map<String, Object?>>[
      {},
      {'quoteIndex': 0},
      {'revision': 0},
      for (final bad in ['0', 0.0, null, -1, 1]) ...[
        {'revision': bad, 'quoteIndex': 0},
        {'revision': 0, 'quoteIndex': bad},
      ],
      {'revision': 0, 'quoteIndex': 0, 'quote': 'visible'},
      {'revision': 0, 'quoteIndex': 0, 'quote': null},
      {'revision': 1, 'quoteIndex': 0, 'quote': 'visible'},
    ];
    for (final (i, args) in invalid.indexed) {
      await open();
      await closeFromAndroid(tester, token, args);
      expect(closed, i + 1, reason: 'did not close for $args');
      expect(quotes, isEmpty, reason: 'accepted $args');
    }
    await open();
    await closeFromAndroid(tester, token + 1, {'revision': 0, 'quoteIndex': 0});
    await closeFromAndroid(tester, token, {'token': token.toDouble(), 'revision': 0, 'quoteIndex': 0});
    expect(closed, invalid.length);
    expect(quotes, isEmpty);
    await closeFromAndroid(tester, token, {'quote': 'visible'});
    expect(quotes, ['visible']);
    expect(closed, invalid.length + 1);
  });
}
