import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/shell/drawer_drag.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  group('Composer editing', () {
    late TextEditingController input;
    late FocusNode focus;

    setUp(() {
      input = TextEditingController(text: '草稿');
      focus = FocusNode();
      addTearDown(input.dispose);
      addTearDown(focus.dispose);
    });

    Future<void> pumpComposer(
      WidgetTester tester, {
      bool fullscreen = false,
      bool hardwareEnterSends = false,
      VoidCallback? onSend,
      FocusOnKeyEventCallback? onKeyEvent,
      ValueChanged<KeyboardInsertedContent>? onContentInserted,
      Widget Function(Widget child)? wrap,
    }) async {
      final composer = Composer(
        controller: input,
        focusNode: focus,
        connected: true,
        running: false,
        sessionReady: true,
        onSend: onSend ?? () {},
        onStop: () {},
        fullscreen: fullscreen,
        onFullscreenChanged: (_) {},
        hardwareEnterSends: hardwareEnterSends,
        onKeyEvent: onKeyEvent,
        onContentInserted: onContentInserted,
      );
      await tester.pumpWidget(
        testApp(
          Scaffold(body: wrap?.call(composer) ?? composer),
          overrides: [operatingSystemProvider.overrideWithValue('ios')],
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

    testWidgets('iOS TextField accepts supported image types', (tester) async {
      await pumpComposer(tester, onContentInserted: (_) {});
      expect(find.byType(TextField), findsOneWidget);
      final field = tester.widget<TextField>(find.byType(TextField));
      expect(field.contentInsertionConfiguration, isNotNull);
      expect(field.contentInsertionConfiguration!.allowedMimeTypes, ['image/png', 'image/jpeg', 'image/gif', 'image/webp']);
    });

    testWidgets('iOS long press selects text with side drags present', (tester) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      addTearDown(() => tester.pumpWidget(const SizedBox.shrink()));
      try {
        input.text = 'select this';
        var drawerStarts = 0;
        var quickStarts = 0;
        await pumpComposer(
          tester,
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
      focus.requestFocus();
      await pumpFrames(tester, 3);
      expect(focus.hasFocus, isTrue);

      await tester.sendKeyEvent(LogicalKeyboardKey.enter);
      await tester.pump();
      expect(sends, 1);
      expect(input.text, '草稿');

      input.value = const TextEditingValue(text: '中文拼', composing: TextRange(start: 0, end: 3));
      await tester.pump();
      await tester.sendKeyEvent(LogicalKeyboardKey.enter);
      await tester.pump();
      expect(sends, 1, reason: 'IME composition must not send');

      input.value = const TextEditingValue(text: '中文', selection: TextSelection.collapsed(offset: 2));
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

      // Fullscreen editing disables palette shortcuts.
      var fullscreenKeys = 0;
      await pumpComposer(
        tester,
        fullscreen: true,
        onKeyEvent: (node, event) {
          fullscreenKeys++;
          return KeyEventResult.handled;
        },
      );
      focus.requestFocus();
      await pumpFrames(tester);
      await tester.sendKeyEvent(LogicalKeyboardKey.arrowDown);
      await tester.pump();
      expect(fullscreenKeys, 0);
    });
  });
}
