// 精简模式: only the community feature can be put away. Legacy names for
// removed features are ignored, and old startup modes fall back to work.

import 'dart:async';

import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/state/slim_mode_state.dart';
import 'package:dsh_app/ui/modes/mode_switch.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsSwitchTile;
import 'package:dsh_app/ui/settings/slim_mode_section.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

import '../support/test_fonts.dart';

Widget _app(Widget home) => ProviderScope(
  child: MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: withTestFonts(buildLightTheme()),
    locale: const Locale('zh', 'CN'),
    supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    home: home,
  ),
);

Future<ProviderContainer> _loaded() async {
  final container = ProviderContainer();
  addTearDown(container.dispose);
  container.read(slimModeProvider);
  await container.read(slimModeProvider.notifier).ready;
  return container;
}

class _DelayedStore extends InMemorySharedPreferencesStore {
  _DelayedStore() : super.withData({});

  final release = Completer<void>();
  bool first = true;

  @override
  Future<bool> setValue(String type, String key, Object value) async {
    if (first) {
      first = false;
      await release.future;
    }
    return super.setValue(type, key, value);
  }
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('rapid changes persist the latest choice even when the first write is slow', () async {
    final previous = SharedPreferencesStorePlatform.instance;
    final store = _DelayedStore();
    SharedPreferencesStorePlatform.instance = store;
    addTearDown(() {
      if (!store.release.isCompleted) store.release.complete();
      SharedPreferencesStorePlatform.instance = previous;
    });
    final container = await _loaded();
    final controller = container.read(slimModeProvider.notifier);
    const feature = SlimFeature.community;
    final initial = container.read(slimModeProvider).shows(feature);
    final first = controller.show(feature, !initial);
    await pumpEventQueue();
    expect(store.first, isFalse);
    final second = controller.show(feature, initial);
    await pumpEventQueue();
    expect(container.read(slimModeProvider).shows(feature), initial);
    store.release.complete();
    await Future.wait([first, second]);
    final saved = await store.getAll();
    final hidden = saved['flutter.${SlimModeController.key}'] as List;
    expect(hidden.contains(feature.name), !initial);
    if (SlimModeState.defaults.contains(feature)) {
      expect(saved['flutter.${SlimModeController.optInKey(feature)}'], initial);
    }
  });

  group('the choice', () {
    test('nothing is put away until the person says so', () async {
      final slim = (await _loaded()).read(slimModeProvider);
      expect(slim.loaded, isTrue);
      expect(slim.on, isFalse);
      expect(slim.modes, AppMode.values);
    });

    test('legacy removed names are ignored while community persists in order', () async {
      SharedPreferences.setMockInitialValues({
        SlimModeController.key: ['community', 'tavern', 'gone', 'pets', 'companion', 'workshop'],
      });
      final next = (await _loaded()).read(slimModeProvider);
      expect(next.hidden, {SlimFeature.community});
      expect(next.modes, [AppMode.work]);
    });

    test('one switch at a time leaves the rest as they are', () async {
      final container = await _loaded();
      final notifier = container.read(slimModeProvider.notifier);
      await notifier.show(SlimFeature.community, false);
      expect(container.read(slimModeProvider).hidden, {SlimFeature.community});
      await notifier.show(SlimFeature.community, true);
      expect(container.read(slimModeProvider).hidden, isEmpty);
    });
  });

  group('模式', () {
    testWidgets('a legacy removed startup mode opens work', (tester) async {
      SharedPreferences.setMockInitialValues({
        AppModeController.key: 'tavern',
        SlimModeController.key: ['community'],
      });
      await tester.pumpWidget(_app(const ModeLaunch(child: Text('工作首页'))));
      await tester.pumpAndSettle();
      expect(find.text('工作首页'), findsOneWidget);
      final container = ProviderScope.containerOf(tester.element(find.byType(ModeLaunch)));
      expect(container.read(appModeProvider).startup, AppMode.work);
    });

    testWidgets('the sheet lists only work and has no startup chooser', (tester) async {
      await tester.pumpWidget(
        _app(
          Scaffold(
            body: SingleChildScrollView(
              child: ModeSheet(current: AppMode.work, onOpen: (_) {}),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('mode-row-work')), findsOneWidget);
      expect(find.byKey(const ValueKey('mode-row-tavern')), findsNothing);
      expect(find.byKey(const ValueKey('mode-row-companion')), findsNothing);
      expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
    });
  });

  testWidgets('设置 › 界面: the community switch puts it away and brings it back', (tester) async {
    await tester.pumpWidget(_app(const Scaffold(body: SingleChildScrollView(child: SlimModeSection()))));
    final community = find.byKey(const ValueKey('slim-community'));
    expect(tester.widget<SettingsSwitchTile>(community).onChanged, isNull);
    await tester.pumpAndSettle();
    final container = ProviderScope.containerOf(tester.element(find.byType(SlimModeSection)));
    expect(find.text('精简模式'), findsOneWidget);
    expect(tester.widget<SettingsSwitchTile>(community).onChanged, isNotNull);
    expect(find.byKey(const ValueKey('slim-tavern')), findsNothing);
    expect(find.byKey(const ValueKey('slim-pets')), findsNothing);

    await tester.tap(community);
    await tester.pumpAndSettle();
    expect(container.read(slimModeProvider).hidden, {SlimFeature.community});
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getStringList(SlimModeController.key), ['community']);
    expect(prefs.getBool(SlimModeController.optInKey(SlimFeature.community)), isNull);

    await tester.tap(community);
    await tester.pumpAndSettle();
    expect(container.read(slimModeProvider).on, isFalse);
  });
}
