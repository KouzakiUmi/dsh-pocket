// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.
// Local changes: a glass bottom sheet fed by `session/modelCatalog`, with a
// channel filter, model cards and a capsule effort selector.

import 'dart:async';
import 'dart:math' as math;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/models_state.dart';
import '../../state/settings_state.dart';
import 'personal_model_footer.dart';
import '../common/app_sheet.dart';
import '../common/empty_view.dart';
import '../common/pressable.dart';
import '../common/segmented_pill.dart';
import '../common/sheet_title_bar.dart';
import '../common/smooth_size.dart';
import '../common/text_scramble.dart';
import '../common/read_list_status.dart';
import '../common/ui_trace.dart';
import '../onboarding/api_key_page.dart';
import '../providers/provider_form_page.dart';
import '../providers/providers_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'composer.dart';
import 'model_search_index.dart';
import 'native_model_list.dart';

/// 模型名的短写:去掉重复的厂商路径(`deepseek/deepseek-…`)和 "DeepSeek-" 前缀,连字符换空格,
/// 首字母大写。`DeepSeek-V4-Pro` → `V4 Pro`;`deepseek/deepseek-v4.1-flash` → `V4.1 Flash`。
/// 别的厂商路径留着:`a/shared` 和 `b/shared` 还分得开。
String shortModelName(String raw) {
  final slash = raw.indexOf('/');
  final vendor = slash > 0 ? raw.substring(0, slash).toLowerCase() : null;
  final name = vendor != null && raw.substring(slash + 1).toLowerCase().startsWith(vendor)
      ? raw.substring(slash + 1)
      : raw;
  final stripped = name.replaceFirst(RegExp(r'^deepseek[-_ ]?', caseSensitive: false), '');
  final words = stripped
      .split(RegExp(r'[-_ ]+'))
      .where((w) => w.isNotEmpty)
      .map((w) => w.length == 1 ? w.toUpperCase() : w[0].toUpperCase() + w.substring(1))
      .join(' ');
  return words.isEmpty ? raw : words;
}

/// 胶囊上的模型短名;没有选择时是「选择模型」。
String modelShortName(ModelSelection? selection, ModelCatalog? catalog) {
  if (selection == null) return appL10n.viewModelSelect;
  return shortModelName(findModel(catalog, selection)?.name ?? selection.model);
}

/// 思考深度的中文名。协议词(off/low/high/max)不直接给人看。
String effortLabel(String id, [String? fallback]) => switch (id) {
  'off' || 'none' => appL10n.viewModelThinkingOff,
  'minimal' => appL10n.viewModelThinkingMinimal,
  'low' => appL10n.viewModelThinkingLow,
  'medium' => appL10n.viewModelThinkingMedium,
  'high' => appL10n.viewModelThinkingHigh,
  'xhigh' => appL10n.viewModelThinkingXhigh,
  'max' => appL10n.viewModelThinkingMax,
  _ => fallback ?? id,
};

String _pickerEffort(String? provider, String id, [String? name]) =>
    provider == 'trae' && id == 'low' ? appL10n.pickerTraeLight : effortLabel(id, name);

/// The model in a phone's open composer: a plain pill beside the +, the same weight as
/// it, saying what this message goes out with and a tap from changing it.
class ComposerModelPill extends ConsumerWidget {
  const ComposerModelPill({super.key, required this.selection, required this.onSelected, this.sessionId});

  final ModelSelection? selection;
  final ValueChanged<ModelSelection> onSelected;
  final String? sessionId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final catalog = ref.watch(currentModelCatalogProvider);
    final effective = selection ?? catalog?.defaultSelection;
    final effort = effective?.reasoningEffort;
    final name = modelShortName(effective, catalog);
    final label = effort == null ? name : '$name ${_pickerEffort(effective?.provider, effort)}';
    void open() {
      Composer.prepareFooterAction(context);
      showModelSheet(context, current: effective, onSelected: onSelected, sessionId: sessionId);
    }

    return ComposerFootPill(
      label: label,
      semanticsLabel: [
        l10n.viewModelLabel(name),
        if (effort != null) l10n.viewModelEffortLabel(_pickerEffort(effective?.provider, effort)),
      ].join(l10n.viewListSeparator),
      onTap: open,
    );
  }
}

/// The model's words at the composer's foot on a phone, as wide as they are;
/// DSH's model and an external agent's look the same here.
class ComposerFootPill extends StatelessWidget {
  const ComposerFootPill({super.key, required this.label, required this.semanticsLabel, required this.onTap});

