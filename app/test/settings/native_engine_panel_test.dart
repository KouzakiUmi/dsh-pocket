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

  testWidgets('non-Android Flutter fallback shows current mode and preserves all switches', (tester) async {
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

  testWidgets('Android native panel bridges render updates, height resize, actions and fallback', (tester) async {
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
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('missing platform creation reply restores Flutter controls', (tester) async {
    DirectEngineSettings.debugUseNativeOverride = true;
    final runtime = _Runtime(const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true));
    final pending = Completer<int>();
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'create') return pending.future;
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
    await _mountPanel(tester, runtime, _Bridge());
    await tester.pump(const Duration(seconds: 5));
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('personal-root-enabled')), findsOneWidget);
    pending.complete(15);
    await tester.pump();
  });

  testWidgets('falls back to Flutter SettingsSection if native render channel is missing', (tester) async {
    DirectEngineSettings.debugUseNativeOverride = true;
    final runtime = _Runtime(const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true));
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var missingRender = false;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'create') {
        final id = (call.arguments as Map)['id'];
        final channel = MethodChannel('dsh/native/engine/$id');
        messenger.setMockMethodCallHandler(channel, (method) async {
          expect(method.method, 'render');
          missingRender = true;
          throw MissingPluginException();
        });
        return 9;
      }
      if (call.method == 'resize') return call.arguments;
      return null;
    });
    // A null platform reply (not an unresolved host Future) signals a missing plugin.
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));

    await _mountPanel(tester, runtime, _Bridge());

    // Trigger didUpdateWidget -> _render() while native channel is missing -> falls back to Flutter UI.
    runtime.update(
      const RuntimeStatus(phase: RuntimePhase.installed, directEngineAvailable: true, directEngineEnabled: true),
    );
    await tester.pumpAndSettle();

    expect(missingRender, isTrue);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SettingsSection), findsOneWidget);
    expect(find.byKey(const ValueKey('personal-root-enabled')), findsOneWidget);
  });
}
