// Generic Android 16 / HyperOS / ColorOS / MagicOS Live Update status. The
// native side owns the chip, shade row, lock screen and islands; Dart only
// describes ordinary chat work and never depends on a pet or companion.

import 'dart:math' as math;

import 'package:flutter/foundation.dart';

import '../l10n/l10n.dart';
import '../state/hosts_state.dart';
import 'chat_alerts.dart' show alertTitle;

enum LiveKind { running, waiting, done, failed }

/// Coarse progress for the conversation currently in front.
@immutable
class WorkStep {
  const WorkStep({required this.phase, this.done = 0, this.total = 0});

  final String phase;
  final int done;
  final int total;

  @override
  bool operator ==(Object other) =>
      other is WorkStep && other.phase == phase && other.done == done && other.total == total;

  @override
  int get hashCode => Object.hash(phase, done, total);
}

/// The conversation a Live Update refers to.
@immutable
class LiveTarget {
  const LiveTarget(this.host, this.sessionId);

  final HostRef host;
  final String sessionId;

  @override
  bool operator ==(Object other) => other is LiveTarget && other.host == host && other.sessionId == sessionId;

  @override
  int get hashCode => Object.hash(host, sessionId);

  Map<String, Object?> toMap() => {'host': host.encode(), 'sessionId': sessionId};

  @override
  String toString() => 'LiveTarget(${host.kind.name}:${host.id}, $sessionId)';
}

/// One running conversation. [root] is the conversation a tap opens; a
/// subagent's [sessionId] remains distinct for progress and ownership.
@immutable
class LiveRun {
  const LiveRun({
    required this.host,
    required this.root,
    required this.sessionId,
    this.since,
    this.title,
    this.subagent = false,
  });

  final HostRef host;
  final String root;
  final String sessionId;
  final DateTime? since;
  final String? title;
  final bool subagent;

  LiveTarget get target => LiveTarget(host, root);
}

/// One pending approval or question.
@immutable
class LivePending {
  const LivePending({
    required this.target,
    this.question = false,
    this.realEventId,
    this.approvable = false,
    this.detail,
  });

  final LiveTarget target;
  final bool question;
  final String? realEventId;
  final bool approvable;
  final String? detail;
}

/// Progress of the conversation currently in front, when known.
@immutable
class LiveFocus {
  const LiveFocus({required this.target, this.title, this.step});

  final LiveTarget target;
  final String? title;
  final WorkStep? step;
}

/// What the live activity says. Equal values are not pushed again.
@immutable
class LiveActivity {
  const LiveActivity({
    required this.kind,
    required this.title,
    required this.text,
    required this.chip,
    required this.publicText,
    this.since,
    this.step,
    this.target,
    this.eventId,
    this.focusChip,
    this.requestId,
    this.approveLabel,
    this.declineLabel,
    this.hasActiveRuns,
    this.badgeCount,
  });

  final LiveKind kind;
  final String title;
  final String text;
  final String chip;
  final String? focusChip;
  final String publicText;
  final DateTime? since;
  final WorkStep? step;
  final LiveTarget? target;
  final String? eventId;
  final String? requestId;
  final String? approveLabel;
  final String? declineLabel;
  final bool? hasActiveRuns;
  final int? badgeCount;

  Map<String, Object?> toMap() => {
    'kind': kind.name,
    'title': title,
    'text': text,
    'chip': chip,
    'publicText': publicText,
    'sinceMs': ?since?.millisecondsSinceEpoch,
    if (step case final s?) ...{
      'phase': s.phase,
      if (s.total > 0 && s.done >= 0 && s.done <= s.total) ...{'done': s.done, 'total': s.total},
    },
    if (target case final target?) ...target.toMap(),
    'eventId': ?eventId,
    'focusChip': ?focusChip,
    'requestId': ?requestId,
    'approveLabel': ?approveLabel,
    'declineLabel': ?declineLabel,
    'hasActiveRuns': ?hasActiveRuns,
    'badgeCount': ?badgeCount,
  };

