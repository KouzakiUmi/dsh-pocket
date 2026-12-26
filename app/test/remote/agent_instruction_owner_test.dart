import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/remote/agent_instruction_file_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

class _Chat extends AgentChatController {
  _Chat();

  String session = 's1';
  int conversation = 1;
  String loadText = 'original';
  Completer<String>? loadGate;
  Completer<void>? saveGate;
  final loads = <String>[];
  final saves = <(String, String, String)>[];

  AgentChatView _view() => AgentChatView(
    backendId: 'acp:pi',
    conversation: conversation,
    session: AgentLiveSession(
      key: 'acp:pi/$session',
      backendId: 'acp:pi',
      sessionId: session,
      cwd: '/work',
      status: 'idle',
    ),
  );

  @override
  AgentChatView build() => _view();

  void open(String id) {
    session = id;
    conversation++;
    state = _view();
  }

  @override
  Future<String> instructionFile(String path) {
    loads.add('$session:$path');
    return loadGate?.future ?? Future.value(loadText);
  }

  @override
  Future<void> saveInstructionFile(String path, String text) {
    saves.add((session, path, text));
    return saveGate?.future ?? Future.value();
  }
}

class _Hosts extends ActiveHostController {
  _Hosts(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

HostConnection _connection(int port, {HostKind kind = HostKind.local}) => HostConnection(
  client: DshClient(DshConnection(Uri.parse('http://127.0.0.1:$port'))),
  isLocal: kind == HostKind.local,
  kind: kind,
  hostId: kind == HostKind.local ? null : 'host-$port',
);

Future<void> _pump(
  WidgetTester tester, {
  required _Chat chat,
  required _Hosts hosts,
  required StateProvider<AsyncValue<HostConnection?>> connection,
}) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Builder(
        builder: (context) => Scaffold(
          body: Center(
            child: TextButton(
              onPressed: () => Navigator.of(context).push<void>(
                MaterialPageRoute<void>(
                  builder: (_) =>
                      const AgentInstructionFilePage(backendId: 'acp:pi', path: '/work/AGENTS.md', exists: true),
                ),
              ),
              child: const Text('open'),
            ),
          ),
        ),
      ),
      overrides: [
        operatingSystemProvider.overrideWithValue('ios'),
        activeHostProvider.overrideWith(() => hosts),
        activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
        agentChatProvider.overrideWith(() => chat),
        agentInventoryProvider.overrideWith((ref, id) async => null),
      ],
    ),
  );
  await pumpFrames(tester, 8);
  await tester.tap(find.text('open'));
  await pumpFrames(tester, 8);
  expect(find.byType(AgentInstructionFilePage), findsOneWidget);
}

void main() {
  setUpAll(loadTestFonts);
  final zh = lookupL10n(AppLocale.zhCN);

  test('instructionFileName keeps the original path extraction contract', () {
    expect(instructionFileName('/work/AGENTS.md'), 'AGENTS.md');
    expect(instructionFileName(r'C:\work\CLAUDE.md'), 'CLAUDE.md');
    expect(instructionFileName('AGENTS.md'), 'AGENTS.md');
    expect(instructionFileName('/'), '/');
  });

  testWidgets('switching host retires the editor without writing old text to the new host', (tester) async {
    final chat = _Chat();
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => AsyncData(_connection(1)));
    await _pump(tester, chat: chat, hosts: hosts, connection: connection);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('AGENTS.md'), findsWidgets);
    expect(find.byType(TextField), findsOneWidget);
    expect(find.widgetWithText(FilledButton, zh.commonSave), findsOneWidget);
    expect(chat.loads, ['s1:/work/AGENTS.md']);
    await tester.enterText(find.byType(TextField), 'old session text');

    hosts.switchTo(const HostRef.relay('other'));
    ProviderScope.containerOf(tester.element(find.byType(AgentInstructionFilePage)))
        .read(connection.notifier)
        .state = AsyncData(
      _connection(2, kind: HostKind.relay),
    );
    await pumpFrames(tester, 8);
    expect(find.byType(AgentInstructionFilePage), findsOneWidget);
    final save = tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave));
    expect(save.onPressed, isNull);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester, 4);
    expect(chat.saves, isEmpty);

    // Switching back does not revive the retired editor.
    hosts.switchTo(HostRef.local);
    ProviderScope.containerOf(tester.element(find.byType(AgentInstructionFilePage)))
        .read(connection.notifier)
        .state = AsyncData(
      _connection(1),
    );
    await pumpFrames(tester, 8);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave)).onPressed, isNull);
  });

  testWidgets('switching session never writes the old text into the new session', (tester) async {
    final chat = _Chat();
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => AsyncData(_connection(1)));
    await _pump(tester, chat: chat, hosts: hosts, connection: connection);
    await tester.enterText(find.byType(TextField), 'old session text');

    chat.open('s2');
    await pumpFrames(tester, 8);
    expect(find.byType(AgentInstructionFilePage), findsOneWidget);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave)).onPressed, isNull);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester, 4);
    expect(chat.saves, isEmpty);
  });

  testWidgets('a late load after a session switch does not display the old file', (tester) async {
    final chat = _Chat()..loadGate = Completer<String>();
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => AsyncData(_connection(1)));
    await _pump(tester, chat: chat, hosts: hosts, connection: connection);
    expect(find.byType(TextField), findsNothing);

    chat.open('s2');
    await pumpFrames(tester, 4);
    chat.loadGate!.complete('old file contents');
    await pumpFrames(tester, 8);
    expect(find.text('old file contents'), findsNothing);
    expect(find.byType(AgentInstructionFilePage), findsOneWidget);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave)).onPressed, isNull);
  });

  testWidgets('a save that completes after another page is pushed does not pop that page', (tester) async {
    final chat = _Chat()..saveGate = Completer<void>();
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => AsyncData(_connection(1)));
    await _pump(tester, chat: chat, hosts: hosts, connection: connection);
    await tester.enterText(find.byType(TextField), 'saved text');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester, 2);
    expect(chat.saves.single.$3, 'saved text');

    final page = tester.element(find.byType(AgentInstructionFilePage));
    final navigator = Navigator.of(page);
    unawaited(
      navigator.push<void>(
        MaterialPageRoute<void>(
          builder: (_) => const Scaffold(body: Center(child: Text('cover page'))),
        ),
      ),
    );
    await pumpFrames(tester, 8);
    expect(find.text('cover page'), findsOneWidget);

    chat.saveGate!.complete();
    await pumpFrames(tester, 8);
    expect(find.text('cover page'), findsOneWidget, reason: 'the late save must not pop a newer route');

    navigator.pop();
    await pumpFrames(tester, 8);
    expect(find.byType(AgentInstructionFilePage), findsOneWidget);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, zh.commonSave)).onPressed, isNotNull);
  });

  testWidgets('a save still pops only its own page when it remains current and owned', (tester) async {
    final chat = _Chat();
    final hosts = _Hosts(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => AsyncData(_connection(1)));
    await _pump(tester, chat: chat, hosts: hosts, connection: connection);
    await tester.enterText(find.byType(TextField), 'saved text');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await pumpFrames(tester, 8);
    expect(chat.saves.single.$3, 'saved text');
    expect(find.byType(AgentInstructionFilePage), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });
}
