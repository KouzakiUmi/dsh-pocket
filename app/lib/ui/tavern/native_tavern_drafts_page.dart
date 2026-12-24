// Android mirror of 酒馆 › 草稿. Dart keeps the draft list, character filter,
// target names, file recognition, creation/seed calls, notices, invalidation
// and child routes. Kotlin only renders stable positional settings rows; a
// native failure never falls back to the old Flutter page.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_authoring.dart';
import '../../tavern/tavern_file_kind.dart';
import '../../tavern/tavern_provider.dart';
import '../bots/bot_format.dart' show shortTime;
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_chat_files.dart';
import 'tavern_draft_page.dart';
import 'tavern_lorebooks_page.dart' show tavernLorebooksProvider;

typedef _Lorebooks = ({List<TavernLorebookSummary> books, List<String> global});

typedef _DraftsRouteTicket = ({
  int generation,
  int contextGeneration,
  Route<dynamic>? route,
  String? characterId,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _DraftsTicket = ({
  _DraftsRouteTicket route,
  int revision,
  int overlay,
  bool busy,
  AsyncValue<List<TavernAuthoringDraftSummary>> drafts,
  List<TavernAuthoringDraftSummary>? list,
  AsyncValue<List<TavernCharacter>>? characters,
  List<TavernCharacter>? characterNames,
  AsyncValue<_Lorebooks>? lorebooks,
  _Lorebooks? lorebookNames,
  int? position,
  TavernAuthoringDraftSummary? draft,
});

class _DraftOperation {
  _DraftOperation(this.serial, this.kind, this.ticket, {this.target, this.file}) : selecting = kind == 'from-file';

  final int serial;
  final String kind;
  final _DraftsTicket ticket;
  final TavernAuthoringTarget? target;
  TavernChatFile? file;
  bool selecting;
}

/// The native Android drafts page. [TavernDraftsPage] dispatches here directly
/// and deliberately has no Flutter-page fallback.
class NativeTavernDraftsPage extends ConsumerStatefulWidget {
  const NativeTavernDraftsPage({super.key, this.characterId});

  final String? characterId;

  @override
  ConsumerState<NativeTavernDraftsPage> createState() => _NativeTavernDraftsPageState();
}

class _NativeTavernDraftsPageState extends ConsumerState<NativeTavernDraftsPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  ProviderSubscription<AsyncValue<List<TavernAuthoringDraftSummary>>>? _draftsSubscription;
  Route<dynamic>? _route;
  _DraftOperation? _request;
  var _generation = 0;
  var _contextGeneration = 0;
  var _revision = 0;
  var _serial = 0;
  var _overlay = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;

  bool get _busy => _request != null;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire(closeOverlays: true));
    ref.listenManual(activeConnectionProvider, (_, _) => _retire(closeOverlays: true));
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire(closeOverlays: true));
    ref.listenManual(tavernProvider, (_, _) => _retire(closeOverlays: true));
    _draftsSubscription = ref.listenManual(tavernDraftsProvider, (previous, next) {
      if (previous == null || identical(previous, next)) return;
      _dataChanged();
    });
  }

  void _dataChanged() {
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
      _serial++;
      _request = null;
    });
  }

  @override
  void didUpdateWidget(NativeTavernDraftsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.characterId != widget.characterId) _retire(closeOverlays: true);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!identical(_route, route)) _resetOwnership(closeOverlays: true);
    // The system file picker is the one untracked helper an import survives.
    // Every other covered route returning retires callbacks captured before it.
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      final pickerReturn = _request?.kind == 'from-file' && _request!.selecting;
      _skipRouteRetire = false;
      _generation++;
      _revision++;
      if (!ownReturn && !pickerReturn) _resetOwnership(closeOverlays: true);
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _draftsSubscription?.close();
    _resetOwnership();
    super.dispose();
  }

  void _resetOwnership({bool closeOverlays = false}) {
    _generation++;
    _contextGeneration++;
    _revision++;
    _serial++;
    _request = null;
    if (closeOverlays) _closeOverlays();
  }

  void _retire({bool closeOverlays = false}) {
    if (!mounted) return;
    setState(() => _resetOwnership(closeOverlays: closeOverlays));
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
        // Never remove a replacement route pushed above an old child page.
        return true;
      });
    });
  }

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
      _revision++;
      if (_overlay == 0 && !_routeCurrent && _route?.isCurrent == true) _skipRouteRetire = true;
    });
  }

  _DraftsRouteTicket _routeTicket() => (
    generation: _generation,
    contextGeneration: _contextGeneration,
    route: _route,
    characterId: widget.characterId,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _DraftsTicket _ticket(
    AsyncValue<List<TavernAuthoringDraftSummary>> drafts, {
    AsyncValue<List<TavernCharacter>>? characters,
    AsyncValue<_Lorebooks>? lorebooks,
    int? position,
    TavernAuthoringDraftSummary? draft,
  }) => (
    route: _routeTicket(),
    revision: _revision,
    overlay: _overlay,
    busy: _busy,
    drafts: drafts,
    list: drafts.value,
    characters: characters,
    characterNames: characters?.value,
    lorebooks: lorebooks,
    lorebookNames: lorebooks?.value,
    position: position,
    draft: draft,
  );

  bool _contextOwns(_DraftsRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.contextGeneration == _contextGeneration &&
        ticket.characterId == widget.characterId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _baseOwns(_DraftsTicket ticket) => _contextOwns(ticket.route) && ticket.route.generation == _generation;

  bool _dataOwns(_DraftsTicket ticket) {
    final drafts = ref.read(tavernDraftsProvider);
    if (!identical(ticket.drafts, drafts) || !identical(ticket.list, drafts.value)) return false;
    final position = ticket.position;
    if (position != null) {
      final list = drafts.value;
      if (list == null || position < 0 || position >= list.length || !identical(list[position], ticket.draft)) {
        return false;
      }
      final own = ticket.route.characterId;
      final draft = ticket.draft!;
      if (own != null && !draft.targets.any((t) => t.kind == TavernAuthoringTargetKind.character && t.id == own)) {
        return false;
      }
    }
    if (ticket.characters case final characters?) {
      final current = ref.read(tavernCharactersProvider);
      if (!identical(characters, current) || !identical(ticket.characterNames, current.value)) return false;
    }
    if (ticket.lorebooks case final lorebooks?) {
      final current = ref.read(tavernLorebooksProvider);
      if (!identical(lorebooks, current) || !identical(ticket.lorebookNames, current.value)) return false;
    }
    return true;
  }

  bool _rowOwns(_DraftsTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      !ticket.busy &&
      !_busy &&
      _dataOwns(ticket);

  bool _operationOwns(_DraftOperation operation) {
    if (!mounted ||
        !_busy ||
        operation.serial != _serial ||
        !identical(_request, operation) ||
        !_contextOwns(operation.ticket.route)) {
      return false;
    }
    // The untracked system file picker may cover this route until it answers.
    return operation.selecting || _route?.isCurrent == true;
  }

  _DraftOperation? _begin(_DraftsTicket ticket, String kind, {TavernAuthoringTarget? target, TavernChatFile? file}) {
    if (_busy || !_rowOwns(ticket)) return null;
    final operation = _DraftOperation(++_serial, kind, ticket, target: target, file: file);
    setState(() {
      _request = operation;
      _revision++;
    });
    return operation;
  }

  void _finish(_DraftOperation operation) {
    if (!mounted || !identical(_request, operation)) return;
    setState(() {
      _request = null;
      _serial++;
      _revision++;
    });
  }

  Future<void> _create(_DraftsTicket ticket) async {
    final own = ticket.route.characterId;
    if (own == null) return;
    final target = TavernAuthoringTarget(kind: TavernAuthoringTargetKind.character, id: own);
    final operation = _begin(ticket, 'create', target: target);
    if (operation == null) return;
    try {
      final draft = await operation.ticket.route.tavern.createAuthoringDraft([operation.target!]);
      if (!_operationOwns(operation)) return;
      await _openCreated(operation, draft.id);
    } on TavernAuthoringException catch (e) {
      if (_operationOwns(operation)) showBriefNotice(context, e.message);
    } finally {
      _finish(operation);
    }
  }

  Future<void> _fromFile(_DraftsTicket ticket) async {
    final operation = _begin(ticket, 'from-file');
    if (operation == null) return;
    final l10n = context.l10n;
    try {
      final List<TavernChatFile> picked;
      try {
        picked = await ref.read(tavernChatPickerProvider)();
      } on Object catch (e) {
        if (_operationOwns(operation) && _route?.isCurrent == true) {
          showBriefNotice(context, l10n.tavernImportChatsFailed('$e'.split('\n').first));
        }
        return;
      }
      operation.selecting = false;
      if (picked.isEmpty || !_operationOwns(operation)) return;
      final file = picked.first;
      operation.file = file;
      final kind = switch (tavernFileKindOf(file.fileName, file.bytes)) {
        TavernFileKind.card => TavernAuthoringTargetKind.character,
        TavernFileKind.lorebook => TavernAuthoringTargetKind.lorebook,
        _ => null,
      };
      if (kind == null) {
        showBriefNotice(context, l10n.tavernDraftSeedUnsupported(file.fileName));
        return;
      }
      final draft = await operation.ticket.route.tavern.createAuthoringSeed(
        TavernAuthoringSeedInput(kind: kind, bytes: file.bytes, fileName: file.fileName),
      );
      if (!_operationOwns(operation)) return;
      await _openCreated(operation, draft.id);
    } on TavernAuthoringException catch (e) {
      if (operation.file case final file? when _operationOwns(operation)) {
        showBriefNotice(context, l10n.tavernImportFileFailed(file.fileName, e.message));
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _openCreated(_DraftOperation operation, String draftId) async {
    if (!_operationOwns(operation)) return;
    final navigator = operation.ticket.route.route?.navigator;
    if (navigator == null) return;
    // Recheck after capturing the navigator: a covered or replaced route may
    // not open the newly created draft on the newer page.
    if (!_operationOwns(operation)) return;
    final route = TavernDraftPage.route(draftId);
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _invalidateAfterOpen(operation.ticket.route);
      _endOverlay(overlay);
    }
  }

  Future<void> _open(_DraftsTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final navigator = ticket.route.route?.navigator;
    if (navigator == null || !_rowOwns(ticket)) return;
    final route = TavernDraftPage.route(ticket.draft!.id);
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _invalidateAfterOpen(ticket.route);
      _endOverlay(overlay);
    }
  }

  void _invalidateAfterOpen(_DraftsRouteTicket ticket) {
    // The child may have edited or deleted the draft. Invalidate on the same
    // page/context even when its list changed while the child was open.
    if (!_contextOwns(ticket)) return;
    ref.invalidate(tavernDraftsProvider);
  }

  void _refresh(_DraftsTicket ticket) {
    if (_busy || !_baseOwns(ticket) || _route?.isCurrent != true) return;
    ref.invalidate(tavernDraftsProvider);
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  String _name(L10n l10n, TavernAuthoringTarget target, _DraftsTicket page) {
    switch (target.kind) {
      case TavernAuthoringTargetKind.character:
        for (final c in page.characters?.value ?? const <TavernCharacter>[]) {
          if (c.id == target.id) return c.name;
        }
        return l10n.tavernDraftKindCharacter;
      case TavernAuthoringTargetKind.lorebook:
        for (final b in page.lorebookNames?.books ?? const <TavernLorebookSummary>[]) {
          if (b.id == target.id) return b.name;
        }
        return l10n.tavernLorebook;
      case TavernAuthoringTargetKind.regexLibrary:
        return l10n.tavernRegex;
      case TavernAuthoringTargetKind.preset:
        return l10n.tavernDraftKindPreset;
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final drafts = ref.watch(tavernDraftsProvider);
    final own = widget.characterId;
    final entries = [
      for (final (position, draft) in (drafts.value ?? const <TavernAuthoringDraftSummary>[]).indexed)
        if (own == null || draft.targets.any((t) => t.kind == TavernAuthoringTargetKind.character && t.id == own))
          (position: position, draft: draft),
    ];
    final targets = [for (final entry in entries) ...entry.draft.targets];
    final usesCharacters = targets.any((t) => t.kind == TavernAuthoringTargetKind.character);
    final usesLorebooks = targets.any((t) => t.kind == TavernAuthoringTargetKind.lorebook);
    final characters = usesCharacters ? ref.watch(tavernCharactersProvider) : null;
    final lorebooks = usesLorebooks ? ref.watch(tavernLorebooksProvider) : null;
    if (usesCharacters) ref.listen(tavernCharactersProvider, (_, _) => _dataChanged());
    if (usesLorebooks) ref.listen(tavernLorebooksProvider, (_, _) => _dataChanged());
    final page = _ticket(drafts, characters: characters, lorebooks: lorebooks);
    final editable = _rowOwns(page);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final actionId = own == null ? 'tavern-drafts-from-file' : 'tavern-drafts-new';
    final actionLabel = own == null ? l10n.tavernDraftFromFile : l10n.tavernDraftNew;

    groups.add(
      data.group('tavern-drafts-actions', '', [
        {
          ...data.link(
            actionId,
            actionLabel,
            editable ? () => unawaited(own == null ? _fromFile(page) : _create(page)) : null,
            detail: _busy ? l10n.commonInProgress : null,
          ),
          'icon': own == null ? AppIcons.download.codePoint : AppIcons.add.codePoint,
        },
        if (_busy) data.info('tavern-drafts-busy', l10n.commonInProgress, ''),
      ]),
    );

    if (drafts.isLoading && !drafts.hasValue) {
      groups.add(
        data.group('tavern-drafts-state', '', [data.info('tavern-drafts-loading', l10n.commonInProgress, '')]),
      );
    } else if (entries.isEmpty) {
      final error = drafts.hasError ? '${drafts.error}' : null;
      groups.add(
        data.group('tavern-drafts-state', '', [
          {
            ...data.info(
              'tavern-drafts-empty',
              l10n.tavernDraftsEmpty,
              error ?? (own == null ? l10n.tavernDraftsEmptyAll : l10n.tavernDraftsEmptyOwn),
            ),
            'icon': AppIcons.askAi.codePoint,
            if (error != null) 'detailColor': danger,
          },
          data.link(
            'tavern-drafts-empty-action',
            actionLabel,
            editable ? () => unawaited(own == null ? _fromFile(page) : _create(page)) : null,
          ),
          if (error != null)
            data.link('tavern-drafts-refresh', l10n.commonRetry, editable ? () => _refresh(page) : null),
        ]),
      );
    } else {
      groups.add(
        data.group('tavern-drafts-list', '', [
          for (final (index, entry) in entries.indexed)
            () {
              final ticket = _ticket(
                drafts,
                characters: characters,
                lorebooks: lorebooks,
                position: entry.position,
                draft: entry.draft,
              );
              return {
                ...data.link(
                  'tavern-draft-$index',
                  [for (final target in entry.draft.targets) _name(l10n, target, page)].join('、'),
                  _rowOwns(ticket) ? () => unawaited(_open(ticket)) : null,
                  detail: shortTime(entry.draft.updatedAt.toLocal()),
                ),
                'icon': AppIcons.article.codePoint,
              };
            }(),
        ]),
      );
    }

    return NativeSettingsPage(
      title: l10n.tavernDrafts,
      subtitle: l10n.tavernDraftsSubtitle,
      data: data,
      groups: groups,
      scope: (page, drafts, characters, lorebooks, _busy, _serial, _overlay),
      onCancel: _cancel,
    );
  }
}
