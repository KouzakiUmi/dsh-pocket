import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'model_channels_state.dart';

/// Pi may advertise older models until its process restarts. A selection
/// belongs to one provider, even when another channel has the same model id.
final class PiChannelModels {
  PiChannelModels(ModelChannels channels) {
    for (final channel in channels.channels) {
      if (!channel.uses.contains('acp:pi')) continue;
      final provider = channel.piModelProvider ?? 'dsh-go-${channel.id}';
      final ids = channel.models.isEmpty ? <String>[?channel.modelSlots['default']] : channel.models;
      if (ids.isEmpty) continue;
      _models[provider] = ids.toSet();
      // Pocket writes these exact provider/model pairs into Pi's models.json.
      // A built-in login must advertise its own catalog before we offer it.
      if (provider.startsWith('dsh-go-')) {
        _endpoints[provider] = channel;
        final reasoning = channel.piReasoningModels.toSet();
        for (final id in _models[provider]!) {
          if (!reasoning.contains(id)) _offOnly.add('$provider/$id');
        }
      }
    }
  }

  final _models = <String, Set<String>>{};
  final _endpoints = <String, ModelChannel>{};
  final _offOnly = <String>{};

  // Only Pocket endpoints declare this here. Do not infer capabilities for
  // a built-in provider, an independent login or an already running session.
  bool offOnly(String? id) => _offOnly.contains(id);

  ModelChannel? endpointFor(String? id) {
    if (id == null || !allows(id)) return null;
    final slash = id.indexOf('/');
    return slash < 0 ? null : _endpoints[id.substring(0, slash)];
  }

  // Pi's getSupportedThinkingLevels for a custom endpoint without a
  // thinkingLevelMap. The live session still has to confirm the pick.
  static const _off = AgentOption(id: 'off', label: 'Off');
  static const _reasoning = [
    _off,
    AgentOption(id: 'minimal', label: 'Minimal'),
    AgentOption(id: 'low', label: 'Low'),
    AgentOption(id: 'medium', label: 'Medium'),
    AgentOption(id: 'high', label: 'High'),
  ];

  List<AgentOption> defaultEfforts(String? id, List<AgentOption> learned) {
    if (id != null && !allows(id)) return const [];
    if (endpointFor(id) == null) return learned;
    if (!offOnly(id)) return _reasoning;
    return [learned.where((e) => e.id == 'off').firstOrNull ?? _off];
  }

  /// Only a new chat can rely on newly configured endpoints. A running
  /// process may still be using the catalog loaded before the channel edit.
  List<AgentOption> forNewChat(List<AgentOption> learned) {
    final options = <String, AgentOption>{
      for (final option in learned)
        if (allows(option.id)) option.id: option,
    };
    for (final MapEntry(key: provider, value: channel) in _endpoints.entries) {
      for (final model in _models[provider]!) {
        final id = '$provider/$model';
        options[id] ??= AgentOption(id: id, label: '$model (${channel.name})');
      }
    }
    return options.values.toList(growable: false);
  }

  bool allows(String id) {
    final slash = id.indexOf('/');
    final provider = slash < 0 ? id : id.substring(0, slash);
    final enabled = _models[provider];
    if (enabled == null) return !provider.startsWith('dsh-go-');
    return slash >= 0 && enabled.contains(id.substring(slash + 1));
  }

  List<AgentOption> filter(List<AgentOption> models) =>
      models.where((option) => allows(option.id)).toList(growable: false);
}

final piChannelModelsProvider = Provider.autoDispose<PiChannelModels?>((ref) {
  final channels = ref.watch(modelChannelsProvider);
  if (channels.hasValue && channels.value == null) return null; // Older host.
  return PiChannelModels(channels.value ?? const ModelChannels());
});
