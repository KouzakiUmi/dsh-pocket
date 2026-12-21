import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Registration is simulated. Sync and row responses both cross the real
/// Kotlin -> StandardMethodCodec -> Dart boundary, including nested metadata.
void main() {
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final classpath = Platform.environment['DSH_DRAFT_CLASSPATH'];
  final skip = classpath == null || classpath.isEmpty ? 'DSH_DRAFT_CLASSPATH is not set' : null;

  for (final fixture in [
    'approval_with_resync',
    'blank_session',
    'cancel',
    'presented',
    'reply_ok',
    'reply_ok_no_assistant_stream',
    'tool_call_identity',
    'tool_pruned',
  ]) {
    test('native sync envelopes match the Dart transcript for $fixture', () async {
      final file = File('../packages/dsh_client/test/fixtures/follow_$fixture.jsonl');
      final lines = file.readAsLinesSync().where((line) => line.trim().isNotEmpty);
      final String id = jsonDecode(lines.first)['header']['id'] as String;
      final replay = await _Replay.start(bus, classpath!, id);
      final transcript = ChatTranscript();
      var samples = 0;
      var displays = 0;
      var cursor = -1;
      for (final (index, line) in lines.indexed) {
        replay.server.stdin.writeln(line);
        await replay.server.stdin.flush();
        final result = await replay.bridge.sync(id, 1, sinceSeq: cursor);
        final frame = jsonDecode(line) as Map<String, dynamic>;
        transcript.apply(parseFollowFrame(id, frame, isResync: cursor >= 0));
        cursor = result.cursor;
        expect(cursor, transcript.cursor, reason: 'frame $index');
        expect(result.draft.durableCursor, cursor);
        _expectRows(await replay.bridge.rows(id), transcript, 'frame $index');
        final rows = transcript.items.whereType<AssistantChatItem>();
        for (final entry in result.assistantDisplay.entries) {
          final row = rows.singleWhere((row) => row.seq == entry.key);
          expect(
            (entry.value.time, entry.value.screenLine, entry.value.isFinalAnswer),
            (row.time, row.screenLine, row.isFinalAnswer),
            reason: 'frame $index',
          );
          displays++;
        }
        samples += result.pulse.length;
      }
      if (fixture == 'approval_with_resync') {
        expect(samples, greaterThan(0));
        expect(displays, greaterThan(0));
      }
    }, skip: skip);
  }

  test('native part layouts feed the durable fold across a mixed baseline, delta and prepend', () async {
    const id = 'mixed-parts';
    final replay = await _Replay.start(bus, classpath!, id);
    final projected = ChatTranscript();
    final original = ChatTranscript();
    final user = _userEvent(2, [
      {'type': 'text', 'text': 'see '},
      {
        'type': 'image',
        'attachment': {'attachmentId': 'image-two', 'mediaType': 'image/png'},
      },
      _file('second'),
      {'type': 'future/block', 'text': 'not visible'},
      {'type': 'text', 'text': 'this'},
    ]);
    final initial = _snapshot(id, 2, [user])..['hasMore'] = true;
    replay.server.stdin.writeln(jsonEncode(initial));
    await replay.server.stdin.flush();
    final baseline = await replay.bridge.sync(id, 1, sinceSeq: -1, baseline: true);
    expect(baseline.messageLayout, {2: 'tifxt'});
    final parsed = parseFollowFrame(id, baseline.snapshot, isResync: false) as SessionSnapshotEvent;
    projected.apply(parsed.withEvents(parsed.events.map(baseline.project).toList()));
    original.apply(parseFollowFrame(id, initial, isResync: false));
    final prompt = projected.events.single as UserMessageEvent;
    expect(prompt.displayParts?.text, 'see this');
    final shown = projected.items.single as UserChatItem;
    expect(shown.images.single, same((prompt.message.parts[1] as ImagePart).attachment));
    expect(shown.files.single, same((prompt.message.parts[2] as FilePart).attachment));
    final firstRows = await replay.bridge.rows(id);
    _expectRows(firstRows, projected, 'projected baseline');
    _expectRows(firstRows, original, 'portable baseline');

    final reply = {
      'type': 'event',
      'event': {
        'type': 'assistant/message',
        'seq': 3,
        'time': 1003,
        'data': {
          'turn': 1,
          'step': 1,
          'message': {
            'id': 'm3',
            'role': 'assistant',
            'source': {'kind': 'model'},
            'content': [
              {'type': 'reasoning', 'text': 'thinking'},
              {'type': 'text', 'text': 'answer'},
              {'type': 'tool-call', 'id': 'id3', 'name': 'read', 'arguments': '{}'},
              {'type': 'text', 'text': '!'},
            ],
          },
        },
      },
    };
    replay.server.stdin.writeln(jsonEncode(reply));
    await replay.server.stdin.flush();
    final delta = await replay.bridge.sync(id, 1, sinceSeq: 2);
    expect(delta.messageLayout, {3: 'rtct'});
    final answer = delta.project(SessionLogEvent.fromJson(delta.events.single)) as AssistantMessageEvent;
    expect(answer.displayParts?.toolCalls.single.id, 'id3');
    expect(answer.displayParts?.reasoning, 'thinking');
    expect(answer.display, isNotNull);
    projected.apply(answer);
    original.apply(parseFollowFrame(id, reply, isResync: false));
    final newest = await replay.bridge.rows(id);
    _expectRows(newest, projected, 'projected tail');
    _expectRows(newest, original, 'portable tail');

    final earlier = _userEvent(1, [_file('earlier')]);
    replay.server.stdin.writeln(
      jsonEncode({
        'type': 'scrollback',
        'records': [earlier],
        'hasMore': false,
      }),
    );
    await replay.server.stdin.flush();
    final page = await replay.bridge.history(id, 1, before: 2, through: 3);
    expect((page.events.single as UserMessageEvent).displayParts?.files.single.name, 'earlier.bin');
    projected.prependHistory(page);
    original.prependHistory(HistoryPage([SessionLogEvent.fromJson(earlier['event'])], false));
    final all = await replay.bridge.rows(id);
    _expectRows(all, projected, 'projected history');
    _expectRows(all, original, 'portable history');
    expect(projected.items.whereType<AssistantChatItem>().single.text, 'answer!');
    expect(projected.items.whereType<ToolChatItem>().single.callId, 'id3');
  }, skip: skip);

  test('a wider reconnect snapshot can reassign a step key without losing the turn', () async {
    final replay = await _Replay.start(bus, classpath!, 'repeated-step');
    Map<String, Object?> reply(int seq, String text) => {
      'type': 'event',
      'event': {
        'type': 'assistant/message',
        'seq': seq,
        'time': 1000 + seq,
        'data': {
          'turn': 7,
          'step': 2,
          'message': {
            'id': 'msg-$seq',
            'role': 'assistant',
            'content': [
              {'type': 'text', 'text': text},
            ],
          },
        },
      },
    };
    final first = await replay.send(_snapshot('repeated-step', 2, [reply(2, 'answer')]));
    expect(first.items.single.key, 'm7.2');
    // Dart trim ignores BOM and NEL but keeps the ASCII file separator.
    // Both readers must transfer the step key to the same earlier reply.
    final wider = await replay.send(
      _snapshot('repeated-step', 2, [reply(0, '\uFEFF\u0085'), reply(1, '\u001C'), reply(2, 'answer')]),
    );
    final rows = wider.items.cast<NativeSessionAssistantRow>();
    expect(rows.map((row) => (row.seq, row.key, row.turn, row.step)), [(1, 'm7.2', 7, 2), (2, 'a2', 7, 2)]);
  }, skip: skip);

  test('scrollback carries native assistant display decisions without draining live sync', () async {
    const id = 'scrollback';
    final replay = await _Replay.start(bus, classpath!, id);
    await replay.send(
      _snapshot(id, 3, [
        _userEvent(3, [_file('tail')]),
      ])..['hasMore'] = true,
    );
    final earlier = {
      'type': 'event',
      'event': {
        'seq': 2,
        'time': 1002,
        'type': 'assistant/message',
        'data': {
          'turn': 1,
          'step': 1,
          'saidAtUtc': 900,
          'message': {
            'id': 'screen:earlier',
            'role': 'assistant',
            'content': [
              {'type': 'text', 'text': 'already spoken'},
            ],
            'source': {
              'kind': 'model',
              'replayState': {
                'response': {'kind': 'pi-ai', 'version': 2},
                'blocks': [
                  {
                    'type': 'text',
                    'textSignature': jsonEncode({'v': 1, 'phase': 'final_answer', 'id': 'previous'}),
                  },
                ],
              },
            },
          },
        },
      },
    };
    final records = [
      _userEvent(1, [_file('earlier')]),
      earlier,
    ];
    replay.server.stdin.writeln(jsonEncode({'type': 'scrollback', 'records': records, 'hasMore': false}));
    await replay.server.stdin.flush();
    final page = await replay.bridge.history(id, 1, before: 3, through: 3);
    final event = page.events.last as AssistantMessageEvent;
    expect(event.time.millisecondsSinceEpoch, 1002);
    expect(event.display, (time: DateTime.fromMillisecondsSinceEpoch(900), screenLine: true, isFinalAnswer: true));
    // Keep the reference fold independent of the projection under test.
    replay.transcript.prependHistory(
      HistoryPage(records.map((r) => SessionLogEvent.fromJson(r['event'])).toList(), false),
    );
    final rows = await replay.bridge.rows(id);
    _expectRows(rows, replay.transcript, 'scrollback');
    final reference = replay.transcript.items.whereType<AssistantChatItem>().single;
    expect(
      (reference.time, reference.screenLine, reference.isFinalAnswer),
      (event.display!.time, event.display!.screenLine, event.display!.isFinalAnswer),
    );
    final live = await replay.send(_userEvent(4, [_file('next')]));
    expect(live.cursor, 4);
    expect(live.items.map((item) => item.key), ['u1', 'm1.1', 'u3', 'u4']);
  }, skip: skip);

  test('native attachment rows preserve null and zero metadata', () async {
    final replay = await _Replay.start(bus, classpath!, 'attachment-nulls');
    await replay.send(
      _snapshot('attachment-nulls', 1, [
        _userEvent(1, [
          {
            'type': 'image',
            'attachment': {'attachmentId': 'image-null', 'mediaType': 'image/jpeg'},
          },
          {
            'type': 'file',
            'attachment': {'attachmentId': 'file-null', 'name': 'unknown.bin', 'bytes': null},
          },
          {
            'type': 'file',
            'attachment': {'bytes': 0},
          },
        ]),
      ]),
    );
    final row = replay.transcript.items.single as UserChatItem;
    expect(row.images.single.bytes, isNull);
    expect(row.files.first.bytes, isNull);
    expect(row.files.last.attachmentId, isNull);
    expect(row.files.last.name, isNull);
    expect(row.files.last.bytes, 0);
  }, skip: skip);

  test('native attachment rows preserve 64-bit byte counts', () async {
    final replay = await _Replay.start(bus, classpath!, 'attachment-large');
    await replay.send(
      _snapshot('attachment-large', 1, [
        _userEvent(1, [
          {
            'type': 'image',
            'attachment': {
              'attachmentId': 'image-large',
              'mediaType': 'image/png',
              'bytes': 2147483648,
              'width': 640,
              'height': 480,
              'name': 'large.png',
            },
          },
          {
            'type': 'file',
            'attachment': {'attachmentId': 'file-large', 'name': 'large.bin', 'bytes': 4294967296},
          },
        ]),
      ]),
    );
    final row = replay.transcript.items.single as UserChatItem;
    expect(row.images.single.bytes, 2147483648);
    expect(row.files.single.bytes, 4294967296);
  }, skip: skip);

  test('native attachment rows omit both lists beyond count and UTF-16 limits', () async {
    final replay = await _Replay.start(bus, classpath!, 'attachment-limits');
    final native = await replay.send(
      _snapshot('attachment-limits', 3, [
        _userEvent(1, [
          for (var i = 0; i < 65; i++) {'type': 'file', 'attachment': <String, Object?>{}},
        ]),
        _userEvent(2, [
          {
            'type': 'file',
            'attachment': {'name': 'x' * 60001},
          },
        ]),
        _userEvent(3, [
          for (var i = 0; i < 64; i++) {'type': 'file', 'attachment': <String, Object?>{}},
        ]),
      ]),
      omitted: const {1, 2},
    );
    final rows = replay.transcript.items.whereType<UserChatItem>().toList();
    expect(rows[0].files, hasLength(65));
    expect(rows[1].files.single.name, hasLength(60001));
    expect(rows[2].files, hasLength(64));
    expect((native.items[0] as NativeSessionUserRow).attachmentsTruncated, isTrue);
    expect((native.items[1] as NativeSessionUserRow).attachmentsTruncated, isTrue);
    expect((native.items[2] as NativeSessionUserRow).files, hasLength(64));
  }, skip: skip);

  test('native attachment rows survive reconnect without duplicating history', () async {
    final replay = await _Replay.start(bus, classpath!, 'reconnect');
    await replay.send(
      _snapshot('reconnect', 1, [
        _userEvent(1, [_file('first')]),
      ]),
    );
    await replay.send(_userEvent(2, [_file('second')]));
    await replay.send(
      _snapshot('reconnect', 3, [
        _userEvent(2, [_file('second')]),
        _userEvent(3, [_file('third')]),
      ]),
    );
    await replay.send(_userEvent(2, [_file('second')])); // Redelivery after reconnect.
    final rows = replay.transcript.items.whereType<UserChatItem>().toList();
    expect(rows.map((row) => row.seq), [1, 2, 3]);
    expect(rows.map((row) => row.files.single.name), ['first.bin', 'second.bin', 'third.bin']);
  }, skip: skip);

  test('history prepend retains earlier attachment rows and their order', () async {
    final replay = await _Replay.start(bus, classpath!, 'history');
    await replay.send(_snapshot('history', 0, []));
    // A reconnected tail is not published until its missing prefix is repaired.
    await replay.send(
      _snapshot('history', 5, [
        _userEvent(4, [_file('fourth')]),
        _userEvent(5, [_file('fifth')]),
      ]),
    );
    await replay.send({
      'type': 'history',
      'hasMore': false,
      'records': [
        _userEvent(1, [_file('first')]),
        _userEvent(2, [_file('second')]),
        _userEvent(3, [_file('third')]),
      ],
    });
    final rows = replay.transcript.items.whereType<UserChatItem>().toList();
    expect(rows.map((row) => row.seq), [1, 2, 3, 4, 5]);
    expect(rows.map((row) => row.files.single.name), [
      'first.bin',
      'second.bin',
      'third.bin',
      'fourth.bin',
      'fifth.bin',
    ]);
  }, skip: skip);
}

