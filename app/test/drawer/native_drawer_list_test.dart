import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  test('the Android home shell displays sessions and opens the selected conversation', () {
    const packagePath = 'io/github/kouzakiumi/dsh_pocket';
    final shell = File('../native/feature-shell/src/main/kotlin/$packagePath/shell/NativeConversations.kt')
        .readAsStringSync();
    expect(shell, contains('ChatHomeShell('));
    expect(shell, contains('model.open(id)'));
    final drawer = File('../native/feature-chat/src/main/kotlin/$packagePath/chat/ChatHomeShell.kt').readAsStringSync();
    expect(drawer, contains('onOpenSession(session.sessionId)'));
  });
}
