import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('network hints require a positive run ID from a running engine', () {
    for (final id in [null, -1, 0, '1', 1.5, true]) {
      expect(RuntimeStatus.fromMap({'phase': 'running', 'networkRunId': id}).networkRunId, isNull);
    }
    for (final phase in ['starting', 'stopping', 'error', 'installed']) {
      expect(RuntimeStatus.fromMap({'phase': phase, 'networkRunId': 7}).networkRunId, isNull);
    }
    expect(RuntimeStatus.fromMap({'phase': 'running', 'managedSkillGeneration': 7}).networkRunId, isNull);
  });

  test('one runtime subscription follows network evidence across an automatic restart', () async {
    // The Android service regression checks the same sequence against its emitted status fields.
    final frames = jsonDecode(File('test/fixtures/runtime_network_restart.json').readAsStringSync()) as List<Object?>;
    const channel = EventChannel('dsh/runtime/events', StandardMethodCodec());
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var listens = 0;
    messenger.setMockStreamHandler(
      channel,
      MockStreamHandler.inline(
        onListen: (_, sink) {
          listens++;
          for (final frame in frames) {
            sink.success(frame);
          }
        },
        onCancel: (_) {},
      ),
    );
    addTearDown(() => messenger.setMockStreamHandler(channel, null));

    final events = await RuntimeBridge().events.take(frames.length).toList().timeout(const Duration(seconds: 2));
    expect(listens, 1);
    final snapshots = events.cast<RuntimeStatusEvent>().map((event) {
      final status = event.status;
      final blockedAt = status.networkBlockedAt?.millisecondsSinceEpoch;
      return (status.phase, status.networkRunId, status.networkBlocked, blockedAt);
    });
    expect(snapshots, [
      (RuntimePhase.running, 7, false, null),
      (RuntimePhase.running, 7, true, 1700000000123),
      (RuntimePhase.starting, null, false, null), // Waiting to restart.
      (RuntimePhase.starting, null, false, null), // The replacement is starting.
      (RuntimePhase.running, 8, false, null),
      (RuntimePhase.running, 8, true, 1700000010123),
      (RuntimePhase.running, 8, false, 1700000010123),
    ]);
  });

  test('runtime parsing and errors keep each listener order across pause', () async {
    const name = 'test/5310/runtime-data';
    const methods = MethodChannel(name);
    const codec = StandardMethodCodec();
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final calls = <String>[];
    final activated = Completer<void>();
    messenger.setMockMethodCallHandler(methods, (call) async {
      calls.add(call.method);
      if (call.method == 'listen') activated.complete();
      return null;
    });
    final subscriptions = <StreamSubscription<RuntimeEvent>>[];
    addTearDown(() async {
      for (final subscription in subscriptions) {
        await subscription.cancel();
      }
      // Separate EOF cleanup for the baseline's retained source, after assertions.
      final ended = Completer<void>();
      await messenger.handlePlatformMessage(name, null, (_) => ended.complete());
      await ended.future.timeout(const Duration(seconds: 2));
      messenger.setMessageHandler(name, null);
      messenger.setMockMethodCallHandler(methods, null);
    });
    Future<void> send(ByteData bytes) async {
      final delivered = Completer<void>();
      await messenger.handlePlatformMessage(name, bytes, (_) => delivered.complete());
      await delivered.future.timeout(const Duration(seconds: 2));
    }

    final left = <RuntimeEvent>[], right = <RuntimeEvent>[];
    final leftErrors = <Object>[], rightErrors = <Object>[];
    final leftDone = Completer<void>(), rightDone = Completer<void>();
    final events = RuntimeBridge(events: const EventChannel(name)).events;
    final first = events.listen((event) {
      left.add(event);
      if (event is RuntimeNoticeEvent && event.text == 'after-error') leftDone.complete();
    }, onError: (Object error) => leftErrors.add(error));
    subscriptions.add(first);
    final second = events.listen((event) {
      right.add(event);
      if (event is RuntimeNoticeEvent && event.text == 'after-error') rightDone.complete();
    }, onError: (Object error) => rightErrors.add(error));
    subscriptions.add(second);
    await activated.future.timeout(const Duration(seconds: 2));
    second.pause();
    await send(
      codec.encodeSuccessEnvelope({
        'type': 'status',
        'status': {'phase': 'running', 'networkRunId': 7, 'networkBlocked': false, 'networkBlockedAt': 1234},
      }),
    );
    await send(codec.encodeSuccessEnvelope({'type': 'progress', 'step': 'extract', 'done': 1, 'total': 2}));
    await send(
      codec.encodeSuccessEnvelope({
        'type': 'logs',
        'entries': [
          {'seq': 7, 'line': 'fixture line', 'stream': 'stdout'},
        ],
      }),
    );
    await send(codec.encodeSuccessEnvelope({'type': 'unknown-fixture-event'}));
    await send(codec.encodeSuccessEnvelope({'type': 'notice', 'text': ''}));
    await send(codec.encodeErrorEnvelope(code: 'fixture_error', message: 'fixture error'));
    await send(codec.encodeSuccessEnvelope({'type': 'notice', 'text': 'after-error'}));
    await leftDone.future.timeout(const Duration(seconds: 2));
    expect(right, isEmpty);
    expect(rightErrors, isEmpty);
    expect(calls, ['listen'], reason: 'pause does not deactivate the channel');
    second.resume();
    await rightDone.future.timeout(const Duration(seconds: 2));
    for (final values in [left, right]) {
      expect(values, hasLength(4));
      final status = (values[0] as RuntimeStatusEvent).status;
      expect(status.phase, RuntimePhase.running);
      expect(status.networkRunId, 7);
      expect(status.networkBlocked, isFalse);
      expect(status.networkBlockedAt?.millisecondsSinceEpoch, 1234);
      final progress = values[1] as RuntimeProgressEvent;
      expect(progress.step, 'extract');
      expect(progress.fraction, 0.5);
      final line = (values[2] as RuntimeLogsEvent).entries.single;
      expect([line.seq, line.line, line.stream], [7, 'fixture line', 'stdout']);
      expect((values[3] as RuntimeNoticeEvent).text, 'after-error');
    }
    for (final errors in [leftErrors, rightErrors]) {
      expect(errors, hasLength(1));
      expect((errors.single as PlatformException).code, 'fixture_error');
    }
  }, timeout: const Timeout(Duration(seconds: 15)));
}
