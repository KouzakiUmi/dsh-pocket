// Android mirror of McpServerAdvancedPage. Dart owns the row read, every
// editable option, validation, discard guard and the ordered plugin-config
// write. Kotlin only renders stable settings rows; numeric editors stay in
// Flutter so the original input filters and cancel behaviour are preserved.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart'
    show CustomMcpServer, DshClient, DshRemoteException, PluginConfigEntryDetail;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/plugin_config/plugin_config_api.dart' show pluginConfigFailureOf;
import '../../common/app_dialog.dart';
import '../../common/discard_guard.dart';
import '../../settings/native_settings_page.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import 'mcp_advanced_fields.dart';
import 'mcp_server_advanced_page.dart' show McpServerRowApi, mcpServerRowApiProvider;

const _unavailable = #unavailable;
const _maxMs = 2147483647;

typedef _RouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  McpServerRowApi? api,
  McpServerRowApi? liveApi,
  CustomMcpServer server,
  String serverId,
});

typedef _AdvancedTicket = ({
  _RouteTicket route,
  PluginConfigEntryDetail? detail,
  McpAdvancedFields? fields,
  String? entryId,
  String? detailRevision,
  int revision,
  String signature,
  bool saving,
  int overlay,
});

Map<String, Object?> _map(Object? value) => value is Map ? value.cast<String, Object?>() : const {};

/// The native view of a custom server's advanced options. The public
/// [McpServerAdvancedPage] dispatches here without a Flutter fallback.
class NativeMcpServerAdvancedPage extends ConsumerStatefulWidget {
  const NativeMcpServerAdvancedPage({super.key, required this.server});

  final CustomMcpServer server;

  @override
  ConsumerState<NativeMcpServerAdvancedPage> createState() => _NativeMcpServerAdvancedPageState();
}

class _NativeMcpServerAdvancedPageState extends ConsumerState<NativeMcpServerAdvancedPage> {
  /// Bound to the Host the page opened on; a changed row API retires it.
  late final McpServerRowApi? _api = ref.read(mcpServerRowApiProvider);

  PluginConfigEntryDetail? _detail;
  McpAdvancedFields? _fields;
  Object? _loadError;
  bool _loading = false;
  bool _saving = false;
  bool _dialogOpen = false;
  String? _formError;
  String? _validationTarget;
  String _clean = '';

  final _edits = ValueNotifier(0);
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _loadAttempt = 0;
  var _started = false;
  Route<dynamic>? _route;
  Route<dynamic>? _ownedDialog;

  String _signature() => jsonEncode(_fields?.signature);

