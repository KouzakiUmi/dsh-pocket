import 'dart:async';
import 'dart:ui' show SemanticsAction;

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/easter_egg_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/star_prompt.dart';
import 'package:dsh_app/state/update_state.dart';
import 'package:dsh_app/ui/settings/about_page.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/star/star_prompt_dialog.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_app/update/version.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/test_fonts.dart';
import '../support/native_settings_view.dart';

class _FixedUpdate extends AppUpdateController {
  @override
  Future<void> setAutoCheck(bool value) async => state = state.copyWith(autoCheck: value);

  @override
  AppUpdateState build() => const AppUpdateState(current: AppVersion(1, 0, 2, build: 42));
}

class _StarStore implements StarPromptStore {
  final writes = <StarPromptRecord>[];

  @override
  Future<StarPromptRecord?> read() async => const StarPromptRecord();

  @override
  Future<void> write(StarPromptRecord record) async => writes.add(record);
}

const _profiles = [
  ('about-author-website', 'https://github.com/KouzakiUmi/dsh-pocket'),
  ('about-author-github', 'https://github.com/KouzakiUmi'),
  ('about-author-bilibili', 'https://space.bilibili.com/3044708'),
  ('about-upstream-repo', 'https://github.com/ccch1mneyyy/dsh-go'),
  ('about-upstream-website', 'https://chimneys.ai'),
  ('about-upstream-github', 'https://github.com/ccch1mneyyy'),
  ('about-upstream-bilibili', 'https://b23.tv/9WBns6Y'),
  ('about-upstream-x', 'https://x.com/cccch1mneyyyy'),
];

