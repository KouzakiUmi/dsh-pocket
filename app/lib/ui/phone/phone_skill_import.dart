import 'dart:convert';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../../l10n/l10n.dart';
import '../../phone/phone_skill.dart';
import '../common/app_dialog.dart';
import 'phone_skill_detail_page.dart' show skillSections;

/// Local input failures before native validation starts.
enum SkillImportFileProblem { extension, format, bytes, codeUnits, unreadable }

String skillImportProblemText(BuildContext context, SkillImportFileProblem problem) {
  final l10n = context.l10n;
  return switch (problem) {
    SkillImportFileProblem.extension => l10n.phoneSkillImportExtension,
    SkillImportFileProblem.format => l10n.phoneSkillImportEncoding,
    SkillImportFileProblem.bytes => l10n.phoneSkillImportFileTooLarge,
    SkillImportFileProblem.codeUnits => l10n.phoneSkillImportTextTooLong,
    SkillImportFileProblem.unreadable => l10n.phoneSkillImportReadFailed,
  };
}

/// Reads the picked markdown once, with the same bounds and decoding rules as
/// the native validator. The confirmed import always uses this snapshot.
Future<String?> pickSkillMarkdown() async {
  const maxBytes = 96 * 1024;
  const maxCodeUnits = 32 * 1024;
  final bytes = BytesBuilder();
  try {
    // Check the filename, not the MIME type: Android may label .md as plain text.
    final file = await FilePicker.pickFile();
    if (file == null) return null;
    if (!file.name.toLowerCase().endsWith('.md')) throw SkillImportFileProblem.extension;
    final reportedSize = file.lengthSync();
    if (reportedSize != null && reportedSize > maxBytes) throw SkillImportFileProblem.bytes;
    await for (final chunk in file.readAsByteStream()) {
      // Size metadata can be absent or stale. Cancel at overflow without keeping the chunk.
      if (chunk.length > maxBytes - bytes.length) throw SkillImportFileProblem.bytes;
      bytes.add(chunk);
    }
  } on SkillImportFileProblem {
    rethrow;
  } on Object {
    throw SkillImportFileProblem.unreadable;
  }
  final String markdown;
  try {
    markdown = utf8.decode(bytes.takeBytes());
  } on FormatException {
    throw SkillImportFileProblem.format;
  }
  // String.length counts UTF-16 code units, like the native validator.
  if (markdown.length > maxCodeUnits) throw SkillImportFileProblem.codeUnits;
  return markdown;
}

Future<bool?> confirmSkillImport(BuildContext context, PhoneSkillImportPreview preview) {
  final l10n = context.l10n;
  return showAppDialog<bool>(
    context: context,
    builder: (dialog) => AlertDialog(
      title: Text(l10n.phoneSkillImportPreview),
      scrollable: true,
      content: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 12,
        children: [
          Text(l10n.phoneSkillImportPreviewHint),
          Text(preview.display, style: Theme.of(dialog).textTheme.titleMedium),
          if (preview.name != preview.display) Text(preview.name),
          Text(l10n.phoneSkillApps(preview.apps.join(l10n.viewListSeparator))),
          for (final (title, value) in [
            (l10n.phoneSkillFieldDescription, preview.description),
            (l10n.phoneSkillFieldWhen, preview.whenToUse),
            for (final (title, read) in skillSections(dialog)) (title, read(preview.sections)),
          ])
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(title, style: Theme.of(dialog).textTheme.titleSmall),
                Text(value),
              ],
            ),
        ],
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonClose)),
        FilledButton(
          onPressed: () {
            if (ModalRoute.of(dialog)?.isCurrent == true) Navigator.pop(dialog, true);
          },
          child: Text(l10n.phoneSkillImportConfirm),
        ),
      ],
    ),
  );
}
