import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/native_card_theme.dart';
import '../../l10n/l10n.dart';
import '../../share_code/share_models.dart';
import '../theme/theme.dart';

/// Platform view type registered by `NativeReplyPrefsPlugin`.
const nativeReplyPrefsViewType = 'dsh/native/reply_prefs';

const nativeReplyPrefsErrorKey = ValueKey('native-reply-prefs-error');
const nativeReplyPrefsRetryKey = ValueKey('native-reply-prefs-retry');

/// Codec-safe payload sent to `NativeReplyPrefsPanel`.
///
/// File I/O and `GuestFs` ownership remain strictly in Dart; native renders
/// the multiline editor and reports drafts and save requests back.
Map<String, Object> nativeReplyPrefsModel(
  BuildContext context, {
  required int viewEpoch,
  required int ackEditSeq,
  required int ackSaveSeq,
  required bool loaded,
  required bool saving,
  required String text,
  required String savedText,
  required String? error,
  String? retryLabel,
}) {
  final l10n = context.l10n;
  final colors = Theme.of(context).colorScheme;
  final dshColors = DshColors.of(context);
  return {
    'viewEpoch': viewEpoch,
    'ackEditSeq': ackEditSeq,
    'ackSaveSeq': ackSaveSeq,
    'maxChars': ProfileShare.maxAgentsMdChars,
    'loaded': loaded,
    'saving': saving,
    'text': text,
    'savedText': savedText,
    'description': l10n.pluginsPreferencesDescription,
    'hint': l10n.pluginsPreferencesHint,
    'saveLabel': l10n.commonSave,
    'savingLabel': l10n.pluginsSaving,
    'error': error ?? '',
    'retryLabel': retryLabel ?? '',
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    ...nativeCardFields(context, colors.surfaceContainerLowest),
    'border': colors.outlineVariant.toARGB32(),
    'accent': colors.primary.toARGB32(),
    'onAccent': colors.onPrimary.toARGB32(),
    'danger': dshColors.danger.toARGB32(),
    'disabledBg': colors.onSurface.withValues(alpha: 0.12).toARGB32(),
    'disabledFg': colors.onSurface.withValues(alpha: 0.38).toARGB32(),
  };
}

/// Parses a `draftChanged` action emitted by `NativeReplyPrefsPanel`.
({int viewEpoch, String text, int editSeq})? parseNativeReplyPrefsDraft(MethodCall call) {
  if (call.method != 'draftChanged') return null;
  final args = call.arguments;
  if (args is! Map) return null;
  final viewEpoch = args['viewEpoch'];
  final text = args['text'];
  final editSeq = args['editSeq'];
  if (viewEpoch is! int || viewEpoch < 1) return null;
  if (text is! String) return null;
  if (editSeq is! int || editSeq < 1) return null;
  return (viewEpoch: viewEpoch, text: text, editSeq: editSeq);
}

/// Parses a `save` action emitted by `NativeReplyPrefsPanel`.
({int viewEpoch, String text, int editSeq, int saveSeq})? parseNativeReplyPrefsSave(MethodCall call) {
  if (call.method != 'save') return null;
  final args = call.arguments;
  if (args is! Map) return null;
  final viewEpoch = args['viewEpoch'];
  final text = args['text'];
  final editSeq = args['editSeq'];
  final saveSeq = args['saveSeq'];
  if (viewEpoch is! int || viewEpoch < 1) return null;
  if (text is! String) return null;
  if (editSeq is! int || editSeq < 0) return null;
  if (saveSeq is! int || saveSeq < 1) return null;
  return (viewEpoch: viewEpoch, text: text, editSeq: editSeq, saveSeq: saveSeq);
}

/// Parses a `retryLoad` action emitted by `NativeReplyPrefsPanel`.
int? parseNativeReplyPrefsRetryLoad(MethodCall call) {
  if (call.method != 'retryLoad') return null;
  final args = call.arguments;
  if (args is! Map) return null;
  final viewEpoch = args['viewEpoch'];
  if (viewEpoch is! int || viewEpoch < 1) return null;
  return viewEpoch;
}
