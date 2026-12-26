import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/commands_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_commands.dart';
import 'package:dsh_app/ui/chat/agent_chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/chat/slash_palette.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

class _Agent extends AgentChatController {
  final sent = <String>[];

  @override
  AgentChatView build() => AgentChatView(
    backendId: 'claude',
    session: const AgentLiveSession(
      key: 'claude/s1',
      backendId: 'claude',
      sessionId: 's1',
      cwd: '/work',
      status: 'idle',
    ),
    capabilities: const AgentSessionCapabilities(
      commands: [
        AgentCommand(name: 'run-test', description: 'Run the test'),
        AgentCommand(name: 'check-file', argumentHint: '<file>'),
      ],
    ),
  );

  @override
  Future<bool> send(String text, {bool steer = false, List<DraftAttachment> images = const []}) async {
    sent.add(text);
    return true;
  }
}

void main() {
  setUpAll(loadTestFonts);
  testWidgets('Agent commands preserve suffixes, show inert argument hints and run once', (tester) async {
    SharedPreferences.setMockInitialValues({});
    usePhoneView(tester);
    mockClipboard(tester);
    final agent = _Agent();
    final harness = ChatHarness(
      extra: [
        operatingSystemProvider.overrideWithValue('ios'),
        agentBackendsProvider.overrideWith((ref) async => null),
        agentChatProvider.overrideWith(() => agent),
      ],
    );
    await tester.pumpWidget(testApp(const AgentChatScreen(), overrides: harness.overrides));
    await pumpFrames(tester);
    final draft = tester.widget<Composer>(find.byType(Composer).first).controller;

    Future<void> pick(String command) async {
      final row = find.descendant(
        of: find.byType(SlashPalette),
        matching: find.textContaining(command, findRichText: true),
      );
      await tester.tap(row.first);
      await pumpFrames(tester);
    }

    await tester.enterText(find.byType(TextField), '/run 不能丢失');
    draft.selection = const TextSelection.collapsed(offset: 4);
    await pumpFrames(tester);
    await pick('/run-test');
    expect(draft.text, '/run-test 不能丢失');
    expect(draft.selection.extentOffset, '/run-test '.length);
    expect(agent.sent, isEmpty);

    await tester.enterText(find.byType(TextField), '/check');
    await pumpFrames(tester);
    await pick('/check-file');
    expect(draft.text, '/check-file ');
    expect(tester.widget<SlashPalette>(find.byType(SlashPalette)).content, isA<PaletteHint>());
    await pick('/check-file');
    expect(agent.sent, isEmpty);

    await tester.enterText(find.byType(TextField), '/run');
    await pumpFrames(tester);
    await pick('/run-test');
    expect(agent.sent, ['/run-test']);
    expect(draft.text, isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  test('ACP vendor slash commands stay host commands while App model/mode panels stay', () {
    const caps = AgentSessionCapabilities(
      models: [AgentOption(id: 'm1', label: 'M1')],
      modes: [
        AgentOption(id: 'default', label: 'Default'),
        AgentOption(id: 'bypass', label: 'Bypass'),
      ],
      compact: true,
      context: true,
      commands: [
        AgentCommand(name: 'status', description: 'vendor status'),
        AgentCommand(name: 'usage', description: 'vendor usage'),
        AgentCommand(name: 'mcp', description: 'vendor mcp'),
        AgentCommand(name: 'agents', description: 'vendor agents'),
        AgentCommand(name: 'compact', description: 'vendor compact'),
        AgentCommand(name: 'context', description: 'vendor context'),
        AgentCommand(name: 'cost', description: 'vendor cost'),
        AgentCommand(name: 'model', description: 'vendor model'),
        AgentCommand(name: 'mode', description: 'vendor mode'),
      ],
    );
    final l10n = lookupL10n(AppLocale.en);
    List<SlashCommand> build(String backendId) => agentSlashCommands(
      l10n,
      AgentChatView(backendId: backendId, capabilities: caps),
      agent: 'Vendor',
    );

    for (final backendId in ['acp:devin', 'acp:perch', 'acp:kiro']) {
      final rows = build(backendId);
      for (final name in ['status', 'usage', 'mcp', 'agents', 'compact', 'context', 'cost']) {
        final matches = rows.where((r) => r.name == name).toList();
        expect(matches, hasLength(1), reason: '$backendId /$name must appear exactly once');
        expect(matches.single.kind, SlashCommandKind.host, reason: '$backendId /$name must be sent to the host');
      }
      for (final name in ['model', 'mode']) {
        final matches = rows.where((r) => r.name == name).toList();
        expect(matches, hasLength(1), reason: '$backendId App /$name panel must remain without duplicates');
        expect(matches.single.kind, SlashCommandKind.app);
      }
    }

    // Non-ACP backends keep their existing App sheet mapping.
    final claudeRows = build('claude');
    expect(claudeRows.singleWhere((r) => r.name == 'usage').kind, SlashCommandKind.app);
    expect(claudeRows.singleWhere((r) => r.name == 'status').kind, SlashCommandKind.app);
  });
}
