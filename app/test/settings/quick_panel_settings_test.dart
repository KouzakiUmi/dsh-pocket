// 设置 › 界面 › 左滑快捷入口: the switch, and the sheet that picks and orders
// the destinations. What's stored is the destinations' names, in order.
//
//   flutter test test/settings/quick_panel_settings_test.dart

import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/state/quick_panel_state.dart';
import 'package:dsh_app/state/slim_mode_state.dart';
import 'package:dsh_app/state/table_tint_state.dart';
import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_app/ui/settings/interface_page.dart';
import 'package:dsh_app/ui/settings/quick_panel_items_sheet.dart';
import 'package:dsh_app/ui/shell/sessions_drawer.dart' show DrawerDestination;
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/gestures.dart' show EagerGestureRecognizer;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

import '../engine_settings/support.dart' as engine;
import '../support/english_preview.dart';

const _swipeRow = ValueKey('quick-panel-swipe');
const _itemsRow = ValueKey('quick-panel-items');

Future<void> _pump(WidgetTester tester) => engine.pumpPage(
  tester,
  const InterfacePage(),
  overrides: engine.engineOverrides(DshClient.withCarrier(engine.FakeSettingsHost())),
  // Tall enough for the rows under 精简模式 to be built.
  height: 2200,
);

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(InterfacePage)));

