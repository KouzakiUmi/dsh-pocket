import 'dart:async';

import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/state/notify_state.dart' show notifyPrefsProvider;
import 'package:dsh_app/state/quick_panel_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/settings/search/settings_search_page.dart' show RecentSearches, recentSearchesProvider;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

// Leave the real setters in place, without loading credentials or starting the engine.
class _ReadySettings extends SettingsController {
  @override
  AppSettings build() => const AppSettings(loaded: true);
}

class _SlowStore extends InMemorySharedPreferencesStore {
  _SlowStore() : super.withData({});

  final release = Completer<void>();
  int writes = 0;
  bool failFirst = false;

  @override
  Future<bool> setValue(String type, String key, Object value) async {
    if (++writes == 1) {
      await release.future;
      if (failFirst) throw StateError('write failed');
    }
    return super.setValue(type, key, value);
  }
}

void main() {
  late ProviderContainer container;
  late _SlowStore store;
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    final previous = SharedPreferencesStorePlatform.instance;
    store = _SlowStore();
    SharedPreferencesStorePlatform.instance = store;
    container = ProviderContainer(overrides: [settingsProvider.overrideWith(_ReadySettings.new)]);
    addTearDown(() {
      if (!store.release.isCompleted) store.release.complete();
      container.dispose();
      SharedPreferencesStorePlatform.instance = previous;
    });
  });

  Future<void> changeTwice(Future<void> Function(bool first) change) async {
    final first = change(true);
    await pumpEventQueue();
    expect(store.writes, 1);
    final second = change(false);
    await pumpEventQueue();
    store.release.complete();
    await Future.wait([first, second]);
    // Read back the backing store rather than the preferences plugin's cache.
    await (await SharedPreferences.getInstance()).reload();
  }

  test('a slow font write cannot restore an earlier interface family', () async {
    final settings = container.read(settingsProvider.notifier);
    await changeTwice((first) => settings.setUiFont(first ? UiFontChoice.sourceHan : UiFontChoice.system));
    expect(container.read(settingsProvider).uiFont, UiFontChoice.system);
    expect((await SharedPreferences.getInstance()).getString('ui_font'), 'system');
  });

  test('a slow font write cannot restore an earlier code family', () async {
    final settings = container.read(settingsProvider.notifier);
    await changeTwice((first) => settings.setMonoFont(first ? MonoFontChoice.maple : MonoFontChoice.system));
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.system);
    expect((await SharedPreferences.getInstance()).getString('mono_font'), 'system');
  });

  test('a slow size write cannot restore an earlier chat scale', () async {
    final settings = container.read(settingsProvider.notifier);
    await changeTwice((first) => settings.setChatTextScale(first ? 1.25 : 0.875));
    expect(container.read(settingsProvider).chatTextScale, 0.875);
    expect((await SharedPreferences.getInstance()).getDouble('chat_text_scale'), 0.875);
  });

  test('a failed interface font save does not block a later save or a different font', () async {
    final settings = container.read(settingsProvider.notifier);
    store.failFirst = true;
    final first = expectLater(settings.setUiFont(UiFontChoice.sourceHan), throwsStateError);
    await pumpEventQueue();
    final second = settings.setUiFont(UiFontChoice.system);
    final code = settings.setMonoFont(MonoFontChoice.maple);
    await pumpEventQueue();
    expect(container.read(settingsProvider).monoFont, MonoFontChoice.maple);
    store.release.complete();
    await Future.wait([first, second, code]);
    final prefs = await SharedPreferences.getInstance();
    await prefs.reload();
    expect(prefs.getString('ui_font'), 'system');
    expect(prefs.getString('mono_font'), 'maple');
  });

  void checkToggle(
    String key,
    Future<void> Function(bool) Function(SettingsController) setter,
    bool Function(AppSettings) read,
  ) {
    test('a slow write cannot restore an earlier $key toggle', () async {
      await changeTwice(setter(container.read(settingsProvider.notifier)));
      expect(read(container.read(settingsProvider)), isFalse);
      expect((await SharedPreferences.getInstance()).getBool(key), isFalse);
    });
  }

  checkToggle('visual_replies', (s) => s.setVisualReplies, (s) => s.visualReplies);
  checkToggle('fold_completed_turns', (s) => s.setFoldCompletedTurns, (s) => s.foldCompletedTurns);
  checkToggle('web_phone_layout', (s) => s.setWebPhoneLayout, (s) => s.webPhoneLayout);
  checkToggle('hardware_enter_sends', (s) => s.setHardwareEnterSends, (s) => s.hardwareEnterSends);
  checkToggle('chat_suggestions', (s) => s.setChatSuggestions, (s) => s.chatSuggestions);

  test('a slow settings search save cannot remove a newer search', () async {
    final recent = container.read(recentSearchesProvider.notifier);
    await changeTwice((first) => recent.add(first ? '字号' : '通知'));
    expect(container.read(recentSearchesProvider), ['通知', '字号']);
    expect((await SharedPreferences.getInstance()).getStringList(RecentSearches.key), ['通知', '字号']);
  });

  test('opening a result before recent searches load keeps older history', () async {
    store.release.complete();
    await store.setValue('StringList', 'flutter.${RecentSearches.key}', ['字体', '通知', '首页']);
    final recent = container.read(recentSearchesProvider.notifier);
    await recent.add(' 通知 ');
    expect(container.read(recentSearchesProvider), ['通知', '字体', '首页']);
    expect((await SharedPreferences.getInstance()).getStringList(RecentSearches.key), ['通知', '字体', '首页']);
  });

  test('a slow write cannot re-enable notifications after they are disabled', () async {
    final controller = container.read(notifyPrefsProvider.notifier);
    await changeTwice(controller.setEnabled);
    expect(container.read(notifyPrefsProvider).enabled, isFalse);
    expect((await SharedPreferences.getInstance()).getBool('notify_enabled'), isFalse);
  });

  test('a slow write cannot restore an earlier startup mode', () async {
    final controller = container.read(appModeProvider.notifier);
    await changeTwice((first) => controller.setStartup(first ? AppMode.tavern : AppMode.work));
    expect(container.read(appModeProvider).startup, AppMode.work);
    expect((await SharedPreferences.getInstance()).getString(AppModeController.key), 'work');
  });

  test('a slow swipe write cannot turn off a re-enabled quick panel', () async {
    final quick = container.read(quickPanelProvider.notifier);
    await quick.loaded;
    await changeTwice((first) => quick.setSwipe(!first));
    expect(container.read(quickPanelProvider).swipe, isTrue);
    expect((await SharedPreferences.getInstance()).getBool(QuickPanelController.swipeKey), isTrue);
  });
}
