import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/app_mode_state.dart';
import '../settings/settings_widgets.dart';

/// One word per mode, for the startup switch.
String appModeShortLabel(L10n l10n, AppMode mode) => switch (mode) {
  AppMode.work => l10n.modeWork,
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
    void choose(AppMode mode) => unawaited(ref.read(appModeProvider.notifier).setStartup(mode));
    return SettingsSegmentTile<AppMode>(
      title: l10n.modeStartup,
      segments: [for (final mode in modes) PillSegment(mode, appModeShortLabel(l10n, mode))],
      selected: selected,
      onReselect: hidden ? choose : null,
      onChanged: choose,
    );
  }
}
