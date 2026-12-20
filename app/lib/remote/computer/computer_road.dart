// How the app gets to the agent host of a computer (docs/design/desktop.md): straight to its
// loopback on this computer, or through its gateway on a paired one. Past this the two are the
// same HTTP and WebSocket interface.

import 'dart:async';
import 'dart:typed_data';

import 'package:dsh_remote/dsh_remote.dart';

import '../ssh/local_forward.dart';
import '../ssh/ssh_transport.dart' show TunnelChannel;

/// Where the host answers, for the app: an address on this device, and the token it asks for.
class AgentsAddress {
  const AgentsAddress({required this.uri, required this.token});

  final Uri uri;
  final String token;

  /// A connection of its own: closing it closes nothing else.
  DshConnection connect() => DshConnection(
    uri,
    cookie: DshCookie(name: 'dsh-go-agents-auth', value: token, authority: '${uri.host}:${uri.port}'),
  );
}

abstract interface class ComputerRoad {
  /// Told when the way is gone while the link is up (a gateway session that ended).
  set onBroken(void Function(GatewayException reason)? listener);

  /// One attempt at the way to the host: [GatewayException] when the computer cannot be reached.
  Future<AgentsAddress> connectAgents();

  /// Where the DSH of that computer, at [port] on its loopback, answers on this device.
  Future<Uri> dshAddress(int port, {required String token});

  /// The computer currently exposes agents alone. Revoke its old DSH listener.
  Future<void> retireDsh();

  /// Cuts what runs over the way now, so its readers notice and try again.
  void dropConnections();

  Future<void> close();
}

/// This computer: its host is on the loopback, [place] reads where.
class LoopbackRoad implements ComputerRoad {
  LoopbackRoad(this._place);

  final Future<AgentHostPlace> Function() _place;

  @override
  set onBroken(void Function(GatewayException reason)? listener) {}

  @override
  Future<AgentsAddress> connectAgents() async {
    final place = await _place();
    return AgentsAddress(uri: _loopback(place.port), token: place.token);
  }

  @override
  Future<Uri> dshAddress(int port, {required String token}) async => _loopback(port);

  @override
  Future<void> retireDsh() async {}

  @override
  void dropConnections() {}

  @override
  Future<void> close() async {}

  static Uri _loopback(int port) => Uri(scheme: 'http', host: '127.0.0.1', port: port);
}

/// A paired computer: a gateway session, and a local port for each service that ends in a stream
/// of it. A DSH port survives a reconnect only when its target and credentials match.
class GatewayRoad implements ComputerRoad {
  GatewayRoad(this._dial);

  final Future<GatewaySession> Function() _dial;
  @override
  void Function(GatewayException reason)? onBroken;

  GatewaySession? _session;
  Completer<GatewaySession?> _ready = Completer<GatewaySession?>();
  Future<AgentsAddress>? _connecting;
  int _targetRevision = 0;
  LocalForwarder? _agents, _dsh;
  (int, String)? _dshTarget;
  Completer<GatewaySession?> _dshReady = Completer<GatewaySession?>();
  bool _closed = false;

  @override
  Future<AgentsAddress> connectAgents() => _connecting ??= _connectAgents().whenComplete(() => _connecting = null);

  Future<AgentsAddress> _connectAgents() async {
    if (_closed) throw const GatewayException('closed');
    final session = await _dial();
    if (_closed) {
      await session.close();
      throw const GatewayException('closed');
    }
    final previous = _session;
    if (previous != null) {
      _resetDsh();
      dropConnections();
    }
    _session = session;
    if (!_ready.isCompleted) _ready.complete(session);
    unawaited(
      session.done.then(
        (_) => _ended(session, const GatewayException('closed')),
        onError: (Object error) =>
            _ended(session, error is GatewayException ? error : GatewayException('closed', '$error')),
      ),
    );
    if (previous != null && !identical(previous, session)) await previous.close();
    final forwarder = _agents ?? await LocalForwarder.bind(_openAgents);
    if (_closed || session.closed || !identical(_session, session)) {
      if (!identical(forwarder, _agents)) await forwarder.close();
      throw const GatewayException('closed');
    }
    _agents = forwarder;
    return AgentsAddress(
      uri: Uri(scheme: 'http', host: '127.0.0.1', port: forwarder.port),
      token: session.host.token,
    );
  }

