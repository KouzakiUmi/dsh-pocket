// Adaptive thinking-depth selector for external agents.
//
// Keeps the compact single-row [SegmentedPill] when there are few options that
// comfortably fit the sheet width at the active system text scale. Switches to
// natural-width wrapping pills when there are many options (e.g. Codex's 8
// depths including `persistent`) or any label would otherwise shrink.

import 'package:dsh_client/dsh_client.dart' show AgentOption;
import 'package:flutter/material.dart';

import '../../../feel/feel.dart';
import '../../common/segmented_pill.dart';
import '../../theme/theme.dart';
import '../model_sheet.dart' show effortLabel;

/// A thinking-depth option after duplicate display-label disambiguation.
typedef EffortChoice = ({String? value, String label});

/// Returns options with human-readable labels, appending `(<id>)` only when
/// two or more options resolve to the same display label (for example `off` and
/// `none` both mapping to 「不思考」, or two custom options both named 「超高」).
/// Callbacks always emit the original [EffortChoice.value].
List<EffortChoice> disambiguateEffortChoices(List<EffortChoice> raw) {
  final counts = <String, int>{};
  for (final choice in raw) {
    counts[choice.label] = (counts[choice.label] ?? 0) + 1;
  }
  return [
    for (final choice in raw)
      if (choice.value != null && (counts[choice.label] ?? 0) > 1)
        (value: choice.value, label: '${choice.label} (${choice.value})')
      else
        choice,
  ];
}

/// Thinking-depth selector that stays a [SegmentedPill] when few options fit
/// at the current width and font scale, and wraps into readable pills otherwise.
class AgentEffortPicker extends StatelessWidget {
  const AgentEffortPicker({
    super.key,
    required this.efforts,
    required this.selected,
    required this.onChanged,
    required this.defaultLabel,
    this.includeDefault = true,
    this.height = 40,
  });

  final List<AgentOption> efforts;
  final String? selected;

  /// Null disables the selector.
  final ValueChanged<String?>? onChanged;
  final String defaultLabel;

  /// False on live Pi chats, which pick strictly from reported ACP options.
  final bool includeDefault;
  final double height;

  static const maxSegmentedCount = 5;
  static const wrapSpacing = 8.0;
  static const _pillRadius = 20.0;
  static const _pillBorder = 1.5;

  @override
  Widget build(BuildContext context) {
    final choices = disambiguateEffortChoices([
      if (includeDefault) (value: null, label: defaultLabel),
      for (final option in efforts) (value: option.id, label: effortLabel(option.id, option.label)),
    ]);
    if (choices.isEmpty) return const SizedBox.shrink();
    return LayoutBuilder(
      builder: (context, constraints) {
        final labels = [for (final c in choices) c.label];
        final needed = SegmentedPill.naturalWidth(context, labels);
        final fitsWidth = !constraints.maxWidth.isFinite || needed <= constraints.maxWidth;
        if (choices.length >= 2 && choices.length <= maxSegmentedCount && fitsWidth) {
          return SegmentedPill<String?>(
            height: height,
            segments: [for (final c in choices) PillSegment(c.value, c.label)],
            selected: selected,
            onChanged: onChanged,
          );
        }
        return _EffortPillWrap(
          choices: choices,
          selected: selected,
          onChanged: onChanged,
          minHeight: height,
          maxWidth: constraints.maxWidth,
        );
      },
    );
  }
}

class _EffortPillWrap extends StatelessWidget {
  const _EffortPillWrap({
    required this.choices,
    required this.selected,
    required this.onChanged,
    required this.minHeight,
    required this.maxWidth,
  });

  final List<EffortChoice> choices;
  final String? selected;
  final ValueChanged<String?>? onChanged;
  final double minHeight;
  final double maxWidth;

  void _pick(String? value) {
    final callback = onChanged;
    if (callback == null || value == selected) return;
    Feel.tick();
    callback(value);
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dark = theme.brightness == Brightness.dark;
    final (:track, thumb: _) = SegmentedPill.fills(theme);
    final baseStyle = SegmentedPill.labelStyle(context);
    final enabled = onChanged != null;
    final pillConstraints = maxWidth.isFinite
        ? BoxConstraints(minHeight: minHeight, maxWidth: maxWidth)
        : BoxConstraints(minHeight: minHeight);
    final skin = DshThemeStyle.of(context);
    final shape = skin.pack == null
        ? RoundedRectangleBorder(borderRadius: BorderRadius.circular(AgentEffortPicker._pillRadius))
        : skin.pillShape(minHeight);

    return Opacity(
      opacity: enabled ? 1 : 0.5,
      child: Wrap(
        spacing: AgentEffortPicker.wrapSpacing,
        runSpacing: AgentEffortPicker.wrapSpacing,
        children: [
          for (final choice in choices)
            _buildPill(
              choice: choice,
              isSelected: choice.value == selected,
              enabled: enabled,
              fill: choice.value == selected ? colors.primary.withValues(alpha: dark ? 0.22 : 0.12) : track,
              borderColor: choice.value == selected ? colors.primary : Colors.transparent,
              textStyle: baseStyle.copyWith(
                fontWeight: choice.value == selected ? FontWeight.w600 : FontWeight.w500,
                color: choice.value == selected ? colors.onSurface : colors.onSurfaceVariant,
              ),
              constraints: pillConstraints,
              shape: shape,
            ),
        ],
      ),
    );
  }

  Widget _buildPill({
    required EffortChoice choice,
    required bool isSelected,
    required bool enabled,
    required Color fill,
    required Color borderColor,
    required TextStyle textStyle,
    required BoxConstraints constraints,
    required OutlinedBorder shape,
  }) {
    final onTap = enabled ? () => _pick(choice.value) : null;
    return Semantics(
      key: ValueKey(('agent-effort', choice.value)),
      button: true,
      enabled: enabled,
      selected: isSelected,
      inMutuallyExclusiveGroup: true,
      label: choice.label,
      onTap: onTap,
      excludeSemantics: true,
      child: Material(
        type: MaterialType.transparency,
        child: InkWell(
          onTap: onTap,
          customBorder: shape,
          child: ConstrainedBox(
            constraints: constraints,
            child: DecoratedBox(
              decoration: ShapeDecoration(
                color: fill,
                shape: shape.copyWith(
                  side: BorderSide(color: borderColor, width: AgentEffortPicker._pillBorder),
                ),
              ),
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [Text(choice.label, textAlign: TextAlign.center, softWrap: true, style: textStyle)],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
