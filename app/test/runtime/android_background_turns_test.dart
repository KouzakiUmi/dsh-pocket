import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/runtime/android_background_turns.dart';
import 'package:dsh_app/runtime/background_protection.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../packages/dsh_client/test/support/companion_signal_host.dart';

class _Client extends DshClient {
  _Client(this.source) : super.withCarrier(source.carrier);
  final DshClient source;
  final snapshots = <Completer<List<SessionSummary>>>[];

  @override
  DshMux get mux => source.mux;

  @override
  Future<List<SessionSummary>> listSessions() {
    final read = Completer<List<SessionSummary>>();
    snapshots.add(read);
    return read.future;
  }
}

class _Local extends LocalConnectionController {
  _Local(this.client);
  final DshClient client;

  @override
  Future<HostConnection?> build() async => HostConnection(client: client, isLocal: true);
}

class _Selected extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;

  @override
  void select(HostRef host) => state = host;
}

class _NativeMode extends UiModeController {
  @override
  UiModeState build() => const UiModeState(loaded: true);
}

class _Agent extends AgentChatController {
  @override
  AgentChatView build() => AgentChatView(backendId: 'codex');

  void report(String status) => state = AgentChatView(
    backendId: 'codex',
    session: AgentLiveSession(key: 'codex/s', backendId: 'codex', sessionId: 's', cwd: '/project', status: status),
    transcript: AgentTranscript()
      ..reset([
        {'type': 'session.status', 'status': status},
      ]),
  );

  /// What [AgentChatController.newChat] leaves on screen: nothing, while the
  /// Host keeps the detached session's turn running.
  @override
  Future<void> newChat() async => state = AgentChatView(backendId: 'codex');

  /// A dropped socket: the transcript still says what it last said.
  void disconnect({String status = 'running'}) => state = AgentChatView(
    backendId: 'codex',
    session: AgentLiveSession(key: 'codex/s', backendId: 'codex', sessionId: 's', cwd: '/project', status: status),
    connected: false,
    transcript: AgentTranscript()
      ..reset([
        {'type': 'session.status', 'status': status},
      ]),
  );
}

class _Bridge extends RuntimeBridge {
  final signals = <bool>[];
  final localWorkSignals = <bool>[];

  @override
  Future<void> setTurnRunning(bool running) async => signals.add(running);

  @override
  Future<void> setLocalWorkRunning(bool running) async => localWorkSignals.add(running);
}

List<SessionSummary> _running(String id) => [
  SessionSummary.fromJson({'sessionId': id, 'running': true}),
];

/// The Host's `GET /dsh-go/v1/agent-backends` on a loopback server: what the
/// live list answers is the test's to say, and held reads prove nothing is
/// applied out of order or at chat-event frequency.
class AgentBackendsTestServer {
  AgentBackendsTestServer._(this.server, this.connection);
  final HttpServer server;

  /// The connection the client is pointed at through `DshClient.agentHost`.
  final DshConnection connection;

  /// Sessions as the next answer lists them: `<key>: <status>`.
  final live = <String, String>{};

  /// Every read of the live list, in order.
  final reads = <Completer<void>>[];
  var _holding = false;

  static Future<AgentBackendsTestServer> start() async {
    final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    final helper = AgentBackendsTestServer._(server, DshConnection(Uri.parse('http://127.0.0.1:${server.port}')));
    server.listen(helper._handle);
    return helper;
  }

  Future<void> _handle(HttpRequest request) async {
    final read = Completer<void>();
    reads.add(read);
    if (_holding) {
      await read.future;
    } else {
      read.complete();
    }
    request.response
      ..statusCode = 200
      ..headers.contentType = ContentType.json
      ..write(
        jsonEncode({
          'backends': const [],
          'live': [
            for (final entry in live.entries)
              {
                'key': entry.key,
                'backendId': entry.key.split('/').first,
                'sessionId': entry.key.split('/').last,
                'cwd': '/project',
                'status': entry.value,
              },
          ],
        }),
      );
    await request.response.close();
  }

  /// Requests answered so far. Reads after [holding] waits for [release] do
  /// not answer, so a slow answer can overlap the events it must lose to.
  int get answered => reads.where((read) => read.isCompleted).length;

  /// Holds every read unanswered until [release].
  void holding() => _holding = true;

  /// Lets every held read answer.
  void release() {
    _holding = false;
    for (final read in reads) {
      if (!read.isCompleted) read.complete();
    }
  }

  Future<void> close() async {
    release();
    await server.close(force: true);
  }
}

Future<void> _until(bool Function() condition) async {
  for (var i = 0; i < 200 && !condition(); i++) {
    await Future<void>.delayed(const Duration(milliseconds: 10));
  }
  expect(condition(), isTrue, reason: 'the condition never became true');
}

