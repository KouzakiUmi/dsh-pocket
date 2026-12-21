import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/slim_mode_state.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/settings/slim_mode_section.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _viewType = 'dsh/native/slim_mode';
const _retryKey = ValueKey('native-slim-mode-retry');

class _LoadingSlim extends SlimModeController {
  final calls = <(SlimFeature, bool)>[];

  @override
  SlimModeState build() => const SlimModeState();

  @override
  Future<void> get ready => Future.value();

  @override
  Future<void> show(SlimFeature feature, bool shown) async {
    calls.add((feature, shown));
  }
}

class _NativeSlim {
  _NativeSlim(this.messenger) {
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
      return 810 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];
  bool failRender = false;

  Future<void> send(int epoch, int seq, String id, bool shown, {MethodChannel? channel}) {
    final target = channel ?? channels.last;
    return messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall('toggle', {'viewEpoch': epoch, 'seq': seq, 'id': id, 'shown': shown})),
      (_) {},
    );
  }

  Future<void> emit(WidgetTester tester, int epoch, int seq, String id, bool shown, {MethodChannel? channel}) async {
    await send(epoch, seq, id, shown, channel: channel);
    await tester.pump();
  }

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

Future<ProviderContainer> _pump(WidgetTester tester, {SlimModeController? controller}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        if (controller != null) slimModeProvider.overrideWith(() => controller),
      ],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: const Scaffold(body: SingleChildScrollView(child: SlimModeSection())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(SlimModeSection)), listen: false);
  if (controller == null) {
    expect(container.read(slimModeProvider).loaded, isTrue);
  }
  return container;
}

List<Map<Object?, Object?>> _rows(Map<Object?, Object?> model) => (model['rows'] as List).cast<Map<Object?, Object?>>();

Map<SlimFeature, bool> _shown(ProviderContainer container) => {
  for (final feature in SlimModeState.choices) feature: container.read(slimModeProvider).shows(feature),
};

Future<List<String>?> _stored() async => (await SharedPreferences.getInstance()).getStringList(SlimModeController.key);

