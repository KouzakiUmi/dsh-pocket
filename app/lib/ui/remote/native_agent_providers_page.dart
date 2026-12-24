// Android mirror of the external agent's 「登录」 page for a service-list
// agent (pi). Dart keeps the Host auth calls, defaults, refresh, busy state,
// dialogs and every stale-callback check; Kotlin only renders translated rows
// under positional ids. The per-service sign-in route chooses its own native
// mirror; shared model channels and custom endpoints stay Flutter pages.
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
import '../../state/model_channels_state.dart';
import '../bots/bot_sheets.dart' show confirmDelete;
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import 'agent_api_keys_page.dart';
import 'agent_providers_page.dart' show agentProviderHow, agentProviderLoginRoute, agentProvidersCommon;
import 'model_channels_page.dart';

/// The page generation, target, channel and view a row callback belongs to.
typedef _ProvidersTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  AgentChannel? channel,
  AgentBackendAuthView? view,
});

/// Android mirror of [AgentProvidersPage]. Dart keeps `_channel`, `_defaults`,
/// `_client`, `_view`, `_busy` and every RPC/dialog/refresh; Kotlin only
/// renders translated display fields under stable `agent-providers-…` ids.
class NativeAgentProvidersPage extends ConsumerStatefulWidget {
  const NativeAgentProvidersPage({super.key, required this.backendId, this.choose = false});

  final String backendId;

  /// Opened to start using the agent: once a service is connected it becomes
  /// the chat's agent and the page closes.
  final bool choose;

  @override
  ConsumerState<NativeAgentProvidersPage> createState() => _NativeAgentProvidersPageState();
}

class _NativeAgentProvidersPageState extends ConsumerState<NativeAgentProvidersPage> {
  AgentChannel? _channel;
  AgentHostDefaultsController? _defaults;
  HostConnection? _connection;
  DshClient? _client;
  HostRef? _host;
  AgentBackendAuthView? _view;
  var _checking = true;
  String? _checkError;
  var _all = false;

  /// The service being disconnected.
  String? _busy;
  int _generation = 0;
  int _checkRead = 0;

  String get _id => widget.backendId;

  @override
  void initState() {
    super.initState();
    _bind(ref.read(activeHostProvider), ref.read(activeConnectionProvider).value);
    // A host or connection change retires every captured row callback and
    // in-flight result, even when the page later returns to the same host.
    ref.listenManual(activeHostProvider, (_, _) => _targetChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _targetChanged());
  }

