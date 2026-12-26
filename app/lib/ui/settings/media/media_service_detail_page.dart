// 设置 › 能力 › 图像与视频 › 服务详情 (media-generation §5.8): one service of
// the media plugin — its key (or the key another service of the provider
// already holds), whether it is on, the models the catalogue serves for its
// protocol, the advanced values a preset usually fills, and deleting it.
//
// The page edits the plugin's own `value.services[]`: every control writes the
// whole list through the engine settings' edit session, so it keeps the host
// affinity of the snapshot it was built from.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/engine_settings_state.dart';
import '../../../state/media_catalog.dart';
import '../../../state/media_generation.dart' show GenerateKind, mediaCatalogProvider;
import '../../../state/media_settings.dart';
import '../../common/app_dialog.dart';
import '../../engine_settings/field_row.dart';
import '../../engine_settings/field_sheets.dart';
import '../../engine_settings/schema_form.dart';
import '../../features/feature_widgets.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../native_settings_page.dart' show NativeRow, NativeSettingsData;
import '../settings_widgets.dart';
import 'media_shared.dart';
import 'media_url_sheet.dart';

/// The plugin's `keyRef` / credential-name pattern.
const _credentialRefPattern = r'^[A-Za-z_][A-Za-z0-9_]{0,127}$';

class MediaServiceDetailPage extends ConsumerWidget {
  const MediaServiceDetailPage({super.key, required this.ns, required this.serviceId});

  final String ns;
  final String serviceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final settings = ref.watch(engineSettingsProvider).value;
    final view = settings?[ns];
    final presets = view == null ? fallbackMediaPresets : mediaPresetsOf(view);
    final service = settings == null
        ? null
        : mediaServiceById(mediaServicesOf(settings.valueOf(FieldRef(ns, const ['services']))), serviceId);
    final title = service == null
        ? serviceId
        : mediaServiceTitle(service, presets, english: AppLocale.usesEnglishFallback);
    return EngineFormScaffold(
      title: title,
      namespaces: [ns],
      nativeGroups: (context, ref, data, settings, editor) => _buildMediaServiceNativeGroups(
        context,
        ref,
        data,
        ns: ns,
        serviceId: serviceId,
        settings: settings,
        editor: editor,
      ),
      builder: (context, settings) => [
        _MediaServiceDetailBody(
          ns: ns,
          serviceId: serviceId,
          settings: settings,
          editor: ref.read(engineSettingsProvider.notifier).edit(settings),
        ),
      ],
    );
  }
}

/// Shared state and actions for both the Android native page and the Flutter
/// UI so key write-only rules, reuse target checks, model guards and
/// deletion stay identical across platforms.
class _MediaServiceDetailModel {
  _MediaServiceDetailModel._({
    required this.context,
    required this.ref,
    required this.ns,
    required this.settings,
    required this.editor,
    required this.servicesField,
    required this.services,
    required this.service,
    required this.presets,
    required this.preset,
    required this.english,
    required this.title,
    required this.catalog,
    required this.catalogNote,
    required this.editable,
    required this.error,
    required this.credential,
    required this.configured,
    required this.owned,
    required this.writable,
    required this.donors,
    required this.reuseOptions,
    required this.shared,
    required this.profileModels,
    required this.extras,
    required this.keyFooter,
    required this.responseFormatLabel,
    required this.view,
  });

