// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/native_session_settings.dart';
import '../theme/app_icons.dart';
import 'settings_widgets.dart';

/// The Android-only native session switches. Saved preferences take effect on
/// the next full app launch; the status rows always describe this one.
class NativeSessionSection extends ConsumerStatefulWidget {
  const NativeSessionSection({super.key});

  @override
  ConsumerState<NativeSessionSection> createState() => _NativeSessionSectionState();
}

class _NativeSessionSectionState extends ConsumerState<NativeSessionSection> {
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

  @override
  Widget build(BuildContext context) {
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

    return SettingsSection(
      footer: pendingRestart ? Text(l10n.nativeSessionRestart) : null,
      children: [
        SettingsSwitchTile(
          key: const ValueKey('native-session-preference'),
          title: l10n.nativeSessionTitle,
          subtitle: l10n.nativeSessionHint,
          value: preference,
          onChanged: _saving ? null : (value) => _change(remote: false, enabled: value),
        ),
        InfoRow(
          key: const ValueKey('native-session-status'),
          label: l10n.commonStatus,
          value: enabled ? l10n.nativeSessionEnabled : l10n.nativeSessionDisabled,
        ),
        if (retry != null)
          SettingsTile(
            key: const ValueKey('native-session-save-failed'),
            title: l10n.nativeSessionSaveFailed,
            subtitle: l10n.commonRetry,
            onTap: _saving ? null : () => _change(remote: false, enabled: retry),
            tinted: false,
          ),
        SettingsSwitchTile(
          key: const ValueKey('native-remote-session-preference'),
          title: l10n.nativeRemoteSessionTitle,
          subtitle: l10n.nativeRemoteSessionHint,
          value: remotePreference,
          onChanged: _savingRemote ? null : (value) => _change(remote: true, enabled: value),
        ),
        InfoRow(
          key: const ValueKey('native-remote-session-status'),
          label: l10n.commonStatus,
          value: remoteEnabled ? l10n.nativeSessionEnabled : l10n.nativeSessionDisabled,
        ),
        if (remoteRetry != null)
          SettingsTile(
            key: const ValueKey('native-remote-session-save-failed'),
            title: l10n.nativeSessionSaveFailed,
            subtitle: l10n.commonRetry,
            onTap: _savingRemote ? null : () => _change(remote: true, enabled: remoteRetry),
            tinted: false,
          ),
        SettingsTile(
          key: const ValueKey('native-session-stats'),
          icon: AppIcons.refresh,
          title: statsTitle,
          subtitle: statsHint,
          onTap: stats.isLoading ? null : _refreshStats,
          tinted: false,
          chevron: false,
        ),
      ],
    );
  }
}
