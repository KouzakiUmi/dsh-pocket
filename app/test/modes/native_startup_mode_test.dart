import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/personal_build.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/state/slim_mode_state.dart';
import 'package:dsh_app/ui/modes/mode_switch.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _viewType = 'dsh/native/startup_mode';
const _errorKey = ValueKey('native-startup-mode-error');
const _retryKey = ValueKey('native-startup-mode-retry');

class _LoadingAppMode extends AppModeController {
  final calls = <AppMode>[];

  @override
  AppModeState build() => const AppModeState();

  @override
  Future<void> setStartup(AppMode mode) async {
    calls.add(mode);
  }
}

class _NativeStartup {
  _NativeStartup(this.messenger) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final arguments = call.arguments as Map;
      expect(arguments['viewType'], _viewType);
      final channel = MethodChannel('$_viewType/${arguments['id']}');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          renders.add((request.arguments as Map).cast<Object?, Object?>());
          if (failRender) throw PlatformException(code: 'render_failed');
        }
        return null;
      });
      return 1210 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];
  bool failRender = false;

  Future<void> send(int epoch, int seq, String id, {MethodChannel? channel}) {
    final target = channel ?? channels.last;
    return messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall('select', {'viewEpoch': epoch, 'seq': seq, 'id': id})),
      (_) {},
    );
  }

  Future<void> emit(WidgetTester tester, int epoch, int seq, String id, {MethodChannel? channel}) async {
    await send(epoch, seq, id, channel: channel);
    await tester.pump();
  }

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

Map<String, Object> _allModesPrefs([Map<String, Object> extra = const {}]) => {
  SlimModeController.optInKey(SlimFeature.companion): true,
  SlimModeController.optInKey(SlimFeature.tavern): true,
  ...extra,
};

Future<(ProviderContainer, List<AppMode>)> _pump(
  WidgetTester tester, {
  String platform = 'android',
  Map<String, Object> prefs = const {},
  AppModeController? modeController,
}) async {
  SharedPreferences.setMockInitialValues(prefs);
  final opened = <AppMode>[];
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        operatingSystemProvider.overrideWithValue(platform),
        if (modeController != null) appModeProvider.overrideWith(() => modeController),
      ],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: Scaffold(
          body: ModeSheet(current: AppMode.work, onOpen: opened.add),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(ModeSheet)), listen: false);
  expect(container.read(slimModeProvider).loaded, isTrue);
  if (modeController is! _LoadingAppMode && find.byKey(const ValueKey('mode-startup')).evaluate().isNotEmpty) {
    expect(container.read(appModeProvider).loaded, isTrue);
  }
  return (container, opened);
}

List<Map<Object?, Object?>> _rows(Map<Object?, Object?> model) => (model['rows'] as List).cast<Map<Object?, Object?>>();

Future<String?> _stored() async => (await SharedPreferences.getInstance()).getString(AppModeController.key);

