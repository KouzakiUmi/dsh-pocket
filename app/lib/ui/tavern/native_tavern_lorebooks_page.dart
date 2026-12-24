// Android mirror of the standalone lorebook library. Dart keeps imports,
// notices, invalidation, global bindings, child routes, export/delete and every
// stale-callback fence. Kotlin only renders stable settings rows and the
// one-shot action panel; the picker, share sheet, entry page and report keep
// their existing Flutter helpers. A native failure never falls back to the old
// Flutter list.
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
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_chat_files.dart';
import 'tavern_library_book_page.dart';
import 'tavern_lorebooks_page.dart' show tavernLorebooksProvider;
import 'tavern_presets_page.dart' show tavernTextOf;
import 'tavern_report_page.dart';

typedef _LorebooksRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _LorebooksTicket = ({
  _LorebooksRouteTicket route,
  int revision,
  AsyncValue<({List<TavernLorebookSummary> books, List<String> global})> library,
  ({List<TavernLorebookSummary> books, List<String> global})? value,
  int? position,
  TavernLorebookSummary? book,
});

class _LorebooksOperation {
  _LorebooksOperation(this.serial, this.kind, this.ticket, {this.selecting = false});

  final int serial;
  final String kind;
  final _LorebooksTicket ticket;
  bool selecting;

  TavernLorebookSummary? get book => ticket.book;
}

/// The native Android standalone-lorebook library. [TavernLorebooksPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernLorebooksPage extends ConsumerStatefulWidget {
  const NativeTavernLorebooksPage({super.key});

  @override
  ConsumerState<NativeTavernLorebooksPage> createState() => _NativeTavernLorebooksPageState();
}

