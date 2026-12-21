// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/native_session_settings.dart';
import 'native_settings_page.dart';

/// The Android-only native session switches. Saved preferences take effect on
/// the next full app launch; the status rows always describe this one.
mixin SessionDiagnosticControls<T extends ConsumerStatefulWidget> on ConsumerState<T> {
  bool _saving = false;
  bool? _retryValue;
  bool _savingRemote = false;
  bool? _remoteRetryValue;

  Future<void> _change({required bool remote, required bool enabled}) async {
    if (remote ? _savingRemote : _saving) return;
    setState(() {
      if (remote) {
        _savingRemote = true;
        _remoteRetryValue = null;
      } else {
        _saving = true;
        _retryValue = null;
      }
    });
    final saved = remote
        ? await ref.read(nativeRemoteSessionPreferenceProvider.notifier).setEnabled(enabled)
        : await ref.read(nativeSessionPreferenceProvider.notifier).setEnabled(enabled);
    if (!mounted) return;
    setState(() {
      if (remote) {
        _savingRemote = false;
        if (!saved) _remoteRetryValue = enabled;
      } else {
        _saving = false;
        if (!saved) _retryValue = enabled;
      }
    });
  }

  void _refreshStats() => ref.invalidate(nativeSessionStatsProvider);

  NativeRow sessionSettingsGroup(NativeSettingsData data) {
    final l10n = context.l10n;
    final enabled = ref.watch(nativeSessionEnabledProvider);
    final preference = ref.watch(nativeSessionPreferenceProvider);
    final remoteEnabled = ref.watch(nativeRemoteSessionEnabledProvider);
    final remotePreference = ref.watch(nativeRemoteSessionPreferenceProvider);
    final stats = ref.watch(nativeSessionStatsProvider);
    final pendingRestart = preference != enabled || remotePreference != remoteEnabled;
    final statsTitle = switch (stats) {
      AsyncData(value: final count?) => l10n.nativeSessionSubscriptions(count),
      AsyncData() || AsyncError() => l10n.nativeSessionUnavailable,
      AsyncLoading() => l10n.commonInProgress,
    };
    final statsAvailable = stats.asData?.value != null;
    final statsHint = stats.isLoading ? null : (statsAvailable ? l10n.pluginsRefresh : l10n.commonRetry);
    final retry = _retryValue;
    final remoteRetry = _remoteRetryValue;

    return data.group('session-reading', '', [
      data.switchRow(
        'native-session-preference',
        l10n.nativeSessionTitle,
        l10n.nativeSessionHint,
        preference,
        _saving ? null : (value) => _change(remote: false, enabled: value),
      ),
      data.info(
        'native-session-status',
        l10n.commonStatus,
        enabled ? l10n.nativeSessionEnabled : l10n.nativeSessionDisabled,
      ),
      if (retry != null)
        data.link(
          'native-session-save-failed',
          l10n.nativeSessionSaveFailed,
          _saving ? null : () => _change(remote: false, enabled: retry),
          detail: l10n.commonRetry,
        ),
      data.switchRow(
        'native-remote-session-preference',
        l10n.nativeRemoteSessionTitle,
        l10n.nativeRemoteSessionHint,
        remotePreference,
        _savingRemote ? null : (value) => _change(remote: true, enabled: value),
      ),
      data.info(
        'native-remote-session-status',
        l10n.commonStatus,
        remoteEnabled ? l10n.nativeSessionEnabled : l10n.nativeSessionDisabled,
      ),
      if (remoteRetry != null)
        data.link(
          'native-remote-session-save-failed',
          l10n.nativeSessionSaveFailed,
          _savingRemote ? null : () => _change(remote: true, enabled: remoteRetry),
          detail: l10n.commonRetry,
        ),
      data.link('native-session-stats', statsTitle, stats.isLoading ? null : _refreshStats, detail: statsHint),
    ], footer: pendingRestart ? l10n.nativeSessionRestart : null);
  }
}
