// Android 模型渠道 uses the shared native settings page. Dart keeps provider,
// subscription and default-model state, every write, and all stale-callback
// fences. Non-Android keeps the original Flutter page.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/account_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_defaults_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/plugins_state.dart';
import 'package:dsh_app/state/providers_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/subscriptions_state.dart';
import 'package:dsh_app/ui/account/account_page.dart';
import 'package:dsh_app/ui/onboarding/api_key_page.dart' show maskApiKey;
import 'package:dsh_app/ui/providers/native_provider_form_page.dart';
import 'package:dsh_app/ui/providers/native_providers_page.dart';
import 'package:dsh_app/ui/providers/new_chat_defaults_card.dart';
import 'package:dsh_app/ui/providers/provider_detail_page.dart';
import 'package:dsh_app/ui/providers/provider_form_page.dart';
import 'package:dsh_app/ui/providers/providers_page.dart';
import 'package:dsh_app/ui/providers/subscription_page.dart';
import 'package:dsh_app/ui/providers/subscription_sheet.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../account/support.dart' show FakeBrowser;
import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'support.dart';

const _official = Subscription.chatgptOfficial;

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _testConnectionProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _RetryBackend extends FakeProviderBackend {
  _RetryBackend() : super(profiles: const [gateway], credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'});

  bool failRead = true;

  @override
  Future<ProviderSettings?> read() async {
    if (failRead) {
      calls.add(('read', const {}));
      throw StateError('raw-secret');
    }
    return super.read();
  }
}

class _PendingBackend extends FakeProviderBackend {
  _PendingBackend() : super(profiles: const [gateway], credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'});

  final pending = Completer<ProviderSettings?>();

  @override
  Future<ProviderSettings?> read() {
    calls.add(('read', const {}));
    return pending.future;
  }

  void finish() => pending.complete(
    ProviderSettings(profiles: const [gateway], revision: 1, writable: true, userRoutes: const {'custom-mygw'}),
  );
}

class _UnconfirmedHost extends engine.FakeSettingsHost {
  _UnconfirmedHost() : super(describe: _defaultsDescribe());

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    final result = await super.call(endpoint, args, timeout: timeout);
    if (endpoint == 'settings/mutate' && result is RpcOk) {
      final namespace = namespaces[defaultModelSettingsNs]!;
      namespace.user['model'] = 'changed-after-ack';
      namespace.revision++;
    }
    return result;
  }
}

Map<String, Object?> _defaultsDescribe({bool mode = true, int revision = 17, String? baseEffort}) => {
  'namespaces': [
    {
      'ns': defaultModelSettingsNs,
      'schema': {
        'type': 'object',
        'dict': {
          'provider': {'type': 'string'},
          'model': {'type': 'string'},
          'reasoningEffort': {'type': 'string'},
          if (mode) 'rememberLastSelection': {'type': 'boolean'},
        },
      },
      'base': {
        'provider': 'deepseek-official',
        'model': 'deepseek-flash',
        'reasoningEffort': ?baseEffort,
        if (mode) 'rememberLastSelection': true,
      },
      'revision': revision,
    },
  ],
};

Map<String, Object?> _thinkingCatalog() => {
  ...engine.sampleCatalog,
  'default': {'provider': 'deepseek-official', 'model': 'deepseek-flash', 'reasoningEffort': 'high'},
  'groups': [
    {
      'id': 'deepseek-official',
      'name': 'DeepSeek',
      'models': [
        {
          'id': 'deepseek-flash',
          'name': 'DeepSeek-V4.1-Flash',
          'reasoning': {
            'defaultEffort': 'low',
            'efforts': [
              {'id': 'off', 'name': 'Off'},
              {'id': 'low', 'name': 'Low'},
              {'id': 'high', 'name': 'High'},
            ],
          },
        },
      ],
    },
    ...(engine.sampleCatalog['groups'] as List).skip(1),
  ],
};

Map<String, Object?> _officialCatalog() => {
  ...engine.sampleCatalog,
  'routableProviders': ['deepseek-official', 'openai-siwc'],
  'groups': [
    ...(engine.sampleCatalog['groups'] as List),
    {
      'id': 'openai-siwc',
      'name': 'OpenAI',
      'models': [
        {'id': 'official-model', 'name': 'Official model'},
      ],
    },
  ],
};

typedef _Pumped = ({
  NativePageViews views,
  engine.FakeSettingsHost settingsHost,
  DshClient client,
  FakeProviderBackend? backend,
  FakeSubscriptionBackend subscriptions,
  _Host host,
});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  FakeProviderBackend? backend,
  FakeSubscriptionBackend? subscriptions,
  engine.FakeSettingsHost? settingsHost,
  AccountState account = const AccountState(phase: AccountPhase.signedOut, connected: true),
  AppSettings settings = const AppSettings(loaded: true, apiKey: 'sk-0123456789abcdef7a3f'),
  String os = 'android',
  bool local = true,
  bool connected = true,
  bool directNative = false,
  bool failNative = false,
  bool pushRoute = false,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  tester.view.viewPadding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = settingsHost ?? engine.FakeSettingsHost(describe: _defaultsDescribe());
  final client = DshClient.withCarrier(host);
  addTearDown(client.close);
  await tester.runAsync(() => client.mux.ready());
  final selectedHost = local ? HostRef.local : const HostRef.ssh('test-host');
  final hostController = _Host(selectedHost);
  final bridge = subscriptions ?? FakeSubscriptionBackend(available: false);
  final connection = connected
      ? HostConnection(
          client: client,
          isLocal: local,
          kind: selectedHost.kind,
          hostId: selectedHost.isLocal ? null : selectedHost.id,
          label: local ? '本机' : '电脑 · SSH',
        )
      : null;
  final providers = connected ? (backend ?? sampleBackend()) : null;
  final Widget home = pushRoute
      ? Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                onPressed: () =>
                    Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const ProvidersPage())),
                child: const Text('open-providers'),
              ),
            ),
          ),
        )
      : directNative
      ? const NativeProvidersPage()
      : const ProvidersPage();
  await tester.pumpWidget(
    goldenApp(
      home: home,
      brightness: Brightness.light,
      overrides: [
        for (final override in providerOverrides(
          providers,
          subscriptions: bridge,
          account: account,
          settings: settings,
        ))
          if (override.origin != activeConnectionProvider) override,
        activeConnectionProvider.overrideWith((ref) => ref.watch(_testConnectionProvider)),
        _testConnectionProvider.overrideWith((ref) => AsyncData(connection)),
        activeHostProvider.overrideWith(() => hostController),
        localSafeModeProvider.overrideWithValue(false),
        readListIdentityProvider.overrideWithValue(null),
        operatingSystemProvider.overrideWithValue(os),
        ...extra,
      ],
    ),
  );
  await engine.flush(tester);
  return (
    views: views,
    settingsHost: host,
    client: client,
    backend: providers,
    subscriptions: bridge,
    host: hostController,
  );
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Future<void> _tap(WidgetTester tester, NativePageViews views, String id) async {
  await views.settingsTap(id);
  await _settle(tester);
}

