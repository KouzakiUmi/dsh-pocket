import 'package:dsh_app/speech/read_aloud.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/bots/bot_chat_kit.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/widgets/message_actions.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/composer_views.dart';

import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

void main() {
  late ComposerViews composer;
  setUp(() => composer = ComposerViews());
  setUpAll(loadTestFonts);
  const name = 'dsh/native/reply_actions';
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final bars = <MethodChannel, Map>{};
  final channels = <MethodChannel>[];
  final copied = <String>[];
  final texts = <MethodChannel, List<String>>{};
  final bodyVersions = <MethodChannel, int>{};
  final android = operatingSystemProvider.overrideWithValue('android');
  bool reject = false;
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    bus.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') copied.add(call.arguments['text']);
      return null;
    });
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      if (composer.create(args)) return args['id'];
      if (args['viewType'] == 'dsh/native/message_body') {
        final channel = MethodChannel("dsh/native/message_body/${args['id']}");
        final renders = texts[channel] = [];
        bus.setMockMethodCallHandler(channel, (call) async {
          expect(call.method, 'render');
          renders.add(call.arguments['text'] as String);
          bodyVersions[channel] = call.arguments['revision'] as int;
          return null;
        });
        addTearDown(() => bus.setMockMethodCallHandler(channel, null));
        return args['id'];
      }
      expect(args['viewType'], name);
      final channel = MethodChannel('$name/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        if (reject) throw PlatformException(code: 'render_failed');
        bars[channel] = call.arguments as Map;
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      for (final channel in [SystemChannels.platform_views, SystemChannels.platform, ...channels]) {
        bus.setMockMethodCallHandler(channel, null);
      }
      channels.clear();
      bars.clear();
      texts.clear();
      bodyVersions.clear();
      copied.clear();
      reject = false;
    });
  });

  Future<void> pick(int index, {int? revision, MethodChannel? from}) {
    final channel = from ?? channels.last;
    return bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': revision ?? bars[channel]!['revision'], 'index': index}),
      ),
      (_) {},
    );
  }

  for (final agent in [false, true]) {
    testWidgets(
      'real ${agent ? "Agent" : "DSH"} list copies from the current reply without sending text to the toolbar',
      (tester) async {
        usePhoneView(tester);
        final items = [
          UserChatItem(seq: 1, time: DateTime(2026), text: 'question', images: const [], files: const []),
          AssistantChatItem(
            id: 'reply-identifier',
            seq: 2,
            time: DateTime(2026),
            text: 'answer **body**',
            reasoning: '',
          ),
        ];
        final harness = ChatHarness(
          session: 's1',
          states: {'s1': ChatState(items: items, loading: false)},
        );
        await tester.pumpWidget(
          testApp(
            agent
                ? Scaffold(
                    body: AgentChatList(items: items, turns: const [], running: false),
                  )
                : const ChatScreen(),
            overrides: [...harness.overrides, android],
          ),
        );
        await pumpFrames(tester);
        expect(texts.values.map((t) => t.last), unorderedEquals(['question', 'answer body']));
        expect(bars, hasLength(1));
        final model = bars.values.single;
        expect(model['rows'][0]['icon'], AppIcons.copy.codePoint);
        expect(model.toString(), isNot(contains('answer')));
        expect(model.toString(), isNot(contains('reply-identifier')));
        expect(find.byKey(const ValueKey('reply-share')), findsNothing);
        await pick(0);
        await pumpFrames(tester, 2);
        expect(copied, ['answer **body**']);
        expect(bars.values.single['rows'][0]['active'], isTrue);
        await tester.pump(const Duration(seconds: 2));
        await tester.pump();
        expect(bars.values.single['rows'][0]['active'], isFalse);
      },
    );
  }

  testWidgets('Bot reply keeps the same native document when the stream finishes', (tester) async {
    Future<void> show(bool live) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: BotReplyText(text: 'hello **there**', streaming: live),
          ),
          overrides: [android],
        ),
      );
      await pumpFrames(tester);
    }

    await show(true);
    final renders = texts.values.single;
    expect(renders.last, 'hello there');
    await show(false);
    expect(texts.values.single, same(renders));
    expect(renders.last, 'hello there');
  });

  testWidgets('Android selection scrolls near the edge of the viewport only inside the selected message', (
    tester,
  ) async {
    usePhoneView(tester);
    final scroll = ScrollController();
    addTearDown(scroll.dispose);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            height: 200,
            child: SingleChildScrollView(
              controller: scroll,
              child: Column(
                children: [
                  BotReplyText(text: List.filled(18, 'long message').join('\n\n')),
                  const SizedBox(height: 800),
                ],
              ),
            ),
          ),
        ),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    final channel = texts.keys.single;
    final revision = bodyVersions[channel]!;
    Future<void> send(String method, Map<String, Object> fields) async {
      await bus.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall(method, {'revision': revision, ...fields})),
        (_) {},
      );
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
    }

    await send('edge', {'y': 193.0});
    expect(scroll.offset, 0);
    await send('selection', {'active': true});
    await send('edge', {'y': 193.0, 'revision': revision - 1});
    await send('edge', {'y': 1e9});
    expect(scroll.offset, 0);
    await send('edge', {'y': 193.0});
    expect(scroll.offset, 24);
    await send('edge', {'y': 25.0});
    expect(scroll.offset, 0);
    final height = tester.getSize(find.byType(AndroidView)).height;
    expect(height, greaterThan(200));
    scroll.jumpTo(height - 200);
    await tester.pump();
    await send('edge', {'y': height - 2});
    expect(scroll.offset, closeTo(height - 200, 0.01));
    await send('selection', {'active': false});
    await send('edge', {'y': height - 190});
    expect(scroll.offset, closeTo(height - 200, 0.01));
  });

  testWidgets('streaming a new reply leaves the earlier native toolbar and its callbacks intact', (tester) async {
    usePhoneView(tester);
    final history = <ChatItem>[
      UserChatItem(seq: 1, time: DateTime(2026), text: 'first', images: const [], files: const []),
      const AssistantChatItem(seq: 2, id: 'a2', text: 'finished', reasoning: ''),
      UserChatItem(seq: 3, time: DateTime(2026), text: 'next', images: const [], files: const []),
    ];
    ChatState state(int index) => ChatState(
      running: true,
      loading: false,
      items: [
        ...history,
        AssistantChatItem(id: 'draft', text: 'delta $index', reasoning: '', streaming: true),
      ],
    );
    final harness = ChatHarness(session: 's1', states: {'s1': state(0)});
    await tester.pumpWidget(testApp(const ChatScreen(), overrides: [...harness.overrides, android]));
    await pumpFrames(tester);
    final first = bars.values.single;
    final earlier = texts.values.singleWhere((t) => t.last == 'finished');
    final count = earlier.length;
    final live = texts.values.singleWhere((t) => t.last == 'delta 0');
    for (var i = 1; i <= 10; i++) {
      harness.controllers['s1']!.emit(state(i));
      await tester.pump(const Duration(milliseconds: 30));
    }
    expect(earlier, hasLength(count));
    expect(live.last, 'delta 10');
    expect(channels, hasLength(1));
    expect(bars.values.single['revision'], first['revision']);
    await pick(0, revision: first['revision']);
    expect(copied, ['finished']);
    await tester.pump(const Duration(seconds: 2));
  });

  testWidgets('busy fork and regeneration are inert, speech loading can be cancelled, stale taps are dropped', (
    tester,
  ) async {
    final actions = <String>[];
    Future<void> show(bool busy) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: ReplyActionRow(
              text: () => 'body',
              onShare: () => actions.add('share'),
              onReadAloud: () => actions.add('speech'),
              reading: busy ? ReadAloudPhase.loading : ReadAloudPhase.playing,
              onBranch: () => actions.add('branch'),
              branching: busy,
              onRegenerate: () => actions.add('redo'),
              regenerating: busy,
              onMore: () => actions.add('more'),
            ),
          ),
          overrides: [android],
        ),
      );
      await tester.pumpAndSettle();
    }

    await show(true);
    final model = bars.values.single;
    expect(model['rows'][2]['busy'], isTrue);
    expect(model['rows'][2]['enabled'], isTrue);
    expect(model['rows'][3]['enabled'], isFalse);
    expect(model['rows'][4]['enabled'], isFalse);
    for (final index in [-1, 2, 3, 4, 6]) {
      await pick(index);
    }
    expect(actions, ['speech']);
    await show(false);
    expect(bars.values.single['rows'][2]['icon'], AppIcons.stop.codePoint);
    await pick(3, revision: model['revision']);
    expect(actions, ['speech']);
    for (final index in [1, 3, 4, 5]) {
      await pick(index);
    }
    expect(actions, ['speech', 'share', 'branch', 'redo', 'more']);
  });

  testWidgets('narrow reply wraps targets and keeps the footnote reachable', (tester) async {
    final actions = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            width: 120,
            child: ReplyActionRow(
              text: () => 'copy',
              onShare: () {},
              onReadAloud: () {},
              onBranch: () => actions.add('branch'),
              onRegenerate: () {},
              onMore: () => actions.add('more'),
              trailing: const Text('footnote'),
            ),
          ),
        ),
        overrides: [android],
      ),
    );
    await tester.pumpAndSettle();
    expect(bars, hasLength(2));
    expect(find.text('footnote'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await pick(0);
    await pick(2);
    expect(actions, ['branch', 'more']);
  });

  testWidgets('vertical drags over reply actions scroll the chat and never copy', (tester) async {
    final scroll = ScrollController();
    addTearDown(scroll.dispose);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ListView(
            controller: scroll,
            children: [
              const SizedBox(height: 200),
              ReplyActionRow(text: () => 'not copied'),
              const SizedBox(height: 1000),
            ],
          ),
        ),
        overrides: [android],
      ),
    );
    await tester.pumpAndSettle();
    await tester.drag(find.byType(AndroidView), const Offset(0, -110));
    await tester.pumpAndSettle();
    expect(scroll.offset, greaterThan(0));
    expect(copied, isEmpty);
  });

  testWidgets('failure stays in the toolbar with a working retry and retired channel', (tester) async {
    reject = true;
    await tester.pumpWidget(
      testApp(
        Scaffold(body: ReplyActionRow(text: () => 'current')),
        overrides: [android],
      ),
    );
    await tester.pumpAndSettle();
    final retry = find.byKey(const ValueKey('reply-actions-retry-0'));
    expect(retry, findsOneWidget);
    expect(tester.takeException(), isNull);
    reject = false;
    await tester.tap(retry);
    await tester.pumpAndSettle();
    expect(channels, hasLength(2));
    await pick(0, from: channels.first, revision: 1);
    expect(copied, isEmpty);
    await pick(0);
    expect(copied, ['current']);
    await tester.pump(const Duration(seconds: 2));
  });
}
