import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/remote/agent_custom_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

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

Future<NativePageViews> _pump(
  WidgetTester tester, {
  required _Hosts hosts,
  required StateProvider<AsyncValue<HostConnection?>> connection,
  String os = 'android',
  bool failSettings = false,
}) async {
  usePhoneView(tester);
  final views = NativePageViews(tester)..failSettings = failSettings;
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
  return views;
}

void main() {
  setUpAll(loadTestFonts);
  final zh = lookupL10n(AppLocale.zhCN);
  late String? copied;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    copied = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
      SystemChannels.platform,
      (call) async {
        if (call.method == 'Clipboard.setData') copied = (call.arguments as Map)['text'] as String;
        return null;
      },
    );
  });

  testWidgets('Android list keeps labels only and copy uses the full command in Dart', (tester) async {
    final agents = [
      _agent('acp:custom-a', 'Private Agent', '/opt/private/agent', ['--acp', '--token', 'top-secret']),
      _agent('acp:custom-b', 'Second', 'second', ['acp']),
    ];
    final host = _Host((request) async => request['op'] == 'custom-agents' ? {'agents': agents} : {});
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host), isLocal: true)),
    );
    final views = await _pump(tester, hosts: hosts, connection: connection);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(views.settings!['title'], zh.agentCustomTitle);
    expect(views.settingsRows.map((row) => row['title']), ['Private Agent', 'Second', zh.agentCustomAdd]);
    expect(views.settingsRows.first['detail'], isNull);
    expect(views.settings.toString(), isNot(contains('/opt/private/agent')));
    expect(views.settings.toString(), isNot(contains('top-secret')));
    expect(views.settings.toString(), isNot(contains('--token')));

    await views.settingsTap('agent-0');
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(views.action!['title'], 'Private Agent');
    expect(views.actionRows().map((row) => row['label']), [zh.agentCustomCopyCommand, zh.commonDelete]);
    expect(views.action.toString(), isNot(contains('/opt/private/agent')));
    expect(views.action.toString(), isNot(contains('top-secret')));

    await views.actionPick(zh.agentCustomCopyCommand);
    expect(copied, '/opt/private/agent --acp --token top-secret');
    expect(find.byType(NativeActionPanel), findsNothing);
  });

  testWidgets('delete confirms, removes by id, and refreshes the native list', (tester) async {
    final agents = [
      _agent('acp:custom-a', 'Private Agent', '/opt/private/agent', ['--acp', '--token', 'top-secret']),
    ];
    final removed = <String>[];
    final host = _Host((request) async {
      if (request['op'] == 'custom-agents') return {'agents': agents};
      if (request['op'] == 'custom-agent-remove') {
        removed.add(request['backend'] as String);
        agents.removeWhere((agent) => agent['id'] == request['backend']);
        return {};
      }
      return {};
    });
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host), isLocal: true)),
    );
    final views = await _pump(tester, hosts: hosts, connection: connection);

    await views.settingsTap('agent-0');
    await views.actionPick(zh.commonDelete);
    expect(find.text(zh.agentCustomRemoveTitle('Private Agent')), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await pumpFrames(tester, 8);
    expect(removed, ['acp:custom-a']);
    expect(views.settingsRows.map((row) => row['title']), [zh.agentCustomEmpty, zh.agentCustomAdd]);
    expect(views.settings.toString(), isNot(contains('top-secret')));
  });

  testWidgets('host switch while the native menu is open prevents stale copy and delete', (tester) async {
    final host1 = _Host(
      (request) async => request['op'] == 'custom-agents'
          ? {
              'agents': [
                _agent('acp:custom-a', 'Same', 'agent-one', ['--acp']),
              ],
            }
          : {},
    );
    final host2 = _Host(
      (request) async => request['op'] == 'custom-agents'
          ? {
              'agents': [
                _agent('acp:custom-b', 'Same', 'agent-two', ['--acp']),
              ],
            }
          : {},
    );
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host1), isLocal: true)),
    );
    final views = await _pump(tester, hosts: hosts, connection: connection);
    await views.settingsTap('agent-0');
    expect(views.actionRows().map((row) => row['label']), [zh.agentCustomCopyCommand, zh.commonDelete]);

    hosts.switchTo(const HostRef.relay('other'));
    ProviderScope.containerOf(tester.element(find.byType(AgentCustomAgentsPage)))
        .read(connection.notifier)
        .state = AsyncData(
      HostConnection(client: DshClient(host2), isLocal: false, kind: HostKind.relay, hostId: 'other'),
    );
    await pumpFrames(tester, 8);
    expect(views.actionRows().every((row) => row['enabled'] == false), isTrue);
    await views.actionPick(zh.agentCustomCopyCommand);
    await views.actionPick(zh.commonDelete);
    expect(copied, isNull);
    expect(find.text(zh.agentCustomRemoveTitle('Same')), findsNothing);
  });

  testWidgets('failed list load retries natively and a failed platform view retries', (tester) async {
    var reads = 0;
    final host = _Host((request) async {
      if (request['op'] != 'custom-agents') return {};
      if (++reads == 1) throw StateError('offline');
      return {
        'agents': [
          _agent('acp:custom-a', 'Recovered', 'agent', ['acp']),
        ],
      };
    });
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host), isLocal: true)),
    );
    final views = await _pump(tester, hosts: hosts, connection: connection);
    expect(views.settingsRow('retry')['title'], zh.commonRetry);
    await views.settingsTap('retry');
    expect(reads, 2);
    expect(views.settingsRow('agent-0')['title'], 'Recovered');

    await tester.pumpWidget(const SizedBox.shrink());
    await pumpFrames(tester);
    final failed = await _pump(tester, hosts: _Hosts(HostRef.local), connection: connection, failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    failed.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await pumpFrames(tester, 8);
    expect(failed.settingsRow('agent-0')['title'], 'Recovered');
  });

  testWidgets('add keeps the Flutter preset form on Android and adds the executable and arguments', (tester) async {
    final agents = <Map<String, Object?>>[];
    final added = <Object?>[];
    final host = _Host((request) async {
      if (request['op'] == 'custom-agents') return {'agents': agents};
      if (request['op'] == 'custom-agent-add') {
        added.add(request['agent']);
        final agent = _agent('acp:custom-new', 'TRAE CLI', 'traecli', ['acp', 'serve']);
        agents.add(agent);
        return agent;
      }
      return {};
    });
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host), isLocal: true)),
    );
    final views = await _pump(tester, hosts: hosts, connection: connection);
    await views.settingsTap('add');
    await pumpFrames(tester, 8);
    expect(find.text(zh.agentCustomPresets), findsOneWidget);
    await tester.tap(find.text('TRAE CLI'));
    await tester.pump();
    expect(tester.widgetList<TextField>(find.byType(TextField)).map((field) => field.controller!.text), [
      'TRAE CLI',
      'traecli acp serve',
    ]);
    await tester.tap(find.text(zh.commonAdd));
    await pumpFrames(tester, 10);
    expect(added, [
      {
        'label': 'TRAE CLI',
        'command': 'traecli',
        'args': ['acp', 'serve'],
      },
    ]);
    expect(views.settingsRow('agent-0')['title'], 'TRAE CLI');
  });

  testWidgets('returning to the same host cannot authorize an earlier add or deletion', (tester) async {
    final writes = <String>[];
    final host = _Host((request) {
      if (request['op'] != 'custom-agents') writes.add(request['op'] as String);
      return {
        'agents': [
          _agent('acp:custom-a', 'Same', 'agent-one', ['--acp']),
        ],
      };
    });
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => AsyncData(HostConnection(client: DshClient(host), isLocal: true)),
    );
    final views = await _pump(tester, hosts: hosts, connection: connection);
    Future<void> roundTrip() async {
      hosts.switchTo(const HostRef.ssh('other'));
      await pumpFrames(tester, 8);
      hosts.switchTo(HostRef.local);
      await pumpFrames(tester, 8);
    }

    await views.settingsTap('agent-0');
    await views.actionPick(zh.commonDelete);
    await roundTrip();
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await tester.pumpAndSettle();
    expect(writes, isEmpty);
    await views.settingsTap('add');
    await tester.tap(find.text('TRAE CLI'));
    await tester.pump();
    await roundTrip();
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonAdd)).onPressed, isNull);
    expect(writes, isEmpty);
  });

  testWidgets('non-Android keeps the Flutter list', (tester) async {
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
