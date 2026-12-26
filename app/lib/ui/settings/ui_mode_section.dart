import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/ui_mode_state.dart';
import '../theme/app_icons.dart';
import 'native_settings_list.dart';
import 'settings_widgets.dart';

/// Choose which home is under the settings stack. ModeHome handles the
/// conversation handoff when the web interface takes over.
class UiModeSection extends ConsumerWidget {
  const UiModeSection({super.key});

  static Future<void> _choose(BuildContext context, WidgetRef ref, UiMode mode) {
    final controller = ref.read(uiModeProvider.notifier);
    Navigator.of(context, rootNavigator: true).popUntil((route) => route.isFirst);
    return controller.set(mode);
  }

  static NativeSettingsPanel nativePanel(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final current = ref.watch(uiModeProvider);
    return NativeSettingsPanel(
      name: 'ui_mode',
      method: 'select',
      options: {'loaded': current.loaded, 'selected': current.mode.name},
      rows: [
        for (final mode in UiMode.values)
          {'id': mode.name, 'title': mode.label(l10n), 'detail': mode == UiMode.web ? l10n.hubInterfaceWebHint : ''},
      ],
      onAction: (id, _) {
        final mode = UiMode.values.asNameMap()[id];
        final latest = ref.read(uiModeProvider);
        if (mode == null || !latest.loaded || latest.mode == mode) return null;
        Feel.tap();
        return _choose(context, ref, mode);
      },
    );
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final current = ref.watch(uiModeProvider);
    return SettingsSection(
      title: l10n.hubInterfaceHome,
      spot: Spots.uiMode,
      children: [
        if (ref.watch(operatingSystemProvider) == 'android')
          NativeSettingsList(nativePanel(context, ref))
        else
          for (final mode in UiMode.values)
            Semantics(
              checked: mode == current.mode,
              inMutuallyExclusiveGroup: true,
              child: SettingsTile(
                key: ValueKey('ui-mode-${mode.name}'),
                title: mode.label(l10n),
                subtitle: mode == UiMode.web ? l10n.hubInterfaceWebHint : null,
                trailing: SizedBox.square(
                  dimension: 32,
                  child: Icon(mode == current.mode ? AppIcons.radioOn : AppIcons.radioOff, size: 24),
                ),
                onTap: () {
                  if (mode != ref.read(uiModeProvider).mode) unawaited(_choose(context, ref, mode));
                },
              ),
            ),
      ],
    );
  }
}
