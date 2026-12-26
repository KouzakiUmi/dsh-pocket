// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:dsh_app/ui/settings/native_session_section.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/native_settings_view.dart';
import '../support/test_fonts.dart';

class _Section extends ConsumerStatefulWidget {
  const _Section();

  @override
  ConsumerState<_Section> createState() => _SectionState();
}

class _SectionState extends ConsumerState<_Section> with SessionDiagnosticControls {
  @override
  Widget build(BuildContext context) {
    final data = NativeSettingsData(context.l10n);
    return NativeSettingsPage(title: context.l10n.pluginsDiagnostics, data: data, groups: [sessionSettingsGroup(data)]);
  }
}

Future<void> _pump(WidgetTester tester, {required FutureOr<int?> Function() stats}) async {
  await tester.pumpWidget(
    ProviderScope(
      retry: (_, _) => null,
      overrides: [nativeSessionStatsProvider.overrideWith((ref) async => stats())],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: withTestFonts(buildLightTheme()),
        home: const _Section(),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

const _stats = 'native-session-stats';

NativeSettingsPage _page(WidgetTester tester) => tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage));
NativeRow? _find(WidgetTester tester, String id) =>
    (_page(tester).groups.single['rows'] as List<NativeRow>).where((row) => row['id'] == id).firstOrNull;
NativeRow _row(WidgetTester tester, String id) => _find(tester, id)!;
Future<void> _send(WidgetTester tester, String id, [bool value = true]) async {
  await _page(tester).data.actions[id]!(value);
}

void main() {
  setUp(() => mockNativeSettingsView());

  testWidgets('shows only active native subscriptions without toggle switches or polling', (tester) async {
    var reads = 0;
    await _pump(
      tester,
      stats: () {
        reads++;
        return 2;
      },
    );
    final l10n = lookupL10n(AppLocale.zhCN);

    expect(_find(tester, 'native-session-preference'), isNull);
    expect(_find(tester, 'native-remote-session-preference'), isNull);
    expect(_find(tester, 'native-session-status'), isNull);
    expect(_page(tester).groups.single['footer'], isNull);
    expect(_row(tester, _stats)['title'], l10n.nativeSessionSubscriptions(2));
    expect(_row(tester, _stats)['detail'], l10n.pluginsRefresh);
    expect(reads, 1);

    await tester.pump(const Duration(seconds: 10));
    expect(reads, 1); // Status is sampled on demand, never polled.
  });

  testWidgets('subscription errors and null samples offer an on-demand refresh', (tester) async {
    var reads = 0;
    var fail = true;
    int? count = 3;
    await _pump(
      tester,
      stats: () {
        reads++;
        if (fail) throw StateError('bridge unavailable');
        return count;
      },
    );
    final l10n = lookupL10n(AppLocale.zhCN);

    expect(_row(tester, _stats)['title'], l10n.nativeSessionUnavailable);
    expect(_row(tester, _stats)['detail'], l10n.commonRetry);
    expect(reads, 1);

    fail = false;
    await _send(tester, _stats);
    await tester.pumpAndSettle();
    expect(_row(tester, _stats)['title'], l10n.nativeSessionSubscriptions(3));
    expect(_row(tester, _stats)['detail'], l10n.pluginsRefresh);
    expect(reads, 2);

    count = null;
    await _send(tester, _stats);
    await tester.pumpAndSettle();
    expect(_row(tester, _stats)['title'], l10n.nativeSessionUnavailable);
    expect(_row(tester, _stats)['detail'], l10n.commonRetry);
    expect(reads, 3);

    await tester.pump(const Duration(seconds: 10));
    expect(reads, 3);
  });
}
