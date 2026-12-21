// 「子代理」, after `dsh-client-ui-settings-subagent`: the delegation limits
// (`subagent`: recursion depth, how many run at once) and which models an
// agent may pick for the subagents it starts
// (`subagent-model-selection-settings`: a switch and the allowed routes from
// the model catalog). Turning the switch on needs at least one model, so it
// is only written together with the first one picked.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show ModelCatalog;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/engine_settings_state.dart';
import '../../state/models_state.dart';
import '../features/feature_kit.dart' show QuietSpinner;
import '../providers/providers_page.dart' show openProviders;
import '../settings/native_settings_page.dart' show NativeRow, NativeSettingsData;
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'field_row.dart';
import 'namespace_copy.dart';
import 'native_engine_fields.dart' show nativeEngineGroups;
import 'schema_form.dart';

/// One allowed route (`{provider, model}`).
typedef ModelRoute = ({String provider, String model});

List<ModelRoute> routesOf(Object? value) => [
  if (value is List)
    for (final item in value)
      if (item is Map && item['provider'] is String && item['model'] is String)
        (provider: item['provider'] as String, model: item['model'] as String),
];

List<Map<String, Object?>> routesJson(List<ModelRoute> routes) => [
  for (final r in routes) {'provider': r.provider, 'model': r.model},
];

/// A model the switch can allow: from the catalog, or saved but no longer
/// offered.
class ModelCandidate {
  const ModelCandidate({required this.route, required this.name, required this.providerName, required this.available});

  final ModelRoute route;
  final String name;
  final String providerName;
  final bool available;
}

/// The catalog's models grouped by provider, then the saved routes the
/// catalog no longer lists. Pure for testing.
List<(String group, List<ModelCandidate> models)> modelCandidates(ModelCatalog? catalog, List<ModelRoute> saved) {
  final left = {...saved};
  final groups = <(String, List<ModelCandidate>)>[];
  for (final group in catalog?.groups ?? const []) {
    if (group.models.isEmpty) continue;
    groups.add((
      group.name,
      [
        for (final m in group.models)
          ModelCandidate(
            route: (provider: group.id, model: m.id),
            name: m.name,
            providerName: group.name,
            available: true,
          ),
      ],
    ));
    left.removeAll([for (final m in group.models) (provider: group.id, model: m.id)]);
  }
  if (left.isNotEmpty) {
    groups.add((
      appL10n.engineSubagentSavedUnavailable,
      [for (final r in left) ModelCandidate(route: r, name: r.model, providerName: r.provider, available: false)],
    ));
  }
  return groups;
}

class SubagentSettingsPage extends ConsumerStatefulWidget {
  const SubagentSettingsPage({super.key});

  static const limitsNs = 'subagent';
  static const modelsNs = 'subagent-model-selection-settings';

  @override
  ConsumerState<SubagentSettingsPage> createState() => _SubagentSettingsPageState();
}

class _SubagentSettingsPageState extends ConsumerState<SubagentSettingsPage> {
  static const _enabled = FieldRef(SubagentSettingsPage.modelsNs, ['enabled']);
  static const _allowed = FieldRef(SubagentSettingsPage.modelsNs, ['allowedModels']);

  /// Switched on, waiting for the first model before anything is written.
  bool _pendingOn = false;

  /// A local refusal (removing the last model).
  String? _note;

  /// The last edit session rendered; when it goes inactive the host changed
  /// and local transient flags belong to the previous host.
  SettingsEditSession? _lastEditor;

  bool _stillCurrent(SettingsEditSession editor) => mounted && editor.active;

  void _syncEditor(SettingsEditSession editor, EngineSettings settings) {
    final prev = _lastEditor;
    if (prev != null && !prev.active) {
      _pendingOn = false;
      _note = null;
    } else if (_pendingOn && settings.valueOf(_enabled) == true) {
      _pendingOn = false;
    }
    _lastEditor = editor;
  }

  List<SchemaFormSection> _limitSections(L10n l10n) {
    const ns = SubagentSettingsPage.limitsNs;
    SchemaFieldSpec limit(String key) => SchemaFieldSpec(ns, [key], copy: copyOf(ns, [key]));
    return [
      SchemaFormSection(title: l10n.engineSubagentLimits, fields: [limit('maxDepth'), limit('maxActiveSubagents')]),
    ];
  }

  Future<void> _toggle(EngineSettings settings, SettingsEditSession editor, bool on) async {
    if (!_stillCurrent(editor)) return;
    if (!settings.canWrite(SubagentSettingsPage.modelsNs) ||
        settings.isSaving(_enabled) ||
        settings.isSaving(_allowed)) {
      return;
    }
    final enabledValue = settings.valueOf(_enabled) == true;
    final pendingOn = _pendingOn && !enabledValue;
    final currentOn = enabledValue || pendingOn;
    if (on == currentOn) return;

    setState(() => _note = null);
    editor
      ..clearError(_enabled)
      ..clearError(_allowed);
    final allowed = routesOf(settings.valueOf(_allowed));
    if (on && allowed.isEmpty) {
      setState(() => _pendingOn = true);
      return;
    }
    if (!on && pendingOn) {
      setState(() => _pendingOn = false);
      if (!enabledValue) return;
    }
    await editor.set(_enabled, on);
  }

