// Android mirror of McpServerFormPage. Dart owns the complete server draft,
// secret references, validation, discard guard and every connectors/state call.
// Kotlin only renders settings rows under stable positional ids. Token and
// header/environment values never enter the native model, even as draft values.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart'
    show
        ConnectorAccount,
        CustomMcpServer,
        DshClient,
        LocalizedText,
        McpAuthentication,
        McpDraftRow,
        McpServerDraft,
        McpTransport;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/connection_state.dart';
import '../../../state/custom_mcp_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/app_dialog.dart';
import '../../common/discard_guard.dart';
import '../../common/masked_text_controller.dart';
import '../../settings/native_settings_page.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../connector_accounts.dart';
import 'custom_mcp_errors.dart';
import 'mcp_probe.dart';
import 'mcp_server_advanced_page.dart';

final _secretName = RegExp('key|token|secret|passw|auth|credential|cookie', caseSensitive: false);

class _Pair {
  _Pair(McpDraftRow row, {this.autoSecret = false})
    : key = TextEditingController(text: row.key),
      value = TextEditingController(text: row.value),
      secret = row.secret,
      ref = row.ref;

  final TextEditingController key;
  final TextEditingController value;
  bool secret;
  final String? ref;
  bool autoSecret;

  McpDraftRow get row => McpDraftRow(key: key.text.trim(), value: value.text, secret: secret, ref: secret ? ref : null);

  void dispose() {
    key.dispose();
    value.dispose();
  }
}

enum _F { name, url, command, token }

typedef _RouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  CustomMcpActions actions,
  McpServerRowApi? rowApi,
  CustomMcpServer? existing,
  String? existingId,
});

typedef _FormTicket = ({
  _RouteTicket route,
  int revision,
  String signature,
  bool saving,
  bool deleting,
  int overlay,
  bool dialogOpen,
  bool childOpen,
  CustomMcpServer? base,
  String? baseId,
  AsyncValue<List<ConnectorAccount?>?> accounts,
  List<ConnectorAccount?>? accountList,
});

/// The native Android add/edit form. Complex row editing, secret entry and
/// confirmations remain Flutter dialogs; the page itself has no Flutter fallback.
class NativeMcpServerFormPage extends ConsumerStatefulWidget {
  const NativeMcpServerFormPage({super.key, this.existing});

  final CustomMcpServer? existing;

  @override
  ConsumerState<NativeMcpServerFormPage> createState() => _NativeMcpServerFormPageState();
}

class _NativeMcpServerFormPageState extends ConsumerState<NativeMcpServerFormPage> {
  late final McpServerDraft _initial = widget.existing?.draft ?? const McpServerDraft(name: '');
  late final _name = TextEditingController(text: _initial.name);
  late final _url = TextEditingController(text: _initial.url);
  late final _command = TextEditingController(text: _initial.command);
  late final _cwd = TextEditingController(text: _initial.cwd);
  late final _token = TextEditingController(text: _initial.token);
  late final _clientId = TextEditingController(text: _initial.clientId);
  late final _scope = TextEditingController(text: _initial.scope);
  late final _args = [for (final arg in _initial.args) TextEditingController(text: arg)];
  late final _headers = [for (final row in _initial.headers) _Pair(row)];
  late final _env = [for (final row in _initial.env) _Pair(row)];
  late McpTransport _transport = _initial.transport;
  late McpAuthentication _auth = _initial.auth;

  bool _saving = false;
  bool _deleting = false;
  bool _dialogOpen = false;
  bool _childOpen = false;
  bool _retired = false;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  Route<dynamic>? _route;
  Route<dynamic>? _ownedOverlay;

  String? _formError;
  Map<_F, String> _errors = const {};
  String? _validationTarget;

  final _rows = ValueNotifier(0);
  late final Listenable _edits = Listenable.merge([
    _rows,
    _name,
    _url,
    _command,
    _cwd,
    _token,
    _clientId,
    _scope,
    ..._args,
    for (final pair in [..._headers, ..._env]) ...[pair.key, pair.value],
  ]);
  late String _clean = _signature();

  bool get _editing => widget.existing != null;
  bool get _busy => _saving || _deleting;

  /// The row a save or delete goes over: the one the page opened with, or the
  /// one its advanced options page saved.
  late CustomMcpServer? _base = widget.existing;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks too, even if the same client
    // object returns. The advanced row API follows the same connection.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(customMcpActionsProvider, (_, _) => _retire());
    ref.listenManual(mcpServerRowApiProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
  }

