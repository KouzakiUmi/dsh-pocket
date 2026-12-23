// 快捷入口: the panel a left swipe over the chat pulls in from the right, the
// sessions drawer's mirror. It lists destinations the drawer already has and
// opens them the way the drawer does; what each page requires stays with the
// page. Which ones and in what order: 设置 › 界面 (quick_panel_items_sheet.dart).

import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show MethodCall;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/chat_reveal.dart';
import '../../state/quick_panel_state.dart';
import '../common/native_action_panel.dart';
import '../common/native_panel_host.dart';
import '../common/pressable.dart';
import '../session/agent_conversation_panel.dart';
import '../session/conversation_overview.dart' show ConversationPanelClose;
import '../session/conversation_panel.dart';
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import '../theme/theme.dart';
import 'drawer/drawer_destination.dart';

/// A destination as 快捷入口 and its settings show it, by the name and the
/// glyph its other ways in use.
extension DrawerDestinationLook on DrawerDestination {
  IconData get icon => switch (this) {
    DrawerDestination.web => AppIcons.webApp,
    DrawerDestination.remote => AppIcons.remoteHosts,
    DrawerDestination.plugins => AppIcons.plugin,
    DrawerDestination.engine => AppIcons.engine,
    DrawerDestination.settings => AppIcons.settings,
    DrawerDestination.settingsSearch => AppIcons.search,
    DrawerDestination.features => AppIcons.allFeatures,
  };

  String label(L10n l10n) => switch (this) {
    DrawerDestination.web => l10n.commonWeb,
    DrawerDestination.remote => l10n.commonRemoteHost,
    DrawerDestination.plugins => l10n.hubPlugins,
    DrawerDestination.engine => l10n.hubSettingsEngine,
    DrawerDestination.settings => l10n.commonSettings,
    DrawerDestination.settingsSearch => l10n.searchSettingsHint,
    DrawerDestination.features => l10n.hubSettingsAllFeatures,
  };
}

class QuickPanel extends ConsumerWidget {
  const QuickPanel({
    super.key,
    required this.motion,
    required this.onOpen,
    this.onClose,
    this.sessionId,
    this.agent = false,
  });

  /// The conversation open behind it: the panel is about that one, the shortcuts become
  /// its foot. Null: just the shortcuts.
  final String? sessionId;

  /// An external agent's conversation is open behind it instead ([AgentConversationPanel]).
  final bool agent;

  /// The panel's 0 → 1 animation, for its glass ([SlidingGlass]).
  final Animation<double> motion;
  final ValueChanged<DrawerDestination> onOpen;

  /// Slides the panel away (it moves out of the way of what it opened in the window).
  final VoidCallback? onClose;

  /// Short labels need less than the drawer's 320.
  static const width = 260.0;

  /// With a conversation, as wide as what it shows wants: its panes are the page's tabs.
  static const conversationWidth = 360.0;

  /// Leave a strip of chat to tap, including when a cutout is on the right.
  static double widthFor(BuildContext context, {required bool conversation}) => math.min(
    (conversation ? conversationWidth : width) + MediaQuery.paddingOf(context).right,
    MediaQuery.sizeOf(context).width - 56,
  );

