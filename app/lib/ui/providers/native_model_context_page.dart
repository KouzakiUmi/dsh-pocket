// Android mirror of ModelContextPage. Dart keeps the complete context draft,
// token parsing/validation, override write, discard guard and stale-callback
// fences. Kotlin renders settings rows under stable role ids; the model id is
// display text only. The capacity editor stays in Flutter so the original
// character filter, length limit, IME action and exact spelling are preserved.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/providers_state.dart';
import '../../state/read_list_identity.dart';
import '../../state/subscriptions_state.dart';
import '../common/app_dialog.dart';
import '../common/discard_guard.dart';
import '../settings/native_settings_page.dart';
import '../theme/theme.dart';
import 'provider_model_page.dart' show contextPresets;

typedef _ContextRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
  ProviderBackend? backend,
  Subscription subscription,
  String routeId,
  String modelId,
  String modelName,
});

typedef _ContextTicket = ({
  _ContextRouteTicket route,
  int revision,
  String text,
  int? context,
  ModelOverride? current,
  bool saving,
  bool dialogOpen,
  int overlay,
});

/// The native Android context override editor. The public ModelContextPage
/// dispatches here without retaining a Flutter page fallback.
class NativeModelContextPage extends ConsumerStatefulWidget {
  const NativeModelContextPage({
    super.key,
    required this.subscription,
    required this.route,
    required this.modelId,
    required this.modelName,
    this.current,
  });

  final Subscription subscription;
  final String route;
  final String modelId;
  final String modelName;
  final ModelOverride? current;

  @override
  ConsumerState<NativeModelContextPage> createState() => _NativeModelContextPageState();
}

class _NativeModelContextPageState extends ConsumerState<NativeModelContextPage> {
  late ModelOverride? _current;
  late int? _initialContext;
  late final TextEditingController _text;
  late int? _context;
  String? _error;
  String? _formError;
  bool _saving = false;
  bool _dialogOpen = false;
  int _generation = 0;
  int _revision = 0;
  int _overlay = 0;
  bool _routeCurrent = true;
  Route<dynamic>? _route;
  Route<dynamic>? _dialogRoute;

  bool get _busy => _saving;

  @override
  void initState() {
    super.initState();
    _current = widget.current;
    _initialContext = _current?.contextWindow;
    _context = _initialContext;
    _text = TextEditingController(text: _format(_context));
    // A -> B -> A retires A's first callbacks too, even when the same host and
    // client object returns. The live read connection is observed separately.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(providerBackendProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    // The field dialog is part of this page generation. Returning from another
    // route is not: callbacks captured before it must stay retired.
    if (!_routeCurrent && current && !_dialogOpen && _dialogRoute == null) {
      _generation++;
      _revision++;
      _saving = false;
      _error = null;
      _formError = null;
    }
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeModelContextPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final currentChanged =
        !identical(oldWidget.current, widget.current) &&
        jsonEncode(oldWidget.current?.toJson()) != jsonEncode(widget.current?.toJson());
    if (oldWidget.subscription != widget.subscription ||
        oldWidget.route != widget.route ||
        oldWidget.modelId != widget.modelId ||
        oldWidget.modelName != widget.modelName ||
        currentChanged) {
      _retire(resetDraft: true);
    }
  }

  @override
  void dispose() {
    _generation++;
    _overlay++;
    _text.dispose();
    super.dispose();
  }

  static String _format(int? value) => value == null ? '' : formatTokens(value);

  void _replaceDraft() {
    _current = widget.current;
    _initialContext = _current?.contextWindow;
    _context = _initialContext;
    _text.text = _format(_context);
  }

