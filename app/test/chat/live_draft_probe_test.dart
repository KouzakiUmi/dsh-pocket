import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import '../../integration_test/support/live_draft_probe.dart';
import 'support/draft_bridge.dart';

void main() {
  final classpath = Platform.environment['DSH_DRAFT_CLASSPATH'];
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  test('measure live draft publication with the JVM codec and plugin', () async {
    final bridge = await DraftBridge.start(classpath!);
    const name = 'dsh/native/draft_replay';
    bus.setMockMessageHandler(name, bridge.call);
    addTearDown(() async {
      bus.setMockMessageHandler(name, null);
      await bridge.close();
    });
    var previous = 0;
    await probeLiveDraft(
      drain: () async {
        await Future<void>.value();
        await bus.platformMessagesFinished;
      },
      report: (row) {
        final calls = bridge.calls - previous;
        previous = bridge.calls;
        // Timings are diagnostic only. Never assert a machine-specific latency.
        if (row['deadlineMs'] == 0) {
          expect(row['windowsMerged'], 0);
          expect(calls, 0);
        }
        // ignore: avoid_print
        print(jsonEncode({'transport': 'jvm-stdio', 'callsIncludingWarmup': calls, ...row}));
      },
    );
  }, skip: classpath == null || classpath.isEmpty ? 'DSH_DRAFT_CLASSPATH is not set' : null);
}
