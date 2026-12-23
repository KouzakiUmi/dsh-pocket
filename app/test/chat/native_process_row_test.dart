import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/widgets/command_row.dart';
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
}
