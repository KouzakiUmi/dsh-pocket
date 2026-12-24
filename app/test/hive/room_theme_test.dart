import 'package:dsh_app/state/agent_backend_state.dart' show agentNewChatCwdProvider;
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_app/ui/hive/hive_bits.dart';
import 'package:dsh_app/ui/hive/hive_page.dart' show hiveClockProvider;
import 'package:dsh_app/ui/hive/room_page.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart' show RoomRecord;
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:gpt_markdown/gpt_markdown.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/test_fonts.dart';
import 'hive_sample.dart';

const _pack = ThemePack(
  id: 'room',
  name: 'Room',
  palette: ThemePaletteSpec(
    dark: ThemeColorOverrides(
      assistantBubble: 0xff134332,
      onAssistantBubble: 0xffeeffdd,
      userBubble: 0xff452357,
      onUserBubble: 0xffffdddd,
      composerFill: 0xff342334,
      composerBorder: 0xffeeccaa,
    ),
  ),
  shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel),
  components: ThemeComponentSpec(headerStyle: ThemeHeaderStyle.outlined, assistantStyle: ThemeAssistantStyle.card),
);

void main() {
  setUpAll(loadTestFonts);

  testWidgets('open room updates both speakers, header and composer when changing and removing packs', (tester) async {
    SharedPreferences.setMockInitialValues({});
    usePhoneView(tester);
    final sources = hiveSample();
    final log = sources.firstWhere((s) => s.view.rooms.containsKey('r1')).view.rooms['r1']!;
    for (final (i, author, text) in [(99, 'you', '检查主题'), (100, 'codex', '已检查气泡和输入框')]) {
      log.know(
        RoomRecord.fromJson({
          'id': '$i.pc.$i',
          'at': [i, 'pc'],
          'time': hiveNow - 1000 + i,
          'by': author,
          'say': text,
          'to': <String>[],
        }, host: () => 'pc')!,
      );
    }
    final selected = ValueNotifier<ThemePack?>(_pack);
    addTearDown(selected.dispose);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          hiveSourcesProvider.overrideWith((_) => sources),
          settingsProvider.overrideWith(TestSettings.new),
          hiveClockProvider.overrideWithValue(() => hiveNow),
          agentNewChatCwdProvider.overrideWithValue('/work/dsh-app'),
        ],
        child: ValueListenableBuilder<ThemePack?>(
          valueListenable: selected,
          builder: (context, pack, _) => MaterialApp(
            theme: withTestFonts(
              buildDarkTheme(themePack: pack, accent: pack == null ? AppAccent.mist : AppAccent.fromThemePack(pack)),
            ),
            themeAnimationDuration: Duration.zero,
            locale: const Locale('zh', 'CN'),
            supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
            localizationsDelegates: GlobalMaterialLocalizations.delegates,
            home: const RoomPage(room: 'r1'),
          ),
        ),
      ),
    );
    await pumpFrames(tester, 24);
    final initial = tester.state(find.byType(RoomPage));
    final user = find.byWidgetPredicate((w) => w is MarkdownBody && w.text == '检查主题');
    final reply = find.byWidgetPredicate((w) => w is MarkdownBody && w.text == '已检查气泡和输入框');
    GlassStyle? glass(Finder child) =>
        tester.widget<GlassSurface>(find.ancestor(of: child, matching: find.byType(GlassSurface)).first).style;
    bool hasCard(Finder message, Color color) => tester
        .widgetList<DecoratedBox>(find.ancestor(of: message, matching: find.byType(DecoratedBox)))
        .any(
          (box) => switch (box.decoration) {
            ShapeDecoration(:final shape, color: final fill) => shape is BeveledRectangleBorder && fill == color,
            _ => false,
          },
        );
    Color? ink(Finder message) =>
        tester.widget<GptMarkdown>(find.descendant(of: message, matching: find.byType(GptMarkdown)).first).style?.color;

    final title = find.text('登录重构');
    final input = find.byType(HiveInput);
    expect(hasCard(user, const Color(0xff452357)), isTrue);
    expect(hasCard(reply, const Color(0xff134332)), isTrue);
    expect(ink(user), const Color(0xffffdddd));
    expect(ink(reply), const Color(0xffeeffdd));
    expect(glass(title)?.fill, Colors.transparent);
    expect(glass(input)?.fill, const Color(0xff342334));
    expect(glass(input)?.hairline, const Color(0xffeeccaa));

    final field = find.descendant(of: input, matching: find.byType(TextField));
    await tester.enterText(field, '未发送的草稿');
    selected.value = ThemePack.terminalNoir;
    await pumpFrames(tester, 12);
    expect(reply, findsOneWidget);
    expect(hasCard(reply, const Color(0xff134332)), isFalse);
    expect(ink(reply), isNot(const Color(0xffeeffdd)));
    expect(glass(input)?.fill, isNot(const Color(0xff342334)));

    selected.value = null;
    await pumpFrames(tester, 12);
    expect(tester.state(find.byType(RoomPage)), same(initial));
    expect(tester.widget<TextField>(field).controller?.text, '未发送的草稿');
    expect(glass(title), isNull);
    expect(glass(input), isNull);
    expect(hasCard(user, const Color(0xff452357)), isFalse);
    expect(ink(user), isNot(const Color(0xffffdddd)));
    expect(tester.takeException(), isNull);
  });
}
