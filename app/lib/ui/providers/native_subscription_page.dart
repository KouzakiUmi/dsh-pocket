// Android mirror of SubscriptionPage. Dart keeps subscription/catalog reads,
// sign-out, the original login sheet and context route, plus every stale
// callback fence. Kotlin only renders translated settings rows under stable
// positional ids; account identifiers and tokens never become row ids.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/models_state.dart';
import '../../state/providers_state.dart' show formatTokens;
import '../../state/read_list_cache.dart' show ReadListStatus;
import '../../state/read_list_identity.dart';
import '../../state/subscriptions_state.dart';
import '../common/app_dialog.dart';
import '../common/read_list_status.dart';
import '../common/status_dot.dart';
import '../features/feature_format.dart';
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'model_context_page.dart';
import 'subscription_sheet.dart';

typedef _SubscriptionRouteTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
});

typedef _SubscriptionTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
  AsyncValue<SubscriptionsSnapshot?> subscriptionsAsync,
  SubscriptionsSnapshot? subscriptions,
  SubscriptionStatus? status,
  SubscriptionBackend? backend,
  bool busy,
});

typedef _ModelTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
  AsyncValue<ModelCatalog?> catalogAsync,
  ModelCatalog? catalog,
  AsyncValue<ProviderProfile?>? profileAsync,
  ProviderProfile? profile,
  ModelInfo model,
  ModelOverride? override,
});

/// Android mirror of SubscriptionPage. Sign-in remains the shared Flutter
/// sheet and context editing remains [ModelContextPage].
class NativeSubscriptionPage extends ConsumerStatefulWidget {
  const NativeSubscriptionPage({super.key, required this.subscription});

  final Subscription subscription;

  @override
  ConsumerState<NativeSubscriptionPage> createState() => _NativeSubscriptionPageState();
}

class _NativeSubscriptionPageState extends ConsumerState<NativeSubscriptionPage> {
  bool _busy = false;
  bool _dialogOpen = false;
  bool _sheetOpen = false;
  bool _childOpen = false;
  int _generation = 0;
  Route<dynamic>? _route;

  bool get _official => widget.subscription == Subscription.chatgptOfficial;
  String get _label => _official ? 'OpenAI' : subscriptionLabel(widget.subscription);

  @override
  void initState() {
    super.initState();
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
  void didUpdateWidget(NativeSubscriptionPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.subscription != widget.subscription) _retire();
  }

  void _retire() {
    _generation++;
    _busy = false;
    _dialogOpen = false;
    _sheetOpen = false;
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

  bool _routeOwns(_SubscriptionRouteTicket ticket) {
    if (!mounted ||
        ticket.generation != _generation ||
        ticket.host != ref.read(activeHostProvider) ||
        !identical(ref.read(activeConnectionProvider).value, ticket.connection) ||
        !identical(ref.read(readListLiveConnectionProvider), ticket.liveConnection) ||
        !identical(ref.read(activeConnectionProvider).value?.client, ticket.client) ||
        !identical(ref.read(readListLiveConnectionProvider)?.client, ticket.client) ||
        ModalRoute.of(context)?.isCurrent != true) {
      return false;
    }
    return true;
  }

  bool _statusCurrent(SubscriptionStatus status) {
    if (_official && !identical(ref.read(officialChatGptStatusProvider), status)) return false;
    final snapshot = ref.read(subscriptionsProvider).value;
    return snapshot != null && snapshot.statuses.any((current) => identical(current, status));
  }

  bool _rowOwns(_SubscriptionTicket ticket) =>
      _routeOwns(_routeOf(ticket)) &&
      identical(ref.read(subscriptionsProvider), ticket.subscriptionsAsync) &&
      identical(ref.read(subscriptionsProvider).value, ticket.subscriptions) &&
      (ticket.status == null || _statusCurrent(ticket.status!)) &&
      identical(ref.read(subscriptionBackendProvider), ticket.backend);

  bool _actionOwns(_SubscriptionTicket ticket) => _rowOwns(ticket) && _busy == ticket.busy;

  _SubscriptionRouteTicket _routeOf(_SubscriptionTicket ticket) => (
    generation: ticket.generation,
    host: ticket.host,
    connection: ticket.connection,
    liveConnection: ticket.liveConnection,
    client: ticket.client,
  );

  _SubscriptionRouteTicket _routeOfModel(_ModelTicket ticket) => (
    generation: ticket.generation,
    host: ticket.host,
    connection: ticket.connection,
    liveConnection: ticket.liveConnection,
    client: ticket.client,
  );

  _SubscriptionRouteTicket _routeTicket() => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
  );

