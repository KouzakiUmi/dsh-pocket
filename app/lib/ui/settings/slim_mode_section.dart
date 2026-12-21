// 设置 › 界面 › 精简模式: one switch per part of the app it can put away
// (lib/state/slim_mode_state.dart). First run's step names them the same way
// (ui/onboarding/slim_step.dart).

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../personal_build.dart';
import '../../state/android_features.dart';
import '../../state/slim_mode_state.dart';
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import 'native_settings_list.dart';
import 'settings_widgets.dart';

extension SlimFeatureText on SlimFeature {
  IconData get icon => switch (this) {
    SlimFeature.companion => AppIcons.companionRoom,
    SlimFeature.tavern => AppIcons.tavern,
    SlimFeature.pets => AppIcons.pet,
    SlimFeature.community => AppIcons.community,
    SlimFeature.workshop => AppIcons.workshop,
  };

  String title(L10n l10n) => switch (this) {
    SlimFeature.companion => l10n.companionTitle,
    SlimFeature.tavern => l10n.tavernTitle,
    SlimFeature.pets => l10n.slimPets,
    SlimFeature.community => l10n.hubSettingsCommunity,
    SlimFeature.workshop => l10n.workshopTitle,
  };

  /// One line on what goes with it.
  String detail(L10n l10n) => switch (this) {
    SlimFeature.companion => l10n.slimCompanionDetail,
    SlimFeature.tavern => l10n.slimTavernDetail,
    SlimFeature.pets => l10n.slimPetsDetail,
    SlimFeature.community => l10n.slimCommunityDetail,
    SlimFeature.workshop => l10n.workshopSubtitle,
  };
}

/// ```
///   精简模式
///   ╭──────────────────────────────────╮
///   │ ♡  伙伴小屋                 (●)  │
///   │    她的房间、常驻和门廊            │
///   │ ▢  酒馆                     (●)  │
///   │ ☺  桌宠                     ( )  │
///   │ ⚇  社区                     (●)  │
///   ╰──────────────────────────────────╯
///   开着的才会出现。关掉的会从侧栏、设置和小技巧里收起…
/// ```
class SlimModeSection extends ConsumerWidget {
  const SlimModeSection({super.key});

  static NativeSettingsPanel nativePanel(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final slim = ref.watch(slimModeProvider);
    final colors = Theme.of(context).colorScheme;
    return NativeSettingsPanel(
      name: 'slim_mode',
      method: 'toggle',
      rows: [
        for (final feature in SlimModeState.choices)
          {
            'id': feature.name,
            'title': feature.title(l10n),
            'detail': feature.detail(l10n),
            'icon': feature.icon.codePoint,
            'shown': slim.shows(feature),
          },
      ],
      options: {
        'loaded': slim.loaded,
        'switchStyle': ?nativeSwitchStyle(context),
        'onAccent': colors.onPrimary.toARGB32(),
        'track': colors.outlineVariant.toARGB32(),
        'thumb': colors.outline.toARGB32(),
      },
      onAction: (id, args) {
        final feature = SlimModeState.choices.asNameMap()[id];
        final shown = args['shown'];
        final current = ref.read(slimModeProvider);
        if (feature == null || shown is! bool || !current.loaded) return null;
        if (current.shows(feature) == shown) return Future<void>.value();
        Feel.toggle(shown);
        return ref.read(slimModeProvider.notifier).show(feature, shown);
      },
    );
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final slim = ref.watch(slimModeProvider);
    return SettingsSection(
      title: l10n.slimTitle,
      spot: Spots.slimMode,
      footer: Text(workOnly ? l10n.pocketSlimFooter : l10n.slimFooter),
      children: [
        if (ref.watch(operatingSystemProvider) == 'android')
          NativeSettingsList(nativePanel(context, ref))
        else
          for (final feature in SlimModeState.choices)
            SettingsSwitchTile(
              key: ValueKey('slim-${feature.name}'),
              icon: feature.icon,
              tinted: false,
              title: feature.title(l10n),
              subtitle: feature.detail(l10n),
              value: slim.shows(feature),
              onChanged: slim.loaded
                  ? (shown) => unawaited(ref.read(slimModeProvider.notifier).show(feature, shown))
                  : null,
            ),
      ],
    );
  }
}
