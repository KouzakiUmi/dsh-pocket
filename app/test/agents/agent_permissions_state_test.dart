// Single-agent permission state: known/bypass helpers, asleep-chat pending mode
// applied on resume without mutating global defaults, open.mode on create/resume,
// setMode effective mode + syntheticBypass + error surfacing, and allowForSession.
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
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

import 'fake_agent_server.dart';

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

class _StaticAsleepChat extends AgentChatController {
  String? pickedPending;

  @override
  AgentChatView build() => AgentChatView(
    backendId: 'claude',
    saved: (sessionId: 's-sleep', cwd: '/work', title: 'Asleep'),
  );

  @override
  void setPendingMode(String? mode) {
    pickedPending = mode;
    state = AgentChatView(
      backendId: 'claude',
      saved: state.saved,
      pendingMode: mode,
    );
  }
}

Map<String, Object?> _attachment(
  String backend,
  String sessionId, {
  String mode = 'default',
  bool syntheticBypass = false,
  String? effort,
  List<Map<String, Object?>> events = const [],
}) => {
  'key': '$backend/$sessionId',
  'backendId': backend,
  'sessionId': sessionId,
  'cwd': '/work',
  'status': 'idle',
  'capabilities': {
    'permissions': true,
    'modes': {
      'current': mode,
      'options': [
        for (final m in agentKnownModes(backend)) {'id': m.id, 'label': m.label},
      ],
    },
    if (syntheticBypass) 'syntheticBypass': true,
    if (effort != null)
      'effort': {
        'current': effort,
        'levels': [
          for (final id in ['low', 'medium', 'high']) {'id': id, 'label': id},
        ],
      },
  },
  'events': events,
};

