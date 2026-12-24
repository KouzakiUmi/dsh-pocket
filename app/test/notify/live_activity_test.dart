// Generic Live Update status: ordinary chat running/waiting/terminal cards,
// progress, titles and badges. No pet or companion state is involved.

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/notify/live_activity.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:flutter_test/flutter_test.dart';

const _local = HostRef.local;
const _ssh = HostRef.ssh('lab');
const _a = LiveTarget(_local, 'a');
const _b = LiveTarget(_local, 'b');
final _t0 = DateTime(2026, 11, 1, 9);

LiveRun _run(String id, {HostRef host = _local, String? root, bool subagent = false, int at = 0, String? title}) =>
    LiveRun(
      host: host,
      root: root ?? id,
      sessionId: id,
      subagent: subagent,
      since: _t0.add(Duration(seconds: at)),
      title: title,
    );

void main() {
  setUp(() => AppLocale.use(AppLocale.zhCN));

  test('nothing runs and nothing waits: nothing to show', () {
    expect(liveActivityOf(kind: LiveKind.running), isNull);
    expect(liveActivityOf(kind: LiveKind.waiting, target: _a), isNotNull);
    expect(liveActivityOf(kind: LiveKind.done, target: _a), isNull);
  });

  test('a run names its conversation and counts from its earliest start', () {
    final live = liveActivityOf(
      kind: LiveKind.running,
      target: _a,
      runs: [
        _run('a', at: 5, title: '修登录页'),
        _run('sub', root: 'a', subagent: true, at: 2),
      ],
    )!;
    expect(live.kind, LiveKind.running);
    expect(live.title, '修登录页');
    expect(live.target, _a);
    expect(live.since, _t0.add(const Duration(seconds: 2)));
    expect(live.hasActiveRuns, isTrue);
    expect(live.badgeCount, 0);
    expect(live.toMap().toString(), isNot(contains('mood')));
  });

  test('focused progress belongs only to the matching conversation', () {
    const step = WorkStep(phase: 'shell', done: 2, total: 3);
    final mine = liveActivityOf(
      kind: LiveKind.running,
      runs: [_run('a')],
      focus: const LiveFocus(target: _a, step: step),
    )!;
    expect(mine.step, step);
    expect(mine.text, contains('2/3'));
    final other = liveActivityOf(
      kind: LiveKind.running,
      runs: [_run('a')],
      focus: const LiveFocus(target: _b, step: step),
    )!;
    expect(other.step, isNull);
  });

  test('waiting uses the real request id and only safe approvals get actions', () {
    final approval = liveActivityOf(
      kind: LiveKind.waiting,
      target: _a,
      pending: const [LivePending(target: _a, realEventId: 'event-1', approvable: true)],
    )!;
    expect(approval.kind, LiveKind.waiting);
    expect(approval.eventId, 'event-1');
    expect(approval.requestId, 'event-1');
    expect(approval.approveLabel, isNotNull);
    final question = liveActivityOf(
      kind: LiveKind.waiting,
      target: _a,
      pending: const [LivePending(target: _a, question: true, realEventId: 'event-2', approvable: true)],
    )!;
    expect(question.requestId, isNull);
  });

  test('done and failed are background-only and follow their switches', () {
    expect(liveActivityOf(kind: LiveKind.done, target: _a), isNull);
    expect(liveActivityOf(kind: LiveKind.failed, target: _a), isNull);
    expect(liveActivityOf(kind: LiveKind.done, target: _a, foreground: false)?.kind, LiveKind.done);
    expect(liveActivityOf(kind: LiveKind.failed, target: _a, foreground: false)?.kind, LiveKind.failed);
    expect(liveActivityOf(kind: LiveKind.done, target: _a, foreground: false, showDone: false), isNull);
    expect(liveActivityOf(kind: LiveKind.failed, target: _a, foreground: false, showFailed: false), isNull);
  });

  test('badge counts include other running and waiting conversations', () {
    final running = liveActivityOf(kind: LiveKind.running, runs: [_run('a'), _run('b')])!;
    expect(running.badgeCount, 1);
    final waiting = liveActivityOf(
      kind: LiveKind.waiting,
      runs: [_run('a'), _run('b')],
      pending: const [
        LivePending(target: _a),
        LivePending(target: _b),
      ],
    )!;
    expect(waiting.badgeCount, 1);
  });

  test('title memory is bounded and keeps the latest focused title', () {
    final titles = <LiveTarget, String>{};
    learnLiveTitles(titles, [_run('a', title: 'A'), _run('b', title: 'B')]);
    learnLiveTitles(
      titles,
      const [],
      focus: const LiveFocus(target: _a, title: 'A2'),
    );
    expect(titles[_a], 'A2');
    learnLiveTitles(titles, [for (var i = 0; i < 40; i++) _run('s$i', title: 'S$i')], max: 32);
    expect(titles.length, 32);
  });

  test('a remote target stays distinct from a local session with the same id', () {
    const remote = LiveTarget(_ssh, 'a');
    final live = liveActivityOf(
      kind: LiveKind.running,
      target: remote,
      runs: [_run('a', host: _ssh)],
    )!;
    expect(live.target, remote);
    expect(live.target, isNot(_a));
  });
}