  final String label;
  final String semanticsLabel;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return Semantics(
      button: true,
      label: semanticsLabel,
      excludeSemantics: true,
      onTap: onTap,
      child: Pressable(
        behavior: HitTestBehavior.translucent,
        child: InkResponse(
          key: const ValueKey('composer-model'),
          onTap: onTap,
          highlightShape: BoxShape.rectangle,
          borderRadius: AppShape.radiusLg,
          child: Container(
            constraints: const BoxConstraints(minHeight: 36),
            padding: const EdgeInsets.symmetric(horizontal: 12),
            decoration: ShapeDecoration(color: colors.onSurface.withValues(alpha: 0.06), shape: const StadiumBorder()),
            // As wide as its words: the row's free space stays between it and the keys.
            child: Center(
              widthFactor: 1,
              heightFactor: 1,
              child: SmoothSize(
                duration: AppMotion.of(context, AppMotion.quick),
                curve: AppMotion.std,
                alignment: AlignmentDirectional.centerStart,
                child: TextScramble(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.labelMedium?.copyWith(
                    fontSize: 12.5,
                    color: colors.onSurface,
                    fontWeight: FontWeight.w400,
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// 顶栏右侧的模型胶囊:"✦ V4 Pro · 高 ⌄"。换模型时宽度平滑过渡、文字淡变。
///
/// 位置不够时依次让出:先收起「· 高」(读屏照读),再截短模型名,最后只留
/// ✦ 和 ⌄。给多宽由顶栏量了再定([ChatHeader]),胶囊自己不猜屏宽:它的
/// 最小固有宽度是「完整模型名、不带深度」,最大固有宽度是「名字加深度」。
class ModelChip extends ConsumerWidget {
  const ModelChip({super.key, required this.selection, required this.onSelected, this.grouped = false, this.sessionId});

  /// 当前生效的选择;null 时显示目录默认值。
  final ModelSelection? selection;
  final ValueChanged<ModelSelection> onSelected;
  final bool grouped;
  final String? sessionId;

  // The chevron's glyph carries ~4 of its own air on the right: 12 + 0 on
  // the left reads the same as 8 + 4 on the right.
  static const _padStart = 12.0;
  static const _padEnd = 8.0;
  static const _chevron = 16.0;

  /// The narrowest the chip gets: the chevron, no words.
  static const compactWidth = _padStart + _chevron + _padEnd;

  ({String name, String? effort, VoidCallback open}) headerAction(BuildContext context, WidgetRef ref) {
    final catalog = ref.watch(currentModelCatalogProvider);
    final effective = selection ?? catalog?.defaultSelection;
    final effort = effective?.reasoningEffort;
    return (
      name: modelShortName(effective, catalog),
      effort: effort == null ? null : _pickerEffort(effective?.provider, effort),
      open: () => showModelSheet(context, current: effective, onSelected: onSelected, sessionId: sessionId),
    );
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final (name: label, :effort, :open) = headerAction(context, ref);
    final quick = AppMotion.of(context, AppMotion.quick);
    final scramble = AppMotion.textScramble(context);
    final em = MediaQuery.textScalerOf(context).scale(13);
    final style = theme.textTheme.labelMedium?.copyWith(fontSize: 13);
    final chipLabel = scramble
        ? _ChipLabel(
            gap: 5,
            minTextWidth: em * 2.5,
            maxTextWidth: em * 10,
            children: [
              if (effort != null)
                Row(
                  key: const ValueKey('chip-name-effort'),
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Flexible(
                      child: TextScramble(label, maxLines: 1, overflow: TextOverflow.ellipsis, style: style),
                    ),
                    ConstrainedBox(
                      constraints: BoxConstraints(maxWidth: em * 4.5),
                      child: TextScramble(
                        ' · $effort',
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: style?.copyWith(color: theme.colorScheme.onSurfaceVariant, fontWeight: FontWeight.w400),
                      ),
                    ),
                  ],
                ),
              TextScramble(
                label,
                key: const ValueKey('chip-name'),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: style,
              ),
            ],
          )
        : AnimatedSwitcher(
            duration: quick,
            layoutBuilder: (current, previous) =>
                Stack(alignment: Alignment.centerLeft, children: [...previous, ?current]),
            child: _ChipLabel(
              key: ValueKey('$label\u0000$effort'),
              gap: 5,
              // About two letters and an ellipsis; a long name
              // stops at ten characters' width.
              minTextWidth: em * 2.5,
              maxTextWidth: em * 10,
              children: [
                if (effort != null)
                  Text.rich(
                    TextSpan(
                      children: [
                        TextSpan(text: label),
                        TextSpan(
                          text: ' · $effort',
                          style: TextStyle(color: theme.colorScheme.onSurfaceVariant, fontWeight: FontWeight.w400),
                        ),
                      ],
                    ),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: style,
                  ),
                Text(label, maxLines: 1, overflow: TextOverflow.ellipsis, style: style),
              ],
            ),
          );
    return GlassSurface(
      tier: GlassTier.chrome,
      // Built by the screen, not by the header, so it asks for the header's glass itself.
      style: DshThemeStyle.of(context).headerGlass(theme.colorScheme),
      stadium: true,
      grouped: grouped,
      onTap: open,
      child: Semantics(
        label: [
          l10n.viewModelLabel(label),
          if (effort != null) l10n.viewModelEffortLabel(effort),
        ].join(l10n.viewListSeparator),
        button: true,
        onTap: open,
        excludeSemantics: true,
        child: ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 44),
          child: Padding(
            padding: const EdgeInsets.fromLTRB(_padStart, 0, _padEnd, 0),
            child: SmoothSize(
              duration: AppMotion.of(context, AppMotion.standard),
              curve: AppMotion.std,
              alignment: Alignment.centerRight,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Flexible(child: chipLabel),
                  Icon(AppIcons.expand, size: _chevron, color: theme.colorScheme.onSurfaceVariant),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// The chip's words: the first of [children] that fits whole (the name with
/// its depth, then the name alone). The last one shortens with an ellipsis
/// when nothing fits, and the words go altogether, with the [gap] in front of
/// them, once less than [minTextWidth] would show. Never wider than
/// [maxTextWidth].
///
/// Its min intrinsic width is the last child whole, its max intrinsic width
/// the first: what the header weighs the title against.
class _ChipLabel extends MultiChildRenderObjectWidget {
  const _ChipLabel({
    super.key,
    required this.gap,
    required this.minTextWidth,
    required this.maxTextWidth,
    required super.children,
  });

  final double gap;
  final double minTextWidth;
  final double maxTextWidth;

  @override
  MultiChildRenderObjectElement createElement() => _ChipLabelElement(this);

  @override
  _RenderChipLabel createRenderObject(BuildContext context) => _RenderChipLabel(gap, minTextWidth, maxTextWidth);

  @override
  void updateRenderObject(BuildContext context, _RenderChipLabel renderObject) {
    renderObject
      ..gap = gap
      ..minTextWidth = minTextWidth
      ..maxTextWidth = maxTextWidth;
  }
}

/// Only the shown words are on stage (finders, like [IndexedStack]'s).
class _ChipLabelElement extends MultiChildRenderObjectElement {
  _ChipLabelElement(super.widget);

  @override
  void debugVisitOnstageChildren(ElementVisitor visitor) {
    final shown = (renderObject as _RenderChipLabel).shown;
    for (final child in children) {
      if (shown != null && identical(child.renderObject, shown)) visitor(child);
    }
  }
}

class _ChipLabelParentData extends ContainerBoxParentData<RenderBox> {}

class _RenderChipLabel extends RenderBox
    with
        ContainerRenderObjectMixin<RenderBox, _ChipLabelParentData>,
        RenderBoxContainerDefaultsMixin<RenderBox, _ChipLabelParentData> {
  _RenderChipLabel(this._gap, this._minTextWidth, this._maxTextWidth);

  /// Rounding between the header's arithmetic and the text's own width.
  static const _slack = 0.5;

  double _gap;
  set gap(double value) {
    if (value == _gap) return;
    _gap = value;
    markNeedsLayout();
  }

  double _minTextWidth;
  set minTextWidth(double value) {
    if (value == _minTextWidth) return;
    _minTextWidth = value;
    markNeedsLayout();
  }

  double _maxTextWidth;
  set maxTextWidth(double value) {
    if (value == _maxTextWidth) return;
    _maxTextWidth = value;
    markNeedsLayout();
  }

  /// The child on screen after the last layout; null when the words are gone.
  RenderBox? shown;

  @override
  void setupParentData(RenderBox child) {
    if (child.parentData is! _ChipLabelParentData) {
      child.parentData = _ChipLabelParentData();
    }
  }

  double _whole(RenderBox child) => math.min(child.getMaxIntrinsicWidth(double.infinity), _maxTextWidth);

  /// Which child [maxWidth] shows, and how wide its text may run.
  (RenderBox, double)? _pick(double maxWidth) {
    final room = math.min(maxWidth - _gap, _maxTextWidth);
    if (room < _minTextWidth) return null;
    for (var child = firstChild; child != null; child = childAfter(child)) {
      final whole = _whole(child);
      if (whole <= room + _slack) return (child, whole);
      if (child == lastChild) return (child, room);
    }
    return null;
  }

  @override
  double computeMinIntrinsicWidth(double height) => lastChild == null ? 0 : _gap + _whole(lastChild!);

  @override
  double computeMaxIntrinsicWidth(double height) => firstChild == null ? 0 : _gap + _whole(firstChild!);

  @override
  double computeMinIntrinsicHeight(double width) => lastChild?.getMinIntrinsicHeight(double.infinity) ?? 0;

  @override
  double computeMaxIntrinsicHeight(double width) => lastChild?.getMaxIntrinsicHeight(double.infinity) ?? 0;

  @override
  Size computeDryLayout(covariant BoxConstraints constraints) {
    final pick = _pick(constraints.maxWidth);
    if (pick == null) return constraints.smallest;
    final (child, width) = pick;
    final text = child.getDryLayout(BoxConstraints(maxWidth: width));
    return constraints.constrain(Size(_gap + text.width, text.height));
  }

  @override
  void performLayout() {
    final pick = _pick(constraints.maxWidth);
    shown = pick?.$1;
    if (pick == null) {
      size = constraints.smallest;
      return;
    }
    final (child, width) = pick;
    child.layout(BoxConstraints(maxWidth: width), parentUsesSize: true);
    (child.parentData! as _ChipLabelParentData).offset = Offset(_gap, 0);
    size = constraints.constrain(Size(_gap + child.size.width, child.size.height));
  }

  @override
  double? computeDistanceToActualBaseline(TextBaseline baseline) => shown?.getDistanceToActualBaseline(baseline);

  @override
  void paint(PaintingContext context, Offset offset) {
    final child = shown;
    if (child == null) return;
    final childOffset = (child.parentData! as _ChipLabelParentData).offset + offset;
    context.paintChild(child, childOffset);
  }

  @override
  bool hitTestChildren(BoxHitTestResult result, {required Offset position}) {
    final child = shown;
    if (child == null) return false;
    final offset = (child.parentData! as _ChipLabelParentData).offset;
    return result.addWithPaintOffset(
      offset: offset,
      position: position,
      hitTest: (result, transformed) => child.hitTest(result, position: transformed),
    );
  }

  @override
  void visitChildrenForSemantics(RenderObjectVisitor visitor) {
    if (shown case final child?) visitor(child);
  }
}

/// 模型弹层:点模型卡立即生效(深度沿用或取默认);选思考深度立即生效,
/// 滑块落位后弹层自己收起。
Future<void> showModelSheet(
  BuildContext context, {
  required ModelSelection? current,
  required ValueChanged<ModelSelection> onSelected,
  bool confirmSelection = false,
  String? sessionId,
}) {
  return showAppSheet<void>(
    context,
    isScrollControlled: true,
    builder: (context) =>
        _ModelSheet(current: current, onSelected: onSelected, confirmSelection: confirmSelection, sessionId: sessionId),
  );
}

/// ```
///                       ───
///   ╭────────────────────────────╮  (( DeepSeek ▾ ))
///   │ 搜索模型                    │
///   ╰────────────────────────────╯
///
///   ╭─────────────────╮  ╭─────────────────╮
///   │     V4 Pro      │  │    V41 Flash    │
///   │ 更强的推理与编码  │  │    更快、更省      │
///   ╰─────────────────╯  ╰─────────────────╯
///
///   思考深度
///   (( 不思考 )  低      ( 高 )     最高   )
/// ```
///
/// 渠道是一个下拉按钮:展开后列出全部渠道,选中只筛选、不改当前选择;打开时
/// 停在当前模型所在的渠道。单渠道时连这个按钮都不出现。确认模式(设置页用)
/// 换了模型不立即回调,由底部保存栏提交。
class _ModelSheet extends ConsumerStatefulWidget {
  const _ModelSheet({required this.current, required this.onSelected, required this.confirmSelection, this.sessionId});

  final ModelSelection? current;
  final ValueChanged<ModelSelection> onSelected;
  final bool confirmSelection;
  final String? sessionId;

  @override
  ConsumerState<_ModelSheet> createState() => _ModelSheetState();
}

class _ModelSheetState extends ConsumerState<_ModelSheet> {
  late ModelSelection? _selection = widget.current;
  late final Object _scope = ref.read(modelSelectionScopeProvider);

  bool get _active => identical(_scope, ref.read(modelSelectionScopeProvider));

  /// The channel being browsed; null follows the selected model's.
  String? _channel;

  /// Whether the channel dropdown is expanded.
  bool _channelExpanded = false;
  final _channelOverlay = OverlayPortalController();

  /// Search query for filtering models.
  String _searchQuery = '';
  ProviderGroup? _nativeGroup;
  bool? _searchNative;
  List<ModelInfo>? _nativeModels;
  List<AgentOption>? _nativeOptions;
  late ModelSearchIndex _search;
  late final TextEditingController _searchController = TextEditingController();

  /// Closes the sheet once the effort thumb has landed.
  Timer? _close;

  @override
  void dispose() {
    _close?.cancel();
    _searchController.dispose();
    super.dispose();
  }

  void _toggleChannels() {
    if (!_channelExpanded) {
      _close?.cancel();
      FocusManager.instance.primaryFocus?.unfocus();
    }
    setState(() => _channelExpanded = !_channelExpanded);
    if (_channelExpanded) {
      _channelOverlay.show();
    } else {
      _channelOverlay.hide();
    }
  }

  void _clearSearch() {
    _searchController.clear();
    setState(() => _searchQuery = '');
  }

  void _pickModel(ModelInfo model, {bool native = false}) {
    final view = ref.read(modelListViewProvider);
    if (!_active || view.readOnly) return;
    final available = findModel(view.value, ModelSelection(provider: model.provider, model: model.id));
    if (available == null || !identical(available, model)) return;
    _close?.cancel();
    final same = _selection?.provider == model.provider && _selection?.model == model.id;
    if (native && same) {
      if (!widget.confirmSelection && ModalRoute.of(context)?.isCurrent == true) Navigator.of(context).pop();
      return;
    }
    final keep = _selection?.reasoningEffort;
    final supported = model.efforts.any((e) => e.id == keep);
    final next = ModelSelection(
      provider: model.provider,
      model: model.id,
      reasoningEffort: supported ? keep : startingEffort(model),
    );
    setState(() {
      _selection = next;
      _channel = model.provider;
    });
    if (widget.confirmSelection) return;
    widget.onSelected(next);
    if (native && mounted && _active && ModalRoute.of(context)?.isCurrent == true) Navigator.of(context).pop();
  }

  void _pickEffort(String effort) {
    final view = ref.read(modelListViewProvider);
    if (!_active || view.readOnly) return;
    final current = _selection;
    if (current == null) return;
    final available = findModel(view.value, current);
    if (available == null || !available.efforts.any((entry) => entry.id == effort)) return;
    final next = ModelSelection(provider: current.provider, model: current.model, reasoningEffort: effort);
    setState(() => _selection = next);
    if (widget.confirmSelection) return;
    widget.onSelected(next);
    _close?.cancel();
    final settle = AppMotion.reduced(context) ? Duration.zero : AppMotion.standard + const Duration(milliseconds: 120);
    _close = Timer(settle, () {
      if (!mounted || !_active || _channelExpanded || ModalRoute.of(context)?.isCurrent != true) return;
      Navigator.of(context).maybePop();
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final catalogAsync = ref.watch(modelCatalogProvider);
    final view = ref.watch(modelListViewProvider);
    final catalog = view.value;
    final active = identical(_scope, ref.watch(modelSelectionScopeProvider));

    final Widget body;
    var picking = false;
    if (catalog == null) {
      body = catalogAsync.isLoading
          ? const _Loading()
          : catalogAsync.hasError
          ? EmptyView(
              padding: _emptyPadding,
              icon: AppIcons.offline,
              title: l10n.viewModelLoadFailed,
              action: FilledButton.tonal(
                onPressed: () => ref.invalidate(modelCatalogProvider),
                child: Text(l10n.commonRetry),
              ),
            )
          : EmptyView(
              padding: _emptyPadding,
              icon: AppIcons.disconnected,
              title: l10n.viewModelDisconnected,
              message: l10n.viewModelConnectHint,
            );
    } else {
      final groups = [
        for (final group in catalog.groups)
          if (group.models.isNotEmpty) group,
      ];
      if (groups.isEmpty) {
        body = _EmptyCatalog(
          // A failing provider counts: something is set up, just not working.
          configured: ref.watch(settingsProvider.select((s) => s.hasModelAccess)) || catalog.failures.isNotEmpty,
          failure: catalog.failures.isEmpty ? null : catalog.failures.first.message,
        );
      } else {
        picking = true;
        body = _picker(groups, findModel(catalog, _selection), readOnly: view.readOnly || !active);
      }
    }

    if (_channelExpanded && (!picking || catalog!.groups.where((g) => g.models.isNotEmpty).length < 2)) {
      // A catalog refresh may remove the portal while its menu is open.
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && _channelExpanded) _toggleChannels();
      });
    }
    final sheet = AnimatedPadding(
      // 搜索框唤起输入法时,弹层随其抬起——与主页 composer 同一套动效。
      duration: AppMotion.of(context, AppMotion.quick),
      curve: AppMotion.std,
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        top: false,
        child: SingleChildScrollView(
          padding: const EdgeInsets.only(bottom: 20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            children: [
              if (!picking)
                SheetTitleBar(
                  catalog == null ? l10n.viewModelSelect : readListHeading(l10n.viewModelSelect, view.status),
                ),
              body,
              if (picking && widget.confirmSelection && !isValidModelSelection(catalog, _selection))
                Padding(
                  padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 16, SheetTitleBar.inset, 0),
                  child: Text(l10n.engineNewChatDefaultsSelectionUnavailable),
                ),
              if (picking && widget.confirmSelection)
                Padding(
                  padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 20, SheetTitleBar.inset, 0),
                  child: FilledButton(
                    onPressed: !active || view.readOnly || !isValidModelSelection(catalog, _selection)
                        ? null
                        : () {
                            final currentView = ref.read(modelListViewProvider);
                            if (!_active ||
                                currentView.readOnly ||
                                !isValidModelSelection(currentView.value, _selection)) {
                              return;
                            }
                            widget.onSelected(_selection!);
                            Navigator.of(context).pop();
                          },
                    child: Text(l10n.commonSave),
                  ),
                ),
              // An adapter update can refresh the catalog during a confirmed-window write.
              // Keep the same live footer mounted, but do not start actions from a stale list.
              if (picking && active && (!view.readOnly || view.authoritative && catalogAsync.isLoading))
                PersonalModelFooter(
                  key: ValueKey((_scope, widget.sessionId)),
                  sessionId: widget.sessionId,
                  model: findModel(catalog, _selection),
                  scope: _scope,
                  readOnly: view.readOnly,
                ),
            ],
          ),
        ),
      ),
    );
    // A new press (including search or scroll) supersedes the effort animation.
    // Native model callbacks and accessibility actions can arrive without a press.
    return UiTrace(
      scope: 'models',
      child: Listener(onPointerDown: (_) => _close?.cancel(), child: sheet),
    );
  }

  Widget _picker(List<ProviderGroup> groups, ModelInfo? selected, {required bool readOnly}) {
    final shownId = _channel ?? selected?.provider;
    final shown = groups.firstWhere((g) => g.id == shownId, orElse: () => groups.first);
    final efforts = selected?.efforts ?? const <ReasoningEffort>[];
    const inset = SheetTitleBar.inset;

    // 搜索过滤:当前渠道下匹配名字或描述。
    final query = _searchQuery.trim().toLowerCase();
    return Padding(
      padding: const EdgeInsets.fromLTRB(inset, 8, inset, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          // 搜索框 + 渠道按钮,同一行
          Row(
            children: [
              Expanded(
                child: ModelSearchField(
                  controller: _searchController,
                  query: _searchQuery,
                  onChanged: (v) => setState(() => _searchQuery = v),
                  onClear: _clearSearch,
                ),
              ),
              if (groups.length > 1) ...[
                const SizedBox(width: 8),
                PopScope(
                  canPop: !_channelExpanded,
                  onPopInvokedWithResult: (didPop, _) {
                    if (!didPop && _channelExpanded) _toggleChannels();
                  },
                  child: OverlayPortal.overlayChildLayoutBuilder(
                    overlayLocation: OverlayChildLocation.rootOverlay,
                    controller: _channelOverlay,
                    overlayChildBuilder: (overlayContext, info) {
                      final anchor = MatrixUtils.transformRect(info.childPaintTransform, Offset.zero & info.childSize);
                      final media = MediaQueryData.fromView(View.of(overlayContext));
                      return Stack(
                        fit: StackFit.expand,
                        children: [
                          ModalBarrier(
                            key: const ValueKey('model-channel-dismiss'),
                            color: Colors.transparent,
                            semanticsLabel: MaterialLocalizations.of(context).modalBarrierDismissLabel,
                            onDismiss: () {
                              if (_channelExpanded) _toggleChannels();
                            },
                          ),
                          CustomSingleChildLayout(
                            delegate: _ChannelDropdownLayout(
                              anchor: anchor,
                              safeArea: media.padding + media.viewInsets,
                              rtl: Directionality.of(overlayContext) == TextDirection.rtl,
                            ),
                            child: _ChannelDropdownList(
                              groups: groups,
                              shown: shown.id,
                              onSelected: (id) {
                                if (!_channelExpanded) return;
                                _channel = id;
                                _toggleChannels();
                              },
                            ),
                          ),
                        ],
                      );
                    },
                    child: _ChannelPillButton(label: shown.name, expanded: _channelExpanded, onTap: _toggleChannels),
                  ),
                ),
              ],
            ],
          ),
          const SizedBox(height: 10),
          _modelList(shown, selected, readOnly, query),
          _effortSelector(efforts, selected, readOnly),
        ],
      ),
    );
  }

  ({List<ModelInfo> models, List<AgentOption> options}) _nativeEntriesFor(ProviderGroup group) {
    final ids = <String>{};
    final models = <ModelInfo>[];
    final options = <AgentOption>[];
    for (final m in group.models) {
      // Keep the first matching model per ID to match findModel() and
      // NativeModelPicker catalog indexing.
      if (m.provider != group.id || m.id.trim().isEmpty || !ids.add(m.id)) continue;
      models.add(m);
      options.add(AgentOption(id: m.id, label: shortModelName(m.name), description: m.description));
    }
    return (models: models, options: options);
  }

  Widget _modelList(ProviderGroup group, ModelInfo? selected, bool readOnly, String query) {
    final useNative = usesAndroidModelPicker(ref);
    // Keep the platform view within one host and channel. A refreshed
    // catalog updates the revision without tearing down the Android surface.
    if (!identical(_nativeGroup, group) || _searchNative != useNative) {
      _nativeGroup = group;
      _searchNative = useNative;
      if (useNative) {
        final entries = _nativeEntriesFor(group);
        _nativeModels = entries.models;
        _nativeOptions = entries.options;
        _search = ModelSearchIndex(entries.options.length, (i) {
          final option = entries.options[i];
          return (option.label, option.description);
        });
      } else {
        _nativeModels = null;
        _nativeOptions = null;
        _search = ModelSearchIndex(group.models.length, (i) {
          final model = group.models[i];
          return (shortModelName(model.name), model.description);
        });
      }
    }
    if (useNative) {
      final models = _nativeModels!;
      final options = _nativeOptions!;
      if (options.isEmpty) {
        return EmptyView(padding: _emptyPadding, icon: AppIcons.noApiKey, title: context.l10n.viewModelNone);
      }
      final visible = _search.visible(query);
      if (visible.isEmpty) return const _EmptySearch();
      return NativeModelList(
        key: ValueKey((_scope, group.id)),
        models: options,
        visible: visible,
        current: selected?.provider == group.id ? selected?.id : null,
        onPick: readOnly
            ? null
            : (id) {
                if (!mounted || _channelExpanded || !identical(group, _nativeGroup)) return;
                final model = models.where((m) => m.id == id).firstOrNull;
                if (model != null) _pickModel(model, native: true);
              },
      );
    }
    final filtered = query.isEmpty ? group.models : [for (final i in _search.visible(query)) group.models[i]];
    if (filtered.isEmpty) return const _EmptySearch();
    return _modelGrid(filtered, selected, readOnly, ValueKey('${group.id}:$query'));
  }

  Widget _modelGrid(List<ModelInfo> models, ModelInfo? selected, bool readOnly, Key key) {
    final quick = AppMotion.of(context, AppMotion.quick);
    return SmoothSize(
      duration: AppMotion.of(context, AppMotion.standard),
      curve: AppMotion.std,
      alignment: Alignment.topCenter,
      child: AnimatedSwitcher(
        duration: quick,
        switchInCurve: AppMotion.enter,
        switchOutCurve: AppMotion.exit,
        layoutBuilder: (current, previous) => Stack(alignment: Alignment.topCenter, children: [...previous, ?current]),
        child: ModelCardGrid<ModelInfo>(
          key: key,
          entries: [
            for (final model in models)
              (value: model, key: _cardKey(model), name: shortModelName(model.name), description: model.description),
          ],
          selected: selected == null ? null : _cardKey(selected),
          onPick: readOnly ? null : _pickModel,
        ),
      ),
    );
  }

  Widget _effortSelector(List<ReasoningEffort> efforts, ModelInfo? selected, bool readOnly) {
    final effort = _selection?.reasoningEffort;
    final supported = efforts.any((entry) => entry.id == effort);
    void pick(String value) {
      if (identical(findModel(ref.read(modelListViewProvider).value, _selection), selected)) {
        _pickEffort(value);
      }
    }

    final quick = AppMotion.of(context, AppMotion.quick);
    // Fades out first, then the height folds away (and the reverse on the
    // way in), so nothing below jumps.
    return SmoothSize(
      duration: AppMotion.of(context, AppMotion.collapse),
      curve: AppMotion.collapseCurve,
      alignment: Alignment.topCenter,
      child: AnimatedSwitcher(
        duration: quick,
        layoutBuilder: (current, previous) => Stack(alignment: Alignment.topCenter, children: [...previous, ?current]),
        child: efforts.length < 2
            ? const SizedBox(key: ValueKey('none'), width: double.infinity)
            : Column(
                key: const ValueKey('effort'),
                crossAxisAlignment: CrossAxisAlignment.stretch,
                mainAxisSize: MainAxisSize.min,
                children: [
                  const SizedBox(height: 16),
                  // The picker already insets its column, so the label sits 8
                  // inside it -- not another whole inset in from it.
                  SheetSectionLabel(appL10n.viewModelEffort, inset: 0),
                  // The picker already insets its column: the pill spans it,
                  // level with the cards, the search field and its own label.
                  SegmentedPill<String>(
                    height: 40,
                    segments: [
                      for (final e in efforts) PillSegment(e.id, _pickerEffort(selected?.provider, e.id, e.name)),
                    ],
                    selected: supported ? effort! : startingEffort(selected!)!,
                    onChanged: readOnly ? null : pick,
                    // A removed effort leaves the thumb on a suggested fallback.
                    // A tap there must explicitly select it before Save is enabled.
                    onReselect: widget.confirmSelection && !readOnly && effort != null && !supported ? pick : null,
                  ),
                ],
              ),
      ),
    );
  }
}

double pickerControlHeight(BuildContext context) => math.max(40, MediaQuery.textScalerOf(context).scale(14) * 1.4 + 14);

Color _pickerControlFill(BuildContext context) {
  if (DshThemeStyle.of(context).pack != null) {
    return const GlassSurface(tier: GlassTier.card).resolveFinish(context).fill;
  }
  final theme = Theme.of(context);
  return theme.brightness == Brightness.dark
      ? Colors.white.withValues(alpha: 0.07)
      : theme.colorScheme.onSurface.withValues(alpha: 0.06);
}

/// 渠道选择胶囊按钮，显示当前渠道名和箭头。
class _ChannelPillButton extends StatelessWidget {
  const _ChannelPillButton({required this.label, required this.expanded, required this.onTap});

  final String label;
  final bool expanded;
  final VoidCallback onTap;

  static const maxWidth = 150.0;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final quick = AppMotion.of(context, AppMotion.quick);
    return Semantics(
      button: true,
      label: label,
      onTap: onTap,
      excludeSemantics: true,
      child: Pressable(
        onTap: onTap,
        child: SizedBox(
          height: pickerControlHeight(context),
          child: AnimatedContainer(
            duration: quick,
            curve: AppMotion.std,
            padding: const EdgeInsetsDirectional.only(start: 12, end: 10),
            key: const ValueKey('model-channel-control'),
            decoration: ShapeDecoration(
              color: _pickerControlFill(context),
              shape: DshThemeStyle.of(context).pillShape(pickerControlHeight(context)),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(AppIcons.model, size: 14, color: colors.primary),
                const SizedBox(width: 6),
                ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: maxWidth - 60),
                  child: SingleChildScrollView(
                    scrollDirection: Axis.horizontal,
                    physics: const AlwaysScrollableScrollPhysics(),
                    child: Text(
                      label,
                      maxLines: 1,
                      softWrap: false,
                      style: theme.textTheme.labelLarge?.copyWith(fontWeight: FontWeight.w600),
                    ),
                  ),
                ),
                const SizedBox(width: 6),
                AnimatedRotation(
                  turns: expanded ? 0.5 : 0,
                  duration: quick,
                  curve: AppMotion.std,
                  child: Icon(AppIcons.expand, size: 12, color: colors.onSurfaceVariant),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _ChannelDropdownLayout extends SingleChildLayoutDelegate {
  const _ChannelDropdownLayout({required this.anchor, required this.safeArea, required this.rtl});

  final Rect anchor;
  final EdgeInsets safeArea;
  final bool rtl;

  static const _gap = 8.0;
  static const _margin = 16.0;
  static const _maxWidth = 300.0;

  @override
  BoxConstraints getConstraintsForChild(BoxConstraints constraints) {
    final available = math.max(0.0, constraints.maxHeight - safeArea.vertical - _margin * 2);
    final width = math.min(_maxWidth, math.max(0.0, constraints.maxWidth - safeArea.horizontal - _margin * 2));
    final above = anchor.top - _gap - safeArea.top - _margin;
    final below = constraints.maxHeight - safeArea.bottom - _margin - anchor.bottom - _gap;
    // Leave an obvious dismissal area, including in landscape and with the IME up.
    final height = math.min(360.0, math.min(available * 0.68, math.max(144.0, math.max(above, below))));
    return BoxConstraints(minWidth: width, maxWidth: width, maxHeight: height);
  }

  @override
  Offset getPositionForChild(Size size, Size childSize) {
    final left = safeArea.left + _margin;
    final right = math.max(left, size.width - safeArea.right - _margin - childSize.width);
    final top = safeArea.top + _margin;
    final bottom = math.max(top, size.height - safeArea.bottom - _margin - childSize.height);
    final x = rtl ? anchor.left : anchor.right - childSize.width;
    final y = anchor.bottom + _gap <= bottom ? anchor.bottom + _gap : anchor.top - _gap - childSize.height;
    return Offset(x.clamp(left, right), y.clamp(top, bottom));
  }

  @override
  bool shouldRelayout(_ChannelDropdownLayout old) => anchor != old.anchor || safeArea != old.safeArea || rtl != old.rtl;
}

/// 渠道菜单沿用当前主题的弹层材质和分组轮廓。
class _ChannelDropdownList extends StatefulWidget {
  const _ChannelDropdownList({required this.groups, required this.shown, required this.onSelected});

  final List<ProviderGroup> groups;
  final String shown;
  final ValueChanged<String> onSelected;

  @override
  State<_ChannelDropdownList> createState() => _ChannelDropdownListState();
}

class _ChannelDropdownListState extends State<_ChannelDropdownList> {
  final _selected = GlobalKey();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final target = _selected.currentContext;
      if (target != null) Scrollable.of(target).position.ensureVisible(target.findRenderObject()!, alignment: 0.5);
    });
  }

  @override
  Widget build(BuildContext context) {
    final groups = widget.groups;
    final style = DshThemeStyle.of(context);
    final radius = style.groupRadius;
    final shape = style.shapeFor(radius);
    return Semantics(
      container: true,
      child: GlassSurface(
        tier: GlassTier.sheet,
        key: const ValueKey('model-channel-menu'),
        borderRadius: radius,
        child: Material(
          type: MaterialType.transparency,
          clipBehavior: Clip.antiAlias,
          shape: shape,
          child: SingleChildScrollView(
            primary: false,
            padding: const EdgeInsets.all(6),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                for (var i = 0; i < groups.length; i++) ...[
                  if (i > 0) const SizedBox(height: 2),
                  _ChannelDropdownItem(
                    key: groups[i].id == widget.shown ? _selected : null,
                    label: groups[i].name,
                    selected: groups[i].id == widget.shown,
                    onTap: () => widget.onSelected(groups[i].id),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// 菜单里的一行渠道:10 的连续圆角,与 20 的外框同心;选中行染一层
/// 主色,行尾打勾。
class _ChannelDropdownItem extends StatelessWidget {
  const _ChannelDropdownItem({super.key, required this.label, required this.selected, required this.onTap});

  final String label;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final pack = DshThemeStyle.of(context);
    final shape = pack.shapeFor(pack.scaledBorderRadius(AppShape.sm));
    final quick = AppMotion.of(context, AppMotion.quick);
    return Semantics(
      button: true,
      selected: selected,
      inMutuallyExclusiveGroup: true,
      label: label,
      onTap: onTap,
      excludeSemantics: true,
      child: Pressable(
        onTap: onTap,
        child: AnimatedContainer(
          duration: quick,
          curve: AppMotion.std,
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
          decoration: ShapeDecoration(
            color: selected
                ? colors.primary.withValues(alpha: theme.brightness == Brightness.dark ? 0.16 : 0.1)
                : colors.primary.withValues(alpha: 0),
            shape: shape,
          ),
          child: Row(
            children: [
              Expanded(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.bodyLarge?.copyWith(
                    fontWeight: selected ? FontWeight.w600 : FontWeight.w500,
                    color: selected ? colors.primary : null,
                  ),
                ),
              ),
              if (selected) ...[const SizedBox(width: 8), Icon(AppIcons.selected, size: 16, color: colors.primary)],
            ],
          ),
        ),
      ),
    );
  }
}

/// 搜索框与渠道按钮等高，圆角沿用主题输入框的尺寸。
class ModelSearchField extends StatelessWidget {
  const ModelSearchField({
    super.key,
    required this.controller,
    required this.query,
    required this.onChanged,
    required this.onClear,
  });

  final TextEditingController controller;
  final String query;
  final ValueChanged<String> onChanged;
  final VoidCallback onClear;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final height = pickerControlHeight(context);
    final skin = DshThemeStyle.of(context);
    final themed = skin.pack != null;
    final border = OutlineInputBorder(borderRadius: skin.scaledBorderRadius(AppShape.md), borderSide: BorderSide.none);
    final field = TextField(
      controller: controller,
      onChanged: onChanged,
      style: theme.textTheme.bodyMedium,
      textAlignVertical: TextAlignVertical.center,
      decoration: InputDecoration(
        isCollapsed: true,
        contentPadding: EdgeInsetsDirectional.only(end: query.isEmpty ? 12 : 0),
        filled: !themed,
        fillColor: themed ? null : _pickerControlFill(context),
        border: themed ? InputBorder.none : border,
        enabledBorder: themed ? InputBorder.none : border,
        focusedBorder: themed
            ? InputBorder.none
            : border.copyWith(borderSide: BorderSide(color: colors.primary, width: 1.5)),
        prefixIconConstraints: BoxConstraints.tightFor(width: 40, height: height),
        suffixIconConstraints: const BoxConstraints(minWidth: 36),
        prefixIcon: Icon(AppIcons.search, size: 16, color: colors.onSurfaceVariant),
        suffixIcon: query.isEmpty
            ? null
            : IconButton(
                tooltip: context.l10n.commonClear,
                onPressed: onClear,
                icon: Icon(AppIcons.close, size: 16, color: colors.onSurfaceVariant),
              ),
        hintText: appL10n.engineProviderSearchModels,
        hintStyle: theme.textTheme.bodyMedium?.copyWith(color: colors.onSurfaceVariant),
      ),
    );
    return SizedBox(
      height: height,
      child: themed
          ? DecoratedBox(
              key: const ValueKey('model-search-control'),
              decoration: ShapeDecoration(color: _pickerControlFill(context), shape: skin.pillShape(height)),
              child: field,
            )
          : field,
    );
  }
}

/// 搜索无结果时的空状态。
class _EmptySearch extends StatelessWidget {
  const _EmptySearch();

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(AppIcons.search, size: 24, color: colors.onSurfaceVariant),
          const SizedBox(height: 8),
          Text(
            appL10n.engineProviderNoMatchingModels,
            style: theme.textTheme.bodyMedium?.copyWith(color: colors.onSurfaceVariant),
          ),
        ],
      ),
    );
  }
}

Key _cardKey(ModelInfo model) => ValueKey('${model.provider}\u0000${model.id}');

/// One card of a [ModelCardGrid]: [name] as shown, [description] its one line.
typedef ModelCardEntry<T> = ({T value, Key key, String name, String? description});

/// DSH 按名称宽度决定列数，Agent 固定为一列。
class ModelCardGrid<T> extends StatelessWidget {
  const ModelCardGrid({
    super.key,
    this.layout = ModelCardLayout.dsh,
    required this.entries,
    required this.selected,
    required this.onPick,
  });

  final List<ModelCardEntry<T>> entries;
  final ModelCardLayout layout;

  /// The [ModelCardEntry.key] of the selected card.
  final Key? selected;
  final ValueChanged<T>? onPick;

  static const gap = NativeModelList.gap;

  @override
  Widget build(BuildContext context) {
    Widget card(ModelCardEntry<T> entry) => _ModelCard(
      key: entry.key,
      layout: layout,
      name: entry.name,
      description: entry.description,
      selected: entry.key == selected,
      onTap: onPick == null ? null : () => onPick!(entry.value),
    );
    return LayoutBuilder(
      builder: (context, constraints) {
        // Two columns while every name fits its card in two lines; a longer
        // one (a channel's own model name, a price tag after it) gets the
        // whole row, the group in one column.
        if (layout == ModelCardLayout.agent ||
            measureModelCards(
                  modelCardMetrics(context),
                  constraints.maxWidth,
                  entries.length,
                  (i) => entries[i].name,
                  (i) => entries[i].description?.isNotEmpty ?? false,
                ).columns ==
                1) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            children: [
              for (var i = 0; i < entries.length; i++) ...[if (i > 0) const SizedBox(height: gap), card(entries[i])],
            ],
          );
        }
        return _pairs(card);
      },
    );
  }

  Widget _pairs(Widget Function(ModelCardEntry<T>) card) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        for (var i = 0; i < entries.length; i += 2) ...[
          if (i > 0) const SizedBox(height: gap),
          if (i + 1 < entries.length)
            IntrinsicHeight(
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Expanded(child: card(entries[i])),
                  const SizedBox(width: gap),
                  Expanded(child: card(entries[i + 1])),
                ],
              ),
            )
          else
            card(entries[i]),
        ],
      ],
    );
  }
}

/// Agent options keep the description and check visible on a full-width card.
class _ModelCard extends StatelessWidget {
  const _ModelCard({
    super.key,
    required this.name,
    required this.layout,
    required this.description,
    required this.selected,
    required this.onTap,
  });

  final String name;
  final ModelCardLayout layout;
  final String? description;
  final bool selected;
  final VoidCallback? onTap;

  static const horizontalPadding = 14.0;
  static const padding = EdgeInsets.symmetric(horizontal: horizontalPadding, vertical: 12);
  static const border = 1.5;

  static TextStyle? nameStyle(ThemeData theme, {bool selected = false}) =>
      theme.textTheme.titleSmall?.copyWith(height: 1.3, fontWeight: selected ? FontWeight.w600 : FontWeight.w500);

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dsh = DshColors.of(context);
    final dark = theme.brightness == Brightness.dark;
    final agent = layout == ModelCardLayout.agent;
    final pill = layout == ModelCardLayout.hive;
    final description = this.description;
    final style = DshThemeStyle.of(context);
    final edge = BorderSide(
      color: colors.primary.withValues(alpha: selected ? (dark ? 0.7 : 0.55) : 0),
      width: border,
    );
    final duration = AppMotion.of(context, AppMotion.quick);
    return Semantics(
      button: true,
      enabled: onTap != null,
      selected: selected,
      inMutuallyExclusiveGroup: true,
      label: description == null || description.isEmpty ? name : context.l10n.viewDescribedValue(name, description),
      onTap: onTap,
      excludeSemantics: true,
      child: Pressable(
        onTap: onTap,
        child: GlassSurface(
          tier: GlassTier.card,
          stadium: pill,
          borderRadius: pill ? null : style.groupRadius,
          child: AnimatedContainer(
            constraints: BoxConstraints(minHeight: pill ? NativeModelList.compactHeight : 48),
            duration: duration,
            curve: AppMotion.std,
            padding: _ModelCard.padding,
            decoration: ShapeDecoration(
              color: selected
                  ? colors.primary.withValues(alpha: dark ? 0.18 : 0.1)
                  : colors.primary.withValues(alpha: 0),
              shape: pill
                  ? StadiumBorder(side: edge)
                  : style.pack == null
                  ? RoundedSuperellipseBorder(borderRadius: style.groupRadius, side: edge)
                  : style.shapeFor(style.groupRadius, edge),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: pill ? CrossAxisAlignment.center : CrossAxisAlignment.start,
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      // 14 / two lines: the row leaves the name ~109 dp on a
                      // 390 dp phone, so "GPT 5.6 Terra" at titleMedium's 16 was
                      // cut after the first words.
                      Text(
                        name,
                        textAlign: pill ? TextAlign.center : TextAlign.start,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: nameStyle(theme, selected: selected)?.copyWith(
                          color: layout == ModelCardLayout.dsh
                              ? null
                              : selected
                              ? colors.primary
                              : colors.onSurface,
                        ),
                      ),
                      if (description != null && description.isNotEmpty) ...[
                        const SizedBox(height: 3),
                        Text(
                          description,
                          textAlign: pill ? TextAlign.center : TextAlign.start,
                          maxLines: agent ? 2 : 1,
                          overflow: TextOverflow.ellipsis,
                          style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
                        ),
                      ],
                    ],
                  ),
                ),
                if (agent && selected)
                  Padding(
                    padding: const EdgeInsetsDirectional.only(start: 10),
                    child: Icon(Icons.check_rounded, size: 20, color: colors.primary),
                  ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Room around an empty / failed catalog inside the sheet.
const _emptyPadding = EdgeInsets.fromLTRB(32, 16, 32, 8);

/// 目录还在路上:一颗安静的小环,高度和一排模型卡差不多,来了不跳。
class _Loading extends StatelessWidget {
  const _Loading();

  @override
  Widget build(BuildContext context) => SizedBox(
    height: 120,
    child: Center(
      child: SizedBox.square(
        dimension: 20,
        child: CircularProgressIndicator(
          strokeWidth: 2,
          strokeCap: StrokeCap.round,
          color: DshColors.of(context).textTertiary,
        ),
      ),
    ),
  );
}

/// 目录是空的:DSH 0.2.1 在没有可用凭据时不列任何模型。什么都没配就引导去填
/// DeepSeek 的 Key,或者添加别的渠道;配了还是空,多半是 Key 还没同步到引擎或者
/// 无效,去「模型渠道」看。
class _EmptyCatalog extends StatelessWidget {
  const _EmptyCatalog({required this.configured, this.failure});

  /// A DeepSeek key or a custom provider exists.
  final bool configured;
  final String? failure;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final failure = this.failure?.trim();
    void push(Widget page) => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page));
    if (!configured) {
      return EmptyView(
        padding: _emptyPadding,
        icon: AppIcons.apiKey,
        title: l10n.viewModelKeyRequired,
        message: l10n.viewModelProvidersHint,
        action: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            FilledButton(
              onPressed: () => push(const ApiKeyPage(onboarding: false)),
              child: Text(l10n.viewModelEnterKey),
            ),
            const SizedBox(height: 4),
            TextButton(onPressed: () => push(const ProviderFormPage()), child: Text(l10n.viewModelAddProvider)),
          ],
        ),
      );
    }
    return EmptyView(
      padding: _emptyPadding,
      icon: AppIcons.noApiKey,
      title: l10n.viewModelNone,
      message: failure != null && failure.isNotEmpty ? failure : l10n.viewModelKeyHint,
      // An empty picker has no selection to resume after provider management.
      action: FilledButton(
        onPressed: () =>
            Navigator.of(context)
                .pushReplacement<void, void>(MaterialPageRoute<void>(builder: (_) => const ProvidersPage())),
        child: Text(l10n.viewModelManageProviders),
      ),
    );
  }
}
