import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/performance/performance_state.dart';
import 'package:dsh_app/ui/settings/performance_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support.dart';

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('native controls update the same persistent preferences and reset only effects', () async {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final prefs = container.read(performancePrefsProvider.notifier);
    await prefs.ready;
    Future<void> set(String key, Object? value) => applyNativePerformanceChange(prefs, MethodCall(key, value));
    for (final mode in PerformanceMode.values) {
      await set('mode', mode.name);
      expect(container.read(performancePrefsProvider).mode, mode);
    }
    for (final mode in RefreshRateMode.values) {
      await set('refresh', mode.name);
      expect(container.read(performancePrefsProvider).refreshRate, mode);
    }
    for (final key in [
      'blur',
      'animations',
      'fluid',
      'progressiveBlur',
      'textShimmer',
      'textScramble',
      'dynamicToolbar',
    ]) {
      await set(key, true);
    }
    final restored = ProviderContainer();
    addTearDown(restored.dispose);
    await restored.read(performancePrefsProvider.notifier).ready;
    final saved = restored.read(performancePrefsProvider);
    expect([
      saved.blur,
      saved.animations,
      saved.fluid,
      saved.progressiveBlur,
      saved.textShimmer,
      saved.textScramble,
      saved.dynamicToolbar,
    ], everyElement(isTrue));
    await set('reset', null);
    final reset = container.read(performancePrefsProvider);
    expect(reset.hasEffectOverrides, isFalse);
    expect(reset.mode, PerformanceMode.light);
    expect(reset.refreshRate, RefreshRateMode.system);
    expect(() => set('blur', 'false'), throwsArgumentError);
  });

  testWidgets('Android model carries thermal notice, device policy, labels and motion accessibility', (tester) async {
    await tester.pumpWidget(
      MaterialApp(
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: L10n.supportedLocales,
        home: MediaQuery(
          data: const MediaQueryData(disableAnimations: true),
          child: Builder(
            builder: (context) {
              const prefs = PerformancePrefs(blur: false, textScramble: true);
              final policy = PerformanceDefaults.resolve(snapshot(DeviceTier.high, hot: true), prefs);
              final model = nativePerformanceModel(context, prefs, policy, true);
              expect(model['hint'], context.l10n.performanceCooling);
              expect(model['motionAllowed'], isFalse);
              expect(model['blur'], policy.blur);
              expect(model['textScramble'], policy.textScramble);
              expect(model['overrides'], isTrue);
              expect(model['resetTitle'], context.l10n.performanceFollowMode);
              expect(
                const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)),
                model,
              );
              return const SizedBox();
            },
          ),
        ),
      ),
    );
  });
}
