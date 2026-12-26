import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/horizontal_drag_region.dart';
import 'package:dsh_app/ui/chat/native_composer_editor.dart';
import 'package:dsh_app/ui/shell/drawer_drag.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/composer_views.dart';
import 'support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  group('model and wire parsers', () {
    test('model carries text, selection, composing and monotonic metadata', () {
      const value = TextEditingValue(
        text: '你好世界',
        selection: TextSelection(baseOffset: 3, extentOffset: 1),
        composing: TextRange(start: 0, end: 2),
      );
      final model = nativeComposerEditorModel(
        viewEpoch: 4,
        revision: 9,
        externalRevision: 3,
        ackInputSeq: 12,
        value: value,
        hint: '输入…',
        readOnly: true,
        focused: true,
        focusRequest: 2,
        maxLines: 5,
        expands: false,
        fontSize: 22.5,
        lineHeight: 1.45,
        verticalPadding: 4,
        textColor: const Color(0xFF112233),
        hintColor: const Color(0xFF445566),
        cursorColor: const Color(0xFF778899),
        contentMimeTypes: nativeComposerContentMimeTypes,
      );
      expect(model['viewEpoch'], 4);
      expect(model['revision'], 9);
      expect(model['externalRevision'], 3);
      expect(model['ackInputSeq'], 12);
      expect(model['text'], '你好世界');
      expect(model['selectionBase'], 3);
      expect(model['selectionExtent'], 1);
      expect(model['composingStart'], 0);
      expect(model['composingEnd'], 2);
      expect(model['readOnly'], true);
      expect(model['maxLines'], 5);
      expect(model['contentMimeTypes'], ['image/png', 'image/jpeg', 'image/gif', 'image/webp']);
      expect(model['textColor'], 0xFF112233);
    });

    test('model normalizes invalid selection and collapsed composing', () {
      final model = nativeComposerEditorModel(
        viewEpoch: 1,
        revision: 1,
        externalRevision: 1,
        ackInputSeq: 0,
        value: const TextEditingValue(text: 'ab', selection: TextSelection.collapsed(offset: -1)),
        hint: '',
        readOnly: false,
        focused: false,
        focusRequest: 0,
        maxLines: 0,
        expands: true,
        fontSize: 15,
        lineHeight: 1.45,
        verticalPadding: 4,
        textColor: const Color(0xFF000000),
        hintColor: const Color(0xFF111111),
        cursorColor: const Color(0xFF222222),
        contentMimeTypes: const [],
      );
      expect(model['selectionBase'], -1);
      expect(model['selectionExtent'], -1);
      expect(model['composingStart'], -1);
      expect(model['composingEnd'], -1);
      expect(model['maxLines'], 1);
      expect(model['contentMimeTypes'], isEmpty);
    });

    test('parseNativeComposerEdit enforces method, epoch and fields', () {
      MethodCall call(Map args, [String method = 'edit']) => MethodCall(method, args);
      final base = {
        'viewEpoch': 3,
        'inputSeq': 2,
        'text': '中文草稿',
        'selectionBase': 1,
        'selectionExtent': 3,
        'composingStart': 0,
        'composingEnd': 2,
      };
      final parsed = parseNativeComposerEdit(call(base), expectedViewEpoch: 3)!;
      expect(parsed.inputSeq, 2);
      expect(parsed.value.text, '中文草稿');
      expect(parsed.value.selection.baseOffset, 1);
      expect(parsed.value.selection.extentOffset, 3);
      expect(parsed.value.composing, const TextRange(start: 0, end: 2));

      expect(parseNativeComposerEdit(call(base), expectedViewEpoch: 4), isNull);
      expect(parseNativeComposerEdit(call(base, 'other'), expectedViewEpoch: 3), isNull);
      expect(parseNativeComposerEdit(call({...base, 'inputSeq': 0}), expectedViewEpoch: 3), isNull);
      expect(parseNativeComposerEdit(call({...base, 'selectionBase': 'x'}), expectedViewEpoch: 3), isNull);

      final clamped = parseNativeComposerEdit(
        call({...base, 'selectionBase': 99, 'selectionExtent': 99, 'composingEnd': 99}),
        expectedViewEpoch: 3,
      )!;
      expect(clamped.value.selection, const TextSelection.collapsed(offset: 4));
      expect(clamped.value.composing.isValid, isFalse);
    });

    test('parseNativeComposerContent enforces allowed mime, epoch and non-empty bytes', () {
      final bytes = Uint8List.fromList([1, 2, 3, 4]);
      final valid = MethodCall('contentInserted', {
        'viewEpoch': 5,
        'mimeType': 'image/webp',
        'uri': 'content://x/y',
        'data': bytes,
      });
      final parsed = parseNativeComposerContent(
        valid,
        expectedViewEpoch: 5,
        allowedMimeTypes: nativeComposerContentMimeTypes,
      )!;
      expect(parsed.mimeType, 'image/webp');
      expect(parsed.uri, 'content://x/y');
      expect(parsed.data, bytes);

      expect(
        parseNativeComposerContent(valid, expectedViewEpoch: 6, allowedMimeTypes: nativeComposerContentMimeTypes),
        isNull,
      );
      expect(
        parseNativeComposerContent(
          MethodCall('contentInserted', {
            'viewEpoch': 5,
            'mimeType': 'image/bmp',
            'uri': 'content://x/y',
            'data': bytes,
          }),
          expectedViewEpoch: 5,
          allowedMimeTypes: nativeComposerContentMimeTypes,
        ),
        isNull,
      );
      expect(
        parseNativeComposerContent(
          MethodCall('contentInserted', {
            'viewEpoch': 5,
            'mimeType': 'image/png',
            'uri': 'content://x/y',
            'data': Uint8List(0),
          }),
          expectedViewEpoch: 5,
          allowedMimeTypes: nativeComposerContentMimeTypes,
        ),
        isNull,
      );
    });
  });

  group('native widget sync and lifecycle', () {
    late ComposerViews views;
    late TextEditingController input;

    setUp(() {
      views = ComposerViews()..install();
      input = TextEditingController();
      addTearDown(input.dispose);
    });

    Future<void> pumpEditor(
      WidgetTester tester, {
      String hint = '输入提示',
      bool readOnly = false,
      bool expands = false,
      int maxLines = 6,
      double fontSize = 15,
      ValueChanged<String>? onEdit,
      ValueChanged<KeyboardInsertedContent>? onContentInserted,
      FocusNode? focusNode,
      MediaQueryData? mediaQuery,
    }) async {
      final editor = NativeComposerEditor(
        controller: input,
        focusNode: focusNode,
        hint: hint,
        readOnly: readOnly,
        expands: expands,
        maxLines: maxLines,
        fontSize: fontSize,
        textColor: const Color(0xFF101010),
        hintColor: const Color(0xFF666666),
        cursorColor: const Color(0xFF0066FF),
        onEdit: onEdit,
        onContentInserted: onContentInserted,
      );
      Widget child = Align(
        alignment: Alignment.topLeft,
        child: SizedBox(width: 320, child: editor),
      );
      if (expands) {
        child = SizedBox(width: 320, height: 260, child: editor);
      }
      if (mediaQuery != null) child = MediaQuery(data: mediaQuery, child: child);
      await tester.pumpWidget(testApp(Scaffold(body: Center(child: child))));
      await pumpFrames(tester);
    }

    testWidgets('Dart external edits and native edits sync without echo resets or loops', (tester) async {
      final editedTexts = <String>[];
      input.value = const TextEditingValue(text: '初始', selection: TextSelection.collapsed(offset: 2));
      await pumpEditor(tester, onEdit: editedTexts.add);

      final initialModel = views.editorModel;
      expect(initialModel['text'], '初始');
      expect(initialModel['selectionBase'], 2);
      expect(initialModel['externalRevision'], 1);
      expect(initialModel['revision'], greaterThan(0));

      // Dart -> native external update advances externalRevision and revision.
      input.value = const TextEditingValue(
        text: '外部替换',
        selection: TextSelection(baseOffset: 1, extentOffset: 3),
        composing: TextRange(start: 1, end: 3),
      );
      await pumpFrames(tester, 3);
      final externalModel = views.editorModel;
      expect(externalModel['text'], '外部替换');
      expect(externalModel['selectionBase'], 1);
      expect(externalModel['selectionExtent'], 3);
      expect(externalModel['composingStart'], 1);
      expect(externalModel['composingEnd'], 3);
      expect(externalModel['externalRevision'], greaterThan(initialModel['externalRevision'] as int));

      // Android -> Dart native input with Chinese IME composing applies once.
      final extBeforeNative = views.editorModel['externalRevision'] as int;
      final revBeforeNative = views.editorModel['revision'] as int;
      await views.emitEditorEdit('拼音pinyin', selectionBase: 5, selectionExtent: 5, composingStart: 2, composingEnd: 5);
      await pumpFrames(tester, 3);
      expect(input.text, '拼音pinyin');
      expect(input.selection.extentOffset, 5);
      expect(input.value.composing, const TextRange(start: 2, end: 5));
      expect(editedTexts, ['拼音pinyin']);
      expect(views.editorModel['ackInputSeq'], greaterThan(0));
      expect(views.editorModel['externalRevision'], extBeforeNative);

      // Echo render from controller notification with identical value: externalRevision stays put.
      final echoRev = views.editorModel['revision'];
      final echoExternalRev = views.editorModel['externalRevision'];
      input.notifyListeners();
      await pumpFrames(tester, 3);
      expect(views.editorModel['revision'], echoRev);
      expect(views.editorModel['externalRevision'], echoExternalRev);
      expect(revBeforeNative, isNot(echoRev));

      // Stale / duplicate inputSeq callbacks cannot overwrite newer draft.
      await views.emitEditorEdit('过期内容', inputSeq: 1, viewEpoch: views.editorModel['viewEpoch'] as int);
      await pumpFrames(tester, 3);
      expect(input.text, '拼音pinyin');

      // A real external edit after the echo still advances externalRevision and revision.
      input.value = const TextEditingValue(text: '外部再改', selection: TextSelection.collapsed(offset: 4));
      await pumpFrames(tester, 3);
      expect(views.editorModel['externalRevision'], greaterThan(echoExternalRev as int));
      expect(views.editorModel['revision'], greaterThan(echoRev as int));
    });

    testWidgets('controller identity or epoch change retires old draft callbacks', (tester) async {
      input.text = '会话A草稿';
      await pumpEditor(tester);
      final epochA = views.editorModel['viewEpoch'] as int;

      final nextController = TextEditingController(text: '会话B草稿');
      addTearDown(nextController.dispose);
      input = nextController;
      await pumpEditor(tester);
      final epochB = views.editorModel['viewEpoch'] as int;
      expect(epochB, greaterThan(epochA));
      expect(views.editorModel['text'], '会话B草稿');

      // Late native callback from session A (old viewEpoch) must not write session B's draft.
      await views.emitEditorEdit('会话A迟到输入', viewEpoch: epochA);
      await pumpFrames(tester, 3);
      expect(input.text, '会话B草稿');

      // Same channel but new epoch event is accepted.
      await views.emitEditorEdit('会话B新输入', viewEpoch: epochB);
      await pumpFrames(tester, 3);
      expect(input.text, '会话B新输入');
    });

    testWidgets('native render failure shows NativePanelHost retry and no Android TextField fallback', (tester) async {
      input.text = '失败前的草稿';
      views.failEditor = true;
      await pumpEditor(tester);
      await pumpFrames(tester, 3);

      expect(find.byKey(nativeComposerEditorRetryKey), findsOneWidget);
      expect(find.byType(TextField), findsNothing);

      views.failEditor = false;
      await tester.tap(find.byKey(nativeComposerEditorRetryKey));
      await pumpFrames(tester, 6);

      expect(find.byKey(nativeComposerEditorRetryKey), findsNothing);
      expect(views.editorChannels.length, 2);
      final newChannel = views.editorChannel;
      final newEpoch = views.editorModel['viewEpoch'] as int;
      expect(views.editorModel['text'], '失败前的草稿');

      // Old failed view channel still tries to emit: rejected or lands only via current epoch rules.
      final oldChannel = views.editorChannels.first;
      await views.emitEditorEdit('旧视图回调', channel: oldChannel, viewEpoch: newEpoch + 99);
      await pumpFrames(tester, 2);
      expect(input.text, '失败前的草稿');

      await views.emitEditorEdit('恢复后输入', channel: newChannel, viewEpoch: newEpoch);
      await pumpFrames(tester, 2);
      expect(input.text, '恢复后输入');
    });

    testWidgets('readOnly, dynamic font size, hint, maxLines and expands map to model', (tester) async {
      input.text = '只读草稿';
      await pumpEditor(tester, readOnly: true, hint: '正在聆听…', maxLines: 3, fontSize: 15);
      expect(views.editorModel['readOnly'], true);
      expect(views.editorModel['hint'], '正在聆听…');
      expect(views.editorModel['maxLines'], 3);

      // Read-only view rejects content insertion callback even if event arrives.
      var contentCount = 0;
      await pumpEditor(tester, readOnly: true, hint: '正在聆听…', onContentInserted: (_) => contentCount++);
      await views.emitEditorContent(mimeType: 'image/png');
      await tester.pump();
      expect(contentCount, 0);

      await pumpEditor(
        tester,
        readOnly: false,
        hint: '普通提示',
        maxLines: 2,
        fontSize: 20,
        mediaQuery: const MediaQueryData(textScaler: TextScaler.linear(1.4)),
      );
      expect(views.editorModel['readOnly'], false);
      expect(views.editorModel['fontSize'], closeTo(28, 0.01));
      expect(views.editorModel['maxLines'], 2);
      expect(input.text, '只读草稿');

      await pumpEditor(tester, expands: true, maxLines: 6);
      expect(views.editorModel['expands'], true);
    });

    testWidgets('read-only callbacks cannot erase the draft and unlocking keeps the editor epoch', (tester) async {
      input.text = '保留的草稿';
      await pumpEditor(tester, readOnly: true);
      final epoch = views.editorModel['viewEpoch'] as int;

      await views.emitEditorEdit('误清空');
      await tester.pump();
      expect(input.text, '保留的草稿');

      await pumpEditor(tester, readOnly: false);
      expect(views.editorModel['viewEpoch'], epoch);
      expect(views.editorModel['readOnly'], isFalse);
      expect(input.text, '保留的草稿');

      await views.enterEditorText(tester, '保留的草稿继续输入');
      expect(input.text, '保留的草稿继续输入');
    });

    testWidgets('content insertion delivers only allowed mimes for current epoch', (tester) async {
      final received = <KeyboardInsertedContent>[];
      await pumpEditor(tester, onContentInserted: received.add);
      expect(views.editorModel['contentMimeTypes'], nativeComposerContentMimeTypes);

      await views.emitEditorContent(mimeType: 'image/jpeg', data: Uint8List.fromList([255, 216, 255, 217]));
      await tester.pump();
      expect(received, hasLength(1));
      expect(received.single.mimeType, 'image/jpeg');
      expect(received.single.hasData, isTrue);

      await views.emitEditorContent(mimeType: 'image/bmp');
      await views.emitEditorContent(mimeType: 'image/png', viewEpoch: 99999);
      await tester.pump();
      expect(received, hasLength(1));
    });
  });

  group('Composer integration on Android and non-Android', () {
    late ComposerViews views;
    late TextEditingController input;
    late FocusNode focus;

    setUp(() {
      views = ComposerViews()..install();
      input = TextEditingController(text: '草稿');
      focus = FocusNode();
      addTearDown(input.dispose);
      addTearDown(focus.dispose);
    });

    Future<void> pumpComposer(
      WidgetTester tester, {
      String os = 'android',
      bool fullscreen = false,
      bool hardwareEnterSends = false,
      bool sendAllowed = true,
      VoidCallback? onSend,
      ValueChanged<bool>? onFullscreenChanged,
      FocusOnKeyEventCallback? onKeyEvent,
      ValueChanged<KeyboardInsertedContent>? onContentInserted,
      String? placeholder,
      int maxLines = 6,
      Widget Function(Widget child)? wrap,
    }) async {
      final composer = Composer(
        controller: input,
        focusNode: focus,
        connected: true,
        running: false,
        sessionReady: true,
        sendAllowed: sendAllowed,
        onSend: onSend ?? () {},
        onStop: () {},
        fullscreen: fullscreen,
        onFullscreenChanged: onFullscreenChanged ?? (_) {},
        hardwareEnterSends: hardwareEnterSends,
        onKeyEvent: onKeyEvent,
        onContentInserted: onContentInserted,
        placeholder: placeholder,
        maxLines: maxLines,
      );
      await tester.pumpWidget(
        testApp(
          Scaffold(body: wrap?.call(composer) ?? composer),
          overrides: [operatingSystemProvider.overrideWithValue(os)],
        ),
      );
      await pumpFrames(tester);
    }

    Widget sideDrags(Widget child, {required VoidCallback onDrawer, required VoidCallback onQuick}) =>
        RawGestureDetector(
          behavior: HitTestBehavior.translucent,
          gestures: {
            DrawerDragRecognizer: GestureRecognizerFactoryWithHandlers<DrawerDragRecognizer>(
              () => DrawerDragRecognizer(isOpen: () => false, onStart: onDrawer, onDelta: (_) {}, onEnd: (_) {}),
              (_) {},
            ),
            QuickPanelDragRecognizer: GestureRecognizerFactoryWithHandlers<QuickPanelDragRecognizer>(
              () => QuickPanelDragRecognizer(isOpen: () => false, onStart: onQuick, onDelta: (_) {}, onEnd: (_) {}),
              (_) {},
            ),
          },
          child: child,
        );

    testWidgets('Android uses native editor, retries explicitly and keeps non-Android TextField', (tester) async {
      await pumpComposer(tester);
      expect(find.byType(NativeComposerEditor), findsOneWidget);
      expect(find.byType(TextField), findsNothing);
      expect(views.editorModel['text'], '草稿');

      await pumpComposer(tester, os: 'ios', onContentInserted: (_) {});
      expect(find.byType(NativeComposerEditor), findsNothing);
      expect(find.byType(TextField), findsOneWidget);
      final field = tester.widget<TextField>(find.byType(TextField));
      expect(field.contentInsertionConfiguration, isNotNull);
      expect(field.contentInsertionConfiguration!.allowedMimeTypes, nativeComposerContentMimeTypes);
    });

    testWidgets('Android composer keeps eager touch ownership and is not a horizontal content region', (tester) async {
      var drawerStarts = 0;
      var quickStarts = 0;
      await pumpComposer(
        tester,
        wrap: (child) => sideDrags(child, onDrawer: () => drawerStarts++, onQuick: () => quickStarts++),
      );
      final editor = find.byType(NativeComposerEditor);
      expect(find.ancestor(of: editor, matching: find.byType(HorizontalDragRegion)), findsNothing);
      final android = find.descendant(of: editor, matching: find.byType(AndroidView));
      expect(android, findsOneWidget);
      final view = tester.widget<AndroidView>(android);
      expect(view.gestureRecognizers!.map((factory) => factory.type), contains(EagerGestureRecognizer));

      final gesture = await tester.startGesture(tester.getCenter(android));
      await tester.pump(const Duration(milliseconds: 700));
      await gesture.up();
      await pumpFrames(tester);
      expect(drawerStarts, 0);
      expect(quickStarts, 0);
    });

    testWidgets('non-Android composer long press still selects text with side drags present', (tester) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      addTearDown(() => tester.pumpWidget(const SizedBox.shrink()));
      try {
        input.text = 'select this';
        var drawerStarts = 0;
        var quickStarts = 0;
        await pumpComposer(
          tester,
          os: 'ios',
          wrap: (child) => sideDrags(child, onDrawer: () => drawerStarts++, onQuick: () => quickStarts++),
        );
        await tester.longPressAt(tester.getRect(find.byType(TextField)).centerLeft + const Offset(12, 0));
        await tester.pump(const Duration(milliseconds: 700));
        expect(input.selection.baseOffset, isNot(input.selection.extentOffset));
        expect(drawerStarts, 0);
        expect(quickStarts, 0);
      } finally {
        // The framework checks this debug flag before registered tear-downs run.
        debugDefaultTargetPlatformOverride = null;
      }
    });

    testWidgets('Android wrapping draft lifts above the keys without dry layout', (tester) async {
      usePhoneView(tester);
      input.text = '短草稿';
      final narrow = ValueNotifier(false);
      addTearDown(narrow.dispose);
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: Align(
              alignment: Alignment.bottomCenter,
              child: ValueListenableBuilder<bool>(
                valueListenable: narrow,
                builder: (context, isNarrow, _) => Composer(
                  controller: input,
                  focusNode: focus,
                  connected: true,
                  running: false,
                  onSend: () {},
                  onStop: () {},
                  leading: const SizedBox(key: Key('lead'), width: 36, height: 36),
                  accessory: isNarrow ? const SizedBox(key: Key('ring'), width: 64, height: 36) : null,
                  footer: const SizedBox(width: 100, height: 36),
                ),
              ),
            ),
          ),
          overrides: [operatingSystemProvider.overrideWithValue('android')],
        ),
      );
      await tester.pumpAndSettle();
      final editorFinder = find.byType(NativeComposerEditor);
      final leadFinder = find.byKey(const Key('lead'));
      expect(tester.getRect(editorFinder).left, greaterThan(tester.getRect(leadFinder).right));

      input.text = '这是一段足够长的中文草稿用来在单排空间被上下文环压缩之后自动折行并抬到按键所在行的上方';
      narrow.value = true;
      await tester.pumpAndSettle();

      expect(tester.getRect(editorFinder).bottom, lessThanOrEqualTo(tester.getRect(leadFinder).top + 0.5));
      expect(tester.takeException(), isNull);
    });

    testWidgets('fullscreen reparent keeps one editor State, channel, focus and composing', (tester) async {
      var fullscreenValue = false;
      await pumpComposer(tester, placeholder: '自定义提示', maxLines: 4, onFullscreenChanged: (v) => fullscreenValue = v);
      final editorState = tester.state<NativeComposerEditorState>(find.byType(NativeComposerEditor));
      final channelCount = views.editorChannels.length;
      expect(channelCount, 1);
      expect(views.editorModel['hint'], '自定义提示');
      expect(views.editorModel['maxLines'], 4);

      await views.emitEditorFocus(true);
      await views.emitEditorEdit('全屏草稿', selectionBase: 2, selectionExtent: 4, composingStart: 0, composingEnd: 2);
      await pumpFrames(tester, 3);
      expect(focus.hasFocus, isTrue);
      final composingBefore = input.value.composing;

      await pumpComposer(
        tester,
        fullscreen: true,
        maxLines: 4,
        placeholder: '自定义提示',
        onFullscreenChanged: (v) => fullscreenValue = v,
      );
      expect(find.byType(NativeComposerEditor), findsOneWidget);
      expect(tester.state<NativeComposerEditorState>(find.byType(NativeComposerEditor)), same(editorState));
      expect(views.editorChannels, hasLength(channelCount));
      expect(views.editorModel['expands'], true);
      expect(views.editorModel['hint'], appL10n.chatComposerHint);
      expect(input.text, '全屏草稿');
      expect(input.value.composing, composingBefore);
      expect(focus.hasFocus, isTrue);

      await pumpComposer(
        tester,
        fullscreen: false,
        maxLines: 4,
        placeholder: '自定义提示',
        onFullscreenChanged: (v) => fullscreenValue = v,
      );
      expect(tester.state<NativeComposerEditorState>(find.byType(NativeComposerEditor)), same(editorState));
      expect(views.editorChannels, hasLength(channelCount));
      expect(views.editorModel['expands'], false);
      expect(views.editorModel['hint'], '自定义提示');

      // Commit the IME composition (composing Esc is left to the IME); Escape in fullscreen then exits.
      await views.emitEditorEdit('全屏草稿', selectionBase: 4, selectionExtent: 4);
      await views.emitEditorFocus(true);
      await pumpFrames(tester, 3);
      expect(input.value.composing.isValid, isFalse);
      expect(focus.hasFocus, isTrue);

      var exits = 0;
      await pumpComposer(
        tester,
        fullscreen: true,
        maxLines: 4,
        placeholder: '自定义提示',
        onFullscreenChanged: (v) {
          exits++;
          fullscreenValue = v;
        },
      );
      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await tester.pump();
      expect(exits, 1);
      expect(fullscreenValue, false);
    });

    testWidgets('hardware Enter/Ctrl+Enter/Escape and widget.onKeyEvent reach existing handlers', (tester) async {
      var sends = 0;
      var customKeys = 0;
      await pumpComposer(
        tester,
        hardwareEnterSends: true,
        onSend: () => sends++,
        onKeyEvent: (node, event) {
          if (event is KeyDownEvent && event.logicalKey == LogicalKeyboardKey.arrowDown) {
            customKeys++;
            return KeyEventResult.handled;
          }
          return KeyEventResult.ignored;
        },
      );
      await views.emitEditorFocus(true);
      await pumpFrames(tester, 3);
      expect(focus.hasFocus, isTrue);

      await tester.sendKeyEvent(LogicalKeyboardKey.enter);
      await tester.pump();
      expect(sends, 1);
      expect(input.text, '草稿');

      await views.emitEditorEdit('中文拼', composingStart: 0, composingEnd: 3);
      await tester.pump();
      await tester.sendKeyEvent(LogicalKeyboardKey.enter);
      await tester.pump();
      expect(sends, 1, reason: 'IME composition must not send');

      await views.emitEditorEdit('中文', selectionBase: 2, selectionExtent: 2);
      await tester.pump();
      await tester.sendKeyEvent(LogicalKeyboardKey.arrowDown);
      await tester.pump();
      expect(customKeys, 1);

      // Ctrl+Enter also sends; Escape when running=false is ignored (not swallowed into draft loss).
      await tester.sendKeyDownEvent(LogicalKeyboardKey.controlLeft);
      await tester.sendKeyEvent(LogicalKeyboardKey.enter);
      await tester.sendKeyUpEvent(LogicalKeyboardKey.controlLeft);
      await tester.pump();
      expect(sends, 2);

      // Widget.onKeyEvent is disabled in fullscreen, matching non-native branch.
      var fullscreenKeys = 0;
      await pumpComposer(
        tester,
        fullscreen: true,
        onKeyEvent: (node, event) {
          fullscreenKeys++;
          return KeyEventResult.handled;
        },
      );
      await views.emitEditorFocus(true);
      await pumpFrames(tester);
      await tester.sendKeyEvent(LogicalKeyboardKey.arrowDown);
      await tester.pump();
      expect(fullscreenKeys, 0);
    });
  });
}
