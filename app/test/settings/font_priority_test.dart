import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/common/app_sheet.dart';
import 'package:dsh_app/ui/chat/render/code_block.dart';
import 'package:dsh_app/ui/chat/render/diff_view.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_app/ui/settings/appearance/font_picker.dart';
import 'package:dsh_app/ui/settings/chat_text_size_tile.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/native_card_theme.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _loaded = {'ui.ttf': 'PackUiCustom', 'code.ttf': 'PackCodeCustom'};

ThemePack _pack({String ui = 'serif', String reading = 'serif', String heading = 'serif', String code = 'code.ttf'}) =>
    ThemePack(
      id: 'user-fontpack',
      name: 'Font Pack',
      folderPath: '/private/themes/user-fontpack',
      assetRevision: 3,
      typography: ThemeTypographySpec(
        uiFont: ui,
        readingFont: reading,
        headingFont: heading,
        codeFont: code,
        readingScale: 1.1,
        readingLineHeight: 1.8,
        readingLetterSpacing: 0.6,
        headingScale: 1.25,
        headingLetterSpacing: 1.5,
        headingWeight: 800,
        codeScale: 1.2,
      ),
      components: const ThemeComponentSpec(headerTitleFont: ThemeHeaderTitleFont.heading, useReadingFontForReply: true),
    );

