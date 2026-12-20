import 'package:dsh_app/state/native_session_provider.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  setUp(NativeSessionFallbackCircuit.reset);
  tearDown(NativeSessionFallbackCircuit.reset);

  test('deduplicates a connection-wide failure across active sessions', () {
    NativeSessionFallbackCircuit.recordConnection(4, 2);
    NativeSessionFallbackCircuit.recordConnection(4, 2);
    expect(NativeSessionFallbackCircuit.open, isFalse);
    NativeSessionFallbackCircuit.record('one');
    expect(NativeSessionFallbackCircuit.open, isFalse);
    NativeSessionFallbackCircuit.record('two');
    expect(NativeSessionFallbackCircuit.open, isTrue);
  });

  test('three independent session failures still open the circuit', () {
    NativeSessionFallbackCircuit.record('one');
    NativeSessionFallbackCircuit.record('two');
    expect(NativeSessionFallbackCircuit.open, isFalse);
    NativeSessionFallbackCircuit.record('three');
    expect(NativeSessionFallbackCircuit.open, isTrue);
  });
}
