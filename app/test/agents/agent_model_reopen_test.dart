import 'dart:async';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_transcript_cache.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_model_sheet.dart';
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_app/ui/common/sheet_title_bar.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import 'fake_agent_server.dart';

const _backendId = 'acp:opencode';
const _models = [
  AgentOption(id: 'm1', label: 'Model One'),
  AgentOption(id: 'm2', label: 'Model Two'),
  AgentOption(id: 'm3', label: 'Model Three'),
];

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

Map<String, Object?> _caps(String current, {List<AgentOption> models = _models, String effort = 'low'}) => {
  'models': {
    'current': current,
    'options': [
      for (final m in models) {'id': m.id, 'label': m.label},
    ],
  },
  'effort': {
    'current': effort,
    'levels': const [
      {'id': 'low', 'label': 'Low'},
      {'id': 'high', 'label': 'High'},
    ],
  },
};

Map<String, Object?> _attachment(
  String sessionId,
  String current, {
  String backendId = _backendId,
  List<AgentOption> models = _models,
}) => {
  'key': '$backendId/$sessionId',
  'backendId': backendId,
  'sessionId': sessionId,
  'cwd': '/work',
  'status': 'idle',
  'capabilities': _caps(current, models: models),
  'events': const <Object?>[],
};

({Completer<void> modelSent, Completer<void> modelReply, Completer<void> capsSent, Completer<void> capsReply})
_holdModelThenCapabilities(
  FakeAgentServer server, {
  required String initialModel,
  required String heldModel,
  List<AgentOption> models = _models,
}) {
  var current = initialModel;
  final modelSent = Completer<void>();
  final modelReply = Completer<void>();
  final capsSent = Completer<void>();
  final capsReply = Completer<void>();

  server.handlers['model'] = (req, s) {
    if (req['model'] == heldModel && !modelSent.isCompleted) {
      modelSent.complete();
      unawaited(
        modelReply.future.then((_) {
          current = heldModel;
          s.push({
            'id': req['id'],
            'ok': true,
            'result': {'kind': 'switched'},
          });
        }),
      );
      return;
    }
    current = req['model']! as String;
    s.push({
      'id': req['id'],
      'ok': true,
      'result': {'kind': 'switched'},
    });
  };
  server.handlers['capabilities'] = (req, s) {
    if (current == heldModel && !capsSent.isCompleted) {
      capsSent.complete();
      unawaited(
        capsReply.future.then((_) => s.push({'id': req['id'], 'ok': true, 'result': _caps(current, models: models)})),
      );
      return;
    }
    s.push({'id': req['id'], 'ok': true, 'result': _caps(current, models: models)});
  };

  return (modelSent: modelSent, modelReply: modelReply, capsSent: capsSent, capsReply: capsReply);
}

Future<void> _openSheet(WidgetTester tester) async {
  await tester.tap(find.byKey(const ValueKey('open-agent-model-sheet')));
  await pumpFrames(tester, 4);
}

Finder _sheetCloseButton() => find.descendant(of: find.byType(SheetTitleBar), matching: find.byIcon(Icons.close));
Finder _refreshButton() => find.byKey(const ValueKey('agent-session-model-refresh'));

/// The Android model sheet shows both the model cards (`session_models`) and the
/// horizontal depth strip (`composer_strip`, agent_model_sheet.dart). Keep their
/// channels and render snapshots separate so `renders` only tracks models.
MethodChannel Function() _mockPiModelSheetViews(WidgetTester tester, List<Map> renders, List<Map> stripRenders) {
  late MethodChannel modelChannel;
  var nextViewId = 700;
  final bus = tester.binding.defaultBinaryMessenger;
  bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
    if (call.method == 'resize') return call.arguments;
    if (call.method != 'create') return null;
    final args = call.arguments as Map;
    final type = args['viewType'];
    if (type == 'dsh/native/composer_strip') {
      final stripChannel = MethodChannel('dsh/native/composer_strip/${args['id']}');
      addTearDown(() => bus.setMockMethodCallHandler(stripChannel, null));
      bus.setMockMethodCallHandler(stripChannel, (render) async {
        expect(render.method, 'render');
        stripRenders.add(Map<String, Object?>.from(render.arguments as Map));
        return null;
      });
      return nextViewId++;
    }
    expect(type, 'dsh/native/session_models');
    final created = modelChannel = MethodChannel('dsh/native/session_models/${args['id']}');
    addTearDown(() => bus.setMockMethodCallHandler(created, null));
    bus.setMockMethodCallHandler(created, (render) async {
      expect(render.method, 'render');
      renders.add(Map<String, Object?>.from(render.arguments as Map));
      return null;
    });
    return nextViewId++;
  });
  addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));
  return () => modelChannel;
}