  _SubscriptionTicket _ticket(
    AsyncValue<SubscriptionsSnapshot?> subscriptionsAsync,
    SubscriptionsSnapshot? subscriptions,
    SubscriptionStatus? status,
    SubscriptionBackend? backend,
  ) => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    subscriptionsAsync: subscriptionsAsync,
    subscriptions: subscriptions,
    status: status,
    backend: backend,
    busy: _busy,
  );

  bool _modelOwns(_ModelTicket ticket) {
    if (!_routeOwns(_routeOfModel(ticket)) ||
        ticket.profileAsync == null ||
        ticket.profile == null ||
        !identical(ref.read(modelCatalogProvider), ticket.catalogAsync) ||
        !identical(ref.read(modelCatalogProvider).value, ticket.catalog) ||
        !identical(ref.read(subscriptionProfileProvider(widget.subscription)), ticket.profileAsync) ||
        !identical(ref.read(subscriptionProfileProvider(widget.subscription)).value, ticket.profile)) {
      return false;
    }
    final models = [
      for (final group in ticket.catalog?.groups ?? const <ProviderGroup>[])
        if (group.id == widget.subscription.wire) ...group.models,
    ];
    return models.any((model) => identical(model, ticket.model)) &&
        identical(ticket.profile?.modelOverrides[ticket.model.id], ticket.override);
  }

  Future<void> _signIn(_SubscriptionTicket ticket) async {
    if (_busy || _sheetOpen || !_actionOwns(ticket)) return;
    setState(() => _sheetOpen = true);
    try {
      await showSubscriptionLogin(context, widget.subscription);
      // The sheet owns polling, cancellation and its successful refresh. This
      // page only revalidates the route after it returns.
      if (!_actionOwns(ticket)) return;
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _sheetOpen = false);
    }
  }

  Future<void> _openContext(_ModelTicket ticket) async {
    if (_busy || _childOpen || !_modelOwns(ticket)) return;
    final model = ticket.model;
    setState(() => _childOpen = true);
    try {
      await Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => ModelContextPage(
            subscription: widget.subscription,
            route: widget.subscription.wire,
            modelId: model.id,
            modelName: model.name,
            current: ticket.override,
          ),
        ),
      );
      // ModelContextPage invalidates the profile after its own write. An old
      // callback cannot start another refresh after that return.
      if (!_modelOwns(ticket)) return;
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _childOpen = false);
    }
  }

  void _retryModels(_SubscriptionRouteTicket ticket, AsyncValue<ModelCatalog?> catalog) {
    if (!_routeOwns(ticket) || !identical(ref.read(modelCatalogProvider), catalog)) return;
    ref.invalidate(modelCatalogProvider);
  }

  Future<void> _signOut(_SubscriptionTicket ticket) async {
    if (_busy || _dialogOpen || !_actionOwns(ticket)) return;
    final status = ticket.status;
    if (status == null) return;
    setState(() => _dialogOpen = true);
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(dialog.l10n.engineSubscriptionSignOutTitle(_label)),
        content: Text(dialog.l10n.engineSubscriptionSignOutBody),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(dialog.l10n.commonCancel)),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: DshColors.of(dialog).danger,
              foregroundColor: DshColors.of(dialog).onDanger,
            ),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(dialog.l10n.commonSignOut),
          ),
        ],
      ),
    );
    if (!mounted) return;
    if (ticket.generation == _generation) setState(() => _dialogOpen = false);
    if (ok != true || !_actionOwns(ticket)) return;
    if (_official) {
      final current = ref.read(officialChatGptStatusProvider);
      if (current == null || (!current.signedIn && !current.signOutPending)) return;
    }
    final backend = ref.read(subscriptionBackendProvider);
    if (backend == null || !identical(backend, ticket.backend)) return;
    setState(() => _busy = true);
    try {
      await backend.signOut(widget.subscription);
      if (!mounted || ticket.generation != _generation) return;
      if (!_routeOwns(_routeOf(ticket))) {
        setState(() => _busy = false);
        return;
      }
      final current = _official
          ? ref.read(officialChatGptStatusProvider)
          : ref.read(subscriptionsProvider).value?.of(widget.subscription);
      if (current != null && !identical(current, status) && current.signedIn && !current.signOutPending) {
        setState(() => _busy = false);
        return;
      }
      refreshAfterSubscriptionChange(ref);
      if (mounted) Navigator.of(context).pop();
    } catch (error) {
      if (!mounted || ticket.generation != _generation) return;
      if (!_rowOwns(ticket)) {
        setState(() => _busy = false);
        return;
      }
      final l10n = context.l10n;
      if (_official && error is DshRemoteException && error.code == 'app-auth/revocation-unconfirmed') {
        refreshAfterSubscriptionChange(ref);
        ScaffoldMessenger.maybeOf(context)
            ?.showSnackBar(SnackBar(content: Text(l10n.engineSubscriptionRevocationUnconfirmed)));
        Navigator.of(context).pop();
        return;
      }
      final cleanupFailed = _official && error is DshRemoteException && error.code == 'app-auth/sign-out-failed';
      if (cleanupFailed) refreshAfterSubscriptionChange(ref);
      setState(() => _busy = false);
      final reason = cleanupFailed ? l10n.commonFailedTryAgain : describeLoginError(error);
      ScaffoldMessenger.maybeOf(context)
          ?.showSnackBar(SnackBar(content: Text(l10n.engineSubscriptionSignOutFailed(reason))));
    }
  }

  NativeRow _offline(NativeSettingsData data, _SubscriptionRouteTicket ticket) {
    final row = nativeOfflineRow(ref, data);
    final id = row['id'] as String;
    final action = data.actions.remove(id);
    if (action != null) {
      data.actions['subscription-offline'] = (value) async {
        if (value != true || !_routeOwns(ticket)) return;
        await action(value);
      };
    }
    return {...row, 'id': 'subscription-offline'};
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final subscriptionsAsync = ref.watch(subscriptionsProvider);
    final subscriptions = subscriptionsAsync.value;
    final status = _official ? ref.watch(officialChatGptStatusProvider) : subscriptions?.of(widget.subscription);
    final signOutPending = _official && (status?.signOutPending ?? false);
    final signedIn = !signOutPending && (status?.signedIn ?? false);
    final catalogAsync = ref.watch(modelCatalogProvider);
    final catalog = catalogAsync.value;
    final profileAsync = _official ? null : ref.watch(subscriptionProfileProvider(widget.subscription));
    final profile = _official ? null : profileAsync?.value;
    final backend = ref.watch(subscriptionBackendProvider);
    final models = [
      for (final group in catalog?.groups ?? const <ProviderGroup>[])
        if (group.id == widget.subscription.wire) ...group.models,
    ];
    final failed =
        catalogAsync.hasError || (catalog?.failures.any((f) => f.provider == widget.subscription.wire) ?? false);
    if (_official &&
        signedIn &&
        status?.planEnabled == true &&
        models.isEmpty &&
        catalog != null &&
        officialCatalogUnavailable(catalog)) {
      models.addAll(ref.watch(previousOfficialModelsProvider));
    }
    final account = status?.account?.trim();
    final modelsTitle = models.isEmpty ? l10n.engineModelTitle : l10n.engineProviderModelCount(models.length);
    final routeTicket = _routeTicket();
    final ticket = _ticket(subscriptionsAsync, subscriptions, status, backend);
    final data = NativeSettingsData(l10n);
    final colors = DshColors.of(context);
    final danger = colors.danger.toARGB32();
    final warning = colors.warning.toARGB32();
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
    List<NativeRow> modelsFailed(String suffix) => [
      note(
        'subscription-models-error$suffix',
        l10n.engineSubscriptionModelsFailed,
        catalogAsync.error == null ? '' : featureErrorReason(catalogAsync.error!) ?? '',
        AppIcons.error,
        danger,
      ),
      retry(
        'subscription-models-retry$suffix',
        _routeOwns(routeTicket) ? () => _retryModels(routeTicket, catalogAsync) : null,
      ),
    ];

    groups.add(
      data.group('subscription-overview', '', [
        {
          ...info('subscription-title', _label, signedIn ? l10n.commonSignedIn : l10n.engineAccountSignedOut),
          'icon': AppIcons.account.codePoint,
          'tint': StatusDot.colorFor(context, signedIn ? StatusTone.ok : StatusTone.idle).toARGB32(),
        },
      ]),
    );
    groups.add(
      data.group('subscription-account-group', '', [
        info(
          'subscription-account',
          l10n.engineAccountTitle,
          account == null || account.isEmpty ? (signedIn ? l10n.commonSignedIn : l10n.engineAccountSignedOut) : account,
        ),
      ]),
    );

    if (signOutPending) {
      groups.add(
        data.group('subscription-state', '', [
          note(
            'subscription-sign-out-pending',
            l10n.engineSubscriptionSignOutFailed(l10n.commonRetry),
            '',
            AppIcons.error,
            warning,
          ),
        ]),
      );
    } else if (_official && signedIn && status?.planEnabled == false) {
      groups.add(
        data.group('subscription-state', '', [
          note('subscription-plan-disabled', l10n.engineSubscriptionPlanNotEnabled, '', AppIcons.account, warning),
          {
            ...data.link(
              'subscription-sign-in',
              l10n.chatSignInAgain,
              !_busy && _actionOwns(ticket) ? () => unawaited(_signIn(ticket)) : null,
            ),
            'icon': AppIcons.profile.codePoint,
          },
        ]),
      );
    } else if (models.isEmpty && !catalogAsync.isLoading && failed) {
      groups.add(data.group('subscription-state', '', modelsFailed('')));
    } else if (models.isEmpty && !catalogAsync.isLoading && catalog == null) {
      groups.add(data.group('subscription-state', '', [_offline(data, routeTicket)]));
    } else {
      final rows = <NativeRow>[];
      if (catalogAsync.isLoading && models.isEmpty) {
        rows.add(info('subscription-models-loading', l10n.stateLoading));
      } else if (models.isEmpty) {
        rows.add(note('subscription-models-empty', l10n.engineSubscriptionNoModels, '', AppIcons.modelItem, muted));
      } else {
        for (final (index, model) in models.indexed) {
          final override = profile?.modelOverrides[model.id];
          final detail = [
            if (model.name != model.id) model.id,
            if (profile != null)
              (override?.contextWindow == null ? l10n.commonDefault : formatTokens(override!.contextWindow!)),
          ].join(' · ');
          final modelTicket = (
            generation: routeTicket.generation,
            host: routeTicket.host,
            connection: routeTicket.connection,
            liveConnection: routeTicket.liveConnection,
            client: routeTicket.client,
            catalogAsync: catalogAsync,
            catalog: catalog,
            profileAsync: profileAsync,
            profile: profile,
            model: model,
            override: override,
          );
          rows.add({
            ...data.link(
              'subscription-model-$index',
              model.name,
              profile != null && !_busy && !_childOpen ? () => unawaited(_openContext(modelTicket)) : null,
              detail: detail.isEmpty ? null : detail,
            ),
            'icon': AppIcons.modelItem.codePoint,
          });
        }
        if (_official && failed && models.isNotEmpty && !catalogAsync.isLoading) {
          rows.addAll(modelsFailed('-retained'));
        }
      }
      groups.add(
        data.group(
          'subscription-models',
          failed ? readListHeading(modelsTitle, ReadListStatus.failed) : modelsTitle,
          rows,
        ),
      );
    }

    groups.add(
      data.group('subscription-actions', '', [
        {
          ...data.link(
            'subscription-sign-out',
            l10n.commonSignOut,
            !_busy && !_dialogOpen && (signedIn || signOutPending) && status != null
                ? () => unawaited(_signOut(ticket))
                : null,
          ),
          'icon': AppIcons.logout.codePoint,
          'tint': danger,
        },
      ]),
    );

    return NativeSettingsPage(
      title: _label,
      subtitle: signedIn ? l10n.commonSignedIn : l10n.engineAccountSignedOut,
      data: data,
      scope: (routeTicket, ticket, catalogAsync, profileAsync, _dialogOpen, _sheetOpen, _childOpen),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
