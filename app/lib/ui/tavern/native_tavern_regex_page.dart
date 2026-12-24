// Android mirror of the global regex library. Dart keeps the script list,
// per-file imports and notices, display-rule invalidation, export/delete/toggle
// writes and every stale-callback fence. Kotlin only renders stable settings
// rows and the one-shot action panel; the picker, share sheet, editor, test and
// report keep their existing Flutter helpers. A native failure never falls back
// to the old Flutter list.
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
import 'tavern_presets_page.dart' show tavernTextOf;
import 'tavern_regex_edit_page.dart';
import 'tavern_regex_page.dart' show tavernRegexProvider;
import 'tavern_regex_test_page.dart';
import 'tavern_report_page.dart';

typedef _RegexRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _RegexTicket = ({
  _RegexRouteTicket route,
  int revision,
  AsyncValue<List<TavernRegexScript>> scripts,
  List<TavernRegexScript>? list,
  int? position,
  TavernRegexScript? script,
  String? name,
});

class _RegexOperation {
  _RegexOperation(this.serial, this.kind, this.ticket, {this.selecting = false});

  final int serial;
  final String kind;
  final _RegexTicket ticket;
  bool selecting;

  TavernRegexScript? get script => ticket.script;
}

/// The native Android global regex library. [TavernRegexPage] dispatches here
/// directly and deliberately has no Flutter-page fallback.
class NativeTavernRegexPage extends ConsumerStatefulWidget {
  const NativeTavernRegexPage({super.key});

  @override
  ConsumerState<NativeTavernRegexPage> createState() => _NativeTavernRegexPageState();
}

