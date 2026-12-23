import 'package:dsh_app/state/pi_channel_models.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  const channels = ModelChannels(
    channels: [
      ModelChannel(id: 'alpha', name: 'Alpha', models: ['gpt-4o', 'org/model-v1'], uses: {'acp:pi'}),
      ModelChannel(id: 'beta', name: 'Beta', models: ['gpt-4o', 'beta-only'], uses: {'codex'}),
      ModelChannel(
        id: 'slot-only',
        name: 'Slot Only',
        models: [],
        modelSlots: {'default': 'deepseek/r1'},
        uses: {'acp:pi'},
      ),
    ],
    targets: [],
  );

  test('allows only configured models from Pi-enabled dsh-go channels and keeps external providers', () {
    final scope = PiChannelModels(channels);

    // Enabled channel models, including slash-separated model IDs.
    expect(scope.allows('dsh-go-alpha/gpt-4o'), isTrue);
    expect(scope.allows('dsh-go-alpha/org/model-v1'), isTrue);
    expect(scope.allows('dsh-go-alpha/unlisted'), isFalse);

    // Same model name under a different (disabled) provider must not leak through.
    expect(scope.allows('dsh-go-beta/gpt-4o'), isFalse);
    expect(scope.allows('dsh-go-beta/beta-only'), isFalse);
    expect(scope.allows('dsh-go-unknown/gpt-4o'), isFalse);

    // Channel with empty models falls back to modelSlots.default.
    expect(scope.allows('dsh-go-slot-only/deepseek/r1'), isTrue);
    expect(scope.allows('dsh-go-slot-only/other'), isFalse);

    // External independent Pi sign-in providers remain allowed.
    expect(scope.allows('openai/gpt-4o'), isTrue);
    expect(scope.allows('anthropic/claude-sonnet-4'), isTrue);
  });

  test('filter keeps allowed AgentOptions in order and drops disallowed dsh-go models', () {
    final scope = PiChannelModels(channels);
    const options = [
      AgentOption(id: 'dsh-go-alpha/gpt-4o', label: 'Alpha GPT-4o'),
      AgentOption(id: 'dsh-go-beta/gpt-4o', label: 'Beta GPT-4o'),
      AgentOption(id: 'dsh-go-alpha/org/model-v1', label: 'Alpha Org v1'),
      AgentOption(id: 'dsh-go-alpha/unlisted', label: 'Alpha Unlisted'),
      AgentOption(id: 'dsh-go-slot-only/deepseek/r1', label: 'Slot Default'),
      AgentOption(id: 'dsh-go-missing/model', label: 'Missing Channel'),
      AgentOption(id: 'openai/gpt-4o', label: 'OpenAI Direct'),
    ];

    expect(scope.filter(options).map((o) => o.id).toList(), [
      'dsh-go-alpha/gpt-4o',
      'dsh-go-alpha/org/model-v1',
      'dsh-go-slot-only/deepseek/r1',
      'openai/gpt-4o',
    ]);
  });

  test('uses the provider id reported by the host for legacy and direct channels', () {
    final scope = PiChannelModels(
      const ModelChannels(
        channels: [
          ModelChannel(id: 'legacy', name: 'Legacy', piModelProvider: 'dsh-go-ds', models: ['a'], uses: {'acp:pi'}),
          ModelChannel(id: 'direct', name: 'Direct', piModelProvider: 'openai', models: ['b'], uses: {'acp:pi'}),
        ],
      ),
    );
    expect(scope.allows('dsh-go-legacy/a'), isFalse);
    expect(scope.allows('dsh-go-ds/a'), isTrue);
    expect(scope.allows('dsh-go-ds/b'), isFalse);
    expect(scope.allows('openai/a'), isFalse);
    expect(scope.allows('openai/b'), isTrue);
    expect(scope.allows('other/a'), isTrue);
    expect(scope.offOnly('dsh-go-ds/a'), isTrue);
    expect(scope.offOnly('openai/b'), isFalse);
    expect(scope.offOnly('other/a'), isFalse);
    expect(scope.offOnly('dsh-go-legacy/a'), isFalse);
  });

  test('only new chats gain configured models absent from the last live catalog', () {
    final scope = PiChannelModels(channels);
    const keep = AgentOption(id: 'dsh-go-alpha/gpt-4o', label: 'ACP name', description: 'ACP hint');
    const learned = [
      keep,
      AgentOption(id: 'dsh-go-alpha/removed', label: 'Removed'),
      AgentOption(id: 'external/gpt-4o', label: 'External'),
    ];
    final fresh = scope.forNewChat(learned);
    expect(fresh.map((m) => m.id), [
      'dsh-go-alpha/gpt-4o',
      'external/gpt-4o',
      'dsh-go-alpha/org/model-v1',
      'dsh-go-slot-only/deepseek/r1',
    ]);
    expect(fresh.first, same(keep));
    expect(fresh[2].label, 'org/model-v1 (Alpha)');
    expect(scope.filter(learned), [keep, learned.last]);
  });

  test('Pi endpoint efforts depend on the exact configured model, not the previous login', () {
    final scope = PiChannelModels(
      const ModelChannels(
        channels: [
          ModelChannel(
            id: 'ant',
            name: 'Ant',
            models: ['org/flash', 'plain'],
            uses: {'acp:pi'},
            piReasoningModels: ['org/flash'],
          ),
          ModelChannel(id: 'other', name: 'Other', models: ['org/flash'], uses: {'acp:pi'}),
        ],
      ),
    );
    const old = [AgentOption(id: 'max', label: 'Max')];
    final endpoint = scope.endpointFor('dsh-go-ant/org/flash')!;
    expect(endpoint.model, 'org/flash');
    expect(endpoint.compatibleEffort('max'), 'max');
    expect(endpoint.compatibleEffort('unsupported'), isNull);
    expect(endpoint.compatibleEffort('high'), 'high');
    expect(scope.defaultEfforts('dsh-go-ant/org/flash', old).map((e) => e.id), [
      'off',
      'minimal',
      'low',
      'medium',
      'high',
      'xhigh',
      'max',
    ]);
    expect(scope.defaultEfforts('dsh-go-other/org/flash', old).single.id, 'off');
    expect(scope.defaultEfforts('other/org/flash', old), same(old));
    expect(scope.endpointFor('dsh-go-ant/plain')!.compatibleEffort('off'), 'off');
    expect(scope.endpointFor('dsh-go-ant/plain')!.compatibleEffort('low'), isNull);
  });

  test('a removed Pi model cannot reuse the old effort list', () {
    const levels = [AgentOption(id: 'off', label: 'Off'), AgentOption(id: 'high', label: 'High')];
    final scope = PiChannelModels(channels);
    expect(scope.defaultEfforts('dsh-go-alpha/unlisted', levels), isEmpty);
    expect(scope.defaultEfforts('dsh-go-alpha/gpt-4o', levels), [levels.first]);
    expect(scope.defaultEfforts('other/gpt-4o', levels), same(levels));
  });

  test('empty channels block all dsh-go models while preserving external Pi logins', () {
    final scope = PiChannelModels(const ModelChannels(channels: [], targets: []));
    expect(scope.allows('dsh-go-alpha/gpt-4o'), isFalse);
    expect(scope.allows('dsh-go-slot-only/deepseek/r1'), isFalse);
    expect(scope.allows('openai/gpt-4o'), isTrue);
  });
}
