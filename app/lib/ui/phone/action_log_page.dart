import 'dart:async';

import 'package:flutter/foundation.dart' show visibleForTesting;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/phone_state.dart';
import '../common/list_page_row.dart';
import '../common/native_panel_host.dart';
import '../features/feature_kit.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'native_phone_records.dart';

/// Chinese name of a phone tool (`tap`, `mcp__phone__tap`, …).
String phoneToolLabel(String tool) {
  final name = tool.startsWith('mcp__phone__') ? tool.substring('mcp__phone__'.length) : tool;
  return switch (name) {
    'screen' => appL10n.phoneToolScreen,
    'collect' => appL10n.phoneToolCollect,
    'tap' => appL10n.phoneToolTap,
    'type' => appL10n.phoneToolType,
    'scroll' => appL10n.phoneToolScroll,
    'key' => appL10n.phoneToolKey,
    'tap_xy' => appL10n.phoneToolTapCoordinates,
    'handoff' => appL10n.phoneToolHandoff,
    'open' => appL10n.phoneToolOpenApp,
    'apps' => appL10n.phoneToolListApps,
    'intent' => appL10n.phoneToolIntent,
    'notify' => appL10n.phoneToolNotify,
    'clipboard' => appL10n.phoneToolClipboard,
    '' => appL10n.phoneToolAction,
    _ => name,
  };
}

String phoneDecisionLabel(PhoneLogEntry e) => switch (e.decision) {
  PhoneDecision.done => e.rawDecision == 'continue' ? appL10n.phoneDecisionContinued : appL10n.phoneDecisionDone,
  PhoneDecision.allowed => appL10n.phoneDecisionAllowed,
  PhoneDecision.denied => appL10n.commonDeclined,
  PhoneDecision.stopped => e.rawDecision == 'paused' ? appL10n.phoneDecisionPauseExpired : appL10n.commonStopped,
  PhoneDecision.blocked => appL10n.phoneDecisionBlocked,
  PhoneDecision.failed => switch (e.rawDecision) {
    'timeout' => appL10n.phoneDecisionTimeout,
    'unavailable' => appL10n.phoneDecisionUnavailable,
    'stale' => appL10n.phoneDecisionScreenChanged,
    _ => appL10n.phoneDecisionFailed,
  },
  // 系统操作's own words, for what isn't simply done or failed (HarmonyOS).
  PhoneDecision.unknown => switch (e.rawDecision) {
    'opened_ui' => appL10n.systemActionsOpenedUi,
    'reminder_scheduled' => appL10n.harmonyReminderSet,
    'result_unknown' => appL10n.systemActionsResultUnknown,
    'unsupported' => appL10n.systemActionsNotSupported,
    final raw => raw ?? '',
  },
};

String formatLogTime(DateTime? t, {DateTime? now}) {
  if (t == null) return '';
  final n = now ?? DateTime.now();
  String two(int v) => v.toString().padLeft(2, '0');
  final hm = '${two(t.hour)}:${two(t.minute)}';
  if (t.year == n.year && t.month == n.month && t.day == n.day) return hm;
  return '${appL10n.monthDay(t)} $hm';
}

/// Shared display formatting for both Flutter [ActionLogRow] and Android
/// `NativePhoneRecords` rows so titles, details, decisions and colors match.
({IconData icon, Color color, String title, String detail, String decision}) phoneActionLogDisplay(
  BuildContext context,
  PhoneLogEntry entry,
) {
  final colors = DshColors.of(context);
  final (icon, color) = switch (entry.decision) {
    PhoneDecision.done || PhoneDecision.allowed => (AppIcons.allowed, colors.success),
    PhoneDecision.denied || PhoneDecision.stopped => (AppIcons.stopped, colors.warning),
    PhoneDecision.blocked => (AppIcons.blocked, colors.danger),
    PhoneDecision.failed => (AppIcons.error, colors.danger),
    PhoneDecision.unknown => (AppIcons.pending, colors.textTertiary),
  };
  final tool = phoneToolLabel(entry.tool);
  final title = entry.summary.isEmpty ? tool : entry.summary;
  final detail = [
    ?entry.app,
    if (entry.summary.isNotEmpty) tool,
    formatLogTime(entry.time),
  ].where((s) => s.isNotEmpty).join(' · ');
  return (icon: icon, color: color, title: title, detail: detail, decision: phoneDecisionLabel(entry));
}

