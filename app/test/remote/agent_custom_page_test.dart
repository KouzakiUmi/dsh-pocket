import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/remote/agent_custom_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

class _Host extends DshConnection {
  _Host(this.answer) : super(Uri.parse('http://127.0.0.1:9'));

  final FutureOr<Map<String, Object?>> Function(Map request) answer;

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async =>
      _Socket(StreamController<dynamic>(), answer);
}

class _Socket extends StreamView<dynamic> implements WebSocket {
  _Socket(this.out, this.answer) : super(out.stream);
  final StreamController<dynamic> out;
  final FutureOr<Map<String, Object?>> Function(Map request) answer;

  @override
  void add(dynamic data) {
    final request = jsonDecode(data as String) as Map;
    Future.sync(() => answer(request)).then(
      (result) {
        if (!out.isClosed) out.add(jsonEncode({'id': request['id'], 'ok': true, 'result': result}));
      },
      onError: (Object error) {
        if (!out.isClosed) {
          out.add(
            jsonEncode({
              'id': request['id'],
              'ok': false,
              'error': {'code': 'failed', 'message': '$error'},
            }),
          );
        }
      },
    );
  }

  @override
  Future<void> close([int? code, String? reason]) async => unawaited(out.close());

  @override
  Duration? pingInterval;

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _Hosts extends ActiveHostController {
  _Hosts(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

Map<String, Object?> _agent(String id, String label, String command, List<String> args) => {
  'id': id,
  'label': label,
  'command': command,
  'args': args,
};

Future<void> _pump(
  WidgetTester tester, {
  required _Hosts hosts,
  required StateProvider<AsyncValue<HostConnection?>> connection,
  String os = 'ios',
}) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      const AgentCustomAgentsPage(),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => hosts),
        activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
      ],
    ),
  );
  await pumpFrames(tester, 8);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() {
    SharedPreferences.setMockInitialValues({});
  });

  testWidgets('custom agents are listed on iOS', (tester) async {
    final host = _Host(
      (request) async => {
        'agents': [
          _agent('acp:custom-a', 'Private Agent', 'agent', ['acp']),
        ],
      },
    );
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host), isLocal: true)),
    );
    await _pump(tester, hosts: hosts, connection: connection, os: 'ios');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('Private Agent'), findsOneWidget);
  });
}