  @override
  void didUpdateWidget(NativeMcpServerFormPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.existing, widget.existing)) _retire();
  }

  @override
  void dispose() {
    _generation++;
    for (final controller in [_name, _url, _command, _cwd, _token, _clientId, _scope, ..._args]) {
      controller.dispose();
    }
    for (final pair in [..._headers, ..._env]) {
      pair.dispose();
    }
    _rows.dispose();
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    _retired = true;
    _generation++;
    _revision++;
    _overlay++;
    _saving = false;
    _deleting = false;
    _dialogOpen = false;
    _childOpen = false;
    _errors = const {};
    _formError = null;
    _validationTarget = null;
    setState(() {});
    _dismissOwned(_ownedOverlay);
    _ownedOverlay = null;
  }

  // A host switch can happen before a dialog builds, or after an unrelated
  // page covers it. Never pop everything above the form to dismiss one route.
  void _trackOverlay(int overlay, Route<dynamic> route) {
    if (mounted && overlay == _overlay) {
      _ownedOverlay = route;
    } else {
      _dismissOwned(route);
    }
  }

  void _dismissOwned(Route<dynamic>? route) {
    if (route == null) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (route.isActive) route.navigator?.removeRoute(route);
    });
  }

  McpServerDraft _draft() {
    final http = _transport == McpTransport.streamableHttp;
    return McpServerDraft(
      name: _name.text.trim(),
      transport: _transport,
      url: http ? _url.text.trim() : '',
      headers: http ? [for (final pair in _headers) pair.row] : const [],
      command: http ? '' : _command.text.trim(),
      args: http ? const [] : [for (final arg in _args) arg.text],
      env: http ? const [] : [for (final pair in _env) pair.row],
      cwd: http ? '' : _cwd.text.trim(),
      auth: http ? _auth : McpAuthentication.none,
      token: http && _auth == McpAuthentication.token ? _token.text.trim() : '',
      tokenRef: http && _auth == McpAuthentication.token ? _initial.tokenRef : null,
      clientId: http && _auth == McpAuthentication.oauth ? _clientId.text.trim() : '',
      scope: http && _auth == McpAuthentication.oauth ? _scope.text.trim() : '',
    );
  }

  String _signature() => jsonEncode(_draft().toJson());

  _RouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    client: ref.read(activeConnectionProvider).value?.client,
    actions: ref.read(customMcpActionsProvider),
    rowApi: ref.read(mcpServerRowApiProvider),
    existing: widget.existing,
    existingId: widget.existing?.id,
  );

  _FormTicket _ticket() {
    final accounts = ref.read(connectorAccountsProvider);
    return (
      route: _routeTicket(),
      revision: _revision,
      signature: _signature(),
      saving: _saving,
      deleting: _deleting,
      overlay: _overlay,
      dialogOpen: _dialogOpen,
      childOpen: _childOpen,
      base: _base,
      baseId: _base?.id,
      accounts: accounts,
      accountList: accounts.value,
    );
  }

  bool _routeOwns(_RouteTicket ticket) {
    if (!mounted) return false;
    final connection = ref.read(activeConnectionProvider).value;
    return !_retired &&
        ticket.generation == _generation &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.client, connection?.client) &&
        identical(ticket.actions, ref.read(customMcpActionsProvider)) &&
        identical(ticket.rowApi, ref.read(mcpServerRowApiProvider)) &&
        identical(ticket.existing, widget.existing) &&
        ticket.existingId == widget.existing?.id;
  }

  bool _baseOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      identical(ref.read(connectorAccountsProvider), ticket.accounts) &&
      identical(ref.read(connectorAccountsProvider).value, ticket.accountList) &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == _overlay &&
      ticket.saving == _saving &&
      ticket.deleting == _deleting &&
      ticket.dialogOpen == _dialogOpen &&
      ticket.childOpen == _childOpen &&
      identical(ticket.base, _base) &&
      ticket.baseId == _base?.id;

  bool _actionOwns(_FormTicket ticket) =>
      _baseOwns(ticket) && !_busy && !_dialogOpen && !_childOpen && ticket.route.route?.isCurrent == true;

  bool _dialogResultOwns(_FormTicket ticket, int overlay, Route<dynamic>? dialogRoute) =>
      _baseOwns(ticket) &&
      ticket.overlay == overlay &&
      overlay == _overlay &&
      !_busy &&
      (dialogRoute?.isCurrent == true || ticket.route.route?.isCurrent == true);

  // Closing a dialog only needs its route/overlay ownership. Account data may
  // refresh while it is open; that must not strand Cancel, but it still retires
  // the accepted result above.
  bool _dialogCloseOwns(_FormTicket ticket, int overlay, Route<dynamic>? dialogRoute) =>
      _routeOwns(ticket.route) &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == overlay &&
      overlay == _overlay &&
      _dialogOpen &&
      !_busy &&
      !_childOpen &&
      identical(ticket.base, _base) &&
      ticket.baseId == _base?.id &&
      (dialogRoute?.isCurrent == true || ticket.route.route?.isCurrent == true);

  bool _dialogReadyOwns(_FormTicket ticket, Route<dynamic>? dialogRoute) => dialogRoute == null
      ? _actionOwns(ticket)
      : _baseOwns(ticket) &&
            !_busy &&
            !_dialogOpen &&
            !_childOpen &&
            (dialogRoute.isCurrent || ticket.route.route?.isCurrent == true);

  bool _operationOwns(_FormTicket ticket, {required bool saving}) =>
      _routeOwns(ticket.route) &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == _overlay &&
      identical(ticket.base, _base) &&
      ticket.baseId == _base?.id &&
      _saving == saving &&
      !_deleting &&
      !_dialogOpen &&
      !_childOpen &&
      ticket.route.route?.isCurrent == true;

  bool _deleteOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == _overlay &&
      identical(ticket.base, _base) &&
      ticket.baseId == _base?.id &&
      !_saving &&
      _deleting &&
      !_dialogOpen &&
      !_childOpen &&
      // The confirmation dialog has already closed. Its builder context may
      // belong to showDialog's internal Navigator, which stays current while
      // the outer route animates out; only this page may consume the result.
      ticket.route.route?.isCurrent == true;

  /// Dialog callers must capture a fresh ticket after this returns; a ticket
  /// from before the overlay increment intentionally no longer owns results.
  int _beginOverlay({bool child = false}) {
    setState(() {
      _overlay++;
      if (child) {
        _childOpen = true;
      } else {
        _dialogOpen = true;
      }
    });
    return _overlay;
  }

  void _endOverlay(int overlay, {bool child = false}) {
    if (!mounted || overlay != _overlay) return;
    _ownedOverlay = null;
    setState(() {
      if (child) {
        _childOpen = false;
      } else {
        _dialogOpen = false;
      }
    });
  }

  void _editRows(VoidCallback change) {
    setState(() {
      change();
      _revision++;
    });
    _rows.value++;
  }

  void _editField(_F field, TextEditingController controller, String value) {
    setState(() {
      controller.text = value;
      _revision++;
    });
    _clearField(field);
  }

  void _editPlain(TextEditingController controller, String value) {
    setState(() {
      controller.text = value;
      _revision++;
      _formError = null;
    });
  }

  void _clearField(_F field) {
    if (!_errors.containsKey(field) && _formError == null) return;
    setState(() {
      _errors = {..._errors}..remove(field);
      _formError = null;
      _validationTarget = null;
    });
  }

  Map<_F, String> _check(McpServerDraft draft) {
    final l10n = context.l10n;
    final http = draft.transport == McpTransport.streamableHttp;
    return {
      if (draft.name.isEmpty) _F.name: l10n.mcpNameRequired,
      if (http && draft.url.isEmpty) _F.url: l10n.mcpUrlRequired,
      if (!http && draft.command.isEmpty) _F.command: l10n.mcpCommandRequired,
      if (http && draft.auth == McpAuthentication.token && draft.token.isEmpty && draft.tokenRef == null)
        _F.token: l10n.mcpTokenRequired,
    };
  }

  Future<void> _save(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final draft = _draft();
    final errors = _check(draft);
    setState(() {
      _errors = errors;
      _formError = null;
      _validationTarget = errors.containsKey(_F.name)
          ? 'mcp-name'
          : errors.containsKey(_F.url)
          ? 'mcp-url'
          : errors.containsKey(_F.command)
          ? 'mcp-command'
          : errors.containsKey(_F.token)
          ? 'mcp-token'
          : null;
    });
    if (errors.isNotEmpty) return;
    setState(() {
      _saving = true;
      _revision++;
    });
    final operation = _ticket();
    try {
      await operation.route.actions.save(draft, base: _base);
      if (!_operationOwns(operation, saving: true)) return;
      Feel.tick();
      _clean = _signature();
      Navigator.of(context).pop(true);
    } catch (error) {
      if (!mounted || !_operationOwns(operation, saving: true)) return;
      setState(() {
        _saving = false;
        _revision++;
        _formError = customMcpErrorText(context.l10n, error);
      });
    }
  }

  Future<void> _delete(_FormTicket ticket) async {
    final existing = widget.existing;
    if (!_actionOwns(ticket) || existing == null) return;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    final dialogTicket = _ticket();
    ModalRoute<dynamic>? dialogRoute;
    var closing = false;
    try {
      final ok = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) => _trackOverlay(overlay, route),
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          void close(bool accepted) {
            if (closing || !_dialogCloseOwns(dialogTicket, overlay, dialogRoute)) return;
            closing = true;
            Navigator.pop(dialog, accepted);
          }

          return AlertDialog(
            title: Text(l10n.mcpDeleteTitle(existing.name)),
            content: Text(l10n.mcpDeleteBody),
            actions: [
              TextButton(onPressed: () => close(false), child: Text(l10n.commonCancel)),
              FilledButton(
                style: FilledButton.styleFrom(
                  backgroundColor: DshColors.of(dialog).danger,
                  foregroundColor: DshColors.of(dialog).onDanger,
                ),
                onPressed: () => close(true),
                child: Text(l10n.commonDelete),
              ),
            ],
          );
        },
      );
      if (!_dialogResultOwns(dialogTicket, overlay, dialogRoute) || ok != true) return;
      _endOverlay(overlay);
      final ready = _ticket();
      if (!_dialogReadyOwns(ready, dialogRoute)) return;
      setState(() {
        _deleting = true;
        _formError = null;
        _revision++;
      });
      final operation = _ticket();
      try {
        await operation.route.actions.remove(_base ?? existing);
        if (!_deleteOwns(operation)) return;
        Feel.thud();
        _clean = _signature();
        Navigator.of(context).pop(true);
      } catch (error) {
        if (!mounted || !_deleteOwns(operation)) return;
        setState(() {
          _deleting = false;
          _revision++;
          _formError = customMcpErrorText(context.l10n, error);
        });
      }
    } finally {
      _endOverlay(overlay);
    }
  }

  Future<void> _openAdvanced(_FormTicket ticket) async {
    final existing = widget.existing;
    if (!_actionOwns(ticket) || existing == null || existing.state != 'on' || ticket.route.rowApi == null) return;
    if (_signature() != _clean) return;
    final overlay = _beginOverlay(child: true);
    try {
      final childRoute = MaterialPageRoute<bool>(builder: (_) => McpServerAdvancedPage(server: existing));
      _trackOverlay(overlay, childRoute);
      final saved = await Navigator.of(context).push<bool>(childRoute) ?? false;
      // Keep the form's child overlay held until the route is actually gone.
      // pop() resolves at the start of the reverse transition.
      await childRoute.completed;
      if (!mounted ||
          overlay != _overlay ||
          !_routeOwns(ticket.route) ||
          ticket.revision != _revision ||
          ticket.signature != _signature() ||
          !_childOpen ||
          !identical(ticket.base, _base) ||
          ticket.baseId != _base?.id ||
          ticket.route.route?.isActive != true) {
        return;
      }
      _endOverlay(overlay, child: true);
      if (saved != true) return;
      if (!mounted || !_routeOwns(ticket.route) || ticket.route.route?.isCurrent != true) return;
      // A row read from another Host is no base for this form.
      if (ref.read(activeConnectionProvider).value?.client != ticket.route.client) return;
      try {
        final list = await ticket.route.actions.ensure();
        if (!mounted ||
            !_routeOwns(ticket.route) ||
            ticket.revision != _revision ||
            ticket.signature != _signature() ||
            overlay != _overlay ||
            !identical(ticket.base, _base) ||
            ticket.baseId != _base?.id ||
            ticket.route.route?.isCurrent != true) {
          return;
        }
        final now = list.servers.where((row) => row.id == existing.id).firstOrNull;
        // Only the advanced options may have moved: a server whose other fields
        // changed elsewhere keeps the old base, so this form's save still stops.
        final before = _base;
        if (now == null || before == null || jsonEncode(now.draft?.toJson()) != jsonEncode(before.draft?.toJson()))
          return;
        setState(() => _base = now);
      } catch (_) {
        // The next save reads the list again and says what is wrong.
      }
    } finally {
      _endOverlay(overlay, child: true);
    }
  }

  Future<void> _editToken(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    final editor = MaskedTextController(text: _token.text);
    var masked = true;
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    final dialogTicket = _ticket();
    var closing = false;
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) => _trackOverlay(overlay, route),
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) {
            dialogRoute = ModalRoute.of(dialog);
            void close(bool accepted) {
              if (closing || !_dialogCloseOwns(dialogTicket, overlay, dialogRoute)) return;
              closing = true;
              Navigator.pop(dialog, accepted);
            }

            return AlertDialog(
              title: Text(l10n.mcpToken),
              content: TextField(
                controller: editor,
                autofocus: true,
                autocorrect: false,
                enableSuggestions: false,
                enableIMEPersonalizedLearning: false,
                keyboardType: TextInputType.visiblePassword,
                decoration: InputDecoration(
                  hintText: _initial.tokenRef == null ? 'Bearer …' : '••••••••',
                  suffixIcon: IconButton(
                    tooltip: masked ? l10n.engineFieldShow : l10n.commonHide,
                    icon: Icon(masked ? AppIcons.showSecret : AppIcons.hideSecret, size: 20),
                    onPressed: () => show(() {
                      masked = !masked;
                      editor.masked = masked;
                    }),
                  ),
                ),
              ),
              actions: [
                TextButton(onPressed: () => close(false), child: Text(l10n.commonCancel)),
                FilledButton(onPressed: () => close(true), child: Text(l10n.commonSave)),
              ],
            );
          },
        ),
      );
      if (!_dialogResultOwns(dialogTicket, overlay, dialogRoute) || accepted != true) return;
      _endOverlay(overlay);
      final ready = _ticket();
      if (!_dialogReadyOwns(ready, dialogRoute)) return;
      setState(() {
        _token.text = editor.text;
        _revision++;
        _errors = {..._errors}..remove(_F.token);
        _formError = null;
        _validationTarget = null;
      });
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      _endOverlay(overlay);
    }
  }

  Future<void> _editPair(_FormTicket ticket, List<_Pair> pairs, int index) async {
    if (!_actionOwns(ticket) || index < 0 || index >= pairs.length) return;
    final pair = pairs[index];
    final l10n = context.l10n;
    final name = TextEditingController(text: pair.key.text);
    final value = MaskedTextController(text: pair.value.text);
    var secret = pair.secret;
    var autoSecret = pair.autoSecret;
    var masked = value.masked;
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    final dialogTicket = _ticket();
    var closing = false;
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) => _trackOverlay(overlay, route),
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) {
            dialogRoute = ModalRoute.of(dialog);
            void close(bool accepted) {
              if (closing || !_dialogCloseOwns(dialogTicket, overlay, dialogRoute)) return;
              closing = true;
              Navigator.pop(dialog, accepted);
            }

            return AlertDialog(
              title: Text(identical(pairs, _headers) ? l10n.mcpHeaders : l10n.mcpEnv),
              content: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    TextField(
                      controller: name,
                      autocorrect: false,
                      enableSuggestions: false,
                      decoration: InputDecoration(labelText: l10n.commonName),
                      onChanged: (text) {
                        if (autoSecret && pair.ref == null && _secretName.hasMatch(text) != secret) {
                          show(() {
                            secret = !secret;
                            if (secret) value.masked = masked = true;
                          });
                        }
                      },
                    ),
                    const SizedBox(height: 8),
                    TextField(
                      controller: value,
                      autocorrect: false,
                      enableSuggestions: !secret,
                      enableIMEPersonalizedLearning: !secret,
                      keyboardType: secret ? TextInputType.visiblePassword : TextInputType.text,
                      decoration: InputDecoration(
                        labelText: l10n.mcpRowValue,
                        suffixIcon: IconButton(
                          tooltip: masked ? l10n.engineFieldShow : l10n.commonHide,
                          icon: Icon(masked ? AppIcons.showSecret : AppIcons.hideSecret, size: 20),
                          onPressed: () => show(() {
                            masked = !masked;
                            value.masked = masked;
                          }),
                        ),
                      ),
                    ),
                    SwitchListTile(
                      contentPadding: EdgeInsets.zero,
                      title: Text(l10n.mcpRowSecret),
                      value: secret,
                      onChanged: (on) => show(() {
                        secret = on;
                        autoSecret = false;
                        masked = on;
                        value.masked = masked;
                      }),
                    ),
                    if (secret && pair.ref != null) Text(l10n.mcpSecretKept),
                  ],
                ),
              ),
              actions: [
                TextButton(onPressed: () => close(false), child: Text(l10n.commonCancel)),
                FilledButton(onPressed: () => close(true), child: Text(l10n.commonSave)),
              ],
            );
          },
        ),
      );
      if (!_dialogResultOwns(dialogTicket, overlay, dialogRoute) || accepted != true) return;
      _endOverlay(overlay);
      final ready = _ticket();
      if (!_dialogReadyOwns(ready, dialogRoute) ||
          index < 0 ||
          index >= pairs.length ||
          !identical(pairs[index], pair)) {
        return;
      }
      setState(() {
        pair
          ..key.text = name.text
          ..value.text = value.text
          ..secret = secret
          ..autoSecret = autoSecret;
        _revision++;
        _formError = null;
      });
      _rows.value++;
    } finally {
      disposeDialogControllers(dialogRoute, [name, value]);
      _endOverlay(overlay);
    }
  }

  Future<void> _addPair(_FormTicket ticket, List<_Pair> pairs, {required bool autoSecret}) async {
    if (!_actionOwns(ticket)) return;
    final pair = _Pair(const McpDraftRow(key: ''), autoSecret: autoSecret);
    _editRows(() => pairs.add(pair));
    await _editPair(_ticket(), pairs, pairs.length - 1);
  }

  void _removePair(_FormTicket ticket, List<_Pair> pairs, int index) {
    if (!_actionOwns(ticket) || index < 0 || index >= pairs.length) return;
    final pair = pairs[index];
    _editRows(() => pairs.remove(pair));
    pair.dispose();
  }

  void _togglePair(_FormTicket ticket, List<_Pair> pairs, int index, bool secret) {
    if (!_actionOwns(ticket) || index < 0 || index >= pairs.length) return;
    final pair = pairs[index];
    setState(() {
      pair
        ..secret = secret
        ..autoSecret = false;
      _revision++;
    });
    _rows.value++;
  }

  void _addArg(_FormTicket ticket) {
    if (!_actionOwns(ticket)) return;
    _editRows(() => _args.add(TextEditingController()));
  }

  void _removeArg(_FormTicket ticket, int index) {
    if (!_actionOwns(ticket) || index < 0 || index >= _args.length) return;
    final arg = _args[index];
    _editRows(() => _args.remove(arg));
    arg.dispose();
  }

  String _accountText(Object? value) => LocalizedText.fromJson(value)?.resolve(AppLocale.current.languageCode) ?? '';

  Future<void> _accountButton(_FormTicket ticket, int index, int buttonIndex) async {
    if (!_actionOwns(ticket) || index < 0 || index >= (ticket.accountList?.length ?? 0)) return;
    final account = ticket.accountList![index];
    if (account == null) return;
    final ops = ref.read(connectorAccountOpsProvider.notifier);
    final messenger = ScaffoldMessenger.maybeOf(context);
    if (buttonIndex == -1) {
      final id = account.operationId;
      if (id == null) return;
      Feel.tick();
      await ops.cancel(account, messenger: messenger);
      return;
    }
    final buttons = account.display['buttons'] is List ? account.display['buttons'] as List : const [];
    if (buttonIndex < 0 || buttonIndex >= buttons.length || buttons[buttonIndex] is! Map) return;
    final button = (buttons[buttonIndex] as Map).cast<String, Object?>();
    await _accountCommand(ticket, index, account, button);
  }

  Future<void> _accountCommand(
    _FormTicket ticket,
    int index,
    ConnectorAccount account,
    Map<String, Object?> button,
  ) async {
    final command = button['command'];
    if (command is! Map) return;
    final ops = ref.read(connectorAccountOpsProvider.notifier);
    final messenger = ScaffoldMessenger.maybeOf(context);
    if (command['kind'] == 'cancel') {
      Feel.tick();
      await ops.cancel(account, messenger: messenger);
      return;
    }
    final operation = command['operation'];
    if (operation is! String) return;
    final confirm = button['confirm'];
    ModalRoute<dynamic>? dialogRoute;
    if (confirm is Map) {
      final overlay = _beginOverlay();
      final dialogTicket = _ticket();
      var closing = false;
      try {
        final ok = await showAppDialog<bool>(
          context: context,
          onRouteChanged: (route, _) => _trackOverlay(overlay, route),
          builder: (dialog) {
            dialogRoute = ModalRoute.of(dialog);
            void close(bool accepted) {
              if (closing || !_dialogCloseOwns(dialogTicket, overlay, dialogRoute)) return;
              closing = true;
              Navigator.pop(dialog, accepted);
            }

            return AlertDialog(
              title: Text(_accountText(confirm['title'])),
              content: Text(_accountText(confirm['body'])),
              actions: [
                TextButton(onPressed: () => close(false), child: Text(context.l10n.commonCancel)),
                FilledButton(onPressed: () => close(true), child: Text(_accountText(confirm['label']))),
              ],
            );
          },
        );
        if (!_dialogResultOwns(dialogTicket, overlay, dialogRoute) || ok != true) return;
        _endOverlay(overlay);
        final ready = _ticket();
        if (!_dialogReadyOwns(ready, dialogRoute) || !identical(ready.accountList?[index], account)) return;
      } finally {
        _endOverlay(overlay);
      }
    }
    final ready = _ticket();
    if (!_dialogReadyOwns(ready, dialogRoute) || !identical(ready.accountList?[index], account)) return;
    Feel.tick();
    await ops.start(account, operation, messenger: messenger);
  }

  Future<void> _accountNote(_FormTicket ticket, int index, int noteIndex) async {
    if (!_actionOwns(ticket) || index < 0 || index >= (ticket.accountList?.length ?? 0)) return;
    final account = ticket.accountList![index];
    if (account == null) return;
    final notes = account.display['notes'] is List ? account.display['notes'] as List : const [];
    if (noteIndex < 0 || noteIndex >= notes.length || notes[noteIndex] is! Map) return;
    final button = (notes[noteIndex] as Map)['button'];
    if (button is! Map) return;
    await _accountCommand(ticket, index, account, button.cast<String, Object?>());
  }

  void _cancel() {
    final route = _route;
    if (!mounted || route == null || !route.isActive || !route.isCurrent || !identical(ModalRoute.of(context), route))
      return;
    Navigator.of(context).maybePop();
  }

  NativeRow _draftRow(
    NativeSettingsData data,
    _FormTicket ticket,
    String id,
    String title,
    TextEditingController controller,
    ValueChanged<String> edit, {
    String? hint,
    String? helper,
    bool editable = true,
    String? error,
    bool mono = false,
  }) {
    final enabled = editable && _actionOwns(ticket);
    if (enabled)
      data.actions[id] = (value) {
        if (value is String && _actionOwns(ticket)) edit(value);
      };
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': controller.text,
      'enabled': enabled,
      'hint': ?hint,
      'detail': ?(error ?? helper),
      if (error != null) 'detailColor': DshColors.of(context).danger.toARGB32(),
      if (mono) 'mono': true,
    };
  }

  NativeRow _radio(NativeSettingsData data, String id, String label, bool selected, VoidCallback? pick) {
    if (pick != null) {
      data.actions[id] = (value) async {
        if (value != true) return;
        Feel.tap();
        pick();
      };
    }
    return {'id': id, 'kind': 'radio', 'title': label, 'value': selected, 'enabled': pick != null};
  }

  NativeRow _note(NativeSettingsData data, String id, String title, String detail, IconData icon, int tint) => {
    ...data.info(id, title, detail),
    'icon': icon.codePoint,
    'tint': tint,
    'detailColor': tint,
  };

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(connectorAccountsProvider);
    ref.watch(connectorAccountOpsProvider);
    final watchedRowApi = ref.watch(mcpServerRowApiProvider);
    final ticket = _ticket();
    final http = _transport == McpTransport.streamableHttp;
    final existing = widget.existing;
    final editable = _actionOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final clean = _signature() == _clean;

    VoidCallback? guarded(VoidCallback run) => editable
        ? () {
            if (_actionOwns(ticket)) run();
          }
        : null;

    if (!_routeOwns(ticket.route) || ticket.route.client == null) {
      groups.add(
        data.group('mcp-state', '', [
          _note(
            data,
            'mcp-unavailable',
            l10n.commonEngineUnreachable,
            l10n.voiceScribeHostChanged,
            AppIcons.error,
            danger,
          ),
        ]),
      );
      groups.add(
        data.group('mcp-actions', '', [
          data.link('mcp-save', l10n.engineProviderWaitingEngine, null),
          data.link('mcp-cancel', l10n.commonCancel, _cancel),
        ]),
      );
    } else {
      groups.add(
        data.group('mcp-basic', '', [
          _draftRow(
            data,
            ticket,
            'mcp-name',
            l10n.commonName,
            _name,
            (value) => _editField(_F.name, _name, value),
            hint: 'my-server',
            helper: _editing ? l10n.mcpNameFixed : l10n.mcpNameHint,
            editable: !_editing,
            error: _errors[_F.name],
            mono: true,
          ),
          _radio(
            data,
            'mcp-transport-http',
            l10n.mcpTransportHttp,
            http,
            guarded(() => _editRows(() => _transport = McpTransport.streamableHttp)),
          ),
          _radio(
            data,
            'mcp-transport-stdio',
            l10n.mcpTransportStdio,
            !http,
            guarded(() => _editRows(() => _transport = McpTransport.stdio)),
          ),
        ]),
      );

      if (http) {
        groups.add(
          data.group('mcp-remote', '', [
            _draftRow(
              data,
              ticket,
              'mcp-url',
              l10n.mcpUrl,
              _url,
              (value) => _editField(_F.url, _url, value),
              hint: 'https://example.com/mcp',
              error: _errors[_F.url],
              mono: true,
            ),
          ]),
        );
        groups.add(
          data.group('mcp-auth-group', l10n.mcpAuth, [
            _radio(
              data,
              'mcp-auth-none',
              l10n.mcpAuthNone,
              _auth == McpAuthentication.none,
              guarded(() => _editRows(() => _auth = McpAuthentication.none)),
            ),
            _radio(
              data,
              'mcp-auth-token',
              l10n.mcpAuthToken,
              _auth == McpAuthentication.token,
              guarded(() => _editRows(() => _auth = McpAuthentication.token)),
            ),
            _radio(
              data,
              'mcp-auth-oauth',
              'OAuth',
              _auth == McpAuthentication.oauth,
              guarded(() => _editRows(() => _auth = McpAuthentication.oauth)),
            ),
            if (_auth == McpAuthentication.token)
              {
                ...data.link(
                  'mcp-token',
                  l10n.mcpToken,
                  guarded(() => unawaited(_editToken(ticket))),
                  detail: [
                    if (_token.text.isNotEmpty)
                      '••••'
                    else if (_initial.tokenRef != null)
                      '••••••••'
                    else
                      l10n.commonNotSet,
                    if (_initial.tokenRef != null) l10n.mcpSecretKept,
                    ?_errors[_F.token],
                  ].join('\n'),
                ),
                'icon': AppIcons.apiKey.codePoint,
                if (_errors[_F.token] != null) 'detailColor': danger,
              },
            if (_auth == McpAuthentication.oauth) ...[
              _draftRow(
                data,
                ticket,
                'mcp-client-id',
                l10n.mcpClientId,
                _clientId,
                (value) => _editPlain(_clientId, value),
                mono: true,
              ),
              _draftRow(
                data,
                ticket,
                'mcp-scope',
                l10n.mcpScope,
                _scope,
                (value) => _editPlain(_scope, value),
                mono: true,
              ),
              data.info('mcp-oauth-help', l10n.mcpOAuthHelp, ''),
            ],
          ]),
        );
      } else {
        groups.add(
          data.group('mcp-local', '', [
            _draftRow(
              data,
              ticket,
              'mcp-command',
              l10n.mcpCommand,
              _command,
              (value) => _editField(_F.command, _command, value),
              hint: 'npx',
              error: _errors[_F.command],
              mono: true,
            ),
            for (final (index, arg) in _args.indexed) ...[
              _draftRow(data, ticket, 'mcp-arg-$index', l10n.mcpArg(index + 1), arg, (value) {
                if (_actionOwns(ticket)) {
                  _editPlain(arg, value);
                }
              }, mono: true),
              data.link('mcp-arg-delete-$index', l10n.commonDelete, guarded(() => _removeArg(ticket, index))),
            ],
            data.link('mcp-arg-add', l10n.mcpArgAdd, guarded(() => _addArg(ticket))),
            _draftRow(
              data,
              ticket,
              'mcp-cwd',
              l10n.mcpCwd,
              _cwd,
              (value) => _editPlain(_cwd, value),
              hint: l10n.mcpCwdHint,
              mono: true,
            ),
          ]),
        );
      }

      // Its grant, once saved with OAuth: connect here or on the connectors page.
      if (existing case final existing? when _initial.auth == McpAuthentication.oauth)
        if (ticket.accountList case final accounts? when accounts.isNotEmpty) {
          final rows = <NativeRow>[];
          final mine = ref.read(connectorAccountOpsProvider);
          for (final (index, account) in accounts.indexed) {
            if (account == null) continue;
            final phase = account.phase ?? 'checking';
            final status = _accountText(account.display['badge'] ?? account.display['status']);
            final detail = _accountText(account.display['detail']);
            final failure = account.display['failure'] is Map
                ? _accountText((account.display['failure'] as Map)['text'])
                : '';
            final notice = account.resultNotice?.resolve(AppLocale.current.languageCode) ?? '';
            final title = _accountText(account.copy['title']);
            rows.add(
              data.info(
                'mcp-account-$index',
                title.isEmpty ? account.key : title,
                [
                  _accountText(account.copy['hint']),
                  status,
                  detail,
                  failure,
                  notice,
                ].where((part) => part.isNotEmpty).join('\n'),
              ),
            );
            final buttons = account.display['buttons'] is List ? account.display['buttons'] as List : const [];
            for (final (buttonIndex, button) in buttons.indexed) {
              if (button is! Map || button['command'] is! Map) continue;
              if ((button['command'] as Map)['kind'] == 'open') continue;
              rows.add(
                data.link(
                  'mcp-account-action-$index-$buttonIndex',
                  _accountText(button['label']),
                  guarded(() => unawaited(_accountButton(ticket, index, buttonIndex))),
                  detail: phase,
                ),
              );
            }
            if (mine[account.key] == account.operationId &&
                phase != 'connected' &&
                !buttons.any(
                  (button) =>
                      button is Map && button['command'] is Map && (button['command'] as Map)['kind'] == 'cancel',
                ))
              rows.add(
                data.link(
                  'mcp-account-cancel-$index',
                  l10n.commonCancel,
                  guarded(() => unawaited(_accountButton(ticket, index, -1))),
                ),
              );
            final notes = account.display['notes'] is List ? account.display['notes'] as List : const [];
            for (final (noteIndex, note) in notes.indexed) {
              if (note is! Map) continue;
              rows.add(data.info('mcp-account-note-$index-$noteIndex', _accountText(note['text']), ''));
              if (note['button'] is Map)
                rows.add(
                  data.link(
                    'mcp-account-note-action-$index-$noteIndex',
                    _accountText((note['button'] as Map)['label']),
                    guarded(() => unawaited(_accountNote(ticket, index, noteIndex))),
                  ),
                );
            }
          }
          groups.add(data.group('mcp-account-group', l10n.mcpSignIn, rows));
        }

      List<NativeRow> pairRows(List<_Pair> pairs, String kind, String addLabel, {required bool autoSecret}) => [
        for (final (index, pair) in pairs.indexed) ...[
          data.link(
            'mcp-$kind-$index',
            pair.key.text.trim().isEmpty ? l10n.commonName : pair.key.text.trim(),
            guarded(() => unawaited(_editPair(ticket, pairs, index))),
            detail: [
              if (pair.value.text.isNotEmpty || pair.ref != null) '••••' else l10n.commonNotSet,
              if (pair.secret) l10n.mcpRowSecret,
              if (pair.secret && pair.ref != null) l10n.mcpSecretKept,
            ].join('\n'),
          ),
          <String, Object?>{
            ...data.switchRow(
              'mcp-$kind-secret-$index',
              l10n.mcpRowSecret,
              '',
              pair.secret,
              editable ? (value) async => _togglePair(ticket, pairs, index, value) : null,
            ),
          },
          data.link('mcp-$kind-delete-$index', l10n.commonDelete, guarded(() => _removePair(ticket, pairs, index))),
        ],
        data.link('mcp-$kind-add', addLabel, guarded(() => unawaited(_addPair(ticket, pairs, autoSecret: autoSecret)))),
      ];

      if (http)
        groups.add(
          data.group(
            'mcp-header-group',
            l10n.mcpHeaders,
            pairRows(_headers, 'header', l10n.mcpHeaderAdd, autoSecret: false),
          ),
        );
      if (!http)
        groups.add(data.group('mcp-env-group', l10n.mcpEnv, pairRows(_env, 'env', l10n.mcpEnvAdd, autoSecret: true)));

      if (existing != null && existing.state == 'on' && watchedRowApi != null) {
        groups.add(
          data.group('mcp-advanced-group', '', [
            data.link(
              'mcp-advanced',
              l10n.mcpAdvanced,
              editable && clean ? guarded(() => unawaited(_openAdvanced(ticket))) : null,
              detail: l10n.mcpAdvancedHint,
            ),
          ]),
        );
      }
      if (existing != null && existing.state == 'on') {
        groups.add(
          data.group('mcp-probe-group', '', [
            data.link(
              'mcp-probe',
              l10n.connectorsProbe,
              editable && clean
                  ? guarded(
                      () => probeMcpServer(
                        context,
                        ticket.route.client!,
                        existing.name,
                        active: () => _actionOwns(ticket),
                      ),
                    )
                  : null,
            ),
            data.link(
              'mcp-restart',
              l10n.connectorsRestart,
              editable && clean
                  ? guarded(
                      () => restartMcpServer(
                        context,
                        ticket.route.client!,
                        existing.name,
                        active: () => _actionOwns(ticket),
                      ),
                    )
                  : null,
            ),
          ]),
        );
      }
      if (existing != null && existing.inherited) {
        groups.add(data.group('mcp-inherited', '', [data.info('mcp-inherited-note', l10n.mcpInheritedNote, '')]));
      }
      if (_formError case final error?) {
        groups.add(
          data.group('mcp-error-group', '', [
            _note(data, 'mcp-error', l10n.commonSaveFailed, error, AppIcons.error, danger),
          ]),
        );
      }
      groups.add(
        data.group('mcp-actions', '', [
          {
            ...data.link(
              'mcp-save',
              _saving ? l10n.engineProviderSaving : l10n.commonSave,
              guarded(() => unawaited(_save(ticket))),
              detail: _saving ? l10n.commonInProgress : null,
            ),
            'icon': AppIcons.done.codePoint,
          },
          data.link('mcp-cancel', l10n.commonCancel, _cancel),
          if (existing != null && !existing.inherited)
            data.link(
              'mcp-delete',
              l10n.mcpDelete,
              guarded(() => unawaited(_delete(ticket))),
              detail: _deleting ? l10n.commonInProgress : null,
            ),
        ]),
      );
    }

    return DiscardGuard(
      listenable: _edits,
      isDirty: () => !_busy && _signature() != _clean,
      child: NativeSettingsPage(
        title: existing?.name ?? l10n.mcpAddTitle,
        subtitle: existing == null ? null : l10n.connectorsServers,
        data: data,
        groups: groups,
        scope: (
          ticket.route,
          ticket.revision,
          ticket.signature,
          ticket.saving,
          ticket.deleting,
          ticket.overlay,
          ticket.dialogOpen,
          ticket.childOpen,
          ticket.baseId,
          ticket.accounts,
          ticket.accountList,
          _errors,
          _formError,
          _validationTarget,
          clean,
          watchedRowApi != null,
        ),
        targetRow: _validationTarget ?? (_formError == null ? null : 'mcp-error'),
        onCancel: _cancel,
      ),
    );
  }
}
