import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

void main() {
  test('a missing Android workspace uses the guest folder only while the caller still owns creation', () async {
    final host = FakeWorkspaceHost();
    final client = DshClient.withCarrier(host);
    addTearDown(client.close);
    var retireAfterFirstRequest = false;
    Future<SessionCreated> create() => createSessionInWorkspace(
      client,
      'removed',
      cwd: localWorkspaceDir,
      checkCurrent: () {
        if (retireAfterFirstRequest && host.argsOf('session/create').isNotEmpty) {
          throw const DshClosedException();
        }
      },
    );

    await create();
    expect(host.argsOf('session/create'), [
      {'request': {'workspaceId': 'removed'}},
      {'request': {'cwd': '/root/workspace'}},
    ]);

    host.calls.clear();
    retireAfterFirstRequest = true;
    await expectLater(create(), throwsA(isA<DshClosedException>()));
    expect(host.argsOf('session/create'), [
      {'request': {'workspaceId': 'removed'}},
    ]);
  });
}
