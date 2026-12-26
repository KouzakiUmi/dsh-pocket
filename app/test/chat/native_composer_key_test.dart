import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/widgets/attachments.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/composer_views.dart';
import 'support/harness.dart';

void main() {
  late ComposerViews views;
  late TextEditingController input;
  var sends = 0, stops = 0, attaches = 0, options = 0;

  setUp(() {
    views = ComposerViews()..install();
    input = TextEditingController(text: 'private draft');
    sends = stops = attaches = options = 0;
    addTearDown(input.dispose);
  });

  Future<void> pump(
    WidgetTester tester, {
    bool running = false,
    bool busy = false,
    bool ready = true,
    String os = 'android',
  }) async {
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Composer(
            controller: input,
            connected: true,
            running: running,
            busy: busy,
            sessionReady: ready,
            onSend: () => sends++,
            onStop: () => stops++,
            onSendOptions: () => options++,
            leading: AttachButton(onPressed: () => attaches++),
          ),
        ),
        overrides: [operatingSystemProvider.overrideWithValue(os)],
      ),
    );
    await pumpFrames(tester);
  }

  testWidgets('native keys bind taps and options to the current action without sending a draft', (tester) async {
    await pump(tester);
    expect(views.models, hasLength(2));
    expect(views.models.toString(), isNot(contains(input.text)));
    final key = views.channel('send');
    final before = views.model('send')['revision'] as int;
    expect(before, greaterThan(0));
    await views.pick('attach');
    await views.pick('send', method: 'options');
    await views.pick('send', event: 3);
    await views.pick('send', event: 3);
    expect((attaches, options, sends), (1, 1, 1));
    input.clear();
    await pump(tester, running: true);
    await views.pick('send', target: key, revision: before, event: 4);
    await views.pick('stopRun', revision: before, event: 5);
    expect((sends, stops), (1, 0));
    await views.pick('stopRun', event: 6);
    expect(stops, 1);
    await pump(tester, running: true, busy: true);
    expect(views.model('stopRun')['busy'], true);
    await views.pick('stopRun', event: 7);
    expect(stops, 1);
  });

  testWidgets('holding the native plus expands on release unless the finger slides away', (tester) async {
    var expanded = 0;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: AttachButton(onPressed: () => attaches++, onExpand: () => expanded++),
        ),
        overrides: [operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await pumpFrames(tester);
    for (final slide in [true, false]) {
      final touch = await tester.startGesture(tester.getCenter(find.byType(AttachButton)));
      await tester.pump(const Duration(milliseconds: 600));
      expect(expanded, 0);
      if (slide) await touch.moveBy(const Offset(40, 0));
      await touch.up();
      await pumpFrames(tester);
      expect(expanded, slide ? 0 : 1);
      expect(attaches, 0);
    }
  });

  testWidgets('synchronizing never sends, including after retry', (tester) async {
    views.fail = true;
    await pump(tester, ready: false);
    expect(find.byIcon(AppIcons.send), findsNothing);
    final retry = find.byKey(const ValueKey('native-composer-key-retry'));
    expect(retry, findsNWidgets(2));
    views.fail = false;
    await tester.tap(retry.last);
    await pumpFrames(tester);
    await views.pick('send');
    expect(sends, 0);
    expect(tester.takeException(), isNull);
  });

  testWidgets('non Android composer keeps its Flutter keys', (tester) async {
    await pump(tester, os: 'ios');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byIcon(AppIcons.send), findsOneWidget);
  });
}
