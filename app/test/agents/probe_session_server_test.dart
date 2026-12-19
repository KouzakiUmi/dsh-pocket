import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import '../../integration_test/support/probe_session_server.dart';

void main() {
  late ProbeSessionServer server;

  setUp(() async {
    server = await ProbeSessionServer.start();
  });

  tearDown(() async {
    await server.close();
  });

  Future<WebSocket> connect() async =>
      WebSocket.connect('${server.baseUrl.replaceFirst('http://', 'ws://')}api/remote.mux');

  Future<Map> nextFrame(StreamIterator<Object?> messages) async {
    expect(await messages.moveNext().timeout(const Duration(seconds: 3)), isTrue);
    return jsonDecode(messages.current as String) as Map;
  }

  test('mux handshake, follow snapshot, gap page, cancel and live push', () async {
    final socket = await connect();
    final messages = StreamIterator<Object?>(socket);
    addTearDown(socket.close);
    socket.add(jsonEncode({'type': 'open', 'streamId': 'events', 'endpoint': r'$events'}));
    expect(await nextFrame(messages), {
      'type': 'item',
      'streamId': 'events',
      'value': {'type': 'ready', 'clientId': 'probe'},
    });

    socket.add(
      jsonEncode({
        'type': 'open',
        'streamId': 'follow-1',
        'endpoint': 'session/follow',
        'payload': {
          'args': {
            'request': {
              'address': {'sessionId': 'probe-a'},
            },
          },
        },
      }),
    );
    final snapshot = await nextFrame(messages);
    expect(snapshot['streamId'], 'follow-1');
    final value = snapshot['value'] as Map;
    expect(value['type'], 'snapshot');
    expect(value['cursor'], 1);
    expect(value['header'], {'id': 'probe-a'});
    expect((value['records'] as List).single['event']['seq'], 1);

    socket.add(
      jsonEncode({
        'type': 'open',
        'streamId': 'follow-2',
        'endpoint': 'session/follow',
        'payload': {
          'args': {
            'request': {
              'address': jsonEncode({'sessionId': 'probe-a'}),
            },
          },
        },
      }),
    );
    final reconnect = await nextFrame(messages);
    expect((reconnect['value'] as Map)['cursor'], 6);
    expect([for (final record in (reconnect['value'] as Map)['records'] as List) record['event']['seq']], [5, 6]);

    final client = HttpClient();
    addTearDown(() => client.close(force: true));
    final request = await client.postUrl(Uri.parse('${server.baseUrl}api/session/page'));
    request.write(
      jsonEncode({
        'type': 'client-request',
        'rpcId': 'page-rpc-7',
        'method': 'session/page',
        'payload': {
          'args': {
            'request': {
              'address': {'sessionId': 'probe-a'},
              'throughSeq': 6,
              'beforeSeq': 5,
              'maxMessages': 500,
            },
          },
        },
      }),
    );
    final response = await request.close();
    expect(response.statusCode, 200);
    final page = jsonDecode(await utf8.decoder.bind(response).join()) as Map;
    expect(page['type'], 'server-response');
    expect(page['rpcId'], 'page-rpc-7');
    expect(page['result']['ok'], isTrue);
    expect(page['result']['value']['hasMore'], isFalse);
    expect([for (final record in page['result']['value']['records'] as List) record['event']['seq']], [2, 3, 4]);

    socket.add(jsonEncode({'type': 'cancel', 'streamId': 'follow-2'}));
    await Future<void>.delayed(const Duration(milliseconds: 30));
    expect(server.cancels, 1);
    await server.pushEvent('probe-a', 7);
    socket.add(
      jsonEncode({
        'type': 'open',
        'streamId': 'barrier',
        'endpoint': 'session/follow',
        'payload': {
          'args': {
            'request': {
              'address': {'sessionId': 'probe-b'},
            },
          },
        },
      }),
    );
    expect((await nextFrame(messages))['streamId'], 'barrier');

    await server.pushEvent('probe-b', 8);
    final live = await nextFrame(messages);
    expect(live['streamId'], 'barrier');
    expect(live['value']['type'], 'event');
    expect(live['value']['event']['seq'], 8);
    expect(server.connections, 1);
    expect(server.follows, {'probe-a': 2, 'probe-b': 1});
    expect(server.pageRequests, 1);
  });

  test('upgrade and page authentication failures are configurable', () async {
    server.upgradeStatus = 401;
    await expectLater(connect(), throwsA(anything));

    server.upgradeStatus = 200;
    final client = HttpClient();
    addTearDown(() => client.close(force: true));
    server.pageStatus = 403;
    final request = await client.postUrl(Uri.parse('${server.baseUrl}api/session/page'));
    request.write(
      jsonEncode({
        'type': 'client-request',
        'rpcId': 'refused',
        'method': 'session/page',
        'payload': {
          'args': {
            'request': {
              'address': {'sessionId': 'probe-a'},
              'beforeSeq': 5,
              'throughSeq': 6,
              'maxMessages': 500,
            },
          },
        },
      }),
    );
    expect((await request.close()).statusCode, 403);
  });

  test('delayed page still matches its rpcId and close terminates sockets', () async {
    final socket = await connect();
    final messages = StreamIterator<Object?>(socket);
    addTearDown(socket.close);
    server.pageDelay = const Duration(milliseconds: 100);
    final client = HttpClient();
    addTearDown(() => client.close(force: true));
    final request = await client.postUrl(Uri.parse('${server.baseUrl}api/session/page'));
    request.write(
      jsonEncode({
        'type': 'client-request',
        'rpcId': 'slow-page',
        'method': 'session/page',
        'payload': {
          'args': {
            'request': {
              'address': {'sessionId': 'probe-a'},
              'beforeSeq': 5,
              'throughSeq': 6,
              'maxMessages': 500,
            },
          },
        },
      }),
    );
    final responseFuture = request.close();
    await Future<void>.delayed(const Duration(milliseconds: 20));
    final response = await responseFuture;
    final body = await utf8.decoder.bind(response).join();
    expect(response.statusCode, 200);
    expect((jsonDecode(body) as Map)['rpcId'], 'slow-page');
    await server.close();
    expect(await messages.moveNext().timeout(const Duration(seconds: 3)), isFalse);
    await messages.cancel();
    // Closing a synthetic host is idempotent and releases its listening port.
    await server.close();
    final replacement = await HttpServer.bind(InternetAddress.loopbackIPv4, server.port);
    await replacement.close(force: true);
  });
}
