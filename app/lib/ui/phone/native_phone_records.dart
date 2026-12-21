import 'package:flutter/material.dart';

/// Platform view type registered by `NativePhoneRecordsPlugin`.
const nativePhoneRecordsViewType = 'dsh/native/phone_records';

/// Maximum number of rows sent to `NativePhoneRecords`.
const nativePhoneRecordsMaxRows = 200;

/// Encodes the fixed `NativePhoneRecords` protocol payload using codec-safe
/// primitives so light/dark colors and translated labels stay owned by Dart.
Map<String, Object> nativePhoneRecordsModel({
  required BuildContext context,
  required String mode,
  required int revision,
  required String status,
  String subtitle = '',
  String empty = '',
  String emptyHint = '',
  String failed = '',
  String retry = '',
  String copy = '',
  String save = '',
  int busy = -1,
  List<Map<String, Object>> rows = const [],
}) {
  final colors = Theme.of(context).colorScheme;
  final cappedRows = rows.length > nativePhoneRecordsMaxRows
      ? List<Map<String, Object>>.unmodifiable(rows.take(nativePhoneRecordsMaxRows))
      : List<Map<String, Object>>.unmodifiable(rows);
  return {
    'mode': mode == 'traces' ? 'traces' : 'actions',
    'revision': revision,
    'status': status,
    'subtitle': subtitle,
    'empty': empty,
    'emptyHint': emptyHint,
    'failed': failed,
    'retry': retry,
    'copy': copy,
    'save': save,
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    'card': colors.surfaceContainerLowest.toARGB32(),
    'accent': colors.primary.toARGB32(),
    'busy': busy,
    'rows': cappedRows,
  };
}
