import 'dart:async';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/draft_store.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/state/voice_state.dart';
import 'package:dsh_app/ui/chat/agent_chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/native_composer_editor.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/composer_fakes.dart';
import '../chat/support/harness.dart';
import '../chat/support/plus_grid.dart';

class _Agent extends AgentChatController {
  var _sessionId = 'A';
  var _conversation = 0;

  @override
  AgentChatView build() => _view();

  void open(String sessionId) {
    _sessionId = sessionId;
    _conversation++;
    state = _view();
  }

  void fresh(String backend) => state = AgentChatView(backendId: backend, conversation: ++_conversation);

  AgentChatView _view() => AgentChatView(
    backendId: 'claude',
    session: AgentLiveSession(
      key: 'claude/$_sessionId',
      backendId: 'claude',
      sessionId: _sessionId,
      cwd: '/work',
      status: 'idle',
    ),
    capabilities: const AgentSessionCapabilities(),
    conversation: _conversation,
  );
}

class _PendingPicker extends FakePicker {
  final result = Completer<List<DraftAttachment>>();

  @override
  Future<PickedAttachments> pickFiles({int limit = maxAttachments, int heldBytes = 0, bool forWorkspace = false}) {
    calls.add(forWorkspace ? 'workspace files' : 'files');
    return result.future.then((files) => PickedAttachments(files));
  }
}

class _Rig {
  final picker = _PendingPicker();
  final grid = PlusGridHarness();
  late final _Agent agent;
  late final ChatHarness ui;
  late ProviderContainer container;

  _Rig({FakeVoiceBridge? bridge}) {
    agent = _Agent();
    ui = ChatHarness(
      picker: picker,
      extra: [
        operatingSystemProvider.overrideWithValue('android'),
        if (bridge != null) voiceBridgeProvider.overrideWithValue(bridge),
        agentBackendsProvider.overrideWith((ref) async => null),
        modelChannelsProvider.overrideWith((ref) async => null),
        agentChatProvider.overrideWith(() => agent),
      ],
    );
  }

  Future<void> pump(WidgetTester tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    SharedPreferences.setMockInitialValues({});
    await tester.pumpWidget(testApp(const AgentChatScreen(), overrides: ui.overrides));
    await pumpFrames(tester);
    container = ProviderScope.containerOf(tester.element(find.byType(AgentChatScreen)));
    addTearDown(() async {
      await tester.pumpWidget(const SizedBox.shrink());
      if (!picker.result.isCompleted) picker.result.complete([]);
      await tester.pump();
    });
  }

  Future<void> choose(WidgetTester tester) async {
    await grid.composer.pick('attach');
    await pumpFrames(tester);
    final index = grid.tiles.indexWhere((tile) => tile['label'] == '文件');
    expect(index, isNonNegative);
    await grid.pick(index);
    await pumpFrames(tester);
    expect(picker.calls, ['files']);
  }

  Future<void> session(WidgetTester tester, String sessionId) async {
    agent.open(sessionId);
    await pumpFrames(tester);
  }

  Future<void> finish(WidgetTester tester) async {
    picker.result.complete([DraftAttachment.sniff('selected.txt', Uint8List.fromList('selected contents'.codeUnits))]);
    await pumpFrames(tester);
  }

  List<DraftAttachment> get attachments =>
      container.read(draftStoreProvider).drafts.values.expand((draft) => draft.attachments).toList();
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('handoff writes only the destination new-chat draft, never the source composer', (tester) async {
    final rig = _Rig();
    await rig.pump(tester);
    final controller = tester.widget<Composer>(find.byType(Composer).first).controller;
    await rig.grid.composer.enterEditorText(tester, 'unsent original');
    rig.container.read(draftStoreProvider.notifier).save('agent:local.local:codex:new', 'target notes', const []);
    final ref = tester.element(find.byType(AgentChatScreen)) as WidgetRef;
    await continueInAgent(ref, 'codex', 'handoff preview');
    await pumpFrames(tester);
    expect(controller.text, 'unsent original');
    rig.agent.fresh('codex');
    await pumpFrames(tester);
    expect(tester.widget<Composer>(find.byType(Composer).first).controller.text, 'target notes\n\nhandoff preview');
    await rig.session(tester, 'A');
    expect(tester.widget<Composer>(find.byType(Composer).first).controller.text, 'unsent original');
  });