Future<AgentTranscriptCache> _temporaryTranscriptCache(String prefix) async {
  final dir = await Directory.systemTemp.createTemp(prefix);
  final cache = AgentTranscriptCache(root: () async => dir);
  // Registered before the container, so its disposal has already scheduled
  // the final transcript write by the time this teardown runs.
  addTearDown(() async {
    await cache.flush();
    await dir.delete(recursive: true);
  });
  return cache;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('mode helpers cover dsh, codex, advertised modes, and bypass detection', () {
    expect(agentKnownModes('dsh').map((m) => m.id), ['default', 'bypassPermissions']);
    expect(agentKnownModes('acp:dsh').map((m) => m.id), ['default', 'bypassPermissions']);

    expect(agentModeIsBypass('bypassPermissions'), isTrue);
    expect(agentModeIsBypass('full-access'), isTrue);
    expect(agentModeIsBypass('danger-full-access'), isTrue);
    expect(agentModeIsBypass('bypass'), isTrue);
    expect(agentModeIsBypass('take_the_wheel'), isTrue);
    expect(agentModeIsBypass('full_access'), isTrue);
    expect(agentModeIsBypass('auto'), isFalse);
    expect(agentModeIsBypass('default'), isFalse);
    expect(agentModeIsBypass('acceptEdits'), isFalse);
    expect(agentModeIsBypass(null), isFalse);

    expect(agentBypassModeFor('codex'), 'full-access');
    expect(agentBypassModeFor('claude'), 'bypassPermissions');
    expect(agentBypassModeFor('dsh'), 'bypassPermissions');
    expect(
      agentBypassModeFor('codex', const [
        AgentOption(id: 'auto', label: 'Auto'),
        AgentOption(id: 'danger-full-access', label: 'Full'),
      ]),
      'danger-full-access',
    );
  });

  for (final name in ['agy', 'opencode', 'pi', 'devin']) {
    test('$name verifies model changes and recovers after a timeout in the same session', () async {
      final agent = 'acp:$name';
      final host = HostRef.ssh('pc-$name');
      final cache = await _temporaryTranscriptCache('agent_model_test_');
      SharedPreferences.setMockInitialValues({
        'agent_defaults.ssh.pc-$name.acp:$name': jsonEncode({
          'model': 'new-chat-only',
          'learned': true,
          'images': true,
          'models': [
            {'id': 'new-chat-only', 'label': 'Saved choice'},
          ],
        }),
        'agent_session.ssh.pc-$name.acp:$name': jsonEncode({'sessionId': 'old', 'cwd': '/work', 'title': 'Existing'}),
      });
      final events = <Map<String, Object?>>[
        {'type': 'session.ready', 'model': 'historical'},
      ];
      cache.write('ssh.pc-$name', 'acp:$name/old', events);
      final server = FakeAgentServer();
      var current = 'active';
      var mode = 'switched';
      Map<String, Object?> caps() => {
        'effort': {
          'current': current == 'active' ? 'low' : 'high',
          'levels': [
            {'id': current == 'active' ? 'low' : 'high'},
          ],
        },

        'models': {
          'current': current,
          'options': [
            for (final id in ['active', 'other']) {'id': id, 'label': id},
          ],
        },
      };
      server.handlers['attach'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': false,
        'error': {'code': 'not-live', 'message': 'closed'},
      });
      server.handlers['open'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          ..._attachment(agent, 'old', events: events),
          'capabilities': {
            'models': {'current': current, 'options': []},
          },
        },
      });
      server.handlers['capabilities'] = (req, socket) => socket.push({'id': req['id'], 'ok': true, 'result': caps()});
      server.handlers['model'] = (req, socket) {
        if (mode == 'timeout') {
          socket.push({
            'id': req['id'],
            'ok': false,
            'error': {'code': 'failed', 'message': 'agent channel: model timed out'},
          });
          return;
        }
        if (mode == 'switched') current = req['model'] as String;
        socket.push({
          'id': req['id'],
          'ok': true,
          'result': {'kind': mode == 'refused' ? 'refused' : 'switched'},
        });
      };
      final client = server.client();
      addTearDown(client.close);
      final container = ProviderContainer(
        overrides: [
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
          agentTranscriptCacheProvider.overrideWithValue(cache),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-$name'),
            ),
          ),
        ],
      );
      addTearDown(container.dispose);
      final sub = container.listen(agentChatControlsProvider, (_, _) {});
      addTearDown(sub.close);
      await Future<void>.delayed(const Duration(milliseconds: 60));
      final controller = container.read(agentChatProvider.notifier);
      AgentChatView view() => container.read(agentChatControlsProvider).view;
      expect(view().asleep, isTrue);
      expect(view().model, isNot('new-chat-only'));
      expect(server.requests.where((r) => r['op'] == 'open'), isEmpty);
      await controller.wake();
      expect(view().model, 'active');
      expect(view().capabilities.canSwitchModel, isFalse);
      await Future<void>.delayed(Duration.zero);
      final cached = await readAgentChatDefaults(host, agent);
      expect(cached.models.single.id, 'new-chat-only');
      if (name == 'agy') expect(cached.images, isTrue);
      expect(await controller.refreshSessionModels(), isTrue);
      expect(view().capabilities.canSwitchModel, isTrue);
      expect(view().effort, 'low');
      await controller.setModel('other');
      expect(view().model, 'other');
      expect(view().effort, 'high');
      expect(view().capabilities.efforts.single.id, 'high');
      expect(server.requests.singleWhere((r) => r['op'] == 'model')['key'], 'acp:$name/old');
      mode = 'ignored';
      await controller.setModel('active');
      expect(view().error, appL10n.sessionModelMismatch);
      expect(view().model, 'other');
      mode = 'refused';
      await controller.setModel('active');
      expect(view().error, appL10n.stateChatModelSwitchFailed);
      expect(view().model, 'other');

      mode = 'timeout';
      await controller.setModel('active');
      expect(view().error, appL10n.stateChatModelSwitchFailed);
      expect(view().model, 'other');
      expect(view().started, isTrue);
      expect(view().asleep, isFalse);
      expect(view().session?.key, 'acp:$name/old');
      mode = 'switched';
      await controller.setModel('active');
      expect(view().error, isNull);
      expect(view().model, 'active');
      expect(view().effort, 'low');
      expect(container.read(agentChatDefaultsProvider(agent)).model, 'new-chat-only');

      expect(server.requests.where((r) => r['op'] == 'submit'), isEmpty);
      current = '';
      await controller.refreshSessionModels();
      expect(view().model, isNull);
      final late = Completer<void>();
      server.handlers['model'] = (req, socket) {
        unawaited(
          late.future.then(
            (_) => socket.push({
              'id': req['id'],
              'ok': true,
              'result': {'kind': 'switched'},
            }),
          ),
        );
      };
      final switching = controller.setModel('active');
      await Future<void>.delayed(Duration.zero);
      await controller.newChat();
      late.complete();
      await switching;
      expect(view().model, 'new-chat-only');
      expect(view().error, isNull);
    });
  }

  test('asleep chat stores pending mode without mutating global defaults and applies it on resume', () async {
    const host = HostRef.ssh('pc-asleep');
    final cache = await _temporaryTranscriptCache('agent_perm_test_');

    SharedPreferences.setMockInitialValues({
      'agent_defaults.ssh.pc-asleep.claude': jsonEncode({'mode': 'default'}),
      'agent_session.ssh.pc-asleep.claude': jsonEncode({'sessionId': 's-old', 'cwd': '/work', 'title': 'Old chat'}),
    });

    cache.write('ssh.pc-asleep', 'claude/s-old', [
      {'type': 'session.ready', 'permissionMode': 'default'},
      {'type': 'user.message', 'id': 'u1', 'seq': 1, 'time': 1, 'source': 'user', 'text': 'hello', 'blocks': <Object?>[]},
    ]);

    final server = FakeAgentServer();
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'not-live', 'message': 'session closed'},
    });
    // Simulate an updated Host that honors `open.mode` and returns syntheticBypass.
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(
        'claude',
        's-old',
        mode: (req['mode'] as String?) ?? 'default',
        syntheticBypass: req['mode'] == 'bypassPermissions',
      ),
    });
    server.handlers['submit'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': {'accepted': true}});

    final client = server.client();
    addTearDown(client.close);

    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice('claude')),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-asleep'),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);

    final chatSub = container.listen(agentChatProvider, (_, _) {});
    final defSub = container.listen(agentChatDefaultsProvider('claude'), (_, _) {});
    addTearDown(chatSub.close);
    addTearDown(defSub.close);
    await Future<void>.delayed(const Duration(milliseconds: 50));

    expect(container.read(agentChatProvider).asleep, isTrue);
    expect(container.read(agentChatDefaultsProvider('claude')).mode, 'default');

    // Setting pending mode on asleep chat updates controls without mutating global defaults.
    container.read(agentChatProvider.notifier).setPendingMode('bypassPermissions');

    final controls = container.read(agentChatControlsProvider);
    expect(controls.view.mode, 'bypassPermissions');
    expect(controls.view.capabilities.modes.map((m) => m.id), contains('bypassPermissions'));
    expect(container.read(agentChatDefaultsProvider('claude')).mode, 'default');

    // Sending a message wakes the conversation passing `mode: 'bypassPermissions'` in `open`.
    expect(await container.read(agentChatProvider.notifier).send('continue'), isTrue);

    final openReq = server.requests.singleWhere((r) => r['op'] == 'open');
    expect((openReq['target'] as Map)['kind'], 'resume');
    expect(openReq['mode'], 'bypassPermissions');
    // Host already applied open.mode -> no redundant `mode` op needed.
    expect(server.requests.where((r) => r['op'] == 'mode'), isEmpty);

    final view = container.read(agentChatProvider);
    expect((view.started, view.mode, view.syntheticBypass, view.isBypassMode), (true, 'bypassPermissions', true, true));
    expect(container.read(agentChatDefaultsProvider('claude')).mode, 'default');
  });

  test('asleep chat falls back to setMode on resume when an older Host ignores open.mode', () async {
    const host = HostRef.ssh('pc-asleep-old');
    final cache = await _temporaryTranscriptCache('agent_perm_old_');

    SharedPreferences.setMockInitialValues({
      'agent_defaults.ssh.pc-asleep-old.claude': jsonEncode({'mode': 'default'}),
      'agent_session.ssh.pc-asleep-old.claude': jsonEncode({'sessionId': 's-old2', 'cwd': '/work', 'title': 'Old'}),
    });

    cache.write('ssh.pc-asleep-old', 'claude/s-old2', [
      {'type': 'session.ready', 'permissionMode': 'default'},
      {'type': 'user.message', 'id': 'u1', 'seq': 1, 'time': 1, 'source': 'user', 'text': 'hi', 'blocks': <Object?>[]},
    ]);

    final server = FakeAgentServer();
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'not-live', 'message': 'session closed'},
    });
    // Older Host ignores `req['mode']` and returns default.
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment('claude', 's-old2', mode: 'default'),
    });
    server.handlers['mode'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    server.handlers['submit'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': {'accepted': true}});

    final client = server.client();
    addTearDown(client.close);

    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice('claude')),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-asleep-old'),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);

    final chatSub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(chatSub.close);
    await Future<void>.delayed(const Duration(milliseconds: 50));

    expect(container.read(agentChatProvider).asleep, isTrue);
    container.read(agentChatProvider.notifier).setPendingMode('plan');
    expect(await container.read(agentChatProvider.notifier).send('continue'), isTrue);

    expect(server.requests.where((r) => r['op'] == 'mode').map((r) => r['mode']), ['plan']);
    expect(container.read(agentChatProvider).mode, 'plan');
  });

  testWidgets('pickAgentMode sets pendingMode on asleep chat without touching global defaults', (tester) async {
    const host = HostRef.ssh('pc-pick');
    SharedPreferences.setMockInitialValues({
      'agent_defaults.ssh.pc-pick.claude': jsonEncode({'mode': 'default'}),
    });
    final asleepChat = _StaticAsleepChat();
    late WidgetRef capturedRef;
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentChatProvider.overrideWith(() => asleepChat),
        ],
        child: MaterialApp(
          home: Consumer(
            builder: (context, ref, _) {
              capturedRef = ref;
              ref.watch(agentChatProvider);
              ref.watch(agentChatDefaultsProvider('claude'));
              return const SizedBox.shrink();
            },
          ),
        ),
      ),
    );
    await tester.pump();
    expect(await pickAgentMode(capturedRef, 'bypassPermissions'), isNull);
    expect(asleepChat.pickedPending, 'bypassPermissions');
    expect(capturedRef.read(agentChatControlsProvider).view.mode, 'bypassPermissions');
    expect(capturedRef.read(agentChatDefaultsProvider('claude')).mode, 'default');
  });

  test('Pi default survives a simultaneous catalog update for the same host', () async {
    const host = HostRef.ssh('pi-race');
    const agent = 'acp:pi';
    SharedPreferences.setMockInitialValues({});
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final provider = agentHostDefaultsProvider((host: host, backend: agent));
    final defaults = container.read(provider.notifier);
    const caps = AgentSessionCapabilities(
      models: [AgentOption(id: 'custom/name', label: 'Name')],
    );
    await defaults.learn(caps);
    await Future.wait([defaults.pick(model: 'custom/name'), defaults.learn(caps)]);
    expect(container.read(provider).model, 'custom/name');
    expect((await readAgentChatDefaults(host, agent)).model, 'custom/name');
  });

  for (final confirmed in [true, false]) {
    test('Pi delayed catalog submits only after model and effort confirmation (confirmed=$confirmed)', () async {
      const agent = 'acp:pi';
      final host = HostRef.ssh('pi-new-$confirmed');
      final cache = await _temporaryTranscriptCache('pi-default-');
      SharedPreferences.setMockInitialValues({
        if (!confirmed)
          'agent_defaults.ssh.${host.id}.acp:pi': jsonEncode({
            'model': 'dsh-go-ant/flash',
            'learned': true,
            'effort': 'high',
          }),
      });
      final server = FakeAgentServer();
      var current = 'other/name';
      var depth = 'low';
      server.handlers['open'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': _attachment(agent, 'new')});
      server.handlers['capabilities'] = (req, s) => s.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'effort': {
            'current': depth,
            'levels': [
              for (final id in ['low', 'high']) {'id': id, 'label': id},
            ],
          },
          'models': {
            'current': current,
            'options': [
              for (final id in ['dsh-go-ant/flash', 'other/name']) {'id': id, 'label': 'Name'},
            ],
          },
        },
      });
      server.handlers['model'] = (req, s) {
        if (confirmed) current = req['model']! as String;
        s.push({
          'id': req['id'],
          'ok': true,
          'result': {'kind': 'switched'},
        });
      };
      server.handlers['effort'] = (req, s) {
        depth = req['effort']! as String;
        s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
      };
      server.handlers['submit'] = (req, s) => s.push({
        'id': req['id'],
        'ok': true,
        'result': {'accepted': true},
      });
      final client = server.client();
      addTearDown(client.close);
      final container = ProviderContainer(
        overrides: [
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
          agentTranscriptCacheProvider.overrideWithValue(cache),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: host.id),
            ),
          ),
        ],
      );
      addTearDown(container.dispose);
      final sub = container.listen(agentChatProvider, (_, _) {});
      addTearDown(sub.close);
      await Future<void>.delayed(const Duration(milliseconds: 30));
      // Queue the first pick before any session has supplied a catalog.
      // Send without waiting for storage, as when the sheet closes at once.
      final save = confirmed
          ? container.read(agentChatDefaultsProvider(agent).notifier).pick(model: 'dsh-go-ant/flash', effort: 'high')
          : null;
      expect(await container.read(agentChatProvider.notifier).send('hi'), confirmed);
      await save;
      if (!confirmed) {
        expect(
          server.requests.map((r) => r['op']),
          containsAllInOrder(['open', 'capabilities', 'model', 'capabilities']),
        );
        expect(server.requests.where((r) => r['op'] == 'submit' || r['op'] == 'effort'), isEmpty);
        expect(container.read(agentChatProvider).error, contains(appL10n.piConfigUnconfirmed));
        return;
      }
      expect((current, depth), ('dsh-go-ant/flash', 'high'));
      expect(
        server.requests.map((r) => r['op']),
        containsAllInOrder(['open', 'capabilities', 'model', 'capabilities', 'effort', 'capabilities', 'submit']),
      );
      expect(container.read(agentChatProvider).model, 'dsh-go-ant/flash');
    });
  }

  test('create passes default mode, setMode surfaces errors, and allowForSession switches to bypass with fallback', () async {
    const host = HostRef.ssh('pc-live');
    final cache = await _temporaryTranscriptCache('agent_perm_live_');

    SharedPreferences.setMockInitialValues({
      'agent_defaults.ssh.pc-live.claude': jsonEncode({'mode': 'acceptEdits'}),
    });

    final server = FakeAgentServer();
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment('claude', 's1', mode: (req['mode'] as String?) ?? 'default'),
    });
    server.handlers['submit'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': {'accepted': true}});

    var failNextMode = false;
    var settleOnBypass = true;
    server.handlers['mode'] = (req, s) {
      if (failNextMode) {
        s.push({'id': req['id'], 'ok': false, 'error': {'code': 'failed', 'message': 'root check refused'}});
        return;
      }
      final mode = req['mode']! as String;
      if (mode == 'bypassPermissions' && settleOnBypass) {
        s.push({
          'op': 'events',
          'key': 'claude/s1',
          'events': [
            {'type': 'permission.settled', 'requestId': 'p-new', 'outcome': 'allowed-once'},
          ],
        });
      }
      s.push({
        'id': req['id'],
        'ok': true,
        'result': settleOnBypass
            ? {'mode': mode, if (mode == 'bypassPermissions') 'synthetic': true}
            : <String, Object?>{},
      });
    };

    final client = server.client();
    addTearDown(client.close);

    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice('claude')),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-live')),
        ),
      ],
    );
    addTearDown(container.dispose);

    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);
    await Future<void>.delayed(const Duration(milliseconds: 30));

    // New chat passes saved default mode in `open`.
    expect(await container.read(agentChatProvider.notifier).send('hi'), isTrue);
    final openReq = server.requests.singleWhere((r) => r['op'] == 'open');
    expect((openReq['target'] as Map)['kind'], 'create');
    expect(openReq['mode'], 'acceptEdits');
    expect(container.read(agentChatProvider).mode, 'acceptEdits');

    // setMode failure surfaces user-facing error string and sets state.error without mutating mode.
    failNextMode = true;
    final err = await container.read(agentChatProvider.notifier).setMode('plan');
    expect(err, 'root check refused');
    expect(container.read(agentChatProvider).error, 'root check refused');
    expect(container.read(agentChatProvider).mode, 'acceptEdits');
    failNextMode = false;

    // Push a parked permission request, then call allowForSession on an updated Host (auto-settles).
    server.lastSocket!.push({
      'op': 'events',
      'key': 'claude/s1',
      'events': [
        {
          'type': 'permission.request',
          'request': {
            'requestId': 'p-new',
            'toolName': 'Bash',
            'options': [
              {'id': 'o1', 'kind': 'allow-once', 'label': 'Allow once'},
              {'id': 'o2', 'kind': 'reject', 'label': 'Reject'},
            ],
          },
        },
      ],
    });
    await Future<void>.delayed(const Duration(milliseconds: 20));
    final reqNew = container.read(agentChatProvider).approvals.single;
    expect(await container.read(agentChatProvider.notifier).allowForSession(reqNew), isNull);
    expect(
      (container.read(agentChatProvider).mode, container.read(agentChatProvider).syntheticBypass),
      ('bypassPermissions', true),
    );
    expect(server.requests.where((r) => r['op'] == 'permission'), isEmpty);

    // Older Host: setMode returns `{}` without settling -> allowForSession falls back to allow-once.
    settleOnBypass = false;
    server.lastSocket!.push({
      'op': 'events',
      'key': 'claude/s1',
      'events': [
        {
          'type': 'permission.request',
          'request': {
            'requestId': 'p-old',
            'toolName': 'Bash',
            'options': [
              {'id': 'o-once', 'kind': 'allow-once', 'label': 'Allow once'},
            ],
          },
        },
      ],
    });
    await Future<void>.delayed(const Duration(milliseconds: 20));
    final reqOld = container.read(agentChatProvider).approvals.single;
    expect(await container.read(agentChatProvider.notifier).allowForSession(reqOld), isNull);
    final permReqs = server.requests.where((r) => r['op'] == 'permission').toList();
    expect(permReqs, hasLength(1));
    expect((permReqs.single['requestId'], (permReqs.single['decision'] as Map)['kind']), ('p-old', 'allow-once'));
  });

  Future<({FakeAgentServer server, ProviderContainer container, AgentChatController controller})>
  openClaudeConfigHarness(
    String hostId, {
    required Map<String, Object?> Function(Map<String, Object?> req) openResult,
  }) async {
    final host = HostRef.ssh(hostId);
    final cache = await _temporaryTranscriptCache('agent_cfg_${hostId}_');
    SharedPreferences.setMockInitialValues({});

    final server = FakeAgentServer();
    server.handlers['open'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': openResult(req)});
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });

    final client = server.client();
    addTearDown(client.close);
    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice('claude')),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId)),
        ),
      ],
    );
    addTearDown(container.dispose);

    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);
    await Future<void>.delayed(const Duration(milliseconds: 30));

    return (server: server, container: container, controller: container.read(agentChatProvider.notifier));
  }

  test('voice sends an immediate turn once, never waking or retrying a closed agent', () async {
    final (:server, :container, :controller) = await openClaudeConfigHarness(
      'pc-call-live-only', openResult: (_) => _attachment('claude', 'live'),
    );
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'], 'ok': true, 'result': _attachment('claude', 'live'),
    });
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'], 'ok': false, 'error': {'code': 'not-live', 'message': 'closed'},
    });
    final ids = <String>[];
    expect(await controller.sendCallTurn('do not create', ids.add), isFalse);
    await controller.resume(const AgentSessionSummary(id: 'live', title: 'Test', cwd: '/work'));
    expect(container.read(agentChatProvider).started, isTrue);
    expect(await controller.sendCallTurn('/login', ids.add), isFalse);
    expect(await controller.sendCallTurn('hello', ids.add), isFalse);
    expect(container.read(agentChatProvider).pending, isNull);
    expect(container.read(agentChatProvider).asleep, isTrue);
    expect(await controller.sendCallTurn('do not wake', ids.add), isFalse);
    final sent = server.requests.where((r) => r['op'] == 'submit').single;
    expect(sent['placement'], 'turn');
    expect((sent['input'] as Map)['clientMessageId'], ids.single);
    expect(server.requests.where((r) => r['op'] == 'open' || r['op'] == 'auth'), isEmpty);
  });

  test('setMode failure leaves session mode unchanged and allows retry', () async {
    final (:server, :container, :controller) = await openClaudeConfigHarness(
      'pc-mode-retry',
      openResult: (_) => _attachment('claude', 's-mode', mode: 'default'),
    );
    var failMode = true;
    server.handlers['mode'] = (req, s) {
      if (failMode) {
        s.push({
          'id': req['id'],
          'ok': false,
          'error': {'code': 'failed', 'message': 'agent channel: mode timed out'},
        });
        return;
      }
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'mode': req['mode'], 'synthetic': false},
      });
    };

    expect(await controller.send('hi'), isTrue);
    expect(container.read(agentChatProvider).mode, 'default');
    expect(container.read(agentChatProvider).syntheticBypass, isFalse);

    final err = await controller.setMode('plan');
    expect(err, 'agent channel: mode timed out');
    final failedView = container.read(agentChatProvider);
    expect(failedView.error, 'agent channel: mode timed out');
    expect((failedView.mode, failedView.syntheticBypass), ('default', false));
    expect((failedView.started, failedView.asleep, failedView.session?.key), (true, false, 'claude/s-mode'));

    failMode = false;
    expect(await controller.setMode('plan'), isNull);
    final retriedView = container.read(agentChatProvider);
    expect(retriedView.error, isNull);
    expect((retriedView.mode, retriedView.syntheticBypass), ('plan', false));
    expect(server.requests.where((r) => r['op'] == 'mode').map((r) => r['mode']), ['plan', 'plan']);
  });

  test('setEffort failure leaves session effort unchanged and allows retry', () async {
    final (:server, :container, :controller) = await openClaudeConfigHarness(
      'pc-effort-retry',
      openResult: (_) => _attachment('claude', 's-effort', effort: 'low'),
    );
    var failEffort = true;
    server.handlers['effort'] = (req, s) {
      if (failEffort) {
        s.push({
          'id': req['id'],
          'ok': false,
          'error': {'code': 'failed', 'message': 'agent channel: effort timed out'},
        });
        return;
      }
      s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    };

    expect(await controller.send('hi'), isTrue);
    expect(container.read(agentChatProvider).effort, 'low');

    await controller.setEffort('high');
    final failedView = container.read(agentChatProvider);
    expect(failedView.error, 'agent channel: effort timed out');
    expect(failedView.effort, 'low');
    expect((failedView.started, failedView.asleep, failedView.session?.key), (true, false, 'claude/s-effort'));

    failEffort = false;
    await controller.setEffort('high');
    final retriedView = container.read(agentChatProvider);
    expect(retriedView.error, isNull);
    expect(retriedView.effort, 'high');
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['high', 'high']);
  });

  test('Pi effort switch trusts the capabilities readback and allows retry', () async {
    const agent = 'acp:pi';
    const hostId = 'pi-effort-readback';
    const host = HostRef.ssh(hostId);
    final cache = await _temporaryTranscriptCache('pi_effort_readback_');
    SharedPreferences.setMockInitialValues({});

    final server = FakeAgentServer();
    // The host's real effort only changes once it actually applies the switch.
    var actualEffort = 'low';
    var applyEffort = false;
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(agent, 's-effort', effort: actualEffort),
    });
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });
    server.handlers['capabilities'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'effort': {
          'current': actualEffort,
          'levels': [
            for (final id in ['low', 'medium', 'high']) {'id': id, 'label': id},
          ],
        },
      },
    });
    // The effort request itself succeeds even when the host keeps the old value.
    server.handlers['effort'] = (req, s) {
      if (applyEffort) actualEffort = req['effort']! as String;
      s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    };

    final client = server.client();
    addTearDown(client.close);
    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId)),
        ),
      ],
    );
    addTearDown(container.dispose);
    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);
    await Future<void>.delayed(const Duration(milliseconds: 30));
    final controller = container.read(agentChatProvider.notifier);

    expect(await controller.send('hi'), isTrue);
    expect(container.read(agentChatProvider).effort, 'low');
    final readsBefore = server.requests.where((r) => r['op'] == 'capabilities').length;

    // Request succeeds, but the readback still reports the old effort: the
    // readback wins, so the session keeps the old value and surfaces an error.
    await controller.setEffort('high');
    final stale = container.read(agentChatProvider);
    expect(stale.effort, 'low');
    expect(stale.error, isNotNull);
    expect(server.requests.where((r) => r['op'] == 'capabilities').length, greaterThan(readsBefore));

    // Retrying once the host actually applies it confirms via the readback.
    applyEffort = true;
    await controller.setEffort('high');
    final confirmed = container.read(agentChatProvider);
    expect(confirmed.effort, 'high');
    expect(confirmed.error, isNull);
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['high', 'high']);
  });

  test('late mode, compact and effort replies from a previous session do not affect a new session', () async {
    var openCount = 0;
    final (:server, :container, :controller) = await openClaudeConfigHarness(
      'pc-cross-session',
      openResult: (_) {
        openCount++;
        final second = openCount > 1;
        return second
            ? _attachment('claude', 's-second', mode: 'acceptEdits', effort: 'medium')
            : _attachment('claude', 's-first', effort: 'low');
      },
    );

    final effortSent = Completer<void>();
    final effortReply = Completer<void>();
    final modeSent = Completer<void>();
    final modeReply = Completer<void>();
    final compactSent = Completer<void>();
    final compactReply = Completer<void>();
    server.handlers['compact'] = (req, s) {
      compactSent.complete();
      unawaited(
        compactReply.future.then(
          (_) => s.push({
            'id': req['id'],
            'ok': false,
            'error': {'code': 'not-live', 'message': 'old session closed'},
          }),
        ),
      );
    };
    server.handlers['detach'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    server.handlers['effort'] = (req, s) {
      if (!effortSent.isCompleted) effortSent.complete();
      unawaited(effortReply.future.then((_) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}})));
    };
    server.handlers['mode'] = (req, s) {
      if (!modeSent.isCompleted) modeSent.complete();
      unawaited(
        modeReply.future.then(
          (_) => s.push({
            'id': req['id'],
            'ok': false,
            'error': {'code': 'not-live', 'message': 'old session closed'},
          }),
        ),
      );
    };

    expect(await controller.send('hi first'), isTrue);
    expect(container.read(agentChatProvider).session?.key, 'claude/s-first');

    final oldEffort = controller.setEffort('high');
    final oldMode = controller.setMode('plan');
    final oldCompact = controller.compact();
    await Future.wait([effortSent.future, modeSent.future, compactSent.future]);

    await controller.newChat();
    expect(await controller.send('hi second'), isTrue);
    expect(container.read(agentChatProvider).session?.key, 'claude/s-second');
    expect(container.read(agentChatProvider).effort, 'medium');

    effortReply.complete();
    await oldEffort;
    final afterEffort = container.read(agentChatProvider).effort;
    modeReply.complete();
    await oldMode;
    expect(afterEffort, 'medium');
    compactReply.complete();
    await oldCompact;

    final view = container.read(agentChatProvider);
    expect((view.started, view.asleep, view.session?.key), (true, false, 'claude/s-second'));
    expect((view.mode, view.effort, view.error), ('acceptEdits', 'medium', null));
  });

  test('repeated model switches in one session wait for the pending request and allow a later switch', () async {
    final (:server, :container, :controller) = await openClaudeConfigHarness(
      'pc-model-reentry',
      openResult: (_) => _attachment('claude', 's-model'),
    );
    expect(await controller.send('hi'), isTrue);
    expect(container.read(agentChatProvider).session?.key, 'claude/s-model');

    final requests = <Map<String, Object?>>[];
    final firstSent = Completer<void>();
    final firstReply = Completer<void>();
    server.handlers['model'] = (req, s) {
      requests.add(req);
      if (requests.length == 1) {
        if (!firstSent.isCompleted) firstSent.complete();
        unawaited(
          firstReply.future.then(
            (_) => s.push({
              'id': req['id'],
              'ok': true,
              'result': {'kind': 'switched'},
            }),
          ),
        );
        return;
      }
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };

    final first = controller.setModel('other');
    await firstSent.future.timeout(const Duration(seconds: 3));
    final same = controller.setModel('other');
    final different = controller.setModel('active');
    await Future<void>.delayed(Duration.zero);
    expect(requests, hasLength(1));

    firstReply.complete();
    await Future.wait([first, same, different]);
    await Future<void>.delayed(Duration.zero);
    expect(requests, hasLength(1));
    expect(container.read(agentChatProvider).model, 'other');
    expect(container.read(agentChatProvider).error, isNull);

    await controller.setModel('active');
    expect(requests, hasLength(2));
    expect(requests.last['key'], 'claude/s-model');
    expect(requests.last['model'], 'active');
    expect(container.read(agentChatProvider).model, 'active');
  });

  test('a replacement chat with the same session key owns a separate pending switch', () async {
    final (:server, :container, :controller) = await openClaudeConfigHarness(
      'pc-model-generation',
      openResult: (_) => _attachment('claude', 'reused'),
    );
    final replies = <void Function()>[];
    server.handlers['model'] = (req, socket) {
      replies.add(
        () => socket.push({
          'id': req['id'],
          'ok': true,
          'result': {'kind': 'switched'},
        }),
      );
    };
    expect(await controller.send('first'), isTrue);
    final old = controller.setModel('old');
    await Future<void>.delayed(Duration.zero);
    expect(replies, hasLength(1));
    await controller.newChat();
    expect(await controller.send('replacement'), isTrue);
    final current = controller.setModel('new');
    await Future<void>.delayed(Duration.zero);
    expect(replies, hasLength(2));
    replies.first();
    await old;
    expect(container.read(agentChatProvider).model, isNot('old'));
    expect(controller.pendingModelRequest, isNotNull);
    await controller.setModel('overlap');
    expect(replies, hasLength(2));
    replies.last();
    await current;
    expect(container.read(agentChatProvider).model, 'new');
    expect(controller.pendingModelRequest, isNull);
  });

  test('only explicit agent login failures surface sign-in guidance; gateway and content errors stay raw', () async {
    const agent = 'acp:devin';
    final cases = [
      ('login-required', 'vendor raw token failure 0x7788', true),
      ('failed', '要求先登录后才能继续', true),
      ('failed', 'Agent is not logged in', true),
      ('gateway/login-required', 'gateway authentication failed', false),
      ('bad-request', 'unauthorized sensitive content', false),
      ('failed', 'permission denied by the workspace', false),
      ('acp-refused', 'requires authentication now', false),
    ];
    var index = 0;
    for (final (code, rawMessage, signIn) in cases) {
      final host = HostRef.ssh('pc-login-required-${index++}');
      final cache = await _temporaryTranscriptCache('agent_login_required_');
      SharedPreferences.setMockInitialValues({});
      final server = FakeAgentServer();
      server.handlers['open'] = (req, s) => s.push({
        'id': req['id'],
        'ok': false,
        'error': {'code': code, 'message': rawMessage},
      });
      final client = server.client();
      final container = ProviderContainer(
        overrides: [
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
          agentTranscriptCacheProvider.overrideWithValue(cache),
          agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: host.id),
            ),
          ),
        ],
      );
      final sub = container.listen(agentChatProvider, (_, _) {});
      await Future<void>.delayed(const Duration(milliseconds: 30));
      final ok = await container.read(agentChatProvider.notifier).send('hello');
      final view = container.read(agentChatProvider);
      expect(ok, isFalse, reason: '$code / $rawMessage');
      expect(view.error, signIn ? appL10n.agentOpenSignIn(agent) : rawMessage, reason: '$code / $rawMessage');
      sub.close();
      container.dispose();
      await client.close();
    }
  });

  test('resume login-required failure surfaces sign-in guidance on the saved conversation', () async {
    const agent = 'acp:kiro';
    const host = HostRef.ssh('pc-resume-login-required');
    final cache = await _temporaryTranscriptCache('agent_resume_login_');
    SharedPreferences.setMockInitialValues({
      'agent_session.ssh.pc-resume-login-required.acp:kiro': jsonEncode({
        'sessionId': 's-k',
        'cwd': '/work',
        'title': 'Old Kiro',
      }),
    });
    cache.write('ssh.pc-resume-login-required', '$agent/s-k', [
      {
        'type': 'user.message',
        'id': 'u1',
        'seq': 1,
        'time': 1,
        'source': 'user',
        'text': 'cached',
        'blocks': <Object?>[],
      },
    ]);
    final server = FakeAgentServer();
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'not-live', 'message': 'closed'},
    });
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'login-required', 'message': 'requires authentication'},
    });
    final client = server.client();
    addTearDown(client.close);
    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: host.id),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);
    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);
    await Future<void>.delayed(const Duration(milliseconds: 60));
    final controller = container.read(agentChatProvider.notifier);
    await controller.wake();
    final view = container.read(agentChatProvider);
    expect(view.error, appL10n.agentOpenSignIn(agent));
    expect(view.error, isNot(contains('requires authentication')));
    expect(view.asleep, isTrue);
  });

  test('a resume carrying only session.ready keeps already cached message history', () async {
    const agent = 'acp:devin';
    const host = HostRef.ssh('pc-empty-acp-resume');
    final cache = await _temporaryTranscriptCache('agent_empty_resume_');
    SharedPreferences.setMockInitialValues({
      'agent_session.ssh.pc-empty-acp-resume.acp:devin': jsonEncode({
        'sessionId': 's-keep',
        'cwd': '/work',
        'title': 'Kept history',
      }),
    });
    cache.write('ssh.pc-empty-acp-resume', '$agent/s-keep', [
      {'type': 'session.ready'},
      {
        'type': 'user.message',
        'id': 'u1',
        'seq': 1,
        'time': 1,
        'source': 'user',
        'text': 'first cached',
        'blocks': <Object?>[],
      },
      {
        'type': 'user.message',
        'id': 'u2',
        'seq': 2,
        'time': 2,
        'source': 'user',
        'text': 'second cached',
        'blocks': <Object?>[],
      },
    ]);
    final server = FakeAgentServer();
    server.handlers['attach'] = (req, s) => s.push({
      'id': req['id'],
      'ok': false,
      'error': {'code': 'not-live', 'message': 'closed'},
    });
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(
        agent,
        's-keep',
        events: const [
          {'type': 'session.ready'},
        ],
      ),
    });
    final client = server.client();
    addTearDown(client.close);
    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: host.id),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);
    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);
    await Future<void>.delayed(const Duration(milliseconds: 60));
    final controller = container.read(agentChatProvider.notifier);
    final before = container.read(agentChatProvider);
    expect(before.asleep, isTrue);
    expect(before.items, isNotEmpty);
    await controller.wake();
    final after = container.read(agentChatProvider);
    expect(after.started, isTrue);
    expect(after.session?.key, '$agent/s-keep');
    expect(after.items, hasLength(before.items.length));
    expect(identical(after.items.first, before.items.first), isTrue, reason: 'transcript must not be reset');
  });

  test('ACP effort switch trusts capabilities readback and allows retry (Devin)', () async {
    const agent = 'acp:devin';
    const hostId = 'devin-effort-readback';
    const host = HostRef.ssh(hostId);
    final cache = await _temporaryTranscriptCache('devin_effort_readback_');
    SharedPreferences.setMockInitialValues({});

    final server = FakeAgentServer();
    var actualEffort = 'low';
    var applyEffort = false;
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(agent, 's-effort', effort: actualEffort),
    });
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });
    server.handlers['capabilities'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'effort': {
          'current': actualEffort,
          'levels': [
            for (final id in ['low', 'medium', 'high']) {'id': id, 'label': id},
          ],
        },
      },
    });
    server.handlers['effort'] = (req, s) {
      if (applyEffort) actualEffort = req['effort']! as String;
      s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    };

    final client = server.client();
    addTearDown(client.close);
    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _FixedHost(host)),
        agentBackendChoiceProvider.overrideWith(() => _FixedChoice(agent)),
        agentTranscriptCacheProvider.overrideWithValue(cache),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId)),
        ),
      ],
    );
    addTearDown(container.dispose);
    final sub = container.listen(agentChatProvider, (_, _) {});
    addTearDown(sub.close);
    await Future<void>.delayed(const Duration(milliseconds: 30));
    final controller = container.read(agentChatProvider.notifier);

    expect(await controller.send('hi'), isTrue);
    expect(container.read(agentChatProvider).effort, 'low');
    final readsBefore = server.requests.where((r) => r['op'] == 'capabilities').length;

    await controller.setEffort('high');
    final stale = container.read(agentChatProvider);
    expect(stale.effort, 'low');
    expect(stale.error, appL10n.agentEffortUnconfirmed);
    expect(server.requests.where((r) => r['op'] == 'capabilities').length, greaterThan(readsBefore));

    applyEffort = true;
    await controller.setEffort('high');
    final confirmed = container.read(agentChatProvider);
    expect(confirmed.effort, 'high');
    expect(confirmed.error, isNull);
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['high', 'high']);
  });
}
