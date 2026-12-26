// Android instruction editor mirror: Dart retains the complete text, owner,
// load/save RPCs, dialogs, discard guard and stale host/connection/route fences.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/remote/agent_instruction_file_page.dart';
import 'package:dsh_app/ui/remote/native_agent_instruction_file_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

class _Chat extends AgentChatController {
  _Chat();

  String session = 's1';
  int conversation = 1;
  String loadText = 'original';
  Object? loadFailure;
  Object? saveFailure;
  Completer<String>? loadGate;
  Completer<void>? saveGate;
  final loads = <String>[];
  final saves = <(String, String, String)>[];
  int inventories = 0;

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
  Future<String> instructionFile(String path) async {
    loads.add('$session:$path');
    if (loadFailure case final error?) throw error;
    return loadGate?.future ?? loadText;
  }

  @override
  Future<void> saveInstructionFile(String path, String text) async {
    saves.add((session, path, text));
    if (saveFailure case final error?) throw error;
    await saveGate?.future;
  }

  @override
  Future<AgentInventory?> inventory() async {
    inventories++;
    return const AgentInventory();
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

class _Launcher extends ConsumerWidget {
  const _Launcher({required this.path, required this.exists});
  final String path;
  final bool exists;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final owner = ref.watch(agentInventoryOwnerProvider('acp:pi'));
    return Scaffold(
      body: Center(
        child: TextButton(
          key: const ValueKey('open-instruction'),
          onPressed: () => Navigator.of(
            context,
          ).push<void>(AgentInstructionFilePage.route(backendId: 'acp:pi', path: path, exists: exists, owner: owner!)),
          child: const Text('open'),
        ),
      ),
    );
  }
}

class _Rig {
  _Rig(this.views, this.container, this.hosts, this.connection);
  final NativePageViews views;
  final ProviderContainer container;
  final _Hosts hosts;
  final StateProvider<AsyncValue<HostConnection?>> connection;
}

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 1)));
  await tester.pump();
}

Future<_Rig> _pump(
  WidgetTester tester, {
  required _Chat chat,
  String path = '/work/AGENTS.md',
  bool exists = true,
  bool pushRoute = false,
  bool failSettings = false,
  String os = 'android',
  HostConnection? connectionOverride,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final hosts = _Hosts(HostRef.local);
  final connection = StateProvider<AsyncValue<HostConnection?>>(
    (ref) => AsyncData(connectionOverride ?? _connection(1)),
  );
  final views = NativePageViews(tester)..failSettings = failSettings;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      pushRoute
          ? _Launcher(path: path, exists: exists)
          : AgentInstructionFilePage(backendId: 'acp:pi', path: path, exists: exists),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => hosts),
        activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
        agentChatProvider.overrideWith(() => chat),
      ],
    ),
  );
  await _settle(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  if (pushRoute) {
    await tester.tap(find.byKey(const ValueKey('open-instruction')));
    await _settle(tester);
  }
  return _Rig(views, container, hosts, connection);
}

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage).first).data.actions);