  @override
  Future<Uri> dshAddress(int port, {required String token}) async {
    final session = _session;
    if (_closed || session == null || session.closed) throw const GatewayException('closed');
    final revision = ++_targetRevision;
    final target = (port, token);
    if (_dshTarget != target) {
      final previous = _dsh;
      if (previous != null) _resetDsh();
      // Keep the previous port bound until the replacement has a distinct
      // address, so a retry from the old native client cannot reach it.
      final next = await LocalForwarder.bind(() => _openDsh(target));
      if (_closed || !identical(_session, session) || session.closed || revision != _targetRevision) {
        await next.close();
        throw const GatewayException('closed');
      }
      _dshTarget = target;
      _dsh = next;
      await previous?.close();
    }
    if (_closed || !identical(_session, session) || session.closed || revision != _targetRevision) {
      throw const GatewayException('closed');
    }
    if (!_dshReady.isCompleted) _dshReady.complete(session);
    return Uri(scheme: 'http', host: '127.0.0.1', port: _dsh!.port);
  }

  @override
  Future<void> retireDsh() async {
    _targetRevision++;
    final previous = _dsh;
    _dsh = null;
    _dshTarget = null;
    _resetDsh();
    await previous?.close();
  }

  void _resetDsh() {
    if (!_dshReady.isCompleted) _dshReady.complete(null);
    _dshReady = Completer<GatewaySession?>();
  }

  // The agent service becomes available first. Never pipe an old DSH
  // connection into a new gateway until discovery confirms its target.
  Future<TunnelChannel> _openDsh((int, String) target) async {
    final ready = _dshReady;
    final session = await ready.future.timeout(const Duration(seconds: 20));
    if (_closed ||
        session == null ||
        session.closed ||
        !identical(_session, session) ||
        !identical(ready, _dshReady) ||
        target != _dshTarget) {
      throw const GatewayException('closed');
    }
    return GatewayTunnel(session.open('dsh'));
  }

  void _ended(GatewaySession session, GatewayException reason) {
    if (!identical(_session, session) || _closed) return;
    _session = null;
    _resetDsh();
    _ready = Completer<GatewaySession?>();
    dropConnections();
    onBroken?.call(reason);
  }

  /// Waits (bounded) for a live session: the sockets a reader opens while it reconnects.
  Future<TunnelChannel> _openAgents() async {
    final session = _session ?? await _ready.future.timeout(const Duration(seconds: 20));
    if (_closed || session == null || session.closed || !identical(_session, session)) {
      throw const GatewayException('closed');
    }
    return GatewayTunnel(session.open('agents'));
  }

  @override
  void dropConnections() {
    _agents?.dropConnections();
    _dsh?.dropConnections();
  }

  @override
  Future<void> close() async {
    _closed = true;
    final session = _session;
    _session = null;
    if (!_ready.isCompleted) _ready.complete(null);
    await Future.wait([retireDsh(), if (_agents != null) _agents!.close(), if (session != null) session.close()]);
  }
}

/// A gateway stream as the byte pipe the local forward expects.
class GatewayTunnel implements TunnelChannel {
  GatewayTunnel(this._stream) {
    _sink = _TunnelSink(_stream);
  }

  final GatewayStream _stream;
  late final _TunnelSink _sink;

  @override
  Stream<Uint8List> get stream => _stream.data;

  @override
  StreamSink<List<int>> get sink => _sink;

  @override
  void destroy() => _stream.reset();
}

/// Writes in order, each waiting for the credit the one before it needed.
class _TunnelSink implements StreamSink<List<int>> {
  _TunnelSink(this._stream);

  final GatewayStream _stream;
  Future<void> _tail = Future<void>.value();
  final _done = Completer<void>();

  @override
  void add(List<int> data) {
    _tail = _tail.then((_) => _stream.write(data)).catchError((Object _) {});
  }

  @override
  void addError(Object error, [StackTrace? stackTrace]) {}

  @override
  Future<void> addStream(Stream<List<int>> stream) => stream.forEach(add);

  @override
  Future<void> close() {
    _tail = _tail.then((_) => _stream.end());
    if (!_done.isCompleted) _done.complete();
    return _tail;
  }

  @override
  Future<void> get done => _done.future;
}