class _NativeTavernRegexPageState extends ConsumerState<NativeTavernRegexPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  final _actionOverlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  _RegexOperation? _operation;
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
    ref.listenManual(tavernRegexProvider, _observeScripts);
  }

  void _observeScripts(AsyncValue<List<TavernRegexScript>>? previous, AsyncValue<List<TavernRegexScript>> next) {
    if (identical(previous, next)) return;
    final before = previous?.value;
    final after = next.value;
    if (identical(before, after)) return;
    // Every replacement list is a new snapshot, even when it happens to carry
    // equal values: old row closures own the old script objects and must retire.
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
    // Returning from this page's own sheet/editor is reconciled by _endOverlay.
    // The system file picker is the one untracked helper an import must survive;
    // its return retires old row closures but keeps that import's lease.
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
        // Never remove a replacement route pushed above an old sheet/editor.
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

  _RegexRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _RegexTicket _ticket([AsyncValue<List<TavernRegexScript>>? scripts, int? position, TavernRegexScript? script]) {
    final AsyncValue<List<TavernRegexScript>> value = scripts ?? ref.read(tavernRegexProvider);
    final name = script == null
        ? null
        : script.name.isEmpty
        ? context.l10n.tavernRegexUnnamed
        : script.name;
    return (
      route: _routeTicket(),
      revision: _revision,
      scripts: value,
      list: value.value,
      position: position,
      script: script,
      name: name,
    );
  }

  bool _contextOwns(_RegexRouteTicket ticket) {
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

  bool _baseOwns(_RegexTicket ticket) => _contextOwns(ticket.route) && ticket.route.generation == _generation;

  bool _dataOwns(_RegexTicket ticket) {
    final scripts = ref.read(tavernRegexProvider);
    if (!identical(ticket.scripts, scripts) || !identical(ticket.list, scripts.value)) return false;
    final position = ticket.position;
    if (position == null) return true;
    final list = scripts.value;
    return list != null &&
        position >= 0 &&
        position < list.length &&
        identical(list[position], ticket.script) &&
        ticket.script != null;
  }

  bool _pageOwns(_RegexTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      _overlay == 0 &&
      !_busy &&
      _dataOwns(ticket);

  bool _rowOwns(_RegexTicket ticket) => _pageOwns(ticket) && ticket.script != null;

  bool _operationOwns(_RegexOperation operation) {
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
    final script = operation.script;
    return script == null || _scriptCurrent(script);
  }

  bool _scriptCurrent(TavernRegexScript script) {
    final current = ref.read(tavernRegexProvider).value?.where((item) => item.id == script.id).firstOrNull;
    return identical(current, script);
  }

  _RegexOperation? _begin(_RegexTicket ticket, String kind, [TavernRegexScript? script]) {
    if (_busy || !(script == null ? _pageOwns(ticket) : _rowOwns(ticket))) return null;
    final operation = _RegexOperation(
      ++_operationSerial,
      kind,
      script == null ? ticket : _ticket(ticket.scripts, ticket.position, script),
    );
    setState(() {
      _operation = operation;
      _writeBusy = true;
      _error = null;
      _revision++;
    });
    return operation;
  }

  void _finish(_RegexOperation operation) {
    if (!mounted || !identical(_operation, operation)) return;
    setState(() {
      _operation = null;
      _writeBusy = false;
      _revision++;
    });
  }

  void _fail(_RegexOperation operation, String title, String detail) {
    if (!_operationOwns(operation)) return;
    setState(() => _error = (title: title, detail: detail));
  }

  Future<void> _import(_RegexTicket ticket) async {
    final operation = _begin(ticket, 'import');
    if (operation == null) return;
    operation.selecting = true;
    final l10n = context.l10n;
    final messenger = ScaffoldMessenger.maybeOf(context);
    final container = ProviderScope.containerOf(context, listen: false);
    final tavern = operation.ticket.route.tavern;
    try {
      List<TavernChatFile> picked;
      try {
        // Call the same picker provider as pickTavernFiles, but keep its error
        // behind this operation's ownership fence so a stale picker cannot show
        // an old failure on a newer host or page.
        picked = await ref.read(tavernChatPickerProvider)();
      } on Object catch (error) {
        if (_operationOwns(operation) && messenger != null && messenger.mounted) {
          messenger.showBriefNotice(l10n.tavernImportChatsFailed('$error'.split('\n').first));
        }
        picked = const [];
      }
      operation.selecting = false;
      if (picked.isEmpty || !_operationOwns(operation)) return;
      var changed = false;
      for (final file in picked) {
        if (!_operationOwns(operation)) return;
        try {
          final result = await tavern.importRegexScripts(tavernTextOf(file.bytes));
          if (!_operationOwns(operation)) return;
          if (result.scripts.isNotEmpty) changed = true;
          if (messenger != null && messenger.mounted) {
            messenger.showBriefNotice(l10n.tavernRegexImported(result.scripts.length));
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
      if (changed && _operationOwns(operation)) container.invalidate(tavernDisplayRulesProvider);
    } finally {
      _finish(operation);
    }
  }

  Future<void> _export(_RegexTicket ticket, TavernRegexScript script) async {
    final operation = _begin(ticket, 'export', script);
    if (operation == null) return;
    try {
      final text = await operation.ticket.route.tavern.exportRegex(regexId: script.id);
      if (!_operationOwns(operation)) return;
      final bytes = Uint8List.fromList(utf8.encode(text));
      await ref.read(tavernChatSinkProvider)([TavernChatFile(fileName: '${operation.ticket.name}.json', bytes: bytes)]);
    } on Object catch (error) {
      if (_operationOwns(operation)) {
        _fail(operation, context.l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _delete(_RegexTicket ticket, TavernRegexScript script) async {
    final operation = _begin(ticket, 'delete', script);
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
          title: Text(l10n.tavernRegexDeleteTitle(operation.ticket.name!)),
          content: Text(l10n.tavernDeleteChatMessage),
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
      await operation.ticket.route.tavern.deleteRegex(script.id);
      if (_operationOwns(operation)) ref.invalidate(tavernDisplayRulesProvider);
    } on Object catch (error) {
      if (_operationOwns(operation)) {
        _fail(operation, l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _toggle(_RegexTicket ticket, TavernRegexScript script) async {
    final operation = _begin(ticket, 'toggle', script);
    if (operation == null) return;
    try {
      await operation.ticket.route.tavern.setRegexEnabled(script.id, !script.enabled);
      if (_operationOwns(operation)) ref.invalidate(tavernDisplayRulesProvider);
    } on Object catch (error) {
      if (_operationOwns(operation)) {
        _fail(operation, context.l10n.commonSaveFailed, '$error'.split('\n').first);
      }
    } finally {
      _finish(operation);
    }
  }

  Future<void> _openChild(_RegexTicket ticket, Route<void> route) async {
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

  Future<void> _openActions(_RegexTicket ticket, TavernRegexScript script) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? sheetRoute;
    void Function(_RegexTicket)? picked;
    BuildContext? sheetContext;
    final rows = [
      PanelAction(script.enabled ? l10n.tavernRegexDisable : l10n.tavernRegexEnable, () {
        picked = (current) => unawaited(_toggle(current, script));
        Navigator.of(sheetContext!).pop();
      }, icon: script.enabled ? AppIcons.remove : AppIcons.selected),
      PanelAction(l10n.tavernRegexEdit, () {
        picked = (current) => unawaited(_openChild(current, TavernRegexEditPage.route(script)));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.edit),
      PanelAction(l10n.tavernRegexTest, () {
        picked = (current) => unawaited(_openChild(current, TavernRegexTestPage.route(script)));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.play),
      PanelAction(l10n.tavernReport, () {
        picked = (current) => unawaited(
          _openChild(
            current,
            TavernImportReportPage.route(kind: TavernImportKind.regex, assetId: script.id, name: ticket.name!),
          ),
        );
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.info),
      PanelAction(l10n.tavernRegexExport, () {
        picked = (current) => unawaited(_export(current, script));
        Navigator.of(sheetContext!).pop();
      }, icon: AppIcons.share),
      PanelAction(
        l10n.tavernRegexDelete,
        () {
          picked = (current) => unawaited(_delete(current, script));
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
            title: ticket.name,
            detail: _summary(context, script),
            groups: [PanelActionGroup(rows)],
            scope: (ticket.route, ticket.revision, script),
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
    if (action == null || !_baseOwns(ticket) || !_routeOwnsScript(ticket, script)) return;
    action(_ticket(ticket.scripts, ticket.position, script));
  }

  bool _routeOwnsScript(_RegexTicket ticket, TavernRegexScript script) {
    final scripts = ref.read(tavernRegexProvider);
    final position = ticket.position;
    final list = scripts.value;
    return _route?.isCurrent == true &&
        identical(ticket.scripts, scripts) &&
        identical(ticket.list, list) &&
        position != null &&
        position >= 0 &&
        position < (list?.length ?? 0) &&
        identical(list?[position], script);
  }

  String _summary(BuildContext context, TavernRegexScript script) {
    final l10n = context.l10n;
    final String? pattern;
    if (!script.compatible) {
      pattern = l10n.tavernRegexIncompatible;
    } else {
      pattern = script.patternText.isEmpty ? null : script.patternText;
    }
    return [if (pattern != null) pattern, script.enabled ? l10n.tavernRegexOn : l10n.tavernRegexOff].join(' · ');
  }

  void _refresh(_RegexTicket ticket) {
    if (_busy || !_baseOwns(ticket) || ticket.revision != _revision || _route?.isCurrent != true) return;
    ref.invalidate(tavernRegexProvider);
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
    final scripts = ref.watch(tavernRegexProvider);
    final ticket = _ticket(scripts);
    final list = scripts.value;
    final editable = list != null && _pageOwns(ticket);
    final canRefresh = !_busy && _baseOwns(ticket) && _route?.isCurrent == true;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    groups.add(
      data.group('tavern-regex-actions', '', [
        {
          ...data.link(
            'tavern-regex-import',
            l10n.tavernRegexImport,
            editable ? () => unawaited(_import(ticket)) : null,
            detail: _busy ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.add.codePoint,
        },
        if (_busy) data.info('tavern-regex-busy', l10n.commonInProgress, ''),
      ]),
    );

    if (list == null) {
      final error = scripts.hasError ? '${scripts.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-regex-state', l10n.tavernRegex, [
          {
            ...data.info('tavern-regex-loading', l10n.tavernRegex, scripts.isLoading ? l10n.commonInProgress : error),
            if (scripts.hasError) 'detailColor': danger,
          },
          data.link('tavern-regex-refresh', l10n.commonRetry, canRefresh ? () => _refresh(ticket) : null),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.tavernRegex,
        data: data,
        groups: groups,
        scope: (ticket, scripts, _error, _writeBusy),
        onCancel: _cancel,
      );
    }

    final loadError = scripts.hasError ? '${scripts.error}'.split('\n').first : null;
    if (loadError != null) {
      groups.add(
        data.group('tavern-regex-load-error', '', [
          {...data.info('tavern-regex-load-error-row', l10n.commonFailedTryAgain, loadError), 'detailColor': danger},
          data.link('tavern-regex-load-refresh', l10n.commonRetry, canRefresh ? () => _refresh(ticket) : null),
        ]),
      );
    }

    if (_error case final error?) {
      groups.add(
        data.group('tavern-regex-error', '', [
          {...data.info('tavern-regex-error-row', error.title, error.detail), 'detailColor': danger},
        ]),
      );
    }

    groups.add(
      data.group('tavern-regex-list', '', [
        if (list.isEmpty)
          {
            ...data.info('tavern-regex-empty', l10n.tavernRegexEmpty, l10n.tavernRegexEmptyMessage),
            'icon': AppIcons.code.codePoint,
          }
        else
          for (final (index, script) in list.indexed)
            () {
              final rowTicket = _ticket(scripts, index, script);
              return {
                ...data.link(
                  'tavern-regex-script-$index',
                  rowTicket.name!,
                  editable ? () => unawaited(_openActions(rowTicket, script)) : null,
                  detail: _summary(context, script),
                ),
                'icon': AppIcons.code.codePoint,
              };
            }(),
      ]),
    );

    return NativeSettingsPage(
      title: l10n.tavernRegex,
      data: data,
      groups: groups,
      scope: (ticket, scripts, _error, _writeBusy),
      targetRow: _error != null
          ? 'tavern-regex-error-row'
          : loadError == null
          ? null
          : 'tavern-regex-load-error-row',
      onCancel: _cancel,
    );
  }
}
