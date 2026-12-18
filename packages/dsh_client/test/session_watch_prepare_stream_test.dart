import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

import 'support/fake_dsh.dart';

void main() {
  Map<String, Object?> snapshotFrame({
    required int cursor,
    required int assistantRevision,
    required int nextIndex,
    List<Object?>? stream,
  }) => {
    'type': 'snapshot',
    'header': {'version': 4, 'id': 's', 'createdAt': 0, 'isSeeded': false},
    'cursor': cursor,
    'records': <Object?>[],
    'hasMore': false,
    'projections': {'asOfSeq': cursor, 'values': <String, Object?>{}},
    'assistantStream': {
      'revision': assistantRevision,
      if (stream != null)
        'activeAttempt': {
          'attemptId': 'att-1',
          'startedAfterSeq': cursor,
          'turn': 1,
          'step': 1,
          'nextIndex': nextIndex,
          'stream': stream,
        },
    },
  };

  Map<String, Object?> liveTextChunk({required int revision, required int index, required String text}) => {
    'type': 'assistant-stream',
    'frame': {
      'type': 'chunk',
      'attemptId': 'att-1',
      'revision': revision,
      'index': index,
      'time': 1000 + index,
      'chunk': {'type': 'text-delta', 'index': 7, 'text': text},
    },
  };

  Future<(FakeDsh, DshClient)> startHost({
    required void Function(FakeMuxSocket socket, String id, Map<Object?, Object?> request) onFollow,
    String? version,
  }) async {
    final host = await FakeDsh.start();
    addTearDown(host.close);
    if (version != null) {
      host.indexHtml =
          '<script>globalThis["__DSH_BOOT__"] = ${jsonEncode({
            'rev': 'test',
            'entries': [],
            'release': {'version': version},
          })}</script>';
    }
    host.onOpen = (socket, id, endpoint, payload) {
      if (endpoint == 'session/follow') {
        final request = (payload['args'] as Map<Object?, Object?>)['request'] as Map<Object?, Object?>;
        onFollow(socket, id, request);
      }
    };
    final client = await DshClient.connect(baseUri: host.baseUri, token: FakeDsh.token);
    addTearDown(client.close);
    return (host, client);
  }

  test('replaces activeAttempt.stream on snapshot, preserves nextIndex and keeps original frame untouched', () async {
    final originalStream = <Object?>[
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['hel', 'lo '],
      },
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['wor', 'ld'],
      },
    ];
    final originalSnapshot = snapshotFrame(cursor: 3, assistantRevision: 5, nextIndex: 4, stream: originalStream);
    final originalActive = (originalSnapshot['assistantStream']! as Map)['activeAttempt']! as Map;
    final beforeJson = jsonEncode(originalSnapshot);

    final (_, client) = await startHost(
      onFollow: (socket, id, _) {
        socket.item(id, originalSnapshot);
        socket.item(id, liveTextChunk(revision: 6, index: 4, text: '!'));
      },
    );

    final events = <DshEvent>[];
    final done = Completer<void>();
    var calls = 0;
    final sub = client
        .watch(
          's',
          options: WatchOptions(
            includeConnectionEvents: false,
            prepareActiveStream: (records) async {
              calls++;
              expect(records, hasLength(2));
              return <Object?>[
                {
                  'type': 'text-chunks',
                  'index': 0,
                  'texts': ['hello world'],
                },
              ];
            },
          ),
        )
        .listen((event) {
          events.add(event);
          if (event is AssistantChunkEvent && !done.isCompleted) done.complete();
        });
    addTearDown(sub.cancel);

    await done.future.timeout(const Duration(seconds: 3));
    expect(calls, 1);

    final snapshot = events.whereType<SessionSnapshotEvent>().single;
    final attempt = snapshot.activeAttempt!;
    expect(attempt.nextIndex, 4);
    expect(attempt.chunks.map((c) => (c.chunk as TextDeltaChunk).text).toList(), ['hello world']);

    final live = events.whereType<AssistantChunkEvent>().single;
    expect(live.revision, 6);
    expect(live.index, 4);
    expect((live.chunk as TextDeltaChunk).blockIndex, 7);
    expect((live.chunk as TextDeltaChunk).text, '!');

    // Original in-memory maps/list were never mutated (and callback saw the exact raw records).
    expect(jsonEncode(originalSnapshot), beforeJson);
    expect(originalActive['stream'], same(originalStream));
  });

  test('resyncs after a live revision jump following a prepared snapshot and continues at the new nextIndex', () async {
    final firstStream = <Object?>[
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['hel', 'lo '],
      },
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['wor', 'ld'],
      },
    ];
    final secondStream = <Object?>[
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['hello ', 'world'],
      },
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['!'],
      },
    ];
    final firstSnapshot = snapshotFrame(cursor: 3, assistantRevision: 5, nextIndex: 4, stream: firstStream);
    final secondSnapshot = snapshotFrame(cursor: 3, assistantRevision: 9, nextIndex: 5, stream: secondStream);
    var opens = 0;
    final (host, client) = await startHost(
      onFollow: (socket, id, _) {
        opens++;
        if (opens == 1) {
          socket.item(id, firstSnapshot);
          socket.item(id, liveTextChunk(revision: 6, index: 4, text: '!'));
          socket.item(id, liveTextChunk(revision: 8, index: 5, text: 'stale'));
        } else if (opens == 2) {
          socket.item(id, secondSnapshot);
          socket.item(id, liveTextChunk(revision: 10, index: 5, text: '?'));
        }
      },
    );

    final transcript = ChatTranscript();
    final events = <DshEvent>[];
    final done = Completer<void>();
    var calls = 0;
    final sub = client
        .watch(
          's',
          options: WatchOptions(
            includeConnectionEvents: false,
            prepareActiveStream: (records) async {
              calls++;
              expect(records, hasLength(2));
              return <Object?>[
                {
                  'type': 'text-chunks',
                  'index': 0,
                  'texts': [calls == 1 ? 'hello world' : 'hello world!'],
                },
              ];
            },
          ),
        )
        .listen((event) {
          transcript.apply(event);
          events.add(event);
          if (event is AssistantChunkEvent && event.revision == 10 && !done.isCompleted) done.complete();
        });
    addTearDown(sub.cancel);

    await done.future.timeout(const Duration(seconds: 3));
    expect(opens, 2);
    expect(calls, 2);
    final snapshots = events.whereType<SessionSnapshotEvent>().toList();
    expect(snapshots, hasLength(2));
    expect(snapshots.first.isResync, isFalse);
    expect(snapshots.last.isResync, isTrue);
    expect(snapshots.first.activeAttempt!.nextIndex, 4);
    expect(snapshots.last.activeAttempt!.nextIndex, 5);
    expect(
      snapshots.last.activeAttempt!.chunks.map((c) => (c.chunk as TextDeltaChunk).text).toList(),
      ['hello world!'],
    );
    final chunks = events.whereType<AssistantChunkEvent>().toList();
    expect(chunks.map((e) => e.revision), [6, 10]);
    expect(chunks.map((e) => e.index), [4, 5]);
    expect(chunks.map((e) => (e.chunk as TextDeltaChunk).text), ['!', '?']);
    expect(events.whereType<AssistantChunkEvent>().where((e) => e.revision == 8), isEmpty);
    expect(events.toString(), isNot(contains('stale')));
    expect(host.sockets.single.received.where((f) => f['type'] == 'cancel'), hasLength(1));
    expect(transcript.items.whereType<AssistantChatItem>().single.text, 'hello world!?');
  });

  test('shallow-copies enclosing maps without mutating the exact frame object received from mux', () async {
    final originalStream = <Object?>[
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['a', 'b'],
      },
    ];
    final originalFrame = snapshotFrame(cursor: 7, assistantRevision: 2, nextIndex: 2, stream: originalStream);
    final originalAssistant = originalFrame['assistantStream']! as Map<String, Object?>;
    final originalAttempt = originalAssistant['activeAttempt']! as Map<String, Object?>;
    final controller = StreamController<Object?>();
    final carrier = _MemoryCarrier(controller.stream);
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    addTearDown(controller.close);

    final got = Completer<SessionSnapshotEvent>();
    final sub = client
        .watch(
          's',
          options: WatchOptions(
            includeConnectionEvents: false,
            prepareActiveStream: (_) async => <Object?>[
              {
                'type': 'text-chunks',
                'index': 0,
                'texts': ['ab'],
              },
            ],
          ),
        )
        .listen((event) {
          if (event is SessionSnapshotEvent && !got.isCompleted) got.complete(event);
        });
    addTearDown(sub.cancel);

    controller.add(originalFrame);
    final snapshot = await got.future.timeout(const Duration(seconds: 3));
    expect(snapshot.activeAttempt!.chunks.map((c) => (c.chunk as TextDeltaChunk).text).toList(), ['ab']);
    expect(originalFrame['assistantStream'], same(originalAssistant));
    expect(originalAssistant['activeAttempt'], same(originalAttempt));
    expect(originalAttempt['stream'], same(originalStream));
    expect(originalStream, hasLength(1));
    expect((originalStream.single! as Map)['texts'], ['a', 'b']);
  });

  test('does not invoke prepareActiveStream when stream is absent or empty', () async {
    for (final stream in <List<Object?>?>[null, const <Object?>[]]) {
      final (_, client) = await startHost(
        onFollow: (socket, id, _) {
          socket.item(id, snapshotFrame(cursor: 1, assistantRevision: 0, nextIndex: 0, stream: stream));
        },
      );
      var calls = 0;
      final got = Completer<SessionSnapshotEvent>();
      final sub = client
          .watch(
            's',
            options: WatchOptions(
              includeConnectionEvents: false,
              prepareActiveStream: (_) async {
                calls++;
                return null;
              },
            ),
          )
          .listen((event) {
            if (event is SessionSnapshotEvent && !got.isCompleted) got.complete(event);
          });
      addTearDown(sub.cancel);

      await got.future.timeout(const Duration(seconds: 3));
      expect(calls, 0);
    }
  });

  for (final mode in ['null', 'empty', 'throw', 'timeout']) {
    test('falls back to original snapshot frame when callback returns $mode', () async {
      final raw = <Object?>[
        {
          'type': 'text-chunks',
          'index': 0,
          'texts': ['orig-', '1'],
        },
      ];
      final (_, client) = await startHost(
        onFollow: (socket, id, _) {
          socket.item(id, snapshotFrame(cursor: 2, assistantRevision: 1, nextIndex: 2, stream: raw));
        },
      );
      final got = Completer<SessionSnapshotEvent>();
      final sub = client
          .watch(
            's',
            options: WatchOptions(
              includeConnectionEvents: false,
              prepareActiveStream: (_) async => switch (mode) {
                'null' => null,
                'empty' => const <Object?>[],
                'throw' => throw StateError('boom'),
                _ => await Future<List<Object?>?>.delayed(const Duration(milliseconds: 700), () => const <Object?>[]),
              },
            ),
          )
          .listen((event) {
            if (event is SessionSnapshotEvent && !got.isCompleted) got.complete(event);
          });
      addTearDown(sub.cancel);

      final snapshot = await got.future.timeout(const Duration(seconds: 3));
      expect(snapshot.activeAttempt!.chunks.map((c) => (c.chunk as TextDeltaChunk).text).toList(), ['orig-', '1']);
      expect(snapshot.activeAttempt!.nextIndex, 2);
    });
  }

  test('ignores stale callback completion after reconnect and does not activate retired epoch', () async {
    var openCount = 0;
    final activationChecks = <bool>[];
    final requests = <Map<Object?, Object?>>[];
    final firstOpen = Completer<void>();
    final (_, client) = await startHost(
      version: '0.2.2',
      onFollow: (socket, id, request) {
        requests.add(request);
        openCount++;
        final attempt = openCount;
        if (!firstOpen.isCompleted) firstOpen.complete();
        if (attempt > 2) return;
        socket.item(
          id,
          snapshotFrame(
            cursor: attempt,
            assistantRevision: attempt,
            nextIndex: attempt,
            stream: [
              {
                'type': 'text-chunks',
                'index': 0,
                'texts': ['gen-$attempt'],
              },
            ],
          ),
        );
      },
    );

    final gate = Completer<List<Object?>?>();
    final snapshots = <SessionSnapshotEvent>[];
    final secondSnapshot = Completer<void>();
    var callbackCalls = 0;
    final sub = client
        .watch(
          's',
          options: WatchOptions(
            activate: true,
            onActivationChecked: activationChecks.add,
            includeConnectionEvents: false,
            prepareActiveStream: (_) {
              callbackCalls++;
              if (callbackCalls == 1) return gate.future;
              return Future.value([
                {
                  'type': 'text-chunks',
                  'index': 0,
                  'texts': ['gen-fresh'],
                },
              ]);
            },
          ),
        )
        .listen((event) {
          if (event is SessionSnapshotEvent) {
            snapshots.add(event);
            if (!secondSnapshot.isCompleted) secondSnapshot.complete();
          }
        });
    addTearDown(sub.cancel);

    await firstOpen.future.timeout(const Duration(seconds: 3));
    await Future.doWhile(() async {
      await Future<void>.delayed(const Duration(milliseconds: 5));
      return callbackCalls < 1;
    }).timeout(const Duration(seconds: 3));

    client.mux.reconnect();
    await secondSnapshot.future.timeout(const Duration(seconds: 3));

    // Resolve the retired epoch's callback after reconnect has already taken over.
    gate.complete([
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['stale-gen-1'],
      },
    ]);
    await Future<void>.delayed(const Duration(milliseconds: 40));

    expect(snapshots, hasLength(1));
    expect(snapshots.single.cursor, 2);
    expect(
      snapshots.single.activeAttempt!.chunks.map((c) => (c.chunk as TextDeltaChunk).text).toList(),
      ['gen-fresh'],
    );
    // Only the new epoch should ever emit a snapshot (and trigger activation).
    expect(activationChecks.length, lessThanOrEqualTo(1));
  });

  test('ignores stale callback completion after cancel and never emits or activates', () async {
    final firstOpen = Completer<void>();
    final activationChecks = <bool>[];
    final (_, client) = await startHost(
      version: '0.2.2',
      onFollow: (socket, id, _) {
        if (!firstOpen.isCompleted) firstOpen.complete();
        socket.item(
          id,
          snapshotFrame(
            cursor: 1,
            assistantRevision: 1,
            nextIndex: 1,
            stream: [
              {
                'type': 'text-chunks',
                'index': 0,
                'texts': ['raw'],
              },
            ],
          ),
        );
      },
    );

    final gate = Completer<List<Object?>?>();
    final snapshots = <SessionSnapshotEvent>[];
    var called = false;
    final sub = client
        .watch(
          's',
          options: WatchOptions(
            activate: true,
            onActivationChecked: activationChecks.add,
            includeConnectionEvents: false,
            prepareActiveStream: (_) {
              called = true;
              return gate.future;
            },
          ),
        )
        .listen((event) {
          if (event is SessionSnapshotEvent) snapshots.add(event);
        });

    await firstOpen.future.timeout(const Duration(seconds: 3));
    await Future.doWhile(() async {
      await Future<void>.delayed(const Duration(milliseconds: 5));
      return !called;
    }).timeout(const Duration(seconds: 3));

    await sub.cancel();
    gate.complete([
      {
        'type': 'text-chunks',
        'index': 0,
        'texts': ['late'],
      },
    ]);
    await Future<void>.delayed(const Duration(milliseconds: 40));

    expect(snapshots, isEmpty);
    expect(activationChecks, isEmpty);
  });
}

