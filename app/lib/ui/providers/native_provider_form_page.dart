// Android mirror of ProviderFormPage. Dart owns the complete provider draft,
// validation, headers/key dialogs, model routes, discovery, discard guard and
// save RPC. Kotlin only renders settings rows under stable positional ids. Key
// and header values never enter the native model, even as draft values.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart' show mapEquals;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/providers_state.dart';
import '../../state/read_list_cache.dart';
import '../../state/read_list_identity.dart';
import '../common/app_dialog.dart';
import '../common/discard_guard.dart';
import '../common/field_paste.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'provider_form_page.dart' show providerModelDefaults, showModelPicker, showProviderManualModel;
import 'provider_model_page.dart';
import 'provider_widgets.dart';

typedef _FormRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
  ProviderBackend? backend,
  ProviderActions actions,
});

typedef _FormTicket = ({
  _FormRouteTicket route,
  AsyncValue<ProvidersSnapshot?> async,
  ProvidersSnapshot? snapshot,
  bool readOnly,
  int revision,
  String signature,
  bool saving,
  bool discovering,
  int overlay,
  CustomProvider? editing,
});

enum _F { baseUrl, key, headers, models }

class _HeaderDraft {
  _HeaderDraft(this.name, this.value, {this.locked = false});

  final bool locked;
  String name;
  String value;
}

/// The native Android add/edit form. The public ProviderFormPage dispatches
/// here without retaining a Flutter fallback.
class NativeProviderFormPage extends ConsumerStatefulWidget {
  const NativeProviderFormPage({super.key, this.existing});

  final CustomProvider? existing;

  @override
  ConsumerState<NativeProviderFormPage> createState() => _NativeProviderFormPageState();
}

