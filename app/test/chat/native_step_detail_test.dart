import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/chat/diff_page.dart';
import 'package:dsh_app/ui/chat/run_info.dart' show TurnTools;
import 'package:dsh_app/ui/chat/step_detail_page.dart';
import 'package:dsh_app/ui/chat/widgets/live_clock.dart';
import 'package:dsh_app/ui/chat/widgets/message_menu.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';
import 'support/run_info_fixture.dart';

const _step = 'dsh/native/step_detail';
const _select = 'dsh/native/message_selection';
const _output = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_output');

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final android = operatingSystemProvider.overrideWithValue('android');
  final channels = <MethodChannel>[];
  final snapshots = <MethodChannel, Map>{};
  final clipboard = <String>[];
  final quotes = <String>[];
  var fail = false;
  Map getModel() => snapshots[channels.last]!;
  List<Map> sections() => (getModel()['sections'] as List).cast<Map>();
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    bus.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') clipboard.add(call.arguments['text'] as String);
      return null;
    });
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'];
      if (type != _step && type != _select) return args['id'];
      final channel = MethodChannel('$type/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        if (fail) throw PlatformException(code: 'failed');
        snapshots[channel] = call.arguments as Map;
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      for (final channel in channels) {
        bus.setMockMethodCallHandler(channel, null);
      }
      bus.setMockMethodCallHandler(SystemChannels.platform, null);
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      bus.setMockMethodCallHandler(_output, null);
      channels.clear();
      snapshots.clear();
      quotes.clear();
      clipboard.clear();
      fail = false;
    });
  });

  Future<void> emit(
    String method, {
    int? section,
    int? index,
    int? start,
    int? end,
    int? revision,
    MethodChannel? from,
  }) async {
    final channel = from ?? channels.last;
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall(method, {
          'revision': revision ?? getModel()['revision'],
          'section': ?section,
          'index': ?index,
          'start': ?start,
          'end': ?end,
        }),
      ),
      (_) {},
    );
  }

  Future<void> detail(WidgetTester tester, {int turn = 1, String? tool, ChatState? state}) async {
    usePhoneView(tester);
    final harness = ChatHarness(session: 's1', states: {'s1': state ?? runInfoState()});
    await tester.pumpWidget(
      testApp(
        StepDetailPage(
          sessionId: 's1',
          turn: turn,
          kind: tool == null ? TraceKind.model : TraceKind.tool,
          step: tool == null ? 1 : null,
          callId: tool,
        ),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester);
    expect(channels.last.name, startsWith(_step));
    expect(find.byType(FactsCard), findsNothing);
  }

  testWidgets('request facts, usage and calls open the correct tool without sharing routing keys', (tester) async {
    await detail(tester);
    expect(sections().where((s) => s['kind'] == 'facts'), hasLength(2));
    expect(sections().where((s) => s['prose'] == true), hasLength(2));
    expect(getModel()['ansi16'], hasLength(16));
    expect(getModel().toString(), isNot(contains('c-read')));
    final original = channels.single;
    final calls = sections().indexWhere((s) => s['kind'] == 'calls');
    expect(sections()[calls]['rows'], hasLength(2));
    await emit('call', section: calls, index: 0, revision: 0);
    await emit('call', section: calls, index: 2);
    await emit('call', section: 0, index: 0);
    await pumpFrames(tester);
    expect(channels, hasLength(1));
    await emit('call', section: calls, index: 0);
    await pumpFrames(tester);
    final page = tester.widget<StepDetailPage>(find.byType(StepDetailPage));
    expect(page.callId, 'c-read');
    expect(page.sessionId, 's1');
    expect(channels, hasLength(2));
    expect(sections().first['rows'].first['value'], 'read');
    await emit('call', section: calls, index: 1, from: original);
    await pumpFrames(tester);
    expect(channels, hasLength(2));
    await emit('back');
    await pumpFrames(tester);
    expect(tester.widget<StepDetailPage>(find.byType(StepDetailPage)).kind, TraceKind.model);
  });

  testWidgets('a later turn reusing the tool id cannot replace this step or its copied output', (tester) async {
    final current = runInfoState();
    final state = ChatState(
      loading: false,
      turns: current.turns,
      items: [
        ...current.items,
        const ToolChatItem(
          callId: 'c-test',
          name: 'bash',
          callSeq: 900,
          arguments: '{}',
          status: ToolStatus.succeeded,
          resultParts: [TextPart('another turn')],
        ),
      ],
    );
    final indexed = TurnTools(state.items).forTurn(state.turns.first);
    expect(indexed['c-test']?.callSeq, 23);
    await detail(tester, tool: 'c-test', state: state);
    expect(sections().last['text'], '00:03 +6: All tests passed!');
    await emit('copy', section: sections().length - 1);
    expect(clipboard.single, sections().last['text']);
  });

  testWidgets('step theme pack reaches card shapes, text and terminal colors', (tester) async {
    final theme = buildLightTheme(
      themePack: const ThemePack(
        id: 'step-theme',
        name: 'Steps',
        shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel),
      ),
    );
    final harness = ChatHarness(session: 's1', states: {'s1': runInfoState()});
    await tester.pumpWidget(
      testApp(
        Theme(
          data: theme,
          child: const StepDetailPage(sessionId: 's1', turn: 1, kind: TraceKind.tool, callId: 'c-test'),
        ),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester);
    expect(getModel()['cardStyle']['shape'], 'bevel');
    expect(getModel()['fg'], theme.colorScheme.onSurface.toARGB32());
    final colors = DshColors.of(tester.element(find.byType(StepDetailPage)));
    expect(getModel()['ansi16'], [for (final c in colors.ansi) c.toARGB32()]);
    expect(getModel()['wellBg'], colors.codeWellBg.toARGB32());
  });

  testWidgets('tool reports approval and runtime independently and only copies a requested section', (tester) async {
    await detail(tester, tool: 'c-test');
    final rows = sections().first['rows'] as List;
    expect(rows.toString(), contains('48 秒'));
    expect(rows.toString(), contains(approvalLabel(ApprovalOutcome.allowedOnce)));
    expect(sections().last['ansi'], isTrue);
    await emit('copy', section: 0);
    await emit('copy', section: 999);
    await emit('copy', section: 1, revision: -1);
    expect(clipboard, isEmpty);
    await emit('copy', section: 1);
    expect(clipboard.single, contains('flutter test'));
    expect(clipboard.single, sections()[1]['text']);
    await tester.pumpAndSettle();
  });

  testWidgets('edit preview carries diff colors and opens the full native change view', (tester) async {
    await detail(tester, tool: 'c-edit');
    final i = sections().indexWhere((s) => s['openLabel'] != null);
    expect(i, greaterThan(0));
    expect(sections()[i]['spans'], isNotEmpty);
    await emit('open', section: i);
    await pumpFrames(tester);
    expect(find.byType(ChangeDiffPage), findsOneWidget);
  });

  testWidgets('a preview never cuts an emoji and both copy and full output receive the uncut source', (tester) async {
    final text = '${'a' * 59999}🙂end';
    final state = ChatState(
      loading: false,
      turns: runInfoState().turns,
      items: [
        ToolChatItem(
          callId: 'c-test',
          name: 'bash',
          arguments: '{}',
          status: ToolStatus.succeeded,
          resultParts: [TextPart(text)],
        ),
      ],
    );
    String? opened;
    bus.setMockMethodCallHandler(_output, (call) async {
      if (call.method == 'open') {
        opened = call.arguments['text'] as String;
        return true;
      }
      return null;
    });
    await detail(tester, tool: 'c-test', state: state);
    final shown = sections().last['text'] as String;
    expect(shown, isNot(contains('🙂end')));
    expect(shown, isNot(contains('�')));
    expect(shown, isNot(contains('\ud83d')));
    final i = sections().length - 1;
    await emit('copy', section: i);
    expect(clipboard.single == text, isTrue);
    await emit('open', section: i);
    await pumpFrames(tester, 8);
    expect(opened == text, isTrue);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('a live tool refreshes in place and drops old taps', (tester) async {
    final previous = runClock;
    addTearDown(() => runClock = previous);
    var now = runInfoTestDispatched.add(const Duration(seconds: 3));
    runClock = () => now;
    await detail(tester, turn: 2, tool: 'c-test2');
    final old = getModel();
    now = now.add(const Duration(seconds: 2));
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(channels, hasLength(1));
    expect(sections().first.toString(), isNot(old['sections'].first.toString()));
    await emit('copy', section: 1, revision: old['revision']);
    expect(clipboard, isEmpty);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('missing step retries natively without reviving the retired channel', (tester) async {
    fail = true;
    await detail(tester, tool: 'missing');
    final old = channels.single;
    fail = false;
    await tester.tap(find.byKey(const ValueKey('step-detail-retry')));
    await pumpFrames(tester);
    expect(getModel()['missing'], isNotEmpty);
    expect(sections(), isEmpty);
    await emit('back', from: old);
    await pumpFrames(tester);
    expect(find.byType(StepDetailPage), findsOneWidget);
  });

  Future<void> select(WidgetTester tester, String text, {bool markdown = true, bool quote = true}) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () =>
                  showSelectTextSheet(context, text, markdown: markdown, onQuote: quote ? quotes.add : null),
              child: const Text('open'),
            ),
          ),
        ),
        overrides: [android],
      ),
    );
    await tester.tap(find.text('open'));
    await pumpFrames(tester, 8);
    expect(channels.last.name, startsWith(_select));
    expect(find.byType(SelectionArea), findsNothing);
  }

  testWidgets('Markdown quote uses visible UTF16 ranges across paragraphs and ignores broken or stale ranges', (
    tester,
  ) async {
    await select(tester, '# **One**\n\n🙂 **two** and `three`');
    final text = getModel()['text'] as String;
    expect(text, 'One\n\n🙂 two and three');
    expect(getModel()['spans'], isNotEmpty);
    final emoji = text.indexOf('🙂');
    await emit('quote', start: emoji + 1, end: text.length);
    await emit('quote', start: 0, end: emoji + 1);
    await emit('quote', start: 0, end: text.length + 1);
    await emit('quote', start: 0, end: text.length, revision: 0);
    expect(quotes, isEmpty);
    await emit('quote', start: 0, end: text.indexOf(' and'));
    await emit('copyAll');
    await pumpFrames(tester);
    expect(quotes, ['One\n\n🙂 two']);
    expect(clipboard, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
  });

  testWidgets('Markdown copy all retains source while links and tables are selectable as text', (tester) async {
    const source = 'See [docs](https://example.org)\n\n|a|b|\n|---|---|\n|1|2|';
    await select(tester, source);
    expect(getModel()['text'], contains('a\tb'));
    expect(getModel()['text'], isNot(contains('https://')));
    await emit('copyAll');
    await pumpFrames(tester);
    expect(clipboard, [source]);
  });

  testWidgets('plain prompt preserves delimiters, suppresses quote, retries and closes', (tester) async {
    fail = true;
    await select(tester, '**literal**', markdown: false, quote: false);
    fail = false;
    await tester.tap(find.byKey(const ValueKey('message-selection-retry')));
    await pumpFrames(tester);
    expect(getModel().containsKey('quoteLabel'), isFalse);
    expect(getModel()['text'], '**literal**');
    await emit('quote', start: 0, end: 2);
    await emit('close');
    await pumpFrames(tester);
    expect(quotes, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
  });
}
