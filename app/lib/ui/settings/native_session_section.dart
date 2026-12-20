// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/native_session_settings.dart';
import '../theme/app_icons.dart';
import 'settings_widgets.dart';

/// The Android-only native session switch. The saved preference takes effect
/// on the next full app launch; the status below it always describes this one.
class NativeSessionSection extends ConsumerStatefulWidget {
  const NativeSessionSection({super.key});

  @override
  ConsumerState<NativeSessionSection> createState() => _NativeSessionSectionState();
}

class _NativeSessionSectionState extends ConsumerState<NativeSessionSection> {
  bool _saving = false;
  bool? _retryValue;

  Future<void> _change(bool enabled) async {
    if (_saving) return;
    setState(() {
      _saving = true;
      _retryValue = null;
    });
    final saved = await ref.read(nativeSessionPreferenceProvider.notifier).setEnabled(enabled);
    if (!mounted) return;
    setState(() {
      _saving = false;
      if (!saved) _retryValue = enabled;
    });
  }

  void _refreshStats() => ref.invalidate(nativeSessionStatsProvider);

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final enabled = ref.watch(nativeSessionEnabledProvider);
    final preference = ref.watch(nativeSessionPreferenceProvider);
    final stats = ref.watch(nativeSessionStatsProvider);
    final pendingRestart = preference != enabled;
    final statsTitle = switch (stats) {
      AsyncData(value: final count?) => l10n.nativeSessionSubscriptions(count),
      AsyncData() || AsyncError() => l10n.nativeSessionUnavailable,
      AsyncLoading() => l10n.commonInProgress,
    };
    final statsAvailable = stats.asData?.value != null;
    final statsHint = stats.isLoading ? null : (statsAvailable ? l10n.pluginsRefresh : l10n.commonRetry);
    final retry = _retryValue;

    return SettingsSection(
      footer: pendingRestart ? Text(l10n.nativeSessionRestart) : null,
      children: [
        SettingsSwitchTile(
          key: const ValueKey('native-session-preference'),
          title: l10n.nativeSessionTitle,
          subtitle: l10n.nativeSessionHint,
          value: preference,
          onChanged: _saving ? null : _change,
        ),
        InfoRow(label: l10n.commonStatus, value: enabled ? l10n.nativeSessionEnabled : l10n.nativeSessionDisabled),
        if (retry != null)
          SettingsTile(
            key: const ValueKey('native-session-save-failed'),
            title: l10n.nativeSessionSaveFailed,
            subtitle: l10n.commonRetry,
            onTap: _saving ? null : () => _change(retry),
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