Future<void> _edit(WidgetTester tester, NativePageViews views, String text) async {
  await views.settingsTap('agent-instruction-editor');
  await _settle(tester);
  expect(find.byType(TextField), findsOneWidget);
  final field = tester.widget<TextField>(find.byType(TextField));
  expect(field.minLines, 12);
  expect(field.maxLines, isNull);
  expect(field.keyboardType, TextInputType.multiline);
  expect(field.autocorrect, isFalse);
  expect(field.enableSuggestions, isFalse);
  await tester.enterText(find.byType(TextField), text);
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).commonSave));
  await _settle(tester);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  test('instructionFileName keeps the original path extraction contract', () {
    expect(instructionFileName('/work/AGENTS.md'), 'AGENTS.md');
    expect(instructionFileName(r'C:\work\CLAUDE.md'), 'CLAUDE.md');
    expect(instructionFileName('AGENTS.md'), 'AGENTS.md');
    expect(instructionFileName('/'), '/');
  });

  testWidgets('native title, path and new-file helper keep stable role ids', (tester) async {
    final chat = _Chat();
    final rig = await _pump(tester, chat: chat, path: r'C:\work\CLAUDE.md', exists: false);
    expect(find.byType(NativeAgentInstructionFilePage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(rig.views.settings!['title'], 'CLAUDE.md');
    expect(rig.views.settingsRow('agent-instruction-path')['title'], r'C:\work\CLAUDE.md');
    expect(rig.views.settingsRow('agent-instruction-path')['detail'], zh.agentInstructionNew);
    expect(rig.views.settingsRow('agent-instruction-editor')['detail'], zh.agentInstructionPlaceholder);
    expect(rig.views.settingsRows.map((row) => row['id']), [
      'agent-instruction-path',
      'agent-instruction-editor',
      'agent-instruction-save',
      'agent-instruction-cancel',
    ]);
    expect(rig.views.settingsRows.map((row) => row['id']), isNot(contains(r'C:\work')));
    expect(chat.loads, isEmpty);
  });

  testWidgets('loading becomes an editable multiline draft and save pops with exact RPC and inventory refresh', (
    tester,
  ) async {
    final chat = _Chat();
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    final subscription = rig.container.listen(agentInventoryProvider('acp:pi'), (_, _) {});
    addTearDown(subscription.close);
    await _settle(tester);
    final inventoriesBeforeSave = chat.inventories;
    expect(chat.loads, ['s1:/work/AGENTS.md']);
    await rig.views.settingsTap('agent-instruction-editor');
    await _settle(tester);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'original');
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    const body = '# Agent\nfirst line\nsecond line';
    await _edit(tester, rig.views, body);
    expect(rig.views.settings.toString(), isNot(contains(body)));
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester, 16);
    expect(chat.saves, [('s1', '/work/AGENTS.md', body)]);
    expect(chat.inventories, inventoriesBeforeSave + 1);
    expect(find.byType(NativeAgentInstructionFilePage), findsNothing);
    expect(find.byKey(const ValueKey('open-instruction')), findsOneWidget);
  });

  testWidgets('load failures retry in place and unsupported hosts keep the upgrade hint', (tester) async {
    final chat = _Chat()..loadFailure = const DshRemoteException('offline', 'failed');
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    expect(rig.views.settingsRow('agent-instruction-error')['title'], zh.agentInstructionLoadFailed);
    expect(rig.views.settingsRow('agent-instruction-retry')['title'], zh.commonRetry);
    chat.loadFailure = null;
    await rig.views.settingsTap('agent-instruction-retry');
    await _settle(tester);
    expect(chat.loads, ['s1:/work/AGENTS.md', 's1:/work/AGENTS.md']);
    expect(rig.views.settingsRow('agent-instruction-editor')['enabled'], isTrue);

    await tester.pumpWidget(const SizedBox.shrink());
    final unsupported = _Chat()..loadFailure = const DshRemoteException('agent-backends/unknown-op', 'old');
    final old = await _pump(tester, chat: unsupported);
    expect(old.views.settingsRow('agent-instruction-error')['title'], zh.agentInventoryUpdateHost);
    expect(old.views.settingsRow('agent-instruction-error')['detail'], zh.agentInventoryUpdateHostHint);
    expect(old.views.settingsRows.any((row) => row['id'] == 'agent-instruction-retry'), isFalse);
  });

  testWidgets('save failures restore editing and preserve both localized error mappings', (tester) async {
    final chat = _Chat()..saveFailure = const DshRemoteException('agent-backends/unknown-op', 'old');
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    await _edit(tester, rig.views, 'new body');
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester);
    expect(rig.views.settingsRow('agent-instruction-save-error')['detail'], zh.agentInventoryUpdateHostHint);
    expect(rig.views.settingsRow('agent-instruction-save')['enabled'], isTrue);
    expect(find.byType(NativeAgentInstructionFilePage), findsOneWidget);

    chat.saveFailure = const DshRemoteException('write-failed', 'rejected');
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester);
    expect(rig.views.settingsRow('agent-instruction-save-error')['detail'], zh.agentInstructionSaveFailed('rejected'));
    chat.saveFailure = null;
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester, 16);
    expect(chat.saves, hasLength(3));
    expect(find.byType(NativeAgentInstructionFilePage), findsNothing);
  });

  testWidgets('busy saves reject duplicate and retired row callbacks', (tester) async {
    final chat = _Chat()..saveGate = Completer<void>();
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    await _edit(tester, rig.views, 'new body');
    final oldActions = _actions(tester);
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester);
    expect(rig.views.settingsRow('agent-instruction-save')['enabled'], isFalse);
    expect(rig.views.settingsRow('agent-instruction-save')['title'], zh.agentApiKeySaving);
    await oldActions['agent-instruction-save']!(true);
    expect(chat.saves, hasLength(1));
    chat.saveGate!.complete();
    await _settle(tester, 16);
    expect(find.byType(NativeAgentInstructionFilePage), findsNothing);
  });

  testWidgets('a late load after an owner change cannot fill the replacement session', (tester) async {
    final chat = _Chat()..loadGate = Completer<String>();
    final rig = await _pump(tester, chat: chat);
    expect(rig.views.settingsRow('agent-instruction-loading')['title'], zh.stateLoading);
    chat.open('s2');
    await _settle(tester);
    chat.loadGate!.complete('old session body');
    await _settle(tester);
    expect(rig.views.settingsRows.single['id'], 'agent-instruction-error');
    expect(rig.views.settingsRows.single['title'], zh.voiceScribeHostChanged);
    expect(rig.views.settings.toString(), isNot(contains('old session body')));
    expect(rig.views.settingsRows.any((row) => row['id'] == 'agent-instruction-save'), isFalse);
  });

  testWidgets('unmounting retires a pending load and disposes its controller', (tester) async {
    final chat = _Chat()..loadGate = Completer<String>();
    await _pump(tester, chat: chat);
    await tester.pumpWidget(const SizedBox.shrink());
    chat.loadGate!.complete('late body');
    await _settle(tester);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a save error from a replaced session cannot appear on the new owner', (tester) async {
    final chat = _Chat()..saveGate = Completer<void>();
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    await _edit(tester, rig.views, 'old body');
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester);
    chat.open('s2');
    await _settle(tester);
    chat.saveGate!.completeError(StateError('old save failed'));
    await _settle(tester, 16);
    expect(rig.views.settingsRows.single['title'], zh.voiceScribeHostChanged);
    expect(rig.views.settings.toString(), isNot(contains('old save failed')));
  });

  testWidgets('A to B to A and an old connection retire captured editor and save callbacks', (tester) async {
    final chat = _Chat();
    final rig = await _pump(tester, chat: chat);
    final oldActions = _actions(tester);
    final original = rig.container.read(rig.connection);
    rig.hosts.switchTo(const HostRef.relay('other'));
    rig.container.read(rig.connection.notifier).state = AsyncData(_connection(2, kind: HostKind.relay));
    await _settle(tester);
    rig.hosts.switchTo(HostRef.local);
    rig.container.read(rig.connection.notifier).state = original;
    await _settle(tester);
    await oldActions['agent-instruction-editor']!(true);
    await oldActions['agent-instruction-save']!(true);
    await _settle(tester);
    expect(find.byType(TextField), findsNothing);
    expect(chat.saves, isEmpty);
    expect(rig.views.settingsRows.single['title'], zh.voiceScribeHostChanged);
  });

  testWidgets('an old connection save result neither pops nor invalidates the current inventory', (tester) async {
    final chat = _Chat()..saveGate = Completer<void>();
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    final subscription = rig.container.listen(agentInventoryProvider('acp:pi'), (_, _) {});
    addTearDown(subscription.close);
    await _settle(tester);
    await _edit(tester, rig.views, 'new body');
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester);
    final original = rig.container.read(rig.connection);
    rig.container.read(rig.connection.notifier).state = const AsyncData<HostConnection?>(null);
    await _settle(tester);
    rig.container.read(rig.connection.notifier).state = original;
    await _settle(tester);
    // Reconnecting created a new inventory owner and refreshed it once. The
    // retired save must not invalidate that replacement inventory again.
    final inventoriesAfterReconnect = chat.inventories;
    chat.saveGate!.complete();
    await _settle(tester, 16);
    expect(find.byType(NativeAgentInstructionFilePage), findsOneWidget);
    expect(chat.inventories, inventoriesAfterReconnect);
    expect(rig.views.settingsRows.single['title'], zh.voiceScribeHostChanged);
  });

  testWidgets('a covered save refreshes but never pops the newer route', (tester) async {
    final chat = _Chat()..saveGate = Completer<void>();
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    final subscription = rig.container.listen(agentInventoryProvider('acp:pi'), (_, _) {});
    addTearDown(subscription.close);
    await _settle(tester);
    final inventoriesBeforeSave = chat.inventories;
    await _edit(tester, rig.views, 'saved body');
    await rig.views.settingsTap('agent-instruction-save');
    await _settle(tester);
    final navigator = Navigator.of(tester.element(find.byType(NativeAgentInstructionFilePage)));
    unawaited(
      navigator.push<void>(
        MaterialPageRoute<void>(
          builder: (_) => const Scaffold(body: Center(child: Text('cover'))),
        ),
      ),
    );
    await _settle(tester);
    chat.saveGate!.complete();
    await _settle(tester, 16);
    expect(find.text('cover'), findsOneWidget);
    expect(chat.inventories, inventoriesBeforeSave + 1);
    navigator.pop();
    await _settle(tester, 16);
    expect(find.byType(NativeAgentInstructionFilePage), findsOneWidget);
    expect(rig.views.settingsRow('agent-instruction-save')['enabled'], isTrue);
  });

  testWidgets('an accepted dialog from a retired host cannot overwrite the current draft', (tester) async {
    final chat = _Chat();
    final rig = await _pump(tester, chat: chat);
    final originalConnection = rig.container.read(rig.connection);
    await rig.views.settingsTap('agent-instruction-editor');
    await _settle(tester);
    await tester.enterText(find.byType(TextField), 'retired dialog body');
    rig.hosts.switchTo(const HostRef.relay('other'));
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester, 16);
    expect(find.byType(TextField), findsNothing);
    rig.hosts.switchTo(HostRef.local);
    rig.container.read(rig.connection.notifier).state = originalConnection;
    await _settle(tester);
    expect(rig.views.settingsRows.single['title'], zh.voiceScribeHostChanged);
    expect(rig.views.settings.toString(), isNot(contains('retired dialog body')));
  });

  testWidgets('DiscardGuard asks before leaving a dirty native editor', (tester) async {
    final chat = _Chat();
    final rig = await _pump(tester, chat: chat, pushRoute: true);
    await _edit(tester, rig.views, 'dirty body');
    await rig.views.settingsBack();
    await _settle(tester);
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.text(zh.botsKeepEditing));
    await _settle(tester);
    expect(find.byType(NativeAgentInstructionFilePage), findsOneWidget);
    await rig.views.settingsBack();
    await _settle(tester);
    await tester.tap(find.text(zh.botsDiscard));
    await _settle(tester, 16);
    expect(find.byType(NativeAgentInstructionFilePage), findsNothing);
    expect(chat.saves, isEmpty);
  });

  testWidgets('native view failure retries in place or cancels to the previous page', (tester) async {
    final retry = await _pump(tester, chat: _Chat(), failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], 'AGENTS.md');

    await tester.pumpWidget(const SizedBox.shrink());
    final cancel = await _pump(tester, chat: _Chat(), failSettings: true, pushRoute: true);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 16);
    expect(find.byType(NativeAgentInstructionFilePage), findsNothing);
    expect(find.byKey(const ValueKey('open-instruction')), findsOneWidget);
  });

  testWidgets('non-Android keeps the original Flutter instruction page', (tester) async {
    await _pump(tester, chat: _Chat(), os: 'ios');
    expect(find.byType(NativeAgentInstructionFilePage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('AGENTS.md'), findsWidgets);
    expect(find.byType(TextField), findsOneWidget);
    expect(find.widgetWithText(FilledButton, zh.commonSave), findsOneWidget);
  });
}
