import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/chat/render/diff_view.dart';
import 'package:dsh_app/ui/chat/render/long_text.dart';
import 'package:dsh_app/ui/chat/tool_view.dart';
import 'package:dsh_app/ui/chat/turn_summary.dart';
import 'package:dsh_app/ui/chat/widgets/tool_row.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../shell/golden_harness.dart';
import 'support/sample_chat.dart';

const requested = '''*** Begin Patch
*** Update File: one.dart
@@
-old
+new
*** Update File: before.txt
*** Move to: after.txt
@@
-previous
+replacement
*** Delete File: skipped.txt
*** End Patch''';

// dsh-tool-fs renders a stopped commit as isError:false; the saved result
// contains the receipt and only the diffs whose effects the provider knows.
const stopped = '''Patch stopped after 1 of 3 operations.
Completed:
M one.dart
Failed:
- operation 2 (move before.txt -> after.txt, patch line 6): delete refused
  destination after.txt was written; source before.txt remains
Not executed:
- operation 3 (delete skipped.txt)''';
const meta = {
  'stopped': true,
  'diffs': [
    {'path': 'one.dart', 'oldText': 'old', 'newText': 'new'},
    {'path': 'after.txt', 'oldText': 'preexisting', 'newText': 'replacement'},
  ],
};

void main() {
  test('request preview includes move endpoints and partial effects stay under their actual paths', () {
    final item = tool('partial', 'apply_patch', {'input': requested}, result: stopped, meta: meta);
    final view = ToolView.of(item);
    expect(view.patchPaths, ['one.dart', 'before.txt', 'after.txt', 'skipped.txt']);
    expect(view.patchStopped, isTrue);
    expect(view.diffCounts, (added: 2, removed: 2));
    final files = fileChangesOf([item]);
    expect(files.map((f) => f.path), ['one.dart', 'after.txt']);
    expect(files.first.lines.map((l) => l.text), ['-old', '+new']);
    expect(files.last.lines.map((l) => l.text), ['-preexisting', '+replacement']);
    expect(summarizeTools([item]).failed, 1);
    expect(summarizeTools([item]).editedFiles, 2);
  });

  test('new and deleted paths without a known baseline remain in the completed receipt', () {
    const input = '*** Begin Patch\n*** Add File: new file\n+line\n*** Delete File: removed\n*** End Patch';
    const receipt = 'Success. Updated the following files:\nA new file\nD removed';
    final item = tool(
      'created',
      'apply_patch',
      {'input': input},
      result: receipt,
      meta: {'stopped': false, 'diffs': []},
    );
    final view = ToolView.of(item);
    expect(view.patchCompletedPaths, {'new file', 'removed'});
    expect(summarizeTools([item]).editedFiles, 2);
    expect(view.diffCounts, isNull);
    final files = fileChangesOf([item]);
    expect(files.map((f) => f.path), ['new file', 'removed']);
    expect(files.map((f) => f.operationWithoutHunks), [PatchFileOperation.added, PatchFileOperation.deleted]);
    expect(files.every((f) => !f.hasCompletePatch && f.patch.isEmpty && f.hunks.isEmpty), isTrue);
  });

  test('a stopped move counts a confirmed new destination even without a baseline hunk', () {
    const oldPath = 'old was written; source file';
    const newPath = 'new file';
    const input = '*** Begin Patch\n*** Update File: $oldPath\n*** Move to: $newPath\n*** End Patch';
    const failed =
        'Patch stopped after 0 of 1 operations.\nFailed:\n'
        '- operation 1 (move $oldPath -> $newPath, patch line 2): source cannot be deleted';
    ToolChatItem run(String result) =>
        tool('move', 'apply_patch', {'input': input}, result: result, meta: {'stopped': true, 'diffs': []});
    final partial = run('$failed\n  destination $newPath was written; source $oldPath remains');
    expect(ToolView.of(partial).patchPartialMovePaths, {newPath});
    expect(summarizeTools([partial]).editedFiles, 1);
    final effect = fileChangesOf([partial]).single;
    expect(effect.path, newPath);
    expect(effect.hunks, isEmpty);
    expect(effect.hasCompletePatch, isFalse);
    expect(summarizeTools([run(failed)]).editedFiles, 0);
    expect(
      summarizeTools([run('$failed\n  destination unrelated was written; source $oldPath remains')]).editedFiles,
      0,
    );
  });

  test('patch paths count as edits only after the result confirms them', () {
    const input = '*** Begin Patch\n*** Add File: one.txt\n+a\n*** Add File: two.txt\n+b\n*** End Patch';
    final args = {'input': input};
    for (final status in [ToolStatus.awaitingApproval, ToolStatus.running]) {
      final pending = tool('two-paths', 'apply_patch', args, status: status);
      expect(ToolView.of(pending).patchPaths, ['one.txt', 'two.txt']);
      expect(summarizeTools([pending]).editedFiles, 0);
    }
    final completed = tool(
      'two-paths',
      'apply_patch',
      args,
      result: 'Success. Updated the following files:\nA one.txt\nA two.txt',
      meta: {'stopped': false, 'diffs': []},
    );
    expect(summarizeTools([completed]).editedFiles, 2);
  });

  test('refused, pending and malformed calls do not produce applied changes', () {
    for (final status in [ToolStatus.failed, ToolStatus.denied, ToolStatus.running]) {
      final item = tool(
        'requested',
        'apply_patch',
        {'input': requested},
        result: 'Error: invalid patch',
        status: status,
      );
      expect(fileChangesOf([item]), isEmpty);
      expect(ToolView.of(item).patchCompletedPaths, isEmpty);
      expect(ToolView.of(item).diffCounts, isNull);
    }
    final legacy = tool('legacy', 'edit', {'file_path': 'one.dart', 'old_string': 'old', 'new_string': 'new'});
    expect(fileChangesOf([legacy]).single.lines.map((l) => l.text), ['-old', '+new']);
  });

  testWidgets('tool row shows stopped state, original receipt and file-separated diffs together', (tester) async {
    final item = tool('card', 'apply_patch', {'input': requested}, result: stopped, meta: meta);
    await tester.pumpWidget(
      goldenApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: ToolRow(item: item, onRespond: (_, _) async {}),
          ),
        ),
        brightness: Brightness.light,
      ),
    );
    await tester.pump();
    expect(find.text(lookupL10n(AppLocale.zhCN).commonStopped), findsOneWidget);
    await tester.tap(find.byType(ToolRow));
    await tester.pumpAndSettle();
    final text = tester.widgetList<LongTextWell>(find.byType(LongTextWell)).map((w) => w.text);
    expect(text, containsAll([requested, stopped]));
    final diff = tester.widget<DiffView>(find.byType(DiffView));
    expect(diff.lines!.where((l) => l.kind == DiffLineKind.meta).map((l) => l.text), ['one.dart', 'after.txt']);
  });
}
