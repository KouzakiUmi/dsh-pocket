import 'dart:async';
import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/model_sheet.dart' show ModelCardGrid;
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/common/sheet_title_bar.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import 'mock_session_model_picker.dart';

void main() {
  setUpAll(loadTestFonts);
  final android = [operatingSystemProvider.overrideWithValue('android')];
  final ios = [operatingSystemProvider.overrideWithValue('ios')];
  const choices = [AgentOption(id: 'a', label: 'Alpha'), AgentOption(id: 'b', label: 'Beta')];

  testWidgets('Agent keeps one full card per row across filter and uses two lines for descriptions', (tester) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    final models = [
      for (var i = 0; i < 9; i++)
        AgentOption(
          id: 'a/$i',
          label: 'Model $i',
          description: 'An extended model description for coding and analysis',
        ),
    ];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            width: 328,
            child: SessionModelPicker(
              agentCards: true,
              channel: const Text('Channel'),
              models: models,
              current: 'a/8',
              onPick: (_) {},
            ),
          ),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(renders.last['agentCards'], isTrue);
    expect(renders.last['columns'], 1);
    expect(renders.last['compact'], isFalse);
    expect((renders.last['colors'] as Map)['cardStyle'], isA<Map>());
    expect(tester.getCenter(find.text('Channel')).dy, closeTo(tester.getCenter(find.byType(TextField)).dy, 1));
    expect(tester.getSize(find.byType(AndroidView)).height, 4 * 70 + 3 * 12);
    await tester.enterText(find.byType(TextField), 'model 1');
    await pumpFrames(tester);
    expect(renders.last['agentCards'], isTrue);
    expect(renders.last['columns'], 1);
    expect(renders.last['visible'], [1]);
    expect(tester.getSize(find.byType(AndroidView)).height, 70);
    expect(tester.takeException(), isNull);
  });

  testWidgets('native picker ignores stale, disabled, unchanged and unlisted picks', (tester) async {
    final bus = tester.binding.defaultBinaryMessenger;
    final picks = <String>[];
    final renders = <Map>[];
    final getChannel = mockSessionModelPicker(tester, renders);
    Future<void> show(bool enabled, {List<AgentOption> models = choices}) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SessionModelPicker(models: models, current: 'a', onPick: enabled ? picks.add : null),
          ),
          overrides: android,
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
    mockSessionModelPicker(tester, renders);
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
        overrides: android,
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
    mockSessionModelPicker(tester, renders);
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
        overrides: android,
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

  testWidgets('overlapping renders coalesce in flight and a failed delta shows retry without Flutter fallback', (
    tester,
  ) async {
    final bus = tester.binding.defaultBinaryMessenger;
    final renders = <Map>[];
    final pending = Completer<void>();
    var failNext = false;
    final getChannel = mockSessionModelPicker(
      tester,
      renders,
      onRender: () async {
        if (renders.length == 1) await pending.future;
        if (failNext) throw PlatformException(code: 'missing_base');
      },
    );
    final picks = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(
            models: [for (var i = 0; i < 1000; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
            current: null,
            onPick: picks.add,
          ),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(renders, hasLength(1));
    expect(renders.single['models'], hasLength(1000));
    final firstRevision = renders[0]['revision'] as int;

    for (var i = 0; i < 19; i++) {
      await tester.enterText(find.byType(TextField), 'MODEL ${i % 9 + 2}');
      await tester.pump(const Duration(milliseconds: 16));
    }
    await tester.enterText(find.byType(TextField), 'test/999');
    await pumpFrames(tester);
    expect(renders, hasLength(1), reason: 'only one render may stay in flight');

    final channel = getChannel();
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('pick', {'revision': firstRevision, 'id': 'test/999'})),
      (_) {},
    );
    await tester.pump();
    expect(picks, isEmpty, reason: 'stale pick from an unacknowledged render must be ignored');

    pending.complete();
    await pumpFrames(tester);
    expect(renders, hasLength(2), reason: 'queued edits coalesce into a single follow-up render');
    expect(renders[1]['revision'], greaterThan(firstRevision + 1));
    expect(renders[1]['baseRevision'], firstRevision);
    expect(renders[1].containsKey('models'), isFalse);
    expect(renders[1]['visible'], [999]);

    failNext = true;
    await tester.enterText(find.byType(TextField), 'test/988');
    await pumpFrames(tester);
    expect(renders, hasLength(3));
    expect(renders.last['baseRevision'], renders[1]['revision']);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ModelCardGrid<String>), findsNothing);
    expect(find.text(appL10n.viewModelLoadFailed), findsOneWidget);
    expect(find.byKey(const ValueKey('native-model-retry')), findsOneWidget);

    // A stale pick from the failed channel must be ignored.
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('pick', {'revision': renders.last['revision'], 'id': 'test/988'})),
      (_) {},
    );
    await tester.pump();
    expect(picks, isEmpty);

    // Retry recreates the native view with the full catalog and preserved filter.
    failNext = false;
    await tester.tap(find.byKey(const ValueKey('native-model-retry')));
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-model-retry')), findsNothing);
    expect(renders, hasLength(4));
    expect(renders.last['models'], hasLength(1000));
    expect(renders.last['visible'], [988]);
    final retried = getChannel();
    await bus.handlePlatformMessage(
      retried.name,
      retried.codec.encodeMethodCall(MethodCall('pick', {'revision': renders.last['revision'], 'id': 'test/988'})),
      (_) {},
    );
    await tester.pump();
    expect(picks, ['test/988']);
  });

  testWidgets('native picker skips identical option copies and resends when a description changes', (tester) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    List<AgentOption> catalog(String description) => [
      for (var i = 0; i < 12; i++)
        AgentOption(id: 'test/$i', label: 'Model $i', description: i == 0 ? description : 'shared'),
    ];
    Future<void> show(String description) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SessionModelPicker(models: catalog(description), current: 'test/0', onPick: (_) {}),
          ),
          overrides: android,
        ),
      );
      await pumpFrames(tester);
    }

    await show('first description');
    expect(renders, hasLength(1));
    expect(renders.last['models'], hasLength(12));

    await show('first description');
    expect(renders, hasLength(1), reason: 'new AgentOption instances with identical content must not resend');

    await show('updated description');
    expect(renders, hasLength(2), reason: 'description changes must resend the catalog');
    expect(renders.last['models'], hasLength(12));
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('native picker reuses an acknowledged filtered slice for state-only updates and resets on clear', (
    tester,
  ) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    final catalog = [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')];
    Future<void> show({required String? current, required bool enabled}) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SessionModelPicker(models: catalog, current: current, onPick: enabled ? (_) {} : null),
          ),
          overrides: android,
        ),
      );
      await pumpFrames(tester);
    }

    await show(current: 'test/0', enabled: true);
    expect(renders, hasLength(1));
    final fullRevision = renders.last['revision'] as int;
    expect(renders.last['models'], hasLength(12));

    await tester.enterText(find.byType(TextField), 'MODEL 1');
    await pumpFrames(tester);
    expect(renders, hasLength(2));
    final filteredRevision = renders.last['revision'] as int;
    expect(renders.last['baseRevision'], fullRevision);
    expect(renders.last.containsKey('models'), isFalse);
    expect(renders.last['visible'], [1, 10, 11]);
    expect(renders.last['reuseVisible'], isNot(true));

    await show(current: 'test/11', enabled: false);
    expect(renders, hasLength(3));
    final firstReuse = renders.last;
    expect(
      firstReuse.keys,
      unorderedEquals([
        'revision',
        'baseRevision',
        'reuseVisible',
        'current',
        'enabled',
        'textScale',
        'compact',
        'columns',
        'colors',
      ]),
    );
    expect(firstReuse['baseRevision'], filteredRevision);
    expect(firstReuse['reuseVisible'], isTrue);
    expect(firstReuse['current'], 'test/11');
    expect(firstReuse['enabled'], isFalse);
    expect(firstReuse['textScale'], 1.0);
    expect(firstReuse['compact'], isTrue);
    expect(firstReuse['columns'], 2);
    expect(firstReuse.containsKey('models'), isFalse);
    expect(firstReuse.containsKey('visible'), isFalse);

    await show(current: 'test/10', enabled: true);
    expect(renders, hasLength(4));
    final secondReuse = renders.last;
    expect(
      secondReuse.keys,
      unorderedEquals([
        'revision',
        'baseRevision',
        'reuseVisible',
        'current',
        'enabled',
        'textScale',
        'compact',
        'columns',
        'colors',
      ]),
    );
    expect(secondReuse['baseRevision'], firstReuse['revision']);
    expect(secondReuse['reuseVisible'], isTrue);
    expect(secondReuse['current'], 'test/10');
    expect(secondReuse['enabled'], isTrue);
    expect(secondReuse['compact'], isTrue);
    expect(secondReuse['columns'], 2);
    expect(secondReuse.containsKey('models'), isFalse);
    expect(secondReuse.containsKey('visible'), isFalse);

    await tester.enterText(find.byType(TextField), '');
    await pumpFrames(tester);
    expect(renders, hasLength(5));
    final reset = renders.last;
    expect(reset['baseRevision'], secondReuse['revision']);
    expect(reset['reuseVisible'], isNot(true));
    expect(reset.containsKey('models'), isFalse);
    expect(reset.containsKey('visible'), isFalse);
    expect(reset['current'], 'test/10');
    expect(reset['enabled'], isTrue);
  });

  testWidgets('native picker keeps first duplicate ID, ignores blanks, and avoids resending equal lists', (
    tester,
  ) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    List<AgentOption> buildOptions() => const [
      AgentOption(id: '  ', label: 'Blank'),
      AgentOption(id: 'dup', label: 'First Dup'),
      AgentOption(id: 'dup', label: 'Second Dup'),
      AgentOption(id: 'other', label: 'Other'),
    ];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(models: buildOptions(), current: 'dup', onPick: (_) {}),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    final sent = renders.last['models'] as List;
    expect(sent.map((e) => (e as Map)['id']), ['dup', 'other']);
    expect((sent.first as Map)['label'], 'First Dup');

    // A fresh list with the same duplicate structure must not trigger a resend.
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(models: [...buildOptions()], current: 'dup', onPick: (_) {}),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(renders, hasLength(1));
  });

  testWidgets('five short labels use two compact columns and three rows', (tester) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(
            models: [for (var i = 0; i < 5; i++) AgentOption(id: 'test/$i', label: 'M $i')],
            current: 'test/1',
            onPick: (_) {},
          ),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(renders.last['models'], hasLength(5));
    expect(renders.last['compact'], isTrue);
    expect(renders.last['columns'], 2);
    expect(
      renders.last.keys,
      unorderedEquals(['revision', 'models', 'current', 'enabled', 'textScale', 'compact', 'columns', 'colors']),
    );
    expect(tester.getSize(find.byType(AndroidView)).height, 180);
    expect(tester.takeException(), isNull);
  });

  testWidgets('search returns one compact 52dp pill and preserves exact selection', (tester) async {
    final bus = tester.binding.defaultBinaryMessenger;
    final renders = <Map>[];
    final getChannel = mockSessionModelPicker(tester, renders);
    final picks = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(
            models: [for (var i = 0; i < 9; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
            current: null,
            onPick: picks.add,
          ),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(tester.getSize(find.byType(AndroidView)).height, 5 * 52 + 4 * 12);
    final full = renders.last['revision'] as int;
    await tester.enterText(find.byType(TextField), 'MODEL 8');
    await pumpFrames(tester);
    expect(renders.last['baseRevision'], full);
    expect(renders.last['visible'], [8]);
    expect(renders.last['compact'], isTrue);
    expect(renders.last['columns'], 2);
    expect(tester.getSize(find.byType(AndroidView)).height, 52);
    final channel = getChannel();
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('pick', {'revision': renders.last['revision'], 'id': 'test/8'})),
      (_) {},
    );
    await tester.pump();
    expect(picks, ['test/8']);
  });

  testWidgets('narrowing the sheet reflows pills without recreating the catalog', (tester) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    Future<void> resize(double width) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              width: width,
              child: SessionModelPicker(models: choices, current: 'b', onPick: (_) {}),
            ),
          ),
          brightness: Brightness.dark,
          overrides: android,
        ),
      );
      await pumpFrames(tester);
    }

    await resize(320);
    expect(renders.single['columns'], 2);
    expect(tester.getSize(find.byType(AndroidView)).height, 52);
    final surface = (renders.single['colors'] as Map)['surface'] as int;
    expect(surface >>> 24, inInclusiveRange(1, 40));
    await resize(200);
    expect(renders.last['columns'], 1);
    expect(renders.last['current'], 'b');
    expect(renders.last['baseRevision'], renders.first['revision']);
    expect(renders.last.containsKey('models'), isFalse);
    expect(tester.getSize(find.byType(AndroidView)).height, 116);
    await resize(320);
    expect(renders.last['columns'], 2);
    expect(tester.getSize(find.byType(AndroidView)).height, 52);
  });

  testWidgets('native picker stays native at large text scales and sends textScale', (tester) async {
    final renders = <Map>[];
    mockSessionModelPicker(tester, renders);
    tester.platformDispatcher.textScaleFactorTestValue = 2.0;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SessionModelPicker(models: choices, current: 'a', onPick: (_) {}),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ModelCardGrid<String>), findsNothing);
    expect(renders.last['textScale'], 2.0);
    expect(renders.last['compact'], isFalse);
    expect(renders.last['columns'], 1);
    expect(tester.getSize(find.byType(AndroidView)).height, 332);
    expect(tester.takeException(), isNull);
  });

  testWidgets('long lists filter on model ID and label and keep exact selections', (tester) async {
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
        overrides: ios,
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
