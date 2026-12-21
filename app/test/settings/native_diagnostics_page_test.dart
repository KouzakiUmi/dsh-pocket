import 'dart:async';

import 'package:dsh_app/diagnostics/automatic_diagnostics.dart';
import 'package:dsh_app/diagnostics/diagnostics_channel.dart';
import 'package:dsh_app/diagnostics/system_ime_diagnostics.dart';
import 'package:dsh_app/diagnostics/system_ime_evidence.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/settings/diagnostics_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/native_settings_view.dart';
import '../diagnostics/automatic_diagnostics_test.dart' show sample;
import '../diagnostics/support/system_ime_fixture.dart';
import '../phone/support.dart' show FixedActiveHost;
import '../shell/golden_harness.dart';

class _Ime extends DiagnosticsChannel {
  final requests = <Completer<SystemImeEvidence>>[];
  @override
  Future<SystemImeEvidence> collectSystemIme() {
    final reply = Completer<SystemImeEvidence>();
    requests.add(reply);
    return reply.future;
  }

  @override
  Future<void> cancelSystemIme() async {}
}

void main() {
  late Map model;
  late MethodChannel channel;
  late _Ime ime;
  late AutomaticDiagnostics automatic;
  bool fail = false;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  setUp(() {
    fail = false;
    SharedPreferences.setMockInitialValues({});
    ime = _Ime();
    automatic = AutomaticDiagnostics(collect: () async => sample(), load: () async => {}, store: (_) async {});
    addTearDown(automatic.dispose);
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      if (fail) throw PlatformException(code: 'failed');
      model = snapshot;
    });
  });

  Future<ProviderContainer> pump(WidgetTester tester, {HostRef host = HostRef.local}) async {
    usePhoneSurface(tester);
    await tester.pumpWidget(
      goldenApp(
        home: const DiagnosticsPage(),
        brightness: Brightness.dark,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          localRuntimeProvider.overrideWith(
            () => FakeRuntime(
              const LocalRuntimeState(
                loaded: true,
                status: RuntimeStatus(
                  phase: RuntimePhase.running,
                  abi: 'arm64',
                  token: 'runtime-credential',
                  error: 'token=hidden-diagnostic-token',
                ),
              ),
            ),
          ),
          settingsProvider.overrideWith(
            () => FakeSettings(const AppSettings(loaded: true, apiKey: 'private-key-test')),
          ),
          activeHostProvider.overrideWith(() => FixedActiveHost(host)),
          diagnosticsChannelProvider.overrideWithValue(ime),
          automaticDiagnosticsProvider.overrideWithValue(automatic),
          nativeSessionStatsProvider.overrideWith((ref) async => 3),
          nativeSessionEnabledProvider.overrideWithValue(false),
          nativeRemoteSessionEnabledProvider.overrideWithValue(false),
        ],
      ),
    );
    await tester.pumpAndSettle();
    return ProviderScope.containerOf(tester.element(find.byType(DiagnosticsPage)));
  }

  Map row(String id) =>
      (model['groups'] as List).expand((g) => g['rows'] as List).singleWhere((r) => r['id'] == id) as Map;
  Future<void> emit(WidgetTester tester, String id, {Object value = true, int? epoch}) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('row', {'viewEpoch': epoch ?? model['viewEpoch'], 'id': id, 'value': value}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('one native diagnostics page preserves redaction and next-start reading choices', (tester) async {
    final container = await pump(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(model['groups'], hasLength(7));
    expect(row('abi')['kind'], 'info');
    expect(row('abi')['detail'], 'arm64');
    expect(row('personal-root-enabled')['enabled'], isFalse);
    expect(row('native-session-stats')['title'], appL10n.nativeSessionSubscriptions(3));
    expect(ime.requests, isEmpty);
    for (final secret in ['private-key-test', 'runtime-credential', 'hidden-diagnostic-token']) {
      expect(model.toString(), isNot(contains(secret)));
    }
    await emit(tester, 'native-remote-session-preference', value: 'true');
    expect(container.read(nativeRemoteSessionPreferenceProvider), isFalse);
    await emit(tester, 'native-session-preference');
    expect(container.read(nativeSessionPreferenceProvider), isTrue);
    expect(container.read(nativeSessionEnabledProvider), isFalse);
    expect(row('native-session-preference')['value'], isTrue);
    expect(row('native-session-status')['detail'], appL10n.nativeSessionDisabled);
    expect(model.toString(), contains(appL10n.nativeSessionRestart));
    await emit(tester, 'native-remote-session-preference');
    expect(container.read(nativeRemoteSessionPreferenceProvider), isTrue);
    expect(container.read(nativeRemoteSessionEnabledProvider), isFalse);
  });

  testWidgets('IME capture needs a tap and cannot outlive its route or epoch', (tester) async {
    final container = await pump(tester);
    final epoch = model['viewEpoch'] as int;
    await emit(tester, 'ime-collect');
    expect(ime.requests, hasLength(1));
    expect(row('ime-collect')['enabled'], isFalse);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator).first);
    navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold()));
    await tester.pumpAndSettle();
    ime.requests.single.complete(systemImeEvidence());
    await tester.pumpAndSettle();
    expect(container.read(systemImeDiagnosticsProvider).evidence, isNull);
    navigator.pop();
    await tester.pumpAndSettle();
    await emit(tester, 'ime-collect', epoch: epoch);
    expect(ime.requests, hasLength(1));
    await emit(tester, 'ime-collect');
    ime.requests.last.complete(systemImeEvidence());
    await tester.pumpAndSettle();
    expect(row('ime-count')['detail'], '1 / 64');
    expect(model.toString(), isNot(contains('HIDE_SOFT_INPUT')));
    await emit(tester, 'ime-clear');
    expect(row('ime-count')['detail'], '0 / 64');
  });

  testWidgets('remote host cannot enable automatic diagnostics or open a local report', (tester) async {
    automatic.reportSessionId = 'sensitive-session';
    final container = await pump(tester, host: const HostRef.ssh('remote'));
    expect(row('automatic-enabled')['enabled'], isFalse);
    expect(row('automatic-report')['enabled'], isFalse);
    expect(model.toString(), isNot(contains('sensitive-session')));
    await emit(tester, 'automatic-enabled');
    expect(container.read(settingsProvider).automaticDiagnostics, isFalse);
  });

  testWidgets('native diagnostics retries without reverting to old controls', (tester) async {
    fail = true;
    await pump(tester);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(Switch), findsNothing);
    fail = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await tester.pumpAndSettle();
    expect(row('bundle-share')['enabled'], isTrue);
    expect(row('bundle-save')['enabled'], isTrue);
    expect(ime.requests, isEmpty);
  });
}
