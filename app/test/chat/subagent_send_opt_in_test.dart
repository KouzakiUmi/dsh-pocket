import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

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

}