class _Replay {
  _Replay(this.bus, this.id, this.server, this.output, this.errors, this.bridge, this.transcript, this.cursor);

  static Future<_Replay> start(TestDefaultBinaryMessenger bus, String classpath, String id) async {
    final server = await Process.start('java', ['-cp', classpath, 'SessionSyncReplay', id]);
    final output = StreamIterator<String>(server.stdout.transform(utf8.decoder).transform(const LineSplitter()));
    final errors = server.stderr.transform(utf8.decoder).join();
    final replay = _Replay(bus, id, server, output, errors, NativeSessionBridge(), ChatTranscript(), -1);
    bus.setMockMessageHandler('dsh/native/session', (data) async {
      final call = const StandardMethodCodec().decodeMethodCall(data!);
      if (call.method == 'sync' || call.method == 'rows' || call.method == 'history') {
        if (!await output.moveNext()) throw StateError('missing JVM ${call.method} response');
        return ByteData.sublistView(base64.decode(output.current));
      }
      return const StandardMethodCodec().encodeSuccessEnvelope(switch (call.method) {
        'attach' => {'lifetime': 1, 'generation': 0},
        'open' => {'generation': 1, 'registration': 1},
        'detach' => null,
        _ => throw StateError('unexpected call ${call.method}'),
      });
    });
    addTearDown(replay.dispose);
    await replay.bridge.attach();
    await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: id);
    return replay;
  }

  final TestDefaultBinaryMessenger bus;
  final String id;
  final Process server;
  final StreamIterator<String> output;
  final Future<String> errors;
  final NativeSessionBridge bridge;
  final ChatTranscript transcript;
  int cursor;
  Map<String, Object?>? pendingSnapshot;

  Future<NativeSessionRows> send(Map<String, Object?> frame, {Set<int> omitted = const {}}) async {
    server.stdin.writeln(jsonEncode(frame));
    await server.stdin.flush();
    NativeSessionSync? result;
    try {
      result = await bridge.sync(id, 1, sinceSeq: cursor, baseline: cursor < 0);
    } on NativeSessionAwaitingSnapshot {
      result = null;
    }
    if (result == null) {
      pendingSnapshot = frame;
    } else if (frame['type'] == 'history') {
      final previous = pendingSnapshot;
      if (previous != null) transcript.apply(parseFollowFrame(id, previous, isResync: true));
      pendingSnapshot = null;
      final records = (frame['records'] as List).cast<Map<String, Object?>>();
      transcript.prependHistory(
        HistoryPage(
          records.map((record) => SessionLogEvent.fromJson(record['event'])).toList(growable: false),
          frame['hasMore'] as bool,
        ),
      );
    } else {
      transcript.apply(parseFollowFrame(id, frame, isResync: cursor >= 0));
    }
    if (result != null) {
      cursor = result.cursor;
      expect(cursor, transcript.cursor);
    }
    final rows = await bridge.rows(id);
    _expectRows(rows, transcript, frame['type'] as String, omitted: omitted);
    return rows;
  }

  Future<void> dispose() async {
    await bridge.dispose();
    bus.setMockMessageHandler('dsh/native/session', null);
    await server.stdin.close();
    await output.cancel();
    expect(await server.exitCode, 0, reason: await errors);
  }
}

