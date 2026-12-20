// The link to a computer, over a stand-in for its host (an HTTP server) and for the way to it.

import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/remote/computer/computer_link.dart';
import 'package:dsh_app/remote/computer/computer_road.dart';
import 'package:dsh_app/remote/link_status.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_remote/dsh_remote.dart' show GatewayException, GatewayHostInfo, GatewaySession, GatewayStream;
import 'package:flutter_test/flutter_test.dart';

/// The routes of a computer's host that the link uses.
class _Host {
  _Host._(this.server);

  final HttpServer server;
  Map<String, Object?> dsh = {'v': 1, 'installed': false};
  Map<String, Object?> started = {'v': 1, 'installed': true, 'running': true, 'port': 4000, 'token': 'dsh-token'};
  int hostAnswers = 200;
  final seen = <String>[];
  final agentCookies = <String?>[];

  static Future<_Host> start() async {
    final host = _Host._(await HttpServer.bind(InternetAddress.loopbackIPv4, 0));
    host.server.listen((request) async {
      final path = request.uri.path;
      host.seen.add('${request.method} $path');
      await request.drain<void>();
      Object? body;
      var status = 200;
      if (path == '/dsh-go/v1/agent-host') {
        host.agentCookies.add(request.headers.value(HttpHeaders.cookieHeader));
        status = host.hostAnswers;
        body = {'build': 'abc'};
      } else if (path == '/dsh-go/v1/dsh') {
        if (request.method == 'POST') host.dsh = host.started;
        body = host.dsh;
      } else {
        status = 404;
      }
      request.response
        ..statusCode = status
        ..headers.contentType = ContentType.json
        ..write(jsonEncode(body ?? {}));
      await request.response.close();
    });
    return host;
  }

  Uri get uri => Uri(scheme: 'http', host: '127.0.0.1', port: server.port);
}

class _Road implements ComputerRoad {
  _Road(this.host);

  final _Host host;
  final failures = <Object>[];
  final dshPorts = <int>[];
  var connects = 0;
  var drops = 0;
  var closed = false;
  var agentsToken = 'agents-token';

  @override
  void Function(GatewayException reason)? onBroken;

  @override
  Future<AgentsAddress> connectAgents() async {
    connects++;
    if (failures.isNotEmpty) throw failures.removeAt(0);
    return AgentsAddress(uri: host.uri, token: agentsToken);
  }

  @override
  Future<Uri> dshAddress(int port, {required String token}) async {
    // Like GatewayRoad: one local forwarder address serves whichever remote DSH port the host reports.
    dshPorts.add(port);
    return host.uri;
  }

  @override
  Future<void> retireDsh() async {}

  @override
  void dropConnections() => drops++;

  @override
  Future<void> close() async => closed = true;
}

/// Just enough of a gateway session for [GatewayRoad] to bind its forwarders.
class _GatewaySession implements GatewaySession {
  _GatewaySession(this.host);

  @override
  final GatewayHostInfo host;
  final _done = Completer<void>();
  var _closed = false;

  @override
  Stream<GatewayStream> get incoming => const Stream.empty();

  @override
  Future<void> get done => _done.future;

  @override
  bool get closed => _closed;

  @override
  GatewayStream open(String service) => throw UnimplementedError();

  @override
  Future<void> close() async {
    _closed = true;
    if (!_done.isCompleted) _done.complete();
  }
}

