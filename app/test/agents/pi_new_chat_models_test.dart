import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/agent_transcript_cache.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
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
    required ModelChannels channels,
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
      backends: [AgentBackendInfo(id: _backendId, label: 'Pi', acp: true, installed: true)],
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
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(_backendId)),
          agentTranscriptCacheProvider.overrideWithValue(AgentTranscriptCache(root: () async => tempDir)),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId),
            ),
          ),
          agentBackendsProvider.overrideWith((_) async => snapshot),
          modelChannelsProvider.overrideWith((_) async => channels),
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
    expect(server.requests.where((r) => ['open', 'model', 'effort', 'submit'].contains(r['op'])), isEmpty);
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
