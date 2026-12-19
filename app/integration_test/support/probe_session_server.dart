import 'dart:async';
import 'dart:convert';
import 'dart:io';

/// A synthetic, credential-free loopback host for the native session probe.
/// It implements only the mux, follow and history envelopes used by the probe.
class ProbeSessionServer {
  ProbeSessionServer._(this._server) : port = _server.port {
    _subscription = _server.listen(_handleRequest, onError: (Object _) {});
  }

  final HttpServer _server;
  final int port;
  late final StreamSubscription<HttpRequest> _subscription;
  final _sockets = <WebSocket>{};
  final _streams = <String, _ProbeStream>{};
  final _sessionStreams = <String, String>{};
  final _readyStreams = <String, WebSocket>{};
  final _followEpochs = <String, int>{};
  final Map<String, int> follows = {};
  var _closed = false;

  int connections = 0;
  int cancels = 0;
  int pageRequests = 0;
  int upgradeStatus = 200;
  int pageStatus = 200;
  Duration pageDelay = Duration.zero;
  int gapStart = 2;

  /// The reconnect snapshot deliberately starts at seq 5. The default first
  /// snapshot ends at seq 1, so a later follow requests seq 2..4.
  int reconnectedCursor = 6;

  String get baseUrl => 'http://127.0.0.1:$port/';

  static Future<ProbeSessionServer> start() async =>
      ProbeSessionServer._(await HttpServer.bind(InternetAddress.loopbackIPv4, 0));

  Future<void> _handleRequest(HttpRequest request) async {
    if (_closed) return;
    if (request.uri.path == '/api/remote.mux') {
      await _upgrade(request);
      return;
    }
    if (request.uri.path == '/api/session/page' && request.method == 'POST') {
      await _page(request);
      return;
    }
    request.response.statusCode = HttpStatus.notFound;
    await request.response.close();
  }

  Future<void> _upgrade(HttpRequest request) async {
    if (upgradeStatus != 200) {
      request.response.statusCode = upgradeStatus;
      await request.response.close();
      return;
    }
    late final WebSocket socket;
    try {
      socket = await WebSocketTransformer.upgrade(request);
    } catch (_) {
      // A client can disconnect while the upgrade is being negotiated.
      return;
    }
    if (_closed) {
      await socket.close();
      return;
    }
    connections++;
    _sockets.add(socket);
    socket.listen(
      (dynamic data) => _receive(socket, data),
      onDone: () => _removeSocket(socket),
      onError: (Object _) => _removeSocket(socket),
      cancelOnError: true,
    );
  }

  void _receive(WebSocket socket, Object data) {
    if (_closed) return;
    try {
      final frame = jsonDecode(data as String) as Map<String, dynamic>;
      final type = frame['type'];
      final streamId = frame['streamId'];
      if (type == 'open') {
        if (frame['endpoint'] == r'$events') {
          _readyStreams[streamId as String] = socket;
          _send(socket, {
            'type': 'item',
            'streamId': streamId,
            'value': {'type': 'ready', 'clientId': 'probe'},
          });
          return;
        }
        if (frame['endpoint'] == 'session/follow') {
          final args = (frame['payload'] as Map)['args'] as Map;
          final address = args['request']['address'];
          final decoded = address is String ? jsonDecode(address) : address;
          final session = (decoded as Map)['sessionId'] as String;
          final previous = _sessionStreams[session];
          if (previous != null) {
            final old = _streams.remove(previous);
            if (old != null && old.socket != socket) {
              unawaited(old.socket.close().catchError((Object _) {}));
            }
          }
          final epoch = (_followEpochs[session] ?? 0) + 1;
          _followEpochs[session] = epoch;
          follows[session] = (follows[session] ?? 0) + 1;
          final id = streamId as String;
          _streams[id] = _ProbeStream(socket, session);
          _sessionStreams[session] = id;
          final cursor = epoch == 1 ? 1 : reconnectedCursor;
          _send(socket, {
            'type': 'item',
            'streamId': id,
            'value': {
              'type': 'snapshot',
              'cursor': cursor,
              'header': {'id': session},
              'records': [for (var seq = cursor == 1 ? 1 : cursor - 1; seq <= cursor; seq++) _record(seq)],
            },
          });
        }
        return;
      }
      if (type == 'cancel') {
        cancels++;
        final stream = _streams.remove(streamId as String);
        if (stream != null && _sessionStreams[stream.session] == streamId) {
          _sessionStreams.remove(stream.session);
        }
      }
    } catch (_) {
      // Ignore malformed probe frames without writing any payload to logs.
    }
  }

