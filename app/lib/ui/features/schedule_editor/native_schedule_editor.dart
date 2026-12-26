part of 'schedule_editor_page.dart';

/// Android owns the viewport, drafts and selectors. The editor above owns
/// validation, discard confirmation, the pending question and the only save.
extension _NativeScheduleForm on _ScheduleEditorPageState {
  Widget _nativeForm(
    ScheduleDraft? draft,
    String? device, {
    required bool owned,
    required bool connected,
    required String label,
  }) {
    final l = context.l10n;
    final data = NativeSettingsData(l);
    final groups = <NativeRow>[];
    final revision = _connectionRevision;
    final enabled = owned && !_saving;
    final danger = DshColors.of(context).danger.toARGB32();
    bool current() =>
        mounted &&
        !_saving &&
        !_retired &&
        _connectionRevision == revision &&
        ref.read(activeHostProvider) == _openingHost &&
        ModalRoute.of(context)?.isCurrent == true;

    NativeRow link(String id, String title, VoidCallback open, {String? detail, bool available = true}) => data.link(
      id,
      title,
      !enabled || !available
          ? null
          : () {
              if (current()) open();
            },
      detail: detail,
    );

    NativeRow field(
      String id,
      String title,
      TextEditingController controller,
      _F field, {
      String? hint,
      String? detail,
      bool multiline = false,
      int? limit,
      bool integer = false,
    }) {
      if (enabled) {
        data.actions[id] = (value) {
          if (value is! String || !current()) return;
          // Don't silently keep the last valid value if an IME or paste
          // bypassed a native filter. Validate the actual draft at save.
          _editNativeText(controller, value, field);
        };
      }
      return {
        'id': id,
        'kind': 'draft',
        'title': title,
        'value': controller.text,
        'enabled': enabled,
        'hint': ?hint,
        'maxChars': ?limit,
        'detail': ?(_errors[field] ?? detail),
        if (_errors.containsKey(field)) 'detailColor': danger,
        if (multiline) 'multiline': true,
        if (integer) 'integer': true,
        if (controller == _cron) 'mono': true,
      };
    }

    if (!owned) {
      groups.add(data.group('state', '', [data.info('retired', l.voiceScribeHostChanged, '')]));
    } else if (draft == null || device == null) {
      groups.add(
        data.group('state', '', [
          if (ref.watch(deviceTimeZoneProvider).hasError)
            link(
              'retry-zone',
              l.commonRetry,
              () => ref.invalidate(deviceTimeZoneProvider),
              detail: l.commonFailedTryAgain,
            )
          else
            data.info('loading', l.stateLoading, ''),
        ]),
      );
    } else {
      groups.add(
        data.group('instruction', '', [
          field('name', l.commonName, _title, _F.title, hint: l.featuresScheduleNameHint, limit: maxScheduleTitle),
          field(
            'prompt',
            l.featuresScheduleInstruction,
            _prompt,
            _F.prompt,
            hint: l.featuresScheduleInstructionHint,
            multiline: true,
          ),
        ]),
      );
      final timing = <NativeRow>[];
      if (_customRule) {
        timing.add(data.info('custom', l.featuresRepeat, l.featuresRepeatCustom));
      } else {
        timing.add(link('repeat', l.featuresRepeat, () => _pickKind(_draft!), detail: repeatLabels[draft.kind]));
        switch (draft.kind) {
          case RepeatKind.weekly:
            final names = weekdayNames;
            final days = draft.weekdays.toList()..sort();
            timing.add(
              link(
                'weekdays',
                l.featuresCronWeekday,
                () async {
                  final picked = await _pickNative<Set<int>>(_TimingPicker.days(draft.weekdays, weekly: true));
                  if (mounted && picked != null) _update(_draft!.copyWith(weekdays: picked));
                },
                detail: days.isEmpty
                    ? l.featuresNotSelected
                    : days.map((d) => l.featuresWeekdayName(names[d - 1])).join(l.featuresListSeparator),
              ),
            );
          case RepeatKind.monthly:
            final days = draft.monthDays.toList()..sort();
            timing.add(
              link(
                'month-days',
                l.featuresDate,
                () => _pickMonthDays(draft),
                detail: days.isEmpty
                    ? l.featuresNotSelected
                    : l.featuresMonthDaysLabel(days.join(l.featuresListSeparator)),
              ),
            );
          case RepeatKind.once:
            final d = draft.date;
            timing.add(
              link(
                'date',
                l.featuresDate,
                () => _pickDate(draft),
                detail: l.featuresDateWeekday(l.featuresYearDate(d.year, l.monthDay(d)), weekdayNames[d.weekday - 1]),
              ),
            );
          case RepeatKind.interval:
            timing.add(field('interval', l.featuresEvery, _interval, _F.timing, integer: true, limit: 4));
            timing.add(
              link('unit', l.featuresRepeatInterval, () async {
                final unit = await _choose<IntervalUnit>(
                  title: l.featuresRepeatInterval,
                  selected: draft.unit,
                  choices: [
                    for (final u in IntervalUnit.values)
                      if (u != IntervalUnit.second || draft.unit == u) Choice(u, u.label),
                  ],
                );
                if (mounted && unit != null) _update(_draft!.copyWith(unit: unit));
              }, detail: draft.unit.label),
            );
          case RepeatKind.cron:
            timing.add(
              field(
                'cron',
                l.featuresCronExpression,
                _cron,
                _F.timing,
                hint: '0 9 * * 1-5',
                detail: l.featuresCronFieldGuide,
              ),
            );
          case RepeatKind.daily:
          case RepeatKind.weekdays:
            break;
        }
        if (draft.kind != RepeatKind.interval) {
          if (draft.kind != RepeatKind.cron) {
            timing.add(link('clock', l.featuresTime, () => _pickClock(draft), detail: draft.clockLabel));
          }
          timing.add(
            link(
              'zone',
              l.featuresTimeZone,
              () => _pickZone(draft, device),
              detail: zoneLabel(draft.timeZone, at: _now),
            ),
          );
        }
      }
      groups.add(data.group('timing', l.featuresScheduleRunTime, timing));
      if (!_customRule) {
        final now = _now;
        // Typing the name or instruction can emit several complete form
        // snapshots per second. Don't search the cron horizon for each one.
        final key = (draft, device, now.millisecondsSinceEpoch ~/ 1000, l);
        if (_previewKey != key) {
          _preview = _scheduleSummary(
            context,
            draft,
            device,
            now,
            _isEdit && draft == _initial ? widget.task!.scheduledAt : null,
          );
          _previewKey = key;
        }
        final preview = _preview!;
        groups.add(
          data.group('preview', preview.foreign ? l.featuresScheduleNextLocal : l.featuresScheduleNext, [
            if (preview.title.isNotEmpty) data.info('summary', preview.title, ''),
            if (preview.error case final error?) {...data.info('timing-error', error, ''), 'detailColor': danger},
            for (final (i, run) in preview.runs.indexed) data.info('run-$i', formatRun(run, device, now), ''),
          ]),
        );
      }
      if (!_isEdit && connected) {
        final sessions = ref.watch(sessionsProvider).asData?.value ?? const <SessionSummary>[];
        final workspaces = ref.watch(hostWorkspacesProvider).asData?.value ?? const <Workspace>[];
        final catalog = ref.watch(modelCatalogProvider).value;
        final model = _model ?? catalog?.defaultSelection;
        final existing = sessions.where((s) => s.sessionId == _sessionId).firstOrNull;
        final workspace = workspaces.where((w) => w.workspaceId == _workspaceId).firstOrNull;
        groups.add(
          data.group('place', l.featuresScheduleRunLocation, [
            link(
              'conversation',
              l.featuresChat,
              () => _pickConversation(sessions),
              detail: existing != null
                  ? _sessionTitle(existing)
                  : _sessionId == null
                  ? l.commonNewChat
                  : l.featuresJustCreatedChat,
            ),
            if (_sessionId == null) ...[
              if (workspaces.isNotEmpty)
                link(
                  'workspace',
                  l.featuresWorkspace,
                  () => _pickWorkspace(workspaces),
                  detail: workspace == null ? l.commonDefault : _workspaceTitle(workspace),
                ),
              link(
                'model',
                l.featuresModel,
                () => _pickModel(model),
                detail: model == null
                    ? l.commonDefault
                    : [
                        modelShortName(model, catalog),
                        if (model.reasoningEffort case final e?) effortLabel(e),
                      ].join(' · '),
              ),
            ],
          ]),
        );
      }
      groups.add(
        data.group('operations', '', [
          if (_formError case final message?) data.info('save-error', message, ''),
          if (_failedSession case final id?)
            link(
              'open-chat',
              l.featuresScheduleOpenChat,
              () => openSessionInChat(context, ref, id),
              available: connected,
            ),
          link('save', connected ? label : l.featuresWaitingEngine, () => unawaited(_save()), available: connected),
        ]),
      );
    }
    return NativeSettingsPage(
      title: _isEdit ? l.featuresScheduleEditTitle : l.featuresScheduleCreateTitle,
      targetRow: !owned || draft == null || device == null
          ? null
          : switch (_errors.keys.firstOrNull) {
              _F.title => 'name',
              _F.prompt => 'prompt',
              _F.timing => 'timing',
              null => null,
            },
      data: data,
      groups: groups,
      // A keystroke must never retire its EditText. Structural transitions do.
      scope: (revision, owned, connected, _saving, draft?.kind, _sessionId, _workspaceId),
    );
  }
}
