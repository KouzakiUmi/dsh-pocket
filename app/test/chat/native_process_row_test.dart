import 'dart:async';
import 'dart:typed_data';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/widgets/command_row.dart';
import 'package:dsh_app/ui/chat/render/long_text.dart';
import 'package:dsh_app/ui/chat/widgets/native_process_row.dart';
import 'package:dsh_app/ui/chat/widgets/notice_row.dart';
import 'package:dsh_app/ui/chat/widgets/tool_row.dart';
import 'package:dsh_app/ui/chat/widgets/turn_process.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';
import 'support/sample_chat.dart';

void main() {
  setUpAll(loadTestFonts);

  const snapshots = MethodChannel('dsh/native/process_snapshot');

  testWidgets('completed tool survives sliver eviction without creating another Android view or drawing again', (
    t,
  ) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    final controller = ScrollController();
    addTearDown(controller.dispose);
    final draws = <String>[];
    bus.setMockMethodCallHandler(snapshots, (call) async {
      final data = call.arguments as Map;
      draws.add(data['summary'] as String);
      final height = (36 * (data['density'] as double)).round();
      return Uint8List((data['widthPx'] as int) * height * 4);
    });
    addTearDown(() => bus.setMockMethodCallHandler(snapshots, null));

    Future<void> show(String command) => t.pumpWidget(
      testApp(
        Scaffold(
          body: ProcessRowCache(
            child: SizedBox(
              height: 120,
              child: ListView.builder(
                controller: controller,
                itemCount: 30,
                itemBuilder: (_, index) => index != 0
                    ? const SizedBox(height: 60)
                    : ToolRow(
                        item: tool('cmd', 'bash', {'command': command}, result: 'ok'),
                        onRespond: (_, _) async {},
                      ),
              ),
            ),
          ),
        ),
        overrides: [operatingSystemProvider.overrideWithValue('android')],
      ),
    );

    await show('pwd');
    expect(find.textContaining('pwd', findRichText: true), findsWidgets);
    expect(find.byType(AndroidView), findsNothing);
    expect(draws, ['pwd']);
    // Wait for the real raw image codec and its native height report.
    for (var i = 0; i < 30 && t.getSize(find.byType(NativeProcessRow)).height < 35; i++) {
      await t.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 10)));
      await t.pump();
    }
    expect(t.getSize(find.byType(NativeProcessRow)).height, closeTo(36, 0.5));
    controller.jumpTo(900);
    await t.pump();
    expect(find.byType(NativeProcessRow, skipOffstage: false), findsNothing);
    controller.jumpTo(0);
    await t.pump();
    expect(t.getSize(find.byType(NativeProcessRow)).height, closeTo(36, 0.5));
    expect(draws, ['pwd']);
    controller.jumpTo(900);
    await t.pump();
    await bus.handlePlatformMessage(
      SystemChannels.system.name,
      SystemChannels.system.codec.encodeMessage({'type': 'memoryPressure'}),
      (_) {},
    );
    controller.jumpTo(0);
    await t.pump();
    expect(draws, ['pwd', 'pwd'], reason: 'memory pressure releases cached pixels');
    await show('whoami');
    expect(draws, ['pwd', 'pwd', 'whoami']);
    await t.tap(find.byType(NativeProcessRow));
    await t.pump();
    expect(t.widget<NativeProcessRow>(find.byType(NativeProcessRow)).expanded, isTrue);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('draws coalesce, bound pending work, cancel evicted rows and offer retry on failure', (t) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    final pending = <Completer<Uint8List>>[];
    final draws = <String>[];
    bus.setMockMethodCallHandler(snapshots, (call) async {
      draws.add(call.arguments['label'] as String);
      final request = Completer<Uint8List>();
      pending.add(request);
      return request.future;
    });
    addTearDown(() => bus.setMockMethodCallHandler(snapshots, null));
    Future<void> show(List<String> labels) => t.pumpWidget(
      testApp(
        Scaffold(
          body: ProcessRowCache(
            child: Column(
              children: [
                for (final label in labels)
                  NativeProcessRow(kind: 'tool', label: label, icon: Icons.code, iconColor: Colors.white),
              ],
            ),
          ),
        ),
      ),
    );
    await show(['one', 'one', 'two', 'gone']);
    expect(draws, ['one', 'two']);
    await show(['one', 'one', 'two']);
    pending.first.complete(Uint8List(0));
    await pumpFrames(t, 2);
    const retry = ValueKey('process-row-retry');
    expect(find.byKey(retry), findsNWidgets(2));
    await t.tap(find.byKey(retry).first);
    await pumpFrames(t, 2);
    expect(draws, ['one', 'two', 'one']);
    await t.pumpWidget(const SizedBox.shrink());
    for (final request in pending.skip(1)) {
      request.complete(Uint8List(0));
    }
    await t.pump();
    expect(t.takeException(), isNull);
  });

  testWidgets('disposing a chat cancels the snapshot deadline even when Android never replies', (t) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    final stalled = Completer<Uint8List>();
    var draws = 0;
    bus.setMockMethodCallHandler(snapshots, (call) {
      draws++;
      return stalled.future;
    });
    addTearDown(() => bus.setMockMethodCallHandler(snapshots, null));
    await t.pumpWidget(
      testApp(
        const Scaffold(
          body: ProcessRowCache(
            child: NativeProcessRow(kind: 'tool', label: 'pwd', icon: Icons.code, iconColor: Colors.white),
          ),
        ),
      ),
    );
    expect(draws, 1);
    await t.pumpWidget(const SizedBox.shrink());
    // The binding checks for pending timers at test end, without advancing four seconds.
    expect(t.takeException(), isNull);
  });

  testWidgets('oversized command output uses the bounded Flutter well instead of a native payload', (t) async {
    await t.pumpWidget(
      testApp(
        Scaffold(
          body: NativeProcessRow(
            kind: 'command',
            label: '/large',
            icon: Icons.code,
            iconColor: Colors.white,
            result: 'x' * (600 * 1024),
          ),
        ),
      ),
    );
    await pumpFrames(t);
    expect(find.byType(LongTextWell), findsOneWidget);
    expect(find.byType(NativePanelHost), findsNothing);
    expect(t.takeException(), isNull);
  });

  testWidgets('live command shows text before the first Android frame and retires its spinner on completion', (
    t,
  ) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    final firstRender = Completer<void>();
    final snapshot = Completer<Uint8List>();
    var draws = 0;
    var creates = 0;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      creates++;
      final id = call.arguments['id'];
      final channel = MethodChannel('dsh/native/process_row/$id');
      bus.setMockMethodCallHandler(channel, (_) async => firstRender.future);
      addTearDown(() => bus.setMockMethodCallHandler(channel, null));
      return id;
    });
    bus.setMockMethodCallHandler(snapshots, (call) async {
      draws++;
      expect(call.arguments['busy'], isFalse);
      return snapshot.future;
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      bus.setMockMethodCallHandler(snapshots, null);
    });

    Future<void> show(bool busy) => t.pumpWidget(
      testApp(
        Scaffold(
          body: ProcessRowCache(
            child: ToolRow(
              item: tool('live', 'bash', {'command': 'pwd'}, status: busy ? ToolStatus.running : ToolStatus.succeeded),
              onRespond: (_, _) async {},
            ),
          ),
        ),
        overrides: [operatingSystemProvider.overrideWithValue('android')],
      ),
    );

    await show(true);
    await pumpFrames(t, 2);
    expect(find.textContaining('pwd', findRichText: true), findsWidgets);
    expect(creates, 1);
    expect(draws, 0);
    await show(false);
    firstRender.complete();
    await t.pump();
    expect(find.byType(AndroidView), findsNothing);
    expect(draws, 1);
    expect(find.textContaining('pwd', findRichText: true), findsWidgets);
    await t.pumpWidget(const SizedBox.shrink());
    snapshot.complete(Uint8List(0));
    await t.pump();
    expect(t.takeException(), isNull);
  });

  testWidgets('a native shell row keeps its view on completion and while pinned over long output', (t) async {
    SharedPreferences.setMockInitialValues({});
    final controller = ScrollController();
    addTearDown(controller.dispose);
    final bus = t.binding.defaultBinaryMessenger;
    var creates = 0;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/process_row');
      creates++;
      final channel = MethodChannel("dsh/native/process_row/${args['id']}");
      bus.setMockMethodCallHandler(channel, (_) async => null);
      addTearDown(() => bus.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));
    Future<void> show(ToolStatus status) async {
      await t.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              height: 180,
              child: SingleChildScrollView(
                controller: controller,
                child: ToolRow(
                  item: tool(
                    'same',
                    'bash',
                    {'command': 'pwd'},
                    status: status,
                    result: status == ToolStatus.running ? '' : 'output\n' * 45,
                  ),
                  onRespond: (_, _) async {},
                ),
              ),
            ),
          ),
          brightness: Brightness.dark,
          overrides: [operatingSystemProvider.overrideWithValue('android')],
        ),
      );
      await pumpFrames(t);
    }

    NativePanelHost host() => t.widget<NativePanelHost>(find.byType(NativePanelHost));
    await show(ToolStatus.running);
    final before = host();
    expect(before.model['busy'], isTrue);
    await show(ToolStatus.succeeded);
    final done = host();
    expect(done.model['busy'], isFalse);
    expect(done.model['iconFill'], before.model['iconFill']);
    expect(done.model['expanded'], isFalse);
    expect(find.byType(ToolDetail), findsNothing);
    await done.onAction(MethodCall('tap', {'revision': done.model['revision']}));
    await pumpFrames(t, 12);
    controller.jumpTo(60);
    await t.pump();
    expect(t.getTopLeft(find.byType(AndroidView)).dy, 0);
    expect(creates, 1);
    expect(host().model['expanded'], isTrue);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Android process rows share the native host and ignore stale actions', (t) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final kinds = <String>{};
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/process_row');
      final channel = MethodChannel("dsh/native/process_row/${args['id']}");
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        kinds.add(call.arguments['kind'] as String);
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });
    var attempts = 0;
    final item = tool('id1', 'bash', {'command': 'echo hi'}, result: 'hi');
    final trace = TurnTrace(
      turn: 1,
      startSeq: 0,
      start: DateTime(2026),
      endSeq: 6,
      end: DateTime(2026),
      spans: const [],
    );
    await t.pumpWidget(
      testApp(
        Scaffold(
          body: Column(
            children: [
              ToolRow(item: item, onRespond: (_, _) async {}),
              ToolGroup(
                tools: [
                  item,
                  tool('id2', 'bash', {'command': 'pwd'}),
                ],
                onRespond: (_, _) async {},
              ),
              TurnProcess(
                row: TurnProcessRow(trace, const [], toolCalls: 1, messages: 0),
                buildRow: (_) => const SizedBox(),
                gapBefore: (_, _) => 0,
              ),
              NoticeRow(
                item: const NoticeChatItem(seq: 1, kind: 'note', text: 'notice', details: 'more'),
                action: (
                  label: 'retry',
                  onPressed: () {
                    attempts++;
                  },
                ),
              ),
              const CommandRow(
                notice: CommandNotice(id: 'local', name: 'help', done: true, text: 'result'),
              ),
            ],
          ),
        ),
        overrides: [operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await pumpFrames(t, 5);
    expect(kinds, containsAll(['tool', 'turn', 'group', 'notice', 'command']));
    NativePanelHost host(String kind) =>
        t.widgetList<NativePanelHost>(find.byType(NativePanelHost)).singleWhere((h) => h.model['kind'] == kind);
    expect(host('command').model['result'], 'result');
    expect(host('tool').model['summary'], contains('echo'));
    final before = host('notice');
    Future<void> fire(NativePanelHost h, String method) =>
        h.onAction(MethodCall(method, {'revision': h.model['revision']}));
    await fire(before, 'tap');
    await t.pump();
    final after = host('notice');
    expect(after.model['result'], 'more');
    await fire(before, 'action');
    expect(attempts, 0);
    await fire(after, 'action');
    expect(attempts, 1);
    await t.pumpWidget(const SizedBox());
    await fire(after, 'action');
    expect(attempts, 1);
  });

  // 待 CI 验证（手机宿主只做轻量检查，不运行 flutter test）。
  testWidgets('command busy→done keeps native views; duplicate completion sends no re-render', (t) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    var creates = 0;
    final renders = <String, int>{};
    final channels = <MethodChannel>[];
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/process_row');
      creates++;
      final channel = MethodChannel('dsh/native/process_row/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'render') {
          final kind = (call.arguments as Map)['kind'] as String;
          renders[kind] = (renders[kind] ?? 0) + 1;
        }
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });

    Future<void> show({required bool done}) async {
      await t.pumpWidget(
        testApp(
          Scaffold(
            body: Column(
              children: [
                CommandRow(
                  notice: CommandNotice(
                    id: 'cmd-1',
                    name: 'probe',
                    seq: 5,
                    done: done,
                    success: true,
                    text: done ? 'probe finished' : null,
                  ),
                ),
                ToolRow(
                  item: tool(
                    'adjacent-tool',
                    'bash',
                    {'command': 'ls'},
                    status: done ? ToolStatus.succeeded : ToolStatus.running,
                    result: done ? 'file.txt' : '',
                  ),
                  onRespond: (_, _) async {},
                ),
              ],
            ),
          ),
          overrides: [operatingSystemProvider.overrideWithValue('android')],
        ),
      );
      await pumpFrames(t, 5);
    }

    NativePanelHost host(String kind) =>
        t.widgetList<NativePanelHost>(find.byType(NativePanelHost)).singleWhere((h) => h.model['kind'] == kind);

    await show(done: false);
    expect(creates, 2);
    expect(host('command').model['busy'], isTrue);

    await show(done: true);
    final doneCommandModel = host('command').model;
    final doneCommandRenders = renders['command'];
    final doneToolRenders = renders['tool'];
    expect(doneCommandModel['busy'], isFalse);
    expect(doneCommandModel['result'], 'probe finished');
    expect(doneCommandRenders, greaterThan(1));
    expect(creates, 2, reason: 'completion updates existing native views instead of recreating them');

    // Duplicate command/done or reconnect snapshot rebuilds fresh notice/tool objects with equal values.
    await show(done: true);
    await show(done: true);
    expect(identical(host('command').model, doneCommandModel), isTrue);
    expect(host('command').model['revision'], doneCommandModel['revision']);
    expect(renders['command'], doneCommandRenders);
    expect(renders['tool'], doneToolRenders);
    expect(creates, 2);
  });

  // 待 CI 验证。
  testWidgets('a live ToolGroup keeps surviving adjacent tool State when a batch grows and a tool completes', (
    t,
  ) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final channel = MethodChannel('dsh/native/process_row/${args['id']}');
      bus.setMockMethodCallHandler(channel, (_) async => null);
      addTearDown(() => bus.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));

    Future<void> show(List<ToolChatItem> tools) async {
      await t.pumpWidget(
        testApp(
          Scaffold(
            body: ToolGroup(tools: tools, live: true, onRespond: (_, _) async {}),
          ),
          overrides: [operatingSystemProvider.overrideWithValue('android')],
        ),
      );
    }

    final t1 = tool('c1', 'bash', {'command': 'one'}, status: ToolStatus.running);
    await show([
      t1,
      tool('c2', 'bash', {'command': 'two'}, result: '2'),
      tool('c3', 'read', {'file_path': 'a'}, result: '3'),
    ]);
    await pumpFrames(t, 4);
    Finder rowOf(String callId) => find.byWidgetPredicate((w) => w is ToolRow && w.item.callId == callId);
    final firstState = t.state(rowOf('c1'));

    // A second command starts while the first is still visible in the live strip.
    await show([
      t1,
      tool('c2', 'bash', {'command': 'two'}, result: '2'),
      tool('c3', 'read', {'file_path': 'a'}, result: '3'),
      tool('c4', 'bash', {'command': 'four'}, status: ToolStatus.running),
    ]);
    await t.pump();
    expect(rowOf('c1'), findsOneWidget, reason: 'no crossfade duplicate of a still-visible tool row');
    expect(t.state(rowOf('c1')), same(firstState));
    await pumpFrames(t, 6);
    expect(t.state(rowOf('c1')), same(firstState));

    // Completion of the kept command also updates its header in place.
    await show([
      tool('c1', 'bash', {'command': 'one'}, result: 'one output'),
      tool('c2', 'bash', {'command': 'two'}, result: '2'),
      tool('c3', 'read', {'file_path': 'a'}, result: '3'),
      tool('c4', 'bash', {'command': 'four'}, status: ToolStatus.running),
    ]);
    await pumpFrames(t, 6);
    expect(t.state(rowOf('c1')), same(firstState));
  });

  // 待 CI 验证。
  testWidgets('a settling TurnProcess keeps one summary platform view and live click through handoff', (t) async {
    SharedPreferences.setMockInitialValues({});
    final bus = t.binding.defaultBinaryMessenger;
    var creates = 0;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      creates++;
      final channel = MethodChannel('dsh/native/process_row/${args['id']}');
      bus.setMockMethodCallHandler(channel, (_) async => null);
      addTearDown(() => bus.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));

    final trace = TurnTrace(
      turn: 1,
      startSeq: 1,
      start: DateTime(2026),
      endSeq: 9,
      end: DateTime(2026),
      endReason: const TurnEndReason('completed'),
      spans: const [],
    );
    final row = TurnProcessRow(
      trace,
      [
        ToolCallRow(tool('c1', 'bash', {'command': 'echo 1'}, result: '1')),
        ToolCallRow(tool('c2', 'bash', {'command': 'echo 2'}, result: '2')),
      ],
      toolCalls: 2,
      messages: 0,
    );
    await t.pumpWidget(
      testApp(
        Scaffold(
          body: TurnProcess(
            row: row,
            settle: true,
            buildRow: (child) => switch (child) {
              ToolCallRow(:final item) => ToolRow(item: item, onRespond: (_, _) async {}),
              _ => const SizedBox.shrink(),
            },
            gapBefore: (_, _) => 0,
          ),
        ),
        overrides: [operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await pumpFrames(t, 2);
    Finder summaryHost() => find.byWidgetPredicate((w) => w is NativePanelHost && w.model['kind'] == 'turn');
    final elementBefore = t.element(summaryHost());
    final createsBefore = creates;

    // Let the reverse settle animation and its completion callback finish.
    await pumpFrames(t, 8);
    expect(summaryHost(), findsOneWidget);
    expect(t.element(summaryHost()), same(elementBefore));
    expect(creates, createsBefore, reason: 'handoff must not recreate the summary AndroidView');

    final host = t.widget<NativePanelHost>(summaryHost());
    expect(host.model['expanded'], isFalse);
    expect(find.byWidgetPredicate((w) => w is NativeProcessRow && w.kind == 'turn'), findsOneWidget);
    await host.onAction(MethodCall('tap', {'revision': host.model['revision']}));
    await pumpFrames(t, 4);
    expect(t.widget<NativePanelHost>(summaryHost()).model['expanded'], isTrue);
    expect(t.element(summaryHost()), same(elementBefore));
    await t.pumpWidget(const SizedBox.shrink());
  });
}
