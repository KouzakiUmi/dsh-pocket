// Android mirror of 酒馆 › 草稿. Dart keeps the complete authoring state
// machine: draft/run reads, selection dependencies, validation, apply/save-as,
// rebase, history/prompt/trial navigation, notices and every stale callback
// fence. Kotlin only renders stable positional settings rows. Change details,
// AI transcripts and the prompt/trial/export screens remain Flutter; a native
// failure never falls back to the old Flutter draft page.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_authoring.dart';
import '../../tavern/tavern_provider.dart';
import '../../tavern/tavern_tool_turns.dart' show tavernNewId;
import '../../tavern/tavern_usage_summary.dart';
import '../bots/bot_format.dart' show shortTime;
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/discard_guard.dart';
import '../common/sheet_title_bar.dart';
import '../settings/native_settings_page.dart';
import '../settings/settings_widgets.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_character_page.dart';
import 'tavern_draft_history_page.dart';
import 'tavern_draft_prompt_page.dart';
import 'tavern_draft_trial_page.dart';
import 'tavern_pack_export_page.dart';

typedef _DraftRouteTicket = ({
  int generation,
  String draftId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _DraftTicket = ({
  _DraftRouteTicket route,
  int revision,
  int overlay,
  bool busy,
  TavernAuthoringDraft? draft,
  String raw,
  String signature,
});

class _DraftOperation {
  _DraftOperation(this.ticket, this.serial, this.kind);

  final _DraftTicket ticket;
  final int serial;
  final String kind;
}

/// The native Android draft editor. [TavernDraftPage] dispatches here directly
/// and deliberately has no Flutter-page fallback.
class NativeTavernDraftPage extends ConsumerStatefulWidget {
  const NativeTavernDraftPage({super.key, required this.draftId});

  final String draftId;

  @override
  ConsumerState<NativeTavernDraftPage> createState() => _NativeTavernDraftPageState();
}

class _NativeTavernDraftPageState extends ConsumerState<NativeTavernDraftPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  final _input = TextEditingController();

  TavernAuthoringDraft? _draft;
  String _raw = '';
  List<TavernAuthoringRunSummary> _runs = const [];
  var _loading = true;
  Object? _loadError;

  /// The ticked changes. New ones arrive ticked.
  final _selected = <String>{};
  Set<String> _known = {};
  String _cleanSelection = '';

  /// The static check of the ticked changes, for the revision it was run on.
  TavernAuthoringPreview? _check;

  /// An apply or save-as under way, by resource: its operation id, kept until
  /// the engine answers so that trying again sends the very same one.
  final _operations = <String, String>{};
  final _outcomes = <String, String>{};
  final _behind = <String>{};
  final _applied = <String>{};

  _DraftOperation? _operation;
  var _busy = false;

  // The AI run on screen. Leaving does not stop it; a later visit follows it.
  TavernAuthoringRun? _run;
  StreamSubscription<TavernAuthoringRunEvent>? _events;
  String _asked = '';
  String _answer = '';
  TavernAuthoringRunStatus? _status;
  String? _runError;
  TavernUsageSummary? _usage;

  Route<dynamic>? _route;
  var _generation = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlay = 0;
  var _overlayOpen = false;
  var _overlayCovered = false;
  var _loadSerial = 0;
  var _checkSerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
  }

  @override
  void didUpdateWidget(NativeTavernDraftPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.draftId != widget.draftId) _retire();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!current && !_overlayRoutes.any((candidate) => candidate.isCurrent)) _overlayCovered = true;
    if (!identical(_route, route)) {
      _resetOwnership(closeOverlays: true, replaceRoute: route);
      unawaited(_load(attach: _loadSerial <= 1, notify: false));
    } else if (_loadSerial == 0) {
      unawaited(_load(attach: true, notify: false));
    }
    // Every covered route returning retires closures captured before it. Owned
    // sheets/children consume an overlay token and are refreshed explicitly.
    if (!_routeCurrent && current && (_overlay == 0 || _overlayCovered)) {
      final ownReturn = !_overlayCovered && _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) {
        _resetOwnership(closeOverlays: true);
        unawaited(_load(notify: false));
      }
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _serial++;
    _loadSerial++;
    _checkSerial++;
    _overlay++;
    _overlayOpen = false;
    _overlayCovered = false;
    _operation = null;
    _busy = false;
    unawaited(_events?.cancel());
    _events = null;
    _input.dispose();
    super.dispose();
  }

  void _resetOwnership({bool closeOverlays = false, bool replaceRoute = false, Route<dynamic>? route}) {
    final retiringRoute = _route;
    _generation++;
    _revision++;
    _serial++;
    _loadSerial++;
    _checkSerial++;
    _overlay++;
    _overlayOpen = false;
    _skipRouteRetire = false;
    _operation = null;
    _busy = false;
    _draft = null;
    _raw = '';
    _runs = const [];
    _loading = true;
    _loadError = null;
    _selected.clear();
    _known = {};
    _cleanSelection = '';
    _check = null;
    _operations.clear();
    _outcomes.clear();
    _behind.clear();
    _applied.clear();
    unawaited(_events?.cancel());
    _events = null;
    _run = null;
    _asked = '';
    _answer = '';
    _status = null;
    _runError = null;
    _usage = null;
    _input.clear();
    if (replaceRoute) _route = route;
    if (closeOverlays) _closeOverlays(retiringRoute);
  }

  void _retire() {
    if (!mounted) return;
    setState(() => _resetOwnership(closeOverlays: true));
    unawaited(_load(notify: false));
  }

  void _closeOverlays([Route<dynamic>? owner]) {
    final route = owner ?? _route;
    if (route == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        // Pop only this page's retired sheets/children. A replacement route
        // above them is not ours to remove.
        return !remaining.remove(candidate);
      });
    });
  }

  _DraftRouteTicket _routeTicket() => (
    generation: _generation,
    draftId: widget.draftId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  bool _contextOwns(_DraftRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.draftId == widget.draftId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  String _rawSignature(TavernAuthoringDraft? draft) => jsonEncode({
    if (draft != null) ...{
      'id': draft.id,
      'revision': draft.draftRevision,
      'createdAt': draft.createdAt.toUtc().toIso8601String(),
      'updatedAt': draft.updatedAt.toUtc().toIso8601String(),
      'sources': [
        for (final source in draft.sources)
          {
            'kind': source.target.kind.name,
            'target': source.target.id,
            'origin': source.origin.name,
            'format': source.sourceFormat,
            'base': source.base,
            'mediaRefs': source.mediaRefs,
            'authority': source.authorityRevision == null
                ? null
                : {'domain': source.authorityRevision!.domainId, 'revision': source.authorityRevision!.revision},
            'applySupported': source.applySupported,
          },
      ],
      'changes': [
        for (final change in draft.changes)
          {
            'id': change.id,
            'resource': change.physicalResourceId,
            'path': change.path,
            'operation': change.operation.name,
            'value': change.value,
            'dependsOn': change.dependsOn,
          },
      ],
    },
  });

  String _selectionSignature() {
    final draft = _draft;
    if (draft == null) return '';
    return jsonEncode([
      for (final change in draft.changes)
        if (_selected.contains(change.id)) change.id,
    ]);
  }

  String _signature() => jsonEncode([_selectionSignature(), _input.text]);

  _DraftTicket _ticket() => (
    route: _routeTicket(),
    revision: _revision,
    overlay: _overlay,
    busy: _busy,
    draft: _draft,
    raw: _raw,
    signature: _signature(),
  );

  bool _baseOwns(_DraftTicket ticket) =>
      _contextOwns(ticket.route) &&
      ticket.route.generation == _generation &&
      ticket.route.draftId == widget.draftId &&
      ticket.draft?.id == widget.draftId &&
      identical(ticket.draft, _draft) &&
      ticket.raw == _raw;

  bool _dataOwns(_DraftTicket ticket) =>
      _baseOwns(ticket) &&
      ticket.signature == _signature() &&
      ticket.busy == _busy;

  bool _rowOwns(_DraftTicket ticket) =>
      _dataOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      !_overlayOpen &&
      !_busy;

  /// A returning sheet consumed its overlay token and revision. Its caller also
  /// compares that token before accepting the result.
  bool _resultOwns(_DraftTicket ticket) => _dataOwns(ticket);

  bool _operationOwns(_DraftOperation operation) {
    final ticket = operation.ticket;
    return mounted &&
        _busy &&
        operation.serial == _serial &&
        identical(_operation, operation) &&
        _dataOwns(ticket) &&
        ticket.busy &&
        _route?.isCurrent == true &&
        ticket.revision == _revision &&
        ticket.overlay == _overlay &&
        !_overlayOpen;
  }

  bool _loadOwns(int serial, _DraftRouteTicket ticket) =>
      mounted && serial == _loadSerial && _contextOwns(ticket);

  Future<void> _load({bool attach = false, bool notify = true}) async {
    final ticket = _routeTicket();
    final serial = ++_loadSerial;
    _loading = true;
    _loadError = null;
    _revision++;
    if (notify && mounted) setState(() {});
    try {
      // Keep the original order: the draft first, then its recent runs.
      final draft = await ticket.tavern.readAuthoringDraft(ticket.draftId);
      final runs = await ticket.tavern.listAuthoringRuns(draftId: ticket.draftId, limit: 20);
      if (!_loadOwns(serial, ticket)) return;
      final raw = _rawSignature(draft);
      final changed = !identical(_draft, draft) || _raw != raw;
      setState(() {
        _draft = draft;
        _raw = raw;
        _runs = runs;
        _loading = false;
        _loadError = null;
        if (changed) {
          // Any replacement retires old positional closures, including A-B-A.
          _generation++;
          if (draft != null) {
            final ids = {for (final change in draft.changes) change.id};
            _selected
              ..retainAll(ids)
              ..addAll(ids.difference(_known));
            _known = ids;
          }
          _check = null;
        }
        _cleanSelection = _selectionSignature();
        _revision++;
      });
      if (draft != null) unawaited(_recheck());
      if (attach && _run == null) {
        if (runs.where((run) => run.status == TavernAuthoringRunStatus.running).firstOrNull case final running?) {
          final snapshot = await ticket.tavern.readAuthoringRun(running.runId);
          if (!mounted || serial != _loadSerial) return;
          if (snapshot != null) _follow(ticket.tavern.startAuthoringRun(snapshot.request), snapshot.request.instruction);
        }
      }
    } on Object catch (error) {
      if (!_loadOwns(serial, ticket)) return;
      setState(() {
        _loading = false;
        _loadError = error;
        _revision++;
      });
    }
  }

  Future<void> _recheck() async {
    final draft = _draft;
    final route = _routeTicket();
    final raw = _raw;
    final serial = ++_checkSerial;
    final selected = _selectionSignature();
    if (draft == null || _selected.isEmpty) {
      if (mounted && serial == _checkSerial && _contextOwns(route)) setState(() => _check = null);
      return;
    }
    final ticked = [for (final change in draft.changes) if (_selected.contains(change.id)) change.id];
    try {
      final check = await route.tavern.previewAuthoringDraft(
        draft.id,
        draftRevision: draft.draftRevision,
        changeIds: ticked,
      );
      if (mounted &&
          serial == _checkSerial &&
          _contextOwns(route) &&
          identical(_draft, draft) &&
          _raw == raw &&
          _selectionSignature() == selected) {
        setState(() => _check = check);
      }
    } on TavernAuthoringException {
      // A newer revision is on its way; it is checked when it arrives.
      if (mounted && serial == _checkSerial && _contextOwns(route) && identical(_draft, draft) && _raw == raw) {
        setState(() => _check = null);
      }
    }
  }

  void _toggle(_DraftTicket ticket, String changeId, bool on) {
    if (!_rowOwns(ticket)) return;
    final draft = _draft;
    final change = draft?.changes.where((change) => change.id == changeId).firstOrNull;
    if (draft == null || change == null || _applied.contains(changeId)) return;
    setState(() {
      if (on) {
        _selected.addAll(tavernDraftWithDependencies([changeId], draft.changes));
      } else {
        _selected.removeAll(tavernDraftWithDependents([changeId], draft.changes));
      }
      _revision++;
    });
    unawaited(_recheck());
  }

  void _setInput(_DraftTicket ticket, String value) {
    if (!_rowOwns(ticket) || _run != null) return;
    setState(() {
      _input.value = TextEditingValue(text: value, selection: TextSelection.collapsed(offset: value.length));
      _revision++;
    });
  }

  int _beginOverlay() {
    _skipRouteRetire = false;
    setState(() {
      _overlayOpen = true;
      _overlayCovered = false;
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || !_overlayOpen || overlay != _overlay) return;
    setState(() {
      _overlayOpen = false;
      _revision++;
      if (!_routeCurrent && _route?.isCurrent == true) _skipRouteRetire = true;
    });
  }

  _DraftOperation? _begin(_DraftTicket ticket, String kind, {bool result = false}) {
    if (_busy || !(result ? _resultOwns(ticket) : _rowOwns(ticket)) || _route?.isCurrent != true) return null;
    setState(() {
      _busy = true;
      _revision++;
    });
    final operation = _DraftOperation(_ticket(), ++_serial, kind);
    _operation = operation;
    return operation;
  }

  void _finish(_DraftOperation operation) {
    if (!mounted || !identical(_operation, operation)) return;
    setState(() {
      _operation = null;
      _busy = false;
      _serial++;
      _revision++;
    });
  }

  List<String> _ticked => [
    for (final change in _draft?.changes ?? const <TavernAuthoringChange>[])
      if (_selected.contains(change.id)) change.id,
  ];

  List<String> _picked(TavernAuthoringSource source) => [
    for (final change in _draft?.changes ?? const <TavernAuthoringChange>[])
      if (change.physicalResourceId == source.physicalResourceId &&
          _selected.contains(change.id) &&
          !_applied.contains(change.id))
        change.id,
  ];

  Future<void> _apply(_DraftTicket ticket, TavernAuthoringSource source) async {
    final draft = ticket.draft;
    final id = source.physicalResourceId;
    if (draft == null || source.authorityRevision == null) return;
    final operation = _begin(ticket, 'apply');
    if (operation == null) return;
    final l10n = context.l10n;
    final name = tavernDraftSourceName(l10n, source);
    final picked = _picked(source);
    final operationId = _operations[id] ??= tavernNewId();
    var reload = false;
    try {
      final receipt = await operation.ticket.route.tavern.applyAuthoringChanges(
        draft.id,
        draftRevision: draft.draftRevision,
        physicalResourceId: id,
        changeIds: picked,
        expectedAuthorityRevision: source.authorityRevision!,
        operationId: operationId,
      );
      if (!_operationOwns(operation)) return;
      _operations.remove(id);
      _outcomes[id] = _receiptText(l10n, receipt, name);
      // Its base is the old one now: more changes to it go in after 按现在的继续.
      if (receipt.committed ?? true) _behind.add(id);
      if (receipt.committed == true) {
        _applied.addAll(picked);
        ref.invalidate(tavernCharacterDetailProvider);
      }
    } on TavernAuthoringException catch (error) {
      if (!_operationOwns(operation)) return;
      _operations.remove(id);
      reload = _failed(l10n, error, source, name);
    } on Object catch (error) {
      if (!_operationOwns(operation)) return;
      // Not answered: the same operation goes again on the next tap.
      _outcomes[id] = l10n.tavernDraftApplyUnknown('$error'.split('\n').first);
    } finally {
      _finish(operation);
    }
    if (reload && mounted) await _load();
  }

  Future<void> _saveAsNew(_DraftTicket ticket, TavernAuthoringSource source) async {
    final draft = ticket.draft;
    final id = source.physicalResourceId;
    if (draft == null) return;
    final key = 'new:$id';
    final operation = _begin(ticket, 'save-as');
    if (operation == null) return;
    final l10n = context.l10n;
    final operationId = _operations[key] ??= tavernNewId();
    TavernAuthoringTarget? opened;
    var reload = false;
    try {
      final receipt = await operation.ticket.route.tavern.saveAuthoringAsNew(
        draft.id,
        draftRevision: draft.draftRevision,
        physicalResourceId: id,
        changeIds: _picked(source),
        operationId: operationId,
        media: source.origin == TavernAuthoringSourceOrigin.seed
            ? TavernAuthoringMediaSelection.seedCaptured
            : TavernAuthoringMediaSelection.currentSource,
      );
      if (!_operationOwns(operation)) return;
      _operations.remove(key);
      final target = receipt.newTarget;
      _outcomes[id] = receipt.committed == true
          ? l10n.tavernDraftSavedNew
          : _receiptText(l10n, receipt.outcome, tavernDraftSourceName(l10n, source));
      if (receipt.committed == true && target != null) {
        if (target.kind == TavernAuthoringTargetKind.character) {
          opened = target;
        } else {
          showBriefNotice(context, l10n.tavernDraftSavedNew);
        }
      }
    } on TavernAuthoringException catch (error) {
      if (!_operationOwns(operation)) return;
      _operations.remove(key);
      reload = _failed(l10n, error, source, tavernDraftSourceName(l10n, source));
    } on Object catch (error) {
      if (!_operationOwns(operation)) return;
      _outcomes[id] = l10n.tavernDraftApplyUnknown('$error'.split('\n').first);
    } finally {
      if (opened == null) _finish(operation);
    }
    if (opened == null) {
      if (reload && mounted) await _load();
      return;
    }
    final route = TavernCharacterPage.route(opened.id);
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await operation.ticket.route.route!.navigator!.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
      _finish(operation);
    }
    final owner = operation.ticket.route;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && _contextOwns(owner)) unawaited(_load());
    });
  }

  bool _failed(L10n l10n, TavernAuthoringException error, TavernAuthoringSource source, String name) {
    final id = source.physicalResourceId;
    switch (error.code) {
      case 'authority_conflict' || 'capture_conflict':
        _behind.add(id);
        _outcomes[id] = l10n.tavernDraftBehind(name);
      case 'revision_conflict':
        _outcomes[id] = l10n.tavernDraftChangedMeanwhile;
        return true;
      case 'pending_operation' || 'pending_confirmation':
        _outcomes[id] = l10n.tavernDraftPending;
      default:
        _outcomes[id] = error.receipt == null ? error.message : _receiptText(l10n, error.receipt!, name);
    }
    return false;
  }

  String _receiptText(L10n l10n, TavernAuthoringReceipt receipt, String name) => switch (receipt.state) {
    TavernAuthoringOperationState.adopted || TavernAuthoringOperationState.published => l10n.tavernDraftApplied(name),
    TavernAuthoringOperationState.noChange => l10n.tavernDraftNoChange,
    TavernAuthoringOperationState.notAdopted => l10n.tavernDraftNotApplied(receipt.issue?.message ?? ''),
    TavernAuthoringOperationState.prepared || TavernAuthoringOperationState.unconfirmed => l10n.tavernDraftUnconfirmed,
  };

  /// Takes the real one as the new base for every resource, keeping the changes
  /// not yet applied; the player looks them over again.
  Future<void> _catchUp(_DraftTicket ticket) async {
    final draft = ticket.draft;
    if (draft == null) return;
    final operation = _begin(ticket, 'catch-up');
    if (operation == null) return;
    try {
      await operation.ticket.route.tavern.rebaseAuthoringDraft(
        draft.id,
        draftRevision: draft.draftRevision,
        changes: [
          for (final change in draft.changes)
            if (!_applied.contains(change.id)) change,
        ],
      );
      if (!_operationOwns(operation)) return;
      _behind.clear();
      _applied.clear();
      _outcomes.clear();
    } on TavernAuthoringException catch (error) {
      if (_operationOwns(operation)) showBriefNotice(context, error.message);
    } finally {
      _finish(operation);
    }
    if (mounted) await _load();
  }

  Future<void> _removeChange(_DraftTicket ticket, String changeId) async {
    if (!_resultOwns(ticket) || _route?.isCurrent != true) return;
    final draft = ticket.draft;
    final change = draft?.changes.where((change) => change.id == changeId).firstOrNull;
    if (draft == null || change == null) return;
    final operation = _begin(ticket, 'remove', result: true);
    if (operation == null) return;
    final gone = tavernDraftWithDependents([changeId], draft.changes);
    try {
      await operation.ticket.route.tavern.editAuthoringDraft(
        draft.id,
        draftRevision: draft.draftRevision,
        changes: [
          for (final current in draft.changes)
            if (!gone.contains(current.id)) current,
        ],
      );
    } on TavernAuthoringException catch (error) {
      if (_operationOwns(operation)) {
        showBriefNotice(context, error.code == 'revision_conflict' ? context.l10n.tavernDraftChangedMeanwhile : error.message);
      }
    } finally {
      _finish(operation);
    }
    if (mounted) await _load();
  }

  Future<void> _delete(_DraftTicket ticket) async {
    if (!_rowOwns(ticket) || _run != null) return;
    final draft = ticket.draft;
    if (draft == null) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    bool? accepted;
    try {
      accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          _overlayRoutes.add(route);
        },
        builder: (dialog) => AlertDialog(
          title: Text(l10n.tavernDraftDeleteTitle),
          content: Text(l10n.tavernDraftDeleteBody),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(
              key: const ValueKey('tavern-draft-delete-confirm'),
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
    } finally {
      if (dialogRoute != null) _overlayRoutes.remove(dialogRoute!);
      _endOverlay(overlay);
    }
    if (accepted != true || !mounted || overlay != _overlay || !_resultOwns(ticket)) return;
    // The dialog's pop future can resume just before the route becomes current.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && overlay == _overlay && _route?.isCurrent == true && _resultOwns(ticket)) {
        unawaited(_deleteConfirmed(ticket));
      }
    });
  }

  Future<void> _deleteConfirmed(_DraftTicket ticket) async {
    final draft = ticket.draft;
    if (draft == null || !_resultOwns(ticket) || _route?.isCurrent != true) return;
    final l10n = context.l10n;
    Feel.thud();
    final operation = _begin(ticket, 'delete', result: true);
    if (operation == null) return;
    try {
      await operation.ticket.route.tavern.deleteAuthoringDraft(draft.id, draftRevision: draft.draftRevision);
      if (!_operationOwns(operation)) return;
      ref.invalidate(tavernDraftsProvider);
      final route = _route;
      _finish(operation);
      if (mounted && route?.isActive == true && route?.isCurrent == true) Navigator.of(context).pop();
    } on TavernAuthoringException catch (error) {
      if (_operationOwns(operation)) {
        showBriefNotice(context, error.code == 'revision_conflict' ? l10n.tavernDraftChangedMeanwhile : error.message);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _showChange(_DraftTicket ticket, TavernAuthoringSource source, String changeId) async {
    if (!_rowOwns(ticket)) return;
    final draft = ticket.draft;
    final change = draft?.changes.where((change) => change.id == changeId).firstOrNull;
    if (draft == null || change == null) return;
    final l10n = context.l10n;
    final place = tavernDraftPlace(l10n, change.path);
    final (had, before) = tavernDraftValueAt(source.base, change.path);
    final overlay = _beginOverlay();
    Route<dynamic>? sheetRoute;
    bool? remove;
    try {
      remove = await showAppSheet<bool>(
        context,
        isScrollControlled: true,
        onRouteChanged: (route, _) {
          sheetRoute = route;
          _overlayRoutes.add(route);
        },
        builder: (sheet) {
          final theme = Theme.of(sheet);
          final dsh = DshColors.of(sheet);
          Widget block(String label, String? text) => Padding(
            padding: const EdgeInsets.only(bottom: 16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(label, style: theme.textTheme.labelMedium?.copyWith(color: dsh.textTertiary)),
                const SizedBox(height: 6),
                SelectableText(
                  text ?? l10n.tavernDraftAbsent,
                  style: theme.textTheme.bodyMedium?.copyWith(
                    height: 1.55,
                    color: text == null ? dsh.textTertiary : null,
                  ),
                ),
              ],
            ),
          );
          return SafeArea(
            top: false,
            child: ConstrainedBox(
              constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(sheet).height * 0.8),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  SheetTitleBar(place),
                  Flexible(
                    child: SingleChildScrollView(
                      padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 12, 0, SheetTitleBar.inset + 12, 8),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          block(l10n.tavernDraftBefore, had ? tavernDraftValueText(before) : null),
                          block(
                            l10n.tavernDraftAfter,
                            change.operation == TavernAuthoringChangeKind.remove
                                ? null
                                : tavernDraftValueText(change.value),
                          ),
                          if (change.dependsOn.isNotEmpty)
                            Text(
                              l10n.tavernDraftDependsOn(change.dependsOn.length),
                              style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
                            ),
                        ],
                      ),
                    ),
                  ),
                  SheetGroup(
                    margin: const EdgeInsets.fromLTRB(16, 8, 16, 12),
                    children: [
                      SettingsTile(
                        key: const ValueKey('tavern-draft-change-remove'),
                        icon: AppIcons.delete,
                        danger: true,
                        tinted: false,
                        chevron: false,
                        title: l10n.tavernDraftRemoveChange,
                        onTap: () => Navigator.of(sheet).pop(true),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          );
        },
      );
    } finally {
      if (sheetRoute != null) _overlayRoutes.remove(sheetRoute!);
      _endOverlay(overlay);
    }
    if (remove != true || !mounted || overlay != _overlay || _route?.isCurrent != true || !_resultOwns(ticket)) {
      return;
    }
    // The sheet's pop future can resume just before the route becomes current.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && overlay == _overlay && _route?.isCurrent == true && _resultOwns(ticket)) {
        unawaited(_removeChange(ticket, changeId));
      }
    });
  }

  Future<void> _openChild(_DraftTicket ticket, Route<dynamic> child) async {
    if (!_rowOwns(ticket)) return;
    final owner = ticket.route;
    final navigator = owner.route?.navigator;
    if (navigator == null || !_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    _overlayRoutes.add(child);
    try {
      await navigator.push(child);
    } finally {
      _overlayRoutes.remove(child);
      _endOverlay(overlay);
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || overlay != _overlay || _route?.isCurrent != true || !_contextOwns(owner)) return;
      unawaited(_load());
    });
  }

  Future<void> _showConversation(_DraftTicket ticket) async {
    if (!_rowOwns(ticket) || _status == null) return;
    final l10n = context.l10n;
    final status = _status!;
    final asked = _asked;
    final answer = _answer;
    final runError = _runError;
    final usage = _usage;
    final overlay = _beginOverlay();
    Route<dynamic>? sheetRoute;
    try {
      await showAppSheet<void>(
        context,
        isScrollControlled: true,
        onRouteChanged: (route, _) {
          sheetRoute = route;
          _overlayRoutes.add(route);
        },
        builder: (sheet) {
          final theme = Theme.of(sheet);
          final dsh = DshColors.of(sheet);
          return SafeArea(
            top: false,
            child: ConstrainedBox(
              constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(sheet).height * 0.8),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  SheetTitleBar(l10n.tavernDraftAiTitle),
                  Flexible(
                    child: SingleChildScrollView(
                      padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 12, 0, SheetTitleBar.inset + 12, 16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            asked,
                            style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                          ),
                          const SizedBox(height: 12),
                          SelectableText(answer, style: theme.textTheme.bodyMedium?.copyWith(height: 1.55)),
                          const SizedBox(height: 12),
                          Text(
                            [
                              runError ?? _statusText(l10n, status),
                              if (usage != null) tavernDraftUsageText(l10n, usage),
                            ].join(' · '),
                            style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
            ),
          );
        },
      );
    } finally {
      if (sheetRoute != null) _overlayRoutes.remove(sheetRoute!);
      _endOverlay(overlay);
    }
  }

  Future<void> _openRun(_DraftTicket ticket, String runId) async {
    if (!_rowOwns(ticket)) return;
    final owner = ticket.route;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    TavernAuthoringRunSnapshot? run;
    try {
      run = await owner.tavern.readAuthoringRun(runId);
    } on Object catch (error) {
      if (mounted && overlay == _overlay && _resultOwns(ticket)) {
        showBriefNotice(context, '$error'.split('\n').first);
      }
      _endOverlay(overlay);
      return;
    }
    if (!mounted || overlay != _overlay || _route?.isCurrent != true || !_resultOwns(ticket)) {
      _endOverlay(overlay);
      return;
    }
    final snapshot = run;
    if (snapshot == null) {
      _endOverlay(overlay);
      return;
    }
    Route<dynamic>? sheetRoute;
    try {
      await showAppSheet<void>(
        context,
        isScrollControlled: true,
        onRouteChanged: (route, _) {
          sheetRoute = route;
          _overlayRoutes.add(route);
        },
        builder: (sheet) {
          final theme = Theme.of(sheet);
          final dsh = DshColors.of(sheet);
          return SafeArea(
            top: false,
            child: ConstrainedBox(
              constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(sheet).height * 0.75),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  SheetTitleBar(_statusText(l10n, snapshot.status)),
                  Flexible(
                    child: SingleChildScrollView(
                      padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 12, 0, SheetTitleBar.inset + 12, 16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            snapshot.request.instruction,
                            style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                          ),
                          const SizedBox(height: 12),
                          SelectableText(snapshot.answer, style: theme.textTheme.bodyMedium?.copyWith(height: 1.55)),
                          const SizedBox(height: 12),
                          Text(
                            [
                              l10n.tavernDraftRunReceipts(
                                snapshot.receipts.where((receipt) => receipt.status == TavernAuthoringToolStatus.succeeded).length,
                                snapshot.requests.length,
                              ),
                              if (TavernUsageSummary.fromJson(snapshot.usage) case final usage?)
                                tavernDraftUsageText(l10n, usage),
                            ].join(' · '),
                            style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
                          ),
                          for (final issue in snapshot.issues)
                            Text(issue.message, style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary)),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
            ),
          );
        },
      );
    } finally {
      if (sheetRoute != null) _overlayRoutes.remove(sheetRoute!);
      _endOverlay(overlay);
    }
  }

  // AI ----------------------------------------------------------------------

  void _ask(_DraftTicket ticket) {
    if (!_rowOwns(ticket) || _run != null) return;
    final draft = _draft;
    final text = _input.text.trim();
    if (draft == null || text.isEmpty) return;
    final TavernAuthoringRun run;
    try {
      run = ticket.route.tavern.startAuthoringRun(
        TavernAuthoringRunRequest(
          runId: tavernNewId(),
          draftId: draft.id,
          draftRevision: draft.draftRevision,
          instruction: text,
        ),
      );
    } on TavernAuthoringException catch (error) {
      // Refused before it began: the text stays.
      showBriefNotice(context, error.message);
      return;
    }
    _input.clear();
    _follow(run, text);
  }

  void _follow(TavernAuthoringRun run, String asked) {
    setState(() {
      _run = run;
      _asked = asked;
      _answer = '';
      _status = TavernAuthoringRunStatus.running;
      _runError = null;
      _usage = null;
      _revision++;
    });
    final events = run.events.listen((event) {
      if (!mounted || !identical(_run, run)) return;
      setState(() {
        _status = event.status;
        switch (event.kind) {
          case TavernAuthoringRunEventKind.snapshot:
            _answer = event.snapshot?.answer ?? _answer;
          case TavernAuthoringRunEventKind.text:
            _answer += event.delta ?? '';
          case TavernAuthoringRunEventKind.request || TavernAuthoringRunEventKind.terminal:
            break;
          case TavernAuthoringRunEventKind.receipt:
            unawaited(_load());
          }
        });
    _events = events;
    unawaited(() async {
      try {
        final done = await run.result;
        if (!mounted || !identical(_run, run)) return;
        setState(() {
          _status = done.status;
          _usage = TavernUsageSummary.fromJson(done.usage);
          _answer = done.answer;
        });
      } on Object catch (error) {
        if (mounted && identical(_run, run)) {
          setState(() => _runError = '$error'.split('\n').first);
        }
      }
      await events.cancel();
      if (!mounted || !identical(_run, run) || !identical(_events, events)) return;
      setState(() {
        _events = null;
        _run = null;
      });
      await _load();
    }());
  }

  Future<void> _stopRun(_DraftTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final run = _run;
    if (run == null) return;
    try {
      await run.cancel();
    } on Object catch (error) {
      if (mounted && _rowOwns(ticket)) showBriefNotice(context, '$error'.split('\n').first);
    }
  }

  static String _statusText(L10n l10n, TavernAuthoringRunStatus status) => switch (status) {
    TavernAuthoringRunStatus.running => l10n.tavernDraftAiRunning,
    TavernAuthoringRunStatus.completed => l10n.tavernDraftAiDone,
    TavernAuthoringRunStatus.cancelled => l10n.tavernDraftAiStopped,
    TavernAuthoringRunStatus.conflict => l10n.tavernDraftAiConflict,
    TavernAuthoringRunStatus.budget => l10n.tavernDraftAiBudget,
    TavernAuthoringRunStatus.failed => l10n.tavernDraftAiFailed,
    TavernAuthoringRunStatus.interrupted => l10n.tavernDraftAiInterrupted,
  };

  void _refresh() {
    if (!mounted || _route?.isCurrent != true) return;
    unawaited(_load());
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  bool _dirty() {
    final draft = _draft;
    return draft != null && (_input.text.isNotEmpty || _selectionSignature() != _cleanSelection);
  }

  NativeRow _toggleRow(
    NativeSettingsData data,
    _DraftTicket ticket,
    String id,
    String title,
    String detail,
    bool value,
    bool enabled,
    ValueChanged<bool> changed,
  ) {
    final active = enabled && _rowOwns(ticket);
    return data.switchRow(id, title, detail, value, active ? (next) async => changed(next) : null);
  }

  NativeRow _draftRow(
    NativeSettingsData data,
    _DraftTicket ticket,
    String id,
    String title,
    String value,
    ValueChanged<String> changed, {
    String? hint,
    bool enabled = true,
  }) {
    final editable = enabled && _rowOwns(ticket);
    if (editable) {
      data.actions[id] = (next) {
        if (next is String) changed(next);
      };
    }
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': value,
      'enabled': editable,
      'hint': ?hint,
    };
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final ticket = _ticket();
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final draft = _draft;

    if (_loading) {
      groups.add(
        data.group('tavern-draft-state', '', [data.info('tavern-draft-loading', l10n.commonInProgress, '')]),
      );
    } else if (_loadError case final error?) {
      groups.add(
        data.group('tavern-draft-state', '', [
          {
            ...data.info('tavern-draft-error', l10n.tavernDraft, '$error'),
            'icon': AppIcons.error.codePoint,
            'detailColor': danger,
          },
          data.link('tavern-draft-retry', l10n.commonRetry, _refresh),
        ]),
      );
    } else if (draft == null) {
      groups.add(
        data.group('tavern-draft-state', '', [
          {
            ...data.info('tavern-draft-gone', l10n.tavernDraftGone, ''),
            'icon': AppIcons.article.codePoint,
          },
        ]),
      );
    } else {
      final applicable = [
        for (final source in draft.sources)
          if (source.applySupported && source.origin == TavernAuthoringSourceOrigin.existing) source,
      ];
      for (final (sourceIndex, source) in draft.sources.indexed) {
        final id = source.physicalResourceId;
        final changes = [for (final change in draft.changes) if (change.physicalResourceId == id) change];
        final findings = _check?.issues[id] ?? const <TavernImportFinding>[];
        final picked = _picked(source);
        final seed = source.origin == TavernAuthoringSourceOrigin.seed;
        final canApply = source.applySupported && !seed;
        final outcome = _outcomes[id];
        final rows = <NativeRow>[];
        if (changes.isEmpty) {
          rows.add(data.info('tavern-draft-no-changes-$sourceIndex', l10n.tavernDraftNoChanges, l10n.tavernDraftNoChangesHint));
        }
        for (final (changeIndex, change) in changes.indexed) {
          final applied = _applied.contains(change.id);
          final after = applied
              ? l10n.tavernDraftAppliedChange
              : change.operation == TavernAuthoringChangeKind.remove
              ? l10n.tavernDraftRemoved
              : _preview(tavernDraftValueText(change.value));
          rows.add(
            _toggleRow(
              data,
              ticket,
              'tavern-draft-field-$sourceIndex-$changeIndex',
              tavernDraftPlace(l10n, change.path),
              after,
              _selected.contains(change.id) || applied,
              !applied,
              (on) => _toggle(ticket, change.id, on),
            ),
          );
          rows.add(
            {
              ...data.link(
                'tavern-draft-change-$sourceIndex-$changeIndex',
                tavernDraftPlace(l10n, change.path),
                editable ? () => unawaited(_showChange(ticket, source, change.id)) : null,
                detail: change.dependsOn.isEmpty ? null : l10n.tavernDraftDependsOn(change.dependsOn.length),
              ),
              'icon': AppIcons.edit.codePoint,
            },
          );
        }
        for (final (findingIndex, finding) in findings.indexed) {
          rows.add(
            {
              ...data.info(
                'tavern-draft-finding-$sourceIndex-$findingIndex',
                finding.message,
                tavernDraftPlace(l10n, finding.path),
              ),
              'icon': finding.kind == TavernImportFindingKind.invalid ? AppIcons.error.codePoint : AppIcons.info.codePoint,
              if (finding.kind == TavernImportFindingKind.invalid) 'detailColor': danger,
            },
          );
        }
        if (canApply && _behind.contains(id)) {
          rows.add(
            {
              ...data.link(
                'tavern-draft-catch-up-$sourceIndex',
                l10n.tavernDraftCatchUp,
                editable ? () => unawaited(_catchUp(ticket)) : null,
              ),
              'icon': AppIcons.history.codePoint,
            },
          );
        } else if (canApply) {
          rows.add(
            {
              ...data.link(
                'tavern-draft-save-$sourceIndex',
                l10n.tavernDraftApply(picked.length),
                editable && picked.isNotEmpty ? () => unawaited(_apply(ticket, source)) : null,
              ),
              'icon': AppIcons.done.codePoint,
            },
          );
        }
        if (seed || source.target.kind == TavernAuthoringTargetKind.character || source.target.kind == TavernAuthoringTargetKind.lorebook) {
          rows.add(
            {
              ...data.link(
                'tavern-draft-save-as-$sourceIndex',
                l10n.tavernDraftSaveNew,
                editable ? () => unawaited(_saveAsNew(ticket, source)) : null,
              ),
              'icon': AppIcons.add.codePoint,
            },
          );
        }
        if (source.target.kind == TavernAuthoringTargetKind.character) {
          rows.add(
            {
              ...data.link(
                'tavern-draft-pack-$sourceIndex',
                l10n.tavernPackDraftExport,
                editable
                    ? () => unawaited(_openChild(ticket, TavernPackDraftExportPage.route(draft, id)))
                    : null,
              ),
              'icon': AppIcons.share.codePoint,
            },
          );
        }
        if (outcome != null && (canApply || seed)) {
          rows.add(
            {
              ...data.info('tavern-draft-outcome-$sourceIndex', outcome, ''),
              'icon': AppIcons.info.codePoint,
            },
          );
        }
        if (findings.isEmpty && picked.isNotEmpty) {
          rows.add(data.info('tavern-draft-checked-$sourceIndex', l10n.tavernDraftChecked, ''));
        }
        groups.add(
          data.group(
            'tavern-draft-source-$sourceIndex',
            seed ? l10n.tavernDraftNewSource(tavernDraftSourceName(l10n, source)) : tavernDraftSourceName(l10n, source),
            rows,
            footer: !canApply && !seed ? l10n.tavernDraftCannotApply : null,
          ),
        );
      }

      groups.add(
        data.group('tavern-draft-ai', l10n.tavernDraftAiTitle, [
          _draftRow(
            data,
            ticket,
            'tavern-draft-ask',
            l10n.tavernDraftAskHint,
            _input.text,
            (value) => _setInput(ticket, value),
            hint: l10n.tavernDraftAskHint,
            enabled: _run == null,
          ),
          {
            ...data.link(
              'tavern-draft-send',
              _run == null ? l10n.tavernDraftAiSend : l10n.tavernDraftAiStop,
              editable ? () => unawaited(_run == null ? _ask(ticket) : _stopRun(ticket)) : null,
            ),
            'icon': _run == null ? AppIcons.send.codePoint : AppIcons.stop.codePoint,
          },
          if (_status case final status?) ...[
            {
              ...data.info(
                'tavern-draft-ai-status',
                _runError ?? _statusText(l10n, status),
                [
                  if (_usage case final usage?) tavernDraftUsageText(l10n, usage),
                  if (_answer.isNotEmpty) _preview(_answer),
                ].join(' · '),
              ),
              'icon': _runError == null ? AppIcons.askAi.codePoint : AppIcons.error.codePoint,
              if (_runError != null) 'detailColor': danger,
            },
            data.link('tavern-draft-ai-open', l10n.tavernDraftAiTitle, editable ? () => unawaited(_showConversation(ticket)) : null),
          ],
        ]),
      );

      final earlier = [for (final run in _runs) if (run.runId != _run?.runId) run];
      if (earlier.isNotEmpty) {
        groups.add(
          data.group('tavern-draft-runs', l10n.tavernDraftEarlier, [
            for (final (index, run) in earlier.take(5).indexed)
              {
                ...data.link(
                  'tavern-draft-run-$index',
                  _statusText(l10n, run.status),
                  editable ? () => unawaited(_openRun(ticket, run.runId)) : null,
                  detail: shortTime(run.createdAt.toLocal()),
                ),
                'icon': AppIcons.askAi.codePoint,
              },
          ]),
        );
      }

      groups.add(
        data.group('tavern-draft-actions', '', [
          if (applicable.length == 1)
            {
              ...data.link(
                'tavern-draft-history',
                l10n.tavernDraftHistory,
                editable ? () => unawaited(_openChild(ticket, TavernDraftHistoryPage.route(applicable.single))) : null,
              ),
              'icon': AppIcons.history.codePoint,
            },
          if (draft.sources.any((source) => source.target.kind == TavernAuthoringTargetKind.character)) ...[
            {
              ...data.link(
                'tavern-draft-prompt',
                l10n.tavernDraftPrompt,
                editable
                    ? () => unawaited(_openChild(ticket, TavernDraftPromptPage.route(draft: draft, changeIds: _ticked)))
                    : null,
              ),
              'icon': AppIcons.preview.codePoint,
            },
            {
              ...data.link(
                'tavern-draft-test',
                l10n.tavernDraftTrial,
                editable
                    ? () => unawaited(_openChild(ticket, TavernDraftTrialPage.route(draft: draft, changeIds: _ticked)))
                    : null,
              ),
              'icon': AppIcons.play.codePoint,
            },
          ],
          {
            ...data.link(
              'tavern-draft-delete',
              l10n.tavernDraftDelete,
              editable && _run == null ? () => unawaited(_delete(ticket)) : null,
            ),
            'icon': AppIcons.delete.codePoint,
            'tint': danger,
          },
          data.link('tavern-draft-cancel', l10n.commonCancel, _cancel),
          if (_busy) data.info('tavern-draft-busy', l10n.commonInProgress, ''),
        ]),
      );
    }

    if (_loading || _loadError != null || draft == null) {
      groups.add(data.group('tavern-draft-cancel-group', '', [data.link('tavern-draft-cancel', l10n.commonCancel, _cancel)]));
    }

    return DiscardGuard(
      listenable: _input,
      isDirty: _dirty,
      child: NativeSettingsPage(
        title: draft != null && draft.sources.length == 1
            ? tavernDraftSourceName(l10n, draft.sources.single)
            : l10n.tavernDraft,
        subtitle: l10n.tavernDraftSubtitle,
        data: data,
        groups: groups,
        scope: (
          ticket,
          _loading,
          _loadError,
          _busy,
          _serial,
          _overlay,
          _run?.runId,
          _status,
          _runError,
          _usage,
          _answer,
          _runs,
          _check,
        ),
        onCancel: _cancel,
      ),
    );
  }
}

String _preview(String text) {
  final value = text.replaceAll('\n', ' ').trim();
  if (value.isEmpty) return '';
  final characters = value.characters;
  return characters.length <= 120 ? value : '${characters.take(120)}…';
}
