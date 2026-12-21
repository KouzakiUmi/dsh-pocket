import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/native_card_theme.dart';
import '../../l10n/l10n.dart';
import '../../state/locale_state.dart';

/// Platform view type registered by `NativeLanguagePlugin`.
const nativeLanguageViewType = 'dsh/native/language';

const nativeLanguageErrorKey = ValueKey('native-language-error');
const nativeLanguageRetryKey = ValueKey('native-language-retry');

/// Initial height for 7 options (~52dp each) plus sheet bottom padding.
/// `NativeLanguagePanel` reports measured height on layout and font-scale changes.
const nativeLanguageInitialHeight = 384.0;

String labelForAppLanguage(L10n l10n, AppLanguage language) => switch (language) {
  AppLanguage.system => l10n.localeSystem,
  AppLanguage.zh => l10n.localeZh,
  AppLanguage.en => l10n.localeEn,
  AppLanguage.ja => l10n.localeJa,
  AppLanguage.ru => l10n.localeRu,
  AppLanguage.es => l10n.localeEs,
  AppLanguage.ko => l10n.localeKo,
};

/// Codec-safe payload sent to `NativeLanguagePanel`.
///
/// `appLanguageProvider` and persistence stay owned by Dart; native renders
/// the 7-item single-choice list and emits `select` once per attempt.
Map<String, Object> nativeLanguageModel(BuildContext context, {required int viewEpoch, required AppLanguage selected}) {
  final l10n = context.l10n;
  final colors = Theme.of(context).colorScheme;
  return {
    'viewEpoch': viewEpoch,
    'selectedId': selected.name,
    'options': [
      for (final option in AppLanguage.values) {'id': option.name, 'label': labelForAppLanguage(l10n, option)},
    ],
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    ...nativeCardFields(context, colors.surfaceContainerLowest),
    'accent': colors.primary.toARGB32(),
    'selection': colors.primaryContainer.toARGB32(),
    'divider': colors.outlineVariant.toARGB32(),
  };
}

/// Parses a `select` action emitted by `NativeLanguagePanel`.
({int viewEpoch, AppLanguage language})? parseNativeLanguageSelect(MethodCall call) {
  if (call.method != 'select') return null;
  final args = call.arguments;
  if (args is! Map) return null;
  final viewEpoch = args['viewEpoch'];
  final rawLanguage = args['language'];
  if (viewEpoch is! int || viewEpoch < 1) return null;
  if (rawLanguage is! String) return null;
  for (final option in AppLanguage.values) {
    if (option.name == rawLanguage) {
      return (viewEpoch: viewEpoch, language: option);
    }
  }
  return null;
}
