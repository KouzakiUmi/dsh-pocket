part of 'preset_editor_page.dart';

/// Send translated labels and positional switch keys, never the source YAML,
/// bundle metadata or creator request. Only the form can submit a new request.
extension _NativePresetForm on _PresetEditorPageState {
  bool _nativeCurrent(int revision) =>
      mounted &&
      !_retired &&
      !_saving &&
      revision == _connectionRevision &&
      ModalRoute.of(context)?.isCurrent == true &&
      ref.read(activeHostProvider) == _openingHost &&
      _openingClient != null &&
      identical(ref.read(readListLiveConnectionProvider)?.client, _openingClient);

  Widget _nativeEditor(
    String title,
    List<AgentPresetInfo> presets,
    PresetComposition? composition, {
    required bool connected,
    required bool creator,
    required bool catalogFailed,
    required bool documentFailed,
    required bool documentReady,
  }) {
    final l = context.l10n;
    final data = NativeSettingsData(l);
    final groups = <NativeRow>[];
    final revision = _connectionRevision;
    final base = _base;
    final taken = {for (final p in presets) p.id};
    final editable = connected && !_saving && _loadedBase != null;
    bool current() =>
        _nativeCurrent(revision) && base == _base && identical(composition, _loadedBase == _base ? _composition : null);

    NativeRow field(
      String id,
      String label,
      TextEditingController controller,
      String hint, {
      int? limit,
      bool multiline = false,
      String? error,
      String? helper,
    }) {
      final identifier = controller == _id;
      final enabled = editable && !(identifier && _isEdit);
      if (enabled) {
        data.actions[id] = (value) {
          if (value is! String || !current()) return;
          _editDraft(controller, value, taken);
        };
      }
      return {
        'id': id,
        'kind': 'draft',
        'title': label,
        'value': controller.text,
        'hint': hint,
        'enabled': enabled,
        'maxChars': ?limit,
        'detail': ?(error ?? helper),
        if (error != null) 'detailColor': DshColors.of(context).danger.toARGB32(),
        if (identifier) 'mono': true,
        if (identifier && !_isEdit && !_idTouched) 'followUntilEdited': true,
        if (multiline) 'multiline': true,
      };
    }

    NativeRow toggle(String id, String label, bool value, {String? plugin}) => data.switchRow(
      id,
      label,
      '',
      value,
      !editable
          ? null
          : (next) async {
              if (current()) _changeSwitch(plugin, next);
            },
    );

    groups.add(
      data.group('identity', '', [
        field('name', l.commonName, _name, l.featuresPresetNameHint, limit: 40, error: _errors[_F.name]),
        field(
          'id',
          l.featuresPresetId,
          _id,
          'my-preset',
          limit: 40,
          error: _errors[_F.id],
          helper: _isEdit ? null : l.featuresPresetIdHint,
        ),
        field(
          'description',
          l.featuresPresetDescription,
          _description,
          l.featuresPresetDescriptionHint,
          limit: 120,
          error: _errors[_F.description],
          multiline: true,
        ),
        if (widget.mode == PresetEditMode.create)
          data.link(
            'base',
            l.featuresPresetBasedOn,
            !connected || _saving || !presets.any((p) => p.broken == null)
                ? null
                : () {
                    if (current()) unawaited(_pickBase(presets));
                  },
            detail: presetLabel(base, presets),
          ),
      ]),
    );

    if (catalogFailed || documentFailed) {
      groups.add(
        data.group('failure', '', [
          data.link(
            'retry',
            l.commonRetry,
            !connected || _saving
                ? null
                : () {
                    if (!current()) return;
                    if (catalogFailed) ref.invalidate(agentPresetsProvider);
                    if (documentFailed) ref.invalidate(agentPresetDocumentProvider(base));
                  },
            detail: catalogFailed ? l.featuresPresetsReadFailed : l.featuresPresetConfigReadFailed,
          ),
        ]),
      );
    } else if (composition == null && connected) {
      groups.add(data.group('state', '', [data.info('loading', l.stateLoading, '')]));
    }

    if (composition != null) {
      if (composition.hasPersona) {
        groups.add(
          data.group('persona', '', [
            field('prompt', l.featuresPresetSystemPrompt, _prompt, l.featuresPresetSystemPromptHint, multiline: true),
            toggle('complete', l.featuresPresetReplaceSystemPrompt, _complete),
          ]),
        );
      }
      final rows = composition.switchable;
      for (final kind in PresetRowKind.values) {
        final section = rows.where((row) => row.kind == kind).toList();
        if (section.isEmpty) continue;
        final label = switch (kind) {
          PresetRowKind.tool => l.featuresPresetTools,
          PresetRowKind.skill => l.featuresSkills,
          PresetRowKind.context => l.featuresPresetContextModes,
        };
        final count = section.where((r) => _enabled.contains(r.id)).length;
        groups.add(
          data.group(kind.name, '$label · $count/${section.length}', [
            for (final (i, row) in section.indexed)
              toggle('${kind.name}-$i', row.label, _enabled.contains(row.id), plugin: row.id),
          ]),
        );
      }
    }

    final ready = editable && composition != null && documentReady && creator && !catalogFailed && !documentFailed;
    final action = _saving
        ? l.featuresCreatorOpening
        : !connected
        ? l.featuresWaitingEngine
        : !creator
        ? l.featuresCreatorUnavailable
        : _isEdit
        ? l.featuresPresetStartUpdate
        : l.featuresPresetStartCreate;
    groups.add(
      data.group('operations', '', [
        if (_formError case final error?) data.info('save-error', error, ''),
        data.link(
          'save',
          action,
          !ready
              ? null
              : () {
                  if (!current()) return;
                  final catalog = ref.read(agentPresetsProvider);
                  final doc = ref.read(agentPresetDocumentProvider(base));
                  final latest = catalog.asData?.value;
                  if (latest == null ||
                      catalog.isLoading ||
                      doc.isLoading ||
                      !latest.any((p) => p.id == base && p.broken == null) ||
                      !creatorAvailable(latest) ||
                      doc.asData?.value.id != base) {
                    return;
                  }
                  unawaited(_save(latest));
                },
        ),
      ]),
    );
    return NativeSettingsPage(
      title: title,
      data: data,
      groups: groups,
      targetRow: _errors.keys.firstOrNull?.name,
      scope: (revision, connected, base, composition, creator, documentReady, _saving),
    );
  }
}
