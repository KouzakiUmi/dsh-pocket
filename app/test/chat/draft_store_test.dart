import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/composer_quote.dart';
import 'package:dsh_app/state/draft_store.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/voice_state.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/voice/voice_bridge.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/widgets/attachments.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';
import 'support/composer_fakes.dart';

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('only text survives a provider scope restart; empty slots are deleted', () async {
    var container = ProviderContainer();
    var store = container.read(draftStoreProvider.notifier);
    final image = DraftAttachment.sniff('图片.png', tinyPng);
    store.save('a', 'A 草稿', [image]);
    store.save('b', 'B 草稿', const []);
    store.clear('b');
    await store.flush();
    container.dispose();
    container = ProviderContainer();
    store = container.read(draftStoreProvider.notifier);
    await store.flush();
    final drafts = container.read(draftStoreProvider).drafts;
    expect(drafts['a']!.text, 'A 草稿');
    expect(drafts['a']!.attachments, isEmpty);
    expect(drafts.containsKey('b'), isFalse);
    container.dispose();
  });

  test('a picture pasted as its bytes is not put back, what was typed before it is (#1684)', () async {
    // As Android reads them: what UTF-8 cannot decode is U+FFFD.
    final jpeg = '\ufffd\ufffd\ufffd\ufffd\u0000\u0010JFIF\u0000MM\u0000*' * 1000;
    final png = '\ufffdPNG\r\n\u001a\n\u0000\u0000\u0000\rIHDR' * 1000;
    SharedPreferences.setMockInitialValues({
      DraftStore.preferenceKey: jsonEncode({
        'pasted': {'t': jpeg, 'at': 5},
        'png': {'t': png, 'at': 4},
        'both': {'t': '看看这张图 $jpeg', 'at': 3},
        'cafe': {'t': 'café$png', 'at': 2},
        'typed': {'t': '明天再问', 'at': 1},
      }),
    });
    final container = ProviderContainer();
    final store = container.read(draftStoreProvider.notifier);
    await store.flush();
    final drafts = container.read(draftStoreProvider).drafts;
    expect(drafts.keys, ['both', 'cafe', 'typed']);
    expect(drafts['both']!.text, '看看这张图');
    expect(drafts['cafe']!.text, 'café');
    expect(drafts['typed']!.text, '明天再问');
    container.dispose();
  });

  test('what was typed before the saved drafts load wins', () async {
    SharedPreferences.setMockInitialValues({
      DraftStore.preferenceKey: jsonEncode({
        'a': {'t': '旧文', 'at': 1},
        'b': {'t': 'B 的旧文', 'at': 2},
      }),
    });
    final container = ProviderContainer();
    final store = container.read(draftStoreProvider.notifier);
    store.save('a', '刚输入的', const []);
    await store.flush();
    final drafts = container.read(draftStoreProvider).drafts;
    expect(drafts['a']!.text, '刚输入的');
    expect(drafts['b']!.text, 'B 的旧文');
    container.dispose();
  });

  test('keeps at most 30 drafts', () async {
    final container = ProviderContainer();
    final store = container.read(draftStoreProvider.notifier);
    for (var i = 0; i < 35; i++) {
      store.save('$i', '草稿 $i', const []);
    }
    await store.flush();
    expect(container.read(draftStoreProvider).drafts, hasLength(30));
    container.dispose();
  });

  testWidgets('switching conversations restores their own text and attachments', (tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    final harness = ChatHarness(session: 'a');
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    final container = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
    final image = DraftAttachment.sniff('图片.png', tinyPng);
    container.read(draftStoreProvider.notifier).save('b', 'B 草稿', [image]);
    await tester.enterText(find.byType(TextField), 'A 草稿');
    container.read(currentSessionProvider.notifier).select('b');
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'B 草稿');
    expect(tester.widget<ComposerTray>(find.byType(ComposerTray)).items, [image]);
    container.read(currentSessionProvider.notifier).select('a');
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'A 草稿');
    expect(find.byType(ComposerTray), findsNothing);
    container.read(currentSessionProvider.notifier).select('c');
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
    expect(find.byType(ComposerTray), findsNothing);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(milliseconds: 500));
  });

  testWidgets('changing conversations exits fullscreen without blending similar mention chips', (tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    final harness = ChatHarness(session: 'a');
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    final container = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
    final image = DraftAttachment.sniff('图片.png', tinyPng);
    container.read(draftStoreProvider.notifier).save('b', '@lib/b.dart ', [image]);
    final field = find.byType(TextField);
    await tester.enterText(field, '@lib/a.dart ');
    await pumpFrames(tester);
    await tester.longPress(find.byType(AttachButton));
    await pumpFrames(tester);
    expect(tester.widget<TextField>(field).expands, isTrue);
    final editor = tester.state<EditableTextState>(find.byType(EditableText));
    container.read(currentSessionProvider.notifier).select('b');
    await pumpFrames(tester);
    expect(editor.mounted, isFalse);
    expect(tester.widget<TextField>(field).expands, isFalse);
    expect(tester.widget<TextField>(field).controller!.text, '@lib/b.dart ');
    expect(tester.widget<ComposerTray>(find.byType(ComposerTray)).items, [image]);
    container.read(currentSessionProvider.notifier).select('a');
    await pumpFrames(tester);
    expect(tester.widget<TextField>(field).controller!.text, '@lib/a.dart ');
    expect(find.byType(ComposerTray), findsNothing);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(milliseconds: 500));
  });

  for (final next in ['text', 'image', 'quote', 'other chat', 'empty']) {
    testWidgets('a failed first message never mixes with the next draft: $next', (tester) async {
      usePhoneView(tester);
      mockClipboard(tester);
      final photo = DraftAttachment.sniff('first.png', tinyPng);
      final other = DraftAttachment.sniff('second.png', tinyPng);
      final ui = ChatHarness(created: 'fresh');
      await tester.pumpWidget(testApp(const ChatScreen(), overrides: ui.overrides));
      await pumpFrames(tester);
      final container = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
      final chat = container.read(chatProvider('fresh').notifier) as FakeChatController;
      final result = Completer<bool>();
      chat.sendResult = result.future;
      final field = find.byType(TextField);
      Future<void> attach(DraftAttachment image) async {
        ui.picker.images = [image];
        await tester.tap(find.byType(AttachButton));
        await pumpFrames(tester);
        await tester.tap(find.text('相册'));
        await pumpFrames(tester);
      }

      await attach(photo);
      container.read(composerQuoteProvider.notifier).set('new', 'old quote');
      await tester.enterText(field, 'first');
      await pumpFrames(tester);
      await tester.tap(find.byIcon(AppIcons.send));
      await pumpFrames(tester);
      expect(chat.sentAttachments.single, [photo]);
      expect(find.byType(ComposerTray), findsNothing);
      if (next == 'text' || next == 'other chat') await tester.enterText(field, 'second');
      if (next == 'image') await attach(other);
      if (next == 'quote') container.read(composerQuoteProvider.notifier).set('fresh', 'new quote');
      if (next == 'other chat') {
        container.read(currentSessionProvider.notifier).select('other');
        await pumpFrames(tester);
        await tester.enterText(field, 'elsewhere');
      }
      result.complete(false);
      await pumpFrames(tester);
      if (next == 'other chat') {
        expect(tester.widget<TextField>(field).controller!.text, 'elsewhere');
        container.read(currentSessionProvider.notifier).select('fresh');
        await pumpFrames(tester);
      }
      final draft = container.read(draftStoreProvider).drafts['fresh'];
      final quote = container.read(composerQuoteProvider)['fresh'];
      if (next == 'empty') {
        expect(draft!.text, 'first');
        expect(draft.attachments, [photo]);
        expect(quote, 'old quote');
        expect(container.read(chatProvider('fresh')).pending, isEmpty);
      } else {
        expect(draft?.attachments ?? const [], next == 'image' ? [other] : isEmpty);
        expect(quote, next == 'quote' ? 'new quote' : null);
        expect(tester.widget<TextField>(field).controller!.text, next == 'image' || next == 'quote' ? '' : 'second');
        final failed = container.read(chatProvider('fresh')).pending.single;
        expect(failed.failed, isTrue);
        expect(failed.text, withQuote('old quote', 'first'));
        expect(failed.attachments, [photo]);
        expect(find.text('编辑后重发'), findsOneWidget);
        if (next == 'text' || next == 'image') {
          chat.sendResult = Future.value(true);
          await tester.tap(find.byIcon(AppIcons.send));
          await pumpFrames(tester);
          expect(chat.sent.last, next == 'text' ? 'second' : '');
          expect(chat.sentAttachments.last, next == 'image' ? [other] : isEmpty);
        }
      }
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(milliseconds: 500));
    });
  }

  testWidgets('a delayed send failure restores only its own conversation', (tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    final harness = ChatHarness(session: 'a');
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    final result = Completer<bool>();
    harness.controllers['a']!.sendResult = result.future;
    await tester.enterText(find.byType(TextField), 'A 的消息');
    await tester.pump();
    await tester.tap(find.byIcon(AppIcons.send));
    await tester.pump();
    final container = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
    container.read(currentSessionProvider.notifier).select('b');
    await tester.pump();
    await tester.enterText(find.byType(TextField), 'B 的草稿');
    result.complete(false);
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'B 的草稿');
    container.read(currentSessionProvider.notifier).select('a');
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'A 的消息');
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(milliseconds: 500));
  });

  testWidgets('switching conversations cancels active dictation', (tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    final bridge = FakeVoiceBridge();
    final harness = ChatHarness(session: 'a');
    await tester.pumpWidget(
      testApp(const ChatScreen(), overrides: [...harness.overrides, voiceBridgeProvider.overrideWithValue(bridge)]),
    );
    await pumpFrames(tester);
    final voice = tester.widget<Composer>(find.byType(Composer)).voice!;
    await voice.start();
    bridge.emit(const VoicePartial('听写内容'));
    await tester.pump();
    expect(voice.active, isTrue);
    await pumpFrames(tester);
    expect(find.byType(AttachButton), findsNothing);
    final container = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
    container.read(currentSessionProvider.notifier).select('b');
    await tester.pump();
    expect(bridge.calls, contains('cancel'));
    expect(voice.active, isFalse);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(milliseconds: 500));
  });

  testWidgets('sending a new conversation leaves the next new draft empty', (tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    final harness = ChatHarness(created: 'fresh');
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    final container = ProviderScope.containerOf(tester.element(find.byType(ChatScreen)));
    await tester.enterText(find.byType(TextField), '你好');
    await tester.pump();
    await tester.tap(find.byIcon(AppIcons.send));
    await pumpFrames(tester);
    container.read(currentSessionProvider.notifier).select(null);
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(milliseconds: 500));
  });
}
