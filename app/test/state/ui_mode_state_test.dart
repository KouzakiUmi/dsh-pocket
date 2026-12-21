import 'dart:async';

import 'package:dsh_app/state/ui_mode_state.dart';
import 'package:dsh_app/ui/web/web_target.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

class _SlowHomeStore extends InMemorySharedPreferencesStore {
  _SlowHomeStore() : super.withData({});

  final started = Completer<void>();
  final release = Completer<void>();

  @override
  Future<bool> setValue(String type, String key, Object value) async {
    if (!started.isCompleted) {
      started.complete();
      await release.future;
    }
    return super.setValue(type, key, value);
  }
}

Future<UiModeState> _loaded(ProviderContainer c) async {
  c.read(uiModeProvider);
  for (var i = 0; i < 20 && !c.read(uiModeProvider).loaded; i++) {
    await Future<void>.delayed(Duration.zero);
  }
  return c.read(uiModeProvider);
}

void main() {
  test('a new install starts native', () async {
    SharedPreferences.setMockInitialValues({});
    final c = ProviderContainer();
    addTearDown(c.dispose);
    expect(c.read(uiModeProvider).loaded, isFalse);
    final state = await _loaded(c);
    expect(state.mode, UiMode.native);
    expect(state.web, isFalse);
  });

  test('the choice is kept and the next launch opens straight into it', () async {
    SharedPreferences.setMockInitialValues({});
    final first = ProviderContainer();
    await _loaded(first);
    await first.read(uiModeProvider.notifier).set(UiMode.web);
    expect(first.read(uiModeProvider).mode, UiMode.web);
    first.dispose();
    expect((await SharedPreferences.getInstance()).getString(UiModeController.key), 'web');

    final next = ProviderContainer();
    addTearDown(next.dispose);
    expect((await _loaded(next)).mode, UiMode.web);
  });

  test('switching back before the web choice finishes writing keeps the native home on relaunch', () async {
    SharedPreferences.setMockInitialValues({});
    final previous = SharedPreferencesStorePlatform.instance;
    final store = _SlowHomeStore();
    SharedPreferencesStorePlatform.instance = store;
    addTearDown(() {
      if (!store.release.isCompleted) store.release.complete();
      SharedPreferencesStorePlatform.instance = previous;
    });
    final c = ProviderContainer();
    addTearDown(c.dispose);
    await _loaded(c);
    final controller = c.read(uiModeProvider.notifier);
    final web = controller.set(UiMode.web);
    await store.started.future;
    final native = controller.set(UiMode.native);
    expect(c.read(uiModeProvider).mode, UiMode.native);
    await pumpEventQueue();
    store.release.complete();
    await Future.wait([web, native]);

    await (await SharedPreferences.getInstance()).reload();
    final next = ProviderContainer();
    addTearDown(next.dispose);
    expect((await _loaded(next)).mode, UiMode.native);
  });

  test('an unknown stored value falls back to native', () async {
    SharedPreferences.setMockInitialValues({UiModeController.key: 'holo'});
    final c = ProviderContainer();
    addTearDown(c.dispose);
    expect((await _loaded(c)).mode, UiMode.native);
  });

  test('a switch made while the store is read stands', () async {
    SharedPreferences.setMockInitialValues({UiModeController.key: 'native'});
    final c = ProviderContainer();
    addTearDown(c.dispose);
    c.read(uiModeProvider);
    await c.read(uiModeProvider.notifier).set(UiMode.web);
    await Future<void>.delayed(Duration.zero);
    expect(c.read(uiModeProvider).mode, UiMode.web);
  });

  test('a web open request is taken once; a newer one stays', () {
    final c = ProviderContainer();
    addTearDown(c.dispose);
    final open = c.read(webOpenProvider.notifier);
    open.request(const DshWebTarget(sessionId: 'a'));
    final first = c.read(webOpenProvider)!;
    open.request(const DshWebTarget(newSession: true));
    open.taken(first);
    expect(c.read(webOpenProvider)!.target.newSession, isTrue);
    open.taken(c.read(webOpenProvider)!);
    expect(c.read(webOpenProvider), isNull);
  });
}
