// Android mirror of AgentInstructionFilePage. Dart keeps the owner, complete
// instruction draft, load/save RPCs, discard guard and every stale-result fence.
// Kotlin renders settings rows under stable role ids; the path stays in display
// text and the instruction body stays in a Flutter multiline editor dialog.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_settings_state.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../common/app_dialog.dart';
import '../common/discard_guard.dart';
import '../features/feature_format.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_instruction_file_page.dart' show instructionFileName;

typedef _RouteTicket = ({
  int generation,
  String backendId,
  String path,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  Object? owner,
});

typedef _PageTicket = ({_RouteTicket route, int revision, String text, bool saving, bool loading, bool dialogOpen});

/// The native Android instruction editor. The shared settings draft row is not
/// used for the body: its current Kotlin model drops `multiline`, so a dialog
/// retains the original TextField's IME, selection, paste and newline behavior.
class NativeAgentInstructionFilePage extends ConsumerStatefulWidget {
  const NativeAgentInstructionFilePage({
    super.key,
    required this.backendId,
    required this.path,
    required this.exists,
    this.owner,
  });

  final String backendId;
  final String path;
  final bool exists;
  final Object? owner;

  @override
  ConsumerState<NativeAgentInstructionFilePage> createState() => _NativeAgentInstructionFilePageState();
}

class _NativeAgentInstructionFilePageState extends ConsumerState<NativeAgentInstructionFilePage> {
  final _text = TextEditingController();
  late final AgentChatController _controller;
  late Object? _owner;
  var _clean = '';
  var _loading = false;
  Object? _loadError;
  var _saving = false;
  String? _error;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _dialogOpen = false;
  var _started = false;
  var _routeCurrent = true;
  Route<dynamic>? _route;
  ModalRoute<dynamic>? _dialogRoute;
  ProviderSubscription<Object?>? _ownerSubscription;

  bool get _owned =>
      mounted && _owner != null && identical(ref.read(agentInventoryOwnerProvider(widget.backendId)), _owner);

  @override
  void initState() {
    super.initState();
    _controller = ref.read(agentChatProvider.notifier);
    _owner = widget.owner ?? ref.read(agentInventoryOwnerProvider(widget.backendId));
    // A -> B -> A retires A's first callbacks too, even if the same connection
    // and client object returns. Owner changes retire session callbacks as well.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    _ownerSubscription = ref.listenManual(agentInventoryOwnerProvider(widget.backendId), (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    // A field dialog is not a new page generation. Returning from another route
    // is: callbacks captured before it must stay retired.
    if (!_routeCurrent && current && !_dialogOpen) {
      _generation++;
      _revision++;
      _saving = false;
      _error = null;
    }
    _routeCurrent = current;
    if (!_started) {
      _started = true;
      if (widget.exists) unawaited(_load());
    }
  }