Future<ProviderContainer> _pumpFontPickers(
  WidgetTester tester, {
  String os = 'linux',
  Map<String, Object> prefs = const {},
  ThemeData? theme,
}) async {
  SharedPreferences.setMockInitialValues(prefs);
  FlutterSecureStorage.setMockInitialValues({});
  final initialUi = prefs['ui_font'];
  final initialMono = prefs['mono_font'];
  AppType.configureFonts(
    UiFontChoice.values.firstWhere((e) => e.name == initialUi, orElse: () => UiFontChoice.followTheme),
    MonoFontChoice.values.firstWhere((e) => e.name == initialMono, orElse: () => MonoFontChoice.followTheme),
  );
  await tester.pumpWidget(
    ProviderScope(
      key: UniqueKey(),
      overrides: [operatingSystemProvider.overrideWithValue(os)],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: theme ?? buildLightTheme(),
        home: const Scaffold(body: SingleChildScrollView(child: FontPickers())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(FontPickers)), listen: false);
  expect(container.read(settingsProvider).loaded, isTrue);
  return container;
}

Finder _sheetTile(String label) =>
    find.descendant(of: find.byType(SheetGroup), matching: find.widgetWithText(ListTile, label));

class _NativePicker {
  _NativePicker(this.messenger) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final channel = MethodChannel('dsh/native/font_picker/${args['id']}');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') renders.add((request.arguments as Map).cast<Object?, Object?>());
        return null;
      });
      return 700 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    FlutterSecureStorage.setMockInitialValues({});
    AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme);
  });

  tearDown(() => AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme));

  testWidgets('default and stored font values load without migration or clearing', (tester) async {
    expect(const AppSettings().uiFont, UiFontChoice.followTheme);
    expect(const AppSettings().monoFont, MonoFontChoice.followTheme);

    final fresh = await _pumpFontPickers(tester);
    expect(fresh.read(settingsProvider).uiFont, UiFontChoice.followTheme);
    expect(fresh.read(settingsProvider).monoFont, MonoFontChoice.followTheme);
    expect((await SharedPreferences.getInstance()).containsKey('ui_font'), isFalse);

    for (final legacy in ['system', 'sourceHan']) {
      final c = await _pumpFontPickers(tester, prefs: {'ui_font': legacy});
      expect(c.read(settingsProvider).uiFont, UiFontChoice.values.byName(legacy));
      expect((await SharedPreferences.getInstance()).getString('ui_font'), legacy);
    }
    for (final legacy in ['jetBrains', 'maple', 'system']) {
      final c = await _pumpFontPickers(tester, prefs: {'mono_font': legacy});
      expect(c.read(settingsProvider).monoFont, MonoFontChoice.values.byName(legacy));
      expect((await SharedPreferences.getInstance()).getString('mono_font'), legacy);
    }
  });

  test('followTheme preserves pack serif roles and non-family traits', () {
    final pack = _pack();
    final theme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    expect(theme.textTheme.bodyLarge?.fontFamily, 'serif');
    expect(theme.textTheme.titleMedium?.fontFamily, 'serif');
    expect(theme.textTheme.headlineMedium?.fontFamily, 'serif');

    final style = theme.extension<DshThemeStyle>()!;
    final reading = style.readingTextStyle(const TextStyle(fontSize: 20));
    expect(reading.fontFamily, 'serif');
    expect(reading.fontSize, closeTo(22, 0.001));
    expect(reading.height, 1.8);
    expect(reading.letterSpacing, 0.6);

    final heading = style.headingTextStyle(const TextStyle(fontSize: 20));
    expect(heading.fontFamily, 'serif');
    expect(heading.fontSize, closeTo(25, 0.001));
    expect(heading.fontWeight, FontWeight.w800);
    expect(heading.letterSpacing, 1.5);
    expect(style.headerTitleTextStyle(const TextStyle(fontSize: 15)).fontFamily, 'serif');

    expect(style.codeTextStyle(const TextStyle(fontSize: 10)).fontFamily, 'PackCodeCustom');
    expect(style.codeTextStyle(const TextStyle(fontSize: 10)).fontSize, closeTo(12, 0.001));
    expect(style.resolvedMonoFamily, 'PackCodeCustom');
    expect(style.resolvedMonoFallback.first, 'JetBrainsMono');

    final systemCodePack = _pack(code: 'monospace');
    expect(
      buildLightTheme(
        themePack: systemCodePack,
        loadedFonts: _loaded,
      ).extension<DshThemeStyle>()!.codeTextStyle(const TextStyle()).fontFamily,
      'monospace',
    );
  });

  test('explicit UI and mono choices override pack family roles while keeping pack metrics', () {
    final pack = _pack();
    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.maple);
    final systemTheme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    for (final s in [
      systemTheme.textTheme.displaySmall,
      systemTheme.textTheme.headlineMedium,
      systemTheme.textTheme.titleLarge,
      systemTheme.textTheme.titleMedium,
      systemTheme.textTheme.bodyLarge,
      systemTheme.textTheme.bodyMedium,
      systemTheme.textTheme.labelLarge,
    ]) {
      // ThemeData merges Material's defaultTextTheme (Roboto, the Android system
      // sans) under null families; what matters is the pack role is stripped.
      expect(s?.fontFamily, isNot('serif'));
      expect(s?.fontFamily, isNot('PackUiCustom'));
      expect(s?.fontFamilyFallback, isNull);
    }
    final systemStyle = systemTheme.extension<DshThemeStyle>()!;
    final reading = systemStyle.readingTextStyle(const TextStyle(fontSize: 20, fontFamily: 'serif'));
    expect(reading.fontFamily, isNull);
    expect(reading.fontSize, closeTo(22, 0.001));
    expect(reading.height, 1.8);
    expect(reading.letterSpacing, 0.6);

    final heading = systemStyle.headingTextStyle(const TextStyle(fontSize: 20, fontFamily: 'serif'));
    expect(heading.fontFamily, isNull);
    expect(heading.fontSize, closeTo(25, 0.001));
    expect(heading.fontWeight, FontWeight.w800);
    expect(heading.letterSpacing, 1.5);
    expect(systemStyle.headerTitleTextStyle(const TextStyle(fontSize: 15)).fontFamily, isNull);

    final code = systemStyle.codeTextStyle(const TextStyle(fontSize: 10));
    expect(code.fontFamily, 'MapleMonoNF');
    expect(code.fontFamilyFallback, AppType.monoFallback);
    expect(code.fontFeatures, AppType.monoFeatures);
    expect(code.fontSize, closeTo(12, 0.001), reason: 'pack codeScale still applies');
    expect(systemStyle.resolvedMonoFamily, 'MapleMonoNF');
    expect(systemStyle.resolvedMonoFallback, AppType.monoFallback);

    AppType.configureFonts(UiFontChoice.sourceHan, MonoFontChoice.system);
    final hanTheme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    expect(hanTheme.textTheme.bodyLarge?.fontFamily, 'NotoSansSC');
    expect(hanTheme.textTheme.titleMedium?.fontFamily, 'NotoSansSC');
    expect(hanTheme.textTheme.headlineMedium?.fontFamily, 'NotoSansSC');
    final hanStyle = hanTheme.extension<DshThemeStyle>()!;
    expect(hanStyle.readingTextStyle(const TextStyle(fontSize: 16)).fontFamily, 'NotoSansSC');
    expect(hanStyle.headingTextStyle(const TextStyle(fontSize: 20)).fontFamily, 'NotoSansSC');
    expect(hanStyle.headingTextStyle(const TextStyle(fontSize: 20)).fontWeight, FontWeight.w800);
    expect(hanStyle.codeTextStyle(const TextStyle()).fontFamily, 'monospace');
    expect(hanStyle.headerTitleTextStyle(const TextStyle(fontSize: 15)).fontFamily, 'NotoSansSC');
  });

  testWidgets('explicit choices beat pack custom UI/code assets in widgets and native fields', (tester) async {
    final pack = _pack(ui: 'ui.ttf');
    AppType.configureFonts(UiFontChoice.system, MonoFontChoice.maple);
    final theme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    late BuildContext captured;
    await tester.pumpWidget(
      MaterialApp(
        theme: theme,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        home: Builder(
          builder: (context) {
            captured = context;
            return const Scaffold(
              body: SingleChildScrollView(
                child: Column(
                  children: [
                    DiffView(lines: [DiffLine(DiffLineKind.add, '+added = 1')]),
                    CodeBlock(code: 'print(1)', showLineNumbers: true),
                  ],
                ),
              ),
            );
          },
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(MarkdownBody.replyHeading(captured, 1).fontFamily, isNull);
    expect(tester.widget<Text>(find.text('+added = 1')).style?.fontFamily, 'MapleMonoNF');
    expect(tester.widget<Text>(find.text('1')).style?.fontFamily, 'MapleMonoNF');

    final settingsFont = nativeSettingsFont(captured);
    expect(settingsFont['uiFont'], {'family': 'system'});
    expect(nativeCardFields(captured, Colors.white)['uiFont'], {'family': 'system'});
    final style = DshThemeStyle.of(captured);
    expect(nativeUiFontFields(style), {'family': 'system'});
    expect(nativeMonoFontFields(style), {'family': 'MapleMonoNF'});

    // sourceHan explicit choice and custom themeFont asset in followTheme.
    AppType.configureFonts(UiFontChoice.sourceHan, MonoFontChoice.system);
    final hanTheme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    await tester.pumpWidget(
      MaterialApp(
        theme: hanTheme,
        home: Builder(
          builder: (context) {
            captured = context;
            return const SizedBox();
          },
        ),
      ),
    );
    expect(nativeSettingsFont(captured)['uiFont'], {'family': 'NotoSansSC'});
    expect(nativeMonoFontFields(DshThemeStyle.of(captured)), {'family': 'monospace'});

    AppType.configureFonts(UiFontChoice.followTheme, MonoFontChoice.followTheme);
    final followTheme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    await tester.pumpWidget(
      MaterialApp(
        theme: followTheme,
        home: Builder(
          builder: (context) {
            captured = context;
            return const SizedBox();
          },
        ),
      ),
    );
    expect(nativeCardFields(captured, Colors.white)['uiFont'], {
      'themeFont': {'id': 'user-fontpack', 'file': 'ui.ttf', 'revision': 3},
    });
    expect(nativeMonoFontFields(DshThemeStyle.of(captured)), {
      'themeFont': {'id': 'user-fontpack', 'file': 'code.ttf', 'revision': 3},
    });
  });

  testWidgets('non-Android picker previews theme fonts for followTheme and user fonts for explicit options', (
    tester,
  ) async {
    final pack = _pack();
    final theme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    final container = await _pumpFontPickers(tester, theme: theme);

    await tester.tap(find.byKey(SpotKey(Spots.uiFont.id)));
    await tester.pumpAndSettle();
    final followUiTile = tester.widget<ListTile>(_sheetTile('跟随主题'));
    expect(followUiTile.selected, isTrue);
    final followUiSample = find.descendant(of: _sheetTile('跟随主题'), matching: find.text('Ag 永 01'));
    expect(tester.widget<Text>(followUiSample).style?.fontFamily, 'serif');
    final sourceSample = find.descendant(of: _sheetTile('思源黑体 · Noto Sans SC'), matching: find.text('Ag 永 01'));
    expect(tester.widget<Text>(sourceSample).style?.fontFamily, 'NotoSansSC');
    Navigator.of(tester.element(followUiSample)).pop();
    await tester.pumpAndSettle();

    await tester.tap(find.byKey(SpotKey(Spots.monoFont.id)));
    await tester.pumpAndSettle();
    final followMonoSample = find.descendant(of: _sheetTile('跟随主题'), matching: find.text('Ag 永 01'));
    expect(tester.widget<Text>(followMonoSample).style?.fontFamily, 'PackCodeCustom');
    await tester.tap(_sheetTile('Maple Mono NF CN'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.maple);

    // With explicit sourceHan + maple active, the followTheme rows still preview theme fonts.
    AppType.configureFonts(UiFontChoice.sourceHan, MonoFontChoice.maple);
    await tester.pumpWidget(const SizedBox());
    await _pumpFontPickers(
      tester,
      prefs: {'ui_font': 'sourceHan', 'mono_font': 'maple'},
      theme: buildLightTheme(themePack: pack, loadedFonts: _loaded),
    );
    await tester.tap(find.byKey(SpotKey(Spots.uiFont.id)));
    await tester.pumpAndSettle();
    final followTileNow = tester.widget<ListTile>(_sheetTile('跟随主题'));
    expect(followTileNow.selected, isFalse);
    final followSampleNow = find.descendant(of: _sheetTile('跟随主题'), matching: find.text('Ag 永 01'));
    expect(tester.widget<Text>(followSampleNow).style?.fontFamily, 'serif');
  });

  test('Android followTheme preview descriptor and options reflect the pack independently of choice', () {
    final customPack = _pack(ui: 'ui.ttf');
    final customStyle = buildLightTheme(themePack: customPack, loadedFonts: _loaded).extension<DshThemeStyle>()!;
    expect(nativeUiPreviewFields(customStyle), {
      'themeFont': {'id': 'user-fontpack', 'file': 'ui.ttf', 'revision': 3},
    });
    final serifStyle = buildLightTheme(themePack: _pack(), loadedFonts: _loaded).extension<DshThemeStyle>()!;
    expect(nativeUiPreviewFields(serifStyle), {'family': 'serif'});
    final style = customStyle;
    expect(nativeMonoPreviewFields(style), {
      'themeFont': {'id': 'user-fontpack', 'file': 'code.ttf', 'revision': 3},
    });
  });

  testWidgets('Android native font picker model carries followTheme option and theme preview', (tester) async {
    final native = _NativePicker(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final pack = _pack();
    final theme = buildLightTheme(themePack: pack, loadedFonts: _loaded);
    await _pumpFontPickers(tester, os: 'android', theme: theme);

    await tester.tap(find.byKey(SpotKey(Spots.uiFont.id)));
    await tester.pumpAndSettle();
    final uiModel = native.renders.last;
    expect(uiModel['selectedId'], 'followTheme');
    expect((uiModel['options'] as List).first, {'id': 'followTheme', 'label': '跟随主题'});
    expect((uiModel['options'] as List), hasLength(3));
    expect(uiModel['followThemeFont'], {'family': 'serif'});

    Navigator.of(tester.element(find.byType(AndroidView))).pop();
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(SpotKey(Spots.monoFont.id)));
    await tester.pumpAndSettle();
    final monoModel = native.renders.last;
    expect(monoModel['selectedId'], 'followTheme');
    expect((monoModel['options'] as List).first, {'id': 'followTheme', 'label': '跟随主题'});
    expect((monoModel['options'] as List), hasLength(4));
    expect(monoModel['followThemeFont'], {
      'themeFont': {'id': 'user-fontpack', 'file': 'code.ttf', 'revision': 3},
    });
  });

  testWidgets('non-Android chat text size preview uses theme font in followTheme and user font when explicit', (
    tester,
  ) async {
    final pack = _pack();
    Future<String?> previewFont(Map<String, Object> prefs) async {
      SharedPreferences.setMockInitialValues(prefs);
      final initialUi = prefs['ui_font'] as String?;
      AppType.configureFonts(UiFontChoice.values.byName(initialUi ?? 'followTheme'), MonoFontChoice.followTheme);
      await tester.pumpWidget(
        ProviderScope(
          key: UniqueKey(),
          overrides: [operatingSystemProvider.overrideWithValue('linux')],
          child: MaterialApp(
            locale: AppLocale.zhCN,
            localizationsDelegates: L10n.localizationsDelegates,
            supportedLocales: AppLocale.supported,
            theme: buildLightTheme(themePack: pack, loadedFonts: _loaded),
            home: const Scaffold(body: ChatTextSizeTile(tint: 1)),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(SpotKey(Spots.chatTextSize.id)));
      await tester.pumpAndSettle();
      final context = tester.element(find.byType(TextField));
      final l10n = context.l10n;
      final text = tester.widget<Text>(find.text(l10n.viewEmptySubtitle));
      final family = text.style?.fontFamily;
      Navigator.of(context).pop();
      await tester.pumpAndSettle();
      return family;
    }

    expect(await previewFont({}), 'serif');
    expect(await previewFont({'ui_font': 'sourceHan'}), 'NotoSansSC');
    // Explicit system choice leaves pack serif/custom roles behind (chatBody
    // resolves to ThemeData's Material default system sans family, Roboto).
    final systemFamily = await previewFont({'ui_font': 'system'});
    expect(systemFamily, isNot('serif'));
    expect(systemFamily, isNot('PackUiCustom'));
  });
}
