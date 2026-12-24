// Android mirror of TavernPresetsPage. Dart keeps the preset stream, selection,
// imports, defaults, child pages, export/delete and every stale-callback fence.
// Kotlin only renders stable settings rows and the one-shot action panel; the
// import picker, share sheet, editor and report keep their existing Flutter
// helpers. A native failure never falls back to the old Flutter list.
import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_provider.dart';
import '../bots/bot_format.dart' show shortTime;
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_chat_files.dart';
import 'tavern_preset_page.dart';
import 'tavern_presets_page.dart';
import 'tavern_report_page.dart';

typedef _PresetsRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _PresetsTicket = ({
  _PresetsRouteTicket route,
  int revision,
  AsyncValue<List<TavernPresetSummary>> presets,
  List<TavernPresetSummary>? list,
  AsyncValue<TavernPresetSelection> selection,
  TavernPresetSelection? value,
  int overlay,
});

typedef _PresetOperation = ({int serial, String kind, _PresetsTicket ticket, TavernPresetSummary? preset});

/// The native Android preset library. The public TavernPresetsPage dispatches
/// here directly and deliberately has no Flutter-page fallback.
class NativeTavernPresetsPage extends ConsumerStatefulWidget {
  const NativeTavernPresetsPage({super.key});

  @override
  ConsumerState<NativeTavernPresetsPage> createState() => _NativeTavernPresetsPageState();
}

