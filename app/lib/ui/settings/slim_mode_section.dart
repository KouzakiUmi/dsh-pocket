// 设置 › 界面 › 精简模式: one switch per part of the app it can put away
// (lib/state/slim_mode_state.dart). First run's step names them the same way
// (ui/onboarding/slim_step.dart).

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../personal_build.dart';
import '../../state/android_features.dart';
import '../../state/slim_mode_state.dart';
import '../common/native_panel_host.dart';
import '../theme/app_icons.dart';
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
          _NativeSlimModeSwitches(slim: slim)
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

class _NativeSlimModeSwitches extends ConsumerStatefulWidget {
  const _NativeSlimModeSwitches({required this.slim});

  final SlimModeState slim;

  @override
  ConsumerState<_NativeSlimModeSwitches> createState() => _NativeSlimModeSwitchesState();
}

class _NativeSlimModeSwitchesState extends ConsumerState<_NativeSlimModeSwitches> {
  int _viewEpoch = 1;
  int _revision = 0;
  bool _current = true;

  void _newAttempt() {
    _viewEpoch++;
    _revision = 0;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_current && current) _newAttempt();
    _current = current;
  }

  Future<void> _handleAction(MethodCall call) async {
    if (!mounted || call.method != 'toggle') return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isActive || !route.isCurrent) return;
    final args = call.arguments;
    if (args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _viewEpoch) return;
    final seq = args['seq'];
    final id = args['id'];
    final shown = args['shown'];
    if (seq is! int || seq != _revision + 1 || id is! String || shown is! bool) return;
    final feature = SlimModeState.choices.asNameMap()[id];
    final slim = ref.read(slimModeProvider);
    if (feature == null || !slim.loaded) return;
    setState(() => _revision = seq);
    if (slim.shows(feature) == shown) return;
    Feel.toggle(shown);
    await ref.read(slimModeProvider.notifier).show(feature, shown);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    return NativePanelHost(
      viewType: 'dsh/native/slim_mode',
      autoResize: true,
      initialHeight: SettingsMetrics.rowHeightTwoLine * SlimModeState.choices.length,
      errorKey: const ValueKey('native-slim-mode-error'),
      retryKey: const ValueKey('native-slim-mode-retry'),
      errorMessage: l10n.commonFailedTryAgain,
      onRetry: () => setState(_newAttempt),
      onAction: _handleAction,
      model: {
        'viewEpoch': _viewEpoch,
        'revision': _revision,
        'loaded': widget.slim.loaded,
        'rows': [
          for (final feature in SlimModeState.choices)
            {
              'id': feature.name,
              'title': feature.title(l10n),
              'detail': feature.detail(l10n),
              'icon': feature.icon.codePoint,
              'shown': widget.slim.shows(feature),
            },
        ],
        'fg': colors.onSurface.toARGB32(),
        'muted': colors.onSurfaceVariant.toARGB32(),
        'accent': colors.primary.toARGB32(),
        'onAccent': colors.onPrimary.toARGB32(),
        'track': colors.outlineVariant.toARGB32(),
        'thumb': colors.outline.toARGB32(),
        'divider': colors.outlineVariant.toARGB32(),
      },
    );
  }
}