  @override
  void didUpdateWidget(NativeAgentInstructionFilePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.backendId != widget.backendId ||
        oldWidget.path != widget.path ||
        oldWidget.exists != widget.exists ||
        !identical(oldWidget.owner, widget.owner)) {
      if (oldWidget.backendId != widget.backendId) {
        _ownerSubscription?.close();
        _ownerSubscription = ref.listenManual(agentInventoryOwnerProvider(widget.backendId), (_, _) => _retire());
      }
      _generation++;
      _revision++;
      _overlay++;
      _saving = false;
      _loading = false;
      _dialogOpen = false;
      _loadError = null;
      _error = null;
      _owner = widget.owner ?? ref.read(agentInventoryOwnerProvider(widget.backendId));
      _text.clear();
      _clean = '';
      _closeDialog();
      if (widget.exists) unawaited(_load());
    }
  }

  @override
  void dispose() {
    _generation++;
    _ownerSubscription?.close();
    _text.dispose();
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    _generation++;
    _revision++;
    _overlay++;
    _saving = false;
    _loading = false;
    _dialogOpen = false;
    _loadError = null;
    _error = null;
    _closeDialog();
  }

  void _closeDialog() {
    final dialog = _dialogRoute;
    if (dialog == null) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !identical(dialog, _dialogRoute) || !dialog.isCurrent) return;
      navigator.pop();
    });
  }

  _RouteTicket _routeTicket() => (
    generation: _generation,
    backendId: widget.backendId,
    path: widget.path,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    client: ref.read(activeConnectionProvider).value?.client,
    owner: _owner,
  );

  _PageTicket _ticket() => (
    route: _routeTicket(),
    revision: _revision,
    text: _text.text,
    saving: _saving,
    loading: _loading,
    dialogOpen: _dialogOpen,
  );

  bool _baseOwns(_RouteTicket ticket) =>
      mounted &&
      _owned &&
      ticket.generation == _generation &&
      ticket.backendId == widget.backendId &&
      ticket.path == widget.path &&
      ticket.host == ref.read(activeHostProvider) &&
      identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
      identical(ticket.client, ref.read(activeConnectionProvider).value?.client) &&
      identical(ticket.owner, _owner) &&
      identical(ticket.route, _route) &&
      identical(_route, ModalRoute.of(context)) &&
      ticket.route?.isActive == true;

  bool _rowOwns(_PageTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      !ticket.saving &&
      !ticket.loading &&
      !ticket.dialogOpen &&
      !_saving &&
      !_loading &&
      !_dialogOpen;

  bool _loadOwns(_PageTicket ticket) =>
      _baseOwns(ticket.route) &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      ticket.loading &&
      _loading &&
      !_saving &&
      !_dialogOpen;

  bool _saveOwns(_PageTicket ticket) =>
      _baseOwns(ticket.route) &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      ticket.saving &&
      _saving &&
      !_loading &&
      !_dialogOpen;

  bool _dialogResultOwns(_PageTicket ticket, int overlay) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      overlay == _overlay &&
      _dialogOpen &&
      !_saving &&
      !_loading;

  Future<void> _load() async {
    if (!_owned || !widget.exists || _loading || _saving || _dialogOpen) return;
    setState(() {
      _loading = true;
      _loadError = null;
    });
    final operation = _ticket();
    try {
      final text = await _controller.instructionFile(widget.path);
      if (!_loadOwns(operation)) return;
      setState(() {
        _text.text = _clean = text;
        _loading = false;
      });
    } catch (error) {
      if (!_loadOwns(operation)) return;
      setState(() {
        _loadError = error;
        _loading = false;
      });
    }
  }

  Future<void> _editBody(_PageTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final editor = TextEditingController(text: _text.text);
    final overlay = ++_overlay;
    ModalRoute<dynamic>? dialogRoute;
    setState(() => _dialogOpen = true);
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          _dialogRoute = dialogRoute;
          return AlertDialog(
            title: Text(instructionFileName(widget.path)),
            content: SizedBox(
              width: 560,
              child: SingleChildScrollView(
                child: TextField(
                  controller: editor,
                  autofocus: true,
                  minLines: 12,
                  maxLines: null,
                  keyboardType: TextInputType.multiline,
                  style: AppType.mono(size: 13.5, color: Theme.of(dialog).colorScheme.onSurface, height: 1.5),
                  autocorrect: false,
                  enableSuggestions: false,
                  decoration: InputDecoration(hintText: l10n.agentInstructionPlaceholder),
                ),
              ),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
              FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.commonSave)),
            ],
          );
        },
      );
      if (!_dialogResultOwns(ticket, overlay) || accepted != true) return;
      setState(() {
        _text.text = editor.text;
        _revision++;
      });
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      if (identical(_dialogRoute, dialogRoute)) _dialogRoute = null;
      if (mounted && overlay == _overlay) setState(() => _dialogOpen = false);
    }
  }

  Future<void> _save(_PageTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final text = _text.text;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _saving = true;
      _error = null;
    });
    final operation = _ticket();
    try {
      await _controller.saveInstructionFile(widget.path, text);
      if (!_saveOwns(operation)) return;
      Feel.finished();
      // A new file is there now. A covered but still-active page refreshes its
      // inventory, while only the original current route may be popped.
      ref.invalidate(agentInventoryProvider(widget.backendId));
      _clean = text;
      final route = operation.route.route;
      if (route == null || !route.isActive || !route.isCurrent || !identical(ModalRoute.of(context), route)) {
        setState(() => _saving = false);
        return;
      }
      Navigator.of(context).pop();
    } catch (error) {
      if (!_saveOwns(operation)) return;
      setState(() {
        _saving = false;
        _error = agentOpUnsupported(error)
            ? l10n.agentInventoryUpdateHostHint
            : l10n.agentInstructionSaveFailed(error is DshException ? error.message : '$error');
      });
    }
  }

  void _cancel(_PageTicket ticket) {
    if (!_baseOwns(ticket.route) || ticket.route.route?.isActive != true) return;
    Navigator.of(context).maybePop();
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
    final owner = ref.watch(agentInventoryOwnerProvider(widget.backendId));
    final ticket = _ticket();
    final owned = owner != null && identical(owner, _owner);
    final editable = owned && _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final muted = Theme.of(context).colorScheme.outline.toARGB32();
    final title = instructionFileName(widget.path);

    if (_loading && owned && _baseOwns(ticket.route)) {
      groups.add(
        data.group('agent-instruction-state', '', [data.info('agent-instruction-loading', l10n.stateLoading, '')]),
      );
    } else if (_loadError case final error? when owned && _baseOwns(ticket.route)) {
      groups.add(
        data.group('agent-instruction-state', '', [
          if (agentOpUnsupported(error))
            _note(
              data,
              'agent-instruction-error',
              l10n.agentInventoryUpdateHost,
              l10n.agentInventoryUpdateHostHint,
              AppIcons.checkUpdate,
              muted,
            )
          else ...[
            _note(
              data,
              'agent-instruction-error',
              l10n.agentInstructionLoadFailed,
              featureErrorReason(error) ?? '',
              AppIcons.error,
              danger,
            ),
            data.link('agent-instruction-retry', l10n.commonRetry, editable ? () => unawaited(_load()) : null),
          ],
        ]),
      );
    } else if (!owned || !_baseOwns(ticket.route)) {
      groups.add(
        data.group('agent-instruction-state', '', [
          _note(data, 'agent-instruction-error', l10n.voiceScribeHostChanged, '', AppIcons.error, danger),
        ]),
      );
    } else {
      groups.add(
        data.group('agent-instruction-content', '', [
          data.info('agent-instruction-path', widget.path, widget.exists ? '' : l10n.agentInstructionNew, mono: true),
          data.link(
            'agent-instruction-editor',
            l10n.commonEdit,
            editable ? () => unawaited(_editBody(ticket)) : null,
            detail: _text.text.isEmpty ? l10n.agentInstructionPlaceholder : null,
          ),
        ]),
      );
      if (_error case final error?) {
        groups.add(
          data.group('agent-instruction-error-group', '', [
            _note(data, 'agent-instruction-save-error', l10n.commonSaveFailed, error, AppIcons.error, danger),
          ]),
        );
      }
      groups.add(
        data.group('agent-instruction-actions', '', [
          {
            ...data.link(
              'agent-instruction-save',
              _saving ? l10n.agentApiKeySaving : l10n.commonSave,
              editable ? () => unawaited(_save(ticket)) : null,
              detail: _saving ? l10n.commonInProgress : null,
            ),
            'icon': AppIcons.done.codePoint,
          },
          data.link('agent-instruction-cancel', l10n.commonCancel, () => _cancel(ticket)),
        ]),
      );
    }

    return DiscardGuard(
      listenable: _text,
      isDirty: () => !_saving && _text.text != _clean,
      child: NativeSettingsPage(
        title: title,
        data: data,
        groups: groups,
        scope: (
          ticket.route,
          ticket.revision,
          ticket.text,
          ticket.saving,
          ticket.loading,
          ticket.dialogOpen,
          owned,
          _loadError,
          _error,
          owner,
        ),
        targetRow: _error == null ? null : 'agent-instruction-save-error',
        onCancel: () => Navigator.of(context).maybePop(),
      ),
    );
  }
}
