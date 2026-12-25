import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_app/state/native_session_provider.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:dsh_app/state/notify_state.dart' show appForegroundProvider, callChatProvider;
import 'package:dsh_app/state/run_pulse.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/native_chat_projection.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../../packages/dsh_client/test/support/fake_dsh.dart';
import 'support/session_sync_host.dart';

const _nativeChannel = MethodChannel('dsh/native/session');
const _muxOptions = MuxOptions(readyTimeout: Duration(seconds: 2), retryCaps: [Duration(milliseconds: 20)]);

class _NativeChannel {
  _NativeChannel(this.onCall);

  final void Function(String) onCall;
  final calls = <MethodCall>[];
  bool deferFirstPublication = false;
  Completer<void>? closeGate;
  Completer<void>? nextSyncGate;
  Completer<void>? historyGate;
  Map<String, Object?> historyResult = {};
  Completer<void>? openGate;
  bool rejectCleanup = false;
  final _attempts = <String, int>{};
  bool rejectNextClose = false;
  bool rejectNextSync = false;
  String? historyError;
  bool awaitingSnapshot = false;
  bool authPaused = false;
  Map<String, Object?>? _syncResult;
  Map<String, Object?>? _baselineFixture;

  set syncResult(Map<String, Object?>? value) {
    _syncResult = value;
    if (value?['baseline'] == true) _baselineFixture = value;
  }

  Map<String, Object?>? get syncResult => _syncResult;
  var _lifetime = 0;
  var _generation = 0;
  var _binding = 0;
  String? _host;
  String? _hostHeader;
  var _registrationCounter = 0;
  var _detached = false;
  final _registrations = <String, int>{};

  Iterable<MethodCall> callsNamed(String method) => calls.where((call) => call.method == method);
  Iterable<MethodCall> get openCalls => callsNamed('open');
  Iterable<MethodCall> get closeCalls => callsNamed('close');
  Iterable<MethodCall> get syncCalls => callsNamed('sync');
  Iterable<MethodCall> get attachCalls => callsNamed('attach');

  int get lifetime => _lifetime;
  int get generation => _generation;
  int? registrationFor(String session) => _registrations[session];
  bool get hasActiveRegistration => _registrations.isNotEmpty;

  void install() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (
      call,
    ) async {
      calls.add(call);
      onCall('native:${call.method}');
      if (call.method == 'attach') {
        _lifetime++;
        _generation = 0;
        _binding = 0;
        _host = null;
        _hostHeader = null;
        _detached = false;
        _registrations.clear();
        _attempts.clear();
        return {'lifetime': _lifetime, 'generation': _generation};
      }
      final args = Map<String, Object?>.from(call.arguments as Map);
      if (args['lifetime'] != _lifetime || _detached) {
        throw PlatformException(code: 'stale_lifetime', message: 'stale');
      }
      switch (call.method) {
        case 'open':
          final session = args['session'] as String;
          final binding = args['binding'] as int;
          final host = args['host'] as String?;
          final hostHeader = args['hostHeader'] as String?;
          if (binding != _binding || host != _host || hostHeader != _hostHeader) {
            _binding = binding;
            _host = host;
            _hostHeader = hostHeader;
            _generation++;
          }
          if (authPaused) throw PlatformException(code: 'auth_required', details: _generation);
          final registration = ++_registrationCounter;
          _registrations[session] = registration;
          _attempts[session] = args['attempt'] as int;
          final gate = openGate;
          if (gate != null) await gate.future;
          if (deferFirstPublication) return {'generation': _generation, 'registration': registration};
          // Native publishes only after the open reply has updated the
          // bridge's generation gate. Emitting before that reply is dropped.
          unawaited(
            Future<void>.delayed(
              Duration.zero,
              () => _emit('published', {'session': session, 'cursor': 0, 'registration': registration}),
            ),
          );
          return {'generation': _generation, 'registration': registration};
        case 'abandon':
          if (rejectCleanup) throw PlatformException(code: 'interrupted');
          final session = args['session'] as String;
          if (_attempts[session] != args['attempt']) return false;
          _attempts.remove(session);
          return _registrations.remove(session) != null;
        case 'close':
          if (rejectNextClose || rejectCleanup) {
            rejectNextClose = false;
            throw PlatformException(code: 'interrupted');
          }
          if (closeGate != null) await closeGate!.future;
          final session = args['session'] as String;
          final registration = args['registration'] as int;
          if (_registrations[session] != registration) return false;
          _registrations.remove(session);
          return true;
        case 'history':
          if (historyError case final code?) throw PlatformException(code: code, message: 'History page unavailable');
          final result = {
            'generation': _generation,
            'registration': args['registration'],
            'session': args['session'],
            'beforeSeq': args['beforeSeq'],
            'events': [_turnStart()['event'], _assistantMessage()],
            'hasMore': false,
            ...historyResult,
          };
          await historyGate?.future;
          return result;
        case 'sync':
          final gate = nextSyncGate;
          nextSyncGate = null;
          if (gate != null) await gate.future;
          if (authPaused) throw PlatformException(code: 'auth_required', details: _generation);
          if (awaitingSnapshot) throw PlatformException(code: 'awaiting_snapshot');
          if (rejectNextSync) {
            rejectNextSync = false;
            throw PlatformException(code: 'interrupted');
          }
          final session = args['session'] as String;
          final registration = args['registration'] as int;
          if (_registrations[session] != registration) {
            throw PlatformException(code: 'stale_registration', message: 'closed');
          }
          return {
            'generation': _generation,
            'registration': registration,
            'session': session,
            ..._syncFixture(args, session),
          };
        case 'detach':
          _detached = true;
          _registrations.clear();
          return null;
        default:
          return null;
      }
    });
  }

  Map<String, Object?> _syncFixture(Map<String, Object?> args, String session) {
    final since = args['sinceSeq'] as int;
    if (args['baseline'] == true) return _baselineFixture ?? _baselineSync(session: session);
    final fixture = _syncResult;
    if (fixture?['baseline'] == false) {
      final events = (fixture!['events'] as List)
          .whereType<Map>()
          .where((event) => event['seq'] is int && event['seq'] > since)
          .toList();
      final cursor = events.lastOrNull?['seq'] as int? ?? since;
      final draft = Map<String, Object?>.from(fixture['draft'] as Map)..['durableCursor'] = cursor;
      return {...fixture, 'cursor': cursor, 'events': events, 'draft': draft};
    }
    return {
      'baseline': false,
      'cursor': since,
      'events': <Object?>[],
      'snapshot': null,
      'draft': {'durableCursor': since, 'items': <Object?>[], 'truncated': false},
    };
  }

  Future<void> publish({required int cursor, String session = 'S'}) =>
      _emit('published', {'session': session, 'cursor': cursor, 'registration': _registration(session)});

  Future<void> authRequired({int? lifetime, int? generation}) =>
      _emit('authRequired', {'lifetime': ?lifetime, 'generation': ?generation});

  Future<void> stop({required String reason, String? code, String session = 'S'}) {
    final registration = _registration(session);
    _registrations.remove(session);
    return _emit('stopped', {'session': session, 'reason': reason, 'registration': registration, 'code': ?code});
  }

  int _registration(String session) {
    final registration = _registrations[session];
    if (registration == null) throw StateError('No native registration for $session');
    return registration;
  }

  Future<void> _emit(String method, Map<String, Object?> args) async {
    onCall('native:$method');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    await messenger.handlePlatformMessage(
      _nativeChannel.name,
      _nativeChannel.codec.encodeMethodCall(
        MethodCall(method, {'lifetime': _lifetime, 'generation': _generation, ...args}),
      ),
      (_) {},
    );
    await Future<void>.delayed(Duration.zero);
  }

  void uninstall() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, null);
  }
}

class _ObservedClient extends DshClient {
  _ObservedClient(super.carrier) : super.withCarrier(muxOptions: _muxOptions);

  var primarySnapshots = 0;
  var hostRequestWatches = 0;
  var approvalDeliveries = 0;

  @override
  Stream<DshEvent> watch(String sessionId, {WatchOptions options = const WatchOptions()}) {
    return super.watch(sessionId, options: options).map((event) {
      if (options.includeSyncEvents && event is SessionSnapshotEvent) primarySnapshots++;
      return event;
    });
  }

  @override
  Stream<HostEvent> watchHostRequests(String sessionId) {
    hostRequestWatches++;
    return super.watchHostRequests(sessionId).map((event) {
      if (event is ApprovalRequestedEvent && event.request.sessionId == sessionId) approvalDeliveries++;
      return event;
    });
  }
}

class _MetadataHttpCarrier extends DshHttpCarrier {
  _MetadataHttpCarrier(super.connection, this.inner);

  final DshHttpCarrier inner;

  @override
  String get kind => inner.kind;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) =>
      inner.call(endpoint, args, timeout: timeout);

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => inner.openLink(options);

  @override
  Future<void> close() async {
    try {
      await inner.close();
    } finally {
      connection.close();
    }
  }
}

class _WrappedCarrier extends DshCarrier {
  _WrappedCarrier(this.inner);
  @override
  DshTracer? get tracer => inner.tracer;

  final DshHttpCarrier inner;

  @override
  String get kind => inner.kind;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) =>
      inner.call(endpoint, args, timeout: timeout);

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => inner.openLink(options);

  @override
  Future<void> close() => inner.close();
}

class _LocalHost extends ActiveHostController {
  _LocalHost([this.host = HostRef.local]);

  final HostRef host;

  @override
  HostRef build() => host;

  @override
  Future<void> get ready async {}

  @override
  void select(HostRef host) => state = host;
}

class _SelectedSession extends CurrentSessionController {
  @override
  String? build() => 'S';

  int _revision = 0;

  @override
  int get selectionRevision => _revision;

  @override
  void select(String? sessionId) {
    _revision++;
    state = sessionId;
  }
}

typedef _Follow = ({FakeMuxSocket socket, String id, bool activation});

class _Harness {
  _Harness(
    this.host,
    this.client,
    this.channel,
    this.bridge,
    this.overrides,
    this.timeline,
    this.answers,
    this.prompts,
  );

  final FakeDsh host;
  final _ObservedClient client;
  final _NativeChannel channel;
  final NativeSessionBridge bridge;
  final List<Override> overrides;
  final List<String> timeline;
  final List<Map<String, Object?>> answers;
  final List<Map<String, Object?>> prompts;
  late final ProviderContainer container;
  final primaryFollows = <_Follow>[];
  final activationFollows = <_Follow>[];
  final otherEndpoints = <String>[];
  void Function()? leaveInteraction;

  ChatController get chat => container.read(chatProvider('S').notifier);
  ChatState get state => container.read(chatProvider('S'));

  static Future<_Harness> start({
    required _NativeChannel channel,
    required List<String> timeline,
    required bool supportsNativeSession,
    bool activate = false,
    Map<String, Object?>? initialSync,
    bool? nativeEnabled,
    bool? remoteEnabled,
    HostRef? activeHost,
    HostKind connectionKind = HostKind.local,
    bool isLocal = true,
    String? hostId,
    bool hasDsh = true,
    String? hostHeader,
    Uri Function(Uri base)? baseUriOverride,
    bool wrapCarrier = false,
  }) async {
    final host = await FakeDsh.start();
    _ObservedClient? openedClient;
    NativeSessionBridge? openedBridge;
    ProviderContainer? openedContainer;
    void Function()? leave;
    try {
      final connection = DshConnection(host.baseUri, hostHeader: hostHeader);
      await connection.login(FakeDsh.token);
      final inner = DshHttpCarrier(connection);
      final DshCarrier carrier;
      if (baseUriOverride != null) {
        final metadata = DshConnection(
          baseUriOverride(host.baseUri),
          hostHeader: hostHeader,
          cookie: connection.cookie,
        );
        carrier = _MetadataHttpCarrier(metadata, inner);
      } else if (wrapCarrier) {
        carrier = _WrappedCarrier(inner);
      } else {
        carrier = inner;
      }
      final client = openedClient = _ObservedClient(carrier);
      await client.mux.ready();
      final bridge = openedBridge = NativeSessionBridge(channel: _nativeChannel);
      final answers = <Map<String, Object?>>[];
      final prompts = <Map<String, Object?>>[];
      channel.syncResult = initialSync;
      host.handlers['session/projections'] = (_) => {'ok': true, 'value': _snapshot()['projections']};
      host.handlers['session/page'] = (_) => {
        'ok': true,
        'value': {'records': <Object?>[], 'hasMore': false},
      };
      host.handlers['session/prompt'] = (args) {
        prompts.add(Map<String, Object?>.from(args));
        return {'ok': true};
      };
      host.handlers[r'$events/result'] = (args) {
        answers.add(Map<String, Object?>.from(args));
        return {'ok': true};
      };
      final overrides = <Override>[
        activeHostProvider.overrideWith(() => _LocalHost(activeHost ?? HostRef.local)),
        currentSessionProvider.overrideWith(_SelectedSession.new),
        nativeSessionBridgeProvider.overrideWithValue(bridge),
        if (nativeEnabled != null) nativeSessionEnabledProvider.overrideWithValue(nativeEnabled),
        if (remoteEnabled != null) nativeRemoteSessionEnabledProvider.overrideWithValue(remoteEnabled),
      ];
      final hostConnection = HostConnection(
        client: client,
        isLocal: isLocal,
        kind: connectionKind,
        hostId: hostId,
        hasDsh: hasDsh,
        supportsNativeSession: supportsNativeSession,
      );
      final container = openedContainer = ProviderContainer(
        overrides: [...overrides, activeConnectionProvider.overrideWithValue(AsyncData(hostConnection))],
      );
      final harness = _Harness(host, client, channel, bridge, overrides, timeline, answers, prompts)
        ..container = container;
      host.onOpen = harness._onOpen;
      container.listen(chatProvider('S'), (_, _) {});
      if (activate) {
        host.indexHtml =
            '<script>globalThis["__DSH_BOOT__"] = ${jsonEncode({
              'rev': 'test',
              'entries': [],
              'release': {'version': '0.2.2-alpha.2'},
            })}</script>';
        leave = harness.chat.beginInteraction(() => true);
      }
      harness.leaveInteraction = leave;
      if (channel.deferFirstPublication) {
        await waitSync(() => channel.hasActiveRegistration, 'native registration');
      } else {
        final localEnabled = nativeEnabled ?? NativeSessionBridge.enabled;
        await harness.ready(native: supportsNativeSession && (localEnabled || (remoteEnabled ?? false)));
      }
      return harness;
    } catch (_) {
      leave?.call();
      openedContainer?.dispose();
      try {
        await Future<void>.delayed(const Duration(milliseconds: 20));
        await openedBridge?.dispose();
      } finally {
        try {
          await openedClient?.close();
        } finally {
          await host.close();
        }
      }
      rethrow;
    }
  }

  void _onOpen(FakeMuxSocket socket, String id, String endpoint, Map<String, Object?> payload) {
    timeline.add('dart:$endpoint');
    if (endpoint == 'session/follow') {
      final args = Map<String, Object?>.from(payload['args'] as Map);
      final rawRequest = args['request'];
      final request = rawRequest is Map ? Map<String, Object?>.from(rawRequest) : <String, Object?>{};
      final address = request['address'];
      final session = address is Map && address['sessionId'] is String ? address['sessionId'] as String : 'S';
      final follow = (socket: socket, id: id, activation: request['activate'] == true);
      (follow.activation ? activationFollows : primaryFollows).add(follow);
      socket.item(id, _snapshot(session: session));
      return;
    }
    otherEndpoints.add(endpoint);
    if (endpoint == 'session/control') {
      socket.item(id, {
        'type': 'baseline',
        'value': {'projections': <String, Object?>{}},
      });
    }
  }

  Future<void> ready({required bool native}) {
    if (native) {
      return waitSync(
        () =>
            state.controlReady &&
            ((channel.openCalls.length == 1 && channel.syncCalls.isNotEmpty) || client.primarySnapshots == 1),
        'native baseline or Dart fallback',
      );
    }
    return waitSync(() => state.controlReady && client.primarySnapshots == 1, 'Dart baseline');
  }

  Future<void> settle() async {
    await container.pump();
    await Future<void>.delayed(const Duration(milliseconds: 80));
    await container.pump();
  }

  Future<void> rebuild() async {
    final before = chat;
    container.invalidate(runPulseProvider('S'));
    await settle();
    expect(chat, same(before), reason: 'A dependency rebuild retains the ChatController');
  }

  Future<void> close() async {
    leaveInteraction?.call();
    container.dispose();
    try {
      await Future<void>.delayed(const Duration(milliseconds: 20));
      await bridge.dispose();
    } finally {
      try {
        await client.close();
      } finally {
        await host.close();
      }
    }
  }
}