void main() {
  testWidgets('loading disables native startup mode selection without saving or navigating', (tester) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final controller = _LoadingAppMode();
    final (_, opened) = await _pump(tester, prefs: _allModesPrefs(), modeController: controller);
    expect(native.renders.last['loaded'], isFalse);
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 1, 1, 'companion');
    expect(controller.calls, isEmpty);
    expect(opened, isEmpty);
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);
  });

  testWidgets('model round-trips, resizes, ignores current tap and saves continuous selections without navigating', (
    tester,
  ) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final (container, opened) = await _pump(tester, prefs: _allModesPrefs());
    final context = tester.element(find.byType(ModeSheet));
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final (:track, :thumb) = SegmentedPill.fills(Theme.of(context));

    final model = native.renders.last;
    expect(model, {
      'viewEpoch': 1,
      'revision': 0,
      'loaded': true,
      'selected': 'work',
      'reselectWork': false,
      'title': l10n.modeStartup,
      'rows': [
        {'id': 'work', 'title': appModeShortLabel(l10n, AppMode.work)},
        {'id': 'companion', 'title': appModeShortLabel(l10n, AppMode.companion)},
        {'id': 'tavern', 'title': appModeShortLabel(l10n, AppMode.tavern)},
      ],
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
      'track': track.toARGB32(),
      'thumb': thumb.toARGB32(),
    });
    expect(const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)), model);

    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      native.channels.single.name,
      native.channels.single.codec.encodeMethodCall(const MethodCall('height', 72.0)),
      (_) {},
    );
    await tester.pump();
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 72.0);

    // Tapping the current option (reselectWork=false) is a no-op and does not consume seq 1.
    await native.emit(tester, 1, 1, 'work');
    await native.emit(tester, 1, 1, 'missing');
    await native.emit(tester, 1, 2, 'companion');
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    await Future.wait([native.send(1, 1, 'companion'), native.send(1, 2, 'tavern'), native.send(1, 3, 'work')]);
    await tester.pumpAndSettle();
    expect(native.renders.last['revision'], 3);
    expect(native.renders.last['selected'], 'work');
    expect(container.read(appModeProvider).startup, AppMode.work);
    expect(await _stored(), 'work');
    expect(opened, isEmpty);
  });

  testWidgets('hidden startup mode keeps stored value and allows explicit work reselection', (tester) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final (container, opened) = await _pump(
      tester,
      prefs: {
        SlimModeController.optInKey(SlimFeature.companion): true,
        SlimModeController.optInKey(SlimFeature.tavern): false,
        SlimModeController.key: [SlimFeature.tavern.name],
        AppModeController.key: AppMode.tavern.name,
      },
    );
    expect(native.renders.last['selected'], 'work');
    expect(native.renders.last['reselectWork'], isTrue);
    expect(_rows(native.renders.last).map((r) => r['id']), ['work', 'companion']);
    expect(container.read(appModeProvider).startup, AppMode.tavern);

    final epoch = native.renders.last['viewEpoch'] as int;
    // Hidden mode action is rejected without consuming seq 1.
    await native.emit(tester, epoch, 1, 'tavern');
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), AppMode.tavern.name);

    // Explicit reselection of placeholder work persists work without navigating.
    await native.emit(tester, epoch, 1, 'work');
    await tester.pumpAndSettle();
    expect(native.renders.last['revision'], 1);
    expect(native.renders.last['reselectWork'], isFalse);
    expect(container.read(appModeProvider).startup, AppMode.work);
    expect(await _stored(), AppMode.work.name);
    expect(opened, isEmpty);
  });

  testWidgets('dynamic slim-mode hiding bumps viewEpoch and drops stale actions', (tester) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final (container, opened) = await _pump(tester, prefs: _allModesPrefs());
    expect(native.renders.last['viewEpoch'], 1);
    expect(_rows(native.renders.last).map((r) => r['id']), ['work', 'companion', 'tavern']);

    await container.read(slimModeProvider.notifier).show(SlimFeature.companion, false);
    // The old view can still send its last tap before the next frame.
    await native.send(1, 1, 'companion');
    expect(container.read(appModeProvider).startup, AppMode.work);
    expect(await _stored(), isNull);
    await tester.pumpAndSettle();
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    expect(_rows(native.renders.last).map((r) => r['id']), ['work', 'tavern']);

    await native.emit(tester, 1, 1, 'companion');
    await native.emit(tester, 2, 1, 'companion');
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    await native.emit(tester, 2, 1, 'tavern');
    await tester.pumpAndSettle();
    expect(native.renders.last['revision'], 1);
    expect(container.read(appModeProvider).startup, AppMode.tavern);
    expect(await _stored(), AppMode.tavern.name);
    expect(opened, isEmpty);

    final retired = native.channels.last;
    await container.read(slimModeProvider.notifier).show(SlimFeature.tavern, false);
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
    await container.read(slimModeProvider.notifier).show(SlimFeature.tavern, true);
    await tester.pumpAndSettle();
    expect(native.renders.last['selected'], 'tavern');
    expect(native.renders.last['reselectWork'], isFalse);
    final epoch = native.renders.last['viewEpoch'] as int;
    await native.emit(tester, epoch, 1, 'work', channel: retired);
    expect(await _stored(), AppMode.tavern.name);
  });

  testWidgets('retry and route coverage isolate stale actions and bump viewEpoch', (tester) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    final (container, opened) = await _pump(tester, prefs: _allModesPrefs());
    expect(find.byKey(_errorKey), findsOneWidget);
    expect(find.byKey(_retryKey), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSegmentTile<AppMode>), findsNothing);
    await native.emit(tester, 1, 1, 'companion', channel: native.channels.first);
    expect(await _stored(), isNull);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    await native.emit(tester, 1, 1, 'companion');
    await native.emit(tester, 2, 1, 'companion', channel: native.channels.first);
    expect(native.renders.last['revision'], 0);

    final navigator = Navigator.of(tester.element(find.byType(ModeSheet)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    await native.emit(tester, 2, 1, 'companion');
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(native.renders.last['viewEpoch'], 3);
    expect(native.renders.last['revision'], 0);
    await native.emit(tester, 2, 1, 'companion');
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 3, 1, 'companion');
    await tester.pumpAndSettle();
    expect(native.renders.last['revision'], 1);
    expect(container.read(appModeProvider).startup, AppMode.companion);
    expect(await _stored(), AppMode.companion.name);
    expect(opened, isEmpty);
  });

  testWidgets('release build defaults hide startup mode until an extra mode is opted in', (tester) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final (container, _) = await _pump(tester);
    if (workOnly) {
      expect(find.byKey(const ValueKey('mode-startup')), findsNothing);
      await container.read(slimModeProvider.notifier).show(SlimFeature.companion, true);
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('mode-startup')), findsOneWidget);
      expect(container.read(appModeProvider).loaded, isTrue);
      expect(_rows(native.renders.last).map((r) => r['id']), ['work', 'companion']);
    } else {
      expect(find.byKey(const ValueKey('mode-startup')), findsOneWidget);
      expect(_rows(native.renders.last).map((r) => r['id']), ['work', 'companion', 'tavern']);
    }
  });

  testWidgets('non-Android keeps Flutter SettingsSegmentTile without creating a PlatformView', (tester) async {
    final native = _NativeStartup(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final (container, opened) = await _pump(tester, platform: 'ohos', prefs: _allModesPrefs());
    expect(native.channels, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSegmentTile<AppMode>), findsOneWidget);

    final tavernSegment = find.descendant(
      of: find.byType(SettingsSegmentTile<AppMode>),
      matching: find.text(appModeShortLabel(tester.element(find.byType(ModeSheet)).l10n, AppMode.tavern)),
    );
    await tester.tap(tavernSegment);
    await tester.pumpAndSettle();
    expect(container.read(appModeProvider).startup, AppMode.tavern);
    expect(await _stored(), AppMode.tavern.name);
    expect(opened, isEmpty);
  });
}
