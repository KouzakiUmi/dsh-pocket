import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/speech/speech_audio.dart';
import 'package:dsh_app/speech/speech_settings.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/streaming_asr_model_state.dart';
import 'package:dsh_app/state/voice_model_state.dart';
import 'package:dsh_app/state/voice_settings.dart';
import 'package:dsh_app/state/voice_state.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/settings/voice_settings_page.dart';
import 'package:dsh_remote/dsh_remote.dart' as remote;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/composer_fakes.dart' show FakeVoiceBridge, readySpeechCatalog;
import '../chat/support/harness.dart';
import '../engine_settings/support.dart' as engine;
import '../phone/support.dart' show FixedActiveHost, FixedHosts;
import '../support/native_settings_view.dart';

const _modelId = 'sensevoice-local';

final _testConnectionProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _VoiceModel extends VoiceModelController {
  _VoiceModel(this.fixed);

  final VoiceModelState fixed;
  final actions = <String>[];

  @override
  VoiceModelState build() => fixed;

  @override
  Future<void> refresh() async {}

  @override
  Future<bool> metered() async => false;

  @override
  bool get downloadStopping => false;

  @override
  Future<void> download() async => actions.add('download');

  @override
  Future<void> redownload() async => actions.add('redownload');

  @override
  Future<void> cancel() async => actions.add('cancel');

  @override
  Future<bool> delete() async {
    actions.add('delete');
    return true;
  }
}

class _StreamingModel extends StreamingAsrModelController {
  _StreamingModel(this.fixed);

  final StreamingAsrModelState fixed;
  final actions = <String>[];

  @override
  StreamingAsrModelState build() => fixed;

  @override
  Future<void> download() async => actions.add('download');

  @override
  Future<void> cancel() async => actions.add('cancel');

  @override
  Future<void> delete() async {
    actions.add('delete');
  }
}

class _Cloud extends CloudAsrController {
  _Cloud(this.fixed);

  final CloudAsrSettings fixed;
  final updates = <CloudAsrSettings>[];

  @override
  CloudAsrSettings build() => fixed;

  @override
  Future<CloudAsrSettings> ready() async => state;

  @override
  Future<void> update(CloudAsrSettings next) async {
    updates.add(next);
    state = next;
  }
}

class _RemoteHost implements remote.RemoteRpcClient {
  final _closed = Completer<remote.SecureChannelClosed>();
  final calls = <String>[];
  String phase = 'unprepared';
  String? unavailable;
  Completer<void>? prepareGate;

  late final client = remote.DshClient.withCarrier(
    remote.RemoteTunnelCarrier(
      hostId: 'pc',
      open: (_) async => remote.RemoteHostSession(rpc: this, capabilities: const []),
    ),
  );

  @override
  bool get isClosed => _closed.isCompleted;

  @override
  Future<remote.SecureChannelClosed> get done => _closed.future;

  @override
  Future<void> close() async => _closed.complete(const remote.SecureChannelClosed('CLIENT_CLOSED', 'test'));

  @override
  Future<Object?> call(String method, Object? params, {Duration? timeout}) async {
    expect(method, 'harness.remote.call');
    final wire = params! as Map;
    final endpoint = wire['endpoint'] as String;
    calls.add(endpoint);
    switch (endpoint) {
      case 'speech/catalog':
        if (unavailable case final code?) {
          return {
            'ok': false,
            'error': {'code': code, 'message': 'disabled'},
          };
        }
        return {'ok': true, 'value': readySpeechCatalog(phase: phase)};
      case 'speech/prepare':
        phase = 'downloading';
        await prepareGate?.future;
      case 'speech/cancelPreparation':
        phase = 'cancelled';
      default:
        fail('Unexpected call: $endpoint');
    }
    return {'ok': true};
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _NativePage {
  _NativePage(this.channel, this._readModel, this.container);

  final MethodChannel channel;
  final Map<String, Object?> Function() _readModel;
  final ProviderContainer container;

  Map<String, Object?> get model => _readModel();

  List<Map<String, Object?>> get groups => [
    for (final group in model['groups'] as List) Map<String, Object?>.from(group),
  ];

  List<Map<String, Object?>> get rows => [
    for (final group in groups)
      for (final row in group['rows'] as List) Map<String, Object?>.from(row),
  ];

  Map<String, Object?> row(String id) => rows.singleWhere((row) => row['id'] == id);

  Future<void> emit(WidgetTester tester, String id, Object? value) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('row', {'viewEpoch': model['viewEpoch'], 'id': id, 'value': value})),
      (_) {},
    );
    await engine.flush(tester);
  }
}

