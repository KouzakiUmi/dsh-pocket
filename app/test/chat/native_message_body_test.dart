import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/platform/native_panel.dart' show defaultMaxNativePanelPayloadBytes;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/table_tint_state.dart';
import 'package:dsh_app/ui/bots/bot_chat_kit.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/chat_list.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/artifact_preview.dart' show ImageViewerPage;
import 'package:dsh_app/ui/chat/dsh_ui/dsh_ui.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_app/ui/chat/render/markdown_image.dart';
import 'package:dsh_app/ui/chat/render/markdown_math.dart';
import 'package:dsh_app/ui/chat/render/native_message_math.dart'
    show NativeMessageMath, debugNativeMathCacheEntries, debugNativeMathLayoutCount;
import 'package:dsh_app/ui/chat/widgets/message_menu.dart' show MenuImagePreview;
import 'package:dsh_app/ui/chat/widgets/message_selection.dart'
    show
        clearNativeMessageCaches,
        debugNativeReplyParseCount,
        debugNativeTableLayoutCount,
        debugNativeTextLayoutCacheEntries,
        debugNativeTextLayoutCacheWeight;
import 'package:dsh_app/ui/chat/widgets/user_bubble.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/gestures.dart' show HorizontalDragGestureRecognizer, LongPressGestureRecognizer;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart' show PlatformViewLayer;
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

const _image = 'dsh/native/message_image';
const _math = 'dsh/native/message_math';
const _type = 'dsh/native/message_body';
const _table = 'dsh/native/message_table';
const _alert = 'dsh/native/message_alert';
const _code = 'dsh/native/message_code';

