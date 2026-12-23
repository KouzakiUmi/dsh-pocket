// The Android external Agent background-task list: the dock's task strip opens
// native rows (running first, ended ones latest first) with state, command,
// error, progress, duration and the tail of the output; a stop asks first and
// is fenced to the visit, the Host, the connection, the conversation and the
// very task it was opened for; a native render that fails offers retry
// without a Flutter fallback.
//
//   flutter test test/agents/native_agent_tasks_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_docks.dart';
import 'package:dsh_app/ui/chat/widgets/live_clock.dart' show runClock;
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

/// The wall clock every elapsed time is read against.
final _now = DateTime.fromMillisecondsSinceEpoch(1795000000000);

Map<String, Object?> _start(String id, {String description = '', String? command, int ago = 60}) => {
  'type': 'task.start',
  'taskId': id,
  'kind': 'shell',
  'description': description,
  'command': command,
  'background': true,
  'time': _now.millisecondsSinceEpoch - ago * 1000,
};

Map<String, Object?> _end(String id, {String status = 'completed', int ago = 0}) => {
  'type': 'task.end',
  'taskId': id,
  'status': status,
  'time': _now.millisecondsSinceEpoch - ago * 1000,
};

/// One running task with streamed output, and two that ended.
List<Map<String, Object?>> _events() => [
  _start('t-run', description: '开发服务器', command: 'npm run dev', ago: 42),
  {'type': 'task.output', 'taskId': 't-run', 'text': 'ready in 312 ms\n'},
  _start('t-done', description: '构建', command: 'npm run build', ago: 180),
  _end('t-done', ago: 120),
  _start('t-fail', command: 'npm test', ago: 90),
  {
    'type': 'task.update',
    'taskId': 't-fail',
    'patch': {'status': 'failed', 'error': 'exit 1', 'progress': '3/5'},
  },
  _end('t-fail', status: 'failed', ago: 60),
];

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;

  @override
  void select(HostRef host) => state = host;
}

class _Connection extends Notifier<AsyncValue<HostConnection?>> {
  @override
  AsyncValue<HostConnection?> build() => AsyncData<HostConnection?>(fakeConnection);

  /// A reconnect: another connection object, as a new mux generation is.
  void reconnect() => state = AsyncData<HostConnection?>(
    HostConnection(client: DshClient(DshConnection(Uri.parse('http://127.0.0.1:10'))), isLocal: true),
  );
}

final _connectionProvider = NotifierProvider<_Connection, AsyncValue<HostConnection?>>(_Connection.new);

AgentChatView _view(AgentTranscript transcript, {int visit = 1, bool canStop = true, bool online = true}) =>
    AgentChatView(
      backendId: 'claude',
      connected: online,
      conversation: visit,
      session: const AgentLiveSession(
        key: 'claude/private-id',
        backendId: 'claude',
        sessionId: 'private-id',
        cwd: '/private',
        status: 'idle',
      ),
      capabilities: AgentSessionCapabilities(tasks: canStop),
      transcript: transcript,
    );

class _Chat extends AgentChatController {
  _Chat(List<Map<String, Object?>> events) : script = AgentTranscript()..apply(events);

  /// The live transcript, mutated in place as the real controller does.
  final AgentTranscript script;
  int visit = 1;
  bool canStop = true;
  bool online = true;
  final stops = <String>[];
  final outputAsks = <String>[];
  final pendingOutputs = <String, Completer<String?>>{};
  String? fetched = 'fetched line';

  @override
  AgentChatView build() => _view(script, visit: visit, canStop: canStop, online: online);

  void emit({int? visit, bool? canStop, bool? online}) {
    this.visit = visit ?? this.visit;
    this.canStop = canStop ?? this.canStop;
    this.online = online ?? this.online;
    state = build();
  }

  @override
  Future<void> stopTask(String taskId) async => stops.add(taskId);