Future<_NativePage> _pump(
  WidgetTester tester, {
  VoiceModelController? voice,
  StreamingAsrModelController? streaming,
  CloudAsrController? cloud,
  _RemoteHost? remoteHost,
  bool remoteDisconnected = false,
  HostRef host = HostRef.local,
}) async {
  Map<String, Object?>? model;
  MethodChannel? channel;
  mockNativeSettingsView((nativeChannel, rendered) {
    channel = nativeChannel;
    model = Map<String, Object?>.from(rendered);
  });
  final connection = remoteHost == null
      ? null
      : HostConnection(client: remoteHost.client, isLocal: false, kind: HostKind.relay, hostId: 'pc');
  await engine.pumpPage(
    tester,
    const VoiceSettingsPage(),
    height: 1800,
    overrides: [
      operatingSystemProvider.overrideWithValue('android'),
      activeHostProvider.overrideWith(() => FixedActiveHost(host)),
      hostsProvider.overrideWith(FixedHosts.new),
      voiceBridgeProvider.overrideWithValue(FakeVoiceBridge()),
      voiceModelProvider.overrideWith(
        () => voice ?? _VoiceModel(const VoiceModelState(status: VoiceModelStatus.absent)),
      ),
      streamingAsrModelProvider.overrideWith(
        () => streaming ?? _StreamingModel(const StreamingAsrModelState(status: StreamingAsrModelStatus.absent)),
      ),
      if (cloud != null) cloudAsrProvider.overrideWith(() => cloud),
      _testConnectionProvider.overrideWith(
        (ref) => remoteDisconnected
            ? const AsyncLoading<HostConnection?>()
            : connection == null
            ? const AsyncData(null)
            : AsyncData(connection),
      ),
      activeConnectionProvider.overrideWith((ref) => ref.watch(_testConnectionProvider)),
    ],
  );
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
  expect(model, isNotNull);
  expect(channel, isNotNull);
  return _NativePage(channel!, () => model!, ProviderScope.containerOf(tester.element(find.byType(VoiceSettingsPage))));
}

