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

class _Preference extends NativeSessionPreference {
  _Preference(this.initial, {this.fail = false});

  final bool initial;
  bool fail;
  Completer<bool>? pending;
  final changes = <bool>[];

  @override
  bool build() => initial;

  @override
  Future<bool> setEnabled(bool value) async {
    changes.add(value);
    final saved = pending == null ? !fail : await pending!.future;
    if (!saved) return false;
    state = value;
    return true;
  }
}

class _RemotePreference extends NativeRemoteSessionPreference {
  _RemotePreference(this.initial, {this.fail = false});

  final bool initial;
  bool fail;
  Completer<bool>? pending;
  final changes = <bool>[];

  @override
  bool build() => initial;

  @override
  Future<bool> setEnabled(bool value) async {
    changes.add(value);
    final saved = pending == null ? !fail : await pending!.future;
    if (!saved) return false;
    state = value;
    return true;
  }
}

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

Future<void> _pump(
  WidgetTester tester, {
  required bool enabled,
  required _Preference preference,
  bool remoteEnabled = false,
  _RemotePreference? remotePreference,
  required FutureOr<int?> Function() stats,
}) async {
  final remote = remotePreference ?? _RemotePreference(remoteEnabled);
  await tester.pumpWidget(
    ProviderScope(
      retry: (_, _) => null,
      overrides: [
        nativeSessionEnabledProvider.overrideWithValue(enabled),
        nativeSessionPreferenceProvider.overrideWith(() => preference),
        nativeRemoteSessionEnabledProvider.overrideWithValue(remoteEnabled),
        nativeRemoteSessionPreferenceProvider.overrideWith(() => remote),
        nativeSessionStatsProvider.overrideWith((ref) async => stats()),
      ],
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

const _preference = 'native-session-preference';
const _remotePreference = 'native-remote-session-preference';
const _stats = 'native-session-stats';
const _saveFailed = 'native-session-save-failed';
const _remoteSaveFailed = 'native-remote-session-save-failed';

NativeSettingsPage _page(WidgetTester tester) => tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage));
NativeRow? _find(WidgetTester tester, String id) =>
    (_page(tester).groups.single['rows'] as List<NativeRow>).where((row) => row['id'] == id).firstOrNull;
NativeRow _row(WidgetTester tester, String id) => _find(tester, id)!;
Future<void> _send(WidgetTester tester, String id, [bool value = true]) async {
  await _page(tester).data.actions[id]!(value);
}

Future<void> _toggle(WidgetTester tester, [String id = _preference]) async {
  await _send(tester, id, _row(tester, id)['value'] != true);
  await tester.pumpAndSettle();
}

void main() {
  setUp(() => mockNativeSettingsView());

  testWidgets('shows this launch separately from the next preference and active subscriptions', (tester) async {
    final preference = _Preference(false);
    var reads = 0;
    await _pump(
      tester,
      enabled: true,
      preference: preference,
      stats: () {
        reads++;
        return 2;
      },
    );
    final l10n = lookupL10n(AppLocale.zhCN);

    expect(_row(tester, _preference)['value'], isFalse);
    expect(_row(tester, 'native-session-status')['detail'], l10n.nativeSessionEnabled);
    expect(_page(tester).groups.single['footer'], l10n.nativeSessionRestart);
    expect(_row(tester, _stats)['title'], l10n.nativeSessionSubscriptions(2));
    expect(reads, 1);

    await _toggle(tester);
    expect(preference.changes, [true]);
    expect(_row(tester, _preference)['value'], isTrue);
    expect(_page(tester).groups.single['footer'], isNull);
    expect(_row(tester, 'native-session-status')['detail'], l10n.nativeSessionEnabled);

    await tester.pump(const Duration(seconds: 10));
    expect(reads, 1); // Status is sampled on demand, never polled.
  });

  testWidgets('a pending save disables the switch until the preference is confirmed', (tester) async {
    final preference = _Preference(false)..pending = Completer<bool>();
    await _pump(tester, enabled: false, preference: preference, stats: () => 0);
    final l10n = lookupL10n(AppLocale.zhCN);
    expect(_row(tester, _stats)['title'], l10n.nativeSessionSubscriptions(0));

    final pending = _send(tester, _preference);
    await tester.pump();
    expect(preference.changes, [true]);
    expect(_page(tester).data.actions[_preference], isNull);

    preference.pending!.complete(true);
    await pending;
    await tester.pumpAndSettle();
    expect(_row(tester, _preference)['value'], isTrue);
    expect(_page(tester).data.actions[_preference], isNotNull);
  });

  testWidgets('a failed save keeps the old preference and can be retried', (tester) async {
    final preference = _Preference(false, fail: true);
    await _pump(tester, enabled: false, preference: preference, stats: () => 0);
    final l10n = lookupL10n(AppLocale.zhCN);

    await _toggle(tester);
    expect(preference.changes, [true]);
    expect(_row(tester, _preference)['value'], isFalse);
    expect(_row(tester, _saveFailed)['title'], l10n.nativeSessionSaveFailed);

    preference.fail = false;
    await _send(tester, _saveFailed);
    await tester.pumpAndSettle();
    expect(preference.changes, [true, true]);
    expect(_row(tester, _preference)['value'], isTrue);
    expect(_find(tester, _saveFailed), isNull);
  });

  testWidgets('subscription errors and null samples offer an on-demand refresh', (tester) async {
    var reads = 0;
    var fail = true;
    int? count = 3;
    await _pump(
      tester,
      enabled: true,
      preference: _Preference(true),
      stats: () {
        reads++;
        if (fail) throw StateError('bridge unavailable');
        return count;
      },
    );
    final l10n = lookupL10n(AppLocale.zhCN);

    expect(_row(tester, _stats)['title'], l10n.nativeSessionUnavailable);
    expect(reads, 1);

    fail = false;
    await _send(tester, _stats);
    await tester.pumpAndSettle();
    expect(_row(tester, _stats)['title'], l10n.nativeSessionSubscriptions(3));
    expect(reads, 2);

    count = null;
    await _send(tester, _stats);
    await tester.pumpAndSettle();
    expect(_row(tester, _stats)['title'], l10n.nativeSessionUnavailable);
    expect(reads, 3);

    await tester.pump(const Duration(seconds: 10));
    expect(reads, 3);
  });

  testWidgets('remote switch keeps its own status, restart prompt, pending lock and failure retry', (tester) async {
    final local = _Preference(true);
    final remote = _RemotePreference(false, fail: true);
    await _pump(
      tester,
      enabled: true,
      preference: local,
      remoteEnabled: false,
      remotePreference: remote,
      stats: () => 2,
    );
    final l10n = lookupL10n(AppLocale.zhCN);

    expect(_row(tester, 'native-session-status')['detail'], l10n.nativeSessionEnabled);
    expect(_row(tester, 'native-remote-session-status')['detail'], l10n.nativeSessionDisabled);
    expect(_row(tester, _stats)['title'], l10n.nativeSessionSubscriptions(2));
    expect(_page(tester).groups.single['footer'], isNull);

    await _toggle(tester, _remotePreference);
    expect(remote.changes, [true]);
    expect(local.changes, isEmpty);
    expect(_row(tester, _remotePreference)['value'], isFalse);
    expect(_find(tester, _saveFailed), isNull);
    expect(_find(tester, _remoteSaveFailed), isNotNull);

    remote.fail = false;
    remote.pending = Completer<bool>();
    final pending = _send(tester, _remoteSaveFailed);
    await tester.pump();
    expect(_page(tester).data.actions[_remotePreference], isNull);
    expect(_page(tester).data.actions[_preference], isNotNull);

    remote.pending!.complete(true);
    await pending;
    await tester.pumpAndSettle();
    expect(_row(tester, _remotePreference)['value'], isTrue);
    expect(_row(tester, 'native-remote-session-status')['detail'], l10n.nativeSessionDisabled);
    expect(_page(tester).groups.single['footer'], l10n.nativeSessionRestart);
    expect(_find(tester, _remoteSaveFailed), isNull);
  });
}
