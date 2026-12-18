import 'dart:async';
import 'dart:typed_data';

import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/common/sheet_title_bar.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

MethodChannel Function() mockSessionModelPicker(
  WidgetTester tester,
  List<Map> renders, {
  Future<void> Function()? onRender,
}) {
  late MethodChannel channel;
  var nextViewId = 7;
  SessionModelPicker.debugUseNative = true;
  final bus = tester.binding.defaultBinaryMessenger;
  bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
    if (call.method == 'resize') return call.arguments;
    if (call.method != 'create') return null;
    final args = call.arguments as Map;
    expect(args['viewType'], 'dsh/native/session_models');
    final created = channel = MethodChannel("dsh/native/session_models/${args['id']}");
    addTearDown(() => bus.setMockMethodCallHandler(created, null));
    bus.setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'render');
      renders.add(call.arguments as Map);
      await onRender?.call();
      return null;
    });
    return nextViewId++;
  });
  addTearDown(() {
    bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
  });
  return () => channel;
}

void main() {
  setUpAll(loadTestFonts);
  tearDown(() => SessionModelPicker.debugUseNative = null);
  const choices = [AgentOption(id: 'a', label: 'Alpha'), AgentOption(id: 'b', label: 'Beta')];
  MethodChannel Function() mockPicker(WidgetTester tester, List<Map> renders, {Future<void> Function()? onRender}) =>
      mockSessionModelPicker(tester, renders, onRender: onRender);

  testWidgets('native picker ignores stale, disabled, unchanged and unlisted picks', (tester) async {
    final bus = tester.binding.defaultBinaryMessenger;
    final picks = <String>[];
    final renders = <Map>[];
    final getChannel = mockPicker(tester, renders);
    Future<void> show(bool enabled, {List<AgentOption> models = choices}) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SessionModelPicker(models: models, current: 'a', onPick: enabled ? picks.add : null),
          ),
        ),
      );
      await pumpFrames(tester);
    }

    Future<void> pick(int rev, String id) async {
      final channel = getChannel();
      await bus.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall('pick', {'revision': rev, 'id': id})),
        (_) {},
      );
      await tester.pump();
    }

    await show(true);
    expect(renders.last['current'], 'a');
    expect(renders.last['models'], hasLength(2));
    final first = renders.last['revision'] as int;
    await pick(first, 'a');
    await pick(first, 'unknown');
    await show(false);
    expect(renders.last['baseRevision'], first);
    expect(renders.last.containsKey('models'), isFalse);
    await pick(renders.last['revision'] as int, 'b');
    await show(true);
    await pick(first, 'b');
    expect(picks, isEmpty);
    await pick(renders.last['revision'] as int, 'b');
    expect(picks, ['b']);
    final catalog = [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')];
    await show(true, models: catalog);
    expect(renders.last['models'], hasLength(12));
    final full = renders.last['revision'] as int;
    await tester.enterText(find.byType(TextField), 'MODEL 1');
    await pumpFrames(tester);
    expect(renders.last['baseRevision'], full);
    expect(renders.last.containsKey('models'), isFalse);
    expect(renders.last['visible'], isA<Int32List>());
    expect(renders.last['visible'], [1, 10, 11]);
    final filtered = renders.last['revision'] as int;
    await pick(full, 'test/1');
    await pick(filtered, 'test/0');
    await pick(filtered, 'test/11');
    expect(picks, ['b', 'test/11']);

    await tester.enterText(find.byType(TextField), '');
    await pumpFrames(tester);
    expect(renders.last['baseRevision'], filtered);
    expect(renders.last.containsKey('visible'), isFalse);
    expect(renders.last.containsKey('models'), isFalse);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('a busy native model list lets the enclosing sheet handle drags', (tester) async {
    final renders = <Map>[];
    mockPicker(tester, renders);
    final controller = ScrollController();
    addTearDown(controller.dispose);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SingleChildScrollView(
            controller: controller,
            child: Column(
              children: [
                SessionModelPicker(
                  models: [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
                  current: 'test/0',
                  onPick: null,
                ),
                const SizedBox(height: 900),
              ],
            ),
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    expect(renders.last['enabled'], isFalse);
    await tester.dragFrom(tester.getCenter(find.byType(AndroidView)), const Offset(0, -140));
    await tester.pump();
    expect(controller.offset, greaterThan(0));
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('a busy native catalog keeps its close button reachable above the search keyboard', (tester) async {
    usePhoneView(tester);
    final renders = <Map>[];
    mockPicker(tester, renders);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () => showAppSheet<void>(
                context,
                isScrollControlled: true,
                builder: (_) => SessionModelSheet(
                  children: [
                    SessionModelPicker(
                      models: [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
                      current: 'test/0',
                      onPick: null,
                    ),
                  ],
                ),
              ),
              child: const Text('models'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('models'));
    await pumpFrames(tester);
    await tester.enterText(find.byType(TextField), 'Model');
    tester.view.viewInsets = const FakeViewPadding(bottom: 900);
    await pumpFrames(tester);
    expect(renders.last['enabled'], isFalse);
    final close = find.descendant(of: find.byType(SheetTitleBar), matching: find.byIcon(Icons.close));
    final before = tester.getCenter(close);
    final list = find.byType(AndroidView);
    final top = tester.getTopLeft(list).dy;
    await tester.dragFrom(tester.getCenter(list), const Offset(0, -160));
    await pumpFrames(tester);
    expect(tester.getTopLeft(list).dy, lessThan(top));
    expect(tester.getCenter(close), before);
    await tester.tap(close);
    await pumpFrames(tester);
    expect(find.byType(SessionModelSheet), findsNothing);
  });

  testWidgets('overlapping renders resend the catalog and a failed delta keeps the filtered fallback', (tester) async {
    final renders = <Map>[];
    final pending = Completer<void>();
    mockPicker(
      tester,
      renders,
      onRender: () async {
        if (renders.length == 1) await pending.future;
        if (renders.length == 3) throw PlatformException(code: 'missing_base');
      },
    );
    final picks = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(
            models: [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
            current: null,
            onPick: picks.add,
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    await tester.enterText(find.byType(TextField), 'MODEL 1');
    await pumpFrames(tester);
    expect(renders.last['models'], hasLength(12));
    expect(renders.last['visible'], [1, 10, 11]);
    pending.complete();
    await tester.pump();
    await tester.enterText(find.byType(TextField), 'test/10');
    await pumpFrames(tester);
    expect(renders.last['baseRevision'], renders[1]['revision']);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('test/1')), findsNothing);
    await tester.tap(find.byKey(const ValueKey('test/10')));
    await tester.pump();
    expect(picks, ['test/10']);
  });
  testWidgets('long lists filter on model ID and label and keep exact selections', (tester) async {
    SessionModelPicker.debugUseNative = false;
    final picks = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SingleChildScrollView(
            child: SessionModelPicker(
              models: [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
              current: 'test/0',
              onPick: picks.add,
            ),
          ),
        ),
      ),
    );
    await pumpFrames(tester);
    await tester.enterText(find.byType(TextField), 'test/11');
    await tester.pump();
    expect(find.text('Model 0'), findsNothing);
    await tester.tap(find.byKey(const ValueKey('test/11')));
    await tester.pump();
    expect(picks, ['test/11']);
    await tester.enterText(find.byType(TextField), 'MODEL 9');
    await tester.pump();
    expect(find.byKey(const ValueKey('test/9')), findsOneWidget);
  });
}
