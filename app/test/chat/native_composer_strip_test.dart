import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/chat_state.dart' show SendMode;
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/native_composer_strip.dart';
import 'package:dsh_app/ui/chat/media/generate_mode.dart';
import 'package:dsh_app/ui/chat/voice/voice_bridge.dart';
import 'package:dsh_app/ui/chat/voice/voice_controller.dart';
import 'package:dsh_app/ui/chat/widgets/attachments.dart';
import 'package:dsh_app/ui/chat/widgets/quote_chip.dart';
import 'package:dsh_app/ui/chat/widgets/send_mode.dart';
import 'package:dsh_app/ui/hive/hive_bits.dart';
import 'package:dsh_app/ui/hive/hive_files.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/composer_fakes.dart';
import 'support/composer_views.dart';
import 'support/harness.dart';

/// Real decoding lives outside the fake clock; let it land, then rebuild.
Future<void> decodePreviews(WidgetTester tester) async {
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
  await pumpFrames(tester);
}

/// A solid 4×3 PNG, generated so two drafts can carry different pixels.
Future<Uint8List> solidPng(WidgetTester tester, int color) async => (await tester.runAsync(() async {
  final recorder = ui.PictureRecorder();
  ui.Canvas(recorder).drawColor(Color(color), ui.BlendMode.src);
  final picture = recorder.endRecording();
  final image = await picture.toImage(4, 3);
  final bytes = (await image.toByteData(format: ui.ImageByteFormat.png))!.buffer.asUint8List();
  image.dispose();
  picture.dispose();
  return bytes;
}))!;

