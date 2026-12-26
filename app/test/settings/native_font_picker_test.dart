import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/settings/appearance/font_picker.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _viewType = 'dsh/native/font_picker';
const _retryKey = ValueKey('native-font-picker-retry');

class _NativePicker {
  _NativePicker(this.messenger) {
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
          if (renderGate case final gate?) await gate.future;
          if (failRender) throw PlatformException(code: 'render_failed');
        }
        return null;
      });
      return 610 + channels.length;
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

  Future<void> select(WidgetTester tester, int epoch, String kind, String id, {MethodChannel? channel}) {
    return emit(tester, 'select', {'viewEpoch': epoch, 'kind': kind, 'id': id}, channel: channel);
  }

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

Future<ProviderContainer> _pump(WidgetTester tester) async {
  SharedPreferences.setMockInitialValues({});
  FlutterSecureStorage.setMockInitialValues({});
  await tester.pumpWidget(
    ProviderScope(
      overrides: [operatingSystemProvider.overrideWithValue('android')],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: const Scaffold(body: SingleChildScrollView(child: FontPickers())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(FontPickers)), listen: false);
  expect(container.read(settingsProvider).loaded, isTrue);
  return container;
}

Future<void> _open(WidgetTester tester, String kind) async {
  await tester.tap(find.byKey(SpotKey((kind == 'ui' ? Spots.uiFont : Spots.monoFont).id)));
  await tester.pumpAndSettle();
  expect(find.byType(AndroidView), findsOneWidget);
}

void _expectModel(
  WidgetTester tester,
  Map<Object?, Object?> model, {
  required int epoch,
  required String kind,
  required String selectedId,
  required List<Map<String, String>> options,
  required Map<String, Object> followThemeFont,
}) {
  final context = tester.element(find.byType(FontPickers));
  final colors = Theme.of(context).colorScheme;
  expect(model, {
    'viewEpoch': epoch,
    'kind': kind,
    'selectedId': selectedId,
    'options': options,
    'followThemeFont': followThemeFont,
    'sample': 'Ag 永 01',
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    'card': colors.surfaceContainerLowest.toARGB32(),
    'accent': colors.primary.toARGB32(),
    'divider': colors.outlineVariant.toARGB32(),
  });
  expect(const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)), model);
}

