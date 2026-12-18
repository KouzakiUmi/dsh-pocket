import 'package:dsh_app/ui/chat/output_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

const _nativeChannel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_output');

void main() {
  setUpAll(loadTestFonts);

  testWidgets('OutputPage.route invokes native channel on Android and closes gate when handled', (tester) async {
    OutputPage.debugUseNativeOverride = true;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    final calls = <MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (call) async {
      calls.add(call);
      return true;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, null));

    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => TextButton(
            onPressed: () =>
                Navigator.of(context)
                    .push(OutputPage.route(title: '输出', text: 'ok\n\x1B[31mfailed\nhere\x1B[0m', ansi: true)),
            child: const Text('open'),
          ),
        ),
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(calls, hasLength(1));
    expect(calls.single.method, 'open');
    final args = (calls.single.arguments as Map).cast<String, Object?>();
    expect(args['title'], '输出');
    expect(args['text'], 'ok\n\x1B[31mfailed\nhere\x1B[0m');
    expect(args['ansi'], isTrue);
    expect(args.containsKey('summary'), isFalse);
    // Native can finish preparing the document after the gate route has closed.
    const codec = StandardMethodCodec();
    String? summary;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      _nativeChannel.name,
      codec.encodeMethodCall(const MethodCall('formatSummary', [3, 14])),
      (reply) => summary = codec.decodeEnvelope(reply!) as String,
    );
    expect(summary, '共 3 行 · 14 字');
    expect(args['backTooltip'], '返回');
    expect(args['toEndTooltip'], '跳到末尾');
    expect(args['toStartTooltip'], '回到开头');
    expect(args['copyAllTooltip'], '复制全文');
    expect(args['copiedNotice'], '已复制全文');
    expect(args['ansiPalette'], hasLength(16));
    expect(find.byType(OutputPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });

  testWidgets('OutputPage.route falls back to Flutter OutputPage when Android native call returns false', (
    tester,
  ) async {
    OutputPage.debugUseNativeOverride = true;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (call) async => false);
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, null));

    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => TextButton(
            onPressed: () =>
                Navigator.of(context).push(OutputPage.route(title: '输出', text: 'line 1\nline 2', ansi: false)),
            child: const Text('open'),
          ),
        ),
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.byType(OutputPage), findsOneWidget);
    expect(find.text('输出'), findsOneWidget);
    expect(find.text('line 1', findRichText: true), findsOneWidget);
    expect(find.text('共 2 行 · 13 字'), findsOneWidget);
  });

  testWidgets('OutputPage.route falls back to Flutter OutputPage on MissingPluginException and PlatformException', (
    tester,
  ) async {
    OutputPage.debugUseNativeOverride = true;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      _nativeChannel,
      (call) async => throw MissingPluginException(),
    );
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, null));

    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => TextButton(
            onPressed: () => Navigator.of(context).push(OutputPage.route(title: '日志', text: 'hello')),
            child: const Text('open'),
          ),
        ),
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.byType(OutputPage), findsOneWidget);
    expect(find.text('日志'), findsOneWidget);
    expect(find.text('hello', findRichText: true), findsOneWidget);

    await tester.tap(find.byTooltip('返回'));
    await tester.pumpAndSettle();

    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      _nativeChannel,
      (call) async => throw PlatformException(code: 'unavailable'),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.byType(OutputPage), findsOneWidget);
    expect(find.text('hello', findRichText: true), findsOneWidget);
  });

  testWidgets('OutputPage.route skips native channel on non-Android platforms', (tester) async {
    OutputPage.debugUseNativeOverride = false;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    var called = false;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (call) async {
      called = true;
      return true;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, null));

    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => TextButton(
            onPressed: () => Navigator.of(context).push(OutputPage.route(title: '输出', text: 'plain')),
            child: const Text('open'),
          ),
        ),
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(called, isFalse);
    expect(find.byType(OutputPage), findsOneWidget);
    expect(find.text('plain', findRichText: true), findsOneWidget);
  });
}