  Future<void> _page(HttpRequest request) async {
    pageRequests++;
    final body = await utf8.decoder.bind(request).join();
    try {
      final frame = jsonDecode(body) as Map<String, dynamic>;
      final rpcId = frame['rpcId'] as String;
      final args = ((frame['payload'] as Map)['args'] as Map);
      final pageArgs = args['request'] as Map;
      final address = pageArgs['address'];
      final decoded = address is String ? jsonDecode(address) : address;
      final session = (decoded as Map)['sessionId'] as String;
      final before = (pageArgs['beforeSeq'] as num).toInt();
      final through = (pageArgs['throughSeq'] as num).toInt();
      final max = (pageArgs['maxMessages'] as num).toInt();
      final from = (pageArgs['fromSeq'] as num?)?.toInt() ?? gapStart;
      unawaited(_delayedPage(request, rpcId, session, from, before, through, max));
    } catch (_) {
      request.response.statusCode = HttpStatus.badRequest;
      await request.response.close();
    }
  }

  Future<void> _delayedPage(
    HttpRequest request,
    String rpcId,
    String session,
    int from,
    int before,
    int through,
    int max,
  ) async {
    if (pageDelay > Duration.zero) await Future<void>.delayed(pageDelay);
    if (_closed) return;
    final status = pageStatus;
    if (status != 200) {
      try {
        request.response.statusCode = status;
        await request.response.close();
      } catch (_) {
        // A cancelled in-flight page owns the response lifecycle.
      }
      return;
    }
    final end = (before - 1).clamp(from - 1, through);
    final records = <Map<String, dynamic>>[];
    for (var seq = from; seq <= end && records.length < max; seq++) {
      records.add(_record(seq));
    }
    final bytes = utf8.encode(
      jsonEncode({
        'type': 'server-response',
        'rpcId': rpcId,
        'result': {
          'ok': true,
          'value': {'records': records, 'hasMore': false},
        },
      }),
    );
    try {
      request.response.headers.contentType = ContentType.json;
      request.response.contentLength = bytes.length;
      request.response.add(bytes);
      await request.response.close();
    } catch (_) {
      // Closing the synthetic host cancels outstanding page requests.
    }
  }

  Map<String, dynamic> _record(int seq) => {
    'type': 'event',
    'event': {
      'seq': seq,
      'time': 0,
      'type': 'session/title',
      'data': {'title': 't-$seq'},
    },
  };

  /// Publishes one synthetic title event to the session's current stream.
  Future<void> pushEvent(String session, int seq) async {
    final streamId = _sessionStreams[session];
    final stream = streamId == null ? null : _streams[streamId];
    if (stream == null || stream.socket.readyState != WebSocket.open) return;
    _send(stream.socket, {
      'type': 'item',
      'streamId': streamId,
      'value': {
        'type': 'event',
        'event': {
          'seq': seq,
          'time': 0,
          'type': 'session/title',
          'data': {'title': 't-$seq'},
        },
      },
    });
  }

  void _send(WebSocket socket, Map<String, dynamic> frame) {
    if (!_closed && socket.readyState == WebSocket.open) socket.add(jsonEncode(frame));
  }

  void _removeSocket(WebSocket socket) {
    _sockets.remove(socket);
    _streams.removeWhere((_, stream) => stream.socket == socket);
    _sessionStreams.removeWhere((session, id) => !_streams.containsKey(id));
    _readyStreams.removeWhere((_, readySocket) => readySocket == socket);
    // Keep the follow epoch across sockets: reconnects must expose the gap.
  }

  Future<void> close() async {
    if (_closed) return;
    _closed = true;
    for (final socket in _sockets.toList()) {
      unawaited(socket.close().catchError((Object _) {}));
    }
    await _subscription.cancel();
    await _server.close(force: true);
  }
}

class _ProbeStream {
  const _ProbeStream(this.socket, this.session);

  final WebSocket socket;
  final String session;
}
