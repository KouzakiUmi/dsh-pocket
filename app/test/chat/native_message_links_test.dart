import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

const _type = 'dsh/native/message_body';
const _launcher = MethodChannel('plugins.flutter.io/url_launcher');

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final channels = <MethodChannel>[];
  final views = <MethodChannel>[];
  final models = <MethodChannel, Map>{};
  final launches = <MethodCall>[];
  // Android is injected per page so non-Android coverage stays independent.

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final body = args['viewType'] == _type;
      final channel = MethodChannel('${args['viewType']}/${args['id']}');
      views.add(channel);
      if (body) channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        models[channel] = call.arguments as Map;
        return null;
      });
      return args['id'];
    });
    bus.setMockMethodCallHandler(_launcher, (call) async {
      launches.add(call);
      return true;
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      bus.setMockMethodCallHandler(_launcher, null);
      for (final channel in views) {
        bus.setMockMethodCallHandler(channel, null);
      }
      views.clear();
      channels.clear();
      models.clear();
      launches.clear();
    });
  });

  List<Map> bodies() => [for (final channel in channels) models[channel]!];
  Map bodyWithText(String text) => bodies().singleWhere((model) => model['text'] == text);

  Future<void> openReply(
    WidgetTester tester,
    String text, {
    ValueChanged<String>? onQuote,
    String os = 'android',
    bool live = false,
    bool tall = false,
  }) async {
    usePhoneView(tester);
    // Long replies mount native parts only near the viewport. A tall view
    // keeps every part on screen for assertions over the whole text.
    if (tall) tester.view.physicalSize = const Size(780, 1688 * 20);
    final item = AssistantChatItem(id: 'reply', seq: 1, text: text, reasoning: '', streaming: live);
    final harness = ChatHarness(session: 's1');
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: AgentChatList(items: [item], turns: const [], running: live, onQuote: onQuote),
        ),
        overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue(os)],
      ),
    );
    await pumpFrames(tester);
  }

  Future<void> emit(WidgetTester tester, String method, Map args, {MethodChannel? channel}) async {
    final target = channel ?? channels.last;
    await bus.handlePlatformMessage(target.name, target.codec.encodeMethodCall(MethodCall(method, args)), (_) {});
    await tester.pump();
  }

  Future<void> link(WidgetTester tester, Map model, int index, {int? revision}) =>
      emit(tester, 'link', {'revision': revision ?? model['revision'], 'index': index});

  Future<void> select(WidgetTester tester, Map model, int start, int end) => emit(tester, 'select', {
    'revision': model['revision'],
    'index': (model['actions'] as List).indexOf('引用'),
    'start': start,
    'end': end,
  });

  testWidgets('native link model hides URL and only current unselected safe links launch externally', (tester) async {
    await openReply(tester, '[中文](https://example.com/secret)');
    final model = bodyWithText('中文');
    expect(model['links'], hasLength(1));
    expect(model['links'].single, {'start': 0, 'end': 2});
    expect(model.toString(), isNot(contains('example.com')));
    expect(model.toString(), isNot(contains('secret')));

    await link(tester, model, 0, revision: (model['revision'] as int) - 1);
    await link(tester, model, -1);
    await link(tester, model, 99);
    expect(launches, isEmpty);
    await emit(tester, 'selection', {'revision': model['revision'], 'active': true});
    await link(tester, model, 0);
    expect(launches, isEmpty);

    await emit(tester, 'selection', {'revision': model['revision'], 'active': false});
    await link(tester, model, 0);
    expect(launches, hasLength(1));
    expect(launches.single.arguments['url'], 'https://example.com/secret');

    await openReply(tester, '[危险](javascript:alert(1))');
    final dangerous = bodyWithText('危险');
    expect(dangerous['links'], hasLength(1));
    await link(tester, dangerous, 0);
    expect(launches, hasLength(1));
  });

  testWidgets('Agent table links resolve by cell and reject stale or incomplete addresses', (tester) async {
    await openReply(tester, '''
|甲|乙|
|---|---|
|[相同](https://example.com/a)|[相同](https://example.com/b)|

> [!TIP]
> [相同](https://example.com/c)''');
    final table = views.singleWhere((channel) => channel.name.startsWith('dsh/native/message_table/'));
    final alert = views.singleWhere((channel) => channel.name.startsWith('dsh/native/message_alert/'));
    final revision = models[table]!['revision'] as int;
    final pick = {'revision': revision, 'row': 1, 'column': 1, 'index': 0};
    await emit(tester, 'link', {'revision': revision, 'index': 0}, channel: table);
    await emit(tester, 'link', {...pick, 'revision': revision - 1}, channel: table);
    await emit(tester, 'link', {...pick, 'row': 0}, channel: table);
    await emit(tester, 'link', {...pick, 'column': 2}, channel: table);
    expect(launches, isEmpty);
    await emit(tester, 'link', pick, channel: table);
    await emit(tester, 'link', {...pick, 'column': 0}, channel: table);
    await emit(tester, 'link', {'revision': models[alert]!['revision'], 'index': 0}, channel: alert);
    expect(launches.map((e) => e.arguments['url']), [
      'https://example.com/b',
      'https://example.com/a',
      'https://example.com/c',
    ]);
  });

  testWidgets('long prose uses ordered native chunks and the last chunk quotes its own range', (tester) async {
    final quotes = <String>[];
    final paragraphs = [for (var i = 0; i < 80; i++) '第 $i 段：${'正文内容' * 20}'];
    final text = paragraphs.join('\n\n');
    expect(text.length, greaterThan(4000));
    await openReply(tester, text, onQuote: quotes.add, tall: true);

    final chunks = bodies();
    expect(chunks.length, greaterThan(1));
    String compact(String value) => value.replaceAll(RegExp(r'\s+'), '');
    final joined = chunks.map((chunk) => chunk['text'] as String).join();
    expect(compact(joined), compact(text));
    for (final chunk in chunks) {
      expect(chunk['text'], isNotEmpty);
      expect(chunk['revision'], isA<int>());
    }

    final last = chunks.last;
    final tail = last['text'] as String;
    final end = tail.trimRight().length;
    await select(tester, last, end - 2, end);
    expect(quotes, [tail.substring(end - 2, end)]);
  });

  testWidgets('a single long styled paragraph splits links without breaking emoji', (tester) async {
    final label = '🙂正文' * 1800;
    await openReply(tester, '[**$label**](https://example.com/path)', tall: true);
    final parts = bodies();
    expect(parts.length, greaterThan(1));
    expect(parts.map((part) => part['text']).join(), label);
    for (final part in parts) {
      final body = part['text'] as String;
      expect(body.codeUnitAt(0) & 0xfc00, isNot(0xdc00));
      expect(part['links'], [
        {'start': 0, 'end': body.length},
      ]);
      expect((part['spans'] as List).singleWhere((span) => span['bold'] == true)['end'], body.length);
      expect(part['actions'], contains('选择文字'));
    }
    await link(tester, parts.last, 0);
    expect(launches.single.arguments['url'], 'https://example.com/path');
  });

  testWidgets('a streaming append leaves completed native parts alone', (tester) async {
    final text = '第一段文字。' * 800;
    await openReply(tester, text, live: true, tall: true);
    final before = bodies();
    expect(before.length, greaterThan(1));
    expect(before.first['live'], isFalse);
    expect(before.last['live'], isTrue);
    await openReply(tester, '$text追加文字', live: true, tall: true);
    final after = bodies();
    expect(after.first, same(before.first));
    expect(after.last['text'], endsWith('追加文字'));
  });

  testWidgets('non-Android keeps the Markdown renderer and does not create native links', (tester) async {
    await openReply(tester, '[中文](https://example.com/secret)', os: 'ohos');
    expect(channels, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(MarkdownBody), findsOneWidget);
    expect(launches, isEmpty);
  });
}
