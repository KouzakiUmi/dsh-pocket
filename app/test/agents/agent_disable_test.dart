import 'dart:async';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_known_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/hive/second_look_sheet.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('retired Gemini CLI cannot reappear from selected, known or legacy host entries', () async {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    await container.read(activeHostProvider.notifier).ready;
    final host = container.read(activeHostProvider);
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString(AgentBackendChoiceController.keyFor(host), 'acp:gemini');
    await prefs.setString(
      'agent_known.${host.kind.name}.${host.id}',
      '[{"id":"acp:gemini","label":"Gemini"},{"id":"acp:agy","label":"Antigravity"}]',
    );
    container.read(knownAgentsProvider);
    container.read(agentBackendChoiceProvider);
    await container.read(disabledAgentBackendsProvider.future);
    await Future<void>.delayed(Duration.zero);
    expect(container.read(knownAgentsProvider).single.id, 'acp:agy');
    expect(container.read(agentBackendChoiceProvider), isNull);
    await container.read(agentBackendChoiceProvider.notifier).select('acp:gemini');
    expect(container.read(agentBackendChoiceProvider), isNull);
    final snapshot = AgentBackendsSnapshot.fromJson({
      'backends': [
        {'id': 'acp:gemini', 'installed': true},
        {'id': 'acp:agy', 'installed': true},
      ],
    });
    expect(snapshot.backends.single.id, 'acp:agy');
  });

  test('an empty detection wins over the old installed list still loading', () async {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    await container.read(activeHostProvider.notifier).ready;
    final host = container.read(activeHostProvider);
    final key = 'agent_known.${host.kind.name}.${host.id}';
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString(key, '[{"id":"acp:pi","label":"Pi"}]');
    container.read(knownAgentsProvider.notifier).keep(const []);
    await Future<void>.delayed(Duration.zero);
    expect(container.read(knownAgentsProvider), isEmpty);
    expect(prefs.getString(key), '[]');
  });

  test('disabling the selected agent returns to DSH and is scoped to one host', () async {
    final container = ProviderContainer(
      overrides: [activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null))],
    );
    addTearDown(container.dispose);
    await container.read(activeHostProvider.notifier).ready;
    await container.read(disabledAgentBackendsProvider.future);
    final choice = container.read(agentBackendChoiceProvider.notifier);
    final availability = container.read(disabledAgentBackendsProvider.notifier);

    await choice.select('codex');
    expect(container.read(agentBackendChoiceProvider), 'codex');
    await availability.setDisabled('codex', true);
    expect(container.read(disabledAgentBackendsProvider).value, {'codex'});
    expect(container.read(agentBackendChoiceProvider), isNull);
    await choice.select('codex');
    expect(container.read(agentBackendChoiceProvider), isNull);

    container.read(activeHostProvider.notifier).select(const HostRef.ssh('other'));
    expect(await container.read(disabledAgentBackendsProvider.future), isEmpty);
    await container.read(agentBackendChoiceProvider.notifier).select('codex');
    expect(container.read(agentBackendChoiceProvider), 'codex');

    container.read(activeHostProvider.notifier).select(HostRef.local);
    expect(await container.read(disabledAgentBackendsProvider.future), {'codex'});
    expect(container.read(agentBackendChoiceProvider), isNull);
    await availability.setDisabled('codex', false);
    await container.read(agentBackendChoiceProvider.notifier).select('codex');
    expect(container.read(agentBackendChoiceProvider), 'codex');
  });

  test('agent-only Host falls back to its installed ACP DSH and never disables it', () async {
    const host = HostRef.computer('agent-only');
    final carrier = _AgentOnlyCarrier();
    final client = DshClient.withCarrier(carrier);
    final connection = HostConnection(client: client, isLocal: false, kind: host.kind, hostId: host.id, hasDsh: false);
    final container = ProviderContainer(
      overrides: [
        defaultHostProvider.overrideWithValue(host),
        activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(connection)),
      ],
    );
    addTearDown(client.close);
    addTearDown(container.dispose);
    await container.read(activeHostProvider.notifier).ready;
    await container.read(agentBackendChoiceProvider.notifier).select('codex');
    await container.read(disabledAgentBackendsProvider.notifier).setDisabled('codex', true);
    expect(container.read(agentBackendChoiceProvider), acpDshBackendId);
    expect(container.read(activeAgentBackendProvider), acpDshBackendId);
    expect(carrier.probed, [acpDshBackendId]);
    await container.read(disabledAgentBackendsProvider.notifier).setDisabled(acpDshBackendId, true);
    expect(container.read(disabledAgentBackendsProvider).value, {'codex'});
  });

  test('a saved disabled agent is not restored as the active backend on startup', () async {
    SharedPreferences.setMockInitialValues({
      DisabledAgentBackends.keyFor(HostRef.local): ['codex'],
      AgentBackendChoiceController.keyFor(HostRef.local): 'codex',
    });
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final seen = <String?>[];
    container.listen(agentBackendChoiceProvider, (_, value) => seen.add(value), fireImmediately: true);
    expect(await container.read(disabledAgentBackendsProvider.future), {'codex'});
    await Future<void>.delayed(Duration.zero);
    expect(seen, everyElement(isNull));
  });

  test('new Hive work reads the preference for the correct Host identity', () async {
    const remote = HostRef.ssh('remote');
    SharedPreferences.setMockInitialValues({
      DisabledAgentBackends.keyFor(remote): ['claude'],
    });
    final container = ProviderContainer(
      overrides: [
        knownAgentsProvider.overrideWith(_FixedAgents.new),
        activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
      ],
    );
    addTearDown(container.dispose);
    await container.read(activeHostProvider.notifier).ready;
    await container.read(disabledAgentBackendsProvider.future);
    await container.read(disabledAgentBackendsProvider.notifier).setDisabled('codex', true);
    expect(await container.read(hostDisabledAgentBackendsProvider(HostRef.local).future), {'codex'});
    expect(await container.read(hostDisabledAgentBackendsProvider(remote).future), {'claude'});
    expect(container.read(secondLookProvider('dsh')).map((agent) => agent.id), ['claude']);
  });

  test('switchers hide the disabled agent without hiding native or ACP DSH', () {
    const discovered = [
      KnownAgent(id: acpDshBackendId, label: 'DSH'),
      KnownAgent(id: 'codex', label: 'Codex'),
      KnownAgent(id: 'claude', label: 'Claude Code'),
    ];
    for (final hasNativeDsh in [true, false]) {
      final options = resolveAgentEngineOptions(
        known: discovered,
        dshLabel: 'DSH',
        hasNativeDsh: hasNativeDsh,
        disabled: {'codex'},
      );
      expect(options.map((item) => item.backendId), [hasNativeDsh ? null : acpDshBackendId, 'claude']);
    }
  });
}

class _FixedAgents extends KnownAgents {
  @override
  List<KnownAgent> build() => const [
    KnownAgent(id: 'codex', label: 'Codex'),
    KnownAgent(id: 'claude', label: 'Claude Code'),
  ];
}

class _AgentOnlyCarrier extends DshCarrier {
  List<Object?>? probed;

  @override
  String get kind => 'agent-only';

  @override
  DshTracer? get tracer => null;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    final request = args['request']! as Map<String, Object?>;
    probed = request['only'] as List<Object?>?;
    return const RpcOk({
      'ok': true,
      'result': {
        'backends': [
          {'id': acpDshBackendId, 'label': 'DSH', 'installed': true, 'acp': true},
        ],
        'live': <Object?>[],
      },
    });
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => Completer<DshMuxLink>().future;

  @override
  Future<void> close() async {}
}