  void _retire({bool resetDraft = false}) {
    if (!mounted) return;
    _generation++;
    _revision++;
    _overlay++;
    _saving = false;
    _dialogOpen = false;
    _error = null;
    _formError = null;
    if (resetDraft) _replaceDraft();
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || route.isCurrent) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        // Retire this page's dialogs, never a replacement page pushed above
        // it before this post-frame callback runs.
        return candidate is! PopupRoute<dynamic>;
      });
    });
  }

  bool _baseOwns(_ContextTicket ticket) =>
      mounted &&
      ticket.route.generation == _generation &&
      ticket.route.subscription == widget.subscription &&
      ticket.route.routeId == widget.route &&
      ticket.route.modelId == widget.modelId &&
      ticket.route.modelName == widget.modelName &&
      identical(_current, ticket.current) &&
      identical(ticket.route.route, _route) &&
      identical(_route, ModalRoute.of(context)) &&
      ticket.route.route?.isActive == true &&
      ticket.route.host == ref.read(activeHostProvider) &&
      identical(ref.read(activeConnectionProvider).value, ticket.route.connection) &&
      identical(ref.read(readListLiveConnectionProvider), ticket.route.liveConnection) &&
      identical(
        ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
        ticket.route.client,
      ) &&
      identical(ref.read(providerBackendProvider), ticket.route.backend);

  bool _rowOwns(_ContextTicket ticket) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      ticket.context == _context &&
      ticket.overlay == _overlay &&
      !ticket.saving &&
      !ticket.dialogOpen &&
      !_saving &&
      !_dialogOpen;

  bool _operationOwns(_ContextTicket ticket) =>
      _baseOwns(ticket) &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      ticket.context == _context &&
      ticket.overlay == _overlay &&
      ticket.saving == _saving;

  bool _saveOwns(_ContextTicket ticket) =>
      _operationOwns(ticket) && _route?.isCurrent == true && ticket.saving && _saving && !_dialogOpen;

  bool _dialogResultOwns(_ContextTicket ticket, int overlay) =>
      _baseOwns(ticket) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      ticket.context == _context &&
      overlay == _overlay &&
      _dialogOpen &&
      !_saving;

  _ContextRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    backend: ref.read(providerBackendProvider),
    subscription: widget.subscription,
    routeId: widget.route,
    modelId: widget.modelId,
    modelName: widget.modelName,
  );

  _ContextTicket _ticket() => (
    route: _routeTicket(),
    revision: _revision,
    text: _text.text,
    context: _context,
    current: _current,
    saving: _saving,
    dialogOpen: _dialogOpen,
    overlay: _overlay,
  );

  bool get _dirty => _text.text != _format(_initialContext);

  Future<void> _edit(_ContextTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final editor = TextEditingController(text: _text.text);
    final overlay = ++_overlay;
    ModalRoute<dynamic>? dialogRoute;
    NavigatorState? dialogNavigator;
    var closing = false;
    setState(() => _dialogOpen = true);
    bool ownsDialog() =>
        !closing &&
        mounted &&
        _dialogOpen &&
        overlay == _overlay &&
        identical(_dialogRoute, dialogRoute) &&
        _dialogRoute?.isCurrent == true &&
        _baseOwns(ticket);
    void accept() {
      if (!ownsDialog()) return;
      closing = true;
      (dialogNavigator ?? Navigator.of(context, rootNavigator: true)).pop(editor.text);
    }

    void cancel() {
      if (!ownsDialog()) return;
      closing = true;
      (dialogNavigator ?? Navigator.of(context, rootNavigator: true)).pop();
    }

    try {
      final accepted = await showAppDialog<String>(
        context: context,
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          dialogNavigator = Navigator.of(dialog, rootNavigator: true);
          _dialogRoute = dialogRoute;
          return AlertDialog(
            title: Text(l10n.engineModelContextLength),
            content: TextField(
              controller: editor,
              autofocus: true,
              autocorrect: false,
              enableSuggestions: false,
              textInputAction: TextInputAction.done,
              onSubmitted: (_) => accept(),
              inputFormatters: [
                FilteringTextInputFormatter.allow(RegExp(r'[0-9kKmM., _]')),
                LengthLimitingTextInputFormatter(12),
              ],
              decoration: InputDecoration(hintText: l10n.commonDefault),
            ),
            actions: [
              TextButton(onPressed: cancel, child: Text(l10n.commonCancel)),
              FilledButton(onPressed: accept, child: Text(l10n.commonSave)),
            ],
          );
        },
      );
      if (!_dialogResultOwns(ticket, overlay) || accepted == null) return;
      setState(() {
        _text.text = accepted;
        _context = parseTokenCount(accepted);
        _error = tokenCountError(accepted);
        _formError = null;
        _revision++;
      });
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      if (identical(_dialogRoute, dialogRoute)) {
        final finished = dialogRoute;
        // Keep the identity through the returning frame so didChangeDependencies
        // cannot mistake the editor pop for a return from another page.
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted && identical(_dialogRoute, finished)) _dialogRoute = null;
        });
      }
      if (mounted && overlay == _overlay) setState(() => _dialogOpen = false);
    }
  }

  void _pick(_ContextTicket ticket, int preset) {
    if (!_rowOwns(ticket)) return;
    setState(() {
      _context = _context == preset ? null : preset;
      _text.text = _format(_context);
      _error = null;
      _formError = null;
      _revision++;
    });
  }

  Future<void> _submit(_ContextTicket ticket) async {
    if (_busy || !_rowOwns(ticket)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final typed = _text.text.trim();
    final value = typed.isEmpty ? null : parseTokenCount(typed);
    if (typed.isNotEmpty && value == null) {
      setState(() => _error = appL10n.stateProviderTokenCountInvalid);
      return;
    }
    final backend = ticket.route.backend;
    if (backend == null) return;
    // Preserve every other override field; only the context length changes.
    final next = (ticket.current ?? const ModelOverride()).withContextWindow(value);
    final profileAsync = ref.read(subscriptionProfileProvider(ticket.route.subscription));
    final profile = profileAsync.value;
    final last = (profile?.modelOverrides.length ?? 2) <= 1;
    setState(() {
      _saving = true;
      _formError = null;
    });
    final operation = _ticket();
    try {
      if (next.isEmpty) {
        await backend.clearModelOverride(ticket.route.routeId, ticket.route.modelId, last: last);
      } else {
        await backend.setModelOverride(ticket.route.routeId, ticket.route.modelId, next);
      }
      if (!_saveOwns(operation)) return;
      ref.invalidate(subscriptionProfileProvider(ticket.route.subscription));
      Navigator.of(context).pop();
    } catch (error) {
      if (!_saveOwns(operation)) return;
      setState(() => _formError = context.l10n.engineProviderSaveFailed(describeProviderError(error)));
    } finally {
      if (_operationOwns(operation)) setState(() => _saving = false);
    }
  }

  void _cancel(_ContextTicket ticket) {
    if (!_baseOwns(ticket) || ticket.route.route?.isActive != true) return;
    Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(providerBackendProvider);
    final ticket = _ticket();
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final danger = DshColors.of(context).danger.toARGB32();
    final value = _text.text.isEmpty ? l10n.commonDefault : _text.text;

    if (editable) {
      for (final preset in contextPresets) {
        data.actions['model-context-preset-$preset'] = (next) {
          if (next is! bool || !_rowOwns(ticket)) return;
          Feel.tap();
          _pick(ticket, preset);
        };
      }
    }

    final groups = <NativeRow>[
      data.group('model-context-limits', l10n.engineModelTokenLimits, [
        data.link(
          'model-context-window',
          l10n.engineModelContextLength,
          editable ? () => unawaited(_edit(ticket)) : null,
          detail: value,
        ),
        for (final preset in contextPresets)
          {
            'id': 'model-context-preset-$preset',
            'kind': 'toggle',
            'title': formatTokens(preset),
            'detail': '',
            'value': _context == preset,
            'enabled': editable,
          },
        if (_error case final error?)
          {
            'id': 'model-context-error',
            'kind': 'info',
            'title': l10n.engineModelContextLength,
            'detail': error,
            'enabled': true,
            'detailColor': danger,
          },
      ], footer: l10n.engineModelContextOverrideHint),
      data.group('model-context-actions', '', [
        if (_formError case final error?)
          {
            'id': 'model-context-save-error',
            'kind': 'info',
            'title': l10n.commonSaveFailed,
            'detail': error,
            'enabled': true,
            'detailColor': danger,
          },
        {
          ...data.link(
            'model-context-save',
            _saving ? l10n.engineProviderSaving : l10n.commonSave,
            editable && ticket.route.backend != null ? () => unawaited(_submit(ticket)) : null,
            detail: _saving ? l10n.commonInProgress : null,
          ),
        },
        data.link('model-context-cancel', l10n.commonCancel, _baseOwns(ticket) ? () => _cancel(ticket) : null),
      ]),
    ];

    return DiscardGuard(
      listenable: _text,
      isDirty: () => !_busy && _dirty,
      child: NativeSettingsPage(
        title: widget.modelName,
        subtitle: widget.modelName == widget.modelId ? null : widget.modelId,
        data: data,
        groups: groups,
        scope: (
          ticket.route,
          ticket.revision,
          ticket.text,
          ticket.context,
          ticket.current,
          ticket.saving,
          ticket.dialogOpen,
          ticket.overlay,
          _error,
          _formError,
        ),
        targetRow: _error == null ? null : 'model-context-error',
        onCancel: () => Navigator.of(context).maybePop(),
      ),
    );
  }
}
