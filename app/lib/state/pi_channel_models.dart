import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'agent_settings_target.dart';
import 'model_channels_state.dart';

/// One explicitly configured model. Live ACP capabilities take precedence
/// after session creation, even when the channel has since been edited.
final class PiEndpointModel {
  const PiEndpointModel(this.channel, this.model, this.reasoning);

  final ModelChannel channel;
  final String model;
  final bool reasoning;

  // Mirrors the extended thinkingLevelMap written by putPiEndpoint.
  // Running sessions always use the actual levels advertised by ACP.
  static const _off = AgentOption(id: 'off', label: 'Off');
  static const _reasoning = [
    _off,
    AgentOption(id: 'minimal', label: 'Minimal'),
    AgentOption(id: 'low', label: 'Low'),
    AgentOption(id: 'medium', label: 'Medium'),
    AgentOption(id: 'high', label: 'High'),
    AgentOption(id: 'xhigh', label: 'XHigh'),
    AgentOption(id: 'max', label: 'Max'),
  ];

  List<AgentOption> get efforts => reasoning ? _reasoning : const [_off];

  String? compatibleEffort(String? effort) => efforts.any((level) => level.id == effort) ? effort : null;
}

/// Pi may advertise older models until its process restarts. A selection
/// belongs to one provider, even when another channel has the same model id.
final class PiChannelModels {
  PiChannelModels(ModelChannels channels) {
    for (final channel in channels.channels) {
      if (!channel.uses.contains('acp:pi')) continue;
      final provider = channel.piModelProvider ?? 'dsh-go-${channel.id}';
      final ids = channel.models.isEmpty ? <String>[?channel.modelSlots['default']] : channel.models;
      if (ids.isEmpty) continue;
      if (provider.startsWith('dsh-go-')) {
        final reasoning = channel.piReasoningModels.toSet();
        _endpoints[provider] = {
          for (final model in ids) model: PiEndpointModel(channel, model, reasoning.contains(model)),
        };
      } else {
        _logins[provider] = (channel: channel, models: ids.toSet());
      }
    }
  }

  final _logins = <String, ({ModelChannel channel, Set<String> models})>{};
  final _endpoints = <String, Map<String, PiEndpointModel>>{};

  PiEndpointModel? endpointFor(String? id) {
    if (id == null || !id.startsWith('dsh-go-')) return null;
    final slash = id.indexOf('/');
    return slash < 0 ? null : _endpoints[id.substring(0, slash)]?[id.substring(slash + 1)];
  }

  bool offOnly(String? id) => endpointFor(id)?.reasoning == false;

  List<AgentOption> defaultEfforts(String? id, List<AgentOption> learned) {
    if (id == null) return learned;
    if (id.startsWith('dsh-go-')) return endpointFor(id)?.efforts ?? const [];
    return allows(id) ? learned : const [];
  }

  /// Only a new chat can rely on newly configured endpoints. A running
  /// process may still be using the catalog loaded before the channel edit.
  List<AgentOption> forNewChat(List<AgentOption> learned) {
    final options = <String, AgentOption>{
      for (final option in learned)
        if (allows(option.id)) option.id: option,
    };
    for (final MapEntry(key: provider, value: endpoints) in _endpoints.entries) {
      for (final PiEndpointModel(:model, :channel) in endpoints.values) {
        final id = '$provider/$model';
        options[id] ??= AgentOption(id: id, label: '$model (${channel.name})');
      }
    }
    for (final MapEntry(key: provider, value: login) in _logins.entries) {
      for (final model in login.models) {
        final id = '$provider/$model';
        options[id] ??= AgentOption(id: id, label: '$model (${login.channel.name})');
      }
    }
    return options.values.toList(growable: false);
  }

  bool allows(String id) {
    if (id.startsWith('dsh-go-')) return endpointFor(id) != null;
    final slash = id.indexOf('/');
    final provider = slash < 0 ? id : id.substring(0, slash);
    final enabled = _logins[provider];
    if (enabled == null) return true;
    return slash >= 0 && enabled.models.contains(id.substring(slash + 1));
  }

  List<AgentOption> filter(List<AgentOption> models) =>
      models.where((option) => allows(option.id)).toList(growable: false);
}

/// Hosts predating shared channels store Pi's custom providers in
/// models.json. The API strips the provider prefix and joins the model IDs.
ModelChannel piEndpointChannel(AgentApiKey key) => ModelChannel(
  id: key.id,
  name: key.name,
  models: [
    for (final id in (key.model ?? '').split(','))
      if (id.trim().isNotEmpty) id.trim(),
  ],
  uses: const {'acp:pi'},
);

final piChannelModelsProvider = Provider.autoDispose<PiChannelModels?>((ref) {
  final channels = ref.watch(modelChannelsProvider);
  if (channels.asData case AsyncData(value: null)) {
    final target = ref.watch(agentSettingsTargetProvider);
    if (target == null || !target.connection.client.canReachAgentBackends) return null;
    final legacy = ref.watch(agentApiKeysProvider('acp:pi'));
    // Only an unsupported operation can fall back to the learned catalog.
    // A failed refresh must not resurrect a retired endpoint.
    if (legacy.isLoading || legacy.hasError) return PiChannelModels(const ModelChannels());
    final keys = legacy.asData?.value;
    if (keys == null || keys.backend != 'acp:pi') return null;
    return PiChannelModels(
      ModelChannels(
        channels: [
          for (final key in keys.keys)
            if (key.id.isNotEmpty) piEndpointChannel(key),
        ],
      ),
    );
  }
  return PiChannelModels(channels.value ?? const ModelChannels());
});