  Future<void> _pick(EngineSettings settings, SettingsEditSession editor, ModelRoute route, {bool? target}) async {
    if (!_stillCurrent(editor)) return;
    if (!settings.canWrite(SubagentSettingsPage.modelsNs) ||
        settings.isSaving(_enabled) ||
        settings.isSaving(_allowed)) {
      return;
    }
    final allowed = routesOf(settings.valueOf(_allowed));
    final selected = allowed.contains(route);
    if (target != null && target == selected) return;
    final enabled = settings.valueOf(_enabled) == true;
    if (selected) {
      if (allowed.length == 1 && enabled) {
        setState(() => _note = context.l10n.engineSubagentKeepOneModel);
        return;
      }
      setState(() => _note = null);
      await editor.set(_allowed, routesJson([...allowed]..remove(route)));
      return;
    }
    setState(() => _note = null);
    final next = routesJson([...allowed, route]);
    if (_pendingOn && !enabled) {
      setState(() => _pendingOn = false);
      await editor.write(
        SubagentSettingsPage.modelsNs,
        [
          const SettingsOp.set(['enabled'], true),
          SettingsOp.set(['allowedModels'], next),
        ],
        fields: [_enabled, _allowed],
      );
      return;
    }
    await editor.set(_allowed, next);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    return EngineFormScaffold(
      title: l10n.engineSubagentTitle,
      namespaces: const [SubagentSettingsPage.limitsNs, SubagentSettingsPage.modelsNs],
      nativeGroups: (context, ref, data, settings, editor) {
        _syncEditor(editor, settings);
        return [
          ...nativeEngineGroups(context, ref, data, settings, editor, _limitSections(l10n)),
          if (settings.served(SubagentSettingsPage.modelsNs))
            ..._nativeModelGroups(context, ref, data, settings, editor),
        ];
      },
      builder: (context, settings) {
        final editor = ref.read(engineSettingsProvider.notifier).edit(settings);
        _syncEditor(editor, settings);
        return schemaFormGroups([
          ..._limitSections(l10n),
          if (settings.served(SubagentSettingsPage.modelsNs)) ..._modelSections(context, settings, editor),
        ], settings: settings);
      },
    );
  }

  List<NativeRow> _nativeModelGroups(
    BuildContext context,
    WidgetRef ref,
    NativeSettingsData data,
    EngineSettings settings,
    SettingsEditSession editor,
  ) {
    final l10n = context.l10n;
    final enabledValue = settings.valueOf(_enabled) == true;
    final pendingOn = _pendingOn && !enabledValue;
    final on = enabledValue || pendingOn;
    final allowed = routesOf(settings.valueOf(_allowed));
    final canWrite = settings.canWrite(SubagentSettingsPage.modelsNs);
    final saving = settings.isSaving(_enabled) || settings.isSaving(_allowed);
    final error = settings.errorOf(_enabled) ?? settings.errorOf(_allowed);
    final layer = settings.layerOf(_enabled);
    final enabledCopy = copyOf(SubagentSettingsPage.modelsNs, ['enabled']);
    final switchDetail =
        error ??
        (layer == FieldLayer.locked
            ? lockedHint
            : (layer == FieldLayer.user && canWrite ? l10n.engineFieldModified : ''));
    final groups = <NativeRow>[
      data.group('subagent-model-selection', l10n.engineSubagentModelSelection, [
        data.switchRow(
          'subagent-model-selection:enabled',
          enabledCopy.label!,
          switchDetail,
          on,
          canWrite && !saving ? (v) => _toggle(settings, editor, v) : null,
        ),
      ], footer: _note ?? (pendingOn && allowed.isEmpty ? l10n.engineSubagentPickFirstModel : null)),
    ];
    if (!on) return groups;

    final catalog = ref.watch(modelCatalogProvider);
    if (catalog.isLoading && !catalog.hasValue) {
      groups.add(
        data.group('subagent-models-state', '', [
          data.info('subagent-models:loading', l10n.engineSubagentModelSelection, l10n.pluginsLoading),
        ]),
      );
      return groups;
    }
    final candidateGroups = modelCandidates(catalog.value, allowed);
    if (catalog.hasError && !catalog.hasValue) {
      groups.add(
        data.group('subagent-models-state', '', [
          data.link('subagent-models:retry', l10n.engineSubagentReadModelsFailed, () {
            if (_stillCurrent(editor)) ref.invalidate(modelCatalogProvider);
          }, detail: l10n.commonRetry),
        ]),
      );
    } else if (candidateGroups.isEmpty) {
      groups.add(
        data.group('subagent-models-state', '', [
          data.link('subagent-models:connect', l10n.engineSubagentNoModels, () {
            if (_stillCurrent(editor)) openProviders(context);
          }, detail: l10n.engineSubagentConnectModel),
        ]),
      );
    }
    final seenModelIds = <String>{};
    for (final (groupIndex, (title, models)) in candidateGroups.indexed) {
      final rows = <NativeRow>[];
      for (final m in models) {
        final id = 'subagent-model:${Uri.encodeComponent(m.route.provider)}/${Uri.encodeComponent(m.route.model)}';
        if (!seenModelIds.add(id)) continue;
        final selected = allowed.contains(m.route);
        final detail = m.available
            ? (m.name == m.route.model ? '' : m.route.model)
            : l10n.engineSubagentUnavailableProvider(m.providerName);
        rows.add(
          data.switchRow(
            id,
            m.name,
            detail,
            selected,
            canWrite && !saving ? (next) => _pick(settings, editor, m.route, target: next) : null,
          ),
        );
      }
      if (rows.isNotEmpty) {
        groups.add(data.group('subagent-group:$groupIndex', title, rows));
      }
    }
    return groups;
  }