void main() {
  testWidgets('loading disables native actions without calling the controller', (tester) async {
    final native = _NativeSlim(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final controller = _LoadingSlim();
    await _pump(tester, controller: controller);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(native.renders.last['loaded'], isFalse);
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 1, 1, 'community', false);
    expect(controller.calls, isEmpty);
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);
  });

  testWidgets('actual model and rapid toggles preserve unrelated defaults and persist only their own choices', (
    tester,
  ) async {
    final native = _NativeSlim(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    final context = tester.element(find.byType(SlimModeSection));
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final initial = _shown(container);
    expect(find.byType(SettingsSection), findsOneWidget);
    expect(find.byType(SettingsSwitchTile), findsNothing);

    final model = native.renders.last;
    expect(model, {
      'viewEpoch': 1,
      'revision': 0,
      'loaded': true,
      'rows': [
        for (final feature in SlimModeState.choices)
          {
            'id': feature.name,
            'title': feature.title(l10n),
            'detail': feature.detail(l10n),
            'icon': feature.icon.codePoint,
            'shown': initial[feature],
          },
      ],
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'onAccent': colors.onPrimary.toARGB32(),
      'track': colors.outlineVariant.toARGB32(),
      'thumb': colors.outline.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
    });
    expect(const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)), model);

    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      native.channels.single.name,
      native.channels.single.codec.encodeMethodCall(const MethodCall('height', 321.0)),
      (_) {},
    );
    await tester.pump();
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 321.0);

    // Works in both builds: community starts shown; tavern/pets may be opted in by default policy.
    final expected = {...initial, SlimFeature.community: false};
    expected[SlimFeature.tavern] = !initial[SlimFeature.tavern]!;
    expected[SlimFeature.pets] = !initial[SlimFeature.pets]!;
    final rapid = Future.wait([
      native.send(1, 1, 'community', false),
      native.send(1, 2, 'tavern', expected[SlimFeature.tavern]!),
      native.send(1, 3, 'pets', expected[SlimFeature.pets]!),
    ]);
    await tester.pump();
    await rapid;
    await tester.pumpAndSettle();

    expect(native.renders.last['revision'], 3);
    expect(_shown(container), expected);
    expect(_rows(native.renders.last).map((row) => row['shown']), expected.values);
    final hidden = [
      for (final feature in SlimModeState.choices)
        if (!expected[feature]!) feature.name,
    ];
    expect(
      container.read(slimModeProvider).hidden,
      SlimModeState.choices.where((feature) => !expected[feature]!).toSet(),
    );
    expect(await _stored(), hidden);

    final prefs = await SharedPreferences.getInstance();
    for (final feature in SlimModeState.choices) {
      final key = SlimModeController.optInKey(feature);
      if (SlimModeState.defaults.contains(feature) && const {SlimFeature.tavern, SlimFeature.pets}.contains(feature)) {
        expect(prefs.getBool(key), expected[feature]);
      } else {
        // In particular, hiding community must not opt in companion/workshop.
        expect(prefs.getBool(key), isNull);
      }
    }
  });

  testWidgets('retry isolates retired, stale, malformed, duplicate and gapped actions', (tester) async {
    final native = _NativeSlim(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    final container = await _pump(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSwitchTile), findsNothing);
    expect(find.byKey(_retryKey), findsOneWidget);
    await native.emit(tester, 1, 1, 'community', false, channel: native.channels.first);
    expect(await _stored(), isNull);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);

    final initial = _shown(container);
    await native.emit(tester, 1, 1, 'community', false);
    await native.emit(tester, 2, 1, 'missing', false);
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      native.channels.last.name,
      native.channels.last.codec.encodeMethodCall(
        const MethodCall('toggle', {'viewEpoch': 2, 'seq': 1, 'id': 'community', 'shown': 'no'}),
      ),
      (_) {},
    );
    await tester.pump();
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    await native.emit(tester, 2, 1, 'community', false);
    expect(native.renders.last['revision'], 1);
    await native.emit(tester, 2, 1, 'community', true);
    await native.emit(tester, 2, 3, 'tavern', !initial[SlimFeature.tavern]!);
    expect(native.renders.last['revision'], 1);
    expect(container.read(slimModeProvider).shows(SlimFeature.community), isFalse);
    expect(container.read(slimModeProvider).shows(SlimFeature.tavern), initial[SlimFeature.tavern]);

    await native.emit(tester, 2, 2, 'tavern', !initial[SlimFeature.tavern]!);
    expect(native.renders.last['revision'], 2);
    expect(container.read(slimModeProvider).shows(SlimFeature.tavern), !initial[SlimFeature.tavern]!);
  });

  testWidgets('covered actions are dropped and route recovery resets the generation revision', (tester) async {
    final native = _NativeSlim(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    final initial = _shown(container);
    await native.emit(tester, 1, 1, 'community', false);
    expect(native.renders.last['revision'], 1);
    final channels = native.channels.length;

    final navigator = Navigator.of(tester.element(find.byType(SlimModeSection)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    await native.emit(tester, 1, 2, 'tavern', !initial[SlimFeature.tavern]!);
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(native.renders.last['revision'], 1);
    expect(container.read(slimModeProvider).shows(SlimFeature.tavern), initial[SlimFeature.tavern]);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(channels));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    await native.emit(tester, 1, 2, 'tavern', !initial[SlimFeature.tavern]!);
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 2, 1, 'tavern', !initial[SlimFeature.tavern]!);
    expect(native.renders.last['revision'], 1);
    expect(container.read(slimModeProvider).shows(SlimFeature.community), isFalse);
    expect(container.read(slimModeProvider).shows(SlimFeature.tavern), !initial[SlimFeature.tavern]!);
  });
}
