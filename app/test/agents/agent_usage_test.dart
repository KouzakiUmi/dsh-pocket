import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_usage_sheet.dart';
import 'package:dsh_app/ui/chat/usage_sheet.dart';
import 'package:dsh_app/ui/session/agent_conversation_panel.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;
  @override
  void select(HostRef host) => state = host;
}

AgentChatView _view({int visit = 1, String model = 'one', bool compact = true, bool connected = true}) => AgentChatView(
  backendId: 'claude',
  connected: connected,
  conversation: visit,
  session: const AgentLiveSession(
    key: 'claude/private-id',
    backendId: 'claude',
    sessionId: 'private-id',
    cwd: '/private',
    status: 'idle',
  ),
  capabilities: AgentSessionCapabilities(context: true, compact: compact, model: model),
  transcript: AgentTranscript()
    ..contextUsed = 68000
    ..contextMax = 200000
    ..rateLimits = const [AgentRateWindow(name: 'five_hour', utilization: 0.86)]
    ..cost = (amount: 0.004, currency: 'USD'),
);

class _Chat extends AgentChatController {
  final reads = <Completer<AgentContextUsage?>>[];
  final compacts = <int>[];
  @override
  AgentChatView build() => _view();
  void emit(AgentChatView view) => state = view;
  @override
  Future<AgentContextUsage?> contextUsage() {
    final request = Completer<AgentContextUsage?>();
    reads.add(request);
    return request.future;
  }

  @override
  Future<void> compact() async => compacts.add(state.conversation);
}

class _UsagePane extends AgentPaneController {
  @override
  String build() => AgentConversationPanel.usage;
}

void main() {
  setUpAll(loadTestFonts);
  final l = lookupL10n(AppLocale.zhCN);
  late _Chat chat;
  late _Host host;

  Future<void> open(WidgetTester tester, {bool inline = false}) async {
    usePhoneView(tester);
    chat = _Chat();
    host = _Host();
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: inline
              ? const AgentConversationPanel()
              : Builder(
                  builder: (context) =>
                      TextButton(onPressed: () => unawaited(showAgentUsageSheet(context)), child: const Text('usage')),
                ),
        ),
        overrides: [
          activeHostProvider.overrideWith(() => host),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
          agentBackendsProvider.overrideWith((ref) async => null),
          agentChatProvider.overrideWith(() => chat),
          agentPaneProvider.overrideWith(_UsagePane.new),
        ],
      ),
    );
    if (!inline) await tester.tap(find.text('usage'));
    await pumpFrames(tester);
    addTearDown(() async {
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
    });
  }

  testWidgets('a confirmation cannot compact a different chat with the same session key', (tester) async {
    await open(tester);
    expect(find.byType(UsageBar), findsNWidgets(2));
    await tester.tap(find.text(l.agentControlCompact));
    await pumpFrames(tester);
    chat.emit(_view(visit: 2));
    await tester.tap(find.text(l.agentControlCompactConfirm));
    await pumpFrames(tester);
    expect(chat.compacts, isEmpty);
    expect(find.byType(AgentUsageBody), findsOneWidget);
  });

  testWidgets('usage meters and sorted detail share only visible values', (tester) async {
    await open(tester);
    chat.reads.single.complete(
      AgentContextUsage(
        used: 9,
        max: 10,
        categories: const [(name: 'Messages', tokens: 52000), (name: 'skip', tokens: 0)],
        files: const [(path: '/private/dir/guide.md', tokens: 123)],
        tools: const [(name: 'lookup', server: 'docs', tokens: 7)],
        skills: [for (int i = 1; i <= 14; i++) (name: 'item-$i', tokens: i)],
      ),
    );
    await pumpFrames(tester);
    final meters = tester.widgetList<UsageBar>(find.byType(UsageBar));
    expect(meters.map((bar) => bar.fraction), [0.34, 0.86]);
    expect(find.text('68K / 200K'), findsOneWidget);
    expect(find.text(r'<$0.01'), findsOneWidget);
    expect(find.text(l.agentContextMessages), findsOneWidget);
    expect(find.text('skip'), findsNothing);
    expect(find.textContaining('guide.md'), findsNothing);
    await tester.tap(find.text(l.agentContextDetail));
    await pumpFrames(tester);
    expect(find.text('dir/guide.md'), findsOneWidget);
    expect(find.textContaining('private'), findsNothing);
    expect(find.text('docs · lookup'), findsOneWidget);
    expect(tester.getTopLeft(find.text('item-14')).dy, lessThan(tester.getTopLeft(find.text('item-13')).dy));
    expect(find.text(l.agentContextMore(2)), findsOneWidget);
    await tester.tap(find.text(l.commonCollapse));
    await pumpFrames(tester);
    expect(find.textContaining('guide.md'), findsNothing);
  });

  testWidgets('conversation pane discards out-of-order reports and clears data after a model change', (tester) async {
    await open(tester, inline: true);
    chat.emit(_view(model: 'two'));
    await pumpFrames(tester);
    expect(chat.reads, hasLength(2));
    chat.reads.last.complete(const AgentContextUsage(used: 1, categories: [(name: 'new-data', tokens: 1)]));
    await pumpFrames(tester);
    chat.reads.first.complete(const AgentContextUsage(used: 1, categories: [(name: 'old-data', tokens: 1)]));
    await pumpFrames(tester);
    expect(find.text('new-data'), findsOneWidget);
    expect(find.text('old-data'), findsNothing);
    chat.emit(_view(model: 'three'));
    await pumpFrames(tester);
    expect(find.text('new-data'), findsNothing);
  });

  testWidgets('cancel re-arms compact and a confirmed request is sent exactly once', (tester) async {
    await open(tester);
    await tester.tap(find.text(l.agentControlCompact));
    await pumpFrames(tester);
    await tester.tap(find.text(l.commonCancel));
    await pumpFrames(tester);
    expect(chat.compacts, isEmpty);
    await tester.tap(find.text(l.agentControlCompact));
    await pumpFrames(tester);
    await tester.tap(find.text(l.agentControlCompactConfirm));
    await pumpFrames(tester);
    expect(chat.compacts, [1]);
    expect(find.byType(AgentUsageBody), findsNothing);
  });

  for (final change in ['host round trip', 'disconnect', 'capability removed']) {
    testWidgets('compact confirmation is fenced after $change', (tester) async {
      await open(tester);
      await tester.tap(find.text(l.agentControlCompact));
      await pumpFrames(tester);
      switch (change) {
        case 'host round trip':
          host.select(const HostRef.ssh('other'));
          host.select(HostRef.local);
        case 'disconnect':
          chat.emit(_view(connected: false));
        default:
          chat.emit(_view(compact: false));
      }
      await tester.tap(find.text(l.agentControlCompactConfirm));
      await pumpFrames(tester);
      expect(chat.compacts, isEmpty);
      expect(find.byType(AgentUsageBody), findsOneWidget);
    });
  }
}