Map<String, Object?> _snapshot(String id, int cursor, List<Map<String, Object?>> records) => {
  'type': 'snapshot',
  'header': {'id': id},
  'cursor': cursor,
  'records': records,
  'hasMore': false,
  'assistantStream': {'revision': 0},
};

Map<String, Object?> _userEvent(int seq, List<Map<String, Object?>> content) => {
  'type': 'event',
  'event': {
    'type': 'user/message',
    'seq': seq,
    'time': 1000 + seq,
    'data': {
      'content': content,
      'source': {'kind': 'user'},
      'role': 'user',
      'id': 'message-$seq',
    },
    'surfaceOp': 'append',
  },
};

Map<String, Object?> _file(String name) => {
  'type': 'file',
  'attachment': {'attachmentId': 'id-$name', 'name': '$name.bin'},
};

// These fixtures fit within the native window. No row may be silently dropped.
void _expectRows(NativeSessionRows actual, ChatTranscript transcript, String reason, {Set<int> omitted = const {}}) {
  final expected = transcript.items;
  expect(actual.cursor, transcript.cursor, reason: reason);
  expect(actual.totalLength, expected.length, reason: reason);
  expect(actual.windowStart, 0, reason: reason);
  expect(actual.truncated, isFalse, reason: reason);
  expect(actual.items, hasLength(expected.length), reason: reason);
  for (final (i, row) in actual.items.indexed) {
    final item = expected[i];
    final at = '$reason row $i';
    expect(row.key, item.key, reason: at);
    switch ((row, item)) {
      case (NativeSessionUserRow native, UserChatItem user):
        expect(
          (native.seq, native.time, native.text, native.sourceKind, native.requestId),
          (user.seq, user.time, user.text, user.sourceKind, user.requestId),
          reason: at,
        );
        expect(native.textTruncated, isFalse, reason: at);
        final truncated = omitted.contains(user.seq);
        expect(native.attachmentsTruncated, truncated, reason: at);
        expect(native.images, [
          if (!truncated)
            for (final image in user.images)
              (
                attachmentId: image.attachmentId,
                mediaType: image.mediaType,
                bytes: image.bytes,
                width: image.width,
                height: image.height,
                name: image.name,
              ),
        ], reason: at);
        expect(native.files, [
          if (!truncated)
            for (final file in user.files) (attachmentId: file.attachmentId, name: file.name, bytes: file.bytes),
        ], reason: at);
      case (NativeSessionToolRow native, ToolChatItem tool):
        expect(
          (native.seq, native.callSeq, native.callId, native.resultText, native.phoneRunId),
          (tool.seq, tool.callSeq, tool.callId, tool.resultText, tool.phoneRunId),
          reason: at,
        );
      case (NativeSessionNoticeRow native, NoticeChatItem notice):
        expect(
          (native.seq, native.kind, native.text, native.details, native.senderSessionId),
          (notice.seq, notice.kind, notice.text, notice.details, notice.senderSessionId),
          reason: at,
        );
      case (NativeSessionAssistantRow native, AssistantChatItem reply):
        expect((native.seq, native.turn, native.step), (reply.seq, reply.turn, reply.step), reason: at);
      default:
        fail('$at: ${row.runtimeType} does not match ${item.runtimeType}');
    }
  }
}