  static _MediaServiceDetailModel? resolve(
    BuildContext context,
    WidgetRef ref, {
    required String ns,
    required String serviceId,
    required EngineSettings settings,
    required SettingsEditSession editor,
  }) {
    final l10n = context.l10n;
    final view = settings[ns]!;
    final servicesField = FieldRef(ns, const ['services']);
    final services = mediaServicesOf(settings.valueOf(servicesField));
    final service = mediaServiceById(services, serviceId);
    if (service == null) return null;

    final presets = mediaPresetsOf(view);
    final preset = mediaPresetForService(presets, service);
    final english = AppLocale.usesEnglishFallback;
    final title = mediaServiceTitle(service, presets, english: english);
    final catalog = ref.watch(mediaCatalogProvider);
    final catalogNote = mediaCatalogNote(catalog, l10n);
    final saving = settings.isSaving(servicesField);
    final editable = settings.canWrite(ns) && !saving;
    final error = settings.errorOf(servicesField);

    final credential = settings.credentials[service.keyRef];
    final configured = credential?.configured == true;
    // Only the media plugin's own references are ours to write: a reused
    // OpenAI/Ark environment credential belongs to whichever setting owns it,
    // and overwriting it here would silently break that integration.
    final owned = service.keyRef.startsWith('DSH_MEDIA_');
    final writable = owned && credential?.writable != false;

    final donors = <String, MediaServiceConfig>{};
    for (final other in services) {
      if (other.id == service.id || other.provider != service.provider || other.keyRef.isEmpty) continue;
      donors.putIfAbsent(other.keyRef, () => other);
    }
    final reuseOptions = <(Object?, String)>[
      for (final MapEntry(:key, :value) in donors.entries)
        (key, '$key · ${mediaServiceTitle(value, presets, english: english)}'),
    ];
    final shared = donors.containsKey(service.keyRef);

    final profileModels = [
      for (final model in catalog.models.values)
        if (model.profile == service.profile) model,
    ];
    final known = {for (final model in profileModels) model.id};
    final extras = [
      for (final id in service.models)
        if (!known.contains(id)) id,
    ];

    final keyFooter = [
      l10n.mediaConfigKeyNote,
      l10n.mediaConfigConsumers(
        [
          for (final namespace in settings.namespaces.values)
            for (final row in mediaServicesOf(namespace.value['services']))
              if (row.keyRef == service.keyRef)
                '${mediaServiceTitle(row, mediaPresetsOf(namespace), english: english)} (${namespace.ns}/${row.id})',
        ].join(', '),
      ),
    ].join('\n');

    final responseFormatLabel = switch (service.responseFormat) {
      '' => l10n.mediaSettingsResponseFormatAuto,
      'url' => 'URL',
      _ => 'Base64',
    };

    return _MediaServiceDetailModel._(
      context: context,
      ref: ref,
      ns: ns,
      settings: settings,
      editor: editor,
      servicesField: servicesField,
      services: services,
      service: service,
      presets: presets,
      preset: preset,
      english: english,
      title: title,
      catalog: catalog,
      catalogNote: catalogNote,
      editable: editable,
      error: error,
      credential: credential,
      configured: configured,
      owned: owned,
      writable: writable,
      donors: donors,
      reuseOptions: reuseOptions,
      shared: shared,
      profileModels: profileModels,
      extras: extras,
      keyFooter: keyFooter,
      responseFormatLabel: responseFormatLabel,
      view: view,
    );
  }

  final BuildContext context;
  final WidgetRef ref;
  final String ns;
  final EngineSettings settings;
  final SettingsEditSession editor;
  final FieldRef servicesField;
  final List<MediaServiceConfig> services;
  final MediaServiceConfig service;
  final List<MediaPreset> presets;
  final MediaPreset? preset;
  final bool english;
  final String title;
  final MediaCatalog catalog;
  final String? catalogNote;
  final bool editable;
  final String? error;
  final CredentialStatus? credential;
  final bool configured;
  final bool owned;
  final bool writable;
  final Map<String, MediaServiceConfig> donors;
  final List<(Object?, String)> reuseOptions;
  final bool shared;
  final List<MediaModel> profileModels;
  final List<String> extras;
  final String keyFooter;
  final String responseFormatLabel;
  final SettingsNamespaceView view;

  L10n get l10n => context.l10n;

  String get keyStatus => configured
      ? l10n.mediaConfigKeySaved
      : credential == null
      ? l10n.mediaConfigKeyUnknown
      : l10n.engineFieldNotConfigured;

  String get keySubtitle => !owned
      ? '${service.keyRef} · ${l10n.mediaSettingsKeyExternal}'
      : !writable && configured
      ? l10n.engineFieldFromEnvironment
      : service.keyRef;

  String kindName(GenerateKind kind) => kind == GenerateKind.image ? l10n.mediaKindImage : l10n.mediaKindVideo;

  Future<bool> save(MediaServiceConfig next) {
    if (!editor.active) return Future.value(false);
    return mediaWriteService(editor, servicesField, services, next);
  }

