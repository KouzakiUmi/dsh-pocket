import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/remote/agent_inventory_pages.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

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
  _Chat({this.backendId = 'codex'});

  final String backendId;
  final calls = <String>[];
  int reads = 0;
  Object? failure;
  AgentInventory? result;
  Completer<AgentInventory>? pending;
  bool canToggle = true;
  int visit = 0;
  @override
  AgentChatView build() => AgentChatView(
    backendId: backendId,
    conversation: visit,
    session: AgentLiveSession(
      key: '$backendId/secret',
      sessionId: 'secret',
      backendId: backendId,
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
    return pending?.future ?? Future.value(result ?? _list);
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

  Future<ProviderContainer> open(
    WidgetTester tester,
    AgentInventoryPart part, {
    String backendId = 'codex',
    AgentInventory? result,
    Object? failure,
    String os = 'ios',
  }) async {
    chat = _Chat(backendId: backendId)
      ..failure = failure
      ..result = result;
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        AgentInventoryPage(backendId: backendId, part: part),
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

  testWidgets('iOS keeps its own inventory rows', (tester) async {
    await open(tester, AgentInventoryPart.mcp, os: 'ios');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('alpha'), findsOneWidget);
  });

  testWidgets('generic ACP MCP on Flutter pages maps legacy pending to unreported status', (tester) async {
    await open(
      tester,
      AgentInventoryPart.mcp,
      backendId: 'acp:perch',
      os: 'ios',
      result: const AgentInventory(mcpServers: [(name: 'legacy', status: 'pending', toolCount: null, scope: null)]),
    );
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(zh.agentInventoryMcpClientOnly), findsWidgets);
    expect(find.text(zh.agentInventoryMcpStatusUnreported), findsOneWidget);
    expect(find.text(zh.agentMcpPending), findsNothing);
  });

  for (final part in [AgentInventoryPart.skills, AgentInventoryPart.instructions]) {
    testWidgets('generic ACP ${part.name} says CLI-managed instead of fake none', (tester) async {
      await open(tester, part, backendId: 'acp:devin', os: 'ios', result: const AgentInventory());
      expect(find.text(zh.agentInventoryCliManaged), findsWidgets);
      expect(find.text(zh.agentInventoryNoSkills), findsNothing);
      expect(find.text(zh.agentInventoryNoInstructions), findsNothing);
    });
  }

  testWidgets('generic ACP card omits fake 0/None counts while native agent cards keep theirs', (tester) async {
    Future<void> pumpCard(String id) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(body: AgentInventoryCard(backendId: id)),
          overrides: [
            agentBackendsProvider.overrideWith((ref) async => null),
            agentChatProvider.overrideWith(_Chat.new),
            agentInventoryProvider.overrideWith((ref, id) async => const AgentInventory()),
          ],
        ),
      );
      await tester.pumpAndSettle();
    }

    await pumpCard('acp:kiro');
    expect(find.text(zh.agentInventoryCliManaged), findsNWidgets(2));
    expect(find.text(zh.agentInventoryMcpClientOnly), findsOneWidget);
    expect(find.text(zh.agentInventoryNone), findsNothing);
    expect(find.text('0'), findsNothing);

    await tester.pumpWidget(const SizedBox.shrink());
    await pumpCard('codex');
    expect(find.text(zh.agentInventoryNone), findsNWidgets(3));
  });
}
