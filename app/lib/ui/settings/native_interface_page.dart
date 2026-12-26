import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../personal_build.dart';
import '../engine_settings/native_engine_fields.dart';
import '../../state/engine_settings_state.dart';
import '../../state/quick_panel_state.dart';
import '../../state/settings_state.dart';
import '../../state/slim_mode_state.dart';
import '../../state/ui_mode_state.dart';
import '../modes/startup_mode_tile.dart';
import '../shell/quick_panel.dart';
import '../web/dsh_web_launcher.dart';
import 'index/spots.dart';
import 'interface_page.dart';
import 'native_settings_page.dart';
import 'quick_panel_items_sheet.dart';
import 'slim_mode_section.dart';
import 'table_tint_section.dart';
import 'ui_mode_section.dart';

/// Android owns the whole viewport. Dart supplies translated data, validates
/// callbacks and forwards accepted changes to the existing preference owners.
class NativeInterfacePage extends ConsumerStatefulWidget {
  const NativeInterfacePage({super.key});

  @override
  ConsumerState<NativeInterfacePage> createState() => _NativeInterfacePageState();
}

class _NativeInterfacePageState extends ConsumerState<NativeInterfacePage> {
  int _scope = 1;
  final _feel = Listenable.merge([Feel.prefs, Feel.fineMotor]);
  SettingsEditSession? _editor;
  @override
  void initState() {
    super.initState();
    _feel.addListener(_refresh);
  }

  void _refresh() => setState(() {});

  @override
  void dispose() {
    _feel.removeListener(_refresh);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final data = NativeSettingsData(l);
    final settings = ref.watch(settingsProvider);
    final prefs = ref.read(settingsProvider.notifier);
    final quick = ref.watch(quickPanelProvider);
    final modes = ref.watch(slimModeProvider).modes;
    final feel = Feel.prefs.value;
    final fine = Feel.fineMotor.value;
    final engine = ref.watch(engineSettingsProvider).value;
    if (_editor != null && (!_editor!.active || engine == null)) _scope++;
    _editor = engine == null ? null : ref.read(engineSettingsProvider.notifier).edit(engine);
    final groups = [
      data.panel(
        SlimModeSection.nativePanel(context, ref),
        l.slimTitle,
        spot: Spots.slimMode,
        footer: workOnly ? l.pocketSlimFooter : l.slimFooter,
      ),
      if (modes.length > 1) data.panel(StartupModeTile.nativePanel(context, ref, modes), l.modeSheetTitle),
      data.panel(UiModeSection.nativePanel(context, ref), l.hubInterfaceHome, spot: Spots.uiMode),
      data.group('start', l.hubStartPage, [
        data.toggle(
          Spots.chatSuggestions,
          l.hubChatSuggestionsHint,
          settings.chatSuggestions,
          prefs.setChatSuggestions,
        ),
      ]),
      data.group('web', l.commonWeb, [
        data.link(Spots.openWeb.id, Spots.openWeb.title(l), () {
          if (ref.read(uiModeProvider).mode == UiMode.web) {
            Navigator.of(context, rootNavigator: true).popUntil((route) => route.isFirst);
          } else {
            openDshWeb(context, ref);
          }
        }, spot: Spots.openWeb),
        data.toggle(
          Spots.webPhoneLayout,
          l.hubSettingsWebPhoneLayoutHint,
          settings.webPhoneLayout,
          prefs.setWebPhoneLayout,
        ),
      ], spot: Spots.webApp),
      data.group('chat', l.hubSettingsChat, [
        data.toggle(
          Spots.hardwareEnterSends,
          l.hubHardwareEnterSendsHint,
          settings.hardwareEnterSends,
          prefs.setHardwareEnterSends,
        ),
      ]),
      data.group('feedback', l.feelSection, [
        data.toggle(Spots.feelHaptics, l.feelHapticsHint, feel.haptics, (v) {
          final save = Feel.set(Feel.prefs.value.copyWith(haptics: v));
          if (v) Feel.haptic(Haptic.on);
          return save;
        }),
        data.toggle(
          Spots.feelStreamHaptics,
          fine ? l.feelStreamHapticsHint : l.feelStreamHapticsCoarse,
          feel.haptics && feel.streamHaptics && fine,
          !feel.haptics || !fine
              ? null
              : (v) async {
                  if (Feel.prefs.value.haptics && Feel.fineMotor.value) {
                    await Feel.set(Feel.prefs.value.copyWith(streamHaptics: v));
                  }
                },
        ),
        data.toggle(Spots.feelSounds, l.feelSoundsHint, feel.sounds, (v) {
          final save = Feel.set(Feel.prefs.value.copyWith(sounds: v));
          if (v) Feel.cue(Cue.on);
          return save;
        }),
      ]),
      data.group('quick', l.hubQuickPanel, [
        data.switchRow(
          'quick-panel-swipe',
          l.hubQuickPanelSwipe,
          l.hubQuickPanelSwipeHint,
          quick.swipe,
          ref.read(quickPanelProvider.notifier).setSwipe,
        ),
        data.link(
          'quick-panel-items',
          l.hubQuickPanelItems,
          () => unawaited(showQuickPanelItems(context)),
          detail: quick.items.isEmpty
              ? l.hubQuickPanelItemsNone
              : quick.items.map((d) => d.label(l)).join(l.shellListSeparator),
        ),
      ], spot: Spots.quickPanel),
      data.panel(TableTintSection.nativePanel(context, ref), l.hubTableTint, spot: Spots.tableTint),
      if (engine != null) ...nativeEngineGroups(context, ref, data, engine, _editor!, webInterfaceGroups(l)),
    ];
    return NativeSettingsPage(title: l.hubSettingsInterface, data: data, groups: groups, scope: _scope);
  }
}
