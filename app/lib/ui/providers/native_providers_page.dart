// Android mirror of ProvidersPage. Dart keeps every provider/subscription read,
// default-model write and stale-callback fence; Kotlin only renders translated
// settings rows under stable positional ids (never route ids or secrets).
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/account_state.dart';
import '../../state/connection_state.dart';
import '../../state/engine_settings_state.dart';
import '../../state/hosts_state.dart';
import '../../state/models_state.dart';
import '../../state/providers_state.dart';
import '../../state/read_list_cache.dart';
import '../../state/read_list_identity.dart';
import '../../state/settings_state.dart';
import '../../state/subscriptions_state.dart';
import '../account/account_page.dart';
import '../chat/model_sheet.dart';
import '../common/app_dialog.dart';
import '../common/read_list_status.dart';
import '../common/status_dot.dart';
import '../onboarding/api_key_page.dart' show maskApiKey;
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'new_chat_defaults_actions.dart';
import 'provider_detail_page.dart';
import 'provider_form_page.dart';
import 'provider_widgets.dart';
import 'providers_page_data.dart';
import 'subscription_page.dart';
import 'subscription_sheet.dart';

typedef _ProvidersTicket = ({int generation, HostRef host, HostConnection? connection});

class NativeProvidersPage extends ConsumerStatefulWidget {
  const NativeProvidersPage({super.key});

  @override
  ConsumerState<NativeProvidersPage> createState() => _NativeProvidersPageState();
}

class _NativeProvidersPageState extends ConsumerState<NativeProvidersPage> {
  int _generation = 0;
  bool _defaultsBusy = false;
  bool _defaultsSaving = false;
  int _defaultsOperationGeneration = -1;
  String? _defaultsError;
  bool _loginBusy = false;
  bool _loginSheetOpen = false;
  int _loginOperationGeneration = -1;

  @override
  void initState() {
    super.initState();
    // A host or connection change retires every captured callback and in-flight
    // result, including a later return to the very same host/client identity.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
  }