class _MemoryCarrier extends DshCarrier {
  _MemoryCarrier(this._followItems);
  final Stream<Object?> _followItems;

  @override
  String get kind => 'memory';

  @override
  DshTracer? get tracer => null;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async =>
      const RpcError(DshRemoteException('unsupported', 'unused'));

  @override
  Future<DshMuxLink> openLink(MuxOptions options) async => _MemoryLink(_followItems);

  @override
  Future<void> close() async {}
}

class _MemoryLink implements DshMuxLink {
  _MemoryLink(this._followItems);
  final Stream<Object?> _followItems;
  DshMuxFrameHandler? _onFrame;
  var _closed = false;

  @override
  void start({required DshMuxFrameHandler onFrame, required DshMuxLossHandler onLost}) {
    _onFrame = onFrame;
  }

  @override
  void open(String streamId, String endpoint, Map<String, Object?> payload) {
    if (endpoint == 'session/follow') {
      unawaited(
        _followItems.forEach((item) {
          if (!_closed) _onFrame?.call({'type': 'item', 'streamId': streamId, 'value': item});
        }),
      );
    } else if (endpoint == r'$events') {
      _onFrame?.call({
        'type': 'item',
        'streamId': streamId,
        'value': {'type': 'ready', 'clientId': 'c1', 'host': {'home': '/'}},
      });
    }
  }

  @override
  void sendItem(String streamId, Object? value) {}

  @override
  void endUplink(String streamId) {}

  @override
  void cancel(String streamId) {}

  @override
  Future<void> close(int code, String reason) async {
    _closed = true;
  }
}