  @override
  Future<String?> taskOutput(String taskId) {
    outputAsks.add(taskId);
    final pending = pendingOutputs[taskId];
    return pending != null ? pending.future : Future.value(fetched);
  }
}

void main() {
  setUpAll(loadTestFonts);
  final l = lookupL10n(AppLocale.zhCN);

  late _Chat chat;
  late _Host host;
  late _Connection connection;
  late NativePageViews views;

  setUp(() => runClock = () => _now);
  tearDown(() => runClock = DateTime.now);

  Future<void> open(WidgetTester tester, {bool native = true, bool fail = false}) async {
    usePhoneView(tester);
    chat = _Chat(_events());
    host = _Host();
    connection = _Connection();
    views = NativePageViews(tester)..failAction = fail;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Consumer(
            builder: (context, ref, _) =>
                AgentDocks(view: ref.watch(agentChatProvider), strip: const SizedBox.shrink()),
          ),
        ),
        overrides: [
          activeHostProvider.overrideWith(() => host),
          _connectionProvider.overrideWith(() => connection),
          activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionProvider)),
          agentChatProvider.overrideWith(() => chat),
          operatingSystemProvider.overrideWithValue(native ? 'android' : 'ios'),
          nativeActionsProvider.overrideWithValue(native),
        ],
      ),
    );
    await pumpFrames(tester);
    addTearDown(() async {
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
    });
  }

  /// The real entry: a tap on the dock's task strip.
  Future<void> openSheet(WidgetTester tester) async {
    await tester.tap(find.byKey(const ValueKey('agent-tasks')));
    await pumpFrames(tester);
  }

  List<List<Map<String, Object?>>> groups() => [
    for (final group in (views.action?['groups'] as List? ?? const []).cast<Map>())
      [for (final row in (group['rows'] as List).cast<Map>()) Map<String, Object?>.from(row)],
  ];

  List<String> labels(int group) => [for (final row in groups()[group]) row['label'] as String];

  testWidgets('Android lists running tasks first and ended ones latest first, without leaking ids', (tester) async {
    await open(tester);
    await openSheet(tester);

    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.text(l.commonStop), findsNothing);
    final payload = views.action.toString();
    expect(payload, isNot(contains('t-run')));
    expect(payload, isNot(contains('t-done')));
    expect(payload, isNot(contains('t-fail')));

    // Running first, then the ended ones latest first.
    expect(groups(), hasLength(3));
    expect(labels(0).first, '开发服务器');
    expect(labels(1).first, 'npm test');
    expect(labels(2).first, '构建');

    // State and time.
    expect(groups()[0][0]['hint'], contains(l.commonRunning));
    expect(groups()[0][0]['hint'], contains(l.featuresJobElapsed('0:42')));
    expect(groups()[1][0]['hint'], contains(l.commonFailed));
    expect(groups()[1][0]['hint'], contains(l.featuresJobDuration('30 秒')));
    expect(groups()[2][0]['hint'], contains(l.commonCompleted));
    expect(groups()[2][0]['hint'], contains(l.featuresJobDuration('1 分 00 秒')));

    // Stop only where the task still runs and the agent allows it.
    final stop = groups()[0][1];
    expect(stop['label'], l.commonStop);
    expect(stop['danger'], isTrue);
    expect(stop['enabled'], isTrue);
    expect(labels(1), isNot(contains(l.commonStop)));
    expect(labels(2), isNot(contains(l.commonStop)));

    // Command, error, progress and the tail of the output.
    expect(labels(0), contains(r'$ npm run dev'));
    expect(labels(1), contains('exit 1'));
    expect(labels(1), contains('3/5'));
    expect(labels(0), contains('ready in 312 ms'));
    expect(labels(0), contains(l.featuresJobOutput));

    // Only what never streamed here is asked for.
    expect(chat.outputAsks, isNot(contains('t-run')));
    expect(chat.outputAsks, containsAll(['t-done', 't-fail']));
    expect(labels(1), contains('fetched line'));
  });

  testWidgets('a stop asks first, cancels cleanly and stops the task once', (tester) async {
    await open(tester);
    await openSheet(tester);

    await views.actionPick(l.commonStop);
    expect(find.text(l.featuresJobStopTitle), findsOneWidget);
    await tester.tap(find.text(l.commonCancel));
    await pumpFrames(tester);
    expect(chat.stops, isEmpty);

    await views.actionPick(l.commonStop);
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text(l.commonStop)));
    await pumpFrames(tester);
    expect(chat.stops, ['t-run']);
  });

  testWidgets('only the terminal tail goes to the panel; the reader gets the original', (tester) async {
    await open(tester);
    const channel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_output');
    Map? original;
    views.messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'open') original = call.arguments as Map;
      return true;
    });
    addTearDown(() => views.messenger.setMockMethodCallHandler(channel, null));
    final output = '${'line\n' * 22}old\r\x1B[31mnew\x1B[0m\nignore🙂${'x' * 399}';
    chat.script.apply([
      {'type': 'task.output', 'taskId': 't-run', 'text': output},
    ]);
    chat.emit();
    await openSheet(tester);
    final preview = labels(0)[labels(0).length - 2];
    expect(preview.split('\n'), hasLength(20));
    expect(preview, endsWith('new\n…🙂${'x' * 399}'));
    expect(preview, isNot(contains('ready')));
    await views.actionPick(l.featuresJobOutput);
    await pumpFrames(tester);
    expect(original?['text'], 'ready in 312 ms\n$output');
    expect(original?['ansi'], isTrue);
  });

  testWidgets('streaming wins against a pending read and chat tokens do not repaint tasks', (tester) async {
    await open(tester);
    final answer = chat.pendingOutputs['t-done'] = Completer<String?>();
    await openSheet(tester);
    chat.script.apply([
      {'type': 'task.output', 'taskId': 't-done', 'text': 'from stream'},
    ]);
    chat.emit();
    await pumpFrames(tester);
    expect(labels(2), contains('from stream'));
    final model = views.action;
    answer.complete('obsolete');
    chat.script.apply([
      {'type': 'context.usage', 'used': 20, 'max': 100},
    ]);
    chat.emit();
    await pumpFrames(tester);
    expect(views.action, same(model));
    expect(chat.outputAsks.where((id) => id == 't-done'), hasLength(1));
  });

  testWidgets('an offline sheet shows cached output without controls or network requests', (tester) async {
    await open(tester);
    chat.emit(online: false);
    await pumpFrames(tester);
    await openSheet(tester);
    expect(views.action.toString(), contains('ready in 312 ms'));
    expect(views.action.toString(), contains(l.agentBackendOffline));
    expect(views.action.toString(), isNot(contains(l.commonStop)));
    expect(chat.outputAsks, isEmpty);
  });

  testWidgets('a switch before the first sheet frame cannot expose or query another session', (tester) async {
    await open(tester);
    await tester.tap(find.byKey(const ValueKey('agent-tasks')));
    chat.emit(visit: 2);
    await pumpFrames(tester);
    expect(views.action?['detail'], l.botsFullTextChanged);
    expect(chat.outputAsks, isEmpty);
  });

  testWidgets('a pick from a retired revision is ignored', (tester) async {
    await open(tester);
    await openSheet(tester);
    final old = views.action!['revision'] as int;

    chat.script.apply([
      {'type': 'task.output', 'taskId': 't-run', 'text': 'reloaded\n'},
    ]);
    chat.emit();
    await pumpFrames(tester);
    expect(views.action!['revision'], isNot(old));

    await views.actionPick(l.commonStop, revision: old);
    await pumpFrames(tester);
    expect(find.text(l.featuresJobStopTitle), findsNothing);
    expect(chat.stops, isEmpty);
  });

  for (final change in [
    'host round trip',
    'reconnect',
    'another conversation',
    'task ended meanwhile',
    'another task reused the id',
    'identical replay',
    'stop no longer allowed',
  ]) {
    testWidgets('a stop confirmation is fenced after $change', (tester) async {
      await open(tester);
      await openSheet(tester);
      await views.actionPick(l.commonStop);

      switch (change) {
        case 'host round trip':
          host.select(const HostRef.ssh('other'));
          host.select(HostRef.local);
        case 'reconnect':
          connection.reconnect();
        case 'another conversation':
          chat.emit(visit: 2);
        case 'task ended meanwhile':
          chat.script.apply([_end('t-run')]);
          chat.emit();
        case 'another task reused the id':
          chat.script.apply([_start('t-run', description: '另一个任务', command: 'npm run lint', ago: 5)]);
          chat.emit();
        case 'identical replay':
          chat.script.reset(_events());
          chat.emit();
        default:
          chat.emit(canStop: false);
      }
      await pumpFrames(tester);

      await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text(l.commonStop)));
      await pumpFrames(tester);
      expect(chat.stops, isEmpty);
      expect(find.byType(AndroidView), findsOneWidget);
    });
  }

  testWidgets('missing output is fetched once and a late answer for a replaced task is dropped', (tester) async {
    await open(tester);
    final late = Completer<String?>();
    chat.pendingOutputs['t-done'] = late;
    await openSheet(tester);

    expect(chat.outputAsks.where((id) => id == 't-done'), hasLength(1));
    expect(labels(2), contains(l.featuresJobOutputWaiting));

    // Another task takes the id; the next ask answers with the default.
    chat.pendingOutputs.remove('t-done');
    chat.script.apply([_start('t-done', description: '新的构建', command: 'npm run build:2', ago: 3)]);
    chat.emit();
    await pumpFrames(tester);
    late.complete('LATE');
    await pumpFrames(tester);

    expect(views.action.toString(), isNot(contains('LATE')));
    expect(chat.outputAsks.where((id) => id == 't-done'), hasLength(2));
    expect(views.action.toString(), contains('fetched line'));
  });

  testWidgets('a running task refreshes its elapsed time every half minute, not every second', (tester) async {
    await open(tester);
    await openSheet(tester);
    final before = views.action!['revision'] as int;

    for (var i = 0; i < 5; i++) {
      await tester.pump(const Duration(seconds: 1));
    }
    expect(views.action!['revision'], before);

    runClock = () => _now.add(const Duration(seconds: 35));
    await tester.pump(const Duration(seconds: 30));
    await pumpFrames(tester);
    expect(views.action!['revision'], isNot(before));
    expect(groups()[0][0]['hint'], contains('1:17'));
  });

  testWidgets('a failed native render offers retry without a Flutter fallback', (tester) async {
    await open(tester, fail: true);
    await openSheet(tester);

    expect(find.byKey(const ValueKey('native-action-retry')), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(l.commonStop), findsNothing);

    views.failAction = false;
    await tester.tap(find.byKey(const ValueKey('native-action-retry')));
    await pumpFrames(tester);
    expect(labels(0).first, '开发服务器');
  });

  testWidgets('other platforms keep the Flutter task sheet', (tester) async {
    await open(tester, native: false);
    await openSheet(tester);

    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(l.commonStop), findsOneWidget);

    await tester.tap(find.text(l.commonStop));
    await pumpFrames(tester);
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text(l.commonStop)));
    await pumpFrames(tester);
    expect(chat.stops, ['t-run']);
  });

  testWidgets('a Flutter stop dialog cannot follow a replayed task either', (tester) async {
    await open(tester, native: false);
    await openSheet(tester);
    await tester.tap(find.text(l.commonStop));
    await pumpFrames(tester);
    chat.script.reset(_events());
    chat.emit();
    await pumpFrames(tester);
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text(l.commonStop)));
    await pumpFrames(tester);
    expect(chat.stops, isEmpty);
  });
}