class _NativeTavernLorebooksPageState extends ConsumerState<NativeTavernLorebooksPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  final _actionOverlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  _LorebooksOperation? _operation;
  var _generation = 0;
  var _revision = 0;
  var _operationSerial = 0;
  var _overlay = 0;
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
    ref.listenManual(tavernLorebooksProvider, _observeLibrary);
  }

  void _observeLibrary(
    AsyncValue<({List<TavernLorebookSummary> books, List<String> global})>? previous,
    AsyncValue<({List<TavernLorebookSummary> books, List<String> global})> next,
  ) {
    if (identical(previous, next)) return;
    final before = previous?.value;
    final after = next.value;
    if (identical(before, after)) return;
    // Both lists are snapshots. A replacement retires old row closures even
    // when an A -> B -> A round trip produces equal values again.
    // A child entry page legitimately refreshes the catalog after an edit.
    // Retire the parent's rows, but close only stale action sheets/dialogs.
    _retire(closeChildren: false);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!identical(_route, route)) {
      _generation++;
      _revision++;
      _operationSerial++;
      _operation = null;
      _writeBusy = false;
      _error = null;
    }
    // Our action sheet/confirmation/child return is reconciled by _endOverlay.
    // The system file picker is the one untracked helper an import must survive;
    // its return retires old rows while keeping that import's lease.
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      final operation = _operation;
      final pickerReturn = operation?.kind == 'import' && operation!.selecting;
      _skipRouteRetire = false;
      if (!ownReturn) {
        if (pickerReturn) {
          _generation++;
          _revision++;
        } else {
          if (operation != null) {
            _operationSerial++;
            _operation = null;
            _writeBusy = false;
            _error = null;
          }
          _generation++;
          _revision++;
        }
      }
    }
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _overlay++;
    _operationSerial++;
    _operation = null;
    super.dispose();
  }

  void _retire({bool closeChildren = true}) {
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
      _operationSerial++;
      _operation = null;
      _writeBusy = false;
      _error = null;
    });
    _closeOverlays(closeChildren: closeChildren);
  }

  void _closeOverlays({bool closeChildren = true}) {
    final route = _route;
    if (route == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {...(closeChildren ? _overlayRoutes : _actionOverlayRoutes)};
    if (remaining.isEmpty) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        if (remaining.remove(candidate)) return false;
        // Never remove a replacement route pushed above an old sheet/child.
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
      if (_overlay == 0 && !_routeCurrent) {
        _skipRouteRetire = true;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted && _route?.isCurrent != true) _skipRouteRetire = false;
        });
      }
    });
  }

  _LorebooksRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _LorebooksTicket _ticket([
    AsyncValue<({List<TavernLorebookSummary> books, List<String> global})>? library,
    int? position,
    TavernLorebookSummary? book,
  ]) {
    final AsyncValue<({List<TavernLorebookSummary> books, List<String> global})> value =
        library ?? ref.read(tavernLorebooksProvider);
    return (
      route: _routeTicket(),
      revision: _revision,
      library: value,
      value: value.value,
      position: position,
      book: book,
    );
  }

  bool _contextOwns(_LorebooksRouteTicket ticket) {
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

  bool _baseOwns(_LorebooksTicket ticket) => _contextOwns(ticket.route) && ticket.route.generation == _generation;

  bool _dataOwns(_LorebooksTicket ticket) {
    final library = ref.read(tavernLorebooksProvider);
    if (!identical(ticket.library, library) ||
        !identical(ticket.value?.books, library.value?.books) ||
        !identical(ticket.value?.global, library.value?.global)) {
      return false;
    }
    final position = ticket.position;
    if (position == null) return true;
    final list = library.value?.books;
    return list != null &&
        position >= 0 &&
        position < list.length &&
        identical(list[position], ticket.book) &&
        ticket.book != null;
  }

  bool _pageOwns(_LorebooksTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      _overlay == 0 &&
      !_busy &&
      _dataOwns(ticket);

  bool _rowOwns(_LorebooksTicket ticket) => _pageOwns(ticket) && ticket.book != null;

  bool _operationOwns(_LorebooksOperation operation) {
    if (!mounted ||
        !_busy ||
        operation.serial != _operationSerial ||
        !identical(_operation, operation) ||
        !_contextOwns(operation.ticket.route)) {
      return false;
    }
    // The untracked system file picker may cover this route until it answers.
    if (operation.selecting) return true;
    if (_route?.isCurrent != true) return false;
    final book = operation.book;
    return book == null || _bookCurrent(book);
  }

  bool _bookCurrent(TavernLorebookSummary book) =>
      identical(ref.read(tavernLorebooksProvider).value?.books.where((item) => item.id == book.id).firstOrNull, book);

  _LorebooksOperation? _begin(_LorebooksTicket ticket, String kind, [TavernLorebookSummary? book]) {
    if (_busy || !(book == null ? _pageOwns(ticket) : _rowOwns(ticket))) return null;
    final operation = _LorebooksOperation(
      ++_operationSerial,
      kind,
      book == null ? ticket : _ticket(ticket.library, ticket.position, book),
    );
    setState(() {
      _operation = operation;
      _writeBusy = true;
      _error = null;
      _revision++;
    });
    return operation;
  }

  void _finish(_LorebooksOperation operation) {
    if (!mounted || !identical(_operation, operation)) return;
    setState(() {
      _operation = null;
      _writeBusy = false;
      _revision++;
    });
  }

  void _fail(_LorebooksOperation operation, String title, String detail) {
    if (!_operationOwns(operation)) return;
    setState(() => _error = (title: title, detail: detail));
  }

  Future<void> _import(_LorebooksTicket ticket) async {
    final operation = _begin(ticket, 'import');
    if (operation == null) return;
    operation.selecting = true;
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
      operation.selecting = false;
      if (picked.isEmpty || !_operationOwns(operation)) return;
      for (final file in picked) {
        if (!_operationOwns(operation)) return;
        try {
          final result = await tavern.importLorebook(tavernTextOf(file.bytes), fileName: file.fileName);
          if (_operationOwns(operation) && messenger != null && messenger.mounted) {
            messenger.showBriefNotice(l10n.tavernLorebookImported(result.book.name, result.book.entryCount));
          }
        } on Object catch (error) {
          if (!_operationOwns(operation)) return;
          if (messenger != null && messenger.mounted) {
            messenger.showBriefNotice(
              l10n.tavernPresetImportFailed(error is FormatException ? l10n.tavernPresetNotText : '$error'),
            );
          }
        }
      }
    } finally {
      // The original page refreshes even after a cancelled or failed picker.
      if (_operationOwns(operation)) ref.invalidate(tavernLorebooksProvider);
      _finish(operation);
    }
  }

  Future<void> _setGlobal(_LorebooksTicket ticket, TavernLorebookSummary book, bool on) async {
    final operation = _begin(ticket, 'global', book);
    if (operation == null) return;
    final global = operation.ticket.value?.global ?? const <String>[];
    final ids = [
      for (final id in global)
        if (id != book.id) id,
      if (on) book.id,
    ];
    try {
      await operation.ticket.route.tavern.bindLorebooks(ids);
      if (_operationOwns(operation)) ref.invalidate(tavernLorebooksProvider);
    } on Object catch (error) {
      if (_operationOwns(operation)) {
        _fail(operation, context.l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _export(_LorebooksTicket ticket, TavernLorebookSummary book) async {
    final operation = _begin(ticket, 'export', book);
    if (operation == null) return;
    try {
      final text = await operation.ticket.route.tavern.exportLorebook(book.id);
      if (!_operationOwns(operation)) return;
      final bytes = Uint8List.fromList(utf8.encode(text));
      await ref.read(tavernChatSinkProvider)([TavernChatFile(fileName: '${book.name}.json', bytes: bytes)]);
    } on Object catch (error) {
      if (_operationOwns(operation)) {
        _fail(operation, context.l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _delete(_LorebooksTicket ticket, TavernLorebookSummary book) async {
    final operation = _begin(ticket, 'delete', book);
    if (operation == null) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    var accepted = false;
    try {
      final confirmed = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          if (route != null) {
            _overlayRoutes.add(route);
            _actionOverlayRoutes.add(route);
          }
        },
        builder: (dialog) => AlertDialog(
          title: Text(l10n.tavernLorebookDeleteTitle(book.name)),
          content: Text(l10n.tavernLorebookDeleteMessage),
          actions: [
            TextButton(onPressed: () => Navigator.of(dialog).pop(false), child: Text(l10n.commonCancel)),
            TextButton(onPressed: () => Navigator.of(dialog).pop(true), child: Text(l10n.commonDelete)),
          ],
        ),
      );
      accepted = confirmed == true;
    } finally {
      if (dialogRoute != null) {
        _overlayRoutes.remove(dialogRoute!);
        _actionOverlayRoutes.remove(dialogRoute!);
      }
      _endOverlay(overlay);
    }
    if (!accepted || !_operationOwns(operation)) {
      _finish(operation);
      return;
    }
    try {
      Feel.thud();
      final tavern = operation.ticket.route.tavern;
      final global = operation.ticket.value?.global ?? const <String>[];
      // Out of every chat first, then gone.
      if (global.contains(book.id)) {
        await tavern.bindLorebooks([
          for (final id in global)
            if (id != book.id) id,
        ]);
        if (!_operationOwns(operation)) return;
      }
      await tavern.deleteLorebook(book.id);
      if (_operationOwns(operation)) ref.invalidate(tavernLorebooksProvider);
    } on Object catch (error) {
      if (_operationOwns(operation)) {
        _fail(operation, l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _openChild(_LorebooksTicket ticket, Route<void> route) async {
    if (!_rowOwns(ticket)) return;
    final navigator = _route?.navigator;
    if (navigator == null) return;
    if (!_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  Future<void> _openActions(_LorebooksTicket ticket, TavernLorebookSummary book) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final global = ticket.value?.global.contains(book.id) ?? false;
    final overlay = _beginOverlay();
    Route<dynamic>? sheetRoute;
    void Function(_LorebooksTicket)? picked;
    BuildContext? sheetContext;
    final rows = [
      PanelAction(l10n.tavernLibraryBookOpen, () {
        picked = (current) => unawaited(_openChild(current, TavernLibraryBookPage.route(book.id)));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.edit),
      PanelAction(global ? l10n.tavernLorebookUnbindGlobal : l10n.tavernLorebookBindGlobal, () {
        picked = (current) => unawaited(_setGlobal(current, book, !global));
        Navigator.of(sheetContext!).pop();
      }, icon: global ? AppIcons.remove : AppIcons.selected),
      PanelAction(l10n.tavernReport, () {
        picked = (current) => unawaited(
          _openChild(
            current,
            TavernImportReportPage.route(kind: TavernImportKind.lorebook, assetId: book.id, name: book.name),
          ),
        );
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.info),
      PanelAction(l10n.tavernLorebookExport, () {
        picked = (current) => unawaited(_export(current, book));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.share),
      PanelAction(
        l10n.tavernLorebookDelete,
        () {
          picked = (current) => unawaited(_delete(current, book));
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
          if (route != null) {
            _overlayRoutes.add(route);
            _actionOverlayRoutes.add(route);
          }
        },
        builder: (sheet) {
          sheetContext = sheet;
          return NativeActionPanel(
            title: book.name,
            detail: _summary(context, book, global),
            groups: [PanelActionGroup(rows)],
            scope: (ticket.route, ticket.revision, book),
          );
        },
      );
    } finally {
      sheetContext = null;
      if (sheetRoute != null) {
        _overlayRoutes.remove(sheetRoute!);
        _actionOverlayRoutes.remove(sheetRoute!);
      }
      _endOverlay(overlay);
    }
    final action = picked;
    if (action == null || !_baseOwns(ticket) || !_routeOwnsBook(ticket, book)) return;
    action(_ticket(ticket.library, ticket.position, book));
  }

  bool _routeOwnsBook(_LorebooksTicket ticket, TavernLorebookSummary book) {
    final library = ref.read(tavernLorebooksProvider);
    final position = ticket.position;
    final list = library.value?.books;
    return _route?.isCurrent == true &&
        identical(ticket.library, library) &&
        identical(ticket.value?.books, list) &&
        position != null &&
        position >= 0 &&
        position < (list?.length ?? 0) &&
        identical(list?[position], book);
  }

  String _summary(BuildContext context, TavernLorebookSummary book, bool global) =>
      [context.l10n.tavernLorebookEntries(book.entryCount), if (global) context.l10n.tavernLorebookGlobal].join(' · ');

  void _refresh(_LorebooksTicket ticket) {
    if (_busy || !_baseOwns(ticket) || ticket.revision != _revision || _route?.isCurrent != true) return;
    ref.invalidate(tavernLorebooksProvider);
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final library = ref.watch(tavernLorebooksProvider);
    final ticket = _ticket(library);
    final list = library.value;
    final editable = _pageOwns(ticket);
    final canRefresh = !_busy && _baseOwns(ticket) && _route?.isCurrent == true;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    groups.add(
      data.group('tavern-lorebooks-actions', '', [
        {
          ...data.link(
            'tavern-lorebooks-import',
            l10n.tavernLorebookImport,
            editable ? () => unawaited(_import(ticket)) : null,
            detail: _busy ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.add.codePoint,
        },
        if (_busy) data.info('tavern-lorebooks-busy', l10n.commonInProgress, ''),
      ]),
    );

    if (list == null) {
      final error = library.hasError ? '${library.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-lorebooks-state', l10n.tavernLorebooks, [
          {
            ...data.info(
              'tavern-lorebooks-loading',
              l10n.tavernLorebooks,
              library.isLoading ? l10n.commonInProgress : error,
            ),
            if (library.hasError) 'detailColor': danger,
          },
          data.link('tavern-lorebooks-refresh', l10n.commonRetry, canRefresh ? () => _refresh(ticket) : null),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.tavernLorebooks,
        data: data,
        groups: groups,
        scope: (ticket, library, _error, _writeBusy),
        onCancel: _cancel,
      );
    }

    final loadError = library.hasError ? '${library.error}'.split('\n').first : null;
    if (loadError != null) {
      groups.add(
        data.group('tavern-lorebooks-load-error', '', [
          {
            ...data.info('tavern-lorebooks-load-error-row', l10n.commonFailedTryAgain, loadError),
            'detailColor': danger,
          },
          data.link('tavern-lorebooks-load-refresh', l10n.commonRetry, canRefresh ? () => _refresh(ticket) : null),
        ]),
      );
    }

    if (_error case final error?) {
      groups.add(
        data.group('tavern-lorebooks-error', '', [
          {...data.info('tavern-lorebooks-error-row', error.title, error.detail), 'detailColor': danger},
        ]),
      );
    }

    groups.add(
      data.group('tavern-lorebooks-list', '', [
        if (list.books.isEmpty)
          {
            ...data.info('tavern-lorebooks-empty', l10n.tavernLorebooksEmpty, l10n.tavernLorebooksEmptyMessage),
            'icon': AppIcons.lorebook.codePoint,
          }
        else
          for (final (index, book) in list.books.indexed)
            () {
              final rowTicket = _ticket(library, index, book);
              return {
                ...data.link(
                  'tavern-lorebooks-book-$index',
                  book.name,
                  editable ? () => unawaited(_openActions(rowTicket, book)) : null,
                  detail: _summary(context, book, list.global.contains(book.id)),
                ),
                'icon': AppIcons.lorebook.codePoint,
              };
            }(),
      ]),
    );

    return NativeSettingsPage(
      title: l10n.tavernLorebooks,
      data: data,
      groups: groups,
      scope: (ticket, library, _error, _writeBusy),
      targetRow: _error != null
          ? 'tavern-lorebooks-error-row'
          : loadError == null
          ? null
          : 'tavern-lorebooks-load-error-row',
      onCancel: _cancel,
    );
  }
}
