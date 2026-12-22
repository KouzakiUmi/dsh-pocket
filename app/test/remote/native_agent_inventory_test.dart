import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/remote/agent_instruction_file_page.dart';
import 'package:dsh_app/ui/remote/agent_inventory_pages.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

const _list = AgentInventory(
  mcpServers: [
    (name: 'alpha', status: 'connected', toolCount: 4, scope: 'project'),
    (name: 'beta', status: 'disabled', toolCount: null, scope: null),
  ],
  skills: [(name: 'Build', description: 'Compile', scope: null)],
  subagents: [(name: 'Build', description: 'Review')],
  instructionFiles: [
    (path: '/root/AGENTS.md', exists: true, scope: 'user'),
    (path: '/private/project/AGENTS.md', exists: false, scope: 'project'),
  ],
);

class _Chat extends AgentChatController {
  final calls = <String>[];
  int reads = 0;
  Object? failure;
  Completer<AgentInventory>? pending;
  bool canToggle = true;
  int visit = 0;
  @override
  AgentChatView build() => AgentChatView(
    backendId: 'codex',
    conversation: visit,
    session: const AgentLiveSession(
      key: 'codex/secret',
      sessionId: 'secret',
      backendId: 'codex',
      cwd: '/work',
      status: 'idle',
    ),
    capabilities: AgentSessionCapabilities(mcpReconnect: true, mcpToggle: canToggle),
  );

  void replace() {
    visit++;
    state = build();
  }

  void revokeToggle() {
    canToggle = false;
    state = build();
  }

  @override
  Future<AgentInventory?> inventory() async {
    reads++;
    if (failure case final error?) throw error;
    return pending?.future ?? Future.value(_list);
  }

  @override
  Future<void> reconnectMcp(String server) async => calls.add('reconnect $server');
  @override
  Future<void> setMcpEnabled(String server, {required bool enabled}) async => calls.add('$server $enabled');
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);
  late _Chat chat;
  late NativePageViews views;

  Future<ProviderContainer> open(
    WidgetTester tester,
    AgentInventoryPart part, {
    Object? failure,
    bool failView = false,
    String os = 'android',
  }) async {
    views = NativePageViews(tester)..failSettings = failView;
    chat = _Chat()..failure = failure;
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        AgentInventoryPage(backendId: 'codex', part: part),
        overrides: [
          operatingSystemProvider.overrideWithValue(os),
          activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
          agentBackendsProvider.overrideWith((ref) async => null),
          agentChatProvider.overrideWith(() => chat),
        ],
      ),
    );
    await tester.pumpAndSettle();
    return ProviderScope.containerOf(tester.element(find.byType(AgentInventoryPage)));
  }

  testWidgets('MCP actions use live capabilities, preserve status and refresh after completion', (tester) async {
    await open(tester, AgentInventoryPart.mcp);
    expect(views.settings.toString(), isNot(contains('codex/secret')));
    expect(views.settingsRows.first['detail'], contains(zh.agentMcpTools(4)));
    expect(views.settingsRows.first['detail'], contains(zh.agentScopeProject));
    await views.settingsTap('server-0');
    expect(views.actionRows().map((r) => r['label']), [zh.agentMcpReconnect, zh.agentMcpDisable]);
    await views.actionPick(zh.agentMcpReconnect);
    expect(chat.calls, ['reconnect alpha']);
    expect(chat.reads, 2);
    await views.settingsTap('server-1');
    expect(views.actionRows().single['label'], zh.agentMcpEnable);
    await views.actionPick(zh.agentMcpEnable);
    expect(chat.calls, ['reconnect alpha', 'beta true']);
  });

  testWidgets('a covered menu cannot act on a replacement conversation with the same key or revoked permission', (
    tester,
  ) async {
    await open(tester, AgentInventoryPart.mcp);
    final epoch = views.settings!['viewEpoch'] as int;
    await views.settingsTap('server-0');
    chat.replace();
    await tester.pumpAndSettle();
    expect(chat.reads, 2);
    await views.actionPick(zh.agentMcpDisable);
    expect(chat.calls, isEmpty);
    await views.settingsTap('server-0', epoch: epoch);
    expect(find.byType(AndroidView), findsOneWidget);
    await views.settingsTap('server-0');
    chat.revokeToggle();
    await tester.pumpAndSettle();
    await views.actionPick(zh.agentMcpDisable);
    expect(chat.calls, isEmpty);
    expect(views.settingsRows.last['enabled'], isFalse);
  });

  testWidgets('an old inventory response cannot fill the list after a host switch', (tester) async {
    final container = await open(tester, AgentInventoryPart.mcp);
    final pending = chat.pending = Completer<AgentInventory>();
    chat.replace();
    await tester.pumpAndSettle();
    expect(views.settingsRows.single['title'], zh.stateLoading);
    container.read(activeHostProvider.notifier).select(const HostRef.ssh('another'));
    await tester.pumpAndSettle();
    pending.complete(_list);
    await tester.pumpAndSettle();
    expect(views.settingsRows.single['title'], zh.agentInventoryLater);
  });

  testWidgets('host read failures can retry and same-name skills and subagents are separate', (tester) async {
    await open(tester, AgentInventoryPart.skills, failure: const DshRemoteException('offline', 'failed'));
    expect(views.settingsRows.single['id'], 'retry');
    chat.failure = null;
    await views.settingsTap('retry');
    expect(views.settingsRows.map((r) => r['detail']), ['Compile', 'Review']);
    expect(views.settingsGroups.map((g) => g['title']), [zh.agentContextSkills, zh.hubTabSubagents]);
  });

  testWidgets('native retry retains instruction file identity and new file paths stay in Dart', (tester) async {
    await open(tester, AgentInventoryPart.instructions, failView: true);
    expect(find.text('AGENTS.md'), findsNothing);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await tester.pumpAndSettle();
    expect(views.settingsRows.map((r) => r['title']), ['AGENTS.md', 'AGENTS.md']);
    expect(views.settings.toString(), isNot(contains('/private/project')));
    await views.settingsTap('file-1');
    final page = tester.widget<AgentInstructionFilePage>(find.byType(AgentInstructionFilePage));
    expect(page.path, '/private/project/AGENTS.md');
    expect(page.exists, isFalse);
  });

  testWidgets('older hosts explain required upgrade', (tester) async {
    await open(
      tester,
      AgentInventoryPart.mcp,
      failure: const DshRemoteException('agent-backends/unknown-op', 'unknown'),
    );
    expect(views.settingsRows.single['title'], zh.agentInventoryUpdateHost);
  });

  testWidgets('iOS keeps its own inventory rows', (tester) async {
    await open(tester, AgentInventoryPart.mcp, os: 'ios');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('alpha'), findsOneWidget);
  });
}
