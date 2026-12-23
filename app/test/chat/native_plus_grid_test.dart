import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/plugins/native/native_model.dart';
import 'package:dsh_app/plugins/native/native_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/widgets/plus_panel.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../plugins/native/support.dart' show FakeBridge, contributions, nativeOverrides, plugin;
import 'support/harness.dart';
import 'support/plus_grid.dart';

const _tools = [
  NativeAction(
    package: 'private.package.alpha',
    surface: NativeSurface.composerTools,
    id: 'private-action-a',
    label: '工具甲',
    icon: AppIcons.files,
    effects: [
      {'type': 'insert', 'text': 'private draft and token'},
    ],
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
  late PlusGridHarness grid;
  final choices = <PlusChoice?>[];
  final zh = lookupL10n(AppLocale.zhCN);
  var tools = _tools;

  setUp(() {
    grid = PlusGridHarness();
    choices.clear();
    tools = _tools;
  });

  Future<void> mount(
    WidgetTester tester, {
    bool dsh = true,
    bool files = true,
    bool generate = false,
    bool call = false,
    bool expectNative = true,
  }) async {
    usePhoneView(tester);
    final harness = ChatHarness(session: null);
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () async {
                final choice = await showPlusPanel(context, dsh: dsh, files: files, generate: generate, call: call);
                choices.add(choice);
              },
              child: const Text('打开菜单'),
            ),
          ),
        ),
        overrides: [
          ...harness.overrides,
          operatingSystemProvider.overrideWithValue('android'),
          nativeComposerToolsProvider.overrideWith((ref) => tools),
        ],
      ),
    );
    await tester.tap(find.text('打开菜单'));
    await pumpFrames(tester, 8);
    if (expectNative) expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(PlusTile), findsNothing);
  }

  Future<void> emit(WidgetTester tester, Object? arguments, {MethodChannel? channel, String method = 'pick'}) async {
    await grid.emit(arguments, channel: channel, method: method);
    await pumpFrames(tester, 8);
  }

  Future<void> pick(WidgetTester tester, int index) => emit(tester, {'revision': grid.revision, 'index': index});

  testWidgets('Android caps plugin tools after filtering and lets a drag over the grid scroll the sheet', (
    tester,
  ) async {
    usePhoneView(tester);
    tester.view.physicalSize = const Size(640, 560);
    final bridge = FakeBridge(
      contributions([
        for (var i = 0; i < 10; i++)
          {
            ...plugin('p$i'),
            'contributes': {
              'composer.tools': [
                {'ready': true, 'id': 'blank', 'label': '   '},
                {'ready': true, 'id': 'tool', 'label': '工具$i', 'icon': 'unknown-icon'},
              ],
            },
          },
      ]),
    );
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () async => choices.add(await showPlusPanel(context)),
              child: const Text('打开菜单'),
            ),
          ),
        ),
        overrides: [...nativeOverrides(bridge), operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await tester.tap(find.text('打开菜单'));
    await tester.pumpAndSettle();
    final visible = grid.tiles.skip(grid.model['builtinCount'] as int);
    expect(visible.map((tile) => tile['label']), [for (var i = 0; i < 8; i++) '工具$i']);
    expect(visible.map((tile) => tile['icon']), everyElement(AppIcons.plugin.codePoint));
    final view = find.byType(AndroidView);
    final scroll = Scrollable.of(tester.element(view)).position;
    final start = tester.getTopLeft(view) + const Offset(45, 65);
    await tester.dragFrom(start, const Offset(0, -80));
    await tester.pumpAndSettle();
    expect(scroll.pixels, greaterThan(0));
    expect(choices, isEmpty);
    await pick(tester, grid.tiles.length - 1);
    expect((choices.single as NativeToolChoice).action.package, 'p7');
  });

  testWidgets('Agent hides plugin tools and honors disabled builtins', (tester) async {
    await mount(tester, dsh: false, files: false);
    expect(grid.model['revision'], isA<int>());
    expect(grid.model['builtinCount'], 2);
    expect(grid.tiles.map((tile) => tile['label']), [zh.chatGallery, zh.chatTakePhoto]);
    expect(grid.model.toString(), isNot(contains('工具甲')));
    expect(grid.model.toString(), isNot(contains('工具乙')));
    await pick(tester, 2); // First plugin would occupy this index if leaked.
    expect(choices.length, 0);
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester, 1);
    expect(choices.length, 1);
    expect((choices.single as AttachChoice).source, AttachSource.camera);
    expect(tester.takeException(), isNull);
  });

  for (final index in [0, 1, 2, 3, 4]) {
    testWidgets('Agent all-builtins global index $index returns the corresponding choice', (tester) async {
      await mount(tester, dsh: false, generate: true, call: true);
      expect(grid.model['builtinCount'], 5);
      expect(grid.tiles.map((tile) => tile['label']), [
        zh.chatGallery,
        zh.chatTakePhoto,
        zh.chatFile,
        zh.mediaGenerateTile,
        zh.speechCallTile,
      ]);
      await pick(tester, index);
      expect(choices.length, 1);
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
      expect(grid.model['builtinCount'], 3);
      expect(grid.tiles.map((tile) => tile['label']), [
        zh.chatGallery,
        zh.chatTakePhoto,
        flags.generate ? zh.mediaGenerateTile : zh.speechCallTile,
      ]);
      await pick(tester, 2);
      expect(choices.single, flags.generate ? isA<GenerateChoice>() : isA<CallChoice>());
    });
  }

  for (final plugin in [0, 1]) {
    testWidgets('DSH appends tools and global plugin index $plugin resolves its Dart action', (tester) async {
      await mount(tester, files: false, generate: true);
      expect(grid.model['builtinCount'], 3);
      expect(grid.tiles.map((tile) => tile['label']), [
        zh.chatGallery,
        zh.chatTakePhoto,
        zh.mediaGenerateTile,
        '工具甲',
        '工具乙',
      ]);
      for (final tile in grid.tiles) {
        expect(tile.keys, unorderedEquals(['label', 'icon', 'fill', 'fg']));
        expect(tile['label'], isA<String>());
        expect(tile['fill'], isA<int>());
        expect(tile['fg'], isA<int>());
        expect(tile['icon'], isNotNull);
      }
      // Native needs presentation and indices, never plugin capabilities or payloads.
      final wire = grid.model.toString();
      for (final private in ['private.package', 'private-action', 'private draft', 'effects', 'composer.tools']) {
        expect(wire, isNot(contains(private)));
      }
      await pick(tester, (grid.model['builtinCount'] as int) + plugin);
      expect(choices.length, 1);
      expect((choices.single as NativeToolChoice).action, same(_tools[plugin]));
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('bad revisions, malformed and out-of-range picks leave a valid selection available', (tester) async {
    await mount(tester);
    final current = grid.revision;
    for (final args in <Object?>[
      null,
      {},
      {'revision': current - 1, 'index': 0},
      {'revision': current + 1, 'index': 0},
      {'revision': '$current', 'index': 0},
      {'revision': current, 'index': -1},
      {'revision': current, 'index': grid.tiles.length},
      {'revision': current, 'index': 99999},
      {'revision': current, 'index': '0'},
      {'revision': current, 'index': 0.5},
    ]) {
      await emit(tester, args);
      expect(choices, isEmpty);
      expect(find.byType(AndroidView), findsOneWidget);
    }
    await emit(tester, {'revision': current, 'index': 0}, method: 'unknown');
    expect(choices.length, 0);
    await pick(tester, 0);
    expect((choices.single as AttachChoice).source, AttachSource.gallery);
    expect(choices.length, 1);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a replaced plugin cannot inherit a pending pick even with the same label', (tester) async {
    await mount(tester);
    final container = ProviderScope.containerOf(tester.element(find.byType(AndroidView)));
    final old = grid.revision;
    final index = grid.model['builtinCount'] as int;
    const replacement = NativeAction(
      package: 'another.package',
      surface: NativeSurface.composerTools,
      id: 'another-id',
      label: '工具甲',
    );
    tools = const [replacement];
    container.invalidate(nativeComposerToolsProvider);
    await grid.pick(index);
    await pumpFrames(tester);
    expect(choices, isEmpty);
    expect(grid.revision, greaterThan(old));
    await emit(tester, {'revision': old, 'index': index});
    expect(choices, isEmpty);
    await pick(tester, index);
    expect((choices.single as NativeToolChoice).action, same(replacement));
  });

  testWidgets('a text scale update repaints the same actions without dropping an in-flight tap', (tester) async {
    await mount(tester);
    final before = grid.revision;
    final size = grid.model['labelSize'] as double;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    tester.platformDispatcher.textScaleFactorTestValue = 1.5;
    await pumpFrames(tester);
    expect(grid.model['labelSize'], greaterThan(size));
    expect(grid.revision, before);
    await emit(tester, {'revision': before, 'index': 0});
    expect((choices.single as AttachChoice).source, AttachSource.gallery);
  });

  testWidgets('Android tool revisions ignore equal replacements but reject changed effects', (tester) async {
    await mount(tester);
    final container = ProviderScope.containerOf(tester.element(find.byType(AndroidView)));
    final pluginIndex = grid.model['builtinCount'] as int;
    final originalRevision = grid.revision;
    final originalModel = grid.model;

    tools = [
      for (final tool in _tools)
        NativeAction(
          package: tool.package,
          surface: tool.surface,
          id: tool.id,
          label: tool.label,
          icon: tool.icon,
          effects: tool.effects,
        ),
    ];
    container.invalidate(nativeComposerToolsProvider);
    await pumpFrames(tester);
    expect(grid.revision, originalRevision);
    expect(grid.model, same(originalModel));
    await emit(tester, {'revision': originalRevision, 'index': pluginIndex});
    expect(choices, hasLength(1));
    expect((choices.single as NativeToolChoice).action, tools[0]);
    choices.clear();

    await tester.tap(find.text('打开菜单'));
    await pumpFrames(tester, 8);
    final beforeChangedEffect = grid.revision;
    tools = [
      NativeAction(
        package: _tools[0].package,
        surface: NativeSurface.composerTools,
        id: _tools[0].id,
        label: _tools[0].label,
        icon: _tools[0].icon,
        effects: const [
          {'type': 'insert', 'text': 'different effect'},
        ],
      ),
      _tools[1],
    ];
    container.invalidate(nativeComposerToolsProvider);
    await pumpFrames(tester);
    expect(grid.revision, greaterThan(beforeChangedEffect));
    await emit(tester, {'revision': beforeChangedEffect, 'index': pluginIndex});
    expect(choices, isEmpty);
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester, pluginIndex);
    expect((choices.single as NativeToolChoice).action, same(tools[0]));
    expect(tester.takeException(), isNull);
  });

  testWidgets('retired channel cannot choose from a reopened plus menu', (tester) async {
    await mount(tester);
    final retired = grid.channels.last;
    final oldRevision = grid.revision;
    await pick(tester, 0);
    await tester.tap(find.text('打开菜单'));
    await pumpFrames(tester, 8);
    expect(grid.channels, hasLength(2));
    await emit(tester, {'revision': oldRevision, 'index': 1}, channel: retired);
    expect(choices.length, 1);
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester, 1);
    expect(choices.length, 2);
    expect((choices.last as AttachChoice).source, AttachSource.camera);
    expect(tester.takeException(), isNull);
  });

  testWidgets('plus grid placeholder covers until first render ack, never recreates view, and picks work after lift', (
    tester,
  ) async {
    usePhoneView(tester);
    final messenger = tester.binding.defaultBinaryMessenger;
    Completer<void>? gate = Completer<void>();
    var creates = 0;
    late MethodChannel channel;
    Map? lastModel;
    final openedChannels = <MethodChannel>[];
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      creates++;
      final id = (call.arguments as Map)['id'];
      channel = MethodChannel('dsh/native/plus_grid/$id');
      openedChannels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          lastModel = request.arguments as Map;
          final pending = gate;
          if (pending != null) await pending.future;
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return id;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final c in openedChannels) {
        messenger.setMockMethodCallHandler(c, null);
      }
    });

    PlusChoice? picked;
    final harness = ChatHarness(session: null);
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () async => picked = await showPlusPanel(context, generate: true, call: true),
              child: const Text('打开菜单'),
            ),
          ),
        ),
        overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await tester.tap(find.text('打开菜单'));
    await pumpFrames(tester, 8);

    const coverKey = ValueKey('plus-grid-placeholder');
    expect(find.byKey(coverKey), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    final viewState = tester.state(find.byType(AndroidView));
    final estimatedHeight = tester.getSize(find.byType(AndroidView)).height;

    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(const MethodCall('height', 216.0)),
      (_) {},
    );
    await pumpFrames(tester, 2);
    expect(tester.getSize(find.byType(AndroidView)).height, 216.0);
    expect(find.byKey(coverKey), findsOneWidget);

    gate!.complete();
    gate = null;
    await pumpFrames(tester, 4);
    expect(find.byKey(coverKey), findsNothing);
    expect(tester.state(find.byType(AndroidView)), same(viewState));
    expect(tester.getSize(find.byType(AndroidView)).height, 216.0);
    expect(estimatedHeight, greaterThan(200));
    expect(creates, 1);

    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('pick', {'revision': lastModel!['revision'], 'index': 4})),
      (_) {},
    );
    await pumpFrames(tester, 8);
    expect(picked, isA<CallChoice>());
    expect(find.byType(AndroidView), findsNothing);
  });

  testWidgets('plus grid failure removes placeholder and retry replaces failed attempt', (tester) async {
    grid.failRender = true;
    await mount(tester, expectNative: false);
    const coverKey = ValueKey('plus-grid-placeholder');
    expect(find.byKey(coverKey), findsNothing);
    expect(find.byKey(const ValueKey('native-plus-grid-retry')), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);

    grid.failRender = false;
    await tester.tap(find.byKey(const ValueKey('native-plus-grid-retry')));
    await pumpFrames(tester, 8);
    expect(find.byKey(coverKey), findsNothing);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(grid.channels, hasLength(2));
    await pick(tester, 0);
    expect(choices.single, isA<AttachChoice>());
  });
}