Map<String, Object?> _turnStart() => {
  'type': 'event',
  'event': {
    'type': 'turn/start',
    'seq': 0,
    'time': 1792700000000,
    'data': {'turn': 1},
  },
};

Map<String, Object?> _snapshot({bool isResync = false, String session = 'S'}) => {
  'type': 'snapshot',
  'header': {
    'version': 4,
    'id': session,
    'createdAt': 1792700000000,
    'cwd': '/probe',
    'isSeeded': false,
    'agentPreset': 'standard',
  },
  'cursor': 0,
  'records': [_turnStart()],
  'hasMore': false,
  'projections': {
    'asOfSeq': 0,
    'values': {
      'inbox': {'next-turn': <Object?>[], 'next-step': <Object?>[]},
    },
  },
  'assistantStream': {'revision': 0},
  if (isResync) 'isResync': true,
};

Map<String, Object?> _baselineSync({
  String session = 'S',
  List<Map<String, Object?>> draftItems = const [],
  int cursor = 0,
  List<Map<String, Object?>>? records,
}) {
  final snapshot = _snapshot(session: session, isResync: true);
  snapshot['cursor'] = cursor;
  if (records != null) snapshot['records'] = records;
  return {
    'baseline': true,
    'cursor': cursor,
    'events': <Object?>[],
    'snapshot': snapshot,
    'draft': {'durableCursor': cursor, 'items': draftItems, 'truncated': false},
  };
}

Map<String, Object?> _promptFirstBaseline() {
  final sync = _baselineSync(
    cursor: 2,
    records: [
      {'type': 'event', 'event': _userMessage()},
    ],
  );
  (sync['snapshot'] as Map)['hasMore'] = true;
  return sync;
}

Map<String, Object?> _incrementalSync({
  required List<Map<String, Object?>> events,
  required List<Map<String, Object?>> draftItems,
}) => {
  'baseline': false,
  'cursor': 2,
  'events': events,
  'snapshot': null,
  'draft': {'durableCursor': 2, 'items': draftItems, 'truncated': false},
};

Map<String, Object?> _draftOnlySync(List<Map<String, Object?>> draftItems) => {
  'baseline': false,
  'cursor': 0,
  'events': <Object?>[],
  'snapshot': null,
  'draft': {'durableCursor': 0, 'items': draftItems, 'truncated': false},
};

Map<String, Object?> _draftAssistant({String text = 'streaming answer'}) => {
  'type': 'assistant',
  'key': 'm1.1',
  'id': 'draft-attempt',
  'seq': null,
  'text': text,
  'reasoning': '',
  'streaming': true,
  'interrupted': false,
  'isFinalAnswer': false,
};

Map<String, Object?> _assistantMessage({String id = 'message-final'}) => {
  'type': 'assistant/message',
  'seq': 1,
  'time': 1792700000001,
  'data': {
    'turn': 1,
    'step': 1,
    'message': {
      'id': id,
      'role': 'assistant',
      'content': [
        {'type': 'text', 'text': 'durable answer'},
      ],
      'source': {'kind': 'model'},
    },
  },
};

Map<String, Object?> _turnEnd() => {
  'type': 'turn/end',
  'seq': 2,
  'time': 1792700000002,
  'data': {
    'turn': 1,
    'reason': {'kind': 'completed'},
  },
};

Map<String, Object?> _userMessage({int seq = 2, String text = 'earliest prompt'}) => {
  'type': 'user/message',
  'seq': seq,
  'time': 1792700000000 + seq,
  'data': {
    'id': 'user-$seq',
    'role': 'user',
    'source': {'kind': 'user', 'rpcId': 'request-$seq'},
    'content': [
      {'type': 'text', 'text': text},
    ],
  },
};

/// A `user/message` that carries [rpcId], the request id of `session/prompt`.
/// A [kind] other than `user` is injected context rather than a human line;
/// [source] adds producer fields such as `principal`.
Map<String, Object?> _echoEvent(
  int seq,
  String? rpcId, {
  String kind = 'user',
  Map<String, Object?> source = const {},
}) => {
  'type': 'user/message',
  'seq': seq,
  'time': 1792700000000 + seq,
  'data': {
    'id': 'echo-$seq',
    'role': 'user',
    'source': {'kind': kind, 'rpcId': ?rpcId, ...source},
    'content': [
      {'type': 'text', 'text': 'echo $seq'},
    ],
  },
};

/// An idle session whose newest durable event is `turn/end` at [cursor].
/// With [hasMore] the native window opens in the middle of the log.
Map<String, Object?> _idleBaseline({int cursor = 1, bool hasMore = false}) {
  final sync = _baselineSync(
    cursor: cursor,
    records: [
      if (!hasMore) {'type': 'event', 'event': _turnStart()['event']},
      {
        'type': 'event',
        'event': {..._turnEnd(), 'seq': cursor},
      },
    ],
  );
  (sync['snapshot'] as Map)['hasMore'] = hasMore;
  return sync;
}

Map<String, Object?> _layoutUser(int seq, {String kind = 'user', String text = 'question with attachments'}) => {
  'type': 'user/message',
  'seq': seq,
  'time': 1792700000000 + seq,
  'data': {
    'id': 'user-$seq',
    'role': 'user',
    'source': {'kind': kind, if (kind == 'user') 'rpcId': 'request-$seq'},
    'content': [
      {'type': 'text', 'text': text},
      if (kind == 'user') ...[
        {
          'type': 'image',
          'attachment': {'attachmentId': 'img-$seq', 'mediaType': 'image/png', 'bytes': 12},
        },
        {
          'type': 'file',
          'attachment': {'attachmentId': 'file-$seq', 'name': 'notes.txt', 'bytes': 34},
        },
      ],
    ],
  },
};

Map<String, Object?> _layoutAssistant(int seq) => {
  'type': 'assistant/message',
  'seq': seq,
  'time': 1792700000000 + seq,
  'data': {
    'turn': 1,
    'step': 1,
    'message': {
      'id': 'message-layout',
      'role': 'assistant',
      'content': [
        {'type': 'reasoning', 'text': 'private thought'},
        {'type': 'text', 'text': 'rendered answer'},
        {'type': 'tool-call', 'id': 'call-1', 'name': 'read_file', 'arguments': '{"path":"a.txt"}'},
        {'type': 'future-block', 'value': 1},
      ],
      'source': {'kind': 'model'},
    },
  },
};

/// seq 0 turn start, 1 injected context, 2 human prompt (text, image, file),
/// 3 assistant (reasoning, text, tool call, unknown), 4 turn end.
List<Map<String, Object?>> _layoutEvents() => [
  _turnStart()['event']! as Map<String, Object?>,
  _layoutUser(1, kind: 'runtime-context', text: 'injected context'),
  _layoutUser(2),
  _layoutAssistant(3),
  {..._turnEnd(), 'seq': 4, 'time': 1792700000004},
];

Map<String, Object?> _layoutRow(int seq, Object? parts) => {'seq': seq, 'parts': parts};

/// Optional side channel next to the raw events: one letter per original part.
List<Object?>? _layoutRows(String mode) => switch (mode) {
  'valid' => [_layoutRow(1, 't'), _layoutRow(2, 'tif'), _layoutRow(3, 'rtcx')],
  // The assistant row disagrees with its message; the human row still holds.
  'wrongOrder' => [_layoutRow(1, 't'), _layoutRow(2, 'tif'), _layoutRow(3, 'rtxc')],
  'malformed' => [_layoutRow(2, 7)],
  'unordered' => [_layoutRow(3, 'rtcx'), _layoutRow(2, 'tif')],
  _ => null,
};

bool _followActive(_Follow follow) =>
    !follow.socket.received.any((frame) => frame['type'] == 'cancel' && frame['streamId'] == follow.id);

void _expectNoDualTransport(_Harness h) {
  final dartActive = h.primaryFollows.any(_followActive);
  expect(
    h.channel.hasActiveRegistration && dartActive,
    isFalse,
    reason: 'Native and Dart primary follows must not coexist',
  );
}

void _expectDartOnly(_Harness h, _NativeChannel channel) {
  expect(channel.calls, isEmpty);
  expect(h.primaryFollows, hasLength(1));
  expect(h.client.primarySnapshots, 1);
  expect(h.state.usingNativeSession, isFalse);
  _expectNoDualTransport(h);
}

