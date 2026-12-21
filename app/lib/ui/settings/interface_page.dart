// 界面: 精简模式 (which parts of the app show), which home the app opens to
// (原生 / 网页), the native start page, then everything about the
// web app — opening it once, its phone layout, and the display and sending
// preferences the official General settings keep on the host's engine (only
// the web app reads them; they were 通用设置).

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../desktop/platform.dart';
import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/app_mode_state.dart';
import '../../state/engine_settings_state.dart';
import '../../state/quick_panel_state.dart';
import '../../state/settings_state.dart';
import '../../state/slim_mode_state.dart';
import '../../state/ui_mode_state.dart';
import '../engine_settings/namespace_copy.dart';
import '../modes/mode_switch.dart';
import '../engine_settings/schema_form.dart';
import '../shell/page_frame.dart';
import '../shell/quick_panel.dart';
import '../theme/app_icons.dart';
import '../web/dsh_web_launcher.dart';
import 'quick_panel_items_sheet.dart';
import 'settings_widgets.dart';
import 'slim_mode_section.dart';
import 'table_tint_section.dart';

SchemaFieldSpec _field(String ns, String key) => SchemaFieldSpec(ns, [key], copy: copyOf(ns, [key]));

class InterfacePage extends ConsumerWidget {
  const InterfacePage({super.key});

  /// The web app's settings on the host's engine.
  static const namespaces = ['ui-settings', 'ui-chat', 'ui-conversation'];

