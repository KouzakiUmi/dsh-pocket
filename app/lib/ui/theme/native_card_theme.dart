import 'package:flutter/material.dart';

import 'glass.dart';
import 'semantic_colors.dart';
import 'surfaces.dart';
import 'theme_style.dart';

typedef NativeThemeFont = ({String id, String file, int revision});

NativeThemeFont? nativeThemeFont(DshThemeStyle style) {
  final file = style.typography.uiFont;
  if (style.folderPath == null || !style.loadedFonts.containsKey(file)) return null;
  return (id: style.pack!.id, file: file, revision: style.assetRevision);
}

Map<String, Object> nativeFontFields(NativeThemeFont? font, String? family) => {
  if (font != null)
    'themeFont': {'id': font.id, 'file': font.file, 'revision': font.revision}
  else if (family != null &&
      const {'NotoSansSC', 'serif', 'monospace', 'JetBrainsMono', 'MapleMonoNF'}.contains(family))
    'family': family,
};

/// Geometry and paint resolved by the same surface as SheetGroup. A native
/// view can draw the fill and edges over the Flutter backdrop, without
/// receiving the pack, wallpaper path or any theme-specific assets.
typedef NativeCardTheme = ({int fill, String shape, double radius, int stroke, double width, int rim});

extension NativeCardFields on NativeCardTheme {
  Map<String, Object> get style => {'shape': shape, 'radius': radius, 'stroke': stroke, 'width': width, 'rim': rim};
}

NativeCardTheme? nativeCardTheme(BuildContext context, {BorderRadius? modelRadius}) {
  final theme = DshThemeStyle.of(context);
  if (theme.pack == null && modelRadius == null) return null;
  if (Theme.of(context).extension<DshSurfaces>() == null) return null;
  final radius = modelRadius ?? theme.groupRadius;
  final glass = GlassSurface(tier: GlassTier.card, borderRadius: radius).resolveFinish(context);
  // shapeFor has already converted the requested radius into a bevel cut.
  final (shape, corner) = switch (glass.shape) {
    BeveledRectangleBorder(:final borderRadius) => ('bevel', borderRadius),
    RoundedRectangleBorder(:final borderRadius) => ('round', borderRadius),
    _ => ('squircle', radius),
  };
  return (
    fill: glass.fill.toARGB32(),
    shape: shape,
    radius: corner.resolve(glass.direction).topLeft.x,
    stroke: glass.style.hairline.toARGB32(),
    width: glass.style.hairlineWidth.clamp(0.5, double.infinity),
    rim: glass.style.rim.toARGB32(),
  );
}

Map<String, int>? nativeSwitchStyle(BuildContext context) {
  if (DshThemeStyle.of(context).pack == null) return null;
  final switches = Theme.of(context).switchTheme;
  const on = {WidgetState.selected};
  const off = <WidgetState>{};
  return {
    'onTrack': ?switches.trackColor?.resolve(on)?.toARGB32(),
    'offTrack': ?switches.trackColor?.resolve(off)?.toARGB32(),
    'onThumb': ?switches.thumbColor?.resolve(on)?.toARGB32(),
    'offThumb': ?switches.thumbColor?.resolve(off)?.toARGB32(),
    'check': ?switches.thumbIcon?.resolve(on)?.color?.toARGB32(),
  };
}

Map<String, Object> nativeCardFields(BuildContext context, Color fallback) {
  final card = nativeCardTheme(context);
  return {
    'card': card?.fill ?? fallback.toARGB32(),
    'cardStyle': ?card?.style,
    if (card != null) ...{
      'switchStyle': ?nativeSwitchStyle(context),
      'onAccent': Theme.of(context).colorScheme.onPrimary.toARGB32(),
      'danger': DshColors.of(context).danger.toARGB32(),
    },
  };
}
