import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/run_pulse.dart';
import 'package:dsh_app/ui/chat/widgets/activity_strip.dart';
import 'package:dsh_app/ui_config/ui_config.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

Future<ChatHarness> pumpSlot(WidgetTester tester, {required bool usingNativeSession, bool hideTokens = false}) async {
  final harness = ChatHarness(
    session: 's1',
    states: {'s1': ChatState(loading: false, usingNativeSession: usingNativeSession)},
  );
  final pulse = RunPulse();
  addTearDown(pulse.dispose);
  await tester.pumpWidget(
    testApp(
      const Scaffold(
        body: Align(
          alignment: Alignment.bottomCenter,
          child: ActivityStripSlot(sessionId: 's1'),
        ),
      ),
      overrides: [
        ...harness.overrides,
        uiHiddenProvider(UiHideItem.tokenCount).overrideWithValue(hideTokens),
        runPulseProvider('s1').overrideWithValue(pulse),
      ],
    ),
  );
  await pumpFrames(tester, 3);
  return harness;
}

ActivityStripRise rise(WidgetTester tester) => tester.widget<ActivityStripRise>(find.byType(ActivityStripRise));

void main() {
  testWidgets('native reads hide token speed and leaving native restores it', (tester) async {
    final harness = await pumpSlot(tester, usingNativeSession: true);
    expect(rise(tester).showTokens, isFalse);

    harness.controllers['s1']!.emit(const ChatState(loading: false, usingNativeSession: false));
    await pumpFrames(tester, 3);
    expect(rise(tester).showTokens, isTrue);
  });

  for (final hidden in [false, true]) {
    testWidgets('native speed needs a real sample and respects hidden=$hidden', (tester) async {
      await pumpSlot(tester, usingNativeSession: true, hideTokens: hidden);
      expect(rise(tester).showTokens, isFalse);
      final context = tester.element(find.byType(ActivityStripSlot));
      final pulse = ProviderScope.containerOf(context, listen: false).read(runPulseProvider('s1'));
      pulse.observeNativeSample(attemptId: 'a', index: 0, time: DateTime.now().millisecondsSinceEpoch, units: 60);
      await pumpFrames(tester, 2);
      expect(rise(tester).showTokens, !hidden);
      expect(rise(tester).tokensPerSecond!(), greaterThan(0));
      pulse.setSamplingEnabled(false);
    });
  }

  testWidgets('the hidden token preference survives native session changes', (tester) async {
    final harness = await pumpSlot(tester, usingNativeSession: false, hideTokens: true);
    expect(rise(tester).showTokens, isFalse);

    harness.controllers['s1']!.emit(const ChatState(loading: false, usingNativeSession: true));
    await pumpFrames(tester, 3);
    expect(rise(tester).showTokens, isFalse);

    harness.controllers['s1']!.emit(const ChatState(loading: false, usingNativeSession: false));
    await pumpFrames(tester, 3);
    expect(rise(tester).showTokens, isFalse);
  });
}
