import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/features_state.dart';
import 'package:dsh_app/state/mention_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/voice_state.dart';
import 'package:dsh_app/ui/chat/chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/mention/mention_syntax.dart';
import 'package:dsh_app/ui/chat/mention/mention_text_controller.dart';
import 'package:dsh_app/ui/chat/native_composer_palette.dart';
import 'package:dsh_app/ui/chat/slash_palette.dart';
import 'package:dsh_app/ui/chat/voice/voice_bridge.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/composer_views.dart';

import 'support/composer_fakes.dart';
import 'support/harness.dart';

class _Sessions extends FakeSessions {
  _Sessions(this.list);
  final List<SessionSummary> list;

  @override
  Future<List<SessionSummary>> build() async => list;
}

class _Harness extends ChatHarness {
  _Harness(this._sessions, {super.session, super.states, super.settings});
  final _Sessions _sessions;

  @override
  FakeSessions get sessions => _sessions;
}

class _Setup {
  _Setup({String? session = 'main'})
    : harness = _Harness(
        _Sessions(const []),
        session: session,
        states: {?session: const ChatState(loading: false)},
        settings: const AppSettings(loaded: true, apiKey: testKey),
      ),
      carrier = referenceHost(now: DateTime.now());

  final ChatHarness harness;
  final FakeRpcCarrier carrier;
  final recents = MentionRecents(persist: false);
  late final client = DshClient.withCarrier(carrier);

  Future<void> pump(WidgetTester tester) async {
    usePhoneView(tester);
    mockClipboard(tester);
    await tester.pumpWidget(
      testApp(
        const ChatScreen(),
        overrides: [
          ...harness.overrides,
          operatingSystemProvider.overrideWithValue('android'),
          mentionSourceProvider.overrideWithValue(ClientMentionSource(client)),
          mentionRecentsProvider.overrideWithValue(recents),
          voiceBridgeProvider.overrideWithValue(FakeVoiceBridge(caps: VoiceCapabilities.none)),
        ],
      ),
    );
    await pumpFrames(tester, 8);
  }
}