/// Builds the fixed `NativePhoneRecords` payload for [PhoneActionLogPage].
@visibleForTesting
Map<String, Object> phoneActionRecordsModel({
  required BuildContext context,
  required List<PhoneLogEntry> log,
  required int revision,
  required String status,
}) {
  final l10n = context.l10n;
  final rows = <Map<String, Object>>[
    for (final entry in log.take(nativePhoneRecordsMaxRows))
      () {
        final display = phoneActionLogDisplay(context, entry);
        return {
          'title': display.title,
          'detail': display.detail,
          'decision': display.decision,
          'tone': display.color.toARGB32(),
        };
      }(),
  ];
  return nativePhoneRecordsModel(
    context: context,
    mode: 'actions',
    revision: revision,
    status: status,
    subtitle: l10n.phoneActionLogSubtitle,
    empty: l10n.phoneActionLogEmpty,
    emptyHint: l10n.phoneActionLogEmptyHint,
    failed: l10n.commonFailedTryAgain,
    retry: l10n.commonRetry,
    rows: rows,
  );
}

/// One action-log line: what was done, in which app, when, and how it was decided.
class ActionLogRow extends StatelessWidget {
  const ActionLogRow(this.entry, {super.key});

  final PhoneLogEntry entry;

  @override
  Widget build(BuildContext context) {
    final display = phoneActionLogDisplay(context, entry);
    return MergeSemantics(
      child: ListPageRow(
        leading: Icon(display.icon, size: 20, color: display.color),
        title: display.title,
        subtitle: display.detail.isEmpty ? null : display.detail,
        meta: display.decision,
        metaColor: display.color,
      ),
    );
  }
}

/// 操作记录: every step DSH took on the phone (no screen contents).
class PhoneActionLogPage extends ConsumerStatefulWidget {
  const PhoneActionLogPage({super.key});

  static const limit = 200;

  @override
  ConsumerState<PhoneActionLogPage> createState() => _PhoneActionLogPageState();
}

class _PhoneActionLogPageState extends ConsumerState<PhoneActionLogPage> {
  bool _loading = true;
  int _revision = 0;
  int _requestId = 0;

  @override
  void initState() {
    super.initState();
    unawaited(_refresh(notifyStart: false));
  }

  Future<void> _refresh({bool notifyStart = true}) async {
    final requestId = ++_requestId;
    if (notifyStart && mounted) {
      setState(() {
        _loading = true;
        _revision++;
      });
    }
    await ref.read(phoneProvider.notifier).refreshLog(limit: PhoneActionLogPage.limit);
    if (!mounted || requestId != _requestId) return;
    setState(() {
      _loading = false;
      _revision++;
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final records = phoneProvider.select((s) => (s.log, s.logFailed));
    ref.listen(records, (_, _) => _revision++);
    final (log, failed) = ref.watch(records);
    if (ref.watch(operatingSystemProvider) == 'android') {
      final status = failed && !_loading
          ? 'error'
          : _loading && log.isEmpty
          ? 'loading'
          : log.isEmpty
          ? 'empty'
          : 'ready';
      return AppPage(
        title: l10n.phoneActionLogTitle,
        showLargeTitle: false,
        padBottom: false,
        actions: [
          GlassIconButton(
            icon: AppIcons.refresh,
            tooltip: l10n.phoneActionLogRefresh,
            onPressed: _loading ? null : () => unawaited(_refresh()),
          ),
        ],
        slivers: [
          SliverFillRemaining(
            child: NativePanelHost(
              viewType: nativePhoneRecordsViewType,
              errorKey: const ValueKey('native-phone-records-error'),
              retryKey: const ValueKey('native-phone-records-retry'),
              eagerGestures: true,
              model: phoneActionRecordsModel(context: context, log: log, revision: _revision, status: status),
              onAction: (call) async {
                if (call.method == 'retry' && call.arguments == _revision && failed && !_loading) {
                  await _refresh();
                }
              },
            ),
          ),
        ],
      );
    }
    return AppPage.list(
      title: l10n.phoneActionLogTitle,
      subtitle: Text(l10n.phoneActionLogSubtitle),
      actions: [
        GlassIconButton(
          icon: AppIcons.refresh,
          tooltip: l10n.phoneActionLogRefresh,
          onPressed: () => unawaited(_refresh()),
        ),
      ],
      children: [
        if (log.isEmpty)
          EmptyView(
            icon: AppIcons.history,
            title: l10n.phoneActionLogEmpty,
            message: l10n.phoneActionLogEmptyHint,
            padding: EdgeInsets.fromLTRB(32, 40, 32, 24),
          )
        else
          ListPageCard(
            children: [for (final (i, e) in log.indexed) FadeSlideIn(index: i, child: ActionLogRow(e))],
          ),
      ],
    );
  }
}