void main() {
  late _Host host;
  late _Road road;
  final clients = <String>[];
  final links = <ComputerLink>[];

  ComputerLink link({bool retryFirstOpen = true, Stream<void>? kicks}) {
    final made = ComputerLink(
      road: road,
      name: 'Desk',
      retryFirstOpen: retryFirstOpen,
      kicks: kicks,
      probeEvery: const Duration(milliseconds: 100),
      backoff: Backoff(
        initial: const Duration(milliseconds: 10),
        max: const Duration(milliseconds: 20),
        maxAttempts: 3,
      ),
      connectClient: ({required baseUri, required token, required hostHeader}) async {
        clients.add('$token $hostHeader');
        return DshClient(DshConnection(baseUri, hostHeader: hostHeader));
      },
    );
    links.add(made);
    return made;
  }

  setUp(() async {
    host = await _Host.start();
    road = _Road(host);
    clients.clear();
  });

  tearDown(() async {
    for (final each in links) {
      await each.close();
    }
    links.clear();
    await host.server.close(force: true);
  });

  test('a computer without DSH is connected for its agents and says it has none', () async {
    final l = link();
    final client = await l.open();
    expect(l.status.isConnected, isTrue);
    expect(l.hasDsh, isFalse);
    expect(l.dshInstalled, isFalse);
    expect(clients, isEmpty, reason: 'no DSH to log in to');
    expect(await client.agentHost!.call(), isNotNull);
    expect(l.agents, isNotNull);
    expect(host.seen, containsAll(['GET /dsh-go/v1/agent-host', 'GET /dsh-go/v1/dsh']));
    expect(host.seen.where((s) => s.startsWith('POST')), isEmpty, reason: 'nothing is started that is not there');
  });

  test('DSH that is installed is started, and the client is of it', () async {
    host.dsh = {'v': 1, 'installed': true, 'running': false};
    final l = link();
    await l.open();
    expect(l.hasDsh, isTrue);
    expect(clients, ['dsh-token 127.0.0.1:4000']);
    expect(host.seen, contains('POST /dsh-go/v1/dsh'));
  });

  test('a running DSH is used as it is', () async {
    host.dsh = host.started;
    final l = link();
    await l.open();
    expect(l.hasDsh, isTrue);
    expect(host.seen.where((s) => s.startsWith('POST')), isEmpty);
  });

  test('GatewayRoad keeps the agents port but replaces a changed DSH target', () async {
    final sessions = <_GatewaySession>[];
    final road = GatewayRoad(() async {
      final session = _GatewaySession(
        const GatewayHostInfo(
          name: 'Desk',
          id: 'desk-id',
          platform: 'windows',
          version: '2.0.0',
          token: 'agents-token',
        ),
      );
      sessions.add(session);
      return session;
    });
    addTearDown(road.close);

    final agents = await road.connectAgents();
    final first = await road.dshAddress(4000, token: 'dsh-token');
    final second = await road.dshAddress(4100, token: 'dsh-token');
    final again = await road.connectAgents();

    expect(second, isNot(first));
    expect(again.uri.port, agents.uri.port, reason: 'the local agents port is reused across sessions');
    expect(again.token, 'agents-token');
    expect(sessions, hasLength(2));
  });

  test('a changed remote DSH port relogs in with the new Host behind the same local port', () async {
    host.dsh = host.started;
    final l = link();
    await l.open();
    final first = l.currentClient!;
    expect(clients, ['dsh-token 127.0.0.1:4000']);
    final emitted = <DshClient>[];
    final subscription = l.clients.listen(emitted.add);
    addTearDown(subscription.cancel);

    // Even a road that reuses its local address must refresh the Host header.
    host.dsh = {...host.started, 'port': 4100};
    road.onBroken!(const GatewayException('closed'));
    await _until(() => emitted.isNotEmpty && l.status.isConnected);

    expect(clients, ['dsh-token 127.0.0.1:4000', 'dsh-token 127.0.0.1:4100']);
    expect(road.dshPorts, [4000, 4100]);
    expect(emitted.single, same(l.currentClient));
    expect(l.currentClient, isNot(same(first)));
    final connection = (l.currentClient!.carrier as DshHttpCarrier).connection;
    expect(connection.hostHeader, '127.0.0.1:4100');
  });

  test('the same remote DSH port keeps the existing client across a reconnect', () async {
    host.dsh = host.started;
    final l = link();
    await l.open();
    final first = l.currentClient!;
    final emitted = <DshClient>[];
    final subscription = l.clients.listen(emitted.add);
    addTearDown(subscription.cancel);

    road.onBroken!(const GatewayException('closed'));
    await _until(() => l.status.isConnected && road.dshPorts.length == 2);

    expect(road.dshPorts, [4000, 4000]);
    expect(clients, ['dsh-token 127.0.0.1:4000']);
    expect(l.currentClient, same(first));
    expect(emitted, isEmpty);
  });

  test('agents-only reuses the client while the agents token is unchanged', () async {
    host.dsh = {'v': 1, 'installed': false};
    final l = link();
    await l.open();
    final first = l.currentClient!;
    final emitted = <DshClient>[];
    final subscription = l.clients.listen(emitted.add);
    addTearDown(subscription.cancel);

    road.onBroken!(const GatewayException('closed'));
    await _until(() => l.status.isConnected && road.connects == 2);

    expect(clients, isEmpty);
    expect(l.currentClient, same(first));
    expect(emitted, isEmpty);
  });

  test('agents-only switches the client when the agents token changes', () async {
    host.dsh = {'v': 1, 'installed': false};
    final l = link();
    await l.open();
    final first = l.currentClient!;
    final emitted = <DshClient>[];
    final subscription = l.clients.listen(emitted.add);
    addTearDown(subscription.cancel);

    road.agentsToken = 'agents-token-2';
    road.onBroken!(const GatewayException('closed'));
    await _until(() => emitted.isNotEmpty && l.status.isConnected);

    expect(l.currentClient, isNot(same(first)));
    expect(emitted.single, same(l.currentClient));
    expect(l.agents!.cookie?.value, 'agents-token-2');
    expect(host.agentCookies, contains('dsh-go-agents-auth=agents-token-2'));
  });

  test('DSH can be started later, and the new client is published', () async {
    final l = link();
    await l.open();
    expect(l.hasDsh, isFalse);
    host.dsh = {'v': 1, 'installed': true, 'running': false};
    final replaced = l.clients.first;
    await l.useDsh();
    expect(l.hasDsh, isTrue);
    expect(await replaced, same(l.currentClient));
  });

  test('installing first when it is not there', () async {
    final l = link();
    await l.open();
    await l.useDsh(install: true);
    expect(host.seen, contains('POST /dsh-go/v1/dsh'));
    expect(l.dshInstalled, isTrue);
    expect(l.hasDsh, isTrue);
  });

  test('statuses go through the steps to connected', () async {
    final l = link();
    final seen = <HostLinkPhase>[];
    l.statuses.listen((s) => seen.add(s.phase));
    await l.open();
    expect(seen.first, HostLinkPhase.connecting);
    expect(seen.last, HostLinkPhase.connected);
  });

  test('a way that breaks is taken again, with a new try after a wait', () async {
    final l = link();
    await l.open();
    final phases = <HostLinkPhase>[];
    l.statuses.listen((s) => phases.add(s.phase));
    road.onBroken!(const GatewayException('closed'));
    await _until(() => phases.contains(HostLinkPhase.reconnecting) && l.status.isConnected);
    expect(road.connects, 2);
    expect(road.drops, greaterThan(0));
  });

  test('an unreachable computer is retried until it answers', () async {
    road.failures.addAll([const GatewayException('unreachable'), const GatewayException('unreachable')]);
    final l = link();
    await l.open();
    expect(road.connects, 3);
    expect(l.status.isConnected, isTrue);
  });

  test('one that does not know this device fails at once, and retrying does not help', () async {
    road.failures.add(const GatewayException('unknown'));
    final l = link();
    await expectLater(l.open(), throwsA(isA<HostLinkError>()));
    expect(l.status.phase, HostLinkPhase.failed);
    expect(l.status.error!.kind, HostLinkErrorKind.authFailed);
    expect(l.status.error!.retryable, isFalse);
    expect(road.connects, 1);
  });

  test('gives up after the retries and says how often', () async {
    road.failures.addAll(List.filled(10, const GatewayException('unreachable')));
    final l = link();
    await expectLater(l.open(), throwsA(isA<HostLinkError>()));
    expect(l.status.phase, HostLinkPhase.failed);
    expect(l.status.error!.retryable, isTrue);
    expect(road.connects, 4);
  });

  test('"test the connection" reports the first failure', () async {
    road.failures.add(const GatewayException('unreachable'));
    final l = link(retryFirstOpen: false);
    await expectLater(l.open(), throwsA(isA<HostLinkError>()));
    expect(road.connects, 1);
  });

  test('a host that stops answering is noticed and reconnected', () async {
    final l = link();
    await l.open();
    // Backoff may be shorter than a polling interval. Observe transitions
    // before inducing the failure so even an immediate retry is covered.
    final reconnecting = l.statuses.firstWhere((s) => s.phase == HostLinkPhase.reconnecting);
    host.hostAnswers = 500;
    await reconnecting.timeout(const Duration(seconds: 5));
    final recovered = l.statuses.firstWhere((s) => s.isConnected);
    host.hostAnswers = 200;
    await recovered.timeout(const Duration(seconds: 5));
  });

  test('a kick while reconnecting skips the wait', () async {
    final kicks = StreamController<void>.broadcast();
    addTearDown(kicks.close);
    road.failures.add(const GatewayException('unreachable'));
    final l = ComputerLink(
      road: road,
      name: 'Desk',
      kicks: kicks.stream,
      backoff: Backoff(initial: const Duration(seconds: 30), max: const Duration(seconds: 30)),
    );
    links.add(l);
    final opened = l.open();
    await _until(() => l.status.phase == HostLinkPhase.reconnecting);
    kicks.add(null);
    await opened.timeout(const Duration(seconds: 5));
    expect(l.status.isConnected, isTrue);
  });

  test('closing closes the way', () async {
    final l = link();
    await l.open();
    await l.close();
    expect(road.closed, isTrue);
    expect(l.status.phase, HostLinkPhase.idle);
  });
}

Future<void> _until(bool Function() done) async {
  for (var i = 0; i < 200 && !done(); i++) {
    await Future<void>.delayed(const Duration(milliseconds: 50));
  }
  expect(done(), isTrue);
}
