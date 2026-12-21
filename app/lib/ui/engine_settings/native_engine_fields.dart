import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../state/engine_settings/schema_sections.dart';
import '../../state/engine_settings_state.dart';
import '../../state/settings_state.dart';
import '../account/account_page.dart';
import '../settings/index/spots.dart';
import '../settings/native_settings_page.dart';
import '../web/dsh_web_launcher.dart';
import '../web/web_target.dart';
import '../common/brief_notice.dart';
import '../common/app_dialog.dart';
import 'field_sheets.dart';
import 'schema_fields.dart';

/// Curated scalar fields share the editor bound to this host. Credentials are
/// edited through the existing write-only sheet, never as ordinary text.
Iterable<NativeRow> nativeEngineGroups(
  BuildContext context,
  WidgetRef ref,
  NativeSettingsData data,
  EngineSettings engine,
  SettingsEditSession editor,
  List<SchemaFormSection> sections,
) sync* {
  final l = data.l10n;
  bool current() => context.mounted && editor.active && identical(ref.read(engineSettingsProvider).value, engine);
  for (final (index, section) in sections.indexed) {
    final rows = <NativeRow>[];
    for (final spec in section.fields) {
      final field = spec.ref;
      final node = engine.nodeOf(field);
      if (node == null) continue;
      final kind = kindOf(node);
      if (kind == FieldKind.hidden || kind == FieldKind.group) continue;
      final spot = SettingsIndex.forField(field.ns, field.path);
      final logUpload = spot == Spots.chatLogUpload;
      final id = logUpload ? Spots.chatLogUpload.id : field.toString();
      final title = labelFor(spec.key, node, spec.copy);
      if (kind == FieldKind.secret || valueNodeOf(node).isSecret) {
        // Only a designated credential field may open the credential editor.
        if (spec.key != 'apiKey') continue;
        final configured = engine.secretConfigured(field);
        final writable = engine.secretWritable(field) && !schemaPathDisabled(engine[field.ns]!.schema, field.path);
        final shared = engine.local && engine.credentialRefOf(field) == 'DEEPSEEK_API_KEY';
        final hasKey = shared && ref.watch(settingsProvider.select((s) => s.hasApiKey));
        final status = shared && (configured || hasKey)
            ? l.engineFieldSharedWithModel
            : configured
            ? l.engineFieldConfigured
            : l.engineFieldNotConfigured;
        final hint =
            engine.errorOf(field) ??
            (engine.secretUnbound(field)
                ? l.pluginConfigSecretUnbound
                : !writable && configured && !shared
                ? l.engineFieldFromEnvironment
                : hintFor(node, spec.copy));
        rows.add(
          data.link(
            id,
            title,
            !shared && !writable && !configured
                ? null
                : () {
                    if (!current()) return;
                    if (shared) {
                      Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const AccountPage()));
                    } else {
                      showSecretSheet(
                        context,
                        title: title,
                        configured: configured,
                        writable: writable,
                        onSave: (value) => editor.setSecret(field, value),
                        onClear: () => editor.clearSecret(field),
                      );
                    }
                  },
            detail: [status, ?hint].join(' · '),
            spot: spot,
          ),
        );
        continue;
      }
      if (spec.key == 'apiKey') continue;
      if (!const {FieldKind.toggle, FieldKind.choice, FieldKind.number, FieldKind.text}.contains(kind)) {
        rows.add(
          data.link(
            id,
            title,
            () => openDshWeb(context, ref, target: DshWebTarget(pluginItem: [spec.ns])),
            detail: l.engineFieldEditOnWeb,
          ),
        );
        continue;
      }
      final copy = spec.copy;
      final meta = valueNodeOf(node).meta;
      final value = engine.valueOf(field) ?? engine.inheritedOf(field, fallback: copy.fallback);
      final layer = engine.layerOf(field);
      final modified = layer == FieldLayer.user;
      final enabled =
          editor.active &&
          engine.canWrite(field.ns) &&
          !engine.isSaving(field) &&
          !schemaPathDisabled(engine[field.ns]!.schema, field.path) &&
          !node.effective.meta.disabled &&
          !node.meta.disabled;
      final options = kind == FieldKind.choice ? choicesFor(node, copy) : const <(Object?, String)>[];
      final detail = engine.errorOf(field) ?? (layer == FieldLayer.locked ? l.engineFieldLocked : hintFor(node, copy));
      final unit = copy.unit ?? unitFor(spec.key, node);
      final numeric = kind == FieldKind.number;
      final min = meaningfulMin(meta);
      final max = meaningfulMax(meta);
      rows.add({
        'id': id,
        'spot': ?spot?.id,
        'title': title,
        'detail': [
          ?detail,
          if (numeric) ...[?editUnitLabel(unit), ?rangeText(meta, unit)],
          if (engine.isStaged(field)) l.pluginConfigUnsaved else if (modified && enabled) l.engineFieldModified,
        ].join(' · '),
        'kind': kind.name,
        'modified': modified,
        'enabled': enabled,
        'saveLabel': l.commonSave,
        'resetLabel': l.engineFieldRestoreDefault,
        'cancelLabel': l.commonCancel,
        'value': switch (kind) {
          FieldKind.toggle => value == true,
          FieldKind.number when value is num => toEditValue(value, unit).toString(),
          FieldKind.choice => options.indexWhere((o) => o.$1 == choiceValue(value, copy)),
          _ => value is String ? value : '',
        },
        if (kind == FieldKind.choice) 'options': [for (final option in options) option.$2],
        if (spec.keyboardType == TextInputType.multiline) 'multiline': true,
        if (numeric) ...{
          if (min != null) 'min': toEditValue(min, unit),
          if (max != null) 'max': toEditValue(max, unit),
          'integer': isInteger(meta) && unit != FieldUnit.milliseconds,
        },
      });
      if (!enabled) continue;
      data.actions[id] = (input) async {
        if (!current()) return;
        if (input case {'reset': true}) {
          if (modified && kind != FieldKind.toggle) await editor.reset(field);
          return;
        }
        final Object? next;
        switch (kind) {
          case FieldKind.toggle:
            if (input is! bool) return;
            if (logUpload && input && value != true) {
              final accepted = await showAppDialog<bool>(
                context: context,
                builder: (dialog) => AlertDialog(
                  title: Text(l.engineChatLogUpload),
                  actions: [
                    TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l.commonCancel)),
                    FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l.commonConfirm)),
                  ],
                ),
              );
              if (accepted != true || !current() || !context.mounted || ModalRoute.of(context)?.isCurrent != true) {
                return;
              }
            }
            Feel.toggle(input);
            next = input;
          case FieldKind.choice:
            if (input is! int || input < 0 || input >= options.length) return;
            next = options[input].$1;
          case FieldKind.number:
            if (input is! String || input.trim().isEmpty) return;
            final error = validateNumber(input, meta, unit);
            if (error != null) {
              showBriefNotice(context, error);
              return;
            }
            next = fromEditValue(num.parse(input.trim()), unit);
          case FieldKind.text:
            if (input is! String) return;
            final error = validateText(input, meta, patternMessage: copy.patternMessage);
            if (error != null) {
              showBriefNotice(context, error);
              return;
            }
            next = input;
          default:
            return;
        }
        editor.clearError(field);
        await editor.set(field, next, fallback: copy.fallback);
      };
    }
    if (rows.isNotEmpty) yield data.group('engine-$index', section.title ?? '', rows, footer: section.footer);
  }
}
