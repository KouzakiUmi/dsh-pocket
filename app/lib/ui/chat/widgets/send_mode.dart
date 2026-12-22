// How a message sent while a turn runs should land (插话 / 停下先处理 / 排队),
// or more dictated into it first (接着说): the sheet a long press on send opens, or the glass toolbar that rises above
// the composer instead where `AppMotion.dynamicToolbar` is on. DSH's chat and
// an external agent's share both.

import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../../../state/chat_state.dart' show SendMode;
import '../../common/app_sheet.dart';
import '../../common/edge_fade.dart';
import '../../common/native_action_panel.dart';
import '../../common/pressable.dart';
import '../../common/sheet_title_bar.dart';
import '../../settings/settings_widgets.dart' show SettingsTile;
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../native_composer_key.dart';
import '../native_composer_strip.dart';

/// The ways a message can land on a running DSH turn.
const allSendModes = {SendMode.steer, SendMode.interrupt, SendMode.queue};

/// The send-mode sheet, offering [modes] and, with [onDictate], 接着说; null
/// when it was closed without picking a mode.
Future<SendMode?> showSendModeSheet(
  BuildContext context, {
  Set<SendMode> modes = allSendModes,
  VoidCallback? onDictate,
}) => showAppSheet<SendMode>(
  context,
  builder: (sheet) {
    final l = sheet.l10n;
    final rows = [
      for (final (mode, icon, title, subtitle) in [
        (SendMode.steer, AppIcons.steer, l.chatSteer, l.chatSteerHint),
        (SendMode.interrupt, AppIcons.interrupt, l.chatInterruptAndSend, l.chatInterruptHint),
        (SendMode.queue, AppIcons.queued, l.chatQueue, l.chatQueueHint),
      ])
        if (modes.contains(mode)) PanelAction(title, () => Navigator.pop(sheet, mode), icon: icon, hint: subtitle),
      if (onDictate != null)
        PanelAction(
          l.chatDictateMore,
          () {
            Navigator.pop(sheet);
            onDictate();
          },
          icon: AppIcons.voice,
          hint: l.chatDictateMoreHint,
        ),
    ];
    return SafeArea(
      top: false,
      child: usesNativeComposer(sheet)
          ? NativeActionPanel(title: l.chatSendMode, groups: [PanelActionGroup(rows)])
          : Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SheetTitleBar(l.chatSendMode),
                SheetGroup(
                  margin: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                  children: [
                    for (final row in rows)
                      SettingsTile(
                        tinted: false,
                        chevron: false,
                        icon: row.icon,
                        title: row.label,
                        subtitle: row.hint,
                        onTap: row.onTap,
                      ),
                  ],
                ),
                const SizedBox(height: 20),
              ],
            ),
    );
  },
);

/// Compact floating glass capsule expanded directly above the composer when
/// long-pressing send during a running turn (gated by `AppMotion.dynamicToolbar`).
class SendModeToolbar extends StatelessWidget {
  const SendModeToolbar({super.key, required this.onPick, this.modes = allSendModes, this.onDictate, this.scope});

  final ValueChanged<SendMode> onPick;
  // Only the local binding changes when another draft offers the same modes.
  final Object? scope;

  /// The ways offered: an agent that cannot be told mid-turn has no 插话.
  final Set<SendMode> modes;

  /// 「接着说」; null leaves it out.
  final VoidCallback? onDictate;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dsh = DshColors.of(context);
    final quiet = colors.onSurfaceVariant;
    final items = [
      for (final (mode, icon, label, hint, color) in [
        (SendMode.steer, AppIcons.steer, l10n.chatSteer, l10n.chatSteerHint, colors.primary),
        (SendMode.interrupt, AppIcons.interrupt, l10n.chatInterruptAndSend, l10n.chatInterruptHint, dsh.warning),
        (SendMode.queue, AppIcons.queued, l10n.chatQueue, l10n.chatQueueHint, quiet),
      ])
        if (modes.contains(mode)) (mode.name, icon, label, hint, color, mode == SendMode.steer, () => onPick(mode)),
      if (onDictate case final onDictate?)
        ('dictate', AppIcons.voice, l10n.chatDictateMore, l10n.chatDictateMoreHint, quiet, false, onDictate),
    ];
    return Align(
      alignment: AlignmentDirectional.centerEnd,
      child: Semantics(
        container: true,
        label: l10n.chatSendMode,
        child: GlassSurface(
          key: const ValueKey('send-mode-toolbar'),
          tier: GlassTier.chrome,
          stadium: true,
          padding: const EdgeInsets.all(5),
          child: usesNativeComposer(context)
              ? NativeComposerStrip(
                  mode: 'modes',
                  height: (MediaQuery.textScalerOf(context).scale(13) * 1.35 + 12).clamp(36, double.infinity),
                  items: [
                    for (final (id, icon, label, hint, iconColor, highlight, onTap) in items)
                      ComposerStripItem(
                        (scope, id),
                        label,
                        icon,
                        hint: hint,
                        tint: iconColor,
                        fill: highlight ? colors.primary.withValues(alpha: .1) : Colors.transparent,
                        onOpen: onTap,
                      ),
                  ],
                )
              : Material(
                  type: MaterialType.transparency,
                  child: HorizontalEdgeFade(
                    child: SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        spacing: 4,
                        children: [
                          for (final (id, icon, label, hint, iconColor, highlight, onTap) in items)
                            Tooltip(
                              message: hint,
                              child: Semantics(
                                button: true,
                                label: label,
                                hint: hint,
                                excludeSemantics: true,
                                onTap: onTap,
                                child: Pressable(
                                  child: InkWell(
                                    key: ValueKey('send-mode-$id'),
                                    customBorder: const StadiumBorder(),
                                    onTap: onTap,
                                    child: Container(
                                      constraints: const BoxConstraints(minHeight: 36),
                                      padding: const EdgeInsets.symmetric(horizontal: 12),
                                      decoration: highlight
                                          ? ShapeDecoration(
                                              color: colors.primary.withValues(alpha: 0.1),
                                              shape: const StadiumBorder(),
                                            )
                                          : null,
                                      child: Row(
                                        mainAxisSize: MainAxisSize.min,
                                        spacing: 6,
                                        children: [
                                          Icon(icon, size: 16, color: iconColor),
                                          Text(
                                            label,
                                            maxLines: 1,
                                            softWrap: false,
                                            style: theme.textTheme.labelMedium?.copyWith(
                                              fontSize: 13,
                                              fontWeight: FontWeight.w500,
                                              color: colors.onSurface,
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                  ),
                                ),
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ),
        ),
      ),
    );
  }
}
