// Android mirror of ProviderDetailPage. Dart keeps the provider read, probe,
// confirmation, child routes and every stale-callback fence. Kotlin only
// renders translated settings rows under stable positional ids; provider ids,
// key references and credential values never become row ids or channel fields.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/providers_state.dart';
import '../../state/read_list_identity.dart';
import '../common/app_dialog.dart';
import '../common/status_dot.dart';
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'provider_form_page.dart';
import 'provider_model_page.dart';
import 'provider_widgets.dart';

typedef _ProviderRouteTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
});

typedef _ProviderTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
  AsyncValue<ProvidersSnapshot?> async,
  ProvidersSnapshot snapshot,
  CustomProvider provider,
  bool readOnly,
  bool canEdit,
  bool canDelete,
  bool busy,
});

/// The outcome of the original 「测试连接」 action.
sealed class _Probe {
  const _Probe();
}

class _Testing extends _Probe {
  const _Testing();
}

class _Passed extends _Probe {
  const _Passed(this.count);
  final int count;
}

class _Failed extends _Probe {
  const _Failed(this.message);
  final String message;
}

String _protocolShort(ProviderApi? api) => switch (api) {
  ProviderApi.openaiCompletions => 'OpenAI',
  ProviderApi.anthropicMessages => 'Anthropic',
  ProviderApi.openaiResponses => 'Responses',
  null => '—',
};

/// Android mirror of ProviderDetailPage. The edit/model forms and delete
/// confirmation remain the original Flutter routes and dialog.
class NativeProviderDetailPage extends ConsumerStatefulWidget {
  const NativeProviderDetailPage({super.key, required this.providerId});

  final String providerId;

  @override
  ConsumerState<NativeProviderDetailPage> createState() => _NativeProviderDetailPageState();
}

class _NativeProviderDetailPageState extends ConsumerState<NativeProviderDetailPage> {
  _Probe? _probe;
  CustomProvider? _probeOwner;
  ProvidersSnapshot? _probeSnapshot;
  AsyncValue<ProvidersSnapshot?>? _probeAsync;
  bool _deleting = false;
  bool _childOpen = false;
  int _generation = 0;
  Route<dynamic>? _route;

  bool get _busy => _probe is _Testing || _deleting || _childOpen;

  @override
  void initState() {
    super.initState();
    // Every host/connection transition retires old callbacks, including a
    // later return to the same host and client object (A -> B -> A).
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
  }