  List<SchemaFormSection> _modelSections(BuildContext context, EngineSettings settings, SettingsEditSession editor) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    final scheme = Theme.of(context).colorScheme;
    final enabledValue = settings.valueOf(_enabled) == true;
    final pendingOn = _pendingOn && !enabledValue;
    final on = enabledValue || pendingOn;
    final allowed = routesOf(settings.valueOf(_allowed));
    final canWrite = settings.canWrite(SubagentSettingsPage.modelsNs);
    final saving = settings.isSaving(_enabled) || settings.isSaving(_allowed);
    final error = settings.errorOf(_enabled) ?? settings.errorOf(_allowed);
    final layer = settings.layerOf(_enabled);
    final enabledCopy = copyOf(SubagentSettingsPage.modelsNs, ['enabled']);
    final change = feelToggle(canWrite && !saving ? (v) => unawaited(_toggle(settings, editor, v)) : null);
    final switchRow = MergeSemantics(
      child: EngineFieldRow(
        title: enabledCopy.label!,
        subtitle: error ?? (layer == FieldLayer.locked ? lockedHint : null),
        subtitleColor: error != null ? colors.danger : null,
        badge: layer == FieldLayer.user && canWrite ? modifiedBadge : null,
        enabled: canWrite && !saving,
        onTap: change == null ? null : () => change(!on),
        trailing: Switch.adaptive(value: on, onChanged: change),
      ),
    );
    final sections = <SchemaFormSection>[
      SchemaFormSection(
        title: l10n.engineSubagentModelSelection,
        children: [switchRow],
        footer: _note ?? (pendingOn && allowed.isEmpty ? l10n.engineSubagentPickFirstModel : null),
      ),
    ];
    if (!on) return sections;

    final catalog = ref.watch(modelCatalogProvider);
    if (catalog.isLoading && !catalog.hasValue) {
      sections.add(const SchemaFormSection(children: [QuietSpinner(padding: EdgeInsets.symmetric(vertical: 20))]));
      return sections;
    }
    final groups = modelCandidates(catalog.value, allowed);
    if (catalog.hasError && !catalog.hasValue) {
      sections.add(
        SchemaFormSection(
          children: [
            EngineFieldRow(
              title: l10n.engineSubagentReadModelsFailed,
              value: l10n.commonRetry,
              onTap: () {
                if (_stillCurrent(editor)) ref.invalidate(modelCatalogProvider);
              },
            ),
          ],
        ),
      );
    } else if (groups.isEmpty) {
      sections.add(
        SchemaFormSection(
          children: [
            EngineFieldRow(
              title: l10n.engineSubagentNoModels,
              value: l10n.engineSubagentConnectModel,
              onTap: () {
                if (_stillCurrent(editor)) openProviders(context);
              },
            ),
          ],
        ),
      );
    }
    for (final (title, models) in groups) {
      sections.add(
        SchemaFormSection(
          title: title,
          children: [
            for (final m in models)
              Semantics(
                selected: allowed.contains(m.route),
                child: EngineFieldRow(
                  key: ValueKey('model-${m.route.provider}/${m.route.model}'),
                  title: m.name,
                  subtitle: m.available
                      ? (m.name == m.route.model ? null : m.route.model)
                      : l10n.engineSubagentUnavailableProvider(m.providerName),
                  enabled: canWrite && !saving,
                  chevron: false,
                  onTap: canWrite && !saving ? () => unawaited(_pick(settings, editor, m.route)) : null,
                  trailing: allowed.contains(m.route)
                      ? Icon(AppIcons.radioOn, size: 22, color: scheme.primary)
                      : Icon(AppIcons.radioOff, size: 22, color: colors.textTertiary),
                ),
              ),
          ],
        ),
      );
    }
    return sections;
  }
}
