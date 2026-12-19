import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:fake_async/fake_async.dart';
import 'package:test/test.dart';

// Only the transport is controlled. The real mux owns ready, pending requests,
// loss and provenance; watch and watchHostRequests share the real forwarder.
class _Carrier extends DshCarrier {
  final links = <_Link>[];
  final openedEndpoints = <String>[];

  @override
  String get kind => 'controlled-host-request-forwarder';

  @override
  DshTracer? get tracer => null;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) =>
      throw StateError('unexpected unary call: $endpoint');

  @override
  Future<DshMuxLink> openLink(MuxOptions options) async {
    final link = _Link(this, links.length + 1);
    links.add(link);
    return link;
  }

  @override
  Future<void> close() async {}
}

class _Link implements DshMuxLink {
  _Link(this.carrier, this.number);

  final _Carrier carrier;
  final int number;
  late DshMuxFrameHandler frame;
  late DshMuxLossHandler lost;
  String? eventsId;
  bool closed = false;

  @override
  void start({required DshMuxFrameHandler onFrame, required DshMuxLossHandler onLost}) {
    frame = onFrame;
    lost = onLost;
  }

  @override
  void open(String streamId, String endpoint, Map<String, Object?> payload) {
    carrier.openedEndpoints.add(endpoint);
    if (endpoint == r'$events') {
      eventsId = streamId;
      return;
    }
    expect(endpoint, 'session/follow');
    frame({
      'type': 'item',
      'streamId': streamId,
      'value': {
        'type': 'snapshot',
        'header': {'id': 'session-1', 'version': 4, 'createdAt': 0, 'isSeeded': false, 'depth': 0},
        'cursor': -1,
        'records': <Object?>[],
        'hasMore': false,
        'projections': <String, Object?>{},
      },
    });
  }

  void host(Object? value) {
    expect(closed, isFalse, reason: 'a retired physical link sends no more frames');
    frame({'type': 'item', 'streamId': eventsId!, 'value': value});
  }

  void ready() => host({
    'type': 'ready',
    'clientId': 'client-$number',
    'host': {'home': '/synthetic'},
  });

  void approval(String eventId, {String sessionId = 'session-1'}) => host({
    'type': 'waterfall',
    'event': 'approval/request',
    'eventId': eventId,
    'agentId': sessionId,
    'request': {'toolName': 'synthetic-tool', 'reason': 'test request'},
  });

  void question(String eventId, {String sessionId = 'session-1'}) => host({
    'type': 'waterfall',
    'event': 'user-questions/request',
    'eventId': eventId,
    'agentId': sessionId,
    'request': {
      'questions': [
        {'id': 'question-1', 'question': 'Continue?'},
      ],
    },
  });

  void unknown(String eventId, {String sessionId = 'session-1'}) => host({
    'type': 'waterfall',
    'event': 'plugin/notice',
    'eventId': eventId,
    'agentId': sessionId,
    'request': {'notice': 'synthetic'},
  });

  void emit(String event, List<Object?> args) => host({'type': 'emit', 'event': event, 'args': args});

  @override
  void cancel(String streamId) {}

  @override
  Future<void> close(int code, String reason) async => closed = true;

  @override
  void sendItem(String streamId, Object? value) {}

  @override
  void endUplink(String streamId) {}
}

class _Rig {
  _Rig(this.clock) : carrier = _Carrier() {
    client = clock.run(
      (_) => DshClient.withCarrier(carrier, muxOptions: const MuxOptions(retryCaps: [Duration(hours: 1)])),
    );
  }

  final FakeAsync clock;
  final _Carrier carrier;
  late final DshClient client;
  final watched = <DshEvent>[];
  final hostOnly = <HostEvent>[];
  final errors = <Object>[];
  StreamSubscription<DshEvent>? watchSub;
  StreamSubscription<HostEvent>? hostSub;

  void start() {
    clock.run((_) {
      watchSub = client
          .watch('session-1', options: const WatchOptions(includeConnectionEvents: false))
          .listen(watched.add, onError: errors.add);
      hostSub = client.watchHostRequests('session-1').listen(hostOnly.add, onError: errors.add);
    });
  }

  Future<void> ready() async {
    clock.run((_) => carrier.links.last.ready());
    await _pump(clock);
  }

  Future<void> reconnect() async {
    clock.run((_) => client.mux.reconnect());
    await _pump(clock);
    await ready();
  }

  Future<void> close() async {
    final watch = watchSub;
    final host = hostSub;
    if (watch != null) unawaited(watch.cancel());
    if (host != null) unawaited(host.cancel());
    unawaited(client.close());
    await _pump(clock);
  }
}

// Drain both the fake zone and broadcast-subscription cancellation futures.
Future<void> _pump(FakeAsync clock) async {
  for (var turn = 0; turn < 48; turn++) {
    clock.elapse(Duration.zero);
    await Future<void>.value();
  }
}

String _describe(HostEvent event) => switch (event) {
  ApprovalRequestedEvent(:final request) => 'approval:${request.eventId}:${request.sessionId}',
  UserQuestionRequestedEvent(:final request) => 'question:${request.eventId}:${request.sessionId}',
  UnknownHostEvent(:final event, :final eventId, :final agentId) => 'unknown:$event:$eventId:$agentId',
  HostRequestCancelledEvent(:final eventId) => 'cancel:$eventId',
  SessionStatusEvent(:final sessionId, :final running) => 'status:$sessionId:$running',
  SessionErrorEvent(:final sessionId, :final message) => 'error:$sessionId:$message',
  SessionRemovedEvent(:final sessionId) => 'removed:$sessionId',
  _ => 'unexpected:${event.runtimeType}',
};

