// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/native_session_settings.dart';
import 'native_settings_page.dart';

/// The Android-only native session subscription diagnostic row.
mixin SessionDiagnosticControls<T extends ConsumerStatefulWidget> on ConsumerState<T> {
  void _refreshStats() => ref.invalidate(nativeSessionStatsProvider);

  NativeRow sessionSettingsGroup(NativeSettingsData data) {
    final l10n = context.l10n;
    final stats = ref.watch(nativeSessionStatsProvider);
    final statsTitle = switch (stats) {
      AsyncData(value: final count?) => l10n.nativeSessionSubscriptions(count),
      AsyncData() || AsyncError() => l10n.nativeSessionUnavailable,
      AsyncLoading() => l10n.commonInProgress,
    };
    final statsAvailable = stats.asData?.value != null;
    final statsHint = stats.isLoading ? null : (statsAvailable ? l10n.pluginsRefresh : l10n.commonRetry);

    return data.group('session-reading', '', [
      data.link('native-session-stats', statsTitle, stats.isLoading ? null : _refreshStats, detail: statsHint),
    ]);
  }
}
