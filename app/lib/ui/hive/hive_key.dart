// The way to the hive from every conversation: a key in the chat's header that is always in
// the same place. In a conversation that belongs to a room it leads back to that room; a
// small mark on it says that somebody works, or that somebody waits for the person.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../desktop/platform.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/hive_state.dart';
import '../../state/quick_panel_state.dart';
import '../../state/sessions_state.dart';
import '../../state/settings_state.dart';
import '../agents/header_agents.dart' show HeaderBack;
import '../chat/agent_chat_screen.dart';
import '../chat/chat_screen.dart';
import '../common/smooth_size.dart';
import '../shell/drawer/open_destination.dart';
import '../shell/quick_panel.dart';
import '../wallpaper/wallpaper_backdrop.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'hive_map.dart' show HiveTint;
import 'hive_page.dart';
import 'room_page.dart';
import 'room_side.dart' show RoomSideSheet;

/// Marks a conversation opened from the hive or a room: its way back is one step.
class HiveOver extends InheritedWidget {
  const HiveOver({super.key, required super.child});

  static bool of(BuildContext context) => context.getInheritedWidgetOfExactType<HiveOver>() != null;

  @override
  bool updateShouldNotify(HiveOver oldWidget) => false;
}

/// The conversation the App has in hand, laid over the page it was opened from; 「‹ [from]」
/// in its header and the hive key both lead back there, to where the person was.
Route<void> hiveConversationRoute(String from) => MaterialPageRoute<void>(
  builder: (context) => HiveOver(
    child: Consumer(
      builder: (context, ref, _) {
        final HeaderBack back = (label: from, onTap: () => unawaited(Navigator.of(context).maybePop()));
        final agent = ref.watch(activeAgentBackendProvider) != null;
        final session = agent ? null : ref.watch(currentSessionProvider);
        final conversation = agent || session != null;
        final enabled = ref.watch(quickPanelProvider.select((p) => p.canOpen(conversation: conversation)));
        return RoomSideSheet.member(
          panelWidth: QuickPanel.widthFor(context, conversation: conversation),
          panelBuilder: !enabled
              ? null
              : (motion, close) => QuickPanel(
                  motion: motion,
                  agent: agent,
                  sessionId: session,
                  onClose: close,
                  onOpen: (destination) {
                    close();
                    openDrawerDestination(context, ref, destination);
                  },
                ),
          child: agent ? WallpaperBackdrop(child: AgentChatScreen(back: back)) : ChatScreen(back: back),
        );
      },
    ),
  ),
);

/// What the key shows: whether there is a hive to go to, the room of the conversation on
/// screen, and what goes on.
typedef HiveGlance = ({bool shown, String? room, String? roomTitle, bool waiting, bool busy});

final hiveGlanceProvider = Provider.autoDispose<HiveGlance>((ref) {
  final agent = ref.watch(activeAgentBackendProvider);
  // For somebody who works with agents: nothing is watched for a person who only talks to DSH.
  if (agent == null && !ref.watch(settingsProvider.select((s) => s.hiveSeen))) {
    return (shown: false, room: null, roomTitle: null, waiting: false, busy: false);
  }
  final model = ref.watch(hiveNearProvider);
  final id = agent == null
      ? ref.watch(currentSessionProvider)
      : ref.watch(agentChatProvider.select((c) => c.sessionId));
  final key = id == null ? null : '${agent ?? 'dsh'}/$id';
  final here = key == null ? null : model.cells.values.where((cell) => cell.session == key).firstOrNull;
  final room = model.room(here?.room);
  return (
    // Somebody besides the one being talked to, or something they do together.
    shown: model.agents > 1 || model.rooms.isNotEmpty,
    room: room?.id,
    roomTitle: room?.view.title,
    waiting: model.rooms.any((room) => room.question != null) || model.cells.values.any((cell) => cell.waiting),
    busy: model.busy > 0,
  );
});

extension HeaderHiveActions on HiveGlance {
  String tooltip(BuildContext context) =>
      roomTitle == null ? context.l10n.hiveKeyTooltip : context.l10n.hiveKeyRoom(roomTitle!);

  Color? marker(BuildContext context) => waiting
      ? Theme.of(context).colorScheme.primary
      : busy
      ? HiveTint.of(context).honey
      : null;

  void open(BuildContext context, {bool whole = false}) {
    final navigator = Navigator.of(context);
    if (!whole && HiveOver.of(context)) {
      unawaited(navigator.maybePop());
    } else {
      unawaited(navigator.push(whole || room == null ? HivePage.route() : RoomPage.route(room!)));
    }
  }
}

class HeaderHiveKey extends ConsumerWidget {
  const HeaderHiveKey({super.key, required this.style, required this.gap});

  /// The header's own glass, as its other round keys have.
  final GlassStyle? style;
  final double gap;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    // A computer's window has 蜂巢 at its side all the time.
    final glance = isDesktop ? null : ref.watch(hiveGlanceProvider);
    final scheme = Theme.of(context).colorScheme;
    return SmoothSize(
      duration: AppMotion.of(context, AppMotion.quick),
      child: glance == null || !glance.shown
          ? const SizedBox.shrink()
          : Padding(
              padding: EdgeInsets.only(left: gap),
              child: SizedBox.square(
                key: const ValueKey('chat-hive'),
                dimension: 44,
                child: GlassSurface(
                  tier: GlassTier.chrome,
                  style: style,
                  circle: true,
                  grouped: true,
                  // Opened from there: back to it, as it was left.
                  onTap: () => glance.open(context),
                  // The whole hive also from a room's conversation.
                  onLongPress: glance.room == null ? null : () => glance.open(context, whole: true),
                  child: Tooltip(
                    message: glance.tooltip(context),
                    child: Stack(
                      alignment: Alignment.center,
                      children: [
                        Icon(AppIcons.hive, size: 21, color: scheme.onSurface),
                        if (glance.waiting || glance.busy)
                          Positioned(
                            top: 9,
                            right: 9,
                            child: DecoratedBox(
                              decoration: BoxDecoration(
                                shape: BoxShape.circle,
                                color: glance.marker(context),
                                border: Border.all(color: scheme.surface, width: 1.5),
                              ),
                              child: const SizedBox.square(dimension: 9),
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
    );
  }
}
