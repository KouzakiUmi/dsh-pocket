import 'package:dsh_app/plugins/native/native_model.dart' show NativeTurnNotes;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent_chat_list.dart';
import 'package:dsh_app/ui/chat/chat_list.dart';
import 'package:dsh_app/ui/chat/step_detail_page.dart';
import 'package:dsh_app/ui/chat/trajectory_sheet.dart';
import 'package:dsh_app/ui/chat/widgets/live_clock.dart';
import 'package:dsh_app/ui/chat/widgets/message_actions.dart';
import 'package:dsh_app/ui/chat/widgets/turn_footnote.dart';
import 'package:dsh_app/ui/replay/replay_frame.dart';
import 'package:dsh_app/ui/replay/replay_list.dart';
import 'package:dsh_app/ui/session/session_detail_page.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_app/ui_config/ui_config.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../ui_config/support.dart';
import 'support/harness.dart';
import 'support/run_info_fixture.dart';

const _sheet = 'dsh/native/trajectory';
const _bar = 'dsh/native/reply_actions';
const _label = 'dsh/native/turn_footnote';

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
        if (type == _sheet && fail) throw PlatformException(code: 'failed');
        models[channel] = call.arguments as Map;
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels.values.expand((c) => c)) {
        bus.setMockMethodCallHandler(channel, null);
      }
      channels.clear();
      models.clear();
      fail = false;
    });
  });

  Map model(String type) => models[channels[type]!.last]!;
  Future<void> emit(String type, {int? index, int? revision, MethodChannel? from}) async {
    final channel = from ?? channels[type]!.last;
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall(type == _sheet ? 'pick' : 'turn', {
          'revision': revision ?? models[channel]!['revision'],
          'index': ?index,
        }),
      ),
      (_) {},
    );
  }

  testWidgets('DSH footer honors live visibility and opens the timed step from the same turn', (tester) async {
    usePhoneView(tester);
    tester.view.physicalSize = const Size(1600, 1688);
    final source = FakeUiSource()..push(const UiConfigAbsent());
    final harness = ChatHarness(session: 's1', states: {'s1': runInfoState(finished: true)});
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: ChatList(sessionId: 's1', topInset: 0, bottomInset: 0)),
        overrides: [
          ...harness.overrides,
          ...sourceOverrides({HostRef.local: source}),
          android,
        ],
      ),
    );
    await pumpFrames(tester, 8);
    final original = model(_bar);
    expect(original['footnote']['options'].first, contains('80.1K tokens'));
    expect(channels[_label], isNull);
    source.text('{"version":1,"hide":["tokenCount"]}');
    await pumpFrames(tester);
    expect(model(_bar)['footnote'].toString(), isNot(contains('tokens')));
    source.text('{"version":1,"hide":["turnFooter"]}');
    await pumpFrames(tester);
    expect(model(_bar).containsKey('footnote'), isFalse);
    await emit(_bar);
    expect(channels[_sheet], isNull);
    source.text('{"version":1,"hide":[]}');
    await pumpFrames(tester);
    await emit(_bar, revision: original['revision']);
    await pumpFrames(tester);
    expect(channels[_sheet], isNull);
    await emit(_bar);
    await pumpFrames(tester);
    final panel = model(_sheet);
    expect(panel['embedded'], isFalse);
    expect(panel['time'], '1 分 23 秒');
    expect(panel['stats'], hasLength(4));
    expect(panel['parts'], hasLength(3));
    expect(panel['rows'], hasLength(13));
    expect(panel['rows'][7]['waiting'], isTrue);
    expect(panel['rows'][0]['bars'][0]['head'], greaterThan(0));
    for (final field in ['sessionId', 'callId', 'arguments', 'output', 'startSeq']) {
      expect(panel.toString(), isNot(contains(field)));
    }
    await emit(_sheet, index: 0);
    await pumpFrames(tester);
    final detail = tester.widget<StepDetailPage>(find.byType(StepDetailPage));
    expect(detail.kind, TraceKind.model);
    expect(detail.turn, 1);
    expect(detail.sessionId, 's1');
  });

  testWidgets('Agent uses its progress callback and a read-only label never dispatches', (tester) async {
    usePhoneView(tester);
    final state = runInfoState(finished: true);
    var opened = 0;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: AgentChatList(items: state.items, turns: state.turns, running: false, onOpenTurn: () => opened++),
        ),
        overrides: [
          ...ChatHarness(session: 's1').overrides,
          android,
        ],
      ),
    );
    await pumpFrames(tester);
    expect(model(_bar)['footnote']['enabled'], isTrue);
    await emit(_bar);
    expect(opened, 1);
    expect(channels[_sheet], isNull);
    await tester.pumpWidget(const SizedBox());
    await tester.pumpWidget(
      testApp(
        Scaffold(body: TurnFootnote(trace: state.turns.single)),
        overrides: [android],
      ),
    );
    await pumpFrames(tester);
    expect(model(_label)['enabled'], isFalse);
    await emit(_label);
    expect(opened, 1);
  });

  testWidgets('the replay keeps the finished label read-only inside the reply toolbar', (tester) async {
    usePhoneView(tester);
    final state = runInfoState(finished: true);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ReplayList(
            frame: ReplayFrame(
              items: state.items,
              turns: state.turns,
              commands: const [],
              todos: state.todos,
              goal: null,
              running: false,
              visible: state.items.length,
            ),
            topInset: 0,
            bottomInset: 0,
            live: false,
          ),
        ),
        overrides: [
          ...ChatHarness(session: 'replay').overrides,
          android,
        ],
      ),
    );
    await pumpFrames(tester, 8);
    expect(model(_bar)['footnote']['enabled'], isFalse);
    await emit(_bar);
    await pumpFrames(tester);
    expect(channels[_sheet], isNull);
  });

  testWidgets('session detail expands the native steps and opens the step in that session', (tester) async {
    usePhoneView(tester);
    final harness = ChatHarness(session: 's1', states: {'s1': runInfoState(finished: true)});
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: TrajectoryTab(sessionId: 's1')),
        brightness: Brightness.dark,
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester, 8);
    final title = find.text('第 1 轮');
    final card = tester.getRect(find.ancestor(of: title, matching: find.byType(Material)).first);
    await tester.tapAt(Offset(card.right - 20, card.top + 20));
    await pumpFrames(tester, 8);
    final first = channels[_sheet]!.first;
    final steps = models[first]!;
    expect(steps['embedded'], isTrue);
    expect(steps.containsKey('title'), isFalse);
    expect(steps['fg'], Theme.of(tester.element(title)).colorScheme.onSurface.toARGB32());
    await emit(_sheet, index: 0, from: first);
    await pumpFrames(tester);
    final detail = tester.widget<StepDetailPage>(find.byType(StepDetailPage));
    expect(detail.sessionId, 's1');
    expect(detail.turn, 1);
    expect(detail.kind, TraceKind.model);
  });

  testWidgets('narrow toolbar moves the label below and projects plugin UTF16 colors and tap semantics', (
    tester,
  ) async {
    final trace = runInfoState(finished: true).turns.single;
    const notes = NativeTurnNotes([(text: '🙂超预算', tone: 'warn'), (text: '节省', tone: 'good')]);
    var opens = 0;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            width: 96,
            child: ReplyActionRow(
              text: () => 'body',
              trailing: TurnFootnote(trace: trace, notes: notes, onTap: () => opens++),
            ),
          ),
        ),
        overrides: [android],
      ),
    );
    await tester.pumpAndSettle();
    expect(model(_bar).containsKey('footnote'), isFalse);
    final label = model(_label);
    final full = label['options'].first as String;
    expect(label['semantics'], contains('🙂超预算'));
    final colors = DshColors.of(tester.element(find.byType(ReplyActionRow)));
    final spans = label['notes'] as List;
    expect(spans.map((n) => full.substring(n['start'], n['end'])), ['🙂超预算', '节省']);
    expect(spans.map((n) => n['color']), [colors.warning.toARGB32(), colors.success.toARGB32()]);
    await emit(_label, revision: 0);
    await emit(_bar);
    expect(opens, 0);
    await emit(_label);
    expect(opens, 1);
  });

  testWidgets('embedded groups expand, mask secrets, reject stale actions and reach the last batch', (tester) async {
    final start = DateTime(2026);
    final trace = TurnTrace(
      turn: 1,
      startSeq: 1,
      start: start,
      end: start.add(const Duration(seconds: 35)),
      spans: [
        for (var i = 0; i < 15; i++)
          TraceSpan(
            kind: TraceKind.tool,
            step: 1,
            seq: i + 2,
            start: start.add(Duration(seconds: i)),
            end: start.add(Duration(seconds: i + 1)),
            callId: 'not-on-wire-$i',
            toolName: 'bash',
            arguments: '{"command":"echo sk-4c1f0e7b9a2d4e6f8a1b3c5d7e9fa3f9"}',
            failed: i == 3,
          ),
      ],
    );
    TraceSpan? chosen;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SingleChildScrollView(
            child: TrajectoryList(
              trace: trace,
              total: trace.duration!,
              tools: const {},
              onOpen: (span) => chosen = span,
            ),
          ),
        ),
        overrides: [android],
      ),
    );
    await tester.pumpAndSettle();
    final group = model(_sheet);
    expect(group['rows'].single['bars'], hasLength(15));
    expect(group['rows'].single['failed'], isTrue);
    expect(group['embedded'], isTrue);
    await emit(_sheet, index: 0);
    await tester.pumpAndSettle();
    final rows = channels[_sheet]!.expand((c) => models[c]!['rows'] as List).toList();
    expect(rows, hasLength(16));
    expect(rows.first['expanded'], isTrue);
    expect(rows.last['child'], isTrue);
    expect(rows.toString(), isNot(contains('not-on-wire')));
    expect(rows.toString(), isNot(contains('e7b9a2d4e6f8a1b3c5d7e9fa3f9')));
    await emit(_sheet, index: 0, revision: group['revision']);
    await emit(_sheet, index: 99);
    expect(chosen, isNull);
    await emit(_sheet, index: (model(_sheet)['rows'] as List).length - 1);
    expect(chosen, same(trace.spans.last));
  });

  testWidgets('finishing the turn preserves expanded tools and stops the timer on the same surface', (tester) async {
    final start = runClock().subtract(const Duration(seconds: 15));
    ChatState state(bool done) => ChatState(
      loading: false,
      turns: [
        TurnTrace(
          turn: 1,
          startSeq: 1,
          start: start,
          end: done ? start.add(const Duration(seconds: 15)) : null,
          endSeq: done ? 20 : null,
          spans: [
            for (var i = 0; i < 4; i++)
              TraceSpan(
                kind: TraceKind.tool,
                step: 1,
                seq: i + 2,
                start: start.add(Duration(seconds: i)),
                end: start.add(Duration(seconds: i + 1)),
                callId: 'step-$i',
                toolName: 'bash',
              ),
          ],
        ),
      ],
    );
    final harness = ChatHarness(session: 's1', states: {'s1': state(false)});
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: TrajectorySheet(sessionId: 's1', turn: 1)),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester);
    expect(model(_sheet)['running'], isTrue);
    await emit(_sheet, index: 0);
    await pumpFrames(tester);
    expect(model(_sheet)['rows'].first['expanded'], isTrue);
    harness.controllers['s1']!.emit(state(true));
    await pumpFrames(tester);
    expect(channels[_sheet], hasLength(1));
    final finished = model(_sheet);
    expect(finished['running'], isFalse);
    expect(finished['rows'], hasLength(5));
    await tester.pump(const Duration(seconds: 2));
    expect(model(_sheet)['revision'], finished['revision']);
  });

  testWidgets('native retry preserves the route, a running bar updates and old callbacks expire', (tester) async {
    final now = runClock;
    addTearDown(() => runClock = now);
    var clock = runInfoTestDispatched.add(const Duration(seconds: 2));
    runClock = () => clock;
    final harness = ChatHarness(session: 's1', states: {'s1': runInfoState()});
    fail = true;
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: TrajectorySheet(sessionId: 's1', turn: 2)),
        overrides: [...harness.overrides, android],
      ),
    );
    await pumpFrames(tester);
    expect(find.byType(SpanTile), findsNothing);
    final retired = channels[_sheet]!.single;
    fail = false;
    await tester.tap(find.byKey(const ValueKey('trajectory-retry-0')));
    await pumpFrames(tester);
    final earlier = model(_sheet);
    expect(earlier['running'], true);
    expect(earlier['rows'].last['bars'].single['open'], isTrue);
    clock = clock.add(const Duration(seconds: 2));
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(model(_sheet)['time'], isNot(earlier['time']));
    await emit(_sheet, index: 0, revision: model(_sheet)['revision'], from: retired);
    await emit(_sheet, index: 0, revision: earlier['revision']);
    await pumpFrames(tester);
    expect(find.byType(StepDetailPage), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}
