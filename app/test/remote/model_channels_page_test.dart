import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

const _deepseek = ModelChannel(
  id: 'ds',
  name: 'DeepSeek',
  endpoints: {'anthropic': 'https://api.deepseek.com/anthropic', 'openai': 'https://api.deepseek.com'},
  models: ['deepseek-chat'],
  keyTail: '9f3c',
  fits: {'claude', 'codex'},
  uses: {'claude'},
  transport: 'gateway',
  note: '按量计费',
);

const _relay = ModelChannel(
  id: 'relay',
  name: 'My Relay',
  endpoints: {'openai': 'https://relay.example.com/v1'},
  models: ['gpt-x'],
  keyTail: 'abcd',
  fits: {'codex'},
  uses: {'acp:pi'},
  transport: 'direct',
);

ModelChannels _state({List<ModelChannel>? channels, AgentGatewayStatus? gateway}) => ModelChannels(
  channels: channels ?? const [_deepseek, _relay],
  targets: const [
    ModelChannelTarget(backend: 'claude', label: 'Claude Code', installed: true, account: 'ok', active: 'ds'),
    ModelChannelTarget(backend: 'codex', label: 'Codex', installed: true, account: 'missing'),
    ModelChannelTarget(backend: 'acp:pi', label: 'Pi', installed: false, many: true),
  ],
  gateway:
      gateway ??
      const AgentGatewayStatus(
        running: true,
        port: 47821,
        routes: [AgentGatewayRoute(backend: 'claude', channelId: 'ds', channelName: 'DeepSeek', requests: 3)],
      ),
);

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _FakeActions extends ModelChannelActions {
  _FakeActions(super.ref, this.gateway);

  final AgentGatewayStatus? gateway;

  @override
  Future<AgentGatewayStatus> gatewayStatus() async => gateway!;

  @override
  Future<List<String>> models(
    Map<String, String> endpoints, {
    String? key,
    String? channelId,
    String? authHeader,
    Map<String, String>? headers,
  }) async => const ['deepseek-chat'];
}

Future<void> _pump(
  WidgetTester tester, {
  String os = 'ios',
  _Host? host,
  Future<ModelChannels?> Function()? channels,
  ModelChannels? initial,
}) async {
  final resolved = initial ?? _state();
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      const ModelChannelsPage(),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
        modelChannelsProvider.overrideWith((ref) => channels?.call() ?? Future.value(resolved)),
        modelChannelActionsProvider.overrideWith((ref) => _FakeActions(ref, resolved.gateway)),
        agentLiveProvider.overrideWith((ref) async => const <AgentLiveSession>[]),
        agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
      ],
    ),
  );
  await pumpFrames(tester);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('channel overview lists targets, gateway and capsule picker', (tester) async {
    await _pump(tester, os: 'ios');
    expect(find.byKey(const ValueKey('channel-view-picker')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-all-ds')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-target-claude')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-gateway')), findsOneWidget);
    expect(find.text('DeepSeek · ${zh.channelTransportGateway}'), findsOneWidget);
  });
}
