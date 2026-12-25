import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/native_session_provider.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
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

  test('bindings stay stable for one host, client and cookie and rotate on change', () {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final bindings = container.read(nativeSessionBindingsProvider);
    final httpA = DshConnection(Uri.parse('http://127.0.0.1:1234'));
    final httpB = DshConnection(Uri.parse('http://127.0.0.1:1234'));
    addTearDown(httpA.close);
    addTearDown(httpB.close);
    final clientA = DshClient(httpA);
    final clientB = DshClient(httpB);
    addTearDown(clientA.close);
    addTearDown(clientB.close);

    final first = bindings.of(HostRef.local, clientA, cookie: 'session=one');
    expect(bindings.of(HostRef.local, clientA, cookie: 'session=one'), first);
    expect(bindings.of(const HostRef.ssh('other'), clientA, cookie: 'session=one'), isNot(first));
    expect(bindings.of(HostRef.local, clientB, cookie: 'session=one'), isNot(first));
    expect(bindings.of(HostRef.local, clientA, cookie: 'session=two'), isNot(first));
  });
}
