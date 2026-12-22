// Lock-screen lifecycle recovery (paused -> resumed) for external agent chats:
// 1. A running turn that missed its terminal event while paused actively re-attaches on resume.
// 2. A not-live session with non-empty cached logs calls preview on resume without waking (open) or submit.
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/agent_transcript_cache.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _AgentSocket extends StreamView<dynamic> implements WebSocket {
  _AgentSocket(_FakeAgentServer host) : this._(host, StreamController<dynamic>());
  _AgentSocket._(this.host, this.incoming) : super(incoming.stream);

  final _FakeAgentServer host;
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

class _FakeAgentServer {
  final requests = <Map<String, Object?>>[];
  final handlers = <String, void Function(Map<String, Object?> req, _AgentSocket socket)>{};

  DshClient client() => DshClient(_FakeAgentConn(this));
}

class _FakeAgentConn extends DshConnection {
  _FakeAgentConn(this.server) : super(Uri.parse('http://127.0.0.1:9'));
  final _FakeAgentServer server;

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async => _AgentSocket(server);
}

class _FixedChoice extends AgentBackendChoiceController {
  _FixedChoice(this._backend);
  final String _backend;

  @override
  String? build() => _backend;
}

class _FixedHost extends ActiveHostController {
  _FixedHost(this._host);
  final HostRef _host;

  @override
  HostRef build() => _host;
}

Map<String, Object?> _attachment(
  String backend,
  String sessionId, {
  required String status,
  required List<Map<String, Object?>> events,
  Map<String, Object?>? turn,
}) => {
  'key': '$backend/$sessionId',
  'backendId': backend,
  'sessionId': sessionId,
  'cwd': '/work',
  'status': status,
  if (turn != null) ...{
    'instanceId': turn['instanceId'],
    'activeTurn': {'turn': 1, 'turnToken': turn['turnToken']},
  },
  'capabilities': {
    'permissions': true,
    'modes': {
      'current': 'default',
      'options': [
        for (final m in agentKnownModes(backend)) {'id': m.id, 'label': m.label},
      ],
    },
  },
  'events': events,
};

void _setLifecycle(AppLifecycleState state) {
  TestWidgetsFlutterBinding.instance.handleAppLifecycleStateChanged(state);
}

void _ensureResumed() {
  switch (TestWidgetsFlutterBinding.instance.lifecycleState) {
    case AppLifecycleState.resumed:
      return;
    case null || AppLifecycleState.inactive || AppLifecycleState.detached:
      _setLifecycle(AppLifecycleState.resumed);
    case AppLifecycleState.hidden:
      _setLifecycle(AppLifecycleState.inactive);
      _setLifecycle(AppLifecycleState.resumed);
    case AppLifecycleState.paused:
      _setLifecycle(AppLifecycleState.hidden);
      _setLifecycle(AppLifecycleState.inactive);
      _setLifecycle(AppLifecycleState.resumed);
  }
}

void _pauseApp() {
  _ensureResumed();
  _setLifecycle(AppLifecycleState.inactive);
  _setLifecycle(AppLifecycleState.hidden);
  _setLifecycle(AppLifecycleState.paused);
}

void _resumeApp() {
  _setLifecycle(AppLifecycleState.hidden);
  _setLifecycle(AppLifecycleState.inactive);
  _setLifecycle(AppLifecycleState.resumed);
}

Future<void> _waitUntil(bool Function() predicate, {Duration timeout = const Duration(seconds: 2)}) async {
  final deadline = DateTime.now().add(timeout);
  while (!predicate()) {
    if (DateTime.now().isAfter(deadline)) fail('Timed out waiting for the agent state');
    await Future<void>.delayed(const Duration(milliseconds: 10));
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('running session that missed terminal event while paused actively re-attaches on resume', () async {
    const host = HostRef.ssh('pc-lock-running');
    final tempDir = await Directory.systemTemp.createTemp('agent_lock_run_');
    addTearDown(() => tempDir.delete(recursive: true));
    addTearDown(_ensureResumed);

    SharedPreferences.setMockInitialValues({
      'agent_session.ssh.pc-lock-running.claude': jsonEncode({
        'sessionId': 's-run',
        'cwd': '/work',
        'title': 'Lock Run',
      }),
    });

    final cache = AgentTranscriptCache(root: () async => tempDir);
    // Disposal schedules a final write. Join it before removing the directory.
    addTearDown(cache.flush);
    final server = _FakeAgentServer();
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(
        'claude',
        's-run',
        status: 'running',
        turn: const {'instanceId': 'i1', 'turnToken': 1},
        events: [
          {'type': 'session.ready', 'permissionMode': 'default'},
          {
            'type': 'user.message',
            'id': 'u1',
            'seq': 1,
            'time': 1000,
            'source': 'user',
            'text': 'run',
            'blocks': <Object?>[],
          },
          {'type': 'turn.start', 'turn': 1, 'time': 1001},
          {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'time': 1002},
          {
            'type': 'assistant.delta',
            'attemptId': 'a1',
            'delta': {'kind': 'text', 'text': 'working...'},
            'time': 1003,
          },
        ],
      ),
    });

    final client = server.client();
    addTearDown(client.close);

    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice('claude')),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-lock-running'),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);

    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);

    await _waitUntil(() => container.read(agentChatProvider).started && container.read(agentChatProvider).running);
    expect(container.read(agentChatProvider).running, isTrue);

    _ensureResumed();
    _setLifecycle(AppLifecycleState.inactive);
    _setLifecycle(AppLifecycleState.resumed);
    await Future<void>.delayed(Duration.zero);
    expect(server.requests.where((r) => r['op'] == 'attach'), hasLength(1));
    _pauseApp();
    expect(server.requests.where((r) => r['op'] == 'detach'), isEmpty);

    // The turn finished while the screen was locked, and the socket missed the terminal push.
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(
        'claude',
        's-run',
        status: 'idle',
        events: [
          {'type': 'session.ready', 'permissionMode': 'default'},
          {
            'type': 'user.message',
            'id': 'u1',
            'seq': 1,
            'time': 1000,
            'source': 'user',
            'text': 'run',
            'blocks': <Object?>[],
          },
          {'type': 'turn.start', 'turn': 1, 'time': 1001},
          {'type': 'assistant.attempt.start', 'attemptId': 'a1', 'time': 1002},
          {
            'type': 'assistant.message',
            'attemptId': 'a1',
            'seq': 2,
            'time': 2000,
            'canonical': true,
            'blocks': [
              {'type': 'text', 'text': 'final answer after lock'},
            ],
          },
          {
            'type': 'turn.end',
            'turn': 1,
            'time': 2001,
            'reason': {'kind': 'completed'},
          },
        ],
      ),
    });

    final requestsBefore = server.requests.length;
    // The native reader still owns focus after unlock.
    _setLifecycle(AppLifecycleState.hidden);
    _setLifecycle(AppLifecycleState.inactive);
    await _waitUntil(() => !container.read(agentChatProvider).running);
    _setLifecycle(AppLifecycleState.resumed);
    await Future<void>.delayed(Duration.zero);

    final resumedRequests = server.requests.skip(requestsBefore).toList();
    expect(resumedRequests.where((r) => r['op'] == 'attach' && r['key'] == 'claude/s-run'), hasLength(1));
    expect(resumedRequests.where((r) => r['op'] == 'open' || r['op'] == 'submit'), isEmpty);

    final view = container.read(agentChatProvider);
    expect(view.started, isTrue);
    expect(view.running, isFalse);
    expect(view.items.whereType<AssistantChatItem>().last.text, 'final answer after lock');

    // Reopening the same seat must not reuse an old transcript indefinitely.
    await container
        .read(agentChatProvider.notifier)
        .resume(const AgentSessionSummary(id: 's-run', cwd: '/work', title: 'Lock Run'), fromRoom: true);
    expect(server.requests.skip(requestsBefore).where((r) => r['op'] == 'attach'), hasLength(2));
    // Hiding the window without pausing also requires a fresh watermark.
    _setLifecycle(AppLifecycleState.inactive);
    _setLifecycle(AppLifecycleState.hidden);
    _setLifecycle(AppLifecycleState.inactive);
    _setLifecycle(AppLifecycleState.resumed);
    await _waitUntil(() => server.requests.skip(requestsBefore).where((r) => r['op'] == 'attach').length == 3);
    expect(server.requests.where((r) => r['op'] == 'open' || r['op'] == 'submit'), isEmpty);
  });

  test('not-live session with non-empty cache previews new logs on resume without open or submit', () async {
    const host = HostRef.ssh('pc-lock-sleep');
    final tempDir = await Directory.systemTemp.createTemp('agent_lock_sleep_');
    addTearDown(() => tempDir.delete(recursive: true));
    addTearDown(_ensureResumed);

    SharedPreferences.setMockInitialValues({
      'agent_session.ssh.pc-lock-sleep.claude': jsonEncode({
        'sessionId': 's-sleep',
        'cwd': '/work',
        'title': 'Lock Sleep',
      }),
    });

    final cachedEvents = <Map<String, Object?>>[
      {'type': 'session.ready', 'permissionMode': 'default'},
      {
        'type': 'user.message',
        'id': 'u1',
        'seq': 1,
        'time': 1000,
        'source': 'user',
        'text': 'q1',
        'blocks': <Object?>[],
      },
      {'type': 'turn.start', 'turn': 1, 'time': 1001},
      {
        'type': 'assistant.message',
        'attemptId': 'a1',
        'seq': 2,
        'time': 1002,
        'canonical': true,
        'blocks': [
          {'type': 'text', 'text': 'cached reply'},
        ],
      },
      {
        'type': 'turn.end',
        'turn': 1,
        'time': 1003,
        'reason': {'kind': 'completed'},
      },
    ];

    final cache = AgentTranscriptCache(root: () async => tempDir);
    addTearDown(cache.flush);
    cache.write('ssh.pc-lock-sleep', 'claude/s-sleep', cachedEvents);

    final server = _FakeAgentServer();
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment('claude', 's-sleep', status: 'idle', events: cachedEvents),
    });

    final client = server.client();
    addTearDown(client.close);

    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice('claude')),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-lock-sleep'),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);

    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);

    await _waitUntil(() => container.read(agentChatProvider).started);

    _pauseApp();
    await _waitUntil(() => server.requests.any((r) => r['op'] == 'detach'));

    // Host closed the idle session while parked, and newer logs were written on disk.
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'not-live', 'message': 'session closed'},
    });
    server.handlers['preview'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'hasEarlier': false,
        'events': [
          ...cachedEvents,
          {'type': 'turn.start', 'turn': 2, 'time': 2000},
          {
            'type': 'assistant.message',
            'attemptId': 'a2',
            'seq': 3,
            'time': 2001,
            'canonical': true,
            'blocks': [
              {'type': 'text', 'text': 'new log from preview'},
            ],
          },
          {
            'type': 'turn.end',
            'turn': 2,
            'time': 2002,
            'reason': {'kind': 'completed'},
          },
        ],
      },
    });

    final requestsBefore = server.requests.length;
    _resumeApp();

    await _waitUntil(
      () => container
          .read(agentChatProvider)
          .items
          .whereType<AssistantChatItem>()
          .any((item) => item.text == 'new log from preview'),
    );

    final resumedRequests = server.requests.skip(requestsBefore).toList();
    expect(resumedRequests.where((r) => r['op'] == 'attach'), isNotEmpty);
    final previewReqs = resumedRequests.where((r) => r['op'] == 'preview').toList();
    expect(previewReqs, hasLength(1));
    expect(previewReqs.single['backend'], 'claude');
    expect(previewReqs.single['sessionId'], 's-sleep');
    expect(previewReqs.single['cwd'], '/work');
    expect(server.requests.where((r) => r['op'] == 'open' || r['op'] == 'submit'), isEmpty);

    final view = container.read(agentChatProvider);
    expect(view.started, isFalse);
    expect(view.asleep, isTrue);
    expect(view.items.whereType<AssistantChatItem>().map((item) => item.text), [
      'cached reply',
      'new log from preview',
    ]);

    // A second pause starts from an already sleeping chat. An old preview
    // arriving after we switched chats must not repopulate the new chat.
    final pending = Completer<void>();
    late void Function() finish;
    server.handlers['preview'] = (req, s) {
      finish = () => s.push({
        'id': req['id'],
        'ok': true,
        'result': {'events': cachedEvents},
      });
      pending.complete();
    };
    _pauseApp();
    _resumeApp();
    await pending.future.timeout(const Duration(seconds: 2));
    await container.read(agentChatProvider.notifier).newChat();
    finish();
    await Future<void>.delayed(Duration.zero);
    expect(container.read(agentChatProvider).sessionId, isNull);
    expect(container.read(agentChatProvider).items, isEmpty);
    expect(server.requests.where((r) => r['op'] == 'open' || r['op'] == 'submit'), isEmpty);
  });
}
