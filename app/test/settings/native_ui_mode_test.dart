import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_app/ui/settings/ui_mode_section.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _viewType = 'dsh/native/ui_mode';
const _errorKey = ValueKey('native-ui-mode-error');
const _retryKey = ValueKey('native-ui-mode-retry');

class _LoadingMode extends UiModeController {
  final calls = <UiMode>[];

  @override
  UiModeState build() => const UiModeState();

  @override
  Future<void> set(UiMode mode) async {
    calls.add(mode);
  }
}

class _CountingMode extends UiModeController {
  final calls = <UiMode>[];

  @override
  Future<void> set(UiMode mode) async {
    calls.add(mode);
    await super.set(mode);
  }
}

class _NativeUi {
  _NativeUi(this.messenger) {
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
      return 1010 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];
  bool failRender = false;

  Future<void> emit(WidgetTester tester, int epoch, int seq, String id, {MethodChannel? channel}) async {
    final target = channel ?? channels.last;
    await messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall('select', {'viewEpoch': epoch, 'seq': seq, 'id': id})),
      (_) {},
    );
    await tester.pump();
  }

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

Future<void> _pushSettings(WidgetTester tester) async {
  final navigator = Navigator.of(tester.element(find.text('根页面')), rootNavigator: true);
  unawaited(
    navigator.push(
      MaterialPageRoute<void>(
        builder: (_) => const Scaffold(body: SingleChildScrollView(child: UiModeSection())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  expect(find.byType(UiModeSection), findsOneWidget);
}

Future<ProviderContainer> _pump(
  WidgetTester tester, {
  String platform = 'android',
  UiModeController? controller,
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        operatingSystemProvider.overrideWithValue(platform),
        if (controller != null) uiModeProvider.overrideWith(() => controller),
      ],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: const Scaffold(body: Text('根页面')),
      ),
    ),
  );
  await tester.pumpAndSettle();
  await _pushSettings(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(UiModeSection)), listen: false);
  if (controller is! _LoadingMode) {
    expect(container.read(uiModeProvider).loaded, isTrue);
  }
  return container;
}

Future<String?> _stored() async => (await SharedPreferences.getInstance()).getString(UiModeController.key);

void _expectRoot(WidgetTester tester) {
  expect(find.text('根页面'), findsOneWidget);
  expect(find.byType(UiModeSection), findsNothing);
  expect(Navigator.of(tester.element(find.text('根页面')), rootNavigator: true).canPop(), isFalse);
}

void main() {
  testWidgets('loading disables native selection without leaving settings or writing', (tester) async {
    final native = _NativeUi(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final controller = _LoadingMode();
    await _pump(tester, controller: controller);
    expect(native.renders.last['loaded'], isFalse);
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 1, 1, 'web');
    expect(controller.calls, isEmpty);
    expect(native.renders.last['revision'], 0);
    expect(find.byType(UiModeSection), findsOneWidget);
    expect(await _stored(), isNull);
  });

  testWidgets('model, current-item no-op and both switching directions return only to root and write once', (
    tester,
  ) async {
    final native = _NativeUi(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final controller = _CountingMode();
    final container = await _pump(tester, controller: controller);
    final context = tester.element(find.byType(UiModeSection));
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    expect(native.renders.last, {
      'viewEpoch': 1,
      'revision': 0,
      'loaded': true,
      'selected': 'native',
      'rows': [
        {'id': 'native', 'title': l10n.stateUiNative, 'detail': ''},
        {'id': 'web', 'title': l10n.stateUiWeb, 'detail': l10n.hubInterfaceWebHint},
      ],
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
    });
    expect(
      const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(native.renders.last)),
      native.renders.last,
    );

    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      native.channels.single.name,
      native.channels.single.codec.encodeMethodCall(const MethodCall('height', 219.0)),
      (_) {},
    );
    await tester.pump();
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 219.0);

    // Selecting the current native row neither acknowledges nor writes; seq 1 remains available.
    await native.emit(tester, 1, 1, 'native');
    expect(native.renders.last['revision'], 0);
    expect(controller.calls, isEmpty);
    expect(find.byType(UiModeSection), findsOneWidget);

    await native.emit(tester, 1, 1, 'web');
    await tester.pumpAndSettle();
    _expectRoot(tester);
    expect(controller.calls, [UiMode.web]);
    expect(container.read(uiModeProvider).mode, UiMode.web);
    expect(await _stored(), 'web');

    await _pushSettings(tester);
    expect(native.renders.last['selected'], 'web');
    await native.emit(tester, 1, 1, 'web');
    expect(native.renders.last['revision'], 0);
    expect(controller.calls, [UiMode.web]);
    expect(find.byType(UiModeSection), findsOneWidget);

    await native.emit(tester, 1, 1, 'native');
    await tester.pumpAndSettle();
    _expectRoot(tester);
    expect(controller.calls, [UiMode.web, UiMode.native]);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(await _stored(), 'native');
  });

  testWidgets('retry isolates retired and stale actions and still leaves current selection unacknowledged', (
    tester,
  ) async {
    final native = _NativeUi(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    final container = await _pump(tester);
    expect(find.byKey(_errorKey), findsOneWidget);
    expect(find.byKey(_retryKey), findsOneWidget);
    await native.emit(tester, 1, 1, 'web', channel: native.channels.first);
    expect(container.read(uiModeProvider).mode, UiMode.native);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 2, 1, 'web', channel: native.channels.first);
    await native.emit(tester, 1, 1, 'web');
    await native.emit(tester, 2, 1, 'missing');
    await native.emit(tester, 2, 1, 'native');
    expect(native.renders.last['revision'], 0);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(find.byType(UiModeSection), findsOneWidget);
    expect(await _stored(), isNull);

    await native.emit(tester, 2, 1, 'web');
    await tester.pumpAndSettle();
    _expectRoot(tester);
    expect(container.read(uiModeProvider).mode, UiMode.web);
    expect(await _stored(), 'web');
  });

  testWidgets('covered actions are dropped and returning re-arms without touching the current row', (tester) async {
    final native = _NativeUi(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    final navigator = Navigator.of(tester.element(find.byType(UiModeSection)), rootNavigator: true);
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    await native.emit(tester, 1, 1, 'web');
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(native.renders.last['revision'], 0);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    await native.emit(tester, 1, 1, 'web');
    await native.emit(tester, 2, 1, 'native');
    expect(native.renders.last['revision'], 0);
    expect(find.byType(UiModeSection), findsOneWidget);

    await native.emit(tester, 2, 1, 'web');
    await tester.pumpAndSettle();
    _expectRoot(tester);
    expect(container.read(uiModeProvider).mode, UiMode.web);
    expect(await _stored(), 'web');
  });

  testWidgets('non-Android keeps both original rows and root-return behavior', (tester) async {
    final native = _NativeUi(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester, platform: 'ohos');
    expect(native.channels, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('ui-mode-native')), findsOneWidget);
    expect(find.byKey(const ValueKey('ui-mode-web')), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('ui-mode-native')));
    await tester.pumpAndSettle();
    expect(find.byType(UiModeSection), findsOneWidget);
    expect(container.read(uiModeProvider).mode, UiMode.native);
    expect(await _stored(), isNull);

    await tester.tap(find.byKey(const ValueKey('ui-mode-web')));
    await tester.pumpAndSettle();
    _expectRoot(tester);
    expect(container.read(uiModeProvider).mode, UiMode.web);
    expect(await _stored(), 'web');
  });
}