  // A ref the page had not read yet (a manually typed existing env name) is
  // checked with the host once the write is through; reused refs are in the
  // snapshot already.
  Future<bool> saveKeyRef(MediaServiceConfig next) async {
    if (!context.mounted || !editor.active) return false;
    for (final donor in services.where((row) => row.keyRef == next.keyRef && row.id != service.id)) {
      if (!await confirmMediaTarget(context, donor.baseUrl, next.baseUrl)) return false;
      if (!context.mounted || !editor.active) return false;
    }
    final ok = await save(next);
    if (ok && editor.active && !settings.credentials.containsKey(next.keyRef)) {
      unawaited(ref.read(engineSettingsProvider.notifier).refresh());
    }
    return ok;
  }

  void openKeySheet() {
    if (!writable || !editor.active) return;
    unawaited(
      showSecretSheet(
        context,
        title: l10n.mediaSettingsApiKey,
        configured: configured,
        writable: writable,
        onSave: (value) => editor.setCredential(service.keyRef, value),
        onClear: () => editor.clearCredential(service.keyRef),
      ),
    );
  }

  void openReuseSheet() {
    if (!editable || reuseOptions.isEmpty || !editor.active) return;
    unawaited(
      showChoiceSheet(
        context,
        title: l10n.mediaSettingsReuseKey,
        options: reuseOptions,
        selected: service.keyRef,
        onSelect: (value) {
          if (value is! String || value == service.keyRef) return;
          unawaited(saveKeyRef(service.copyWith(keyRef: value)));
        },
      ),
    );
  }

  Future<void> _editText({
    required String title,
    required String current,
    required Future<bool> Function(String) onSubmit,
    required Future<bool> Function() onReset,
    String? pattern,
    String? patternMessage,
    TextInputType? keyboardType,
  }) => showTextSheet(
    context,
    title: title,
    meta: SchemaMeta(pattern: pattern),
    current: current,
    inherited: null,
    modified: true,
    patternMessage: patternMessage,
    keyboardType: keyboardType,
    onSubmit: onSubmit,
    onReset: onReset,
  );

  void openBaseUrlSheet() {
    if (!editable || !editor.active) return;
    unawaited(
      showFieldSheet<void>(
        context,
        (_) => MediaUrlSheet(
          service: service,
          catalog: mediaCatalogMetaOf(view),
          defaultUrl: preset?.baseUrl,
          onSave: (value) => save(service.copyWith(baseUrl: value)),
        ),
      ),
    );
  }

  void openProviderSheet() {
    if (!editable || !editor.active) return;
    unawaited(
      _editText(
        title: l10n.mediaSettingsProvider,
        current: service.provider,
        onSubmit: (value) => save(service.copyWith(provider: value)),
        onReset: () => save(service.copyWith(provider: preset?.provider ?? service.provider)),
      ),
    );
  }

  void openKeyRefSheet() {
    if (!editable || !editor.active) return;
    unawaited(
      _editText(
        title: l10n.mediaSettingsKeyRef,
        current: service.keyRef,
        pattern: _credentialRefPattern,
        patternMessage: l10n.mediaSettingsKeyRefInvalid,
        onSubmit: (value) => saveKeyRef(service.copyWith(keyRef: value)),
        onReset: () => saveKeyRef(
          service.copyWith(
            keyRef: preset == null
                ? service.keyRef
                : nextMediaCredentialRef(preset!, [
                    for (final other in services)
                      if (other.id != service.id) other.keyRef,
                  ]),
          ),
        ),
      ),
    );
  }

  void openResponseFormatSheet() {
    if (!editable || service.profile != 'openai-compatible' || !editor.active) return;
    unawaited(
      showChoiceSheet(
        context,
        title: l10n.mediaSettingsResponseFormat,
        options: [('', l10n.mediaSettingsResponseFormatAuto), ('url', 'URL'), ('b64_json', 'Base64')],
        selected: service.responseFormat,
        onSelect: (value) {
          if (value is String) unawaited(save(service.copyWith(responseFormat: value)));
        },
      ),
    );
  }

