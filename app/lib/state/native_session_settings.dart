import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'native_session_bridge.dart';
import 'native_session_provider.dart';

const _preferenceKey = 'nativeSession.enabled';

/// Read once before creating the root ProviderScope. A corrupt preference must
/// never opt a device into the experimental path.
Future<bool> loadNativeSessionEnabled() async {
  try {
    final prefs = await SharedPreferences.getInstance();
    return prefs.getBool(_preferenceKey) ?? NativeSessionBridge.enabled;
  } catch (_) {
    return false;
  }
}

/// Immutable for this launch, even for chats opened after a settings change.
final nativeSessionEnabledProvider = Provider<bool>((ref) => NativeSessionBridge.enabled);

/// The saved choice for the next launch. Keep it separate from the active read
/// source so a settings change can't interrupt a pending send or approval.
final nativeSessionPreferenceProvider = NotifierProvider<NativeSessionPreference, bool>(NativeSessionPreference.new);

class NativeSessionPreference extends Notifier<bool> {
  bool _saving = false;

  @override
  bool build() => ref.read(nativeSessionEnabledProvider);

  Future<bool> setEnabled(bool value) async {
    if (_saving) return false;
    if (state == value) return true;
    _saving = true;
    try {
      final prefs = await SharedPreferences.getInstance();
      final previous = prefs.get(_preferenceKey);
      try {
        if (await prefs.setBool(_preferenceKey, value)) {
          if (ref.mounted) state = value;
          return true;
        }
      } catch (_) {
        // As with a refused write, the in-memory preference may have changed.
      }
      // Restore the cache as well as the previous choice on a best-effort basis.
      if (previous == null) {
        await prefs.remove(_preferenceKey);
      } else {
        await prefs.setBool(_preferenceKey, previous == true);
      }
      return false;
    } catch (_) {
      return false;
    } finally {
      _saving = false;
    }
  }
}

/// Sample only an existing bridge. Opening diagnostics must never start a
/// lifetime, replace a channel handler or cause a follow to reconnect.
final nativeSessionStatsProvider = FutureProvider.autoDispose<int?>((ref) async {
  if (!ref.watch(nativeSessionEnabledProvider) || !ref.exists(nativeSessionBridgeProvider)) return 0;
  try {
    return await ref.read(nativeSessionBridgeProvider).subscriptionCount().timeout(const Duration(seconds: 3));
  } catch (_) {
    return null;
  }
});
