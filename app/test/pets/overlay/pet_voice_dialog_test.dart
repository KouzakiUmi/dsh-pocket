import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/pets/overlay_channel.dart';
import 'package:dsh_app/pets/pet_overlay_bridge.dart';
import 'package:dsh_app/pets/pet_voice_dialog.dart';
import 'package:dsh_app/runtime/android_background_turns.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_app/state/voice_state.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_app/ui/web/mode_home.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../chat/support/composer_fakes.dart';
import '../../chat/support/harness.dart' show testTheme;

class _Local extends LocalConnectionController {
  _Local(this.client);
  final DshClient client;
  @override
  Future<HostConnection?> build() async => HostConnection(client: client, isLocal: true);
}

void main() {
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  late MethodChannel channel;
  late Map model;
  late FakeVoiceBridge bridge;
  late Future<String?> result;
  late bool failRender;

  Future<void> open(WidgetTester tester, {bool fail = false, UiMode mode = UiMode.native, ThemePack? pack}) async {
    SharedPreferences.setMockInitialValues({UiModeController.key: mode.name});
    failRender = fail;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/pet_voice');
      final current = channel = MethodChannel("dsh/native/pet_voice/${args['id']}");
      messenger.setMockMethodCallHandler(current, (call) async {
        expect(call.method, 'render');
        model = call.arguments as Map;
        if (failRender) throw PlatformException(code: 'failed');
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(current, null));
      return 500 + (args['id'] as int);
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    final carrier = FakeRpcCarrier({
      'speech/catalog': (_) => readySpeechCatalog(),
      'speech/transcribe': (_) => {'text': 'offline words', 'audioSeconds': 1},
    });
    final client = DshClient.withCarrier(carrier);
    bridge = FakeVoiceBridge()..recording = silentWav(1);
    final container = ProviderContainer(
      overrides: [
        operatingSystemProvider.overrideWithValue('android'),
        petOverlayBridgeProvider.overrideWith((ref) {}),
        androidBackgroundTurnsProvider.overrideWith((ref) {}),
        localConnectionProvider.overrideWith(() => _Local(client)),
        voiceBridgeProvider.overrideWithValue(bridge),
      ],
    );
    addTearDown(container.dispose);
    addTearDown(client.close);
    await container.read(localConnectionProvider.future);

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: MaterialApp(
          theme: pack == null ? testTheme(Brightness.dark) : buildDarkTheme(themePack: pack),
          localizationsDelegates: L10n.localizationsDelegates,
          supportedLocales: AppLocale.supported,
          home: ModeHome(native: const SizedBox(), web: (_) => const SizedBox()),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final overlay = container.read(petOverlayChannelProvider);
    result = overlay.voiceFallback!('typed draft ');
    await tester.pumpAndSettle();
    expect(find.byType(PetVoiceDialog), findsOneWidget);
    expect(find.byType(TextField), findsNothing);
    if (!fail) expect(tester.getSize(find.byType(AndroidView)).width, 320);
    expect(model['text'], 'typed draft ');
    expect(bridge.calls, isEmpty);
    expect(await overlay.voiceFallback!('second'), 'second');
  }

  Future<void> emit(WidgetTester tester, String method, {int? epoch, String text = 'typed draft '}) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall(method, {'viewEpoch': epoch ?? model['viewEpoch'], if (method != 'ready') 'text': text}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('only a laid out native voice panel starts offline recording and returns the combined draft', (
    tester,
  ) async {
    await open(tester);
    await emit(tester, 'ready', epoch: 0);
    await emit(tester, 'toggle');
    expect(bridge.calls, isEmpty);
    await emit(tester, 'ready');
    await emit(tester, 'ready');
    expect(bridge.calls.where((c) => c.startsWith('recorder:')), hasLength(1));
    expect(bridge.calls, isNot(contains('recognizer')));
    expect(model['editable'], false);
    await emit(tester, 'toggle');
    expect(await result, contains('typed draft'));
    expect(await result, contains('offline words'));
    expect(find.byType(PetVoiceDialog), findsNothing);
  });

  testWidgets('missing layout acknowledgement offers retry and ignores late readiness', (tester) async {
    await open(tester);
    final abandoned = channel;
    await emit(tester, 'ready', epoch: 0);
    await tester.pump(const Duration(seconds: 5));
    await tester.pumpAndSettle();
    expect(bridge.calls, isEmpty);
    await tester.tap(find.byKey(const ValueKey('pet-voice-retry')));
    await tester.pumpAndSettle();
    expect(model['viewEpoch'], 2);
    await messenger.handlePlatformMessage(
      abandoned.name,
      abandoned.codec.encodeMethodCall(const MethodCall('ready', {'viewEpoch': 1})),
      (_) {},
    );
    await tester.pump();
    expect(bridge.calls, isEmpty);
    await emit(tester, 'ready');
    await tester.pump(const Duration(seconds: 5));
    expect(find.byKey(const ValueKey('pet-voice-retry')), findsNothing);
    expect(bridge.calls.where((c) => c.startsWith('recorder:')), hasLength(1));
    await emit(tester, 'close');
    expect(await result, 'typed draft ');
  });

  testWidgets('web home retries without a Flutter editor and closes an active recording', (tester) async {
    await open(tester, fail: true, mode: UiMode.web);
    failRender = false;
    await tester.tap(find.byKey(const ValueKey('pet-voice-retry')));
    await tester.pumpAndSettle();
    expect(model['viewEpoch'], 2);
    await emit(tester, 'ready', epoch: 1);
    expect(bridge.calls, isEmpty);
    await emit(tester, 'ready');
    await emit(tester, 'close', text: 'ignored during recording');
    expect(await result, 'typed draft ');
    expect(bridge.calls, contains('cancel'));
    expect(bridge.calls, isNot(contains('stop')));
  });

  testWidgets('render failure while recording stops the microphone and leaves cancel reachable', (tester) async {
    await open(tester);
    failRender = true;
    await emit(tester, 'ready');
    expect(bridge.calls, contains('cancel'));
    await tester.tap(find.byType(TextButton));
    await tester.pumpAndSettle();
    expect(await result, 'typed draft ');
  });

  testWidgets('native voice editor receives the theme outline and font before recording', (tester) async {
    const pack = ThemePack(
      id: 'pet',
      name: 'Voice',
      typography: ThemeTypographySpec(uiFont: 'serif'),
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, cardRadius: 12),
    );
    await open(tester, pack: pack);
    expect(model['uiFont'], {'family': 'serif'});
    expect(model['cardStyle']['shape'], 'bevel');
    expect(model['cardStyle']['radius'], 6.0);
    expect(tester.widget<Dialog>(find.byType(Dialog)).shape, isA<BeveledRectangleBorder>());
    expect(bridge.calls, isEmpty);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(await result, 'typed draft ');
  });

  testWidgets('system back cancels recording before the exit animation and preserves the draft', (tester) async {
    await open(tester);
    await emit(tester, 'ready');
    await tester.binding.handlePopRoute();
    expect(bridge.calls, contains('cancel'));
    await tester.pumpAndSettle();
    expect(await result, 'typed draft ');
  });
}