Future<void> _closeRemote(WidgetTester tester, _RemoteHost host) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final closing = host.client.close();
  await tester.pump();
  await tester.pump(Duration.zero);
  await closing;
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

  testWidgets('Android owns the whole page and maps every section to native rows', (tester) async {
    final page = await _pump(tester);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(VoiceModelCard), findsNothing);
    expect(find.byType(StreamingAsrModelCard), findsNothing);
    expect(find.byType(TextField), findsNothing);
    expect(page.groups.map((group) => group['id']), ['reading', 'mode', 'voice-model', 'live-model', 'call']);
    expect(page.rows.map((row) => row['id']).toSet(), hasLength(page.rows.length));
    for (final mode in VoiceMode.values) {
      expect(page.row('voice-mode-${mode.name}')['kind'], 'radio');
      expect(page.row('voice-mode-${mode.name}')['enabled'], isTrue);
    }
    expect(page.row('speech-voice')['kind'], 'action');
    expect(page.row('voice-model-status')['kind'], 'info');
    expect(page.row('live-model-status')['kind'], 'info');
    expect(page.row('voice-model-download')['enabled'], isTrue);
    expect(page.row('live-model-download')['enabled'], isTrue);
    expect(page.row('speech-call-pause')['kind'], 'choice');
    for (final id in ['barge-in', 'spoken', 'speaker', 'cue', 'background', 'in-header']) {
      expect(page.row('speech-call-$id')['kind'], 'toggle');
    }
    expect(page.row('speech-call-in-header')['value'], isFalse);
    expect(page.row('speech-call-in-header')['title'], zh.speechCallInHeader);
    expect(page.row('speech-call-in-header')['detail'], zh.speechCallInHeaderHint);
    expect(tester.takeException(), isNull);
  });

  testWidgets('native mode, call and cloud actions keep using the Dart settings controllers', (tester) async {
    const secret = 'sk-native-voice-secret';
    final cloud = _Cloud(const CloudAsrSettings(base: 'https://old.example/v1', key: secret, model: 'old-model'));
    final page = await _pump(tester, cloud: cloud);

    await page.emit(tester, 'voice-mode-engine', true);
    expect(page.container.read(voiceSettingsProvider), VoiceMode.engine);
    expect(page.row('voice-mode-engine')['value'], isTrue);

    await page.emit(tester, 'voice-mode-cloud', true);
    expect(page.container.read(voiceSettingsProvider), VoiceMode.cloud);
    expect(page.row('voice-mode-cloud')['value'], isTrue);
    expect(page.groups.map((group) => group['id']), contains('cloud'));
    expect(jsonEncode(page.model), isNot(contains(secret)));
    expect(page.row('voice-cloud-key')['detail'], zh.engineFieldConfigured);

    await page.emit(tester, 'voice-cloud-base', '  https://new.example/v1  ');
    await page.emit(tester, 'voice-cloud-model', '  new-model  ');
    expect(cloud.updates.last.base, 'https://new.example/v1');
    expect(cloud.updates.last.model, 'new-model');
    expect(page.row('voice-cloud-base')['value'], 'https://new.example/v1');

    await page.emit(tester, 'voice-cloud-key', true);
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('secret-input')), 'sk-replacement');
    await tester.pump();
    await tester.tap(find.text('完成'));
    await engine.flush(tester);
    expect(cloud.updates.last.key, 'sk-replacement');
    expect(jsonEncode(page.model), isNot(contains('sk-replacement')));

    await page.emit(tester, 'speech-call-barge-in', false);
    await page.emit(tester, 'speech-call-background', false);
    await page.emit(tester, 'speech-call-in-header', true);
    await page.emit(tester, 'speech-call-pause', 2);
    final call = page.container.read(callSettingsProvider);
    expect(call.bargeIn, isFalse);
    expect(call.background, isFalse);
    expect(call.showInChatHeader, isTrue);
    expect(call.pause, CallPause.patient);
    expect(page.row('speech-call-in-header')['value'], isTrue);
    final prefs = await SharedPreferences.getInstance();
    expect(jsonDecode(prefs.getString('speech_call_v1')!)['showInChatHeader'], isTrue);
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
        voiceBridgeProvider.overrideWithValue(
          FakeVoiceBridge(caps: VoiceCapabilities(recognizer: true, recorder: true, languages: const [])),
        ),
        voiceModelProvider.overrideWith(() => _VoiceModel(const VoiceModelState(status: VoiceModelStatus.absent))),
        streamingAsrModelProvider.overrideWith(
          () => _StreamingModel(const StreamingAsrModelState(status: StreamingAsrModelStatus.absent)),
        ),
      ],
    );
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('speech-call-in-header')), findsNothing);
    expect(find.text(zh.speechCallInHeader), findsNothing);
    expect(find.byKey(const ValueKey('speech-call-background')), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('voice model actions retain their download, cancel, retry and delete behavior', (tester) async {
    final absent = _VoiceModel(const VoiceModelState(status: VoiceModelStatus.absent));
    final page = await _pump(tester, voice: absent);
    await page.emit(tester, 'voice-model-download', true);
    expect(absent.actions, ['download']);

    await tester.pumpWidget(const SizedBox.shrink());
    final downloading = _VoiceModel(const VoiceModelState(status: VoiceModelStatus.downloading, doneBytes: 108000000));
    final busyPage = await _pump(tester, voice: downloading);
    expect(busyPage.row('voice-model-status')['detail'], contains('44%'));
    await busyPage.emit(tester, 'voice-model-cancel', true);
    expect(downloading.actions, ['cancel']);

    await tester.pumpWidget(const SizedBox.shrink());
    final failed = _VoiceModel(
      const VoiceModelState(status: VoiceModelStatus.failed, failure: VoiceModelFailure.network),
    );
    final failedPage = await _pump(tester, voice: failed);
    expect(failedPage.row('voice-model-status')['detail'], contains(zh.voiceModelFailed));
    expect(failedPage.row('voice-model-retry')['enabled'], isTrue);
    await failedPage.emit(tester, 'voice-model-retry', true);
    expect(failed.actions, ['download']);

    await tester.pumpWidget(const SizedBox.shrink());
    final ready = _VoiceModel(const VoiceModelState(status: VoiceModelStatus.ready, doneBytes: voiceModelDefaultBytes));
    final readyPage = await _pump(tester, voice: ready);
    expect(readyPage.row('voice-model-redownload')['enabled'], isTrue);
    await readyPage.emit(tester, 'voice-model-delete', true);
    expect(find.text(zh.voiceModelDeleteTitle), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('voice-model-delete-ok')));
    await tester.pumpAndSettle();
    expect(ready.actions, ['delete']);
  });

  testWidgets('streaming recognizer actions stay wired to their controller and confirmation', (tester) async {
    final absent = _StreamingModel(const StreamingAsrModelState(status: StreamingAsrModelStatus.absent));
    final page = await _pump(tester, streaming: absent);
    await page.emit(tester, 'live-model-download', true);
    expect(absent.actions, ['download']);

    await tester.pumpWidget(const SizedBox.shrink());
    final ready = _StreamingModel(const StreamingAsrModelState(status: StreamingAsrModelStatus.ready));
    final readyPage = await _pump(tester, streaming: ready);
    await readyPage.emit(tester, 'live-model-delete', true);
    expect(find.text(zh.speechLiveDeleteTitle), findsOneWidget);
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text(zh.commonDelete)));
    await tester.pumpAndSettle();
    expect(ready.actions, ['delete']);
  });

  testWidgets('remote speech rows prepare the host model without enabling phone recording or changing the mode', (
    tester,
  ) async {
    SharedPreferences.setMockInitialValues({VoiceSettingsController.preferenceKey: 'system'});
    final host = _RemoteHost();
    final page = await _pump(tester, remoteHost: host, host: const HostRef.relay('pc'));
    expect(page.groups.map((group) => group['id']), isNot(contains('voice-model')));
    expect(page.groups.map((group) => group['id']), contains('remote-speech'));
    expect(page.row('remote-speech-$_modelId')['kind'], 'info');
    expect(page.row('voice-mode-engine')['enabled'], isFalse);
    expect(page.row('remote-speech-action-$_modelId')['enabled'], isTrue);

    await page.emit(tester, 'remote-speech-action-$_modelId', true);
    expect(host.calls, contains('speech/prepare'));
    expect(host.phase, 'downloading');
    expect(page.container.read(voiceSettingsProvider), VoiceMode.system);
    await _closeRemote(tester, host);
  });

  testWidgets('a remote action keeps its own host identity while another client becomes active', (tester) async {
    final firstGate = Completer<void>();
    final secondGate = Completer<void>();
    final first = _RemoteHost()..prepareGate = firstGate;
    final second = _RemoteHost()..prepareGate = secondGate;
    final page = await _pump(tester, remoteHost: first, host: const HostRef.relay('pc'));
    await page.emit(tester, 'remote-speech-action-$_modelId', true);
    expect(page.row('remote-speech-action-$_modelId')['enabled'], isFalse);

    page.container.read(_testConnectionProvider.notifier).state = AsyncData(
      HostConnection(client: second.client, isLocal: false, kind: HostKind.relay, hostId: 'pc'),
    );
    await engine.flush(tester);
    expect(page.row('remote-speech-action-$_modelId')['enabled'], isTrue);
    await page.emit(tester, 'remote-speech-action-$_modelId', true);
    expect(second.calls, contains('speech/prepare'));
    expect(page.row('remote-speech-action-$_modelId')['enabled'], isFalse);

    firstGate.complete();
    await engine.flush(tester);
    expect(page.row('remote-speech-action-$_modelId')['enabled'], isFalse);
    secondGate.complete();
    await engine.flush(tester);
    expect(page.row('remote-speech-action-$_modelId')['enabled'], isTrue);
    expect(first.calls, ['speech/catalog', 'speech/prepare']);
    expect(second.calls, contains('speech/prepare'));
    await _closeRemote(tester, first);
    await _closeRemote(tester, second);
  });

  testWidgets('a relay without a connection stays explicit and disables the host engine', (tester) async {
    final page = await _pump(tester, host: const HostRef.relay('pc'), remoteDisconnected: true);
    expect(page.groups.map((group) => group['id']), contains('remote-speech'));
    expect(page.groups.map((group) => group['id']), isNot(contains('voice-model')));
    expect(page.row('remote-speech-status')['title'], zh.commonNotConnected);
    expect(page.row('voice-mode-engine')['enabled'], isFalse);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a failed remote catalog stays explicit and offers retry', (tester) async {
    final host = _RemoteHost()..unavailable = 'METHOD_NOT_ALLOWED';
    final page = await _pump(tester, remoteHost: host, host: const HostRef.relay('pc'));
    expect(page.row('remote-speech-status')['title'], zh.voiceSettingsFailed);
    expect(page.rows.any((row) => row['id'] == 'remote-speech-$_modelId'), isFalse);
    expect(page.row('remote-speech-retry')['kind'], 'action');
    expect(page.row('remote-speech-retry')['enabled'], isTrue);
    expect(page.row('voice-mode-engine')['enabled'], isFalse);
    await _closeRemote(tester, host);
  });

  testWidgets('a native view failure shows retry instead of falling back to Flutter controls', (tester) async {
    mockNativeSettingsView((_, _) => throw PlatformException(code: 'unavailable'));
    await engine.pumpPage(
      tester,
      const VoiceSettingsPage(),
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        voiceModelProvider.overrideWith(() => _VoiceModel(const VoiceModelState(status: VoiceModelStatus.absent))),
        streamingAsrModelProvider.overrideWith(
          () => _StreamingModel(const StreamingAsrModelState(status: StreamingAsrModelStatus.absent)),
        ),
      ],
    );
    addTearDown(() async {
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
    });
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.byType(VoiceModelCard), findsNothing);
    expect(find.byType(StreamingAsrModelCard), findsNothing);
    expect(find.byType(TextField), findsNothing);
  });
}
