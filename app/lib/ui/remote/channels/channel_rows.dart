// The rows of one agent's route choice: its official sign-in first, then the
// channels that fit it, each a radio of the same group (an agent that holds
// several at once, pi, ticks as many as it likes). A channel's ⋯ has what
// else can be done to it: edit, test, remove.
//
// ```
//   ╭ ◎  官方登录（OAuth）  [使用中]      ● 已登录  ✓ ╮
//   │    账号订阅，额度归官方                           │
//   │ D  DeepSeek  [网关]                       ⋯  ◯ │
//   ╰    api.deepseek.com · Anthropic · …9f3c          ╯
// ```

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../chat/agent/agent_mark.dart';
import '../../common/app_sheet.dart';
import '../../common/list_page_row.dart';
import '../../common/native_action_panel.dart';
import '../../common/sheet_title_bar.dart';
import '../../common/status_chip.dart';
import '../../providers/provider_widgets.dart' show Monogram, SelectionTick;
import '../../providers/providers_page.dart' show LoginCapsule;
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../agent_sign_in_page.dart' show AgentRowSpinner;
import 'channel_bits.dart';

/// The agent's own sign-in, always first and never hidden by a channel: its
/// real state, the check when new chats use it, 「登录」 when it needs one.
class OfficialLoginRow extends StatelessWidget {
  const OfficialLoginRow({
    super.key,
    required this.target,
    required this.selected,
    required this.busy,
    required this.onSelect,
    required this.onSignIn,
  });

  final ModelChannelTarget target;
  final bool selected;
  final bool busy;
  final VoidCallback? onSelect;
  final VoidCallback? onSignIn;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    final (tone, word) = channelOauthState(l10n, target.oauth);
    final missing = target.oauth == 'missing';
    return Semantics(
      selected: selected,
      inMutuallyExclusiveGroup: !target.many,
      child: ListPageRow(
        key: const ValueKey('channel-official'),
        leading: AgentMark(id: target.backend, label: target.label),
        title: l10n.channelOfficialTitle,
        badge: selected ? ChannelTag(l10n.channelInUse, accent: true) : null,
        subtitle: channelOauthSource(l10n, target.oauthDetail) ?? l10n.channelOfficialHint,
        trailing: busy
            ? const AgentRowSpinner()
            : Row(
                mainAxisSize: MainAxisSize.min,
                spacing: 8,
                children: [
                  if (missing)
                    LoginCapsule(onPressed: onSignIn)
                  else ...[
                    AnimatedStatusDot(tone: tone, size: 7),
                    Text(word, style: Theme.of(context).textTheme.bodySmall?.copyWith(color: colors.textTertiary)),
                  ],
                  if (!target.many) SelectionTick(checked: selected),
                ],
              ),
        chevron: false,
        // pi signs in per service: its own page has them. Off a channel, a tap
        // goes back to the official route even before signing in (「登录」 is
        // its own button); on it, the only thing left is to sign in.
        onTap: target.many
            ? onSignIn
            : !selected
            ? onSelect
            : missing
            ? onSignIn
            : null,
      ),
    );
  }
}

/// One channel of the agent's choice.
class ChannelRow extends StatelessWidget {
  const ChannelRow({
    super.key,
    required this.channel,
    required this.selected,
    required this.busy,
    required this.onSelect,
    required this.onMore,
    this.actions = true,
    this.translated = false,
    this.probe,
  });

  final ModelChannel channel;
  final bool selected;
  final bool busy;
  final VoidCallback? onSelect;
  final VoidCallback? onMore;

  /// Whether the ⋯ is there at all (the quick sheet only switches).
  final bool actions;

  /// Reached through the gateway translating the agent's protocol.
  final bool translated;

