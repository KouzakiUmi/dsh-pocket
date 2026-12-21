import 'package:flutter/material.dart';

import '../../state/table_tint_state.dart';
import 'theme.dart';

/// The reply and both settings previews use the same wallpaper and dark-mode fills.
({Color header, Color? stripe}) tableTintColors(ThemeData theme, TableTint tint) {
  final ink = theme.colorScheme.onSurface;
  final dark = theme.brightness == Brightness.dark;
  final guarded = theme.extension<DshSurfaces>()?.wallpaperGuarded ?? false;
  return tableTintFills(
    tint,
    headerColor: guarded ? ink.withValues(alpha: dark ? 0.10 : 0.08) : theme.extension<DshColors>()!.codeWellHeader,
    stripeColor: ink.withValues(alpha: dark ? 0.06 : 0.05),
  );
}
