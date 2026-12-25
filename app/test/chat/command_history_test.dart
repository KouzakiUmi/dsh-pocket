import 'dart:async';

import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/initial_permission_notices.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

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
  _Client(this.kind, {this.records, this.cursor = 3}) : super(DshConnection(Uri.parse('http://127.0.0.1:9')));

  final String kind;
  final List<Map<String, Object?>>? records;
  final int cursor;
  late final _mux = _Mux(carrier);

  @override
  _Mux get mux => _mux;

  @override
  Stream<DshEvent> watch(String sessionId, {WatchOptions options = const WatchOptions()}) => Stream.value(
    SessionSnapshotEvent.fromJson(sessionId, {
      'cursor': cursor,
      'hasMore': true,
      'records':
          records ??
          [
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
      'projections': {
        'asOfSeq': cursor,
        'values': {
          'permissions': {'currentValue': 'danger-full-access'},
        },
      },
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
  SessionLogEvent event(int seq, String type, {String text = '', String id = 'id', String kind = 'success'}) =>
      SessionLogEvent.fromJson(
        _event(seq, 'command/$type', {'commandId': id, 'name': 'probe', 'text': text, 'kind': kind}),
      );

  test('automatic permission markers persist exact successful command identities without result text', () async {
    SharedPreferences.setMockInitialValues({});
    const prefsKey = 'test_initial_permission_command_ids_v1';
    final store = InitialPermissionNotices(prefsKey: prefsKey);
    store.remember('local-session', const CommandResult('auto-command', true, 'private result text'));
    store.remember('local-session', const CommandResult('failed-command', false, 'failed result text'));
    store.remember('local-session', const CommandResult(null, true, 'missing id'));
    store.remember('other-session', const CommandResult('other-command', true, 'other result text'));
    await store.flush();

    expect(store.contains('local-session', 'auto-command'), isTrue);
    expect(store.contains('local-session', 'failed-command'), isFalse);
    expect(store.contains('local-session', 'missing-id'), isFalse);
    expect(store.contains('other-session', 'auto-command'), isFalse);

    final restored = InitialPermissionNotices(prefsKey: prefsKey);
    await restored.ensureLoaded();
    expect(restored.commandIds('local-session'), {'auto-command'});
    expect(restored.commandIds('other-session'), {'other-command'});
    final raw = (await SharedPreferences.getInstance()).getString(prefsKey)!;
    expect(raw, isNot(contains('private result text')));
    expect(raw, isNot(contains('failed result text')));
    expect(raw, isNot(contains('other result text')));
  });

  test('hidden automatic notices remain in the raw command log and isolate manual and failed commands', () {
    final log = CommandLog();
    log.apply(event(1, 'run', id: 'auto-command'));
    log.apply(event(2, 'done', id: 'auto-command', text: 'automatic'));
    log.apply(event(3, 'run', id: 'manual-command'));
    log.apply(event(4, 'done', id: 'manual-command', text: 'manual'));
    log.apply(event(5, 'run', id: 'failed-command'));
    log.apply(event(6, 'done', id: 'failed-command', text: 'failed', kind: 'error'));

    expect(log.setHidden(['auto-command']), isTrue);
    expect(log.view.map((notice) => notice.id), ['manual-command', 'failed-command']);
    expect(log['auto-command']?.done, isTrue);
    expect(log['auto-command']?.success, isTrue);
    expect(log['auto-command']?.text, 'automatic');
    expect(log.setHidden(['auto-command']), isFalse);
    final view = log.view;
    expect(log.setHidden(['auto-command', 'unknown-command']), isFalse);
    expect(log.view, same(view));
    // Replacing the set, rather than adding an unknown id, restores the row.
    expect(log.setHidden(['unknown-command']), isTrue);
    expect(log.view.map((notice) => notice.id), ['auto-command', 'manual-command', 'failed-command']);
  });

  for (final local in [true, false]) {
    testWidgets('automatic permission notice is hidden only on the local host ($local)', (tester) async {
      SharedPreferences.setMockInitialValues({});
      const sessionId = 'permission-session';
      initialPermissionNotices.remember(sessionId, const CommandResult('auto-command', true, 'automatic'));
      initialPermissionNotices.remember(sessionId, const CommandResult('failed-command', false, 'failed'));
      final client = _Client(
        'success',
        cursor: 6,
        records: [
          {
            'type': 'event',
            'event': _event(1, 'command/run', {'commandId': 'auto-command', 'name': 'permission'}),
          },
          {
            'type': 'event',
            'event': _event(2, 'command/done', {'commandId': 'auto-command', 'kind': 'success', 'text': 'automatic'}),
          },
          {
            'type': 'event',
            'event': _event(3, 'command/run', {'commandId': 'manual-command', 'name': 'permission'}),
          },
          {
            'type': 'event',
            'event': _event(4, 'command/done', {'commandId': 'manual-command', 'kind': 'success', 'text': 'manual'}),
          },
          {
            'type': 'event',
            'event': _event(5, 'command/run', {'commandId': 'failed-command', 'name': 'permission'}),
          },
          {
            'type': 'event',
            'event': _event(6, 'command/done', {'commandId': 'failed-command', 'kind': 'error', 'text': 'failed'}),
          },
        ],
      );
      final container = ProviderContainer(
        overrides: [
          activeConnectionProvider.overrideWithValue(
            AsyncData(HostConnection(client: client, label: local ? 'Local' : 'Remote', isLocal: local)),
          ),
        ],
      );
      final sub = container.listen(chatProvider(sessionId), (_, _) {});
      addTearDown(() {
        sub.close();
        container.dispose();
      });
      await tester.pump(const Duration(milliseconds: 40));

      final chat = sub.read();
      expect(
        chat.commands.map((command) => command.id),
        local ? ['manual-command', 'failed-command'] : ['auto-command', 'manual-command', 'failed-command'],
      );
      final controller = container.read(chatProvider(sessionId).notifier);
      expect(controller.projections.permissionPreset, 'danger-full-access');
      expect(
        controller.events.any((event) => event.type == 'command/done' && event.data['commandId'] == 'auto-command'),
        isTrue,
      );
    });
  }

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