  void openConfigCheck() {
    if (!editor.active) return;
    final issues = <String>[
      ?mediaUrlIssueText(l10n, mediaBaseUrlIssue(service.baseUrl, service.profile)),
      if (!configured) l10n.mediaConfigCheckMissingKey,
      if (!service.enabled) l10n.mediaConfigCheckDisabled,
      if (!mediaCatalogReady(catalog)) ?catalogNote,
      if (service.models.isEmpty || service.models.any((id) => catalog.modelOf(id)?.profile != service.profile))
        l10n.mediaConfigCheckModels,
    ];
    unawaited(
      showAppDialog<void>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text(l10n.mediaConfigCheck),
          content: SingleChildScrollView(
            child: Text(
              [
                ...issues.isEmpty ? [l10n.mediaConfigCheckReady] : issues,
                l10n.mediaConfigCheckNote,
              ].join('\n\n'),
            ),
          ),
          actions: [TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonDone))],
        ),
      ),
    );
  }

  /// Confirms, writes the service away and clears the defaults that named it;
  /// the key is left in the credential store.
  Future<void> confirmDelete() async {
    if (!editable || !editor.active) return;
    final confirmed = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(l10n.mediaSettingsDeleteTitle(title)),
        content: Text(l10n.mediaSettingsDeleteBody),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: DshColors.of(dialog).danger,
              foregroundColor: DshColors.of(dialog).onDanger,
            ),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(l10n.commonDelete),
          ),
        ],
      ),
    );
    if (confirmed != true || !context.mounted || !editor.active) return;
    Feel.thud();
    final defaultsField = FieldRef(ns, const ['defaults']);
    final nextDefaults = mediaDefaultsClearedFor(settings.valueOf(defaultsField), service.id);
    final fields = [servicesField, if (nextDefaults != null) defaultsField];
    final saved = await editor.write(ns, [
      SettingsOp.set(const ['services'], mediaServiceRows(withoutMediaService(services, service.id))),
      if (nextDefaults != null) SettingsOp.set(const ['defaults'], nextDefaults),
    ], fields: fields);
    if (saved && context.mounted) Navigator.of(context).pop();
  }
}

