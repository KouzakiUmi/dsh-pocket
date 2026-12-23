import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/settings/chat_text_size_tile.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _viewType = 'dsh/native/chat_text_size';
const _retryKey = ValueKey('native-chat-text-size-retry');
const _prefsKey = 'chat_text_scale';

class _SystemScale extends TextScaler {
  const _SystemScale();

  @override
  double scale(double size) => size * (size <= 16 ? 1.5 : 1.25);

  @override
  double get textScaleFactor => 1.5;
}

class _NativeEditor {
  _NativeEditor(this.messenger) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final arguments = call.arguments as Map;
      expect(arguments['viewType'], _viewType);
      final channel = MethodChannel('$_viewType/${arguments['id']}');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method != 'render') return null;
        renders.add((request.arguments as Map).cast<Object?, Object?>());
        final gate = renderGate;
        if (gate != null) await gate.future;
        if (failRender) throw PlatformException(code: 'render_failed');
        return null;
      });
      return 510 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];
  bool failRender = false;
  Completer<void>? renderGate;

  Future<void> emit(WidgetTester tester, String method, Object? arguments, {MethodChannel? channel}) async {
    final target = channel ?? channels.last;
    await messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall(method, arguments)),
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

Future<ProviderContainer> _pump(
  WidgetTester tester, {
  Map<String, Object> initialPreferences = const {},
  Size size = const Size(390, 844),
  ThemeData? theme,
}) async {
  SharedPreferences.setMockInitialValues(initialPreferences);
  FlutterSecureStorage.setMockInitialValues({});
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = size;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [operatingSystemProvider.overrideWithValue('android')],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: theme ?? buildLightTheme(),
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: const _SystemScale(), disableAnimations: true),
          child: child!,
        ),
        home: const Scaffold(body: SingleChildScrollView(child: ChatTextSizeTile(tint: 1))),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(ChatTextSizeTile)), listen: false);
  expect(container.read(settingsProvider).loaded, isTrue);
  return container;
}

Future<void> _tapEntry(WidgetTester tester) {
  return tester.tap(find.byKey(SpotKey(Spots.chatTextSize.id)));
}

Future<void> _open(WidgetTester tester) async {
  await _tapEntry(tester);
  await tester.pumpAndSettle();
  expect(find.byType(AndroidView), findsOneWidget);
}

Map<String, Object?> _action(int viewEpoch, [String? draft]) => {'viewEpoch': viewEpoch, 'draft': ?draft};

