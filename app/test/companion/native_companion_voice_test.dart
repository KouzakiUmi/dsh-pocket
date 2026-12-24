// Android 「她的声音」 keeps the form, writes, secure fields, recording and
// stale-operation fences in Dart. Kotlin only receives translated row models.
import 'dart:async';
import 'dart:io';

import 'package:dsh_app/companion/companion_voice.dart';
import 'package:dsh_app/companion/companion_voice_source.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/speech/speech_settings.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/companion/companion_voice_page.dart';
import 'package:dsh_app/ui/companion/native_companion_voice_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

const _channel = MethodChannel('dsh/companion_voice');

class _Store extends CompanionVoiceSettingsController {
  _Store(this.initial, {this.fail = false, this.gate});
  final CompanionVoiceSettings initial;
  final bool fail;
  final Completer<void>? gate;
  final writes = <CompanionVoiceSettings>[];

  @override
  CompanionVoiceSettings? build() => initial;

  @override
  Future<void> update(CompanionVoiceSettings next) async {
    writes.add(next);
    await gate?.future;
    if (fail) throw StateError('storage failed');
    state = next;
  }
}

class _SharedStore extends SpeechVoiceSettingsController {
  _SharedStore(this.initial);
  final CompanionVoiceSettings initial;

  @override
  CompanionVoiceSettings? build() => initial;

  @override
  Future<void> update(CompanionVoiceSettings next) async {
    state = next;
  }
}

class _Speaker extends CompanionSpeaker {
  _Speaker()
    : super(
        CompanionVoice(const MethodChannel('test/companion_voice_preview')),
        () => throw StateError('unexpected request'),
        () async => Directory.systemTemp,
      );

  final previews = <CompanionVoiceSettings>[];
  final greetings = <String>[];
  Completer<String?>? gate;
  String? result;
  var stops = 0;

  @override
  Future<String?> preview(CompanionVoiceSettings next, String text) async {
    previews.add(next);
    greetings.add(text);
    return gate == null ? result : await gate!.future;
  }

  @override
  Future<void> stop() async {
    stops++;
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  CompanionVoiceSettings initial = const CompanionVoiceSettings(source: CompanionVoiceSource.system),
  CompanionVoiceSettings shared = const CompanionVoiceSettings(source: CompanionVoiceSource.deepseek),
  bool sharedPage = false,
  String os = 'android',
  bool failNative = false,
  _Store? store,
  _Speaker? speaker,
  _Host? host,
  ValueNotifier<bool>? before,
  List<Override> extra = const [],
  Future<(Stream<List<int>>, int?)?> Function()? picker,
  Future<Directory> Function()? sampleFolder,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      CompanionVoicePage(
        shared: sharedPage,
        beforePreview: before == null ? null : () => before!.value = !before.value,
      ),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        companionVoiceSettingsProvider.overrideWith(() => store ?? _Store(initial)),
        speechVoiceSettingsProvider.overrideWith(() => _SharedStore(shared)),
        companionSpeakerProvider.overrideWithValue(speaker ?? _Speaker()),
        speechSpeakerProvider.overrideWithValue(speaker ?? _Speaker()),
        companionVoiceClientProvider.overrideWithValue(() => throw StateError('unexpected client')),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
        if (picker != null) companionVoicePickerProvider.overrideWithValue(picker),
        if (sampleFolder != null) companionVoiceSampleFolderProvider.overrideWithValue(sampleFolder),
        ...extra,
      ],
    ),
  );
  await pumpFrames(tester);
  return views;
}

