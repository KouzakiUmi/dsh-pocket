import 'dart:async';

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/app_mode_state.dart';
import '../../state/slim_mode_state.dart';
import '../settings/native_settings_list.dart';
import '../settings/settings_widgets.dart';

/// One word per mode, for the startup switch.
String appModeShortLabel(L10n l10n, AppMode mode) => switch (mode) {
  AppMode.work => l10n.modeWork,
  AppMode.companion => l10n.modeCompanionShort,
  AppMode.tavern => l10n.tavernTitle,
};

/// Shared by interface settings and the mode sheet. A hidden startup mode
/// stays stored until the user explicitly picks a visible replacement.
class StartupModeTile extends ConsumerWidget {
  const StartupModeTile({super.key, required this.modes});

  final List<AppMode> modes;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final startup = ref.watch(appModeProvider);
    final hidden = !modes.contains(startup.startup);
    final selected = hidden ? AppMode.work : startup.startup;
    if (ref.watch(operatingSystemProvider) != 'android') {
      void choose(AppMode mode) => unawaited(ref.read(appModeProvider.notifier).setStartup(mode));
      return SettingsSegmentTile<AppMode>(
        title: l10n.modeStartup,
        segments: [for (final mode in modes) PillSegment(mode, appModeShortLabel(l10n, mode))],
        selected: selected,
        onReselect: hidden ? choose : null,
        onChanged: choose,
      );
    }

    return NativeSettingsList(nativePanel(context, ref, modes));
  }

  static NativeSettingsPanel nativePanel(BuildContext context, WidgetRef ref, List<AppMode> modes) {
    final l10n = context.l10n;
    final startup = ref.watch(appModeProvider);
    final hidden = !modes.contains(startup.startup);
    final selected = hidden ? AppMode.work : startup.startup;
    final (:track, :thumb) = SegmentedPill.fills(Theme.of(context));
    final loaded = ref.watch(slimModeProvider.select((s) => s.loaded)) && startup.loaded;
    return NativeSettingsPanel(
      name: 'startup_mode',
      method: 'select',
      segmented: true,
      rows: [
        for (final mode in modes) {'id': mode.name, 'title': appModeShortLabel(l10n, mode)},
      ],
      options: {
        'title': l10n.modeStartup,
        'loaded': loaded,
        'selected': selected.name,
        'reselectWork': hidden,
        'track': track.toARGB32(),
        'thumb': thumb.toARGB32(),
      },
      onAction: (id, _) {
        final slim = ref.read(slimModeProvider);
        final current = ref.read(appModeProvider);
        // Visibility can change before the next frame updates the native list.
        if (!loaded || !slim.loaded || !current.loaded || !listEquals(modes, slim.modes)) return null;
        final mode = modes.asNameMap()[id];
        if (mode == null || current.startup == mode) return null;
        if (mode != selected) Feel.tick();
        return ref.read(appModeProvider.notifier).setStartup(mode);
      },
    );
  }
}
