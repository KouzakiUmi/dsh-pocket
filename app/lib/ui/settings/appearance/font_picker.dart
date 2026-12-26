// 设置 › 主题 › 字体: interface and code fonts are separate choices. The
// bundled faces come from Phanthy Pocket; only the font files and their OFL
// notices were taken, not its picker implementation.

import 'package:flutter/foundation.dart' show defaultTargetPlatform;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../theme/theme_style.dart';
import '../../../l10n/l10n.dart';
import '../../../state/settings_state.dart';
import '../../common/app_sheet.dart';
import '../../theme/app_icons.dart';
import '../settings_widgets.dart';

const _sample = 'Ag 永 01';
typedef _FontOption<T> = (T, String, String);

String get _systemUiFamily => defaultTargetPlatform == TargetPlatform.iOS ? '.SF UI Text' : 'Roboto';

String uiFontLabel(L10n l10n, UiFontChoice font) => switch (font) {
  UiFontChoice.followTheme => l10n.hubSettingsFontFollowTheme,
  UiFontChoice.system => l10n.commonFollowSystem,
  UiFontChoice.sourceHan => l10n.hubSettingsFontSourceHan,
};

String monoFontLabel(L10n l10n, MonoFontChoice font) => switch (font) {
  MonoFontChoice.followTheme => l10n.hubSettingsFontFollowTheme,
  MonoFontChoice.jetBrains => l10n.hubSettingsFontJetBrains,
  MonoFontChoice.maple => l10n.hubSettingsFontMaple,
  MonoFontChoice.system => l10n.hubSettingsFontSystemMono,
};

/// The two font rows on the appearance page.
class FontPickers extends ConsumerWidget {
  const FontPickers({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final uiFont = ref.watch(settingsProvider.select((s) => s.uiFont));
    final monoFont = ref.watch(settingsProvider.select((s) => s.monoFont));
    final themeStyle = DshThemeStyle.of(context);
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        SettingsTile(
          spot: Spots.uiFont,
          icon: AppIcons.textSize,
          title: l10n.hubSettingsUiFont,
          value: ConstrainedBox(
            constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * 0.36),
            child: Text(uiFontLabel(l10n, uiFont), maxLines: 1, overflow: TextOverflow.ellipsis),
          ),
          onTap: () async {
            final selected = await showAppSheet<UiFontChoice>(
              context,
              builder: (sheet) => _FontSheet<UiFontChoice>(
                title: l10n.hubSettingsUiFont,
                options: [
                  (
                    UiFontChoice.followTheme,
                    l10n.hubSettingsFontFollowTheme,
                    themeStyle.packUiPreviewFamily ?? _systemUiFamily,
                  ),
                  (UiFontChoice.system, l10n.commonFollowSystem, _systemUiFamily),
                  (UiFontChoice.sourceHan, l10n.hubSettingsFontSourceHan, 'NotoSansSC'),
                ],
                selected: uiFont,
              ),
            );
            if (selected != null && context.mounted) await ref.read(settingsProvider.notifier).setUiFont(selected);
          },
        ),
        SettingsTile(
          spot: Spots.monoFont,
          icon: AppIcons.code,
          title: l10n.hubSettingsMonoFont,
          value: ConstrainedBox(
            constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * 0.36),
            child: Text(monoFontLabel(l10n, monoFont), maxLines: 1, overflow: TextOverflow.ellipsis),
          ),
          onTap: () async {
            final selected = await showAppSheet<MonoFontChoice>(
              context,
              builder: (sheet) => _FontSheet<MonoFontChoice>(
                title: l10n.hubSettingsMonoFont,
                options: [
                  (MonoFontChoice.followTheme, l10n.hubSettingsFontFollowTheme, themeStyle.packMonoPreviewFamily),
                  (MonoFontChoice.jetBrains, l10n.hubSettingsFontJetBrains, 'JetBrainsMono'),
                  (MonoFontChoice.maple, l10n.hubSettingsFontMaple, 'MapleMonoNF'),
                  (MonoFontChoice.system, l10n.hubSettingsFontSystemMono, 'monospace'),
                ],
                selected: monoFont,
              ),
            );
            if (selected != null && context.mounted) await ref.read(settingsProvider.notifier).setMonoFont(selected);
          },
        ),
      ],
    );
  }
}

class _FontSheet<T extends Enum> extends ConsumerWidget {
  const _FontSheet({required this.title, required this.options, required this.selected});

  final String title;
  final List<_FontOption<T>> options;
  final T selected;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return SafeArea(
      top: false,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SheetHeader(title),
          Flexible(
            child: _flutterOptions(context),
          ),
          const SizedBox(height: 12),
        ],
      ),
    );
  }

  Widget _flutterOptions(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return SingleChildScrollView(
      child: SheetGroup(
        children: [
          for (final (value, label, family) in options)
            ListTile(
              selected: value == selected,
              title: Text(label, style: TextStyle(fontFamily: family)),
              subtitle: Text(_sample, style: TextStyle(fontFamily: family)),
              trailing: Icon(
                value == selected ? AppIcons.radioOn : AppIcons.radioOff,
                color: value == selected ? colors.primary : null,
              ),
              onTap: () => Navigator.of(context).pop(value),
            ),
        ],
      ),
    );
  }
}
