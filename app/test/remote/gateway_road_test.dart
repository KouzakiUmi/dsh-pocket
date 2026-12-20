import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/remote/computer/computer_road.dart';
import 'package:dsh_remote/dsh_remote.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../packages/dsh_remote/test/support/gateway_peer.dart';

const _timings = GatewayTimings(
  handshake: Duration(seconds: 2),
  pingAfter: Duration(seconds: 30),
  deadAfter: Duration(seconds: 30),
);

class _Fixture {
  _Fixture() {
    _identity = GatewayIdentity.generate();
    _keys = X25519KeyPair.generate();
    road = GatewayRoad(_dial)
      ..onBroken = (reason) {
        if (!broken.isCompleted) broken.complete(reason);
      };
  }

  late final GatewayIdentity _identity;
  late final X25519KeyPair _keys;
  final hosts = <GatewayPeer>[];
  final broken = Completer<GatewayException>();
  late final GatewayRoad road;

  Future<GatewaySession> _dial() async {
    final peer = GatewayPeer(keys: _keys, knownDevices: {_identity.publicKey});
    hosts.add(peer);
    final (client, server) = memoryChannels();
    peer.attach(server);
    return GatewaySession.connect(
      client,
      identity: _identity,
      hostKey: _keys.publicKeyBase64Url,
      name: 'Phone',
      platform: 'android',
      timings: _timings,
    );
  }
}

void main() {
  test('same-port reconnect waits for dshAddress confirmation before releasing the old forward', () async {
    final fixture = _Fixture();
    addTearDown(fixture.road.close);
    final sockets = <Socket>[];
    addTearDown(() async {
      for (final socket in sockets) {
        socket.destroy();
      }
    });

    await fixture.road.connectAgents();
    final firstDsh = await fixture.road.dshAddress(4000, token: 'token');
    final firstSocket = await Socket.connect(InternetAddress.loopbackIPv4, firstDsh.port);
    sockets.add(firstSocket);
    firstSocket.write('first');
    expect((await fixture.hosts[0].next(0)).json, {'service': 'dsh'});
    expect(utf8.decode((await fixture.hosts[0].next(1)).content), 'first');

    fixture.hosts[0].close();
    await fixture.broken.future.timeout(const Duration(seconds: 2));
    await fixture.road.connectAgents();

    final reconnect = await Socket.connect(InternetAddress.loopbackIPv4, firstDsh.port);
    sockets.add(reconnect);
    reconnect.write('old-token');
    await Future<void>.delayed(const Duration(milliseconds: 100));
    expect(
      fixture.hosts[1].received.where((frame) => frame.type == 0 && frame.json['service'] == 'dsh'),
      isEmpty,
      reason: 'the old DSH forward must wait for the new target confirmation',
    );
    expect(fixture.hosts[1].received.where((frame) => frame.type == 1), isEmpty);

    final nextDsh = await fixture.road.dshAddress(4000, token: 'token');
    expect(nextDsh.port, firstDsh.port);
    expect((await fixture.hosts[1].next(0)).json, {'service': 'dsh'});
    expect(utf8.decode((await fixture.hosts[1].next(1)).content), 'old-token');
  });

  for (final changePort in [true, false]) {
    test('a changed DSH ${changePort ? "port" : "token"} retires the old forward before connecting', () async {
      final fixture = _Fixture();
      addTearDown(fixture.road.close);
      final sockets = <Socket>[];
      addTearDown(() async {
        for (final socket in sockets) {
          socket.destroy();
        }
      });

      await fixture.road.connectAgents();
      final firstDsh = await fixture.road.dshAddress(4000, token: 'token');
      final firstSocket = await Socket.connect(InternetAddress.loopbackIPv4, firstDsh.port);
      sockets.add(firstSocket);
      firstSocket.write('old-credential');
      expect((await fixture.hosts[0].next(0)).json, {'service': 'dsh'});
      expect(utf8.decode((await fixture.hosts[0].next(1)).content), 'old-credential');

      fixture.hosts[0].close();
      await fixture.broken.future.timeout(const Duration(seconds: 2));
      await fixture.road.connectAgents();

      final stale = await Socket.connect(InternetAddress.loopbackIPv4, firstDsh.port);
      sockets.add(stale);
      // An abort with unread bytes can also fail the outgoing socket sink.
      unawaited(stale.done.then<void>((_) {}, onError: (Object error) => expect(error, isA<SocketException>())));
      final staleClosed = Completer<void>();
      stale.listen(
        (_) {},
        onDone: () {
          if (!staleClosed.isCompleted) staleClosed.complete();
        },
        onError: (_) {
          if (!staleClosed.isCompleted) staleClosed.complete();
        },
      );
      stale.write('old-credential');
      await Future<void>.delayed(const Duration(milliseconds: 50));
      expect(fixture.hosts[1].received.where((frame) => frame.type == 0), isEmpty);

      final nextDsh = await fixture.road.dshAddress(
        changePort ? 5000 : 4000,
        token: changePort ? 'token' : 'new-token',
      );
      expect(nextDsh.port, isNot(firstDsh.port));
      await staleClosed.future.timeout(const Duration(seconds: 2));
      expect(
        fixture.hosts[1].received.where((frame) => frame.type == 0 && frame.json['service'] == 'dsh'),
        isEmpty,
        reason: 'old credentials must not reach the new port',
      );
      expect(fixture.hosts[1].received.where((frame) => frame.type == 1), isEmpty);
      await expectLater(Socket.connect(InternetAddress.loopbackIPv4, firstDsh.port), throwsA(isA<SocketException>()));

      final fresh = await Socket.connect(InternetAddress.loopbackIPv4, nextDsh.port);
      sockets.add(fresh);
      fresh.write('new-credential');
      expect((await fixture.hosts[1].next(0)).json, {'service': 'dsh'});
      expect(utf8.decode((await fixture.hosts[1].next(1)).content), 'new-credential');
    });
  }
}
