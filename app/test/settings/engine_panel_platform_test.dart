import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/ui/settings/direct_engine_settings.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/test_fonts.dart';

class _Runtime extends LocalRuntimeController {
  _Runtime(this.initial);

  final RuntimeStatus initial;

  @override
  LocalRuntimeState build() => LocalRuntimeState(status: initial, loaded: true);
}

Future<void> _mountPanel(
  WidgetTester tester,
  _Runtime runtime, {
  required Widget home,
}) async {
  tester.view.physicalSize = const Size(360, 800);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [localRuntimeProvider.overrideWith(() => runtime)],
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
}