int _rpcCount(_Harness h, String method) => h.host.rpcCalls.where((call) => call['method'] == method).length;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late List<String> timeline;
  late _NativeChannel nativeChannel;

  setUp(() {
    timeline = [];
    nativeChannel = _NativeChannel(timeline.add)..install();
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    NativeSessionFallbackCircuit.reset();
    SharedPreferences.setMockInitialValues({});
  });

  tearDown(() {
    nativeChannel.uninstall();
    debugDefaultTargetPlatformOverride = null;
    NativeSessionFallbackCircuit.reset();
  });

  Future<void> scenario(
    Future<void> Function(_Harness) body, {
    bool supportsNativeSession = true,
    bool activate = false,
    Map<String, Object?>? initialSync,
    bool? nativeEnabled,
    bool? remoteEnabled,
    HostRef? activeHost,
    HostKind connectionKind = HostKind.local,
    bool isLocal = true,
    String? hostId,
    bool hasDsh = true,
    String? hostHeader,
    Uri Function(Uri base)? baseUriOverride,
    bool wrapCarrier = false,
  }) => HttpOverrides.runWithHttpOverrides(() async {
    final h = await _Harness.start(
      channel: nativeChannel,
      timeline: timeline,
      supportsNativeSession: supportsNativeSession,
      activate: activate,
      initialSync: initialSync,
      nativeEnabled: nativeEnabled,
      remoteEnabled: remoteEnabled,
      activeHost: activeHost,
      connectionKind: connectionKind,
      isLocal: isLocal,
      hostId: hostId,
      hasDsh: hasDsh,
      hostHeader: hostHeader,
      baseUriOverride: baseUriOverride,
      wrapCarrier: wrapCarrier,
    );
    try {
      await body(h);
    } finally {
      await h.close();
    }
  }, RealSyncHttp());

  test('local HTTP without a native engine keeps Dart follow and release discovery', () async {
    await scenario(
      (h) async {
        await waitSync(() => h.activationFollows.length == 1, 'Dart activation follow');
        expect(nativeChannel.calls, isEmpty);
        expect(h.primaryFollows, hasLength(1));
        expect(h.client.primarySnapshots, 1);
        expect(h.container.read(activeHostProvider), HostRef.local);
      },
      supportsNativeSession: false,
      activate: true,
    );
  });

  test('the build flag selects exactly one main follow for the local engine', () async {
    // Exercise the unoverridden provider with both build defaults.
    await scenario((h) async {
      final enabled = NativeSessionBridge.enabled;
      await h.ready(native: enabled);
      await h.settle();
      if (enabled) {
        expect(nativeChannel.openCalls, hasLength(1));
        expect(h.primaryFollows, isEmpty);
      } else {
        expect(nativeChannel.calls, isEmpty);
        expect(h.primaryFollows, hasLength(1));
        expect(h.client.primarySnapshots, 1);
      }
    });
  });

  for (final saved in <bool?>[null, false, true]) {
    test('local cold start selects one reader with saved preference $saved', () async {
      SharedPreferences.setMockInitialValues({'nativeSession.enabled': ?saved});
      final local = await loadNativeSessionEnabled();
      final remote = await loadNativeRemoteSessionEnabled();
      expect(local, saved ?? const bool.fromEnvironment('DSH_NATIVE_SESSION'));
      expect(remote, isFalse);
      await scenario(
        (h) async {
          expect(h.container.read(nativeSessionEnabledProvider), local);
          expect(h.container.read(nativeRemoteSessionEnabledProvider), isFalse);
          await h.ready(native: local);
          await h.settle();
          if (!local) {
            _expectDartOnly(h, nativeChannel);
            return;
          }
          expect(nativeChannel.openCalls, hasLength(1));
          expect(nativeChannel.syncCalls.single.arguments['baseline'], isTrue);
          expect(nativeChannel.hasActiveRegistration, isTrue);
          expect(h.primaryFollows, isEmpty);
          expect(h.state.usingNativeSession, isTrue);
          _expectNoDualTransport(h);
        },
        nativeEnabled: local,
        remoteEnabled: remote,
      );
    });
  }

  test('an SSH cold start does not inherit the local build default', () async {
    SharedPreferences.setMockInitialValues({'nativeSession.enabled': true});
    await scenario(
      (h) async {
        expect(h.container.read(nativeSessionEnabledProvider), isTrue);
        expect(h.container.read(nativeRemoteSessionEnabledProvider), isFalse);
        await h.ready(native: false);
        await h.settle();
        _expectDartOnly(h, nativeChannel);
      },
      activeHost: HostRef.ssh('ssh-a'),
      connectionKind: HostKind.ssh,
      isLocal: false,
      hostId: 'ssh-a',
      hostHeader: '127.0.0.1:2222',
      nativeEnabled: await loadNativeSessionEnabled(),
      remoteEnabled: await loadNativeRemoteSessionEnabled(),
    );
  });

  group('user native read switch', () {
    test('explicit off keeps the local engine on Dart in either build default', () async {
      await scenario((h) async {
        await h.ready(native: false);
        await h.settle();
        expect(nativeChannel.calls, isEmpty);
        expect(h.primaryFollows, hasLength(1));
        expect(h.client.primarySnapshots, 1);
        expect(h.container.read(activeHostProvider), HostRef.local);
        expect(h.state.usingNativeSession, isFalse);
        expect(h.state.copyWith(notice: 'probe').usingNativeSession, isFalse);
        _expectNoDualTransport(h);
      }, nativeEnabled: false);
    });

    test('explicit on opens exactly one native read for an eligible local engine', () async {
      await scenario(
        (h) async {
          await h.ready(native: true);
          await waitSync(() => h.activationFollows.length == 1, 'auxiliary activation follow');
          await h.settle();
          expect(nativeChannel.openCalls, hasLength(1));
          expect(nativeChannel.attachCalls, hasLength(1));
          expect(nativeChannel.syncCalls, hasLength(1));
          expect(nativeChannel.syncCalls.single.arguments['baseline'], isTrue);
          expect(nativeChannel.hasActiveRegistration, isTrue);
          expect(h.primaryFollows, isEmpty);
          expect(h.client.primarySnapshots, 0);
          expect(h.state.usingNativeSession, isTrue);
          expect(h.state.copyWith(notice: 'probe').usingNativeSession, isTrue);
          _expectNoDualTransport(h);
        },
        activate: true,
        nativeEnabled: true,
      );
    });

    test('explicit on still keeps an ineligible local connection on Dart', () async {
      await scenario(
        (h) async {
          await h.ready(native: false);
          await h.settle();
          expect(nativeChannel.calls, isEmpty);
          expect(h.primaryFollows, hasLength(1));
          expect(h.client.primarySnapshots, 1);
          expect(h.state.usingNativeSession, isFalse);
          _expectNoDualTransport(h);
        },
        supportsNativeSession: false,
        nativeEnabled: true,
      );
    });

    test('explicit on outside Android keeps Dart without touching native', () async {
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      await scenario((h) async {
        await h.ready(native: false);
        await h.settle();
        expect(nativeChannel.calls, isEmpty);
        expect(h.primaryFollows, hasLength(1));
        expect(h.client.primarySnapshots, 1);
        expect(h.state.usingNativeSession, isFalse);
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    group('host eligibility matrix', () {
      const remoteHosts = [
        (label: 'SSH', host: HostRef.ssh('ssh-a')),
        (label: 'paired computer', host: HostRef.computer('paired-a')),
        (label: 'this computer', host: HostRef.thisComputer),
        (label: 'relay', host: HostRef.relay('relay-a')),
      ];
      for (final entry in remoteHosts) {
        test('explicit on keeps ${entry.label} on Dart despite claimed native capability', () async {
          await scenario(
            (h) async {
              await h.ready(native: false);
              await h.settle();
              _expectDartOnly(h, nativeChannel);
              expect(h.container.read(activeHostProvider), entry.host);
            },
            activeHost: entry.host,
            connectionKind: entry.host.kind,
            isLocal: false,
            hostId: entry.host.id,
            hostHeader: 'forwarded.example:2222',
            nativeEnabled: true,
          );
        });
      }

      test('explicit on keeps an agents-only computer on Dart', () async {
        const host = HostRef.computer('agents-only');
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), host);
          },
          activeHost: host,
          connectionKind: host.kind,
          isLocal: false,
          hostId: host.id,
          hasDsh: false,
          hostHeader: 'forwarded.example:2222',
          nativeEnabled: true,
        );
      });

      test('a local host kind without local transport stays on Dart', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
          },
          connectionKind: HostKind.local,
          isLocal: false,
          nativeEnabled: true,
        );
      });

      test('a remote host kind cannot masquerade as a local transport', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
          },
          connectionKind: HostKind.ssh,
          isLocal: true,
          hostId: 'ssh-a',
          nativeEnabled: true,
        );
      });

      test('a stale remote active host keeps an eligible local connection on Dart', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), const HostRef.relay('stale'));
          },
          activeHost: const HostRef.relay('stale'),
          nativeEnabled: true,
        );
      });

      test('a stale remote connection under the local active host stays on Dart', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), HostRef.local);
          },
          connectionKind: HostKind.relay,
          isLocal: false,
          hostId: 'stale',
          nativeEnabled: true,
        );
      });

      test('a non-HTTP carrier keeps local native capability on Dart', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
          },
          wrapCarrier: true,
          nativeEnabled: true,
        );
      });

      for (final entry in [
        (label: 'agents only', hasDsh: false, id: null, header: null),
        (label: 'mismatched host id', hasDsh: true, id: 'remote', header: null),
        (label: 'forwarded Host', hasDsh: true, id: null, header: 'forwarded.example:2222'),
      ]) {
        test('claimed local engine stays on Dart with ${entry.label}', () async {
          await scenario(
            (h) async {
              await h.ready(native: false);
              _expectDartOnly(h, nativeChannel);
            },
            nativeEnabled: true,
            hasDsh: entry.hasDsh,
            hostId: entry.id,
            hostHeader: entry.header,
          );
        });
      }

      final disguisedUris = <({String label, Uri Function(Uri base) build})>[
        (label: 'another local port with a stale cookie', build: (base) => base.replace(port: base.port == 9 ? 10 : 9)),
        (label: 'non-local HTTPS authority', build: (base) => base.replace(scheme: 'https', host: 'other.example')),
        (label: 'loopback-looking DNS name', build: (base) => base.replace(host: '127.0.0.1.example')),
        (label: 'localhost-looking DNS name', build: (base) => base.replace(host: 'localhost.example')),
        (label: 'IPv6 loopback outside the approved set', build: (base) => Uri.parse('http://[::1]:${base.port}')),
      ];
      for (final entry in disguisedUris) {
        test('explicit on rejects ${entry.label}', () async {
          await scenario(
            (h) async {
              await h.ready(native: false);
              await h.settle();
              _expectDartOnly(h, nativeChannel);
            },
            baseUriOverride: entry.build,
            nativeEnabled: true,
          );
        });
      }

      test('explicit on rejects non-loopback HTTP despite local native capability', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
          },
          baseUriOverride: (base) => base.replace(host: 'engine.example'),
          nativeEnabled: true,
        );
      });

      test('explicit on preserves native eligibility for an HTTPS local carrier', () async {
        await scenario(
          (h) async {
            await h.ready(native: true);
            await h.settle();
            expect(nativeChannel.openCalls, hasLength(1));
            expect(nativeChannel.openCalls.single.arguments['host'], startsWith('https://127.0.0.1:'));
            expect(nativeChannel.hasActiveRegistration, isTrue);
            expect(h.primaryFollows, isEmpty);
            expect(h.client.primarySnapshots, 0);
            expect(h.state.usingNativeSession, isTrue);
            _expectNoDualTransport(h);
          },
          baseUriOverride: (base) => base.replace(scheme: 'https'),
          nativeEnabled: true,
        );
      });
    });

    group('remote native read eligibility', () {
      const remoteHosts = [
        (label: 'SSH', host: HostRef.ssh('ssh-a')),
        (label: 'paired computer', host: HostRef.computer('paired-a')),
      ];

      for (final entry in remoteHosts) {
        test('${entry.label} opens native only when remoteEnabled and identity match', () async {
          await scenario(
            (h) async {
              await h.ready(native: true);
              await h.settle();
              expect(h.container.read(activeHostProvider), entry.host);
              expect(nativeChannel.openCalls, hasLength(1));
              expect(nativeChannel.syncCalls, hasLength(1));
              final open = nativeChannel.openCalls.single;
              expect(open.arguments['hostHeader'], '127.0.0.1:2222');
              final connection = (h.client.carrier as DshHttpCarrier).connection;
              expect(connection.hostHeader, '127.0.0.1:2222');
              expect(connection.authority, '127.0.0.1:2222');
              expect(connection.cookie?.authority, '127.0.0.1:2222');
              expect(open.arguments['cookie'], connection.cookie?.header);
              expect(nativeChannel.hasActiveRegistration, isTrue);
              expect(h.primaryFollows, isEmpty);
              expect(h.client.primarySnapshots, 0);
              expect(h.state.usingNativeSession, isTrue);
              _expectNoDualTransport(h);
            },
            activeHost: entry.host,
            connectionKind: entry.host.kind,
            isLocal: false,
            hostId: entry.host.id,
            hostHeader: '127.0.0.1:2222',
            supportsNativeSession: true,
            nativeEnabled: false,
            remoteEnabled: true,
          );
        });

        test('${entry.label} stays on Dart when remoteEnabled is off and local is on', () async {
          await scenario(
            (h) async {
              await h.ready(native: false);
              await h.settle();
              _expectDartOnly(h, nativeChannel);
              expect(h.container.read(activeHostProvider), entry.host);
            },
            activeHost: entry.host,
            connectionKind: entry.host.kind,
            isLocal: false,
            hostId: entry.host.id,
            hostHeader: '127.0.0.1:2222',
            supportsNativeSession: true,
            nativeEnabled: true,
            remoteEnabled: false,
          );
        });
      }

      test('local engine stays on Dart when only remoteEnabled is on', () async {
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), HostRef.local);
          },
          supportsNativeSession: true,
          nativeEnabled: false,
          remoteEnabled: true,
        );
      });

      test('local engine stays native with remoteEnabled explicitly off', () async {
        await scenario(
          (h) async {
            await h.ready(native: true);
            await h.settle();
            expect(nativeChannel.openCalls, hasLength(1));
            expect(h.primaryFollows, isEmpty);
            expect(h.state.usingNativeSession, isTrue);
            _expectNoDualTransport(h);
          },
          supportsNativeSession: true,
          nativeEnabled: true,
          remoteEnabled: false,
        );
      });

      test('remote quiet changes wait for retirement and only matching calls restore live tokens', () async {
        const host = HostRef.ssh('ssh-a');
        await runZoned(
          () => scenario(
            (h) async {
              final foreground = h.container.read(appForegroundProvider.notifier);
              final call = h.container.read(callChatProvider.notifier);
              expect(h.state.running, isTrue);
              final gate = nativeChannel.closeGate = Completer<void>();
              try {
                foreground.set(false);
                call.set((host: host, sessionId: 'other'));
                await waitSync(() => nativeChannel.closeCalls.isNotEmpty, 'quiet close');
                expect(nativeChannel.openCalls, hasLength(1));
                expect(h.primaryFollows, isEmpty);
                expect(h.state.controlReady, isFalse);
              } finally {
                nativeChannel.closeGate = null;
                gate.complete();
              }
              Future<void> baseline(int n) => waitSync(
                () =>
                    nativeChannel.openCalls.length == n &&
                    nativeChannel.syncCalls.length == n &&
                    h.state.controlReady &&
                    h.state.usingNativeSession,
                'baseline $n',
              );
              await baseline(2);
              call.set((host: host, sessionId: 'S'));
              await baseline(3);
              await h.settle();
              expect(nativeChannel.openCalls, hasLength(3));
              call.set(null);
              await baseline(4);
              foreground.set(true);
              await baseline(5);
              expect(nativeChannel.openCalls.map((call) => call.arguments['quiet'] == true), [
                false,
                true,
                false,
                true,
                false,
              ]);
              expect(nativeChannel.closeCalls.map((call) => call.arguments['registration']), [1, 2, 3, 4]);
              expect(nativeChannel.registrationFor('S'), 5);
              expect(h.primaryFollows, isEmpty);
              _expectNoDualTransport(h);
            },
            activeHost: host,
            connectionKind: host.kind,
            isLocal: false,
            hostId: host.id,
            hostHeader: '127.0.0.1:2222',
            nativeEnabled: false,
            remoteEnabled: true,
          ),
          zoneSpecification: ZoneSpecification(
            createTimer: (self, parent, zone, duration, callback) => parent.createTimer(
              zone,
              duration == ChatController.quietAfter ? const Duration(milliseconds: 30) : duration,
              callback,
            ),
          ),
        );
      });

      test('a retained previous client cannot keep reading during a remote link rebuild', () async {
        const host = HostRef.computer('paired-a');
        await scenario(
          (h) async {
            final active = h.container.read(activeConnectionProvider);
            // Simulate the retained value Riverpod provides during a link rebuild.
            // ignore: invalid_use_of_internal_member
            final loading = const AsyncLoading<HostConnection?>().copyWithPrevious(active);
            h.container.updateOverrides([...h.overrides, activeConnectionProvider.overrideWithValue(loading)]);
            await waitSync(() => !nativeChannel.hasActiveRegistration, 'retire previous link');
            expect(h.state.controlReady, isFalse);
            expect(h.primaryFollows, isEmpty);
            h.container.updateOverrides([...h.overrides, activeConnectionProvider.overrideWithValue(active)]);
            await waitSync(() => nativeChannel.openCalls.length == 2 && h.state.controlReady, 'reconnected baseline');
            expect(h.state.usingNativeSession, isTrue);
            _expectNoDualTransport(h);
          },
          activeHost: host,
          connectionKind: host.kind,
          isLocal: false,
          hostId: host.id,
          hostHeader: '127.0.0.1:2222',
          nativeEnabled: false,
          remoteEnabled: true,
        );
      });

      test('wrong remote hostId stays on Dart', () async {
        const host = HostRef.ssh('ssh-a');
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
          },
          activeHost: host,
          connectionKind: host.kind,
          isLocal: false,
          hostId: 'ssh-b',
          hostHeader: '127.0.0.1:2222',
          supportsNativeSession: true,
          nativeEnabled: false,
          remoteEnabled: true,
        );
      });

      test('agents-only paired computer stays on Dart', () async {
        const host = HostRef.computer('agents-only');
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), host);
          },
          activeHost: host,
          connectionKind: host.kind,
          isLocal: false,
          hostId: host.id,
          hasDsh: false,
          hostHeader: '127.0.0.1:2222',
          supportsNativeSession: true,
          nativeEnabled: false,
          remoteEnabled: true,
        );
      });

      test('relay stays on Dart even with both flags on', () async {
        const host = HostRef.relay('relay-a');
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), host);
          },
          activeHost: host,
          connectionKind: host.kind,
          isLocal: false,
          hostId: host.id,
          hostHeader: '127.0.0.1:2222',
          supportsNativeSession: true,
          nativeEnabled: true,
          remoteEnabled: true,
        );
      });

      test('thisComputer stays on Dart even with both flags on', () async {
        const host = HostRef.thisComputer;
        await scenario(
          (h) async {
            await h.ready(native: false);
            await h.settle();
            _expectDartOnly(h, nativeChannel);
            expect(h.container.read(activeHostProvider), host);
          },
          activeHost: host,
          connectionKind: host.kind,
          isLocal: false,
          hostId: host.id,
          hostHeader: '127.0.0.1:2222',
          supportsNativeSession: true,
          nativeEnabled: true,
          remoteEnabled: true,
        );
      });

      for (final entry in remoteHosts) {
        test('${entry.label} without a forwarded Host stays on Dart', () async {
          await scenario(
            (h) async {
              await h.ready(native: false);
              await h.settle();
              _expectDartOnly(h, nativeChannel);
            },
            activeHost: entry.host,
            connectionKind: entry.host.kind,
            isLocal: false,
            hostId: entry.host.id,
            supportsNativeSession: true,
            nativeEnabled: false,
            remoteEnabled: true,
          );
        });

        test('${entry.label} with a non-loopback forwarded Host stays on Dart', () async {
          await scenario(
            (h) async {
              await h.ready(native: false);
              await h.settle();
              _expectDartOnly(h, nativeChannel);
            },
            activeHost: entry.host,
            connectionKind: entry.host.kind,
            isLocal: false,
            hostId: entry.host.id,
            hostHeader: 'forwarded.example:2222',
            supportsNativeSession: true,
            nativeEnabled: false,
            remoteEnabled: true,
          );
        });
      }
    });

    for (final baseline in [true, false]) {
      test('native assistant display follows the same accepted batch (baseline=$baseline)', () async {
        final sync = baseline
            ? _baselineSync(
                cursor: 2,
                records: [
                  _turnStart(),
                  {'type': 'event', 'event': _assistantMessage()},
                  {'type': 'event', 'event': _turnEnd()},
                ],
              )
            : _incrementalSync(events: [_assistantMessage(), _turnEnd()], draftItems: []);
        sync['assistantDisplay'] = [
          {'seq': 1, 'time': 1792700000001, 'screenLine': false, 'isFinalAnswer': true},
        ];
        await scenario(
          (h) async {
            if (!baseline) {
              nativeChannel.syncResult = sync;
              await nativeChannel.publish(cursor: 2);
            }
            await waitSync(() => h.state.items.whereType<AssistantChatItem>().isNotEmpty, 'durable assistant');
            final row = h.state.items.whereType<AssistantChatItem>().single;
            expect((row.key, row.text, row.isFinalAnswer), ('m1.1', 'durable answer', true));
            final event = h.chat.events.whereType<AssistantMessageEvent>().single;
            expect(event.display?.isFinalAnswer, isTrue);
            expect(event.data.containsKey('assistantDisplay'), isFalse);
            expect(h.state.usingNativeSession, isTrue);
            _expectNoDualTransport(h);
          },
          initialSync: baseline ? sync : null,
          nativeEnabled: true,
        );
      });
    }

    test('a child first identified by the snapshot returns to Dart without counting a transport failure', () async {
      final initial = _baselineSync(draftItems: [_draftAssistant(text: 'unrouted')]);
      final snapshot = initial['snapshot']! as Map;
      (snapshot['header'] as Map)['origin'] = 'subagent';
      await scenario(
        (h) async {
          await h.settle();
          expect(h.state.usingNativeSession, isFalse);
          expect(h.state.controlReady, isTrue);
          expect(nativeChannel.hasActiveRegistration, isFalse);
          expect(nativeChannel.closeCalls, hasLength(1));
          expect(h.primaryFollows, hasLength(1));
          expect(h.state.items.whereType<AssistantChatItem>(), isEmpty);
          expect(h.chat.isSubagentRecipient, isTrue);
          expect(h.chat.canSendInput, isFalse);
          expect(timeline.indexOf('native:close'), lessThan(timeline.indexOf('dart:session/follow')));
          NativeSessionFallbackCircuit.record('other-a');
          NativeSessionFallbackCircuit.record('other-b');
          expect(NativeSessionFallbackCircuit.open, isFalse);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: initial,
      );
    });

    test('live samples in a newly synced baseline survive its rate reset', () async {
      await scenario(
        (h) async {
          final pulse = h.container.read(runPulseProvider('S'));
          expect(pulse.hasNativeRateSample, isTrue);
          expect(h.state.controlReady, isTrue);
          expect(h.state.usingNativeSession, isTrue);
          _expectNoDualTransport(h);
        },
        initialSync: _baselineSync()
          ..['pulse'] = [
            {'attemptId': 'fresh', 'index': 0, 'time': DateTime.now().millisecondsSinceEpoch, 'units': 60},
          ],
        nativeEnabled: true,
      );
    });

    test('only current live samples reach the speed meter, with no Dart primary', () async {
      await scenario((h) async {
        final pulse = h.container.read(runPulseProvider('S'));
        expect(pulse.hasNativeRateSample, isFalse);
        nativeChannel.syncResult = _draftOnlySync([])
          ..['pulse'] = [
            {'attemptId': 'live', 'index': 0, 'time': DateTime.now().millisecondsSinceEpoch, 'units': 60},
          ];
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => pulse.hasNativeRateSample, 'native speed sample');
        expect(pulse.tokensPerSecond, closeTo(12, 0.01));
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => nativeChannel.syncCalls.length == 3, 'duplicate sample');
        expect(pulse.tokensPerSecond, lessThanOrEqualTo(12));
        expect(h.primaryFollows, isEmpty);
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('a host switch waits for delayed native close before the only Dart read', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        final gate = nativeChannel.closeGate = Completer<void>();
        final Future<bool> pendingResync;
        try {
          h.container.read(activeHostProvider.notifier).select(const HostRef.relay('remote'));
          await waitSync(() => nativeChannel.closeCalls.isNotEmpty, 'host switch native close');
          await h.settle();
          expect(h.primaryFollows, isEmpty);
          expect(h.client.primarySnapshots, 0);

          await h.rebuild();
          expect(h.primaryFollows, isEmpty);
          pendingResync = h.chat.resync();
          await h.settle();
          expect(h.primaryFollows, isEmpty, reason: 'Neither rebuild nor resync may overtake native close');
          expect(h.client.primarySnapshots, 0);
        } finally {
          gate.complete();
          nativeChannel.closeGate = null;
        }

        expect(await pendingResync.timeout(const Duration(seconds: 4)), isTrue);
        await waitSync(
          () => h.primaryFollows.length == 1 && h.client.primarySnapshots == 1 && h.state.controlReady,
          'one Dart read after host switch close',
        );
        await h.settle();
        expect(h.container.read(activeHostProvider), const HostRef.relay('remote'));
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, hasLength(1));
        expect(h.state.usingNativeSession, isFalse);
        expect(timeline.indexOf('native:close'), lessThan(timeline.indexOf('dart:session/follow')));
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('manual resync cannot overtake a delayed fallback close', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        final gate = nativeChannel.closeGate = Completer<void>();
        final Future<bool> pendingResync;
        try {
          // A rejected draft triggers Dart recovery while the old registration
          // is still live. A stopped event would already retire it on Android.
          nativeChannel.syncResult = _draftOnlySync([_draftAssistant(), _draftAssistant()]);
          await nativeChannel.publish(cursor: 0);
          await waitSync(() => nativeChannel.closeCalls.isNotEmpty, 'fallback native close');
          expect(nativeChannel.hasActiveRegistration, isTrue);
          await h.settle();
          expect(h.primaryFollows, isEmpty);

          pendingResync = h.chat.resync();
          await h.settle();
          expect(h.primaryFollows, isEmpty, reason: 'Manual resync must wait for fallback close');
          expect(h.client.primarySnapshots, 0);
        } finally {
          gate.complete();
          nativeChannel.closeGate = null;
        }

        expect(await pendingResync.timeout(const Duration(seconds: 4)), isTrue);
        await waitSync(
          () => h.primaryFollows.length == 1 && h.client.primarySnapshots == 1 && h.state.controlReady,
          'one Dart read after fallback close',
        );
        await h.settle();
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, hasLength(1));
        expect(h.state.usingNativeSession, isFalse);
        expect(timeline.indexOf('native:close'), lessThan(timeline.indexOf('dart:session/follow')));
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('switching hosts clears the native draft even while the new host is offline', () async {
      await scenario(
        (h) async {
          expect(h.state.items.whereType<AssistantChatItem>().single.text, 'streaming answer');
          expect(h.chat.header?.cwd, '/probe');
          h.container.updateOverrides([
            ...h.overrides,
            activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
          ]);
          h.container.read(activeHostProvider.notifier).select(const HostRef.relay('other'));
          expect(h.state.items, isEmpty);
          expect(h.chat.header, isNull);
          expect(h.chat.events, isEmpty);
          expect(h.state.controlReady, isFalse);
          await h.settle();
          expect(nativeChannel.hasActiveRegistration, isFalse);
          expect(nativeChannel.closeCalls, hasLength(1));
          expect(h.primaryFollows, isEmpty);
        },
        nativeEnabled: true,
        initialSync: _baselineSync(draftItems: [_draftAssistant()]),
      );
    });

    test('missing-session cleanup preserves a new selection of the same id', () async {
      await scenario((h) async {
        final selection = h.container.read(currentSessionProvider.notifier);
        final listener = h.container.listen(chatProvider('S'), (previous, next) {
          if (previous?.controlReady == true && next.syncing) {
            selection.select(null);
            selection.select('S');
          }
        });
        try {
          await nativeChannel.stop(reason: 'missing', code: 'session/not-found');
          await waitSync(() => selection.selectionRevision >= 2, 'new visit during native cleanup');
          await h.settle();
          expect(h.container.read(currentSessionProvider), 'S');
          expect(selection.selectionRevision, 2);
          expect(nativeChannel.hasActiveRegistration, isFalse);
        } finally {
          listener.close();
        }
      }, nativeEnabled: true);
    });

    test('a lost open reply is retired by attempt before the Dart fallback starts', () async {
      nativeChannel.deferFirstPublication = true;
      final gate = nativeChannel.openGate = Completer<void>();
      await scenario((h) async {
        try {
          final attempt = nativeChannel.openCalls.single.arguments['attempt'];
          expect(attempt, isPositive);
          await waitSync(() => h.primaryFollows.isNotEmpty && h.state.controlReady, 'fallback after lost open');
          expect(nativeChannel.callsNamed('abandon').single.arguments['attempt'], attempt);
          expect(nativeChannel.hasActiveRegistration, isFalse);
          expect(timeline.indexOf('native:abandon'), lessThan(timeline.indexOf('dart:session/follow')));
        } finally {
          gate.complete();
          nativeChannel.openGate = null;
        }
        await h.settle();
        expect(h.primaryFollows, hasLength(1));
        expect(h.state.usingNativeSession, isFalse);
        expect(h.state.controlReady, isTrue);
      }, nativeEnabled: true);
    });

    test('unconfirmed native cleanup blocks the Dart follow until resync can retire the old holder', () async {
      await scenario((h) async {
        final attempt = nativeChannel.openCalls.single.arguments['attempt'];
        nativeChannel.rejectCleanup = true;
        nativeChannel.syncResult = _draftOnlySync([_draftAssistant(), _draftAssistant()]);
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => h.state.streamLost, 'failed cancellation reported');
        expect(nativeChannel.hasActiveRegistration, isTrue);
        expect(nativeChannel.closeCalls, hasLength(2));
        expect(h.primaryFollows, isEmpty);
        expect(h.state.controlReady, isFalse);
        nativeChannel.rejectCleanup = false;
        expect(await h.chat.resync(), isTrue);
        await h.settle();
        expect(nativeChannel.callsNamed('abandon').map((call) => call.arguments['attempt']), everyElement(attempt));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, hasLength(1));
        expect(h.state.controlReady, isTrue);
        expect(h.state.usingNativeSession, isFalse);
      }, nativeEnabled: true);
    });

    Map<String, Object?> tailWithHistory() {
      final sync = _baselineSync(
        cursor: 2,
        records: [
          {'type': 'event', 'event': _turnEnd()},
        ],
      );
      (sync['snapshot'] as Map)['hasMore'] = true;
      return sync;
    }

    test('native first baseline allows paging and resync preserves the loaded prefix', () async {
      await scenario(
        (h) async {
          expect(h.state.hasMoreHistory, isTrue);
          expect(h.state.items.whereType<AssistantChatItem>(), isEmpty);
          final gate = nativeChannel.historyGate = Completer<void>();
          final loading = h.chat.loadOlder();
          try {
            await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'native page');
            expect(h.state.loadingOlder, isTrue);
            await h.chat.loadOlder();
            final args = nativeChannel.callsNamed('history').single.arguments as Map;
            expect(args['registration'], nativeChannel.registrationFor('S'));
            expect(args['beforeSeq'], 2);
            expect(args['throughSeq'], 2);
          } finally {
            gate.complete();
          }
          await loading;
          expect(h.state.loadingOlder, isFalse);
          expect(h.state.hasMoreHistory, isFalse);
          final item = h.state.items.whereType<AssistantChatItem>().single;
          expect((item.seq, item.text), (1, 'durable answer'));
          expect(await h.chat.resync(), isTrue);
          expect(h.state.hasMoreHistory, isFalse);
          expect(h.state.items.whereType<AssistantChatItem>().single.key, item.key);
          expect(h.primaryFollows, isEmpty);
        },
        nativeEnabled: true,
        initialSync: tailWithHistory(),
      );
    });

    test('oversized history loads once and resumes paging on the same live reader', () async {
      await scenario(
        (h) async {
          final registration = nativeChannel.registrationFor('S');
          nativeChannel.historyError = 'payload_too_large';
          final requests = <Map<String, Object?>>[];
          h.host.handlers['session/page'] = (args) {
            requests.add(Map<String, Object?>.from(args['request'] as Map));
            return {
              'ok': true,
              'value': {
                'records': [
                  {'type': 'event', 'event': _assistantMessage()},
                ],
                'hasMore': true,
              },
            };
          };
          await h.chat.loadOlder();
          expect(h.state.error, isNull);
          expect(h.state.loadingOlder, isFalse);
          expect(h.state.items.whereType<AssistantChatItem>().single.text, 'durable answer');
          expect(h.state.hasMoreHistory, isTrue);
          final request = requests.single;
          expect((request['beforeSeq'], request['throughSeq'], request['maxMessages']), (2, 2, 1));

          nativeChannel.historyError = null;
          nativeChannel.historyResult = {
            'events': [_turnStart()['event']],
          };
          await h.chat.loadOlder();
          expect(h.chat.events.map((event) => event.seq), [0, 1, 2]);
          expect(h.state.hasMoreHistory, isFalse);
          expect(h.state.usingNativeSession, isTrue);
          expect(nativeChannel.registrationFor('S'), registration);
          expect(requests, hasLength(1));
          expect(h.primaryFollows, isEmpty);
        },
        nativeEnabled: true,
        initialSync: tailWithHistory(),
      );
    });

    test('native history assistant display reaches the chat without changing the raw event', () async {
      await scenario(
        (h) async {
          nativeChannel.historyResult = {
            'events': [_turnStart()['event'], _assistantMessage(id: 'screen:message')],
            'assistantDisplay': [
              {'seq': 1, 'time': 1792700000999, 'screenLine': true, 'isFinalAnswer': true},
            ],
          };

          await h.chat.loadOlder();

          expect(h.state.loadingOlder, isFalse);
          expect(h.state.error, isNull);
          expect(h.state.hasMoreHistory, isFalse);
          final row = h.state.items.whereType<AssistantChatItem>().single;
          expect((row.seq, row.key, row.text), (1, 'm1.1', 'durable answer'));
          expect(row.time, DateTime.fromMillisecondsSinceEpoch(1792700000999));
          expect((row.screenLine, row.isFinalAnswer), (true, true));
          final event = h.chat.events.whereType<AssistantMessageEvent>().single;
          expect(event.display?.time, row.time);
          expect((event.display?.screenLine, event.display?.isFinalAnswer), (true, true));
          expect(event.data.containsKey('assistantDisplay'), isFalse);
          expect(h.state.usingNativeSession, isTrue);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: tailWithHistory(),
      );
    });

    for (final malformed in [false, true]) {
      test('native history assistant display falls back to the raw event (malformed=$malformed)', () async {
        await scenario(
          (h) async {
            nativeChannel.historyResult = {
              if (malformed)
                'assistantDisplay': [
                  {'seq': 1, 'time': 1792700000999, 'screenLine': false},
                ],
            };

            await h.chat.loadOlder();

            expect(h.state.loadingOlder, isFalse);
            expect(h.state.error, isNull);
            expect(h.state.hasMoreHistory, isFalse);
            final row = h.state.items.whereType<AssistantChatItem>().single;
            expect((row.seq, row.text), (1, 'durable answer'));
            expect(row.time, DateTime.fromMillisecondsSinceEpoch(1792700000001));
            expect((row.screenLine, row.isFinalAnswer), (false, false));
            final event = h.chat.events.whereType<AssistantMessageEvent>().single;
            expect(event.display, isNull);
            expect(event.data.containsKey('assistantDisplay'), isFalse);
            expect(h.state.usingNativeSession, isTrue);
            _expectNoDualTransport(h);
          },
          nativeEnabled: true,
          initialSync: tailWithHistory(),
        );
      });
    }

    test('an old page cannot populate a replacement native registration', () async {
      await scenario(
        (h) async {
          final gate = nativeChannel.historyGate = Completer<void>();
          final loading = h.chat.loadOlder();
          try {
            await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'native page');
            expect(await h.chat.resync(), isTrue);
          } finally {
            gate.complete();
          }
          await loading;
          expect(h.state.loadingOlder, isFalse);
          expect(h.state.hasMoreHistory, isTrue);
          expect(h.state.items.whereType<AssistantChatItem>(), isEmpty);
          expect(h.state.error, isNull);
          expect(h.state.controlReady, isTrue);
        },
        nativeEnabled: true,
        initialSync: tailWithHistory(),
      );
    });

    test('a malformed native page does not consume the cursor or replace the live reader', () async {
      await scenario(
        (h) async {
          for (final invalid in [
            {'registration': -1},
            {'generation': -1},
            {'session': 'other'},
            {'beforeSeq': 9},
            {
              'events': [_turnStart()['event']],
            },
            {'hasMore': true, 'events': <Object?>[]},
          ]) {
            nativeChannel.historyResult = invalid;
            await h.chat.loadOlder();
            expect(h.state.loadingOlder, isFalse);
            expect(h.state.hasMoreHistory, isTrue);
            expect(h.state.error, isNotNull);
            expect(h.state.controlReady, isTrue);
            h.chat.dismissError();
          }
          nativeChannel.historyResult = {};
          await h.chat.loadOlder();
          expect(h.state.hasMoreHistory, isFalse);
          expect(h.state.items.whereType<AssistantChatItem>().single.seq, 1);
          expect(nativeChannel.openCalls, hasLength(1));
          expect(h.primaryFollows, isEmpty);
        },
        nativeEnabled: true,
        initialSync: tailWithHistory(),
      );
    });

    group('native message layout', () {
      void expectLayoutRendered(_Harness h, String mode) {
        final events = h.chat.events.toList();
        final context = events.whereType<UserMessageEvent>().singleWhere((event) => !event.isHumanPrompt);
        final prompt = events.whereType<UserMessageEvent>().singleWhere((event) => event.isHumanPrompt);
        final reply = events.whereType<AssistantMessageEvent>().single;
        final promptGrouped = mode == 'valid' || mode == 'wrongOrder';
        final replyGrouped = mode == 'valid';

        // Only verified human and assistant rows carry the grouping.
        expect(context.displayParts, isNull);
        expect(prompt.displayParts, promptGrouped ? isNotNull : isNull);
        expect(reply.displayParts, replyGrouped ? isNotNull : isNull);
        if (promptGrouped) {
          final parts = prompt.displayParts!;
          expect(parts.text, 'question with attachments');
          expect(parts.images.single.attachmentId, 'img-2');
          expect(parts.files.single.name, 'notes.txt');
        }
        if (replyGrouped) {
          final parts = reply.displayParts!;
          expect((parts.text, parts.reasoning), ('rendered answer', 'private thought'));
          expect(parts.toolCalls.single.id, 'call-1');
          expect(parts.images, isEmpty);
          expect(parts.files, isEmpty);
        }

        // The original events stay whole, and the side channel never enters them.
        expect(prompt.message.parts.map((part) => part.runtimeType), [TextPart, ImagePart, FilePart]);
        expect(reply.message.parts.map((part) => part.runtimeType), [
          ReasoningPart,
          TextPart,
          ToolCallPart,
          UnknownPart,
        ]);
        expect((reply.turn, reply.step), (1, 1));
        for (final event in events) {
          expect(event.data.containsKey('messageLayout'), isFalse);
        }

        // The rows look the same whether the grouping was accepted or not.
        final items = h.state.items;
        final user = items.whereType<UserChatItem>().single;
        expect((user.key, user.seq, user.text), ('u2', 2, 'question with attachments'));
        expect(user.images.single.attachmentId, 'img-2');
        expect(user.files.single.name, 'notes.txt');
        final answer = items.whereType<AssistantChatItem>().single;
        expect((answer.key, answer.id, answer.seq), ('m1.1', 'a3', 3));
        expect((answer.text, answer.reasoning), ('rendered answer', 'private thought'));
        final tool = items.whereType<ToolChatItem>().single;
        expect((tool.callId, tool.name, tool.arguments), ('call-1', 'read_file', '{"path":"a.txt"}'));
        expect(items.map((item) => item.key), [user.key, answer.key, tool.key]);

        // A rejected layout is not a transport failure: native keeps reading.
        expect(h.state.error, isNull);
        expect(h.state.usingNativeSession, isTrue);
        expect(h.state.controlReady, isTrue);
        expect(h.primaryFollows, isEmpty);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.closeCalls, isEmpty);
        expect(nativeChannel.hasActiveRegistration, isTrue);
        expect(NativeSessionFallbackCircuit.open, isFalse);
        _expectNoDualTransport(h);
      }

      for (final source in ['baseline', 'incremental', 'history']) {
        for (final mode in ['valid', 'wrongOrder', 'malformed', 'unordered', 'absent']) {
          test('$source layout ($mode) groups verified messages and keeps every row', () async {
            final events = _layoutEvents();
            final rows = _layoutRows(mode);
            Map<String, Object?>? initial;
            if (source == 'baseline') {
              initial = _baselineSync(
                cursor: 4,
                records: [
                  for (final event in events) {'type': 'event', 'event': event},
                ],
              );
              if (rows != null) initial['messageLayout'] = rows;
            } else if (source == 'history') {
              initial = _baselineSync(
                cursor: 4,
                records: [
                  {'type': 'event', 'event': events.last},
                ],
              );
              (initial['snapshot'] as Map)['hasMore'] = true;
            }
            await scenario(
              (h) async {
                if (source == 'incremental') {
                  nativeChannel.syncResult = _incrementalSync(events: events.sublist(1), draftItems: [])
                    ..['messageLayout'] = rows;
                  await nativeChannel.publish(cursor: 4);
                  await waitSync(() => h.state.items.whereType<AssistantChatItem>().isNotEmpty, 'incremental rows');
                } else if (source == 'history') {
                  expect(h.state.items, isEmpty);
                  nativeChannel.historyResult = {
                    'events': events.sublist(0, 4),
                    'messageLayout': ?rows,
                    'hasMore': false,
                  };
                  await h.chat.loadOlder();
                  final lookup = nativeChannel.callsNamed('history').single.arguments as Map;
                  expect((lookup['beforeSeq'], lookup['throughSeq']), (4, 4));
                  expect(h.state.hasMoreHistory, isFalse);
                }
                await waitSync(() => h.state.items.whereType<AssistantChatItem>().isNotEmpty, 'rendered rows');
                expectLayoutRendered(h, mode);
              },
              nativeEnabled: true,
              initialSync: initial,
            );
          });
        }
      }

      test('a later batch without a layout leaves earlier grouped rows untouched', () async {
        final events = _layoutEvents();
        await scenario(
          (h) async {
            expectLayoutRendered(h, 'valid');
            final reply = h.chat.events.whereType<AssistantMessageEvent>().single;
            final grouped = reply.displayParts;
            expect(grouped, isNotNull);
            final followUp = _layoutUser(5, text: 'next question');
            nativeChannel.syncResult = _incrementalSync(events: [followUp], draftItems: []);
            await nativeChannel.publish(cursor: 5);
            await waitSync(() => h.state.items.whereType<UserChatItem>().length == 2, 'follow-up row');
            final next = h.chat.events.whereType<UserMessageEvent>().singleWhere((event) => event.seq == 5);
            expect(next.displayParts, isNull);
            expect(h.state.items.whereType<UserChatItem>().last.text, 'next question');
            expect(h.chat.events.whereType<AssistantMessageEvent>().single.displayParts, same(grouped));
            expect(h.state.usingNativeSession, isTrue);
            expect(nativeChannel.closeCalls, isEmpty);
            expect(h.primaryFollows, isEmpty);
          },
          nativeEnabled: true,
          initialSync: _baselineSync(
            cursor: 4,
            records: [
              for (final event in events) {'type': 'event', 'event': event},
            ],
          )..['messageLayout'] = _layoutRows('valid'),
        );
      });
    });

    test('a receipt scan cannot settle a pending send until the same page enters visible history', () async {
      await scenario(
        (h) async {
          final snapshot = h.chat.followSnapshot!;
          expect(await h.chat.send('same text'), isTrue);
          final id = h.state.pending.single.requestId;
          final echo = _userMessage(seq: 0, text: 'same text');
          (echo['data'] as Map)['source'] = {'kind': 'user', 'rpcId': id};
          nativeChannel.historyResult = {
            'events': [echo, _assistantMessage(id: 'screen:one')],
            'hasMore': false,
          };
          expect(h.chat.localPromptEcho(id), isNull);
          final gate = nativeChannel.historyGate = Completer<void>();
          final scan = h.chat.receiptHistory(snapshot, before: 2);
          try {
            await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'receipt page');
            nativeChannel.syncResult = _incrementalSync(
              events: [_userMessage(seq: 3, text: 'same text')],
              draftItems: [],
            );
            await nativeChannel.publish(cursor: 3);
            await waitSync(() => h.chat.events.last.seq == 3, 'live input during receipt scan');
          } finally {
            gate.complete();
            nativeChannel.historyGate = null;
          }
          final page = await scan;
          expect(page.events.whereType<AssistantMessageEvent>().single.message.id, 'screen:one');
          expect(h.chat.events.map((e) => e.seq), [2, 3]);
          expect(h.chat.localPromptEcho(id), isNull);
          expect(h.state.pending.single.requestId, id);
          expect(h.state.hasMoreHistory, isTrue);
          await h.chat.loadOlder();
          expect(h.chat.localPromptEcho(id)?.seq, 0);
          expect(h.state.pending, isEmpty);
          expect(h.state.hasMoreHistory, isFalse);
          final pages = nativeChannel.callsNamed('history').map((c) => c.arguments as Map).toList();
          expect(pages.map((args) => args['receiptLookup']), [true, null]);
          expect(pages.map((args) => args['throughSeq']), [2, 3]);
          expect(_rpcCount(h, 'session/page'), 0);
          expect(_rpcCount(h, 'session/prompt'), 1);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: tailWithHistory(),
      );
    });

    test('live command completion survives a mixed prepend, reader rekey and local fork lookup', () async {
      Map<String, Object?> command(int seq, String phase) => {
        'type': 'command/$phase',
        'seq': seq,
        'time': 1792700000000 + seq,
        'data': {
          'commandId': 'C',
          if (phase == 'run') 'name': 'probe' else ...{'kind': 'success', 'text': 'finished'},
        },
      };
      final initial = _baselineSync(
        cursor: 4,
        records: [
          {'type': 'event', 'event': _layoutUser(3)},
          {
            'type': 'event',
            'event': {..._assistantMessage(), 'seq': 4},
          },
        ],
      )..['messageLayout'] = [_layoutRow(3, 'tif'), _layoutRow(4, 't')];
      (initial['snapshot'] as Map)['hasMore'] = true;
      await scenario(
        (h) async {
          final reader = NativeChatProjection(trackAnchors: true);
          List<ChatRow> rows() => deriveRows(items: h.state.items, commands: h.state.commands, turns: h.state.turns);
          List<Map<String, Object>> visible() => reader.project(rows(), you: 'You', assistant: 'DSH').rows;
          final prompt = h.state.items.whereType<UserChatItem>().single;
          final anchor = visible().last['anchorId'];
          expect(anchor, isNotNull);
          expect(h.state.items.whereType<AssistantChatItem>().single.key, 'm1.1');

          nativeChannel.historyResult = {
            'events': [
              _turnStart()['event'],
              command(1, 'run'),
              {..._assistantMessage(id: 'older'), 'seq': 2},
            ],
            'messageLayout': [_layoutRow(2, 't')],
            'hasMore': false,
          };
          final gate = nativeChannel.historyGate = Completer<void>();
          final loading = h.chat.loadOlder();
          try {
            await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'scrollback in flight');
            nativeChannel.syncResult = _incrementalSync(
              events: [
                command(5, 'done'),
                {..._turnEnd(), 'seq': 6},
              ],
              draftItems: [],
            );
            await nativeChannel.publish(cursor: 6);
            await waitSync(() => h.chat.events.last.seq == 6, 'live result before its run');
            expect(h.state.commands, isEmpty);
          } finally {
            gate.complete();
            nativeChannel.historyGate = null;
          }
          await loading;
          final notice = rows().whereType<CommandNoticeRow>().single.notice;
          expect((notice.seq, notice.done, notice.text), (1, true, 'finished'));
          expect(h.state.items.whereType<AssistantChatItem>().map((r) => r.key), ['m1.1', 'a4']);
          final messages = visible();
          expect(messages.first['text'], messages.last['text']);
          expect(messages.first['anchorId'], isNot(anchor));
          expect(messages.last['anchorId'], anchor);
          expect(h.state.items.whereType<UserChatItem>().single.files.single.name, 'notes.txt');

          // The earlier page now covers this prompt. Forking uses the merged
          // log and must not enqueue another page or replay the command.
          h.host.handlers['session/fork'] = (args) {
            expect((args['request'] as Map)['atSeq'], 2);
            return {
              'ok': true,
              'value': {'sessionId': 'fork-S'},
            };
          };
          expect((await h.chat.forkBeforePrompt(prompt))?.sessionId, 'fork-S');
          expect(nativeChannel.callsNamed('history'), hasLength(1));
          expect(_rpcCount(h, 'session/page'), 0);
          expect(_rpcCount(h, 'commands/execute'), 0);
          expect(_rpcCount(h, 'session/fork'), 1);
          expect(h.state.usingNativeSession, isTrue);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: initial,
      );
    });

    Future<void> forkScenario(
      Future<void> Function(_Harness h, UserChatItem prompt, List<Map<String, Object?>> forks) body,
    ) => scenario(
      (h) async {
        final prompt = h.state.items.whereType<UserChatItem>().single;
        expect((prompt.seq, prompt.text), (2, 'earliest prompt'));
        expect(h.state.hasMoreHistory, isTrue);
        expect(h.state.usingNativeSession, isTrue);
        final forks = <Map<String, Object?>>[];
        h.host.handlers['session/fork'] = (args) {
          forks.add(Map<String, Object?>.from(args['request'] as Map));
          return {
            'ok': true,
            'value': {'sessionId': 'fork-S'},
          };
        };
        final pages = _rpcCount(h, 'session/page');
        await body(h, prompt, forks);
        expect(_rpcCount(h, 'session/page'), pages, reason: 'A native lookup must not also read the page via Dart');
      },
      nativeEnabled: true,
      initialSync: _promptFirstBaseline(),
    );

    test('a prompt opening the native window forks through one read-only native history call', () async {
      await forkScenario((h, prompt, forks) async {
        final items = h.state.items;
        expect(h.chat.events.map((event) => event.seq).toList(), [prompt.seq]);

        final outcome = await h.chat.forkBeforePrompt(prompt);

        expect(outcome?.sessionId, 'fork-S');
        final lookup = nativeChannel.callsNamed('history').single.arguments as Map;
        expect(lookup['session'], 'S');
        expect(lookup['registration'], nativeChannel.registrationFor('S'));
        expect(lookup['beforeSeq'], prompt.seq);
        expect(lookup['throughSeq'], prompt.seq);
        expect(lookup['lookupOnly'], isTrue);
        expect(forks, hasLength(1));
        expect(forks.single['sessionId'], 'S');
        expect(forks.single['atSeq'], 1);
        expect(_rpcCount(h, 'session/fork'), 1);
        // The lookup only finds the cut: the visible history stays put.
        expect(h.state.items, same(items));
        expect(h.state.items.whereType<AssistantChatItem>(), isEmpty);
        expect(h.chat.events.map((event) => event.seq).toList(), [prompt.seq]);
        expect(h.state.hasMoreHistory, isTrue);
        expect(h.state.loadingOlder, isFalse);
        expect(h.state.error, isNull);
        expect(h.state.usingNativeSession, isTrue);
        expect(h.primaryFollows, isEmpty);
        expect(nativeChannel.openCalls, hasLength(1));
        _expectNoDualTransport(h);
      });
    });

    test('a failed native fork lookup shows the error without forking or changing history', () async {
      await forkScenario((h, prompt, forks) async {
        final items = h.state.items;
        nativeChannel.historyError = 'history_unavailable';

        final outcome = await h.chat.forkBeforePrompt(prompt);

        expect(outcome, isNull);
        expect(forks, isEmpty);
        expect(_rpcCount(h, 'session/fork'), 0);
        final lookup = nativeChannel.callsNamed('history').single.arguments as Map;
        expect(lookup['beforeSeq'], prompt.seq);
        expect(lookup['throughSeq'], prompt.seq);
        expect(lookup['lookupOnly'], isTrue);
        expect(h.state.error, isNotNull);
        expect(h.state.items, same(items));
        expect(h.state.items.whereType<AssistantChatItem>(), isEmpty);
        expect(h.chat.events.map((event) => event.seq).toList(), [prompt.seq]);
        expect(h.state.hasMoreHistory, isTrue);
        expect(h.primaryFollows, isEmpty);
      });
    });

    test('an empty final page cannot supply the fork boundary or end the visible history', () async {
      await forkScenario((h, prompt, forks) async {
        nativeChannel.historyResult = {'events': [], 'hasMore': false};
        expect(await h.chat.forkBeforePrompt(prompt), isNull);
        expect(forks, isEmpty);
        expect(_rpcCount(h, 'session/fork'), 0);
        expect(h.state.hasMoreHistory, isTrue);
        expect(h.state.error, isNotNull);
        expect(h.chat.events.map((event) => event.seq), [prompt.seq]);
      });
    });

    test('a late native fork lookup after the host is gone writes no fork or error', () async {
      await forkScenario((h, prompt, forks) async {
        final gate = nativeChannel.historyGate = Completer<void>();
        final pending = h.chat.forkBeforePrompt(prompt);
        try {
          await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'native fork lookup');
          final lookup = nativeChannel.callsNamed('history').single.arguments as Map;
          expect(lookup['lookupOnly'], isTrue);
          expect(lookup['beforeSeq'], prompt.seq);
          expect(lookup['throughSeq'], prompt.seq);
          expect(forks, isEmpty);
          h.container.updateOverrides([
            ...h.overrides,
            activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
          ]);
          await h.settle();
          expect(h.chat.events.map((event) => event.seq).toList(), [prompt.seq]);
        } finally {
          gate.complete();
          nativeChannel.historyGate = null;
        }
        expect(await pending.timeout(const Duration(seconds: 4)), isNull);
        await h.settle();
        expect(forks, isEmpty);
        expect(_rpcCount(h, 'session/fork'), 0);
        expect(h.state.error, isNull);
        expect(h.state.items, hasLength(1));
        expect(h.state.items.single, isA<UserChatItem>().having((item) => item.seq, 'seq', prompt.seq));
        expect(h.chat.events.map((event) => event.seq).toList(), [prompt.seq]);
        expect(h.state.hasMoreHistory, isTrue);
      });
    });

    test('Dart mux reconnect before the native socket waits for publication on the same registration', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        nativeChannel.awaitingSnapshot = true;
        h.client.mux.reconnect();
        await waitSync(() => nativeChannel.syncCalls.length == 2, 'reconnect requested a native baseline');
        await h.settle();
        expect(h.state.controlReady, isFalse);
        expect(nativeChannel.syncCalls, hasLength(2), reason: 'do not poll while waiting for native');
        expect(nativeChannel.closeCalls, isEmpty);
        expect(h.primaryFollows, isEmpty);

        nativeChannel.awaitingSnapshot = false;
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => h.state.controlReady, 'native snapshot arrived');
        expect(nativeChannel.syncCalls, hasLength(3));
        expect(nativeChannel.syncCalls.last.arguments['baseline'], isTrue);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.closeCalls, isEmpty);
        expect(h.state.usingNativeSession, isTrue);
        expect(h.primaryFollows, isEmpty);
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('manual resync retires a native registration waiting for a replacement snapshot', () async {
      await scenario((h) async {
        await h.ready(native: true);
        final old = nativeChannel.registrationFor('S');
        nativeChannel.awaitingSnapshot = true;
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => !h.state.controlReady, 'suspend control pending the native snapshot');
        expect(nativeChannel.closeCalls, isEmpty);
        nativeChannel.awaitingSnapshot = false;
        expect(await h.chat.resync().timeout(const Duration(seconds: 2)), isTrue);
        expect(nativeChannel.closeCalls.single.arguments['registration'], old);
        expect(nativeChannel.registrationFor('S'), isNot(old));
        expect(h.state.controlReady, isTrue);
        expect(h.state.usingNativeSession, isTrue);
        expect(h.primaryFollows, isEmpty);
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('resync may replace a registration that has not published its first snapshot', () async {
      nativeChannel.deferFirstPublication = true;
      await scenario((h) async {
        final old = nativeChannel.registrationFor('S');
        expect(nativeChannel.syncCalls, isEmpty);
        nativeChannel.deferFirstPublication = false;
        expect(await h.chat.resync().timeout(const Duration(seconds: 2)), isTrue);
        expect(nativeChannel.registrationFor('S'), isNot(old));
        expect(nativeChannel.closeCalls.single.arguments['registration'], old);
        expect(nativeChannel.openCalls, hasLength(2));
        expect(nativeChannel.syncCalls.single.arguments['baseline'], isTrue);
        expect(h.state.usingNativeSession, isTrue);
        expect(h.primaryFollows, isEmpty);
      }, nativeEnabled: true);
    });

    test('reopening waits for a failed sync to finish closing its registration', () async {
      await scenario((h) async {
        final gate = nativeChannel.closeGate = Completer<void>();
        final old = nativeChannel.registrationFor('S');
        final Future<bool> resync;
        try {
          nativeChannel.rejectNextSync = true;
          await nativeChannel.publish(cursor: 0);
          await waitSync(() => nativeChannel.closeCalls.isNotEmpty, 'old registration closing');
          resync = h.chat.resync();
          await h.settle();
          expect(nativeChannel.registrationFor('S'), old);
          expect(nativeChannel.openCalls, hasLength(1));
          expect(h.primaryFollows, isEmpty);
        } finally {
          gate.complete();
          nativeChannel.closeGate = null;
        }
        expect(await resync.timeout(const Duration(seconds: 2)), isTrue);
        await h.settle();
        expect(nativeChannel.registrationFor('S'), isNot(old));
        expect(nativeChannel.openCalls, hasLength(2));
        expect(nativeChannel.closeCalls, hasLength(1));
        expect(h.state.usingNativeSession, isTrue);
        expect(h.primaryFollows, isEmpty);
      }, nativeEnabled: true);
    });

    test('a failed old tail cannot cancel the fresh baseline queued by a rebuild', () async {
      await scenario((h) async {
        final gate = nativeChannel.nextSyncGate = Completer<void>();
        nativeChannel.rejectNextSync = true;
        try {
          await nativeChannel.publish(cursor: 0);
          await waitSync(() => nativeChannel.nextSyncGate == null, 'blocked tail');
          await h.rebuild();
        } finally {
          gate.complete();
        }
        await waitSync(() => h.state.controlReady, 'baseline after delayed error');
        await h.settle();
        expect(h.primaryFollows, isEmpty);
        expect(nativeChannel.closeCalls, isEmpty);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.syncCalls.last.arguments['baseline'], isTrue);
        expect(h.state.usingNativeSession, isTrue);
      }, nativeEnabled: true);
    });

    test('a transient close failure retries only the retired registration before Dart fallback', () async {
      await scenario((h) async {
        final old = nativeChannel.registrationFor('S');
        nativeChannel.rejectNextClose = true;
        nativeChannel.syncResult = _draftOnlySync([_draftAssistant(), _draftAssistant()]);
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => h.primaryFollows.isNotEmpty && h.state.controlReady, 'Dart after close retry');
        expect(nativeChannel.closeCalls.map((call) => call.arguments['registration']), [old, old]);
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, hasLength(1));
        expect(timeline.lastIndexOf('native:close'), lessThan(timeline.indexOf('dart:session/follow')));
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    for (final opening in [false, true]) {
      test('resync replaces a blocked native ${opening ? 'baseline' : 'tail'} without waiting for its reply', () async {
        nativeChannel.deferFirstPublication = opening;
        await scenario((h) async {
          final old = nativeChannel.registrationFor('S');
          final gate = nativeChannel.nextSyncGate = Completer<void>();
          nativeChannel.deferFirstPublication = false;
          try {
            await nativeChannel.publish(cursor: 0);
            await waitSync(() => nativeChannel.nextSyncGate == null, 'blocked old sync');
            expect(nativeChannel.syncCalls.last.arguments['baseline'] == true, opening);
            expect(await h.chat.resync().timeout(const Duration(seconds: 2)), isTrue);
            expect(nativeChannel.registrationFor('S'), isNot(old));
            expect(nativeChannel.openCalls, hasLength(2));
            expect(nativeChannel.closeCalls, hasLength(1));
            expect(nativeChannel.closeCalls.single.arguments['registration'], old);
          } finally {
            gate.complete();
          }
          // The old MethodChannel reply now fails with stale_registration.
          await h.settle();
          nativeChannel.syncResult = _draftOnlySync([_draftAssistant(text: 'after resync')]);
          await nativeChannel.publish(cursor: 0);
          await waitSync(
            () => h.state.items.whereType<AssistantChatItem>().any((row) => row.text == 'after resync'),
            'replacement draft after late error',
          );
          expect(h.primaryFollows, isEmpty);
          expect(h.state.controlReady, isTrue);
          expect(h.state.usingNativeSession, isTrue);
          expect(nativeChannel.openCalls, hasLength(2));
        }, nativeEnabled: true);
      });
    }

    test('a delayed stop cannot retire a replacement opened by manual resync', () async {
      await scenario((h) async {
        final previous = nativeChannel.registrationFor('S');
        final gate = nativeChannel.closeGate = Completer<void>();
        try {
          await nativeChannel.stop(reason: 'missing', code: 'session/not-found');
          await waitSync(() => nativeChannel.closeCalls.isNotEmpty, 'old registration closing');
          expect(await h.chat.resync(), isTrue);
          expect(nativeChannel.registrationFor('S'), isNot(previous));
        } finally {
          gate.complete();
          nativeChannel.closeGate = null;
        }
        await h.settle();
        expect(h.container.read(currentSessionProvider), 'S');
        expect(h.state.controlReady, isTrue);
        expect(nativeChannel.hasActiveRegistration, isTrue);
        expect(nativeChannel.openCalls, hasLength(2));
        expect(h.primaryFollows, isEmpty);
        nativeChannel.syncResult = _draftOnlySync([_draftAssistant(text: 'new registration')]);
        await nativeChannel.publish(cursor: 0);
        await waitSync(
          () => h.state.items.whereType<AssistantChatItem>().any((row) => row.text == 'new registration'),
          'new registration still delivers drafts',
        );
      }, nativeEnabled: true);
    });

    test('explicit on closes native before the one Dart fallback on REFUSED', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        expect(h.state.usingNativeSession, isTrue);
        await nativeChannel.stop(reason: 'REFUSED');
        await waitSync(
          () => h.primaryFollows.length == 1 && h.client.primarySnapshots == 1 && h.state.controlReady,
          'Dart primary fallback',
        );
        await h.settle();
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.closeCalls, hasLength(1));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, hasLength(1));
        expect(h.client.primarySnapshots, 1);
        expect(h.state.usingNativeSession, isFalse);
        final closeAt = timeline.indexOf('native:close');
        final followAt = timeline.indexOf('dart:session/follow');
        expect(closeAt, greaterThanOrEqualTo(0));
        expect(followAt, greaterThan(closeAt));
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });
  });

  group('native send echo reconciliation', () {
    const principal = {
      'principal': {'kind': 'plugin'},
    };

    String promptId(Map<String, Object?> call) => (call['request'] as Map)['requestId'] as String;

    List<String> pendingIds(_Harness h) => [for (final prompt in h.state.pending) prompt.requestId];

    /// Publishes [events] as one native increment, the way the Kotlin reader
    /// would, and waits until the chat folded them and published its state.
    Future<void> deliver(_Harness h, List<Map<String, Object?>> events) async {
      final last = events.last['seq'] as int;
      nativeChannel.syncResult = _incrementalSync(events: events, draftItems: []);
      await nativeChannel.publish(cursor: last);
      await waitSync(() => h.chat.events.last.seq == last, 'native increment through seq $last');
      await h.settle();
    }

    /// Native stays the only reader: the send, its echo and any history page
    /// never open a Dart follow or a second registration.
    void expectNativeOnly(_Harness h) {
      expect(h.state.usingNativeSession, isTrue);
      expect(nativeChannel.openCalls, hasLength(1));
      expect(nativeChannel.closeCalls, isEmpty);
      expect(h.primaryFollows, isEmpty);
      expect(h.client.primarySnapshots, 0);
      _expectNoDualTransport(h);
    }

    test('one prompt is sent once and its human echo arrives as a native increment', () async {
      await scenario(
        (h) async {
          expect(h.state.pending, isEmpty);
          expect(await h.chat.send('hello native'), isTrue);
          expect(_rpcCount(h, 'session/prompt'), 1);
          final request = h.prompts.single['request'] as Map;
          final id = request['requestId'] as String;
          expect(request['sessionId'], 'S');
          expect(request['content'], [
            {'type': 'text', 'text': 'hello native'},
          ]);
          expect(pendingIds(h), [id]);
          expect(h.state.pending.single.text, 'hello native');
          expect(h.state.pending.single.failed, isFalse);
          expect(h.chat.localPromptEcho(id), isNull);

          await deliver(h, [_echoEvent(2, id)]);

          expect(h.state.pending, isEmpty);
          final row = h.state.items.whereType<UserChatItem>().single;
          expect((row.seq, row.requestId), (2, id));
          expect(h.chat.localPromptEcho(id)?.seq, 2);
          expect(_rpcCount(h, 'session/prompt'), 1, reason: 'The echo must not trigger another send');
          expectNativeOnly(h);
        },
        nativeEnabled: true,
        initialSync: _idleBaseline(),
      );
    });

    test('synthetic, id-less and other-id messages never clear a pending prompt', () async {
      await scenario(
        (h) async {
          expect(await h.chat.send('first'), isTrue);
          expect(await h.chat.send('second'), isTrue);
          expect(_rpcCount(h, 'session/prompt'), 2);
          final [a, b] = [for (final call in h.prompts) promptId(call)];
          expect(a, isNot(b));
          expect(pendingIds(h), [a, b]);

          await deliver(h, [
            _echoEvent(2, 'someone-else'),
            _echoEvent(3, a, kind: 'runtime-context'),
            _echoEvent(4, a, kind: 'skill-catalog'),
            _echoEvent(5, b, kind: 'user-question-reply'),
            _echoEvent(6, null),
            _echoEvent(7, '${a}0'),
          ]);
          expect(pendingIds(h), [a, b], reason: 'None of these is the human echo of either prompt');
          expect(h.chat.localPromptEcho(a), isNull);
          expect(h.chat.localPromptEcho(b), isNull);
          expect(h.chat.localPromptEcho('someone-else')?.seq, 2);

          await deliver(h, [_echoEvent(8, b)]);
          expect(pendingIds(h), [a], reason: 'Only the echoed prompt leaves');
          expect(h.chat.localPromptEcho(b)?.seq, 8);
          expect(h.chat.localPromptEcho(a), isNull);

          await deliver(h, [_echoEvent(9, a)]);
          expect(h.state.pending, isEmpty);
          expect(h.chat.localPromptEcho(a)?.seq, 9);
          expect(_rpcCount(h, 'session/prompt'), 2);
          expectNativeOnly(h);
        },
        nativeEnabled: true,
        initialSync: _idleBaseline(),
      );
    });

    test('an echo that beats the prompt reply clears the bubble without a second send', () async {
      await scenario(
        (h) async {
          final received = Completer<String>();
          final release = Completer<void>();
          h.host.beforeRpc = (endpoint, args) async {
            if (endpoint != 'session/prompt' || received.isCompleted) return;
            received.complete((args['request'] as Map)['requestId'] as String);
            await release.future;
          };
          final send = h.chat.send('raced prompt');
          try {
            final id = await received.future.timeout(const Duration(seconds: 4));
            expect(pendingIds(h), [id]);

            await deliver(h, [_echoEvent(2, id)]);
            expect(h.state.pending, isEmpty);
            expect(h.chat.localPromptEcho(id)?.seq, 2);
            expect(_rpcCount(h, 'session/prompt'), 1);
          } finally {
            if (!release.isCompleted) release.complete();
          }
          expect(await send.timeout(const Duration(seconds: 4)), isTrue);
          await h.settle();
          expect(h.state.pending, isEmpty);
          expect(h.state.error, isNull);
          expect(_rpcCount(h, 'session/prompt'), 1, reason: 'The accepted prompt is never replayed');
          expectNativeOnly(h);
        },
        nativeEnabled: true,
        initialSync: _idleBaseline(),
      );
    });

    test('a history prepend clears a pending prompt only for its own human echo', () async {
      await scenario(
        (h) async {
          expect(h.state.hasMoreHistory, isTrue);
          expect(await h.chat.send('older echo'), isTrue);
          final id = promptId(h.prompts.single);
          expect(pendingIds(h), [id]);
          expect(h.chat.localPromptEcho(id), isNull);

          nativeChannel.historyResult = {
            'events': [_echoEvent(2, 'someone-else'), _echoEvent(3, id, kind: 'runtime-context')],
            'hasMore': true,
          };
          await h.chat.loadOlder();
          expect(h.state.error, isNull);
          expect(h.state.hasMoreHistory, isTrue);
          expect(pendingIds(h), [id], reason: 'A synthetic copy and another id are not this prompt\'s echo');
          expect(h.chat.localPromptEcho(id), isNull);
          expect(h.chat.localPromptEcho('someone-else')?.seq, 2);
          final first = nativeChannel.callsNamed('history').single.arguments as Map;
          expect((first['beforeSeq'], first['throughSeq']), (4, 4));

          nativeChannel.historyResult = {
            'events': [_turnStart()['event'], _echoEvent(1, id)],
            'hasMore': false,
          };
          await h.chat.loadOlder();
          expect(h.state.error, isNull);
          expect(h.state.hasMoreHistory, isFalse);
          expect(h.state.pending, isEmpty);
          expect(h.chat.localPromptEcho(id)?.seq, 1);
          final rows = h.state.items.whereType<UserChatItem>().where((row) => row.requestId == id);
          expect(rows.map((row) => row.seq), [1]);
          final second = nativeChannel.callsNamed('history').last.arguments as Map;
          expect((second['beforeSeq'], second['throughSeq']), (2, 4));

          expect(nativeChannel.callsNamed('history'), hasLength(2));
          expect(_rpcCount(h, 'session/page'), 0, reason: 'Native pages must not also be read through Dart');
          expect(_rpcCount(h, 'session/prompt'), 1);
          expectNativeOnly(h);
        },
        nativeEnabled: true,
        initialSync: _idleBaseline(cursor: 4, hasMore: true),
      );
    });

    test('a principal-bearing source is never this device\'s prompt echo', () async {
      await scenario(
        (h) async {
          expect(await h.chat.send('mine'), isTrue);
          final id = promptId(h.prompts.single);
          // Ask first so the lookup already exists when the new events arrive.
          expect(h.chat.localPromptEcho('delegated'), isNull);
          expect(h.chat.localPromptEcho('shared'), isNull);

          await deliver(h, [
            _echoEvent(5, 'delegated', source: principal),
            _echoEvent(6, 'shared', source: principal),
            _echoEvent(7, 'shared'),
          ]);
          final delegated = h.chat.events.whereType<UserMessageEvent>().singleWhere(
            (event) => event.requestId == 'delegated',
          );
          expect(delegated.isHumanPrompt, isTrue);
          expect(delegated.message.source.raw, contains('principal'));
          expect(h.chat.localPromptEcho('delegated'), isNull, reason: 'A principal source is excluded');
          expect(h.chat.localPromptEcho('shared')?.seq, 7, reason: 'The earliest source without a principal wins');
          expect(pendingIds(h), [id], reason: 'Other ids leave our pending prompt alone');

          // The prepend path rebuilds the lookup over the merged log.
          nativeChannel.historyResult = {
            'events': [_echoEvent(2, 'older', source: principal), _echoEvent(3, 'older')],
            'hasMore': false,
          };
          expect(h.chat.localPromptEcho('older'), isNull);
          await h.chat.loadOlder();
          expect(h.state.error, isNull);
          expect(h.chat.localPromptEcho('older')?.seq, 3);
          expect(h.chat.localPromptEcho('delegated'), isNull);
          expect(pendingIds(h), [id]);

          await deliver(h, [_echoEvent(8, id)]);
          expect(h.state.pending, isEmpty);
          expect(h.chat.localPromptEcho(id)?.seq, 8);
          expect(_rpcCount(h, 'session/prompt'), 1);
          expectNativeOnly(h);
        },
        nativeEnabled: true,
        initialSync: _idleBaseline(cursor: 4, hasMore: true),
      );
    });
  });

  group('native companion receipt history', () {
    // A companion receipt scan reads pages older than its own follow snapshot.
    // It is a read-only view: the visible log, scrollback and transport stay as they were.
    Map<String, Object?> tail() {
      final sync = _baselineSync(
        cursor: 4,
        records: [
          {'type': 'event', 'event': _userMessage(seq: 3, text: 'tail prompt')},
          {
            'type': 'event',
            'event': {..._assistantMessage(id: 'tail-answer'), 'seq': 4},
          },
        ],
      );
      (sync['snapshot'] as Map)['hasMore'] = true;
      return sync;
    }

    Map<String, Object?> olderPage({bool hasMore = true}) => {
      'events': [
        _userMessage(seq: 1, text: 'older prompt'),
        {..._assistantMessage(id: 'older-answer'), 'seq': 2},
      ],
      'hasMore': hasMore,
    };

    List<Map> historyArgs() => [for (final call in nativeChannel.callsNamed('history')) call.arguments as Map];

    List<int> seqs(Iterable<SessionLogEvent> events) => [for (final event in events) event.seq];

    /// What the person can see: loaded events, rendered rows and whether scrollback goes on.
    String visible(_Harness h) => jsonEncode({
      'seqs': seqs(h.chat.events),
      'keys': [for (final item in h.state.items) item.key],
      'more': h.state.hasMoreHistory,
    });

    Future<Object?> failure(Future<Object?> operation) =>
        operation.then<Object?>((_) => null, onError: (Object error) => error);

    test('a receipt page reads native history read-only at the snapshot cursor', () async {
      await scenario(
        (h) async {
          final snapshot = h.chat.followSnapshot!;
          expect(snapshot.cursor, 4);
          expect(seqs(h.chat.events), [3, 4]);
          expect(h.state.hasMoreHistory, isTrue);
          final before = visible(h);
          nativeChannel.historyResult = olderPage();

          final page = await h.chat.receiptHistory(snapshot, before: 3);

          expect(seqs(page.events), [1, 2]);
          expect(page.hasMore, isTrue);
          expect(page.events.whereType<UserMessageEvent>().single.message.text, 'older prompt');
          final args = historyArgs().single;
          expect(args['registration'], nativeChannel.registrationFor('S'));
          expect((args['beforeSeq'], args['throughSeq']), (3, 4));
          expect(args['receiptLookup'], isTrue);
          expect(args.containsKey('lookupOnly'), isFalse, reason: 'A receipt scan is not a prompt lookup');
          expect(visible(h), before, reason: 'The scan must not extend what the person sees');
          expect(h.state.loadingOlder, isFalse);
          expect(h.state.error, isNull);
          expect(_rpcCount(h, 'session/page'), 0, reason: 'Native pages must not also be read through Dart');
          expect(nativeChannel.openCalls, hasLength(1));
          expect(nativeChannel.closeCalls, isEmpty);
          expect(h.primaryFollows, isEmpty);
          expect(h.state.usingNativeSession, isTrue);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: tail(),
      );
    });

    test('later receipt pages keep the snapshot cursor while live events advance', () async {
      await scenario(
        (h) async {
          final snapshot = h.chat.followSnapshot!;
          nativeChannel.historyResult = olderPage();
          await h.chat.receiptHistory(snapshot, before: 3);

          nativeChannel.syncResult = _incrementalSync(
            events: [_userMessage(seq: 5, text: 'live prompt')],
            draftItems: [],
          );
          await nativeChannel.publish(cursor: 5);
          // The log advances before ChatController publishes its next UI state.
          // Compare the visible rows only after the new prompt has reached both.
          await waitSync(
            () => h.state.items.whereType<UserChatItem>().any((item) => item.seq == 5),
            'live prompt visible between receipt pages',
          );
          expect(h.chat.followSnapshot, same(snapshot), reason: 'A live event does not replace the snapshot');
          final live = visible(h);

          nativeChannel.historyResult = {
            'events': [_turnStart()['event']],
            'hasMore': false,
          };
          final last = await h.chat.receiptHistory(snapshot, before: 1);

          expect(seqs(last.events), [0]);
          expect(last.hasMore, isFalse);
          final pages = historyArgs();
          expect(pages.map((args) => args['beforeSeq']), [3, 1]);
          expect(pages.map((args) => args['throughSeq']), [4, 4], reason: 'Both pages stop at the snapshot cursor');
          expect(pages.map((args) => args['receiptLookup']), [true, true]);
          expect(pages.any((args) => args.containsKey('lookupOnly')), isFalse);
          expect(seqs(h.chat.events), [3, 4, 5]);
          expect(visible(h), live);
          expect(h.state.hasMoreHistory, isTrue, reason: 'Scrollback still owns the real history cursor');
          expect(_rpcCount(h, 'session/page'), 0);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: tail(),
      );
    });

    test('a snapshot replaced during a scan rejects the page and the old snapshot', () async {
      await scenario(
        (h) async {
          final snapshot = h.chat.followSnapshot!;
          final before = visible(h);
          nativeChannel.historyResult = olderPage();
          final gate = nativeChannel.historyGate = Completer<void>();
          final scan = failure(h.chat.receiptHistory(snapshot, before: 3));
          try {
            await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'receipt page in flight');
            expect(await h.chat.resync(), isTrue);
          } finally {
            gate.complete();
            nativeChannel.historyGate = null;
          }
          expect(await scan.timeout(const Duration(seconds: 4)), isA<StateError>());
          final fresh = h.chat.followSnapshot!;
          expect(fresh, isNot(same(snapshot)));
          expect(historyArgs(), hasLength(1));

          await expectLater(h.chat.receiptHistory(snapshot, before: 3), throwsA(isA<StateError>()));
          expect(historyArgs(), hasLength(1), reason: 'A stale snapshot never reaches native again');

          final page = await h.chat.receiptHistory(fresh, before: 3);
          expect(seqs(page.events), [1, 2]);
          final pages = historyArgs();
          expect(pages, hasLength(2));
          expect(pages.last['registration'], nativeChannel.registrationFor('S'));
          expect(pages.last['registration'], isNot(pages.first['registration']));
          expect((pages.last['beforeSeq'], pages.last['throughSeq']), (3, fresh.cursor));
          expect(pages.last['receiptLookup'], isTrue);
          expect(visible(h), before);
          expect(h.state.error, isNull);
          expect(_rpcCount(h, 'session/page'), 0);
          expect(h.primaryFollows, isEmpty);
          _expectNoDualTransport(h);
        },
        nativeEnabled: true,
        initialSync: tail(),
      );
    });

    test('a host that leaves while a receipt page is in flight rejects it', () async {
      await scenario(
        (h) async {
          final snapshot = h.chat.followSnapshot!;
          nativeChannel.historyResult = olderPage();
          final gate = nativeChannel.historyGate = Completer<void>();
          final scan = failure(h.chat.receiptHistory(snapshot, before: 3));
          try {
            await waitSync(() => nativeChannel.callsNamed('history').isNotEmpty, 'receipt page in flight');
            h.container.updateOverrides([
              ...h.overrides,
              activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
            ]);
            await h.settle();
          } finally {
            gate.complete();
            nativeChannel.historyGate = null;
          }
          expect(await scan.timeout(const Duration(seconds: 4)), isA<StateError>());
          await h.settle();

          await expectLater(h.chat.receiptHistory(snapshot, before: 3), throwsA(isA<StateError>()));
          expect(historyArgs(), hasLength(1), reason: 'Neither the late page nor a retry reads after the host left');
          expect(h.state.error, isNull);
          expect(_rpcCount(h, 'session/page'), 0);
          expect(h.primaryFollows, isEmpty);
          expect(nativeChannel.hasActiveRegistration, isFalse);
        },
        nativeEnabled: true,
        initialSync: tail(),
      );
    });

    test('without the native reader the same call stays on session/page at the snapshot cursor', () async {
      await scenario((h) async {
        final requests = <Map<String, Object?>>[];
        h.host.handlers['session/page'] = (args) {
          requests.add(Map<String, Object?>.from(args['request'] as Map));
          return {
            'ok': true,
            'value': {'records': <Object?>[], 'hasMore': false},
          };
        };
        final snapshot = h.chat.followSnapshot!;

        final page = await h.chat.receiptHistory(snapshot, before: snapshot.cursor + 1);

        expect(page.events, isEmpty);
        expect(page.hasMore, isFalse);
        expect(requests, hasLength(1));
        expect(requests.single['throughSeq'], snapshot.cursor);
        expect(requests.single['beforeSeq'], snapshot.cursor + 1);
        expect(requests.single.containsKey('receiptLookup'), isFalse);
        expect(nativeChannel.calls, isEmpty);
        expect(h.state.usingNativeSession, isFalse);
        _expectNoDualTransport(h);
      }, nativeEnabled: false);
    });
  });

  group('multi-session auth fallback', () {
    test('rotating one shared cookie rebinds all native chats to the same new generation', () async {
      await scenario((h) async {
        h.container.listen(chatProvider('A'), (_, _) {});
        bool bothReady() => ['S', 'A'].every((id) {
          final state = h.container.read(chatProvider(id));
          return state.usingNativeSession && state.controlReady;
        });
        await waitSync(() => nativeChannel.openCalls.length == 2 && bothReady(), 'two initial baselines');
        final previous = nativeChannel.generation;
        final oldBinding = nativeChannel.openCalls.first.arguments['binding'];
        final http = (h.client.carrier as DshHttpCarrier).connection;
        http.cookie = DshCookie(name: http.cookie!.name, value: 'rotated', authority: http.authority);
        await waitSync(() => nativeChannel.openCalls.length == 4 && bothReady(), 'both rotated baselines');
        final reopened = nativeChannel.openCalls.skip(2);
        expect(reopened.map((c) => c.arguments['binding']).toSet(), hasLength(1));
        expect(reopened.first.arguments['binding'], isNot(oldBinding));
        expect(reopened.map((c) => c.arguments['cookie']), everyElement(http.cookie!.header));
        expect(nativeChannel.closeCalls, hasLength(2));
        expect(nativeChannel.generation, previous + 1);
        await nativeChannel.authRequired(generation: previous);
        await h.settle();
        expect(bothReady(), isTrue);
        expect(nativeChannel.closeCalls, hasLength(2));
        expect(h.primaryFollows, isEmpty);
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('one connection-wide authRequired falls back every active session without opening the circuit', () async {
      await scenario((h) async {
        const sessions = ['S', 'A', 'B'];
        for (final id in ['A', 'B']) {
          h.container.listen(chatProvider(id), (_, _) {});
        }
        await waitSync(
          () =>
              sessions.every((id) => h.container.read(chatProvider(id)).usingNativeSession) &&
              nativeChannel.openCalls.length == 3 &&
              nativeChannel.syncCalls.length == 3,
          'three active native sessions',
        );
        expect(nativeChannel.openCalls.map((call) => call.arguments['binding']).toSet(), hasLength(1));
        expect(NativeSessionFallbackCircuit.open, isFalse);

        await nativeChannel.authRequired();
        await waitSync(
          () =>
              sessions.every((id) {
                final state = h.container.read(chatProvider(id));
                return !state.usingNativeSession && state.controlReady;
              }) &&
              h.primaryFollows.length == 3,
          'three Dart fallbacks after one authRequired',
        );
        await h.settle();
        expect(NativeSessionFallbackCircuit.open, isFalse);
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(nativeChannel.closeCalls, hasLength(3));
        expect(h.client.primarySnapshots, 3);
        expect(h.primaryFollows, hasLength(3));
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });

    test('replacing the client resets binding and ignores late auth from the old generation', () async {
      _ObservedClient? replacement;
      try {
        await scenario((h) async {
          final oldChat = h.chat;
          final oldRegistration = nativeChannel.registrationFor('S')!;
          final oldLifetime = nativeChannel.lifetime;
          final oldGeneration = nativeChannel.generation;
          final oldOpen = nativeChannel.openCalls.single;
          final oldBinding = oldOpen.arguments['binding'];
          final oldCookie = oldOpen.arguments['cookie'];
          expect(oldCookie, isNotNull);

          await nativeChannel.authRequired();
          await waitSync(
            () =>
                !h.state.usingNativeSession &&
                h.state.controlReady &&
                h.primaryFollows.length == 1 &&
                h.client.primarySnapshots == 1 &&
                nativeChannel.closeCalls.length == 1,
            'Dart fallback after authRequired',
          );
          await h.settle();
          final oldDartFollow = h.primaryFollows.single;
          expect(_followActive(oldDartFollow), isTrue);
          expect(NativeSessionFallbackCircuit.open, isFalse);
          expect(nativeChannel.hasActiveRegistration, isFalse);

          final connection = DshConnection(h.host.baseUri);
          await connection.login(FakeDsh.token);
          final inner = DshHttpCarrier(connection);
          final metadata = DshConnection(
            h.host.baseUri,
            cookie: DshCookie(
              name: 'dsh-auth-test',
              value: 'v1.replacement.sig',
              authority: '${h.host.baseUri.host}:${h.host.baseUri.port}',
            ),
          );
          final client = _ObservedClient(_MetadataHttpCarrier(metadata, inner));
          replacement = client;
          await client.mux.ready();
          h.container.updateOverrides([
            ...h.overrides,
            activeConnectionProvider.overrideWithValue(
              AsyncData(HostConnection(client: client, isLocal: true, supportsNativeSession: true)),
            ),
          ]);
          await waitSync(
            () =>
                nativeChannel.openCalls.length == 2 &&
                nativeChannel.syncCalls.length == 2 &&
                h.state.controlReady &&
                h.state.usingNativeSession,
            'native baseline on replacement client',
          );
          await waitSync(() => !_followActive(oldDartFollow), 'old Dart follow cancelled');
          await h.settle();

          expect(h.chat, same(oldChat));
          expect(nativeChannel.attachCalls, hasLength(1));
          expect(nativeChannel.closeCalls.single.arguments['registration'], oldRegistration);
          final replacementOpen = nativeChannel.openCalls.last;
          expect(replacementOpen.arguments['binding'], isNot(oldBinding));
          expect(replacementOpen.arguments['cookie'], isNot(oldCookie));
          expect(nativeChannel.registrationFor('S'), isNot(oldRegistration));
          expect(nativeChannel.hasActiveRegistration, isTrue);
          expect(h.primaryFollows.where(_followActive), isEmpty);
          expect(NativeSessionFallbackCircuit.open, isFalse);
          final closeAt = timeline.indexOf('native:close');
          final secondOpenAt = timeline.lastIndexOf('native:open');
          expect(closeAt, greaterThanOrEqualTo(0));
          expect(secondOpenAt, greaterThan(closeAt));

          await nativeChannel.authRequired(lifetime: oldLifetime, generation: oldGeneration);
          await h.settle();
          expect(nativeChannel.closeCalls, hasLength(1));
          expect(h.state.usingNativeSession, isTrue);
          expect(h.state.controlReady, isTrue);
          expect(h.primaryFollows.where(_followActive), isEmpty);
          expect(NativeSessionFallbackCircuit.open, isFalse);
          _expectNoDualTransport(h);
        }, nativeEnabled: true);
      } finally {
        await replacement?.close();
      }
    });

    test('sync and late joins during the same auth pause count once before the broadcast', () async {
      await scenario((h) async {
        nativeChannel.authPaused = true;
        await nativeChannel.publish(cursor: 0);
        await waitSync(() => !h.state.usingNativeSession && h.state.controlReady, 'sync auth fallback');
        for (final id in ['A', 'B']) {
          final sub = h.container.listen(chatProvider(id), (_, _) {});
          await waitSync(() => !sub.read().usingNativeSession && sub.read().controlReady, 'paused open fallback');
        }
        expect(h.primaryFollows, hasLength(3));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(NativeSessionFallbackCircuit.open, isFalse);
        NativeSessionFallbackCircuit.record('unrelated');
        expect(NativeSessionFallbackCircuit.open, isFalse);
        NativeSessionFallbackCircuit.record('another');
        expect(NativeSessionFallbackCircuit.open, isTrue);
      }, nativeEnabled: true);
    });

    test('auth during the first publication wait is still one shared failure', () async {
      nativeChannel.deferFirstPublication = true;
      await scenario((h) async {
        for (final id in ['A', 'B']) {
          h.container.listen(chatProvider(id), (_, _) {});
        }
        await waitSync(() => nativeChannel.openCalls.length == 3, 'all three opens');
        await h.settle();
        await nativeChannel.authRequired();
        await waitSync(() => h.client.primarySnapshots == 3, 'three Dart baselines');
        expect(NativeSessionFallbackCircuit.open, isFalse);
        expect(nativeChannel.hasActiveRegistration, isFalse);
      }, nativeEnabled: true);
    });

    test('three independent session failures still open the fallback circuit', () async {
      await scenario((h) async {
        const sessions = ['S', 'A', 'B'];
        for (final id in ['A', 'B']) {
          h.container.listen(chatProvider(id), (_, _) {});
        }
        await waitSync(
          () => sessions.every((id) => h.container.read(chatProvider(id)).usingNativeSession),
          'three active native sessions',
        );
        expect(NativeSessionFallbackCircuit.open, isFalse);

        for (var i = 0; i < sessions.length; i++) {
          final id = sessions[i];
          await nativeChannel.stop(reason: 'REFUSED', session: id);
          await waitSync(() {
            final state = h.container.read(chatProvider(id));
            return !state.usingNativeSession && state.controlReady;
          }, 'Dart fallback for $id');
          expect(NativeSessionFallbackCircuit.open, i == sessions.length - 1);
        }
        await h.settle();
        expect(NativeSessionFallbackCircuit.open, isTrue);
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.client.primarySnapshots, 3);
        expect(h.primaryFollows, hasLength(3));
        _expectNoDualTransport(h);
      }, nativeEnabled: true);
    });
  });

  test('draft tool key collisions keep the durable row until dispatch releases the key', () async {
    final draft = {
      'type': 'tool',
      'key': 'tcall-1',
      'callId': 'call-1',
      'name': 'bash',
      'arguments': '{"command":"ls draft"}',
      'status': 'STREAMING',
      'resultText': '',
    };
    await scenario(
      (h) async {
        List<ToolChatItem> tools() => h.state.items.whereType<ToolChatItem>().toList();
        List<ToolCallRow> rows() => deriveRows(items: h.state.items).whereType<ToolCallRow>().toList();

        await h.ready(native: true);
        await h.settle();
        final durable = tools().single;
        expect((durable.key, durable.callSeq, durable.status), ('tcall-1', null, ToolStatus.running));
        expect(durable.arguments, '{"path":"a.txt"}');
        expect(rows().single.item, same(durable));

        nativeChannel.syncResult = _incrementalSync(
          events: [
            {
              'type': 'tool/call',
              'seq': 2,
              'time': 1792700000002,
              'data': {'turn': 1, 'step': 1, 'callId': 'call-1', 'name': 'read_file', 'arguments': durable.arguments},
            },
          ],
          draftItems: [draft],
        );
        await nativeChannel.publish(cursor: 2);
        await waitSync(() => tools().length == 2, 'tool dispatch releases the draft key');
        await h.settle();
        expect(rows().map((row) => row.key), ['tool-call:2:call-1', 'tcall-1']);
        expect((tools().first.callSeq, tools().last.callSeq), (2, null));
        expect((tools().first.name, tools().last.name), ('read_file', 'bash'));
        expect(tools().last.arguments, draft['arguments']);
        expect(tools().last.status, ToolStatus.streaming);
        expect(h.state.usingNativeSession, isTrue);
        expect(h.primaryFollows, isEmpty);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.closeCalls, isEmpty);
        expect(_rpcCount(h, 'session/prompt'), 0);
        _expectNoDualTransport(h);
      },
      initialSync: _baselineSync(
        cursor: 1,
        records: [
          _turnStart(),
          {'type': 'event', 'event': _layoutAssistant(1)},
        ],
        draftItems: [draft],
      ),
      nativeEnabled: true,
    );
  });

  group('S2 native main-chat wiring', () {
    test('flag on: zero primary Dart follows and exactly one native open', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await waitSync(() => h.activationFollows.length == 1, 'auxiliary activation follow');
        await h.settle();
        expect(h.primaryFollows, isEmpty);
        expect(h.client.primarySnapshots, 0);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.attachCalls, hasLength(1));
        expect(nativeChannel.syncCalls, hasLength(1));
        expect(nativeChannel.syncCalls.single.arguments['baseline'], isTrue);
        expect(timeline.indexOf('native:published'), lessThan(timeline.indexOf('native:sync')));
        expect(nativeChannel.hasActiveRegistration, isTrue);
        _expectNoDualTransport(h);
      }, activate: true);
    });

    test('rebuilding the same ChatController binding does not open native twice', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        await h.rebuild();
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.attachCalls, hasLength(1));
        expect(nativeChannel.syncCalls, hasLength(2), reason: 'rebuild rebaselines without reopening native');
        expect(nativeChannel.syncCalls.last.arguments['baseline'], isTrue);
        expect(nativeChannel.closeCalls, isEmpty);
        expect(h.primaryFollows, isEmpty);
        expect(h.client.primarySnapshots, 0);
        expect(nativeChannel.hasActiveRegistration, isTrue);
        expect(h.client.hostRequestWatches, 2);
        _expectNoDualTransport(h);
      });
    });

    test('mux reconnect before first publication waits for the original native baseline', () async {
      nativeChannel.deferFirstPublication = true;
      await scenario((h) async {
        final generation = h.client.mux.generation!;
        h.client.mux.reconnect();
        await waitSync(
          () => h.client.mux.state == DshConnectionState.connected && !identical(h.client.mux.generation, generation),
          'replacement mux generation',
        );
        await h.settle();
        expect(h.state.controlReady, isFalse);
        expect(nativeChannel.closeCalls, isEmpty);
        expect(nativeChannel.syncCalls, isEmpty);
        await nativeChannel.publish(cursor: 0);
        await h.ready(native: true);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.syncCalls.single.arguments['baseline'], isTrue);
        expect(h.primaryFollows, isEmpty);
        _expectNoDualTransport(h);
      });
    });

    test('mux reconnect rebaselines native events received while Dart was disconnected', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        h.host.rejectWebSocket = true;
        for (final socket in h.host.sockets.toList()) {
          await socket.ws.close();
        }
        await waitSync(() => h.client.mux.state != DshConnectionState.connected, 'Dart mux disconnect');

        // Native keeps receiving while the Dart mux is down; its cursor is now
        // ahead of the controller's last applied durable cursor.
        nativeChannel.syncResult = _baselineSync(
          cursor: 2,
          records: [
            _turnStart(),
            {'type': 'event', 'event': _assistantMessage()},
            {'type': 'event', 'event': _turnEnd()},
          ],
        );
        await nativeChannel.publish(cursor: 2);
        await h.settle();
        expect(nativeChannel.openCalls, hasLength(1));

        h.host.rejectWebSocket = false;
        h.client.mux.reconnect();
        await waitSync(
          () =>
              h.state.controlReady &&
              nativeChannel.syncCalls.length == 2 &&
              nativeChannel.syncCalls.last.arguments['baseline'] == true,
          'native rebaseline after mux reconnect',
        );
        await h.settle();
        expect(nativeChannel.openCalls, hasLength(1), reason: 'mux recovery must not reopen native');
        expect(nativeChannel.closeCalls, isEmpty);
        expect(h.primaryFollows, isEmpty);
        expect(h.client.primarySnapshots, 0);
        final assistant = h.state.items.whereType<AssistantChatItem>().single;
        expect((assistant.seq, assistant.text), (1, 'durable answer'));
        _expectNoDualTransport(h);
      });
    });

    test('an unfinished native reply gains its fork point only after turn/end', () async {
      await scenario(
        (h) async {
          final reply = h.state.items.whereType<AssistantChatItem>().single;
          expect((reply.seq, reply.streaming), (1, false));
          expect(h.state.running, isTrue);
          expect(h.chat.branchPointAfter(reply), isNull);
          expect(nativeChannel.callsNamed('history'), isEmpty);
          expect(_rpcCount(h, 'session/page'), 0);
          expect(_rpcCount(h, 'session/fork'), 0);

          nativeChannel.syncResult = _incrementalSync(events: [_turnEnd()], draftItems: []);
          await nativeChannel.publish(cursor: 2);
          await waitSync(() => nativeChannel.syncCalls.length == 2 && h.chat.events.last.seq == 2, 'native turn end');
          await h.settle();
          expect(h.state.running, isFalse);
          expect(h.chat.branchPointAfter(reply), 2);
          expect(nativeChannel.callsNamed('history'), isEmpty);
          expect(_rpcCount(h, 'session/page'), 0);
          expect(_rpcCount(h, 'session/fork'), 0);

          h.host.handlers['session/projections'] = (_) => {
            'ok': true,
            'value': {
              'asOfSeq': 0,
              'values': {
                'inbox': {'next-turn': <Object?>[], 'next-step': <Object?>[]},
              },
            },
          };
          final forks = <Map<String, Object?>>[];
          h.host.handlers['session/fork'] = (args) {
            forks.add(Map<String, Object?>.from(args['request'] as Map));
            return {
              'ok': true,
              'value': {'sessionId': 'fork-S'},
            };
          };

          final outcome = await h.chat.branchAfter(reply);

          expect(outcome?.sessionId, 'fork-S');
          expect(forks, hasLength(1));
          expect(forks.single['sessionId'], 'S');
          expect(forks.single['atSeq'], 2);
          expect(_rpcCount(h, 'session/fork'), 1);
          expect(nativeChannel.callsNamed('history'), isEmpty);
          expect(_rpcCount(h, 'session/page'), 0);
          expect(h.state.error, isNull);
          expect(h.state.usingNativeSession, isTrue);
          expect(h.state.controlReady, isTrue);
          expect(h.primaryFollows, isEmpty);
          expect(h.client.primarySnapshots, 0);
          expect(nativeChannel.openCalls, hasLength(1));
          expect(nativeChannel.closeCalls, isEmpty);
          expect(nativeChannel.hasActiveRegistration, isTrue);
          expect(NativeSessionFallbackCircuit.open, isFalse);
          _expectNoDualTransport(h);
        },
        initialSync: _baselineSync(
          cursor: 1,
          records: [
            _turnStart(),
            {'type': 'event', 'event': _assistantMessage()},
          ],
        ),
        nativeEnabled: true,
      );
    });

    test('native stopped REFUSED closes native before one Dart primary fallback', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        expect(h.state.usingNativeSession, isTrue);
        await nativeChannel.stop(reason: 'REFUSED');
        await waitSync(
          () => h.primaryFollows.length == 1 && h.client.primarySnapshots == 1 && h.state.controlReady,
          'Dart primary fallback',
        );
        await h.settle();
        expect(nativeChannel.closeCalls, hasLength(1));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, hasLength(1));
        expect(h.client.primarySnapshots, 1);
        expect(h.state.usingNativeSession, isFalse);
        final closeAt = timeline.indexOf('native:close');
        final followAt = timeline.indexOf('dart:session/follow');
        expect(closeAt, greaterThanOrEqualTo(0));
        expect(followAt, greaterThan(closeAt));
        expect(_rpcCount(h, 'session/prompt'), 0);
        expect(_rpcCount(h, r'$events/result'), 0);
        _expectNoDualTransport(h);
      });
    });

    test('a send in flight during fallback is not replayed', () async {
      await scenario((h) async {
        await h.ready(native: true);
        final received = Completer<void>();
        final release = Completer<void>();
        var held = false;
        h.host.beforeRpc = (endpoint, _) async {
          if (endpoint != 'session/prompt' || held) return;
          held = true;
          received.complete();
          await release.future;
        };
        final send = h.chat.send('one in-flight prompt');
        try {
          await received.future.timeout(const Duration(seconds: 4));
          expect(_rpcCount(h, 'session/prompt'), 1);
          await nativeChannel.stop(reason: 'REFUSED');
          await waitSync(
            () => h.primaryFollows.length == 1 && h.client.primarySnapshots == 1 && h.state.controlReady,
            'Dart fallback while prompt is in flight',
          );
          await h.settle();
          expect(_rpcCount(h, 'session/prompt'), 1, reason: 'Fallback must not replay an accepted user action');
        } finally {
          if (!release.isCompleted) release.complete();
        }
        await send.timeout(const Duration(seconds: 4));
        await h.settle();
        expect(_rpcCount(h, 'session/prompt'), 1);
        expect(_rpcCount(h, r'$events/result'), 0);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.closeCalls, hasLength(1));
        _expectNoDualTransport(h);
      });
    });

    test('one Dart Host-request listener delivers one auto-approved result', () async {
      await scenario((h) async {
        await h.ready(native: true);
        h.chat.setAutoApprove(true);
        h.host.sockets.last.event({
          'type': 'waterfall',
          'event': 'approval/request',
          'eventId': 'native-approval',
          'agentId': 'S',
          'request': {'toolName': 'bash', 'callId': 'native-call', 'reason': 'controlled native request'},
        });
        await waitSync(() => h.answers.length == 1, 'one auto-approval result');
        await h.settle();
        expect(h.client.hostRequestWatches, 1);
        expect(h.client.approvalDeliveries, 1);
        expect(_rpcCount(h, r'$events/result'), 1);
        expect(h.answers.single['eventId'], 'native-approval');
        expect(h.answers.single['outcome'], {'kind': 'result', 'value': 'allowed-once'});
        expect(h.state.autoApprove, isTrue);
        expect(_rpcCount(h, 'session/prompt'), 0);
        expect(nativeChannel.openCalls, hasLength(1));
        _expectNoDualTransport(h);
      });
    });

    test('native session/not-found selects null and closes native', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        await nativeChannel.stop(reason: 'missing', code: 'session/not-found');
        await waitSync(
          () => h.container.read(currentSessionProvider) == null && !nativeChannel.hasActiveRegistration,
          'missing session selection reset',
        );
        await h.settle();
        expect(h.container.read(currentSessionProvider), isNull);
        expect(nativeChannel.closeCalls, hasLength(1));
        expect(nativeChannel.hasActiveRegistration, isFalse);
        expect(h.primaryFollows, isEmpty);
        expect(h.client.primarySnapshots, 0);
        expect(_rpcCount(h, 'session/prompt'), 0);
        expect(_rpcCount(h, r'$events/result'), 0);
        _expectNoDualTransport(h);
      });
    });

    test('draft and durable assistant rows replace by the same key in one sync', () async {
      await scenario((h) async {
        await h.ready(native: true);
        await h.settle();
        final draft = h.state.items.whereType<AssistantChatItem>().single;
        expect((draft.key, draft.text, draft.streaming), ('m1.1', 'streaming answer', true));
        final before = h.state.items as LiveChatItems;

        nativeChannel.syncResult = _draftOnlySync([
          {
            ..._draftAssistant(text: 'updated draft'),
            'turn': 1,
            'step': 1,
            'time': 4567,
            'usage': {'inputTokens': 12, 'outputTokens': 20},
          },
        ]);
        await nativeChannel.publish(cursor: 0);
        await waitSync(
          () =>
              nativeChannel.syncCalls.length == 2 &&
              h.state.items.whereType<AssistantChatItem>().any((row) => row.text == 'updated draft'),
          'draft-only native sync',
        );
        await h.settle();
        expect((h.state.items as LiveChatItems).sharesDurablePrefix(before), isTrue);
        final updated = h.state.items.whereType<AssistantChatItem>().single;
        expect((updated.turn, updated.step), (1, 1));
        expect(updated.time?.millisecondsSinceEpoch, 4567);
        expect(updated.usage?.outputTokens, 20);

        nativeChannel.syncResult = _incrementalSync(
          events: [_assistantMessage(), _turnEnd()],
          draftItems: [_draftAssistant()],
        );
        await nativeChannel.publish(cursor: 2);
        await waitSync(
          () =>
              nativeChannel.syncCalls.length == 3 &&
              h.state.items.whereType<AssistantChatItem>().any((row) => row.seq == 1),
          'durable assistant replacing the native draft',
        );
        await h.settle();
        final rows = h.state.items.whereType<AssistantChatItem>().toList();
        expect(rows, hasLength(1));
        expect(
          (rows.single.key, rows.single.seq, rows.single.text, rows.single.streaming),
          ('m1.1', 1, 'durable answer', false),
        );
        expect((rows.single.turn, rows.single.step), (1, 1));
        expect(h.state.items.where((item) => item.key == 'm1.1'), hasLength(1));
        expect(h.primaryFollows, isEmpty);
        expect(h.client.primarySnapshots, 0);
        expect(nativeChannel.openCalls, hasLength(1));
        expect(nativeChannel.closeCalls, isEmpty);
        expect(_rpcCount(h, 'session/prompt'), 0);
        expect(_rpcCount(h, r'$events/result'), 0);
        _expectNoDualTransport(h);
      }, initialSync: _baselineSync(draftItems: [_draftAssistant()]));
    });
  }, skip: !NativeSessionBridge.enabled);
}
