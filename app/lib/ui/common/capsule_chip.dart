// The quiet filter capsule used where a filter has too
// many options for a SegmentedPill (plugin categories, phone brands).

import 'package:flutter/material.dart';

import '../../feel/feel.dart';
import '../theme/theme.dart';
import 'pressable.dart';

/// 筛选胶囊:未选是很淡的底,选中是墨色实心(筛选不是主操作,不用品牌色)。
/// 放在横向滚动的一行里,彼此间距 8。
class CapsuleChoiceChip extends StatelessWidget {
  const CapsuleChoiceChip({
    super.key,
    required this.label,
    required this.selected,
    required this.onSelected,
    this.icon,
  });

  final String label;
  final bool selected;
  final VoidCallback onSelected;

  /// A small mark before the label, for a capsule of another kind in the row.
  final IconData? icon;

  /// The Android drawer renders these same capsules over its glass surface.
  static Color idleFill(BuildContext context) {
    if (DshThemeStyle.of(context).pack != null) {
      return const GlassSurface(tier: GlassTier.pill).resolveFinish(context).fill;
    }
    final theme = Theme.of(context);
    return theme.brightness == Brightness.dark
        ? Colors.white.withValues(alpha: 0.07)
        : theme.colorScheme.onSurface.withValues(alpha: 0.05);
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final skin = DshThemeStyle.of(context);
    final dark = theme.brightness == Brightness.dark;
    return Pressable(
      behavior: HitTestBehavior.translucent,
      child: Theme(
        // The chip's Material paints canvasColor under the fill; in dark mode
        // that opaque canvas hides the card the 7% white should sit on.
        data: dark || skin.pack != null ? theme.copyWith(canvasColor: Colors.transparent) : theme,
        child: ChoiceChip(
          label: Text(label),
          avatar: icon == null ? null : Icon(icon, size: 14, color: selected ? scheme.surface : scheme.primary),
          selected: selected,
          showCheckmark: false,
          onSelected: (_) => Feel.unlessFelt(onSelected, Haptic.tick),
          shape: skin.pillShape(32),
          side: BorderSide.none,
          visualDensity: VisualDensity.compact,
          materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
          padding: const EdgeInsets.symmetric(horizontal: 6),
          backgroundColor: idleFill(context),
          selectedColor: scheme.onSurface,
          labelStyle: theme.textTheme.labelLarge?.copyWith(
            fontSize: 13,
            color: selected ? scheme.surface : scheme.onSurfaceVariant,
          ),
        ),
      ),
    );
  }
}
