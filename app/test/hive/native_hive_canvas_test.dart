import 'dart:async';

import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/ui/hive/hive_map.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import 'hive_sample.dart';

Widget _host(HiveModel model, {double width = 390, String? picked, Brightness brightness = Brightness.light}) =>
    MaterialApp(
      theme: testTheme(brightness),
      themeAnimationDuration: Duration.zero,
      locale: const Locale('zh', 'CN'),
      supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
      localizationsDelegates: GlobalMaterialLocalizations.delegates,
      home: Scaffold(
        body: SizedBox(
          width: width,
          child: HiveMap(model: model, height: 320, picked: picked),
        ),
      ),
    );

void main() {
  const channel = MethodChannel('dsh/native/hive_ground');
  setUpAll(loadTestFonts);

  testWidgets('only static layout and palette changes update one native texture', (tester) async {
    final model = HiveModel.of(hiveSample());
    final calls = <MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return call.method == 'render' ? 33 : null;
    });

    await tester.pumpWidget(_host(model));
    await tester.pump();
    expect(tester.widget<Texture>(find.byType(Texture)).textureId, 33);
    final data = calls.single.arguments as Map;
    expect(data['texture'], isNull);
    expect(data['width'], 390);
    expect(data['cells'], hasLength(model.cells.length * 2));
    expect(data['nests'], hasLength(model.devices.length * 3));
    expect(data['dark'], false);
    expect(data.values.whereType<String>(), isEmpty);

    await tester.pumpWidget(_host(model, picked: model.cells.keys.first));
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(milliseconds: 30));
    }
    expect(calls, hasLength(1));
    await tester.pumpWidget(_host(model, width: 440));
    expect(calls, hasLength(2));
    expect(calls.last.arguments['texture'], 33);
    expect(calls.last.arguments['width'], 440);
    await tester.pumpWidget(_host(model, width: 440, brightness: Brightness.dark));
    await tester.pump();
    expect(calls.last.arguments['dark'], true);

    await tester.pumpWidget(const SizedBox());
    expect(calls.last.method, 'release');
    expect(calls.last.arguments, 33);
  });

  testWidgets('native creation finishing after route disposal releases the texture', (tester) async {
    final result = Completer<int>();
    final released = <int>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'render') return result.future;
      released.add(call.arguments as int);
      return null;
    });
    await tester.pumpWidget(_host(HiveModel.of(hiveSample())));
    await tester.pumpWidget(const SizedBox());
    result.complete(9);
    await tester.pump();
    expect(released, [9]);
  });

  testWidgets('surface recovery failure releases the texture and allows a fresh native render', (tester) async {
    final calls = <MethodCall>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return call.method == 'render' ? 42 : null;
    });
    await tester.pumpWidget(_host(HiveModel.of(hiveSample())));
    await tester.pump();
    expect(find.byType(Texture), findsOneWidget);
    await messenger.handlePlatformMessage(
      '${channel.name}/42',
      const StandardMethodCodec().encodeMethodCall(const MethodCall('unavailable')),
      null,
    );
    await tester.pump();
    expect(find.byType(Texture), findsNothing);
    expect(calls.last.method, 'release');
    expect(calls.last.arguments, 42);
    await tester.tap(find.byTooltip('重试'));
    await tester.pump();
    expect(calls.last.method, 'render');
    expect(calls.last.arguments['texture'], isNull);
    expect(find.byType(Texture), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('pause releases the texture and resume renders the current map once', (tester) async {
    final calls = <String>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'release') return null;
      expect((call.arguments as Map)['texture'], isNull);
      return calls.length;
    });
    final model = HiveModel.of(hiveSample());
    await tester.pumpWidget(_host(model));
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();
    await tester.pump();
    expect(calls, ['render', 'release', 'render']);
    expect(tester.widget<Texture>(find.byType(Texture)).textureId, 3);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('unavailable renderer waits for retry and keeps the interactive layer', (tester) async {
    var count = 0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      count++;
      throw MissingPluginException();
    });
    final model = HiveModel.of(hiveSample());
    await tester.pumpWidget(_host(model));
    await tester.pump();
    await tester.pumpWidget(_host(model, width: 440));
    expect(count, 1);
    expect(find.byTooltip('重试'), findsOneWidget);
    expect(
      find.byWidgetPredicate((w) => w is CustomPaint && w.painter.runtimeType.toString() == '_Ground'),
      findsNothing,
    );
    expect(find.byType(Texture), findsNothing);
    expect(find.byType(HiveMap), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('late texture from a timed out render is released without replacing the retry', (tester) async {
    final pending = Completer<int>();
    final released = <int>[];
    var attempts = 0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'render') {
        if (++attempts == 1) return pending.future;
        return 12;
      }
      released.add(call.arguments as int);
      return null;
    });
    await tester.pumpWidget(_host(HiveModel.of(hiveSample())));
    await tester.pump(const Duration(seconds: 5));
    await tester.tap(find.byTooltip('重试'));
    await tester.pump();
    pending.complete(11);
    await tester.pump();
    expect(released, [11]);
    expect(tester.widget<Texture>(find.byType(Texture)).textureId, 12);
    await tester.pumpWidget(const SizedBox());
    expect(released, [11, 12]);
  });

  testWidgets('pausing during resize does not double release the previous texture', (tester) async {
    final pending = Completer<int>();
    final released = <int>[];
    var attempts = 0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'render') {
        if (++attempts == 2) return pending.future;
        return attempts;
      }
      released.add(call.arguments as int);
      return null;
    });
    final model = HiveModel.of(hiveSample());
    await tester.pumpWidget(_host(model));
    await tester.pump();
    await tester.pumpWidget(_host(model, width: 450));
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();
    pending.complete(1);
    await tester.pump();
    expect(released, [1]);
    expect(tester.widget<Texture>(find.byType(Texture)).textureId, 3);
  });
}