void main() {
  // The session lifecycle reads the phone channel; without a native host it reports not ready.
  TestWidgetsFlutterBinding.ensureInitialized();
  // The binding answers every HttpClient request with 400; the companion host below is real.
  HttpOverrides.global = null;
  test('current local Agent and DSH work share the busy signal without extending audio/location', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final client = _Client(await host.connect());
    final bridge = _Bridge();
    final agent = _Agent();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        uiModeProvider.overrideWith(_NativeMode.new),
        activeAgentBackendProvider.overrideWithValue('codex'),
        agentChatProvider.overrideWith(() => agent),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
      ],
    );
    addTearDown(container.dispose);
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(localConnectionProvider.future);
    await container.pump();
    client.snapshots.single.complete(const []);
    agent.report('idle');
    await container.pump();
    expect(bridge.localWorkSignals, isEmpty);
    agent.report('running');
    await container.pump();
    expect(bridge.localWorkSignals, [true]);
    expect(bridge.signals, isEmpty);
    await host.proof(client, session: 'dsh', running: true);
    agent.report('requires-action');
    await container.pump();
    await host.proof(client, session: 'dsh');
    expect(bridge.localWorkSignals, [true]);
    expect(bridge.signals, [true, false]);
    agent.report('idle');
    await container.pump();
    expect(bridge.localWorkSignals, [true, false]);
    container.read(activeHostProvider.notifier).select(const HostRef.ssh('other'));
    await container.pump();
    agent.report('running');
    await container.pump();
    expect(bridge.localWorkSignals, [true, false]);
  });

  test('keeps only current local work, never restoring a finished turn from a late snapshot', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final client = _Client(await host.connect());
    final bridge = _Bridge();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
        backgroundProtectionProvider.overrideWith(
          (ref) => const BackgroundProtection(supported: true, audioEnabled: true),
        ),
      ],
    );
    addTearDown(container.dispose);
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(backgroundProtectionProvider.future);
    await container.read(localConnectionProvider.future);
    await container.pump();
    expect(client.snapshots, hasLength(1));

    await host.proof(client, session: 'first', running: true);
    await host.proof(client, session: 'second', running: true);
    await host.proof(client, session: 'first');
    expect(bridge.signals, [true]);
    await host.proof(client, session: 'second');
    expect(bridge.signals, [true, false]);
    client.snapshots[0].complete(_running('first'));
    await container.pump();
    expect(bridge.signals, [true, false]);

    await host.proof(client, running: true);
    final selected = container.read(activeHostProvider.notifier);
    selected.select(const HostRef.ssh('remote'));
    await container.pump();
    expect(bridge.signals, [true, false, true, false]);
    expect(bridge.localWorkSignals, [true, false, true]);
    await host.proof(client, running: true);
    expect(bridge.signals, [true, false, true, false]);
    expect(bridge.localWorkSignals, [true, false, true]);

    selected.select(HostRef.local);
    await container.pump();
    expect(client.snapshots, hasLength(2));
    await host.proof(client, running: true);
    await client.mux.close();
    client.snapshots[1].complete(_running('task'));
    await container.pump();
    expect(bridge.signals, [true, false, true, false, true, false]);
    expect(bridge.localWorkSignals, [true, false, true, false]);
  });

  test('reports live local turn edges even when audio and location opt-ins are off', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final client = _Client(await host.connect());
    final bridge = _Bridge();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
        backgroundProtectionProvider.overrideWith(
          (ref) => const BackgroundProtection(supported: true, audioEnabled: false, locationEnabled: false),
        ),
      ],
    );
    addTearDown(container.dispose);
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(localConnectionProvider.future);
    await container.pump();
    expect(client.snapshots, hasLength(1));
    client.snapshots[0].complete(const []);
    await container.pump();
    expect(bridge.signals, isEmpty);
    expect(bridge.localWorkSignals, isEmpty);

    await host.proof(client, session: 'turn-1', running: true);
    expect(bridge.signals, [true]);
    expect(bridge.localWorkSignals, [true]);

    // Switching to a remote host while a local turn is still running clears turnRunning
    // for local-only enhancements, yet preserves localWorkRunning until the local turn ends.
    final selected = container.read(activeHostProvider.notifier);
    selected.select(const HostRef.ssh('remote'));
    await container.pump();
    expect(bridge.signals, [true, false]);
    expect(bridge.localWorkSignals, [true]);

    await host.proof(client, session: 'turn-1');
    expect(bridge.signals, [true, false]);
    expect(bridge.localWorkSignals, [true, false]);

    // Returning to local after the local turn finished does not re-emit turnRunning(true).
    selected.select(HostRef.local);
    await container.pump();
    expect(bridge.signals, [true, false]);
    expect(bridge.localWorkSignals, [true, false]);
  });

  test('a detached agent turn holds local work through a new chat until the live list says it ended', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final agents = await AgentBackendsTestServer.start();
    addTearDown(agents.close);
    final client = _Client(await host.connect());
    client.agentHost = () async => agents.connection;
    final bridge = _Bridge();
    final agent = _Agent();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        uiModeProvider.overrideWith(_NativeMode.new),
        activeAgentBackendProvider.overrideWithValue('codex'),
        agentChatProvider.overrideWith(() => agent),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
      ],
    );
    addTearDown(container.dispose);
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(localConnectionProvider.future);
    await container.pump();
    client.snapshots.single.complete(const []);

    // The initial live read finds nothing working: no signal.
    await _until(() => agents.answered >= 1);
    await container.pump();
    expect(bridge.localWorkSignals, isEmpty);

    // The agent's turn starts in its chat, then the person opens a new chat.
    // Detaching never stops the Host's session, and the live list still
    // names it running, so the phone stays awake for it.
    agent.report('running');
    await container.pump();
    expect(bridge.localWorkSignals, [true]);
    agents.live['codex/s'] = 'running';
    final readsBeforeNewChat = agents.answered;
    agent.newChat();
    await container.pump();
    await _until(() => agents.answered > readsBeforeNewChat);
    await container.pump();
    expect(bridge.localWorkSignals, [true]);

    // The turn ends on the Host while nobody watches. Leaving the local
    // host and coming back is one of the moments the list is read again.
    agents.live.clear();
    final selected = container.read(activeHostProvider.notifier);
    selected.select(const HostRef.ssh('remote'));
    await container.pump();
    selected.select(HostRef.local);
    await container.pump();
    await _until(() => bridge.localWorkSignals.length >= 2);
    expect(bridge.localWorkSignals, [true, false]);
    // Local-only audio/location never followed any of this agent work.
    expect(bridge.signals, isEmpty);
  });

  test('requires-action and idle sessions in the live list hold nothing or hold work as they should', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final agents = await AgentBackendsTestServer.start();
    addTearDown(agents.close);
    final client = _Client(await host.connect());
    client.agentHost = () async => agents.connection;
    final bridge = _Bridge();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        uiModeProvider.overrideWith(_NativeMode.new),
        activeAgentBackendProvider.overrideWithValue('codex'),
        agentChatProvider.overrideWith(() => _Agent()),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
      ],
    );
    addTearDown(container.dispose);

    // Idle and disposed sessions are parked processes, not work.
    agents.live['codex/parked'] = 'idle';
    agents.live['codex/gone'] = 'disposed';
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(localConnectionProvider.future);
    await container.pump();
    client.snapshots.single.complete(const []);
    await _until(() => agents.answered >= 1);
    await container.pump();
    expect(bridge.localWorkSignals, isEmpty);

    // A turn waiting for a decision still holds the phone: killing it now
    // loses what the agent was doing.
    agents.live.clear();
    agents.live['claude/waiting'] = 'requires-action';
    final selected = container.read(activeHostProvider.notifier);
    selected.select(const HostRef.ssh('remote'));
    await container.pump();
    expect(bridge.localWorkSignals, isEmpty);
    selected.select(HostRef.local);
    await container.pump();
    await _until(() => bridge.localWorkSignals.isNotEmpty);
    expect(bridge.localWorkSignals, [true]);
  });

  test('the chat transcript outranks a late live answer for its own session', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final agents = await AgentBackendsTestServer.start();
    addTearDown(agents.close);
    final client = _Client(await host.connect());
    client.agentHost = () async => agents.connection;
    final bridge = _Bridge();
    final agent = _Agent();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        uiModeProvider.overrideWith(_NativeMode.new),
        activeAgentBackendProvider.overrideWithValue('codex'),
        agentChatProvider.overrideWith(() => agent),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
      ],
    );
    addTearDown(container.dispose);
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(localConnectionProvider.future);
    await container.pump();
    client.snapshots.single.complete(const []);
    await _until(() => agents.answered >= 1);
    await container.pump();

    // The turn ends in the chat while the read its ending triggered is
    // still on the wire — and that answer, generated before the end, still
    // says the session runs.
    agent.report('running');
    await container.pump();
    expect(bridge.localWorkSignals, [true]);
    agents.live['codex/s'] = 'running';
    agents.holding();
    agent.report('idle');
    await container.pump();
    expect(bridge.localWorkSignals, [true, false]);
    await _until(() => agents.reads.length >= 2);
    agents.release();
    await _until(() => agents.answered == agents.reads.length);
    await container.pump();
    // The stale answer must not resurrect the session the chat saw end.
    expect(bridge.localWorkSignals, [true, false]);
  });

  test('a dropped socket holds what the transcript last said until the Host answers', () async {
    final host = await CompanionSignalTestHost.start();
    addTearDown(host.close);
    final agents = await AgentBackendsTestServer.start();
    addTearDown(agents.close);
    final client = _Client(await host.connect());
    client.agentHost = () async => agents.connection;
    final bridge = _Bridge();
    final agent = _Agent();
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        activeHostProvider.overrideWith(_Selected.new),
        uiModeProvider.overrideWith(_NativeMode.new),
        activeAgentBackendProvider.overrideWithValue('codex'),
        agentChatProvider.overrideWith(() => agent),
        localConnectionProvider.overrideWith(() => _Local(client)),
        runtimeBridgeProvider.overrideWithValue(bridge),
      ],
    );
    addTearDown(container.dispose);
    agents.live['codex/s'] = 'running';
    container.listen(androidBackgroundTurnsProvider, (_, _) {});
    await container.read(localConnectionProvider.future);
    await container.pump();
    client.snapshots.single.complete(const []);
    await _until(() => agents.answered >= 1);
    await container.pump();

    agent.report('running');
    await container.pump();
    expect(bridge.localWorkSignals, [true]);
    // The socket drops mid-turn: nothing ended, so nothing is released.
    agent.disconnect();
    await container.pump();
    expect(bridge.localWorkSignals, [true]);

    // The Host in fact finished the turn meanwhile; the next live read —
    // here the one returning to the local host triggers — releases it.
    agents.live.clear();
    final selected = container.read(activeHostProvider.notifier);
    selected.select(const HostRef.ssh('remote'));
    await container.pump();
    selected.select(HostRef.local);
    await container.pump();
    await _until(() => bridge.localWorkSignals.length >= 2);
    expect(bridge.localWorkSignals, [true, false]);
  });

  group('AgentLiveWorkTracker', () {
    ({String key, String status}) live(String key, [String status = 'running']) => (key: key, status: status);

    test('chat first-hand completion wins over a stale list read for its session', () {
      final tracker = AgentLiveWorkTracker();
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: true);
      expect(tracker.busy, isTrue);
      tracker.observeChat(key: 'codex/s', busy: false, attached: true, connected: true);
      expect(tracker.busy, isFalse);
      // A snapshot generated before the completion still names it running.
      tracker.applyLive([live('codex/s')]);
      expect(tracker.busy, isFalse);
    });

    test('the witnessed key is neither dropped nor resurrected by the list', () {
      final tracker = AgentLiveWorkTracker();
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: true);
      // A read missing the running session must not drop it mid-turn.
      tracker.applyLive(const []);
      expect(tracker.busy, isTrue);
      expect(tracker.keys, {'codex/s'});
    });

    test('a detached turn is held by the list and released when the Host drops it', () {
      final tracker = AgentLiveWorkTracker();
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: true);
      // A new chat takes the screen: the session key stays held.
      tracker.observeChat(key: null, busy: false, attached: false, connected: true);
      expect(tracker.busy, isTrue);
      tracker.applyLive([live('codex/s')]);
      expect(tracker.busy, isTrue);
      // Ended on the Host, gone from the list: released.
      tracker.applyLive(const []);
      expect(tracker.busy, isFalse);
    });

    test('requires-action is work, idle and disposed are parked', () {
      final tracker = AgentLiveWorkTracker();
      tracker.applyLive([live('claude/w', 'requires-action')]);
      expect(tracker.busy, isTrue);
      tracker.applyLive([live('claude/w', 'idle')]);
      expect(tracker.busy, isFalse);
      tracker.applyLive([live('claude/w', 'disposed')]);
      expect(tracker.busy, isFalse);
    });

    test('a dropped socket keeps the key until a read may drop it', () {
      final tracker = AgentLiveWorkTracker();
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: true);
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: false);
      // No longer first-hand: the list becomes the best word on it.
      tracker.applyLive(const []);
      expect(tracker.busy, isFalse);
    });

    test('a pending message without a session is work without a key', () {
      final tracker = AgentLiveWorkTracker();
      tracker.observeChat(key: null, busy: true, attached: false, connected: true);
      expect(tracker.busy, isTrue);
      expect(tracker.keys, isEmpty);
      tracker.observeChat(key: null, busy: false, attached: false, connected: true);
      expect(tracker.busy, isFalse);
    });

    test('a pending message acquiring a key does not leave a phantom wake lock', () {
      final tracker = AgentLiveWorkTracker();
      tracker.observeChat(key: null, busy: true, attached: false, connected: true);
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: true);
      tracker.observeChat(key: 'codex/s', busy: true, attached: true, connected: false);
      tracker.applyLive(const []);
      expect(tracker.busy, isFalse);
    });
  });
}