NativeSettingsData _data(WidgetTester tester) =>
    tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data;

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      return switch (call.method) {
        'ready' || 'speak' || 'play' => true,
        _ => null,
      };
    });
  });
  tearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null),
  );

  testWidgets('Android renders shared and companion pages with source conditions and footer', (tester) async {
    final own = await _pump(tester);
    expect(find.byType(NativeCompanionVoicePage), findsOneWidget);
    expect(own.settings!['title'], zh.companionMenuVoice);
    expect(own.settingsRow('voice-on')['kind'], 'toggle');
    expect(own.settingsRow('voice-on')['value'], isFalse);
    expect(own.settingsGroups.singleWhere((g) => g['id'] == 'voice-on')['footer'], zh.companionVoiceOffHint);
    expect(
      own.settingsRows.map((r) => r['id']),
      containsAll([
        'voice-source-follow',
        'voice-source-deepseek',
        'voice-source-system',
        'voice-source-preset',
        'voice-source-openai',
        'voice-source-custom',
      ]),
    );
    expect(own.settingsRow('voice-source-system')['value'], isTrue);
    expect(own.settingsRow('voice-source-deepseek')['detail'], zh.speechVoiceDeepseekHint);

    final reading = await _pump(
      tester,
      sharedPage: true,
      shared: const CompanionVoiceSettings(source: CompanionVoiceSource.system),
    );
    expect(reading.settings!['title'], zh.speechVoiceTitle);
    expect(reading.settingsRows.map((r) => r['id']), isNot(contains('voice-on')));
    expect(reading.settingsRows.map((r) => r['id']), isNot(contains('voice-source-follow')));
  });

  testWidgets('follow selection hides provider fields; DeepSeek voice writes the chosen voice', (tester) async {
    final store = _Store(const CompanionVoiceSettings(follow: true));
    final views = await _pump(tester, store: store);
    expect(views.settingsRow('voice-source-follow')['value'], isTrue);
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('voice-deepseek-stella')));

    await views.settingsTap('voice-source-deepseek');
    await pumpFrames(tester);
    expect(store.writes.single.source, CompanionVoiceSource.deepseek);
    expect(store.writes.single.follow, isFalse);
    expect(views.settingsRow('voice-source-deepseek')['value'], isTrue);
    expect(
      views.settingsGroups.singleWhere((g) => g['id'] == 'voice-deepseek')['footer'],
      zh.speechVoiceDeepseekFooter,
    );

    await views.settingsTap('voice-deepseek-tide');
    await pumpFrames(tester);
    expect(store.writes.last.deepseekVoice, 'tide');
    expect(views.settingsRow('voice-deepseek-tide')['value'], isTrue);
  });

  testWidgets('presets expose positional services and masked keys; dialog validates save and cancel', (tester) async {
    final store = _Store(
      const CompanionVoiceSettings(
        source: CompanionVoiceSource.preset,
        preset: 'mimo',
        presetKeys: {'mimo': 'mimo-secret'},
        presetVoices: {'mimo': '茉莉'},
      ),
    );
    final views = await _pump(tester, store: store);
    expect(
      views.settingsRows.map((r) => r['id']),
      containsAll([for (var i = 0; i < companionVoicePresets.length; i++) 'voice-preset-$i']),
    );
    expect(views.settingsRow('voice-preset-0')['title'], '小米 MiMo');
    expect(views.settingsRow('voice-preset-0')['detail'], 'platform.xiaomimimo.com');
    expect(views.settingsRow('voice-key')['detail'], contains('••••'));
    expect(views.settings.toString(), isNot(contains('mimo-secret')));
    expect(views.settingsRow('voice-clone')['kind'], 'toggle');
    expect(views.settingsRow('voice-preset-voice-1')['value'], isTrue);

    await views.settingsTap('voice-key');
    await pumpFrames(tester, 8);
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(tester.widget<TextField>(find.byType(TextField)).obscureText, isTrue);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'mimo-secret');
    await tester.tap(find.byIcon(AppIcons.showSecret));
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).obscureText, isFalse);
    await tester.enterText(find.byType(TextField), 'cancelled-secret');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    expect(store.writes, isEmpty);

    await views.settingsTap('voice-key');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), '  mimo-edited  ');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester);
    await tester.pump(const Duration(milliseconds: 450));
    await pumpFrames(tester);
    expect(store.writes.single.presetKeys['mimo'], 'mimo-edited');

    await views.settingsTap('voice-preset-1');
    await pumpFrames(tester);
    expect(store.writes.last.preset, 'openai');
    expect(store.writes.last.presetKeys['mimo'], 'mimo-edited');
    expect(views.settingsRow('voice-key')['detail'], contains('sk-…'));
  });

  testWidgets('clone switch, recording retry and sample description stay in Dart', (tester) async {
    final folder = Directory.systemTemp.createTempSync('native-voice-clone');
    addTearDown(() => folder.deleteSync(recursive: true));
    var picks = 0;
    var bad = true;
    final wav = <int>[...'RIFF'.codeUnits, 36, 0, 0, 0, ...'WAVE'.codeUnits, ...List.filled(64, 0)];
    final store = _Store(
      const CompanionVoiceSettings(source: CompanionVoiceSource.preset, preset: 'mimo', cloneOn: true),
    );
    final views = await _pump(
      tester,
      store: store,
      sampleFolder: () async => folder,
      picker: () async {
        picks++;
        return bad ? (Stream.value([1, 2, 3]), 3) : (Stream.value(wav), wav.length);
      },
    );
    expect(views.settingsRow('voice-clone-sample')['title'], zh.companionCloneNone);
    await views.settingsTap('voice-clone-pick');
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 40)));
    await pumpFrames(tester, 8);
    expect(views.settingsRow('voice-clone-sample')['detail'], zh.companionCloneNotAudio);
    expect(store.writes, isEmpty);

    bad = false;
    await views.settingsTap('voice-clone-pick');
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 40)));
    await pumpFrames(tester, 12);
    expect(picks, 2);
    expect(store.writes.single.cloneSample, '${folder.path}/voice-sample.wav');
    expect(views.settingsRow('voice-clone-sample')['title'], contains('已上传'));
    expect(views.settingsRow('voice-clone-pick')['title'], zh.companionCloneReplace);

    await views.settingsTap('voice-clone', value: false);
    await pumpFrames(tester);
    expect(store.writes.last.cloneOn, isFalse);
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('voice-clone-sample')));
    expect(views.settingsRow('voice-preset-voice'), isNotNull);
  });

  testWidgets('OpenAI and custom forms keep secret masking, fields and method writes', (tester) async {
    final store = _Store(const CompanionVoiceSettings(source: CompanionVoiceSource.openai, openaiKey: 'sk-openai'));
    final views = await _pump(tester, store: store);
    expect(views.settings.toString(), isNot(contains('sk-openai')));
    await views.settingsTap('voice-key');
    await pumpFrames(tester, 8);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'sk-openai');
    await tester.enterText(find.byType(TextField), 'sk-new');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester);
    await tester.pump(const Duration(milliseconds: 450));
    await pumpFrames(tester);
    expect(store.writes.single.openaiKey, 'sk-new');

    await views.settingsTap('voice-openai-voice');
    await pumpFrames(tester, 8);
    expect(tester.widget<TextField>(find.byType(TextField)).decoration!.hintText, 'alloy');
    await tester.enterText(find.byType(TextField), 'nova');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester);
    await tester.pump(const Duration(milliseconds: 450));
    await pumpFrames(tester);
    expect(store.writes.last.openaiVoice, 'nova');

    await views.settingsTap('voice-source-custom');
    await pumpFrames(tester);
    expect(views.settingsRow('voice-custom-url')['title'], zh.companionVoiceUrl);
    expect(views.settingsRow('voice-custom-body')['title'], zh.companionVoiceBody);
    expect(views.settingsRow('voice-custom-post')['value'], isTrue);
    await views.settingsTap('voice-custom-get');
    await pumpFrames(tester);
    expect(store.writes.last.customPost, isFalse);
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('voice-custom-body')));
  });

  testWidgets('preview has busy guard, greeting callback, success and translated errors', (tester) async {
    final speaker = _Speaker()..gate = Completer<String?>();
    final before = ValueNotifier(false);
    addTearDown(before.dispose);
    final views = await _pump(tester, speaker: speaker, before: before);
    final old = _data(tester).actions['voice-preview']!;
    await views.settingsTap('voice-preview');
    await pumpFrames(tester);
    expect(speaker.previews, hasLength(1));
    expect(speaker.greetings.single, zh.companionVoiceHello);
    expect(before.value, isTrue);
    expect(views.settingsRow('voice-preview')['detail'], zh.companionVoicePreviewing);
    expect(views.settingsRow('voice-preview')['enabled'], isFalse);
    await old(true);
    expect(speaker.previews, hasLength(1));

    speaker.gate!.complete(null);
    await pumpFrames(tester);
    expect(views.settingsRow('voice-preview')['detail'], zh.companionVoicePreviewOk);
    speaker.gate = null;
    speaker.result = 'not-set-up';
    await views.settingsTap('voice-preview');
    await pumpFrames(tester);
    expect(views.settingsRow('voice-preview')['detail'], zh.companionVoiceNotSetUp);
  });

  testWidgets('total switch previews before enabling, stops before disabling and guards busy', (tester) async {
    final speaker = _Speaker();
    final store = _Store(const CompanionVoiceSettings(source: CompanionVoiceSource.system));
    final views = await _pump(tester, store: store, speaker: speaker);
    await views.settingsTap('voice-on', value: true);
    await pumpFrames(tester);
    expect(speaker.previews.single.on, isTrue);
    expect(store.writes.single.on, isTrue);
    expect(views.settingsRow('voice-on')['value'], isTrue);

    speaker.result = 'no-phone-voice';
    await views.settingsTap('voice-on', value: false);
    await pumpFrames(tester);
    expect(speaker.stops, 1);
    expect(store.writes.last.on, isFalse);
    expect(views.settingsRow('voice-on')['value'], isFalse);

    final writes = store.writes.length;
    await views.settingsTap('voice-on', value: true);
    await pumpFrames(tester);
    expect(store.writes, hasLength(writes), reason: 'failed greeting must not enable her voice');
    expect(views.settingsRow('voice-preview')['detail'], zh.companionVoiceUnavailable);
  });

  testWidgets('write errors surface in a retryable native info row', (tester) async {
    final store = _Store(const CompanionVoiceSettings(source: CompanionVoiceSource.system), fail: true);
    final views = await _pump(tester, store: store);
    await views.settingsTap('voice-source-deepseek');
    await pumpFrames(tester);
    expect(views.settingsRow('voice-error')['title'], zh.commonSaveFailedRetry);
    expect(views.settingsRow('voice-preview')['enabled'], isTrue);
    expect(views.settingsRow('voice-source-deepseek')['enabled'], isTrue);
  });

  testWidgets('host A-B-A, connection and old settings snapshots reject captured callbacks', (tester) async {
    final host = _Host(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
    final views = await _pump(
      tester,
      host: host,
      extra: [activeConnectionProvider.overrideWith((ref) => ref.watch(connection))],
    );
    final beforeHost = _data(tester).actions['voice-source-deepseek']!;
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    host.switchTo(HostRef.local);
    await pumpFrames(tester);
    await beforeHost(true);
    await pumpFrames(tester);
    expect(views.settingsRow('voice-source-system')['value'], isTrue);

    final beforeConnection = _data(tester).actions['voice-source-deepseek']!;
    ProviderScope.containerOf(tester.element(find.byType(NativeSettingsPage)))
        .read(connection.notifier)
        .state = AsyncData<HostConnection?>(
      fakeConnection,
    );
    await pumpFrames(tester);
    await beforeConnection(true);
    await pumpFrames(tester);
    expect(views.settingsRow('voice-source-system')['value'], isTrue);

    final beforeSnapshot = _data(tester).actions['voice-source-deepseek']!;
    ProviderScope.containerOf(tester.element(find.byType(NativeSettingsPage)))
        .read(companionVoiceSettingsProvider.notifier)
        .update(const CompanionVoiceSettings(source: CompanionVoiceSource.openai));
    await pumpFrames(tester);
    await beforeSnapshot(true);
    await pumpFrames(tester);
    expect(views.settingsRow('voice-source-openai')['value'], isTrue);

    final beforeRoute = _data(tester).actions['voice-source-deepseek']!;
    final navigator = Navigator.of(tester.element(find.byType(NativeSettingsPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('next')))));
    await pumpFrames(tester, 8);
    navigator.pop();
    await pumpFrames(tester, 8);
    await beforeRoute(true);
    await pumpFrames(tester);
    expect(views.settingsRow('voice-source-openai')['value'], isTrue);
  });

  testWidgets('an old preview result cannot update a new host or a replacement page', (tester) async {
    final host = _Host(HostRef.local);
    final speaker = _Speaker()..gate = Completer<String?>();
    final views = await _pump(tester, host: host, speaker: speaker);
    await views.settingsTap('voice-preview');
    await pumpFrames(tester);
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    speaker.gate!.complete(null);
    await pumpFrames(tester);
    expect(views.settingsRow('voice-preview')['detail'], isNot(zh.companionVoicePreviewOk));

    expect(views.settingsRow('voice-preview')['enabled'], isTrue);
    speaker.gate = Completer<String?>();
    await views.settingsTap('voice-preview');
    await pumpFrames(tester);
    final second = speaker.gate!;
    await tester.pumpWidget(const SizedBox.shrink());
    second.complete('no-phone-voice');
    await pumpFrames(tester);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a retired write cannot show its error or leave the new target busy', (tester) async {
    final gate = Completer<void>();
    final store = _Store(const CompanionVoiceSettings(source: CompanionVoiceSource.system), fail: true, gate: gate);
    final host = _Host(HostRef.local);
    final views = await _pump(tester, store: store, host: host);
    await views.settingsTap('voice-source-deepseek');
    await pumpFrames(tester);
    expect(views.settingsRow('voice-source-deepseek')['enabled'], isFalse);
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    expect(views.settingsRow('voice-source-deepseek')['enabled'], isFalse);
    gate.complete();
    await pumpFrames(tester);
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('voice-error')));
    expect(views.settingsRow('voice-source-deepseek')['enabled'], isTrue);
  });

  testWidgets('a recording picked for an old host is not kept or written', (tester) async {
    final picked = Completer<(Stream<List<int>>, int?)>();
    final folder = Directory.systemTemp.createTempSync('native-voice-stale-clone');
    addTearDown(() => folder.deleteSync(recursive: true));
    final store = _Store(
      const CompanionVoiceSettings(source: CompanionVoiceSource.preset, preset: 'mimo', cloneOn: true),
    );
    final host = _Host(HostRef.local);
    final views = await _pump(
      tester,
      store: store,
      host: host,
      sampleFolder: () async => folder,
      picker: () => picked.future,
    );
    await views.settingsTap('voice-clone-pick');
    await pumpFrames(tester);
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    picked.complete((Stream.value([1, 2, 3]), 3));
    await pumpFrames(tester, 8);
    expect(store.writes, isEmpty);
    expect(folder.listSync(), isEmpty);
    expect(views.settingsRow('voice-clone-pick')['enabled'], isTrue);
  });

  testWidgets('an old dialog result cannot write into a replacement settings snapshot', (tester) async {
    final store = _Store(const CompanionVoiceSettings(source: CompanionVoiceSource.preset, preset: 'mimo'));
    final views = await _pump(tester, store: store);
    await views.settingsTap('voice-key');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'old-secret');
    ProviderScope.containerOf(tester.element(find.byType(NativeSettingsPage)))
        .read(companionVoiceSettingsProvider.notifier)
        .update(const CompanionVoiceSettings(source: CompanionVoiceSource.openai));
    await tester.pump();
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester);
    await tester.pump(const Duration(milliseconds: 450));
    await pumpFrames(tester);
    expect(store.writes, hasLength(1), reason: 'only the explicit provider write is allowed');
  });

  testWidgets('native failure retries in place and cancel returns to the previous page', (tester) async {
    final views = await _pump(tester, failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await pumpFrames(tester, 8);
    expect(views.settings, isNotNull);

    final navigator = Navigator.of(tester.element(find.byType(NativeSettingsPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('previous')))));
    await pumpFrames(tester, 8);
    views.failSettings = true;
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const CompanionVoicePage())));
    await pumpFrames(tester, 8);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    expect(find.text('previous'), findsOneWidget);
  });

  testWidgets('non-Android keeps the complete original Flutter form', (tester) async {
    await _pump(
      tester,
      os: 'ios',
      initial: const CompanionVoiceSettings(source: CompanionVoiceSource.openai),
    );
    expect(find.byType(NativeCompanionVoicePage), findsNothing);
    expect(find.byKey(const ValueKey('voice-source-follow')), findsOneWidget);
    expect(find.byKey(const ValueKey('voice-source-openai')), findsOneWidget);
    expect(find.byType(TextField), findsWidgets);
    await tester.scrollUntilVisible(
      find.text(zh.companionVoicePreview),
      300,
      scrollable: find.byType(Scrollable).first,
    );
    expect(find.text(zh.companionVoicePreview), findsOneWidget);
  });
}
