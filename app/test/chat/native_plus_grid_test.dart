import 'package:dsh_app/desktop/platform.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/plugins/native/native_model.dart';
import 'package:dsh_app/plugins/native/native_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/widgets/plus_panel.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

const _type = 'dsh/native/plus_grid';
const _tools = [
  NativeAction(
    package: 'private.package.alpha',
    surface: NativeSurface.composerTools,
    id: 'private-action-a',
    label: '工具甲',
    icon: AppIcons.files,
    effects: [{'type': 'insert', 'text': 'private draft and token'}],
  ),
  NativeAction(
    package: 'private.package.beta',
    surface: NativeSurface.composerTools,
    id: 'private-action-b',
    label: '工具乙',
  ),
];

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final channels = <MethodChannel>[];
  final renders = <Map>[];
  final choices = <PlusChoice?>[];
  var completed = 0;
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() {
    final previousDesktop = debugDesktop;
    debugDesktop = false;
    addTearDown(() => debugDesktop = previousDesktop);
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], _type);
      final channel = MethodChannel('$_type/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        renders.add(call.arguments as Map);
        return null;
      });
      return args['id'];
    });
  });

  tearDown(() {
    bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
    for (final channel in channels) {
      bus.setMockMethodCallHandler(channel, null);
    }
    channels.clear();
    renders.clear();
    choices.clear();
    completed = 0;
  });

  Map model() => renders.last;
  List<Map> tiles() => (model()['tiles'] as List).cast<Map>();
  int revision() => model()['revision'] as int;

  Future<void> mount(
    WidgetTester tester, {
    bool dsh = true,
    bool files = true,
    bool generate = false,
    bool call = false,
  }) async {
    usePhoneView(tester);
    final harness = ChatHarness(session: null);
    await tester.pumpWidget(testApp(
      Builder(builder: (context) => Scaffold(
        body: TextButton(
          onPressed: () async {
            final choice = await showPlusPanel(
              context, dsh: dsh, files: files, generate: generate, call: call,
            );
            completed++;
            choices.add(choice);
          },
          child: const Text('打开菜单'),
        ),
      )),
      overrides: [
        ...harness.overrides,
        operatingSystemProvider.overrideWithValue('android'),
        nativeComposerToolsProvider.overrideWithValue(_tools),
      ],
    ));
    await tester.tap(find.text('打开菜单'));
    await pumpFrames(tester, 8);
    expect(renders, isNotEmpty);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(PlusTile), findsNothing);
  }

  Future<void> emit(WidgetTester tester, Object? arguments, {MethodChannel? channel, String method = 'pick'}) async {
    final target = channel ?? channels.last;
    await bus.handlePlatformMessage(
      target.name, target.codec.encodeMethodCall(MethodCall(method, arguments)), (_) {},
    );
    await pumpFrames(tester, 8);
  }

  Future<void> pick(WidgetTester tester, int index) => emit(tester, {'revision': revision(), 'index': index});

  testWidgets('Agent hides plugin tools and honors disabled builtins', (tester) async {
    await mount(tester, dsh: false, files: false);
    expect(model()['revision'], isA<int>());
    expect(model()['builtinCount'], 2);
    expect(tiles().map((tile) => tile['label']), [zh.chatGallery, zh.chatTakePhoto]);
    expect(model().toString(), isNot(contains('工具甲')));
    expect(model().toString(), isNot(contains('工具乙')));
    await pick(tester, 2); // First plugin would occupy this index if leaked.
    expect(completed, 0);
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester, 1);
    expect(completed, 1);
    expect((choices.single as AttachChoice).source, AttachSource.camera);
    expect(tester.takeException(), isNull);
  });

  for (final index in [0, 1, 2, 3, 4]) {
    testWidgets('Agent all-builtins global index $index returns the corresponding choice', (tester) async {
      await mount(tester, dsh: false, generate: true, call: true);
      expect(model()['builtinCount'], 5);
      expect(tiles().map((tile) => tile['label']), [
        zh.chatGallery, zh.chatTakePhoto, zh.chatFile, zh.mediaGenerateTile, zh.speechCallTile,
      ]);
      await pick(tester, index);
      expect(completed, 1);
      switch (index) {
        case 0:
          expect((choices.single as AttachChoice).source, AttachSource.gallery);
        case 1:
          expect((choices.single as AttachChoice).source, AttachSource.camera);
        case 2:
          expect((choices.single as AttachChoice).source, AttachSource.files);
        case 3:
          expect(choices.single, isA<GenerateChoice>());
        case 4:
          expect(choices.single, isA<CallChoice>());
      }
      expect(find.byType(AndroidView), findsNothing);
      expect(tester.takeException(), isNull);
    });
  }

  for (final flags in [(generate: true, call: false), (generate: false, call: true)]) {
    testWidgets('builtin flags independently control generation and call: $flags', (tester) async {
      await mount(tester, dsh: false, files: false, generate: flags.generate, call: flags.call);
      expect(model()['builtinCount'], 3);
      expect(tiles().map((tile) => tile['label']), [
        zh.chatGallery, zh.chatTakePhoto, flags.generate ? zh.mediaGenerateTile : zh.speechCallTile,
      ]);
      await pick(tester, 2);
      expect(choices.single, flags.generate ? isA<GenerateChoice>() : isA<CallChoice>());
    });
  }

  for (final plugin in [0, 1]) {
    testWidgets('DSH appends tools and global plugin index $plugin resolves its Dart action', (tester) async {
      await mount(tester, files: false, generate: true);
      expect(model()['builtinCount'], 3);
      expect(tiles().map((tile) => tile['label']), [
        zh.chatGallery, zh.chatTakePhoto, zh.mediaGenerateTile, '工具甲', '工具乙',
      ]);
      for (final tile in tiles()) {
        expect(tile.keys, unorderedEquals(['label', 'icon', 'fill', 'fg']));
        expect(tile['label'], isA<String>());
        expect(tile['fill'], isA<int>());
        expect(tile['fg'], isA<int>());
        expect(tile['icon'], isNotNull);
      }
      // Native needs presentation and indices, never plugin capabilities or payloads.
      final wire = model().toString();
      for (final private in ['private.package', 'private-action', 'private draft', 'effects', 'composer.tools']) {
        expect(wire, isNot(contains(private)));
      }
      await pick(tester, (model()['builtinCount'] as int) + plugin);
      expect(completed, 1);
      expect((choices.single as NativeToolChoice).action, same(_tools[plugin]));
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('bad revisions, malformed and out-of-range picks leave a valid selection available', (tester) async {
    await mount(tester);
    final current = revision();
    for (final args in <Object?>[
      null,
      {},
      {'revision': current - 1, 'index': 0},
      {'revision': current + 1, 'index': 0},
      {'revision': '$current', 'index': 0},
      {'revision': current, 'index': -1},
      {'revision': current, 'index': tiles().length},
      {'revision': current, 'index': 99999},
      {'revision': current, 'index': '0'},
      {'revision': current, 'index': 0.5},
    ]) {
      await emit(tester, args);
      expect(completed, 0);
      expect(choices, isEmpty);
      expect(find.byType(AndroidView), findsOneWidget);
    }
    await emit(tester, {'revision': current, 'index': 0}, method: 'unknown');
    expect(completed, 0);
    await pick(tester, 0);
    expect((choices.single as AttachChoice).source, AttachSource.gallery);
    expect(completed, 1);
    expect(tester.takeException(), isNull);
  });

  testWidgets('retired channel cannot choose from a reopened plus menu', (tester) async {
    await mount(tester);
    final retired = channels.last;
    final oldRevision = revision();
    await pick(tester, 0);
    await tester.tap(find.text('打开菜单'));
    await pumpFrames(tester, 8);
    expect(channels, hasLength(2));
    await emit(tester, {'revision': oldRevision, 'index': 1}, channel: retired);
    expect(completed, 1);
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester, 1);
    expect(completed, 2);
    expect((choices.last as AttachChoice).source, AttachSource.camera);
    expect(tester.takeException(), isNull);
  });
}
