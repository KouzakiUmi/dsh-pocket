import 'package:dsh_app/state/hive_timeline.dart';
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

HiveRoom _room({String id = 'r1', int createdAt = 1000}) {
  final log = RoomLog()
    ..know(
      RoomRecord.fromJson({
        'id': '$id-open',
        'at': [1, 'pc'],
        'time': createdAt,
        'by': HiveCell.you,
        'open': {'title': 'Room $id', 'cwd': '/work'},
      })!,
    )
    ..know(
      RoomRecord.fromJson({
        'id': '$id-seat-a',
        'at': [2, 'pc'],
        'time': createdAt,
        'by': HiveCell.you,
        'seat': {'id': 'a', 'agent': 'claude', 'node': 'pc', 'label': 'Claude'},
      })!,
    )
    ..know(
      RoomRecord.fromJson({
        'id': '$id-seat-b',
        'at': [3, 'pc'],
        'time': createdAt,
        'by': HiveCell.you,
        'seat': {'id': 'b', 'agent': 'codex', 'node': 'pc', 'label': 'Codex'},
      })!,
    )
    ..know(
      RoomRecord.fromJson({
        'id': '$id-say',
        'at': [4, 'pc'],
        'time': createdAt + 50,
        'by': 'a',
        'say': 'room hello',
      })!,
    );
  final view = log.view();
  return HiveRoom(
    id: id,
    source: HiveSource(
      host: const HostRef.ssh('pc'),
      name: 'pc',
      phone: false,
      view: HiveHostView(
        id: 'pc',
        name: 'pc',
        agents: const [],
        sessions: const [],
        rooms: {id: log},
        talk: const [],
      ),
    ),
    log: log,
    view: view,
    cells: const {'a': 'pc/claude', 'b': 'pc/codex'},
  );
}

HiveEvent _event(
  String id,
  int time,
  String from,
  List<String> to, {
  String? room,
  String text = 'msg',
  HiveEventKind kind = HiveEventKind.say,
}) => HiveEvent(
  id: id,
  time: time,
  kind: kind,
  from: from,
  to: to,
  all: to.isEmpty,
  text: text,
  room: room,
);

HiveModel _model(List<HiveEvent> events, HiveRoom room) => HiveModel(
  devices: const [],
  cells: const {},
  rooms: [room],
  events: events,
);

void main() {
  test('room events stay; direct member messages and private events are merged', () {
    final room = _room();
    final events = [
      _event('room-say', 1050, 'pc/claude', const [], room: 'r1', text: 'room hello'),
      // Other room: ignored.
      _event('other-room', 1100, 'pc/claude', const ['pc/codex'], room: 'r2', text: 'other'),
      // Direct member message after room creation: included with original id.
      _event('direct-1', 1200, 'pc/claude', const ['pc/codex'], text: 'direct A->B'),
      // Direct member message to the person: included.
      _event('direct-you', 1250, HiveCell.you, const ['pc/codex'], text: 'you->B'),
      // Outsider sender / recipient: excluded.
      _event('outsider-from', 1300, 'pc/other', const ['pc/claude'], text: 'outsider'),
      _event('outsider-to', 1310, 'pc/claude', const ['pc/other'], text: 'outsider to'),
      // Before the room existed: excluded.
      _event('direct-old', 900, 'pc/claude', const ['pc/codex'], text: 'before'),
    ];
    final privateEvents = [
      _event('private:1', 1150, 'pc/claude', const [HiveCell.you], room: 'r1', text: 'private'),
      // Not a private event: excluded.
      _event('plain-1', 1160, 'pc/claude', const [HiveCell.you], room: 'r1', text: 'plain'),
      // Other room: excluded.
      _event('private:other', 1170, 'pc/claude', const [HiveCell.you], room: 'r2', text: 'private other'),
      // Before creation / outsider: excluded.
      _event('private:old', 950, 'pc/claude', const [HiveCell.you], room: 'r1', text: 'old'),
      _event('private:outsider', 1180, 'pc/other', const [HiveCell.you], room: 'r1', text: 'outsider'),
      // Exact duplicate: included once.
      _event('private:1', 1150, 'pc/claude', const [HiveCell.you], room: 'r1', text: 'private'),
    ];
    final originalModelEvents = List<HiveEvent>.of(events);
    final originalPrivate = List<HiveEvent>.of(privateEvents);
    final model = _model(events, room);

    final timeline = roomTimeline(model, room, privateEvents);

    expect(
      timeline.map((event) => event.id).toList(),
      ['room-say', 'private:1', 'direct-1', 'direct-you'],
    );
    expect(timeline.map((event) => event.text).toList(), [
      'room hello',
      'private',
      'direct A->B',
      'you->B',
    ]);
    // Inputs are untouched, and the result is a fresh list.
    expect(events, originalModelEvents);
    expect(privateEvents, originalPrivate);
    expect(identical(timeline, events), isFalse);
    expect(identical(timeline, privateEvents), isFalse);
  });

  test('same timestamp keeps model order then private order', () {
    final room = _room();
    final events = [
      _event('m2', 2000, 'pc/claude', const ['pc/codex'], text: 'second in model'),
      _event('m1', 2000, 'pc/codex', const ['pc/claude'], text: 'first in model'),
      _event('m3', 2000, 'pc/claude', const ['pc/codex'], text: 'third in model'),
    ];
    final privateEvents = [
      _event('private:b', 2000, 'pc/claude', const [HiveCell.you], room: 'r1', text: 'private second'),
      _event('private:a', 2000, 'pc/codex', const [HiveCell.you], room: 'r1', text: 'private first'),
    ];
    final model = _model(events, room);

    final timeline = roomTimeline(model, room, privateEvents);

    expect(
      timeline.map((event) => event.id).toList(),
      ['m2', 'm1', 'm3', 'private:b', 'private:a'],
    );
    // Same timestamp as room creation is allowed; only strictly earlier is cut.
    final atCreation = _event('at-open', 1000, 'pc/claude', const ['pc/codex'], text: 'at open');
    final atOpen = roomTimeline(_model([atCreation], room), room, const []);
    expect(atOpen.map((event) => event.id), ['at-open']);
  });

  test('duplicate direct event is not repeated', () {
    final room = _room();
    final direct = _event('dup', 1500, 'pc/claude', const ['pc/codex'], text: 'once');
    final model = _model([direct, direct], room);
    final timeline = roomTimeline(model, room, const []);
    expect(timeline.map((event) => event.id).toList(), ['dup']);
  });

  test('room without records keeps eligible events', () {
    final log = RoomLog();
    final room = HiveRoom(
      id: 'empty',
      source: HiveSource(
        host: const HostRef.ssh('pc'),
        name: 'pc',
        phone: false,
        view: HiveHostView.empty,
      ),
      log: log,
      view: log.view(),
      cells: const {'a': 'pc/claude', 'b': 'pc/codex'},
    );
    final event = _event('early', 1, 'pc/claude', const ['pc/codex'], room: 'empty', text: 'room');
    final direct = _event('direct', 2, 'pc/codex', const ['pc/claude'], text: 'direct');
    expect(
      roomTimeline(_model([event, direct], room), room, const []).map((e) => e.id),
      ['early', 'direct'],
    );
  });
}
