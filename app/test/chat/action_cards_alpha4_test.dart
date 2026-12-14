import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart' show HostKind;
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/ui/chat/widgets/action_card.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../plugins/support/fake_plugin_host.dart';
import 'support/harness.dart';

class _OldRemote extends FakePluginCarrier {
  @override
  bool allowsEndpoint(String endpoint) => endpoint != 'actionCards/act' && super.allowsEndpoint(endpoint);
}

void main() {
  final proposal = {
    'cardId': 'assistant-uuid',
    'turn': 3,
    'action': 'enable_official_plugin',
    'title': 'Office support',
    'brief': 'Open my slides',
    'details': {'name': '@deepseek-ai/test-plugin'},
  };
  testWidgets('unsupported Remote explains the disabled official recommendation', (tester) async {
    final host = _OldRemote();
    final client = DshClient.withCarrier(host);
    host.handlers['session/projections'] = (_) => {
      'asOfSeq': 7,
      'values': {
        'actionCards': {
          'proposals': {'assistant-uuid': proposal},
          'decisions': {},
        },
      },
    };
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: HostActionCard(sessionId: 's', cardId: 'assistant-uuid'),
        ),
        overrides: [readListLiveConnectionProvider.overrideWithValue(HostConnection(client: client, isLocal: false))],
      ),
    );
    await pumpFrames(tester);
    expect(find.text(appL10n.hostCardRemoteUnsupported), findsOneWidget);
    for (final label in [appL10n.commonEnable, appL10n.hostCardDismiss]) {
      expect(tester.widget<TextButton>(find.widgetWithText(TextButton, label)).onPressed, isNull);
    }
    expect(host.argsOf('actionCards/act'), isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());
    await client.close();
  });

  testWidgets('Relay refusal allows dismissal with the same durable ID', (tester) async {
    final host = FakePluginCarrier();
    final client = DshClient.withCarrier(host);
    host.handlers['session/projections'] = (_) => {
      'asOfSeq': 7,
      'values': {
        'actionCards': {
          'proposals': {'assistant-uuid': proposal},
          'decisions': {},
        },
      },
    };
    host.handlers['actionCards/act'] = (args) {
      if (args['verb'] == 'enable') throw DshRemoteException('PERMISSION_DENIED', 'Host only');
      return {
        'status': 'settled',
        'decision': {'cardId': 'assistant-uuid', 'action': 'enable_official_plugin', 'phase': 'dismissed'},
      };
    };
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: HostActionCard(sessionId: 's', cardId: 'assistant-uuid')),
        overrides: [
          readListLiveConnectionProvider.overrideWithValue(
            HostConnection(client: client, isLocal: false, kind: HostKind.relay),
          ),
        ],
      ),
    );
    await pumpFrames(tester);
    await tester.tap(find.text(appL10n.commonEnable));
    await pumpFrames(tester);
    expect(find.text(appL10n.hostCardRefused), findsOneWidget);
    await tester.tap(find.text(appL10n.hostCardDismiss));
    await pumpFrames(tester);
    expect(find.text(appL10n.hostCardDismissed), findsOneWidget);
    expect(host.argsOf('actionCards/act'), [
      {'agentId': 's', 'cardId': 'assistant-uuid', 'verb': 'enable'},
      {'agentId': 's', 'cardId': 'assistant-uuid', 'verb': 'dismiss'},
    ]);
    await tester.pumpWidget(const SizedBox.shrink());
    await client.close();
  });

  final decision = {
    'cardId': 'assistant-uuid',
    'action': 'enable_official_plugin',
    'phase': 'enabled',
    'data': {'application': 'applied'},
  };
  testWidgets('only projected durable IDs can act; replay shows receipt and never calls act by itself', (tester) async {
    final host = FakePluginCarrier();
    final client = DshClient.withCarrier(host);
    Map<String, Object?>? receipt;
    final gate = Completer<Object?>();
    host.handlers['session/projections'] = (_) => {
      'asOfSeq': 9,
      'values': {
        'actionCards': {
          'proposals': {'assistant-uuid': proposal},
          'decisions': {'assistant-uuid': ?receipt},
        },
      },
    };
    host.handlers['actionCards/act'] = (_) => gate.future;
    Future<void> show(String id) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: HostActionCard(sessionId: 's', cardId: id),
          ),
          overrides: [readListLiveConnectionProvider.overrideWithValue(HostConnection(client: client, isLocal: true))],
        ),
      );
      await pumpFrames(tester);
    }

    await show('wrong-row-id');
    expect(find.text(appL10n.commonEnable), findsNothing);
    await show('assistant-uuid');
    expect(find.text(appL10n.hostCardProposed), findsOneWidget);
    await tester.tap(find.text(appL10n.commonEnable));
    await tester.tap(find.text(appL10n.commonEnable));
    expect(host.argsOf('actionCards/act'), [
      {'agentId': 's', 'cardId': 'assistant-uuid', 'verb': 'enable'},
    ]);
    receipt = decision;
    gate.complete({'status': 'settled', 'decision': decision});
    await pumpFrames(tester);
    expect(find.text(appL10n.hostCardEnabled), findsOneWidget);
    expect(find.text(appL10n.commonEnable), findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
    await show('assistant-uuid');
    expect(find.text(appL10n.hostCardEnabled), findsOneWidget);
    expect(host.argsOf('actionCards/act'), hasLength(1));
    await tester.pumpWidget(const SizedBox.shrink());
    await client.close();
  });
  testWidgets('an accepted asynchronous operation stays pending while the projection is unchanged', (tester) async {
    final host = FakePluginCarrier(), client = DshClient.withCarrier(host);
    host.handlers['session/projections'] = (_) => {
      'asOfSeq': 3,
      'values': {
        'actionCards': {
          'proposals': {
            'assistant-uuid': {
              ...proposal,
              'action': 'create_personalized_page',
              'details': {'slot': 'page'},
            },
          },
          'decisions': {},
        },
      },
    };
    host.handlers['actionCards/act'] = (_) => {'status': 'accepted'};
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: HostActionCard(sessionId: 's', cardId: 'assistant-uuid'),
        ),
        overrides: [readListLiveConnectionProvider.overrideWithValue(HostConnection(client: client, isLocal: true))],
      ),
    );
    await pumpFrames(tester);
    await tester.tap(find.text(appL10n.hostCardCreate));
    await pumpFrames(tester);
    expect(find.text(appL10n.hostCardAccepted), findsOneWidget);
    await tester.tap(find.text(appL10n.hostCardCreate));
    expect(host.argsOf('actionCards/act'), [
      {
        'agentId': 's',
        'cardId': 'assistant-uuid',
        'verb': 'create',
        'payload': {'slot': 'page'},
      },
    ]);
    await tester.pumpWidget(const SizedBox.shrink());
    await client.close();
  });
  test('only schema-shaped assistant fences render a readable preview', () {
    expect(
      actionCardFenceSummary('{"action":"demo","title":"Try it","brief":"Details","details":{}}'),
      'Try it\nDetails',
    );
    expect(actionCardFenceSummary('{}'), isNull);
    expect(actionCardFenceSummary('bad json'), isNull);
  });
}
