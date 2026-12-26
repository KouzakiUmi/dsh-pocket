// Switching 设置 → 语言 in the running app: everything on screen follows at
// once, also text read through appL10n (no BuildContext dependency), and the
// choice is stored for the next launch and for the native side.

import 'dart:async';

import 'package:dsh_app/app.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/appearance_state.dart';
import 'package:dsh_app/state/locale_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/common/list_page_row.dart';
import 'package:dsh_app/ui/settings/language_tile.dart';
import 'package:dsh_app/ui/settings/native_language.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../shell/golden_harness.dart' show FakeSettings;

class _NoWallpaper extends DynamicColorChannel {
  const _NoWallpaper();

  @override
  Future<Color?> wallpaperAccent() async => null;
}

/// Reads appL10n in build: nothing tells it the language changed.
class _Plain extends StatelessWidget {
  const _Plain();

  @override
  Widget build(BuildContext context) => Text('plain ${appL10n.commonCancel}');
}

class _Page extends StatelessWidget {
  const _Page();

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Column(children: [Text('ctx ${context.l10n.commonCancel}'), const _Plain(), const LanguageSettingsTile()]),
  );
}

void main() {
  tearDown(() {
    AppLanguageController.initial = AppLanguage.zh;
    AppLocale.use(AppLocale.zhCN);
  });

  Future<ProviderContainer> pump(WidgetTester tester) async {
    final container = ProviderContainer(
      overrides: [
        settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
        dynamicColorChannelProvider.overrideWithValue(const _NoWallpaper()),
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const DshApp(home: _Page()),
      ),
    );
    await tester.pumpAndSettle();
    return container;
  }

  Future<void> choose(WidgetTester tester, AppLanguage language) async {
    await tester.tap(find.byKey(const ValueKey('settings-language')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(ValueKey('language-option-${language.name}')));
    await tester.pumpAndSettle();
  }

  testWidgets('English takes over the whole screen at once and is stored', (tester) async {
    SharedPreferences.setMockInitialValues({});
    await pump(tester);
    expect(find.text('ctx 取消'), findsOneWidget);
    expect(find.text('plain 取消'), findsOneWidget);

    await choose(tester, AppLanguage.en);
    expect(find.text('ctx Cancel'), findsOneWidget);
    expect(find.text('plain Cancel'), findsOneWidget);
    expect(find.text('Language'), findsOneWidget);
    expect(AppLocale.current, AppLocale.en);
    expect(Localizations.localeOf(tester.element(find.byType(_Page))), AppLocale.en);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString(AppLanguageController.prefsKey), 'en');

    await choose(tester, AppLanguage.zh);
    expect(find.text('plain 取消'), findsOneWidget);
    expect(AppLocale.current, AppLocale.zhCN);
  });

  testWidgets('switching to Japanese pins ja_JP glyphs and avoids falling back to Chinese', (tester) async {
    SharedPreferences.setMockInitialValues({});
    await pump(tester);

    await choose(tester, AppLanguage.ja);
    expect(AppLocale.current, AppLocale.ja);
    expect(find.text('日本語'), findsOneWidget);
    expect(find.text('plain 取消'), findsNothing);
    final theme = Theme.of(tester.element(find.byType(_Page)));
    expect(theme.textTheme.bodyMedium?.locale, const Locale('ja', 'JP'));
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString(AppLanguageController.prefsKey), 'ja');
  });

  testWidgets('a stored choice is there from the first frame', (tester) async {
    SharedPreferences.setMockInitialValues({AppLanguageController.prefsKey: 'en'});
    await AppLanguageController.load();
    expect(AppLanguageController.initial, AppLanguage.en);
    await pump(tester);
    expect(find.text('ctx Cancel'), findsOneWidget);
  });

  group('Android native LanguageSettingsTile', () {
    Future<void> emit(WidgetTester tester, MethodChannel channel, MethodCall call) async {
      await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(call),
        (_) {},
      );
      await tester.pump();
    }

    Future<ProviderContainer> pumpAndroid(
      WidgetTester tester, {
      Size size = const Size(390, 844),
      double scale = 1.0,
      _CountingLanguageController? languageController,
    }) async {
      tester.view.devicePixelRatio = 2;
      tester.view.physicalSize = size * 2;
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      addTearDown(tester.view.reset);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      final container = ProviderContainer(
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
          dynamicColorChannelProvider.overrideWithValue(const _NoWallpaper()),
          if (languageController != null) appLanguageProvider.overrideWith(() => languageController),
        ],
      );
      addTearDown(container.dispose);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const DshApp(home: _Page()),
        ),
      );
      await tester.pumpAndSettle();
      return container;
    }

    testWidgets('uses AndroidView with all 7 options, single write on rapid taps, and closes sheet', (tester) async {
      SharedPreferences.setMockInitialValues({});
      final controller = _CountingLanguageController();
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        expect((call.arguments as Map)['viewType'], nativeLanguageViewType);
        final channel = MethodChannel('$nativeLanguageViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') {
            renders.add((request.arguments as Map).cast<Object?, Object?>());
          }
          return null;
        });
        return 301;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      final container = await pumpAndroid(
        tester,
        size: const Size(320, 640),
        scale: 2.0,
        languageController: controller,
      );
      await tester.tap(find.byKey(const ValueKey('settings-language')));
      await tester.pumpAndSettle();

      expect(find.byType(AndroidView), findsOneWidget);
      expect(find.byType(ListPageRow), findsNothing);
      final model = renders.last;
      expect(model['selectedId'], 'zh');
      final options = (model['options'] as List).cast<Map<Object?, Object?>>();
      expect(options.map((o) => o['id']).toList(), AppLanguage.values.map((l) => l.name).toList());
      expect(
        const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)),
        model,
      );

      // Height callback updates host box safely for dynamic font scaling.
      await emit(tester, channels.single, const MethodCall('height', 520.0));
      final box = tester.widget<SizedBox>(
        find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
      );
      expect(box.height, 520.0);

      // Two rapid taps emit only one write and close the sheet route once.
      await emit(tester, channels.single, const MethodCall('select', {'viewEpoch': 1, 'language': 'en'}));
      await emit(tester, channels.single, const MethodCall('select', {'viewEpoch': 1, 'language': 'ja'}));
      await tester.pumpAndSettle();

      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(_Page), findsOneWidget);
      expect(controller.writes, [AppLanguage.en]);
      expect(container.read(appLanguageProvider), AppLanguage.en);
      final prefs = await SharedPreferences.getInstance();
      expect(prefs.getString(AppLanguageController.prefsKey), 'en');
    });

    testWidgets('render failure shows retry without Flutter list fallback and rejects stale view callbacks', (
      tester,
    ) async {
      SharedPreferences.setMockInitialValues({});
      final controller = _CountingLanguageController();
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      var failRender = true;
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeLanguageViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') {
            renders.add((request.arguments as Map).cast<Object?, Object?>());
            if (failRender) throw PlatformException(code: 'render_failed');
          }
          return null;
        });
        return 310 + channels.length;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await pumpAndroid(tester, languageController: controller);
      await tester.tap(find.byKey(const ValueKey('settings-language')));
      await tester.pumpAndSettle();

      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(ListPageRow), findsNothing);
      expect(find.byKey(nativeLanguageErrorKey), findsOneWidget);
      expect(find.byKey(nativeLanguageRetryKey), findsOneWidget);

      // Retired channel callback must do nothing.
      await emit(tester, channels.first, const MethodCall('select', {'viewEpoch': 1, 'language': 'ja'}));
      expect(controller.writes, isEmpty);

      // Retry creates a fresh view with viewEpoch=2.
      failRender = false;
      await tester.tap(find.byKey(nativeLanguageRetryKey));
      await tester.pumpAndSettle();
      expect(channels, hasLength(2));
      expect(renders.last['viewEpoch'], 2);
      expect(find.byType(AndroidView), findsOneWidget);

      // Stale epoch on the retried channel is ignored.
      await emit(tester, channels.last, const MethodCall('select', {'viewEpoch': 1, 'language': 'ko'}));
      expect(controller.writes, isEmpty);
      expect(find.byType(AndroidView), findsOneWidget);

      // Matching epoch applies selection and closes sheet.
      await emit(tester, channels.last, const MethodCall('select', {'viewEpoch': 2, 'language': 'ko'}));
      await tester.pumpAndSettle();
      expect(controller.writes, [AppLanguage.ko]);
      expect(find.byType(AndroidView), findsNothing);
    });

    testWidgets('creation timeout shows retry without fallback and late select on covered sheet never pops top route', (
      tester,
    ) async {
      SharedPreferences.setMockInitialValues({});
      final controller = _CountingLanguageController();
      final messenger = tester.binding.defaultBinaryMessenger;
      final pending = Completer<int>();
      final channels = <MethodChannel>[];
      final epochs = <int>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeLanguageViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') epochs.add((request.arguments as Map)['viewEpoch'] as int);
          return null;
        });
        return channels.length == 1 ? pending.future : 322;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await pumpAndroid(tester, languageController: controller);
      await tester.tap(find.byKey(const ValueKey('settings-language')));
      await tester.pump();
      await tester.pump(const Duration(seconds: 5));
      await tester.pump();
      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(ListPageRow), findsNothing);
      expect(find.byKey(nativeLanguageRetryKey), findsOneWidget);

      pending.complete(321);
      await tester.pump();
      expect(find.byType(AndroidView), findsNothing);

      await tester.tap(find.byKey(nativeLanguageRetryKey));
      await tester.pumpAndSettle();
      expect(find.byType(AndroidView), findsOneWidget);

      // Push a covering route over the sheet: a late select must not pop it.
      final navigator = Navigator.of(tester.element(find.byType(_Page)));
      unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
      await tester.pumpAndSettle();
      expect(find.text('覆盖页面'), findsOneWidget);

      await emit(tester, channels.last, const MethodCall('select', {'viewEpoch': 2, 'language': 'es'}));
      await tester.pumpAndSettle();
      expect(find.text('覆盖页面'), findsOneWidget);
      expect(controller.writes, isEmpty);

      // Returning re-arms the native rows with a new epoch; the next choice wins once.
      navigator.pop();
      await tester.pumpAndSettle();
      expect(epochs.last, 3);
      await emit(tester, channels.last, const MethodCall('select', {'viewEpoch': 3, 'language': 'ja'}));
      await tester.pumpAndSettle();
      expect(controller.writes, [AppLanguage.ja]);
      expect(find.byType(AndroidView), findsNothing);
    });
  });
}

class _CountingLanguageController extends AppLanguageController {
  final writes = <AppLanguage>[];

  @override
  Future<void> set(AppLanguage language) async {
    writes.add(language);
    await super.set(language);
  }
}