  /// The last probe's line, in place of the summary while it is fresh.
  final String? probe;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    return Semantics(
      selected: selected,
      child: ListPageRow(
        key: ValueKey('channel-row-${channel.id}'),
        leading: Monogram(channel.name),
        title: channel.name,
        badge: ChannelTags([
          ChannelTag(channelTransportLabel(l10n, channel.transport)),
          if (translated) ChannelTag(l10n.channelTranslated),
        ]),
        subtitle: probe ?? channelSummary(channel),
        subtitleMaxLines: 2,
        trailing: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (actions) ...[
              IconButton(
                key: ValueKey('channel-more-${channel.id}'),
                tooltip: l10n.channelActions,
                visualDensity: VisualDensity.compact,
                color: colors.textTertiary,
                icon: const Icon(AppIcons.more, size: 20),
                onPressed: onMore,
              ),
              const SizedBox(width: 4),
            ],
            if (busy) const AgentRowSpinner() else SelectionTick(checked: selected),
          ],
        ),
        chevron: false,
        onTap: onSelect,
      ),
    );
  }
}

/// What can be done to a channel besides switching to it.
enum ChannelAction { edit, test, remove }

/// [current] retires a native menu when the owning view's host, snapshot or
/// route moved on while the sheet was open.
Future<ChannelAction?> showChannelActions(BuildContext context, ModelChannel channel, {bool Function()? current}) {
  return showAppSheet<ChannelAction>(
    context,
    isScrollControlled: true,
    builder: (_) => _ChannelActionsSheet(channel: channel, current: current),
  );
}

class _ChannelActionsSheet extends ConsumerStatefulWidget {
  const _ChannelActionsSheet({required this.channel, this.current});

  final ModelChannel channel;
  final bool Function()? current;

  @override
  ConsumerState<_ChannelActionsSheet> createState() => _ChannelActionsSheetState();
}

class _ChannelActionsSheetState extends ConsumerState<_ChannelActionsSheet> {
  bool _done = false;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final channel = widget.channel;
    if (!ref.watch(nativeActionsProvider)) {
      return SafeArea(
        top: false,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(channel.name),
            ListPageCard(
              children: [
                ListPageRow(
                  icon: AppIcons.edit,
                  title: l10n.channelEdit,
                  chevron: false,
                  onTap: () => Navigator.pop(context, ChannelAction.edit),
                ),
                ListPageRow(
                  icon: AppIcons.running,
                  title: l10n.channelProbe,
                  subtitle: l10n.channelProbeHint,
                  chevron: false,
                  onTap: () => Navigator.pop(context, ChannelAction.test),
                ),
                ListPageRow(
                  icon: AppIcons.delete,
                  title: l10n.modelChannelRemove,
                  danger: true,
                  chevron: false,
                  onTap: () => Navigator.pop(context, ChannelAction.remove),
                ),
              ],
            ),
            const SizedBox(height: 16),
          ],
        ),
      );
    }

    final host = ref.watch(activeHostProvider);
    final client = ref.watch(activeConnectionProvider.select((c) => c.value?.client));
    bool canPick() =>
        mounted &&
        !_done &&
        ModalRoute.isCurrentOf(context) != false &&
        ref.read(activeHostProvider) == host &&
        identical(ref.read(activeConnectionProvider).value?.client, client) &&
        (widget.current?.call() ?? true);

    void pick(ChannelAction action) {
      if (!canPick()) return;
      _done = true;
      Navigator.pop(context, action);
    }

    return SafeArea(
      top: false,
      child: NativeActionPanel(
        title: channel.name,
        // Repeatable so a rejected tap never latches the one-shot menu; [_done]
        // and the route pop above make a real choice single-use.
        repeatable: true,
        scope: (host, client, channel),
        groups: [
          PanelActionGroup([
            PanelAction(l10n.channelEdit, () => pick(ChannelAction.edit), icon: AppIcons.edit),
            PanelAction(
              l10n.channelProbe,
              () => pick(ChannelAction.test),
              icon: AppIcons.running,
              hint: l10n.channelProbeHint,
            ),
            PanelAction(l10n.modelChannelRemove, () => pick(ChannelAction.remove), icon: AppIcons.delete, danger: true),
          ]),
        ],
      ),
    );
  }
}