void main() {
  setUp(() => AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme));
  tearDown(() => AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme));

  testWidgets('size preview follows the selected interface font independently of the code font', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    AppType.configureFonts(UiFontChoice.sourceHan, MonoFontChoice.maple);
    await _pump(tester, initialPreferences: const {'ui_font': 'sourceHan', 'mono_font': 'maple'});
    await _open(tester);
    expect(native.renders.single['previewFamily'], 'NotoSansSC');
    expect(native.renders.single.containsKey('themeId'), isFalse);
    await native.emit(tester, 'cancel', _action(1));
    await tester.pumpAndSettle();
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString('ui_font'), 'sourceHan');
    expect(prefs.getString('mono_font'), 'maple');
  });

  testWidgets('only an active loaded theme font is used for the size preview', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final base = ThemePack.builtInById('terminal-noir')!;
    final pack = base.copyWith(
      id: 'user-preview',
      typography: base.typography.copyWith(uiFont: 'Body.ttf'),
    );
    AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme);
    final theme = buildLightTheme(themePack: pack, loadedFonts: const {'Body.ttf': 'dsh-theme-user-preview-Body.ttf'});
    await _pump(tester, theme: theme);
    await _open(tester);
    expect(native.renders.single['previewFamily'], 'theme');
    expect(native.renders.single['themeId'], 'user-preview');
    expect(native.renders.single['themeFont'], 'Body.ttf');
  });

  testWidgets('explicit system UI font overrides a serif pack preview while followTheme keeps it', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final pack = ThemePack.builtInById('paper')!;
    final serifPack = pack.copyWith(typography: const ThemeTypographySpec(uiFont: 'serif'));
    AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme);
    await _pump(tester, theme: buildLightTheme(themePack: serifPack));
    await _open(tester);
    expect(native.renders.single['previewFamily'], 'serif');
    await native.emit(tester, 'cancel', _action(1));
    await tester.pumpAndSettle();

    await tester.pumpWidget(const SizedBox());
    native.renders.clear();
    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.followTheme);
    addTearDown(() => AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme));
    await _pump(
      tester,
      initialPreferences: const {'ui_font': 'system'},
      theme: buildLightTheme(themePack: serifPack),
    );
    await _open(tester);
    expect(native.renders.single['previewFamily'], 'system');
    expect(native.renders.single['uiFont'], {'family': 'system'});
  });

  testWidgets('Android real entry sends the complete codec-safe model and Save independently commits', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    await _open(tester);

    // The production tile is the entry point; no Flutter editor fallback remains.
    expect(find.byType(TextField), findsNothing);
    expect(native.channels, hasLength(1));
    expect(native.renders, hasLength(1));
    final model = native.renders.single;
    final context = tester.element(find.byType(ChatTextSizeTile));
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    expect(model, {
      'viewEpoch': 1,
      'draft': '16',
      'initialSize': 16.0,
      'base': 16.0,
      'min': 8,
      'max': 32,
      // Apply the nonlinear system curve to the base before chat scaling.
      'systemSize': 24.0,
      'range': l10n.tavernNumberRange('8', '32'),
      'previewTitle': l10n.chatPreview,
      'previewText': l10n.viewEmptySubtitle,
      'previewFamily': 'system',
      'reset': l10n.remoteRestoreDefault,
      'cancel': l10n.commonCancel,
      'save': l10n.commonSave,
      'title': l10n.hubSettingsChatTextSize,
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'card': colors.surfaceContainerLowest.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'onAccent': colors.onPrimary.toARGB32(),
      'error': colors.error.toARGB32(),
    });
    expect(const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)), model);

    // Native owns live editing. Dart caches changed drafts without writing or echoing a render.
    await native.emit(tester, 'changed', _action(1, '20.75'));
    expect(native.renders, hasLength(1));
    expect(container.read(settingsProvider).chatTextScale, 1.0);
    expect((await SharedPreferences.getInstance()).containsKey(_prefsKey), isFalse);

    // Save parses its own payload; it does not depend on an earlier changed callback.
    // Multiple native clicks can be queued before the sheet has finished popping.
    await Future.wait([
      for (final draft in ['21.25', '28'])
        native.messenger.handlePlatformMessage(
          native.channels.single.name,
          native.channels.single.codec.encodeMethodCall(MethodCall('save', _action(1, draft))),
          (_) {},
        ),
    ]);
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ChatTextSizeTile), findsOneWidget);
    expect(container.read(settingsProvider).chatTextScale, 21.25 / 16);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 21.25 / 16);
  });

  testWidgets('render failure retries with the cached draft and rejects retired or stale messages', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    native.renderGate = Completer<void>();
    final container = await _pump(tester);

    await _tapEntry(tester);
    await tester.pump();
    await tester.pump();
    expect(native.renders, hasLength(1));
    await native.emit(tester, 'changed', _action(1, '18.5'));
    expect(container.read(settingsProvider).chatTextScale, 1.0);

    native.failRender = true;
    native.renderGate!.complete();
    native.renderGate = null;
    await tester.pump();
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(TextField), findsNothing);
    expect(find.byKey(_retryKey), findsOneWidget);

    // The failed view is detached, so even a valid late Save cannot commit.
    await native.emit(tester, 'save', _action(1, '32'), channel: native.channels.first);
    expect(container.read(settingsProvider).chatTextScale, 1.0);
    expect((await SharedPreferences.getInstance()).containsKey(_prefsKey), isFalse);
    expect(find.byKey(_retryKey), findsOneWidget);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['draft'], '18.5');
    expect(native.renders.last['initialSize'], 16.0);

    // A new channel does not make payloads from an older epoch current.
    final renderCount = native.renders.length;
    await native.emit(tester, 'changed', _action(1, '30'));
    await native.emit(tester, 'save', _action(1, '30'));
    await native.emit(tester, 'cancel', _action(1));
    expect(native.renders, hasLength(renderCount));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(container.read(settingsProvider).chatTextScale, 1.0);
    expect((await SharedPreferences.getInstance()).containsKey(_prefsKey), isFalse);

    await native.emit(tester, 'save', _action(2, '20'));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(container.read(settingsProvider).chatTextScale, 1.25);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 1.25);
  });

  testWidgets('a timed out render allows cancellation and its late result cannot save', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    native.renderGate = Completer<void>();
    final container = await _pump(tester);
    await _open(tester);
    final channel = native.channels.single;
    await native.emit(tester, 'changed', _action(1, '22'));
    await tester.pump(const Duration(seconds: 4));
    await tester.pumpAndSettle();
    expect(find.byKey(_retryKey), findsOneWidget);
    expect(find.byType(TextField), findsNothing);
    final l10n = tester.element(find.byType(ChatTextSizeTile)).l10n;
    await tester.tap(find.widgetWithText(TextButton, l10n.commonCancel));
    await tester.pumpAndSettle();
    expect(find.byKey(_retryKey), findsNothing);
    native.renderGate!.complete();
    await native.emit(tester, 'save', _action(1, '22'), channel: channel);
    expect(container.read(settingsProvider).chatTextScale, 1.0);
    expect((await SharedPreferences.getInstance()).containsKey(_prefsKey), isFalse);
  });

  testWidgets('failure with a landscape keyboard leaves the recovery controls scrollable', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    await _pump(tester, size: const Size(640, 320));
    tester.view.viewInsets = const FakeViewPadding(bottom: 280);
    await _tapEntry(tester);
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    expect(find.byKey(_retryKey), findsOneWidget);
    final l10n = tester.element(find.byType(ChatTextSizeTile)).l10n;
    final cancel = find.widgetWithText(TextButton, l10n.commonCancel);
    await tester.ensureVisible(cancel);
    await tester.pumpAndSettle();
    await tester.tap(cancel);
    await tester.pumpAndSettle();
    expect(find.byKey(_retryKey), findsNothing);
  });

  testWidgets('invalid Save and Cancel never write; limits and trimmed decimal input still work', (tester) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester, initialPreferences: const {_prefsKey: 18 / 16});
    await _open(tester);
    expect(native.renders.single['initialSize'], 18.0);
    expect(native.renders.single['draft'], '18');

    for (final input in ['', ' ', 'bad', '21..5', '1e1', 'NaN', 'Infinity', '-1', '.5', '16.', '7.99', '32.01']) {
      await native.emit(tester, 'save', _action(1, input));
      expect(find.byType(AndroidView), findsOneWidget);
      expect(container.read(settingsProvider).chatTextScale, 18 / 16);
      expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 18 / 16);
    }

    await native.emit(tester, 'changed', _action(1, '24'));
    await native.emit(tester, 'cancel', _action(1));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(container.read(settingsProvider).chatTextScale, 18 / 16);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 18 / 16);

    // A cancelled draft does not leak into the next editor session.
    await _open(tester);
    expect(native.renders.last['draft'], '18');
    await native.emit(tester, 'save', _action(1, '8'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).chatTextScale, 0.5);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 0.5);

    await _open(tester);
    await native.emit(tester, 'save', _action(1, '32'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).chatTextScale, 2.0);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 2.0);

    await _open(tester);
    await native.emit(tester, 'save', _action(1, ' 9.5 '));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).chatTextScale, 9.5 / 16);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 9.5 / 16);

    // Native Reset emits a normal draft change; only the following Save commits the default.
    await _open(tester);
    await native.emit(tester, 'changed', _action(1, '16'));
    expect(container.read(settingsProvider).chatTextScale, 9.5 / 16);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 9.5 / 16);
    await native.emit(tester, 'save', _action(1, '16'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).chatTextScale, 1.0);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 1.0);
  });

  testWidgets('covered-route messages are ignored and return restores draft, epoch and keyboard-safe bounds', (
    tester,
  ) async {
    final native = _NativeEditor(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester, size: const Size(320, 640));
    await _open(tester);
    await native.emit(tester, 'changed', _action(1, '21.5'));

    final navigator = Navigator.of(tester.element(find.byType(ChatTextSizeTile)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    expect(find.text('覆盖页面'), findsOneWidget);

    // Neither a late edit nor Save may change the draft, write, or pop the covering route.
    await native.emit(tester, 'changed', _action(1, '30'));
    await native.emit(tester, 'save', _action(1, '24'));
    await tester.pumpAndSettle();
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(container.read(settingsProvider).chatTextScale, 1.0);
    expect((await SharedPreferences.getInstance()).containsKey(_prefsKey), isFalse);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(find.text('覆盖页面'), findsNothing);
    expect(native.channels, hasLength(1));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['draft'], '21.5');
    expect(native.renders.last['initialSize'], 16.0);

    await native.emit(tester, 'changed', _action(1, '28'));
    await native.emit(tester, 'save', _action(1, '28'));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(container.read(settingsProvider).chatTextScale, 1.0);

    // Native scrolls its own controls; Flutter limits the host and lifts it above the keyboard.
    tester.view.viewInsets = const FakeViewPadding(bottom: 300);
    await tester.pumpAndSettle();
    final viewRect = tester.getRect(find.byType(AndroidView));
    expect(viewRect.height, greaterThan(0));
    expect(viewRect.bottom, lessThanOrEqualTo(340));

    await native.emit(tester, 'save', _action(2, '22.5'));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(container.read(settingsProvider).chatTextScale, 22.5 / 16);
    expect((await SharedPreferences.getInstance()).getDouble(_prefsKey), 22.5 / 16);
  });
}
