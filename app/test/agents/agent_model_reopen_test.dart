import 'dart:async';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_transcript_cache.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_model_sheet.dart';
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_app/ui/common/sheet_title_bar.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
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

Map<String, Object?> _caps(String current) => {
  'models': {
    'current': current,
    'options': [
      for (final m in _models) {'id': m.id, 'label': m.label},
    ],
  },
  'effort': {
    'current': 'low',
    'levels': const [
      {'id': 'low', 'label': 'Low'},
      {'id': 'high', 'label': 'High'},
    ],
  },
};

Map<String, Object?> _attachment(String sessionId, String current) => {
  'key': '$_backendId/$sessionId',
  'backendId': _backendId,
  'sessionId': sessionId,
  'cwd': '/work',
  'status': 'idle',
  'capabilities': _caps(current),
  'events': const <Object?>[],
};

Future<void> _openSheet(WidgetTester tester) async {
  await tester.tap(find.byKey(const ValueKey('open-agent-model-sheet')));
  await pumpFrames(tester, 4);
}

Finder _sheetCloseButton() => find.descendant(of: find.byType(SheetTitleBar), matching: find.byIcon(Icons.close));
Finder _refreshButton() => find.byKey(const ValueKey('agent-session-model-refresh'));

void main() {
  setUpAll(loadTestFonts);
  tearDown(() => SessionModelPicker.debugUseNative = null);

  Future<({FakeAgentServer server, ProviderContainer container})> mountHarness(
    WidgetTester tester,
    String hostId,
    String sessionId,
  ) async {
    usePhoneView(tester);
    SessionModelPicker.debugUseNative = false;
    final host = HostRef.ssh(hostId);
    final tempDir = (await tester.runAsync(() => Directory.systemTemp.createTemp('agent_reopen_${hostId}_')))!;
    addTearDown(() => tester.runAsync(() => tempDir.delete(recursive: true)));
    SharedPreferences.setMockInitialValues({});

    final server = FakeAgentServer();
    server.handlers['open'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': _attachment(sessionId, 'm1')});
    server.handlers['submit'] = (req, s) => s.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });
    server.handlers['detach'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});

    final client = server.client();
    addTearDown(client.close);
    final snapshot = AgentBackendsSnapshot(
      backends: [const AgentBackendInfo(id: _backendId, label: 'OpenCode', acp: true, installed: true)],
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
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(_backendId)),
          agentTranscriptCacheProvider.overrideWithValue(AgentTranscriptCache(root: () async => tempDir)),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: hostId),
            ),
          ),
          agentBackendsProvider.overrideWith((_) async => snapshot),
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
    expect(container.read(agentChatProvider).session?.key, '$_backendId/$sessionId');
    expect(container.read(agentChatProvider).model, 'm1');
    return (server: server, container: container);
  }

  testWidgets('reopening single-chat model sheet keeps busy state across switch and readback phases', (tester) async {
    final (:server, :container) = await mountHarness(tester, 'pc-reopen-busy', 's1');

    var current = 'm1';
    final modelSent = Completer<void>();
    final modelReply = Completer<void>();
    final capsSent = Completer<void>();
    final capsReply = Completer<void>();

    server.handlers['model'] = (req, s) {
      if (req['model'] == 'm2' && !modelSent.isCompleted) {
        modelSent.complete();
        unawaited(
          modelReply.future.then((_) {
            current = 'm2';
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
      if (current == 'm2' && !capsSent.isCompleted) {
        capsSent.complete();
        unawaited(capsReply.future.then((_) => s.push({'id': req['id'], 'ok': true, 'result': _caps(current)})));
        return;
      }
      s.push({'id': req['id'], 'ok': true, 'result': _caps(current)});
    };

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

  testWidgets('reopening after picking effort keeps busy state until the effort reply arrives', (tester) async {
    final (:server, :container) = await mountHarness(tester, 'pc-reopen-effort', 's3');

    var current = 'm1';
    final effortReply = Completer<void>();
    server.handlers['effort'] = (req, s) {
      unawaited(effortReply.future.then((_) => s.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}})));
    };
    server.handlers['model'] = (req, s) {
      current = req['model']! as String;
      s.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': 'switched'},
      });
    };
    server.handlers['capabilities'] = (req, s) => s.push({'id': req['id'], 'ok': true, 'result': _caps(current)});

    int countOp(String op) => server.requests.where((r) => r['op'] == op).length;

    await _openSheet(tester);
    expect(find.byType(SheetTitleBar), findsOneWidget);
    expect(container.read(agentChatProvider).effort, 'low');

    await tester.tap(find.text(appL10n.viewModelThinkingHigh));
    await tester.pump(const Duration(milliseconds: 500));
    await pumpFrames(tester, 4);

    // Sheet auto-closed while the effort request is still pending.
    expect(find.byType(SheetTitleBar), findsNothing);
    expect(countOp('effort'), 1);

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
    await tester.pump();
    await pumpFrames(tester, 6);

    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(_sheetCloseButton(), findsOneWidget);
    expect(tester.widget<TextButton>(_refreshButton()).onPressed, isNotNull);

    await tester.tap(find.byKey(const ValueKey('m2')));
    await pumpFrames(tester, 3);
    expect(countOp('model'), 1);
    expect(container.read(agentChatProvider).model, 'm2');
  });
}
