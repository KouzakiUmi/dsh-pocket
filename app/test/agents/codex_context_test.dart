import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_app/ui/remote/agent_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

class _Host extends DshConnection {
  _Host(this.onRequest) : super(Uri.parse('http://127.0.0.1:9'));

  final FutureOr<Map<String, Object?>> Function(Map<String, Object?> request) onRequest;

  @override
  Future<WebSocket> connectWebSocket(String path, {Duration? timeout}) async =>
      _Socket(StreamController<dynamic>(), onRequest);
}

class _Socket extends StreamView<dynamic> implements WebSocket {
  _Socket(this.out, this.onRequest) : super(out.stream);

  final StreamController<dynamic> out;
  final FutureOr<Map<String, Object?>> Function(Map<String, Object?> request) onRequest;

  @override
  void add(dynamic data) {
    final raw = jsonDecode(data as String) as Map;
    final request = raw.map((key, value) => MapEntry(key.toString(), value));
    unawaited(
      Future.sync(() => onRequest(request)).then((response) {
        if (!out.isClosed) out.add(jsonEncode({'id': request['id'], ...response}));
      }),
    );
  }

  @override
  Future<void> close([int? code, String? reason]) async => unawaited(out.close());

  @override
  Duration? pingInterval;

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  Future<void> openSettings(
    WidgetTester tester, {
    required String backendId,
    required FutureOr<Map<String, Object?>> Function(Map<String, Object?> request) onRequest,
  }) async {
    usePhoneView(tester);
    tester.view.physicalSize = const Size(780, 4800);
    final host = HostConnection(client: DshClient(_Host(onRequest)), isLocal: true);
    await tester.pumpWidget(
      testApp(
        AgentSettingsPage(backendId: backendId),
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(host)),
          agentBackendsProvider.overrideWith((ref) async {
            return AgentBackendsSnapshot.fromJson({
              'backends': [
                {
                  'id': backendId,
                  'kind': 'native',
                  'label': backendId == 'codex' ? 'Codex' : 'Claude Agent',
                  'installed': true,
                  'auth': 'ok',
                  'version': '1.0.0',
                },
              ],
            });
          }),
          agentInventoryProvider.overrideWith((ref, id) async => null),
          agentChatControlsProvider.overrideWithValue((view: AgentChatView(backendId: backendId), unknown: true)),
          agentNewChatCwdProvider.overrideWithValue('/project'),
          selectedWorkspaceProvider.overrideWithValue(null),
          settingsProvider.overrideWith(TestSettings.new),
          agentApiKeysProvider.overrideWith((ref, id) async => null),
          modelChannelsProvider.overrideWith((ref) async => null),
        ],
      ),
    );
    await pumpFrames(tester);
  }

  for (final legacyValue in <bool?>[null, false, true]) {
    testWidgets('Codex follows the upstream window even with legacy setting $legacyValue', (tester) async {
      final writes = <Map<String, Object?>>[];
      await openSettings(
        tester,
        backendId: 'codex',
        onRequest: (request) {
          if (request.containsKey('codexExtendedContext')) writes.add(request);
          return {
            'ok': true,
            'result': {'idleMinutes': 10, 'maxLive': 2, 'codexExtendedContext': ?legacyValue},
          };
        },
      );
      await pumpFrames(tester);
      expect(find.text('版本'), findsOneWidget);
      expect(find.byKey(const ValueKey('codex-extended-context')), findsNothing);
      expect(find.textContaining('872K'), findsNothing);
      expect(writes, isEmpty);
    });
  }
}
