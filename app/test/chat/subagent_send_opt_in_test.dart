import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/widgets/native_subagent_grant.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';
import 'support/pending_notice_harness.dart';

/// Mock of the native capsule's platform view, as the other Android native
/// views are mocked: the view renders over `viewType/id` and reports back on
/// the same channel. Android has no Flutter TextField here, so nothing below
/// depends on one.
class _GrantViews {
  _GrantViews(this.tester) {
    final bus = tester.binding.defaultBinaryMessenger;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], NativeSubagentGrant.viewType);
      final channel = MethodChannel('${args['viewType']}/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        models[channel] = Map<Object?, Object?>.of(render.arguments as Map);
        return null;
      });
      addTearDown(() => bus.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final WidgetTester tester;
  final channels = <MethodChannel>[];
  final models = <MethodChannel, Map>{};
  var _event = 0;

  Map get model => models[channels.last]!;

  Future<void> toggle(bool value, {int? revision, int? event}) async {
    final channel = channels.last;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('toggle', {
        'revision': revision ?? model['revision'],
        'allowed': value,
        'event': event ?? ++_event,
      })),
      (_) {},
    );
    await pumpFrames(tester, 3);
  }
}

Widget _grantApp({
  required Object owner,
  required bool allowed,
  required ValueChanged<bool> onChanged,
  bool readOnly = false,
}) => testApp(Align(
  alignment: Alignment.bottomRight,
  child: readOnly ? const SizedBox.shrink() : NativeSubagentGrant(owner: owner, allowed: allowed, onChanged: onChanged),
));

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('routed child opts in beside the composer and returning starts a new visit', (tester) async {
    const child = 'opt-in-child', parent = 'opt-in-parent';
    // The team selected a known child before the list arrived.
    fakeConnection.client.routeSubagent(const SubagentAddress(parentSessionId: parent, childSessionId: child));
    final h = ChatHarness(session: child, states: {
      child: const ChatState(loading: false), parent: const ChatState(loading: false),
    });
    usePhoneView(tester);
    mockClipboard(tester);
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: h.overrides));
    await pumpFrames(tester, 8);
    final c = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
    final toggle = find.text(appL10n.chatAllowSubagentMessages);
    final field = find.descendant(of: find.byType(Composer), matching: find.byType(TextField));
    Composer composer() => tester.widget<Composer>(find.byType(Composer));
    expect(toggle, findsOneWidget);
    expect(composer().sendAllowed, isFalse);
    expect(tester.widget<TextField>(field).readOnly, isTrue);
    expect(composer().onContentInserted, isNull);
    composer().controller.text = 'saved draft';
    await tester.tap(field);
    await tester.sendKeyDownEvent(LogicalKeyboardKey.controlLeft);
    await tester.sendKeyEvent(LogicalKeyboardKey.enter);
    await tester.sendKeyUpEvent(LogicalKeyboardKey.controlLeft);
    // Exercises the screen submission callback even if a shortcut invokes it.
    composer().onSend();
    await pumpFrames(tester, 3);
    expect(h.controllers[child]!.sent, isEmpty);
    await tester.tap(toggle);
    await pumpFrames(tester, 3);
    expect(composer().sendAllowed, isTrue);
    expect(tester.widget<TextField>(field).readOnly, isFalse);
    composer().onSend();
    await pumpFrames(tester, 4);
    expect(h.controllers[child]!.sent, ['saved draft']);
    c.read(currentSessionProvider.notifier).select(parent);
    await pumpFrames(tester, 4);
    expect(toggle, findsNothing);
    expect(composer().sendAllowed, isTrue);
    composer().controller.text = 'ordinary';
    composer().onSend();
    await pumpFrames(tester, 4);
    expect(h.controllers[parent]!.sent, ['ordinary']);
    c.read(currentSessionProvider.notifier).select(child);
    await pumpFrames(tester, 4);
    expect(toggle, findsOneWidget);
    expect(composer().sendAllowed, isFalse);
  });

  testWidgets('answering a pending question does not unlock starting a separate child message', (tester) async {
    const id = 'opt-in-question';
    fakeConnection.client.routeSubagent(const SubagentAddress(parentSessionId: 'parent', childSessionId: id));
    const request = UserQuestionRequest(eventId: 'q', sessionId: id, questions: [UserQuestion(id: 'color', question: 'Color?')]);
    final h = ChatHarness(session: id, states: {
      id: const ChatState(loading: false, running: true, questions: [request]),
    });
    usePhoneView(tester);
    mockClipboard(tester);
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: h.overrides));
    await pumpFrames(tester, 8);
    final toggle = tester.widget<SwitchListTile>(find.byType(SwitchListTile));
    expect(toggle.value, isFalse);
    final composer = tester.widget<Composer>(find.byType(Composer));
    expect(composer.sendAllowed, isTrue);
    expect(composer.onSendOptions, isNull);
    composer.controller.text = 'blue';
    composer.onSend();
    await pumpFrames(tester, 4);
    expect(h.controllers[id]!.answers.single.$2.single.custom, 'blue');
    expect(h.controllers[id]!.sent, isEmpty);
  });

  testWidgets('real controller protects queue, steering, files and interrupt without blocking stop', (tester) async {
    final h = PendingNoticeHarness();
    try {

      h.container.read(currentSessionProvider.notifier).select('s');
      h.client.events.add(parseFollowFrame('s', {
        'type': 'snapshot', 'header': {'id': 's', 'createdAt': 0, 'origin': 'subagent', 'parentSession': 'parent'},
        'cursor': 0, 'records': [], 'hasMore': false,
        'projections': {'asOfSeq': 0, 'values': {'inbox': {'next-turn': [
          pendingMessage(id: 'queued', text: 'earlier', source: {'kind': 'user'})
        ]}}},
      }));
      h.running(true);
      await h.settle(tester);
      expect(h.chat.canSendInput, isFalse);
      var delivered = false;
      expect(await h.chat.send('blocked', mode: SendMode.interrupt,
        attachments: [DraftAttachment(name: 'a.txt', bytes: Uint8List(1))],
        beforeDeliver: (_) async { delivered = true; return true; }), isFalse);
      expect(delivered, isFalse);
      expect(await h.chat.steerQueued(h.state.pending.single), isFalse);
      expect(h.client.calls, isEmpty);
      h.container.read(subagentSendGrantProvider.notifier).setAllowed('s', true);
      expect(await h.chat.send('once', mode: SendMode.queue), isTrue);
      expect(h.client.calls, ['prompt:queue:once']);
      h.client.routeSubagent(const SubagentAddress(parentSessionId: 'parent', childSessionId: 's', mode: SubagentMode.continuable));
      expect(await h.chat.send('see attachment', attachments: [DraftAttachment(name: 'a.txt', bytes: Uint8List(1))]), isFalse);
      expect(h.state.error, appL10n.chatSubagentFileUnsupported);
      expect(h.client.calls, ['prompt:queue:once']);
      h.container.read(subagentSendGrantProvider.notifier).setAllowed('s', false);
      await h.chat.cancel();
      expect(h.client.calls, ['prompt:queue:once', 'cancel:s']);
    } finally {
      await h.dispose();
    }
  });

  group('native subagent grant capsule', () {
    testWidgets('toggles once per native event and shows the current grant', (tester) async {
      final views = _GrantViews(tester);
      final owner = Object();
      final seen = <bool>[];
      await tester.pumpWidget(_grantApp(owner: owner, allowed: false, onChanged: seen.add));
      await pumpFrames(tester, 4);
      expect(views.model['allowed'], isFalse);
      expect(views.model['label'], appL10n.chatAllowSubagentMessages);
      await views.toggle(true, event: 1);
      await views.toggle(true, event: 1);
      expect(seen, [true]);
      await tester.pumpWidget(_grantApp(owner: owner, allowed: true, onChanged: seen.add));
      await pumpFrames(tester, 3);
      expect(views.model['allowed'], isTrue);
      // An event rendered for the previous grant state is dropped.
      await views.toggle(false, revision: 1, event: 2);
      expect(seen, [true]);
      await views.toggle(false, event: 3);
      expect(seen, [true, false]);
    });

    testWidgets('returning with a new owner invalidates the old visit callback', (tester) async {
      final views = _GrantViews(tester);
      final first = <bool>[], second = <bool>[];
      final a = Object(), b = Object();
      await tester.pumpWidget(_grantApp(owner: a, allowed: true, onChanged: first.add));
      await pumpFrames(tester, 4);
      final staleRevision = views.model['revision'] as int;
      await tester.pumpWidget(_grantApp(owner: b, allowed: false, onChanged: second.add));
      await pumpFrames(tester, 3);
      expect(views.model['allowed'], isFalse);
      await views.toggle(true, revision: staleRevision, event: 1);
      expect(first, isEmpty);
      expect(second, isEmpty);
      await views.toggle(true, event: 1);
      expect(first, isEmpty);
      expect(second, [true]);
    });

    testWidgets('is absent in a read-only conversation', (tester) async {
      _GrantViews(tester);
      await tester.pumpWidget(_grantApp(owner: Object(), allowed: false, onChanged: (_) {}, readOnly: true));
      await pumpFrames(tester, 3);
      expect(find.byType(NativeSubagentGrant), findsNothing);
    });

    for (final (name, width, keyboard) in [('narrow screen', 280.0, 0.0), ('keyboard open', 360.0, 300.0)]) {
      testWidgets('stays 34 high and reachable on a $name while a turn runs', (tester) async {
        _GrantViews(tester);
        tester.view.devicePixelRatio = 1;
        tester.view.physicalSize = Size(width, 640);
        tester.view.viewInsets = FakeViewPadding(bottom: keyboard);
        addTearDown(tester.view.reset);
        addTearDown(tester.view.resetViewInsets);
        await tester.pumpWidget(_grantApp(owner: Object(), allowed: false, onChanged: (_) {}));
        await pumpFrames(tester, 4);
        final size = tester.getSize(find.byType(NativeSubagentGrant));
        expect(size.height, NativeSubagentGrant.height);
        expect(size.width, inInclusiveRange(NativeSubagentGrant.minWidth, NativeSubagentGrant.maxWidth));
        final rect = tester.getRect(find.byType(NativeSubagentGrant));
        final visible = Rect.fromLTWH(0, 0, width, 640 - keyboard);
        expect(visible.contains(rect.topLeft) && visible.contains(rect.bottomRight - const Offset(1, 1)), isTrue);
      });
    }
  });
}
