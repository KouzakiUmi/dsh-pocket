import 'dart:typed_data';

import 'package:dsh_app/diagnostics/app_error_log.dart';
import 'package:dsh_app/platform/native_panel.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

void main() {
  test('payload estimate counts UTF-16 and typed bytes with container overhead', () {
    expect(nativePayloadBytes('abc'), 14);
    expect(nativePayloadBytes('🙂'), 12);
    expect(nativePayloadBytes(Uint8List(10)), 18);
    expect(nativePayloadBytes([1, 2]), 48);
    expect(nativePayloadBytes({'a': 'b'}), 52);
    expect(nativePayloadFits(Uint8List(32), 40), isTrue);
    expect(nativePayloadFits(Uint8List(32), 39), isFalse);
  });

  test('payload estimate stops early and tolerates cycles and deep nesting', () {
    final large = List<int>.generate(100000, (i) => i);
    expect(nativePayloadBytes(large, limit: 1024), greaterThan(1024));

    final cycle = <Object>[];
    cycle.add(cycle);
    expect(nativePayloadBytes(cycle, limit: 4096), greaterThan(4096));

    Object? deep = 'x';
    for (var i = 0; i < 1000; i++) {
      deep = [deep];
    }
    expect(nativePayloadBytes(deep, limit: 2048), greaterThan(2048));
  });

  testWidgets('NativePanel rejects an oversized render before invoking its channel', (tester) async {
    final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
    final renders = <String>[];
    final channels = <MethodChannel>[];
    const viewType = 'test/oversized';
    const retry = ValueKey('payload-retry');
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final channel = MethodChannel('$viewType/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'render') renders.add(viewType);
        return null;
      });
      return args['id'];
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });

    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: NativePanel(
            viewType: viewType,
            errorIcon: AppIcons.offline,
            model: {'text': 'x' * 1000},
            maxPayloadBytes: 128,
            inlineRetry: true,
            retryKey: retry,
            onAction: (_) async {},
          ),
        ),
      ),
    );
    await tester.pump();
    await pumpFrames(tester);
    expect(renders, isEmpty);
    expect(find.byKey(retry), findsOneWidget);
    final diagnostic = appErrorLog.snapshot().last.message;
    expect(diagnostic, contains(viewType));
    expect(diagnostic, contains('bytes'));
    expect(diagnostic, isNot(contains('xxxx')));
  });
}
