// Focused Live Update titles stay with their conversation and are masked
// before they reach the native card.

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/notify/live_activity.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:flutter_test/flutter_test.dart';

const _local = HostRef.local;
const _target = LiveTarget(_local, 'a');

void main() {
  setUp(() => AppLocale.use(AppLocale.zhCN));

  test('focused title wins for the matching run only', () {
    final titles = <LiveTarget, String>{_target: 'Old'};
    final runs = [LiveRun(host: _local, root: 'a', sessionId: 'a', title: 'Run title')];
    learnLiveTitles(
      titles,
      runs,
      focus: const LiveFocus(target: _target, title: 'Focused title'),
    );
    final live = liveActivityOf(
      kind: LiveKind.running,
      runs: runs,
      focus: const LiveFocus(target: _target, title: 'Focused title'),
      titles: titles,
    )!;
    expect(live.title, 'Focused title');
    expect(titles[_target], 'Focused title');
  });

  test('a title from another conversation never replaces this one', () {
    const other = LiveTarget(_local, 'b');
    final titles = <LiveTarget, String>{_target: 'Keep'};
    learnLiveTitles(
      titles,
      const [],
      focus: const LiveFocus(target: other, title: 'Other'),
    );
    expect(titles[_target], 'Keep');
    expect(titles[other], 'Other');
  });

  test('credentials in a focused title are masked', () {
    const secret = 'sk-1234567890abcdefghijklmnopqrstuvwxyz';
    final live = liveActivityOf(
      kind: LiveKind.running,
      runs: const [LiveRun(host: _local, root: 'a', sessionId: 'a')],
      focus: const LiveFocus(target: _target, title: 'Token $secret'),
    )!;
    expect(live.title, contains('sk-12345'));
    expect(live.title, isNot(contains(secret.substring(8))));
  });
}
