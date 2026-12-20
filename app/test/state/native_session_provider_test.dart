import 'package:dsh_app/state/native_session_provider.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  setUp(NativeSessionFallbackCircuit.reset);
  tearDown(NativeSessionFallbackCircuit.reset);

  test('cookie changes invalidate all transport readers without exposing credentials', () async {
    final http = DshConnection(Uri.parse('http://127.0.0.1:1234'));
    DshCookie cookie({String value = 'a', DateTime? expiry, String? authority}) =>
        DshCookie(name: 'session', value: value, authority: authority ?? http.authority, expiresAt: expiry);
    final notifications = http.cookieChanges.length;
    http.cookie = cookie();
    http.cookie = cookie();
    http.cookie = cookie(value: 'b');
    http.cookie = cookie(value: 'b', expiry: DateTime.utc(2030));
    http.cookie = cookie(value: 'b', expiry: DateTime.utc(2030), authority: 'other');
    http.cookie = null;
    http.close();
    expect(await notifications, 5);
    expect(await http.cookieChanges.isEmpty, isTrue);
  });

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