List<NativeRow> _buildMediaServiceNativeGroups(
  BuildContext context,
  WidgetRef ref,
  NativeSettingsData data, {
  required String ns,
  required String serviceId,
  required EngineSettings settings,
  required SettingsEditSession editor,
}) {
  final l10n = context.l10n;
  final m = _MediaServiceDetailModel.resolve(
    context,
    ref,
    ns: ns,
    serviceId: serviceId,
    settings: settings,
    editor: editor,
  );
  if (m == null) {
    return [
      data.group('media-service-gone', '', [
        data.info('media-service:gone', l10n.mediaSettingsServiceGone, l10n.mediaSettingsServiceGoneBody),
      ]),
    ];
  }

  final service = m.service;
  final reuseDetail = [
    if (m.shared) l10n.mediaSettingsReuseKeyShared,
    m.reuseOptions.isEmpty ? l10n.mediaSettingsReuseKeyNone : l10n.mediaSettingsReuseKeyHint,
  ].join(' · ');

  final seenModelIds = <String>{};
  final modelRows = <NativeRow>[];
  void addModelRow({
    required String id,
    required String title,
    required String subtitle,
    required bool on,
    required bool last,
  }) {
    final rowId = 'media-service-model:${Uri.encodeComponent(id)}';
    if (!seenModelIds.add(rowId)) return;
    final detail = last ? [subtitle, l10n.mediaSettingsModelKeepOne].join(' · ') : subtitle;
    modelRows.add(
      data.switchRow(
        rowId,
        title,
        detail,
        on,
        m.editable && !last
            ? (value) async {
                if (!editor.active || value == on) return;
                await m.save(service.withModel(id, on: value));
              }
            : null,
      ),
    );
  }

  for (final model in m.profileModels) {
    final selected = service.models.contains(model.id);
    addModelRow(
      id: model.id,
      title: model.label,
      subtitle: m.kindName(model.kind),
      on: selected,
      last: service.models.length == 1 && selected,
    );
  }
  for (final id in m.extras) {
    addModelRow(
      id: id,
      title: id,
      subtitle: l10n.mediaSettingsModelMissing,
      on: true,
      last: service.models.length == 1,
    );
  }

  return [
    if (m.error != null)
      data.group('media-service-error', '', [data.info('media-service:error', l10n.commonSaveFailed, m.error!)]),
    data.group('media-service-key', '', [
      data.link(
        'media-service:key',
        l10n.mediaSettingsApiKey,
        m.writable ? m.openKeySheet : null,
        detail: '${m.keyStatus} · ${m.keySubtitle}',
      ),
      data.link(
        'media-service:reuse',
        l10n.mediaSettingsReuseKey,
        m.editable && m.reuseOptions.isNotEmpty ? m.openReuseSheet : null,
        detail: reuseDetail,
      ),
      data.switchRow(
        'media-service:enabled',
        l10n.engineFieldEnabled,
        l10n.mediaSettingsEnabledHint,
        service.enabled,
        m.editable
            ? (on) async {
                if (!editor.active || on == service.enabled) return;
                await m.save(service.copyWith(enabled: on));
              }
            : null,
      ),
    ], footer: m.keyFooter),
    data.group('media-service-check', '', [
      data.link('media-service:check', l10n.mediaConfigCheck, m.openConfigCheck, detail: l10n.mediaConfigCheckNote),
    ]),
    data.group(
      'media-service-models',
      l10n.mediaSettingsModels,
      modelRows.isEmpty ? [data.info('media-service-models:empty', l10n.mediaSettingsModelsEmpty, '')] : modelRows,
      footer: m.catalogNote,
    ),
    data.group('media-service-advanced', l10n.mediaSettingsAdvanced, [
      data.link(
        'media-service:base-url',
        l10n.mediaSettingsBaseUrl,
        m.editable ? m.openBaseUrlSheet : null,
        detail: service.baseUrl,
      ),
      data.link(
        'media-service:provider',
        l10n.mediaSettingsProvider,
        m.editable ? m.openProviderSheet : null,
        detail: service.provider,
      ),
      data.link(
        'media-service:key-ref',
        l10n.mediaSettingsKeyRef,
        m.editable ? m.openKeyRefSheet : null,
        detail: service.keyRef,
      ),
      if (service.profile == 'openai-compatible')
        data.link(
          'media-service:response-format',
          l10n.mediaSettingsResponseFormat,
          m.editable ? m.openResponseFormatSheet : null,
          detail: m.responseFormatLabel,
        ),
      data.info('media-service:id', l10n.mediaSettingsServiceId, service.id, mono: true),
    ]),
    data.group('media-service-delete', '', [
      data.link(
        'media-service:delete',
        l10n.mediaSettingsDelete,
        m.editable ? () => unawaited(m.confirmDelete()) : null,
      ),
    ]),
  ];
}

class _MediaServiceDetailBody extends ConsumerWidget {
  const _MediaServiceDetailBody({
    required this.ns,
    required this.serviceId,
    required this.settings,
    required this.editor,
  });

  final String ns;
  final String serviceId;
  final EngineSettings settings;
  final SettingsEditSession editor;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    final m = _MediaServiceDetailModel.resolve(
      context,
      ref,
      ns: ns,
      serviceId: serviceId,
      settings: settings,
      editor: editor,
    );
    if (m == null) {
      return FeatureMessage(
        icon: AppIcons.error,
        title: l10n.mediaSettingsServiceGone,
        body: l10n.mediaSettingsServiceGoneBody,
      );
    }
    final service = m.service;

    // ── Key, reuse and the switch ──────────────────────────────────────────
    final keyRow = EngineFieldRow(
      title: l10n.mediaSettingsApiKey,
      subtitle: m.keySubtitle,
      value: m.keyStatus,
      valueColor: m.configured ? null : colors.textTertiary,
      enabled: m.writable,
      onTap: m.writable ? m.openKeySheet : null,
    );

    final reuseRow = EngineFieldRow(
      title: l10n.mediaSettingsReuseKey,
      subtitle: m.reuseOptions.isEmpty ? l10n.mediaSettingsReuseKeyNone : l10n.mediaSettingsReuseKeyHint,
      value: m.shared ? l10n.mediaSettingsReuseKeyShared : null,
      enabled: m.editable && m.reuseOptions.isNotEmpty,
      onTap: m.editable && m.reuseOptions.isNotEmpty ? m.openReuseSheet : null,
    );