Widget _mathSource(BuildContext context) => const Text('公式原文');

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final channels = <String, List<MethodChannel>>{};
  final models = <MethodChannel, Map>{};
  final renders = <MethodChannel, int>{};
  var disposed = 0;
  final android = operatingSystemProvider.overrideWithValue('android');
  var fail = false;
  Completer<void>? pendingCode;
  final clipboard = <String>[];

  setUp(() {
    clearNativeMessageCaches();
    debugNativeReplyParseCount = 0;
    debugNativeTableLayoutCount = 0;
    debugNativeMathLayoutCount = 0;
    SharedPreferences.setMockInitialValues({});
    bus.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') clipboard.add(call.arguments['text'] as String);
      return null;
    });
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method == 'dispose') disposed++;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      final channel = MethodChannel('$type/${args['id']}');
      (channels[type] ??= []).add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        renders[channel] = (renders[channel] ?? 0) + 1;
        if (type == _code && pendingCode != null) {
          await pendingCode!.future;
          throw PlatformException(code: 'render_failed');
        }
        if (type.startsWith('dsh/native/message_') && fail) throw PlatformException(code: 'render_failed');
        models[channel] = call.arguments as Map;
        return null;
      });
      return args['hybrid'] == true ? null : args['id'];
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels.values.expand((items) => items)) {
        bus.setMockMethodCallHandler(channel, null);
      }
      bus.setMockMethodCallHandler(SystemChannels.platform, null);
      clipboard.clear();
      channels.clear();
      models.clear();
      renders.clear();
      disposed = 0;
      fail = false;
      pendingCode = null;
    });
  });

  // Long messages mount native parts only near the viewport. A tall view
  // keeps every part on screen for assertions over the whole text.
  void tallView(WidgetTester tester, [double height = 12000]) {
    tester.view.physicalSize = Size(tester.view.physicalSize.width, height * tester.view.devicePixelRatio);
    addTearDown(tester.view.reset);
  }

  final nativeParts = find.byWidgetPredicate(
    (w) => w.key is ValueKey<String> && (w.key! as ValueKey<String>).value.startsWith('native-part-'),
  );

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

  Future<void> rich(
    WidgetTester tester,
    String text, {
    ThemePack? pack,
    ValueChanged<String>? quote,
    bool live = false,
  }) async {
    await tester.pumpWidget(
      testApp(
        Theme(
          data: buildLightTheme(themePack: pack),
          child: Scaffold(
            body: SingleChildScrollView(
              child: BotReplyText(text: text, onQuote: quote, streaming: live),
            ),
          ),
        ),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
  }

  testWidgets('Android renders themed heading, quote, ordinary paragraphs and a fence in reading order', (
    tester,
  ) async {
    usePhoneView(tester);
    const theme = ThemePack(
      id: 'reply',
      name: 'Reply',
      palette: ThemePaletteSpec(light: ThemeColorOverrides(heading: 0xff145624, rule: 0xffaa2345)),
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, codeRadius: 10),
      components: ThemeComponentSpec(
        headingStyle: ThemeHeadingStyle.marker,
        codeHeaderStyle: ThemeCodeHeaderStyle.plain,
      ),
      typography: ThemeTypographySpec(headingScale: 1.2, headingWeight: 800, headingFont: 'serif', codeScale: 1.2),
    );
    final quotes = <String>[];
    await rich(
      tester,
      '## 标题\n\n正文\n\n> 引用 [链接](https://example.com/private)\n\n```dart title="demo"\nfinal answer = 42;\n```\n\n结尾',
      pack: theme,
      quote: quotes.add,
    );
    expect(find.byType(MarkdownBody), findsNothing);
    final header = bodyWithText('标题');
    expect(header['heading'], 2);
    expect(header['fg'], 0xff145624);
    expect(header['rule'], 0xffaa2345);
    expect(header['decoration'], 'marker');
    expect(header['weight'], 800);
    expect(header['uiFont'], {'family': 'serif'});
    expect(header['size'], closeTo(21.6, .001));
    expect(bodyWithText('正文').containsKey('heading'), isFalse);
    final quoted = bodyWithText('引用 链接');
    expect(quoted['decoration'], 'quote');
    expect(quoted['links'], [
      {'start': 3, 'end': 5},
    ]);
    expect(quoted.toString(), isNot(contains('example.com')));
    expect(bodyWithText('结尾')['actions'], contains('选择文字'));
    final channel = channels[_code]!.single;
    final code = models[channel]!;
    expect(code['label'], 'dart');
    expect(code['text'], 'final answer = 42;');
    expect(code['headerFill'], 0);
    expect(code['cardStyle']['shape'], 'bevel');
    expect(code['spans'], isNotEmpty);
    expect(code['size'], closeTo(15.6, .001));
    await emit(tester, 'select', {
      'revision': code['revision'],
      'index': action(code, '引用'),
      'start': 6,
      'end': 12,
    }, channel: channel);
    expect(quotes, ['answer']);
  });

  testWidgets('list items keep inline runs, nested rows, explicit breaks and UTF16 ranges', (tester) async {
    usePhoneView(tester);
    const linkText = '看到🙂';
    const boldText = '粗体🙂';
    const expected =
        '• Worktree: agent-effort-native（保留未退出）\n'
        '• dart analyze：无问题；git diff --check：通过。\n'
        '• 链接 $linkText 和 $boldText\n'
        '• 子项 child\n'
        '• 换行\n继续';
    await rich(
      tester,
      '- Worktree: `agent-effort-native`（保留未退出）\n'
      '- `dart analyze`：无问题；`git diff --check`：通过。\n'
      '- 链接 [$linkText](https://example.com/private) 和 **$boldText**\n'
      '  - 子项 `child`\n'
      '  - 换行<br>继续',
    );
    final body = bodies().single;
    expect(body['text'], expected);
    expect(linkText.length, greaterThan(linkText.runes.length));
    expect(boldText.length, greaterThan(boldText.runes.length));

    final spans = (body['spans'] as List).cast<Map>();
    final mono = [
      for (final span in spans.where((span) => span['mono'] == true))
        expected.substring(span['start'] as int, span['end'] as int),
    ];
    expect(mono, ['agent-effort-native', 'dart analyze', 'git diff --check', 'child']);
    final bold = spans.singleWhere((span) => span['bold'] == true);
    expect(expected.substring(bold['start'] as int, bold['end'] as int), boldText);
    final linkStart = expected.indexOf(linkText);
    expect(body['links'], [
      {'start': linkStart, 'end': linkStart + linkText.length},
    ]);
  });

  testWidgets('code wrap and copy keep the same channel and reject stale buttons', (tester) async {
    await rich(tester, '```dart\nprint(1);\n```');
    final channel = channels[_code]!.single;
    final first = models[channel]!;
    expect(first['wrap'], false);
    await emit(tester, 'wrap', {'revision': first['revision']}, channel: channel);
    await pumpFrames(tester);
    final wrapped = models[channel]!;
    expect(wrapped['wrap'], true);
    expect(wrapped['wrapLabel'], isNot(first['wrapLabel']));
    await emit(tester, 'copy', {'revision': first['revision']}, channel: channel);
    expect(clipboard, isEmpty);
    await emit(tester, 'copy', {'revision': wrapped['revision']}, channel: channel);
    await pumpFrames(tester);
    expect(clipboard, ['print(1);']);
    expect(models[channel]!['copied'], true);
    await tester.pump(const Duration(seconds: 2));
    await pumpFrames(tester);
    expect(models[channel]!['copied'], false);
    expect(channels[_code], hasLength(1));
  });

  for (final language in ['text', 'dart']) {
    testWidgets('$language wrap and unwrap paint the current native bounds on the first frame', (tester) async {
      usePhoneView(tester);
      final line = 'long_identifier_' * 10;
      await rich(tester, '```$language\n$line\n```');
      final channel = channels[_code]!.single;
      final surface = find.byType(AndroidViewSurface);
      final controller = tester.widget<AndroidViewSurface>(surface).controller;
      final width = tester.getSize(surface).width;
      final fontSize = models[channel]!['size'];

      void checkFrame(double height, {required bool wrapped}) {
        final view = tester.widget<AndroidViewSurface>(surface);
        expect(view.controller, same(controller));
        final gestures = view.gestureRecognizers.map((f) => f.type);
        expect(gestures.contains(HorizontalDragGestureRecognizer), !wrapped);
        expect(gestures, contains(LongPressGestureRecognizer));
        // Check the submitted layer, not just the host SizedBox: an old
        // single-line texture can stretch even when layout has the right size.
        final layer = tester.layers.whereType<PlatformViewLayer>().singleWhere((l) => l.viewId == controller.viewId);
        expect(layer.rect.size, Size(width, height));
        expect(models[channel]!['size'], fontSize);
        expect(models[channel]!['wrap'], wrapped);
      }

      Future<void> measure(double height) async {
        await bus.handlePlatformMessage(
          channel.name,
          channel.codec.encodeMethodCall(MethodCall('height', height)),
          (_) {},
        );
        await tester.pump();
      }

      await measure(84);
      checkFrame(84, wrapped: false);
      for (final wrapped in [true, false, true]) {
        await emit(tester, 'wrap', {'revision': models[channel]!['revision']}, channel: channel);
        checkFrame(wrapped ? 84 : 296, wrapped: wrapped);
        await measure(wrapped ? 296 : 84);
        checkFrame(wrapped ? 296 : 84, wrapped: wrapped);
      }
      expect(channels[_code], hasLength(1));
    });
  }

  testWidgets('long code has one toolbar which copies the entire fence', (tester) async {
    tallView(tester);
    final source = List.generate(240, (i) => 'line $i').join('\n');
    await rich(tester, '```text\n$source\n```');
    final parts = channels[_code]!;
    expect(parts.length, greaterThan(1));
    expect(nativeParts, findsNWidgets(parts.length));
    expect(parts.where((c) => models[c]!['header'] == true), [parts.first]);
    expect(parts.map((c) => models[c]!['text']).join('\n'), source);
    await emit(tester, 'copy', {'revision': models[parts.last]!['revision']}, channel: parts.last);
    expect(clipboard, isEmpty);
    await emit(tester, 'copy', {'revision': models[parts.first]!['revision']}, channel: parts.first);
    await tester.pump(const Duration(seconds: 2));
    expect(clipboard, [source]);
  });

  testWidgets('equal rebuilds keep the native model and revision, real changes still resend', (tester) async {
    usePhoneView(tester);
    const text = '正文 **粗体** [链接](https://example.com/a)\n\n```dart\nprint(1);\n```';
    await rich(tester, text);
    final body = channels[_type]!.single;
    final code = channels[_code]!.single;
    Map<String, Object?> host(String type) =>
        tester.widgetList<NativePanelHost>(find.byType(NativePanelHost)).singleWhere((h) => h.viewType == type).model;
    final bodyModel = host(_type);
    final codeModel = host(_code);
    final bodyRenders = renders[body]!;
    final codeRenders = renders[code]!;
    final parses = debugNativeReplyParseCount;
    expect(models[body]!['revision'], bodyModel['revision']);
    expect(models[code]!['revision'], codeModel['revision']);

    // Each pass rebuilds the theme, fields, spans and action lists from scratch.
    for (var i = 0; i < 3; i++) {
      await rich(tester, text);
    }
    expect(channels[_type], [body]);
    expect(channels[_code], [code]);
    expect(renders[body], bodyRenders);
    expect(renders[code], codeRenders);
    expect(debugNativeReplyParseCount, parses);
    expect(host(_type), same(bodyModel));
    expect(host(_code), same(codeModel));
    expect(models[body]!['revision'], bodyModel['revision']);

    await emit(tester, 'wrap', {'revision': codeModel['revision']}, channel: code);
    await pumpFrames(tester);
    expect(renders[code], codeRenders + 1);
    expect(models[code]!['wrap'], isTrue);
    expect(models[code]!['revision'], greaterThan(codeModel['revision'] as int));
    expect(renders[body], bodyRenders);

    await rich(tester, text.replaceFirst('正文', '新的正文'));
    expect(channels[_type], [body]);
    expect(renders[body], bodyRenders + 1);
    expect(models[body]!['text'], startsWith('新的正文'));
    expect(models[body]!['revision'], greaterThan(bodyModel['revision'] as int));
  });

  testWidgets('long replies mount native parts near the viewport and release distant ones', (tester) async {
    usePhoneView(tester);
    final scroll = ScrollController();
    addTearDown(scroll.dispose);
    final text = [for (var i = 0; i < 160; i++) '第 $i 段：${'正文内容' * 20}'].join('\n\n');
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SingleChildScrollView(
            controller: scroll,
            child: BotReplyText(text: text),
          ),
        ),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    final total = nativeParts.evaluate().length;
    expect(total, greaterThan(8));
    final viewport = tester.getRect(find.byType(SingleChildScrollView).first);
    bool native(int i) =>
        find.descendant(of: nativeParts.at(i), matching: find.byType(AndroidView)).evaluate().isNotEmpty;
    int mounted() => find.byType(AndroidView).evaluate().length;
    final sent = <String>{};

    void check() {
      sent.addAll([for (final model in bodies()) model['text'] as String]);
      for (var i = 0; i < total; i++) {
        final rect = tester.getRect(nativeParts.at(i));
        if (rect.bottom <= viewport.top || rect.top >= viewport.bottom) continue;
        expect(native(i), isTrue, reason: 'visible part $i is native');
        final model = tester
            .widget<NativePanelHost>(find.descendant(of: nativeParts.at(i), matching: find.byType(NativePanelHost)))
            .model;
        expect(sent, contains(model['text']), reason: 'visible part $i was rendered');
      }
      expect(mounted(), lessThanOrEqualTo(6));
    }

    check();
    expect(mounted(), lessThanOrEqualTo(3));
    expect(channels[_type], hasLength(mounted()));
    final extent = scroll.position.maxScrollExtent;
    for (final target in [extent / 2, extent]) {
      scroll.jumpTo(target);
      await pumpFrames(tester);
      check();
    }
    expect(native(0), isFalse);
    expect(native(total - 1), isTrue);
    expect(disposed, greaterThan(0));
    expect(channels[_type]!.length, greaterThan(3));
    expect(channels[_type]!.length, lessThan(total + 3));
    // Placeholders keep the height of the views they replace.
    expect(scroll.position.maxScrollExtent, closeTo(extent, .5));

    final created = channels[_type]!.length;
    scroll.jumpTo(0);
    await pumpFrames(tester);
    check();
    expect(native(0), isTrue);
    expect(native(total - 1), isFalse);
    final recreated = [for (final channel in channels[_type]!.skip(created)) models[channel]!['text'] as String];
    expect(recreated.any((text) => text.startsWith('第 0 段')), isTrue);
    expect(scroll.position.maxScrollExtent, closeTo(extent, .5));
  });

  testWidgets('unwrapped long code splits at line breaks into bounded parts', (tester) async {
    usePhoneView(tester);
    tallView(tester, 16000);
    final wide = List.generate(400, (i) => 'line $i ${'x' * 300}').join('\n');
    final single = 'y' * 20000;
    await rich(tester, '```text\n$wide\n```\n\n```text\n$single\n```');
    expect(tester.takeException(), isNull);
    final hosts = [
      for (final host in tester.widgetList<NativePanelHost>(find.byType(NativePanelHost)))
        if (host.viewType == _code) host,
    ];
    expect(hosts, hasLength(channels[_code]!.length));
    for (final host in hosts) {
      expect(host.model['wrap'], isFalse);
      expect(host.initialHeight, isNotNull);
      expect(host.initialHeight!.isFinite, isTrue);
      expect(host.initialHeight!, lessThan(2400));
    }
    final texts = [for (final channel in channels[_code]!) models[channel]!['text'] as String];
    expect(texts.where((text) => text == single), hasLength(1));
    final parts = [
      for (final text in texts)
        if (text != single) text,
    ];
    expect(parts.length, inInclusiveRange(4, 10));
    expect(parts.join('\n'), wide);
    for (final part in parts) {
      expect(part, isNot(startsWith('\n')));
      expect(part, isNot(endsWith('\n')));
    }
  });

  testWidgets('an unwrapped code line over the native payload budget falls back to Flutter', (tester) async {
    final code = 'x' * (defaultMaxNativePanelPayloadBytes ~/ 2 - 128);
    await rich(tester, '```text\n$code\n```');
    expect(find.byType(MarkdownBody), findsOneWidget);
    expect(channels[_code], isNull);
    expect(tester.takeException(), isNull);
  });

  testWidgets('diff spans and Mermaid preview stay distinct, code failures retry without substituting a text block', (
    tester,
  ) async {
    fail = true;
    await rich(tester, '```diff\n-old\n+new\n```');
    expect(find.byKey(const ValueKey('message-code-retry')), findsOneWidget);
    expect(find.byType(MarkdownBody), findsNothing);
    fail = false;
    await tester.tap(find.byKey(const ValueKey('message-code-retry')));
    await pumpFrames(tester);
    final diff = models[channels[_code]!.last]!;
    final spans = (diff['spans'] as List).cast<Map>();
    expect(spans[0]['bg'], isNotNull);
    expect(spans[0]['bg'], isNot(spans[1]['bg']));
    await rich(tester, '```mermaid\ngraph TD\nA-->B\n```');
    final mermaid = models[channels[_code]!.last]!;
    expect(mermaid['mermaid'], true);
    expect(mermaid['previewLabel'], '预览');
  });

  testWidgets('appending code preserves the preceding paragraph and the completed fence', (tester) async {
    await rich(tester, '开头', live: true);
    final lead = channels[_type]!.single;
    await rich(tester, '开头\n\n```dart\nfinal a = 1;', live: true);
    final code = channels[_code]!.single;
    expect(channels[_type]!.single, same(lead));
    expect(models[code]!['text'], 'final a = 1;');
    await rich(tester, '开头\n\n```dart\nfinal a = 1;\n```\n\n尾部', live: true);
    expect(channels[_code]!.single, same(code));
    expect(models[lead]!['text'], '开头');
    final previous = models[code]!;
    expect(previous['live'], false);
    await rich(tester, '开头\n\n```dart\nfinal a = 1;\n```\n\n尾部继续', live: true);
    expect(models[code], same(previous));
    expect(models[channels[_type]!.last]!['text'], '尾部继续');
  });

  testWidgets('unwrapped code can claim horizontal drags but leaves vertical drags to the list', (tester) async {
    usePhoneView(tester);
    final scroll = ScrollController();
    addTearDown(scroll.dispose);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            width: 280,
            height: 180,
            child: SingleChildScrollView(
              controller: scroll,
              child: Column(
                children: [
                  BotReplyText(text: '```text\n${"x" * 200}\n```'),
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
    final view = find.byType(AndroidViewSurface);
    await tester.drag(view, const Offset(-85, 0));
    await tester.pumpAndSettle();
    expect(scroll.offset, 0);
    await tester.drag(view, const Offset(0, -80));
    await tester.pumpAndSettle();
    expect(scroll.offset, greaterThan(0));
  });

  testWidgets('alert quotes keep their priority and ordinary code in rich Markdown is still native', (tester) async {
    await rich(tester, '> [!WARNING]\n> Be careful\n\n```sh\necho ok\n```');
    expect(find.byType(MarkdownBody), findsNothing);
    final warning = models[channels[_alert]!.single]!;
    expect(warning['text'], 'Be careful');
    expect(warning['title'], isNotEmpty);
    expect(warning['header'], isTrue);
    expect(models[channels[_code]!.single]!['text'], 'echo ok');
    expect(channels[_type], isNull);
  });

  testWidgets('all alert kinds carry localized labels, pack shape and selectable content', (tester) async {
    usePhoneView(tester);
    const theme = ThemePack(
      id: 'cut',
      name: 'Cut',
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel),
    );
    final quotes = <String>[];
    const kinds = ['NOTE', 'TIP', 'IMPORTANT', 'WARNING', 'CAUTION'];
    await rich(
      tester,
      [for (final kind in kinds) '> [!$kind]\n> **内容** [说明](https://example.com/private)'].join('\n\n'),
      pack: theme,
      quote: quotes.add,
    );
    expect(find.byType(MarkdownBody), findsNothing);
    final alerts = [for (final channel in channels[_alert]!) models[channel]!];
    expect(alerts, hasLength(5));
    expect(alerts.map((e) => e['title']).toSet(), hasLength(5));
    for (final alert in alerts) {
      expect(alert['text'], '内容 说明');
      expect(alert['cardStyle']['shape'], 'bevel');
      expect(alert['links'], [
        {'start': 3, 'end': 5},
      ]);
      expect(alert.toString(), isNot(contains('private')));
      expect(alert['fill'], isNot(0));
    }
    final first = alerts.first;
    await emit(tester, 'select', {
      'revision': first['revision'],
      'index': action(first, '引用'),
      'start': 0,
      'end': 2,
    }, channel: channels[_alert]!.first);
    expect(quotes, ['内容']);
  });

  testWidgets('table respects tint, alignment and bounded width and routes selection by cell', (tester) async {
    usePhoneView(tester);
    SharedPreferences.setMockInitialValues({TableTintController.key: 'fill'});
    final quotes = <String>[];
    await rich(
      tester,
      '前言\n\n|标题|对齐|数量|\n|:---|:---:|---:|\n|**甲**|[😀好](https://example.com/private)|3|\n|乙||${"长" * 36}|\n\n结尾',
      quote: quotes.add,
    );
    expect(find.byType(MarkdownBody), findsNothing);
    final channel = channels[_table]!.single;
    final table = models[channel]!;
    expect(table['aligns'], ['left', 'center', 'right']);
    expect(table['widths'].last, 260.0);
    expect(table.toString(), isNot(contains('private')));
    final rows = table['rows'] as List;
    expect(rows, hasLength(3));
    expect(rows[0]['header'], isTrue);
    expect(rows[0]['fill'], isNot(0));
    expect(rows[1]['fill'], 0);
    expect(rows[2]['fill'], isNot(0));
    expect(rows[1]['cells'][0]['spans'].first['bold'], isTrue);
    expect(rows[1]['cells'][1]['links'], [
      {'start': 0, 'end': 3},
    ]);
    expect(rows[2]['cells'][1]['text'], '');
    expect(bodies().map((m) => m['text']), ['前言', '结尾']);
    Future<void> pick(int row, int col, int start, {int? revision}) => emit(tester, 'select', {
      'revision': revision ?? table['revision'],
      'index': action(table, '引用'),
      'row': row,
      'column': col,
      'start': start,
      'end': 3,
    }, channel: channel);
    await pick(1, 1, 1);
    await pick(-1, 1, 0);
    await pick(1, 3, 0);
    await pick(1, 1, 0, revision: 0);
    expect(quotes, isEmpty);
    await pick(1, 1, 0);
    expect(quotes, ['😀好']);
  });

  testWidgets('tall tables share column geometry, not groups, and keep all rows in order', (tester) async {
    usePhoneView(tester);
    tallView(tester);
    SharedPreferences.setMockInitialValues({TableTintController.key: 'none'});
    final rows = [for (var i = 0; i < 78; i++) '|第$i行|$i|'];
    await rich(tester, '|标签|值|\n|---|---|\n${rows.join("\n")}\n\n中间\n\n|第二张|值|\n|---|---|\n|不同|1|');
    final tables = [for (final channel in channels[_table]!) models[channel]!];
    // A one-band table mounts at once; bands of a tall one follow a frame later.
    final second = tables.singleWhere((model) => (model['rows'] as List).first['cells'][0]['text'] == '第二张');
    final bands = [
      for (final model in tables)
        if (!identical(model, second)) model,
    ];
    expect(bands.length, greaterThan(1));
    final first = bands.first;
    final labels = <String>[];
    for (final model in bands) {
      expect(model['widths'], first['widths']);
      expect(model['group'], first['group']);
      for (final row in model['rows'] as List) {
        expect(row['fill'], 0);
        labels.add(row['cells'][0]['text'] as String);
      }
    }
    expect(labels, ['标签', for (var i = 0; i < 78; i++) '第$i行']);
    expect(second['group'], isNot(first['group']));
  });

  testWidgets('static tall table measurement survives a real remount', (tester) async {
    usePhoneView(tester);
    final rows = [for (var i = 0; i < 78; i++) '|第$i行|$i|'];
    final text = '|标签|值|\n|---|---|\n${rows.join("\n")}';
    final theme = buildLightTheme();
    Future<void> mount(Widget child) => tester.pumpWidget(
      testApp(
        Theme(data: theme, child: child),
        overrides: [android],
      ),
    );
    Widget message() => Scaffold(
      body: SingleChildScrollView(child: BotReplyText(text: text)),
    );
    await mount(message());
    await pumpFrames(tester);
    final layouts = debugNativeTableLayoutCount;
    final parses = debugNativeReplyParseCount;
    final tables = channels[_table]!.toList();
    expect(layouts, greaterThan(0));

    await mount(const SizedBox.shrink());
    await pumpFrames(tester);
    await mount(message());
    await pumpFrames(tester);
    expect(debugNativeTableLayoutCount, layouts);
    expect(debugNativeReplyParseCount, parses);
    expect(channels[_table]!.length, greaterThan(tables.length));
  });

  testWidgets('standalone media, display math and interactive fences do not displace native blocks', (tester) async {
    usePhoneView(tester);
    await rich(tester, r'''开头

![图](https://example.com/example.png)

|甲|乙|
|---|---|
|1|2|

$$x^2$$

> [!NOTE]
> 注解

```dsh-ui
{}
```

结尾''');
    expect(find.byType(MarkdownBody), findsNothing);
    expect(find.byType(MarkdownImage), findsOneWidget);
    expect(find.byType(MathFormula), findsNothing);
    expect(channels[_math], hasLength(1));
    expect(find.byType(DshUiBlock), findsOneWidget);
    expect(channels[_code], isNull);
    expect(channels[_table], hasLength(1));
    expect(channels[_alert], hasLength(1));
    expect(bodies().map((m) => m['text']), ['开头', '结尾']);
  });

  testWidgets('a failed table retries in place and completed rows stay put as the reply grows', (tester) async {
    usePhoneView(tester);
    const text = '|甲|乙|\n|---|---|\n|1|2|';
    fail = true;
    await rich(tester, text, live: true);
    expect(find.byType(MarkdownBody), findsNothing);
    const retry = ValueKey('message-table-retry');
    expect(find.byKey(retry), findsOneWidget);
    fail = false;
    await tester.tap(find.byKey(retry));
    await pumpFrames(tester);
    expect(find.byKey(retry), findsNothing);
    final channel = channels[_table]!.last;
    expect(models[channel]!['live'], isTrue);
    await rich(tester, '$text\n\n正文', live: true);
    final closed = models[channel]!;
    expect(closed['live'], isFalse);
    await rich(tester, '$text\n\n正文继续', live: true);
    expect(identical(models[channel], closed), isTrue);
    expect(bodyWithText('正文继续')['live'], isTrue);
  });

  testWidgets('plain live paragraphs keep one native body and update their text in place', (tester) async {
    await rich(tester, '第一段', live: true);
    final channel = channels[_type]!.single;
    await rich(tester, '第一段\n\n第二段', live: true);
    expect(channels[_type], [channel]);
    expect(models[channel]!['text'], '第一段\n\n第二段');
    expect(models[channel]!['live'], isTrue);
    await rich(tester, '第一段\n\n第二段');
    expect(channels[_type], [channel]);
    expect(models[channel]!['text'], '第一段\n\n第二段');
    expect(models[channel]!['live'], isFalse);
  });

  testWidgets('native text layout cache is cleared by memory pressure', (tester) async {
    await rich(tester, '缓存这段文本');
    expect(debugNativeTextLayoutCacheEntries, greaterThan(0));
    expect(debugNativeTextLayoutCacheWeight, greaterThan(0));
    await bus.handlePlatformMessage(
      SystemChannels.system.name,
      SystemChannels.system.codec.encodeMessage({'type': 'memoryPressure'}),
      (_) {},
    );
    await tester.pump();
    expect(debugNativeTextLayoutCacheEntries, 0);
    expect(debugNativeTextLayoutCacheWeight, 0);
  });

  testWidgets('oversize linked cells and alerts preserve emoji boundaries across bands', (tester) async {
    usePhoneView(tester);
    tallView(tester);
    final label = '🙂单元格' * 500;
    final linked = '[**$label**](https://example.com/a)';
    await rich(tester, '|甲|乙|\n|---|---|\n|$linked|同一行|\n\n> [!TIP]\n> $linked');
    final chunks = [for (final channel in channels[_table]!) models[channel]!];
    expect(chunks.length, greaterThan(1));
    final parts = [
      for (final chunk in chunks)
        for (final row in chunk['rows'] as List)
          if (row['header'] == false) row['cells'][0] as Map,
    ];
    expect(parts.map((c) => c['text']).join(), label);
    final alerts = [for (final channel in channels[_alert]!) models[channel]!];
    expect(alerts.length, greaterThan(1));
    expect(alerts.where((e) => e['header'] == true), hasLength(1));
    expect(alerts.map((e) => e['text']).join(), label);
    for (final cell in [...parts, ...alerts]) {
      final text = cell['text'] as String;
      expect(text.runes, isNot(contains(0xfffd)));
      expect(cell['links'], [
        {'start': 0, 'end': text.length},
      ]);
      final spans = cell['spans'] as List;
      expect(spans.any((span) => span['bold'] == true && span['start'] == 0 && span['end'] == text.length), isTrue);
    }
  });

  testWidgets('display math sends vector glyphs, rules and text, and reuses settled geometry', (tester) async {
    usePhoneView(tester);
    const tex = r'\frac{1}{\sqrt{x^2+1}}+\text{速度}';
    const formula = r'$$' + tex + r'$$';
    await rich(tester, formula, live: true);
    final channel = channels[_math]!.single;
    final first = models[channel]!;
    expect(first['label'], tex);
    expect(first['height'], greaterThan(20));
    final ops = first['ops'] as List;
    expect(ops.any((op) => op['kind'] == 'path' && op['points'] is Float32List), isTrue);
    expect(ops.any((op) => op['kind'] == 'text' && op['text'].contains('速')), isTrue);
    expect(find.byType(MathFormula), findsNothing);
    await rich(tester, '$formula\n\n正文', live: true);
    expect(identical(models[channel], first), isTrue);
    expect(bodyWithText('正文')['live'], isTrue);
  });

  testWidgets('display math layout cache survives remount and evicts the oldest formula', (tester) async {
    usePhoneView(tester);
    final formulas = [for (var i = 0; i < 26; i++) '\$\$x^{$i}+1\$\$'];
    await rich(tester, formulas.join('\n\n'));
    expect(channels[_math], hasLength(26));
    expect(debugNativeMathCacheEntries, 24);
    final layouts = debugNativeMathLayoutCount;
    expect(layouts, 26);

    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
    await rich(tester, formulas[10]);
    expect(debugNativeMathLayoutCount, layouts, reason: 'a retained formula does not shape again');

    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
    await rich(tester, formulas.first);
    expect(debugNativeMathLayoutCount, layouts + 1, reason: 'the evicted oldest formula shapes again');
    expect(debugNativeMathCacheEntries, 24);
  });

  testWidgets('a formula over the payload budget keeps its selectable source', (tester) async {
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: NativeMessageMath(
            tex: r'x^2',
            style: TextStyle(fontSize: 16),
            maxPayloadBytes: 32,
            onTap: null,
            source: _mathSource,
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    expect(find.text('公式原文'), findsOneWidget);
    expect(find.byType(NativePanelHost), findsNothing);
  });

  testWidgets('invalid math stays selectable and a platform failure retries without Flutter math', (tester) async {
    usePhoneView(tester);
    await rich(tester, r'$$\nosuchfunction{z}$$');
    expect(channels[_math], isNull);
    expect(bodies().single['text'], contains('nosuchfunction'));
    fail = true;
    await rich(tester, r'$$x^2$$');
    expect(find.byType(MathFormula), findsNothing);
    const key = ValueKey('message-math-retry');
    expect(find.byKey(key), findsOneWidget);
    fail = false;
    await tester.tap(find.byKey(key));
    await pumpFrames(tester);
    expect(models[channels[_math]!.last]!['ops'], isNotEmpty);
  });

  testWidgets('data images send original bytes and a themed edge, ignoring stale decode errors', (tester) async {
    usePhoneView(tester);
    const pack = ThemePack(
      id: 'photo',
      name: 'Photo',
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel),
    );
    final image = '![120x80](data:image/png;base64,${base64Encode(tinyPng)})';
    await rich(tester, image, pack: pack);
    final channel = channels[_image]!.single;
    final model = models[channel]!;
    expect(model['bytes'], tinyPng);
    expect(model['cardStyle']['shape'], 'bevel');
    expect(model.toString(), isNot(contains('base64')));
    expect(model['maxWidth'], 120);
    expect(model['maxHeight'], 80);
    expect(find.byType(Image), findsNothing);
    await emit(tester, 'error', {'revision': 0}, channel: channel);
    expect(find.byType(AndroidView), findsOneWidget);
    await emit(tester, 'error', {'revision': model['revision']}, channel: channel);
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsNothing);
    await tester.tap(find.textContaining('重试').first);
    await pumpFrames(tester);
    expect(channels[_image]!, hasLength(2));
    expect(models[channels[_image]!.last]!['bytes'], tinyPng);
  });

  testWidgets('oversized inline image bytes fall back to Flutter without a native payload', (tester) async {
    final bytes = Uint8List(1024 * 1024 + 1);
    final url = 'data:image/png;base64,${base64Encode(bytes)}';
    await tester.pumpWidget(
      testApp(
        Scaffold(body: MarkdownImage(url: url)),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    expect(channels[_image], isNull);
    expect(find.byType(Image), findsOneWidget);
    expect(tester.takeException(), isNull);
    clearInlineImageByteCache();
  });

  testWidgets('native image preview stays in its own reply gallery and rejects old taps', (tester) async {
    usePhoneView(tester);
    final data = 'data:image/png;base64,${base64Encode(tinyPng)}';
    await rich(tester, '![一]($data)\n\n说明\n\n![二]($data)');
    expect(channels[_image], hasLength(2));
    final second = channels[_image]!.last;
    final model = models[second]!;
    await emit(tester, 'open', {'revision': 0}, channel: second);
    expect(find.byType(ImageViewerPage), findsNothing);
    await emit(tester, 'open', {'revision': model['revision']}, channel: second);
    await pumpFrames(tester);
    final page = tester.widget<ImageViewerPage>(find.byType(ImageViewerPage));
    expect(page.images, hasLength(2));
    expect(page.initial, 1);
  });

  testWidgets('an old session read cannot replace an Android preview or leak its path', (tester) async {
    usePhoneView(tester);
    final reader = _DelayedImages();
    final cache = CachedImageReader(reader);
    Future<void> show(String session) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: MarkdownImageScope(
              sessionId: session,
              child: const MarkdownImage(url: '/private/images/report.png'),
            ),
          ),
          overrides: [android, workspaceImageReaderProvider.overrideWithValue(cache)],
        ),
      );
      await pumpFrames(tester);
    }

    await show('old-session');
    await show('new-session');
    expect(reader.pending.keys, containsAll(['old-session', 'new-session']));
    reader.pending['new-session']!.complete(RasterImage(MemoryImage(tinyPng)));
    await pumpFrames(tester);
    final active = models[channels[_image]!.single]!;
    expect(active['bytes'], tinyPng);
    expect(active.toString(), isNot(contains('session')));
    expect(active.toString(), isNot(contains('private')));
    reader.pending['old-session']!.complete(RasterImage(MemoryImage(Uint8List.fromList([1, 2, 3]))));
    await pumpFrames(tester);
    expect(channels[_image], hasLength(1));
    expect(models[channels[_image]!.single]!['bytes'], tinyPng);
  });

  testWidgets('a web image uses the displayed response in the long press menu, keeping URL and token out of Android', (
    tester,
  ) async {
    usePhoneView(tester);
    var reads = 0;
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: BotReplyText(text: '![插图](https://example.com/private.png?token=secret)')),
        overrides: [
          android,
          markdownImageClientProvider.overrideWithValue(
            () => MockClient((request) async {
              reads++;
              expect(request.headers.containsKey('cookie'), isFalse);
              return http.Response.bytes(tinyPng, 200);
            }),
          ),
        ],
      ),
    );
    await pumpFrames(tester);
    expect(reads, 1);
    final channel = channels[_image]!.single;
    final model = models[channel]!;
    expect(model['bytes'], tinyPng);
    expect(model.toString(), isNot(contains('private.png')));
    expect(model.toString(), isNot(contains('secret')));
    await emit(tester, 'actions', {'revision': model['revision']}, channel: channel);
    await pumpFrames(tester);
    final preview = tester.widget<MenuImagePreview>(find.byType(MenuImagePreview));
    expect((preview.image as MemoryImage).bytes, tinyPng);
    expect(reads, 1);
    expect(find.byType(ImageViewerPage), findsNothing);
  });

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

  testWidgets('code and image failure and retry inside one reply preserve the text above', (tester) async {
    usePhoneView(tester);
    final firstRender = Completer<void>();
    pendingCode = firstRender;
    final text = [
      for (var i = 0; i < 10; i++) '## Before $i',
      '## Reading here',
      '```dart\nprint(1);\nprint(2);\nprint(3);\n```',
      '![300x180](data:image/png;base64,${base64Encode(tinyPng)})',
      for (var i = 0; i < 35; i++) '## After $i',
    ].join('\n\n');
    final harness = ChatHarness(
      session: 's1',
      states: {
        's1': ChatState(
          loading: false,
          items: [AssistantChatItem(seq: 1, id: 'long', text: text, reasoning: '')],
        ),
      },
    );
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: ChatList(sessionId: 's1', topInset: 24, bottomInset: 0)),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester, 10);
    final reading = find.byWidgetPredicate((w) => w is NativePanelHost && w.model['text'] == 'Reading here');
    final position = tester.widget<CustomScrollView>(find.byType(CustomScrollView)).controller!.position;
    position.jumpTo(position.pixels + tester.getTopLeft(reading).dy - 20);
    await pumpFrames(tester, 5);
    void checkReading() => expect(tester.getTopLeft(reading).dy, closeTo(20, .5));
    checkReading();
    final retired = channels[_code]!.single;
    pendingCode = null;
    firstRender.complete();
    await pumpFrames(tester, 3);
    final retry = find.byKey(const ValueKey('message-code-retry'));
    expect(retry, findsOneWidget);
    checkReading();
    await tester.tap(retry);
    await pumpFrames(tester, 3);
    expect(channels[_code], hasLength(2));
    checkReading();
    await bus.handlePlatformMessage(
      retired.name,
      retired.codec.encodeMethodCall(const MethodCall('height', 700)),
      (_) {},
    );
    await tester.pump();
    checkReading();

    final image = channels[_image]!.single;
    await emit(tester, 'error', {'revision': models[image]!['revision']}, channel: image);
    checkReading();
    await tester.tap(find.textContaining('重试').first);
    await pumpFrames(tester, 3);
    expect(channels[_image], hasLength(2));
    checkReading();
    final fresh = channels[_image]!.last;
    await bus.handlePlatformMessage(fresh.name, fresh.codec.encodeMethodCall(const MethodCall('height', 80)), (_) {});
    await tester.pump();
    checkReading();
  });

  for (final agent in [false, true]) {
    for (final running in [false, true]) {
      testWidgets('measurements inside one reply keep the reading block (agent=$agent, running=$running)', (
        tester,
      ) async {
        usePhoneView(tester);
        final content = [
          for (var i = 1; i <= 24; i++) ...['## Section $i', 'Body $i with several words in this paragraph.'],
        ].join('\n\n');
        final items = <ChatItem>[AssistantChatItem(seq: 2, id: 'long', text: content, reasoning: '')];
        final turns = [if (running) TurnTrace(turn: 1, startSeq: 1, start: DateTime(2026), spans: const [])];
        final harness = ChatHarness(
          session: 's1',
          states: {'s1': ChatState(items: items, loading: false, turns: turns, running: running)},
        );
        await tester.pumpWidget(
          testApp(
            Scaffold(
              body: agent
                  ? AgentChatList(items: items, turns: turns, running: running, topPadding: 24)
                  : const ChatList(sessionId: 's1', topInset: 24, bottomInset: 0),
            ),
            overrides: [...harness.overrides, android],
          ),
        );
        await pumpFrames(tester, 20);
        final position = tester.widget<CustomScrollView>(find.byType(CustomScrollView)).controller!.position;
        Finder section(int i) => find.byWidgetPredicate((w) => w is NativePanelHost && w.model['text'] == 'Section $i');
        final reading = section(12);
        position.jumpTo(position.pixels + tester.getTopLeft(reading).dy - 18);
        await pumpFrames(tester, 8);
        expect(tester.getTopLeft(reading).dy, closeTo(18, .5));
        expect(position.extentBefore, greaterThan(300));
        expect(position.extentAfter, greaterThan(300));
        Future<void> measure(int i, double height) async {
          final channel = models.entries.singleWhere((e) => e.value['text'] == 'Section $i').key;
          await bus.handlePlatformMessage(
            channel.name,
            channel.codec.encodeMethodCall(MethodCall('height', height)),
            (_) {},
          );
        }

        for (final (above, below, y) in [(123.0, 250.0, 18.0), (42.0, 50.0, 26.0)]) {
          position.jumpTo(position.pixels + tester.getTopLeft(reading).dy - y);
          await tester.pump();
          await measure(5, above);
          await measure(18, below);
          await tester.pump();
          expect(tester.getSize(section(5)).height, closeTo(above, .5));
          expect(tester.getSize(section(18)).height, closeTo(below, .5));
          expect(tester.getTopLeft(reading).dy, closeTo(y, .5), reason: 'First frame');
          await pumpFrames(tester, 4);
          expect(tester.getTopLeft(reading).dy, closeTo(y, .5));
        }

        if (!agent) {
          // An older page can arrive between a native callback and layout.
          await measure(5, 98);
          await measure(18, 185);
          harness.controllers['s1']!.emit(
            ChatState(
              items: [
                UserChatItem(seq: 0, time: DateTime(2026), text: 'Earlier', images: const [], files: const []),
                ...items,
              ],
              turns: turns,
              running: running,
              loading: false,
            ),
          );
          await tester.pump();
          expect(tester.getTopLeft(reading).dy, closeTo(26, .5), reason: 'Resize plus history prepend');
        }
      });
    }

    for (final running in [false, true]) {
      testWidgets('late native heights keep visible text still (agent=$agent, running=$running)', (tester) async {
        usePhoneView(tester);
        final items = <ChatItem>[
          for (var i = 1; i <= 42; i++)
            UserChatItem(seq: i, time: DateTime(2026), text: 'message $i', images: const [], files: const []),
        ];
        // A running turn puts all these rows after the center. Completed
        // history grows in the other direction, above the center.
        final turns = [if (running) TurnTrace(turn: 1, startSeq: 0, start: DateTime(2026), spans: const [])];
        final harness = ChatHarness(
          session: 's1',
          states: {'s1': ChatState(items: items, loading: false, turns: turns, running: running)},
        );
        await tester.pumpWidget(
          testApp(
            Scaffold(
              body: agent
                  ? AgentChatList(items: items, turns: turns, running: running)
                  : const ChatList(sessionId: 's1', topInset: 0, bottomInset: 0),
            ),
            overrides: [...harness.overrides, android],
          ),
        );
        await pumpFrames(tester);
        final list = find.byType(CustomScrollView);
        final position = tester.widget<CustomScrollView>(list).controller!.position;
        Future<void> measure(int i, double height) async {
          final channel = models.entries.lastWhere((e) => e.value['text'] == 'message $i').key;
          await bus.handlePlatformMessage(
            channel.name,
            channel.codec.encodeMethodCall(MethodCall('height', height)),
            (_) {},
          );
        }

        Finder row(int i) => find.byKey(ValueKey('u$i'));
        await measure(items.length, 88);
        await pumpFrames(tester);
        expect(position.extentAfter, closeTo(0, .5), reason: 'At the tail, keep following');

        await tester.drag(list, const Offset(0, 480));
        await pumpFrames(tester, 40);
        expect(position.extentAfter, greaterThan(200));
        final visible = [
          for (var i = 1; i <= items.length; i++)
            if (row(i).evaluate().isNotEmpty &&
                tester.getTopLeft(row(i)).dy > 0 &&
                tester.getBottomLeft(row(i)).dy < position.viewportDimension)
              i,
        ];
        expect(visible.length, greaterThan(6));
        final reading = row(visible[1]);
        final top = tester.getTopLeft(reading).dy;
        // A cached row above a forward viewport and a row below a history
        // anchor can both move the text being read when they resize.
        final target = running ? visible.first - 2 : visible[5];
        final panel = find.descendant(
          of: find.byKey(ValueKey('u$target'), skipOffstage: false),
          matching: find.byType(AndroidView, skipOffstage: false),
          skipOffstage: false,
        );
        for (final h in [112.0, 58.0, if (!running) 438.0, 54.0]) {
          await measure(target, h);
          await tester.pump();
          expect(tester.getSize(panel).height, closeTo(h, .5));
          expect(tester.getTopLeft(reading).dy, closeTo(top, .5), reason: 'First frame at height $h');
          await pumpFrames(tester, 4);
          expect(tester.getTopLeft(reading).dy, closeTo(top, .5));
        }

        final drag = await tester.startGesture(tester.getCenter(list));
        await drag.moveBy(const Offset(0, 40));
        await tester.pump();
        final held = tester.getTopLeft(reading).dy;
        await measure(target, 120);
        await measure(running ? target - 1 : visible[4], 80);
        await tester.pump();
        expect(tester.getTopLeft(reading).dy, closeTo(held, .5));
        await drag.moveBy(const Offset(0, 32));
        await tester.pump();
        expect(tester.getTopLeft(reading).dy, closeTo(held + 32, .5));
        await drag.up();
      });
    }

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

  // 待 CI 验证: Android shapes this text wider than the Dart painter measures
  // it; a box sized to the measurement alone wrapped a few trailing glyphs.
  testWidgets('prompt bodies shrink-wrap with font-metric slack instead of wrapping early', (tester) async {
    usePhoneView(tester);
    const short = '迁移工作优先，bug顺手修。';
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: UserBubble(text: short)),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    final shortFinder = find.byWidgetPredicate((w) => w is NativePanelHost && w.model['text'] == short);
    final shortHost = tester.widget<NativePanelHost>(shortFinder);
    final shortContext = tester.element(shortFinder);
    final shortPainter = TextPainter(
      text: TextSpan(text: short, style: AppType.chatBody(shortContext)),
      textDirection: Directionality.of(shortContext),
      textScaler: MediaQuery.textScalerOf(shortContext),
    )..layout();
    final measuredShort = shortPainter.maxIntrinsicWidth;
    shortPainter.dispose();
    expect(shortHost.viewWidth, isNotNull);
    expect(shortHost.viewWidth!, greaterThanOrEqualTo(measuredShort + 12));
    expect(shortHost.viewWidth!, lessThan(tester.getSize(find.byType(UserBubble)).width));

    const long = '这些改动如果还在原来的 flutter 上，那就先记录，迁移的时候注意就行，等对应界面迁到原生时一并落实。';
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: UserBubble(text: long)),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    final longHost = tester.widget<NativePanelHost>(
      find.byWidgetPredicate((w) => w is NativePanelHost && w.model['text'] == long),
    );
    final bubble = tester.getSize(
      find.descendant(of: find.byType(UserBubble), matching: find.byType(DecoratedBox)).first,
    );
    expect(longHost.viewWidth, closeTo(bubble.width - 32, 0.5), reason: 'a wide prompt fills the bubble, never less');
    expect(measuredShort, greaterThan(0));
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
    expect(models[channels[_code]!.single]!['text'], 'final x = 1;');
    expect(find.byType(UserBubble), findsWidgets);
    expect(channels[_math], hasLength(1));
    expect(find.byType(MarkdownBody), findsNothing);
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

class _DelayedImages implements WorkspaceImageReader {
  final pending = <String, Completer<LoadedImage>>{};
  @override
  Future<LoadedImage> read(String sessionId, String path) => (pending[sessionId] = Completer<LoadedImage>()).future;
}
