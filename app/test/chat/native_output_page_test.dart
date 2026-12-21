import 'dart:async';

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
    expect(args['owner'], isA<int>());
    expect(args.containsKey('summary'), isFalse);
    // Native can finish preparing the document after the gate route has closed.
    const codec = StandardMethodCodec();
    String? summary;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      _nativeChannel.name,
      codec.encodeMethodCall(MethodCall('formatSummary', [args['owner'], 3, 14])),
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

  testWidgets('Android native failure stays out of Flutter OutputPage and can retry', (tester) async {
    OutputPage.debugUseNativeOverride = true;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    final calls = <MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (call) async {
      calls.add(call);
      return calls.length > 1;
    });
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

    expect(find.byType(OutputPage), findsNothing);
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(find.text('输出'), findsOneWidget);
    expect(find.text('没能完成，再试一次'), findsOneWidget);
    expect(find.text('line 1', findRichText: true), findsNothing);

    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();

    expect(calls, hasLength(2));
    expect(calls.map((call) => call.method), everyElement('open'));
    final first = (calls.first.arguments as Map)['owner'];
    expect((calls.last.arguments as Map)['owner'], isNot(first));
    expect(find.byType(OutputPage), findsNothing);
    expect(find.byType(AlertDialog), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });

  testWidgets('Android plugin errors offer retry and safe close without Flutter fallback', (tester) async {
    OutputPage.debugUseNativeOverride = true;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    final calls = <MethodCall>[];
    Object failure = MissingPluginException();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (call) async {
      calls.add(call);
      if (call.method == 'close') return true;
      throw failure;
    });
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

    expect(find.byType(OutputPage), findsNothing);
    expect(find.text('日志'), findsOneWidget);
    expect(find.text('hello', findRichText: true), findsNothing);
    expect(find.text('没能完成，再试一次'), findsOneWidget);

    failure = PlatformException(code: 'unavailable');
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();

    expect(calls.map((call) => call.method), ['open', 'open']);
    expect(find.byType(OutputPage), findsNothing);
    expect(find.byType(AlertDialog), findsOneWidget);

    await tester.tap(find.text('关闭'));
    await tester.pumpAndSettle();

    expect(find.byType(OutputPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
    expect(calls.last.method, 'close');
    expect(calls.last.arguments, (calls[1].arguments as Map)['owner']);
  });

  testWidgets('timeout closes only the stalled output and late messages cannot affect retry', (tester) async {
    OutputPage.debugUseNativeOverride = true;
    final bus = tester.binding.defaultBinaryMessenger;
    final pending = Completer<bool>();
    final owners = <int>[];
    final closed = <int>[];
    bus.setMockMethodCallHandler(_nativeChannel, (call) async {
      if (call.method == 'close') {
        closed.add(call.arguments as int);
        return true;
      }
      owners.add(call.arguments['owner'] as int);
      if (owners.length == 1) return pending.future;
      return true;
    });
    addTearDown(() {
      OutputPage.debugUseNativeOverride = null;
      bus.setMockMethodCallHandler(_nativeChannel, null);
    });
    await tester.pumpWidget(testApp(const SizedBox()));
    unawaited(tester.state<NavigatorState>(find.byType(Navigator)).push(OutputPage.route(title: '日志', text: 'output')));
    await tester.pump();
    await tester.pump(const Duration(seconds: 5));
    await tester.pumpAndSettle();
    expect(closed, [owners.single]);
    expect(find.byType(OutputPage), findsNothing);
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(owners, hasLength(2));
    expect(owners.last, isNot(owners.first));
    pending.complete(true);
    await tester.pump();

    Future<Object?> notify(String method, Object args) async {
      const codec = StandardMethodCodec();
      Object? result;
      await bus.handlePlatformMessage(
        _nativeChannel.name,
        codec.encodeMethodCall(MethodCall(method, args)),
        (reply) => result = reply == null ? null : codec.decodeEnvelope(reply),
      );
      return result;
    }

    await notify('dismissed', owners.first);
    expect(await notify('formatSummary', [owners.first, 3, 14]), isNull);
    expect(await notify('formatSummary', [owners.last, 3, 14]), '共 3 行 · 14 字');
    expect(closed, [owners.first]);
    expect(find.byType(AlertDialog), findsNothing);
    await notify('dismissed', owners.last);
  });

  testWidgets('closing an in-flight Android route cleans up a late native dialog', (tester) async {
    OutputPage.debugUseNativeOverride = true;
    addTearDown(() => OutputPage.debugUseNativeOverride = null);

    final opened = Completer<bool>();
    final calls = <MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_nativeChannel, (call) {
      calls.add(call);
      return call.method == 'open' ? opened.future : Future<bool>.value(true);
    });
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
    await tester.pump();
    expect(calls.single.method, 'open');

    tester.state<NavigatorState>(find.byType(Navigator)).pop();
    await tester.pump();
    opened.complete(true);
    await tester.pump();
    await tester.pump();

    expect(find.byType(OutputPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
    final closes = calls.where((call) => call.method == 'close').toList();
    expect(closes, isNotEmpty);
    expect(closes.map((call) => call.arguments), everyElement((calls.first.arguments as Map)['owner']));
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
