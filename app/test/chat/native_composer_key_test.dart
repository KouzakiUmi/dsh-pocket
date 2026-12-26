import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/widgets/attachments.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

void main() {
  late TextEditingController input;
  var sends = 0, stops = 0, attaches = 0, options = 0;

  setUp(() {
    input = TextEditingController(text: 'private draft');
    sends = stops = attaches = options = 0;
    addTearDown(input.dispose);
  });

  Future<void> pump(
    WidgetTester tester, {
    bool running = false,
    bool busy = false,
    bool ready = true,
    String os = 'ios',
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

  testWidgets('iOS composer shows the send key for a draft', (tester) async {
    await pump(tester, os: 'ios');
    expect(find.byIcon(AppIcons.send), findsOneWidget);
  });
}
