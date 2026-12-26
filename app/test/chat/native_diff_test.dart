import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/diff_page.dart';
import 'package:dsh_app/ui/chat/render/diff_view.dart';
import 'package:dsh_app/ui/chat/tool_view.dart';
import 'package:dsh_app/ui/chat/turn_summary.dart';
import 'package:dsh_app/ui/chat/widgets/change_card.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

const _name = 'dsh/native/change_diff';
const _availability = MethodChannel(_name);
const _lines = [
  DiffLine(DiffLineKind.context, ' same'),
  DiffLine(DiffLineKind.del, '-old'),
  DiffLine(DiffLineKind.add, '+new🙂'),
  DiffLine(DiffLineKind.add, '+'),
];
const _files = [
  FileChange(
    path: '/root/workspace/app/example.dart',
    created: false,
    added: 2,
    removed: 1,
    lines: _lines,
    edits: 1,
    lastCallId: 'not-for-display',
    hunks: [DiffHunk(edit: 1, oldStart: 12, newStart: 24, lines: _lines)],
  ),
  FileChange(
    path: '/root/workspace/lib/removed.dart',
    created: false,
    added: 0,
    removed: 0,
    lines: [],
    edits: 1,
    operationWithoutHunks: PatchFileOperation.deleted,
  ),
];