void main() {
  late ComposerViews composer;
  setUp(() => composer = ComposerViews());
  setUpAll(loadTestFonts);
  late List<Map> renders;
  late List<MethodChannel> channels;
  late bool fail;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    renders = [];
    channels = [];
    fail = false;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      if (composer.create(args)) return args['id'];
      expect(args['viewType'], 'dsh/native/composer_palette');
      final created = MethodChannel('dsh/native/composer_palette/${args['id']}');
      channels.add(created);
      messenger.setMockMethodCallHandler(created, (call) async {
        expect(call.method, 'render');
        if (fail) throw PlatformException(code: 'render_failed');
        renders.add(call.arguments as Map);
        return null;
      });
      return channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });
  });

  Map model() => renders.last;
  int revision() => model()['revision'] as int;

  int rowIndex(String title) => (model()['rows'] as List).indexWhere((row) => '${row['title']}'.contains(title));

  Future<void> emit(WidgetTester tester, String method, Map args, {MethodChannel? channel}) async {
    final target = channel ?? channels.last;
    await messenger.handlePlatformMessage(target.name, target.codec.encodeMethodCall(MethodCall(method, args)), (_) {});
    await tester.pump();
  }

  Future<ChatHarness> slash(WidgetTester tester) async {
    final harness = ChatHarness(
      session: 's1',
      extra: [
        skillsProvider.overrideWith((ref, id) async => const [SkillInfo(name: 'code-review', description: 'Review')]),
      ],
    );
    usePhoneView(tester);
    mockClipboard(tester);
    await tester.pumpWidget(
      testApp(
        const ChatScreen(),
        overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await pumpFrames(tester, 8);
    return harness;
  }

  TextEditingController input(WidgetTester tester) => tester.widget<Composer>(find.byType(Composer).first).controller;

  Future<void> enter(WidgetTester tester, String text, {int? caret}) async {
    await composer.enterEditorText(tester, text, caret: caret);
    await pumpFrames(tester, 3);
  }

  TextEditingController mentionDraft(WidgetTester tester) =>
      tester.widget<Composer>(find.byType(Composer).first).controller;

  Future<void> typeMention(WidgetTester tester, String text) async {
    await composer.enterEditorText(tester, text);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    await tester.pump();
  }

  testWidgets('native selection follows the inset composer bevel and clears it without replacing the view', (
    tester,
  ) async {
    const pack = ThemePack(
      id: 'bevel',
      name: 'Bevel',
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, composerRadius: 16),
    );
    Future<void> pump(ThemePack? pack) async {
      await tester.pumpWidget(
        MaterialApp(
          themeAnimationDuration: Duration.zero,
          theme: buildLightTheme(themePack: pack),
          home: Scaffold(
            body: NativeComposerPalette(
              rows: const [
                ComposerPaletteRow({'kind': 'item', 'title': '/test', 'selected': true}),
              ],
              scope: 'picker',
              isCurrent: () => true,
            ),
          ),
        ),
      );
      await pumpFrames(tester, 8);
    }

    await pump(pack);
    expect(model()['cardStyle'], {'shape': 'bevel', 'radius': 5.0, 'width': 0.0, 'rim': 0, 'stroke': 0});
    final first = revision();
    await pump(null);
    expect(model().containsKey('cardStyle'), isFalse);
    expect(revision(), first);
    expect(channels, hasLength(1));
  });

  testWidgets('slash rejects stale and invalid picks before an immediate command', (tester) async {
    final harness = await slash(tester);
    await enter(tester, '/');
    final beforeFilter = revision();
    await enter(tester, '/comp');
    expect(model()['rows'], isNotEmpty);
    final compact = rowIndex('/compact');
    expect(compact, 0);
    expect(revision(), greaterThan(beforeFilter));
    for (final args in [
      {'revision': beforeFilter, 'index': compact},
      {'revision': revision(), 'index': -1},
      {'revision': revision(), 'index': 999},
      {'revision': revision(), 'index': 'bad'},
    ]) {
      await emit(tester, 'pick', args);
    }
    expect(harness.controllers['s1']!.commandLines, isEmpty);

    await emit(tester, 'pick', {'revision': revision(), 'index': compact});
    await pumpFrames(tester, 3);
    expect(harness.controllers['s1']!.commandLines, ['/compact']);
    expect(harness.controllers['s1']!.sent, isEmpty);
    expect(input(tester).text, isEmpty);
  });

  testWidgets('slash insertion completes the command instead of executing it', (tester) async {
    final harness = await slash(tester);
    await enter(tester, '/per');
    await emit(tester, 'pick', {'revision': revision(), 'index': rowIndex('/permission')});
    await pumpFrames(tester, 3);
    expect(input(tester).text, '/permission ');
    expect(harness.controllers['s1']!.commandLines, isEmpty);
    expect(find.byType(SlashPalette), findsNothing);
    await enter(tester, '/permission read-only');
    await composer.pick('send');
    await pumpFrames(tester, 3);
    expect(harness.controllers['s1']!.commandLines, ['/permission read-only']);
  });

  testWidgets('mention pick inserts a file chip and a later send uses the wire text', (tester) async {
    final setup = _Setup();
    await setup.pump(tester);
    await typeMention(tester, '看看 @mai');
    expect(rowIndex('main.dart'), greaterThan(0));
    final controller = mentionDraft(tester);
    controller.value = controller.value.copyWith(composing: const TextRange(start: 4, end: 7));
    await tester.pump();
    controller.clearComposing();
    await tester.pump();
    await emit(tester, 'pick', {'revision': revision(), 'index': rowIndex('main.dart')});
    await pumpFrames(tester, 3);
    expect(mentionDraft(tester).text, '看看 @lib/main.dart ');
    // Native Android editor renders text natively without Flutter WidgetSpans;
    // assert the controller still holds the picked mention as one atomic chip token.
    final tokens = (mentionDraft(tester) as MentionTextController).tokens;
    expect(tokens, hasLength(1));
    expect(tokens.single.kind, MentionKind.file);
    expect(tokens.single.label, 'main.dart');
    expect(setup.harness.controllers['main']!.sent, isEmpty);

    final draft = mentionDraft(tester);
    draft.value = TextEditingValue(
      text: '${draft.text}为什么报错',
      selection: TextSelection.collapsed(offset: draft.text.length + 4),
    );
    await tester.pump();
    await composer.pick('send');
    await pumpFrames(tester, 2);
    expect(setup.harness.controllers['main']!.sent, ['看看 @lib/main.dart 为什么报错']);
  });

  testWidgets('folder drill enters only files and folder pick creates a chip', (tester) async {
    final setup = _Setup();
    await setup.pump(tester);
    await typeMention(tester, '@');
    final heading = (model()['rows'] as List).indexWhere((row) => row['kind'] == 'heading');
    expect(heading, isNonNegative);
    await emit(tester, 'pick', {'revision': revision(), 'index': heading});
    await emit(tester, 'drill', {'revision': revision(), 'index': rowIndex('README.md')});
    expect(mentionDraft(tester).text, '@');
    await emit(tester, 'drill', {'revision': revision(), 'index': rowIndex('lib/')});
    await pumpFrames(tester, 3);
    expect(mentionDraft(tester).text, '@lib/');
    expect(rowIndex('main.dart'), isNonNegative);
    expect(rowIndex('对话'), -1);
    await emit(tester, 'pick', {'revision': revision(), 'index': rowIndex('ui/')});
    await pumpFrames(tester, 3);
    expect(mentionDraft(tester).text, '@lib/ui/ ');
    final tokens = (mentionDraft(tester) as MentionTextController).tokens;
    expect(tokens, hasLength(1));
    expect(tokens.single.kind, MentionKind.folder);
    expect(tokens.single.label, 'ui/');
  });

  testWidgets('failed native view retries with a new revision and detaches the old channel', (tester) async {
    final harness = await slash(tester);
    fail = true;
    await enter(tester, '/compact');
    expect(find.byKey(const ValueKey('native-composer-palette-retry')), findsOneWidget);
    final old = channels.single;
    fail = false;
    await tester.tap(find.byKey(const ValueKey('native-composer-palette-retry')));
    await pumpFrames(tester, 5);
    expect(channels, hasLength(2));
    expect(revision(), greaterThan(1));
    final compact = rowIndex('/compact');
    await emit(tester, 'pick', {'revision': 1, 'index': compact}, channel: old);
    expect(harness.controllers['s1']!.commandLines, isEmpty);
    await emit(tester, 'pick', {'revision': revision(), 'index': compact});
    await pumpFrames(tester, 3);
    expect(harness.controllers['s1']!.commandLines, ['/compact']);
  });
}