void main() {
  testWidgets('both real entries send fixed models and only the first valid same-kind selection persists', (
    tester,
  ) async {
    final native = _NativePicker(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    final prefs = await SharedPreferences.getInstance();
    final l10n = tester.element(find.byType(FontPickers)).l10n;

    await _open(tester, 'ui');
    expect(find.byType(ListTile), findsNothing);
    _expectModel(
      tester,
      native.renders.single,
      epoch: 1,
      kind: 'ui',
      selectedId: 'followTheme',
      options: [
        {'id': 'followTheme', 'label': l10n.hubSettingsFontFollowTheme},
        {'id': 'system', 'label': l10n.commonFollowSystem},
        {'id': 'sourceHan', 'label': l10n.hubSettingsFontSourceHan},
      ],
      followThemeFont: const {},
    );

    // NativePanelHost owns height updates without a Flutter list fallback.
    await native.emit(tester, 'height', 333.0);
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 333.0);

    // Wrong-kind, unknown and stale selections neither write nor close the sheet.
    await native.select(tester, 1, 'mono', 'maple');
    await native.select(tester, 1, 'ui', 'maple');
    await native.select(tester, 0, 'ui', 'sourceHan');
    expect(find.byType(AndroidView), findsOneWidget);
    expect(prefs.containsKey('ui_font'), isFalse);
    expect(prefs.containsKey('mono_font'), isFalse);

    // Queued double taps settle once: the first valid choice wins.
    await Future.wait([
      native.messenger.handlePlatformMessage(
        native.channels.last.name,
        native.channels.last.codec.encodeMethodCall(
          const MethodCall('select', {'viewEpoch': 1, 'kind': 'ui', 'id': 'sourceHan'}),
        ),
        (_) {},
      ),
      native.messenger.handlePlatformMessage(
        native.channels.last.name,
        native.channels.last.codec.encodeMethodCall(
          const MethodCall('select', {'viewEpoch': 1, 'kind': 'ui', 'id': 'system'}),
        ),
        (_) {},
      ),
    ]);
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(container.read(settingsProvider).uiFont, UiFontChoice.sourceHan);
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.followTheme);
    expect(prefs.getString('ui_font'), 'sourceHan');
    expect(prefs.containsKey('mono_font'), isFalse);

    await _open(tester, 'mono');
    _expectModel(
      tester,
      native.renders.last,
      epoch: 1,
      kind: 'mono',
      selectedId: 'followTheme',
      options: [
        {'id': 'followTheme', 'label': l10n.hubSettingsFontFollowTheme},
        {'id': 'jetBrains', 'label': l10n.hubSettingsFontJetBrains},
        {'id': 'maple', 'label': l10n.hubSettingsFontMaple},
        {'id': 'system', 'label': l10n.hubSettingsFontSystemMono},
      ],
      followThemeFont: const {'family': 'JetBrainsMono'},
    );
    await native.select(tester, 1, 'ui', 'system');
    expect(container.read(settingsProvider).uiFont, UiFontChoice.sourceHan);
    expect(find.byType(AndroidView), findsOneWidget);
    await native.select(tester, 1, 'mono', 'maple');
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.maple);
    expect(prefs.getString('mono_font'), 'maple');
    expect(prefs.getString('ui_font'), 'sourceHan');

    // Returning to followTheme is persisted explicitly and preselected next time.
    await _open(tester, 'mono');
    expect(native.renders.last['selectedId'], 'maple');
    await native.select(tester, 1, 'mono', 'followTheme');
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.followTheme);
    expect(prefs.getString('mono_font'), 'followTheme');
  });

  testWidgets('render failure retries with a fresh epoch and ignores retired or stale selections', (tester) async {
    final native = _NativePicker(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    final container = await _pump(tester);
    await tester.tap(find.byKey(SpotKey(Spots.uiFont.id)));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ListTile), findsNothing);
    expect(find.byKey(_retryKey), findsOneWidget);

    await native.select(tester, 1, 'ui', 'sourceHan', channel: native.channels.first);
    // Detached failed view cannot change the untouched default (followTheme).
    expect(container.read(settingsProvider).uiFont, UiFontChoice.followTheme);
    expect((await SharedPreferences.getInstance()).containsKey('ui_font'), isFalse);
    expect(find.byKey(_retryKey), findsOneWidget);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['kind'], 'ui');
    await native.select(tester, 1, 'ui', 'sourceHan');
    expect(find.byType(AndroidView), findsOneWidget);
    expect(container.read(settingsProvider).uiFont, UiFontChoice.followTheme);
    expect((await SharedPreferences.getInstance()).containsKey('ui_font'), isFalse);

    await native.select(tester, 2, 'ui', 'sourceHan');
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(container.read(settingsProvider).uiFont, UiFontChoice.sourceHan);
    expect((await SharedPreferences.getInstance()).getString('ui_font'), 'sourceHan');
  });

  testWidgets('a late font load cannot affect a retried sheet or select the shared system ID', (tester) async {
    final gate = Completer<void>();
    final native = _NativePicker(tester.binding.defaultBinaryMessenger)..renderGate = gate;
    addTearDown(native.dispose);
    final container = await _pump(tester);
    await _open(tester, 'mono');
    final old = native.channels.single;
    await tester.pump(const Duration(seconds: 4));
    await tester.pumpAndSettle();
    expect(find.byKey(_retryKey), findsOneWidget);
    expect(find.byType(ListTile), findsNothing);

    native.renderGate = null;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.renders.last['viewEpoch'], 2);
    gate.complete();
    await native.select(tester, 2, 'mono', 'system', channel: old);
    await native.select(tester, 2, 'ui', 'system');
    expect(find.byType(AndroidView), findsOneWidget);
    expect((await SharedPreferences.getInstance()).containsKey('mono_font'), isFalse);
    await native.select(tester, 2, 'mono', 'system');
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.system);
    expect((await SharedPreferences.getInstance()).getString('mono_font'), 'system');
  });

  testWidgets('cancelling either sheet writes nothing and covered routes re-arm with a new epoch', (tester) async {
    final native = _NativePicker(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    final prefs = await SharedPreferences.getInstance();

    for (final kind in ['ui', 'mono']) {
      await _open(tester, kind);
      Navigator.of(tester.element(find.byType(AndroidView))).pop();
      await tester.pumpAndSettle();
      expect(find.byType(AndroidView), findsNothing);
      expect(prefs.containsKey(kind == 'ui' ? 'ui_font' : 'mono_font'), isFalse);
    }

    await _open(tester, 'mono');
    final channelCount = native.channels.length;
    final navigator = Navigator.of(tester.element(find.byType(FontPickers)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    await native.select(tester, 1, 'mono', 'system');
    await tester.pumpAndSettle();
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.followTheme);
    expect(prefs.containsKey('mono_font'), isFalse);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(channelCount));
    expect(native.renders.last['viewEpoch'], 2);
    await native.select(tester, 1, 'mono', 'system');
    expect(find.byType(AndroidView), findsOneWidget);
    expect(prefs.containsKey('mono_font'), isFalse);

    await native.select(tester, 2, 'mono', 'maple');
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.maple);
    expect(prefs.getString('mono_font'), 'maple');
  });
}
