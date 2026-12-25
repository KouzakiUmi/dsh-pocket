import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'native_session_provider.dart';

/// Sample only an existing bridge. Opening diagnostics must never start a
/// lifetime, replace a channel handler or cause a follow to reconnect.
final nativeSessionStatsProvider = FutureProvider.autoDispose<int?>((ref) async {
  if (!ref.exists(nativeSessionBridgeProvider)) return 0;
  try {
    return await ref.read(nativeSessionBridgeProvider).subscriptionCount().timeout(const Duration(seconds: 3));
  } catch (_) {
    return null;
  }
});
