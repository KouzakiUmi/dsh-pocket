import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/engine/log_view.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  test('nativeLogDelta sends only appended lines and ring-trim deltas', () {
    expect(nativeLogDelta(['a', 'b', 'c'], ['a', 'b', 'c']), isNull);
    expect(nativeLogDelta(['a', 'b'], ['a', 'b', 'c', 'd']), {
      'reset': false,
      'drop': 0,
      'lines': ['c', 'd'],
    });
    // The 1000-line log ring drops from the front and appends at the end.
    expect(nativeLogDelta(['a', 'b', 'c', 'd'], ['b', 'c', 'd', 'e', 'f']), {
      'reset': false,
      'drop': 1,
      'lines': ['e', 'f'],
    });
    expect(nativeLogDelta(['a', 'b', 'c'], ['b', 'c']), {'reset': false, 'drop': 1, 'lines': <String>[]});
    expect(nativeLogDelta(['a', 'b'], ['x', 'y', 'z']), {
      'reset': true,
      'drop': 0,
      'lines': ['x', 'y', 'z'],
    });
    expect(nativeLogDelta(const ['a', 'b'], const []), {'reset': false, 'drop': 2, 'lines': <String>[]});
    expect(nativeLogDelta(const [], const ['a']), {
      'reset': false,
      'drop': 0,
      'lines': ['a'],
    });
  });

  testWidgets('native log style reuses translations, theme colors and terminal palette', (tester) async {
    late Map<String, Object?> normal;
    late Map<String, Object?> terminal;
    late L10n l10n;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(
            builder: (context) {
              l10n = context.l10n;
              normal = nativeLogStyleFor(context: context, terminal: false, emptyText: null);
              terminal = nativeLogStyleFor(context: context, terminal: true, emptyText: 'custom empty');
              return const SizedBox();
            },
          ),
        ),
      ),
    );
    expect(normal['emptyText'], l10n.phoneLogEmpty);
    expect(normal['terminal'], isFalse);
    expect(normal['background'], isA<int>());
    expect(normal['textColor'], isA<int>());
    expect(normal['dangerColor'], isA<int>());
    expect(normal['borderWidth'], 0.5);
    expect(normal['textSizePx'], greaterThan(0));
    expect(terminal['emptyText'], 'custom empty');
    expect(terminal['terminal'], isTrue);
    expect(terminal['background'], isA<int>());
  });

  testWidgets('engine search persists over new lines and exits before sharing the full log', (tester) async {
    LogView.debugUseNativeOverride = false;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    Future<void> show(List<String> lines) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              width: 280,
              child: TerminalCard(height: 260, title: 'Long engine log title', lines: lines, searchable: true),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    await show(['before', 'Error one']);
    final material = MaterialLocalizations.of(tester.element(find.byType(TerminalCard)));
    await tester.tap(find.byTooltip(material.searchFieldLabel));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('engine-log-filter')), 'error');
    await show(['before', 'Error one', 'ERROR two']);
    expect(find.text('ERROR two', findRichText: true), findsOneWidget);
    expect(find.text('before', findRichText: true), findsNothing);
    expect(find.byType(IconButton), findsOneWidget);
    await tester.tap(find.byType(IconButton));
    await tester.pumpAndSettle();
    expect(find.text('before', findRichText: true), findsOneWidget);
    expect(find.byType(IconButton), findsNWidgets(3));
  });

  testWidgets('Non-Android LogView filters ANSI-free lines', (tester) async {
    LogView.debugUseNativeOverride = false;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SizedBox(
            height: 300,
            child: LogView(
              lines: ['\x1B[32mok line\x1B[0m', 'runtime error here', '[dsh-app] ready'],
              filter: 'ERROR',
              emptyText: 'nothing here',
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('runtime error here', findRichText: true), findsOneWidget);
    expect(find.text('ok line', findRichText: true), findsNothing);
    expect(find.text('[dsh-app] ready', findRichText: true), findsNothing);

    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SizedBox(
            height: 300,
            child: LogView(lines: [], emptyText: 'nothing here'),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('nothing here', findRichText: true), findsOneWidget);
  });

  testWidgets('LogView defaults to Flutter outside Android without a native channel', (tester) async {
    LogView.debugUseNativeOverride = null;
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SizedBox(height: 300, child: LogView(lines: ['engine started'])),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('engine started', findRichText: true), findsOneWidget);
  });

  testWidgets('Android creation timeout shows retry without Flutter fallback and ignores late creation', (
    tester,
  ) async {
    LogView.debugUseNativeOverride = true;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final pendingCreate = Completer<int>();
    final channels = <MethodChannel>[];
    final createdParams = <Map<Object?, Object?>>[];
    var createCount = 0;

    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      createCount++;
      final args = call.arguments as Map;
      final id = args['id'];
      final raw = args['params'] as Uint8List;
      final params = const StandardMessageCodec().decodeMessage(ByteData.sublistView(raw)) as Map<Object?, Object?>;
      createdParams.add(params);
      final channel = MethodChannel('${LogView.nativeViewType}/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (method) async {
        if (method.method == 'canScroll') return false;
        return null;
      });
      if (createCount == 1) return pendingCreate.future;
      return 30 + createCount;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    Future<void> show(List<String> lines, {String? filter}) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              height: 260,
              child: LogView(lines: lines, filter: filter),
            ),
          ),
        ),
      );
      await tester.pump();
    }

    await show(['line-1'], filter: 'err');
    await tester.pump(const Duration(seconds: 4));
    await tester.pump();

    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SelectionArea), findsNothing);
    expect(find.text('line-1', findRichText: true), findsNothing);
    expect(find.text(appL10n.commonFailedTryAgain), findsOneWidget);
    expect(find.byKey(const ValueKey('native-log-retry')), findsOneWidget);

    // Late creation reply and stale scrollable message must stay ignored.
    pendingCreate.complete(11);
    await tester.pump();
    expect(find.byType(AndroidView), findsNothing);
    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('scrollable', true)),
      (_) {},
    );
    await tester.pump();

    // Update lines and filter while failed; retry must send the latest snapshot.
    await show(['line-1', 'error latest'], filter: 'latest');
    await tester.tap(find.byKey(const ValueKey('native-log-retry')));
    await tester.pumpAndSettle();

    expect(createCount, 2);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-log-retry')), findsNothing);
    expect(createdParams.last['lines'], ['line-1', 'error latest']);
    expect(createdParams.last['filter'], 'latest');
    expect(tester.widget<AndroidView>(find.byType(AndroidView)).gestureRecognizers, isEmpty);

    // Stale scrollable callback from the old instance must not mutate the new view.
    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('scrollable', true)),
      (_) {},
    );
    await tester.pump();
    expect(tester.widget<AndroidView>(find.byType(AndroidView)).gestureRecognizers, isEmpty);

    // Valid scrollable callback on the new instance takes effect.
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(const MethodCall('scrollable', true)),
      (_) {},
    );
    await tester.pump();
    expect(tester.widget<AndroidView>(find.byType(AndroidView)).gestureRecognizers, isNotEmpty);
  });

  testWidgets('Android canScroll and update failures retry without Flutter fallback and ignore late old errors', (
    tester,
  ) async {
    LogView.debugUseNativeOverride = true;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final updates = <Map<Object?, Object?>>[];
    final createdParams = <Map<Object?, Object?>>[];
    final delayedProbe = Completer<bool>();
    var mode = 'failProbe';

    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final id = args['id'];
      final raw = args['params'] as Uint8List;
      final params = const StandardMessageCodec().decodeMessage(ByteData.sublistView(raw)) as Map<Object?, Object?>;
      createdParams.add(params);
      final channel = MethodChannel('${LogView.nativeViewType}/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (method) async {
        if (method.method == 'canScroll') {
          if (mode == 'failProbe') throw MissingPluginException();
          if (mode == 'holdProbe') return delayedProbe.future;
          return false;
        }
        if (method.method == 'update') {
          updates.add((method.arguments as Map).cast<Object?, Object?>());
          if (mode == 'failUpdate') throw PlatformException(code: 'bad_state');
        }
        return null;
      });
      return 40 + channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    Future<void> show(List<String> lines, {String? filter}) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              height: 260,
              child: LogView(lines: lines, filter: filter, terminal: true),
            ),
          ),
        ),
      );
      await tester.pump();
    }

    // 1. canScroll failure shows retry prompt, never Flutter fallback.
    await show(['boot']);
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SelectionArea), findsNothing);
    expect(find.text('boot', findRichText: true), findsNothing);
    expect(find.byKey(const ValueKey('native-log-retry')), findsOneWidget);

    // 2. Retry with delayed canScroll times out after 4s and stays on retry UI.
    mode = 'holdProbe';
    await tester.tap(find.byKey(const ValueKey('native-log-retry')));
    await tester.pump();
    await tester.pump(const Duration(seconds: 4));
    await tester.pump();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('native-log-retry')), findsOneWidget);

    // 3. Retry succeeds with newest lines and active filter; late old probe error cannot kill it.
    mode = 'ok';
    await show(['boot', 'warn A', 'warn B'], filter: 'warn');
    await tester.tap(find.byKey(const ValueKey('native-log-retry')));
    await tester.pumpAndSettle();
    expect(channels, hasLength(3));
    expect(find.byType(AndroidView), findsOneWidget);
    expect(createdParams.last['lines'], ['boot', 'warn A', 'warn B']);
    expect(createdParams.last['filter'], 'warn');

    delayedProbe.completeError(PlatformException(code: 'late_old_error'));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('native-log-retry')), findsNothing);

    // 4. Clearing filter sends null filter delta; update failure shows retry without Flutter fallback.
    await show(['boot', 'warn A', 'warn B', 'tail'], filter: null);
    await tester.pump();
    expect(updates.last.containsKey('filter'), isTrue);
    expect(updates.last['filter'], isNull);
    expect(updates.last['lines'], ['tail']);

    mode = 'failUpdate';
    await show(['boot', 'warn A', 'warn B', 'tail', 'newest'], filter: 'new');
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(SelectionArea), findsNothing);
    expect(find.byKey(const ValueKey('native-log-retry')), findsOneWidget);

    // 5. Retry after update failure restores newest line and filter.
    mode = 'ok';
    await tester.tap(find.byKey(const ValueKey('native-log-retry')));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    expect(createdParams.last['lines'], ['boot', 'warn A', 'warn B', 'tail', 'newest']);
    expect(createdParams.last['filter'], 'new');
  });

  testWidgets('live scroll state wins over a delayed probe and a stalled update retries the latest log', (
    tester,
  ) async {
    LogView.debugUseNativeOverride = true;
    final bus = tester.binding.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final probe = Completer<bool>();
    final update = Completer<void>();
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final channel = MethodChannel('${LogView.nativeViewType}/${call.arguments['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (method) async {
        if (method.method == 'canScroll') return probe.future;
        if (method.method == 'update') await update.future;
        return null;
      });
      return 70 + channels.length;
    });
    addTearDown(() {
      LogView.debugUseNativeOverride = null;
      for (final channel in [SystemChannels.platform_views, ...channels]) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });

    Future<void> show(List<String> lines) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: LogView(lines: lines, filter: 'boot'),
          ),
        ),
      );
      await tester.pump();
    }

    await show(['boot']);
    final first = channels.single;
    await bus.handlePlatformMessage(
      first.name,
      first.codec.encodeMethodCall(const MethodCall('scrollable', true)),
      (_) {},
    );
    await tester.pump();
    probe.complete(false);
    await tester.pumpAndSettle();
    expect(tester.widget<AndroidView>(find.byType(AndroidView)).gestureRecognizers, isNotEmpty);

    await show(['boot', 'tail']);
    await tester.pump(const Duration(seconds: 4));
    await tester.pump();
    expect(find.byType(AndroidView), findsNothing);
    await show(['tail', 'boot again']);
    await tester.tap(find.byKey(const ValueKey('native-log-retry')));
    await tester.pumpAndSettle();
    update.completeError(PlatformException(code: 'late_failure'));
    await tester.pump();
    final params = tester.widget<AndroidView>(find.byType(AndroidView)).creationParams as Map;
    expect(params['lines'], ['tail', 'boot again']);
    expect(params['filter'], 'boot');
    expect(channels, hasLength(2));
  });

  testWidgets('TerminalCard keeps active search filter across Android native retry', (tester) async {
    LogView.debugUseNativeOverride = true;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final createdParams = <Map<Object?, Object?>>[];
    var failUpdate = true;

    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final id = args['id'];
      final raw = args['params'] as Uint8List;
      final params = const StandardMessageCodec().decodeMessage(ByteData.sublistView(raw)) as Map<Object?, Object?>;
      createdParams.add(params);
      final channel = MethodChannel('${LogView.nativeViewType}/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (method) async {
        if (method.method == 'canScroll') return false;
        if (method.method == 'update' && failUpdate) throw PlatformException(code: 'boom');
        return null;
      });
      return 60 + channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    Future<void> show(List<String> lines) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              width: 300,
              child: TerminalCard(height: 260, title: 'Engine log', lines: lines, searchable: true),
            ),
          ),
        ),
      );
      await tester.pump();
    }

    await show(['first', 'Error one']);
    final material = MaterialLocalizations.of(tester.element(find.byType(TerminalCard)));
    await tester.tap(find.byTooltip(material.searchFieldLabel));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('engine-log-filter')), 'error');
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('native-log-retry')), findsOneWidget);

    failUpdate = false;
    await show(['first', 'Error one', 'ERROR latest']);
    await tester.tap(find.byKey(const ValueKey('native-log-retry')));
    await tester.pumpAndSettle();

    expect(find.byType(AndroidView), findsOneWidget);
    expect(createdParams.last['filter'], 'error');
    expect(createdParams.last['lines'], ['first', 'Error one', 'ERROR latest']);
  });
}
