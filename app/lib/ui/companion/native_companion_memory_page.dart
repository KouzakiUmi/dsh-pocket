// Android mirror of CompanionMemoryPage. Dart owns the phone archive, drafts,
// revisions, readiness and every write; Kotlin only renders translated rows.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../companion/companion_memory.dart';
import '../../companion/companion_memory_id.dart';
import '../../companion/companion_memory_worker.dart' show CompanionMemoryWork;
import '../../companion/companion_widget.dart';
import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/semantic_colors.dart';

const _maxLength = 512;

typedef _MemoryTicket = ({
  int generation,
  CompanionMemoryOwner memory,
  String? characterId,
  HostRef host,
  Object? connection,
});

class NativeCompanionMemoryPage extends ConsumerStatefulWidget {
  const NativeCompanionMemoryPage({super.key, required this.memory, this.characterId});

  final CompanionMemoryOwner memory;
  final String? characterId;

  @override
  ConsumerState<NativeCompanionMemoryPage> createState() => _NativeCompanionMemoryPageState();
}

class _NativeCompanionMemoryPageState extends ConsumerState<NativeCompanionMemoryPage> with WidgetsBindingObserver {
  bool _busy = false;
  bool _fromNotices = false;
  String? _paused;
  Timer? _recheck;
  bool _resumed = true;
  bool _tickerEnabled = true;
  bool _initializedReadiness = false;
  bool _routeCurrent = true;
  int _generation = 1;

  (CompanionMemoryStore, int, int, String?, bool)? _cardsCacheKey;
  bool _cachedHasNotices = false;
  List<MemoryRow> _cachedCards = const [];

  bool get _active => mounted && _resumed && _tickerEnabled;