  @override
  bool operator ==(Object other) =>
      other is LiveActivity &&
      other.kind == kind &&
      other.title == title &&
      other.text == text &&
      other.chip == chip &&
      other.focusChip == focusChip &&
      other.publicText == publicText &&
      other.since == since &&
      other.step == step &&
      other.target == target &&
      other.eventId == eventId &&
      other.requestId == requestId &&
      other.approveLabel == approveLabel &&
      other.declineLabel == declineLabel &&
      other.hasActiveRuns == hasActiveRuns &&
      other.badgeCount == badgeCount;

  @override
  int get hashCode => Object.hash(
    kind,
    title,
    text,
    chip,
    focusChip,
    publicText,
    since,
    step,
    target,
    eventId,
    requestId,
    approveLabel,
    declineLabel,
    hasActiveRuns,
    badgeCount,
  );

  @override
  String toString() => 'LiveActivity(${kind.name} "$title" · $text)';
}

/// Builds the current generic status. [kind] is ordinary chat state, never a
/// decorative character state. Done/failed cards are background-only and follow the notification
/// switches; running and waiting cards remain available in the foreground.
LiveActivity? liveActivityOf({
  required LiveKind kind,
  List<LiveRun> runs = const [],
  List<LivePending> pending = const [],
  LiveTarget? target,
  LiveFocus? focus,
  Map<LiveTarget, String> titles = const {},
  bool foreground = true,
  bool showDone = true,
  bool showFailed = true,
}) {
  final l10n = appL10n;
  final roots = {for (final r in runs) r.target};
  final running = roots.isNotEmpty;
  final fallbackTarget = target ?? (running ? roots.first : null);
  if (fallbackTarget == null) return null;

  DateTime? started(LiveTarget t) {
    DateTime? first;
    for (final r in runs) {
      final since = r.since;
      if (r.target != t || since == null) continue;
      if (first == null || since.isBefore(first)) first = since;
    }
    return first;
  }

  String titleFor(LiveTarget t) {
    var title = titles[t];
    for (final r in runs) {
      final candidate = r.title;
      if (r.target == t && candidate != null && candidate.trim().isNotEmpty) {
        title = candidate;
        break;
      }
    }
    final focusedTitle = focus?.title;
    if (focus?.target == t && focusedTitle != null && focusedTitle.trim().isNotEmpty) {
      title = focusedTitle;
    }
    return alertTitle(title);
  }

  LiveTarget? runningTarget() {
    if (!running) return null;
    if (target != null && roots.contains(target)) return target;
    LiveRun? recent;
    for (final r in runs) {
      if (r.subagent) continue;
      if (recent == null || (r.since != null && (recent.since == null || r.since!.isAfter(recent.since!)))) {
        recent = r;
      }
    }
    return recent?.target ?? roots.first;
  }

  int badgeCountFor(LiveKind kind) => switch (kind) {
    LiveKind.done || LiveKind.failed => roots.length.clamp(0, 99),
    LiveKind.waiting =>
      math.max(pending.length - 1, {...roots, for (final p in pending) p.target}.length - 1).clamp(0, 99),
    LiveKind.running => (roots.length - 1).clamp(0, 99),
  };

  String counted(String line) => roots.length > 1 ? '$line · ${l10n.liveRunsCount(roots.length)}' : line;

  LiveActivity make(
    LiveKind kind,
    LiveTarget target,
    String text,
    String chip,
    String focusChip,
    String publicText, {
    String? eventId,
    String? requestId,
    WorkStep? step,
  }) => LiveActivity(
    kind: kind,
    title: titleFor(target),
    text: text,
    chip: chip,
    focusChip: focusChip,
    publicText: publicText,
    step: step,
    since: kind == LiveKind.running || kind == LiveKind.waiting ? started(target) : null,
    target: target,
    eventId: eventId,
    requestId: requestId,
    approveLabel: requestId != null ? l10n.liveApprove : null,
    declineLabel: requestId != null ? l10n.liveDecline : null,
    hasActiveRuns: running,
    badgeCount: badgeCountFor(kind),
  );

  if (kind == LiveKind.waiting) {
    final request = pending.where((p) => p.target == fallbackTarget).firstOrNull ?? pending.firstOrNull;
    final target = request?.target ?? fallbackTarget;
    final question = request?.question ?? false;
    final realEventId = request?.realEventId;
    final requestId = !question && (request?.approvable ?? false) ? realEventId : null;
    final detail = request?.detail;
    final line = detail != null && detail.isNotEmpty
        ? detail
        : (question ? l10n.commonWaitingAnswer : l10n.commonWaitingApproval);
    return make(
      LiveKind.waiting,
      target,
      counted(line),
      question ? l10n.liveChipQuestion : l10n.liveChipApproval,
      question ? l10n.liveFocusChipQuestion : l10n.liveFocusChipApproval,
      l10n.livePublicWaiting,
      eventId: realEventId,
      requestId: requestId,
    );
  }

  if (kind == LiveKind.done) {
    if (foreground || !showDone) return null;
    return make(
      LiveKind.done,
      fallbackTarget,
      l10n.stateAlertTurnDone,
      l10n.liveChipDone,
      l10n.liveFocusChipDone,
      l10n.livePublicDone,
    );
  }

  if (kind == LiveKind.failed) {
    if (foreground || !showFailed) return null;
    return make(
      LiveKind.failed,
      fallbackTarget,
      l10n.stateAlertTurnFailed,
      l10n.liveChipFailed,
      l10n.liveFocusChipFailed,
      l10n.livePublicFailed,
    );
  }

  final runningTarget = runningTarget();
  if (runningTarget == null) return null;
  final current =
      focus?.target == runningTarget &&
      runs.any((r) => r.target == runningTarget && r.sessionId == runningTarget.sessionId);
  final step = current ? focus?.step : null;
  if (step != null) {
    final label = switch (step.phase) {
      'reply' => l10n.liveStepReply,
      'stop' => l10n.liveStepStop,
      'retry' => l10n.liveStepRetry,
      'connect' => l10n.liveStepConnect,
      'read' => l10n.liveStepRead,
      'search' => l10n.liveStepSearch,
      'edit' => l10n.liveStepEdit,
      'shell' => l10n.liveStepShell,
      'plan' => l10n.liveStepPlan,
      'tool' => l10n.liveStepTool,
      'team' => l10n.liveChipJuggling,
      'compact' => l10n.liveChipSweeping,
      _ => l10n.liveChipThinking,
    };
    final progress = step.total > 0 && step.done >= 0 && step.done <= step.total ? ' · ${step.done}/${step.total}' : '';
    return make(
      LiveKind.running,
      runningTarget,
      counted('$label$progress'),
      label,
      label,
      l10n.livePublicRunning,
      step: step,
    );
  }
  return make(
    LiveKind.running,
    runningTarget,
    counted(l10n.liveThinking),
    l10n.liveChipThinking,
    l10n.liveFocusChipThinking,
    l10n.livePublicRunning,
  );
}

/// Remembers titles from [runs] and then the current [focus], newest last.
void learnLiveTitles(Map<LiveTarget, String> titles, List<LiveRun> runs, {LiveFocus? focus, int max = 32}) {
  for (final r in runs) {
    final title = r.title;
    if (title == null || title.trim().isEmpty) continue;
    titles.remove(r.target);
    titles[r.target] = title;
  }
  final focusedTitle = focus?.title;
  if (focus != null && focusedTitle != null && focusedTitle.trim().isNotEmpty) {
    titles.remove(focus.target);
    titles[focus.target] = focusedTitle;
  }
  while (titles.length > max) {
    titles.remove(titles.keys.first);
  }
}