    final enabledRow = MergeSemantics(
      child: EngineFieldRow(
        title: l10n.engineFieldEnabled,
        subtitle: l10n.mediaSettingsEnabledHint,
        trailing: Switch.adaptive(
          value: service.enabled,
          onChanged: feelToggle(m.editable ? (on) => unawaited(m.save(service.copyWith(enabled: on))) : null),
        ),
      ),
    );

    // ── Models ─────────────────────────────────────────────────────────────
    Widget modelRow({
      required String id,
      required String title,
      required String? subtitle,
      required bool on,
      required bool last,
    }) {
      final note = last ? [subtitle, l10n.mediaSettingsModelKeepOne].nonNulls.join(' · ') : subtitle;
      return MergeSemantics(
        child: EngineFieldRow(
          title: title,
          subtitle: note,
          trailing: Switch.adaptive(
            value: on,
            onChanged: feelToggle(
              m.editable && !last ? (value) => unawaited(m.save(service.withModel(id, on: value))) : null,
            ),
          ),
        ),
      );
    }

    final modelRows = <Widget>[
      for (final model in m.profileModels)
        modelRow(
          id: model.id,
          title: model.label,
          subtitle: m.kindName(model.kind),
          on: service.models.contains(model.id),
          last: service.models.length == 1 && service.models.contains(model.id),
        ),
      for (final id in m.extras)
        modelRow(
          id: id,
          title: id,
          subtitle: l10n.mediaSettingsModelMissing,
          on: true,
          last: service.models.length == 1,
        ),
    ];

    // ── Advanced ───────────────────────────────────────────────────────────
    final baseUrlRow = EngineFieldRow(
      title: l10n.mediaSettingsBaseUrl,
      value: service.baseUrl,
      enabled: m.editable,
      onTap: m.editable ? m.openBaseUrlSheet : null,
    );

    final providerRow = EngineFieldRow(
      title: l10n.mediaSettingsProvider,
      value: service.provider,
      enabled: m.editable,
      onTap: m.editable ? m.openProviderSheet : null,
    );

    final keyRefRow = EngineFieldRow(
      title: l10n.mediaSettingsKeyRef,
      value: service.keyRef,
      enabled: m.editable,
      onTap: m.editable ? m.openKeyRefSheet : null,
    );

    final responseFormatRow = service.profile == 'openai-compatible'
        ? EngineFieldRow(
            title: l10n.mediaSettingsResponseFormat,
            value: m.responseFormatLabel,
            enabled: m.editable,
            onTap: m.editable ? m.openResponseFormatSheet : null,
          )
        : null;

    final serviceIdRow = EngineFieldRow(title: l10n.mediaSettingsServiceId, value: service.id, enabled: false);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        if (m.error != null) MediaInlineError(m.error!),
        SettingsSection(footer: Text(m.keyFooter), children: [keyRow, reuseRow, enabledRow]),
        SettingsSection(
          children: [
            EngineFieldRow(title: l10n.mediaConfigCheck, subtitle: l10n.mediaConfigCheckNote, onTap: m.openConfigCheck),
          ],
        ),
        SettingsSection(
          title: l10n.mediaSettingsModels,
          footer: m.catalogNote == null ? null : Text(m.catalogNote!),
          children: modelRows.isEmpty
              ? [EngineFieldRow(title: l10n.mediaSettingsModelsEmpty, enabled: false)]
              : modelRows,
        ),
        SettingsSection(
          title: l10n.mediaSettingsAdvanced,
          children: [baseUrlRow, providerRow, keyRefRow, ?responseFormatRow, serviceIdRow],
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(24, 8, 24, 24),
          child: Center(
            child: TextButton.icon(
              style: TextButton.styleFrom(foregroundColor: colors.danger),
              onPressed: m.editable ? () => unawaited(m.confirmDelete()) : null,
              icon: const Icon(AppIcons.delete, size: 19),
              label: Text(l10n.mediaSettingsDelete),
            ),
          ),
        ),
      ],
    );
  }
}