class _NativeProviderFormPageState extends ConsumerState<NativeProviderFormPage>
    with FieldPaste<NativeProviderFormPage> {
  late final _name = TextEditingController(text: widget.existing?.displayName ?? '');
  late final _baseUrl = TextEditingController(text: widget.existing?.baseUrl ?? '');
  final _key = TextEditingController();
  late ProviderApi _api = widget.existing?.api ?? ProviderApi.openaiCompletions;
  late List<ProviderModelSpec> _models = [...?widget.existing?.models];
  late final _headers = [
    for (final entry in (widget.existing?.headers ?? const <String, String>{}).entries)
      _HeaderDraft(entry.key, entry.value, locked: isReservedProviderHeader(entry.key)),
  ];
  bool _headersOpen = false;

  /// A create whose profile succeeded but whose key failed becomes an edit on
  /// retry, exactly as in the original form.
  late CustomProvider? _editing = widget.existing;
  bool _saving = false;
  bool _discovering = false;
  bool _obscure = true;
  bool _overlayOpen = false;
  bool _childOpen = false;
  int _overlay = 0;
  int _generation = 0;
  int _revision = 0;
  Route<dynamic>? _route;
  final _ownedOverlays = <Route<dynamic>>{};

  Map<_F, String> _errors = const {};
  String? _modelsError;
  String? _baseUrlNote;
  String? _formError;
  String? _validationTarget;

  late final Listenable _edits = Listenable.merge([_name, _baseUrl, _key]);
  late String _clean;

  bool get _isEdit => _editing != null;
  bool get _busy => _saving || _discovering || _overlayOpen || _childOpen;

  @override
  void initState() {
    super.initState();
    _clean = _signature();
    // A -> B -> A retires A's first callbacks too, even if the same client
    // object returns. The live read connection is observed independently.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(providerBackendProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
  }

  @override
  void didUpdateWidget(NativeProviderFormPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.existing, widget.existing)) _retire();
  }

  @override
  void dispose() {
    _generation++;
    cancelPaste();
    _name.dispose();
    _baseUrl.dispose();
    _key.dispose();
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    final overlays = _ownedOverlays.toList(growable: false);
    _ownedOverlays.clear();
    _generation++;
    _revision++;
    _overlay++;
    _saving = false;
    _discovering = false;
    _overlayOpen = false;
    _childOpen = false;
    _errors = const {};
    _modelsError = null;
    _baseUrlNote = null;
    _formError = null;
    _validationTarget = null;
    _closeOverlays(overlays);
  }

  void _closeOverlays(List<Route<dynamic>> overlays) {
    if (overlays.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted) return;
      for (final overlay in overlays) {
        if (overlay.isActive) navigator.removeRoute(overlay);
      }
    });
  }

  void _ownOverlay(Route<dynamic>? route) {
    if (!mounted || route == null || identical(route, _route)) return;
    _ownedOverlays.add(route);
  }

  void _releaseOverlay(Route<dynamic>? route) {
    if (route != null) _ownedOverlays.remove(route);
  }

  bool _routeOwns(_FormRouteTicket ticket) {
    if (!mounted ||
        ticket.generation != _generation ||
        !identical(ticket.route, _route) ||
        !identical(_route, ModalRoute.of(context)) ||
        ticket.route?.isActive != true ||
        ticket.host != ref.read(activeHostProvider) ||
        !identical(ref.read(activeConnectionProvider).value, ticket.connection) ||
        !identical(ref.read(readListLiveConnectionProvider), ticket.liveConnection) ||
        !identical(ref.read(activeConnectionProvider).value?.client, ticket.client) ||
        !identical(ref.read(readListLiveConnectionProvider)?.client, ticket.client) ||
        !identical(ref.read(providerBackendProvider), ticket.backend) ||
        !identical(ref.read(providerActionsProvider), ticket.actions)) {
      return false;
    }
    return true;
  }

  _FormRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    backend: ref.read(providerBackendProvider),
    actions: ref.read(providerActionsProvider),
  );

  _FormTicket _ticket(AsyncValue<ProvidersSnapshot?> async, bool readOnly) => (
    route: _routeTicket(),
    async: async,
    snapshot: async.value,
    readOnly: readOnly,
    revision: _revision,
    signature: _signature(),
    saving: _saving,
    discovering: _discovering,
    overlay: _overlay,
    editing: _editing,
  );

  /// Shared target/snapshot/edit fence for row callbacks and returning overlays.
  bool _baseOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      identical(ref.read(customProvidersProvider), ticket.async) &&
      identical(ref.read(customProvidersProvider).value, ticket.snapshot) &&
      ref.read(providerListViewProvider).readOnly == ticket.readOnly &&
      _revision == ticket.revision &&
      _signature() == ticket.signature &&
      _overlay == ticket.overlay &&
      identical(_editing, ticket.editing);

  bool _actionOwns(_FormTicket ticket) =>
      _baseOwns(ticket) && !_busy && !_saving && !_discovering && _route?.isCurrent == true;

  bool _headerToggleOwns(_FormTicket ticket) => _baseOwns(ticket) && _route?.isCurrent == true;

  /// A returning overlay has already consumed its token. Callers additionally
  /// compare that token so an older result cannot land in a newer overlay.
  bool _resultOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      identical(ref.read(customProvidersProvider), ticket.async) &&
      identical(ref.read(customProvidersProvider).value, ticket.snapshot) &&
      ref.read(providerListViewProvider).readOnly == ticket.readOnly &&
      _revision == ticket.revision &&
      _signature() == ticket.signature &&
      identical(_editing, ticket.editing);

  bool _writable(AsyncValue<ProvidersSnapshot?> async, ReadListView<CachedProviders> view) {
    final existing = _editing;
    return ref.read(providerBackendProvider) != null &&
        view.authoritative &&
        !view.readOnly &&
        async.value?.writable != false &&
        (existing == null || existing.editable) &&
        _routeOwns(_routeTicket());
  }

  int _beginOverlay() {
    setState(() {
      _overlayOpen = true;
      _overlay++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() => _overlayOpen = false);
  }

  String _headersSignature() => jsonEncode([
    for (final header in _headers) [header.name, header.value],
  ]);

  bool get _headersEdited =>
      _headersSignature() !=
      jsonEncode([
        for (final entry in (_editing?.headers ?? const <String, String>{}).entries) [entry.key, entry.value],
      ]);

  String? _headersError() {
    // An unrelated edit must neither rewrite nor reject stored legacy fields.
    if (!_headersEdited) return null;
    return providerHeadersError([
      for (final header in _headers)
        if (!header.locked) MapEntry(header.name, header.value),
    ]);
  }

  Map<String, String>? _headersForRequest() {
    if (!_headersEdited) return null;
    final headers = {
      for (final header in _headers)
        if (header.name.trim().isNotEmpty) (header.locked ? header.name : header.name.trim()): header.value,
    };
    return mapEquals(headers, _editing?.headers ?? const {}) ? null : headers;
  }

  String _baseUrlForRequest(String raw, ProviderApi api) {
    final existing = _editing;
    if (existing != null && existing.api == api && existing.baseUrl == raw) return raw;
    return normalizeBaseUrl(raw, api);
  }

  String _signature() => jsonEncode([
    _name.text,
    _baseUrl.text,
    _key.text,
    _api.name,
    _headersSignature(),
    [for (final model in _models) model.toJson()],
  ]);

  void _edit(VoidCallback edit) {
    setState(() {
      edit();
      _revision++;
    });
  }

  void _clear(_F field) {
    if (_errors.containsKey(field) || _formError != null) {
      setState(() {
        _errors = {..._errors}..remove(field);
        _formError = null;
        _validationTarget = null;
      });
    }
  }

  void _showErrors(Map<_F, String> errors) {
    setState(() {
      _errors = errors;
      if (errors.containsKey(_F.headers)) _headersOpen = true;
      _validationTarget = errors.containsKey(_F.baseUrl)
          ? 'provider-form-url'
          : errors.containsKey(_F.key)
          ? 'provider-form-key'
          : errors.containsKey(_F.headers)
          ? 'provider-form-headers'
          : errors.containsKey(_F.models)
          ? 'provider-form-models'
          : null;
    });
  }

  void _editName(_FormTicket ticket, String value) {
    if (!_actionOwns(ticket)) return;
    _edit(() => _name.text = value.characters.take(32).toString());
  }

  void _editUrl(_FormTicket ticket, String value) {
    if (!_actionOwns(ticket)) return;
    _edit(() {
      _baseUrl.text = value;
      _baseUrlNote = null;
    });
    _clear(_F.baseUrl);
  }

  void _pickApi(_FormTicket ticket, ProviderApi api) {
    if (!_actionOwns(ticket) || _api == api) return;
    _edit(() => _api = api);
  }

  Future<void> _paste(TextEditingController editor, _FormTicket ticket, int overlay) async {
    if (!mounted || !_overlayOpen || overlay != _overlay || !_resultOwns(ticket)) return;
    final text = normalizeProviderKey(await readClipboard() ?? '');
    if (text.isEmpty || !mounted || !_overlayOpen || overlay != _overlay || !_resultOwns(ticket)) return;
    editor.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
  }

  Future<void> _clearKey(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    _edit(() => _key.clear());
    _clear(_F.key);
  }

  /// API Key editing stays in Flutter: masking, paste and cancel restoration
  /// retain the original TextField behaviour. Empty means keep the stored key.
  Future<void> _editKey(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    final editor = TextEditingController(text: _key.text);
    var masked = _obscure;
    String? error;
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          if (overlay == _overlay) _ownOverlay(route);
        },
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) {
            dialogRoute = ModalRoute.of(dialog);
            return AlertDialog(
              title: const Text('API Key'),
              content: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    TextField(
                      controller: editor,
                      autofocus: true,
                      autocorrect: false,
                      enableSuggestions: false,
                      enableIMEPersonalizedLearning: false,
                      keyboardType: TextInputType.visiblePassword,
                      obscureText: masked,
                      obscuringCharacter: '•',
                      onChanged: (_) {
                        if (error != null) show(() => error = null);
                      },
                      decoration: InputDecoration(
                        hintText: _storedKey(ticket) ? '••••••••' : 'sk-…',
                        errorText: error,
                        suffixIcon: IconButton(
                          tooltip: masked ? l10n.engineFieldShow : l10n.commonHide,
                          icon: Icon(masked ? AppIcons.showSecret : AppIcons.hideSecret, size: 20),
                          onPressed: () => show(() {
                            masked = !masked;
                            _obscure = masked;
                          }),
                        ),
                      ),
                    ),
                    const SizedBox(height: 8),
                    Align(
                      alignment: Alignment.centerRight,
                      child: TextButton(
                        onPressed: () => unawaited(_paste(editor, ticket, overlay)),
                        child: Text(l10n.commonPaste),
                      ),
                    ),
                  ],
                ),
              ),
              actions: [
                TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
                FilledButton(
                  onPressed: () {
                    final value = normalizeProviderKey(editor.text);
                    final invalid = providerKeyError(value, required: false);
                    if (invalid != null) {
                      show(() => error = invalid);
                      return;
                    }
                    Navigator.pop(dialog, true);
                  },
                  child: Text(l10n.commonSave),
                ),
              ],
            );
          },
        ),
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (accepted != true || overlay != _overlay || !_resultOwns(ticket) || !_routeOwns(ticket.route)) {
        return;
      }
      _edit(() => _key.text = normalizeProviderKey(editor.text));
      _clear(_F.key);
    } finally {
      _releaseOverlay(dialogRoute);
      disposeDialogControllers(dialogRoute, [editor]);
      _endOverlay(overlay);
    }
  }

  bool _storedKey(_FormTicket ticket) {
    final provider = _editing;
    if (provider == null) return false;
    return ticket.snapshot?.keyStored(provider) ?? provider.apiKeyEnv != null;
  }

  Future<void> _editHeader(_FormTicket ticket, int index) async {
    if (!_actionOwns(ticket) || index < 0 || index >= _headers.length) return;
    final header = _headers[index];
    if (header.locked) return;
    final l10n = context.l10n;
    final name = TextEditingController(text: header.name);
    final value = TextEditingController(text: header.value);
    String? error;
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        onRouteChanged: (route, _) {
          if (overlay == _overlay) _ownOverlay(route);
        },
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) {
            dialogRoute = ModalRoute.of(dialog);
            return AlertDialog(
              title: Text(l10n.engineProviderHeaders),
              content: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(l10n.engineProviderHeadersWarning),
                    const SizedBox(height: 12),
                    TextField(
                      controller: name,
                      autocorrect: false,
                      enableSuggestions: true,
                      decoration: InputDecoration(
                        hintText: 'x-opencode-session',
                        labelText: l10n.engineProviderHeaderName,
                        errorText: error,
                      ),
                      onChanged: (_) {
                        if (error != null) show(() => error = null);
                      },
                    ),
                    const SizedBox(height: 8),
                    TextField(
                      controller: value,
                      autocorrect: false,
                      enableSuggestions: true,
                      decoration: InputDecoration(labelText: l10n.engineProviderHeaderValue),
                    ),
                  ],
                ),
              ),
              actions: [
                TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
                FilledButton(
                  onPressed: () {
                    final invalid = providerHeadersError([MapEntry(name.text, value.text)]);
                    if (invalid != null) {
                      show(() => error = invalid);
                      return;
                    }
                    Navigator.pop(dialog, true);
                  },
                  child: Text(l10n.commonSave),
                ),
              ],
            );
          },
        ),
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (accepted != true || overlay != _overlay || !_resultOwns(ticket)) return;
      if (index < 0 || index >= _headers.length || !identical(_headers[index], header)) return;
      _edit(() {
        header.name = name.text;
        header.value = value.text;
      });
      _clear(_F.headers);
    } finally {
      _releaseOverlay(dialogRoute);
      disposeDialogControllers(dialogRoute, [name, value]);
      _endOverlay(overlay);
    }
  }

  Future<void> _addHeader(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final header = _HeaderDraft('', '');
    _edit(() => _headers.add(header));
    // The newly appended row has a new stable positional id.
    await _editHeader(
      _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly),
      _headers.length - 1,
    );
  }

  void _removeHeader(_FormTicket ticket, int index) {
    if (!_actionOwns(ticket) || index < 0 || index >= _headers.length || _headers[index].locked) return;
    _edit(() => _headers.removeAt(index));
    _clear(_F.headers);
  }

  void _toggleHeaders(_FormTicket ticket) {
    if (!_headerToggleOwns(ticket)) return;
    setState(() => _headersOpen = !_headersOpen);
  }

  Future<void> _discover(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final l10n = context.l10n;
    final key = normalizeProviderKey(_key.text);
    final errors = <_F, String>{
      _F.baseUrl: ?baseUrlError(_baseUrl.text),
      _F.key: ?(!_isEdit && key.isEmpty ? l10n.engineProviderKeyFirst : providerKeyError(key, required: false)),
      _F.headers: ?_headersError(),
    };
    _showErrors(errors);
    if (errors.isNotEmpty) return;
    final api = _api;
    final url = _baseUrlForRequest(_baseUrl.text, api);
    final headers = _headersForRequest();
    var operation = _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly);
    ModalRoute<dynamic>? pickerRoute;
    if (!_actionOwns(operation)) return;
    setState(() {
      _discovering = true;
      _modelsError = null;
      _baseUrlNote = null;
      _revision++;
    });
    operation = _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly);
    try {
      final result = await ticket.route.actions.discover(
        api: api,
        baseUrl: url,
        apiKey: key,
        existingId: _editing?.id,
        headers: headers,
      );
      if (!mounted || !_baseOwns(operation) || !_discovering || ticket.route.route?.isCurrent != true) return;
      if (result.baseUrl != url) {
        _edit(() {
          _baseUrl.text = result.baseUrl;
          _baseUrlNote = l10n.engineProviderCompletedUrl(result.baseUrl);
        });
      }
      operation = _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly);
      if (result.models.isEmpty) {
        setState(() => _modelsError = l10n.engineProviderNoDiscoveredModels);
        return;
      }
      final overlay = _beginOverlay();
      operation = _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly);
      final picked = await showModelPicker(
        context,
        candidates: result.models,
        added: {for (final model in _models) model.id},
        onRouteChanged: (route, _) {
          if (overlay == _overlay) {
            pickerRoute = route;
            _ownOverlay(route);
          }
        },
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (picked == null || picked.isEmpty || overlay != _overlay || !_resultOwns(operation)) {
        return;
      }
      _edit(() {
        _models = [..._models, for (final model in picked) providerModelDefaults(model.toSpec())];
        _errors = {..._errors}..remove(_F.models);
        _validationTarget = null;
      });
    } catch (error) {
      if (_baseOwns(operation)) setState(() => _modelsError = describeProviderError(error));
    } finally {
      _releaseOverlay(pickerRoute);
      if (mounted && _routeOwns(ticket.route) && _discovering) {
        setState(() {
          _discovering = false;
          _revision++;
        });
      }
    }
  }

  Future<void> _addModel(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final overlay = _beginOverlay();
    ModalRoute<dynamic>? dialogRoute;
    try {
      final id = await showProviderManualModel(
        context,
        taken: {for (final model in _models) model.id},
        onRouteChanged: (route, _) {
          if (overlay == _overlay) {
            dialogRoute = route;
            _ownOverlay(route);
          }
        },
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (id == null || overlay != _overlay || !_resultOwns(ticket)) return;
      if (modelIdError(id, {for (final model in _models) model.id}) != null) return;
      _edit(() {
        _models = [..._models, providerModelDefaults(ProviderModelSpec(id: id.trim()))];
        _errors = {..._errors}..remove(_F.models);
        _validationTarget = null;
      });
    } finally {
      _releaseOverlay(dialogRoute);
      _endOverlay(overlay);
    }
  }

  void _removeModel(_FormTicket ticket, ProviderModelSpec model) {
    if (!_actionOwns(ticket)) return;
    _edit(() => _models = [..._models]..remove(model));
  }

  Future<void> _editModel(_FormTicket ticket, ProviderModelSpec model) async {
    if (!_actionOwns(ticket)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final overlay = _beginOverlay();
    setState(() => _childOpen = true);
    final childRoute = MaterialPageRoute<ProviderModelSpec>(
      builder: (_) => ProviderModelPage(model: model, defaults: _editing?.defaults ?? const ModelDefaults()),
    );
    _ownOverlay(childRoute);
    try {
      final edited = await Navigator.of(context).push(childRoute);
      if (!mounted) return;
      if (overlay != _overlay) return;
      _endOverlay(overlay);
      setState(() => _childOpen = false);
      if (edited == null ||
          edited.id != model.id ||
          overlay != _overlay ||
          !_resultOwns(ticket) ||
          ticket.route.route?.isCurrent != true) {
        return;
      }
      _edit(() => _models = [for (final current in _models) current.id == model.id ? edited : current]);
    } finally {
      _releaseOverlay(childRoute);
      _endOverlay(overlay);
      if (mounted && overlay == _overlay) setState(() => _childOpen = false);
    }
  }

  bool _saveOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      _revision == ticket.revision &&
      _signature() == ticket.signature &&
      _overlay == ticket.overlay &&
      identical(_editing, ticket.editing) &&
      _saving &&
      !_discovering &&
      !_overlayOpen &&
      !_childOpen;

  Future<void> _save(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final l10n = context.l10n;
    final key = normalizeProviderKey(_key.text);
    final errors = <_F, String>{
      _F.baseUrl: ?baseUrlError(_baseUrl.text),
      _F.key: ?providerKeyError(key, required: !_isEdit),
      _F.headers: ?_headersError(),
      if (_models.isEmpty) _F.models: l10n.engineProviderNeedModel,
    };
    setState(() => _formError = null);
    _showErrors(errors);
    if (errors.isNotEmpty) return;
    final draft = ProviderDraft(
      name: _name.text,
      api: _api,
      baseUrl: _baseUrlForRequest(_baseUrl.text, _api),
      apiKey: key,
      models: _models,
      headers: _headersForRequest(),
    );
    var operation = _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly);
    if (!_actionOwns(operation)) return;
    setState(() {
      _saving = true;
      _revision++;
    });
    operation = _ticket(ref.read(customProvidersProvider), ref.read(providerListViewProvider).readOnly);
    try {
      final id = await operation.route.actions.save(draft, existing: _editing);
      if (!mounted || !_saveOwns(operation)) return;
      Feel.finished();
      final route = _route;
      if (route == null || !route.isActive) return;
      if (route.isCurrent) {
        Navigator.of(context).pop(id);
      } else {
        Navigator.of(context).removeRoute(route, id);
      }
    } on ProviderFailure catch (failure) {
      if (!mounted || !_saveOwns(operation)) return;
      setState(() {
        _formError = failure.message;
        if (failure.savedId case final id?) {
          _editing = CustomProvider(
            id: id,
            displayName: draft.effectiveName,
            api: draft.api,
            baseUrl: draft.baseUrl,
            models: draft.models,
            headers: draft.headers ?? operation.editing?.headers ?? const {},
            apiKeyEnv: operation.editing?.keyRef ?? deriveProviderKeyRef(id),
          );
        }
      });
    } catch (error) {
      if (!mounted || !_saveOwns(operation)) return;
      setState(() => _formError = l10n.engineProviderSaveFailed(describeProviderError(error)));
    } finally {
      // A successful save is about to pop; only the owning operation may clear
      // busy. A retired/late result never touches a replacement form.
      if (mounted &&
          _routeOwns(operation.route) &&
          _revision == operation.revision &&
          _signature() == operation.signature &&
          _overlay == operation.overlay &&
          _saving) {
        setState(() => _saving = false);
      }
    }
  }

  void _cancel() {
    if (!mounted) return;
    Navigator.of(context).maybePop();
  }

  NativeRow _draft(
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
    final enabled = editable && _writable(ticket.async, ref.watch(providerListViewProvider)) && _actionOwns(ticket);
    if (enabled) {
      data.actions[id] = (value) {
        if (value is String) edit(value);
      };
    }
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': controller.text,
      'enabled': enabled,
      'hint': ?hint,
      if (id == 'provider-form-name') 'maxChars': 32,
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

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    final backend = ref.watch(providerBackendProvider);
    final async = ref.watch(customProvidersProvider);
    final view = ref.watch(providerListViewProvider);
    final ticket = _ticket(async, view.readOnly);
    final editable = _writable(async, view);
    final idle = editable && _actionOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final muted = Theme.of(context).colorScheme.outline.toARGB32();
    final storedKey = _storedKey(ticket);
    final anthropic = _api == ProviderApi.anthropicMessages;
    final modelsMessage = _errors[_F.models] ?? _modelsError;

    NativeRow info(String id, String title, [String detail = '']) => data.info(id, title, detail);
    NativeRow note(String id, String title, [String detail = '', IconData? icon, int? tint]) => {
      ...info(id, title, detail),
      if (icon != null) 'icon': icon.codePoint,
      if (tint != null) 'tint': tint,
    };
    VoidCallback? guarded(VoidCallback run) => idle ? run : null;
    VoidCallback? guardedHeader(VoidCallback run) => _headerToggleOwns(ticket) ? run : null;

    if (!_routeOwns(ticket.route) || backend == null) {
      groups.add(
        data.group('provider-form-state', '', [
          note(
            'provider-form-unavailable',
            l10n.commonEngineUnreachable,
            l10n.voiceScribeHostChanged,
            AppIcons.error,
            danger,
          ),
        ]),
      );
      groups.add(
        data.group('provider-form-actions', '', [
          data.link('provider-form-save', l10n.engineProviderWaitingEngine, null),
          data.link('provider-form-cancel', l10n.commonCancel, _cancel),
        ]),
      );
    } else {
      groups.add(
        data.group('provider-form-basic', l10n.engineProviderBasicInfo, [
          _draft(
            data,
            ticket,
            'provider-form-name',
            l10n.commonName,
            _name,
            (value) => _editName(ticket, value),
            hint: l10n.engineProviderNameHint,
            editable: editable,
          ),
          for (final (index, choice) in [
            (ProviderApi.openaiCompletions, 'OpenAI'),
            (ProviderApi.anthropicMessages, 'Anthropic'),
            (ProviderApi.openaiResponses, 'Responses'),
          ].indexed)
            _radio(
              data,
              'provider-form-api-$index',
              choice.$2,
              _api == choice.$1,
              guarded(() => _pickApi(ticket, choice.$1)),
            ),
        ]),
      );

      groups.add(
        data.group('provider-form-connection', l10n.engineProviderConnection, [
          _draft(
            data,
            ticket,
            'provider-form-url',
            'Base URL',
            _baseUrl,
            (value) => _editUrl(ticket, value),
            hint: anthropic ? 'https://api.example.com' : 'https://api.example.com/v1',
            helper: _baseUrlNote,
            editable: editable,
            error: _errors[_F.baseUrl],
            mono: true,
          ),
          {
            ...data.link(
              'provider-form-key',
              'API Key',
              guarded(() => unawaited(_editKey(ticket))),
              detail: _key.text.isNotEmpty
                  ? '••••'
                  : storedKey
                  ? '••••••••'
                  : 'sk-…',
            ),
            'icon': AppIcons.apiKey.codePoint,
            if (_errors[_F.key] != null) 'detailColor': danger,
          },
          if (_key.text.isNotEmpty)
            data.link('provider-form-key-clear', l10n.commonClear, guarded(() => unawaited(_clearKey(ticket)))),
          if (_errors[_F.key] case final error?) note('provider-form-key-error', error, '', AppIcons.error, danger),
          if (storedKey && _errors[_F.key] == null) info('provider-form-key-helper', l10n.engineProviderKeepStoredKey),
        ]),
      );

      final headerRows = <NativeRow>[
        {
          ...data.link(
            'provider-form-headers',
            l10n.engineProviderHeaders,
            guardedHeader(() => _toggleHeaders(ticket)),
          ),
          'icon': (_headersOpen ? AppIcons.collapse : AppIcons.expand).codePoint,
        },
        if (_headersOpen) ...[
          info('provider-form-headers-warning', l10n.engineProviderHeadersWarning),
          if (_errors[_F.headers] case final error?)
            note('provider-form-headers-error', error, '', AppIcons.error, danger),
          for (final (index, header) in _headers.indexed) ...[
            if (header.locked)
              info(
                'provider-form-header-$index',
                header.name,
                '${header.value.isEmpty ? l10n.commonNotSet : '••••'} · ${l10n.engineProviderHeaderLocked}',
              )
            else
              data.link(
                'provider-form-header-$index',
                header.name.isEmpty ? l10n.engineProviderHeaderName : header.name,
                guarded(() => unawaited(_editHeader(ticket, index))),
                detail: header.value.isEmpty ? l10n.commonNotSet : '••••',
              ),
            if (!header.locked)
              data.link(
                'provider-form-header-remove-$index',
                l10n.commonDelete,
                guarded(() => _removeHeader(ticket, index)),
                detail: header.name.isEmpty ? null : header.name,
              ),
          ],
          data.link(
            'provider-form-header-add',
            l10n.engineProviderHeaderAdd,
            guarded(() => unawaited(_addHeader(ticket))),
          ),
        ],
      ];
      groups.add(data.group('provider-form-header-group', '', headerRows));

      groups.add(
        data.group(
          'provider-form-models-group',
          _models.isEmpty ? l10n.engineModelTitle : l10n.engineProviderModelCount(_models.length),
          [
            {
              ...data.link(
                'provider-form-discover',
                _discovering ? l10n.engineProviderFetchingModels : l10n.engineProviderFetchModels,
                guarded(() => unawaited(_discover(ticket))),
              ),
              'icon': AppIcons.fetchModels.codePoint,
            },
            for (final (index, model) in _models.indexed) ...[
              {
                ...data.link(
                  'provider-form-model-$index',
                  model.label,
                  guarded(() => unawaited(_editModel(ticket, model))),
                  detail: switch (modelSummary(context, model, defaults: _editing?.defaults ?? const ModelDefaults())) {
                    '' => null,
                    final summary => summary,
                  },
                ),
                'icon': AppIcons.modelItem.codePoint,
              },
              data.link(
                'provider-form-model-remove-$index',
                l10n.engineFieldRemoveItem(model.id),
                guarded(() => _removeModel(ticket, model)),
                detail: l10n.commonDelete,
              ),
            ],
            {
              ...data.link(
                'provider-form-model-add',
                l10n.engineProviderAddManually,
                guarded(() => unawaited(_addModel(ticket))),
              ),
              'icon': AppIcons.add.codePoint,
            },
            if (modelsMessage != null) note('provider-form-models', modelsMessage, '', AppIcons.error, danger),
          ],
        ),
      );

      if (!editable) {
        groups.add(
          data.group('provider-form-readonly', '', [
            note('provider-form-readonly-note', l10n.engineProvidersReadOnly, '', AppIcons.error, muted),
          ]),
        );
      }
      if (_formError case final error?) {
        groups.add(
          data.group('provider-form-error-group', '', [
            note('provider-form-error', l10n.commonSaveFailed, error, AppIcons.error, danger),
          ]),
        );
      }
      groups.add(
        data.group('provider-form-actions', '', [
          {
            ...data.link(
              'provider-form-save',
              _saving ? l10n.engineProviderSaving : l10n.commonSave,
              guarded(() => unawaited(_save(ticket))),
              detail: _saving ? l10n.commonInProgress : null,
            ),
            'icon': AppIcons.done.codePoint,
          },
          data.link('provider-form-cancel', l10n.commonCancel, _cancel),
        ]),
      );
    }

    return DiscardGuard(
      listenable: _edits,
      isDirty: () => !_saving && _signature() != _clean,
      child: NativeSettingsPage(
        title: _isEdit ? l10n.engineProviderEdit : l10n.engineProviderAdd,
        data: data,
        groups: groups,
        scope: (
          ticket.route,
          ticket.revision,
          ticket.overlay,
          editable,
          _saving,
          _discovering,
          _overlayOpen,
          _headersOpen,
          _headers.length,
          _models.length,
          _key.text.isEmpty,
          storedKey,
          _formError,
          _modelsError,
          _baseUrlNote,
          _errors,
          _validationTarget,
        ),
        targetRow: _validationTarget,
        onCancel: _cancel,
      ),
    );
  }
}
