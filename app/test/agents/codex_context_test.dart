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

  testWidgets('codex settings reads and toggles host codexExtendedContext via channel.settings', (tester) async {
    bool? hostValue = false;
    final sentWrites = <bool?>[];

    await openSettings(
      tester,
      backendId: 'codex',
      onRequest: (request) {
        if (request['op'] == 'settings') {
          if (request.containsKey('codexExtendedContext')) {
            final next = request['codexExtendedContext'] as bool?;
            sentWrites.add(next);
            hostValue = next;
          }
          return {
            'ok': true,
            'result': {'idleMinutes': 10, 'maxLive': 2, 'codexExtendedContext': ?hostValue},
          };
        }
        return {
          'ok': false,
          'error': {'code': 'unsupported', 'message': 'unexpected op ${request['op']}'},
        };
      },
    );

    final switchFinder = find.byKey(const ValueKey('codex-extended-context'));
    await tester.ensureVisible(switchFinder);
    await pumpFrames(tester);

    expect(switchFinder, findsOneWidget);
    expect(tester.widget<Switch>(switchFinder).value, isFalse);
    expect(find.textContaining('GPT-6.3 400K'), findsOneWidget);
    expect(find.textContaining('500K'), findsOneWidget);
    expect(find.textContaining('872K'), findsOneWidget);
    expect(find.textContaining('新开或重新启动会话生效'), findsOneWidget);

    await tester.tap(switchFinder);
    await pumpFrames(tester);

    expect(sentWrites, [true]);
    expect(tester.widget<Switch>(switchFinder).value, isTrue);
  });

  testWidgets('codex settings hides extended context switch when host returns null (legacy host)', (tester) async {
    await openSettings(
      tester,
      backendId: 'codex',
      onRequest: (request) => {
        'ok': true,
        'result': {'idleMinutes': 10, 'maxLive': 2},
      },
    );

    expect(find.text('版本'), findsOneWidget);
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('codex-extended-context')), findsNothing);
  });

  testWidgets('non-codex backend does not show codex extended context switch', (tester) async {
    await openSettings(
      tester,
      backendId: 'claude',
      onRequest: (request) => {
        'ok': true,
        'result': {'idleMinutes': 10, 'maxLive': 2, 'codexExtendedContext': true},
      },
    );

    expect(find.text('版本'), findsOneWidget);
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('codex-extended-context')), findsNothing);
  });

  testWidgets('failed codex extended context write reverts switch and surfaces notice', (tester) async {
    await openSettings(
      tester,
      backendId: 'codex',
      onRequest: (request) {
        if (request['op'] == 'settings' && request.containsKey('codexExtendedContext')) {
          return {
            'ok': false,
            'error': {'code': 'unavailable', 'message': 'write rejected'},
          };
        }
        return {
          'ok': true,
          'result': {'idleMinutes': 10, 'maxLive': 2, 'codexExtendedContext': false},
        };
      },
    );

    final switchFinder = find.byKey(const ValueKey('codex-extended-context'));
    await tester.ensureVisible(switchFinder);
    await pumpFrames(tester);

    await tester.tap(switchFinder);
    await pumpFrames(tester);

    expect(tester.widget<Switch>(switchFinder).value, isFalse);
    expect(find.textContaining('write rejected'), findsOneWidget);
  });
}
