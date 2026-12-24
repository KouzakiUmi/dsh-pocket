import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/widgets/native_subagent_grant.dart';
import 'package:dsh_app/ui/chat/widgets/permission_pill.dart';
import 'package:dsh_app/ui/plugins/native/composer_capsules.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/composer_views.dart';
import 'support/harness.dart';
import 'support/pending_notice_harness.dart';

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('routed child opts in beside the composer and returning starts a new visit', (tester) async {
    const child = 'opt-in-child', parent = 'opt-in-parent';
    // The team selected a known child before the list arrived.
    fakeConnection.client.routeSubagent(const SubagentAddress(parentSessionId: parent, childSessionId: child));
    final h = ChatHarness(
      session: child,
      states: {child: const ChatState(loading: false), parent: const ChatState(loading: false)},
    );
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
    const request = UserQuestionRequest(
      eventId: 'q',
      sessionId: id,
      questions: [UserQuestion(id: 'color', question: 'Color?')],
    );
    final h = ChatHarness(
      session: id,
      states: {
        id: const ChatState(loading: false, running: true, questions: [request]),
      },
    );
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
      h.client.events.add(
        parseFollowFrame('s', {
          'type': 'snapshot',
          'header': {'id': 's', 'createdAt': 0, 'origin': 'subagent', 'parentSession': 'parent'},
          'cursor': 0,
          'records': [],
          'hasMore': false,
          'projections': {
            'asOfSeq': 0,
            'values': {
              'inbox': {
                'next-turn': [
                  pendingMessage(id: 'queued', text: 'earlier', source: {'kind': 'user'}),
                ],
              },
            },
          },
        }),
      );
      h.running(true);
      await h.settle(tester);
      expect(h.chat.canSendInput, isFalse);
      var delivered = false;
      expect(
        await h.chat.send(
          'blocked',
          mode: SendMode.interrupt,
          attachments: [DraftAttachment(name: 'a.txt', bytes: Uint8List(1))],
          beforeDeliver: (_) async {
            delivered = true;
            return true;
          },
        ),
        isFalse,
      );
      expect(delivered, isFalse);
      expect(await h.chat.steerQueued(h.state.pending.single), isFalse);
      expect(h.client.calls, isEmpty);
      h.container.read(subagentSendGrantProvider.notifier).setAllowed('s', true);
      expect(await h.chat.send('once', mode: SendMode.queue), isTrue);
      expect(h.client.calls, ['prompt:queue:once']);
      h.client.routeSubagent(
        const SubagentAddress(parentSessionId: 'parent', childSessionId: 's', mode: SubagentMode.continuable),
      );
      expect(
        await h.chat.send(
          'see attachment',
          attachments: [DraftAttachment(name: 'a.txt', bytes: Uint8List(1))],
        ),
        isFalse,
      );
      expect(h.state.error, appL10n.chatSubagentFileUnsupported);
      expect(h.client.calls, ['prompt:queue:once']);
      h.container.read(subagentSendGrantProvider.notifier).setAllowed('s', false);
      await h.chat.cancel();
      expect(h.client.calls, ['prompt:queue:once', 'cancel:s']);
    } finally {
      await h.dispose();
    }
  });

  group('Android ChatScreen subagent grant capsule', () {
    const child = 'android-child', parent = 'android-parent';

    Future<(ComposerViews, ProviderContainer, ChatHarness)> mount(
      WidgetTester tester, {
      SubagentMode mode = SubagentMode.continuable,
      bool running = false,
      Size? logicalSize,
      double keyboard = 0,
    }) async {
      fakeConnection.client.routeSubagent(SubagentAddress(parentSessionId: parent, childSessionId: child, mode: mode));
      final h = ChatHarness(
        session: child,
        states: {
          child: ChatState(loading: false, running: running),
          parent: const ChatState(loading: false),
        },
      );
      usePhoneView(tester);
      if (logicalSize != null) tester.view.physicalSize = logicalSize * 2;
      tester.view.viewInsets = FakeViewPadding(bottom: keyboard * 2);
      addTearDown(tester.view.resetViewInsets);
      mockClipboard(tester);
      final views = ComposerViews(permissive: true)..install();
      await tester.pumpWidget(
        testApp(const ChatScreen(), overrides: [...h.overrides, operatingSystemProvider.overrideWithValue('android')]),
      );
      await pumpFrames(tester, 8);
      return (views, ProviderScope.containerOf(tester.element(find.byType(ChatScreen))), h);
    }

    Composer composer(WidgetTester tester) => tester.widget<Composer>(find.byType(Composer));

    testWidgets('replaces the switch row with a fixed capsule that unlocks sending', (tester) async {
      final (views, _, h) = await mount(tester);
      expect(find.byType(SwitchListTile), findsNothing);
      expect(find.byType(NativeSubagentGrant), findsOneWidget);
      final size = tester.getSize(find.byType(NativeSubagentGrant));
      expect(size.height, 34);
      expect(size.width, inInclusiveRange(140, 190));
      expect(views.model('grant')['checked'], isFalse);
      expect(composer(tester).sendAllowed, isFalse);
      composer(tester).controller.text = 'hello';
      composer(tester).onSend();
      await pumpFrames(tester, 3);
      expect(h.controllers[child]!.sent, isEmpty);
      final editorEpoch = views.editorModel['viewEpoch'] as int;
      await views.pick('grant', index: 0);
      await pumpFrames(tester, 4);
      expect(views.model('grant')['checked'], isTrue);
      expect(composer(tester).sendAllowed, isTrue);
      expect(views.editorModel['viewEpoch'], editorEpoch);
      expect(composer(tester).controller.text, 'hello');
      await views.enterEditorText(tester, 'hello world');
      expect(composer(tester).controller.text, 'hello world');
      composer(tester).onSend();
      await pumpFrames(tester, 4);
      expect(h.controllers[child]!.sent, ['hello world']);
      await views.pick('grant', index: 0);
      await pumpFrames(tester, 4);
      expect(composer(tester).sendAllowed, isFalse);
      expect(views.model('grant')['checked'], isFalse);
    });

    testWidgets('returning to the child ignores the previous visit capsule', (tester) async {
      final (views, c, h) = await mount(tester);
      final oldCallback = tester.widget<NativeSubagentGrant>(find.byType(NativeSubagentGrant)).onChanged;
      final oldChannel = views.channel('grant');
      final oldRevision = views.model('grant')['revision'] as int;
      c.read(currentSessionProvider.notifier).select(parent);
      await pumpFrames(tester, 4);
      expect(find.byType(NativeSubagentGrant), findsNothing);
      c.read(currentSessionProvider.notifier).select(child);
      await pumpFrames(tester, 4);
      expect(find.byType(NativeSubagentGrant), findsOneWidget);
      expect(composer(tester).sendAllowed, isFalse);
      oldCallback(true);
      expect(c.read(subagentSendGrantProvider), isNull);
      await views.pick('grant', index: 0, target: oldChannel, revision: oldRevision, event: 1);
      await pumpFrames(tester, 4);
      expect(composer(tester).sendAllowed, isFalse);
      composer(tester).controller.text = 'not authorized';
      composer(tester).onSend();
      await pumpFrames(tester, 3);
      expect(h.controllers[child]!.sent, isEmpty);
    });

    testWidgets('a route that became read-only rejects the still mounted grant', (tester) async {
      final (views, c, _) = await mount(tester);
      fakeConnection.client.routeSubagent(
        const SubagentAddress(parentSessionId: parent, childSessionId: child, mode: SubagentMode.oneShot),
      );
      await views.pick('grant', index: 0);
      expect(c.read(subagentSendGrantProvider), isNull);
    });

    testWidgets('keeps the risk control pinned and moves only one grant when a turn starts', (tester) async {
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      final (views, _, h) = await mount(tester, logicalSize: const Size(320, 720));
      final controller = h.controllers[child]!;
      controller.emit(const ChatState(loading: false, autoApprove: true));
      await pumpFrames(tester);
      final grant = find.byType(NativeSubagentGrant);
      final band = find.byType(ComposerCapsuleRow);
      expect(find.descendant(of: band, matching: grant), findsOneWidget);
      final warning = tester.getRect(find.byType(AutoApprovePill));
      final bounds = tester.getRect(grant);
      expect(warning.right, lessThan(bounds.left));
      expect(bounds.right, lessThanOrEqualTo(320));
      final old = views.channel('grant');
      controller.emit(const ChatState(loading: false, running: true));
      await tester.pump();
      expect(grant, findsOneWidget);
      expect(find.descendant(of: band, matching: grant), findsNothing);
      await pumpFrames(tester);
      await views.pick('grant', target: old, index: 0);
      await tester.pump();
      expect(composer(tester).sendAllowed, isFalse);
      expect(views.channel('grant'), isNot(old));
    });

    testWidgets('is hidden in a read-only one-shot subagent', (tester) async {
      final (views, _, _) = await mount(tester, mode: SubagentMode.oneShot);
      expect(find.byType(NativeSubagentGrant), findsNothing);
      expect(find.byType(SwitchListTile), findsNothing);
      expect(views.models.values.where((m) => m['mode'] == 'grant'), isEmpty);
    });

    testWidgets('keeps the grant reachable when the landscape keyboard folds the dock', (tester) async {
      const landscape = Size(720, 390);
      const keyboard = 150.0;
      final (views, _, _) = await mount(tester, logicalSize: landscape);
      final grant = find.byType(NativeSubagentGrant);
      final band = find.byType(ComposerCapsuleRow);
      expect(find.descendant(of: band, matching: grant), findsOneWidget);
      final old = views.channel('grant');

      tester.view.padding = const FakeViewPadding(top: 48);
      tester.view.viewInsets = const FakeViewPadding(bottom: keyboard * 2);
      await pumpFrames(tester);
      expect(grant, findsOneWidget);
      expect(find.descendant(of: band, matching: grant), findsNothing);
      final bounds = tester.getRect(grant);
      expect(bounds.top, greaterThanOrEqualTo(24));
      expect(bounds.bottom, lessThanOrEqualTo(landscape.height - keyboard));
      expect(grant.hitTestable(), findsOneWidget);

      await views.pick('grant', target: old, index: 0);
      expect(composer(tester).sendAllowed, isFalse);
      await views.pick('grant', index: 0);
      await pumpFrames(tester, 4);
      expect(composer(tester).sendAllowed, isTrue);
      expect(views.model('grant')['checked'], isTrue);
    });

    for (final (name, width, keyboard) in [('narrow screen', 280.0, 0.0), ('keyboard open', 360.0, 300.0)]) {
      testWidgets('stays reachable on a $name while the turn runs', (tester) async {
        final (views, _, _) = await mount(tester, running: true, logicalSize: Size(width, 640), keyboard: keyboard);
        final rect = tester.getRect(find.byType(NativeSubagentGrant));
        expect(rect.height, 34);
        expect(rect.width, width == 280 ? 188 : 190);
        final visible = Rect.fromLTWH(0, 0, width, 640 - keyboard);
        expect(visible.contains(rect.topLeft) && visible.contains(rect.bottomRight - const Offset(1, 1)), isTrue);
        await views.pick('grant', index: 0);
        await pumpFrames(tester, 4);
        expect(views.model('grant')['checked'], isTrue);
        expect(composer(tester).sendAllowed, isTrue);
      });
    }
  });
}
