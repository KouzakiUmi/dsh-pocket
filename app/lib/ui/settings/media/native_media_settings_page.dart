// Android-native host for 「图像与视频」 settings and its install prompt.
//
// Reuses the shared `dsh/native/settings_page` route, existing edit sessions,
// host isolation, catalogue helpers, and service detail pages. Credentials are
// never serialized across the platform channel.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../diagnostics/redact.dart';
import '../../engine_settings/native_engine_fields.dart';
import '../../engine_settings/schema_form.dart' show FieldCopy, FieldUnit, SchemaFormSection, SchemaFieldSpec;
import '../../../state/engine_settings_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/media_catalog.dart';
import '../../../state/media_generation.dart' show GenerateKind, mediaCatalogProvider, mediaMarketEntryProvider;
import '../../../state/media_settings.dart';
import '../../../state/plugins_state.dart' show PluginInstallPhase, pluginInstallsProvider;
import '../media_settings_page.dart' show installMediaPluginFromPrompt, mediaInstallRefused;
import '../native_settings_page.dart';
import 'media_service_detail_page.dart';
import 'media_settings_home.dart' show MediaLimitsPage, addMediaService;
import 'media_shared.dart';

/// Android-native install prompt for hosts without the media plugin.
class NativeMediaInstallPage extends ConsumerWidget {
  const NativeMediaInstallPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final data = NativeSettingsData(l10n);
    final host = ref.watch(activeHostProvider);
    final entry = ref.watch(mediaMarketEntryProvider);
    final job = entry == null ? null : ref.watch(pluginInstallsProvider.select((jobs) => jobs[entry.name]));
    final refused = mediaInstallRefused(ref);
    final rows = <NativeRow>[
      data.info(
        'media-install-info',
        l10n.mediaInstallTitle,
        refused ? l10n.marketInstallRefused : l10n.mediaInstallBody,
      ),
      if (!refused && job != null && job.isActive) ...[
        data.info(
          'media-install-progress',
          job.phaseLabel,
          job.phase == PluginInstallPhase.applying ? l10n.pluginsLoadingCannotCancel : l10n.pluginsInstallDuration,
        ),
        if (job.log.trim().isNotEmpty)
          data.info('media-install-log', l10n.pluginsViewInstallLogs, redactDiagnostics(job.log.trim()), mono: true),
        if (job.cancellable)
          data.link(
            'media-install-cancel',
            l10n.commonCancel,
            () => unawaited(ref.read(pluginInstallsProvider.notifier).cancel(job.request.name)),
          ),
      ] else if (!refused)
        data.link(
          'media-install-action',
          l10n.mediaInstallAction,
          () => unawaited(installMediaPluginFromPrompt(context, ref, entry)),
        ),
    ];
    return NativeSettingsPage(
      title: l10n.mediaSettingsTitle,
      data: data,
      groups: [data.group('install', '', rows)],
      scope: host,
    );
  }
}

