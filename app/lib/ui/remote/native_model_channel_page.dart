// Android mirror of ModelChannelPage. Dart owns the complete ChannelDraft,
// credential import, validation, model discovery, advanced configuration,
// discard guard and every channel/state call. Kotlin only renders translated
// settings rows under stable positional ids. Keys, header values and extraEnv
// values never enter the native model, even as draft values.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart' hide SettingsSection;
import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_channel_switch.dart';
import '../../state/android_features.dart' show operatingSystemProvider;
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/model_channels_state.dart';
import '../../state/models_state.dart' show modelSelectionScopeProvider;
import '../../state/providers_state.dart' show normalizeProviderKey;
import '../../state/read_list_identity.dart' show readListLiveConnectionProvider;
import '../common/app_dialog.dart';
import '../common/discard_guard.dart';
import '../common/field_paste.dart';
import '../common/masked_text_controller.dart';
import '../providers/provider_form_page.dart' show showModelPicker;
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'channels/channel_bits.dart';
import 'channels/channel_draft.dart';
import 'channels/channel_form_users.dart' show channelDshId;
import 'channels/channel_ops.dart' show removeChannelWithConfirm;
import 'channels/channel_switch_flow.dart';
import 'channels/dsh_credential_picker.dart';

typedef _RouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
  ModelChannelActions actions,
  int channelRevision,
  ModelChannel? channel,
});

typedef _FormTicket = ({
  _RouteTicket route,
  AsyncValue<ModelChannels?> async,
  ModelChannels? snapshot,
  int revision,
  String signature,
  int modelSourceRevision,
  String? credential,
  HostConnection? importHost,
  bool saving,
  bool selecting,
  String? busy,
  int overlay,
});

/// The native Android add/edit form. The public ModelChannelPage dispatches
/// here without retaining a Flutter fallback on Android.
class NativeModelChannelPage extends ConsumerStatefulWidget {
  const NativeModelChannelPage({super.key, this.existing, required this.all, this.forBackend, this.focusPiModel});

  final ModelChannel? existing;
  final ModelChannels all;
  final String? forBackend;
  final String? focusPiModel;

  @override
  ConsumerState<NativeModelChannelPage> createState() => _NativeModelChannelPageState();
}