  /// The new home takes over from the bottom of the stack (this page closes
  /// with the rest; the way back is the new home).
  static void choose(BuildContext context, WidgetRef ref, UiMode mode) {
    if (mode == ref.read(uiModeProvider).mode) return;
    Navigator.of(context, rootNavigator: true).popUntil((route) => route.isFirst);
    unawaited(ref.read(uiModeProvider.notifier).set(mode));
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final mode = ref.watch(uiModeProvider.select((s) => s.mode));
    final settings = ref.watch(settingsProvider);
    final engine = ref.watch(engineSettingsProvider).value;
    final quickPanel = ref.watch(quickPanelProvider);
    final startup = ref.watch(appModeProvider.select((s) => s.startup));
    final modes = ref.watch(slimModeProvider.select((s) => s.modes));
    final os = ref.watch(operatingSystemProvider);
    final desktop = isDesktop;
    final sounds = os != 'ohos';
    return AppPage.list(
      title: l10n.hubSettingsInterface,
      children: [
        const SlimModeSection(),
        // Nothing to choose with 伙伴 and 酒馆 both put away.
        if (modes.length > 1)
          SettingsSection(
            title: l10n.modeSheetTitle,
            children: [
              SettingsSegmentTile<AppMode>(
                key: const ValueKey('interface-startup-mode'),
                title: l10n.modeStartup,
                segments: [for (final m in modes) PillSegment(m, appModeShortLabel(l10n, m))],
                selected: modes.contains(startup) ? startup : AppMode.work,
                // 工作 stands in for a mode put away: tapping it makes it the choice.
                onReselect: modes.contains(startup)
                    ? null
                    : (m) => unawaited(ref.read(appModeProvider.notifier).setStartup(m)),
                onChanged: (m) => unawaited(ref.read(appModeProvider.notifier).setStartup(m)),
              ),
            ],
          ),
        SettingsSection(
          title: l10n.hubInterfaceHome,
          spot: Spots.uiMode,
          children: [
            for (final m in UiMode.values)
              Semantics(
                checked: m == mode,
                inMutuallyExclusiveGroup: true,
                child: SettingsTile(
                  key: ValueKey('ui-mode-${m.name}'),
                  title: m.label,
                  subtitle: m == UiMode.web ? l10n.hubInterfaceWebHint : null,
                  trailing: SizedBox.square(
                    dimension: 32,
                    child: Icon(m == mode ? AppIcons.radioOn : AppIcons.radioOff, size: 24),
                  ),
                  onTap: () => choose(context, ref, m),
                ),
              ),
          ],
        ),
        SettingsSection(
          title: l10n.hubStartPage,
          children: [
            SettingsSwitchTile(
              spot: Spots.chatSuggestions,
              subtitle: l10n.hubChatSuggestionsHint,
              value: settings.chatSuggestions,
              onChanged: (v) => unawaited(ref.read(settingsProvider.notifier).setChatSuggestions(v)),
            ),
          ],
        ),
        SettingsSection(
          title: l10n.commonWeb,
          spot: Spots.webApp,
          children: [
            SettingsTile(
              spot: Spots.openWeb,
              // The active host's DSH Web; in 网页模式 it is the home underneath.
              onTap: () => mode == UiMode.web
                  ? Navigator.of(context, rootNavigator: true).popUntil((route) => route.isFirst)
                  : openDshWeb(context, ref),
            ),
            if (!desktop)
              SettingsSwitchTile(
                spot: Spots.webPhoneLayout,
                subtitle: l10n.hubSettingsWebPhoneLayoutHint,
                value: settings.webPhoneLayout,
                onChanged: (v) => unawaited(ref.read(settingsProvider.notifier).setWebPhoneLayout(v)),
              ),
          ],
        ),
        SettingsSection(
          title: l10n.hubSettingsChat,
          children: [
            SettingsSwitchTile(
              spot: Spots.hardwareEnterSends,
              title: desktop ? l10n.desktopEnterSends : null,
              subtitle: desktop ? l10n.desktopEnterSendsHint : l10n.hubHardwareEnterSendsHint,
              value: settings.hardwareEnterSends,
              onChanged: (v) => unawaited(ref.read(settingsProvider.notifier).setHardwareEnterSends(v)),
            ),
          ],
        ),
        ValueListenableBuilder(
          valueListenable: Feel.prefs,
          builder: (context, feel, _) => SettingsSection(
            title: desktop ? l10n.desktopSoundsSection : l10n.feelSection,
            children: [
              if (!desktop) ...[
                SettingsSwitchTile(
                  spot: Spots.feelHaptics,
                  subtitle: l10n.feelHapticsHint,
                  value: feel.haptics,
                  onChanged: (v) {
                    unawaited(Feel.set(feel.copyWith(haptics: v)));
                    // The tile's own tick came while they were still off (its sound was heard).
                    if (v) Feel.haptic(Haptic.on);
                  },
                ),
                // A rotor motor plays none of the faint, quick beats: say why the row is off.
                ValueListenableBuilder<bool>(
                  valueListenable: Feel.fineMotor,
                  builder: (context, fine, _) => SettingsSwitchTile(
                    spot: Spots.feelStreamHaptics,
                    subtitle: fine ? l10n.feelStreamHapticsHint : l10n.feelStreamHapticsCoarse,
                    value: feel.haptics && feel.streamHaptics && fine,
                    onChanged: feel.haptics && fine
                        ? (v) => unawaited(Feel.set(feel.copyWith(streamHaptics: v)))
                        : null,
                  ),
                ),
              ],
              // HarmonyOS has no player for them yet.
              if (sounds) ...[
                SettingsSwitchTile(
                  spot: Spots.feelSounds,
                  // Android's play on the media stream, iOS's are system sounds (lib/feel/feel.dart).
                  subtitle: desktop
                      ? l10n.desktopFeelSoundsHint
                      : os == 'ios'
                      ? l10n.feelSoundsHintIos
                      : l10n.feelSoundsHint,
                  value: feel.sounds,
                  onChanged: (v) {
                    unawaited(Feel.set(feel.copyWith(sounds: v)));
                    // The tile's own sound came while they were still off (heard if they are loaded).
                    if (v) Feel.cue(Cue.on);
                  },
                ),
              ],
            ],
          ),
        ),
        if (!desktop)
          SettingsSection(
            title: l10n.hubQuickPanel,
            spot: Spots.quickPanel,
            children: [
              SettingsSwitchTile(
                key: const ValueKey('quick-panel-swipe'),
                title: l10n.hubQuickPanelSwipe,
                subtitle: l10n.hubQuickPanelSwipeHint,
                value: quickPanel.swipe,
                onChanged: (v) => unawaited(ref.read(quickPanelProvider.notifier).setSwipe(v)),
              ),
              SettingsTile(
                key: const ValueKey('quick-panel-items'),
                title: l10n.hubQuickPanelItems,
                subtitle: quickPanel.items.isEmpty
                    ? l10n.hubQuickPanelItemsNone
                    : quickPanel.items.map((d) => d.label(l10n)).join(l10n.shellListSeparator),
                onTap: () => unawaited(showQuickPanelItems(context)),
              ),
            ],
          ),
        const TableTintSection(),
        // The host's own: only once it has said what it keeps.
        if (engine != null && namespaces.any(engine.served))
          ...schemaFormGroups([
            SchemaFormSection(
              title: l10n.engineGeneralWebDisplay,
              footer: l10n.engineGeneralWebOnlyHint,
              fields: [
                _field('ui-settings', 'enabled'),
                _field('ui-chat', 'transcriptView'),
                _field('ui-chat', 'collapseTiming'),
                _field('ui-chat', 'foldedReplies'),
                _field('ui-chat', 'performanceUsage'),
              ],
            ),
            SchemaFormSection(
              title: l10n.engineGeneralWebSending,
              footer: l10n.engineGeneralWebOnlyHint,
              fields: [
                _field('ui-conversation', 'busyEnter'),
                _field('ui-chat', 'linkOpening'),
                _field('ui-conversation', 'maxConcurrentFileUploads'),
              ],
            ),
          ], settings: engine),
      ],
    );
  }
}
