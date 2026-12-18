import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../integration_test/android_session_probe.dart';
import '../chat/support/harness.dart';
import 'mock_session_model_picker.dart';

void main() {
  setUpAll(loadTestFonts);
  testWidgets('offline Android entry opens both simulated sessions and survives delayed readback', (tester) async {
    usePhoneView(tester);
    SharedPreferences.setMockInitialValues({});
    final renders = <Map>[];
    final channel = mockSessionModelPicker(tester, renders);
    addTearDown(() => SessionModelPicker.debugUseNative = null);
    await tester.pumpWidget(const AndroidSessionProbe());
    await pumpFrames(tester);
    for (final backend in ['opencode', 'pi']) {
      await tester.tap(find.text('模拟 $backend'));
      await pumpFrames(tester);
      expect(find.text('acp:$backend  ·  model-0'), findsOneWidget);
      await tester.tap(find.text('打开模型面板'));
      await pumpFrames(tester);
      expect(renders.last['models'], hasLength(50));
      final picker = channel();
      await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
        picker.name,
        picker.codec.encodeMethodCall(MethodCall('pick', {'revision': renders.last['revision'], 'id': 'model-11'})),
        (_) {},
      );
      await tester.pump();
      expect(find.byType(LinearProgressIndicator), findsOneWidget);
      await tester.tap(find.byTooltip(appL10n.commonClose));
      await pumpFrames(tester);
      await tester.tap(find.text('打开模型面板'));
      await pumpFrames(tester);
      expect(renders.last['enabled'], isFalse);
      await tester.pump(const Duration(seconds: 3));
      expect(renders.last['enabled'], isFalse);
      await tester.pump(const Duration(seconds: 3));
      await pumpFrames(tester);
      expect(renders.last['enabled'], isTrue);
      expect(renders.last['current'], 'model-11');
      await tester.tap(find.byTooltip(appL10n.commonClose));
      await pumpFrames(tester);
      expect(find.text('切换 1 次，回读 1 次'), findsOneWidget);
      await tester.tap(find.text('结束模拟对话'));
      await pumpFrames(tester);
    }
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('offline native reader replays append and dropAndReplace and stops after closed', (tester) async {
    usePhoneView(tester);
    SharedPreferences.setMockInitialValues({});
    const channel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_chat_reader');
    final bus = tester.binding.defaultBinaryMessenger;
    final opens = <Map<Object?, Object?>>[];
    final updates = <Map<Object?, Object?>>[];

    bus.setMockMethodCallHandler(channel, (call) async {
      final args = call.arguments as Map<Object?, Object?>?;
      if (call.method == 'open' && args != null) opens.add(args);
      if (call.method == 'update' && args != null) updates.add(args);
      return true;
    });
    addTearDown(() => bus.setMockMethodCallHandler(channel, null));

    await tester.pumpWidget(const AndroidSessionProbe());
    await pumpFrames(tester);

    await tester.tap(find.byKey(const ValueKey('probe-native-reader')));
    await tester.pump();
    expect(opens, hasLength(1));
    expect(opens.single['rows'] as List, hasLength(500));
    final token = opens.single['token'];

    // Each pumpFrame advances 100ms, covering the 250ms ticks and 80ms coalesce timers.
    await pumpFrames(tester, 14);
    expect(updates, isNotEmpty);
    expect(updates.first.containsKey('append'), isTrue);
    expect(updates.any((u) => u.containsKey('dropAndReplace')), isTrue);

    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('closed', {'token': token})),
      (_) {},
    );
    await tester.pump();

    final countAfterClose = updates.length;
    await pumpFrames(tester, 10);
    expect(updates, hasLength(countAfterClose));

    await tester.pumpWidget(const SizedBox.shrink());
  });
}
