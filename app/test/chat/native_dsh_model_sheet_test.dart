import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/ui/chat/model_search_index.dart';
import 'package:dsh_app/ui/chat/model_sheet.dart';
import 'package:dsh_app/ui/chat/native_model_list.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

ProviderGroup _group(String provider, {int count = 10, bool plain = false}) => ProviderGroup(provider, provider, [
  for (var i = 0; i < count; i++)
    ModelInfo(
      provider: provider,
      id: 'shared-$i',
      name: 'Model $i',
      description: plain ? null : (i == 7 ? 'Long context' : 'Standard'),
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
  final android = [operatingSystemProvider.overrideWithValue('android')];

  setUp(() {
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
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });
  });

  Future<void> open(
    WidgetTester tester, {
    bool confirm = false,
    bool readOnly = false,
    int count = 10,
    List<ProviderGroup>? groups,
    ModelSelection? current,
    bool plain = false,
    String os = 'android',
    ThemePack? pack,
  }) async {
    usePhoneView(tester);
    final resolvedGroups =
        groups ?? [_group('First', count: count, plain: plain), _group('Second', count: count, plain: plain)];
    final catalog = ModelCatalog(
      defaultSelection: current ?? const ModelSelection(provider: 'First', model: 'shared-0', reasoningEffort: 'high'),
      routableProviders: [for (final g in resolvedGroups) g.id],
      groups: resolvedGroups,
      failures: const [],
    );
    final harness = ChatHarness(catalog: catalog);
    await tester.pumpWidget(
      testApp(
        Theme(
          data: pack == null ? testTheme(Brightness.light) : buildDarkTheme(themePack: pack),
          child: Builder(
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
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue(os),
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

  testWidgets('long channel popup reveals the current provider and consumes outside taps', (tester) async {
    await open(
      tester,
      groups: [for (var i = 0; i < 22; i++) _group('Provider $i', count: 5, plain: true)],
      current: const ModelSelection(provider: 'Provider 16', model: 'shared-0'),
    );
    await tester.tap(find.text('Provider 16'));
    await pumpFrames(tester);
    final menu = find.byKey(const ValueKey('model-channel-menu'));
    final selected = find.descendant(of: menu, matching: find.text('Provider 16'));
    final rect = tester.getRect(menu);
    expect(rect.height, lessThanOrEqualTo(360));
    expect(rect.contains(tester.getCenter(selected)), isTrue);
    await pick(tester, 'shared-1');
    expect(picks, isEmpty);
    final field = find.byType(TextField);
    final outside = tester.getRect(field).centerLeft + const Offset(8, 0);
    expect(rect.contains(outside), isFalse);
    await tester.tapAt(outside);
    await pumpFrames(tester);
    expect(menu, findsNothing);
    expect(find.text('Provider 16'), findsOneWidget);
    expect(tester.testTextInput.isVisible, isFalse);
    expect(picks, isEmpty);
    await pick(tester, 'shared-1');
    expect(picks.single.provider, 'Provider 16');
  });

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

  testWidgets('terminal noir uses the model card surface and cut corners on search and provider', (tester) async {
    await open(tester, pack: ThemePack.terminalNoir);
    final search = tester.widget<DecoratedBox>(find.byKey(const ValueKey('model-search-control')));
    final provider = tester.widget<AnimatedContainer>(find.byKey(const ValueKey('model-channel-control')));
    for (final decoration in [search.decoration, provider.decoration]) {
      final surface = decoration as ShapeDecoration;
      expect(surface.shape, isA<BeveledRectangleBorder>());
      expect(surface.color!.toARGB32(), (renders.last['colors'] as Map)['surface']);
    }
    expect(tester.widget<TextField>(find.byType(TextField)).decoration!.filled, isFalse);
    await tester.enterText(find.byType(TextField), 'context');
    await pumpFrames(tester);
    await pick(tester, 'shared-7');
    expect(picks.single.model, 'shared-7');
    expect(find.byType(NativeModelList), findsNothing);
  });

  testWidgets('reselecting the active Android model dismisses without another write', (tester) async {
    await open(tester, count: 2);
    await pick(tester, 'shared-0');
    expect(picks, isEmpty);
    expect(find.byType(NativeModelList), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });

  testWidgets('a native model pick dismisses once even with a pending effort timer', (tester) async {
    await open(tester, count: 2);
    await tester.tap(find.text(appL10n.viewModelThinkingLow));
    await tester.pump();
    expect(picks.single.reasoningEffort, 'low');
    await pick(tester, 'shared-1');
    expect(picks.last.model, 'shared-1');
    expect(picks.last.reasoningEffort, 'low');
    expect(find.byType(NativeModelList), findsNothing);
    expect(find.text('open'), findsOneWidget);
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

  testWidgets('DSH remeasures all labels including a long odd last card and applies live pack changes', (tester) async {
    const pack = ThemePack(
      id: 'custom',
      name: 'Custom',
      palette: ThemePaletteSpec(
        dark: ThemeColorOverrides(cardFill: 0xff123456, hairline: 0xffabcdef, textTertiary: 0xff998877),
      ),
      typography: ThemeTypographySpec(uiFont: 'serif'),
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, cardRadius: 12),
    );
    const models = [
      AgentOption(id: 'a', label: 'One'),
      AgentOption(id: 'b', label: 'Two'),
      AgentOption(
        id: 'c',
        label: 'A very long custom model name priced separately by the channel for each million tokens',
      ),
    ];
    Future<void> show(ThemePack? active, List<int> visible, {Map<String, String> fonts = const {}}) async {
      await tester.pumpWidget(
        testApp(
          Theme(
            data: buildDarkTheme(themePack: active, loadedFonts: fonts),
            child: Scaffold(
              body: SizedBox(
                width: 320,
                child: NativeModelList(models: models, visible: visible, current: 'a', onPick: (_) {}),
              ),
            ),
          ),
          overrides: android,
        ),
      );
      await pumpFrames(tester);
    }

    await show(null, [0, 1, 2]);
    expect(renders.last['columns'], 1);
    final heights = renders.last['dshRowHeights'] as List;
    expect(heights, hasLength(3));
    expect(heights.last, greaterThan(heights.first as int));
    await show(pack, [0, 1, 2]);
    expect(renders.last['models'], isNull);
    final colors = renders.last['colors'] as Map;
    expect(colors['surface'], 0xff123456);
    expect(colors['muted'], 0xff998877);
    expect(colors['family'], 'serif');
    final style = colors['cardStyle'] as Map;
    expect(style['shape'], 'bevel');
    expect(style['radius'], 6);
    expect(style['stroke'], 0xffabcdef);
    await show(pack, [0, 1]);
    expect(renders.last['columns'], 2);
    expect(renders.last['dshRowHeights'], hasLength(1));
    await show(ThemePack.terminalNoir, [0, 1]);
    final terminal = renders.last['colors'] as Map;
    expect(terminal['family'], AppType.monoFamily);
    expect((terminal['cardStyle'] as Map)['shape'], 'bevel');
    expect((terminal['cardStyle'] as Map)['radius'], 5);
    const imported = ThemePack(
      id: 'user-test',
      name: 'Test',
      folderPath: '/private/themes/user-test',
      assetRevision: 7,
      typography: ThemeTypographySpec(uiFont: 'Demo.ttf'),
    );
    await show(imported, [0, 1], fonts: const {'Demo.ttf': 'dsh-theme-user-test-Demo.ttf'});
    expect((renders.last['colors'] as Map)['themeFont'], {'id': 'user-test', 'file': 'Demo.ttf', 'revision': 7});
    expect(renders.last.toString(), isNot(contains('/private')));
    await show(null, [0, 1]);
    expect(((renders.last['colors'] as Map)['cardStyle'] as Map)['shape'], 'squircle');
    expect(channels, hasLength(1));
  });

  testWidgets('five short names share three measured rows and search returns one full card', (tester) async {
    await open(tester, count: 5, plain: true);
    expect(renders.last['models'], hasLength(5));
    expect(renders.last['compact'], isTrue);
    expect(renders.last['columns'], 2);
    expect(
      renders.last.keys,
      unorderedEquals([
        'revision',
        'models',
        'current',
        'enabled',
        'textScale',
        'compact',
        'columns',
        'dshRowHeights',
        'colors',
      ]),
    );
    final rows = (renders.last['dshRowHeights'] as List).cast<int>();
    expect(rows, hasLength(3));
    expect(tester.getSize(find.byType(NativeModelList)).height, rows.reduce((a, b) => a + b) + 24);
    expect(((renders.last['colors'] as Map)['cardStyle'] as Map)['shape'], 'squircle');

    final full = renders.last['revision'] as int;
    await tester.enterText(find.byType(TextField), 'MODEL 4');
    await pumpFrames(tester);
    expect(renders.last['baseRevision'], full);
    expect(renders.last['visible'], [4]);
    expect(renders.last['compact'], isTrue);
    expect(renders.last['columns'], 2);
    expect(
      renders.last.keys,
      unorderedEquals([
        'revision',
        'baseRevision',
        'visible',
        'current',
        'enabled',
        'textScale',
        'compact',
        'columns',
        'dshRowHeights',
        'colors',
      ]),
    );
    final narrowed = renders.last['dshRowHeights'] as List;
    expect(tester.getSize(find.byType(NativeModelList)).height, narrowed.single);
    await pick(tester, 'shared-4');
    expect(picks.single.model, 'shared-4');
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

  testWidgets('native failure shows retry prompt, retains search, and never falls back to Flutter cards', (
    tester,
  ) async {
    await open(tester);
    final l10n = tester.element(find.byType(TextField)).l10n;
    fail = true;
    await tester.enterText(find.byType(TextField), 'model 7');
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsNothing);
    expect(find.text(l10n.viewModelLoadFailed), findsOneWidget);
    expect(find.byKey(const ValueKey('native-model-retry')), findsOneWidget);

    // Retry recreates the native view, resends the full catalog with the kept filter, and picks safely.
    fail = false;
    final rendersBefore = renders.length;
    await tester.tap(find.byKey(const ValueKey('native-model-retry')));
    await pumpFrames(tester);
    expect(channels, hasLength(2));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-model-retry')), findsNothing);
    expect(renders.length, greaterThan(rendersBefore));
    expect(renders.last['models'], hasLength(10));
    expect(renders.last['visible'], [7]);
    await pick(tester, 'shared-7');
    expect(picks.single.model, 'shared-7');
  });

  testWidgets('initial native timeout shows failure prompt and retries cleanly', (tester) async {
    final bus = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var hang = true;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final channel = MethodChannel("dsh/native/session_models/${args['id']}");
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        renders.add(call.arguments as Map);
        if (hang) await Future<void>.delayed(const Duration(seconds: 5));
        return null;
      });
      return channels.length;
    });
    await open(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    await tester.pump(const Duration(seconds: 4));
    await pumpFrames(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('native-model-retry')), findsOneWidget);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsNothing);

    hang = false;
    await tester.tap(find.byKey(const ValueKey('native-model-retry')));
    await pumpFrames(tester);
    expect(channels, hasLength(2));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-model-retry')), findsNothing);
    await pick(tester, 'shared-1');
    expect(picks.single.model, 'shared-1');
    // Drain the delayed first render future so the test binding stays clean.
    await tester.pump(const Duration(seconds: 2));
  });

  testWidgets('large system fonts stay on native list and pass textScale without overflow', (tester) async {
    tester.platformDispatcher.textScaleFactorTestValue = 2;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await open(tester);
    expect(channels, hasLength(1));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsNothing);
    expect(renders.last['textScale'], 2.0);
    expect(renders.last['compact'], isFalse);
    final rows = (renders.last['dshRowHeights'] as List).cast<int>();
    expect(rows.first, greaterThan(68));
    final height = tester.getSize(find.byType(NativeModelList)).height;
    expect(height, lessThanOrEqualTo(400));
    expect((height + 12) % (rows.first + 12), 0);
    expect(tester.takeException(), isNull);
    await pick(tester, 'shared-2');
    expect(picks.single.model, 'shared-2');
  });

  testWidgets('short catalogs use native list on Android', (tester) async {
    await open(tester, count: 2);
    expect(channels, hasLength(1));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsNothing);
    expect(renders.last['models'], hasLength(2));
    expect(renders.last['compact'], isFalse);
    expect(renders.last['columns'], 2);
    expect(tester.getSize(find.byType(NativeModelList)).height, (renders.last['dshRowHeights'] as List).single);
    await pick(tester, 'shared-1');
    expect(picks.single.model, 'shared-1');
  });

  testWidgets('duplicate IDs in a DSH group stay native with aligned search indices and first-entry selection', (
    tester,
  ) async {
    const dupGroup = ProviderGroup('First', 'First', [
      ModelInfo(provider: 'First', id: 'dup', name: 'Alpha First', description: 'Keep this'),
      ModelInfo(provider: 'First', id: 'dup', name: 'Alpha Second', description: 'Ignored duplicate'),
      ModelInfo(provider: 'First', id: 'other', name: 'Beta Unique', description: 'Second index'),
      ModelInfo(provider: 'Wrong', id: 'wrong', name: 'Wrong Provider', description: 'Skipped'),
      ModelInfo(provider: 'First', id: '   ', name: 'Blank ID', description: 'Skipped'),
    ]);
    await open(
      tester,
      groups: const [dupGroup],
      current: const ModelSelection(provider: 'First', model: 'dup'),
    );
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsNothing);
    final sent = renders.last['models'] as List;
    expect(sent.map((e) => (e as Map)['id']), ['dup', 'other']);
    expect((sent.first as Map)['label'], 'Alpha First');

    await tester.enterText(find.byType(TextField), 'beta');
    await pumpFrames(tester);
    expect(renders.last['visible'], [1]);
    await pick(tester, 'dup');
    expect(picks, isEmpty);
    await pick(tester, 'other');
    expect(picks.single.model, 'other');
  });

  testWidgets('non-Android keeps Flutter model card grid', (tester) async {
    await open(tester, count: 2, os: 'ios');
    expect(channels, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsOneWidget);
    expect(find.text('Model 1'), findsOneWidget);
  });

  testWidgets('a group with only malformed models shows empty state without Flutter grid fallback', (tester) async {
    const badGroup = ProviderGroup('First', 'First', [
      ModelInfo(provider: 'Other', id: 'x', name: 'Wrong provider'),
      ModelInfo(provider: 'First', id: '  ', name: 'Blank id'),
    ]);
    await open(tester, groups: const [badGroup], current: null);
    final l10n = tester.element(find.byType(TextField)).l10n;
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsNothing);
    expect(find.text(l10n.viewModelNone), findsOneWidget);
  });
}
