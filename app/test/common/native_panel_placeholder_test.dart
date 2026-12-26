import 'dart:async';

import 'package:dsh_app/platform/native_panel.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

const _retryKey = ValueKey('panel-retry');
const _placeholderKey = ValueKey('test-placeholder');
const _panelKey = ValueKey('panel-under-test');

class _FakePanelHost {
  _FakePanelHost() {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method == 'dispose') return null;
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'] as int;
      creates.add(id);
      final channel = MethodChannel('dsh/native/placeholder_test/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method != 'render') return null;
        renders.add((request.arguments as Map).cast<String, Object?>());
        final handler = onRender;
        if (handler != null) return handler(renders.length - 1, (request.arguments as Map).cast<String, Object?>());
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return id;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });
  }

  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final channels = <MethodChannel>[];
  final creates = <int>[];
  final renders = <Map<String, Object?>>[];
  Future<Object?> Function(int index, Map<String, Object?> model)? onRender;

  Future<void> emit(MethodChannel channel, String method, Object? args) {
    return messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
  }
}

Widget _app(Widget child) => testApp(Scaffold(body: Center(child: child)));

void main() {
  setUpAll(loadTestFonts);

  testWidgets('placeholder null by default: no cover during pending render, direct SizedBox -> AndroidView', (
    tester,
  ) async {
    final host = _FakePanelHost();
    final pending = Completer<void>();
    host.onRender = (_, _) => pending.future;
    await tester.pumpWidget(
      _app(
        const NativePanel(
          viewType: 'dsh/native/placeholder_test',
          errorIcon: Icons.error,
          initialHeight: 150,
          model: {'v': 1},
          onAction: _noopAction,
        ),
      ),
    );
    await pumpFrames(tester, 4);
    expect(host.renders, hasLength(1));
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(
      tester
          .widget<SizedBox>(find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first)
          .height,
      150,
    );
    pending.complete();
    await pumpFrames(tester, 3);
    expect(find.byType(AndroidView), findsOneWidget);
  });

  testWidgets('placeholder covers until real first render success and removes in place without recreating view', (
    tester,
  ) async {
    final host = _FakePanelHost();
    var pending = Completer<void>();
    host.onRender = (_, _) => pending.future;
    var failures = 0;
    Widget build() => _app(
      NativePanel(
        key: _panelKey,
        viewType: 'dsh/native/placeholder_test',
        errorIcon: Icons.error,
        initialHeight: 150,
        model: const {'v': 1},
        onFailure: () => failures++,
        placeholder: const ColoredBox(key: _placeholderKey, color: Color(0xffeeeeee)),
        onAction: _noopAction,
      ),
    );

    await tester.pumpWidget(build());
    await pumpFrames(tester, 4);
    expect(host.renders, hasLength(1));
    expect(find.byKey(_placeholderKey), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    final viewState = tester.state(find.byType(AndroidView));
    final viewElement = tester.element(find.byType(AndroidView));

    // Waiting longer (below timeout) never removes the placeholder by clock.
    await tester.pump(const Duration(seconds: 2));
    expect(find.byKey(_placeholderKey), findsOneWidget);

    pending.complete();
    await pumpFrames(tester, 3);
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(failures, 0);
    expect(tester.state(find.byType(AndroidView)), same(viewState));
    expect(tester.element(find.byType(AndroidView)), same(viewElement));
    expect(host.creates, hasLength(1));

    // Subsequent model renders never bring the placeholder back.
    final second = Completer<void>();
    pending = second;
    await tester.pumpWidget(
      _app(
        NativePanel(
          key: _panelKey,
          viewType: 'dsh/native/placeholder_test',
          errorIcon: Icons.error,
          initialHeight: 150,
          model: const {'v': 2},
          placeholder: const ColoredBox(key: _placeholderKey, color: Color(0xffeeeeee)),
          onAction: _noopAction,
        ),
      ),
    );
    await pumpFrames(tester, 3);
    expect(host.renders, hasLength(2));
    expect(find.byKey(_placeholderKey), findsNothing);
    second.complete();
    await pumpFrames(tester, 2);
    expect(tester.state(find.byType(AndroidView)), same(viewState));
  });

  testWidgets('autoResize height and viewWidth do not jump when the placeholder disappears', (tester) async {
    final host = _FakePanelHost();
    final pending = Completer<void>();
    host.onRender = (_, _) => pending.future;
    final measured = <double>[];
    await tester.pumpWidget(
      _app(
        NativePanel(
          viewType: 'dsh/native/placeholder_test',
          errorIcon: Icons.error,
          initialHeight: 140,
          viewWidth: 240,
          autoResize: true,
          onMeasuredHeight: measured.add,
          placeholder: const ColoredBox(key: _placeholderKey, color: Colors.white),
          model: const {'v': 1},
          onAction: _noopAction,
        ),
      ),
    );
    await pumpFrames(tester, 4);
    expect(find.byKey(_placeholderKey), findsOneWidget);
    final viewElement = tester.element(find.byType(AndroidView));

    // Native measures its real height before the render acknowledgement returns.
    await host.emit(host.channels.single, 'height', 184.0);
    await pumpFrames(tester, 2);
    expect(measured, [184.0]);
    expect(tester.getSize(find.byType(AndroidView)), const Size(240, 184));
    expect(tester.getSize(find.byKey(_placeholderKey)), const Size(240, 184));

    pending.complete();
    await pumpFrames(tester, 3);
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(tester.getSize(find.byType(AndroidView)), const Size(240, 184));
    expect(tester.element(find.byType(AndroidView)), same(viewElement));
  });

  testWidgets('render failure and timeout drop the placeholder and use the normal retry flow', (tester) async {
    final host = _FakePanelHost();
    var mode = 'fail';
    host.onRender = (_, _) {
      if (mode == 'fail') throw PlatformException(code: 'render_failed');
      if (mode == 'timeout') return Completer<void>().future;
      return Future<void>.value();
    };
    var failures = 0;
    await tester.pumpWidget(
      _app(
        NativePanel(
          viewType: 'dsh/native/placeholder_test',
          errorIcon: Icons.error,
          initialHeight: 150,
          timeout: const Duration(milliseconds: 500),
          retryKey: _retryKey,
          errorKey: const ValueKey('panel-error'),
          onFailure: () => failures++,
          placeholder: const ColoredBox(key: _placeholderKey, color: Colors.white),
          model: const {'v': 1},
          onAction: _noopAction,
        ),
      ),
    );
    await pumpFrames(tester, 5);
    expect(failures, 1);
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(find.byKey(_retryKey), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);

    // Retry with a stalled render: placeholder returns until timeout, then drops.
    mode = 'timeout';
    await tester.tap(find.byKey(_retryKey));
    await pumpFrames(tester, 2);
    expect(find.byKey(_placeholderKey), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    await tester.pump(const Duration(milliseconds: 450));
    await pumpFrames(tester, 2);
    expect(failures, 2);
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(find.byKey(_retryKey), findsOneWidget);

    // Next retry succeeds: cover lifts once render completes.
    mode = 'ok';
    await tester.tap(find.byKey(_retryKey));
    await pumpFrames(tester, 5);
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(_retryKey), findsNothing);
    expect(host.creates, hasLength(3));
  });

  testWidgets('later render failure still fails after an earlier success', (tester) async {
    final host = _FakePanelHost();
    var calls = 0;
    host.onRender = (_, _) {
      calls++;
      if (calls == 1) return Future<void>.value();
      return Future<void>.error(PlatformException(code: 'boom2'));
    };
    Widget build(Map<String, Object?> model) => _app(
      NativePanel(
        key: _panelKey,
        viewType: 'dsh/native/placeholder_test',
        errorIcon: Icons.error,
        initialHeight: 150,
        retryKey: _retryKey,
        placeholder: const ColoredBox(key: _placeholderKey, color: Colors.white),
        model: model,
        onAction: _noopAction,
      ),
    );
    await tester.pumpWidget(build(const {'v': 1}));
    await pumpFrames(tester, 4);
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(find.byKey(_retryKey), findsNothing);
    await tester.pumpWidget(build(const {'v': 2}));
    await pumpFrames(tester, 4);
    expect(find.byKey(_retryKey), findsOneWidget);
  });

  testWidgets('updates during a pending render coalesce to the latest complete model', (tester) async {
    final host = _FakePanelHost();
    final oldSlow = Completer<void>();
    var calls = 0;
    host.onRender = (_, _) {
      calls++;
      if (calls == 1) return oldSlow.future;
      return Future<void>.value();
    };
    Widget build(Map<String, Object?> model) => _app(
      NativePanel(
        key: _panelKey,
        viewType: 'dsh/native/placeholder_test',
        errorIcon: Icons.error,
        initialHeight: 150,
        retryKey: _retryKey,
        placeholder: const ColoredBox(key: _placeholderKey, color: Colors.white),
        model: model,
        onAction: _noopAction,
      ),
    );
    await tester.pumpWidget(build(const {'v': 1}));
    await pumpFrames(tester, 4);
    expect(find.byKey(_placeholderKey), findsOneWidget);
    // A stream can publish many complete models while the native worker is
    // busy. Only the newest needs to cross the channel after the active render.
    await tester.pumpWidget(build(const {'v': 2}));
    await pumpFrames(tester, 2);
    expect(host.renders, hasLength(1));
    await tester.pumpWidget(build(const {'v': 3}));
    await pumpFrames(tester, 4);
    expect(host.renders, hasLength(1));

    oldSlow.complete();
    await pumpFrames(tester, 4);
    expect(host.renders, hasLength(2));
    expect(host.renders.last, {'v': 3});
    expect(find.byKey(_placeholderKey), findsNothing);
    expect(find.byKey(_retryKey), findsNothing);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(host.creates, hasLength(1));
  });

  testWidgets('fresh models with equal nested content do not render again, nested changes do', (tester) async {
    final host = _FakePanelHost();
    // Owners rebuild rows, spans and font maps as new collections each time.
    Widget build({String text = 'a', int end = 1, String family = 'serif'}) => _app(
      NativePanel(
        key: _panelKey,
        viewType: 'dsh/native/placeholder_test',
        errorIcon: Icons.error,
        initialHeight: 150,
        model: <String, Object?>{
          'rows': [
            {
              'cells': [
                {
                  'text': text,
                  'spans': [
                    {'start': 0, 'end': end},
                  ],
                },
              ],
            },
          ],
          'uiFont': {'family': family},
          'actions': ['引用', '朗读'],
        },
        onAction: _noopAction,
      ),
    );

    await tester.pumpWidget(build());
    await pumpFrames(tester, 3);
    expect(host.renders, hasLength(1));
    for (var i = 0; i < 3; i++) {
      await tester.pumpWidget(build());
      await pumpFrames(tester, 2);
    }
    expect(host.renders, hasLength(1));

    await tester.pumpWidget(build(text: 'b'));
    await pumpFrames(tester, 2);
    expect(host.renders, hasLength(2));
    expect((host.renders.last['rows'] as List).single['cells'].single['text'], 'b');

    await tester.pumpWidget(build(text: 'b', end: 0));
    await pumpFrames(tester, 2);
    expect(host.renders, hasLength(3));

    await tester.pumpWidget(build(text: 'b', end: 0, family: 'sans'));
    await pumpFrames(tester, 2);
    expect(host.renders, hasLength(4));
    expect(host.renders.last['uiFont'], {'family': 'sans'});
    expect(host.creates, hasLength(1));
  });
}

Future<void> _noopAction(MethodCall call) async {}
