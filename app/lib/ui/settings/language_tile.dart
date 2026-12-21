import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/locale_state.dart';
import '../common/app_sheet.dart';
import '../common/list_page_row.dart';
import '../common/native_panel_host.dart';
import '../common/sheet_title_bar.dart';
import '../theme/app_icons.dart';
import 'native_language.dart';
import 'settings_widgets.dart';

/// 设置 → 通用: 语言 (跟随系统 / 简体中文 / English / 日本語 / Русский / Español / 한국어).
/// Language names are written in their own language, the way system pickers show them.
class LanguageSettingsTile extends ConsumerWidget {
  const LanguageSettingsTile({super.key, this.tint = 0});

  final int tint;

  static String labelFor(L10n l10n, AppLanguage language) => labelForAppLanguage(l10n, language);

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final language = ref.watch(appLanguageProvider);
    final isAndroid = ref.watch(operatingSystemProvider) == 'android';
    return SettingsTile(
      key: const ValueKey('settings-language'),
      icon: AppIcons.translate,
      tint: tint,
      spot: Spots.language,
      value: Text(labelFor(l10n, language)),
      onTap: () => unawaited(_pick(context, ref, language, isAndroid: isAndroid)),
    );
  }

  Future<void> _pick(
    BuildContext context,
    WidgetRef ref,
    AppLanguage selected, {
    required bool isAndroid,
  }) async {
    final l10n = context.l10n;
    ModalRoute<Object?>? sheetRoute;
    final picked = await showAppSheet<AppLanguage>(
      context,
      isScrollControlled: true,
      onRouteChanged: (route, _) => sheetRoute ??= route,
      builder: (sheet) {
        final max = MediaQuery.sizeOf(sheet).height * 0.62;
        if (isAndroid) {
          return SafeArea(
            top: false,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SheetTitleBar(l10n.localeTitle),
                ConstrainedBox(
                  constraints: BoxConstraints(maxHeight: max),
                  child: _NativeLanguageSheetBody(initialSelected: selected, sheetRoute: sheetRoute),
                ),
              ],
            ),
          );
        }
        final primary = Theme.of(sheet).colorScheme.primary;
        return SafeArea(
          top: false,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              SheetTitleBar(l10n.localeTitle),
              ConstrainedBox(
                constraints: BoxConstraints(maxHeight: max),
                child: SingleChildScrollView(
                  padding: const EdgeInsets.only(bottom: 16),
                  child: SheetGroup(
                    children: [
                      for (final option in AppLanguage.values)
                        Semantics(
                          selected: option == selected,
                          inMutuallyExclusiveGroup: true,
                          child: ListPageRow(
                            key: ValueKey('language-option-${option.name}'),
                            title: labelFor(l10n, option),
                            trailing: option == selected ? Icon(AppIcons.selected, size: 20, color: primary) : null,
                            chevron: false,
                            onTap: () => Navigator.pop(sheet, option),
                          ),
                        ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        );
      },
    );
    if (picked != null && picked != selected && context.mounted) {
      await ref.read(appLanguageProvider.notifier).set(picked);
    }
  }
}

class _NativeLanguageSheetBody extends ConsumerStatefulWidget {
  const _NativeLanguageSheetBody({required this.initialSelected, required this.sheetRoute});

  final AppLanguage initialSelected;
  final ModalRoute<Object?>? sheetRoute;

  @override
  ConsumerState<_NativeLanguageSheetBody> createState() => _NativeLanguageSheetBodyState();
}

class _NativeLanguageSheetBodyState extends ConsumerState<_NativeLanguageSheetBody> {
  int _viewEpoch = 1;
  bool _settled = false;
  bool _routeCurrent = true;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current) {
      // NativePanelHost drops actions while covered, after native has locked
      // its rows. A fresh epoch re-arms selection when the sheet returns.
      _viewEpoch++;
      _settled = false;
    }
    _routeCurrent = current;
  }

  void _handleRetry() {
    if (!mounted) return;
    setState(() {
      _viewEpoch++;
      _settled = false;
    });
  }

  Future<void> _handleAction(MethodCall call) async {
    final pick = parseNativeLanguageSelect(call);
    if (pick == null) {
      throw ArgumentError('Unexpected language picker command ${call.method}: ${call.arguments}');
    }
    if (_settled || pick.viewEpoch != _viewEpoch) return;
    final route = widget.sheetRoute ?? ModalRoute.of(context);
    if (route == null || !route.isCurrent || !route.isActive) return;
    _settled = true;
    route.navigator?.pop(pick.language);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final selected = ref.watch(appLanguageProvider);
    return NativePanelHost(
      viewType: nativeLanguageViewType,
      initialHeight: nativeLanguageInitialHeight,
      autoResize: true,
      eagerGestures: true,
      errorKey: nativeLanguageErrorKey,
      retryKey: nativeLanguageRetryKey,
      errorTitle: l10n.localeTitle,
      errorMessage: l10n.commonFailedTryAgain,
      onRetry: _handleRetry,
      model: nativeLanguageModel(context, viewEpoch: _viewEpoch, selected: selected),
      onAction: _handleAction,
    );
  }
}
