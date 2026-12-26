import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifact_files.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/ui/chat/render/markdown_image.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

const _engine = 'http://127.0.0.1:3080';

ArtifactFiles _files() => ArtifactFiles(
  connection: HostConnection(
    client: DshClient.withCarrier(DshHttpCarrier(DshConnection(Uri.parse(_engine)))),
    isLocal: true,
  ),
  channel: const FilesChannel(),
);

class _PendingReader implements WorkspaceImageReader {
  final reads = <Completer<LoadedImage>>[];

  @override
  Future<LoadedImage> read(String sessionId, String path) {
    final read = Completer<LoadedImage>();
    reads.add(read);
    return read.future;
  }
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('a failed engine image can retry and unmount on Linux', (tester) async {
    final pending = _PendingReader();
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: MarkdownImage(url: '$_engine/api/image.png')),
        overrides: [
          operatingSystemProvider.overrideWithValue('linux'),
          artifactFilesProvider.overrideWithValue(_files()),
          engineImageReaderProvider.overrideWith((ref) => CachedImageReader(pending)),
        ],
      ),
    );
    await tester.pump();

    pending.reads.single.completeError(const ArtifactError('offline'));
    await tester.pump();
    await tester.pump();
    await tester.tap(find.textContaining('重试').last);
    await tester.pump();
    await tester.pump();
    expect(pending.reads, hasLength(2));
    await tester.pumpWidget(const SizedBox.shrink());
    pending.reads.last.completeError(const ArtifactError('offline'));
    await tester.pump();
    expect(tester.takeException(), isNull);
  });
}
