// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter/material.dart';

import '../../theme/theme.dart';
import 'theme_role_tag.dart';

/// The text and fill are a pair, including gradient and accent variants.
({Color textColor, Decoration decoration}) userMessageSurface(BuildContext context) {
  final surfaces = DshSurfaces.of(context);
  final themeStyle = DshThemeStyle.of(context);
  final scheme = Theme.of(context).colorScheme;
  final bubbleVariant = themeStyle.components.userBubbleStyle;
  final textColor = switch (bubbleVariant) {
    ThemeUserBubbleStyle.accent => scheme.onPrimaryContainer,
    ThemeUserBubbleStyle.minimal => scheme.onSurface,
    ThemeUserBubbleStyle.gradient => scheme.onPrimary,
    _ => surfaces.onUserBubble,
  };
  final Decoration bubbleDecoration = themeStyle.pack == null
      ? ShapeDecoration(color: surfaces.userBubble, shape: AppShape.bubble)
      : switch (bubbleVariant) {
          ThemeUserBubbleStyle.soft => ShapeDecoration(color: surfaces.userBubble, shape: themeStyle.bubbleShape()),
          ThemeUserBubbleStyle.outlined => ShapeDecoration(
            color: surfaces.userBubble.withValues(alpha: 0.72),
            shape: themeStyle.bubbleShape(
              themeStyle.userBubbleBorder ?? scheme.outlineVariant,
              themeStyle.borderWidth.clamp(0.8, 2.0),
            ),
          ),
          ThemeUserBubbleStyle.accent => ShapeDecoration(
            color: scheme.primaryContainer,
            shape: themeStyle.bubbleShape(),
          ),
          ThemeUserBubbleStyle.minimal => BoxDecoration(
            border: Border(right: BorderSide(color: themeStyle.rule ?? scheme.primary, width: 2.5)),
          ),
          ThemeUserBubbleStyle.gradient => ShapeDecoration(
            gradient: LinearGradient(
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
              colors: [
                scheme.primary,
                Oklch.fromColor(scheme.primary).copyWith(h: (Oklch.fromColor(scheme.primary).h + 24) % 360).toColor(),
              ],
            ),
            shape: themeStyle.bubbleShape(),
          ),
        };
  return (textColor: textColor, decoration: bubbleDecoration);
}

/// Room and peer messages already identify their speaker above the text.
Widget assistantMessageSurface(BuildContext context, Widget child, {bool showRole = false}) {
  final themeStyle = DshThemeStyle.of(context);
  if (themeStyle.pack == null) return child;
  final scheme = Theme.of(context).colorScheme;
  final rule = themeStyle.rule ?? scheme.primary.withValues(alpha: 0.65);
  final Widget body = switch (themeStyle.components.assistantStyle) {
    ThemeAssistantStyle.plain => child,
    // Full width: a short reply's card is as wide as a long one's.
    ThemeAssistantStyle.card => SizedBox(
      width: double.infinity,
      child: DecoratedBox(
        decoration: ShapeDecoration(
          color: themeStyle.assistantBubble ?? DshSurfaces.of(context).card.fill,
          shape: themeStyle.cardShape(themeStyle.assistantBorder ?? scheme.outlineVariant, themeStyle.borderWidth),
        ),
        child: Padding(padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10), child: child),
      ),
    ),
    ThemeAssistantStyle.leftRule => DecoratedBox(
      decoration: BoxDecoration(
        color: DshSurfaces.of(context).hasWallpaper
            ? themeStyle.assistantBubble ?? scheme.surface.withValues(alpha: 0.36)
            : null,
        border: Border(left: BorderSide(color: rule, width: 2.5)),
      ),
      child: Padding(padding: const EdgeInsets.only(left: 12), child: child),
    ),
    // Only the tint and the rule are clipped to the card's corners; the
    // text is not, so nothing in it is cut.
    ThemeAssistantStyle.quote => SizedBox(
      width: double.infinity,
      child: Stack(
        children: [
          Positioned.fill(
            child: themeStyle.clipFor(
              themeStyle.cardRadius,
              DecoratedBox(
                decoration: BoxDecoration(
                  color: scheme.primary.withValues(alpha: 0.06),
                  border: Border(left: BorderSide(color: rule, width: 3)),
                ),
              ),
            ),
          ),
          if (themeStyle.assistantBorder case final border?)
            Positioned.fill(
              child: DecoratedBox(
                decoration: ShapeDecoration(shape: themeStyle.cardShape(border, themeStyle.borderWidth)),
              ),
            ),
          Padding(padding: const EdgeInsets.fromLTRB(15, 10, 12, 10), child: child),
        ],
      ),
    ),
    ThemeAssistantStyle.glass => SizedBox(
      width: double.infinity,
      child: Builder(
        builder: (context) {
          final card = DshSurfaces.of(context).card;
          final customFill = themeStyle.assistantBubble;
          final fallbackFill = customFill == null ? card.fallbackFill : Color.alphaBlend(customFill, card.fallbackFill);
          return GlassSurface(
            tier: GlassTier.card,
            borderRadius: BorderRadius.all(Radius.circular(themeStyle.cardRadius)),
            style: card.copyWith(
              fill: customFill ?? card.fill,
              fallbackFill: fallbackFill,
              hairline: themeStyle.assistantBorder ?? card.hairline,
              hairlineWidth: themeStyle.borderWidth,
            ),
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
            child: child,
          );
        },
      ),
    ),
  };
  if (!showRole) return body;
  final tag = themeRoleTag(context, themeStyle, user: false);
  if (tag == null) return body;
  return Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [tag, body]);
}
