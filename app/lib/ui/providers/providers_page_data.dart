import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/account_state.dart';
import '../../state/connection_state.dart';
import '../../state/models_state.dart';
import '../../state/providers_state.dart';
import '../../state/settings_state.dart';
import '../../state/subscriptions_state.dart';

/// 「4 个渠道 · 2 个可用」, prefixed with the remote host's label. Null until
/// the authoritative custom-provider snapshot is available, so figures never
/// jump while a cached list is showing.
String? providersSummary(
  WidgetRef ref,
  HostConnection? conn,
  ProvidersSnapshot? snapshot,
  List<SubscriptionStatus> legacy, {
  required bool hasOfficial,
  required bool officialReady,
}) {
  if (conn == null || snapshot == null) return null;
  final remote = !conn.isLocal;
  final bool deepSeek;
  if (remote) {
    deepSeek = catalogHasDeepSeek(ref.watch(modelCatalogProvider).value);
  } else {
    final account = ref.watch(accountProvider);
    deepSeek = account.signedIn || ref.watch(settingsProvider.select((s) => s.hasApiKey));
  }
  final total = 1 + (hasOfficial ? 1 : 0) + legacy.length + snapshot.providers.length;
  final ready = [
    deepSeek,
    officialReady,
    for (final s in legacy) s.signedIn,
    for (final p in snapshot.providers) snapshot.healthOf(p) == ProviderHealth.ready,
  ].where((ok) => ok).length;
  final counts = appL10n.engineProvidersSummary(total, ready);
  return remote ? '${conn.label} · $counts' : counts;
}

/// The official ChatGPT row is ready only after its route and at least one
/// model are present in the current host's catalog.
bool officialChatGptModelsReady(AsyncValue<ModelCatalog?> catalog) {
  final models = catalog.value;
  if (catalog.isLoading || catalog.hasError || models == null) return false;
  final wire = Subscription.chatgptOfficial.wire;
  return models.routableProviders.contains(wire) &&
      models.groups.any((group) => group.id == wire && group.models.isNotEmpty);
}

/// A remote engine's catalog lists DeepSeek models (account or API Key).
bool catalogHasDeepSeek(ModelCatalog? catalog) =>
    catalog?.groups.any((g) => g.id.startsWith('deepseek') && g.models.isNotEmpty) ?? false;