  testWidgets('handoff cannot clear the target or write after a conversation round trip', (tester) async {
    final rig = _Rig();
    await rig.pump(tester);
    final prefs = await SharedPreferences.getInstance();
    const key = 'agent_session.local.local.codex';
    await prefs.setString(key, 'codex/keep');
    final ref = tester.element(find.byType(AgentChatScreen)) as WidgetRef;
    final pending = continueInAgent(ref, 'codex', 'stale preview');
    rig.agent.open('B');
    rig.agent.open('A');
    await pending;
    await pumpFrames(tester);
    expect(prefs.getString(key), 'codex/keep');
    expect(rig.container.read(agentBackendChoiceProvider), isNot('codex'));
    expect(rig.container.read(draftStoreProvider).drafts, isEmpty);
  });

  for (final focused in [false, true]) {
    testWidgets('Android Agent keeps paste available with voice enabled (focused: $focused)', (tester) async {
      final bridge = FakeVoiceBridge();
      final rig = _Rig(bridge: bridge);
      await rig.pump(tester);
      final composer = tester.widget<Composer>(find.byType(Composer));
      await composer.voice!.refresh();
      await pumpFrames(tester);
      expect(rig.grid.composer.model('mic')['enabled'], true);
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
        if (call.method == 'Clipboard.hasStrings') return {'value': true};
        if (call.method == 'Clipboard.getData') return {'text': 'agent draft'};
        return null;
      });
      final field = find.byType(NativeComposerEditor);
      if (focused) {
        await tester.tap(field);
        await rig.grid.composer.emitEditorFocus(true);
        await pumpFrames(tester);
      }
      expect(tester.widget<Composer>(find.byType(Composer).first).focusNode!.hasFocus, focused);
      await tester.longPress(field);
      await pumpFrames(tester);
      expect(bridge.calls, isEmpty);
      await rig.grid.composer.pasteEditorClipboard(tester);
      await pumpFrames(tester);
      expect(composer.controller.text, 'agent draft');
    });
  }

  testWidgets('switching away and back with the menu open retires the selection', (tester) async {
    final rig = _Rig();
    await rig.pump(tester);
    await rig.grid.composer.pick('attach');
    await pumpFrames(tester);
    await rig.session(tester, 'B');
    await rig.session(tester, 'A');
    await rig.grid.pick(0);
    await pumpFrames(tester);
    expect(rig.picker.calls, isEmpty);
  });

  testWidgets('a file picked in A is not written after switching to B and back to A', (tester) async {
    final rig = _Rig();
    await rig.pump(tester);
    await rig.choose(tester);
    await rig.session(tester, 'B');
    await rig.session(tester, 'A');
    await rig.finish(tester);

    expect(rig.grid.composer.models.values.where((m) => m['mode'] == 'draft'), isEmpty);
    expect(rig.attachments, isEmpty);
    expect(tester.takeException(), isNull);
  });

  testWidgets('an attachment error from A does not appear after switching to B', (tester) async {
    final rig = _Rig();
    await rig.pump(tester);
    await rig.choose(tester);
    await rig.session(tester, 'B');
    rig.picker.result.completeError(PlatformException(code: 'permission_denied'));
    await pumpFrames(tester);

    expect(find.byType(SnackBar), findsNothing);
    expect(rig.attachments, isEmpty);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a file picked for the current agent draft is added normally', (tester) async {
    final rig = _Rig();
    await rig.pump(tester);
    await rig.grid.composer.enterEditorText(tester, 'keep this draft');
    await rig.choose(tester);
    await rig.finish(tester);

    expect(rig.grid.composer.model('draft')['items'].single['label'], 'selected.txt');
    expect(rig.attachments.single.name, 'selected.txt');
    expect(tester.widget<Composer>(find.byType(Composer).first).controller.text, 'keep this draft');
    expect(tester.takeException(), isNull);
  });
}
