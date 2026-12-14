import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/chat/tool_view.dart';
import 'package:dsh_app/ui/features/feature_format.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/sample_chat.dart';

void main() {
  setUp(() => AppLocale.use(AppLocale.en));
  tearDown(() => AppLocale.use(AppLocale.zhCN));

  test('worktree tools preserve returned identity and distinguish entry from exit', () {
    const output = {
      'path': '/project/build',
      'branch': 'build',
      'baseCommit': 'abc123',
      'repositoryRoot': '/project/main',
    };
    final enter = ToolView.of(
      tool('e', 'enter_worktree', {'name': 'build', 'from': 'main'}, result: jsonEncode({...output, 'created': false})),
    );
    expect(enter.summary, '/project/build');
    expect(enter.coreResult, contains('Reused worktree'));
    expect(enter.coreResult, contains('Base commit · abc123'));
    expect(enter.coreResult, contains('Repository · /project/main'));
    final exit = ToolView.of(tool('x', 'exit_worktree', {}, result: jsonEncode(output)));
    expect(exit.coreResult, contains('Branch · build'));
    expect(exit.coreResult, isNot(contains('Created')));
    expect(
      ToolView.of(tool('err', 'enter_worktree', {}, status: ToolStatus.failed, result: 'not a repo')).coreResult,
      isNull,
    );
  });

  test('user terminal calls identify the terminal and retain the bounded text the host emitted', () {
    final read = ToolView.of(
      tool('r', 'user_terminal_read', {'id': 't1', 'lines': 2}, result: 'first\nsecond\n[lines: 5-6 of 6]'),
    );
    expect(read.verb, 'Read user terminal');
    expect(read.summary, 't1 · 2 lines');
    expect(read.resultText, 'first\nsecond\n[lines: 5-6 of 6]');
    final list = ToolView.of(tool('l', 'user_terminal_list', {}, result: '(no user terminals)'));
    expect(list.verb, 'List user terminals');
    expect(list.resultText, '(no user terminals)');
  });

  test('a completed PTY send can have a nonzero exit and a final detail', () {
    final job = JobInfo.fromJson({
      'id': 'pty-send-x',
      'kind': 'pty-send',
      'label': 'Build',
      'status': 'completed',
      'progress': 'Compiling',
      'detail': 'Compiler failed',
      'exitCode': 23,
    })!;
    expect(jobSummary(job), 'Completed · Terminal input · Exit code 23 · Compiler failed');
  });
}
