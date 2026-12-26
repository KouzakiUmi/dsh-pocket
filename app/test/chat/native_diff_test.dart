import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/chat/diff_page.dart';
import 'package:dsh_app/ui/chat/render/diff_view.dart';
import 'package:dsh_app/ui/chat/tool_view.dart';
import 'package:dsh_app/ui/chat/turn_summary.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

String _counts(int added, int removed) =>
    [if (added > 0 || removed == 0) '+$added', if (removed > 0) '−$removed'].join(' ');

Map<String, Object> _displayFile(FileChange file) {
  final l = appL10n;
  final counts = _counts(file.added, file.removed);
  return {
    'name': file.fileName,
    'directory': file.directory,
    'change': file.hunks.isEmpty ? file.operationWithoutHunks?.label ?? counts : counts,
    'complete': file.hasCompletePatch,
    'facts': [
      if (file.hasCompletePatch || file.hunks.isNotEmpty) counts,
      if (file.operationWithoutHunks case final op? when file.hunks.isEmpty) op.label,
      if (!file.hasCompletePatch) file.hunks.isEmpty ? l.alpha4NoPatchHunks : l.alpha4SomePatchHunks,
    ].join(' · '),
    'semantics': file.hasCompletePatch
        ? l.activityDiffFileSemantics(file.shownPath, file.added, file.removed)
        : '${file.shownPath} · ${l.alpha4NoPatchHunks}',
  };
}

List<Map<String, Object>> _batches(FileChange file) {
  final rows = diffRowBatches(file).toList();
  return [
    for (final (i, batch) in rows.indexed)
      {'index': 0, 'revision': 0, 'rows': batch, 'last': i == rows.length - 1},
  ];
}

const _lines = [
  DiffLine(DiffLineKind.context, ' same'),
  DiffLine(DiffLineKind.del, '-old'),
  DiffLine(DiffLineKind.add, '+new🙂'),
  DiffLine(DiffLineKind.add, '+'),
];
const _files = [
  FileChange(
    path: '/root/workspace/app/example.dart',
    created: false,
    added: 2,
    removed: 1,
    lines: _lines,
    edits: 1,
    lastCallId: 'not-for-display',
    hunks: [DiffHunk(edit: 1, oldStart: 12, newStart: 24, lines: _lines)],
  ),
  FileChange(
    path: '/root/workspace/lib/removed.dart',
    created: false,
    added: 0,
    removed: 0,
    lines: [],
    edits: 1,
    operationWithoutHunks: PatchFileOperation.deleted,
  ),
];

void main() {
  setUpAll(loadTestFonts);
  final page = <String, dynamic>{
    'index': 0,
    'wrap': true,
    for (final key in ['title', 'summary', 'back', 'copyPatch', 'copyPath', 'wrapLabel', 'noWrapLabel', 'empty'])
      key: key,
    'colors': {
      for (final key in [
        'surface', 'primary', 'active', 'activeText', 'well', 'text', 'number',
        'hunkBg', 'hunkFg', 'addBg', 'addFg', 'delBg', 'delFg', 'muted',
      ]) key: 0xffeeddcc,
    },
    'files': _files.map(_displayFile).toList(),
  };
  final batches = _batches(_files.first);

  test('diff replay contains only display data and numbered lines', () {
    expect((batches.last['rows'] as List).skip(1), [
      ['context', 'same', 12, 24],
      ['del', 'old', 13, null],
      ['add', 'new🙂', null, 25],
      ['add', '', null, 26],
    ]);
    expect(page.toString(), isNot(contains('not-for-display')));
    expect(page.toString(), isNot(contains('/root/workspace/')));
    expect(page.toString(), isNot(contains('--- a/')));
  });

  final classpath = Platform.environment['DSH_DRAFT_CLASSPATH'];
  test('Kotlin accepts the change card sent through the Flutter codec', () async {
    const codec = StandardMethodCodec();
    String encode(String method, Map args) {
      final input = codec.encodeMethodCall(MethodCall(method, args));
      return base64Encode(input.buffer.asUint8List(input.offsetInBytes, input.lengthInBytes));
    }

    final result = await Process.run('java', [
      '-cp',
      classpath!,
      'NativeDiffReplay',
      encode('render', page),
      for (final batch in batches) encode('rows', batch),
    ]);
    expect(result.exitCode, 0, reason: result.stderr as String);
    final response = base64Decode((result.stdout as String).trim());
    expect(codec.decodeEnvelope(ByteData.sublistView(response)), [
      'example.dart',
      true,
      page['wrap'],
      (page['colors']['surface'] as int).toSigned(32),
      batches.single['rows'],
    ]);
  }, skip: classpath == null || classpath.isEmpty);

  test('bounded batches keep all rows, line numbers and surrogate pairs', () {
    final long = '${'x' * 15999}🙂${'y' * 240000}';
    final lines = [DiffLine(DiffLineKind.add, '+$long'), ...List.filled(12000, const DiffLine(DiffLineKind.add, '+z'))];
    final file = FileChange(
      path: 'large',
      created: true,
      added: lines.length,
      removed: 0,
      edits: 1,
      lines: lines,
      hunks: [DiffHunk(lines: lines, edit: 1, newStart: 40)],
    );
    final batches = _batches(file);
    expect(batches.length, greaterThan(24));
    for (final batch in batches) {
      final rows = batch['rows'] as List;
      expect(rows.length, lessThanOrEqualTo(512));
      expect(rows.fold<int>(0, (sum, r) => sum + (r[1] as String).length), lessThanOrEqualTo(64000));
      expect(batch['last'], identical(batch, batches.last));
    }
    final rows = batches.expand((b) => b['rows'] as List);
    expect(rows.first[3], 40);
    expect(rows.skip(1).first[3], isNull);
    expect(rows.last[3], 12040);
    expect(rows.map((r) => r[1]).join(), '$long${'z' * 12000}');
  });

  testWidgets('ChangeDiffPage displays FileDiffPane', (tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(testApp(const ChangeDiffPage(files: _files)));
    await tester.pumpAndSettle();
    expect(find.byType(FileDiffPane), findsOneWidget);
  });
}
