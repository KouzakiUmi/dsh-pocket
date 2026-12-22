import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/bots/bot_chat_kit.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_app/ui/chat/widgets/user_bubble.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

const _type = 'dsh/native/message_body';

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final channels = <String, List<MethodChannel>>{};
  final models = <MethodChannel, Map>{};
  final android = operatingSystemProvider.overrideWithValue('android');
  var fail = false;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      final channel = MethodChannel('$type/${args['id']}');
      (channels[type] ??= []).add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        if (type == _type && fail) throw PlatformException(code: 'render_failed');
        models[channel] = call.arguments as Map;
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels.values.expand((items) => items)) {
        bus.setMockMethodCallHandler(channel, null);
      }
      channels.clear();
      models.clear();
      fail = false;
    });
  });

  List<Map> bodies() => [for (final channel in channels[_type] ?? const <MethodChannel>[]) ?models[channel]];
  Map bodyWithText(String text) => bodies().singleWhere((model) => model['text'] == text);
  int action(Map model, String label) => (model['actions'] as List).indexOf(label);

  Future<void> emit(WidgetTester tester, String method, Map args, {MethodChannel? channel}) async {
    final target = channel ?? channels[_type]!.last;
    await bus.handlePlatformMessage(target.name, target.codec.encodeMethodCall(MethodCall(method, args)), (_) {});
    await tester.pump();
  }

  Future<void> select(WidgetTester tester, Map model, String label, int start, int end, {int? revision}) => emit(
    tester,
    'select',
    {'revision': revision ?? model['revision'], 'index': action(model, label), 'start': start, 'end': end},
  );

  testWidgets('native replies apply and clear reading fonts and inline code colors in place', (tester) async {
    const pack = ThemePack(
      id: 'book',
      name: 'Book',
      folderPath: '/private/theme',
      assetRevision: 7,
      typography: ThemeTypographySpec(
        uiFont: 'ui.ttf',
        readingFont: 'book.ttf',
        readingLineHeight: 1.74,
        readingLetterSpacing: .6,
      ),
      components: ThemeComponentSpec(useReadingFontForReply: true, assistantStyle: ThemeAssistantStyle.card),
      palette: ThemePaletteSpec(
        light: ThemeColorOverrides(
          assistantBubble: 0xff121212,
          onAssistantBubble: 0xffeeeeee,
          inlineCodeBg: 0xff223344,
          inlineCodeFg: 0xffddffee,
        ),
      ),
    );
    Future<Map> show(ThemePack? theme) async {
      await tester.pumpWidget(
        testApp(
          Theme(
            data: buildLightTheme(
              themePack: theme,
              loadedFonts: theme == null ? const {} : const {'book.ttf': 'Book', 'ui.ttf': 'UI'},
            ),
            child: const Scaffold(body: BotReplyText(text: '正文 `code`')),
          ),
          overrides: [android],
        ),
      );
      await pumpFrames(tester);
      expect(find.byType(AndroidView), findsOneWidget);
      final model = models[channels[_type]!.last]!;
      expect(model['text'], '正文 code');
      return model;
    }

    final themed = await show(pack);
    expect(themed['uiFont'], {
      'themeFont': {'id': 'book', 'file': 'book.ttf', 'revision': 7},
    });
    expect(themed.toString(), isNot(contains('/private/theme')));
    expect(themed['fg'], 0xffeeeeee);
    expect(themed['lineHeight'], 1.74);
    expect(themed['letterSpacing'], .6);
    final code = (themed['spans'] as List).single;
    expect(code['bg'], 0xff223344);
    expect(code['color'], 0xffddffee);
    final serif = await show(pack.copyWith(typography: const ThemeTypographySpec(readingFont: 'serif')));
    expect(channels[_type], hasLength(1));
    expect(serif['revision'], greaterThan(themed['revision']));
    expect(serif['uiFont'], {'family': 'serif'});
    expect(serif['letterSpacing'], isNot(themed['letterSpacing']));
    // Removing the card changes the parent layout and may create a new view.
    final plain = await show(null);
    expect(plain['fg'], isNot(themed['fg']));
    expect(plain['uiFont']?['themeFont'], isNull);
    expect((plain['spans'] as List).single['bg'], isNot(code['bg']));
  });

  for (final agent in [false, true]) {
    testWidgets('${agent ? "Agent" : "DSH"} list projects ordinary rich text and localized actions', (tester) async {
      usePhoneView(tester);
      final items = <ChatItem>[
        UserChatItem(seq: 1, time: DateTime(2026), text: 'question', images: const [], files: const []),
        AssistantChatItem(id: 'reply-1', time: DateTime(2026), seq: 2, text: '回答 **粗体** 和 `code`', reasoning: ''),
      ];
      final harness = ChatHarness(
        session: 's1',
        states: {'s1': ChatState(items: items, loading: false)},
      );
      await tester.pumpWidget(
        testApp(
          agent
              ? Scaffold(
                  body: AgentChatList(items: items, turns: const [], running: false, onQuote: (_) {}),
                )
              : const ChatScreen(),
          overrides: [...harness.overrides, android],
        ),
      );
      await pumpFrames(tester);
      expect(bodies(), hasLength(2));

      final user = bodyWithText('question');
      expect(user['actions'], containsAll(['引用', '朗读', '更多']));
      expect(user['actions'], agent ? isNot(contains('编辑后重发')) : contains('编辑后重发'));
      final reply = bodyWithText('回答 粗体 和 code');
      expect(reply['actions'], containsAll(['引用', '朗读', '更多']));
      expect(reply['live'], isFalse);
      expect(reply['tap'], isTrue);
      expect(reply['size'], isA<double>());
      expect(reply['lineHeight'], isA<double>());
      expect(reply['letterSpacing'], isA<double>());
      final theme = Theme.of(tester.element(find.byType(Scaffold).first));
      expect(reply['accent'], theme.colorScheme.primary.toARGB32());
      expect(reply['fg'], theme.colorScheme.onSurface.toARGB32());
      final spans = (reply['spans'] as List).cast<Map>();
      final bold = spans.singleWhere((span) => span['bold'] == true);
      final mono = spans.singleWhere((span) => span['mono'] == true);
      expect('回答 粗体 和 code'.substring(bold['start'], bold['end']), '粗体');
      expect('回答 粗体 和 code'.substring(mono['start'], mono['end']), 'code');
      expect(reply.toString(), isNot(contains('reply-1')));
    });
  }

  testWidgets('UserBubble handles tap, quote and edit while drag, stale and UTF16 splits stay inert', (tester) async {
    usePhoneView(tester);
    var taps = 0;
    var edits = 0;
    final quotes = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: UserBubble(text: 'A🙂B', onTap: () => taps++, onEdit: () => edits++, onQuote: quotes.add),
        ),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    final model = bodyWithText('A🙂B');
    expect(model['tap'], isTrue);

    await emit(tester, 'tap', {'revision': model['revision']});
    expect(taps, 1);
    await tester.drag(find.byType(AndroidView), const Offset(48, 0));
    await emit(tester, 'selection', {'revision': model['revision'], 'active': true});
    await emit(tester, 'tap', {'revision': model['revision']});
    expect(taps, 1, reason: 'a selection drag is not a tap');

    for (final call in [
      () => select(tester, model, '引用', 1, 3, revision: (model['revision'] as int) - 1),
      () => select(tester, model, '不存在', 1, 3),
      () => select(tester, model, '引用', 0, 2),
      () => select(tester, model, '引用', 2, 4),
      () => select(tester, model, '引用', 0, 0),
      () => select(tester, model, '引用', 0, 99),
    ]) {
      await call();
    }
    expect(quotes, isEmpty);
    expect(edits, 0);
    await select(tester, model, '引用', 1, 3);
    expect(quotes, ['🙂']);
    await select(tester, model, '编辑后重发', 3, 4);
    expect(edits, 1);
  });

  testWidgets('streaming keeps one native channel and expires callbacks from the old revision', (tester) async {
    usePhoneView(tester);
    final quotes = <String>[];
    const initial = AssistantChatItem(id: 'draft', text: '开始 **粗**', reasoning: '', streaming: true);
    final harness = ChatHarness(session: 's1');
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: AgentChatList(items: const [initial], turns: const [], running: true, onQuote: quotes.add),
        ),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester);
    final first = bodyWithText('开始 粗');
    final channel = channels[_type]!.single;
    await emit(tester, 'selection', {'revision': first['revision'], 'active': true}, channel: channel);

    const updated = AssistantChatItem(id: 'draft', text: '更新 **粗体** 和 `code`', reasoning: '', streaming: true);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: AgentChatList(items: const [updated], turns: const [], running: true, onQuote: quotes.add),
        ),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester);
    expect(channels[_type], hasLength(1));
    final next = bodyWithText('更新 粗体 和 code');
    expect(next['live'], isTrue);
    expect(next['revision'], greaterThan(first['revision']));
    await select(tester, first, '引用', 0, 2, revision: first['revision']);
    expect(quotes, isEmpty);
    await select(tester, next, '引用', 0, 2);
    expect(quotes, ['更新']);
  });

  testWidgets('credentials, quotes, mentions and rich interactive replies keep their dedicated widgets', (
    tester,
  ) async {
    usePhoneView(tester);
    final items = <ChatItem>[
      UserChatItem(
        seq: 1,
        time: DateTime(2026),
        text: 'sk-4c1f0e7b9a2d4e6f8a1b3c5d7e9fa3f9',
        images: const [],
        files: const [],
      ),
      UserChatItem(seq: 2, time: DateTime(2026), text: '@lib/main.dart', images: const [], files: const []),
      UserChatItem(seq: 3, time: DateTime(2026), text: '> 之前的回答\n\n继续讨论', images: const [], files: const []),
      const AssistantChatItem(id: 'code', seq: 4, text: '```dart\nfinal x = 1;\n```', reasoning: ''),
      const AssistantChatItem(id: 'image', seq: 5, text: '![图](https://example.com/a.png)', reasoning: ''),
      const AssistantChatItem(id: 'math', seq: 6, text: r'$$x^2$$', reasoning: ''),
    ];
    final harness = ChatHarness(
      session: 's1',
      states: {'s1': ChatState(items: items, loading: false)},
    );
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: [...harness.overrides, android]));
    await pumpFrames(tester);
    expect(channels[_type], isNull);
    expect(find.byType(UserBubble), findsWidgets);
    expect(find.byType(MarkdownBody), findsWidgets);
  });

  testWidgets('native render failure retries in place and non-Android keeps the Flutter bubble', (tester) async {
    usePhoneView(tester);
    final quotes = <String>[];
    fail = true;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: UserBubble(text: 'i', onQuote: quotes.add),
        ),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('message-body-retry')), findsOneWidget);
    fail = false;
    await tester.tap(find.byKey(const ValueKey('message-body-retry')));
    await pumpFrames(tester);
    expect(channels[_type], hasLength(2));
    final model = bodyWithText('i');
    await select(tester, model, '引用', 0, 1);
    expect(quotes, ['i']);

    await tester.pumpWidget(
      testApp(
        const Scaffold(body: UserBubble(text: '非 Android 原文')),
        overrides: [operatingSystemProvider.overrideWithValue('ohos')],
      ),
    );
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(UserBubble), findsOneWidget);
    expect(find.text('非 Android 原文', findRichText: true), findsOneWidget);
  });
}