class _NativeModelChannelPageState extends ConsumerState<NativeModelChannelPage>
    with FieldPaste<NativeModelChannelPage> {
  static const _credentials = MethodChannel('dsh/native/credential_import');
  static const _fallbackLimit = 2;

  late ModelChannel? _channel = widget.existing;
  late final _draft = ChannelDraft(widget.existing);
  late final bool _channelTracked;
  late String _clean;
  var _channelRevision = 0;
  final _staged = <String>{};

  String? _credential;
  HostConnection? _importHost;
  bool _selecting = false;
  String? _busy;
  Object? _busyToken;
  Object? _pasteToken;
  var _saving = false;
  var _sourceLost = false;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _overlayOpen = false;
  var _routeCurrent = true;
  Route<dynamic>? _route;

  String? _badProtocol;
  String? _endpointError;
  String? _keyError;
  String? _modelError;
  String? _error;
  String? _validationTarget;
  var _advancedOpen = false;

  List<String>? _listed;
  String? _listFailure;
  var _listing = false;
  Object? _listingToken;
  ModelChannelTestResult? _probe;
  String? _probeFailure;
  var _probing = false;
  Object? _probeToken;
  var _modelGeneration = 0;
  late int _modelSourceRevision;

  bool get _new => _channel == null;
  bool get _needsKey => _new || !_channel!.hasKey;
  List<ModelChannelTarget> get _targets => widget.all.targets;
  bool get _busyAny =>
      _saving || _selecting || _busy != null || _pasteToken != null || _listing || _probing || _overlayOpen;
  String? get _channelId => _new ? null : _channel!.id;

  /// The saved key is used while none is typed, when the Host still has it.
  String? get _savedChannelId => !_new && _channel!.hasKey ? _channel!.id : null;

  @override
  void initState() {
    super.initState();
    _channelTracked = widget.all.channels.any((channel) => channel.id == widget.existing?.id);
    _clean = _draft.signature();
    _modelSourceRevision = _draft.modelSourceRevision;
    _advancedOpen =
        widget.focusPiModel != null ||
        (widget.existing != null &&
            (widget.existing!.modelSlots.isNotEmpty ||
                widget.existing!.headers.isNotEmpty ||
                widget.existing!.piReasoningModels.isNotEmpty));
    if (_new) {
      for (final target in _targets) {
        final wanted = target.backend == widget.forBackend || (target.many && target.installed);
        if (wanted && _couldServe(target)) _staged.add(target.backend);
      }
    }
    _draft.addListener(_edited);
    // A -> B -> A retires A's first callbacks too, even when the same client
    // object returns. The live read connection is observed independently.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(modelSelectionScopeProvider, (_, _) {
      if (!mounted) return;
      setState(_retireModelSource);
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = _route?.isCurrent ?? true;
    // A field dialog is not a new form generation. Returning from another
    // route is: callbacks captured before it must stay retired.
    if (!_routeCurrent && current && !_overlayOpen) {
      _generation++;
      _revision++;
      _saving = false;
      _selecting = false;
      _busy = null;
      _busyToken = null;
      _pasteToken = null;
      _listing = false;
      _listingToken = null;
      _probing = false;
      _probeToken = null;
      _overlayOpen = false;
    }
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeModelChannelPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.existing, widget.existing) ||
        !identical(oldWidget.all, widget.all) ||
        oldWidget.forBackend != widget.forBackend ||
        oldWidget.focusPiModel != widget.focusPiModel) {
      _retire();
    }
  }

  @override
  void dispose() {
    _generation++;
    cancelPaste();
    _draft.removeListener(_edited);
    _draft.dispose();
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    _sourceLost = true;
    _generation++;
    _revision++;
    _overlay++;
    _saving = false;
    _selecting = false;
    _busy = null;
    _busyToken = null;
    _pasteToken = null;
    _overlayOpen = false;
    _credential = null;
    _importHost = null;
    _staged.clear();
    _errorsClear();
    _retireModelSource();
    setState(() {});
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || route.isCurrent) return;
      navigator.popUntil((candidate) => candidate == route);
    });
  }

  void _errorsClear() {
    _badProtocol = null;
    _endpointError = null;
    _keyError = null;
    _modelError = null;
    _error = null;
    _validationTarget = null;
  }

  bool _couldServe(ModelChannelTarget target) => channelCouldServe(
    target,
    endpoints: _draft.endpointMap,
    transport: _draft.transport,
    models: _draft.models,
    modelSlots: _draft.slotMap,
    piProvider: _draft.piProvider,
  );

  void _edited() {
    if (!mounted) return;
    setState(() {
      _revision++;
      if (_draft.modelSourceRevision != _modelSourceRevision) _retireModelSource();
      _modelSourceRevision = _draft.modelSourceRevision;
      if (_draft.badEndpoint != _badProtocol) _endpointError = null;
      if (_draft.models.isNotEmpty) _modelError = null;
      _error = null;
      _validationTarget = _endpointError != null
          ? 'model-channel-endpoint-${_draft.endpoints.indexWhere((entry) => entry.protocol == _badProtocol)}'
          : _keyError != null
          ? 'model-channel-key'
          : _modelError != null
          ? 'model-channel-models'
          : null;
    });
  }

  void _retireModelSource() {
    _modelGeneration++;
    _listed = null;
    _listFailure = null;
    _listing = false;
    _listingToken = null;
    _probe = null;
    _probeFailure = null;
    _probing = false;
    _probeToken = null;
  }

  void _say(String text) {
    if (!mounted || _sourceLost || ModalRoute.of(context)?.isCurrent == false) return;
    ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));
  }

  bool _sameHost(HostConnection? owner) =>
      mounted &&
      !_sourceLost &&
      owner?.isLocal == true &&
      ref.read(activeHostProvider).isLocal &&
      identical(ref.read(activeConnectionProvider).value, owner);

  bool _credentialHostCurrent(HostConnection? owner, int generation) => generation == _generation && _sameHost(owner);

  _RouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client,
    actions: ref.read(modelChannelActionsProvider),
    channelRevision: _channelRevision,
    channel: _channel,
  );

  _FormTicket _ticket() {
    final async = ref.read(modelChannelsProvider);
    return (
      route: _routeTicket(),
      async: async,
      snapshot: async.value,
      revision: _revision,
      signature: _draft.signature(),
      modelSourceRevision: _draft.modelSourceRevision,
      credential: _credential,
      importHost: _importHost,
      saving: _saving,
      selecting: _selecting,
      busy: _busy,
      overlay: _overlay,
    );
  }

  bool _routeOwns(_RouteTicket ticket) {
    if (!mounted) return false;
    final live = ref.read(readListLiveConnectionProvider);
    return !_sourceLost &&
        ticket.generation == _generation &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, ref.read(activeConnectionProvider).value?.client) &&
        (ticket.liveConnection == null || identical(ticket.liveConnection?.client, ticket.client)) &&
        identical(ticket.actions, ref.read(modelChannelActionsProvider)) &&
        ticket.channelRevision == _channelRevision &&
        identical(ticket.channel, _channel);
  }

  bool _channelListed(ModelChannels? snapshot) {
    if (!_channelTracked) return true;
    final id = _channelId;
    return id != null && snapshot != null && snapshot.channels.any((channel) => channel.id == id);
  }

  /// Shared target/snapshot/edit fence for row callbacks and returning overlays.
  bool _resultOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      identical(ref.read(modelChannelsProvider), ticket.async) &&
      identical(ref.read(modelChannelsProvider).value, ticket.snapshot) &&
      _channelListed(ticket.snapshot) &&
      _revision == ticket.revision &&
      _draft.signature() == ticket.signature &&
      _draft.modelSourceRevision == ticket.modelSourceRevision &&
      _credential == ticket.credential &&
      identical(_importHost, ticket.importHost);

  bool _baseOwns(_FormTicket ticket) =>
      _resultOwns(ticket) &&
      _overlay == ticket.overlay &&
      _saving == ticket.saving &&
      _selecting == ticket.selecting &&
      _busy == ticket.busy;

  bool _actionOwns(_FormTicket ticket) => _baseOwns(ticket) && !_busyAny && _route?.isCurrent == true;

  bool _saveOwns(_FormTicket ticket) =>
      _routeOwns(ticket.route) &&
      _revision == ticket.revision &&
      _draft.signature() == ticket.signature &&
      _draft.modelSourceRevision == ticket.modelSourceRevision &&
      _credential == ticket.credential &&
      identical(_importHost, ticket.importHost) &&
      _overlay == ticket.overlay &&
      _saving &&
      !_selecting &&
      _busy == null &&
      !_listing &&
      !_probing &&
      _pasteToken == null &&
      !_overlayOpen &&
      _route?.isCurrent == true;

  bool _toggleOwns(_FormTicket ticket, Object token) =>
      _routeOwns(ticket.route) &&
      _revision == ticket.revision &&
      _draft.signature() == ticket.signature &&
      _draft.modelSourceRevision == ticket.modelSourceRevision &&
      _credential == ticket.credential &&
      identical(_importHost, ticket.importHost) &&
      identical(_busyToken, token) &&
      _route?.isCurrent == true;

  bool _toggleResultOwns(_FormTicket ticket, Object token, String backend, bool on) {
    if (!_toggleOwns(ticket, token)) return false;
    final async = ref.read(modelChannelsProvider);
    final current = async.value;
    if (identical(current, ticket.snapshot)) return true;
    // The action just invalidated the listing; its own refresh may not have
    // produced the next snapshot yet. A non-null replacement still has to
    // prove the exact route state we asked for below.
    if (current == null) return async.isLoading;
    final channel = current.channels.where((entry) => entry.id == _channelId).firstOrNull;
    if (channel == null) return false;
    if (backend == channelDshId) return (channel.dsh != null) == on;
    final target = current.targets.where((entry) => entry.backend == backend).firstOrNull;
    if (target == null) return false;
    if (target.many) return channel.uses.contains(backend) == on;
    final active = target.active ?? current.usedBy(backend)?.id;
    return active == (on ? channel.id : null);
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
    setState(() {
      // The pop future can finish before didChangeDependencies sees the
      // return. Do not retire our own in-flight toggle on that next frame.
      _routeCurrent = _route?.isCurrent == true;
      _overlayOpen = false;
    });
  }

  void _editDraft(VoidCallback change) => _draft.edit(change);

  void _fillPreset(_FormTicket ticket, ChannelPreset? preset) {
    if (!_actionOwns(ticket)) return;
    _draft.fill(preset);
  }

  String _labelOf(String backend) => backend == channelDshId
      ? 'DSH'
      : _targets.where((target) => target.backend == backend).firstOrNull?.label ?? backend;

  Future<void> _pickCredential(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final host = ref.read(activeConnectionProvider).value;
    final generation = _generation;
    if (!_new || !_sameHost(host)) return;
    setState(() => _selecting = true);
    var overlay = 0;
    try {
      final names = await _credentials.invokeListMethod<String>('names');
      if (!_credentialHostCurrent(host, generation) || !_resultOwns(ticket) || _route?.isCurrent != true) return;
      overlay = _beginOverlay();
      final selected = await pickDshCredential(context, names ?? const []);
      if (!_credentialHostCurrent(host, generation) || overlay != _overlay) return;
      _endOverlay(overlay);
      if (selected == null || !_resultOwns(ticket) || _route?.isCurrent != true) return;
      _draft.key.clear();
      _draft.fill(selected.preset);
      setState(() {
        _credential = selected.ref;
        _importHost = host;
        _staged.clear();
        _keyError = null;
        _error = null;
        _endpointError = null;
        _modelError = null;
        _validationTarget = null;
        _revision++;
      });
    } on PlatformException {
      if (_credentialHostCurrent(host, generation)) _say(context.l10n.dshCredentialFailed);
    } on MissingPluginException {
      if (_credentialHostCurrent(host, generation)) _say(context.l10n.dshCredentialFailed);
    } finally {
      if (mounted && overlay != 0) _endOverlay(overlay);
      if (mounted && generation == _generation) setState(() => _selecting = false);
    }
  }

  void _clearCredential(_FormTicket ticket) {
    if (!_actionOwns(ticket)) return;
    setState(() {
      _credential = null;
      _importHost = null;
      _staged.clear();
      _error = null;
      _validationTarget = null;
      _revision++;
    });
  }

  Future<void> _paste(_FormTicket ticket) async {
    if (!_actionOwns(ticket) || _credential != null) return;
    final token = Object();
    setState(() => _pasteToken = token);
    try {
      final text = normalizeProviderKey(
        await readClipboard(
              say: (message) {
                if (mounted && identical(_pasteToken, token) && _route?.isCurrent == true) {
                  setState(() => _keyError = message);
                }
              },
            ) ??
            '',
      );
      if (text.isEmpty ||
          !mounted ||
          !identical(_pasteToken, token) ||
          !_resultOwns(ticket) ||
          _credential != null ||
          _saving ||
          _route?.isCurrent != true) {
        return;
      }
      _draft.key.value = TextEditingValue(
        text: text,
        selection: TextSelection.collapsed(offset: text.length),
      );
      setState(() => _keyError = null);
    } finally {
      if (mounted && identical(_pasteToken, token)) setState(() => _pasteToken = null);
    }
  }

  Future<void> _pasteKey(
    BuildContext dialogContext,
    TextEditingController editor,
    _FormTicket ticket,
    int overlay,
    void Function(String?) showError,
  ) async {
    final route = ModalRoute.of(dialogContext);
    if (!dialogContext.mounted ||
        route?.isCurrent != true ||
        !_overlayOpen ||
        overlay != _overlay ||
        !_resultOwns(ticket)) {
      return;
    }
    final text = normalizeProviderKey(
      await readClipboard(
            say: (message) {
              if (mounted && dialogContext.mounted && route?.isCurrent == true && _overlayOpen && overlay == _overlay) {
                showError(message);
              }
            },
          ) ??
          '',
    );
    if (text.isEmpty ||
        !mounted ||
        !dialogContext.mounted ||
        route?.isCurrent != true ||
        !_overlayOpen ||
        overlay != _overlay ||
        !_resultOwns(ticket)) {
      return;
    }
    editor.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    showError(null);
  }

  /// API Key editing stays in Flutter: masking, paste and cancel restoration
  /// retain the original TextField behaviour. The key never crosses to Kotlin.
  Future<void> _editKey(_FormTicket ticket) async {
    if (!_actionOwns(ticket) || _credential != null) return;
    final l10n = context.l10n;
    final editor = MaskedTextController(text: _draft.key.text);
    var masked = _draft.key.masked;
    String? error;
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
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
                      enableIMEPersonalizedLearning: false,
                      keyboardType: TextInputType.text,
                      onChanged: (_) {
                        if (error != null) show(() => error = null);
                      },
                      decoration: InputDecoration(
                        hintText: 'sk-…',
                        errorText: error,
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
                    const SizedBox(height: 8),
                    Align(
                      alignment: Alignment.centerRight,
                      child: TextButton(
                        onPressed: () =>
                            unawaited(_pasteKey(dialog, editor, ticket, overlay, (value) => show(() => error = value))),
                        child: Text(l10n.commonPaste),
                      ),
                    ),
                  ],
                ),
              ),
              actions: [
                TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
                FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.commonSave)),
              ],
            );
          },
        ),
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (accepted != true || overlay != _overlay || !_resultOwns(ticket)) {
        return;
      }
      _draft.key.masked = masked;
      _draft.key.value = TextEditingValue(
        text: editor.text,
        selection: TextSelection.collapsed(offset: editor.text.length),
      );
      setState(() => _keyError = null);
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      _endOverlay(overlay);
    }
  }

  ({String? key, String? channelId}) get _modelCredentials {
    final key = _draft.typedKey;
    return (key: key.isEmpty ? null : key, channelId: key.isEmpty ? _savedChannelId : null);
  }

  Map<String, String> get _requestHeaders => ChannelDraft.pairsOf(_draft.headers);

  bool get _canAsk =>
      _draft.badEndpoint == null && (_modelCredentials.key != null || _modelCredentials.channelId != null);

  bool _modelOwns(_FormTicket ticket, int generation, int sourceRevision, String? channelId, Object? token) =>
      _routeOwns(ticket.route) &&
      generation == _modelGeneration &&
      sourceRevision == _draft.modelSourceRevision &&
      channelId == _savedChannelId &&
      _draft.signature() == ticket.signature &&
      _revision == ticket.revision &&
      identical(ref.read(modelChannelsProvider), ticket.async) &&
      identical(ref.read(modelChannelsProvider).value, ticket.snapshot) &&
      _channelListed(ticket.snapshot) &&
      (identical(token, _listingToken) || identical(token, _probeToken)) &&
      _route?.isCurrent == true;

  Future<void> _listModels(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    if (!_canAsk) {
      setState(() => _listFailure = l10n.channelNeedsAddressAndKey);
      return;
    }
    final generation = _modelGeneration;
    final sourceRevision = _draft.modelSourceRevision;
    final channelId = _savedChannelId;
    final credentials = _modelCredentials;
    final token = Object();
    setState(() {
      _listing = true;
      _listingToken = token;
      _listFailure = null;
    });
    try {
      final listed = await ticket.route.actions.models(
        _draft.endpointMap,
        key: credentials.key,
        channelId: credentials.channelId,
        authHeader: _draft.authHeader,
        headers: _requestHeaders,
      );
      if (!_modelOwns(ticket, generation, sourceRevision, channelId, token)) return;
      setState(() {
        _listing = false;
        _listingToken = null;
        _listed = listed;
      });
      await _chooseModels(ticket);
    } on DshException catch (error) {
      if (_modelOwns(ticket, generation, sourceRevision, channelId, token)) {
        setState(() {
          _listing = false;
          _listingToken = null;
          _listFailure = error.message;
        });
      }
    } finally {
      if (mounted && identical(_listingToken, token)) {
        setState(() {
          _listing = false;
          _listingToken = null;
        });
      }
    }
  }

  Future<void> _chooseModels(_FormTicket ticket) async {
    if (!_resultOwns(ticket) || _route?.isCurrent != true) return;
    final before = [..._draft.models];
    final overlay = _beginOverlay();
    try {
      final chosen = await showModelPicker(
        context,
        // What was typed by hand stays choosable.
        candidates: [
          for (final id in {...before, ...?_listed}) DiscoveredModel(id: id),
        ],
        added: const {},
        picked: {...before},
        confirmLabel: context.l10n.modelChannelModelsUse,
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (chosen == null || overlay != _overlay || !_resultOwns(ticket) || !listEquals(before, _draft.models)) {
        return;
      }
      final ids = [for (final model in chosen) model.id];
      // What was chosen before keeps its place, so the default stays first.
      _editDraft(() => _draft.models = [...before.where(ids.contains), ...ids.where((id) => !before.contains(id))]);
      setState(() => _modelError = null);
    } finally {
      _endOverlay(overlay);
    }
  }

  Future<void> _addModels(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    final editor = TextEditingController();
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    try {
      final raw = await showAppDialog<String>(
        context: context,
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          return AlertDialog(
            title: Text(l10n.channelModelAdd),
            content: TextField(
              controller: editor,
              autofocus: true,
              autocorrect: false,
              textInputAction: TextInputAction.done,
              onSubmitted: (value) => Navigator.pop(dialog, value),
              decoration: InputDecoration(hintText: l10n.channelModelTypeHint),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
              FilledButton(
                onPressed: () {
                  if (editor.text.trim().isNotEmpty) Navigator.pop(dialog, editor.text);
                },
                child: Text(l10n.commonSave),
              ),
            ],
          );
        },
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (raw == null || overlay != _overlay || !_resultOwns(ticket)) return;
      final names = [
        for (final part in raw.split(RegExp(r'[,，\s]+')))
          if (part.trim().isNotEmpty && !_draft.models.contains(part.trim())) part.trim(),
      ];
      if (names.isEmpty) return;
      Feel.tick();
      _editDraft(() => _draft.models = [..._draft.models, ...names]);
      setState(() => _modelError = null);
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      _endOverlay(overlay);
    }
  }

  void _defaultModel(_FormTicket ticket, String id) {
    if (!_actionOwns(ticket) || id == _draft.models.firstOrNull) return;
    _editDraft(() => _draft.models = [id, ..._draft.models.where((each) => each != id)]);
  }

  Future<void> _test(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    final endpoint = _draft.endpoints
        .where((entry) => entry.url.text.trim().isNotEmpty || entry.protocol == 'gemini')
        .firstOrNull;
    if (endpoint == null || !_canAsk) {
      setState(() {
        _probe = null;
        _probeFailure = l10n.channelNeedsAddressAndKey;
      });
      return;
    }
    final generation = _modelGeneration;
    final sourceRevision = _draft.modelSourceRevision;
    final channelId = _savedChannelId;
    final credentials = _modelCredentials;
    final token = Object();
    setState(() {
      _probing = true;
      _probeToken = token;
      _probe = null;
      _probeFailure = null;
    });
    try {
      final result = await ticket.route.actions.test(
        channelId: credentials.channelId,
        protocol: endpoint.protocol,
        baseUrl: endpoint.url.text.trim(),
        key: credentials.key,
        model: _draft.models.firstOrNull ?? _draft.slotMap['default'],
        authHeader: _draft.authHeader,
        headers: _requestHeaders,
      );
      if (!_modelOwns(ticket, generation, sourceRevision, channelId, token)) return;
      result.ok ? Feel.finished() : Feel.thud();
      setState(() {
        _probing = false;
        _probeToken = null;
        _probe = result;
      });
    } on DshException catch (error) {
      if (_modelOwns(ticket, generation, sourceRevision, channelId, token)) {
        setState(() {
          _probing = false;
          _probeToken = null;
          _probeFailure = error.message;
        });
      }
    } finally {
      if (mounted && identical(_probeToken, token)) {
        setState(() {
          _probing = false;
          _probeToken = null;
        });
      }
    }
  }

  String _slotLabel(L10n l10n, String slot) => switch (slot) {
    'default' => l10n.commonDefault,
    'fast' => l10n.channelSlotFast,
    'subagent' => l10n.channelSlotSubagent,
    _ => '${slot[0].toUpperCase()}${slot.substring(1)}',
  };

  String _authLabel(L10n l10n, String header) => switch (header) {
    'auto' => l10n.channelAuthAuto,
    'bearer' => 'Bearer',
    _ => header,
  };

  String _probeLine(L10n l10n) => switch ((_probing, _probe, _probeFailure)) {
    (true, _, _) => l10n.channelProbing,
    (_, final result?, _) => channelProbeLine(l10n, result),
    (_, _, final failure?) => failure,
    _ => l10n.channelProbeIdle,
  };

  Future<void> _editPiReasoning(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    final filter = TextEditingController();
    ModalRoute<dynamic>? dialogRoute;
    final selected = {..._draft.piReasoningModels};
    final models = {..._draft.models}.toList();
    final focus = widget.focusPiModel;
    if (focus != null && models.remove(focus)) models.insert(0, focus);
    var query = '';
    final overlay = _beginOverlay();
    try {
      final accepted = await showAppDialog<Set<String>>(
        context: context,
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) {
            dialogRoute = ModalRoute.of(dialog);
            final visible = models.length <= 8 || query.isEmpty
                ? models
                : [
                    for (final id in models)
                      if (id.toLowerCase().contains(query)) id,
                  ];
            return AlertDialog(
              title: Text(l10n.channelPiReasoning),
              content: SizedBox(
                width: 420,
                child: SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Text(l10n.channelPiReasoningHint),
                      if (models.length > 8) ...[
                        const SizedBox(height: 8),
                        TextField(
                          controller: filter,
                          autocorrect: false,
                          onChanged: (value) => show(() => query = value.trim().toLowerCase()),
                          decoration: InputDecoration(hintText: l10n.channelPiReasoningSearch),
                        ),
                      ],
                      if (visible.isEmpty)
                        Text(l10n.channelPiReasoningEmpty)
                      else
                        for (final id in visible)
                          CheckboxListTile(
                            dense: true,
                            controlAffinity: ListTileControlAffinity.leading,
                            contentPadding: EdgeInsets.zero,
                            value: selected.contains(id),
                            title: Text(id, maxLines: 1, overflow: TextOverflow.ellipsis),
                            onChanged: (on) => show(() {
                              if (on == true) {
                                selected.add(id);
                              } else {
                                selected.remove(id);
                              }
                            }),
                          ),
                    ],
                  ),
                ),
              ),
              actions: [
                TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
                FilledButton(onPressed: () => Navigator.pop(dialog, {...selected}), child: Text(l10n.commonSave)),
              ],
            );
          },
        ),
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (accepted == null || overlay != _overlay || !_resultOwns(ticket)) return;
      _editDraft(() {
        _draft.piReasoningModels
          ..clear()
          ..addAll(accepted);
      });
    } finally {
      disposeDialogControllers(dialogRoute, [filter]);
      _endOverlay(overlay);
    }
  }

  Future<void> _editPair(_FormTicket ticket, List<PairDraft> pairs, int index) async {
    if (!_actionOwns(ticket) || index < 0 || index >= pairs.length) return;
    final pair = pairs[index];
    final l10n = context.l10n;
    final headers = identical(pairs, _draft.headers);
    final name = TextEditingController(text: pair.name.text);
    final value = TextEditingController(text: pair.value.text);
    ModalRoute<dynamic>? dialogRoute;
    final overlay = _beginOverlay();
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          return AlertDialog(
            title: Text(headers ? l10n.channelHeaders : l10n.channelExtraEnv),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (headers) Text(l10n.channelHeadersHint),
                  TextField(
                    controller: name,
                    autocorrect: false,
                    decoration: InputDecoration(hintText: headers ? 'x-custom-header' : 'ENV_NAME'),
                  ),
                  const SizedBox(height: 8),
                  TextField(
                    controller: value,
                    autocorrect: false,
                    decoration: InputDecoration(hintText: l10n.channelPairValue),
                  ),
                ],
              ),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
              FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.commonSave)),
            ],
          );
        },
      );
      if (!mounted) return;
      _endOverlay(overlay);
      if (accepted != true ||
          overlay != _overlay ||
          !_resultOwns(ticket) ||
          index < 0 ||
          index >= pairs.length ||
          !identical(pairs[index], pair)) {
        return;
      }
      _editDraft(() {
        pair.name.text = name.text;
        pair.value.text = value.text;
      });
    } finally {
      disposeDialogControllers(dialogRoute, [name, value]);
      _endOverlay(overlay);
    }
  }

  Future<void> _addPair(_FormTicket ticket, List<PairDraft> pairs) async {
    if (!_actionOwns(ticket)) return;
    _draft.addPair(pairs);
    await _editPair(_ticket(), pairs, pairs.length - 1);
  }

  void _removePair(_FormTicket ticket, List<PairDraft> pairs, int index) {
    if (!_actionOwns(ticket) || index < 0 || index >= pairs.length) return;
    _draft.removePair(pairs, pairs[index]);
  }

  void _removeEndpoint(_FormTicket ticket, int index) {
    if (!_actionOwns(ticket) || index < 0 || index >= _draft.endpoints.length || _draft.endpoints.length <= 1) return;
    _draft.removeEndpoint(_draft.endpoints[index]);
  }

  void _addEndpoint(_FormTicket ticket, String protocol) {
    if (!_actionOwns(ticket) || !_draft.freeProtocols.contains(protocol)) return;
    _draft.addEndpoint(protocol);
  }

  void _pickProtocol(_FormTicket ticket, int index, String protocol) {
    if (!_actionOwns(ticket) || index < 0 || index >= _draft.endpoints.length) return;
    final endpoint = _draft.endpoints[index];
    _editDraft(() => endpoint.protocol = protocol);
  }

  void _pickTransport(_FormTicket ticket, String value) {
    if (!_actionOwns(ticket) || !const ['gateway', 'direct'].contains(value)) return;
    _editDraft(() => _draft.transport = value);
  }

  void _pickAuth(_FormTicket ticket, String value) {
    if (!_actionOwns(ticket) || !channelAuthHeaders.contains(value)) return;
    _editDraft(() => _draft.authHeader = value);
  }

  void _toggleFallback(_FormTicket ticket, int index, bool on) {
    if (!_actionOwns(ticket) || index < 0 || index >= _others.length || _draft.transport != 'gateway') return;
    final other = _others[index];
    final selected = _draft.fallbackIds.contains(other.id);
    if (on == selected) return;
    if (on && _draft.fallbackIds.length >= _fallbackLimit) return;
    _editDraft(() {
      if (on) {
        _draft.fallbackIds.add(other.id);
      } else {
        _draft.fallbackIds.remove(other.id);
      }
    });
  }

  List<ModelChannel> get _others => [
    for (final other in widget.all.channels)
      if (other.id != _channel?.id) other,
  ];

  bool _fits(ModelChannelTarget target) => _channel?.fits.contains(target.backend) ?? _couldServe(target);

  bool get _fitsDsh => channelFitsDsh(_draft.endpointMap, _draft.models);

  bool _on(String backend) => switch (_channel) {
    null => _staged.contains(backend),
    final saved when backend == channelDshId => saved.dsh != null,
    final saved => saved.uses.contains(backend),
  };

  String? _userNote(ModelChannelTarget target) {
    if (!target.installed) return context.l10n.agentBackendNotInstalled;
    final translated =
        _draft.transport == 'gateway' &&
        target.nativeProtocol != 'multi' &&
        !_draft.endpointMap.containsKey(target.nativeProtocol);
    return [
      if (!target.many) context.l10n.modelChannelSwitches,
      if (translated) context.l10n.channelTranslatedNote,
    ].join(' · ');
  }

  Future<void> _toggle(_FormTicket ticket, String backend, bool on) async {
    if (!_actionOwns(ticket)) return;
    if (_new) {
      Feel.tick();
      setState(() {
        if (on) {
          _staged.add(backend);
        } else {
          _staged.remove(backend);
        }
        _revision++;
      });
      return;
    }
    final channel = _channel!;
    final l10n = context.l10n;
    final key = _draft.typedKey;
    if (backend == channelDshId && on && key.isEmpty) {
      setState(() {
        _keyError = l10n.modelChannelDshNeedsKey;
        _validationTarget = 'model-channel-key';
      });
      return;
    }
    final target = _targets.where((entry) => entry.backend == backend).firstOrNull;
    final token = Object();
    setState(() {
      _busy = backend;
      _busyToken = token;
    });
    try {
      if (backend == channelDshId) {
        final changed = on
            ? await ticket.route.actions.giveToDsh(channel, key)
            : await ticket.route.actions.takeFromDsh(channel);
        if (!_toggleOwns(ticket, token)) return;
        if (ref.read(modelChannelsProvider).value == null && ref.read(modelChannelsProvider).isLoading) {
          await ref.read(modelChannelsProvider.future).catchError((_) => null);
        }
        if (!_toggleResultOwns(ticket, token, backend, on)) return;
        _channel = changed;
        _channelRevision++;
      } else if (target != null && target.many) {
        final changed = await ticket.route.actions.use(channel.id, backend, on: on);
        if (!_toggleOwns(ticket, token)) return;
        if (ref.read(modelChannelsProvider).value == null && ref.read(modelChannelsProvider).isLoading) {
          await ref.read(modelChannelsProvider.future).catchError((_) => null);
        }
        if (!_toggleResultOwns(ticket, token, backend, on)) return;
        _channel = changed;
        _channelRevision++;
      } else {
        final current = target?.active ?? widget.all.usedBy(backend)?.id;
        final overlay = _beginOverlay();
        final switched = await switchChannelWithNotice(
          context,
          ref,
          backend: backend,
          agentLabel: _labelOf(backend),
          channel: on ? channel : null,
          current: on ? current : channel.id,
        );
        _endOverlay(overlay);
        if (!_toggleOwns(ticket, token) || !switched) return;
        final all = await ref.read(modelChannelsProvider.future).catchError((_) => null);
        if (!_toggleResultOwns(ticket, token, backend, on)) return;
        _channel = all?.channels.where((entry) => entry.id == channel.id).firstOrNull ?? _channel;
        _channelRevision++;
      }
      Feel.tick();
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
    } on Object catch (error) {
      if (_toggleResultOwns(ticket, token, backend, on)) {
        _say(l10n.agentApiKeySwitchFailed(error is DshException ? error.message : '$error'));
      }
    } finally {
      if (mounted && identical(_busyToken, token)) {
        setState(() {
          _busy = null;
          _busyToken = null;
        });
      }
    }
  }

  Future<void> _save(_FormTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final l10n = context.l10n;
    final credential = _credential;
    final key = credential == null ? _draft.typedKey : '';
    final endpoints = _draft.endpointMap;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _keyError = credential == null && _needsKey && key.isEmpty ? l10n.agentApiKeyMissing : null;
      _badProtocol = _draft.badEndpoint;
      _endpointError = _badProtocol == null ? null : l10n.agentApiKeyUrlInvalid;
      // A known service's agents know its models; an address of one's own has to name them.
      _modelError = presetOfEndpoints(endpoints) == null && _draft.models.isEmpty ? l10n.channelModelsMissing : null;
      _error = null;
      _validationTarget = _endpointError != null
          ? 'model-channel-endpoint-${_draft.endpoints.indexWhere((entry) => entry.protocol == _badProtocol)}'
          : _keyError != null
          ? 'model-channel-key'
          : _modelError != null
          ? 'model-channel-models'
          : null;
    });
    if (_keyError != null || _endpointError != null || _modelError != null) return;
    var operation = _ticket();
    if (!_actionOwns(operation)) return;
    setState(() => _saving = true);
    operation = _ticket();
    final staged = {..._staged};
    var closed = false;
    try {
      String? importTicket;
      if (credential != null) {
        if (!_new || !_sameHost(_importHost) || !_saveOwns(operation)) {
          setState(() {
            _saving = false;
            _error = l10n.dshCredentialFailed;
          });
          return;
        }
        staged.retainAll(
          _targets.where((target) => target.installed && _couldServe(target)).map((target) => target.backend),
        );
        if (staged.isEmpty) {
          setState(() {
            _saving = false;
            _error = l10n.dshCredentialChooseAgents;
            _validationTarget = 'model-channel-error';
          });
          return;
        }
        if (endpoints.entries.any((entry) {
          if (entry.key == 'gemini' && entry.value.isEmpty) return false;
          final uri = Uri.tryParse(entry.value);
          return uri == null ||
              uri.scheme != 'https' ||
              uri.host.isEmpty ||
              uri.userInfo.isNotEmpty ||
              uri.hasQuery ||
              uri.hasFragment;
        })) {
          setState(() {
            _saving = false;
            _error = l10n.agentApiKeyUrlInvalid;
            _validationTarget = 'model-channel-error';
          });
          return;
        }
        final signature = _draft.signature();
        final overlay = _beginOverlay();
        operation = _ticket();
        ModalRoute<dynamic>? confirmationRoute;
        final bool approved;
        try {
          approved = await confirmDshCredential(
            context,
            ref: credential,
            endpoints: endpoints,
            agents: staged.map(_labelOf).toList(),
            onRoute: (route) => confirmationRoute = route,
          );
          // Keep ownership through the exit transition. Only the original
          // form, now visible again, may request a single-use import ticket.
          await confirmationRoute?.completed;
        } finally {
          _endOverlay(overlay);
        }
        if (!_saveOwns(operation) || overlay != _overlay) return;
        if (!approved) {
          setState(() => _saving = false);
          return;
        }
        try {
          if (!_sameHost(_importHost) || signature != _draft.signature()) throw StateError('changed');
          importTicket = await _credentials.invokeMethod<String>('approve', {
            'ref': credential,
            'name': _draft.resolvedName,
            'endpoints': endpoints,
          });
          if (!_sameHost(_importHost) ||
              signature != _draft.signature() ||
              importTicket == null ||
              !RegExp(r'^[a-f0-9]{32}$').hasMatch(importTicket)) {
            throw StateError('changed');
          }
          if (!_saveOwns(operation)) return;
        } catch (_) {
          if (_saveOwns(operation)) {
            setState(() {
              _saving = false;
              _error = l10n.dshCredentialFailed;
            });
          }
          return;
        }
      }
      var saved = await operation.route.actions.save(
        id: _channel?.id,
        name: _draft.resolvedName,
        endpoints: endpoints,
        models: _draft.models,
        piReasoningModels: _draft.piReasoningModelList,
        key: key.isEmpty ? null : key,
        dshImport: importTicket,
        piProvider: _draft.piProvider,
        note: _draft.note.text.trim(),
        modelSlots: _draft.slotMap,
        authHeader: _draft.authHeader,
        headers: ChannelDraft.pairsOf(_draft.headers),
        extraEnv: ChannelDraft.pairsOf(_draft.extraEnv),
        transport: _draft.transport,
        fallbackIds: [..._draft.fallbackIds],
      );
      if (!_saveOwns(operation)) return;
      final failed = <String>[];
      var restart = false;
      for (final target in _targets.where((target) => staged.contains(target.backend))) {
        if (!_saveOwns(operation)) return;
        if (credential != null && !_sameHost(_importHost)) {
          failed.add(target.label);
          continue;
        }
        // Offered here, refused by the Host: said, not skipped silently.
        if (!saved.fits.contains(target.backend)) {
          if (_couldServe(target)) failed.add(target.label);
          continue;
        }
        try {
          if (target.many) {
            saved = await operation.route.actions.use(saved.id, target.backend, on: true);
          } else {
            final result = await switchAgentChannel(ref, backend: target.backend, channel: saved);
            restart = restart || result.restartRequired;
          }
        } on DshException {
          failed.add(target.label);
        }
      }
      if (!_saveOwns(operation)) return;
      // DSH's route follows the channel: made when asked for, renewed with a new key.
      if (key.isNotEmpty &&
          (staged.contains(channelDshId) || saved.dsh != null) &&
          channelFitsDsh(endpoints, saved.models)) {
        try {
          saved = await operation.route.actions.giveToDsh(saved, key);
        } on Object {
          failed.add('DSH');
        }
      }
      if (!_saveOwns(operation)) return;
      if (!_new && ref.read(modelChannelsProvider).value == null && ref.read(modelChannelsProvider).isLoading) {
        await ref.read(modelChannelsProvider.future).catchError((_) => null);
      }
      if (!_saveOwns(operation)) return;
      final latest = ref.read(modelChannelsProvider).value;
      if (!_new && latest != null && !latest.channels.any((entry) => entry.id == saved.id)) return;
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
      Feel.finished();
      if (failed.isNotEmpty) {
        _say(l10n.modelChannelGiveFailed(failed.join('、')));
      } else if (restart) {
        _say(l10n.channelSavedRestartHint);
      }
      closed = true;
      _finishRoute();
    } on DshException catch (error) {
      if (!_saveOwns(operation)) return;
      setState(() {
        _saving = false;
        switch (error) {
          case DshRemoteException(code: 'agent-backends/api-key-url-invalid'):
            _badProtocol = endpoints.keys.first;
            _endpointError = l10n.agentApiKeyUrlInvalid;
            _validationTarget =
                'model-channel-endpoint-${_draft.endpoints.indexWhere((entry) => entry.protocol == _badProtocol)}';
          case DshRemoteException(code: 'agent-backends/api-key-invalid'):
            _keyError = l10n.agentApiKeyInvalid;
            _validationTarget = 'model-channel-key';
          default:
            _error = l10n.agentApiKeySaveFailed(error.message);
            _validationTarget = 'model-channel-error';
        }
      });
    } finally {
      // A successful save is about to close only its own route. A retired or
      // late result never clears a replacement form's busy state.
      if (!closed && mounted && _saveOwns(operation)) {
        setState(() => _saving = false);
      }
    }
  }

  Future<void> _remove(_FormTicket ticket) async {
    if (!_actionOwns(ticket) || _new) return;
    final channel = _channel!;
    setState(() => _saving = true);
    final overlay = _beginOverlay();
    final operation = _ticket();
    bool owns() =>
        _routeOwns(operation.route) &&
        _revision == operation.revision &&
        _draft.signature() == operation.signature &&
        _draft.modelSourceRevision == operation.modelSourceRevision &&
        _credential == operation.credential &&
        identical(_importHost, operation.importHost) &&
        _overlay == overlay &&
        _saving &&
        _route?.isCurrent == true;
    bool confirms() =>
        owns() &&
        identical(ref.read(modelChannelsProvider), operation.async) &&
        identical(ref.read(modelChannelsProvider).value, operation.snapshot) &&
        _channelListed(operation.snapshot);
    bool removed() {
      final async = ref.read(modelChannelsProvider);
      final current = async.value;
      return owns() &&
          (identical(current, operation.snapshot) ||
              (current == null && async.isLoading) ||
              (current != null && !current.channels.any((entry) => entry.id == channel.id)));
    }

    final gone = await removeChannelWithConfirm(context, ref, channel, current: confirms);
    _endOverlay(overlay);
    if (gone && ref.read(modelChannelsProvider).value == null && ref.read(modelChannelsProvider).isLoading) {
      await ref.read(modelChannelsProvider.future).catchError((_) => null);
    }
    if (!mounted) return;
    if (gone && removed()) {
      _finishRoute();
    } else if (owns()) {
      setState(() => _saving = false);
    }
  }

  void _finishRoute() {
    final route = _route;
    if (!mounted || route == null || !route.isActive) return;
    if (route.isCurrent) {
      Navigator.of(context).pop();
    } else {
      Navigator.of(context).removeRoute(route);
    }
  }

  void _cancel() {
    if (!mounted) return;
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
    String? error,
    bool mono = false,
    bool enabled = true,
  }) {
    final idle = enabled && _actionOwns(ticket);
    if (idle) {
      data.actions[id] = (value) {
        if (value is String && _actionOwns(ticket)) edit(value);
      };
    }
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': controller.text,
      'enabled': idle,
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

  NativeRow _toggleRow(
    NativeSettingsData data,
    String id,
    String title,
    String? detail,
    bool value,
    bool enabled,
    Future<void> Function(bool) set,
  ) {
    if (enabled) {
      data.actions[id] = (next) async {
        if (next is! bool) return;
        Feel.toggle(next);
        await set(next);
      };
    }
    return {
      'id': id,
      'title': title,
      'detail': ?detail,
      'kind': 'toggle',
      'awaitConfirmation': true,
      'enabled': enabled,
      'value': value,
    };
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    final async = ref.watch(modelChannelsProvider);
    final ticket = _ticket();
    final idle = _actionOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final channel = _channel;
    final canImport =
        _new &&
        ref.watch(operatingSystemProvider) == 'android' &&
        ref.watch(activeHostProvider).isLocal &&
        ref.read(activeConnectionProvider).value?.isLocal == true;

    NativeRow info(String id, String title, [String detail = '']) => data.info(id, title, detail);
    NativeRow note(String id, String title, [String detail = '', IconData? icon, int? tint]) => {
      ...info(id, title, detail),
      if (icon != null) 'icon': icon.codePoint,
      if (tint != null) 'tint': tint,
    };
    VoidCallback? guarded(VoidCallback run) => idle
        ? () {
            if (_actionOwns(ticket)) run();
          }
        : null;

    if (!_routeOwns(ticket.route) || ref.read(activeConnectionProvider).value?.client == null) {
      groups.add(
        data.group('model-channel-state', '', [
          note(
            'model-channel-unavailable',
            l10n.commonEngineUnreachable,
            l10n.voiceScribeHostChanged,
            AppIcons.error,
            danger,
          ),
        ]),
      );
      groups.add(
        data.group('model-channel-actions', '', [data.link('model-channel-cancel', l10n.commonCancel, _cancel)]),
      );
    } else {
      if (canImport || _credential != null) {
        groups.add(
          data.group('model-channel-import-group', '', [
            {
              ...data.link(
                'model-channel-import',
                l10n.dshCredentialImport,
                guarded(() => unawaited(_pickCredential(ticket))),
                detail: _credential,
              ),
              'icon': AppIcons.apiKey.codePoint,
              'enabled': idle && canImport,
            },
            if (_credential != null)
              data.link('model-channel-import-clear', l10n.commonClear, guarded(() => _clearCredential(ticket))),
          ]),
        );
      }

      final basic = <NativeRow>[
        info('model-channel-preset-hint', l10n.channelPreset, l10n.channelPresetHint),
        for (final (index, preset) in channelPresets.indexed)
          _radio(
            data,
            'model-channel-preset-$index',
            preset.name,
            _draft.preset == preset,
            guarded(() => _fillPreset(ticket, preset)),
          ),
        _radio(
          data,
          'model-channel-preset-custom',
          l10n.agentApiKeyCustom,
          _draft.preset == null,
          guarded(() => _fillPreset(ticket, null)),
        ),
        _draftRow(
          data,
          ticket,
          'model-channel-name',
          l10n.agentEndpointName,
          _draft.name,
          (value) => _draft.name.text = value,
          hint: _draft.resolvedName,
        ),
      ];
      groups.add(data.group('model-channel-basic', l10n.engineProviderBasicInfo, basic));

      final endpoints = <NativeRow>[];
      for (final (index, endpoint) in _draft.endpoints.indexed) {
        final endpointError = _badProtocol == endpoint.protocol ? _endpointError : null;
        endpoints.add(
          _draftRow(
            data,
            ticket,
            'model-channel-endpoint-$index',
            l10n.channelEndpointOf(channelProtocolLabel(endpoint.protocol)),
            endpoint.url,
            (value) {
              if (identical(_draft.endpoints[index], endpoint)) endpoint.url.text = value;
            },
            hint: endpoint.protocol == 'anthropic'
                ? 'https://api.example.com'
                : endpoint.protocol == 'gemini'
                ? 'https://generativelanguage.googleapis.com'
                : 'https://api.example.com/v1',
            helper: endpoint.protocol == 'gemini' ? l10n.modelChannelGeminiUrlHint : null,
            error: endpointError,
            mono: true,
          ),
        );
        if (_draft.endpoints.length > 1) {
          endpoints.add(
            data.link(
              'model-channel-endpoint-remove-$index',
              l10n.commonDelete,
              guarded(() => _removeEndpoint(ticket, index)),
              detail: channelProtocolLabel(endpoint.protocol),
            ),
          );
        }
      }
      if (_draft.endpoints.length == 1) {
        for (final protocol in channelProtocols) {
          endpoints.add(
            _radio(
              data,
              'model-channel-protocol-$protocol',
              channelProtocolLabel(protocol),
              _draft.endpoints.single.protocol == protocol,
              guarded(() => _pickProtocol(ticket, 0, protocol)),
            ),
          );
        }
      }
      if (_draft.freeProtocols.isNotEmpty) {
        endpoints.add(info('model-channel-endpoint-add-hint', l10n.channelEndpointAdd, l10n.channelEndpointAddHint));
        for (final protocol in _draft.freeProtocols) {
          endpoints.add({
            ...data.link(
              'model-channel-endpoint-add-$protocol',
              channelProtocolLabel(protocol),
              guarded(() => _addEndpoint(ticket, protocol)),
            ),
            'icon': AppIcons.add.codePoint,
          });
        }
      }
      if (_credential == null) {
        final keyHelper = _new
            ? l10n.agentApiKeyStaysOnHost
            : !channel!.hasKey
            ? l10n.channelKeyLost
            : l10n.modelChannelKeyKeep(channel.keyTail?.isNotEmpty == true ? '…${channel.keyTail}' : '••••');
        endpoints.add({
          ...data.link(
            'model-channel-key',
            'API Key',
            guarded(() => unawaited(_editKey(ticket))),
            detail: [
              if (_draft.key.text.isNotEmpty) '••••' else if (!_new && channel!.hasKey) '••••••••' else 'sk-…',
              keyHelper,
              if (_keyError case final error?) error,
            ].join('\n'),
          ),
          'icon': AppIcons.apiKey.codePoint,
          if (_keyError != null) 'detailColor': danger,
        });
        endpoints.add(data.link('model-channel-key-paste', l10n.commonPaste, guarded(() => unawaited(_paste(ticket)))));
      }
      groups.add(data.group('model-channel-endpoints', l10n.channelEndpoints, endpoints));

      final models = <NativeRow>[
        info(
          'model-channel-models-hint',
          l10n.agentEndpointModels,
          _listFailure != null
              ? l10n.modelChannelModelsManual(_listFailure!)
              : _draft.models.length > 1
              ? l10n.modelChannelModelsDefaultHint
              : l10n.channelModelsHint,
        ),
        {
          ...data.link(
            'model-channel-models-fetch',
            _listing ? l10n.engineProviderFetchingModels : l10n.channelModelsFetch,
            guarded(() => unawaited(_listModels(ticket))),
          ),
          'icon': AppIcons.fetchModels.codePoint,
        },
        if (_draft.models.isNotEmpty || _listed != null)
          data.link(
            'model-channel-models-choose',
            l10n.modelChannelModelsChoose,
            guarded(() => unawaited(_chooseModels(ticket))),
          ),
        {
          ...data.link(
            'model-channel-models-add',
            l10n.channelModelAdd,
            guarded(() => unawaited(_addModels(ticket))),
            detail: l10n.channelModelTypeHint,
          ),
          'icon': AppIcons.add.codePoint,
        },
        if (_draft.models.isEmpty)
          info('model-channel-models-empty', l10n.channelModelsEmpty, _listing ? l10n.engineProviderFetchingModels : '')
        else
          for (final (index, id) in _draft.models.indexed)
            _radio(
              data,
              'model-channel-model-$index',
              id,
              id == _draft.models.first,
              guarded(() => _defaultModel(ticket, id)),
            ),
        {
          ...data.link(
            'model-channel-probe',
            l10n.channelProbeTitle,
            guarded(() => unawaited(_test(ticket))),
            detail: _probeLine(l10n),
          ),
          'icon': AppIcons.testConnection.codePoint,
          if (_probeFailure != null || _probe?.ok == false) 'detailColor': danger,
        },
        if (_modelError case final error?) note('model-channel-models', error, '', AppIcons.error, danger),
      ];
      groups.add(data.group('model-channel-models-group', l10n.agentEndpointModels, models));

      final advanced = <NativeRow>[
        {
          ...data.link(
            'model-channel-advanced',
            l10n.channelAdvanced,
            guarded(() => setState(() => _advancedOpen = !_advancedOpen)),
            detail: l10n.channelAdvancedHint,
          ),
          'icon': (_advancedOpen ? AppIcons.collapse : AppIcons.expand).codePoint,
        },
      ];
      if (_advancedOpen) {
        advanced.addAll([
          info(
            'model-channel-advanced-transport-hint',
            l10n.channelTransport,
            _draft.transport == 'gateway' ? l10n.channelTransportGatewayHint : l10n.channelTransportDirectHint,
          ),
          _radio(
            data,
            'model-channel-advanced-transport-gateway',
            l10n.channelTransportGatewayLong,
            _draft.transport == 'gateway',
            guarded(() => _pickTransport(ticket, 'gateway')),
          ),
          _radio(
            data,
            'model-channel-advanced-transport-direct',
            l10n.channelTransportDirect,
            _draft.transport == 'direct',
            guarded(() => _pickTransport(ticket, 'direct')),
          ),
          info('model-channel-advanced-slots-hint', l10n.channelSlots, l10n.channelSlotsHint),
          for (final slot in channelModelSlots)
            _draftRow(
              data,
              ticket,
              'model-channel-advanced-slot-$slot',
              _slotLabel(l10n, slot),
              _draft.slots[slot]!,
              (value) => _draft.slots[slot]!.text = value,
              hint: _draft.models.firstOrNull ?? 'model-id',
              mono: true,
            ),
          info('model-channel-advanced-auth-hint', l10n.channelAuthHeader, ''),
          for (final header in channelAuthHeaders)
            _radio(
              data,
              'model-channel-advanced-auth-$header',
              _authLabel(l10n, header),
              _draft.authHeader == header,
              guarded(() => _pickAuth(ticket, header)),
            ),
          if (_draft.transport == 'gateway' && _others.isNotEmpty) ...[
            info(
              'model-channel-advanced-fallback-hint',
              l10n.channelFallback,
              l10n.channelFallbackHint(_fallbackLimit),
            ),
            for (final (index, other) in _others.indexed)
              _toggleRow(
                data,
                'model-channel-advanced-fallback-$index',
                other.name,
                null,
                _draft.fallbackIds.contains(other.id),
                idle && (_draft.fallbackIds.contains(other.id) || _draft.fallbackIds.length < _fallbackLimit),
                (on) async => _toggleFallback(ticket, index, on),
              ),
          ],
          {
            ...data.link(
              'model-channel-advanced-pi-reasoning',
              l10n.channelPiReasoning,
              guarded(() => unawaited(_editPiReasoning(ticket))),
              detail: _draft.models.isEmpty
                  ? l10n.channelPiReasoningEmpty
                  : l10n.channelPiReasoningCount(_draft.piReasoningModelList.length, _draft.models.length),
            ),
            'icon': AppIcons.modelItem.codePoint,
          },
          info('model-channel-advanced-pi-reasoning-hint', l10n.channelPiReasoning, l10n.channelPiReasoningHint),
          _draftRow(
            data,
            ticket,
            'model-channel-advanced-note',
            l10n.channelNote,
            _draft.note,
            (value) => _draft.note.text = value,
            hint: l10n.channelNoteHint,
          ),
        ]);

        void pairRows(String role, String title, String hint, String nameHint, List<PairDraft> pairs) {
          advanced.addAll([
            info('model-channel-advanced-$role-hint', title, hint),
            for (final (index, pair) in pairs.indexed) ...[
              data.link(
                'model-channel-advanced-$role-$index',
                pair.name.text.isEmpty ? nameHint : pair.name.text,
                guarded(() => unawaited(_editPair(ticket, pairs, index))),
                detail: pair.value.text.isEmpty ? l10n.commonNotSet : '••••',
              ),
              data.link(
                'model-channel-advanced-$role-remove-$index',
                l10n.commonDelete,
                guarded(() => _removePair(ticket, pairs, index)),
                detail: pair.name.text.isEmpty ? null : pair.name.text,
              ),
            ],
            data.link(
              'model-channel-advanced-$role-add',
              l10n.channelPairAdd,
              guarded(() => unawaited(_addPair(ticket, pairs))),
              detail: title,
            ),
          ]);
        }

        pairRows('headers', l10n.channelHeaders, l10n.channelHeadersHint, 'x-custom-header', _draft.headers);
        pairRows('extra-env', l10n.channelExtraEnv, l10n.channelExtraEnvHint, 'ENV_NAME', _draft.extraEnv);
      }
      groups.add(data.group('model-channel-advanced-group', '', advanced));

      final users = <NativeRow>[];
      for (final target in _targets) {
        if (!_fits(target)) continue;
        users.add(
          _toggleRow(
            data,
            'model-channel-user-${target.backend}',
            target.label,
            _busy == target.backend
                ? l10n.commonInProgress
                : [if (_userNote(target)?.isNotEmpty ?? false) _userNote(target)!].join(' · '),
            _on(target.backend),
            idle && target.installed,
            (on) => _toggle(ticket, target.backend, on),
          ),
        );
      }
      if (_credential == null && (_fitsDsh || channel?.dsh != null)) {
        users.add(
          _toggleRow(
            data,
            'model-channel-user-dsh',
            'DSH',
            _busy == channelDshId
                ? l10n.commonInProgress
                : _new
                ? null
                : l10n.modelChannelDshNote,
            _on(channelDshId),
            idle,
            (on) => _toggle(ticket, channelDshId, on),
          ),
        );
      }
      if (users.isEmpty) users.add(info('model-channel-users-empty', l10n.modelChannelNoUsers, ''));
      groups.add(data.group('model-channel-users-group', l10n.channelUsers, users, footer: l10n.channelUsersNote));

      if (_error case final error?) {
        groups.add(
          data.group('model-channel-error-group', '', [note('model-channel-error', error, '', AppIcons.error, danger)]),
        );
      }
      groups.add(
        data.group('model-channel-action-group', '', [
          {
            ...data.link(
              'model-channel-save',
              _saving ? l10n.agentApiKeySaving : l10n.commonSave,
              guarded(() => unawaited(_save(ticket))),
              detail: _saving ? l10n.commonInProgress : null,
            ),
            'icon': AppIcons.done.codePoint,
          },
          if (!_new)
            {
              ...data.link('model-channel-remove', l10n.modelChannelRemove, guarded(() => unawaited(_remove(ticket)))),
              'icon': AppIcons.delete.codePoint,
              'tint': danger,
            },
        ]),
      );
    }

    final targetRow = _validationTarget ?? (widget.focusPiModel != null ? 'model-channel-advanced-pi-reasoning' : null);
    return DiscardGuard(
      listenable: _draft,
      isDirty: () => !_saving && (_credential != null || _draft.signature() != _clean),
      child: NativeSettingsPage(
        title: _new ? l10n.modelChannelsAdd : channel!.name,
        subtitle: _new
            ? null
            : !channel!.hasKey
            ? l10n.channelKeyLostShort
            : channel.keyTail?.isNotEmpty == true
            ? 'API Key …${channel.keyTail}'
            : 'API Key',
        data: data,
        groups: groups,
        scope: (
          ticket.route,
          ticket.async,
          ticket.snapshot,
          ticket.revision,
          ticket.overlay,
          ticket.saving,
          ticket.selecting,
          ticket.busy,
          _listing,
          _probing,
          _overlayOpen,
          _pasteToken != null,
          _advancedOpen,
          _draft.endpoints.length,
          _draft.models.length,
          _draft.headers.length,
          _draft.extraEnv.length,
          _draft.key.text.isEmpty,
          _credential,
          _channelRevision,
          _sourceLost,
          _badProtocol,
          _endpointError,
          _keyError,
          _modelError,
          _error,
          _validationTarget,
          _listed,
          _listFailure,
          _probe,
          _probeFailure,
          _staged.length,
        ),
        targetRow: targetRow,
        onCancel: _cancel,
      ),
    );
  }
}
