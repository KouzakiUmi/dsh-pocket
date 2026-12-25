import 'dart:async';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/remote/agent_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('removing the selected Pi clears the active choice and offers reinstall', (tester) async {
    usePhoneView(tester);
    final host = _Host();
    final client = DshClient.withCarrier(host);
    addTearDown(client.close);
    await tester.pumpWidget(
      testApp(
        const AgentSettingsPage(backendId: 'acp:pi'),
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(HostConnection(client: client, isLocal: true)),
          ),
          agentBackendsProvider.overrideWith((ref) async {
            ref.watch(agentBackendsRefreshProvider);
            return AgentBackendsSnapshot.fromJson({
              'backends': [
                {
                  'id': 'acp:pi',
                  'label': 'Pi',
                  'kind': 'acp',
                  'installed': !host.removed,
                  'canUninstall': !host.removed,
                  if (host.removed) 'install': {'kind': 'npm-global', 'version': '1.10.0'},
                },
              ],
            });
          }),
          agentApiKeysProvider.overrideWith((ref, id) async => null),
          modelChannelsProvider.overrideWith((ref) async => null),
        ],
      ),
    );
    await pumpFrames(tester);
    final container = ProviderScope.containerOf(tester.element(find.byType(AgentSettingsPage)), listen: false);
    await container.read(agentBackendChoiceProvider.notifier).select('acp:pi');
    await pumpFrames(tester);
    expect(container.read(agentBackendChoiceProvider), 'acp:pi');
    expect(find.byKey(const ValueKey('agent-settings-enabled')), findsOneWidget);
    expect(find.byKey(const ValueKey('agent-settings-repair')), findsOneWidget);
    expect(find.byKey(const ValueKey('agent-settings-detect')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('agent-settings-uninstall')));
    await pumpFrames(tester);
    await tester.tap(find.widgetWithText(FilledButton, '卸载 Agent'));
    await pumpFrames(tester);
    expect(host.removed, isTrue);
    expect(container.read(agentBackendChoiceProvider), isNull);
    expect(find.text('安装'), findsOneWidget);
    expect(find.byKey(const ValueKey('agent-settings-enabled')), findsNothing);
    expect(find.byKey(const ValueKey('agent-settings-repair')), findsNothing);
  });

  testWidgets('a partially installed agent can be uninstalled only after confirmation', (tester) async {
    usePhoneView(tester);
    final host = _Host();
    final client = DshClient.withCarrier(host);
    addTearDown(client.close);
    final connection = HostConnection(client: client, isLocal: true);
    await tester.pumpWidget(
      testApp(
        const AgentSettingsPage(backendId: 'codex'),
        overrides: [
          operatingSystemProvider.overrideWithValue('ios'),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(connection)),
          agentBackendsProvider.overrideWith((ref) async {
            ref.watch(agentBackendsRefreshProvider);
            return AgentBackendsSnapshot.fromJson({
              'backends': [
                {'id': 'codex', 'label': 'Codex', 'installed': false, 'canUninstall': !host.removed},
              ],
            });
          }),
          agentApiKeysProvider.overrideWith((ref, id) async => null),
          modelChannelsProvider.overrideWith((ref) async => null),
        ],
      ),
    );
    await pumpFrames(tester);
    final button = find.byKey(const ValueKey('agent-settings-uninstall'));
    expect(button, findsOneWidget);
    await tester.tap(button);
    await pumpFrames(tester);
    expect(host.requests, isEmpty);
    await tester.tap(find.text('取消'));
    await pumpFrames(tester);
    expect(host.requests, isEmpty);
    await tester.tap(button);
    await pumpFrames(tester);
    await tester.tap(find.widgetWithText(FilledButton, '卸载 Agent'));
    await pumpFrames(tester);
    expect(host.requests.single, containsPair('backend', 'codex'));
    expect(host.requests.single, containsPair('confirm', true));
    expect(button, findsNothing, reason: 'refresh shows the remaining install option only');
  });
}

class _Host extends DshCarrier {
  final requests = <Map<String, Object?>>[];
  bool removed = false;

  @override
  String get kind => 'test';

  @override
  DshTracer? get tracer => null;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    final request = args['request'] as Map<String, Object?>?;
    if (request?['op'] == 'uninstall') {
      requests.add(request!);
      removed = true;
    }
    return const RpcOk({'ok': true, 'result': <String, Object?>{}});
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => Completer<DshMuxLink>().future;

  @override
  Future<void> close() async {}
}
