import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/native_card_theme.dart';
import '../../l10n/l10n.dart';
import '../theme/theme.dart';
import 'index/spot_anchor.dart';

/// Platform view type registered by `NativeUsageStatsPlugin`.
const nativeUsageStatsViewType = 'dsh/native/usage_stats';

const nativeUsageStatsErrorKey = ValueKey('native-usage-stats-error');
const nativeUsageStatsRetryKey = ValueKey('native-usage-stats-retry');

/// Initial height matching section heading + switch card + footer + group margin.
/// `NativeUsageStatsPanel` reports its measured height on layout and font-scale changes.
const nativeUsageStatsInitialHeight = 160.0;

/// Codec-safe payload sent to `NativeUsageStatsPanel`.
///
/// Ownership of `usageStatsProvider` state, persistence and localization stays
/// in Dart; native renders the switch section and reports visibility/taps back.
Map<String, Object> nativeUsageStatsModel(
  BuildContext context, {
  required int viewEpoch,
  required int ackSeq,
  required bool enabled,
  required bool interactive,
}) {
  final l10n = context.l10n;
  final colors = Theme.of(context).colorScheme;
  final target = SpotFocus.maybeOf(context)?.target;
  return {
    'viewEpoch': viewEpoch,
    'ackSeq': ackSeq,
    'enabled': enabled,
    'interactive': interactive,
    'reducedMotion': AppMotion.reduced(context),
    'sectionTitle': l10n.usageStatsSection,
    'switchTitle': l10n.usageStatsTitle,
    'footer': l10n.usageStatsAndroidFooter,
    'target': ?target,
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    ...nativeCardFields(context, colors.surfaceContainerLowest),
    'accent': colors.primary.toARGB32(),
    'selection': colors.primaryContainer.toARGB32(),
    'track': colors.outlineVariant.toARGB32(),
  };
}

/// Parses a `setEnabled` action emitted by `NativeUsageStatsPanel`.
({bool enabled, int seq})? parseNativeUsageStatsSetEnabled(MethodCall call) {
  if (call.method != 'setEnabled') return null;
  final args = call.arguments;
  if (args is! Map) return null;
  final enabled = args['enabled'];
  final seq = args['seq'];
  if (enabled is! bool || seq is! int || seq < 1) return null;
  return (enabled: enabled, seq: seq);
}