void main() {
  setUpAll(loadTestFonts);

  Future<({FakeAgentServer server, ProviderContainer container})> mountHarness(
    WidgetTester tester,
    String hostId,
    String sessionId, {
    String backendId = _backendId,
    String label = 'OpenCode',
    List<AgentOption> models = _models,
    String initialModel = 'm1',
    bool useNative = false,
    ModelChannels? channels,
  }) async {
    usePhoneView(tester);
    final host = HostRef.ssh(hostId);
    final tempDir = (await tester.runAsync(() => Directory.systemTemp.createTemp('agent_reopen_${hostId}_')))!;
    addTearDown(() => tester.runAsync(() => tempDir.delete(recursive: true)));
    SharedPreferences.setMockInitialValues({});

    final server = FakeAgentServer();
    server.handlers['open'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(sessionId, initialModel, backendId: backendId, models: models),
    });
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });
    server.handlers['detach'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});

    final client = server.client();
    addTearDown(client.close);
    final snapshot = AgentBackendsSnapshot(
      backends: [AgentBackendInfo(id: backendId, label: label, acp: true, installed: true)],
      live: const [],
    );

    const openKey = ValueKey('open-agent-model-sheet');
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                key: openKey,
                onPressed: () => unawaited(showAgentModelSheet(context)),
                child: const Text('open'),
              ),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue(useNative ? 'android' : 'ios'),
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(backendId)),
          agentTranscriptCacheProvider.overrideWithValue(AgentTranscriptCache(root: () async => tempDir)),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId),
            ),
          ),
          agentBackendsProvider.overrideWith((_) async => snapshot),
          if (channels != null) modelChannelsProvider.overrideWith((_) async => channels),
        ],
      ),
    );
    await pumpFrames(tester, 3);

    final container = ProviderScope.containerOf(tester.element(find.byKey(openKey)));
    container.read(agentChatProvider);
    await pumpFrames(tester, 4);
    final sent = await container.read(agentChatProvider.notifier).send('hi');
    expect(sent, isTrue);
    await pumpFrames(tester, 3);
    expect(container.read(agentChatProvider).session?.key, '$backendId/$sessionId');
    expect(container.read(agentChatProvider).model, initialModel);
    return (server: server, container: container);
  }

  testWidgets('reopening single-chat model sheet keeps busy state across switch and readback phases', (tester) async {
    final (:server, :container) = await mountHarness(tester, 'pc-reopen-busy', 's1');
    final (:modelSent, :modelReply, :capsSent, :capsReply) = _holdModelThenCapabilities(
      server,
      initialModel: 'm1',
      heldModel: 'm2',
    );

    int countOp(String op) => server.requests.where((r) => r['op'] == op).length;

    await _openSheet(tester);
    expect(find.byType(SheetTitleBar), findsOneWidget);
    expect(_sheetCloseButton(), findsOneWidget);

    // Phase 1: model switch request in flight.
    await tester.tap(find.byKey(const ValueKey('m2')));
    await tester.pump();
    expect(modelSent.isCompleted, isTrue);
    await pumpFrames(tester, 2);

    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNull);
    expect(countOp('model'), 1);

    await tester.tap(_sheetCloseButton());
    await pumpFrames(tester, 4);
    expect(find.byType(SheetTitleBar), findsNothing);

    await _openSheet(tester);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNull);

    await tester.tap(find.byKey(const ValueKey('m3')));
    await tester.tap(_refreshButton(), warnIfMissed: false);
    await pumpFrames(tester, 2);
    expect(countOp('model'), 1);
    expect(countOp('capabilities'), 0);

    // Close again after the write succeeds, before capabilities arrive.
    modelReply.complete();
    await tester.pump();
    expect(capsSent.isCompleted, isTrue);
    await tester.binding.handlePopRoute();
    await pumpFrames(tester, 4);
    expect(find.byType(SheetTitleBar), findsNothing);
    await _openSheet(tester);

    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNull);

    await tester.tap(find.byKey(const ValueKey('m3')));
    await tester.tap(_refreshButton(), warnIfMissed: false);
    await pumpFrames(tester, 2);
    expect(countOp('model'), 1);
    expect(countOp('capabilities'), 1);

    // Complete readback: controls recover and close button stays visible.
    capsReply.complete();
    await pumpFrames(tester, 3);

    expect(container.read(agentChatProvider).model, 'm2');
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNotNull);

    await tester.tap(find.byKey(const ValueKey('m3')));
    await pumpFrames(tester, 3);
    expect(server.requests.where((r) => r['op'] == 'model').map((r) => r['model']), ['m2', 'm3']);
    expect(container.read(agentChatProvider).model, 'm3');
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
  });

  testWidgets('idle close button stays available and a refused switch allows selecting another model', (tester) async {
    final (:server, :container) = await mountHarness(tester, 'pc-reopen-idle', 's2');

    var current = 'm1';
    var refuseNext = true;
    server.handlers['model'] = (req, s) {
      if (refuseNext) {
        refuseNext = false;
        s.push({
          'id': req['id'],
          'ok': true,
          'result': {'kind': 'refused'},
        });
        return;
      }
      current = req['model']! as String;
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };
    server.handlers['capabilities'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': _caps(current)});

    await _openSheet(tester);
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);

    await tester.tap(_sheetCloseButton());
    await pumpFrames(tester, 4);
    expect(find.byType(SheetTitleBar), findsNothing);

    await _openSheet(tester);
    expect(_sheetCloseButton(), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('m2')));
    await pumpFrames(tester, 3);

    expect(container.read(agentChatProvider).model, 'm1');
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNotNull);

    await tester.tap(find.byKey(const ValueKey('m3')));
    await pumpFrames(tester, 3);
    expect(server.requests.where((r) => r['op'] == 'model').map((r) => r['model']), ['m2', 'm3']);
    expect(container.read(agentChatProvider).model, 'm3');
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
  });

  testWidgets('reopening after picking effort keeps busy state until the effort reply and readback arrive', (
    tester,
  ) async {
    final (:server, :container) = await mountHarness(tester, 'pc-reopen-effort', 's3');

    var current = 'm1';
    var depth = 'low';
    final effortReply = Completer<void>();
    server.handlers['effort'] = (req, s) {
      unawaited(
        effortReply.future.then((_) {
          depth = req['effort'] as String? ?? 'low';
          s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
        }),
      );
    };
    server.handlers['model'] = (req, s) {
      current = req['model']! as String;
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };
    server.handlers['capabilities'] = (req, s) =>
        s.push({'id': req['id'], 'ok': true, 'result': _caps(current, effort: depth)});

    int countOp(String op) => server.requests.where((r) => r['op'] == op).length;

    await _openSheet(tester);
    expect(find.byType(SheetTitleBar), findsOneWidget);
    expect(container.read(agentChatProvider).effort, 'low');

    await tester.tap(find.text(appL10n.viewModelThinkingHigh));
    await pumpFrames(tester, 2);

    // ACP effort verifies via readback before closing; it stays busy meanwhile.
    expect(find.byType(SheetTitleBar), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(countOp('effort'), 1);

    // Closing and reopening mid-readback joins the still-pending request.
    await tester.tap(_sheetCloseButton());
    await pumpFrames(tester, 4);
    expect(find.byType(SheetTitleBar), findsNothing);
    await _openSheet(tester);
    expect(find.byType(SheetTitleBar), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNull);

    await tester.tap(find.byKey(const ValueKey('m2')));
    await pumpFrames(tester, 2);
    expect(countOp('model'), 0);
    expect(countOp('effort'), 1);

    effortReply.complete();
    await pumpFrames(tester, 12);

    expect(container.read(agentChatProvider).effort, 'high');
    expect(container.read(agentChatProvider).error, isNull);
    if (find.byType(SheetTitleBar).evaluate().isNotEmpty) {
      await tester.tap(_sheetCloseButton());
      await pumpFrames(tester, 4);
    }
    await _openSheet(tester);
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNotNull);

    await tester.tap(find.byKey(const ValueKey('m2')));
    await pumpFrames(tester, 3);
    expect(countOp('model'), 1);
    expect(container.read(agentChatProvider).model, 'm2');
  });

  testWidgets('a provider change refreshes the same live chat and rejects the earlier late catalog', (tester) async {
    const host = HostRef.ssh('provider-switch');
    final (:server, :container) = await mountHarness(tester, host.id, 'running');
    final defaults = container.read(agentHostDefaultsProvider((host: host, backend: _backendId)).notifier);
    await defaults.pick(model: 'm1', mode: 'plan', effort: 'high');
    final delayed = Completer<void>();
    var calls = 0;
    server.handlers['capabilities'] = (req, socket) {
      if (++calls == 1) {
        unawaited(delayed.future.then((_) => socket.push({'id': req['id'], 'ok': true, 'result': _caps('m1')})));
      } else {
        socket.push({
          'id': req['id'],
          'ok': true,
          'result': _caps(
            'new',
            models: const [AgentOption(id: 'new', label: 'New provider')],
          ),
        });
      }
    };
    await _openSheet(tester);
    final read = container.read(agentChatProvider.notifier).refreshSessionModels();
    await pumpFrames(tester);
    expect(calls, 1);
    await defaults.resetModels();
    await pumpFrames(tester, 5);
    expect(calls, 2);
    delayed.complete();
    await pumpFrames(tester);
    expect(await read, isFalse);
    expect(container.read(agentChatProvider).model, 'new');
    final picker = tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
    expect(picker.models.single.id, 'new');
    final saved = await defaults.forNewChat();
    expect(saved.model, isNull);
    expect(saved.effort, isNull);
    expect(saved.mode, 'plan');
    expect(saved.models, isEmpty);
    expect(server.requests.where((r) => r['op'] == 'open'), hasLength(1));
  });

  for (final backend in ['claude', 'acp:qwen', 'acp:agy']) {
    testWidgets('$backend shows channel names separately and refreshes only confirmed live options', (tester) async {
      final (:server, :container) = await mountHarness(
        tester,
        'live-$backend',
        'live',
        backendId: backend,
        label: backend,
        channels: ModelChannels(
          channels: [
            ModelChannel(id: 'relay', name: 'Relay', models: const ['upstream-only'], uses: {backend}),
          ],
        ),
      );
      server.handlers['capabilities'] = (req, socket) => socket.push({
        'id': req['id'],
        'ok': true,
        'result': _caps(
          'fresh',
          models: const [AgentOption(id: 'fresh', label: 'Fresh')],
        ),
      });
      await _openSheet(tester);
      await container
          .read(agentHostDefaultsProvider((host: HostRef.ssh('live-$backend'), backend: backend)).notifier)
          .resetModels();
      await pumpFrames(tester, 4);
      expect(tester.widget<SessionModelPicker>(find.byType(SessionModelPicker)).models.single.id, 'fresh');
      expect(server.requests.where((r) => r['op'] == 'model'), isEmpty);
      expect(find.text('upstream-only'), findsOneWidget);
    });
  }

  testWidgets('Pi sheet filters a stale live ACP catalog by exact channel and model', (tester) async {
    await mountHarness(
      tester,
      'pc-pi-list',
      's-list',
      backendId: 'acp:pi',
      label: 'Pi',
      initialModel: 'dsh-go-alpha/old',
      channels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['keep'], uses: {'acp:pi'}),
        ],
      ),
      models: const [
        AgentOption(id: 'dsh-go-alpha/old', label: 'Unchecked'),
        AgentOption(id: 'dsh-go-alpha/keep', label: 'Allowed'),
        AgentOption(id: 'external/old', label: 'External'),
      ],
    );
    await _openSheet(tester);
    final picker = tester.widget<SessionModelPicker>(find.byType(SessionModelPicker));
    expect(picker.models.map((m) => m.id), ['dsh-go-alpha/keep', 'external/old']);
    expect(find.text(appL10n.piConfigUnconfirmed), findsOneWidget);
    expect(find.text('Unchecked'), findsNothing);
  });

  testWidgets('Pi native long list search, pick, reopen and stale callback guard', (tester) async {
    final catalog = [for (var i = 0; i < 12; i++) AgentOption(id: 'pi/model-$i', label: 'Pi Model $i')];
    final renders = <Map>[];
    final stripRenders = <Map>[];
    final getChannel = _mockPiModelSheetViews(tester, renders, stripRenders);
    final bus = tester.binding.defaultBinaryMessenger;

    Future<void> sendPick(int rev, String id) async {
      final channel = getChannel();
      await bus.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall('pick', {'revision': rev, 'id': id})),
        (_) {},
      );
      await tester.pump();
    }

    final (:server, :container) = await mountHarness(
      tester,
      'pc-pi-native-reopen',
      's-pi',
      backendId: 'acp:pi',
      label: 'Pi',
      models: catalog,
      initialModel: 'pi/model-0',
      useNative: true,
    );
    final (:modelSent, :modelReply, :capsSent, :capsReply) = _holdModelThenCapabilities(
      server,
      initialModel: 'pi/model-0',
      heldModel: 'pi/model-11',
      models: catalog,
    );

    int countOp(String op) => server.requests.where((r) => r['op'] == op).length;

    await _openSheet(tester);
    expect(find.descendant(of: find.byType(SessionModelPicker), matching: find.byType(AndroidView)), findsOneWidget);
    expect(renders.last['models'], hasLength(12));
    expect(renders.last['agentCards'], isTrue);
    expect(renders.last['columns'], 1);
    expect(renders.last['current'], 'pi/model-0');
    expect(renders.last['enabled'], isTrue);
    expect(stripRenders.last['mode'], 'levels');
    expect(stripRenders.last['enabled'], isTrue);

    await tester.enterText(find.byType(TextField), 'model-1');
    await pumpFrames(tester, 3);
    expect(renders.last['visible'], [1, 10, 11]);
    final filteredRev = renders.last['revision'] as int;

    await sendPick(filteredRev, 'pi/model-11');
    expect(modelSent.isCompleted, isTrue);
    await pumpFrames(tester, 2);

    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(renders.last['enabled'], isFalse);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNull);
    expect(countOp('model'), 1);

    // Stale pick from before the switch began is ignored.
    await sendPick(filteredRev, 'pi/model-10');
    await pumpFrames(tester, 2);
    expect(countOp('model'), 1);

    // Close and reopen while the model switch is still pending.
    await tester.tap(_sheetCloseButton());
    await pumpFrames(tester, 4);
    expect(find.byType(SheetTitleBar), findsNothing);

    await _openSheet(tester);
    expect(find.descendant(of: find.byType(SessionModelPicker), matching: find.byType(AndroidView)), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(renders.last['enabled'], isFalse);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNull);
    final busyRev = renders.last['revision'] as int;

    await sendPick(filteredRev, 'pi/model-10');
    await sendPick(busyRev, 'pi/model-10');
    await pumpFrames(tester, 2);
    expect(countOp('model'), 1);
    expect(countOp('capabilities'), 0);

    // Complete write, hold capabilities readback: still busy and stale callbacks ignored.
    modelReply.complete();
    await tester.pump();
    expect(capsSent.isCompleted, isTrue);
    await pumpFrames(tester, 2);

    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(renders.last['enabled'], isFalse);
    await sendPick(busyRev, 'pi/model-10');
    await pumpFrames(tester, 2);
    expect(countOp('model'), 1);
    expect(countOp('capabilities'), 1);

    // Complete readback: native list recovers and accepts a new selection.
    capsReply.complete();
    await pumpFrames(tester, 3);

    expect(container.read(agentChatProvider).model, 'pi/model-11');
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNotNull);
    expect(renders.last['enabled'], isTrue);
    expect(renders.last['current'], 'pi/model-11');

    final readyRev = renders.last['revision'] as int;
    await sendPick(readyRev, 'pi/model-10');
    await pumpFrames(tester, 3);
    expect(server.requests.where((r) => r['op'] == 'model').map((r) => r['model']), ['pi/model-11', 'pi/model-10']);
    expect(container.read(agentChatProvider).model, 'pi/model-10');
  });
}
