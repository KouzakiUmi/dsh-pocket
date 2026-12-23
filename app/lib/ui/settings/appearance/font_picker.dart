// 设置 › 主题 › 字体: interface and code fonts are separate choices. The
// bundled faces come from Phanthy Pocket; only the font files and their OFL
// notices were taken, not its picker implementation.

import 'package:flutter/foundation.dart' show defaultTargetPlatform;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../theme/native_card_theme.dart';
import '../../theme/theme_style.dart';
import '../../../l10n/l10n.dart';
import '../../../state/android_features.dart';
import '../../../state/settings_state.dart';
import '../../common/app_sheet.dart';
import '../../common/native_panel_host.dart';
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
    final android = ref.watch(operatingSystemProvider) == 'android';
    return SafeArea(
      top: false,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SheetHeader(title),
          Flexible(
            child: android ? _NativeFontOptions<T>(options: options, selected: selected) : _flutterOptions(context),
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

class _NativeFontOptions<T extends Enum> extends StatefulWidget {
  const _NativeFontOptions({required this.options, required this.selected});

  final List<_FontOption<T>> options;
  final T selected;

  @override
  State<_NativeFontOptions<T>> createState() => _NativeFontOptionsState<T>();
}

class _NativeFontOptionsState<T extends Enum> extends State<_NativeFontOptions<T>> {
  int _epoch = 1;
  bool _current = true;
  bool _settled = false;

  String get _kind => widget.selected is UiFontChoice ? 'ui' : 'mono';

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    // A tap reaching the native list just as another route covers it can
    // lock its rows. Give the visible sheet a fresh selection attempt.
    if (!_current && current) _epoch++;
    _current = current;
  }

  Future<void> _select(MethodCall call) async {
    if (_settled || call.method != 'select') return;
    final args = call.arguments;
    if (args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _epoch || args['kind'] != _kind) return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isActive || !route.isCurrent) return;
    for (final (value, _, _) in widget.options) {
      if (value.name != args['id']) continue;
      _settled = true;
      route.navigator!.pop(value);
      return;
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return NativePanelHost(
      viewType: 'dsh/native/font_picker',
      initialHeight: 16.0 + 76.0 * widget.options.length,
      autoResize: true,
      eagerGestures: true,
      errorKey: const ValueKey('native-font-picker-error'),
      retryKey: const ValueKey('native-font-picker-retry'),
      errorMessage: context.l10n.commonFailedTryAgain,
      onRetry: () => setState(() => _epoch++),
      onAction: _select,
      model: {
        'viewEpoch': _epoch,
        'kind': _kind,
        'selectedId': widget.selected.name,
        'sample': _sample,
        'options': [
          for (final (value, label, _) in widget.options) {'id': value.name, 'label': label},
        ],
        'followThemeFont': _kind == 'ui'
            ? nativeUiPreviewFields(DshThemeStyle.of(context))
            : nativeMonoPreviewFields(DshThemeStyle.of(context)),
        'fg': colors.onSurface.toARGB32(),
        'muted': colors.onSurfaceVariant.toARGB32(),
        ...nativeCardFields(context, colors.surfaceContainerLowest),
        'accent': colors.primary.toARGB32(),
        'divider': colors.outlineVariant.toARGB32(),
      },
    );
  }
}
