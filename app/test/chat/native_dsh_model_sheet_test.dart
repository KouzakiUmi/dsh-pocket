import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/ui/chat/model_search_index.dart';
import 'package:dsh_app/ui/chat/model_sheet.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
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
  setUp(() => picks = []);

  Future<void> open(
    WidgetTester tester, {
    bool confirm = false,
    bool readOnly = false,
    int count = 10,
    List<ProviderGroup>? groups,
    ModelSelection? current,
    bool plain = false,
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
          operatingSystemProvider.overrideWithValue('ios'),
          ...harness.overrides,
          if (readOnly) modelListViewProvider.overrideWithValue(ReadListView(value: catalog, readOnly: true)),
        ],
      ),
    );
    await pumpFrames(tester);
    await tester.tap(find.text('open'));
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
    final field = find.byType(TextField);
    final outside = tester.getRect(field).centerLeft + const Offset(8, 0);
    expect(rect.contains(outside), isFalse);
    await tester.tapAt(outside);
    await pumpFrames(tester);
    expect(menu, findsNothing);
    expect(find.text('Provider 16'), findsOneWidget);
    expect(tester.testTextInput.isVisible, isFalse);
    expect(picks, isEmpty);
    await tester.tap(find.text('Model 1'));
    await pumpFrames(tester);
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
      expect(surface.color, (search.decoration as ShapeDecoration).color);
    }
    expect(tester.widget<TextField>(find.byType(TextField)).decoration!.filled, isFalse);
    await tester.enterText(find.byType(TextField), 'context');
    await pumpFrames(tester);
    await tester.tap(find.text('Model 7'));
    await pumpFrames(tester);
    expect(picks.single.model, 'shared-7');
  });

  testWidgets('identical IDs stay scoped to the visible provider and saving remains explicit', (tester) async {
    await open(tester, confirm: true);
    await tester.tap(find.text('First'));
    await pumpFrames(tester);
    await tester.tap(find.text('Second'));
    await pumpFrames(tester);
    await tester.tap(find.text('Model 0'));
    await pumpFrames(tester);
    expect(picks, isEmpty);
    final save = find.text(tester.element(find.byType(TextField)).l10n.commonSave);
    await tester.ensureVisible(save);
    await tester.tap(save);
    await pumpFrames(tester);
    expect(picks.single.provider, 'Second');
    expect(picks.single.model, 'shared-0');
  });

  testWidgets('cached read-only catalog cannot select a model', (tester) async {
    await open(tester, readOnly: true);
    expect(tester.widget<ModelCardGrid<ModelInfo>>(find.byType(ModelCardGrid<ModelInfo>)).onPick, isNull);
    expect(picks, isEmpty);
  });
  testWidgets('iOS displays the model card grid', (tester) async {
    await open(tester, count: 2);
    expect(find.byType(ModelCardGrid<ModelInfo>), findsOneWidget);
    expect(find.text('Model 1'), findsOneWidget);
  });
}
