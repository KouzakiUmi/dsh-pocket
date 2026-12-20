import 'package:dsh_app/state/native_session_bridge.dart';
import 'package:dsh_app/state/native_session_settings.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

const _key = 'nativeSession.enabled';

class _Store extends SharedPreferencesStorePlatform {
  final values = <String, Object>{'flutter.$_key': false};
  bool refuse = true;
  bool fail = false;

  @override
  Future<bool> clear() => throw UnsupportedError('Unexpected clear');

  @override
  Future<bool> remove(String key) => throw UnsupportedError('Unexpected remove');

  @override
  Future<Map<String, Object>> getAll() async => Map.of(values);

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

  test('a rejected or throwing write rolls back the cached choice and allows retry', () async {
    final store = _Store();
    SharedPreferences.resetStatic();
    SharedPreferencesStorePlatform.instance = store;
    final container = ProviderContainer(overrides: [nativeSessionEnabledProvider.overrideWithValue(false)]);
    addTearDown(container.dispose);
    final notifier = container.read(nativeSessionPreferenceProvider.notifier);
    for (final fail in [false, true]) {
      store.fail = fail;
      expect(await notifier.setEnabled(true), isFalse);
      expect(container.read(nativeSessionPreferenceProvider), isFalse);
      expect(await loadNativeSessionEnabled(), isFalse);
      expect(store.values['flutter.$_key'], isFalse);
    }
    store.fail = false;
    store.refuse = false;
    expect(await notifier.setEnabled(true), isTrue);
    expect(await loadNativeSessionEnabled(), isTrue);
  });
}
