import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/speech/speech_audio.dart' show CallPause;
import 'package:dsh_app/speech/speech_settings.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/streaming_asr_model_state.dart';
import 'package:dsh_app/state/voice_model_state.dart';
import 'package:dsh_app/state/voice_state.dart';
import 'package:dsh_app/ui/settings/voice_settings_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/composer_fakes.dart' show FakeVoiceBridge;
import '../engine_settings/support.dart' as engine;
import '../phone/support.dart' show FixedActiveHost, FixedHosts;
import '../support/test_fonts.dart' show loadTestFonts;

class _VoiceModel extends VoiceModelController {
  @override
  VoiceModelState build() => const VoiceModelState(status: VoiceModelStatus.absent);

  @override
  Future<void> refresh() async {}
}

class _StreamingModel extends StreamingAsrModelController {
  _StreamingModel(this.fixed);

  final StreamingAsrModelState fixed;

  @override
  StreamingAsrModelState build() => fixed;
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  tearDown(() => AppLocale.use(AppLocale.zhCN));

  test('the chat-header call preference defaults off', () async {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    expect((await container.read(callSettingsProvider.notifier).ready()).showInChatHeader, isFalse);
  });

  test('old call saves keep their preferences and default the chat-header entry off', () async {
    SharedPreferences.setMockInitialValues({
      'speech_call_v1': jsonEncode({
        'bargeIn': false,
        'spoken': false,
        'speaker': false,
        'backdrop': 'image',
        'image': 'portrait.jpg',
        'cue': false,
        'visual': 'mono',
        'pause': 'patient',
        'background': false,
      }),
    });
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final saved = await container.read(callSettingsProvider.notifier).ready();
    expect(saved.showInChatHeader, isFalse);
    expect(saved.bargeIn, isFalse);
    expect(saved.spoken, isFalse);
    expect(saved.speaker, isFalse);
    expect(saved.backdrop, CallBackdrop.image);
    expect(saved.image, 'portrait.jpg');
    expect(saved.cue, isFalse);
    expect(saved.visual, CallVisual.mono);
    expect(saved.pause, CallPause.patient);
    expect(saved.background, isFalse);
  });

  test('changing the chat-header preference survives reload and edits to other call preferences', () async {
    final first = ProviderContainer();
    await first.read(callSettingsProvider.notifier).update(const CallSettings(showInChatHeader: true));
    first.dispose();

    final second = ProviderContainer();
    addTearDown(second.dispose);
    expect((await second.read(callSettingsProvider.notifier).ready()).showInChatHeader, isTrue);
    await second.read(callSettingsProvider.notifier).edit((saved) => saved.copyWith(cue: false));
    expect(second.read(callSettingsProvider).showInChatHeader, isTrue);
    expect(second.read(callSettingsProvider).cue, isFalse);

    final third = ProviderContainer();
    addTearDown(third.dispose);
    final saved = await third.read(callSettingsProvider.notifier).ready();
    expect(saved.showInChatHeader, isTrue);
    expect(saved.cue, isFalse);
  });

  testWidgets('non-Android pages do not expose the Android chat-header call entry', (tester) async {
    await engine.pumpPage(
      tester,
      const VoiceSettingsPage(),
      height: 4000,
      overrides: [
        operatingSystemProvider.overrideWithValue('ohos'),
        activeHostProvider.overrideWith(() => FixedActiveHost(HostRef.local)),
        hostsProvider.overrideWith(FixedHosts.new),
        voiceBridgeProvider.overrideWithValue(FakeVoiceBridge()),
        voiceModelProvider.overrideWith(_VoiceModel.new),
        streamingAsrModelProvider.overrideWith(
          () => _StreamingModel(const StreamingAsrModelState(status: StreamingAsrModelStatus.absent)),
        ),
      ],
    );
    expect(find.byKey(const ValueKey('speech-call-in-header')), findsNothing);
    expect(find.text(zh.speechCallInHeader), findsNothing);
    expect(find.byKey(const ValueKey('speech-call-background')), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