  void _targetChanged() {
    if (!mounted) return;
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).value;
    if (host == _host && identical(connection, _connection)) return;
    _retire();
    _bind(host, connection);
  }

  void _retire() {
    _generation++;
    _checkRead++;
    final old = _channel;
    _channel = null;
    _defaults = null;
    _connection = null;
    _client = null;
    _host = null;
    _view = null;
    _checking = true;
    _checkError = null;
    _all = false;
    _busy = null;
    if (old != null) unawaited(old.dispose().catchError((Object _) {}));
  }

  void _bind(HostRef host, HostConnection? connection) {
    _host = host;
    _connection = connection;
    _client = connection?.client;
    _view = null;
    _checking = connection != null;
    _checkError = null;
    _all = false;
    _busy = null;
    if (connection == null) {
      _defaults = null;
      return;
    }
    _defaults = ref.read(agentHostDefaultsProvider((host: host, backend: _id)).notifier);
    _channel = connection.client.openAgentChannel();
    unawaited(_check());
  }

  @override
  void dispose() {
    _generation++;
    _checkRead++;
    final channel = _channel;
    _channel = null;
    _defaults = null;
    _connection = null;
    _client = null;
    _host = null;
    _view = null;
    _busy = null;
    if (channel != null) unawaited(channel.dispose().catchError((Object _) {}));
    super.dispose();
  }

  bool get _current =>
      mounted &&
      _host == ref.read(activeHostProvider) &&
      identical(_connection, ref.read(activeConnectionProvider).value) &&
      identical(_client, ref.read(activeConnectionProvider).value?.client);

  bool _owns(_ProvidersTicket ticket) =>
      _current &&
      ticket.generation == _generation &&
      ticket.host == ref.read(activeHostProvider) &&
      identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
      identical(ticket.client, ref.read(activeConnectionProvider).value?.client) &&
      identical(ticket.connection, _connection) &&
      identical(ticket.client, _client) &&
      identical(ticket.channel, _channel);

  bool _rowOwns(_ProvidersTicket ticket) => _owns(ticket) && identical(ticket.view, _view);

  _ProvidersTicket _ticket(AgentBackendAuthView? view) => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    client: _client,
    channel: _channel,
    view: view,
  );

  Future<void> _check({bool quiet = false}) async {
    final ticket = _ticket(_view);
    final channel = ticket.channel;
    if (channel == null) return;
    if (!quiet) {
      if (!_owns(ticket)) return;
      setState(() {
        _checking = true;
        _checkError = null;
      });
    }
    final read = ++_checkRead;
    bool current() => _owns(ticket) && read == _checkRead;
    try {
      final view = await channel.backendAuthStatus(_id);
      if (!current()) return;
      setState(() {
        _view = view;
        _checking = false;
      });
    } on DshException catch (error) {
      if (!current() || quiet) return;
      // Not installed on the Host: the page says so in its own words.
      final absent = error is DshRemoteException && error.code == 'agent-backends/not-installed';
      setState(() {
        _checking = false;
        _view = absent ? null : _view;
        _checkError = absent ? null : error.message;
      });
    }
  }

  Future<void> _connect(_ProvidersTicket ticket, AgentAuthProvider provider, String type) async {
    if (_busy != null || !_rowOwns(ticket)) return;
    final connected = await Navigator.of(context)
        .push<bool>(agentProviderLoginRoute(backendId: _id, provider: provider, type: type));
    bool live() => mounted && _busy == null && _owns(ticket);
    if (!live() || !identical(ticket.view, _view)) return;
    await _check(quiet: true);
    if (!live()) return;
    if (connected != true) return;
    final defaults = _defaults;
    if (defaults == null) return;
    await defaults.resetModels(providers: {provider.id});
    if (!live()) return;
    ref.read(agentBackendsRefreshProvider.notifier).refresh();
    ref.invalidate(modelChannelsProvider);
    if (widget.choose) _choose(_ticket(_view));
  }

  void _choose(_ProvidersTicket ticket) {
    if (_busy != null || !_rowOwns(ticket)) return;
    final navigator = Navigator.of(context);
    unawaited(ref.read(agentBackendChoiceProvider.notifier).select(_id));
    navigator.pop();
  }

  Future<void> _disconnect(_ProvidersTicket ticket, AgentAuthProvider provider) async {
    if (_busy != null || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final sure = await confirmDelete(
      context,
      title: l10n.agentProvidersDisconnectTitle(provider.name),
      body: l10n.agentProvidersDisconnectBody,
    );
    if (!sure || !mounted) return;
    if (_busy != null || !_owns(ticket) || !identical(ticket.view, _view)) return;
    setState(() => _busy = provider.id);
    try {
      final channel = _channel;
      if (channel == null || !_owns(ticket)) return;
      final view = await channel.logoutBackendProvider(_id, provider.id);
      if (!mounted || !_owns(ticket)) return;
      final defaults = _defaults;
      if (defaults == null) return;
      await defaults.resetModels(providers: {provider.id});
      if (!mounted || !_owns(ticket)) return;
      Feel.thud();
      setState(() => _view = view);
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
      ref.invalidate(modelChannelsProvider);
    } on DshException catch (error) {
      if (mounted && _owns(ticket)) {
        ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(error.message)));
      }
    } finally {
      if (mounted && _owns(ticket) && _busy == provider.id) {
        setState(() => _busy = null);
      }
    }
  }

  /// The Host's shared channels reach pi as custom endpoints; an older Host
  /// has pi's own list.
  Future<void> _openEndpoints(_ProvidersTicket ticket) async {
    if (_busy != null || !_rowOwns(ticket)) return;
    final bool shared;
    try {
      shared = await ref.read(modelChannelsProvider.future) != null;
    } on Object {
      // The shared page shows the host error and a retry action.
      if (mounted && _busy == null && _rowOwns(ticket)) {
        await Navigator.of(context).push<void>(ModelChannelsPage.route(_id));
      }
      return;
    }
    if (!mounted || _busy != null || !_rowOwns(ticket)) return;
    await Navigator.of(context).push<void>(shared ? ModelChannelsPage.route(_id) : AgentApiKeysPage.route(_id));
    if (mounted && _busy == null && _owns(ticket)) {
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(modelChannelsProvider);
    final snapshot = ref.watch(agentBackendsProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final backend = snapshot.value?.backends.where((b) => b.id == _id).firstOrNull;
    final label = backend?.label ?? _id;
    final view = _view;
    final ready = view?.providers.where((p) => p.ready).length ?? 0;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    if (_channel == null) {
      groups.add(data.group('agent-providers-state', '', [nativeOfflineRow(ref, data)]));
    } else if (_checking) {
      groups.add(
        data.group('agent-providers-state', '', [data.info('agent-providers-checking', l10n.agentLoginChecking, '')]),
      );
    } else if (_checkError case final error?) {
      final ticket = _ticket(view);
      groups.add(
        data.group('agent-providers-state', '', [
          data.info('agent-providers-error', l10n.agentLoginFailed, error),
          data.link(
            'agent-providers-retry',
            l10n.commonRetry,
            _busy == null
                ? () {
                    if (_busy != null || _checking || _checkError == null || !_rowOwns(ticket)) return;
                    unawaited(_check());
                  }
                : null,
          ),
        ]),
      );
    } else if (view == null || view.providers.isEmpty) {
      final ticket = _ticket(view);
      groups.add(
        data.group('agent-providers-state', '', [
          data.info('agent-providers-unavailable', l10n.agentProvidersUnavailable(label), ''),
          data.link(
            'agent-providers-retry',
            l10n.commonRetry,
            _busy == null
                ? () {
                    if (_busy != null || _checking || _checkError != null || !_rowOwns(ticket)) return;
                    if (_view != null && _view!.providers.isNotEmpty) return;
                    unawaited(_check());
                  }
                : null,
          ),
        ]),
      );
    } else {
      _body(data, l10n, view, groups);
    }
    return NativeSettingsPage(
      title: l10n.agentLoginTitle(label),
      subtitle: view == null || _checking
          ? null
          : (ready == 0 ? l10n.agentProvidersNone : l10n.agentProvidersReadyCount(ready)),
      data: data,
      groups: groups,
      // The page's own host, connection, channel, view and operation: a
      // retired page's rows are turned off, never re-armed for a replacement.
      scope: (host, connection, _channel, _client, _view, _checking, _checkError, _all, _busy, _generation),
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }

  void _body(NativeSettingsData data, L10n l10n, AgentBackendAuthView view, List<NativeRow> groups) {
    final ticket = _ticket(view);
    final idle = _busy == null;
    bool rowOwns() => _rowOwns(ticket);
    VoidCallback? guarded(VoidCallback run) => idle
        ? () {
            if (_busy != null || !rowOwns()) return;
            run();
          }
        : null;

    final connected = view.providers.where((p) => p.ready).toList();
    final accounts = view.providers.where((p) => p.signIn != null).toList();
    final byId = {for (final p in view.providers.where((p) => p.apiKey != null)) p.id: p};
    final common = [for (final id in agentProvidersCommon) ?byId[id]];
    final rest = byId.values.where((p) => !agentProvidersCommon.contains(p.id)).toList();

    NativeRow providerRow(String id, AgentAuthProvider provider, String type) {
      final on = provider.ready && provider.via == type;
      final row = data.link(
        id,
        provider.name,
        !on && idle ? guarded(() => unawaited(_connect(ticket, provider, type))) : null,
        detail: _busy == provider.id ? l10n.commonInProgress : null,
      );
      if (on) row['icon'] = AppIcons.selected.codePoint;
      return row;
    }

    NativeRow connectedRow(int index, AgentAuthProvider provider) {
      final busy = _busy == provider.id;
      final detail = busy ? l10n.commonInProgress : agentProviderHow(l10n, provider);
      final id = 'agent-providers-connected-$index';
      // What an environment variable on the Host supplies is not the App's to remove.
      if (provider.source != 'stored') return data.info(id, provider.name, detail);
      return data.link(
        id,
        provider.name,
        idle ? guarded(() => unawaited(_disconnect(ticket, provider))) : null,
        detail: detail,
      );
    }

    if (connected.isNotEmpty) {
      groups.add(
        data.group('agent-providers-connected', l10n.agentProvidersConnected, [
          for (final (index, provider) in connected.indexed) connectedRow(index, provider),
        ]),
      );
    }
    if (accounts.isNotEmpty) {
      groups.add(
        data.group('agent-providers-accounts', l10n.agentProvidersAccounts, [
          for (final (index, provider) in accounts.indexed)
            providerRow('agent-providers-account-$index', provider, 'oauth'),
        ]),
      );
      groups.add(
        data.group('agent-providers-plan-group', '', [data.info('agent-providers-plan', l10n.agentProvidersPlan, '')]),
      );
    }
    final keys = <NativeRow>[
      for (final (index, provider) in common.indexed) providerRow('agent-providers-key-$index', provider, 'api_key'),
      if (rest.isNotEmpty) ...[
        {
          ...data.link('agent-providers-more', l10n.agentProvidersAll(rest.length), () {
            if (!rowOwns()) return;
            setState(() => _all = !_all);
          }),
          'icon': (_all ? AppIcons.collapse : AppIcons.expand).codePoint,
        },
        if (_all)
          for (final (index, provider) in rest.indexed)
            providerRow('agent-providers-key-${common.length + index}', provider, 'api_key'),
      ],
      {
        ...data.link(
          'agent-providers-custom',
          l10n.agentProvidersCustom,
          idle ? guarded(() => unawaited(_openEndpoints(ticket))) : null,
          detail: l10n.agentProvidersCustomHint,
        ),
        'icon': AppIcons.link.codePoint,
      },
    ];
    groups.add(data.group('agent-providers-keys', l10n.agentProvidersKeys, keys));
    groups.add(
      data.group('agent-providers-note-group', '', [data.info('agent-providers-note', l10n.agentProvidersNote, '')]),
    );
    if (widget.choose) {
      groups.add(
        data.group('agent-providers-choose-group', '', [
          data.link('agent-providers-choose', l10n.agentBackendUseAnyway, idle ? guarded(() => _choose(ticket)) : null),
        ]),
      );
    }
  }
}
