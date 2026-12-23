import 'package:flutter/material.dart';

import '../../state/settings_state.dart';
import 'glass.dart';
import 'semantic_colors.dart';
import 'surfaces.dart';
import 'theme_style.dart';
import 'typography.dart';

typedef NativeThemeFont = ({String id, String file, int revision});

NativeThemeFont? nativeThemeFont(DshThemeStyle style, {String role = 'system'}) {
  final file = role == 'system' ? style.typography.uiFont : role;
  if (style.folderPath == null || !style.loadedFonts.containsKey(file)) return null;
  return (id: style.pack!.id, file: file, revision: style.assetRevision);
}

Map<String, Object> nativeFontFields(NativeThemeFont? font, String? family) => {
  if (font != null)
    'themeFont': {'id': font.id, 'file': font.file, 'revision': font.revision}
  else if (family != null &&
      const {'system', 'NotoSansSC', 'serif', 'monospace', 'JetBrainsMono', 'MapleMonoNF'}.contains(family))
    'family': family,
};

/// Effective UI font fields for a native view: the pack role under followTheme,
/// or the user's explicit choice without any pack `themeFont` asset.
Map<String, Object> nativeUiFontFields(DshThemeStyle style, {String role = 'system', String? family}) {
  if (AppType.uiFont != UiFontChoice.followTheme) {
    return nativeFontFields(null, AppType.sansFamily ?? 'system');
  }
  return nativeFontFields(nativeThemeFont(style, role: role), family);
}

/// Effective monospace fields for a native code/command view. Always uses
/// AppType.monoFamily under an explicit mono choice; in followTheme it resolves
/// the pack's codeFont asset/family.
Map<String, Object> nativeMonoFontFields(DshThemeStyle style) {
  if (AppType.monoFont != MonoFontChoice.followTheme) {
    return nativeFontFields(null, AppType.monoFamily);
  }
  return nativeFontFields(nativeThemeFont(style, role: style.typography.codeFont), style.resolvedMonoFamily);
}

/// Pack-only UI font fields used to preview the followTheme option in pickers.
Map<String, Object> nativeUiPreviewFields(DshThemeStyle style) =>
    nativeFontFields(nativeThemeFont(style), style.packUiPreviewFamily);

/// Pack-only mono font fields used to preview the followTheme option in pickers.
Map<String, Object> nativeMonoPreviewFields(DshThemeStyle style) =>
    nativeFontFields(nativeThemeFont(style, role: style.typography.codeFont), style.packMonoPreviewFamily);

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

/// Flat values keep log updates comparable without re-sending a nested style on every line.
Map<String, Object> nativeCodeWellFields(BuildContext context) {
  final style = DshThemeStyle.of(context);
  if (style.pack == null) return const {};
  final card = nativeCardTheme(context, modelRadius: BorderRadius.circular(style.codeRadius));
  if (card == null) return const {};
  return {'codeShape': card.shape, 'cornerRadius': card.radius, 'borderWidth': style.borderWidth};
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

// Keep UI text separate from the font being previewed by the size editor.
Map<String, Object> nativeSettingsFont(BuildContext context) {
  final font = nativeUiFontFields(
    DshThemeStyle.of(context),
    family: Theme.of(context).textTheme.bodyMedium?.fontFamily,
  );
  return {if (font.isNotEmpty) 'uiFont': font};
}

Map<String, Object> nativeCardFields(BuildContext context, Color fallback) {
  final card = nativeCardTheme(context);
  return {
    ...nativeSettingsFont(context),
    'card': card?.fill ?? fallback.toARGB32(),
    'cardStyle': ?card?.style,
    if (card != null) ...{
      'switchStyle': ?nativeSwitchStyle(context),
      'onAccent': Theme.of(context).colorScheme.onPrimary.toARGB32(),
      'danger': DshColors.of(context).danger.toARGB32(),
    },
  };
}
