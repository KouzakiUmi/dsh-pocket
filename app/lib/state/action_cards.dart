import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

typedef CardSession = (DshClient, String);

final actionCardViewsProvider = FutureProvider.autoDispose.family<Map<String, Object?>?, CardSession>((_, key) async {
  if (!key.$1.supportsEndpoint('session/projections')) return null;
  final projections = await key.$1.projections(key.$2);
  final raw = projections?.values['actionCards'];
  return raw is Map<String, Object?> ? raw : null;
}, retry: (_, _) => null);

Map<String, Object?>? hostCardEntry(Object? table, String id) {
  if (table is! Map) return null;
  final entry = table[id];
  if (entry is! Map<String, Object?> || entry['cardId'] != id) return null;
  return entry;
}