  void _edited() => _edits.value++;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks too, even when the same client
    // or row API object returns.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(mcpServerRowApiProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    if (!_started) {
      _started = true;
      unawaited(_load());
    }
  }

  @override
  void didUpdateWidget(NativeMcpServerAdvancedPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.server, widget.server) || oldWidget.server.id != widget.server.id) _retire();
  }

  @override
  void dispose() {
    _generation++;
    _loadAttempt++;
    _fields?.dispose();
    _edits.dispose();
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    _generation++;
    _revision++;
    _overlay++;
    _loadAttempt++;
    _loading = false;
    _saving = false;
    _dialogOpen = false;
    if (_fields == null) _loadError = _unavailable;
    _formError = null;
    _validationTarget = null;
    setState(() {});
    _dismissOwned(_ownedDialog);
    _ownedDialog = null;
  }

  void _dismissOwned(Route<dynamic>? route) {
    if (route == null) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (route.isActive) route.navigator?.removeRoute(route);
    });
  }

  _RouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    client: ref.read(activeConnectionProvider).value?.client,
    api: _api,
    liveApi: ref.read(mcpServerRowApiProvider),
    server: widget.server,
    serverId: widget.server.id,
  );

  _AdvancedTicket _ticket() => (
    route: _routeTicket(),
    detail: _detail,
    fields: _fields,
    entryId: _detail?.entryId,
    detailRevision: _detail?.revision,
    revision: _revision,
    signature: _signature(),
    saving: _saving,
    overlay: _overlay,
  );

  bool _routeOwns(_RouteTicket ticket) {
    if (!mounted) return false;
    final connection = ref.read(activeConnectionProvider).value;
    return ticket.route != null &&
        ticket.generation == _generation &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.client, connection?.client) &&
        identical(ticket.api, _api) &&
        identical(ticket.liveApi, ref.read(mcpServerRowApiProvider)) &&
        identical(ticket.server, widget.server) &&
        ticket.serverId == widget.server.id;
  }

  bool _baseOwns(_AdvancedTicket ticket) =>
      _routeOwns(ticket.route) &&
      identical(ticket.detail, _detail) &&
      identical(ticket.fields, _fields) &&
      ticket.entryId == _detail?.entryId &&
      ticket.detailRevision == _detail?.revision &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == _overlay;

  bool _actionOwns(_AdvancedTicket ticket) =>
      _baseOwns(ticket) && !_saving && !_dialogOpen && ticket.route.route?.isCurrent == true;

  bool _operationOwns(_AdvancedTicket ticket) =>
      _baseOwns(ticket) && _saving && !_dialogOpen && ticket.route.route?.isCurrent == true;

  bool _dialogResultOwns(_AdvancedTicket ticket, int overlay, Route<dynamic>? dialogRoute) =>
      _baseOwns(ticket) &&
      ticket.overlay == overlay &&
      overlay == _overlay &&
      _dialogOpen &&
      !_saving &&
      (dialogRoute?.isCurrent == true || ticket.route.route?.isCurrent == true);

  bool _dialogReadyOwns(_AdvancedTicket ticket, Route<dynamic>? dialogRoute) =>
      _baseOwns(ticket) &&
      !_saving &&
      !_dialogOpen &&
      (dialogRoute?.isCurrent == true || ticket.route.route?.isCurrent == true);

  bool _loadOwns(_RouteTicket ticket, int attempt) =>
      _routeOwns(ticket) &&
      attempt == _loadAttempt &&
      _loading &&
      _detail == null &&
      _fields == null &&
      ticket.route?.isCurrent == true;

  /// Dialog callers must capture a fresh ticket after this returns; a ticket
  /// from before the overlay increment intentionally no longer owns results.
  int _beginOverlay() {
    setState(() {
      _dialogOpen = true;
      _overlay++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    _ownedDialog = null;
    setState(() => _dialogOpen = false);
  }

  Future<void> _load() async {
    final ticket = _routeTicket();
    if (!_routeOwns(ticket) || _loading || _detail != null || _fields != null) return;
    final attempt = ++_loadAttempt;
    setState(() {
      _loading = true;
      _loadError = null;
    });
    Object? failure;
    PluginConfigEntryDetail? detail;
    McpAdvancedFields? fields;
    try {
      final api = ticket.api;
      if (api == null) {
        failure = _unavailable;
      } else {
        detail = await api.read(ticket.serverId);
        fields = McpAdvancedFields(detail.value, inherited: detail.base ?? const {});
      }
    } catch (error) {
      failure = error;
    }
    if (!_loadOwns(ticket, attempt)) {
      fields?.dispose();
      return;
    }
    if (failure != null) {
      setState(() {
        _loading = false;
        _loadError = failure;
      });
      return;
    }
    final loaded = detail!;
    final loadedFields = fields!;
    for (final controller in loadedFields.texts) {
      controller.addListener(_edited);
    }
    setState(() {
      _detail = loaded;
      _fields = loadedFields;
      _clean = _signature();
      _loading = false;
    });
  }

  void _choose(_AdvancedTicket ticket, VoidCallback change) {
    if (!_actionOwns(ticket)) return;
    setState(() {
      change();
      _revision++;
      _formError = null;
      _validationTarget = null;
    });
    _edited();
  }

  Future<void> _editNumber(
    _AdvancedTicket ticket,
    String label,
    TextEditingController controller,
    String hint, {
    required bool integer,
  }) async {
    if (!_actionOwns(ticket)) return;
    final editor = TextEditingController(text: controller.text);
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    final dialogTicket = _ticket();
    var closing = false;
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          if (mounted && overlay == _overlay) {
            _ownedDialog = route;
          } else {
            _dismissOwned(route);
          }
        },
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          void close(bool accepted) {
            if (closing || !_dialogResultOwns(dialogTicket, overlay, dialogRoute)) return;
            closing = true;
            Navigator.pop(dialog, accepted);
          }

          return AlertDialog(
            title: Text(label),
            content: TextField(
              controller: editor,
              autofocus: true,
              keyboardType: integer ? TextInputType.number : const TextInputType.numberWithOptions(decimal: true),
              inputFormatters: [
                if (integer)
                  FilteringTextInputFormatter.digitsOnly
                else
                  FilteringTextInputFormatter.allow(RegExp(r'[0-9.]')),
              ],
              decoration: InputDecoration(hintText: hint),
            ),
            actions: [
              TextButton(onPressed: () => close(false), child: Text(context.l10n.commonCancel)),
              FilledButton(onPressed: () => close(true), child: Text(context.l10n.commonSave)),
            ],
          );
        },
      );
      if (!_dialogResultOwns(dialogTicket, overlay, dialogRoute) || accepted != true) return;
      _endOverlay(overlay);
      final ready = _ticket();
      if (!_dialogReadyOwns(ready, dialogRoute) || !identical(ready.fields, dialogTicket.fields)) return;
      setState(() {
        controller.text = editor.text;
        _revision++;
        _formError = null;
        _validationTarget = null;
      });
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      _endOverlay(overlay);
    }
  }

  int? _milliseconds(TextEditingController field) {
    final text = field.text.trim();
    if (text.isEmpty) return null;
    final value = double.tryParse(text);
    if (value == null || value <= 0) return -1;
    final ms = value * 1000;
    if (!ms.isFinite || ms > _maxMs) return -2;
    return ms.round() < 1 ? -1 : ms.round();
  }

  String? _millisecondsProblem(TextEditingController field, L10n l10n) => switch (_milliseconds(field)) {
    -1 => l10n.mcpPositiveSeconds,
    -2 => l10n.mcpSecondsTooLong,
    _ => null,
  };

  String? _countProblem(TextEditingController field, L10n l10n) {
    final text = field.text.trim();
    if (text.isEmpty) return null;
    final count = int.tryParse(text);
    return count == null || count < 1 ? l10n.mcpWholeNumber : null;
  }

  Map<TextEditingController, String> _fieldProblems(L10n l10n) {
    final fields = _fields;
    if (fields == null) return const {};
    return {
      if (_millisecondsProblem(fields.toolCall, l10n) case final problem?) fields.toolCall: problem,
      if (_millisecondsProblem(fields.startup, l10n) case final problem?) fields.startup: problem,
      if (_millisecondsProblem(fields.close, l10n) case final problem?) fields.close: problem,
      if (_millisecondsProblem(fields.requestTimeout, l10n) case final problem?) fields.requestTimeout: problem,
      if (_millisecondsProblem(fields.authorizationTimeout, l10n) case final problem?)
        fields.authorizationTimeout: problem,
      if (_countProblem(fields.attempts, l10n) case final problem?) fields.attempts: problem,
      if (_millisecondsProblem(fields.initialDelay, l10n) case final problem?) fields.initialDelay: problem,
      if (_millisecondsProblem(fields.maxDelay, l10n) case final problem?) fields.maxDelay: problem,
    };
  }

  Future<void> _save(_AdvancedTicket ticket) async {
    if (!_actionOwns(ticket) || ticket.detail?.writable != true) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final l10n = context.l10n;
    final fields = ticket.fields!;
    final (:ops, :problem) = fields.changes(l10n);
    final problems = _fieldProblems(l10n);
    setState(() {
      _formError = problem;
      _validationTarget = problem == l10n.mcpReconnectOrder
          ? 'mcp-advanced-max-delay'
          : problems.keys.map(_fieldId).where((id) => id != null).firstOrNull;
    });
    if (problem != null) return;
    if (ops.isEmpty) {
      if (_actionOwns(ticket)) Navigator.of(context).pop(false);
      return;
    }
    setState(() {
      _saving = true;
      _revision++;
    });
    final operation = _ticket();
    try {
      await operation.route.api!.write(operation.entryId!, operation.detailRevision!, ops);
      if (!_operationOwns(operation)) return;
      Feel.tick();
      _clean = _signature();
      Navigator.of(context).pop(true);
    } catch (error) {
      if (!_operationOwns(operation)) return;
      setState(
        () => _formError = error is DshRemoteException && error.code == 'plugin-config/conflict'
            ? l10n.mcpChangedElsewhere
            : pluginConfigFailureOf(error).message,
      );
    } finally {
      if (_operationOwns(operation)) setState(() => _saving = false);
    }
  }

  void _cancel() {
    final route = _route;
    if (!mounted || route == null || !route.isActive || !route.isCurrent || !identical(ModalRoute.of(context), route))
      return;
    Navigator.of(context).maybePop();
  }

  String? _fieldId(TextEditingController controller) {
    final fields = _fields;
    if (fields == null) return null;
    if (identical(controller, fields.toolCall)) return 'mcp-advanced-tool-call';
    if (identical(controller, fields.startup)) return 'mcp-advanced-startup';
    if (identical(controller, fields.close)) return 'mcp-advanced-close';
    if (identical(controller, fields.requestTimeout)) return 'mcp-advanced-oauth-request';
    if (identical(controller, fields.authorizationTimeout)) return 'mcp-advanced-oauth-authorization';
    if (identical(controller, fields.attempts)) return 'mcp-advanced-attempts';
    if (identical(controller, fields.initialDelay)) return 'mcp-advanced-initial-delay';
    if (identical(controller, fields.maxDelay)) return 'mcp-advanced-max-delay';
    return null;
  }

  String _hint(Map<String, Object?> from, String key, String fallback) {
    final value = from[key];
    return switch (value) {
      final int v when v % 1000 == 0 => '${v ~/ 1000}',
      final num v => '${v / 1000}',
      _ => fallback,
    };
  }

  NativeRow _radio(
    NativeSettingsData data,
    _AdvancedTicket ticket,
    String id,
    String label,
    bool selected,
    VoidCallback? pick,
  ) {
    if (pick != null) {
      data.actions[id] = (value) async {
        if (value != true || !_actionOwns(ticket)) return;
        Feel.tap();
        pick();
      };
    }
    return {'id': id, 'kind': 'radio', 'title': label, 'value': selected, 'enabled': pick != null};
  }

  NativeRow _numberRow(
    NativeSettingsData data,
    _AdvancedTicket ticket,
    String id,
    String label,
    TextEditingController controller,
    String hint, {
    required bool integer,
    required String? error,
  }) {
    final l10n = data.l10n;
    final editable = _actionOwns(ticket) && ticket.detail?.writable == true;
    final value = controller.text;
    return {
      ...data.link(
        id,
        label,
        editable ? () => unawaited(_editNumber(ticket, label, controller, hint, integer: integer)) : null,
        detail: [
          if (value.isNotEmpty) value else l10n.commonNotSet,
          if (value.isEmpty) hint,
          if (error != null) error,
        ].join('\n'),
      ),
      'mono': true,
      if (error != null) 'detailColor': DshColors.of(context).danger.toARGB32(),
    };
  }

  NativeRow _note(NativeSettingsData data, String id, String title, String detail, IconData icon, int tint) => {
    ...data.info(id, title, detail),
    'icon': icon.codePoint,
    'tint': tint,
    'detailColor': tint,
  };

  String _loadMessage(L10n l10n) => switch (_loadError) {
    _unavailable || DshRemoteException(code: 'plugin-config/entry-unavailable') => l10n.mcpAdvancedUnavailable,
    final error => pluginConfigFailureOf(error!).message,
  };

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(mcpServerRowApiProvider);
    final ticket = _ticket();
    final fields = ticket.fields;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final muted = Theme.of(context).colorScheme.outline.toARGB32();
    final writable = ticket.detail?.writable ?? false;
    final problems = _fieldProblems(l10n);
    final clean = _signature() == _clean;

    if (!_routeOwns(ticket.route)) {
      groups.add(
        data.group('mcp-advanced-state', '', [
          _note(
            data,
            'mcp-advanced-unavailable',
            l10n.commonEngineUnreachable,
            l10n.voiceScribeHostChanged,
            AppIcons.error,
            danger,
          ),
        ]),
      );
      groups.add(
        data.group('mcp-advanced-actions', '', [
          data.link('mcp-advanced-save', l10n.engineProviderWaitingEngine, null),
          data.link('mcp-advanced-cancel', l10n.commonCancel, _cancel),
        ]),
      );
    } else if (fields == null) {
      groups.add(
        data.group('mcp-advanced-state', '', [
          if (_loading)
            data.info('mcp-advanced-loading', l10n.commonInProgress, '')
          else
            _note(data, 'mcp-advanced-load-error', _loadMessage(l10n), '', AppIcons.error, danger),
        ]),
      );
      groups.add(
        data.group('mcp-advanced-actions', '', [
          if (!_loading) data.link('mcp-advanced-retry', l10n.commonRetry, () => unawaited(_load())),
          data.link('mcp-advanced-save', l10n.commonSave, null),
          data.link('mcp-advanced-cancel', l10n.commonCancel, _cancel),
        ]),
      );
    } else {
      final editable = writable && _actionOwns(ticket);
      final reconnectBelow = _map(fields.inherited['reconnect']);
      final oauthBelow = _map(fields.inherited['oauth']);
      VoidCallback? guarded(VoidCallback run) => editable ? run : null;

      groups.add(
        data.group('mcp-advanced-tool-loading', l10n.mcpToolLoading, [
          _radio(
            data,
            ticket,
            'mcp-advanced-tool-loading-eager',
            l10n.mcpToolLoadingEager,
            !fields.onDemand,
            guarded(() => _choose(ticket, () => fields.onDemand = false)),
          ),
          _radio(
            data,
            ticket,
            'mcp-advanced-tool-loading-on-demand',
            l10n.mcpToolLoadingOnDemand,
            fields.onDemand,
            guarded(() => _choose(ticket, () => fields.onDemand = true)),
          ),
        ], footer: l10n.mcpToolLoadingHint),
      );
      groups.add(
        data.group('mcp-advanced-timeouts', l10n.mcpTimeouts, [
          _numberRow(
            data,
            ticket,
            'mcp-advanced-tool-call',
            l10n.mcpTimeoutToolCall,
            fields.toolCall,
            _hint(fields.inherited, 'toolCallTimeoutMs', '60'),
            integer: false,
            error: problems[fields.toolCall],
          ),
          _numberRow(
            data,
            ticket,
            'mcp-advanced-startup',
            l10n.mcpTimeoutStartup,
            fields.startup,
            _hint(fields.inherited, 'startupTimeoutMs', '30'),
            integer: false,
            error: problems[fields.startup],
          ),
          _numberRow(
            data,
            ticket,
            'mcp-advanced-close',
            l10n.mcpTimeoutClose,
            fields.close,
            _hint(fields.inherited, 'closeTimeoutMs', '5'),
            integer: false,
            error: problems[fields.close],
          ),
        ], footer: l10n.mcpDefaultsHint),
      );
      groups.add(
        data.group('mcp-advanced-reconnect', l10n.mcpReconnect, [
          <String, Object?>{
            ...data.switchRow(
              'mcp-advanced-reconnect-enabled',
              l10n.mcpReconnectOn,
              '',
              fields.reconnects,
              editable ? (value) async => _choose(ticket, () => fields.reconnects = value) : null,
            ),
          },
          if (fields.reconnects) ...[
            _numberRow(
              data,
              ticket,
              'mcp-advanced-attempts',
              l10n.mcpReconnectAttempts,
              fields.attempts,
              reconnectBelow['maxAttempts'] is num ? '${reconnectBelow['maxAttempts']}' : '10',
              integer: true,
              error: problems[fields.attempts],
            ),
            _numberRow(
              data,
              ticket,
              'mcp-advanced-initial-delay',
              l10n.mcpReconnectFirst,
              fields.initialDelay,
              _hint(reconnectBelow, 'initialDelayMs', '0.5'),
              integer: false,
              error: problems[fields.initialDelay],
            ),
            _numberRow(
              data,
              ticket,
              'mcp-advanced-max-delay',
              l10n.mcpReconnectLongest,
              fields.maxDelay,
              _hint(reconnectBelow, 'maxDelayMs', '30'),
              integer: false,
              error: problems[fields.maxDelay],
            ),
          ],
        ]),
      );
      if (ticket.detail!.value['oauth'] is Map) {
        groups.add(
          data.group('mcp-advanced-oauth', 'OAuth', [
            _numberRow(
              data,
              ticket,
              'mcp-advanced-oauth-request',
              l10n.mcpOAuthRequestTimeout,
              fields.requestTimeout,
              _hint(oauthBelow, 'requestTimeoutMs', '10'),
              integer: false,
              error: problems[fields.requestTimeout],
            ),
            _numberRow(
              data,
              ticket,
              'mcp-advanced-oauth-authorization',
              l10n.mcpOAuthWait,
              fields.authorizationTimeout,
              _hint(oauthBelow, 'authorizationTimeoutMs', '600'),
              integer: false,
              error: problems[fields.authorizationTimeout],
            ),
          ]),
        );
      }
      if (!writable) {
        groups.add(
          data.group('mcp-advanced-readonly', '', [
            _note(data, 'mcp-advanced-readonly-note', l10n.mcpAdvancedReadOnly, '', AppIcons.error, muted),
          ]),
        );
      }
      if (_formError case final error?) {
        groups.add(
          data.group('mcp-advanced-error-group', '', [
            _note(data, 'mcp-advanced-error', l10n.commonSaveFailed, error, AppIcons.error, danger),
          ]),
        );
      }
      groups.add(
        data.group('mcp-advanced-actions', '', [
          {
            ...data.link(
              'mcp-advanced-save',
              _saving ? l10n.engineProviderSaving : l10n.commonSave,
              editable ? () => unawaited(_save(ticket)) : null,
              detail: _saving ? l10n.commonInProgress : null,
            ),
            'icon': AppIcons.done.codePoint,
          },
          data.link('mcp-advanced-cancel', l10n.commonCancel, _cancel),
        ]),
      );
    }

    return PopScope(
      canPop: !_saving,
      child: DiscardGuard(
        listenable: _edits,
        isDirty: () => !_saving && _fields != null && _signature() != _clean,
        child: NativeSettingsPage(
          title: l10n.mcpAdvanced,
          subtitle: widget.server.name,
          data: data,
          groups: groups,
          scope: (
            ticket.route,
            ticket.detail,
            ticket.fields,
            ticket.revision,
            ticket.signature,
            ticket.saving,
            ticket.overlay,
            writable,
            clean,
            problems,
            _formError,
            _validationTarget,
          ),
          targetRow: _validationTarget ?? (_formError == null ? null : 'mcp-advanced-error'),
          onCancel: _cancel,
        ),
      ),
    );
  }
}
