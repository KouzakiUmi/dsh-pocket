import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/ui/phone/trace/phone_trace_page.dart';
import 'package:dsh_app/ui/settings/direct_engine_settings.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';

import '../support/native_settings_view.dart';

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

class _DeveloperPage extends ConsumerStatefulWidget {
  const _DeveloperPage();
  @override
  ConsumerState<_DeveloperPage> createState() => _DeveloperPageState();
}

class _DeveloperPageState extends ConsumerState<_DeveloperPage> with EngineDiagnosticControls {
  @override
  Widget build(BuildContext context) {
    final data = NativeSettingsData(context.l10n);
    return NativeSettingsPage(
      title: context.l10n.pluginsDiagnostics,
      data: data,
      groups: [developerSettingsGroup(data)],
    );
  }
}

Future<void> _mountPanel(
  WidgetTester tester,
  _Runtime runtime,
  _Bridge bridge, {
  Widget home = const _DeveloperPage(),
}) async {
  tester.view.physicalSize = const Size(360, 800);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [localRuntimeProvider.overrideWith(() => runtime), runtimeBridgeProvider.overrideWithValue(bridge)],
      child: MaterialApp(
        theme: withTestFonts(buildLightTheme()),
        locale: AppLocale.zhCN,
        supportedLocales: AppLocale.supported,
        localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
        home: home,
      ),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  late MethodChannel channel;
  late Map model;
  setUp(
    () => mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
    }),
  );
  Map row(String id) => ((model['groups'] as List).single['rows'] as List).singleWhere((r) => r['id'] == id) as Map;
  Future<void> emit(String id, [bool value = true]) => messenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(MethodCall('row', {'id': id, 'value': value, 'viewEpoch': model['viewEpoch']})),
    (_) {},
  );
  testWidgets('non-Android Flutter panel shows current mode and preserves all switches', (tester) async {
    final runtime = _Runtime(
      const RuntimeStatus(
        phase: RuntimePhase.running,
        currentExecutionMode: 'tawcroot',
        tawcEngineAvailable: true,
        tawcEngineEnabled: true,
        directEngineAvailable: true,
      ),
    );
    await _mountPanel(
      tester,
      runtime,
      _Bridge(),
      home: const Scaffold(body: SingleChildScrollView(child: DirectEngineSettings())),
    );
    final l10n = lookupL10n(AppLocale.zhCN);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('engine-current-mode')), findsOneWidget);
    expect(find.text(l10n.phoneLaunchTawcroot), findsOneWidget);
    expect(find.byKey(const ValueKey('personal-root-enabled')), findsOneWidget);
    expect(find.byKey(const ValueKey('export-root-guardian')), findsOneWidget);
    expect(find.byKey(const ValueKey('ordinary-direct-enabled')), findsOneWidget);
  });

  testWidgets('native settings page checks developer actions against live engine status', (tester) async {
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
    await _mountPanel(tester, runtime, bridge);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(row('personal-root-enabled')['enabled'], isFalse);
    await emit('personal-root-enabled');
    expect(bridge.rootChanges, isEmpty);
    runtime.update(stopped);
    await tester.pumpAndSettle();
    expect(row('return-compatible')['enabled'], isTrue);
    final codec = const StandardMessageCodec();
    expect(codec.decodeMessage(codec.encodeMessage(model)), model);
    await emit('personal-root-enabled');
    await emit('direct-engine', false);
    await emit('tawc-engine');
    await emit('return-compatible');
    expect(bridge.rootChanges, [true]);
    expect(bridge.directChanges, [false, false]);
    expect(bridge.tawcChanges, [true]);
    runtime.update(
      const RuntimeStatus(
        phase: RuntimePhase.running,
        currentExecutionMode: 'proot',
        directEngineAvailable: true,
        tawcEngineAvailable: true,
      ),
    );
    // Message from the last frame, before the new snapshot is rendered.
    await emit('personal-root-enabled');
    expect(bridge.rootChanges, [true]);
    await tester.pumpAndSettle();
    expect(row('engine-current-mode')['detail'], contains(lookupL10n(AppLocale.zhCN).phoneLaunchCompatible));
    for (final id in ['direct-engine', 'tawc-engine', 'personal-root-enabled']) {
      expect(row(id)['enabled'], isFalse);
    }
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

    await emit('engine-trace');
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    expect(find.byType(PhoneTracePage), findsOneWidget);
    expect(listed, isTrue);
    await emit('engine-trace');
    await tester.pump();
    expect(find.byType(PhoneTracePage, skipOffstage: false), findsOneWidget);
  });

  for (final duringCreate in [true, false]) {
    testWidgets('native settings ${duringCreate ? "creation" : "render"} timeout retires the previous channel', (
      tester,
    ) async {
      final gate = Completer<void>();
      final channels = <MethodChannel>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final id = call.arguments['id'] as int;
        final view = MethodChannel('dsh/native/settings_page/$id');
        channels.add(view);
        final first = channels.length == 1;
        messenger.setMockMethodCallHandler(view, (call) async {
          if (first && !duringCreate) await gate.future;
          return null;
        });
        addTearDown(() => messenger.setMockMethodCallHandler(view, null));
        if (first && duringCreate) await gate.future;
        return 800 + id;
      });
      final bridge = _Bridge();
      await _mountPanel(tester, _Runtime(const RuntimeStatus(phase: RuntimePhase.installed)), bridge);
      await tester.pump(const Duration(seconds: 5));
      await tester.pumpAndSettle();
      expect(find.byType(Switch), findsNothing);
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await tester.pumpAndSettle();
      expect(channels, hasLength(2));
      gate.complete();
      await tester.pumpAndSettle();
      final old = channels.first;
      await messenger.handlePlatformMessage(
        old.name,
        old.codec.encodeMethodCall(
          const MethodCall('row', {'viewEpoch': 1, 'id': 'personal-root-enabled', 'value': true}),
        ),
        (_) {},
      );
      expect(bridge.rootChanges, isEmpty);
      expect(find.byType(AndroidView), findsOneWidget);
    });
  }
}