void main() {
  late List<Uri> opened;
  late _StarStore store;
  late Future<bool> Function(Uri) opener;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    opened = [];
    store = _StarStore();
    opener = (uri) async {
      opened.add(uri);
      return true;
    };
  });

  tearDown(() => AppLocale.use(AppLocale.zhCN));

  Future<void> pump(
    WidgetTester tester, {
    Locale locale = AppLocale.zhCN,
    Brightness brightness = Brightness.light,
    double scale = 1,
    String os = 'ios',
  }) async {
    AppLocale.use(locale);
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          operatingSystemProvider.overrideWithValue(os),
          appUpdateProvider.overrideWith(_FixedUpdate.new),
          starLinkOpenerProvider.overrideWithValue((uri) => opener(uri)),
          starPromptStoreProvider.overrideWithValue(store),
          starPromptGateProvider.overrideWithValue(false),
        ],
        child: MaterialApp(
          theme: withTestFonts(buildLightTheme()),
          darkTheme: withTestFonts(buildDarkTheme()),
          themeMode: brightness == Brightness.dark ? ThemeMode.dark : ThemeMode.light,
          locale: locale,
          supportedLocales: AppLocale.supported,
          localizationsDelegates: L10n.localizationsDelegates,
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)),
            child: child!,
          ),
          home: const AboutPage(),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> scrollIntoView(WidgetTester tester, Finder finder) async {
    if (finder.evaluate().isEmpty) {
      await tester.scrollUntilVisible(finder, 250, scrollable: find.byType(Scrollable).first);
    }
    // Keep the tap target below AppPage's pinned title even on a long list.
    await Scrollable.ensureVisible(tester.element(finder), alignment: 0.5);
    await tester.pumpAndSettle();
  }

  Future<void> tap(WidgetTester tester, String key) async {
    final row = find.byKey(ValueKey(key));
    await scrollIntoView(tester, row);
    await tester.tap(row);
    await tester.pumpAndSettle();
  }

  testWidgets('Android About keeps every link, update preferences, spot targets and knock timing', (tester) async {
    late MethodChannel channel;
    late Map model;
    mockNativeSettingsView((c, m) {
      channel = c;
      model = m;
    });
    await pump(tester, os: 'android');
    expect(find.byType(AndroidView), findsOneWidget);
    Map row(String id) =>
        [for (final group in model['groups']) ...(group['rows'] as List).cast<Map>()].singleWhere((r) => r['id'] == id);
    Future<void> pick(String id, {bool value = true, int? epoch}) async {
      await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(
          MethodCall('row', {'id': id, 'viewEpoch': epoch ?? model['viewEpoch'], 'value': value}),
        ),
        (_) {},
      );
      await tester.pump(const Duration(milliseconds: 60));
      await tester.pump();
    }

    for (final spot in [Spots.version, Spots.updateAuto, Spots.updateCheck, Spots.star, Spots.licenses]) {
      expect(row(spot.id)['spot'], spot.id);
    }
    expect(row('version')['detail'], '1.0.2 (42)');
    expect(row('update-auto')['value'], true);
    await pick('update-auto', value: false);
    expect(row('update-auto')['value'], false);
    await pick('about-author-website', epoch: 0);
    expect(opened, isEmpty);
    for (final (id, url) in _profiles) {
      await pick(id);
      expect(opened.last.toString(), url);
    }
    for (var i = 0; i < 4; i++) {
      await pick('author');
    }
    expect(row('author')['detail'], '再敲 6 下');
    await tester.pump(easterEggKnockWindow);
    await tester.pumpAndSettle();
    expect(row('author')['detail'], isNull);
  });

  for (final locale in AppLocale.supported) {
    for (final brightness in Brightness.values) {
      testWidgets('author profiles fit 360dp at 1.3x in $locale $brightness', (tester) async {
        await pump(tester, locale: locale, brightness: brightness, scale: 1.3);
        final l10n = lookupL10n(locale);
        expect(find.text('1.0.2 (42)'), findsOneWidget);
        expect(find.byKey(const ValueKey('settings-star')), findsOneWidget);

        final authorHeading = find.text(l10n.hubAboutAuthor);
        await scrollIntoView(tester, authorHeading);
        expect(authorHeading, findsOneWidget);
        expect(find.text('KouzakiUmi'), findsOneWidget);
        expect(find.text('github.com/KouzakiUmi/dsh-pocket'), findsOneWidget);
        expect(find.text('@KouzakiUmi'), findsOneWidget);
        expect(find.text(l10n.hubAboutWebsite), findsOneWidget);
        expect(find.text(l10n.hubAboutGithub), findsWidgets);

        for (final (key, _) in _profiles) {
          final row = find.byKey(ValueKey(key));
          await scrollIntoView(tester, row);
          expect(tester.getSize(row).height, greaterThanOrEqualTo(64));
          expect(tester.widget<SettingsTile>(row).onTap, isNotNull);
          expect(tester.takeException(), isNull, reason: 'No overflow at $key');
        }
        final disclaimer = find.text(l10n.stateAppDisclaimer);
        await scrollIntoView(tester, disclaimer);
        expect(disclaimer.hitTestable(), findsOneWidget);
        expect(tester.takeException(), isNull);
      });
    }
  }

  testWidgets('each profile opens its exact personal URL without finishing the star prompt', (tester) async {
    await pump(tester);
    for (final (key, _) in _profiles) {
      await tap(tester, key);
    }
    expect(opened.map((uri) => uri.toString()), _profiles.map((profile) => profile.$2));
    expect(store.writes, isEmpty);
  });

  testWidgets('the separate project star still opens the repository', (tester) async {
    await pump(tester);
    await tap(tester, 'settings-star');
    expect(opened.map((uri) => uri.toString()), ['https://github.com/KouzakiUmi/dsh-pocket']);
    expect(store.writes.last.finished, isTrue);
  });

  testWidgets('no browser copies the project URL and reports it', (tester) async {
    String? clipboard;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') clipboard = (call.arguments as Map)['text'] as String?;
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
    opener = (_) async => false;
    await pump(tester);
    await tap(tester, 'about-author-website');
    expect(clipboard, 'https://github.com/KouzakiUmi/dsh-pocket');
    expect(find.text('没能打开浏览器，网址已复制'), findsOneWidget);
    expect(store.writes, isEmpty);
  });

  testWidgets('browser and clipboard exceptions report failure without claiming a copy', (tester) async {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') throw PlatformException(code: 'no-clipboard');
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
    opener = (_) async => throw PlatformException(code: 'no-browser');
    await pump(tester, locale: AppLocale.en);
    await tap(tester, 'about-author-github');
    expect(find.text(lookupL10n(AppLocale.en).stateBrowserOpenFailed), findsOneWidget);
    expect(find.text(lookupL10n(AppLocale.en).shellBrowserUrlCopied), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('profiles are announced as actionable links', (tester) async {
    final semantics = tester.ensureSemantics();
    try {
      await pump(tester, locale: AppLocale.en);
      for (final (key, _) in _profiles) {
        final row = find.byKey(ValueKey(key));
        await scrollIntoView(tester, row);
        final node = tester.getSemantics(row);
        expect(node.flagsCollection.isLink, isTrue);
        expect(node.getSemanticsData().hasAction(SemanticsAction.tap), isTrue);
      }
    } finally {
      semantics.dispose();
    }
  });

  testWidgets('knocking author row 10 times unlocks boarding pass, cabinet, and horizon badge', (tester) async {
    await pump(tester, scale: 1.3);
    final authorRow = find.byKey(const ValueKey('about-author-name'));
    await scrollIntoView(tester, authorRow);

    // First 3 knocks stay stealthy; 4th knock shows countdown hint, then times out cleanly.
    for (var i = 0; i < 4; i++) {
      await tester.tap(authorRow);
      await tester.pump(const Duration(milliseconds: 80));
    }
    expect(find.text('再敲 6 下'), findsOneWidget);
    await tester.pump(easterEggKnockWindow + const Duration(milliseconds: 50));
    await tester.pumpAndSettle();
    expect(find.text('再敲 6 下'), findsNothing);
    expect(find.byKey(const ValueKey('easter-egg-ticket-dialog')), findsNothing);

    // Ten rapid knocks open the Deep-Sea Boarding Pass dialog.
    for (var i = 0; i < easterEggRequiredKnocks; i++) {
      await tester.tap(authorRow);
      await tester.pump(const Duration(milliseconds: 60));
    }
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('easter-egg-ticket-dialog')), findsOneWidget);
    expect(find.text('你敲开了烟囱底下的暗门'), findsOneWidget);
    expect(tester.takeException(), isNull);

    // Transition from boarding pass to frosted-glass keepsake cabinet.
    await tester.tap(find.byKey(const ValueKey('easter-egg-open-cabinet')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('easter-egg-cabinet-sheet')), findsOneWidget);
    expect(find.text('敲烟囱的人'), findsOneWidget);
    expect(find.text('远海造访者'), findsOneWidget);
    expect(tester.takeException(), isNull);

    // Close sheet; author row now wears the keepsake pill and opens cabinet in 1 tap.
    Navigator.of(tester.element(find.byKey(const ValueKey('easter-egg-cabinet-sheet')))).pop();
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('author-keepsake-pill')), findsOneWidget);

    // Visiting the project lights up the Horizon Voyager keepsake badge.
    await tap(tester, 'about-author-website');
    expect(opened.last.toString(), 'https://github.com/KouzakiUmi/dsh-pocket');
    await scrollIntoView(tester, authorRow);
    await tester.tap(authorRow);
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('easter-egg-cabinet-sheet')), findsOneWidget);
    expect(find.text('访问过项目主页，或连接过远程主机'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('about and star prompt do not open an island scene', (tester) async {
    await pump(tester);
    expect(find.byKey(const ValueKey('stargazer-plaque-card')), findsNothing);
    final context = tester.element(find.byType(AboutPage));
    unawaited(showDialog<void>(context: context, builder: (_) => const StarPromptDialog(hours: 0)));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('star-go')), findsOneWidget);
    expect(find.byKey(const ValueKey('star-whale-island-preview')), findsNothing);
  });
}