Map<String, Object?> _group(NativePageViews views, String id) =>
    views.settingsGroups.singleWhere((group) => group['id'] == id);

Future<void> _pickGateway(WidgetTester tester) async {
  for (final label in ['DeepSeek', 'My Gateway', 'Qwen3 Coder']) {
    await tester.tap(find.text(label).hitTestable());
    await settle(tester);
  }
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('Android enters the native page; other OSes keep the complete Flutter page', (tester) async {
    final android = await _pump(tester);
    expect(find.byType(NativeProvidersPage), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(android.views.settings!['title'], zh.engineProvidersTitle);
    expect(android.views.settings!['subtitle'], '4 个渠道 · 2 个可用');
    expect(
      android.views.settingsRows.map((row) => row['id']),
      containsAllInOrder([
        'providers-new-chat-model',
        'providers-deepseek',
        'providers-custom-0',
        'providers-custom-add',
      ]),
    );

    final linux = await _pump(tester, os: 'linux');
    expect(find.byType(ProvidersPage), findsOneWidget);
    expect(find.byType(NativeProvidersPage), findsNothing);
    expect(find.byType(NewChatDefaultsCard), findsOneWidget);
    expect(find.text('4 个渠道 · 2 个可用'), findsOneWidget);
    expect(linux.views.settings, isNull);
  });

  testWidgets('remote summary and DeepSeek catalog state replace the local account row', (tester) async {
    final result = await _pump(
      tester,
      local: false,
      directNative: true,
      backend: sampleBackend(isLocal: false),
      account: signedInAccount,
    );
    expect(result.views.settings!['subtitle'], '电脑 · SSH · 4 个渠道 · 2 个可用');
    final deepSeek = result.views.settingsRow('providers-deepseek');
    expect(deepSeek['title'], 'DeepSeek');
    expect(deepSeek['detail'], zh.engineFieldConfigured);
    expect(deepSeek['enabled'], isFalse);
    expect(deepSeek['tint'], isA<int>());
  });

  testWidgets('local DeepSeek shows signing-in, API key and account states and opens AccountPage', (tester) async {
    final signingIn = await _pump(
      tester,
      directNative: true,
      account: const AccountState(phase: AccountPhase.signingIn, connected: true),
    );
    expect(signingIn.views.settingsRow('providers-deepseek')['detail'], zh.engineProvidersSigningIn);

    final key = await _pump(tester, directNative: true);
    expect(key.views.settingsRow('providers-deepseek')['detail'], 'API Key · ${maskApiKey('sk-0123456789abcdef7a3f')}');
    await _tap(tester, key.views, 'providers-deepseek');
    expect(find.byType(AccountPage), findsOneWidget);
    await tester.tap(find.byTooltip(zh.commonBack));
    await _settle(tester);

    final account = await _pump(tester, directNative: true, account: signedInAccount);
    expect(account.views.settingsRow('providers-deepseek')['detail'], '账号 · 雾蓝');
  });

  testWidgets('official and legacy subscriptions keep their groups, order and ready summary', (tester) async {
    final bridge = FakeSubscriptionBackend(
      statuses: const [
        SubscriptionStatus(subscription: _official, signedIn: true, planEnabled: true, account: 'me@example.com'),
        SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true, account: 'legacy@example.com'),
        SubscriptionStatus(subscription: Subscription.claude, signedIn: false),
      ],
    );
    final host = engine.FakeSettingsHost(describe: _defaultsDescribe())..modelCatalog = _officialCatalog();
    final result = await _pump(tester, directNative: true, subscriptions: bridge, settingsHost: host);
    expect(result.views.settings!['subtitle'], '7 个渠道 · 4 个可用');
    expect(_group(result.views, 'providers-official')['title'], zh.engineProvidersOfficial);
    expect((_group(result.views, 'providers-official')['rows'] as List).map((row) => (row as Map)['id']), [
      'providers-deepseek',
      'providers-openai',
    ]);
    expect(result.views.settingsRow('providers-openai')['detail'], zh.engineProvidersChatGptOfficial);
    expect(_group(result.views, 'providers-subscriptions')['title'], zh.engineProvidersSubscription);
    expect((_group(result.views, 'providers-subscriptions')['rows'] as List).map((row) => (row as Map)['title']), [
      'ChatGPT',
      'Claude',
    ]);
    expect(result.views.settingsRow('providers-subscription-0')['detail'], '已登录 · legacy@example.com');
    expect(result.views.settingsRow('providers-subscription-1')['enabled'], isTrue);
    await _tap(tester, result.views, 'providers-openai');
    expect(find.byType(SubscriptionPage), findsOneWidget);
    expect(tester.widget<SubscriptionPage>(find.byType(SubscriptionPage)).subscription, _official);
  });

  testWidgets('a reconnect confirmation retired by a new subscription snapshot cannot start login', (tester) async {
    final bridge = FakeSubscriptionBackend(
      statuses: const [SubscriptionStatus(subscription: _official, signedIn: false, reconnectAvailable: true)],
      steps: const [LoginStep(phase: LoginPhase.failed)],
    );
    final host = engine.FakeSettingsHost(describe: _defaultsDescribe())..modelCatalog = _officialCatalog();
    final result = await _pump(tester, directNative: true, subscriptions: bridge, settingsHost: host);
    await _tap(tester, result.views, 'providers-openai');
    expect(find.byType(AlertDialog), findsOneWidget);
    bridge.statuses = const [SubscriptionStatus(subscription: _official, signedIn: true, planEnabled: true)];
    _container(tester).invalidate(subscriptionsProvider);
    await engine.flush(tester);
    await tester.tap(find.text(zh.engineSubscriptionUseAnotherAccount));
    await _settle(tester);
    expect(bridge.calls.where((call) => call.startsWith('begin:')), isEmpty);
    expect(find.byType(SubscriptionLoginSheet), findsNothing);
  });

  testWidgets('a host change closes the old login sheet and cancels its attempt', (tester) async {
    final bridge = FakeSubscriptionBackend(
      statuses: const [SubscriptionStatus(subscription: _official, signedIn: false)],
      steps: const [LoginStep(phase: LoginPhase.open, url: 'https://auth.example.com/oauth/authorize')],
    );
    final host = engine.FakeSettingsHost(describe: _defaultsDescribe())..modelCatalog = _officialCatalog();
    final result = await _pump(
      tester,
      directNative: true,
      subscriptions: bridge,
      settingsHost: host,
      extra: [accountBrowserProvider.overrideWithValue(FakeBrowser())],
    );
    await _tap(tester, result.views, 'providers-openai');
    expect(find.byType(SubscriptionLoginSheet), findsOneWidget);
    result.host.switchTo(const HostRef.ssh('other'));
    await engine.flush(tester);
    expect(find.byType(SubscriptionLoginSheet), findsNothing);
    expect(bridge.calls, contains('cancel:att-1'));
  });

  testWidgets('custom rows show health and open the native detail/add pages', (tester) async {
    final result = await _pump(tester, directNative: true);
    final ready = result.views.settingsRow('providers-custom-0');
    expect(ready['title'], 'My Gateway');
    expect(ready['detail'], 'OpenAI 兼容 · 3 个模型');
    expect(ready['kind'], 'action');
    expect(result.views.settingsRow('providers-custom-1')['detail'], zh.engineProviderMissingKey);
    expect(result.views.settingsRow('providers-custom-1')['detailColor'], isA<int>());
    expect(result.views.settingsRow('providers-custom-2')['detail'], zh.engineProviderMisconfigured);
    expect(result.views.settingsRow('providers-custom-add')['title'], zh.engineProviderAdd);
    expect(result.views.settings.toString(), isNot(contains('custom-mygw')));

    await _tap(tester, result.views, 'providers-custom-0');
    expect(find.byType(ProviderDetailPage), findsOneWidget);
    await result.views.settingsBack();
    await _tap(tester, result.views, 'providers-custom-add');
    expect(find.byType(ProviderFormPage), findsOneWidget);
    expect(find.byType(NativeProviderFormPage), findsOneWidget);
  });

  testWidgets('read-only cached rows keep the status subtitle and have no edit authority', (tester) async {
    final snapshot = ProvidersSnapshot(
      supported: true,
      providers: [CustomProvider.fromProfile(gateway)],
      credentials: const {'CUSTOM_MYGW_API_KEY': CredentialStatus(configured: true, writable: true)},
    );
    final result = await _pump(
      tester,
      directNative: true,
      extra: [
        providerListViewProvider.overrideWithValue(
          ReadListView(value: CachedProviders(snapshot), readOnly: true, status: ReadListStatus.offline),
        ),
      ],
    );
    expect(result.views.settings!['subtitle'], zh.readListOffline);
    expect(result.views.settingsRow('providers-custom-0')['enabled'], isFalse);
    expect(result.views.settingsRow('providers-custom-add')['enabled'], isFalse);
    expect(result.views.settingsRows.any((row) => row['id'] == 'providers-custom-readonly'), isFalse);
  });

  testWidgets('old custom callbacks reject a refreshed snapshot and a host A -> B -> A round trip', (tester) async {
    final result = await _pump(tester, directNative: true);
    final old = Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );
    _container(tester).invalidate(customProvidersProvider);
    await engine.flush(tester);
    await Future<void>.sync(() => old['providers-custom-0']!(true));
    await Future<void>.sync(() => old['providers-custom-add']!(true));
    await _settle(tester);
    expect(find.byType(ProviderDetailPage), findsNothing);
    expect(find.byType(ProviderFormPage), findsNothing);

    final beforeHostSwitch = Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );
    result.host.switchTo(const HostRef.ssh('other'));
    await engine.flush(tester);
    result.host.switchTo(HostRef.local);
    await engine.flush(tester);
    await Future<void>.sync(() => beforeHostSwitch['providers-custom-0']!(true));
    await Future<void>.sync(() => beforeHostSwitch['providers-custom-add']!(true));
    await _settle(tester);
    expect(find.byType(ProviderDetailPage), findsNothing);
    expect(find.byType(ProviderFormPage), findsNothing);
  });

  testWidgets('old account and subscription callbacks reject a host A -> B -> A round trip', (tester) async {
    final bridge = FakeSubscriptionBackend(
      statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
    );
    final result = await _pump(tester, directNative: true, subscriptions: bridge);
    final old = Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );
    result.host.switchTo(const HostRef.ssh('other'));
    await engine.flush(tester);
    result.host.switchTo(HostRef.local);
    await engine.flush(tester);
    await Future<void>.sync(() => old['providers-deepseek']!(true));
    await Future<void>.sync(() => old['providers-subscription-0']!(true));
    await _settle(tester);
    expect(find.byType(AccountPage), findsNothing);
    expect(find.byType(SubscriptionPage), findsNothing);
  });

  testWidgets('non-writable engines allow viewing a route but disable adding and explain why', (tester) async {
    final backend = sampleBackend()..writable = false;
    final result = await _pump(tester, directNative: true, backend: backend);
    expect(result.views.settingsRow('providers-custom-0')['enabled'], isTrue);
    expect(result.views.settingsRow('providers-custom-add')['enabled'], isFalse);
    expect(result.views.settingsRow('providers-custom-readonly')['title'], zh.engineProvidersReadOnly);
  });

  testWidgets('empty, loading, failed and unsupported custom lists keep distinct native states', (tester) async {
    final empty = await _pump(tester, directNative: true, backend: FakeProviderBackend());
    expect(_group(empty.views, 'providers-custom')['title'], zh.engineProvidersCustom);
    expect(empty.views.settingsRow('providers-custom-add')['detail'], zh.engineProvidersCompatibleHint);

    final pending = _PendingBackend();
    final loading = await _pump(tester, directNative: true, backend: pending);
    expect(loading.views.settingsRow('providers-custom-loading')['title'], zh.stateLoading);
    pending.finish();
    await engine.flush(tester);
    expect(loading.views.settingsRows.any((row) => row['id'] == 'providers-custom-0'), isTrue);

    final retry = _RetryBackend();
    final failed = await _pump(tester, directNative: true, backend: retry);
    expect(failed.views.settingsRow('providers-custom-error')['title'], zh.engineProviderReadFailed);
    expect(failed.views.settingsRow('providers-custom-error')['detail'], zh.commonFailedTryAgain);
    expect(failed.views.settings.toString(), isNot(contains('raw-secret')));
    retry.failRead = false;
    await _tap(tester, failed.views, 'providers-retry');
    expect(failed.views.settingsRow('providers-custom-0')['title'], 'My Gateway');

    final unsupportedBackend = FakeProviderBackend(supported: false);
    final unsupported = await _pump(tester, directNative: true, backend: unsupportedBackend);
    expect(unsupported.views.settingsRow('providers-custom-unsupported')['title'], zh.engineProvidersUnsupported);
    expect(unsupported.views.settingsRow('providers-retry')['title'], zh.commonRetry);
    unsupportedBackend.supported = true;
    await _tap(tester, unsupported.views, 'providers-retry');
    expect(unsupported.views.settingsRows.any((row) => row['id'] == 'providers-custom-add'), isTrue);

    final offline = await _pump(tester, directNative: true, connected: false);
    expect(offline.views.settingsRow('providers-custom-offline')['title'], zh.engineProvidersNotConnected);
    expect(offline.views.settingsRow('providers-deepseek')['enabled'], isTrue);
  });

  testWidgets('default model row and remember radios render and save the original atomic mutation', (tester) async {
    final result = await _pump(tester, directNative: true, os: 'linux');
    expect(_group(result.views, 'providers-new-chat')['title'], zh.engineNewChatDefaultsLast);
    expect(result.views.settingsRow('providers-new-chat-model')['title'], 'DeepSeek-V4.1-Flash');
    expect(result.views.settingsRow('providers-new-chat-model')['icon'], AppIcons.model.codePoint);
    expect(result.views.settingsRow('providers-new-chat-mode-last')['value'], isTrue);
    expect(result.views.settingsRow('providers-new-chat-mode-fixed')['value'], isFalse);
    expect(result.views.settingsRow('providers-new-chat-hint')['title'], zh.engineNewChatDefaultsHint);

    await _tap(tester, result.views, 'providers-new-chat-mode-fixed');
    expect(result.settingsHost.mutates(), hasLength(1));
    final mutation = result.settingsHost.mutates().single;
    expect(mutation['ns'], defaultModelSettingsNs);
    expect(mutation['expectedRevision'], 17);
    expect(mutation['ops'], [
      {
        'op': 'set',
        'path': ['provider'],
        'value': 'deepseek-official',
      },
      {
        'op': 'set',
        'path': ['model'],
        'value': 'deepseek-flash',
      },
      {
        'op': 'unset',
        'path': ['reasoningEffort'],
      },
      {
        'op': 'set',
        'path': ['rememberLastSelection'],
        'value': false,
      },
    ]);
    expect(result.settingsHost.calls.where((call) => call.$1 == 'session/selectModel'), isEmpty);
    expect(_group(result.views, 'providers-new-chat')['title'], zh.engineNewChatDefaultsFixed);
  });

  testWidgets('unsupported, legacy and read-only default schemas keep their original explanations', (tester) async {
    final unsupportedHost = engine.FakeSettingsHost(describe: {'namespaces': <Object?>[]});
    final unsupported = await _pump(tester, directNative: true, os: 'linux', settingsHost: unsupportedHost);
    expect(unsupported.views.settingsRow('providers-new-chat-model')['detail'], zh.engineNewChatDefaultsUnsupported);
    expect(unsupported.views.settingsRows.any((row) => row['id'] == 'providers-new-chat-mode-last'), isFalse);

    final legacyHost = engine.FakeSettingsHost(describe: _defaultsDescribe(mode: false));
    final legacy = await _pump(tester, directNative: true, os: 'linux', settingsHost: legacyHost);
    expect(_group(legacy.views, 'providers-new-chat')['title'], zh.engineNewChatDefaultsLast);
    expect(legacy.views.settingsRow('providers-new-chat-legacy')['title'], zh.engineNewChatDefaultsLegacy);
    expect(legacy.views.settingsRows.any((row) => row['id'] == 'providers-new-chat-mode-fixed'), isFalse);

    final readOnlyHost = engine.FakeSettingsHost(describe: _defaultsDescribe(), writable: false);
    final readOnly = await _pump(tester, directNative: true, os: 'linux', settingsHost: readOnlyHost);
    expect(readOnly.views.settingsRow('providers-new-chat-model')['detail'], zh.engineProvidersReadOnly);
    expect(readOnly.views.settingsRow('providers-new-chat-mode-fixed')['enabled'], isFalse);
  });

  testWidgets('a pending default write shows saving and rejects a duplicate submission', (tester) async {
    final result = await _pump(tester, directNative: true, os: 'linux');
    final gate = Completer<void>();
    result.settingsHost.gate = gate;
    final action = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions;
    addTearDown(() {
      if (!gate.isCompleted) gate.complete();
    });
    await _tap(tester, result.views, 'providers-new-chat-mode-fixed');
    expect(result.views.settingsRow('providers-new-chat-model')['detail'], zh.engineNewChatDefaultsSaving);
    expect(result.views.settingsRow('providers-new-chat-mode-last')['enabled'], isFalse);
    await Future<void>.sync(() => action['providers-new-chat-mode-fixed']!(true));
    await _settle(tester);
    expect(result.settingsHost.mutates(), hasLength(1));
    gate.complete();
    await engine.flush(tester);
    expect(result.views.settingsRow('providers-new-chat-model')['detail'], isNull);
  });

  testWidgets('default-model failures stay in place and retry reloads settings and catalog', (tester) async {
    final result = await _pump(tester, directNative: true, os: 'linux');
    result.settingsHost.writable = false;
    await _tap(tester, result.views, 'providers-new-chat-mode-fixed');
    expect(result.views.settingsRow('providers-new-chat-error')['title'], zh.stateSettingsReadOnly);
    expect(result.views.settingsRow('providers-new-chat-retry')['title'], zh.commonRetry);
    result.settingsHost.writable = true;
    await _tap(tester, result.views, 'providers-new-chat-retry');
    expect(result.views.settingsRows.any((row) => row['id'] == 'providers-new-chat-error'), isFalse);
    expect(result.views.settingsRow('providers-new-chat-mode-fixed')['enabled'], isTrue);
  });

  testWidgets('a changed default field surfaces the settings-refreshed conflict', (tester) async {
    final result = await _pump(tester, directNative: true, os: 'linux');
    result.settingsHost.externalSet(defaultModelSettingsNs, ['model'], 'another-client', notify: false);
    await _tap(tester, result.views, 'providers-new-chat-mode-fixed');
    expect(result.settingsHost.mutates(), hasLength(1));
    expect(result.settingsHost.mutates().single['expectedRevision'], 17);
    expect(result.views.settingsRow('providers-new-chat-error')['title'], zh.stateSettingsRefreshed);
  });

  testWidgets('a successful acknowledgement that does not match the refreshed layers is unconfirmed', (tester) async {
    final host = _UnconfirmedHost();
    final result = await _pump(tester, directNative: true, os: 'linux', settingsHost: host);
    await _tap(tester, result.views, 'providers-new-chat-mode-fixed');
    expect(host.mutates(), hasLength(1));
    expect(result.views.settingsRow('providers-new-chat-error')['title'], zh.engineNewChatDefaultsUnconfirmed);
  });

  testWidgets('model selection keeps the Flutter sheet and writes only after explicit confirmation', (tester) async {
    final result = await _pump(tester, directNative: true, os: 'linux');
    await _tap(tester, result.views, 'providers-new-chat-model');
    expect(find.byType(BottomSheet), findsOneWidget);
    await _pickGateway(tester);
    expect(result.settingsHost.mutates(), isEmpty);
    await tester.tap(find.text(zh.commonSave));
    await engine.flush(tester);
    expect(result.settingsHost.mutates(), hasLength(1));
    expect(result.settingsHost.namespaces[defaultModelSettingsNs]!.value['model'], 'qwen3-coder');
    expect(result.settingsHost.calls.where((call) => call.$1 == 'session/selectModel'), isEmpty);
    expect(result.views.settingsRow('providers-new-chat-model')['title'], 'Qwen3 Coder');
  });

  testWidgets('inherited effort rejects a non-thinking selection without writing', (tester) async {
    final host = engine.FakeSettingsHost(describe: _defaultsDescribe(baseEffort: 'high'))
      ..modelCatalog = _thinkingCatalog();
    final result = await _pump(tester, directNative: true, os: 'linux', settingsHost: host);
    await _tap(tester, result.views, 'providers-new-chat-model');
    await _pickGateway(tester);
    await tester.tap(find.text(zh.commonSave));
    await engine.flush(tester);
    expect(host.mutates(), isEmpty);
    expect(result.views.settingsRow('providers-new-chat-error')['title'], zh.engineNewChatDefaultsInheritedEffort);
  });

  testWidgets('an old default write cannot publish its result into a replacement connection', (tester) async {
    final result = await _pump(tester, directNative: true, os: 'linux');
    final gate = Completer<void>();
    result.settingsHost.gate = gate;
    addTearDown(() {
      if (!gate.isCompleted) gate.complete();
    });
    await _tap(tester, result.views, 'providers-new-chat-mode-fixed');
    final replacement = engine.FakeSettingsHost(describe: _defaultsDescribe(revision: 40));
    final client = DshClient.withCarrier(replacement);
    addTearDown(client.close);
    await tester.runAsync(() => client.mux.ready());
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData(
      HostConnection(client: client, isLocal: true),
    );
    await engine.flush(tester);
    gate.complete();
    await engine.flush(tester);
    expect(result.settingsHost.mutates(), hasLength(1));
    expect(replacement.mutates(), isEmpty);
    expect(result.views.settingsRows.any((row) => row['id'] == 'providers-new-chat-error'), isFalse);
    expect(result.views.settingsRow('providers-new-chat-mode-last')['value'], isTrue);
  });

  testWidgets('native view failure retries in place or cancels back to the previous page', (tester) async {
    final retry = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.text('open-providers'));
    await _settle(tester);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    expect(find.byType(NewChatDefaultsCard), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.engineProvidersTitle);

    final cancel = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.text('open-providers'));
    await _settle(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(find.text('open-providers'), findsOneWidget);
    expect(find.byType(NativeProvidersPage), findsNothing);
    expect(cancel.views.settings, isNull);
  });
}
