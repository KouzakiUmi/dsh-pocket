import 'package:flutter/material.dart';

import '../common/smooth_size.dart';
import '../theme/theme.dart';

/// The input's command, reference and room-member menus use the same surface.
/// Keep the stock veil over scrolling messages. A theme supplies its own sheet
/// fill and reduced-transparency fallback, so don't cover it with another tint.
class ComposerPopover extends StatelessWidget {
  const ComposerPopover({super.key, required this.label, required this.radius, required this.child});

  static const rowInset = 6.0;

  final String label;
  final double radius;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final style = DshThemeStyle.of(context);
    final stock = style.pack == null;
    final corners = BorderRadius.circular(stock ? radius : style.composerRadius);
    return Semantics(
      container: true,
      label: label,
      child: GlassSurface(
        tier: GlassTier.sheet,
        borderRadius: corners,
        child: Material(
          color: stock ? DshSurfaces.of(context).backdropTop.withValues(alpha: 0.94) : Colors.transparent,
          clipBehavior: Clip.antiAlias,
          shape: stock ? RoundedSuperellipseBorder(borderRadius: corners) : style.shapeFor(corners),
          child: SmoothSize(
            duration: AppMotion.of(context, AppMotion.quick),
            curve: AppMotion.std,
            alignment: Alignment.bottomCenter,
            child: child,
          ),
        ),
      ),
    );
  }
}

ShapeBorder suggestionShape(BuildContext context, {required double radius, required double inset}) {
  final style = DshThemeStyle.of(context);
  return style.pack == null
      ? RoundedSuperellipseBorder(borderRadius: BorderRadius.circular(radius - inset))
      : style.shapeFor(BorderRadius.circular((style.composerRadius - inset).clamp(0, 44)));
}