Future<void> _settle(WidgetTester tester) async {
  for (var i = 0; i < 8; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<void> _openSheet(WidgetTester tester) async {
  // At 320 dp and 1.3× text the row is below what the list has built yet.
  final page = find.byWidgetPredicate((w) => w is Scrollable && w.axisDirection == AxisDirection.down);
  await tester.scrollUntilVisible(find.byKey(_itemsRow), 200, scrollable: page.first);
  await tester.ensureVisible(find.byKey(_itemsRow));
  await tester.pump();
  await tester.tap(find.byKey(_itemsRow));
  await _settle(tester);
  expect(find.byType(QuickPanelItemsSheet), findsOneWidget);
}

Finder _inSheet(Finder finder) => find.descendant(of: find.byType(QuickPanelItemsSheet), matching: finder);

Finder _sheetRow(DrawerDestination destination) => _inSheet(find.byKey(ValueKey(destination)));

/// The rows from top to bottom.
List<DrawerDestination> _rows(WidgetTester tester) {
  final rows = [...DrawerDestination.values]
    ..sort((a, b) => tester.getTopLeft(_sheetRow(a)).dy.compareTo(tester.getTopLeft(_sheetRow(b)).dy));
  return rows;
}

Future<List<String>?> _stored() async =>
    (await SharedPreferences.getInstance()).getStringList(QuickPanelController.itemsKey);

/// Lifts [destination] by its handle and drops it [rows] rows down (up when
/// negative), in small steps.
Future<void> _drag(WidgetTester tester, DrawerDestination destination, int rows) async {
  final handle = find.descendant(of: _sheetRow(destination), matching: find.byIcon(AppIcons.dragHandle));
  final finger = await tester.startGesture(tester.getCenter(handle));
  await tester.pump(const Duration(milliseconds: 100));
  final height = tester.getSize(_sheetRow(destination)).height;
  for (var i = 0; i < 12; i++) {
    await finger.moveBy(Offset(0, height * rows / 12));
    await tester.pump(const Duration(milliseconds: 16));
  }
  await tester.pump(const Duration(milliseconds: 300));
  await finger.up();
  await _settle(tester);
}

class _SlowFirstWrite extends InMemorySharedPreferencesStore {
  _SlowFirstWrite() : super.withData({});

  final release = Completer<void>();
  int writes = 0;

  @override
  Future<bool> setValue(String type, String key, Object value) async {
    if (++writes == 1) await release.future;
    return super.setValue(type, key, value);
  }
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('an install that never chose anything: on, 插件、本机引擎、设置, nothing stored', (tester) async {
    await _pump(tester);
    expect(
      tester.widget<Switch>(find.descendant(of: find.byKey(_swipeRow), matching: find.byType(Switch))).value,
      isTrue,
    );
    expect(find.descendant(of: find.byKey(_itemsRow), matching: find.text('插件、本机引擎、设置')), findsOneWidget);
    expect(await _stored(), isNull);
    expect((await SharedPreferences.getInstance()).getBool(QuickPanelController.swipeKey), isNull);
  });

  testWidgets('the switch turns the swipe off and on, and is remembered', (tester) async {
    await _pump(tester);
    await tester.tap(find.byKey(_swipeRow));
    await _settle(tester);
    expect(_container(tester).read(quickPanelProvider).swipe, isFalse);
    expect(_container(tester).read(quickPanelProvider).available, isFalse);
    expect((await SharedPreferences.getInstance()).getBool(QuickPanelController.swipeKey), isFalse);

    await tester.tap(find.byKey(_swipeRow));
    await _settle(tester);
    expect(_container(tester).read(quickPanelProvider).available, isTrue);
    expect((await SharedPreferences.getInstance()).getBool(QuickPanelController.swipeKey), isTrue);
  });

  testWidgets('Android interface settings isolate the quick panel sheet from all inline lists', (tester) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    const viewType = 'dsh/native/quick_panel_items';
    const pageType = 'dsh/native/settings_page';
    const homeType = 'ui_mode';
    const startupType = 'startup_mode';
    const tintType = 'table_tint';
    const slimType = 'slim_mode';
    final channels = <String, MethodChannel>{};
    final models = <String, Map>{};
    Future<void> send(String type, String method, Map<String, Object> args) async {
      final panel = type != viewType && type != pageType;
      final channel = channels[panel ? pageType : type]!;
      final handled = messenger.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall(method, {...args, if (panel) 'panel': type})),
        (_) {},
      );
      await _settle(tester);
      await handled;
    }

    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      expect(type, isIn([pageType, viewType]));
      final channel = channels[type] = MethodChannel('$type/${args['id']}');
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method != 'render') return null;
        final model = models[type] = request.arguments as Map;
        if (type == pageType) {
          for (final group in model['groups'] as List) {
            models[group['id'] as String] = (group['panel'] ?? group) as Map;
          }
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return 920 + (args['id'] as int);
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
    // Make all three modes available in both development and release builds.
    SharedPreferences.setMockInitialValues({
      SlimModeController.optInKey(SlimFeature.companion): true,
      SlimModeController.optInKey(SlimFeature.tavern): true,
    });
    final describe = engine.recordedDescribe();
    final conversation = (describe['namespaces'] as List).singleWhere((ns) => ns['ns'] == 'ui-conversation');
    final schema = conversation['schema'] as Map;
    final refs = schema['refs'] as Map;
    refs['10001'] = {
      'type': 'number',
      'meta': {'min': 1, 'max': 10, 'step': 1, 'default': 3},
    };
    refs[schema['uid'].toString()]['dict']['maxConcurrentFileUploads'] = 10001;
    final host = engine.FakeSettingsHost(describe: describe);
    await engine.pumpPage(
      tester,
      const InterfacePage(),
      overrides: [
        ...engine.engineOverrides(DshClient.withCarrier(host)),
        operatingSystemProvider.overrideWithValue('android'),
      ],
      height: 2200,
    );
    final control = tester.widget<AndroidView>(find.byType(AndroidView));
    expect(control.viewType, pageType);
    expect(control.gestureRecognizers?.single.type, EagerGestureRecognizer);
    expect(
      models.keys,
      containsAll([slimType, tintType, homeType, startupType, 'chat', 'feedback', 'web', 'start', 'quick']),
    );
    final pageEpoch = models[pageType]!['viewEpoch'] as int;
    Future<void> row(String id, Object value) =>
        send(pageType, 'row', {'viewEpoch': pageEpoch, 'id': id, 'value': value});
    final container = _container(tester);
    await row('quick-panel-swipe', false);
    expect(container.read(quickPanelProvider).swipe, isFalse);
    await row('quick-panel-swipe', true);
    expect(container.read(quickPanelProvider).swipe, isTrue);
    await row('ui-conversation:maxConcurrentFileUploads', '-1');
    await row('ui-chat:transcriptView', 100);
    expect(host.mutates(), isEmpty);
    await row('ui-conversation:maxConcurrentFileUploads', '5');
    expect(host.namespaces['ui-conversation']!.user['maxConcurrentFileUploads'], 5);
    await row('ui-conversation:maxConcurrentFileUploads', {'reset': true});
    expect(host.namespaces['ui-conversation']!.user.containsKey('maxConcurrentFileUploads'), isFalse);
    await row('ui-conversation:busyEnter', 1);
    expect(host.namespaces['ui-conversation']!.user['busyEnter'], 'steer');
    final startupEpoch = models[startupType]!['viewEpoch'] as int;
    final selectTavern = {'viewEpoch': startupEpoch, 'seq': 1, 'id': 'tavern'};
    await row('quick-panel-items', true);
    expect(_inSheet(find.byType(AndroidView)), findsOneWidget);
    expect(_inSheet(find.byType(ReorderableListView)), findsNothing);
    expect(channels.keys, containsAll([pageType, viewType]));
    final slimBefore = container.read(slimModeProvider).hidden;
    final epoch = models[slimType]!['viewEpoch'] as int;
    final homeEpoch = models[homeType]!['viewEpoch'] as int;
    final openWeb = {'viewEpoch': homeEpoch, 'seq': 1, 'id': 'web'};
    final tintEpoch = models[tintType]!['viewEpoch'] as int;
    final fill = {'viewEpoch': tintEpoch, 'seq': 1, 'id': 'fill'};
    final hideCommunity = {'viewEpoch': epoch, 'seq': 1, 'id': 'community', 'shown': false};
    await send(startupType, 'select', selectTavern);
    expect(container.read(appModeProvider).startup, AppMode.work);
    await send(homeType, 'select', openWeb);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    await send(tintType, 'select', fill);
    expect(container.read(tableTintProvider), TableTint.follow);
    await send(slimType, 'toggle', hideCommunity);
    expect(container.read(slimModeProvider).hidden, slimBefore);

    await send(viewType, 'toggle', {'viewEpoch': 1, 'seq': 1, 'id': 'engine', 'checked': false});
    await tester.binding.handlePopRoute();
    await _settle(tester);
    expect(await _stored(), ['plugins', 'settings']);
    final items = (models['quick']!['rows'] as List).singleWhere((row) => row['id'] == 'quick-panel-items');
    expect(items['detail'], '插件、设置');
    await row('quick-panel-items', true);
    expect(find.byType(QuickPanelItemsSheet), findsNothing);
    // All inline lists reject late actions and restart their own sequences.
    expect(models[homeType]!['viewEpoch'], homeEpoch + 1);
    expect(models[tintType]!['viewEpoch'], tintEpoch + 1);
    expect(models[slimType]!['viewEpoch'], epoch + 1);
    await send(startupType, 'select', selectTavern);
    expect(container.read(appModeProvider).startup, AppMode.work);
    await send(homeType, 'select', openWeb);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    await send(tintType, 'select', fill);
    expect(container.read(tableTintProvider), TableTint.follow);
    await send(slimType, 'toggle', hideCommunity);
    await send(viewType, 'toggle', {'viewEpoch': 1, 'seq': 2, 'id': 'engine', 'checked': true});
    expect(container.read(slimModeProvider).hidden, slimBefore);
    await send(tintType, 'select', {...fill, 'viewEpoch': tintEpoch + 1});
    expect(models[tintType]!['selected'], 'fill');
    expect(models[slimType]!['revision'], 0);
    await send(slimType, 'toggle', {...hideCommunity, 'viewEpoch': epoch + 1});
    expect(container.read(slimModeProvider).hidden, {...slimBefore, SlimFeature.community});
    expect(container.read(tableTintProvider), TableTint.fill);
    expect((await SharedPreferences.getInstance()).getString(TableTintController.key), 'fill');
    expect(await _stored(), ['plugins', 'settings']);

    // Selecting the launch mode does not switch homes or open the tavern now.
    final live = models[startupType]!['viewEpoch'] as int;
    expect(live, startupEpoch + 1);
    await send(startupType, 'select', {...selectTavern, 'viewEpoch': live});
    expect(container.read(appModeProvider).startup, AppMode.tavern);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(find.byType(InterfacePage), findsOneWidget);
    await send(slimType, 'toggle', {'viewEpoch': epoch + 1, 'seq': 2, 'id': 'tavern', 'shown': false});
    expect(models[startupType]!['reselectWork'], isTrue);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString(AppModeController.key), 'tavern');
    await send(startupType, 'select', {'viewEpoch': live, 'seq': 2, 'id': 'work'});
    expect(prefs.getString(AppModeController.key), 'tavern');
    await send(startupType, 'select', {'viewEpoch': live + 1, 'seq': 1, 'id': 'work'});
    expect(prefs.getString(AppModeController.key), 'work');
    expect(models[startupType]!['reselectWork'], isFalse);
  });

  testWidgets('the sheet: what shows first, in order, then the rest', (tester) async {
    await _pump(tester);
    await _openSheet(tester);
    expect(_rows(tester), [
      DrawerDestination.plugins,
      DrawerDestination.engine,
      DrawerDestination.settings,
      DrawerDestination.web,
      DrawerDestination.remote,
      DrawerDestination.settingsSearch,
      DrawerDestination.features,
    ]);
  });

  testWidgets('ticking adds, unticking removes; only names go into storage', (tester) async {
    await _pump(tester);
    await _openSheet(tester);

    await tester.tap(_sheetRow(DrawerDestination.remote));
    await _settle(tester);
    expect(await _stored(), ['plugins', 'engine', 'settings', 'remote']);

    await tester.tap(_sheetRow(DrawerDestination.engine));
    await _settle(tester);
    expect(await _stored(), ['plugins', 'settings', 'remote']);
    expect(_container(tester).read(quickPanelProvider).items, [
      DrawerDestination.plugins,
      DrawerDestination.settings,
      DrawerDestination.remote,
    ]);

    // Unticked, a row stays where it is until the sheet is opened again.
    expect(_rows(tester).take(2), [DrawerDestination.plugins, DrawerDestination.engine]);
    await tester.tap(_sheetRow(DrawerDestination.engine));
    await _settle(tester);
    expect(await _stored(), ['plugins', 'engine', 'settings', 'remote']);

    await tester.binding.handlePopRoute();
    await _settle(tester);
    expect(find.descendant(of: find.byKey(_itemsRow), matching: find.text('插件、本机引擎、设置、远程主机')), findsOneWidget);
  });

  testWidgets('the handle reorders; what is ticked is stored in the rows\' order', (tester) async {
    await _pump(tester);
    await _openSheet(tester);

    await _drag(tester, DrawerDestination.settings, -2);
    expect(_rows(tester).take(3), [DrawerDestination.settings, DrawerDestination.plugins, DrawerDestination.engine]);
    expect(await _stored(), ['settings', 'plugins', 'engine']);

    // An unticked row moved up, then ticked, takes the place it was put in.
    await _drag(tester, DrawerDestination.features, -5);
    expect(_rows(tester).take(3), [DrawerDestination.settings, DrawerDestination.features, DrawerDestination.plugins]);
    expect(await _stored(), ['settings', 'plugins', 'engine']);
    await tester.tap(_sheetRow(DrawerDestination.features));
    await _settle(tester);
    expect(await _stored(), ['settings', 'features', 'plugins', 'engine']);
    expect(_container(tester).read(quickPanelProvider).items.first, DrawerDestination.settings);
  });

  testWidgets('nothing ticked: the row says so and there is no panel; ticking brings it back', (tester) async {
    await _pump(tester);
    await _openSheet(tester);
    for (final d in [DrawerDestination.plugins, DrawerDestination.engine, DrawerDestination.settings]) {
      await tester.tap(_sheetRow(d));
      await _settle(tester);
    }
    expect(await _stored(), isEmpty);
    expect(_container(tester).read(quickPanelProvider).available, isFalse);

    await tester.binding.handlePopRoute();
    await _settle(tester);
    expect(find.descendant(of: find.byKey(_itemsRow), matching: find.text('没有选择，左滑不会打开')), findsOneWidget);

    await _openSheet(tester);
    await tester.tap(_sheetRow(DrawerDestination.web));
    await _settle(tester);
    expect(await _stored(), ['web']);
    expect(_container(tester).read(quickPanelProvider).available, isTrue);
  });

  for (final english in [false, true]) {
    testWidgets('320 dp at 1.3× text fits (${english ? 'en' : 'zh'})', (tester) async {
      if (english) useEnglish();
      tester.platformDispatcher.textScaleFactorTestValue = 1.3;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await tester.pumpWidget(const SizedBox());
      await _pump(tester);
      tester.view.physicalSize = const Size(320 * 2, 1800 * 2);
      await tester.pump();
      expect(tester.takeException(), isNull);
      await _openSheet(tester);
      expect(tester.takeException(), isNull);
    });
  }

  group('stored', () {
    ProviderContainer container() {
      final container = ProviderContainer();
      addTearDown(container.dispose);
      return container;
    }

    Future<QuickPanelPrefs> load(ProviderContainer container) async {
      container.read(quickPanelProvider);
      await pumpEventQueue();
      return container.read(quickPanelProvider);
    }

    test('a slow first write cannot overwrite a later reorder after reopening', () async {
      final previous = SharedPreferencesStorePlatform.instance;
      final store = _SlowFirstWrite();
      SharedPreferencesStorePlatform.instance = store;
      addTearDown(() {
        if (!store.release.isCompleted) store.release.complete();
        SharedPreferencesStorePlatform.instance = previous;
      });
      final c = container();
      await load(c);
      final controller = c.read(quickPanelProvider.notifier);
      final first = controller.setItems([DrawerDestination.web, DrawerDestination.engine]);
      await pumpEventQueue();
      final second = controller.setItems([DrawerDestination.engine, DrawerDestination.web]);
      await pumpEventQueue();
      expect(c.read(quickPanelProvider).items, [DrawerDestination.engine, DrawerDestination.web]);
      store.release.complete();
      await Future.wait([first, second]);
      expect((await store.getAll())['flutter.${QuickPanelController.itemsKey}'], ['engine', 'web']);
    });

    test('nothing yet: the defaults', () async {
      final prefs = await load(container());
      expect(prefs.swipe, isTrue);
      expect(prefs.items, QuickPanelPrefs.defaultItems);
    });

    test('an id nothing answers to is dropped, a repeat too, the order kept', () async {
      SharedPreferences.setMockInitialValues({
        QuickPanelController.itemsKey: ['features', 'gone', 'web', 'features', ''],
      });
      expect((await load(container())).items, [DrawerDestination.features, DrawerDestination.web]);
    });

    test('nothing left is nothing, not the defaults: the person chose those', () async {
      SharedPreferences.setMockInitialValues({QuickPanelController.itemsKey: <String>[]});
      final prefs = await load(container());
      expect(prefs.items, isEmpty);
      expect(prefs.available, isFalse);
    });

    test('a change made while the stored values load is not undone by them', () async {
      SharedPreferences.setMockInitialValues({
        QuickPanelController.swipeKey: true,
        QuickPanelController.itemsKey: ['web'],
      });
      final c = container();
      c.read(quickPanelProvider);
      await c.read(quickPanelProvider.notifier).setSwipe(false);
      expect(c.read(quickPanelProvider).swipe, isFalse);
      expect(c.read(quickPanelProvider).items, [DrawerDestination.web]);
    });
  });

  test('every destination has a stable id and they stay what storage holds', () {
    expect(DrawerDestination.values.map((d) => d.name), [
      'web',
      'remote',
      'plugins',
      'engine',
      'settings',
      'settingsSearch',
      'features',
    ]);
  });
}
