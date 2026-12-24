import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/engine_settings_state.dart';
import '../../state/model_defaults_state.dart';
import '../../state/models_state.dart';
import '../../state/read_list_identity.dart';
import '../chat/model_sheet.dart';

/// The save/picker state machine shared by the Flutter card and the native
/// providers page. The owner supplies its lifetime/ticket fence and displays
/// the resulting busy/error state; every engine call and guard stays here so
/// the two presentations cannot drift.
class NewChatDefaultsActions {
  NewChatDefaultsActions({
    required this.ref,
    required this.current,
    required this.l10n,
    required this.onSavingChanged,
    required this.onErrorChanged,
  });

  final WidgetRef ref;
  final bool Function() current;
  final L10n Function() l10n;
  final ValueChanged<bool> onSavingChanged;
  final ValueChanged<String?> onErrorChanged;

  bool saving = false;

  Future<void> save(EngineSettings snapshot, ModelSelection selection, bool? remember) async {
    if (saving || !current()) return;
    final controller = ref.read(engineSettingsProvider.notifier);
    final editor = controller.edit(snapshot);
    if (!editor.active || ref.read(readListLiveConnectionProvider) == null) return;
    final currentSettings = ref.read(engineSettingsProvider);
    if (currentSettings.isLoading || currentSettings.hasError || currentSettings.value == null) return;
    if (currentSettings.value![defaultModelSettingsNs]?.revision != snapshot[defaultModelSettingsNs]?.revision) {
      if (current()) onErrorChanged(l10n().stateSettingsRefreshed);
      return;
    }
    if (!canEditDefaultModel(currentSettings.value!) ||
        remember != null && !canEditDefaultModelMode(currentSettings.value!)) {
      return;
    }
    if (!isValidModelSelection(ref.read(currentModelCatalogProvider), selection)) {
      if (current()) onErrorChanged(l10n().engineNewChatDefaultsSelectionUnavailable);
      return;
    }
    if (selection.reasoningEffort == null && currentSettings.value!.inheritedOf(defaultModelEffortField) != null) {
      if (current()) onErrorChanged(l10n().engineNewChatDefaultsInheritedEffort);
      return;
    }
    saving = true;
    onSavingChanged(true);
    onErrorChanged(null);
    try {
      final fields = [...defaultModelSelectionFields, if (remember != null) defaultModelRememberField];
      final ok = await editor.write(
        defaultModelSettingsNs,
        defaultModelOps(selection, rememberLastSelection: remember),
        fields: fields,
      );
      if (!current()) return;
      if (!editor.active) {
        onErrorChanged(l10n().engineSettingsHostChanged);
        return;
      }
      if (!ok) {
        final settings = ref.read(engineSettingsProvider).value;
        onErrorChanged(settings?.errorOf(defaultModelIdField) ?? l10n().commonSaveFailed);
        return;
      }
      // The mutation response confirms the write; re-read the resolved layers
      // too. Inherited effort or another client's edit must not look saved.
      await controller.refresh();
      if (!current()) return;
      if (!editor.active) {
        onErrorChanged(l10n().engineSettingsHostChanged);
        return;
      }
      final confirmed = ref.read(engineSettingsProvider).value;
      final matches =
          confirmed != null &&
          jsonEquals(defaultModelSelection(confirmed)?.toJson(), selection.toJson()) &&
          (remember == null || confirmed.valueOf(defaultModelRememberField) == remember);
      if (!matches) onErrorChanged(l10n().engineNewChatDefaultsUnconfirmed);
      ref.invalidate(modelCatalogProvider);
    } catch (_) {
      if (current()) onErrorChanged(l10n().engineNewChatDefaultsUnconfirmed);
    } finally {
      saving = false;
      onSavingChanged(false);
    }
  }

  Future<void> pick(
    BuildContext context,
    EngineSettings snapshot,
    ModelSelection? currentSelection,
    bool? remember,
  ) async {
    if (!current()) return;
    final editor = ref.read(engineSettingsProvider.notifier).edit(snapshot);
    ModelSelection? picked;
    await showModelSheet(
      context,
      current: currentSelection,
      confirmSelection: true,
      onSelected: (selection) => picked = selection,
    );
    if (!current() || picked == null) return;
    if (!editor.active) {
      onErrorChanged(l10n().engineSettingsHostChanged);
      return;
    }
    await save(snapshot, picked!, remember);
  }
}

typedef NewChatDefaultsPresentation = ({
  EngineSettings? settings,
  AsyncValue<EngineSettings?> settingsAsync,
  bool active,
  bool modeSupported,
  bool remember,
  bool writable,
  bool editable,
  bool modeEditable,
  ModelSelection? selection,
  ModelCatalog? catalog,
  AsyncValue<ModelCatalog?> catalogAsync,
  String description,
  String? reason,
});

/// Read-only derivation of the card's labels and enabled state. Both pages
/// watch the same providers and use this one description/reason ladder.
NewChatDefaultsPresentation newChatDefaultsPresentation(WidgetRef ref, L10n l10n, {required bool saving}) {
  final async = ref.watch(engineSettingsProvider);
  final connection = ref.watch(readListLiveConnectionProvider);
  final catalog = ref.watch(currentModelCatalogProvider);
  final catalogAsync = ref.watch(modelCatalogProvider);
  final settings = async.value;
  final active =
      settings != null &&
      !async.isLoading &&
      !async.hasError &&
      connection != null &&
      ref.read(engineSettingsProvider.notifier).edit(settings).active;
  final selection = active ? defaultModelSelection(settings) : null;
  final modeSupported = active && supportsDefaultModelMode(settings);
  final remember = !modeSupported || settings.valueOf(defaultModelRememberField) != false;
  final writable = active && canEditDefaultModel(settings) && (!modeSupported || canEditDefaultModelMode(settings));
  final editable = writable && !saving;
  final modeEditable = editable && isValidModelSelection(catalog, selection);
  final available = findModel(catalog, selection);
  final description = selection == null
      ? l10n.viewModelSelect
      : [
          available?.name ?? '${selection.provider} / ${selection.model}',
          if (selection.reasoningEffort case final effort?) effortLabel(effort),
        ].join(' · ');
  final reason = connection == null
      ? l10n.engineProvidersStartEngine
      : async.isLoading
      ? l10n.stateLoading
      : async.hasError
      ? l10n.engineSettingsReadFailed
      : !active ||
            !settings.served(defaultModelSettingsNs) ||
            defaultModelSelectionFields.any((field) => settings.nodeOf(field)?.effective.type != 'string')
      ? l10n.engineNewChatDefaultsUnsupported
      : !writable
      ? l10n.engineProvidersReadOnly
      : catalogAsync.hasError
      ? l10n.viewModelLoadFailed
      : catalog == null
      ? l10n.stateLoading
      : selection != null && !isValidModelSelection(catalog, selection)
      ? l10n.engineNewChatDefaultsSelectionUnavailable
      : null;
  return (
    settings: settings,
    settingsAsync: async,
    active: active,
    modeSupported: modeSupported,
    remember: remember,
    writable: writable,
    editable: editable,
    modeEditable: modeEditable,
    selection: selection,
    catalog: catalog,
    catalogAsync: catalogAsync,
    description: description,
    reason: reason,
  );
}