  @override
  void didUpdateWidget(NativeProviderDetailPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.providerId != widget.providerId) _retire();
  }

  void _retire() {
    _generation++;
    _probe = null;
    _probeOwner = null;
    _probeSnapshot = null;
    _probeAsync = null;
    _deleting = false;
    _childOpen = false;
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

  bool _targetOwns(_ProviderRouteTicket ticket) {
    if (!mounted ||
        ticket.generation != _generation ||
        ticket.host != ref.read(activeHostProvider) ||
        !identical(ref.read(activeConnectionProvider).value, ticket.connection) ||
        !identical(ref.read(readListLiveConnectionProvider), ticket.liveConnection) ||
        !identical(ref.read(activeConnectionProvider).value?.client, ticket.client) ||
        !identical(ref.read(readListLiveConnectionProvider)?.client, ticket.client)) {
      return false;
    }
    return true;
  }

  bool _routeOwns(_ProviderRouteTicket ticket) => _targetOwns(ticket) && ModalRoute.of(context)?.isCurrent == true;

  bool _rowOwns(_ProviderTicket ticket) {
    if (!_routeOwns(_routeOf(ticket)) ||
        !identical(ref.read(customProvidersProvider), ticket.async) ||
        !identical(ref.read(customProvidersProvider).value, ticket.snapshot) ||
        !identical(ticket.snapshot.byId(widget.providerId), ticket.provider) ||
        ref.read(providerListViewProvider).readOnly != ticket.readOnly) {
      return false;
    }
    final view = ref.read(providerListViewProvider);
    final canEdit = ticket.provider.editable && ticket.snapshot.writable && view.authoritative && !view.readOnly;
    final canDelete = ticket.provider.removable && ticket.snapshot.writable && view.authoritative && !view.readOnly;
    return canEdit == ticket.canEdit && canDelete == ticket.canDelete;
  }

  bool _actionOwns(_ProviderTicket ticket) => _rowOwns(ticket) && _busy == ticket.busy;

  _ProviderRouteTicket _routeOf(_ProviderTicket ticket) => (
    generation: ticket.generation,
    host: ticket.host,
    connection: ticket.connection,
    liveConnection: ticket.liveConnection,
    client: ticket.client,
  );

  _ProviderRouteTicket _routeTicket() => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
  );

  _ProviderTicket _ticket(
    AsyncValue<ProvidersSnapshot?> async,
    ProvidersSnapshot snapshot,
    CustomProvider provider,
    bool readOnly,
    bool canEdit,
    bool canDelete,
  ) => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    async: async,
    snapshot: snapshot,
    provider: provider,
    readOnly: readOnly,
    canEdit: canEdit,
    canDelete: canDelete,
    busy: _busy,
  );

  Future<void> _openForm(_ProviderTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final provider = ticket.provider;
    setState(() => _childOpen = true);
    try {
      await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => ProviderFormPage(existing: provider)));
      // The form performs its own save invalidation. A retired callback must
      // not refresh or otherwise touch the replacement page on return.
      if (!_rowOwns(ticket)) return;
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _childOpen = false);
    }
  }

  Future<void> _openModel(_ProviderTicket ticket, ProviderModelSpec model) async {
    if (!_actionOwns(ticket)) return;
    final provider = ticket.provider;
    setState(() => _childOpen = true);
    try {
      await Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => ProviderModelPage(
            model: model,
            defaults: provider.defaults,
            onSave: (edited) => ref
                .read(providerActionsProvider)
                .saveModel(provider, edited, isCurrent: () => _targetOwns(_routeOf(ticket))),
          ),
        ),
      );
      if (!_rowOwns(ticket)) return;
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _childOpen = false);
    }
  }

  Future<void> _test(_ProviderTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final provider = ticket.provider;
    setState(() {
      _probe = const _Testing();
      _probeOwner = provider;
      _probeSnapshot = ticket.snapshot;
      _probeAsync = ticket.async;
    });
    try {
      final count = await ref.read(providerActionsProvider).test(provider);
      if (!mounted || ticket.generation != _generation) return;
      if (!_rowOwns(ticket) ||
          !identical(_probeOwner, provider) ||
          !identical(_probeSnapshot, ticket.snapshot) ||
          !identical(_probeAsync, ticket.async)) {
        setState(() => _probe = null);
        return;
      }
      setState(() => _probe = _Passed(count));
    } catch (error) {
      if (!mounted || ticket.generation != _generation) return;
      if (!_rowOwns(ticket) ||
          !identical(_probeOwner, provider) ||
          !identical(_probeSnapshot, ticket.snapshot) ||
          !identical(_probeAsync, ticket.async)) {
        setState(() => _probe = null);
        return;
      }
      setState(() => _probe = _Failed(describeProviderError(error)));
    }
  }

  Future<void> _delete(_ProviderTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final provider = ticket.provider;
    setState(() => _childOpen = true);
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(dialog.l10n.engineProviderDeleteTitle(provider.displayName)),
        content: Text(dialog.l10n.engineProviderDeleteBody),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(dialog.l10n.commonCancel)),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: DshColors.of(dialog).danger,
              foregroundColor: DshColors.of(dialog).onDanger,
            ),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(dialog.l10n.commonDelete),
          ),
        ],
      ),
    );
    if (!mounted) return;
    if (ticket.generation == _generation) setState(() => _childOpen = false);
    if (ok != true || !_actionOwns(ticket)) return;
    Feel.thud();
    setState(() => _deleting = true);
    try {
      await ref.read(providerActionsProvider).delete(provider, isCurrent: () => _targetOwns(_routeOf(ticket)));
      // A successful delete intentionally removes the provider and refreshes
      // the snapshot. Only the route generation/host/client still fence it.
      if (!mounted || ticket.generation != _generation) return;
      if (!_routeOwns(_routeOf(ticket))) {
        setState(() => _deleting = false);
        return;
      }
      if (mounted) Navigator.of(context).pop();
    } catch (error) {
      if (!mounted || ticket.generation != _generation) return;
      if (!_rowOwns(ticket)) {
        setState(() => _deleting = false);
        return;
      }
      setState(() => _deleting = false);
      final l10n = context.l10n;
      ScaffoldMessenger.maybeOf(context)
          ?.showSnackBar(SnackBar(content: Text(l10n.engineProviderDeleteFailed(describeProviderError(error)))));
    }
  }

  void _retry(_ProviderRouteTicket ticket, AsyncValue<ProvidersSnapshot?> async) {
    if (!_routeOwns(ticket) || !identical(ref.read(customProvidersProvider), async)) return;
    ref.invalidate(customProvidersProvider);
  }

  NativeRow _offline(NativeSettingsData data, _ProviderRouteTicket ticket, AsyncValue<ProvidersSnapshot?> async) {
    final row = nativeOfflineRow(ref, data);
    final id = row['id'] as String;
    final action = data.actions.remove(id);
    if (action != null) {
      data.actions['provider-detail-offline'] = (value) async {
        if (value != true || !_routeOwns(ticket) || !identical(ref.read(customProvidersProvider), async)) return;
        await action(value);
      };
    }
    return {...row, 'id': 'provider-detail-offline'};
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final async = ref.watch(customProvidersProvider);
    final view = ref.watch(providerListViewProvider);
    final snapshot = async.value;
    final provider = snapshot?.byId(widget.providerId);
    if (!identical(provider, _probeOwner) || !identical(snapshot, _probeSnapshot) || !identical(async, _probeAsync)) {
      _probe = null;
      _probeOwner = provider;
      _probeSnapshot = snapshot;
      _probeAsync = async;
    }
    final routeTicket = _routeTicket();
    final data = NativeSettingsData(l10n);
    final colors = DshColors.of(context);
    final danger = colors.danger.toARGB32();
    final success = colors.success.toARGB32();
    final muted = Theme.of(context).colorScheme.outline.toARGB32();
    final groups = <NativeRow>[];

    NativeRow info(String id, String title, [String detail = '']) => data.info(id, title, detail);
    NativeRow note(String id, String title, [String detail = '', IconData? icon, int? tint]) => {
      ...info(id, title, detail),
      if (icon != null) 'icon': icon.codePoint,
      if (tint != null) 'tint': tint,
    };
    NativeRow retry(String id, VoidCallback? action) => {
      ...data.link(id, l10n.commonRetry, action),
      'icon': AppIcons.retry.codePoint,
    };

    if (snapshot == null) {
      if (async.isLoading) {
        groups.add(
          data.group('provider-detail-state', l10n.engineProviderTitle, [
            info('provider-detail-loading', l10n.stateLoading),
          ]),
        );
      } else if (async.hasError) {
        groups.add(
          data.group('provider-detail-state', l10n.engineProviderTitle, [
            note(
              'provider-detail-error',
              l10n.engineProviderReadFailed,
              describeProviderError(async.error!),
              AppIcons.error,
              danger,
            ),
            retry('provider-detail-retry', _routeOwns(routeTicket) ? () => _retry(routeTicket, async) : null),
          ]),
        );
      } else {
        groups.add(data.group('provider-detail-state', l10n.engineProviderTitle, [_offline(data, routeTicket, async)]));
      }
      return NativeSettingsPage(
        title: l10n.engineProviderTitle,
        data: data,
        scope: (routeTicket, async, view),
        groups: groups,
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    if (provider == null) {
      groups.add(
        data.group('provider-detail-state', l10n.engineProviderTitle, [
          note('provider-detail-gone', l10n.engineProviderGone, '', AppIcons.providers, muted),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.engineProviderTitle,
        data: data,
        scope: (routeTicket, async, view),
        groups: groups,
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final health = snapshot.healthOf(provider);
    final healthView = ProviderHealthView.of(health);
    final keyStored = snapshot.keyStored(provider);
    final diagnostic = snapshot.diagnostics[provider.id];
    final canEdit = provider.editable && snapshot.writable && view.authoritative && !view.readOnly;
    final deletable = provider.removable && snapshot.writable && view.authoritative && !view.readOnly;
    final canDelete = deletable && !_deleting;
    final ticket = _ticket(async, snapshot, provider, view.readOnly, canEdit, deletable);
    final actionable = _routeOwns(routeTicket) && !_busy;
    final tone = StatusDot.colorFor(context, healthView.tone).toARGB32();
    final status = [healthView.label, if (provider.host.isNotEmpty) provider.host].join(' · ');

    groups.add(
      data.group('provider-detail-overview', '', [
        {
          ...info('provider-detail-title', provider.displayName, status),
          'icon': AppIcons.providers.codePoint,
          'tint': tone,
          'semanticLabel': '${provider.displayName}，$status',
        },
        info('provider-detail-model-count', '${provider.models.length}', l10n.engineModelTitle),
        info('provider-detail-protocol', _protocolShort(provider.api), l10n.engineProviderProtocol),
      ]),
    );

    if (health == ProviderHealth.missingKey && canEdit) {
      groups.add(
        data.group('provider-detail-key-action', '', [
          {
            ...data.link(
              'provider-detail-enter-key',
              l10n.engineProviderEnterKey,
              actionable ? () => unawaited(_openForm(ticket)) : null,
            ),
            'icon': AppIcons.apiKey.codePoint,
            'tint': Theme.of(context).colorScheme.primary.toARGB32(),
          },
        ]),
      );
    }

    if (diagnostic != null) {
      groups.add(
        data.group('provider-detail-issues', l10n.engineProviderIssues, [
          note('provider-detail-diagnostic', l10n.engineProviderRejectedConfig, diagnostic, AppIcons.error, danger),
        ]),
      );
    }

    final probe = _probe;
    final probeTitle = probe is _Testing ? l10n.engineProviderTesting : l10n.engineProviderTestConnection;
    final probeDetail = switch (probe) {
      _Passed(:final count) => l10n.engineProviderTestPassed(count),
      _Failed(:final message) => message,
      _ => null,
    };
    groups.add(
      data.group('provider-detail-connection', l10n.engineProviderConnection, [
        {
          ...info(
            'provider-detail-base-url',
            'Base URL',
            provider.baseUrl.isEmpty ? l10n.engineProviderDefaultUrl : provider.baseUrl,
          ),
          'icon': AppIcons.link.codePoint,
        },
        {
          ...data.link(
            'provider-detail-api-key',
            'API Key',
            canEdit && actionable ? () => unawaited(_openForm(ticket)) : null,
            detail: provider.apiKeyEnv == null
                ? l10n.engineProviderKeyNotRequired
                : (keyStored ? l10n.commonSaved : l10n.commonNotSet),
          ),
          'icon': AppIcons.apiKey.codePoint,
        },
        {
          ...data.link(
            'provider-detail-test',
            probeTitle,
            canEdit && actionable ? () => unawaited(_test(ticket)) : null,
            detail: probeDetail,
          ),
          'icon': AppIcons.testConnection.codePoint,
          if (probe is _Passed) 'detailColor': success,
          if (probe is _Failed) 'detailColor': danger,
          if (probe is _Testing) 'semanticLabel': probeTitle,
        },
      ]),
    );

    groups.add(
      data.group('provider-detail-models', l10n.engineProviderModelCount(provider.models.length), [
        if (provider.models.isEmpty)
          note('provider-detail-models-empty', l10n.engineProviderNoModels, '', AppIcons.modelItem, muted)
        else
          for (final (index, model) in provider.models.indexed)
            {
              ...data.link(
                'provider-detail-model-$index',
                model.label,
                canEdit && actionable ? () => unawaited(_openModel(ticket, model)) : null,
                detail: switch (modelSummary(context, model, defaults: provider.defaults)) {
                  '' => null,
                  final summary => summary,
                },
              ),
              'icon': AppIcons.modelItem.codePoint,
            },
        if (!provider.editable) info('provider-detail-web-configured', l10n.engineProviderWebConfigured),
      ]),
    );

    groups.add(
      data.group('provider-detail-actions', '', [
        {
          ...data.link(
            'provider-detail-edit',
            l10n.commonEdit,
            canEdit && actionable ? () => unawaited(_openForm(ticket)) : null,
          ),
          'icon': AppIcons.edit.codePoint,
        },
        {
          ...data.link(
            'provider-detail-delete',
            l10n.engineProviderDelete,
            canDelete && actionable ? () => unawaited(_delete(ticket)) : null,
          ),
          'icon': AppIcons.delete.codePoint,
          'tint': danger,
        },
        if (!provider.removable) info('provider-detail-config-file', l10n.engineProviderConfigFile),
      ]),
    );

    return NativeSettingsPage(
      title: provider.displayName,
      subtitle: status,
      data: data,
      scope: (ticket, view, probe, _deleting, _childOpen),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
