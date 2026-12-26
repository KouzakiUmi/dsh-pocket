import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/widgets/user_bubble.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('HarmonyOS renders the prompt in a Flutter bubble', (tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: UserBubble(text: '非 Android 原文')),
        overrides: [operatingSystemProvider.overrideWithValue('ohos')],
      ),
    );
    await pumpFrames(tester);
    expect(find.byType(UserBubble), findsOneWidget);
    expect(find.text('非 Android 原文', findRichText: true), findsOneWidget);
  });
}
