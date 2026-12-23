import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart' show appL10n;
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/agent_transcript_cache.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_effort_picker.dart';
import 'package:dsh_app/ui/chat/agent/agent_model_sheet.dart';
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import 'fake_agent_server.dart';

const _backendId = 'acp:pi';
const _openKey = ValueKey('open-agent-model-sheet');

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

void main() {
  setUpAll(loadTestFonts);

  // A blank chat: no session is opened and preferences start empty, so the
  // sheet must offer the enabled Pi channels' models and a pick may only store
  // a new-chat default — never open, switch or submit on the Host.
  Future<({FakeAgentServer server, ProviderContainer container})> mountNewChat(
    WidgetTester tester,
    String hostId, {
    required ModelChannels? channels,
    String backend = _backendId,
    ModelChannels Function()? readChannels,
    Map<String, Object> initialPrefs = const {},
  }) async {
    usePhoneView(tester);
    final host = HostRef.ssh(hostId);
    final tempDir = (await tester.runAsync(() => Directory.systemTemp.createTemp('pi_new_chat_${hostId}_')))!;
    addTearDown(() => tester.runAsync(() => tempDir.delete(recursive: true)));
    SharedPreferences.setMockInitialValues(initialPrefs);

    final server = FakeAgentServer();
    server.handlers['open'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    server.handlers['model'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'kind': 'switched'},
    });
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });

    final client = server.client();
    addTearDown(client.close);
    final snapshot = AgentBackendsSnapshot(
      backends: [AgentBackendInfo(id: backend, label: backend, acp: backend.startsWith('acp:'), installed: true)],
      live: const [],
    );
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                key: _openKey,
                onPressed: () => unawaited(showAgentModelSheet(context)),
                child: const Text('open'),
              ),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(backend)),
          agentTranscriptCacheProvider.overrideWithValue(AgentTranscriptCache(root: () async => tempDir)),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId),
            ),
          ),
          agentBackendsProvider.overrideWith((_) async => snapshot),
          modelChannelsProvider.overrideWith((_) async => readChannels?.call() ?? channels),
        ],
      ),
    );
    await pumpFrames(tester, 3);
    final container = ProviderScope.containerOf(tester.element(find.byKey(_openKey)));
    container.read(agentChatProvider);
    await pumpFrames(tester, 4);
    return (server: server, container: container);
  }

  Future<void> openSheet(WidgetTester tester) async {
    await tester.tap(find.byKey(_openKey));
    await pumpFrames(tester, 4);
  }

  testWidgets('older Pi hosts refresh endpoints before a new chat, keeping provider-qualified IDs', (tester) async {
    final (:server, :container) = await mountNewChat(
      tester,
      'pi-legacy',
      channels: null,
      initialPrefs: {
        'agent_defaults.ssh.pi-legacy.acp:pi': jsonEncode({
          'learned': true,
          'models': [
            {'id': 'dsh-go-one/retired', 'label': 'Old'},
            {'id': 'external/shared', 'label': 'Signed in'},
          ],
        }),
      },
    );
    var models = 'shared, org/original';
    server.handlers['api-keys'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'backend': 'acp:pi',
        'keys': [
          {'id': 'one', 'name': 'One', 'model': models},
          {'id': 'two', 'name': 'Two', 'model': 'shared'},
        ],
      },
    });
    await openSheet(tester);
    SessionModelPicker picker() => tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
    expect(
      picker().models.map((m) => m.id),
      unorderedEquals(['external/shared', 'dsh-go-one/shared', 'dsh-go-one/org/original', 'dsh-go-two/shared']),
    );
    final oldPick = picker().onPick!;
    models = 'org/fresh, org/fresh, ';
    await tester.tap(find.byKey(const ValueKey('agent-session-model-refresh')));
    await pumpFrames(tester, 5);
    expect(
      picker().models.map((m) => m.id),
      unorderedEquals(['external/shared', 'dsh-go-one/org/fresh', 'dsh-go-two/shared']),
    );
    oldPick('dsh-go-one/shared');
    await pumpFrames(tester, 2);
    expect(container.read(agentChatDefaultsProvider(_backendId)).model, isNull);
    await tester.tap(find.byKey(const ValueKey('dsh-go-one/org/fresh')));
    await pumpFrames(tester, 4);
    expect(container.read(agentChatDefaultsProvider(_backendId)).model, 'dsh-go-one/org/fresh');
    expect(server.requests.where((r) => ['open', 'model', 'submit'].contains(r['op'])), isEmpty);
  });

  testWidgets('a failed Pi endpoint read cannot bring back a retired provider; retry reloads the list', (tester) async {
    final (:server, :container) = await mountNewChat(
      tester,
      'pi-retry',
      channels: null,
      initialPrefs: {
        'agent_defaults.ssh.pi-retry.acp:pi': jsonEncode({
          'learned': true,
          'models': [
            {'id': 'dsh-go-one/retired', 'label': 'Old'},
          ],
        }),
      },
    );
    var reads = 0;
    server.handlers['api-keys'] = (req, socket) {
      final ok = ++reads > 1;
      socket.push({
        'id': req['id'],
        'ok': ok,
        if (!ok) 'error': {'code': 'unavailable', 'message': 'offline'},
        if (ok)
          'result': {
            'backend': 'acp:pi',
            'keys': [
              {'id': 'one', 'name': 'One', 'model': 'replacement'},
            ],
          },
      });
    };
    await openSheet(tester);
    expect(container.read(piDefaultModelsProvider), isEmpty);
    expect(find.text('Old'), findsNothing);
    await tester.tap(find.byKey(const ValueKey('agent-session-model-refresh')));
    await pumpFrames(tester, 6);
    expect(container.read(piDefaultModelsProvider).single.id, 'dsh-go-one/replacement');
    expect(container.read(agentChatProvider).started, isFalse);
  });

  testWidgets('a fresh agy catalog replaces old models and refreshes before creating any session', (tester) async {
    const backend = 'acp:agy';
    final (:server, :container) = await mountNewChat(
      tester,
      'agy-list',
      backend: backend,
      channels: const ModelChannels(),
      initialPrefs: {
        'agent_defaults.ssh.agy-list.acp:agy': jsonEncode({
          'learned': true,
          'models': [
            {'id': 'retired', 'label': 'Retired'},
          ],
        }),
      },
    );
    var calls = 0;
    server.handlers['agy-models'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'models': [
          {
            'id': 'gemini-helium',
            'label': 'Gemini Helium',
            'efforts': ['high', 'medium'],
          },
          {
            'id': 'new-${++calls}',
            'label': 'New',
            'efforts': ['low'],
          },
        ],
      },
    });
    await openSheet(tester);
    SessionModelPicker picker() => tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
    expect(picker().models.map((m) => m.id), ['gemini-helium', 'new-1']);
    final view = container.read(agentChatControlsProvider).view;
    expect((view.model, view.effort), ('gemini-helium', 'high'));
    expect(view.capabilities.efforts.map((e) => e.id), ['medium', 'high']);
    await tester.tap(find.byKey(const ValueKey('agent-session-model-refresh')));
    await pumpFrames(tester, 4);
    expect(picker().models.map((m) => m.id), ['gemini-helium', 'new-2']);
    await tester.tap(find.byKey(const ValueKey('new-2')));
    await pumpFrames(tester, 3);
    expect(container.read(agentChatControlsProvider).view.capabilities.efforts.single.id, 'low');
    expect((await readAgentChatDefaults(const HostRef.ssh('agy-list'), backend)).model, 'new-2');
    expect(server.requests.where((r) => ['open', 'model', 'submit'].contains(r['op'])), isEmpty);
  });

  test('agy preserves manual choices and resolves both ACP formats', () {
    const helium = AgentOption(id: 'gemini-helium', label: 'Helium');
    const other = AgentOption(id: 'other', label: 'Other');
    const combined = AgentOption(id: 'gemini-helium-high', label: 'Helium High');
    expect(agyChoice(const AgentChatDefaults(), [other]), (model: null, effort: null));
    expect(agyChoice(const AgentChatDefaults(), [combined]), (model: combined.id, effort: null));
    expect(agyChoice(const AgentChatDefaults(model: 'other', effort: 'low'), [helium, other]), (
      model: 'other',
      effort: 'low',
    ));
    expect(agyChoice(const AgentChatDefaults(model: 'gemini-helium-medium'), [helium]), (
      model: helium.id,
      effort: 'medium',
    ));
  });

  for (final confirm in [true, false]) {
    testWidgets('agy verifies live Helium and effort before first prompt (confirmed=$confirm)', (tester) async {
      const backend = 'acp:agy';
      final (:server, :container) = await mountNewChat(
        tester,
        'agy-new-$confirm',
        backend: backend,
        channels: const ModelChannels(),
      );
      var model = 'gemini-4-neon';
      var effort = 'low';
      server.handlers['open'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'key': '$backend/new',
          'backendId': backend,
          'sessionId': 'new',
          'cwd': '/work',
          'status': 'idle',
          'capabilities': const {},
          'events': const [],
        },
      });
      server.handlers['capabilities'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'models': {
            'current': model,
            'options': [
              {'id': 'gemini-helium'},
              {'id': 'gemini-4-neon'},
            ],
          },
          'effort': {
            'current': effort,
            'levels': [
              {'id': 'high'},
              {'id': 'low'},
            ],
          },
        },
      });
      server.handlers['model'] = (req, socket) {
        model = req['model'] as String;
        socket.push({
          'id': req['id'],
          'ok': true,
          'result': {'kind': 'switched'},
        });
      };
      server.handlers['effort'] = (req, socket) {
        if (confirm) effort = req['effort'] as String;
        socket.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
      };
      expect(await container.read(agentChatProvider.notifier).send('hello'), confirm);
      expect(model, 'gemini-helium');
      expect(effort, confirm ? 'high' : 'low');
      expect(
        server.requests.map((r) => r['op']),
        containsAllInOrder(['open', 'capabilities', 'model', 'capabilities', 'effort', 'capabilities']),
      );
      expect(server.requests.where((r) => r['op'] == 'submit'), hasLength(confirm ? 1 : 0));
    });
  }

  for (final (backend, prefix) in [('codex', ''), ('acp:opencode', 'dsh-go-new/'), ('acp:pi', 'deepseek/')]) {
    testWidgets('an open $backend picker replaces the old catalog on provider change', (tester) async {
      ModelChannels channel(String id, String model) => ModelChannels(
        channels: [
          ModelChannel(
            id: id,
            name: id,
            models: [model],
            uses: {backend},
            piModelProvider: backend == 'acp:pi' ? 'deepseek' : null,
          ),
        ],
      );
      var active = channel('old', 'old-only');
      final (:server, :container) = await mountNewChat(
        tester,
        'refresh',
        backend: backend,
        channels: active,
        readChannels: () => active,
      );
      await openSheet(tester);
      SessionModelPicker picker() => tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
      expect(picker().models.single.id, endsWith('old-only'));
      final stale = picker().onPick!;
      active = channel('new', 'org/fresh');
      container.invalidate(modelChannelsProvider);
      await pumpFrames(tester, 4);
      expect(picker().models.map((m) => m.id), ['${prefix}org/fresh']);
      stale(
        backend == 'codex'
            ? 'old-only'
            : backend == 'acp:pi'
            ? 'deepseek/old-only'
            : 'dsh-go-old/old-only',
      );
      await pumpFrames(tester);
      expect(container.read(agentChatDefaultsProvider(backend)).model, isNull);
      await tester.tap(find.byKey(ValueKey('${prefix}org/fresh')));
      await pumpFrames(tester, 4);
      final saved = await readAgentChatDefaults(const HostRef.ssh('refresh'), backend);
      expect(saved.model, '${prefix}org/fresh');
      expect(server.requests.where((r) => ['open', 'model', 'submit'].contains(r['op'])), isEmpty);
    });
  }

  for (final backend in ['codex', 'acp:opencode']) {
    for (final confirmed in [false, true]) {
      testWidgets('$backend verifies the first provider pick before submitting (confirmed=$confirmed)', (tester) async {
        final (:server, :container) = await mountNewChat(
          tester,
          'first-pick-$confirmed',
          backend: backend,
          channels: ModelChannels(
            channels: [
              ModelChannel(id: 'relay', name: 'Relay', models: const ['vendor/model'], uses: {backend}),
            ],
          ),
        );
        final wanted = backend == 'codex' ? 'vendor/model' : 'dsh-go-relay/vendor/model';
        var current = 'old/model';
        server.handlers['open'] = (req, socket) => socket.push({
          'id': req['id'],
          'ok': true,
          'result': {
            'key': '$backend/new',
            'backendId': backend,
            'sessionId': 'new',
            'cwd': '/work',
            'status': 'idle',
            'capabilities': const {},
            'events': const [],
          },
        });
        server.handlers['capabilities'] = (req, socket) => socket.push({
          'id': req['id'],
          'ok': true,
          'result': {
            'models': {
              'current': current,
              'options': [
                {'id': wanted, 'label': 'Model'},
              ],
            },
          },
        });
        server.handlers['model'] = (req, socket) {
          expect(req['model'], wanted);
          if (confirmed) current = wanted;
          socket.push({
            'id': req['id'],
            'ok': true,
            'result': {'kind': 'switched'},
          });
        };
        await openSheet(tester);
        await tester.tap(find.byKey(ValueKey(wanted)));
        await pumpFrames(tester, 3);
        expect(await container.read(agentChatProvider.notifier).send('first message'), confirmed);
        expect(
          server.requests.map((r) => r['op']),
          containsAllInOrder(['open', 'capabilities', 'model', 'capabilities']),
        );
        expect(server.requests.where((r) => r['op'] == 'submit'), hasLength(confirmed ? 1 : 0));
        expect(container.read(agentChatProvider).model, current);
      });
    }
  }

  testWidgets('changing providers during first model confirmation returns the draft and clears pending', (
    tester,
  ) async {
    const host = HostRef.ssh('delayed-pick');
    final (:server, :container) = await mountNewChat(
      tester,
      host.id,
      backend: 'codex',
      channels: const ModelChannels(),
    );
    final defaults = container.read(agentHostDefaultsProvider((host: host, backend: 'codex')).notifier);
    await defaults.pick(model: 'selected');
    server.handlers['open'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'key': 'codex/new',
        'backendId': 'codex',
        'sessionId': 'new',
        'cwd': '/work',
        'status': 'idle',
        'capabilities': {
          'models': {
            'current': 'other',
            'options': [
              {'id': 'selected'},
            ],
          },
        },
        'events': const [],
      },
    });
    final reply = Completer<void>();
    var waiting = false;
    server.handlers['model'] = (req, socket) {
      waiting = true;
      unawaited(
        reply.future.then(
          (_) => socket.push({
            'id': req['id'],
            'ok': true,
            'result': {'kind': 'switched'},
          }),
        ),
      );
    };
    // Keep the conversation observed as it is while the composer is on screen.
    final subscription = container.listen(agentChatProvider, (_, _) {});
    addTearDown(subscription.close);
    final sent = container.read(agentChatProvider.notifier).send('keep this draft');
    await pumpFrames(tester, 4);
    expect(waiting, isTrue);
    await defaults.resetModels();
    await pumpFrames(tester);
    reply.complete();
    await pumpFrames(tester);
    expect(await sent, isFalse);
    expect(container.read(agentChatProvider).pending, isNull);
    expect(container.read(agentChatProvider).error, isNotNull);
    expect(server.requests.where((r) => r['op'] == 'submit'), isEmpty);
  });

  testWidgets('a real channel save removes obsolete defaults without clearing a different Pi login', (tester) async {
    const original = ModelChannel(id: 'relay', name: 'Relay', models: ['same'], uses: {'acp:pi', 'codex'});
    var active = const ModelChannels(channels: [original]);
    final (:server, :container) = await mountNewChat(tester, 'edited', channels: active, readChannels: () => active);
    const host = HostRef.ssh('edited');
    final pi = container.read(agentHostDefaultsProvider((host: host, backend: 'acp:pi')).notifier);
    final codex = container.read(agentHostDefaultsProvider((host: host, backend: 'codex')).notifier);
    const caps = AgentSessionCapabilities(
      models: [
        AgentOption(id: 'other/same', label: 'Other'),
        AgentOption(id: 'dsh-go-relay/same', label: 'Old'),
      ],
    );
    await pi.learn(caps);
    await pi.pick(model: 'other/same', effort: 'high');
    await codex.learn(
      const AgentSessionCapabilities(
        models: [AgentOption(id: 'same', label: 'Old')],
      ),
    );
    await codex.pick(model: 'same', mode: 'read-only', effort: 'high');
    await openSheet(tester);
    server.handlers['channel-save'] = (req, socket) {
      active = const ModelChannels(
        channels: [
          ModelChannel(id: 'relay', name: 'Relay', models: ['fresh'], uses: {'acp:pi', 'codex'}),
        ],
      );
      socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'channel': {
            'id': 'relay',
            'name': 'Relay',
            'models': ['fresh'],
            'uses': ['acp:pi', 'codex'],
          },
        },
      });
    };
    await container
        .read(modelChannelActionsProvider)
        .save(id: 'relay', name: 'Relay', endpoints: const {'openai': 'https://example.org'}, models: const ['fresh']);
    await pumpFrames(tester, 4);
    final picker = tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
    expect(picker.models.map((m) => m.id), ['other/same', 'dsh-go-relay/fresh']);
    expect(picker.current, 'other/same');
    expect((await pi.forNewChat()).effort, 'high');
    final changed = await codex.forNewChat();
    expect((changed.model, changed.effort, changed.mode), (null, null, 'read-only'));
    expect(changed.models, isEmpty);
    await pi.pick(model: 'dsh-go-relay/fresh', effort: 'low');
    server.handlers['channel-use'] = (req, socket) {
      active = const ModelChannels();
      socket.push({
        'id': req['id'],
        'ok': true,
        'result': {
          'channel': {
            'id': 'relay',
            'name': 'Relay',
            'models': ['fresh'],
            'uses': ['codex'],
          },
        },
      });
    };
    await container.read(modelChannelActionsProvider).use('relay', 'acp:pi', on: false);
    await pumpFrames(tester, 4);
    final disabled = await pi.forNewChat();
    expect((disabled.model, disabled.effort), (null, null));
    expect(disabled.models.single.id, 'other/same');
    expect(tester.widget<SessionModelPicker>(find.byType(SessionModelPicker)).models.single.id, 'other/same');
  });

  testWidgets('a blank Pi chat lists enabled channel models and a pick only saves the default', (tester) async {
    final (:server, :container) = await mountNewChat(
      tester,
      'pc-pi-new',
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['m1', 'm2'], uses: {'acp:pi'}),
          ModelChannel(id: 'beta', name: 'Beta', models: ['mx'], uses: {'acp:opencode'}),
        ],
      ),
    );
    expect(container.read(agentChatProvider).started, isFalse);

    await openSheet(tester);
    final picker = tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
    // The enabled channel's full model ids are offered; the unchecked one is not.
    expect(picker.models.map((m) => m.id), ['dsh-go-alpha/m1', 'dsh-go-alpha/m2']);
    expect(find.byKey(const ValueKey('dsh-go-beta/mx')), findsNothing);

    int countOp(String op) => server.requests.where((r) => r['op'] == op).length;
    await tester.tap(find.byKey(const ValueKey('dsh-go-alpha/m2')));
    await pumpFrames(tester, 4);

    expect(container.read(agentChatDefaultsProvider(_backendId)).model, 'dsh-go-alpha/m2');
    expect(countOp('open'), 0);
    expect(countOp('model'), 0);
    expect(countOp('submit'), 0);
    expect(container.read(agentChatProvider).started, isFalse);
  });

  testWidgets('a blank Pi chat offers the configured depths and saves the first pick before any ACP catalog', (
    tester,
  ) async {
    const host = 'pi-first-effort';
    final (:server, :container) = await mountNewChat(
      tester,
      host,
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'ant', name: 'Ant', models: ['flash'], piReasoningModels: ['flash'], uses: {'acp:pi'}),
        ],
      ),
    );
    await openSheet(tester);
    await tester.tap(find.byKey(const ValueKey('dsh-go-ant/flash')));
    await pumpFrames(tester);
    expect(container.read(agentChatControlsProvider).view.capabilities.efforts.map((e) => e.id), [
      'off',
      'minimal',
      'low',
      'medium',
      'high',
      'xhigh',
      'max',
    ]);
    expect(find.text('超高'), findsOneWidget);
    await tester.tap(find.text('最高'));
    await pumpFrames(tester, 10);
    final saved = await readAgentChatDefaults(const HostRef.ssh(host), _backendId);
    expect((saved.model, saved.effort, saved.learned), ('dsh-go-ant/flash', 'max', false));
    await openSheet(tester);
    await tester.tap(find.text('默认'));
    await pumpFrames(tester, 10);
    final cleared = await readAgentChatDefaults(const HostRef.ssh(host), _backendId);
    expect((cleared.model, cleared.effort), ('dsh-go-ant/flash', null));
    expect(container.read(agentChatDefaultsProvider(_backendId)).effort, isNull);
    expect(server.requests.where((r) => ['open', 'model', 'effort', 'submit'].contains(r['op'])), isEmpty);
  });

  testWidgets('live Pi omits the default depth and only switches via confirmed effort ids', (tester) async {
    const host = 'pi-live-no-default';
    final (:server, :container) = await mountNewChat(
      tester,
      host,
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'ant', name: 'Ant', models: ['flash'], piReasoningModels: ['flash'], uses: {'acp:pi'}),
        ],
      ),
    );
    var currentEffort = 'max';
    Map<String, Object?> liveCaps() => {
      'models': {
        'current': 'dsh-go-ant/flash',
        'options': [
          {'id': 'dsh-go-ant/flash', 'label': 'Flash'},
        ],
      },
      'effort': {
        'current': currentEffort,
        'levels': [
          for (final id in ['off', 'minimal', 'low', 'medium', 'high', 'xhigh', 'max']) {'id': id, 'label': id},
        ],
      },
    };
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'key': 'acp:pi/live',
        'backendId': 'acp:pi',
        'sessionId': 'live',
        'cwd': '/work',
        'status': 'idle',
        'capabilities': liveCaps(),
        'events': const <Object?>[],
      },
    });
    server.handlers['capabilities'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': liveCaps()});
    server.handlers['effort'] = (req, s) {
      currentEffort = req['effort'] as String;
      s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    };
    expect(await container.read(agentChatProvider.notifier).send('hi'), isTrue);
    await pumpFrames(tester, 3);
    expect(container.read(agentChatProvider).started, isTrue);

    await openSheet(tester);
    final picker = tester.widget<AgentEffortPicker>(find.byType(AgentEffortPicker));
    expect(picker.includeDefault, isFalse);
    expect(find.text('默认'), findsNothing);

    await tester.tap(find.text(appL10n.viewModelThinkingHigh));
    await pumpFrames(tester, 12);
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['high']);
    expect(container.read(agentChatProvider).effort, 'high');
    expect(currentEffort, 'high');
  });

  testWidgets('a queued effort cannot leak into a Pi endpoint without thinking', (tester) async {
    final (:container, :server) = await mountNewChat(
      tester,
      'pi-pending-effort',
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['plain'], uses: {'acp:pi'}),
        ],
      ),
    );
    await openSheet(tester);
    final defaults = container.read(agentChatDefaultsProvider(_backendId).notifier);
    await defaults.learn(
      const AgentSessionCapabilities(
        efforts: [
          AgentOption(id: 'off', label: 'Off'),
          AgentOption(id: 'high', label: 'High'),
        ],
      ),
    );
    await Future.wait([defaults.pick(effort: 'high'), defaults.pick(model: 'dsh-go-alpha/plain')]);
    await pumpFrames(tester);
    final snapshot = await readAgentChatDefaults(const HostRef.ssh('pi-pending-effort'), _backendId);
    expect(snapshot.model, 'dsh-go-alpha/plain');
    expect(snapshot.effort, isNull);
    expect(container.read(agentChatControlsProvider).view.capabilities.efforts.map((e) => e.id), ['off']);
    expect(server.requests.where((r) => ['open', 'model', 'submit'].contains(r['op'])), isEmpty);
  });

  testWidgets('the saved new-chat default shows on reopen and further picks stay local', (tester) async {
    final (:server, :container) = await mountNewChat(
      tester,
      'pc-pi-new-reopen',
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['m1', 'm2'], uses: {'acp:pi'}),
        ],
      ),
    );
    await openSheet(tester);
    await tester.tap(find.byKey(const ValueKey('dsh-go-alpha/m1')));
    await pumpFrames(tester, 4);
    expect(container.read(agentChatDefaultsProvider(_backendId)).model, 'dsh-go-alpha/m1');

    await tester.binding.handlePopRoute();
    await pumpFrames(tester, 4);
    await openSheet(tester);
    expect(tester.widget<SessionModelPicker>(find.byType(SessionModelPicker)).current, 'dsh-go-alpha/m1');

    await tester.tap(find.byKey(const ValueKey('dsh-go-alpha/m2')));
    await pumpFrames(tester, 4);
    expect(container.read(agentChatDefaultsProvider(_backendId)).model, 'dsh-go-alpha/m2');
    expect(server.requests.where((r) => ['open', 'model', 'submit'].contains(r['op'])), isEmpty);
    expect(container.read(agentChatProvider).started, isFalse);
  });

  testWidgets('a blank Pi chat with empty catalog hides an unchecked saved default and old high effort', (
    tester,
  ) async {
    const hostId = 'pc-pi-empty-catalog';
    final (:server, :container) = await mountNewChat(
      tester,
      hostId,
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: [], uses: {'acp:pi'}),
        ],
      ),
      initialPrefs: {
        'agent_defaults.ssh.$hostId.$_backendId': jsonEncode({
          'model': 'dsh-go-alpha/old',
          'effort': 'high',
          'learned': true,
          'models': const [
            {'id': 'dsh-go-alpha/old', 'label': 'Old'},
          ],
          'efforts': const [
            {'id': 'off', 'label': 'Off'},
            {'id': 'high', 'label': 'High'},
          ],
        }),
      },
    );

    await openSheet(tester);
    expect(find.byType(SessionModelSheet), findsOneWidget);
    expect(find.byType(SessionModelPicker), findsNothing);
    expect(find.text('dsh-go-alpha/old'), findsNothing);
    expect(find.text('Old'), findsNothing);
    expect(find.text('High'), findsNothing);
    expect(find.text('高'), findsNothing);
    expect(server.requests.where((r) => ['open', 'model', 'submit'].contains(r['op'])), isEmpty);
    expect(container.read(agentChatProvider).started, isFalse);

    await tester.binding.handlePopRoute();
    await pumpFrames(tester, 4);
    expect(find.byType(SessionModelSheet), findsNothing);
  });
}
