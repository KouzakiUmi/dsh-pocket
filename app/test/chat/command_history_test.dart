import 'dart:async';

import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

Map<String, Object?> _event(int seq, String type, Map<String, Object?> data) => {
  'seq': seq,
  'time': 1792700000000 + seq,
  'type': type,
  'data': data,
};

class _Mux extends DshMux {
  _Mux(super.carrier);

  @override
  Stream<DshConnectionState> get states => const Stream.empty();
}

class _Client extends DshClient {
  _Client(this.kind) : super(DshConnection(Uri.parse('http://127.0.0.1:9')));

  final String kind;
  late final _mux = _Mux(carrier);

  @override
  _Mux get mux => _mux;

  @override
  Stream<DshEvent> watch(String sessionId, {WatchOptions options = const WatchOptions()}) => Stream.value(
    SessionSnapshotEvent.fromJson(sessionId, {
      'cursor': 3,
      'hasMore': true,
      'records': [
        {
          'type': 'event',
          'event': _event(2, 'command/done', {
            'commandId': 'finished',
            'kind': kind,
            'text': 'The command has finished.',
          }),
        },
        {
          'type': 'event',
          'event': _event(3, 'command/run', {'commandId': 'pending', 'name': 'compact'}),
        },
      ],
    }),
  );

  @override
  Future<HistoryPage> history(
    String sessionId, {
    required int throughSeq,
    int? beforeSeq,
    int? maxMessages,
    TurnWindow? turnWindow,
  }) async {
    expect(beforeSeq, 2);
    return HistoryPage([
      SessionLogEvent.fromJson(_event(1, 'command/run', {'commandId': 'finished', 'name': 'compact'})),
    ], false);
  }
}

void main() {
  SessionLogEvent event(int seq, String type, {String text = ''}) => SessionLogEvent.fromJson(
    _event(seq, 'command/$type', {'commandId': 'id', 'name': 'probe', 'text': text, 'kind': 'success'}),
  );

  test('unmatched results survive multiple pages without rebuilding unrelated notices', () {
    final log = CommandLog();
    log['local'] = const CommandNotice(id: 'local', name: 'pending');
    final view = log.view;
    log.apply(event(8, 'done', text: 'latest'));
    log.prepend([event(7, 'done', text: 'older')]);
    expect(log.view, same(view));
    log.prepend([event(4, 'run'), event(6, 'done', text: 'earliest')]);
    expect(log.view.map((notice) => notice.id), ['id', 'local']);
    expect(log.view.first.text, 'latest');
    expect(log.view.first.done, isTrue);
    expect(log.view.last, same(view.single));
    log.apply(event(2, 'done', text: 'before the run'));
    expect(log.view.first.text, 'latest');
  });

  test('reset drops unmatched results and retains local rows only for the same host', () {
    final log = CommandLog();
    log['local'] = const CommandNotice(id: 'local', name: 'pending');
    log.apply(event(8, 'done', text: 'previous snapshot'));
    log.reset(keepLocal: true);
    log.apply(event(4, 'run'));
    expect(log.view.first.done, isFalse);
    expect(log.view.last.id, 'local');
    log.reset();
    expect(log.view, isEmpty);
  });

  test('a command response arriving before its run keeps the durable result', () {
    final log = CommandLog();
    log.apply(event(8, 'done', text: 'durable'));
    log['id'] = const CommandNotice(id: 'id', name: 'probe', done: true, text: 'local');
    log.apply(event(4, 'run'));
    expect(log.view.single.seq, 4);
    expect(log.view.single.text, 'durable');
  });

  for (final kind in ['success', 'error']) {
    testWidgets('older command keeps its loaded $kind result', (tester) async {
      final client = _Client(kind);
      final container = ProviderContainer(
        overrides: [
          activeConnectionProvider.overrideWithValue(
            AsyncData(HostConnection(client: client, label: 'Local', isLocal: true)),
          ),
        ],
      );
      final sub = container.listen(chatProvider('s'), (_, _) {});
      addTearDown(() {
        sub.close();
        container.dispose();
      });
      await tester.pump(const Duration(milliseconds: 40));
      expect(sub.read().commands.map((c) => c.id), ['pending']);

      await container.read(chatProvider('s').notifier).loadOlder();

      final notices = sub.read().commands;
      expect(notices.map((c) => c.id), ['finished', 'pending']);
      expect(notices.first.done, isTrue);
      expect(notices.first.success, kind == 'success');
      expect(notices.first.text, 'The command has finished.');
      expect(notices.last.done, isFalse, reason: 'No terminal event was received for the other command.');
    });
  }
}