void main() {
  setUpAll(loadTestFonts);
  final channels = <MethodChannel>[];
  final cards = <MethodChannel>[];
  late Map card;
  late bool failCard;
  final renders = <Map>[];
  final batches = <Map>[];
  late Future<bool> Function() acceptBatch;
  final clipboard = <String>[];
  late Future<bool> Function() render;
  final android = [operatingSystemProvider.overrideWithValue('android')];
  final ios = [operatingSystemProvider.overrideWithValue('ios')];

  setUp(() {
    failCard = false;
    render = () async => true;
    acceptBatch = () async => true;
    final bus = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    bus.setMockMethodCallHandler(_availability, (call) async => call.method == 'available');
    bus.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') clipboard.add(call.arguments['text'] as String);
      return null;
    });
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      if (args['viewType'] == 'dsh/native/change_card') {
        final channel = MethodChannel("dsh/native/change_card/${args['id']}");
        cards.add(channel);
        bus.setMockMethodCallHandler(channel, (call) async {
          expect(call.method, 'render');
          if (failCard) throw PlatformException(code: 'card_failure');
          card = call.arguments as Map;
          return null;
        });
        return 1000 + cards.length;
      }
      expect(args['viewType'], _name);
      final channel = MethodChannel("$_name/${args['id']}");
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'rows') {
          batches.add(call.arguments as Map);
          return acceptBatch();
        }
        expect(call.method, 'render');
        renders.add(call.arguments as Map);
        return render();
      });
      return channels.length;
    });
    addTearDown(() {
      for (final channel in [
        _availability,
        SystemChannels.platform,
        SystemChannels.platform_views,
        ...channels,
        ...cards,
      ]) {
        bus.setMockMethodCallHandler(channel, null);
      }
      cards.clear();
      channels.clear();
      renders.clear();
      batches.clear();
      clipboard.clear();
    });
  });

  Future<void> action(
    WidgetTester tester,
    String method,
    int index, {
    bool wrap = true,
    int revision = 0,
    MethodChannel? from,
  }) async {
    final channel = from ?? channels.last;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, {'index': index, 'wrap': wrap, 'revision': revision})),
      (_) {},
    );
    await pumpFrames(tester);
  }

  Future<void> open(WidgetTester tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: ChangeCard(files: _files)),
        overrides: android,
      ),
    );
    await tester.pumpAndSettle();
    expect(card['rows'][1]['operation'], PatchFileOperation.deleted.label);
    expect(card.containsKey('added'), isFalse);
    await action(tester, 'open', 1, revision: card['revision'], from: cards.last);
    await tester.pumpAndSettle();
  }

  testWidgets('inline change card limits display data, honors theme, rejects stale taps and copies real paths', (
    tester,
  ) async {
    const pack = ThemePack(
      id: 'bevel-card',
      name: 'Bevel',
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel),
    );
    const newFile = FileChange(
      path: '/root/workspace/new.dart',
      created: true,
      added: 1,
      removed: 0,
      lines: [],
      edits: 1,
    );
    Future<void> show(List<FileChange> files) async {
      await tester.pumpWidget(
        testApp(
          Theme(
            data: buildLightTheme(themePack: pack),
            child: Scaffold(
              body: Column(children: [ChangeCard(files: files)]),
            ),
          ),
          overrides: android,
        ),
      );
      await tester.pumpAndSettle();
    }

    await show([_files.first, newFile, newFile, newFile]);
    expect(card['cardStyle']['shape'], 'bevel');
    expect(card['rows'], hasLength(3));
    expect(card['meta'], contains('1'));
    expect(card['added'], 5);
    expect(card['removed'], 1);
    expect(card['rows'][1]['created'], isTrue);
    expect(card['rows'][1]['suffix'], isNotEmpty);
    for (final hidden in ['not-for-display', '/root/workspace/', 'new🙂', 'hunks']) {
      expect(card.toString(), isNot(contains(hidden)));
    }
    final revision = card['revision'] as int;
    await action(tester, 'copy', 3, from: cards.single, revision: revision);
    await show([newFile]);
    expect(card['revision'], greaterThan(revision));
    await action(tester, 'open', 0, from: cards.single, revision: revision);
    await action(tester, 'copy', 0, from: cards.single, revision: revision);
    expect(clipboard, isEmpty);
    expect(channels, isEmpty);
    await action(tester, 'copy', 0, from: cards.single, revision: card['revision']);
    expect(clipboard, [newFile.path]);
    await tester.pump(const Duration(seconds: 3));
  });

  testWidgets('an inline card accepts natural height but leaves vertical dragging to the conversation', (tester) async {
    final scroll = ScrollController();
    addTearDown(scroll.dispose);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: ListView(
            controller: scroll,
            children: const [
              ChangeCard(files: _files),
              SizedBox(height: 1200),
            ],
          ),
        ),
        overrides: android,
      ),
    );
    await tester.pumpAndSettle();
    final view = find.byType(AndroidView);
    final channel = cards.single;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(const MethodCall('height', 286.0)),
      (_) {},
    );
    await tester.pumpAndSettle();
    expect(tester.getSize(view).height, 286);
    await tester.drag(view, const Offset(0, -100));
    await tester.pumpAndSettle();
    expect(scroll.offset, greaterThan(0));
    expect(clipboard, isEmpty);
    expect(channels, isEmpty);
  });

  testWidgets('inline native failure keeps retry on the card and drops retired actions', (tester) async {
    failCard = true;
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: ChangeCard(files: _files)),
        overrides: android,
      ),
    );
    await tester.pumpAndSettle();
    expect(find.textContaining('example.dart'), findsNothing);
    failCard = false;
    await tester.tap(find.byKey(const ValueKey('change-card-retry')));
    await tester.pumpAndSettle();
    expect(cards, hasLength(2));
    await action(tester, 'copy', 0, from: cards.first, revision: card['revision']);
    expect(clipboard, isEmpty);
  });

  testWidgets('change card opens the tapped file with numbered hunks and display data only', (tester) async {
    await open(tester);
    final page = renders.single;
    expect(page['index'], 1);
    expect(page['copyPath'], '复制路径');
    final files = page['files'] as List;
    expect(files.last['complete'], isFalse);
    expect(files.first.containsKey('rows'), isFalse);
    expect(batches.single, {'index': 1, 'revision': 0, 'rows': [], 'last': true});
    expect(files.first['name'], 'example.dart');
    expect(files.first['directory'], 'app');
    await action(tester, 'copyPatch', 1);
    await action(tester, 'copyPath', 0);
    await action(tester, 'state', -1);
    await action(tester, 'copyPath', 99);
    expect(clipboard, isEmpty);
    await action(tester, 'copyPath', 1);
    await action(tester, 'state', 0, revision: 1);
    expect((batches.last['rows'] as List).skip(1), [
      ['context', 'same', 12, 24],
      ['del', 'old', 13, null],
      ['add', 'new🙂', null, 25],
      ['add', '', null, 26],
    ]);
    expect(page.toString(), isNot(contains('not-for-display')));
    expect(page.toString(), isNot(contains('/root/workspace/')));
    expect(page.toString(), isNot(contains('--- a/')));
    await action(tester, 'copyPatch', 0, revision: 1);
    expect(clipboard, [_files.last.path, _files.first.patch]);
    expect(renders, hasLength(1));
  });

  final classpath = Platform.environment['DSH_DRAFT_CLASSPATH'];
  testWidgets('Kotlin accepts the change card sent through the Flutter codec', (tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(testApp(const ChangeDiffPage(files: _files), overrides: android));
    await tester.pumpAndSettle();
    final page = renders.single;
    const codec = StandardMethodCodec();
    String encode(String method, Map args) {
      final input = codec.encodeMethodCall(MethodCall(method, args));
      return base64Encode(input.buffer.asUint8List(input.offsetInBytes, input.lengthInBytes));
    }

    final result = await tester.runAsync(
      () => Process.run('java', [
        '-cp',
        classpath!,
        'NativeDiffReplay',
        encode('render', page),
        for (final batch in batches) encode('rows', batch),
      ]),
    );
    expect(result!.exitCode, 0, reason: result.stderr as String);
    final response = base64Decode((result.stdout as String).trim());
    expect(codec.decodeEnvelope(ByteData.sublistView(response)), [
      'example.dart',
      true,
      page['wrap'],
      (page['colors']['surface'] as int).toSigned(32),
      batches.single['rows'],
    ]);
  }, skip: classpath == null || classpath.isEmpty);

  testWidgets('wrap preference survives back and a dismissed view cannot copy from the new one', (tester) async {
    await open(tester);
    final old = channels.single;
    final wrap = renders.first['wrap'] as bool;
    await action(tester, 'state', 1, wrap: !wrap);
    await action(tester, 'back', 1, wrap: !wrap);
    await tester.pumpAndSettle();
    expect(find.byType(ChangeDiffPage), findsNothing);
    await action(tester, 'open', 0, revision: card['revision'], from: cards.last);
    await tester.pumpAndSettle();
    expect(renders.last['wrap'], !wrap);
    await action(tester, 'copyPath', 0, from: old);
    expect(clipboard, isEmpty);
    await action(tester, 'state', 0, wrap: wrap);
  });

  testWidgets('rejected catalog offers a native retry at the requested file', (tester) async {
    render = () async => false;
    await open(tester);
    expect(renders.single['index'], 1);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(PageView), findsNothing);
    render = () async => true;
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(channels, hasLength(2));
    expect(batches.single['index'], 1);
  });

  testWidgets('timeout retires the view even if Android later accepts the render', (tester) async {
    final pending = Completer<bool>();
    render = () => pending.future;
    await open(tester);
    await tester.pump(const Duration(seconds: 5));
    pending.complete(true);
    await tester.pumpAndSettle();
    expect(find.byType(FileDiffPane), findsNothing);
    expect(find.text('重试'), findsOneWidget);
    await action(tester, 'copyPath', 1);
    expect(clipboard, isEmpty);
  });

  testWidgets('a missing plugin never creates a platform view', (tester) async {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_availability, null);
    await open(tester);
    expect(channels, isEmpty);
    expect(find.byType(FileDiffPane), findsNothing);
    expect(find.text('重试'), findsOneWidget);
  });

  testWidgets('a short viewport keeps the native selection', (tester) async {
    await open(tester);
    await action(tester, 'state', 0, revision: 1);
    tester.view.physicalSize = const Size(1400, 600);
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    expect(channels, hasLength(1));
    await action(tester, 'copyPatch', 0, revision: 1);
    expect(clipboard, [_files.first.patch]);
  });

  testWidgets('large accessibility text stays native', (tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => MediaQuery(
            data: MediaQuery.of(context).copyWith(textScaler: const TextScaler.linear(1.5)),
            child: const ChangeDiffPage(files: _files),
          ),
        ),
        overrides: android,
      ),
    );
    await pumpFrames(tester);
    expect(channels, hasLength(1));
    expect(find.byType(FileDiffPane), findsNothing);
  });

  testWidgets('large catalogs send only the selected file body', (tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(ChangeDiffPage(files: List.filled(129, _files.first), initialIndex: 128), overrides: android),
    );
    await tester.pumpAndSettle();
    expect(renders.single['files'], hasLength(129));
    expect(batches.single['index'], 128);
  });

  testWidgets('late rejection after A to B to A cannot retire the current selection', (tester) async {
    final pending = Completer<bool>();
    acceptBatch = () => pending.future;
    await open(tester);
    acceptBatch = () async => true;
    await action(tester, 'state', 0, revision: 1);
    await action(tester, 'state', 1, revision: 2);
    await action(tester, 'state', 0, revision: 1);
    pending.complete(false);
    await tester.pumpAndSettle();
    expect(batches.map((b) => b['index']), [1, 0, 1]);
    expect(find.byType(AndroidView), findsOneWidget);
    await action(tester, 'copyPath', 1, revision: 2);
    expect(clipboard, [_files.last.path]);
  });

  testWidgets('batch rejection retries selected file and drops old actions', (tester) async {
    await open(tester);
    acceptBatch = () async => false;
    await action(tester, 'state', 0, revision: 1, wrap: false);
    await tester.pumpAndSettle();
    expect(find.byType(FileDiffPane), findsNothing);
    acceptBatch = () async => true;
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(renders.last['index'], 0);
    expect(renders.last['wrap'], isFalse);
    expect(batches.last['revision'], 0);
    await action(tester, 'copyPatch', 0, from: channels.first, revision: 1);
    expect(clipboard, isEmpty);
  });

  testWidgets('bounded batches keep all rows, line numbers and surrogate pairs', (tester) async {
    usePhoneView(tester);
    final long = '${'x' * 15999}🙂${'y' * 240000}';
    final lines = [DiffLine(DiffLineKind.add, '+$long'), ...List.filled(12000, const DiffLine(DiffLineKind.add, '+z'))];
    final file = FileChange(
      path: 'large',
      created: true,
      added: lines.length,
      removed: 0,
      edits: 1,
      lines: lines,
      hunks: [DiffHunk(lines: lines, edit: 1, newStart: 40)],
    );
    await tester.pumpWidget(testApp(ChangeDiffPage(files: [file]), overrides: android));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    expect(batches.length, greaterThan(24));
    for (final batch in batches) {
      final rows = batch['rows'] as List;
      expect(rows.length, lessThanOrEqualTo(512));
      expect(rows.fold<int>(0, (sum, r) => sum + (r[1] as String).length), lessThanOrEqualTo(64000));
      expect(batch['last'], identical(batch, batches.last));
    }
    final rows = batches.expand((b) => b['rows'] as List);
    expect(rows.first[3], 40);
    expect(rows.skip(1).first[3], isNull);
    expect(rows.last[3], 12040);
    expect(rows.map((r) => r[1]).join(), '$long${'z' * 12000}');
  });

  testWidgets('non-Android keeps Flutter ChangeDiffPage without AndroidView', (tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(testApp(const ChangeDiffPage(files: _files), overrides: ios));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(FileDiffPane), findsOneWidget);
    expect(channels, isEmpty);
  });
}
