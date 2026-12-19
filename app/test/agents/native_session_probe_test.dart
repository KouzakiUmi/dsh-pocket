import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../integration_test/support/native_session_probe.dart';
import '../chat/support/harness.dart';

const _channel = MethodChannel('dsh/native/session_probe');

class _ProbeChannel {
  _ProbeChannel(this.tester);

  final WidgetTester tester;
  final calls = <MethodCall>[];
  final sessions = <String, String>{};
  String? activeHost;
  var generation = 0;
  var foreground = true;
  var disposed = false;
  var authPaused = false;

  void install() {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      final args = call.arguments is Map ? Map<String, Object?>.from(call.arguments as Map) : <String, Object?>{};
      switch (call.method) {
        case 'open':
          final host = args['host'] as String;
          if (activeHost != host) {
            activeHost = host;
            sessions.clear();
            generation++;
            authPaused = false;
          }
          sessions[args['session'] as String] = host;
          return {'generation': generation};
        case 'close':
          sessions.remove(args['session']);
          return null;
        case 'background':
          foreground = false;
          return null;
        case 'foreground':
          foreground = true;
          return null;
        case 'resume':
          authPaused = false;
          return null;
        case 'dispose':
          disposed = true;
          sessions.clear();
          foreground = true;
          return null;
        case 'stats':
          return {
            'generation': generation,
            'foreground': foreground,
            'sessions': sessions.keys.toList(),
            'subscriptions': foreground && !disposed && !authPaused ? sessions.length : 0,
            'connections': foreground && !disposed && sessions.isNotEmpty ? 1 : 0,
            'pages': 0,
            'pagesCanceled': 0,
            'publishes': 0,
            'staleDrops': 0,
            'authPauses': authPaused ? 1 : 0,
          };
      }
      return null;
    });
  }

  Iterable<MethodCall> get opens => calls.where((call) => call.method == 'open');

  Future<void> tap(String suffix) async {
    await tester.runAsync(() async {
      await tester.tap(find.byKey(ValueKey('probe-session-$suffix')));
      await Future<void>.delayed(const Duration(milliseconds: 60));
    });
    await pumpFrames(tester);
  }

  Future<void> event(String method, Map<String, Object?> args) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      _channel.name,
      _channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await pumpFrames(tester);
  }
}

Future<void> _pumpProbe(WidgetTester tester) async {
  usePhoneView(tester);
  await tester.pumpWidget(testApp(Scaffold(body: ListView(children: [NativeSessionProbe()]))));
  await pumpFrames(tester);
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('same-host sessions share a generation; switch reopens the survivor', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    expect(probe.calls, isEmpty);

    await probe.tap('open-a');
    await probe.tap('open-b');
    expect(probe.generation, 1);
    expect(probe.sessions, hasLength(2));
    await probe.tap('close-a');
    expect(probe.sessions.keys, ['probe-b']);
    await probe.tap('background');
    await probe.tap('foreground');
    await probe.tap('switch-host');
    await probe.tap('dispose');

    expect(probe.calls.map((call) => call.method), [
      'open',
      'stats',
      'open',
      'stats',
      'close',
      'stats',
      'background',
      'stats',
      'foreground',
      'stats',
      'open',
      'stats',
      'dispose',
      'stats',
    ]);
    final opens = probe.opens.toList();
    expect(opens[0].arguments, {'host': opens[0].arguments['host'], 'cookie': 'probe-auth=1', 'session': 'probe-a'});
    expect(opens[1].arguments, {'host': opens[0].arguments['host'], 'cookie': 'probe-auth=1', 'session': 'probe-b'});
    expect(opens[2].arguments, {'host': opens[2].arguments['host'], 'cookie': 'probe-auth=1', 'session': 'probe-b'});
    expect(Uri.parse(opens[0].arguments['host'] as String).host, '127.0.0.1');
    expect(opens[0].arguments['host'], isNot(opens[2].arguments['host']));
    expect(probe.calls.singleWhere((call) => call.method == 'close').arguments, {'session': 'probe-a'});
    expect(probe.generation, 2);
    expect(find.textContaining('generation=2'), findsOneWidget);
    expect(probe.disposed, isTrue);
    expect(find.text('探针已销毁'), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('closing one same-host session keeps the other subscribed', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    await probe.tap('open-a');
    await probe.tap('open-b');
    await probe.tap('close-a');
    expect(probe.sessions.keys, ['probe-b']);
    expect(probe.generation, 1);
    expect(find.textContaining('会话 probe-b'), findsOneWidget);
    expect(find.textContaining('会话 probe-a'), findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('switching host reopens every session once and raises generation once', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    await probe.tap('open-a');
    await probe.tap('open-b');
    await probe.tap('switch-host');
    expect(probe.generation, 2);
    expect(probe.sessions.keys, ['probe-a', 'probe-b']);
    final opens = probe.opens.toList();
    expect(opens, hasLength(4));
    expect(opens[2].arguments['session'], 'probe-a');
    expect(opens[3].arguments['session'], 'probe-b');
    expect(opens[2].arguments['host'], opens[3].arguments['host']);
    expect(opens[2].arguments['host'], isNot(opens[0].arguments['host']));
    expect(find.text('当前主机：B'), findsOneWidget);
    expect(find.textContaining('会话 probe-a、probe-b'), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('ignores old generation publications and accepts the current one', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    await probe.tap('open-a');
    await probe.tap('switch-host');

    await probe.event('published', {'generation': 1, 'session': 'probe-a', 'cursor': 1});
    expect(find.text('gen=1 probe-a cursor=1'), findsNothing);
    await probe.event('published', {'generation': 2, 'session': 'probe-a', 'cursor': 6});
    expect(find.text('gen=2 probe-a cursor=6'), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('authRequired survives same-host open but clears on host switch', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    await probe.tap('open-a');
    await probe.event('authRequired', {'generation': 1});
    expect(find.text('gen=1 等待新凭据，请恢复'), findsOneWidget);
    await probe.tap('open-b');
    expect(probe.generation, 1);
    expect(find.text('等待新凭据 · 恢复'), findsOneWidget);
    await probe.tap('switch-host');
    expect(probe.generation, 2);
    expect(find.text('恢复凭据'), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('resume sends the fresh cookie after clearing server rejection', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    await probe.tap('open-a');
    await probe.event('authRequired', {'generation': 1});
    await probe.tap('auth-401');
    expect(find.text('取消 401 拒绝'), findsOneWidget);
    await probe.tap('page-delay');
    expect(find.text('补页延迟：5 秒'), findsOneWidget);
    await probe.tap('resume');
    expect(probe.calls.singleWhere((call) => call.method == 'resume').arguments, {'cookie': 'probe-auth=2'});
    expect(find.text('恢复凭据'), findsOneWidget);
    expect(find.text('下次握手/补页 401'), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('removing the probe disposes the channel and releases both host ports', (tester) async {
    final probe = _ProbeChannel(tester)..install();
    await _pumpProbe(tester);
    await probe.tap('open-a');
    await probe.tap('open-b');
    await probe.tap('switch-host');
    final ports = probe.opens.map((call) => Uri.parse(call.arguments['host'] as String).port).toSet();
    expect(ports, hasLength(2));
    await tester.pumpWidget(const SizedBox.shrink());
    expect(probe.disposed, isTrue);
    await tester.runAsync(() async {
      for (final port in ports) {
        final server = await HttpServer.bind(InternetAddress.loopbackIPv4, port);
        await server.close(force: true);
      }
    });
  });
}