void main() {
  late ComposerViews views;
  setUp(() => views = ComposerViews()..install());

  Future<void> show(WidgetTester tester, Widget body) async {
    await tester.pumpWidget(
      testApp(Scaffold(body: body), overrides: [operatingSystemProvider.overrideWithValue('android')]),
    );
    await pumpFrames(tester);
  }

  test('draft previews bound the longer edge, avoid upscaling and tolerate broken data', () async {
    for (final (w, h, x, y) in [(640, 320, 160, 80), (2, 640, 1, 160), (16, 12, 16, 12)]) {
      final recorder = ui.PictureRecorder();
      ui.Canvas(recorder).drawColor(const Color(0xffaabbcc), ui.BlendMode.src);
      final picture = recorder.endRecording();
      final original = await picture.toImage(w, h);
      final bytes = await original.toByteData(format: ui.ImageByteFormat.png);
      original.dispose();
      picture.dispose();
      final preview = await composerPreview(bytes!.buffer.asUint8List());
      final header = ByteData.sublistView(preview!);
      expect((header.getUint32(16), header.getUint32(20)), (x, y));
    }
    expect(await composerPreview(Uint8List.fromList([1, 2, 3])), isNull);
  });

  testWidgets('a replaced draft file at the same index rejects old removal and sends no file bytes', (tester) async {
    final first = DraftAttachment(name: 'note.txt', bytes: Uint8List.fromList([42, 43, 44]));
    final second = DraftAttachment(name: 'note.txt', bytes: Uint8List.fromList([45, 46, 47]));
    final removed = <DraftAttachment>[];
    Widget tray(DraftAttachment item) => ComposerTray(
      items: [item],
      onRemove: removed.add,
      labels: const [FrameLabel(text: '首帧', dimmed: true)],
    );
    await show(tester, tray(first));
    final before = views.model('draft');
    final item = before['items'].single as Map;
    expect(item['badge'], '首帧');
    expect(item['dimmed'], true);
    expect(item.values.whereType<Uint8List>(), isEmpty);
    await show(tester, tray(second));
    await views.pick('draft', index: 0, method: 'remove', revision: before['revision']);
    await views.pick('draft', index: -1, method: 'remove');
    expect(removed, isEmpty);
    await views.pick('draft', index: 0, method: 'remove', event: 5);
    await views.pick('draft', index: 0, method: 'remove', event: 5);
    expect(removed, [second]);
  });

  testWidgets('a failed strip channel shows retry and resends the image preview on a fresh channel', (tester) async {
    final bytes = await solidPng(tester, 0xff336699);
    final preview = (await tester.runAsync(() => composerPreview(bytes)))!;
    final image = DraftAttachment(name: 'cat.png', bytes: bytes, mediaType: 'image/png');
    final removed = <DraftAttachment>[];
    views.fail = true;
    await show(tester, ComposerTray(items: [image], onRemove: removed.add));
    await decodePreviews(tester);
    expect(find.byKey(const ValueKey('native-draft-retry')), findsOneWidget);
    expect(views.models, isEmpty);
    views.fail = false;
    await tester.tap(find.byKey(const ValueKey('native-draft-retry')));
    await decodePreviews(tester);
    expect(find.byKey(const ValueKey('native-draft-retry')), findsNothing);
    final model = views.model('draft');
    expect(model['revision'], greaterThan(0));
    final item = (model['items'] as List).single as Map;
    expect(item['image'], isTrue);
    expect(item['preview'], orderedEquals(preview));
    await views.pick('draft', index: 0, method: 'remove', event: 1);
    expect(removed, [image]);
    expect(tester.takeException(), isNull);
  });

  testWidgets('retry after a failed update resends every preview on the bumped revision and resets events', (
    tester,
  ) async {
    final bytesA = await solidPng(tester, 0xffcc3344);
    final bytesB = await solidPng(tester, 0xff228855);
    final previewA = (await tester.runAsync(() => composerPreview(bytesA)))!;
    final previewB = (await tester.runAsync(() => composerPreview(bytesB)))!;
    final file = DraftAttachment(name: 'report.pdf', bytes: Uint8List.fromList([1, 2, 3, 4]));
    final first = DraftAttachment(name: 'a.png', bytes: bytesA, mediaType: 'image/png');
    final added = DraftAttachment(name: 'b.png', bytes: bytesB, mediaType: 'image/png');
    final removed = <DraftAttachment>[];
    Widget tray(List<DraftAttachment> items) => ComposerTray(items: items, onRemove: removed.add);
    await show(tester, tray([file, first]));
    await decodePreviews(tester);
    final before = views.model('draft')['revision'] as int;
    final old = views.channel('draft');
    expect(((views.model('draft')['items'] as List)[1] as Map)['preview'], orderedEquals(previewA));
    await views.pick('draft', index: 0, method: 'remove', event: 9);
    expect(removed, [file]);
    views.fail = true;
    await show(tester, tray([file, first, added]));
    expect(find.byKey(const ValueKey('native-draft-retry')), findsOneWidget);
    views.fail = false;
    await tester.tap(find.byKey(const ValueKey('native-draft-retry')));
    await decodePreviews(tester);
    final fresh = views.channel('draft');
    expect(fresh, isNot(same(old)));
    final model = views.model('draft');
    expect(model['revision'], greaterThan(before));
    final items = (model['items'] as List).cast<Map>();
    expect(items, hasLength(3));
    expect(items[0].containsKey('preview'), isFalse);
    expect(items[1]['preview'], orderedEquals(previewA));
    expect(items[2]['preview'], orderedEquals(previewB));
    // The retired channel cannot act, and the retry reset the event sequence.
    await views.pick('draft', target: old, method: 'remove', event: 10);
    expect(removed, [file]);
    await views.pick('draft', index: 2, method: 'remove', event: 1);
    expect(removed, [file, added]);
    expect(tester.takeException(), isNull);
  });

  testWidgets('unsupported label widgets stay native without a badge instead of falling back', (tester) async {
    final file = DraftAttachment(name: 'notes.txt', bytes: Uint8List.fromList([65]));
    await show(tester, ComposerTray(items: [file], onRemove: (_) {}, labels: const [Text('other')]));
    final item = views.model('draft')['items'].single as Map;
    expect(item.containsKey('badge'), isFalse);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.text('notes.txt'), findsNothing);
    expect(find.byKey(const ValueKey('native-draft-retry')), findsNothing);
  });

  testWidgets('quote is masked before render and an outgoing tray cannot clear its replacement', (tester) async {
    var removed = 0;
    const token = 'sk-123456789012345678901234567890123456';
    await show(tester, ClosingTrayChild(QuoteChip(quote: 'hello $token', onRemove: () => removed++)));
    expect(views.model('quote').toString(), isNot(contains(token)));
    await views.pick('quote', index: 0, method: 'remove');
    expect(removed, 1);
    await show(tester, const ClosingTrayChild(null));
    await views.pick('quote', index: 0, method: 'remove');
    expect(removed, 1);
  });

  testWidgets('send toolbar preserves the offered modes and dictation', (tester) async {
    final picked = <SendMode>[];
    var more = 0;
    await show(tester, SendModeToolbar(modes: const {SendMode.queue}, onPick: picked.add, onDictate: () => more++));
    expect(views.model('modes')['items'], hasLength(2));
    await views.pick('modes', index: 0);
    await views.pick('modes', index: 1);
    expect(picked, [SendMode.queue]);
    expect(more, 1);
  });

  testWidgets('reopening the same send choices retires the previous native event', (tester) async {
    final picked = <SendMode>[];
    Widget toolbar(Object scope) => SendModeToolbar(scope: scope, modes: const {SendMode.queue}, onPick: picked.add);
    await show(tester, toolbar('first draft'));
    final previous = views.model('modes')['revision'] as int;
    await show(tester, toolbar('second draft'));
    expect(views.model('modes').toString(), isNot(contains('second draft')));
    await views.pick('modes', index: 0, revision: previous);
    expect(picked, isEmpty);
    await views.pick('modes', index: 0);
    expect(picked, [SendMode.queue]);
  });

  testWidgets('microphone, voice levels, stop, cancel and send stay bound to a single draft', (tester) async {
    final input = TextEditingController();
    final bridge = FakeVoiceBridge();
    final voice = VoiceInputController(
      input: input,
      bridge: bridge,
      client: () => null,
      modelReady: () => false,
      observeLifecycle: false,
    );
    addTearDown(input.dispose);
    addTearDown(voice.dispose);
    var sent = 0;
    await show(
      tester,
      Composer(controller: input, voice: voice, connected: true, running: false, onSend: () => sent++, onStop: () {}),
    );
    await views.pick('mic');
    await pumpFrames(tester);
    expect(voice.phase, VoicePhase.listening);
    expect(views.models.values.any((m) => m['levels'] is List), true);
    bridge.emit(const VoicePartial('dictated'));
    await pumpFrames(tester);
    await views.pick('cancelVoice');
    await pumpFrames(tester);
    expect(input.text, isEmpty);
    await views.pick('mic');
    await pumpFrames(tester);
    await views.pick('stopVoice');
    await pumpFrames(tester);
    expect(bridge.calls, contains('stop'));
    bridge.emit(const VoiceFinal('ready'));
    await pumpFrames(tester);
    expect(input.text, 'ready');
    expect(views.models.toString(), isNot(contains('ready')));
    expect(sent, 0);
    await views.pick('send');
    expect(sent, 1);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Hive uses the same keys and removal while sending only through its own callback', (tester) async {
    final sent = <String>[];
    final removed = <DraftAttachment>[];
    final file = DraftAttachment(name: 'hive.txt', bytes: Uint8List(12));
    await show(
      tester,
      Column(
        children: [
          HiveFileTray(files: [file], onRemove: removed.add),
          HiveInput(
            hint: 'message',
            onSend: (text) async {
              sent.add(text);
              return true;
            },
          ),
        ],
      ),
    );
    await views.pick('hive', index: 0, method: 'remove');
    expect(removed, [file]);
    await tester.enterText(find.byType(TextField), 'test hive');
    await pumpFrames(tester);
    await views.pick('send');
    await pumpFrames(tester);
    expect(sent, ['test hive']);
  });
}
