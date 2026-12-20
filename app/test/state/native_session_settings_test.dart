import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

const _key = 'nativeSession.enabled';
const _remoteKey = 'nativeRemoteSession.enabled';

class _Store extends SharedPreferencesStorePlatform {
  final values = <String, Object>{'flutter.$_key': false};
  bool failRead = false;
  bool refuse = true;
  bool fail = false;

  @override
  Future<bool> clear() => throw UnsupportedError('Unexpected clear');

  @override
  Future<bool> remove(String key) async {
    values.remove(key);
    return true;
  }

  @override
  Future<Map<String, Object>> getAll() async {
    if (failRead) throw StateError('preferences unavailable');
    return Map.of(values);
  }

  @override
  Future<bool> setValue(String valueType, String key, Object value) async {
    values[key] = value;
    if (fail) throw StateError('could not save');
    return !refuse;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    final store = SharedPreferencesStorePlatform.instance;
    addTearDown(() {
      SharedPreferences.resetStatic();
      SharedPreferencesStorePlatform.instance = store;
    });
  });

  test('missing values use the build default, malformed values fail closed', () async {
    SharedPreferences.setMockInitialValues({});
    expect(await loadNativeSessionEnabled(), NativeSessionBridge.enabled);
    SharedPreferences.setMockInitialValues({_key: 'true'});
    expect(await loadNativeSessionEnabled(), isFalse);
  });

  for (final initial in [true, false]) {
    test('changing the choice from $initial only affects the next launch', () async {
      SharedPreferences.setMockInitialValues({_key: initial});
      final enabled = await loadNativeSessionEnabled();
      expect(enabled, initial);
      final container = ProviderContainer(overrides: [nativeSessionEnabledProvider.overrideWithValue(enabled)]);
      addTearDown(container.dispose);
      expect(container.read(nativeSessionPreferenceProvider), initial);
      final notifier = container.read(nativeSessionPreferenceProvider.notifier);
      final saving = notifier.setEnabled(!initial);
      expect(await notifier.setEnabled(initial), isFalse);
      expect(await saving, isTrue);
      expect(container.read(nativeSessionEnabledProvider), initial);
      expect(container.read(nativeSessionPreferenceProvider), !initial);
      SharedPreferences.resetStatic();
      expect(await loadNativeSessionEnabled(), !initial);
    });
  }

  test('an unreadable store fails closed and an explicit off persists after recovery', () async {
    final store = _Store()..failRead = true;
    store.values['flutter.$_key'] = true;
    SharedPreferences.resetStatic();
    SharedPreferencesStorePlatform.instance = store;
    final initial = await loadNativeSessionEnabled();
    expect(initial, isFalse);
    final container = ProviderContainer(overrides: [nativeSessionEnabledProvider.overrideWithValue(initial)]);
    addTearDown(container.dispose);
    store.failRead = false;
    store.refuse = false;
    expect(await container.read(nativeSessionPreferenceProvider.notifier).setEnabled(false), isTrue);
    SharedPreferences.resetStatic();
    expect(await loadNativeSessionEnabled(), isFalse);
  });

  for (final previous in <bool?>[null, false, true]) {
    test('rejected writes restore the previous preference ($previous) and allow retry', () async {
      final store = _Store();
      if (previous == null) {
        store.values.clear();
      } else {
        store.values['flutter.$_key'] = previous;
      }
      SharedPreferences.resetStatic();
      SharedPreferencesStorePlatform.instance = store;
      final initial = previous ?? NativeSessionBridge.enabled;
      final container = ProviderContainer(overrides: [nativeSessionEnabledProvider.overrideWithValue(initial)]);
      addTearDown(container.dispose);
      final notifier = container.read(nativeSessionPreferenceProvider.notifier);
      for (final fail in [false, true]) {
        store.fail = fail;
        expect(await notifier.setEnabled(!initial), isFalse);
        expect(container.read(nativeSessionPreferenceProvider), initial);
        expect(await loadNativeSessionEnabled(), initial);
        expect(store.values['flutter.$_key'], previous);
        SharedPreferences.resetStatic();
        expect(await loadNativeSessionEnabled(), initial);
      }
      store.fail = false;
      store.refuse = false;
      expect(await notifier.setEnabled(!initial), isTrue);
      SharedPreferences.resetStatic();
      expect(await loadNativeSessionEnabled(), !initial);
    });
  }

  test('remote preference defaults off, ignores local opt-in, and fails closed on corrupt or unreadable data', () async {
    SharedPreferences.setMockInitialValues({_key: true});
    expect(await loadNativeSessionEnabled(), isTrue);
    expect(await loadNativeRemoteSessionEnabled(), isFalse);

    SharedPreferences.setMockInitialValues({_key: true, _remoteKey: 'true'});
    expect(await loadNativeRemoteSessionEnabled(), isFalse);

    final store = _Store()..failRead = true;
    store.values['flutter.$_key'] = true;
    store.values['flutter.$_remoteKey'] = true;
    SharedPreferences.resetStatic();
    SharedPreferencesStorePlatform.instance = store;
    expect(await loadNativeRemoteSessionEnabled(), isFalse);
  });

  test('remote preference saves independently, only affects next launch, and rolls back on failure', () async {
    final store = _Store();
    store.values['flutter.$_key'] = true;
    SharedPreferences.resetStatic();
    SharedPreferencesStorePlatform.instance = store;
    final container = ProviderContainer(
      overrides: [
        nativeSessionEnabledProvider.overrideWithValue(true),
        nativeRemoteSessionEnabledProvider.overrideWithValue(false),
      ],
    );
    addTearDown(container.dispose);
    final remote = container.read(nativeRemoteSessionPreferenceProvider.notifier);
    expect(container.read(nativeRemoteSessionPreferenceProvider), isFalse);

    for (final fail in [false, true]) {
      store.fail = fail;
      expect(await remote.setEnabled(true), isFalse);
      expect(container.read(nativeRemoteSessionPreferenceProvider), isFalse);
      expect(store.values['flutter.$_remoteKey'], isNull);
      expect(store.values['flutter.$_key'], isTrue);
    }

    store.fail = false;
    store.refuse = false;
    final saving = remote.setEnabled(true);
    expect(await remote.setEnabled(false), isFalse);
    expect(await saving, isTrue);
    expect(container.read(nativeRemoteSessionEnabledProvider), isFalse);
    expect(container.read(nativeRemoteSessionPreferenceProvider), isTrue);
    expect(container.read(nativeSessionEnabledProvider), isTrue);
    SharedPreferences.resetStatic();
    expect(await loadNativeRemoteSessionEnabled(), isTrue);
    expect(await loadNativeSessionEnabled(), isTrue);
  });
}
