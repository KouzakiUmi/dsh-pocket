// What 快捷入口 lists: every destination it can, ticked or not, with a handle
// to put them in order.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../theme/native_card_theme.dart';
import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/quick_panel_state.dart';
import '../common/app_sheet.dart';
import '../common/list_page_row.dart';
import '../common/native_panel_host.dart';
import '../common/sheet_title_bar.dart';
import '../shell/drawer/drawer_destination.dart';
import '../shell/quick_panel.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';

Future<void> showQuickPanelItems(BuildContext context) =>
    showAppSheet<void>(context, isScrollControlled: true, builder: (_) => const QuickPanelItemsSheet());

class QuickPanelItemsSheet extends ConsumerStatefulWidget {
  const QuickPanelItemsSheet({super.key});

  @override
  ConsumerState<QuickPanelItemsSheet> createState() => _QuickPanelItemsSheetState();
}

class _QuickPanelItemsSheetState extends ConsumerState<QuickPanelItemsSheet> {
  /// Every destination as the rows stand: what's stored first, in its order,
  /// then the rest. Only the ticked ones' order is stored.
  late final Set<DrawerDestination> _ticked = {...ref.read(quickPanelProvider).items};
  late final List<DrawerDestination> _rows = [
    ..._ticked,
    for (final d in DrawerDestination.values)
      if (!_ticked.contains(d)) d,
  ];

  void _save() => unawaited(ref.read(quickPanelProvider.notifier).setItems(_rows.where(_ticked.contains).toList()));

  void _toggle(DrawerDestination destination) {
    setState(() => _ticked.contains(destination) ? _ticked.remove(destination) : _ticked.add(destination));
    _save();
  }

  void _move(int from, int to) {
    Feel.tick();
    setState(() {
      final moved = _rows.removeAt(from);
      _rows.insert(to.clamp(0, _rows.length), moved);
    });
    _save();
  }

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
    // Discard any unconfirmed native drag or tap while the sheet was covered.
    if (!_current && current) _newAttempt();
    _current = current;
  }

  Future<void> _handleAction(MethodCall call) async {
    if (!mounted) return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isActive || !route.isCurrent) return;
    final args = call.arguments;
    if (args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _viewEpoch) return;
    final id = args['id'];
    if (id is! String) return;
    final item = DrawerDestination.values.asNameMap()[id];
    if (item == null) return;
    if (call.method == 'dragStart') {
      Feel.press();
      return;
    }
    final seq = args['seq'];
    if (seq is! int || seq != _revision + 1) return;
    switch (call.method) {
      case 'toggle':
        final checked = args['checked'];
        if (checked is! bool) return;
        if (_ticked.contains(item) == checked) {
          // Acknowledge an idempotent action without rewriting preferences.
          setState(() => _revision = seq);
          return;
        }
        _revision = seq;
        Feel.tap();
        _toggle(item);
      case 'move':
        final to = args['to'];
        if (to is! int || to < 0 || to >= _rows.length) return;
        _revision = seq;
        _move(_rows.indexOf(item), to);
    }
  }

  Widget _nativeList(BuildContext context) {
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    return NativePanelHost(
      viewType: 'dsh/native/quick_panel_items',
      initialHeight: DrawerDestination.values.length * 52.0 + 12,
      autoResize: true,
      eagerGestures: true,
      errorKey: const ValueKey('native-quick-panel-items-error'),
      retryKey: const ValueKey('native-quick-panel-items-retry'),
      errorMessage: l10n.commonFailedTryAgain,
      onRetry: () => setState(_newAttempt),
      onAction: _handleAction,
      model: {
        'viewEpoch': _viewEpoch,
        'revision': _revision,
        'rows': [
          for (final item in _rows) {'id': item.name, 'label': item.label(l10n), 'checked': _ticked.contains(item)},
        ],
        'dragLabel': l10n.shellDragToReorder,
        'moveUp': l10n.tavernPackMoveUp,
        'moveDown': l10n.tavernPackMoveDown,
        'fg': colors.onSurface.toARGB32(),
        'muted': colors.onSurfaceVariant.toARGB32(),
        ...nativeCardFields(context, colors.surfaceContainerLowest),
        'accent': colors.primary.toARGB32(),
        'divider': colors.outlineVariant.toARGB32(),
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final android = ref.watch(operatingSystemProvider) == 'android';
    return SafeArea(
      top: false,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.8),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(l10n.hubQuickPanelItems),
            Flexible(
              child: android
                  ? FutureBuilder<void>(
                      future: ref.read(quickPanelProvider.notifier).loaded,
                      builder: (context, snapshot) => snapshot.connectionState == ConnectionState.done
                          ? _nativeList(context)
                          : const SizedBox(height: 160, child: Center(child: CircularProgressIndicator())),
                    )
                  : _flutterList(context),
            ),
            const SizedBox(height: 4),
          ],
        ),
      ),
    );
  }

  Widget _flutterList(BuildContext context) {
    final l10n = context.l10n;
    final scheme = Theme.of(context).colorScheme;
    final colors = DshColors.of(context);
    Widget row(DrawerDestination destination, int index) {
      final ticked = _ticked.contains(destination);
      return Semantics(
        key: ValueKey(destination),
        checked: ticked,
        child: ListPageRow(
          leading: Icon(
            ticked ? AppIcons.checkboxOn : AppIcons.checkboxOff,
            size: 22,
            color: ticked ? scheme.primary : colors.textTertiary,
          ),
          title: destination.label(l10n),
          trailing: ReorderableDragStartListener(
            index: index,
            child: Semantics(
              label: l10n.shellDragToReorder,
              child: SizedBox.square(
                dimension: 32,
                child: Icon(AppIcons.dragHandle, size: 20, color: colors.textTertiary),
              ),
            ),
          ),
          onTap: () => _toggle(destination),
        ),
      );
    }

    return Padding(
      padding: const EdgeInsets.fromLTRB(kSheetGutter, 6, kSheetGutter, 6),
      child: GlassSurface(
        tier: GlassTier.card,
        borderRadius: AppShape.radiusLg,
        child: Material(
          type: MaterialType.transparency,
          clipBehavior: Clip.antiAlias,
          shape: const RoundedSuperellipseBorder(borderRadius: AppShape.radiusLg),
          child: ReorderableListView.builder(
            shrinkWrap: true,
            buildDefaultDragHandles: false,
            padding: const EdgeInsets.symmetric(vertical: 4),
            itemCount: _rows.length,
            // The lifted row keeps its glass look, a touch raised.
            proxyDecorator: (child, _, animation) => AnimatedBuilder(
              animation: animation,
              builder: (context, child) => Material(
                color: scheme.surface.withValues(alpha: 0.92),
                elevation: 6 * animation.value,
                shadowColor: Colors.black26,
                shape: Squircle.border(AppShape.md),
                clipBehavior: Clip.antiAlias,
                child: child,
              ),
              child: child,
            ),
            onReorderStart: (_) => Feel.press(),
            onReorderItem: _move,
            itemBuilder: (context, i) => row(_rows[i], i),
          ),
        ),
      ),
    );
  }
}
