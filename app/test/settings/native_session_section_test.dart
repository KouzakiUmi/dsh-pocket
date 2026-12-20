// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:dsh_app/ui/settings/native_session_section.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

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
        home: const Scaffold(body: SingleChildScrollView(child: NativeSessionSection())),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

Finder get _preference => find.byKey(const ValueKey('native-session-preference'));
Finder get _localStatus => find.byKey(const ValueKey('native-session-status'));
Finder get _remotePreference => find.byKey(const ValueKey('native-remote-session-preference'));
Finder get _remoteStatus => find.byKey(const ValueKey('native-remote-session-status'));
Finder get _stats => find.byKey(const ValueKey('native-session-stats'));
Finder get _saveFailed => find.byKey(const ValueKey('native-session-save-failed'));
Finder get _remoteSaveFailed => find.byKey(const ValueKey('native-remote-session-save-failed'));

SettingsSwitchTile _switchTile(WidgetTester tester, [Finder? finder]) =>
    tester.widget<SettingsSwitchTile>(finder ?? _preference);

Future<void> _toggle(WidgetTester tester, [Finder? finder]) async {
  await tester.tap(find.descendant(of: finder ?? _preference, matching: find.byType(Switch)));
  await tester.pumpAndSettle();
}

void main() {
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

    expect(_switchTile(tester).value, isFalse);
    expect(find.text(l10n.nativeSessionEnabled), findsOneWidget);
    expect(find.text(l10n.nativeSessionRestart), findsOneWidget);
    expect(find.text(l10n.nativeSessionSubscriptions(2)), findsOneWidget);
    expect(reads, 1);

    await _toggle(tester);
    expect(preference.changes, [true]);
    expect(_switchTile(tester).value, isTrue);
    expect(find.text(l10n.nativeSessionRestart), findsNothing);
    expect(find.text(l10n.nativeSessionEnabled), findsOneWidget);

    await tester.pump(const Duration(seconds: 10));
    expect(reads, 1); // Status is sampled on demand, never polled.
  });

  testWidgets('a pending save disables the switch until the preference is confirmed', (tester) async {
    final preference = _Preference(false)..pending = Completer<bool>();
    await _pump(tester, enabled: false, preference: preference, stats: () => 0);
    final l10n = lookupL10n(AppLocale.zhCN);
    expect(find.text(l10n.nativeSessionSubscriptions(0)), findsOneWidget);

    await tester.tap(find.descendant(of: _preference, matching: find.byType(Switch)));
    await tester.pump();
    expect(preference.changes, [true]);
    expect(_switchTile(tester).onChanged, isNull);

    preference.pending!.complete(true);
    await tester.pumpAndSettle();
    expect(_switchTile(tester).value, isTrue);
    expect(_switchTile(tester).onChanged, isNotNull);
  });

  testWidgets('a failed save keeps the old preference and can be retried', (tester) async {
    final preference = _Preference(false, fail: true);
    await _pump(tester, enabled: false, preference: preference, stats: () => 0);
    final l10n = lookupL10n(AppLocale.zhCN);

    await _toggle(tester);
    expect(preference.changes, [true]);
    expect(_switchTile(tester).value, isFalse);
    expect(find.text(l10n.nativeSessionSaveFailed), findsOneWidget);

    preference.fail = false;
    await tester.tap(_saveFailed);
    await tester.pumpAndSettle();
    expect(preference.changes, [true, true]);
    expect(_switchTile(tester).value, isTrue);
    expect(find.text(l10n.nativeSessionSaveFailed), findsNothing);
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

    expect(find.text(l10n.nativeSessionUnavailable), findsOneWidget);
    expect(reads, 1);

    fail = false;
    await tester.tap(_stats);
    await tester.pumpAndSettle();
    expect(find.text(l10n.nativeSessionSubscriptions(3)), findsOneWidget);
    expect(reads, 2);

    count = null;
    await tester.tap(_stats);
    await tester.pumpAndSettle();
    expect(find.text(l10n.nativeSessionUnavailable), findsOneWidget);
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

    expect(find.descendant(of: _localStatus, matching: find.text(l10n.nativeSessionEnabled)), findsOneWidget);
    expect(find.descendant(of: _remoteStatus, matching: find.text(l10n.nativeSessionDisabled)), findsOneWidget);
    expect(find.text(l10n.nativeSessionSubscriptions(2)), findsOneWidget);
    expect(find.text(l10n.nativeSessionRestart), findsNothing);

    await _toggle(tester, _remotePreference);
    expect(remote.changes, [true]);
    expect(local.changes, isEmpty);
    expect(_switchTile(tester, _remotePreference).value, isFalse);
    expect(_saveFailed, findsNothing);
    expect(_remoteSaveFailed, findsOneWidget);

    remote.fail = false;
    remote.pending = Completer<bool>();
    await tester.tap(_remoteSaveFailed);
    await tester.pump();
    expect(_switchTile(tester, _remotePreference).onChanged, isNull);
    expect(_switchTile(tester).onChanged, isNotNull);

    remote.pending!.complete(true);
    await tester.pumpAndSettle();
    expect(_switchTile(tester, _remotePreference).value, isTrue);
    expect(find.descendant(of: _remoteStatus, matching: find.text(l10n.nativeSessionDisabled)), findsOneWidget);
    expect(find.text(l10n.nativeSessionRestart), findsOneWidget);
    expect(_remoteSaveFailed, findsNothing);
  });
}
