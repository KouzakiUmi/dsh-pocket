// The drawer's status filters (全部 / 运行中 / 待确认 /
// 未读) as quiet capsules, and the list's options key.

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../desktop/platform.dart';
import '../../../desktop/ui/desktop_bits.dart';
import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/drawer_view_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/session_attention_state.dart';
import '../../common/capsule_chip.dart';
import '../../common/edge_fade.dart';
import '../../common/native_action_panel.dart' show nativeActionsProvider;
import '../../common/native_panel_host.dart';
import '../../common/read_list_status.dart';
import '../../theme/app_icons.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';

/// One row of filter capsules, the first one's edge on the drawer's 10 line.
/// Scrolls sideways when a large text size needs it. Hidden while the list is
/// empty and nothing is filtered.
class DrawerFilterBar extends ConsumerWidget {
  const DrawerFilterBar({super.key});

  /// Gap between capsules on mobile.
  static const gap = 8.0;

  /// Compact gap on desktop so all four filters fit cleanly inside a 256px sidebar.
  static const desktopGap = 4.0;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final desktop = isDesktop;
    final filter = ref.watch(drawerFilterProvider);
    final scope = ref.watch(drawerScopeProvider);
    if (scope == null || (scope.sessions.isEmpty && filter == DrawerFilter.all)) {
      return const SizedBox(width: double.infinity);
    }
    late final listed = {for (final s in scope.sessions) s.sessionId};
    final pending = scope.readOnly
        ? 0
        : ref.watch(pendingInteractionsProvider).keys.where((id) => listed.contains(id)).length;
    final unread = scope.readOnly ? 0 : ref.watch(unreadSessionIdsProvider).where((id) => listed.contains(id)).length;
    String label(DrawerFilter f) => switch (f) {
      _ when f == filter && scope.readOnly => readListHeading(f.label, scope.status),
      DrawerFilter.pending when pending > 0 => '${f.label} $pending',
      DrawerFilter.unread when unread > 0 => '${f.label} $unread',
      _ => f.label,
    };
    if (!desktop && ref.watch(nativeActionsProvider)) {
      final host = ref.watch(activeHostProvider);
      return _NativeFilters(
        key: ValueKey(host),
        selected: filter,
        labels: DrawerFilter.values.map(label).toList(),
        onPick: (next) {
          // A host change can reach the provider before this view is detached.
          if (ref.read(activeHostProvider) != host || ref.read(drawerFilterProvider) != filter) return;
          if (next != filter) Feel.unlessFelt(() => ref.read(drawerFilterProvider.notifier).set(next), Haptic.tick);
        },
      );
    }
    final theme = Theme.of(context);
    final spacing = desktop ? desktopGap : gap;
    // On the drawer's glass the chips' opaque canvas would hide their faint
    // fill (the capsule clears it only in dark mode).
    return Theme(
      data: theme.copyWith(canvasColor: Colors.transparent),
      child: HorizontalEdgeFade(
        child: SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          padding: const EdgeInsets.fromLTRB(10, 2, 10, 4),
          child: Row(
            children: [
              for (final (i, f) in DrawerFilter.values.indexed) ...[
                if (i > 0) SizedBox(width: spacing),
                Semantics(
                  label: l10n.shellFilterLabel(label(f)),
                  selected: f == filter,
                  excludeSemantics: true,
                  button: true,
                  onTap: () => ref.read(drawerFilterProvider.notifier).set(f),
                  child: desktop
                      ? _DesktopFilterChip(
                          key: ValueKey('drawer-filter-${f.name}'),
                          label: label(f),
                          selected: f == filter,
                          onSelected: () => ref.read(drawerFilterProvider.notifier).set(f),
                        )
                      : CapsuleChoiceChip(
                          label: label(f),
                          selected: f == filter,
                          onSelected: () => ref.read(drawerFilterProvider.notifier).set(f),
                        ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

/// Reuse the registered horizontal strip. Host and conversation IDs stay in Dart.
class _NativeFilters extends StatefulWidget {
  const _NativeFilters({required super.key, required this.selected, required this.labels, required this.onPick});

  final DrawerFilter selected;
  final List<String> labels;
  final ValueChanged<DrawerFilter> onPick;

  @override
  State<_NativeFilters> createState() => _NativeFiltersState();
}

class _NativeFiltersState extends State<_NativeFilters> {
  int _revision = 0;
  int _lastEvent = 0;
  Map<String, Object> _model = const {};

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final skin = DshThemeStyle.of(context);
    final size = MediaQuery.textScalerOf(context).scale(13);
    final height = (size * 1.6 + 10).clamp(32.0, double.infinity).toDouble();
    final card = skin.pack == null ? null : nativeCardTheme(context, modelRadius: skin.scaledBorderRadius(height / 2));
    final next = <String, Object>{
      'mode': 'filters',
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'surface': colors.surface.toARGB32(),
      'fill': CapsuleChoiceChip.idleFill(context).toARGB32(),
      'size': size,
      'cardStyle': ?card?.style,
      ...nativeSettingsFont(context),
      'selected': widget.selected.index,
      'items': [
        for (final label in widget.labels) {'label': label, 'hint': context.l10n.shellFilterLabel(label)},
      ],
    };
    if (!sameNativeField(_model, next)) {
      _model = next;
      _revision++;
    }
    return Padding(
      padding: const EdgeInsets.fromLTRB(10, 2, 10, 4),
      child: SizedBox(
        height: height,
        width: double.infinity,
        child: NativePanelHost(
          viewType: 'dsh/native/composer_strip',
          model: {..._model, 'revision': _revision},
          horizontalDrag: true,
          inlineRetry: true,
          retryKey: const ValueKey('native-drawer-filters-retry'),
          onRetry: () => _lastEvent = 0,
          onAction: (call) async {
            if (!mounted || call.method != 'pick') return;
            if (call.arguments case {'revision': int version, 'index': int index, 'event': int event}) {
              if (version != _revision || event <= _lastEvent || index < 0 || index >= DrawerFilter.values.length) return;
              _lastEvent = event;
              widget.onPick(DrawerFilter.values[index]);
            }
          },
        ),
      ),
    );
  }
}

/// Compact frosted filter capsule sized so all four filters fit inside the 256px desktop sidebar.
class _DesktopFilterChip extends StatelessWidget {
  const _DesktopFilterChip({super.key, required this.label, required this.selected, required this.onSelected});

  final String label;
  final bool selected;
  final VoidCallback onSelected;

  static const _radius = BorderRadius.all(Radius.circular(999));
  static const _hoverDuration = Duration(milliseconds: 120);

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final dark = theme.brightness == Brightness.dark;
    final style = DshThemeStyle.of(context);
    final surfaces = DshSurfaces.maybeOf(context);
    final hairline =
        (style.pack == null ? surfaces?.card.hairline : surfaces?.pill.hairline) ??
        scheme.onSurface.withValues(alpha: dark ? 0.08 : 0.07);
    final rest = selected
        ? scheme.onSurface
        : style.pack != null && surfaces != null
        ? surfaces.pill.fill
        : surfaces != null
        ? surfaces.pill.fill.withValues(alpha: dark ? 0.055 : 0.48)
        : (dark ? Colors.white.withValues(alpha: 0.055) : scheme.onSurface.withValues(alpha: 0.045));
    final borderWidth = style.pack == null ? 0.5 : style.borderWidth;
    final border = selected
        ? BorderSide(color: scheme.onSurface, width: borderWidth)
        : BorderSide(color: hairline, width: borderWidth);
    final hoverBorder = BorderSide(color: scheme.onSurface.withValues(alpha: dark ? 0.16 : 0.13), width: 0.5);
    return DesktopHover(
      onTap: () => Feel.unlessFelt(onSelected, Haptic.tick),
      selected: selected,
      borderRadius: style.pack == null ? _radius : style.scaledBorderRadius(13),
      rest: rest,
      border: border,
      hoverBorder: hoverBorder,
      duration: _hoverDuration,
      cursor: SystemMouseCursors.click,
      child: SizedBox(
        height: 26,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 8.5),
          child: Center(
            widthFactor: 1,
            child: Text(
              label,
              maxLines: 1,
              softWrap: false,
              style: theme.textTheme.labelMedium?.copyWith(
                fontSize: 12,
                height: 1.1,
                fontWeight: selected ? FontWeight.w600 : FontWeight.w500,
                color: selected ? scheme.surface : scheme.onSurfaceVariant,
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// 「对话列表」 options: a round key at the end of the workspace row, its
/// visible circle ending on the 10 line.
class DrawerViewButton extends StatelessWidget {
  const DrawerViewButton({super.key, required this.onTap});

  final VoidCallback onTap;

  /// Visible circle and tap target (the workspace row's height).
  static const size = 36.0;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    return Tooltip(
      message: l10n.shellChatList,
      child: Semantics(
        button: true,
        label: l10n.shellChatList,
        onTap: onTap,
        excludeSemantics: true,
        child: Material(
          type: MaterialType.transparency,
          shape: const CircleBorder(),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: onTap,
            child: SizedBox.square(
              dimension: size,
              child: Icon(AppIcons.more, size: 20, color: DshColors.of(context).textTertiary),
            ),
          ),
        ),
      ),
    );
  }
}