  void _retire() {
    _generation++;
    _defaultsBusy = false;
    _defaultsSaving = false;
    _defaultsError = null;
    _loginBusy = false;
    if (_loginSheetOpen) {
      _loginSheetOpen = false;
      final navigator = Navigator.of(context, rootNavigator: true);
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && navigator.mounted && navigator.canPop()) navigator.pop();
      });
    }
  }

  bool _owns(_ProvidersTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection) &&
      identical(ref.read(readListLiveConnectionProvider), ticket.connection);

  bool _subscriptionCurrent(SubscriptionStatus status) {
    final official = status.subscription == Subscription.chatgptOfficial;
    if (official && !identical(ref.read(officialChatGptStatusProvider), status)) return false;
    final snapshot = ref.read(subscriptionsProvider).value;
    return snapshot != null && snapshot.statuses.any((current) => identical(current, status));
  }

  bool _customWritable(ProvidersSnapshot snapshot) =>
      !ref.read(providerListViewProvider).readOnly && identical(ref.read(customProvidersProvider).value, snapshot);

  Future<void> _openAccount(_ProvidersTicket ticket, Object account, Object settings) async {
    if (!_owns(ticket) ||
        !identical(ref.read(accountProvider), account) ||
        !identical(ref.read(settingsProvider), settings) ||
        ModalRoute.of(context)?.isCurrent != true) {
      return;
    }
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const AccountPage()));
  }

  Future<void> _openSubscription(_ProvidersTicket ticket, SubscriptionStatus status) async {
    if (!_owns(ticket) || !_subscriptionCurrent(status) || ModalRoute.of(context)?.isCurrent != true) return;
    await Navigator.of(context)
        .push(MaterialPageRoute<void>(builder: (_) => SubscriptionPage(subscription: status.subscription)));
  }

  Future<void> _openProvider(_ProvidersTicket ticket, ProvidersSnapshot snapshot, String id) async {
    if (!_owns(ticket) || !_customWritable(snapshot) || ModalRoute.of(context)?.isCurrent != true) return;
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => ProviderDetailPage(providerId: id)));
  }

  Future<void> _addProvider(_ProvidersTicket ticket, ProvidersSnapshot snapshot) async {
    if (!_owns(ticket) || !_customWritable(snapshot) || ModalRoute.of(context)?.isCurrent != true) return;
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const ProviderFormPage()));
  }

  Future<void> _signIn(_ProvidersTicket ticket, SubscriptionStatus status) async {
    if (_loginBusy || !_owns(ticket) || !_subscriptionCurrent(status)) return;
    final official = status.subscription == Subscription.chatgptOfficial;
    final label = subscriptionLabel(status.subscription);
    setState(() {
      _loginBusy = true;
      _loginOperationGeneration = ticket.generation;
    });
    try {
      var newAccount = false;
      if (official && status.reconnectAvailable) {
        final choice = await showAppDialog<bool>(
          context: context,
          builder: (dialog) {
            final l10n = dialog.l10n;
            return AlertDialog(
              title: Text(l10n.engineSubscriptionSignIn(label)),
              actions: [
                TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
                TextButton(
                  onPressed: () => Navigator.pop(dialog, true),
                  child: Text(l10n.engineSubscriptionUseAnotherAccount),
                ),
                FilledButton(
                  onPressed: () => Navigator.pop(dialog, false),
                  child: Text(l10n.engineSubscriptionReconnectAccount),
                ),
              ],
            );
          },
        );
        if (!mounted || choice == null || !_owns(ticket) || !_subscriptionCurrent(status)) return;
        final current = ref.read(officialChatGptStatusProvider);
        if (current == null || current.signedIn || current.signOutPending || !current.reconnectAvailable) return;
        newAccount = choice;
      }
      if (!_owns(ticket) || !_subscriptionCurrent(status) || ModalRoute.of(context)?.isCurrent != true) return;
      _loginSheetOpen = true;
      await showSubscriptionLogin(context, status.subscription, newAccount: newAccount);
    } finally {
      _loginSheetOpen = false;
      if (mounted && ticket.generation == _generation && ticket.generation == _loginOperationGeneration) {
        setState(() => _loginBusy = false);
      }
    }
  }

  NewChatDefaultsActions _defaultsActions(_ProvidersTicket ticket) => NewChatDefaultsActions(
    ref: ref,
    current: () => _owns(ticket),
    l10n: () => context.l10n,
    onSavingChanged: (value) {
      if (mounted && ticket.generation == _generation && ticket.generation == _defaultsOperationGeneration) {
        setState(() => _defaultsSaving = value);
      }
    },
    onErrorChanged: (value) {
      if (mounted && ticket.generation == _generation && ticket.generation == _defaultsOperationGeneration) {
        setState(() => _defaultsError = value);
      }
    },
  );

  bool _beginDefaults(_ProvidersTicket ticket, EngineSettings? settings) {
    if (settings == null ||
        _defaultsBusy ||
        !_owns(ticket) ||
        !identical(ref.read(engineSettingsProvider).value, settings)) {
      return false;
    }
    setState(() {
      _defaultsBusy = true;
      _defaultsOperationGeneration = ticket.generation;
    });
    return true;
  }

  void _endDefaults(_ProvidersTicket ticket) {
    if (mounted && ticket.generation == _generation && ticket.generation == _defaultsOperationGeneration) {
      setState(() => _defaultsBusy = false);
    }
  }

  Future<void> _saveMode(
    _ProvidersTicket ticket,
    EngineSettings settings,
    ModelSelection selection,
    bool remember,
  ) async {
    if (!_beginDefaults(ticket, settings)) return;
    try {
      await _defaultsActions(ticket).save(settings, selection, remember);
    } finally {
      _endDefaults(ticket);
    }
  }

  Future<void> _pickDefault(
    _ProvidersTicket ticket,
    EngineSettings settings,
    ModelSelection? selection,
    bool? remember,
  ) async {
    if (!_beginDefaults(ticket, settings)) return;
    try {
      await _defaultsActions(ticket).pick(context, settings, selection, remember);
    } finally {
      _endDefaults(ticket);
    }
  }

  void _retryDefaults(_ProvidersTicket ticket) {
    if (!_owns(ticket) || _defaultsBusy) return;
    setState(() => _defaultsError = null);
    ref.invalidate(engineSettingsProvider);
    ref.invalidate(modelCatalogProvider);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(readListLiveConnectionProvider);
    final active = ref.watch(activeConnectionProvider);
    final async = ref.watch(customProvidersProvider);
    final view = ref.watch(providerListViewProvider);
    final snapshot = view.authoritative ? async.value : null;
    final subscriptions = ref.watch(subscriptionsProvider);
    final subs = subscriptions.value;
    final legacy = [
      if (subs != null && subs.available)
        for (final status in subs.statuses)
          if (status.subscription != Subscription.chatgptOfficial) status,
    ];
    final official = ref.watch(officialChatGptStatusProvider);
    final officialReady =
        official?.signedIn == true &&
        official?.signOutPending != true &&
        official?.planEnabled == true &&
        officialChatGptModelsReady(ref.watch(modelCatalogProvider));
    final summary = providersSummary(
      ref,
      connection,
      snapshot,
      legacy,
      hasOfficial: official != null,
      officialReady: officialReady,
    );
    final account = ref.watch(accountProvider);
    final settings = ref.watch(settingsProvider);
    final defaults = newChatDefaultsPresentation(ref, l10n, saving: _defaultsSaving);
    final _ProvidersTicket ticket = (generation: _generation, host: host, connection: connection);
    final data = NativeSettingsData(l10n);
    final colors = DshColors.of(context);
    final warning = colors.warning.toARGB32();
    final danger = colors.danger.toARGB32();
    final muted = Theme.of(context).colorScheme.outline.toARGB32();

    int tone(StatusTone value) => StatusDot.colorFor(context, value).toARGB32();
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

    final groups = <NativeRow>[];
    groups.add(
      data.group(
        'providers-new-chat',
        defaults.remember ? l10n.engineNewChatDefaultsLast : l10n.engineNewChatDefaultsFixed,
        [
          if (defaults.modeSupported)
            for (final (value, label) in [(true, l10n.engineNewChatUseLast), (false, l10n.engineNewChatUseFixed)]) ...[
              if (value == defaults.remember)
                {
                  'id': 'providers-new-chat-mode-${value ? 'last' : 'fixed'}',
                  'kind': 'radio',
                  'title': label,
                  'value': true,
                  'enabled': defaults.modeEditable && !_defaultsBusy,
                }
              else
                _radio(
                  data,
                  'providers-new-chat-mode-${value ? 'last' : 'fixed'}',
                  label,
                  ticket,
                  defaults.modeEditable && !_defaultsBusy,
                  () => _saveMode(ticket, defaults.settings!, defaults.selection!, value),
                ),
            ],
          {
            ...data.link(
              'providers-new-chat-model',
              defaults.description,
              defaults.editable && defaults.catalog != null && !_defaultsBusy
                  ? () => unawaited(
                      _pickDefault(
                        ticket,
                        defaults.settings!,
                        defaults.selection,
                        defaults.modeSupported ? defaults.remember : null,
                      ),
                    )
                  : null,
              detail: _defaultsSaving ? l10n.engineNewChatDefaultsSaving : defaults.reason,
            ),
            'icon': AppIcons.model.codePoint,
          },
          if (defaults.settingsAsync.hasError || defaults.catalogAsync.hasError || _defaultsError != null)
            retry('providers-new-chat-retry', _defaultsBusy ? null : () => _retryDefaults(ticket)),
          info('providers-new-chat-hint', l10n.engineNewChatDefaultsHint),
          if (defaults.active && !defaults.modeSupported)
            info('providers-new-chat-legacy', l10n.engineNewChatDefaultsLegacy),
          if (_defaultsError case final error?) note('providers-new-chat-error', error, '', AppIcons.error, danger),
        ],
      ),
    );

    final officialRows = <NativeRow>[];
    final remote = active.value != null && !active.value!.isLocal;
    final deepSeekReady = remote && catalogHasDeepSeek(ref.watch(modelCatalogProvider).value);
    final (String deepSeekDetail, StatusTone deepSeekTone) = remote
        ? (
            deepSeekReady ? l10n.engineFieldConfigured : l10n.engineProvidersNotConfiguredHere,
            deepSeekReady ? StatusTone.ok : StatusTone.idle,
          )
        : switch (account.phase) {
            AccountPhase.signedIn => (
              l10n.engineProvidersAccount(account.profile?.displayName ?? l10n.commonSignedIn),
              StatusTone.ok,
            ),
            AccountPhase.signingIn => (l10n.engineProvidersSigningIn, StatusTone.busy),
            _ when settings.hasApiKey => ('API Key · ${maskApiKey(settings.apiKey)}', StatusTone.ok),
            _ => (l10n.engineProvidersSignInOrKey, StatusTone.idle),
          };
    officialRows.add({
      ...data.link(
        'providers-deepseek',
        'DeepSeek',
        remote ? null : () => unawaited(_openAccount(ticket, account, settings)),
        detail: deepSeekDetail,
      ),
      'icon': (remote ? AppIcons.remoteHost : AppIcons.account).codePoint,
      'tint': tone(deepSeekTone),
    });
    if (official case final status?) {
      officialRows.add(
        _subscriptionRow(
          data,
          'providers-openai',
          status,
          true,
          officialReady,
          ticket,
          tone,
          _signIn,
          _openSubscription,
        ),
      );
    }
    groups.add(data.group('providers-official', l10n.engineProvidersOfficial, officialRows));

    if (legacy.isNotEmpty) {
      groups.add(
        data.group('providers-subscriptions', l10n.engineProvidersSubscription, [
          for (final (index, status) in legacy.indexed)
            _subscriptionRow(
              data,
              'providers-subscription-$index',
              status,
              false,
              true,
              ticket,
              tone,
              _signIn,
              _openSubscription,
            ),
        ]),
      );
    }

    if (view.value?.supported == false) {
      groups.add(
        data.group('providers-custom-state', '', [
          note(
            'providers-custom-unsupported',
            l10n.engineProvidersUnsupported,
            l10n.engineProvidersUnavailableBody,
            AppIcons.unsupported,
            warning,
          ),
        ]),
      );
    } else if (view.value != null) {
      groups.add(
        _customGroup(data, view.value!.rows, true, false, null, ticket, l10n, tone, _openProvider, _addProvider),
      );
    } else if (connection == null) {
      groups.add(
        data.group('providers-custom-state', '', [
          note(
            'providers-custom-offline',
            l10n.engineProvidersNotConnected,
            l10n.engineProvidersStartEngine,
            AppIcons.offline,
            muted,
          ),
        ]),
      );
    } else if (snapshot == null && async.hasError) {
      groups.add(
        data.group('providers-custom-state', '', [
          note(
            'providers-custom-error',
            l10n.engineProviderReadFailed,
            describeProviderError(async.error!),
            AppIcons.error,
            danger,
          ),
          retry('providers-retry', _owns(ticket) ? () => ref.invalidate(customProvidersProvider) : null),
        ]),
      );
    } else if (snapshot == null) {
      groups.add(data.group('providers-custom-state', '', [info('providers-custom-loading', l10n.stateLoading)]));
    } else if (!snapshot.supported) {
      groups.add(
        data.group('providers-custom-state', '', [
          note(
            'providers-custom-unsupported',
            l10n.engineProvidersUnsupported,
            l10n.engineProvidersUnavailableBody,
            AppIcons.unsupported,
            warning,
          ),
          retry('providers-retry', _owns(ticket) ? () => ref.invalidate(customProvidersProvider) : null),
        ]),
      );
    } else {
      groups.add(
        _customGroup(
          data,
          [
            for (final provider in snapshot.providers)
              CachedProvider(
                id: provider.id,
                name: provider.displayName,
                api: provider.api,
                models: provider.models.length,
                health: snapshot.healthOf(provider),
              ),
          ],
          view.readOnly,
          snapshot.writable,
          snapshot,
          ticket,
          l10n,
          tone,
          _openProvider,
          _addProvider,
        ),
      );
    }

    final readOnlySubtitle = view.readOnly && (view.value != null || snapshot != null);
    return NativeSettingsPage(
      title: l10n.engineProvidersTitle,
      subtitle: readOnlySubtitle ? readListStatusText(view.status) : summary,
      data: data,
      scope: (
        ticket,
        async,
        view,
        subscriptions,
        official,
        account,
        settings,
        defaults,
        _defaultsBusy,
        _defaultsSaving,
        _defaultsError,
        _loginBusy,
        active,
      ),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }

  NativeRow _radio(
    NativeSettingsData data,
    String id,
    String label,
    _ProvidersTicket ticket,
    bool enabled,
    VoidCallback pick,
  ) {
    if (enabled) {
      data.actions[id] = (next) {
        if (next != true || !_owns(ticket)) return;
        Feel.tap();
        pick();
      };
    }
    return {'id': id, 'kind': 'radio', 'title': label, 'value': false, 'enabled': enabled};
  }

  NativeRow _subscriptionRow(
    NativeSettingsData data,
    String id,
    SubscriptionStatus status,
    bool official,
    bool ready,
    _ProvidersTicket ticket,
    int Function(StatusTone) tone,
    Future<void> Function(_ProvidersTicket, SubscriptionStatus) signIn,
    Future<void> Function(_ProvidersTicket, SubscriptionStatus) open,
  ) {
    final l10n = data.l10n;
    final subscription = status.subscription;
    final label = subscriptionLabel(subscription);
    final title = official ? 'OpenAI' : label;
    final subtitle = official ? l10n.engineProvidersChatGptOfficial : null;
    final signOutPending = official && status.signOutPending;
    if (status.signedIn || signOutPending) {
      final account = status.account?.trim();
      return {
        ...data.link(
          id,
          title,
          _owns(ticket) && _subscriptionCurrent(status) ? () => unawaited(open(ticket, status)) : null,
          detail: signOutPending
              ? l10n.engineSubscriptionSignOutFailed(l10n.commonRetry)
              : subtitle ??
                    (account == null || account.isEmpty
                        ? l10n.commonSignedIn
                        : l10n.engineProvidersSignedInAccount(account)),
        ),
        'icon': AppIcons.account.codePoint,
        'tint': tone(
          signOutPending
              ? StatusTone.warn
              : ready
              ? StatusTone.ok
              : StatusTone.idle,
        ),
      };
    }
    return {
      ...data.link(
        id,
        title,
        !_loginBusy && _owns(ticket) && _subscriptionCurrent(status) ? () => unawaited(signIn(ticket, status)) : null,
        detail: subtitle,
      ),
      'icon': AppIcons.profile.codePoint,
      'semanticLabel': l10n.engineSubscriptionSignIn(subtitle ?? label),
    };
  }

  NativeRow _customGroup(
    NativeSettingsData data,
    List<CachedProvider> providers,
    bool readOnly,
    bool writable,
    ProvidersSnapshot? snapshot,
    _ProvidersTicket ticket,
    L10n l10n,
    int Function(StatusTone) tone,
    Future<void> Function(_ProvidersTicket, ProvidersSnapshot, String) open,
    Future<void> Function(_ProvidersTicket, ProvidersSnapshot) add,
  ) {
    final canOpen = !readOnly && snapshot != null;
    return data.group('providers-custom', l10n.engineProvidersCustom, [
      for (final (index, provider) in providers.indexed)
        _providerRow(data, 'providers-custom-$index', provider, ticket, canOpen, snapshot, l10n, tone, open),
      {
        ...data.link(
          'providers-custom-add',
          l10n.engineProviderAdd,
          writable && canOpen ? () => unawaited(add(ticket, snapshot!)) : null,
          detail: providers.isEmpty ? l10n.engineProvidersCompatibleHint : null,
        ),
        'icon': AppIcons.add.codePoint,
        'tint': writable ? Theme.of(context).colorScheme.primary.toARGB32() : null,
      },
      if (snapshot != null && !snapshot.writable)
        data.info('providers-custom-readonly', l10n.engineProvidersReadOnly, ''),
    ]);
  }

  NativeRow _providerRow(
    NativeSettingsData data,
    String id,
    CachedProvider provider,
    _ProvidersTicket ticket,
    bool canOpen,
    ProvidersSnapshot? snapshot,
    L10n l10n,
    int Function(StatusTone) tone,
    Future<void> Function(_ProvidersTicket, ProvidersSnapshot, String) open,
  ) {
    final health = provider.health;
    final view = ProviderHealthView.of(health);
    final detail = health != ProviderHealth.ready
        ? view.label
        : [
            if (provider.api case final api?) protocolLabel(api) else l10n.engineProviderConfiguredInWeb,
            if (provider.models > 0) l10n.engineProviderModels(provider.models),
          ].join(' · ');
    return {
      ...data.link(
        id,
        provider.name,
        canOpen ? () => unawaited(open(ticket, snapshot!, provider.id)) : null,
        detail: detail,
      ),
      'icon': AppIcons.providers.codePoint,
      'tint': tone(view.tone),
      if (health == ProviderHealth.missingKey) 'detailColor': DshColors.of(context).warning.toARGB32(),
      if (health == ProviderHealth.misconfigured) 'detailColor': DshColors.of(context).danger.toARGB32(),
      'semanticLabel': '${provider.name}，${view.label}',
    };
  }
}
