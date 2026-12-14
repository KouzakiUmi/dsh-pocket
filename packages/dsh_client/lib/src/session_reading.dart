import 'dart:async';

import 'json.dart';
import 'models.dart';
import 'session_api.dart';
import 'mux.dart';

class SessionReadRecord {
  const SessionReadRecord(this.sessionId, this.completedTurn, this.readTurn, this.manualUnread);

  static SessionReadRecord decode(Object? raw) {
    final data = asMap(raw);
    if (data case {
      'sessionId': final String id,
      'completedTurn': final int completed,
      'readTurn': final int read,
      'manualUnread': final bool manual,
    }) {
      return SessionReadRecord(id, completed, read, manual);
    }
    throw const FormatException('Invalid session reading record');
  }

  final String sessionId;
  final int completedTurn;
  final int readTurn;
  final bool manualUnread;
  bool get unread => manualUnread || completedTurn > readTurn;

  /// A turn listed in the drawer may be ahead of the currently rendered log.
  bool received(Iterable<SessionLogEvent> events) =>
      completedTurn == 0 ||
      events.any(
        (e) => switch (e) {
          TurnEndedEvent(:final turn) => turn >= completedTurn,
          TurnStartedEvent(:final turn) => turn > completedTurn,
          _ => false,
        },
      );
}

class SessionReadingBoard {
  SessionReadingBoard(this.records, this.generation, this._mark);
  final Map<String, SessionReadRecord> records;
  final MuxGeneration generation;
  final Future<void> Function(String, Map<String, Object?>) _mark;
  Future<void> acknowledge(SessionReadRecord record, {required bool clearManual}) =>
      _mark(record.sessionId, {'type': clearManual ? 'read' : 'acknowledge', 'throughTurn': record.completedTurn});
}

extension SessionReadingApi on DshClient {
  /// Owner-only reminders. On loss of the owning connection or grant,
  /// no prior board can dispatch a mark. A reconnect always starts at a baseline.
  Stream<SessionReadingBoard?> sessionReadingBoards() {
    if (!supportsEndpoint('sessionStatus/follow') || !supportsEndpoint('remoteAccess/follow')) {
      return const Stream.empty();
    }
    late StreamController<SessionReadingBoard?> out;
    StreamSubscription<Object?>? access, records, states;
    Object? scope, grant;
    MuxGeneration? active;
    void discard() {
      grant = null;
      unawaited(records?.cancel());
      records = null;
    }

    void reset() {
      scope = null;
      active = null;
      discard();
      unawaited(access?.cancel());
      access = null;
    }

    Future<void> connect() async {
      final generation = mux.generation;
      if (identical(generation, active)) return;
      reset();
      out.add(null);
      if (generation == null) return;
      active = generation;
      final token = scope = Object();
      bool current() => identical(scope, token) && identical(mux.generation, generation);
      void failed(Object error, [StackTrace? trace]) {
        if (!current()) return;
        reset();
        out.addError(error, trace);
      }

      void accessFrame(Object? frame) {
        if (!current() || asMap(frame)?['type'] != 'baseline') return;
        discard();
        out.add(null);
        if (asMap(frame)?['owner'] != true) return;
        final owner = grant = Object();
        bool allowed() => current() && identical(grant, owner);
        Map<String, SessionReadRecord>? latest;
        void readFrame(Object? frame) {
          if (!allowed()) return;
          try {
            switch (frame) {
              case {'type': 'baseline', 'items': final List<Object?> items}:
                final rows = items.map(SessionReadRecord.decode);
                latest = {for (final row in rows) row.sessionId: row};
              case {'type': 'changed', 'state': final Object row} when latest != null:
                final parsed = SessionReadRecord.decode(row);
                latest = {...latest!, parsed.sessionId: parsed};
              default:
                throw const FormatException('Expected session reading baseline or change');
            }
            out.add(
              SessionReadingBoard(Map.unmodifiable(latest!), generation, (id, action) async {
                if (!allowed() || !supportsEndpoint('sessionStatus/mark')) throw StateError('Reading grant expired');
                await rpc.call('sessionStatus/mark', {'sessionId': id, 'action': action});
              }),
            );
          } catch (error, stack) {
            failed(error, stack);
          }
        }

        try {
          records = mux
              .open('sessionStatus/follow', {})
              .items
              .listen(
                readFrame,
                onError: failed,
                onDone: () {
                  if (allowed()) failed(StateError('Reading stream ended'));
                },
              );
        } catch (error, stack) {
          failed(error, stack);
        }
      }

      try {
        if (!current()) return;
        access = mux
            .open('remoteAccess/follow', {})
            .items
            .listen(
              accessFrame,
              onError: failed,
              onDone: () {
                if (current()) failed(StateError('Access stream ended'));
              },
            );
      } catch (error, stack) {
        failed(error, stack);
      }
    }

    out = StreamController(
      onListen: () {
        states = mux.states.listen((_) => unawaited(connect()));
        unawaited(connect());
      },
      onCancel: () async {
        reset();
        await states?.cancel();
      },
    );
    return out.stream;
  }
}
