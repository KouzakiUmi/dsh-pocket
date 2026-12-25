import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_app/state/agent_known_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _FixedHost extends ActiveHostController {
  _FixedHost(this.host);

  final HostRef host;

  @override
  HostRef build() => host;
}

void main() {
  test('a persisted missing-auth flag is not treated as a durable login fact', () async {
    SharedPreferences.setMockInitialValues({
      'agent_known.local.local': jsonEncode([
        {'id': 'acp:agy', 'label': 'Antigravity', 'signInMissing': true},
      ]),
    });
    final container = ProviderContainer(overrides: [activeHostProvider.overrideWith(() => _FixedHost(HostRef.local))]);
    addTearDown(container.dispose);

    container.read(knownAgentsProvider);
    await SharedPreferences.getInstance();
    await container.pump();
    await Future<void>.delayed(Duration.zero);

    expect(container.read(knownAgentsProvider).single.id, 'acp:agy');
    expect(container.read(knownAgentsProvider).single.signInMissing, isFalse);
  });

  test('fresh detections keep the switcher label without persisting negative auth', () async {
    SharedPreferences.setMockInitialValues({});
    final container = ProviderContainer(overrides: [activeHostProvider.overrideWith(() => _FixedHost(HostRef.local))]);
    addTearDown(container.dispose);

    container.read(knownAgentsProvider.notifier).keep([
      const AgentBackendInfo(id: 'acp:agy', label: 'Antigravity', acp: true, installed: true, auth: 'missing'),
    ]);
    await Future<void>.delayed(Duration.zero);

    final prefs = await SharedPreferences.getInstance();
    final rows = jsonDecode(prefs.getString('agent_known.local.local')!) as List;
    expect(rows.single['id'], 'acp:agy');
    expect(rows.single.containsKey('signInMissing'), isFalse);
  });
}
