import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/attachments.dart';
import 'package:dsh_app/state/commands_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_commands.dart';
import 'package:dsh_app/ui/chat/agent_chat_screen.dart';
import 'package:dsh_app/ui/chat/composer.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/composer_views.dart';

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
  late ComposerViews composer;
  setUp(() => composer = ComposerViews());
  setUpAll(loadTestFonts);
  testWidgets('Android Agent commands preserve suffixes, show inert argument hints and run once', (tester) async {
    SharedPreferences.setMockInitialValues({});
    usePhoneView(tester);
    mockClipboard(tester);
    final agent = _Agent();
    final bus = tester.binding.defaultBinaryMessenger;
    late MethodChannel channel;
    late Map model;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      if (composer.create(args)) return args['id'];
      expect(args['viewType'], 'dsh/native/composer_palette');
      final current = channel = MethodChannel("dsh/native/composer_palette/${args['id']}");
      bus.setMockMethodCallHandler(current, (call) async {
        expect(call.method, 'render');
        model = call.arguments as Map;
        return null;
      });
      addTearDown(() => bus.setMockMethodCallHandler(current, null));
      return 100 + (args['id'] as int);
    });
    addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));

    final harness = ChatHarness(
      extra: [
        operatingSystemProvider.overrideWithValue('android'),
        agentBackendsProvider.overrideWith((ref) async => null),
        agentChatProvider.overrideWith(() => agent),
      ],
    );
    const pack = ThemePack(
      id: 'user-agent',
      name: 'Test',
      folderPath: '/private/themes/user-agent',
      assetRevision: 3,
      palette: ThemePaletteSpec(dark: ThemeColorOverrides(textTertiary: 0xffacbcde)),
      typography: ThemeTypographySpec(uiFont: 'Demo.ttf'),
    );
    await tester.pumpWidget(
      testApp(
        Theme(
          data: buildDarkTheme(themePack: pack, loadedFonts: const {'Demo.ttf': 'dsh-theme-user-agent-Demo.ttf'}),
          child: const AgentChatScreen(),
        ),
        overrides: harness.overrides,
      ),
    );
    await pumpFrames(tester);
    final draft = tester.widget<Composer>(find.byType(Composer).first).controller;

    Future<void> pick(String command, {bool twice = false}) async {
      final rows = model['rows'] as List;
      final index = rows.indexWhere((row) => (row['title'] as String).contains(command));
      expect(index, isNonNegative);
      final pick = channel.codec.encodeMethodCall(MethodCall('pick', {'revision': model['revision'], 'index': index}));
      await bus.handlePlatformMessage(channel.name, pick, (_) {});
      if (twice) await bus.handlePlatformMessage(channel.name, pick, (_) {});
      await pumpFrames(tester);
    }

    await composer.enterEditorText(tester, '/run 不能丢失');
    draft.selection = const TextSelection.collapsed(offset: 4);
    await pumpFrames(tester);
    expect(model.toString(), isNot(contains('不能丢失')));
    expect(model.toString(), isNot(contains('/private')));
    expect(model['themeFont'], {'id': 'user-agent', 'file': 'Demo.ttf', 'revision': 3});
    expect(model['subtle'], 0xffacbcde);
    await pick('/run-test');
    expect(draft.text, '/run-test 不能丢失');
    expect(draft.selection.extentOffset, '/run-test '.length);
    expect(agent.sent, isEmpty);

    await composer.enterEditorText(tester, '/check');
    await pumpFrames(tester);
    await pick('/check-file');
    expect(draft.text, '/check-file ');
    expect((model['rows'] as List).single['kind'], 'hint');
    await pick('/check-file');
    expect(agent.sent, isEmpty);

    await composer.enterEditorText(tester, '/run');
    await pumpFrames(tester);
    await pick('/run-test', twice: true);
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
