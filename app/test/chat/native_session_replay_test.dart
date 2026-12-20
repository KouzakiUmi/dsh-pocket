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
      addTearDown(replay.dispose);
      final transcript = ChatTranscript();
      var samples = 0;
      var displays = 0;
      var cursor = -1;
      await replay.bridge.attach();
      await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: id);
      for (final (index, line) in lines.indexed) {
        replay.server.stdin.writeln(line);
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

  test('native attachment rows preserve null and zero metadata', () async {
    final replay = await _Replay.start(bus, classpath!, 'attachment-nulls');
    addTearDown(replay.dispose);
    await replay.bridge.attach();
    await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: 'attachment-nulls');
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

  // The native byte fields become Long in the companion attachment fix. This
  // regression must keep failing on the Int-only base rather than silently
  // converting the count to null at the codec boundary.
  test('native attachment rows preserve 64-bit byte counts', () async {
    final replay = await _Replay.start(bus, classpath!, 'attachment-large');
    addTearDown(replay.dispose);
    await replay.bridge.attach();
    await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: 'attachment-large');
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
    addTearDown(replay.dispose);
    await replay.bridge.attach();
    await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: 'attachment-limits');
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
    addTearDown(replay.dispose);
    await replay.bridge.attach();
    await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: 'reconnect');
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
    addTearDown(replay.dispose);
    await replay.bridge.attach();
    await replay.bridge.open(binding: 1, host: 'http://127.0.0.1:1', session: 'history');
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
      if (call.method == 'sync' || call.method == 'rows') {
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

  Future<NativeSessionRows> send(Map<String, Object?> frame) async {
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
    _expectRows(rows, transcript, frame['type'] as String);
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

/// Compare the real typed native suffix with the Dart transcript. Attachment
/// rows are compared field-for-field; other row kinds still cross the codec and
/// must retain their type, stable key and contiguous suffix/window position.
void _expectRows(NativeSessionRows actual, ChatTranscript transcript, String reason) {
  final expected = transcript.items;
  final start = expected.length - actual.items.length;
  expect(start, greaterThanOrEqualTo(0), reason: reason);
  expect(actual.cursor, transcript.cursor, reason: reason);
  expect(actual.totalLength, expected.length, reason: reason);
  expect(actual.windowStart, start, reason: reason);
  expect(actual.truncated, start > 0, reason: reason);
  for (var i = 0; i < actual.items.length; i++) {
    final row = actual.items[i];
    final item = expected[start + i];
    final expectedType = switch (item) {
      UserChatItem() => 'user',
      AssistantChatItem() => 'assistant',
      ToolChatItem() => 'tool',
      NoticeChatItem() => 'notice',
    };
    final actualType = switch (row) {
      NativeSessionUserRow() => 'user',
      NativeSessionAssistantRow() => 'assistant',
      NativeSessionToolRow() => 'tool',
      NativeSessionNoticeRow() => 'notice',
    };
    expect((actualType, row.key), (expectedType, item.key), reason: '$reason row $i');
    if (row case NativeSessionUserRow(:final attachmentsTruncated)) {
      final user = item as UserChatItem;
      expect(_actualUserRow(row), _expectedUserRow(user), reason: '$reason row $i');
      expect(attachmentsTruncated, !_attachmentsFit(user), reason: '$reason row $i');
    }
  }
}

Map<String, Object?> _actualUserRow(NativeSessionUserRow row) => {
  'type': 'user',
  'key': row.key,
  'seq': row.seq,
  'time': row.time.millisecondsSinceEpoch,
  'text': row.text,
  'sourceKind': row.sourceKind,
  if (row.requestId != null) 'requestId': row.requestId,
  if (row.attachmentsTruncated)
    'attachmentsTruncated': true
  else ...{
    if (row.images.isNotEmpty)
      'images': [
        for (final image in row.images)
          {
            'attachmentId': image.attachmentId,
            'mediaType': image.mediaType,
            if (image.bytes != null) 'bytes': image.bytes,
            if (image.width != null) 'width': image.width,
            if (image.height != null) 'height': image.height,
            if (image.name != null) 'name': image.name,
          },
      ],
    if (row.files.isNotEmpty)
      'files': [
        for (final file in row.files)
          {
            if (file.attachmentId != null) 'attachmentId': file.attachmentId,
            if (file.name != null) 'name': file.name,
            if (file.bytes != null) 'bytes': file.bytes,
          },
      ],
  },
  if (row.textTruncated) 'textTruncated': true,
};

Map<String, Object?> _expectedUserRow(UserChatItem user) => {
  'type': 'user',
  'key': user.key,
  'seq': user.seq,
  'time': user.time.millisecondsSinceEpoch,
  'text': _bounded(user.text),
  'sourceKind': user.sourceKind,
  if (user.requestId != null) 'requestId': user.requestId,
  if (_attachmentsFit(user)) ...{
    if (user.images.isNotEmpty) 'images': user.images.map((image) => image.toJson()).toList(),
    if (user.files.isNotEmpty)
      'files': [
        for (final file in user.files)
          {
            if (file.attachmentId != null) 'attachmentId': file.attachmentId,
            if (file.name != null) 'name': file.name,
            if (file.bytes != null) 'bytes': file.bytes,
          },
      ],
  } else
    'attachmentsTruncated': true,
  if (user.text.length > 60000) 'textTruncated': true,
};

bool _attachmentsFit(UserChatItem user) {
  if (user.images.length + user.files.length > 64) return false;
  var units = 0;
  if (user.images.isNotEmpty) units += 'images'.length;
  for (final image in user.images) {
    final values = image.toJson();
    units += 'attachmentId'.length + 'mediaType'.length + image.attachmentId.length + image.mediaType.length;
    for (final entry in values.entries) {
      if (entry.key == 'attachmentId' || entry.key == 'mediaType') continue;
      units += entry.key.length + (entry.value is String ? (entry.value as String).length : 0);
    }
  }
  if (user.files.isNotEmpty) units += 'files'.length;
  for (final file in user.files) {
    for (final entry in {'attachmentId': file.attachmentId, 'name': file.name, 'bytes': file.bytes}.entries) {
      if (entry.value == null) continue;
      units += entry.key.length + (entry.value is String ? (entry.value as String).length : 0);
    }
  }
  return units <= 60000;
}

String _bounded(String text) =>
    text.length <= 60000 ? text : '${text.substring(0, 60000 - '\n…[truncated]'.length)}\n…[truncated]';
