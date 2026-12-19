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
      if (ids.isNotEmpty) _models[provider] = ids.toSet();
    }
  }

  final _models = <String, Set<String>>{};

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