List<String> _hostSequence(_Rig rig) => rig.hostOnly.map(_describe).toList();

List<String> _watchHostSequence(_Rig rig) => rig.watched.whereType<HostEvent>().map(_describe).toList();

void _expectSameSequence(_Rig rig) {
  expect(_watchHostSequence(rig), _hostSequence(rig));
  expect(rig.errors, isEmpty);
}

void main() {
  test('watch and watchHostRequests have identical host sequences through replay and reconnect', () async {
    final clock = FakeAsync();
    final rig = _Rig(clock);
    try {
      unawaited(clock.run((_) => rig.client.mux.ready()));
      await _pump(clock);
      await rig.ready();
      clock.run((_) {
        final link = rig.carrier.links.single;
        link.approval('pending-approval');
        link.approval('other-session', sessionId: 'session-2');
        link.question('pending-question');
        link.unknown('pending-unknown');
      });
      await _pump(clock);

      // Both paths replay the same current-generation pending list once.
      rig.start();
      await _pump(clock);
      _expectSameSequence(rig);
      expect(_hostSequence(rig), [
        'approval:pending-approval:session-1',
        'question:pending-question:session-1',
        'unknown:plugin/notice:pending-unknown:session-1',
      ]);

      clock.run((_) {
        final link = rig.carrier.links.single;
        link.host({'type': 'cancel', 'eventId': 'other-session'});
        link.host({'type': 'cancel', 'eventId': 'never-forwarded'});
        link.emit('api-session/status', ['session-1', true]);
        link.emit('api-session/status', ['session-2', true]);
        link.emit('api-session/error', ['session-1', 'synthetic failure']);
        link.emit('api-session/error', ['session-2', 'other failure']);
        link.emit('api-session/removed', ['session-1']);
        link.approval('settled-elsewhere');
      });
      await _pump(clock);
      _expectSameSequence(rig);
      expect(_hostSequence(rig), [
        'approval:pending-approval:session-1',
        'question:pending-question:session-1',
        'unknown:plugin/notice:pending-unknown:session-1',
        'status:session-1:true',
        'error:session-1:synthetic failure',
        'removed:session-1',
        'approval:settled-elsewhere:session-1',
      ]);

      // A new ready is a legitimate redelivery: same eventIds are forwarded
      // again. Only the omitted request is retracted after the full grace.
      await rig.reconnect();
      clock.run((_) {
        final link = rig.carrier.links.last;
        link.approval('pending-approval');
        link.question('pending-question');
        link.unknown('pending-unknown');
      });
      await _pump(clock);
      _expectSameSequence(rig);
      expect(_hostSequence(rig).where((e) => e == 'approval:pending-approval:session-1'), hasLength(2));

      clock.elapse(const Duration(milliseconds: 2999));
      await _pump(clock);
      _expectSameSequence(rig);
      expect(_hostSequence(rig).where((e) => e.startsWith('cancel:')), isEmpty);
      clock.elapse(const Duration(milliseconds: 1));
      await _pump(clock);
      _expectSameSequence(rig);
      expect(_hostSequence(rig).where((e) => e.startsWith('cancel:')), ['cancel:settled-elsewhere']);
      expect(rig.carrier.openedEndpoints.where((e) => e == 'session/follow'), hasLength(2));
    } finally {
      await rig.close();
    }
  });

  test('stable-generation pending replay is not duplicated and other sessions are ignored', () async {
    final clock = FakeAsync();
    final rig = _Rig(clock);
    try {
      unawaited(clock.run((_) => rig.client.mux.ready()));
      await _pump(clock);
      await rig.ready();
      clock.run((_) {
        final link = rig.carrier.links.single;
        link.approval('mine');
        link.question('other-question', sessionId: 'session-2');
        link.unknown('other-unknown', sessionId: 'session-2');
        link.emit('api-session/status', ['session-2', true]);
      });
      await _pump(clock);
      rig.start();
      await _pump(clock);
      _expectSameSequence(rig);
      expect(_hostSequence(rig), ['approval:mine:session-1']);
      expect(rig.carrier.openedEndpoints.where((e) => e == 'session/follow'), hasLength(1));
    } finally {
      await rig.close();
    }
  });

  test('watchHostRequests connects without following and closes with the client', () async {
    final clock = FakeAsync();
    final rig = _Rig(clock);
    var done = false;
    try {
      clock.run((_) {
        rig.hostSub = rig.client
            .watchHostRequests('session-1')
            .listen(rig.hostOnly.add, onError: rig.errors.add, onDone: () => done = true);
      });
      await _pump(clock);
      await rig.ready();
      expect(rig.carrier.openedEndpoints, [r'$events']);
      clock.elapse(const Duration(seconds: 3));
      await _pump(clock);
      expect(rig.hostOnly, isEmpty);
      expect(rig.errors, isEmpty);

      unawaited(clock.run((_) => rig.client.close()));
      await _pump(clock);
      expect(done, isTrue);
      expect(rig.errors, isEmpty);
    } finally {
      await rig.close();
    }
  });
}
