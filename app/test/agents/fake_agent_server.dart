import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_client/dsh_client.dart';

class FakeAgentSocket extends StreamView<dynamic> implements WebSocket {
  FakeAgentSocket(FakeAgentServer host) : this._(host, StreamController<dynamic>());
  FakeAgentSocket._(this.host, this.incoming) : super(incoming.stream);

  final FakeAgentServer host;
  final StreamController<dynamic> incoming;

  void push(Map<String, Object?> frame) {
    if (!incoming.isClosed) incoming.add(jsonEncode(frame));
  }

  @override
  void add(dynamic data) {
    final req = jsonDecode(data as String) as Map<String, Object?>;
    host.requests.add(req);
    final op = req['op'];
    if (op == 'link') {
      push({
        'id': req['id'],
        'ok': false,
        'error': {'code': 'unknown-op', 'message': 'no links'},
      });
      return;
    }
    final handler = host.handlers[op];
    if (handler != null) {
      handler(req, this);
    } else {
      push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    }
  }

  @override
  Future<void> close([int? code, String? reason]) async {
    if (!incoming.isClosed) unawaited(incoming.close());
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class FakeAgentServer {
  final requests = <Map<String, Object?>>[];
  final handlers = <String, void Function(Map<String, Object?> req, FakeAgentSocket socket)>{};
  FakeAgentSocket? lastSocket;

  DshClient client() => DshClient(_FakeAgentConn(this));
}

class _FakeAgentConn extends DshConnection {
  _FakeAgentConn(this.server) : super(Uri.parse('http://127.0.0.1:9'));
  final FakeAgentServer server;

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async =>
      server.lastSocket = FakeAgentSocket(server);
}