class _NativeTavernPresetsPageState extends ConsumerState<NativeTavernPresetsPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  _PresetOperation? _operation;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _operationSerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  var _writeBusy = false;
  ({String title, String detail})? _error;

  bool get _busy => _writeBusy;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    ref.listenManual(tavernPresetsProvider, (previous, next) => _observePresets(previous, next));
    ref.listenManual(tavernPresetSelectionProvider(null), (previous, next) => _observeSelection(previous, next));
  }

  void _observePresets(AsyncValue<List<TavernPresetSummary>>? previous, AsyncValue<List<TavernPresetSummary>> next) {
    final before = previous?.value;
    final after = next.value;
    if (identical(before, after)) return;
    // The first data is the initial snapshot, not a replacement of a live row.
    if (before == null && after != null) {
      if (_operation != null || _overlay > 0) _dataChanged(selection: false);
      return;
    }
    _dataChanged(selection: false);
  }

  void _observeSelection(AsyncValue<TavernPresetSelection>? previous, AsyncValue<TavernPresetSelection> next) {
    final before = previous?.value;
    final after = next.value;
    if (identical(before, after)) return;
    if (before == null && after != null) {
      if (_operation != null || _overlay > 0) _dataChanged(selection: true);
      return;
    }
    _dataChanged(selection: true);
  }

  void _dataChanged({required bool selection}) {
    final operation = _operation;
    // Own default/delete/import receipts legitimately replace the list or
    // selection. They retire old row closures by generation/revision, while the
    // active operation keeps its lease until its own result is reconciled.
    var ownReceipt = false;
    if (operation != null) {
      ownReceipt = selection
          ? _selectionReceipt(operation, ref.read(tavernPresetSelectionProvider(null)).value)
          : switch (operation.kind) {
              'default' => _sameSummaries(ref.read(tavernPresetsProvider).value, operation.ticket.list),
              'delete' => _sameSummaries(ref.read(tavernPresetsProvider).value, [
                for (final preset in operation.ticket.list ?? const <TavernPresetSummary>[])
                  if (preset.id != operation.preset?.id) preset,
              ]),
              'import' => _keepsSummaries(ref.read(tavernPresetsProvider).value, operation.ticket.list),
              _ => false,
            };
    }
    if (!ownReceipt) {
      _retire();
      return;
    }
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
    });
    _closeOverlays();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    // Returning from this page's own sheet/editor is reconciled by _endOverlay.
    // Returning from any other route retires callbacks captured before it.
    if (!_routeCurrent && current && _overlay == 0) {
      final operation = _operation;
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn && operation != null && operation.kind != 'import') {
        // The file picker is the one untracked helper an import must survive.
        // A share sheet or any unrelated route returning must not revive a
        // default/export/delete operation captured before it.
        _operationSerial++;
        _operation = null;
        _writeBusy = false;
        _error = null;
      }
      // _endOverlay already retired pre-sheet/editor rows on an own return.
      if (!ownReturn) {
        _generation++;
        _revision++;
      }
    }
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _overlay++;
    _operationSerial++;
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
      _operationSerial++;
      _operation = null;
      _writeBusy = false;
      _error = null;
    });
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        if (remaining.remove(candidate)) return false;
        // Never remove a replacement route pushed above an old sheet/editor.
        return true;
      });
    });
  }

  void _track(Route<dynamic> route) => _overlayRoutes.add(route);

  void _untrack(Route<dynamic> route) => _overlayRoutes.remove(route);

  int _beginOverlay() {
    _skipRouteRetire = false;
    setState(() {
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() {
      _overlay--;
      if (_overlay == 0 && !_routeCurrent) _skipRouteRetire = true;
      _revision++;
    });
  }

  _PresetsRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _PresetsTicket _ticket([
    AsyncValue<List<TavernPresetSummary>>? presets,
    AsyncValue<TavernPresetSelection>? selection,
  ]) {
    // Explicit types: `??` infers ref.read's generic from the nullable left
    // operand, which would otherwise widen these to nullable AsyncValues.
    final AsyncValue<List<TavernPresetSummary>> list = presets ?? ref.read(tavernPresetsProvider);
    final AsyncValue<TavernPresetSelection> selected = selection ?? ref.read(tavernPresetSelectionProvider(null));
    return (
      route: _routeTicket(),
      revision: _revision,
      presets: list,
      list: list.value,
      selection: selected,
      value: selected.value,
      overlay: _overlay,
    );
  }

  bool _pageOwns(_PresetsRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _baseOwns(_PresetsTicket ticket) => _pageOwns(ticket.route) && ticket.route.generation == _generation;

  bool _rowOwns(_PresetsTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      !_writeBusy &&
      identical(ticket.presets, ref.read(tavernPresetsProvider)) &&
      identical(ticket.list, ref.read(tavernPresetsProvider).value) &&
      identical(ticket.selection, ref.read(tavernPresetSelectionProvider(null))) &&
      identical(ticket.value, ref.read(tavernPresetSelectionProvider(null)).value);

  bool _operationOwns(_PresetOperation operation) =>
      mounted &&
      _writeBusy &&
      operation.serial == _operationSerial &&
      identical(_operation, operation) &&
      _route?.isCurrent == true &&
      _pageOwns(operation.ticket.route);

  bool _presetCurrent(_PresetOperation operation) {
    final preset = operation.preset;
    if (preset == null) return true;
    final current = ref.read(tavernPresetsProvider).value?.where((item) => item.id == preset.id).firstOrNull;
    return identical(current, preset);
  }

  _PresetOperation? _begin(_PresetsTicket ticket, String kind, [TavernPresetSummary? preset]) {
    if (_busy || !_rowOwns(ticket)) return null;
    final operation = (serial: ++_operationSerial, kind: kind, ticket: ticket, preset: preset);
    setState(() {
      _operation = operation;
      _writeBusy = true;
      _error = null;
    });
    return operation;
  }

  void _finish(_PresetOperation operation) {
    if (!mounted || !identical(_operation, operation)) return;
    setState(() {
      _operation = null;
      _writeBusy = false;
    });
  }

  void _fail(_PresetOperation operation, String title, String detail) {
    if (!_operationOwns(operation)) return;
    setState(() => _error = (title: title, detail: detail));
  }

  Future<void> _refresh(_PresetsTicket ticket) {
    if (!_baseOwns(ticket)) return Future<void>.value();
    ref.invalidate(tavernPresetsProvider);
    return Future<void>.value();
  }

  Future<void> _setDefault(_PresetsTicket ticket, String? id) async {
    final target = id == null
        ? null
        : ref.read(tavernPresetsProvider).value?.where((preset) => preset.id == id).firstOrNull;
    final operation = _begin(ticket, 'default', target);
    if (operation == null) return;
    final before = operation.ticket.value;
    try {
      await operation.ticket.route.tavern.setDefaultPreset(id);
      if (!_operationOwns(operation)) return;
      if (id == null || (ref.read(tavernPresetsProvider).value?.any((preset) => preset.id == id) ?? false)) {
        ref.invalidate(tavernPresetSelectionProvider);
      }
    } on Object catch (error) {
      if (!_operationOwns(operation)) return;
      final current = ref.read(tavernPresetSelectionProvider(null)).value;
      if (current?.defaultPresetId == before?.defaultPresetId &&
          (ref.read(tavernPresetsProvider).value?.any((preset) => preset.id == id) ?? id == null)) {
        _fail(operation, context.l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _import(_PresetsTicket ticket) async {
    final operation = _begin(ticket, 'import');
    if (operation == null) return;
    final l10n = context.l10n;
    final messenger = ScaffoldMessenger.maybeOf(context);
    final tavern = operation.ticket.route.tavern;
    try {
      List<TavernChatFile> picked;
      try {
        picked = await ref.read(tavernChatPickerProvider)();
      } on Object catch (error) {
        if (_operationOwns(operation) && messenger != null && messenger.mounted) {
          messenger.showBriefNotice(l10n.tavernImportChatsFailed('$error'.split('\n').first));
        }
        picked = const [];
      }
      for (final file in picked) {
        if (!_operationOwns(operation)) return;
        String notice;
        try {
          final result = await tavern.importPreset(tavernTextOf(file.bytes), fileName: file.fileName);
          notice = result.issues.isEmpty
              ? l10n.tavernPresetImported(result.preset.name)
              : l10n.tavernPresetImportedWithIssues(result.preset.name, result.issues.length);
        } on FormatException {
          notice = l10n.tavernPresetImportFailed(l10n.tavernPresetNotText);
        } on TavernPresetImportError catch (error) {
          notice = l10n.tavernPresetImportFailed(
            error.issues.map((issue) => '${issue.path} ${issue.message}').join('；'),
          );
        } on Object catch (error) {
          notice = l10n.tavernPresetImportFailed('$error');
        }
        if (_operationOwns(operation) && messenger != null && messenger.mounted) {
          messenger.showBriefNotice(notice);
        }
      }
      if (_operationOwns(operation)) ref.invalidate(tavernPresetSelectionProvider);
    } finally {
      _finish(operation);
    }
  }

  Future<void> _export(_PresetsTicket ticket, TavernPresetSummary preset) async {
    final operation = _begin(ticket, 'export', preset);
    if (operation == null) return;
    try {
      final text = await operation.ticket.route.tavern.exportPreset(preset.id);
      if (!_operationOwns(operation) || !_presetCurrent(operation)) return;
      final sink = ref.read(tavernChatSinkProvider);
      final bytes = Uint8List.fromList(utf8.encode(text));
      await sink([TavernChatFile(fileName: '${preset.name}.json', bytes: bytes)]);
    } on Object catch (error) {
      _fail(operation, context.l10n.commonSaveFailed, '$error'.split('\n').first);
    } finally {
      _finish(operation);
    }
  }

  Future<void> _delete(_PresetsTicket ticket, TavernPresetSummary preset) async {
    final operation = _begin(ticket, 'delete', preset);
    if (operation == null) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    bool accepted = false;
    try {
      final confirmed = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          if (route != null) _track(route);
        },
        builder: (dialog) => AlertDialog(
          title: Text(l10n.tavernPresetDeleteTitle(preset.name)),
          content: Text(l10n.tavernPresetDeleteMessage),
          actions: [
            TextButton(onPressed: () => Navigator.of(dialog).pop(false), child: Text(l10n.commonCancel)),
            TextButton(onPressed: () => Navigator.of(dialog).pop(true), child: Text(l10n.commonDelete)),
          ],
        ),
      );
      accepted = confirmed == true;
    } finally {
      if (dialogRoute != null) _untrack(dialogRoute!);
      _endOverlay(overlay);
    }
    if (!accepted || !_operationOwns(operation) || !_presetCurrent(operation)) {
      _finish(operation);
      return;
    }
    try {
      Feel.thud();
      await operation.ticket.route.tavern.deletePreset(preset.id);
      if (_operationOwns(operation)) ref.invalidate(tavernPresetSelectionProvider);
    } on Object catch (error) {
      if (_operationOwns(operation) && _presetCurrent(operation)) {
        _fail(operation, l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _openChild(_PresetsTicket ticket, Route<void> route) async {
    if (!_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    _track(route);
    try {
      await Navigator.of(context).push(route);
    } finally {
      _untrack(route);
      _endOverlay(overlay);
    }
  }

  Future<void> _openActions(_PresetsTicket ticket, TavernPresetSummary preset) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? sheetRoute;
    void Function(_PresetsTicket)? picked;
    BuildContext? sheetContext;
    final rows = [
      PanelAction(
        preset.id == ticket.value?.defaultPresetId ? l10n.tavernPresetUnsetDefault : l10n.tavernPresetSetDefault,
        () {
          picked = (current) =>
              unawaited(_setDefault(current, preset.id == current.value?.defaultPresetId ? null : preset.id));
          Navigator.of(sheetContext!).pop();
        },
        icon: preset.id == ticket.value?.defaultPresetId ? AppIcons.remove : AppIcons.selected,
      ),
      PanelAction(l10n.tavernPresetEdit, () {
        picked = (current) => unawaited(_openChild(current, TavernPresetPage.route(preset.id)));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.edit),
      PanelAction(l10n.tavernReport, () {
        picked = (current) => unawaited(
          _openChild(
            current,
            TavernImportReportPage.route(kind: TavernImportKind.preset, assetId: preset.id, name: preset.name),
          ),
        );
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.info),
      PanelAction(l10n.tavernPresetExport, () {
        picked = (current) => unawaited(_export(current, preset));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.share),
      PanelAction(
        l10n.tavernPresetDelete,
        () {
          picked = (current) => unawaited(_delete(current, preset));
          Navigator.of(sheetContext!).pop();
        },
        icon: AppIcons.delete,
        danger: true,
      ),
    ];
    try {
      await showAppSheet<void>(
        context,
        onRouteChanged: (route, _) {
          sheetRoute = route;
          if (route != null) _track(route);
        },
        builder: (sheet) {
          sheetContext = sheet;
          return NativeActionPanel(
            title: preset.name,
            detail: _summary(context, preset, preset.id == ticket.value?.defaultPresetId),
            groups: [PanelActionGroup(rows)],
            scope: (ticket.route, ticket.revision, preset),
          );
        },
      );
    } finally {
      sheetContext = null;
      if (sheetRoute != null) _untrack(sheetRoute!);
      _endOverlay(overlay);
    }
    final action = picked;
    if (action == null || !_baseOwns(ticket) || !_routeOwnsPreset(ticket, preset)) return;
    action(_ticket());
  }

  bool _routeOwnsPreset(_PresetsTicket ticket, TavernPresetSummary preset) =>
      _route?.isCurrent == true &&
      identical(ticket.presets, ref.read(tavernPresetsProvider)) &&
      identical(ref.read(tavernPresetsProvider).value?.where((item) => item.id == preset.id).firstOrNull, preset);

  String _summary(BuildContext context, TavernPresetSummary preset, bool isDefault) => [
    shortTime(preset.updatedAt),
    if (preset.hasEnvelope) context.l10n.tavernPresetEnvelope,
    if (isDefault) context.l10n.tavernPresetDefault,
  ].join(' · ');

  static bool _sameSummary(TavernPresetSummary a, TavernPresetSummary b) =>
      a.id == b.id &&
      a.name == b.name &&
      a.createdAt == b.createdAt &&
      a.updatedAt == b.updatedAt &&
      a.hasEnvelope == b.hasEnvelope;

  static bool _selectionReceipt(_PresetOperation operation, TavernPresetSelection? after) {
    final before = operation.ticket.value;
    return switch (operation.kind) {
      'default' => after != null && after.defaultPresetId == operation.preset?.id,
      // The selection provider watches the preset stream. An import reloads it
      // even though the chosen default itself has not changed.
      'import' => before == null || _sameSelection(after, before),
      // Deleting the selected preset legitimately clears every reference to it.
      'delete' =>
        after != null &&
            (_sameSelection(after, before) ||
                (_references(before, operation.preset?.id) &&
                    after.defaultPresetId != operation.preset?.id &&
                    after.boundPresetId != operation.preset?.id &&
                    after.effectivePresetId != operation.preset?.id &&
                    !after.missingPresetIds.contains(operation.preset?.id))),
      _ => false,
    };
  }

  static bool _sameSelection(TavernPresetSelection? a, TavernPresetSelection? b) {
    if (a == null || b == null) return identical(a, b);
    if (a.source != b.source ||
        a.boundPresetId != b.boundPresetId ||
        a.defaultPresetId != b.defaultPresetId ||
        a.effectivePresetId != b.effectivePresetId ||
        a.missingPresetIds.length != b.missingPresetIds.length) {
      return false;
    }
    for (var i = 0; i < a.missingPresetIds.length; i++) {
      if (a.missingPresetIds[i] != b.missingPresetIds[i]) return false;
    }
    return true;
  }

  static bool _references(TavernPresetSelection? selection, String? id) =>
      id != null &&
      selection != null &&
      (selection.defaultPresetId == id ||
          selection.boundPresetId == id ||
          selection.effectivePresetId == id ||
          selection.missingPresetIds.contains(id));

  static bool _sameSummaries(List<TavernPresetSummary>? after, List<TavernPresetSummary>? before) {
    if (after == null || before == null || after.length != before.length) return false;
    for (var i = 0; i < after.length; i++) {
      if (!_sameSummary(after[i], before[i])) return false;
    }
    return true;
  }

  static bool _keepsSummaries(List<TavernPresetSummary>? after, List<TavernPresetSummary>? before) {
    if (after == null) return false;
    if (before == null) return true;
    for (final preset in before) {
      final current = after.where((item) => item.id == preset.id).firstOrNull;
      if (current == null || !_sameSummary(current, preset)) return false;
    }
    return true;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final presets = ref.watch(tavernPresetsProvider);
    final selection = ref.watch(tavernPresetSelectionProvider(null));
    final ticket = _ticket(presets, selection);
    final editable = _rowOwns(ticket);
    final defaultId = selection.value?.defaultPresetId;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    groups.add(
      data.group('tavern-presets-actions', '', [
        {
          ...data.link(
            'tavern-presets-import',
            l10n.tavernPresetImport,
            editable ? () => unawaited(_import(ticket)) : null,
            detail: _busy ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.add.codePoint,
        },
        if (_busy) data.info('tavern-presets-busy', l10n.commonInProgress, ''),
      ]),
    );

    final list = presets.value;
    if (list == null) {
      final error = presets.hasError ? '${presets.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-presets-state', l10n.tavernPresets, [
          {
            ...data.info(
              'tavern-presets-loading',
              l10n.tavernPresets,
              presets.isLoading ? l10n.commonInProgress : error,
            ),
            if (presets.hasError) 'detailColor': danger,
          },
          data.link('tavern-presets-refresh', l10n.commonRetry, () => _refresh(ticket)),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.tavernPresets,
        data: data,
        groups: groups,
        scope: (ticket, presets, selection, _error, _writeBusy),
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final loadError = presets.hasError ? '${presets.error}'.split('\n').first : null;
    if (loadError != null) {
      groups.add(
        data.group('tavern-presets-load-error', '', [
          {...data.info('tavern-presets-load-error-row', l10n.commonFailedTryAgain, loadError), 'detailColor': danger},
          data.link('tavern-presets-load-refresh', l10n.commonRetry, () => _refresh(ticket)),
        ]),
      );
    }

    if (_error case final error?) {
      groups.add(
        data.group('tavern-presets-error', '', [
          {...data.info('tavern-presets-error-row', error.title, error.detail), 'detailColor': danger},
        ]),
      );
    }

    groups.add(
      data.group('tavern-presets-list', '', [
        {
          ...data.switchRow(
            'tavern-presets-st',
            l10n.tavernPresetStDefault,
            l10n.tavernPresetStDefaultNote,
            defaultId == null,
            editable && defaultId != null
                ? (on) async {
                    if (on) await _setDefault(ticket, null);
                  }
                : null,
          ),
          'icon': AppIcons.article.codePoint,
        },
        if (list.isEmpty)
          data.info('tavern-presets-empty', l10n.tavernPresets, l10n.tavernPresetsEmptyMessage)
        else
          for (final (index, preset) in list.indexed)
            {
              ...data.link(
                'tavern-presets-item-$index',
                preset.name,
                editable ? () => unawaited(_openActions(ticket, preset)) : null,
                detail: _summary(context, preset, preset.id == defaultId),
              ),
              'icon': AppIcons.article.codePoint,
            },
      ]),
    );

    return NativeSettingsPage(
      title: l10n.tavernPresets,
      data: data,
      groups: groups,
      scope: (ticket, presets, selection, _error, _writeBusy),
      targetRow: _error != null
          ? 'tavern-presets-error-row'
          : loadError == null
          ? null
          : 'tavern-presets-load-error-row',
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
