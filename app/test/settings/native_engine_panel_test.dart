import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/ui/phone/trace/phone_trace_page.dart';
import 'package:dsh_app/ui/settings/direct_engine_settings.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/test_fonts.dart';

class _Runtime extends LocalRuntimeController {
  _Runtime(this.initial, {this.loaded = true});

  final RuntimeStatus initial;
  final bool loaded;

  @override
  LocalRuntimeState build() => LocalRuntimeState(status: initial, loaded: loaded);

  void update(RuntimeStatus next) => state = state.copyWith(status: next, loaded: true);
}

class _Bridge extends RuntimeBridge {
  final rootChanges = <bool>[];
  final directChanges = <bool>[];
  final tawcChanges = <bool>[];
  bool fail = false;

  @override
  Future<void> setPersonalRoot(bool enabled) async {
    rootChanges.add(enabled);
    if (fail) throw StateError('rejected');
  }

  @override
  Future<void> setDirectEngine(bool enabled) async {
    directChanges.add(enabled);
    if (fail) throw StateError('rejected');
  }

  @override
  Future<void> setTawcEngine(bool enabled) async {
    tawcChanges.add(enabled);
    if (fail) throw StateError('rejected');
  }
}

Future<void> _mountPanel(
  WidgetTester tester,
  _Runtime runtime,
  _Bridge bridge, {
  Locale locale = AppLocale.zhCN,
}) async {
  tester.view.physicalSize = const Size(360, 800);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [localRuntimeProvider.overrideWith(() => runtime), runtimeBridgeProvider.overrideWithValue(bridge)],
      child: MaterialApp(
        theme: withTestFonts(buildLightTheme()),
        locale: locale,
        supportedLocales: AppLocale.supported,
        localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
        home: const Scaffold(body: SingleChildScrollView(child: DirectEngineSettings())),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  tearDown(() => DirectEngineSettings.debugUseNativeOverride = null);

  testWidgets('nativeEnginePanelModel encodes current mode, availability, hints and codec safety', (tester) async {
    await tester.pumpWidget(
      MaterialApp(
        locale: AppLocale.zhCN,
        supportedLocales: AppLocale.supported,
        localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
        home: Builder(
          builder: (context) {
            final l10n = context.l10n;
            const runningDirect = LocalRuntimeState(
              loaded: true,
              status: RuntimeStatus(
                phase: RuntimePhase.running,
                personalRootEnabled: false,
                directEngineAvailable: true,
                directEngineEnabled: true,
                tawcEngineAvailable: true,
                currentExecutionMode: 'direct',
              ),
            );
            final liveModel = nativeEnginePanelModel(context, runningDirect);
            expect(liveModel['currentModeTitle'], l10n.phoneActualLaunchMode);
            expect(liveModel['currentModeValue'], l10n.phoneLaunchDirect);
            expect(liveModel['currentModeHint'], '');
            expect(liveModel['rootEnabled'], isFalse);
            expect(liveModel['directEnabled'], isFalse);
            expect(liveModel['tawcEnabled'], isFalse);
            expect(
              const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(liveModel)),
              liveModel,
            );

            const failedDirect = LocalRuntimeState(
              loaded: true,
              status: RuntimeStatus(
                phase: RuntimePhase.error,
                personalRootEnabled: false,
                directEngineAvailable: true,
                directEngineEnabled: true,
                tawcEngineAvailable: false,
                launchSelectedMode: 'direct',
                launchFailureReason: 'startFailed',
              ),
            );
            final failedModel = nativeEnginePanelModel(context, failedDirect);
            expect(failedModel['currentModeValue'], l10n.phoneLaunchNotObserved);
            expect(failedModel['currentModeHint'], '${l10n.phoneLastLaunchSelection}: ${l10n.phoneLaunchDirect}');
            expect(failedModel['showReturnCompatible'], isTrue);
            expect(failedModel['returnCompatibleEnabled'], isTrue);
            expect(failedModel['tawcEnabled'], isFalse);
            expect(failedModel['tawcHint'], l10n.phoneTawcUnavailable);

            const rootPreferred = LocalRuntimeState(
              loaded: true,
              status: RuntimeStatus(
                phase: RuntimePhase.installed,
                personalRootEnabled: true,
                directEngineAvailable: true,
                directEngineEnabled: true,
                tawcEngineAvailable: true,
                tawcEngineEnabled: true,
              ),
            );
            final rootModel = nativeEnginePanelModel(context, rootPreferred);
            expect(rootModel['rootValue'], isTrue);
            expect(rootModel['rootEnabled'], isTrue);
            expect(rootModel['directEnabled'], isFalse);
            expect(rootModel['tawcEnabled'], isFalse);
            expect(rootModel['directHint'], l10n.phonePersonalRootConfirm);
            return const SizedBox();
          },
        ),
      ),
    );
  });

  testWidgets('non-Android Flutter panel shows current mode and preserves all switches', (tester) async {
    DirectEngineSettings.debugUseNativeOverride = false;
    final runtime = _Runtime(
      const RuntimeStatus(
        phase: RuntimePhase.running,
        currentExecutionMode: 'tawcroot',
        tawcEngineAvailable: true,
        tawcEngineEnabled: true,
        directEngineAvailable: true,
      ),
    );
    await _mountPanel(tester, runtime, _Bridge());
    final l10n = lookupL10n(AppLocale.zhCN);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('engine-current-mode')), findsOneWidget);
    expect(find.text(l10n.phoneLaunchTawcroot), findsOneWidget);
    expect(find.byKey(const ValueKey('personal-root-enabled')), findsOneWidget);
    expect(find.byKey(const ValueKey('export-root-guardian')), findsOneWidget);
    expect(find.byKey(const ValueKey('ordinary-direct-enabled')), findsOneWidget);
  });

  testWidgets('Android native panel bridges render updates, height resize and actions', (tester) async {
    DirectEngineSettings.debugUseNativeOverride = true;
    const stopped = RuntimeStatus(
      phase: RuntimePhase.installed,
      directEngineAvailable: true,
      tawcEngineAvailable: true,
      launchSelectedMode: 'direct',
      directEngineEnabled: true,
      launchFailureReason: 'startFailed',
    );
    final runtime = _Runtime(stopped, loaded: false);
    final bridge = _Bridge();

    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final platformViewCalls = <MethodCall>[];
    final renderModels = <Map<Object?, Object?>>[];
    late MethodChannel viewChannel;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      platformViewCalls.add(call);
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      // Android returns the texture ID. The channel is keyed by the
      // platform view ID assigned by Flutter in the request.
      final id = (call.arguments as Map)['id'];
      viewChannel = MethodChannel('dsh/native/engine/$id');
      messenger.setMockMethodCallHandler(viewChannel, (call) async {
        if (call.method == 'render') {
          renderModels.add((call.arguments as Map).cast<Object?, Object?>());
        }
        return null;
      });
      return 7;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      messenger.setMockMethodCallHandler(viewChannel, null);
    });

    // Runtime still loading disables all switches and blocks native toggle actions.
    await _mountPanel(tester, runtime, bridge);
    expect(renderModels.first['rootEnabled'], isFalse);
    await messenger.handlePlatformMessage(
      viewChannel.name,
      viewChannel.codec.encodeMethodCall(const MethodCall('root', true)),
      (_) {},
    );
    await tester.pump();
    expect(bridge.rootChanges, isEmpty);

    runtime.update(stopped);
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    expect(platformViewCalls.where((c) => c.method == 'create').length, 1);
    final createArgs = platformViewCalls.firstWhere((c) => c.method == 'create').arguments as Map;
    expect(createArgs['viewType'], 'dsh/native/engine');

    // Simulate platform view height measurement callback resizing host SizedBox.
    await messenger.handlePlatformMessage(
      viewChannel.name,
      viewChannel.codec.encodeMethodCall(const MethodCall('height', 640.0)),
      (_) {},
    );
    await tester.pump();
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 640.0);

    // Invoke switches & returnCompatible from native view side.
    for (final call in const [
      MethodCall('root', true),
      MethodCall('direct', false),
      MethodCall('tawc', true),
      MethodCall('returnCompatible', null),
    ]) {
      await messenger.handlePlatformMessage(viewChannel.name, viewChannel.codec.encodeMethodCall(call), (_) {});
    }
    await tester.pumpAndSettle();

    expect(bridge.rootChanges, [true]);
    expect(bridge.directChanges, [false, false]);
    expect(bridge.tawcChanges, [true]);

    // Runtime status change pushes updated render model over MethodChannel.
    runtime.update(
      const RuntimeStatus(
        phase: RuntimePhase.running,
        currentExecutionMode: 'proot',
        directEngineAvailable: true,
        tawcEngineAvailable: true,
      ),
    );
    await tester.pumpAndSettle();
    expect(renderModels, isNotEmpty);
    expect(renderModels.last['currentModeValue'], lookupL10n(AppLocale.zhCN).phoneLaunchCompatible);
    expect(renderModels.last['rootEnabled'], isFalse);

    // Supply the Android diagnostics reply. An unhandled platform message
    // in the host test never resolves the page's loading indicator.
    const trace = MethodChannel('dsh/phone/trace');
    var listed = false;
    messenger.setMockMethodCallHandler(trace, (call) async {
      expect(call.method, 'list');
      listed = true;
      return <Object?>[];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(trace, null));

    // Open trace screen from native channel.
    await messenger.handlePlatformMessage(
      viewChannel.name,
      viewChannel.codec.encodeMethodCall(const MethodCall('openTrace', null)),
      (_) {},
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    expect(find.byType(PhoneTracePage), findsOneWidget);
    expect(listed, isTrue);
    // The running engine still allows opening the trace. A delayed second
    // invocation from the covered panel must not push another trace page.
    await messenger.handlePlatformMessage(
      viewChannel.name,
      viewChannel.codec.encodeMethodCall(const MethodCall('openTrace', null)),
      (_) {},
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    expect(find.byType(PhoneTracePage, skipOffstage: false), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('missing platform creation reply shows retry without Flutter fallback and ignores late reply', (
    tester,
  ) async {
    DirectEngineSettings.debugUseNativeOverride = true;
    final runtime = _Runtime(const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true));
    final pending = Completer<int>();
    final messenger = tester.binding.defaultBinaryMessenger;
    var createCount = 0;
    final createdChannels = <MethodChannel>[];
    final renders = <Map<Object?, Object?>>[];
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      createCount++;
      final args = call.arguments as Map;
      final id = args['id'];
      expect(args['params'], isNull);
      final channel = MethodChannel('dsh/native/engine/$id');
      createdChannels.add(channel);
      messenger.setMockMethodCallHandler(channel, (method) async {
        expect(method.method, 'render');
        renders.add((method.arguments as Map).cast<Object?, Object?>());
        return null;
      });
      if (createCount == 1) return pending.future;
      return 16;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in createdChannels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });
    final bridge = _Bridge();
    await _mountPanel(tester, runtime, bridge);
    await tester.pump(const Duration(seconds: 5));
    await tester.pump();
    final l10n = lookupL10n(AppLocale.zhCN);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSection), findsNothing);
    expect(find.byKey(const ValueKey('personal-root-enabled')), findsNothing);
    expect(find.text(l10n.engineSettingsReadFailed), findsOneWidget);
    expect(find.byKey(const ValueKey('native-engine-retry')), findsOneWidget);

    // A late creation reply from the timed-out attempt must stay dead.
    pending.complete(15);
    await tester.pump();
    expect(find.byType(AndroidView), findsNothing);
    await messenger.handlePlatformMessage(
      createdChannels.first.name,
      createdChannels.first.codec.encodeMethodCall(const MethodCall('root', true)),
      (_) {},
    );
    await tester.pump();
    expect(bridge.rootChanges, isEmpty);

    // Updating runtime while failed passes the latest model on retry.
    runtime.update(
      const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true, directEngineEnabled: true),
    );
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('native-engine-retry')));
    await tester.pumpAndSettle();
    expect(createCount, 2);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-engine-retry')), findsNothing);
    expect(renders.single['directValue'], isTrue);

    // Stale callbacks from the old channel must still be ignored after retry.
    await messenger.handlePlatformMessage(
      createdChannels.first.name,
      createdChannels.first.codec.encodeMethodCall(const MethodCall('direct', false)),
      (_) {},
    );
    await tester.pump();
    expect(bridge.directChanges, isEmpty);

    // The retried channel accepts valid actions.
    await messenger.handlePlatformMessage(
      createdChannels.last.name,
      createdChannels.last.codec.encodeMethodCall(const MethodCall('direct', false)),
      (_) {},
    );
    await tester.pump();
    expect(bridge.directChanges, [false]);
  });

  testWidgets('render failure shows retry without Flutter fallback and invalidates the old instance', (tester) async {
    DirectEngineSettings.debugUseNativeOverride = true;
    final runtime = _Runtime(const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true));
    final bridge = _Bridge();
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var missingRender = false;
    var failRender = true;
    final channels = <MethodChannel>[];
    final renders = <Map<Object?, Object?>>[];
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'create') {
        final id = (call.arguments as Map)['id'];
        final channel = MethodChannel('dsh/native/engine/$id');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (method) async {
          expect(method.method, 'render');
          renders.add((method.arguments as Map).cast<Object?, Object?>());
          if (failRender) {
            missingRender = true;
            throw MissingPluginException();
          }
          return null;
        });
        return 8 + channels.length;
      }
      if (call.method == 'resize') return call.arguments;
      return null;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    await _mountPanel(tester, runtime, bridge);

    // The initial render failed. Keep the latest model for the retry.
    expect(missingRender, isTrue);
    expect(renders.single['directValue'], isFalse);
    runtime.update(
      const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true, directEngineEnabled: true),
    );
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSection), findsNothing);
    expect(find.byKey(const ValueKey('personal-root-enabled')), findsNothing);
    expect(find.text(lookupL10n(AppLocale.zhCN).engineSettingsReadFailed), findsOneWidget);
    expect(find.byKey(const ValueKey('native-engine-retry')), findsOneWidget);

    // Old channel callbacks must be ignored once failed.
    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('root', true)),
      (_) {},
    );
    await tester.pump();
    expect(bridge.rootChanges, isEmpty);

    // Retry mounts a fresh AndroidView and rejects stale height/action calls from the old channel.
    failRender = false;
    await tester.tap(find.byKey(const ValueKey('native-engine-retry')));
    await tester.pumpAndSettle();
    expect(channels, hasLength(2));
    expect(renders.last['directValue'], isTrue);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-engine-retry')), findsNothing);

    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('height', 900.0)),
      (_) {},
    );
    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('root', true)),
      (_) {},
    );
    await tester.pump();
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 560.0);
    expect(bridge.rootChanges, isEmpty);

    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(const MethodCall('root', true)),
      (_) {},
    );
    await tester.pump();
    expect(bridge.rootChanges, [true]);
  });

  testWidgets('render timeout shows retry prompt without Flutter fallback', (tester) async {
    DirectEngineSettings.debugUseNativeOverride = true;
    final runtime = _Runtime(const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true));
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    var hang = false;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'];
      final channel = MethodChannel('dsh/native/engine/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (method) async {
        if (hang) await Future<void>.delayed(const Duration(seconds: 5));
        return null;
      });
      return 20 + channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    await _mountPanel(tester, runtime, _Bridge());
    hang = true;
    runtime.update(
      const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true, directEngineEnabled: true),
    );
    await tester.pump();
    await tester.pump(const Duration(seconds: 4));
    await tester.pump();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSection), findsNothing);
    expect(find.byKey(const ValueKey('native-engine-retry')), findsOneWidget);

    hang = false;
    await tester.tap(find.byKey(const ValueKey('native-engine-retry')));
    await tester.pumpAndSettle();
    expect(channels, hasLength(2));
    expect(find.byType(AndroidView), findsOneWidget);
    // Drain the old hanging render timer cleanly.
    await tester.pump(const Duration(seconds: 2));
  });
}
