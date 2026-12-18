
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/engine_control.dart';
import 'package:dsh_app/ui/engine/engine_screen.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../safe_mode/support.dart';

class _Owned extends RecordingRuntime {
  _Owned(RuntimeStatus status) : super(LocalRuntimeState(loaded: true, status: status));
  final requests = <(String, EngineMode?)>[];
  bool answer = true;
  @override
  Future<bool> restartOwnedRoot(String owner, EngineMode? mode) async {
    requests.add((owner, mode));
    return answer;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('an Android Root owner is a single native handoff; UI never sends unscoped stop/start', () async {
    final r = _Owned(RuntimeStatus.fromMap({'phase': 'running', 'rootRestartOwner': 'owned-a'}));
    final c = ProviderContainer(overrides: [localRuntimeProvider.overrideWith(() => r)]);
    addTearDown(c.dispose);
    expect(await EngineControl.restart(c, mode: EngineMode.safe), isTrue);
    expect(r.requests, [('owned-a', EngineMode.safe)]);
    expect(r.stops, 0);
    expect(r.starts, isEmpty);
    r.answer = false;
    expect(await EngineControl.restart(c), isFalse);
    expect(r.stops, 0);
    expect(r.starts, isEmpty);
  });
  test('a stop in progress never becomes restart permission on error or timeout', () async {
    for (final step in ['review', 'timeout']) {
      final phase = step == 'review' ? RuntimePhase.error : RuntimePhase.stopping;
      final r = _Owned(RuntimeStatus(phase: phase, rootRestartStep: step, rootRestartOwner: 'owned-b'));
      final c = ProviderContainer(overrides: [localRuntimeProvider.overrideWith(() => r)]);
      try {
        expect(await EngineControl.restart(c), isFalse);
        expect(r.requests, isEmpty);
        expect(r.stops, 0);
        expect(r.starts, isEmpty);
      } finally {
        c.dispose();
      }
    }
  });
  test('legacy stop -> error needing review cannot be mistaken for idle', () async {
    final r = _Owned(const RuntimeStatus(phase: RuntimePhase.stopping));
    final c = ProviderContainer(overrides: [localRuntimeProvider.overrideWith(() => r)]);
    addTearDown(c.dispose);
    final result = EngineControl.restart(c);
    r.emit(
      const LocalRuntimeState(
        loaded: true,
        status: RuntimeStatus(phase: RuntimePhase.error, rootRestartStep: 'review'),
      ),
    );
    expect(await result, isFalse);
    expect(r.starts, isEmpty);
  });
  test('shows progress, timeout and refusal without claiming a lock was removed', () {
    RuntimeStatus status(String step) =>
        RuntimeStatus.fromMap({'phase': step == 'review' ? 'error' : 'stopping', 'rootRestartStep': step});
    expect(engineDetail(status('cleanupRetry')), appL10n.rootCleanupRetry);
    expect(engineDetail(status('waiting')), appL10n.rootRestartWaiting);
    expect(engineDetail(status('timeout')), appL10n.rootRestartTimeout);
    expect(engineDetail(status('review')), appL10n.rootRestartReview);
    expect(engineDetail(status('stopping')), appL10n.rootStopWaiting);
    expect(engineDetail(status('stopSlow')), appL10n.rootStopSlow);
    expect(status('unknown-value').rootRestartStep, isNull);
  });
  test('native channel forwards only scoped identity, mode, and allowed launch options', () async {
    const ch = MethodChannel('test/dsh/owned-restart');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final seen = <MethodCall>[];
    messenger.setMockMethodCallHandler(ch, (call) async {
      seen.add(call);
      return true;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(ch, null));
    expect(
      await RuntimeBridge(methods: ch)
          .restartOwnedRoot('test-owner', phoneStorage: false, visualReplies: true, mode: EngineMode.normal),
      isTrue,
    );
    expect(seen.single.method, 'restartOwnedRoot');
    expect(seen.single.arguments, {
      'owner': 'test-owner',
      'mode': 'normal',
      'phoneStorage': false,
      'visualReplies': true,
    });
  });
  testWidgets(
    'old Flutter-only wait expires at 20s even if the owner releases at 25s; native handoff is not forgotten',
    (t) async {
      final r = _Owned(const RuntimeStatus(phase: RuntimePhase.stopping));
      final c = ProviderContainer(overrides: [localRuntimeProvider.overrideWith(() => r)]);
      addTearDown(c.dispose);
      final result = EngineControl.restart(c);
      await t.pump(const Duration(seconds: 21));
      expect(await result, isFalse);
      r.emit(const LocalRuntimeState(loaded: true, status: RuntimeStatus(phase: RuntimePhase.installed)));
      expect(r.starts, isEmpty);
      r.emit(
        const LocalRuntimeState(
          loaded: true,
          status: RuntimeStatus(phase: RuntimePhase.stopping, rootRestartOwner: 'owned-c'),
        ),
      );
      expect(await EngineControl.restart(c), isTrue);
      await t.pump(const Duration(seconds: 25));
      expect(r.requests, [('owned-c', null)]);
      expect(r.starts, isEmpty);
    },
  );
}
