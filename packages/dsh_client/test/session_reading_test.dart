import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

import 'support/fake_dsh.dart';

void main() {
  late FakeDsh host;
  setUp(() async => host = await FakeDsh.start());
  tearDown(() => host.close());

  test('reading follows an owner baseline, replaces records and invalidates revoked marks', () async {
    host.indexHtml =
        '<script>globalThis["__DSH_BOOT__"] = {"rev":"test","entries":[],"release":{"version":"0.2.3-alpha.4"}}</script>';
    late void Function(bool) access;
    late void Function(Object?) reading;
    final accessReady = Completer<void>();
    final opened = <String>[];
    host.onOpen = (socket, id, name, payload) {
      opened.add(name);
      if (name == 'remoteAccess/follow') {
        access = (owner) => socket.item(id, {'type': 'baseline', 'owner': owner, if (!owner) 'grants': []});
        access(false);
        accessReady.complete();
      }
      if (name == 'sessionStatus/follow') {
        reading = (frame) => socket.item(id, frame);
        reading({
          'type': 'baseline',
          'items': [
            {'sessionId': 's', 'completedTurn': 3, 'readTurn': 1, 'failed': false, 'manualUnread': false},
          ],
        });
      }
    };
    host.handlers['sessionStatus/mark'] = (args) {
      expect(args, {
        'sessionId': 's',
        'action': {'type': 'acknowledge', 'throughTurn': 3},
      });
      return {'ok': true, 'value': null};
    };
    final c = await DshClient.connect(baseUri: host.baseUri, token: FakeDsh.token);
    addTearDown(c.close);
    final stream = StreamIterator(c.sessionReadingBoards());
    addTearDown(stream.cancel);
    expect(await stream.moveNext(), true); // connection loading
    await accessReady.future.timeout(const Duration(seconds: 3));
    expect(await stream.moveNext(), true); // viewer
    expect(stream.current, isNull);
    expect(opened, isNot(contains('sessionStatus/follow')));
    access(true);
    while (await stream.moveNext()) {
      if (stream.current != null) break;
    }
    final board = stream.current!;
    final record = board.records['s']!;
    expect(record.unread, true);
    SessionLogEvent turn(String type, int n) => SessionLogEvent.fromJson({
      'type': type,
      'seq': 1,
      'time': 1000,
      'data': {'turn': n},
    });
    expect(record.received([turn('turn/start', 3)]), false);
    expect(record.received([turn('turn/end', 2)]), false);
    expect(record.received([turn('turn/end', 3)]), true);
    expect(record.received([turn('turn/start', 4)]), true);
    await board.acknowledge(record, clearManual: false);
    reading({
      'type': 'changed',
      'state': {'sessionId': 's', 'completedTurn': 3, 'readTurn': 3, 'failed': false, 'manualUnread': true},
    });
    expect(await stream.moveNext(), true);
    expect(stream.current!.records['s']!.unread, true);
    access(false);
    expect(await stream.moveNext(), true);
    expect(stream.current, isNull);
    await expectLater(board.acknowledge(record, clearManual: true), throwsStateError);
    expect(host.rpcCalls.where((c) => c['method'] == 'sessionStatus/mark'), hasLength(1));
  });
}