  static const _radius = BorderRadius.only(
    topLeft: Radius.circular(AppShape.xl),
    bottomLeft: Radius.circular(AppShape.xl),
  );

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final items = ref.watch(quickPanelProvider.select((p) => p.items));
    // A turn picked in its trajectory (here, or on the page opened over it):
    // the chat is where it is read.
    ref.listen(chatRevealProvider, (_, reveal) {
      if (reveal != null && reveal.toTurn && reveal.sessionId == sessionId) onClose?.call();
    });
    final content = Material(
      type: MaterialType.transparency,
      child: SafeArea(
        left: false,
        child: switch (sessionId) {
          _ when agent => ConversationPanelClose(
            onClose: onClose,
            child: AgentConversationPanel(onOpen: onOpen),
          ),
          final sessionId? => ConversationPanelClose(
            onClose: onClose,
            child: ConversationPanel(sessionId: sessionId, onOpen: onOpen),
          ),
          null => Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 14, 20, 10),
                child: Semantics(
                  header: true,
                  child: Text(
                    l10n.shellQuickPanel,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.titleLarge,
                  ),
                ),
              ),
              Expanded(
                child: items.isNotEmpty && ref.watch(nativeActionsProvider)
                    ? _NativeDestinations(items: items, onOpen: onOpen)
                    : ListView(
                        padding: const EdgeInsets.symmetric(horizontal: 10),
                        children: [
                          for (final destination in items)
                            _Row(destination: destination, onTap: () => onOpen(destination)),
                        ],
                      ),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 8, 20, 13),
                child: Text(
                  l10n.shellQuickPanelHint('${l10n.commonSettings} › ${l10n.hubSettingsInterface}'),
                  style: theme.textTheme.bodySmall?.copyWith(color: DshColors.of(context).textTertiary),
                ),
              ),
            ],
          ),
        },
      ),
    );
    return SlidingGlass(motion: motion, tier: GlassTier.sheet, borderRadius: _radius, child: content);
  }
}

/// A row on the drawer's grid: the highlight's edge at 10, the glyph at 20.
class _Row extends StatelessWidget {
  const _Row({required this.destination, required this.onTap});

  final DrawerDestination destination;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final label = destination.label(context.l10n);
    return Semantics(
      button: true,
      label: label,
      onTap: onTap,
      excludeSemantics: true,
      child: Pressable(
        scale: 0.985,
        behavior: HitTestBehavior.translucent,
        child: InkWell(
          key: ValueKey('quick-panel-${destination.name}'),
          onTap: onTap,
          splashFactory: rowSplash(context),
          customBorder: Squircle.border(AppShape.md),
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 48),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
              child: Row(
                children: [
                  Icon(destination.icon, size: 20, color: theme.colorScheme.onSurfaceVariant),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      label,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: theme.textTheme.bodyLarge?.copyWith(fontSize: 15, height: 1.4),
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

/// The destinations on Android, as the registered native action panel
/// (`dsh/native/action_panel`): the rows carry the glyph and the name, Dart
/// still opens what a row stands for.
///
/// The panel itself stays mounted between openings, so its picks are not
/// one-shot, and a failed render offers Retry only: the panel is not a route,
/// and a Cancel here would pop the chat behind it.
class _NativeDestinations extends StatefulWidget {
  const _NativeDestinations({required this.items, required this.onOpen});

  final List<DrawerDestination> items;
  final ValueChanged<DrawerDestination> onOpen;

  @override
  State<_NativeDestinations> createState() => _NativeDestinationsState();
}

class _NativeDestinationsState extends State<_NativeDestinations> {
  int _revision = 1;
  late List<DrawerDestination> _items = widget.items;

  @override
  void didUpdateWidget(_NativeDestinations oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!listEquals(oldWidget.items, widget.items)) {
      _items = widget.items;
      _revision++;
    }
  }

  Future<void> _handle(MethodCall call) async {
    final args = call.arguments;
    if (!mounted || call.method != 'pick' || args is! Map) return;
    final index = args['index'];
    if (args['revision'] != _revision || args['group'] != 0) return;
    if (index is! int || index < 0 || index >= _items.length) return;
    widget.onOpen(_items[index]);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    return NativePanelHost(
      viewType: 'dsh/native/action_panel',
      initialHeight: _items.length * 56.0 + 24,
      autoResize: true,
      retryKey: const ValueKey('native-quick-panel-retry'),
      onAction: _handle,
      model: {
        'revision': _revision,
        'fg': colors.onSurface.toARGB32(),
        'muted': colors.onSurfaceVariant.toARGB32(),
        'accent': colors.primary.toARGB32(),
        'danger': colors.error.toARGB32(),
        'divider': colors.outlineVariant.toARGB32(),
        ...nativeCardFields(context, colors.surfaceContainerLow),
        'busy': false,
        'groups': [
          {
            'rows': [
              for (final destination in _items)
                PanelAction(destination.label(l10n), () => widget.onOpen(destination), icon: destination.icon).model,
            ],
          },
        ],
      },
    );
  }
}