List<NativeRow> nativeMediaGroups(
  BuildContext context,
  WidgetRef ref,
  NativeSettingsData data,
  EngineSettings engine,
  SettingsEditSession editor,
  String ns,
) {
  final l10n = data.l10n;
  final view = engine[ns]!;
  final catalog = ref.watch(mediaCatalogProvider);
  final presets = mediaPresetsOf(view);
  final servicesField = FieldRef(ns, const ['services']);
  final defaultsField = FieldRef(ns, const ['defaults']);
  final services = mediaServicesOf(engine.valueOf(servicesField));
  final defaults = engine.valueOf(defaultsField);
  final saving = engine.isSaving(servicesField) || engine.isSaving(defaultsField);
  final editable = editor.active && engine.canWrite(ns) && !saving;
  final error = engine.errorOf(servicesField) ?? engine.errorOf(defaultsField);
  final catalogNote = mediaCatalogNote(catalog, l10n);
  final catalogReady = mediaCatalogReady(catalog);
  final english = AppLocale.usesEnglishFallback;

  bool stillCurrent() => editor.active && identical(ref.read(engineSettingsProvider).value, engine);

  final addable = <(MediaPreset, MediaServiceConfig)>[
    if (catalogReady)
      for (final preset in presets)
        if (mediaServiceFromPreset(preset: preset, catalog: catalog, existing: services) case final service?)
          (preset, service),
  ];
  final full = services.length >= mediaServiceLimit;
  final kindDefaultsSupported = engine.nodeOf(FieldRef(ns, const ['defaults', 'imageServiceId'])) != null;

  NativeRow choiceRow({
    required String id,
    required String title,
    String? detail,
    required List<String> options,
    required int selectedIndex,
    required bool enabled,
    required Future<void> Function(int index) onSelect,
  }) {
    if (enabled) {
      data.actions[id] = (input) async {
        if (!stillCurrent()) return;
        if (input is! int || input < 0 || input >= options.length) return;
        Feel.tap();
        await onSelect(input);
      };
    }
    return {
      'id': id,
      'title': title,
      'detail': ?detail,
      'kind': 'choice',
      'enabled': enabled,
      'value': selectedIndex,
      'options': options,
      'modified': false,
      'saveLabel': l10n.commonSave,
      'resetLabel': l10n.engineFieldRestoreDefault,
      'cancelLabel': l10n.commonCancel,
    };
  }

  NativeRow defaultRow(GenerateKind kind) {
    final image = kind == GenerateKind.image;
    final choices = catalog.of(kind);
    final catalogHasKind = catalog.models.values.any((model) => model.kind == kind);
    final enabled = editable && catalogReady && choices.isNotEmpty;
    final pair = mediaDefaultPair(defaults, kind);
    final selectedIndex = pair == null
        ? 0
        : choices.indexWhere((entry) => entry.service.id == pair.$1 && entry.model.id == pair.$2) + 1;
    final detail = !catalogReady || choices.isNotEmpty
        ? null
        : catalogHasKind
        ? (image ? l10n.mediaSettingsNoImageService : l10n.mediaSettingsNoVideoService)
        : (image ? l10n.mediaSettingsNoImageModels : l10n.mediaSettingsNoVideoModels);
    return choiceRow(
      id: image ? 'default-image' : 'default-video',
      title: image ? l10n.mediaKindImage : l10n.mediaKindVideo,
      detail: detail,
      options: [l10n.engineFieldAuto, for (final entry in choices) '${entry.model.label} · ${entry.service.title}'],
      selectedIndex: selectedIndex,
      enabled: enabled,
      onSelect: (index) {
        final next = index == 0
            ? mediaDefaultsWith(defaults, kind: kind)
            : mediaDefaultsWith(
                defaults,
                kind: kind,
                serviceId: choices[index - 1].service.id,
                modelId: choices[index - 1].model.id,
              );
        return editor.set(defaultsField, next);
      },
    );
  }

  NativeRow legacyDefaultRow({required bool compatibility}) {
    final choices = catalog.entries;
    final pair = mediaDefaultPairLegacy(defaults);
    final selectedIndex = pair == null
        ? 0
        : choices.indexWhere(
                (e) => (!compatibility || e.namespace == ns) && e.service.id == pair.$1 && e.model.id == pair.$2,
              ) +
              1;
    // A saved target can disappear after the service is disabled or removed.
    // Keep its identity visible and leave "clear" available as an action.
    final stale = pair != null && selectedIndex == 0;
    final enabled = compatibility ? editable : (editable && catalogReady && choices.isNotEmpty);
    final detail = stale
        ? '${catalog.modelOf(pair.$2)?.label ?? pair.$2} · ${l10n.mediaSettingsLegacyDefaultStale}'
        : compatibility
        ? l10n.mediaSettingsLegacyDefaultHint
        : (catalogReady && choices.isEmpty ? l10n.mediaSettingsNoAvailableService : null);
    return choiceRow(
      id: 'default-legacy',
      title: compatibility ? l10n.mediaSettingsLegacyDefault : l10n.mediaSettingsDefaultModel,
      detail: detail,
      options: [
        compatibility ? l10n.mediaSettingsLegacyDefaultClear : l10n.engineFieldAuto,
        for (final entry in choices) '${entry.model.label} · ${entry.service.title}',
      ],
      selectedIndex: stale ? -1 : selectedIndex,
      enabled: enabled || (stale && editable),
      onSelect: (index) {
        final next = index == 0
            ? (compatibility ? mediaDefaultsWith(defaults, serviceId: '', modelId: '') : mediaDefaultsWith(defaults))
            : mediaDefaultsWith(
                defaults,
                serviceId: choices[index - 1].service.id,
                modelId: choices[index - 1].model.id,
              );
        return editor.set(defaultsField, next);
      },
    );
  }

  final noteRows = <NativeRow>[
    if (catalogNote != null) data.info('media-catalog-note', l10n.mediaSettingsTitle, catalogNote),
    if (services.isEmpty) data.info('media-no-services', l10n.mediaSettingsServices, l10n.mediaSettingsNoServices),
    if (error != null) data.info('media-save-error', l10n.commonFailedTryAgain, error),
  ];

  final serviceRows = <NativeRow>[
    for (final service in services) ...[
      () {
        final serviceTitle = mediaServiceTitle(service, presets, english: english);
        // Only report presence of a key; never send credential names or values.
        final keySet = engine.credentials[service.keyRef]?.configured == true;
        final summary = mediaServiceModelsSummary(service, catalog);
        return data.switchRow(
          'service-enabled:${service.id}',
          serviceTitle,
          keySet ? summary : '$summary · ${l10n.mediaSettingsKeyMissing}',
          service.enabled,
          editable
              ? (on) async {
                  if (!stillCurrent()) return;
                  await mediaWriteService(editor, servicesField, services, service.copyWith(enabled: on));
                }
              : null,
        );
      }(),
      data.link('service-detail:${service.id}', mediaServiceTitle(service, presets, english: english), () {
        if (!stillCurrent()) return;
        unawaited(
          Navigator.of(context).push(
            MaterialPageRoute<void>(
              builder: (_) => MediaServiceDetailPage(ns: ns, serviceId: service.id),
            ),
          ),
        );
      }, detail: l10n.stateConfigLabel),
    ],
    if (editable && !full && addable.isNotEmpty)
      choiceRow(
        id: 'add-service',
        title: l10n.mediaSettingsAddService,
        detail: l10n.mediaSettingsAddServiceHint,
        options: [for (final (preset, _) in addable) preset.title(english)],
        selectedIndex: -1,
        enabled: true,
        onSelect: (index) => addMediaService(
          context,
          ns: ns,
          editor: editor,
          field: servicesField,
          services: services,
          service: addable[index].$2,
        ),
      )
    else
      data.info(
        'add-service',
        l10n.mediaSettingsAddService,
        full ? l10n.mediaSettingsServiceLimit(mediaServiceLimit) : (catalogNote ?? l10n.mediaSettingsNoPresets),
      ),
  ];

  SchemaFieldSpec budget(String key, String label, String hint) =>
      SchemaFieldSpec(ns, ['budget', key], copy: FieldCopy(label: label, hint: hint, unit: FieldUnit.plain));

  return <NativeRow>[
    if (noteRows.isNotEmpty) data.group('notes', '', noteRows),
    data.group(
      'defaults',
      l10n.mediaSettingsDefaults,
      kindDefaultsSupported
          ? [
              defaultRow(GenerateKind.image),
              defaultRow(GenerateKind.video),
              if (mediaDefaultPairLegacy(defaults) != null) legacyDefaultRow(compatibility: true),
            ]
          : [legacyDefaultRow(compatibility: false)],
      footer: kindDefaultsSupported ? l10n.mediaSettingsDefaultsFooter : l10n.mediaSettingsDefaultFooterLegacy,
    ),
    data.group('services', l10n.mediaSettingsServices, serviceRows),
    ...nativeEngineGroups(context, ref, data, engine, editor, [
      SchemaFormSection(
        title: l10n.mediaSettingsBudget,
        fields: [
          budget('dailyCny', l10n.mediaSettingsDailyBudget, l10n.mediaSettingsDailyBudgetHint),
          budget('unknownPriceHoldCny', l10n.mediaSettingsUnknownPriceHold, l10n.mediaSettingsUnknownPriceHoldHint),
        ],
      ),
    ]),
    if (engine.nodeOf(FieldRef(ns, const ['limits', 'maxImages'])) != null)
      data.group('limits', '', [
        data.link(
          'media-limits',
          l10n.mediaSettingsLimits,
          () => unawaited(Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => MediaLimitsPage(ns: ns)))),
          detail: l10n.mediaSettingsLimitsHint,
        ),
      ]),
  ];
}
