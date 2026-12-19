import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/ui/chat/model_search_index.dart';
import 'package:dsh_app/ui/chat/model_sheet.dart';
import 'package:dsh_app/ui/chat/native_model_list.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

ProviderGroup _group(String provider, {int count = 10}) => ProviderGroup(provider, provider, [
  for (var i = 0; i < count; i++)
    ModelInfo(
      provider: provider,
      id: 'shared-$i',
      name: 'Model $i',
      description: i == 7 ? 'Long context' : 'Standard',
      efforts: const [ReasoningEffort('low', 'Low', null), ReasoningEffort('high', 'High', null)],
      defaultEffort: 'low',
    ),
]);

void main() {
  setUpAll(loadTestFonts);
  late List<ModelSelection> picks;
  late List<Map> renders;
  late List<MethodChannel> channels;
  late bool fail;
  setUp(() {
    NativeModelList.debugUseNative = true;
    picks = [];
    renders = [];
    channels = [];
    fail = false;
    final bus = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/session_models');
      final channel = MethodChannel("dsh/native/session_models/${args['id']}");
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        renders.add(call.arguments as Map);
        if (fail) throw PlatformException(code: 'test_failure');
        return null;
      });
      return channels.length;
    });
    addTearDown(() {
      NativeModelList.debugUseNative = null;
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });
  });

  Future<void> open(WidgetTester tester, {bool confirm = false, bool readOnly = false, int count = 10}) async {
    usePhoneView(tester);
    final catalog = ModelCatalog(
      defaultSelection: const ModelSelection(provider: 'First', model: 'shared-0', reasoningEffort: 'high'),
      routableProviders: const ['First', 'Second'],
      groups: [
        _group('First', count: count),
        _group('Second', count: count),
      ],
      failures: const [],
    );
    final harness = ChatHarness(catalog: catalog);
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () => showModelSheet(
                context,
                current: catalog.defaultSelection,
                onSelected: picks.add,
                confirmSelection: confirm,
              ),
              child: const Text('open'),
            ),
          ),
        ),
        overrides: [
          ...harness.overrides,
          if (readOnly) modelListViewProvider.overrideWithValue(ReadListView(value: catalog, readOnly: true)),
        ],
      ),
    );
    await pumpFrames(tester);
    await tester.tap(find.text('open'));
    await pumpFrames(tester);
  }

  Future<void> pick(WidgetTester tester, String id, {MethodChannel? source, int? revision}) async {
    final channel = source ?? channels.last;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('pick', {'id': id, 'revision': revision ?? renders.last['revision']})),
      (_) {},
    );
    await pumpFrames(tester);
  }

  test('model search narrows hits, keeps prior indices stable and restores wider queries', () {
    var reads = 0;
    final index = ModelSearchIndex(1000, (i) {
      reads++;
      return ('Model $i', i == 99 ? '多模态 🌱' : null);
    });
    final all = index.visible('');
    expect(reads, 0);
    final prefix = index.visible('MODEL 99');
    expect(reads, 1000);
    expect(prefix, [99, for (var i = 990; i < 1000; i++) i]);
    expect(index.visible('model 999'), [999]);
    expect(index.lastScanCount, 11);
    expect(index.visible('model 9999'), isEmpty);
    expect(index.lastScanCount, 1);
    expect(index.visible('model 99990'), isEmpty);
    expect(index.lastScanCount, 0);
    expect(index.visible('model 99'), prefix);
    expect(index.lastScanCount, 1000);
    final single = index.visible('多模态 🌱');
    expect(single, [99]);
    expect(index.visible('  多模态 🌱 '), same(single));
    expect(index.visible(''), same(all));
    expect(reads, 1000);
    expect(prefix, hasLength(11));
  });

  testWidgets('DSH search keeps one native list and preserves effort while rejecting stale and hidden picks', (
    tester,
  ) async {
    await open(tester);
    expect(renders.last['current'], 'shared-0');
    expect(renders.last['models'], hasLength(10));
    final revision = renders.last['revision'] as int;
    await tester.enterText(find.byType(TextField), 'CONTEXT');
    await pumpFrames(tester);
    expect(channels, hasLength(1));
    expect(renders.last['visible'], [7]);
    expect(renders.last['baseRevision'], revision);
    expect(renders.last.containsKey('models'), isFalse);
    await pick(tester, 'shared-7', revision: revision);
    await pick(tester, 'shared-8');
    expect(picks, isEmpty);
    await pick(tester, 'shared-7');
    expect(picks.single.model, 'shared-7');
    expect(picks.single.reasoningEffort, 'high');
  });

  testWidgets('identical IDs stay scoped to the visible provider and saving remains explicit', (tester) async {
    await open(tester, confirm: true);
    final old = channels.single;
    await tester.tap(find.text('First'));
    await pumpFrames(tester);
    await tester.tap(find.text('Second'));
    await pumpFrames(tester);
    expect(channels, hasLength(2));
    expect(renders.last['current'], isNull);
    await pick(tester, 'shared-1', source: old);
    expect(renders.last['current'], isNull);
    await pick(tester, 'shared-0');
    expect(picks, isEmpty);
    expect(renders.last['current'], 'shared-0');
    final save = find.text(tester.element(find.byType(TextField)).l10n.commonSave);
    await tester.ensureVisible(save);
    await tester.tap(save);
    await pumpFrames(tester);
    expect(picks.single.provider, 'Second');
    expect(picks.single.model, 'shared-0');
  });

  testWidgets('a native tap during sheet dismissal cannot change the selection', (tester) async {
    await open(tester);
    final sheet = tester.element(find.byType(NativeModelList));
    Navigator.of(sheet).pop();
    // The platform view is still mounted for the reverse transition.
    expect(sheet.mounted, isTrue);
    await pick(tester, 'shared-1');
    expect(picks, isEmpty);
    expect(find.byType(NativeModelList), findsNothing);
  });

  testWidgets('cached read-only catalog cannot select through a native event', (tester) async {
    await open(tester, readOnly: true);
    expect(renders.last['enabled'], isFalse);
    await pick(tester, 'shared-1');
    expect(picks, isEmpty);
  });

  testWidgets('native failure retains the search and the original DSH card action', (tester) async {
    await open(tester);
    fail = true;
    await tester.enterText(find.byType(TextField), 'model 7');
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('Model 8'), findsNothing);
    await tester.tap(find.text('Model 7'));
    await pumpFrames(tester);
    expect(picks.single.model, 'shared-7');
  });

  testWidgets('large system fonts use wrapping Flutter cards for a long catalog', (tester) async {
    tester.platformDispatcher.textScaleFactorTestValue = 2;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await open(tester);
    expect(channels, isEmpty);
    expect(find.text('Model 1'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('short catalogs keep the grid', (tester) async {
    await open(tester, count: 8);
    expect(channels, isEmpty);
    expect(find.text('Model 1'), findsOneWidget);
  });
}