  @override
  void initState() {
    super.initState();
    final phase = WidgetsBinding.instance.lifecycleState;
    _resumed = phase == null || phase == AppLifecycleState.resumed;
    WidgetsBinding.instance.addObserver(this);
    widget.memory.addListener(_changed);
    widget.memory.maintenanceWork.addListener(_checkAgain);
    // A host or connection change retires every captured row and dialog, even
    // if the page later returns to the same identity.
    ref.listenManual(activeHostProvider, (_, _) => _generation++);
    ref.listenManual(activeConnectionProvider, (_, _) => _generation++);
    unawaited(_clearWidget());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final enabled = TickerMode.valuesOf(context).enabled;
    if (!_initializedReadiness || _tickerEnabled != enabled) {
      _initializedReadiness = true;
      _tickerEnabled = enabled;
      _syncRecheck();
    }
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current) _generation++;
    _routeCurrent = current;
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    final next = state == AppLifecycleState.resumed;
    if (_resumed == next) return;
    _resumed = next;
    _syncRecheck();
  }

  void _syncRecheck() {
    if (!_active) {
      _recheck?.cancel();
      _recheck = null;
      return;
    }
    unawaited(_checkReadiness());
  }

  void _checkAgain() {
    if (_active) unawaited(_checkReadiness());
  }

  Future<void> _checkReadiness() async {
    if (!_active) return;
    final ticket = _ticket();
    final readiness = await ticket.memory.maintenanceReadiness();
    if (!_active || !_owns(ticket)) return;
    final nextPaused = readiness.available ? null : readiness.reason;
    if (nextPaused != _paused) setState(() => _paused = nextPaused);
    if (_paused == null || !_active) {
      _recheck?.cancel();
      _recheck = null;
    } else {
      _recheck ??= Timer.periodic(const Duration(seconds: 3), (_) => _checkAgain());
    }
  }

  @override
  void didUpdateWidget(NativeCompanionMemoryPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.memory, widget.memory)) {
      oldWidget.memory.removeListener(_changed);
      oldWidget.memory.maintenanceWork.removeListener(_checkAgain);
      widget.memory.addListener(_changed);
      widget.memory.maintenanceWork.addListener(_checkAgain);
      _cardsCacheKey = null;
      _generation++;
      _syncRecheck();
    } else if (oldWidget.characterId != widget.characterId) {
      _cardsCacheKey = null;
      _generation++;
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    widget.memory.removeListener(_changed);
    widget.memory.maintenanceWork.removeListener(_checkAgain);
    _recheck?.cancel();
    super.dispose();
  }

  void _changed() {
    if (mounted) setState(() {});
  }

  _MemoryTicket _ticket() => (
    generation: _generation,
    memory: widget.memory,
    characterId: widget.characterId,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
  );

  bool _owns(_MemoryTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      identical(ticket.memory, widget.memory) &&
      ticket.characterId == widget.characterId &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection);

  bool _rowCurrent(_MemoryTicket ticket) => _owns(ticket) && ModalRoute.of(context)?.isCurrent == true;

  Future<void> _clearWidget() async {
    // Clear the owner that started the work, never a replacement widget's owner.
    final memory = widget.memory;
    final characterId = widget.characterId;
    final done = await memory.clearWidget(ref.read(companionWidgetProvider));
    if (!done && mounted && identical(memory, widget.memory) && characterId == widget.characterId) {
      showBriefNotice(context, context.l10n.companionMemoryWidgetPending);
    }
  }

  Future<void> _write(_MemoryTicket ticket, void Function(CompanionMemoryStore) change) async {
    if (_busy || !_owns(ticket)) return;
    final memory = ticket.memory;
    setState(() {
      _busy = true;
      _generation++;
    });
    try {
      change(memory.store);
      memory.changed();
      await _clearWidget();
    } on Object catch (error) {
      if (!mounted || !identical(memory, widget.memory)) return;
      final conflict = error is DshRemoteException && error.code.endsWith('conflict');
      showBriefNotice(
        context,
        conflict ? context.l10n.companionMemoryConflict : context.l10n.companionMemorySaveFailed,
      );
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _generation++;
        });
      }
    }
  }

  Future<String?> _editor(String title, String initial, {required int maxLength}) async {
    var input = initial;
    String? tooLong;
    return showAppDialog<String>(
      context: context,
      builder: (dialog) => StatefulBuilder(
        builder: (dialog, setDialog) => AlertDialog(
          title: Text(title),
          content: TextFormField(
            initialValue: input,
            onChanged: (value) {
              input = value;
              if (tooLong != null) setDialog(() => tooLong = null);
            },
            autofocus: true,
            minLines: 2,
            maxLines: 6,
            maxLength: maxLength,
            maxLengthEnforcement: MaxLengthEnforcement.none,
            decoration: InputDecoration(hintText: context.l10n.companionMemoryHint, errorText: tooLong),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog), child: Text(dialog.l10n.commonCancel)),
            FilledButton(
              onPressed: () {
                if (input.runes.length > maxLength) {
                  setDialog(() => tooLong = dialog.l10n.engineFieldMaxCharacters(maxLength));
                } else if (input.trim().isNotEmpty) {
                  Navigator.pop(dialog, input);
                }
              },
              child: Text(dialog.l10n.companionMemorySave),
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _edit(_MemoryTicket ticket, [MemoryRow? row]) async {
    if (_busy || !_owns(ticket)) return;
    final initial = row?['text'] as String? ?? '';
    final text = await _editor(context.l10n.companionMemoryEdit, initial, maxLength: _maxLength);
    if (!_owns(ticket) || text == null || text == initial) return;
    final changedValue = normalizeMemoryText(text) != normalizeMemoryText(initial);
    await _write(
      ticket,
      (store) => store.saveManual(
        CompanionMemory(
          id: row?['id'] as String? ?? companionMemoryId(),
          text: text,
          kind: row?['kind'] as String? ?? 'fact',
          keywords: (row?['keywords'] as List<String>?) ?? const [],
          pinned: row?['pinned'] == true,
          expiresAt: row?['expires_at_ms'] == null
              ? null
              : DateTime.fromMillisecondsSinceEpoch(row!['expires_at_ms']! as int, isUtc: true),
        ),
        expectedRowRev: row?['row_rev'] as int?,
        currentValueChange: changedValue,
        realityKnown: changedValue || row?['eligible'] == true,
      ),
    );
  }

  Future<void> _delete(_MemoryTicket ticket, MemoryRow row) async {
    if (_busy || !_owns(ticket)) return;
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(dialog.l10n.companionMemoryForgetTitle),
        content: Text(row['text']! as String),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(dialog.l10n.commonCancel)),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: DshColors.of(dialog).danger,
              foregroundColor: DshColors.of(dialog).onDanger,
            ),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(dialog.l10n.companionMemoryForget),
          ),
        ],
      ),
    );
    if (!_owns(ticket) || ok != true) return;
    Feel.thud();
    await _write(ticket, (store) => store.deleteCard(id: row['id']! as String, expectedRowRev: row['row_rev']! as int));
  }

  Future<void> _clearNotices(_MemoryTicket ticket) async {
    if (_busy || !_owns(ticket)) return;
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(dialog.l10n.companionMemoryNoticesClearTitle),
        content: Text(dialog.l10n.companionMemoryNoticesClearBody),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(dialog.l10n.commonCancel)),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: DshColors.of(dialog).danger,
              foregroundColor: DshColors.of(dialog).onDanger,
            ),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(dialog.l10n.companionMemoryNoticesClear),
          ),
        ],
      ),
    );
    if (!_owns(ticket) || ok != true) return;
    Feel.thud();
    await _write(ticket, (store) => store.clearNoticeMemories());
  }

  String? _noticeSource(MemoryRow row) {
    if (row['source'] case {'kind': 'notice', 'app': final String app, 'observed_at_ms': final int at}) {
      final local = DateTime.fromMillisecondsSinceEpoch(at).toLocal();
      final material = MaterialLocalizations.of(context);
      final time = material.formatTimeOfDay(
        TimeOfDay.fromDateTime(local),
        alwaysUse24HourFormat: MediaQuery.alwaysUse24HourFormatOf(context),
      );
      return '$app · ${material.formatShortMonthDay(local)} $time';
    }
    return null;
  }

  ({IconData icon, int tint, String tag}) _metaOf(L10n l10n, MemoryRow row, String? noticeSource) {
    if (noticeSource != null) return (icon: AppIcons.mail, tint: 2, tag: noticeSource);
    return switch (row['layer']) {
      'diary' => (icon: AppIcons.calendar, tint: 4, tag: '${l10n.companionMemoryDiary} · ${row['local_day']}'),
      'impression' => (icon: AppIcons.postLike, tint: 5, tag: l10n.companionMemoryImpression),
      _ when row['collection'] == 'person' => (icon: AppIcons.profile, tint: 1, tag: l10n.companionMemoryPerson),
      _ => (icon: AppIcons.bookmark, tint: 0, tag: l10n.companionMemoryCard),
    };
  }

  void _showFilter(_MemoryTicket ticket) {
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final l10n = sheet.l10n;
          bool current() => !_busy && _owns(ticket) && ModalRoute.of(sheet)?.isCurrent == true;
          final selected = _fromNotices;
          return SafeArea(
            top: false,
            child: NativeActionPanel(
              title: l10n.companionMemoryFromNotices,
              busy: _busy,
              scope: (ticket, _fromNotices, _busy),
              groups: [
                PanelActionGroup([
                  for (final (value, label) in [
                    (false, l10n.companionMemoryAll),
                    (true, l10n.companionMemoryFromNotices),
                  ])
                    PanelAction(
                      label,
                      () {
                        if (!current()) return;
                        Navigator.of(sheet).pop();
                        if (value != selected) setState(() => _fromNotices = value);
                      },
                      icon: value == selected ? AppIcons.selected : null,
                      selected: value == selected,
                    ),
                ]),
              ],
            ),
          );
        },
      ),
    );
  }

  void _showCardMenu(_MemoryTicket ticket, MemoryRow row) {
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final l10n = sheet.l10n;
          bool current() => !_busy && _owns(ticket) && ModalRoute.of(sheet)?.isCurrent == true;
          return SafeArea(
            top: false,
            child: NativeActionPanel(
              title: l10n.companionMemoryActions,
              detail: row['text']! as String,
              busy: _busy,
              scope: (ticket, row['id'], row['row_rev'], _busy),
              groups: [
                PanelActionGroup([
                  PanelAction(l10n.companionMemoryEdit, () {
                    if (!current()) return;
                    Navigator.of(sheet).pop();
                    unawaited(_edit(ticket, row));
                  }, icon: AppIcons.edit),
                  PanelAction(
                    l10n.companionMemoryForget,
                    () {
                      if (!current()) return;
                      Navigator.of(sheet).pop();
                      unawaited(_delete(ticket, row));
                    },
                    icon: AppIcons.delete,
                    danger: true,
                  ),
                ]),
              ],
            ),
          );
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final store = widget.memory.store;
    final archive = store.archive;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final ticket = (
      generation: _generation,
      memory: widget.memory,
      characterId: widget.characterId,
      host: host,
      connection: connection,
    );
    final cacheKey = (
      store,
      archive['memory_revision']! as int,
      archive['control_revision']! as int,
      widget.characterId,
      _fromNotices,
    );
    if (_cardsCacheKey != cacheKey) {
      final notices = store.noticeMemories();
      _cachedHasNotices = notices.isNotEmpty;
      _cachedCards = _fromNotices && notices.isNotEmpty
          ? notices
          : store.memoryPageCards(characterId: widget.characterId);
      _cardsCacheKey = cacheKey;
    }
    final hasNotices = _cachedHasNotices;
    final fromNotices = _fromNotices && hasNotices;
    final cards = _cachedCards;
    final status = switch (_paused) {
      'phone_key_required' => l10n.companionMemoryPausedKey,
      'model_unconfigured' => l10n.companionMemoryPausedModel,
      'memory_tools_unavailable' || 'agent_unsupported' => l10n.companionMemoryPausedTools,
      final String reason when reason.startsWith('host/') => l10n.companionMemoryPausedHost,
      _ => null,
    };
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    bool actionable() => !_busy && _rowCurrent(ticket);

    groups.add(
      data.group('add', '', [
        {
          ...data.link('memory-add', l10n.companionMemoryAdd, actionable() ? () => unawaited(_edit(ticket)) : null),
          'icon': AppIcons.add.codePoint,
        },
      ]),
    );
    if (status != null) {
      groups.add(
        data.group('status', '', [
          {
            ...data.info('memory-paused', l10n.companionMemoryPaused, status),
            'icon': AppIcons.info.codePoint,
            'tint': DshColors.of(context).warning.toARGB32(),
          },
        ]),
      );
    } else if (const {
      CompanionMemoryWork.waiting,
      CompanionMemoryWork.configuration,
    }.contains(widget.memory.lastMaintenanceWork)) {
      groups.add(data.group('waiting', '', [data.info('memory-waiting', l10n.companionMemoryWaiting, '')]));
    }
    if (hasNotices) {
      groups.add(
        data.group('filter', '', [
          {
            ...data.link(
              'memory-filter',
              fromNotices ? l10n.companionMemoryFromNotices : l10n.companionMemoryAll,
              actionable() ? () => _showFilter(ticket) : null,
              detail: fromNotices ? l10n.companionMemoryFromNotices : l10n.companionMemoryAll,
            ),
            'icon': AppIcons.dropdown.codePoint,
          },
        ]),
      );
    }
    groups.add(
      data.group('cards', '', [
        if (cards.isEmpty)
          {
            ...data.info('memory-empty', l10n.companionMemoryEmpty, l10n.companionMemoryEmptyHint),
            'icon': AppIcons.bookmark.codePoint,
          }
        else
          for (final (index, row) in cards.indexed) ...[
            if (_noticeSource(row) case final source?)
              _readOnlyCard(data, 'memory-card-$index', row, source)
            else
              {..._editableCard(data, 'memory-card-$index', row, ticket, actionable)},
          ],
      ]),
    );
    if (fromNotices) {
      groups.add(
        data.group('notices-clear', '', [
          {
            ...data.link(
              'memory-clear-notices',
              l10n.companionMemoryNoticesClear,
              actionable() ? () => unawaited(_clearNotices(ticket)) : null,
            ),
            'icon': AppIcons.delete.codePoint,
            'tint': DshColors.of(context).danger.toARGB32(),
          },
        ]),
      );
    }
    return NativeSettingsPage(
      title: l10n.companionMemoryTitle,
      subtitle: l10n.companionMemoryScope(l10n.commonThisPhone),
      data: data,
      scope: (
        ticket,
        cacheKey,
        _paused,
        widget.memory.lastMaintenanceWork,
        _busy,
        hasNotices,
        fromNotices,
        cards.length,
      ),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }

  NativeRow _editableCard(
    NativeSettingsData data,
    String id,
    MemoryRow row,
    _MemoryTicket ticket,
    bool Function() actionable,
  ) {
    final source = _noticeSource(row);
    final meta = _metaOf(context.l10n, row, source);
    return {
      ...data.link(
        id,
        row['text']! as String,
        actionable() ? () => _showCardMenu(ticket, row) : null,
        detail: meta.tag,
      ),
      'icon': meta.icon.codePoint,
      'tint': DshColors.of(context).identity[meta.tint % DshColors.of(context).identity.length].toARGB32(),
    };
  }

  NativeRow _readOnlyCard(NativeSettingsData data, String id, MemoryRow row, String source) {
    final meta = _metaOf(context.l10n, row, source);
    return {
      ...data.info(id, row['text']! as String, meta.tag),
      'icon': meta.icon.codePoint,
      'tint': DshColors.of(context).identity[meta.tint % DshColors.of(context).identity.length].toARGB32(),
    };
  }
}
