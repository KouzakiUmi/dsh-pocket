import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'native_session_bridge.dart';
import 'native_session_provider.dart';

const _preferenceKey = 'nativeSession.enabled';
const _remotePreferenceKey = 'nativeRemoteSession.enabled';

Future<bool> _loadNativeSessionEnabled(String key, {required bool defaultValue}) async {
  try {
    final prefs = await SharedPreferences.getInstance();
    return prefs.getBool(key) ?? defaultValue;
  } catch (_) {
    return false;
  }
}

/// Read once before creating the root ProviderScope. A corrupt preference must
/// never opt a device into the experimental path.
Future<bool> loadNativeSessionEnabled() =>
    _loadNativeSessionEnabled(_preferenceKey, defaultValue: NativeSessionBridge.enabled);

/// Read once before creating the root ProviderScope. Remote native reads have no
/// compile-time default and are never implied by the local preference.
Future<bool> loadNativeRemoteSessionEnabled() => _loadNativeSessionEnabled(_remotePreferenceKey, defaultValue: false);

/// Immutable for this launch, even for chats opened after a settings change.
final nativeSessionEnabledProvider = Provider<bool>((ref) => NativeSessionBridge.enabled);

/// Immutable for this launch; always defaults off without an explicit opt-in.
final nativeRemoteSessionEnabledProvider = Provider<bool>((ref) => false);

/// The saved choice for the next launch. Keep it separate from the active read
/// source so a settings change can't interrupt a pending send or approval.
final nativeSessionPreferenceProvider = NotifierProvider<NativeSessionPreference, bool>(NativeSessionPreference.new);

/// The saved remote-read choice for the next launch, independent from local.
final nativeRemoteSessionPreferenceProvider = NotifierProvider<NativeRemoteSessionPreference, bool>(
  NativeRemoteSessionPreference.new,
);

abstract class _NativeSessionPreference extends Notifier<bool> {
  String get _key;
  Provider<bool> get _enabledProvider;
  bool _saving = false;

  @override
  bool build() => ref.read(_enabledProvider);

  Future<bool> setEnabled(bool value) async {
    if (_saving) return false;
    _saving = true;
    try {
      final prefs = await SharedPreferences.getInstance();
      final previous = prefs.get(_key);
      try {
        if (await prefs.setBool(_key, value)) {
          if (ref.mounted) state = value;
          return true;
        }
      } catch (_) {
        // As with a refused write, the in-memory preference may have changed.
      }
      // Restore the cache as well as the previous choice on a best-effort basis.
      if (previous == null) {
        await prefs.remove(_key);
      } else {
        await prefs.setBool(_key, previous == true);
      }
      return false;
    } catch (_) {
      return false;
    } finally {
      _saving = false;
    }
  }
}

class NativeSessionPreference extends _NativeSessionPreference {
  @override
  String get _key => _preferenceKey;

  @override
  Provider<bool> get _enabledProvider => nativeSessionEnabledProvider;
}

class NativeRemoteSessionPreference extends _NativeSessionPreference {
  @override
  String get _key => _remotePreferenceKey;

  @override
  Provider<bool> get _enabledProvider => nativeRemoteSessionEnabledProvider;
}

/// Sample only an existing bridge. Opening diagnostics must never start a
/// lifetime, replace a channel handler or cause a follow to reconnect.
final nativeSessionStatsProvider = FutureProvider.autoDispose<int?>((ref) async {
  final enabled = ref.watch(nativeSessionEnabledProvider);
  final remoteEnabled = ref.watch(nativeRemoteSessionEnabledProvider);
  if ((!enabled && !remoteEnabled) || !ref.exists(nativeSessionBridgeProvider)) return 0;
  try {
    return await ref.read(nativeSessionBridgeProvider).subscriptionCount().timeout(const Duration(seconds: 3));
  } catch (_) {
    return null;
  }
});
