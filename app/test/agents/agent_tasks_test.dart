import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_docks.dart';
import 'package:dsh_app/ui/chat/render/ansi_text.dart';
import 'package:dsh_app/ui/chat/widgets/live_clock.dart' show runClock;
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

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

  setUp(() => runClock = () => _now);
  tearDown(() => runClock = DateTime.now);

  Future<void> open(WidgetTester tester) async {
    usePhoneView(tester);
    chat = _Chat(_events());
    host = _Host();
    connection = _Connection();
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

  Iterable<String> outputs(WidgetTester tester) =>
      tester.widgetList<AnsiText>(find.byType(AnsiText)).map((output) => output.text);

  Future<void> requestStop(WidgetTester tester) async {
    await tester.tap(find.text(l.commonStop));
    await pumpFrames(tester);
  }

  testWidgets('running tasks come first, then the latest ended tasks, without leaking ids', (tester) async {
    await open(tester);
    await openSheet(tester);

    for (final id in ['t-run', 't-done', 't-fail']) {
      expect(find.textContaining(id), findsNothing);
    }
    final failed = tester.getTopLeft(find.text('npm test')).dy;
    expect(tester.getTopLeft(find.text('开发服务器').last).dy, lessThan(failed));
    expect(tester.getTopLeft(find.text('构建')).dy, greaterThan(failed));
    expect(find.text('${l.commonRunning} · 0:42'), findsOneWidget);
    expect(find.text('${l.commonFailed} · ${l.featuresJobDuration("30 秒")}'), findsOneWidget);
    expect(find.text('${l.commonCompleted} · ${l.featuresJobDuration("1 分 00 秒")}'), findsOneWidget);
    expect(find.text(l.commonStop), findsOneWidget);
    expect(find.text(r'$ npm run dev'), findsOneWidget);
    expect(find.text('exit 1'), findsOneWidget);
    expect(find.text('3/5'), findsOneWidget);
    expect(outputs(tester), contains('ready in 312 ms'));

    // Only what never streamed here is asked for.
    expect(chat.outputAsks, isNot(contains('t-run')));
    expect(chat.outputAsks, containsAll(['t-done', 't-fail']));
    expect(outputs(tester), contains('fetched line'));
  });

  testWidgets('a stop asks first, cancels cleanly and stops the task once', (tester) async {
    await open(tester);
    await openSheet(tester);

    await requestStop(tester);
    expect(find.text(l.featuresJobStopTitle), findsOneWidget);
    await tester.tap(find.text(l.commonCancel));
    await pumpFrames(tester);
    expect(chat.stops, isEmpty);

    await requestStop(tester);
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text(l.commonStop)));
    await pumpFrames(tester);
    expect(chat.stops, ['t-run']);
  });

  testWidgets('the task preview keeps the terminal tail and carriage return redraws', (tester) async {
    await open(tester);
    final output = '${'line\n' * 85}old\rnew\n最后一行';
    chat.script.apply([
      {'type': 'task.output', 'taskId': 't-run', 'text': output},
    ]);
    chat.emit();
    await openSheet(tester);
    final preview = outputs(tester).first;
    expect(preview.split('\n'), hasLength(80));
    expect(preview, endsWith('new\n最后一行'));
    expect(preview, isNot(contains('old')));
    expect(preview, isNot(contains('ready')));
  });

  testWidgets('streamed output wins against a pending read and unrelated chat updates', (tester) async {
    await open(tester);
    final answer = chat.pendingOutputs['t-done'] = Completer<String?>();
    await openSheet(tester);
    chat.script.apply([
      {'type': 'task.output', 'taskId': 't-done', 'text': 'from stream'},
    ]);
    chat.emit();
    await pumpFrames(tester);
    expect(outputs(tester), contains('from stream'));
    answer.complete('obsolete');
    chat.script.apply([
      {'type': 'context.usage', 'used': 20, 'max': 100},
    ]);
    chat.emit();
    await pumpFrames(tester);
    expect(outputs(tester), contains('from stream'));
    expect(outputs(tester), isNot(contains('obsolete')));
    expect(chat.outputAsks.where((id) => id == 't-done'), hasLength(1));
  });

  testWidgets('an offline sheet shows cached output without controls or network requests', (tester) async {
    await open(tester);
    chat.emit(online: false);
    await pumpFrames(tester);
    await openSheet(tester);
    expect(outputs(tester), contains('ready in 312 ms'));
    expect(find.text(l.commonStop), findsNothing);
    expect(chat.outputAsks, isEmpty);
  });

  testWidgets('a switch before the first sheet frame cannot expose or query another session', (tester) async {
    await open(tester);
    await tester.tap(find.byKey(const ValueKey('agent-tasks')));
    chat.emit(visit: 2);
    await pumpFrames(tester);
    expect(find.text(l.botsFullTextChanged), findsOneWidget);
    expect(chat.outputAsks, isEmpty);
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
      await requestStop(tester);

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
    });
  }

  testWidgets('missing output is fetched once and a late answer for a replaced task is dropped', (tester) async {
    await open(tester);
    final pending = Completer<String?>();
    chat.pendingOutputs['t-done'] = pending;
    await openSheet(tester);

    expect(chat.outputAsks.where((id) => id == 't-done'), hasLength(1));
    expect(find.text(l.featuresJobOutputWaiting), findsOneWidget);

    // Another task takes the id; the next ask answers with the default.
    chat.pendingOutputs.remove('t-done');
    chat.script.apply([_start('t-done', description: '新的构建', command: 'npm run build:2', ago: 3)]);
    chat.emit();
    await pumpFrames(tester);
    pending.complete('LATE');
    await pumpFrames(tester);

    expect(outputs(tester), isNot(contains('LATE')));
    expect(chat.outputAsks.where((id) => id == 't-done'), hasLength(2));
    expect(outputs(tester), contains('fetched line'));
  });

  testWidgets('a running task refreshes its elapsed time', (tester) async {
    await open(tester);
    await openSheet(tester);
    runClock = () => _now.add(const Duration(seconds: 35));
    await tester.pump(const Duration(seconds: 30));
    await pumpFrames(tester);
    expect(find.text('${l.commonRunning} · 1:17'), findsOneWidget);
  });
}
