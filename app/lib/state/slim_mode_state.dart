// 精简模式: the parts of the app beyond the chat that a person said they
// won't use, put away. First run asks once, right after 本机 or 远程主机
// (ui/onboarding/slim_step.dart); 设置 › 界面 › 精简模式 changes it after.
//
// Putting a part away takes away its ways in (the drawer, 模式, settings,
// tips, search) and stops what it keeps running; its data stays, so turning
// it back on brings it back as it was. Pocket makes non-work surfaces opt-in.

import 'dart:async';

import '../personal_build.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../companion/companion_residency.dart';
import '../companion/social/social_models.dart' show companionSocialProvider;
import 'app_mode_state.dart';

/// What 精简模式 can put away, in the order it lists them.
enum SlimFeature {
  /// 伙伴小屋: her room, 她一直在, the porch and its neighbours.
  companion,

  /// 酒馆: character cards and stories.
  tavern,

  /// The pet in the chat (not the window over other apps, which 手机操控 and
  /// she share: it has its own switch).
  pets,

  /// 社区: the forum and the groups.
  community,

  /// Community themes and characters, independent of GitHub and the plugin market.
  workshop,
}

class SlimModeState {
  const SlimModeState({this.hidden = defaults, this.loaded = false});
  static const defaults = workOnly
      ? {SlimFeature.companion, SlimFeature.tavern, SlimFeature.pets, SlimFeature.workshop}
      : <SlimFeature>{};
  static const choices = SlimFeature.values;

  /// Put away. Empty: 精简模式 is off and everything shows.
  final Set<SlimFeature> hidden;
  final bool loaded;

  bool get on => hidden.isNotEmpty;

  bool shows(SlimFeature feature) => !hidden.contains(feature);

  /// 工作 always; 伙伴 and 酒馆 while they show.
  bool showsMode(AppMode mode) => switch (mode) {
    AppMode.work => true,
    AppMode.companion => shows(SlimFeature.companion),
    AppMode.tavern => shows(SlimFeature.tavern),
  };

  List<AppMode> get modes => [
    for (final mode in AppMode.values)
      if (showsMode(mode)) mode,
  ];
}

class SlimModeController extends Notifier<SlimModeState> {
  static const key = 'slim_mode.hidden';
  // The old wizard saved [] for its default. It was never consent to enable
  // extra modes. The native engine reads the companion bit before Dart starts.
  static String optInKey(SlimFeature feature) => 'pocket.show.${feature.name}';

  late Future<void> _loaded;
  Future<void> _writes = Future.value();

  /// Done once the stored choice is read (or found unreadable).
  Future<void> get ready => _loaded;

  @override
  SlimModeState build() {
    _loaded = _load();
    return const SlimModeState();
  }

  Future<void> _load() async {
    var hidden = SlimModeState.defaults;
    try {
      final prefs = await SharedPreferences.getInstance();
      final names = SlimFeature.values.asNameMap();
      final stored = prefs.getStringList(key) ?? const <String>[];
      hidden = Set.unmodifiable({
        for (final name in stored)
          if (!SlimModeState.defaults.contains(names[name])) ?names[name],
        for (final feature in SlimModeState.defaults)
          if (prefs.getBool(optInKey(feature)) != true) feature,
      });
    } catch (_) {
      // Missing or unreadable store: use the same defaults as the first frame.
    }
    // A choice made while reading back wins over the stored value.
    if (ref.mounted && !state.loaded) state = SlimModeState(hidden: hidden, loaded: true);
  }

  /// Puts [hidden] away and brings back everything else.
  Future<void> set(Set<SlimFeature> hidden) async {
    final away = hidden.difference(state.hidden);
    final back = state.hidden.difference(hidden);
    state = SlimModeState(hidden: Set.unmodifiable(hidden), loaded: true);
    if (away.contains(SlimFeature.companion)) _companionAway();
    if (back.contains(SlimFeature.companion)) _companionBack();
    // Changes and their service effects are immediate. Serialize storage so
    // an earlier write can't finish after a later choice for the same switch.
    _writes = _writes.then((_) => _persist({...away, ...back}));
    await _writes;
  }

  Future<void> _persist(Set<SlimFeature> changed) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      for (final feature in SlimModeState.defaults) {
        if (!ref.mounted) return;
        if (changed.contains(feature)) {
          await prefs.setBool(optInKey(feature), state.shows(feature));
        }
      }
      if (!ref.mounted) return;
      await prefs.setStringList(key, [
        for (final feature in SlimFeature.values)
          if (state.hidden.contains(feature)) feature.name,
      ]);
    } catch (_) {}
  }

  /// [feature] shown or put away, the rest as they are.
  Future<void> show(SlimFeature feature, bool shown) =>
      set(shown ? state.hidden.difference({feature}) : {...state.hidden, feature});

  /// Her room put away: 她一直在 stops (it is a service of its own, with a
  /// notification), and so does the porch's sync on every return to the app.
  /// Her memories, chats and neighbours stay; 她一直在 is hers to turn on again.
  void _companionAway() {
    final residency = ref.read(companionResidencyProvider);
    if (residency.enabled) unawaited(ref.read(companionResidencyProvider.notifier).setEnabled(false));
    ref.invalidate(companionSocialProvider);
  }

  /// Her room shown again: a porch that stayed open meanwhile catches up on
  /// the syncs it skipped. One that was closed starts on its own when opened.
  void _companionBack() {
    if (ref.exists(companionSocialProvider)) {
      unawaited(ref.read(companionSocialProvider.notifier).sync().catchError((Object _) {}));
    }
  }
}

final slimModeProvider = NotifierProvider<SlimModeController, SlimModeState>(SlimModeController.new);

final companionShownProvider = Provider<bool>((ref) => ref.watch(slimModeProvider).shows(SlimFeature.companion));
final tavernShownProvider = Provider<bool>((ref) => ref.watch(slimModeProvider).shows(SlimFeature.tavern));
final petsShownProvider = Provider<bool>((ref) => ref.watch(slimModeProvider).shows(SlimFeature.pets));
