// Android provider/subscription details use the shared native settings page.
// Dart keeps every read, probe, write, confirmation, child route and stale
// callback fence. Non-Android keeps the original Flutter pages.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/account_state.dart' show accountBrowserProvider;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/plugins_state.dart';
import 'package:dsh_app/state/providers_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/subscriptions_state.dart';
import 'package:dsh_app/ui/providers/model_context_page.dart';
import 'package:dsh_app/ui/providers/native_provider_detail_page.dart';
import 'package:dsh_app/ui/providers/native_provider_form_page.dart';
import 'package:dsh_app/ui/providers/native_provider_model_page.dart';
import 'package:dsh_app/ui/providers/native_subscription_page.dart';
import 'package:dsh_app/ui/providers/provider_detail_page.dart';
import 'package:dsh_app/ui/providers/provider_form_page.dart';
import 'package:dsh_app/ui/providers/provider_model_page.dart';
import 'package:dsh_app/ui/providers/subscription_page.dart';
import 'package:dsh_app/ui/providers/subscription_sheet.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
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
const _emptyCatalog = ModelCatalog(defaultSelection: null, routableProviders: [], groups: [], failures: []);
const _codexModels = [
  ModelInfo(provider: 'openai-codex', id: 'gpt-5.1-codex', name: 'GPT-5.1 Codex'),
  ModelInfo(provider: 'openai-codex', id: 'gpt-5.1', name: 'gpt-5.1'),
];
const _codexCatalog = ModelCatalog(
  defaultSelection: null,
  routableProviders: ['openai-codex'],
  groups: [ProviderGroup('openai-codex', 'ChatGPT', _codexModels)],
  failures: [],
);
const _codexProfile = ProviderProfile(
  route: 'openai-codex',
  displayName: 'ChatGPT',
  modelOverrides: {'gpt-5.1': ModelOverride(contextWindow: 200000)},
);

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _activeConnectionProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _RetryReadBackend extends FakeProviderBackend {
  _RetryReadBackend() : super(profiles: const [gateway], credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'});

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

class _PendingReadBackend extends FakeProviderBackend {
  _PendingReadBackend() : super(profiles: const [gateway], credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'});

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

class _ProbeBackend extends FakeProviderBackend {
  _ProbeBackend() : super(profiles: const [gateway], credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'});

  final pending = Completer<List<DiscoveredModel>>();

  @override
  Future<List<DiscoveredModel>> discover({
    String? provider,
    String? baseUrl,
    ProviderApi? api,
    String? apiKey,
    Map<String, String>? headers,
  }) async {
    calls.add((
      'discover',
      {'provider': ?provider, 'baseURL': ?baseUrl, 'api': ?api?.wire, 'apiKey': ?apiKey, 'headers': ?headers},
    ));
    if (discoverError case final error?) throw error;
    return pending.future;
  }
}

class _DeleteBackend extends FakeProviderBackend {
  _DeleteBackend() : super(profiles: const [gateway], credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'});

  Completer<void>? gate;
  Object? removeError;

  @override
  Future<ProviderSettings> remove(String id, {int? expectedRevision}) async {
    calls.add(('remove', {'id': id, 'expectedRevision': ?expectedRevision}));
    if (removeError case final error?) throw error;
    if (gate case final pending?) await pending.future;
    profiles.removeWhere((profile) => profile.route == id);
    revision++;
    return ProviderSettings(
      profiles: [...profiles],
      revision: revision,
      writable: writable,
      userRoutes: {for (final p in profiles) p.route},
    );
  }
}

class _PendingSignOutBridge extends FakeSubscriptionBackend {
  _PendingSignOutBridge()
    : super(statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)]);

  final gate = Completer<void>();

  @override
  Future<void> signOut(Subscription subscription) async {
    calls.add('signOut:${subscription.wire}');
    await gate.future;
    statuses = [
      for (final status in statuses)
        status.subscription == subscription ? SubscriptionStatus(subscription: subscription, signedIn: false) : status,
    ];
  }
}

typedef _Pumped = ({
  NativePageViews views,
  FakeProviderBackend? backend,
  FakeSubscriptionBackend subscriptions,
  _Host host,
  DshClient client,
});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  Widget? page,
  FakeProviderBackend? backend,
  FakeSubscriptionBackend? subscriptions,
  ModelCatalog? catalog,
  Object? catalogError,
  FutureOr<ModelCatalog?> Function()? readCatalog,
  String os = 'android',
  bool local = true,
  bool connected = true,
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
  final settingsHost = engine.FakeSettingsHost();
  final client = DshClient.withCarrier(settingsHost);
  addTearDown(client.close);
  await tester.runAsync(() => client.mux.ready());
  final selectedHost = local ? HostRef.local : const HostRef.ssh('test-host');
  final host = _Host(selectedHost);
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
  final target = page ?? const ProviderDetailPage(providerId: 'custom-mygw');
  final home = pushRoute
      ? Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => target)),
                child: const Text('open-page'),
              ),
            ),
          ),
        )
      : target;
  await tester.pumpWidget(
    goldenApp(
      home: home,
      brightness: Brightness.light,
      overrides: [
        for (final override in providerOverrides(providers, subscriptions: bridge))
          if (override.origin != activeConnectionProvider) override,
        activeConnectionProvider.overrideWith((ref) => ref.watch(_activeConnectionProvider)),
        _activeConnectionProvider.overrideWith((ref) => AsyncData(connection)),
        activeHostProvider.overrideWith(() => host),
        localSafeModeProvider.overrideWithValue(false),
        readListIdentityProvider.overrideWithValue(null),
        operatingSystemProvider.overrideWithValue(os),
        modelCatalogProvider.overrideWith((ref) async {
          if (readCatalog case final read?) return read();
          if (catalogError case final error?) throw error;
          return catalog ?? _emptyCatalog;
        }),
        ...extra,
      ],
    ),
  );
  await engine.flush(tester);
  return (views: views, backend: providers, subscriptions: bridge, host: host, client: client);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id) async {
  await views.settingsTap(id);
  await _settle(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

Map<String, Object?> _group(NativePageViews views, String id) =>
    views.settingsGroups.singleWhere((group) => group['id'] == id);

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('provider detail', () {
    testWidgets('Android renders every original block; other OSes keep Flutter', (tester) async {
      final android = await _pump(tester);
      expect(find.byType(NativeProviderDetailPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(android.views.settings!['title'], 'My Gateway');
      expect(android.views.settings!['subtitle'], '${zh.engineProviderReady} · gw.example.com');
      expect(android.views.settingsRow('provider-detail-title')['title'], 'My Gateway');
      expect(android.views.settingsRow('provider-detail-model-count')['title'], '3');
      expect(android.views.settingsRow('provider-detail-protocol')['title'], 'OpenAI');
      expect(android.views.settingsRow('provider-detail-base-url')['detail'], gateway.baseUrl);
      expect(android.views.settingsRow('provider-detail-api-key')['detail'], zh.commonSaved);
      expect(android.views.settingsRow('provider-detail-test')['title'], zh.engineProviderTestConnection);
      expect(android.views.settingsRow('provider-detail-model-0')['title'], 'Qwen3 Coder');
      expect(android.views.settingsRow('provider-detail-model-0')['detail'], contains('上下文 256K'));
      expect(android.views.settingsRow('provider-detail-edit')['enabled'], isTrue);
      expect(android.views.settingsRow('provider-detail-delete')['enabled'], isTrue);
      expect(android.views.settings.toString(), isNot(contains('custom-mygw')));
      expect(android.views.settings.toString(), isNot(contains('sk-gw')));

      final linux = await _pump(tester, os: 'linux');
      expect(find.byType(ProviderDetailPage), findsOneWidget);
      expect(find.byType(NativeProviderDetailPage), findsNothing);
      expect(find.text(zh.engineProviderTestConnection), findsOneWidget);
      expect(linux.views.settings, isNull);
    });

    testWidgets('missing key, diagnostics and web-configured notes keep their conditions', (tester) async {
      final missing = await _pump(tester, page: const ProviderDetailPage(providerId: 'custom-claude-relay'));
      expect(missing.views.settingsRow('provider-detail-enter-key')['title'], zh.engineProviderEnterKey);
      expect(missing.views.settingsRow('provider-detail-title')['detail'], contains(zh.engineProviderMissingKey));
      await _tap(tester, missing.views, 'provider-detail-enter-key');
      expect(find.byType(ProviderFormPage), findsOneWidget);
      expect(tester.widget<ProviderFormPage>(find.byType(ProviderFormPage)).existing?.id, 'custom-claude-relay');

      final diagnostic = await _pump(
        tester,
        backend: FakeProviderBackend(
          profiles: const [gateway],
          credentials: const {'CUSTOM_MYGW_API_KEY': 'sk-gw'},
          diagnosticsByRoute: const {'custom-mygw': 'llm-pi-ai: rejected'},
        ),
      );
      expect(diagnostic.views.settingsRow('provider-detail-diagnostic')['detail'], 'llm-pi-ai: rejected');
      expect(diagnostic.views.settingsRow('provider-detail-diagnostic')['tint'], isA<int>());

      final web = await _pump(
        tester,
        page: const ProviderDetailPage(providerId: 'openai'),
        backend: FakeProviderBackend(
          profiles: const [
            ProviderProfile(
              route: 'openai',
              apiKeyEnv: 'OPENAI_API_KEY',
              models: [ProviderModelSpec(id: 'qwen3-coder', name: 'Qwen3 Coder')],
            ),
          ],
          credentials: const {'OPENAI_API_KEY': 'sk'},
        ),
      );
      expect(web.views.settingsRow('provider-detail-edit')['enabled'], isFalse);
      expect(web.views.settingsRow('provider-detail-model-0')['enabled'], isFalse);
      expect(web.views.settingsRow('provider-detail-web-configured')['title'], zh.engineProviderWebConfigured);
    });

    testWidgets('read failure retries in place; loading, offline and gone stay distinct', (tester) async {
      final retry = _RetryReadBackend();
      final failed = await _pump(tester, backend: retry);
      expect(failed.views.settingsRow('provider-detail-error')['title'], zh.engineProviderReadFailed);
      expect(failed.views.settingsRow('provider-detail-error')['detail'], zh.commonFailedTryAgain);
      expect(failed.views.settings.toString(), isNot(contains('raw-secret')));
      retry.failRead = false;
      await _tap(tester, failed.views, 'provider-detail-retry');
      expect(failed.views.settingsRow('provider-detail-title')['title'], 'My Gateway');

      final pending = _PendingReadBackend();
      final loading = await _pump(tester, backend: pending);
      expect(loading.views.settingsRow('provider-detail-loading')['title'], zh.stateLoading);
      pending.finish();
      await engine.flush(tester);
      expect(loading.views.settingsRows.any((row) => row['id'] == 'provider-detail-title'), isTrue);

      final offline = await _pump(tester, connected: false);
      expect(offline.views.settingsRow('provider-detail-offline')['title'], zh.commonEngineUnreachable);

      final gone = await _pump(tester, page: const ProviderDetailPage(providerId: 'custom-gone'));
      expect(gone.views.settingsRow('provider-detail-gone')['title'], zh.engineProviderGone);
    });

    testWidgets('empty, keyless and non-removable providers keep their informational rows', (tester) async {
      const provider = CustomProvider(id: 'custom-bare', displayName: 'Bare', editable: false, removable: false);
      final snapshot = ProvidersSnapshot(supported: true, providers: [provider]);
      final result = await _pump(
        tester,
        page: const ProviderDetailPage(providerId: 'custom-bare'),
        extra: [
          customProvidersProvider.overrideWith((ref) async => snapshot),
          providerListViewProvider.overrideWithValue(
            ReadListView(
              authoritative: true,
              readOnly: false,
              status: ReadListStatus.current,
              value: CachedProviders(snapshot),
            ),
          ),
        ],
      );
      expect(result.views.settingsRow('provider-detail-base-url')['detail'], zh.engineProviderDefaultUrl);
      expect(result.views.settingsRow('provider-detail-api-key')['detail'], zh.engineProviderKeyNotRequired);
      expect(result.views.settingsRow('provider-detail-models-empty')['title'], zh.engineProviderNoModels);
      expect(result.views.settingsRow('provider-detail-web-configured')['title'], zh.engineProviderWebConfigured);
      expect(result.views.settingsRow('provider-detail-config-file')['title'], zh.engineProviderConfigFile);
      expect(result.views.settingsRow('provider-detail-delete')['enabled'], isFalse);
      expect(result.views.settings.toString(), isNot(contains('custom-bare')));
    });

    testWidgets('probe pending, passed, failed and retried keeps the original RPC and copy', (tester) async {
      final backend = _ProbeBackend();
      final result = await _pump(tester, backend: backend);
      final action = _actions(tester)['provider-detail-test']!;
      await _tap(tester, result.views, 'provider-detail-test');
      expect(result.views.settingsRow('provider-detail-test')['title'], zh.engineProviderTesting);
      expect(result.views.settingsRow('provider-detail-test')['enabled'], isFalse);
      await Future<void>.sync(() => action(true));
      expect(backend.calls.where((call) => call.$1 == 'discover'), hasLength(1));
      backend.pending.complete(discovered);
      await engine.flush(tester);
      expect(result.views.settingsRow('provider-detail-test')['detail'], zh.engineProviderTestPassed(3));
      expect(result.views.settingsRow('provider-detail-test')['detailColor'], isA<int>());
      expect(backend.calls.lastWhere((call) => call.$1 == 'discover').$2, {
        'provider': 'custom-mygw',
        'baseURL': gateway.baseUrl,
        'api': gateway.api,
      });

      backend.discoverError = DshRemoteException(
        'gateway/internal',
        'could not reach https://gw.example.com/v1/models',
      );
      await _tap(tester, result.views, 'provider-detail-test');
      expect(result.views.settingsRow('provider-detail-test')['detail'], zh.stateProviderUnreachable);
      backend.discoverError = null;
      await _tap(tester, result.views, 'provider-detail-test');
      expect(result.views.settingsRow('provider-detail-test')['detail'], zh.engineProviderTestPassed(3));
    });

    testWidgets('delete confirms, cancels, blocks duplicates while busy and returns after removal', (tester) async {
      final backend = _DeleteBackend();
      final result = await _pump(tester, backend: backend, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-detail-delete');
      expect(find.text('删除「My Gateway」？'), findsOneWidget);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(backend.callNames, isNot(contains('remove')));

      backend.gate = Completer<void>();
      addTearDown(() {
        if (!backend.gate!.isCompleted) backend.gate!.complete();
      });
      final action = _actions(tester)['provider-detail-delete']!;
      await _tap(tester, result.views, 'provider-detail-delete');
      await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
      await _settle(tester);
      expect(result.views.settingsRow('provider-detail-delete')['enabled'], isFalse);
      await Future<void>.sync(() => action(true));
      expect(backend.calls.where((call) => call.$1 == 'remove'), hasLength(1));
      backend.gate!.complete();
      await engine.flush(tester);
      expect(find.text('open-page'), findsOneWidget);
      expect(backend.callNames.where((call) => call != 'read'), ['remove', 'clearKey']);
    });

    testWidgets('edit and model rows open their native settings pages and return without writes', (tester) async {
      final result = await _pump(tester);
      await _tap(tester, result.views, 'provider-detail-edit');
      expect(find.byType(ProviderFormPage), findsOneWidget);
      expect(find.byType(NativeProviderFormPage), findsOneWidget);
      expect(tester.widget<ProviderFormPage>(find.byType(ProviderFormPage)).existing?.id, 'custom-mygw');
      await result.views.settingsBack();
      await _settle(tester);
      await _tap(tester, result.views, 'provider-detail-model-0');
      expect(find.byType(ProviderModelPage), findsOneWidget);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      expect(tester.widget<ProviderModelPage>(find.byType(ProviderModelPage)).model.id, 'qwen3-coder');
      expect(result.views.settings!['title'], 'Qwen3 Coder');
      await result.views.settingsBack();
      await _settle(tester);
      expect(result.backend!.callNames.where((call) => call != 'read'), isEmpty);
    });

    testWidgets('a native model row saves through native settings and refreshes its summary', (tester) async {
      final backend = sampleBackend();
      final result = await _pump(tester, backend: backend);
      await _tap(tester, result.views, 'provider-detail-model-2');
      expect(find.byType(ProviderModelPage), findsOneWidget);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      await _tap(tester, result.views, 'provider-model-thinking');
      await _tap(tester, result.views, 'provider-model-save');
      await engine.flush(tester);
      expect(find.byType(ProviderModelPage), findsNothing);
      final update = backend.calls.lastWhere((call) => call.$1 == 'update').$2;
      expect(update.keys.toSet(), {'id', 'models', 'expectedRevision'});
      expect(update['expectedRevision'], 3);
      expect((update['models']! as List).last, {
        'reasoningEfforts': {'off': null, 'low': 'low', 'medium': 'medium', 'high': 'high'},
        'id': 'kimi-k2-0905',
      });
      expect(result.views.settingsRow('provider-detail-model-2')['detail'], contains('思考'));
    });

    testWidgets('a delete failure stays in place with the original snackbar and re-enables retry', (tester) async {
      final backend = _DeleteBackend()..removeError = DshRemoteException('gateway/internal', 'could not reach gateway');
      final result = await _pump(tester, backend: backend, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-detail-delete');
      await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
      await _settle(tester);
      expect(find.byType(NativeProviderDetailPage), findsOneWidget);
      expect(result.views.settingsRow('provider-detail-delete')['enabled'], isTrue);
      expect(find.text(zh.engineProviderDeleteFailed(zh.stateProviderUnreachable)), findsOneWidget);
    });

    testWidgets('read-only and non-writable snapshots disable every mutation', (tester) async {
      final snapshot = ProvidersSnapshot(
        supported: true,
        providers: [CustomProvider.fromProfile(gateway)],
        credentials: const {'CUSTOM_MYGW_API_KEY': CredentialStatus(configured: true, writable: true)},
      );
      final readOnly = await _pump(
        tester,
        extra: [
          customProvidersProvider.overrideWith((ref) async => snapshot),
          providerListViewProvider.overrideWithValue(
            ReadListView(value: CachedProviders(snapshot), readOnly: true, status: ReadListStatus.offline),
          ),
        ],
      );
      for (final id in [
        'provider-detail-edit',
        'provider-detail-api-key',
        'provider-detail-test',
        'provider-detail-model-0',
        'provider-detail-delete',
      ]) {
        expect(readOnly.views.settingsRow(id)['enabled'], isFalse, reason: id);
      }
      final old = _actions(tester);
      expect(old['provider-detail-edit'], isNull);
      expect(old['provider-detail-test'], isNull);
      expect(old['provider-detail-delete'], isNull);
      expect(find.byType(ProviderFormPage), findsNothing);

      final nonWritable = await _pump(tester, backend: sampleBackend()..writable = false);
      expect(nonWritable.views.settingsRow('provider-detail-edit')['enabled'], isFalse);
      expect(nonWritable.views.settingsRow('provider-detail-delete')['enabled'], isFalse);
      expect(nonWritable.views.settingsRow('provider-detail-test')['enabled'], isFalse);
    });

    testWidgets('old snapshot, host round trip and connection callbacks cannot open children or probe', (tester) async {
      final result = await _pump(tester);
      final old = _actions(tester);
      _container(tester).invalidate(customProvidersProvider);
      await engine.flush(tester);
      await Future<void>.sync(() => old['provider-detail-edit']!(true));
      await Future<void>.sync(() => old['provider-detail-model-0']!(true));
      await Future<void>.sync(() => old['provider-detail-test']!(true));
      await _settle(tester);
      expect(find.byType(ProviderFormPage), findsNothing);
      expect(find.byType(ProviderModelPage), findsNothing);
      expect(result.backend!.callNames, isNot(contains('discover')));

      final beforeHost = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await engine.flush(tester);
      result.host.switchTo(HostRef.local);
      await engine.flush(tester);
      await Future<void>.sync(() => beforeHost['provider-detail-edit']!(true));
      await Future<void>.sync(() => beforeHost['provider-detail-test']!(true));
      await _settle(tester);
      expect(find.byType(ProviderFormPage), findsNothing);
      expect(result.backend!.callNames, isNot(contains('discover')));

      final beforeConnection = _actions(tester);
      final replacement = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(replacement);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      _container(tester).read(_activeConnectionProvider.notifier).state = AsyncData(
        HostConnection(client: client, isLocal: true),
      );
      await engine.flush(tester);
      await Future<void>.sync(() => beforeConnection['provider-detail-edit']!(true));
      await Future<void>.sync(() => beforeConnection['provider-detail-test']!(true));
      await _settle(tester);
      expect(find.byType(ProviderFormPage), findsNothing);
      expect(result.backend!.callNames, isNot(contains('discover')));
    });

    testWidgets('a late probe result cannot populate a replacement snapshot', (tester) async {
      final backend = _ProbeBackend();
      final result = await _pump(tester, backend: backend);
      await _tap(tester, result.views, 'provider-detail-test');
      _container(tester).invalidate(customProvidersProvider);
      await engine.flush(tester);
      backend.pending.complete(discovered);
      await engine.flush(tester);
      expect(result.views.settingsRow('provider-detail-test')['title'], zh.engineProviderTestConnection);
      expect(result.views.settingsRow('provider-detail-test')['detail'], isNull);
    });

    testWidgets('a delete completing after a host change cannot clear keys or refresh the replacement', (tester) async {
      final backend = _DeleteBackend();
      backend.gate = Completer<void>();
      addTearDown(() {
        if (!backend.gate!.isCompleted) backend.gate!.complete();
      });
      final result = await _pump(tester, backend: backend, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-detail-delete');
      await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
      await _settle(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await engine.flush(tester);
      final reads = backend.calls.where((call) => call.$1 == 'read').length;
      backend.gate!.complete();
      await engine.flush(tester);
      expect(backend.callNames, isNot(contains('clearKey')));
      expect(backend.calls.where((call) => call.$1 == 'read').length, reads);
      expect(find.text('open-page'), findsNothing);
    });
  });

  group('subscription detail', () {
    testWidgets('Android renders account, plan state, models and context; other OSes keep Flutter', (tester) async {
      final bridge = FakeSubscriptionBackend(
        statuses: const [
          SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true, account: ' me@example.com '),
        ],
      );
      final backend = FakeProviderBackend(profiles: const [_codexProfile]);
      final android = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        backend: backend,
        subscriptions: bridge,
        catalog: _codexCatalog,
      );
      expect(find.byType(NativeSubscriptionPage), findsOneWidget);
      expect(android.views.settings!['title'], 'ChatGPT');
      expect(android.views.settingsRow('subscription-title')['detail'], zh.commonSignedIn);
      expect(android.views.settingsRow('subscription-account')['detail'], 'me@example.com');
      expect(_group(android.views, 'subscription-models')['title'], '模型 · 2');
      expect(android.views.settingsRow('subscription-model-0')['detail'], 'gpt-5.1-codex · ${zh.commonDefault}');
      expect(android.views.settingsRow('subscription-model-1')['detail'], '200K');
      expect(android.views.settingsRow('subscription-model-0')['enabled'], isTrue);
      expect(android.views.settingsRow('subscription-sign-out')['enabled'], isTrue);
      expect(
        android.views.settings.toString(),
        contains('me@example.com'),
        reason: 'account remains visible display text',
      );
      expect(android.views.settingsRows.map((row) => row['id']), isNot(contains('me@example.com')));

      final linux = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        backend: backend,
        subscriptions: bridge,
        catalog: _codexCatalog,
        os: 'linux',
      );
      expect(find.byType(SubscriptionPage), findsOneWidget);
      expect(find.byType(NativeSubscriptionPage), findsNothing);
      expect(find.text('GPT-5.1 Codex'), findsOneWidget);
      expect(linux.views.settings, isNull);
    });

    testWidgets('signed out and pending sign-out keep distinct status and enabled rules', (tester) async {
      final signedOut = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: FakeSubscriptionBackend(
          statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: false)],
        ),
      );
      expect(signedOut.views.settingsRow('subscription-title')['detail'], zh.engineAccountSignedOut);
      expect(signedOut.views.settingsRow('subscription-sign-out')['enabled'], isFalse);

      final pending = await _pump(
        tester,
        page: const SubscriptionPage(subscription: _official),
        subscriptions: FakeSubscriptionBackend(
          statuses: const [
            SubscriptionStatus(
              subscription: _official,
              signedIn: false,
              signOutPending: true,
              reconnectAvailable: true,
            ),
          ],
        ),
      );
      expect(
        pending.views.settingsRow('subscription-sign-out-pending')['title'],
        zh.engineSubscriptionSignOutFailed(zh.commonRetry),
      );
      expect(pending.views.settingsRow('subscription-sign-out')['enabled'], isTrue);
      expect(pending.views.settingsRows.any((row) => row['id'] == 'subscription-sign-in'), isFalse);
    });

    testWidgets('a disabled official plan opens the original login sheet with its poll owner', (tester) async {
      final bridge = FakeSubscriptionBackend(
        statuses: const [SubscriptionStatus(subscription: _official, signedIn: true, planEnabled: false)],
        steps: const [LoginStep(phase: LoginPhase.open, url: 'https://auth.example.com/oauth/authorize')],
      );
      final browser = FakeBrowser();
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: _official),
        subscriptions: bridge,
        extra: [accountBrowserProvider.overrideWithValue(browser)],
      );
      expect(result.views.settingsRow('subscription-plan-disabled')['title'], zh.engineSubscriptionPlanNotEnabled);
      await _tap(tester, result.views, 'subscription-sign-in');
      expect(find.byType(SubscriptionLoginSheet), findsOneWidget);
      expect(tester.widget<SubscriptionLoginSheet>(find.byType(SubscriptionLoginSheet)).subscription, _official);
      expect(bridge.calls.where((call) => call.startsWith('begin:')), ['begin:openai-siwc']);
      final polls = bridge.polls;
      await tester.pump(const Duration(seconds: 1));
      expect(bridge.polls, greaterThan(polls));
      await tester.tap(find.byTooltip(zh.commonClose));
      await _settle(tester);
      expect(bridge.calls, contains('cancel:att-1'));
    });

    testWidgets('catalog loading, empty, error retry and offline are not conflated', (tester) async {
      final pending = Completer<ModelCatalog?>();
      final loading = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: FakeSubscriptionBackend(
          statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
        ),
        readCatalog: () => pending.future,
      );
      expect(loading.views.settingsRow('subscription-models-loading')['title'], zh.stateLoading);
      pending.complete(_emptyCatalog);
      await engine.flush(tester);
      expect(loading.views.settingsRow('subscription-models-empty')['title'], zh.engineSubscriptionNoModels);

      var reads = 0;
      final failed = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: FakeSubscriptionBackend(
          statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
        ),
        readCatalog: () async {
          reads++;
          if (reads == 1) throw StateError('catalog unavailable');
          return _codexCatalog;
        },
      );
      expect(failed.views.settingsRow('subscription-models-error')['title'], zh.engineSubscriptionModelsFailed);
      expect(failed.views.settingsRows.any((row) => row['id'] == 'subscription-models-empty'), isFalse);
      await _tap(tester, failed.views, 'subscription-models-retry');
      expect(reads, 2);
      expect(failed.views.settingsRow('subscription-model-0')['title'], 'GPT-5.1 Codex');

      final providerFailure = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: FakeSubscriptionBackend(
          statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
        ),
        catalog: const ModelCatalog(
          defaultSelection: null,
          routableProviders: [],
          groups: [],
          failures: [(provider: 'openai-codex', name: 'ChatGPT', message: 'token expired')],
        ),
      );
      expect(
        providerFailure.views.settingsRow('subscription-models-error')['title'],
        zh.engineSubscriptionModelsFailed,
      );
      expect(providerFailure.views.settingsRow('subscription-models-error')['detail'], '');
      expect(providerFailure.views.settings.toString(), isNot(contains('token expired')));

      final offline = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        connected: false,
        readCatalog: () async => null,
      );
      expect(offline.views.settingsRow('subscription-offline')['title'], zh.commonEngineUnreachable);
    });

    testWidgets('a failed refresh retains models and offers the original retry', (tester) async {
      var reads = 0;
      final officialCatalog = ModelCatalog(
        defaultSelection: null,
        routableProviders: ['openai-siwc'],
        groups: [ProviderGroup('openai-siwc', 'OpenAI', _codexModels)],
        failures: [],
      );
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: _official),
        subscriptions: FakeSubscriptionBackend(
          statuses: const [SubscriptionStatus(subscription: _official, signedIn: true, planEnabled: true)],
        ),
        readCatalog: () async {
          reads++;
          if (reads > 1) throw StateError('unavailable');
          return officialCatalog;
        },
      );
      _container(tester).invalidate(modelCatalogProvider);
      await engine.flush(tester);
      expect(_group(result.views, 'subscription-models')['title'], '模型 · 2 · ${zh.readListFailed}');
      expect(result.views.settingsRow('subscription-model-0')['title'], 'GPT-5.1 Codex');
      expect(
        result.views.settingsRow('subscription-models-error-retained')['title'],
        zh.engineSubscriptionModelsFailed,
      );
      expect(result.views.settingsRow('subscription-models-retry-retained')['title'], zh.commonRetry);
    });

    testWidgets('a model row opens ModelContextPage and its save refreshes the native detail', (tester) async {
      final backend = FakeProviderBackend(profiles: const [_codexProfile]);
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        backend: backend,
        subscriptions: FakeSubscriptionBackend(
          statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
        ),
        catalog: _codexCatalog,
      );
      await _tap(tester, result.views, 'subscription-model-0');
      expect(find.byType(ModelContextPage), findsOneWidget);
      final page = tester.widget<ModelContextPage>(find.byType(ModelContextPage));
      expect(page.route, 'openai-codex');
      expect(page.modelId, 'gpt-5.1-codex');
      await _tap(tester, result.views, 'model-context-window');
      await tester.enterText(find.byType(TextField), '1.5M');
      await tester.pump();
      await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
      await engine.flush(tester);
      await _tap(tester, result.views, 'model-context-save');
      await engine.flush(tester);
      expect(find.byType(ModelContextPage), findsNothing);
      final call = backend.calls.lastWhere((call) => call.$1 == 'setModelOverride');
      expect(call.$2['route'], 'openai-codex');
      expect(call.$2['modelId'], 'gpt-5.1-codex');
      expect(call.$2['override'], {'contextWindow': 1500000});
      expect(result.views.settingsRow('subscription-model-0')['detail'], 'gpt-5.1-codex · 1500K');
    });

    testWidgets('sign-out cancels or confirms once, disabling duplicates while busy', (tester) async {
      final bridge = _PendingSignOutBridge();
      addTearDown(() {
        if (!bridge.gate.isCompleted) bridge.gate.complete();
      });
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: bridge,
        catalog: _codexCatalog,
        pushRoute: true,
      );
      await _openPushed(tester);
      await _tap(tester, result.views, 'subscription-sign-out');
      expect(find.text('退出 ChatGPT？'), findsOneWidget);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(bridge.calls.where((call) => call.startsWith('signOut:')), isEmpty);

      final action = _actions(tester)['subscription-sign-out']!;
      await _tap(tester, result.views, 'subscription-sign-out');
      await tester.tap(find.widgetWithText(FilledButton, zh.commonSignOut));
      await _settle(tester);
      expect(result.views.settingsRow('subscription-sign-out')['enabled'], isFalse);
      await Future<void>.sync(() => action(true));
      expect(bridge.calls.where((call) => call.startsWith('signOut:')), hasLength(1));
      bridge.gate.complete();
      await engine.flush(tester);
      expect(find.text('open-page'), findsOneWidget);
    });

    testWidgets('a confirmation retired by a new subscription snapshot cannot sign out', (tester) async {
      final bridge = FakeSubscriptionBackend(
        statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
      );
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: bridge,
      );
      await _tap(tester, result.views, 'subscription-sign-out');
      bridge.statuses = const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: false)];
      _container(tester).invalidate(subscriptionsProvider);
      await engine.flush(tester);
      await tester.tap(find.widgetWithText(FilledButton, zh.commonSignOut));
      await _settle(tester);
      expect(bridge.calls.where((call) => call.startsWith('signOut:')), isEmpty);
    });

    testWidgets('old subscription, model, host and connection callbacks are rejected', (tester) async {
      final bridge = FakeSubscriptionBackend(
        statuses: const [SubscriptionStatus(subscription: Subscription.chatgpt, signedIn: true)],
      );
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        backend: FakeProviderBackend(profiles: const [_codexProfile]),
        subscriptions: bridge,
        catalog: _codexCatalog,
      );
      final oldSubscription = _actions(tester)['subscription-sign-out']!;
      _container(tester).invalidate(subscriptionsProvider);
      await engine.flush(tester);
      await Future<void>.sync(() => oldSubscription(true));
      expect(find.byType(AlertDialog), findsNothing);

      final oldModel = _actions(tester)['subscription-model-0']!;
      _container(tester).invalidate(modelCatalogProvider);
      await engine.flush(tester);
      await Future<void>.sync(() => oldModel(true));
      expect(find.byType(ModelContextPage), findsNothing);

      final beforeHost = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await engine.flush(tester);
      result.host.switchTo(HostRef.local);
      await engine.flush(tester);
      await Future<void>.sync(() => beforeHost['subscription-sign-out']!(true));
      await Future<void>.sync(() => beforeHost['subscription-model-0']!(true));
      expect(find.byType(AlertDialog), findsNothing);
      expect(find.byType(ModelContextPage), findsNothing);

      final beforeConnection = _actions(tester);
      final replacement = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(replacement);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      _container(tester).read(_activeConnectionProvider.notifier).state = AsyncData(
        HostConnection(client: client, isLocal: true),
      );
      await engine.flush(tester);
      await Future<void>.sync(() => beforeConnection['subscription-sign-out']!(true));
      await Future<void>.sync(() => beforeConnection['subscription-model-0']!(true));
      expect(find.byType(AlertDialog), findsNothing);
      expect(find.byType(ModelContextPage), findsNothing);
    });

    testWidgets('a late sign-out result cannot refresh or pop a replacement host page', (tester) async {
      final bridge = _PendingSignOutBridge();
      addTearDown(() {
        if (!bridge.gate.isCompleted) bridge.gate.complete();
      });
      final result = await _pump(
        tester,
        page: const SubscriptionPage(subscription: Subscription.chatgpt),
        subscriptions: bridge,
        pushRoute: true,
      );
      await _openPushed(tester);
      await _tap(tester, result.views, 'subscription-sign-out');
      await tester.tap(find.widgetWithText(FilledButton, zh.commonSignOut));
      await _settle(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await engine.flush(tester);
      final lists = bridge.calls.where((call) => call == 'list').length;
      bridge.gate.complete();
      await engine.flush(tester);
      expect(bridge.calls.where((call) => call == 'list').length, lists);
      expect(find.byType(NativeSubscriptionPage), findsOneWidget);
      expect(find.text(zh.engineSubscriptionSignOutFailed(zh.commonFailedTryAgain)), findsNothing);
    });
  });

  for (final (name, page) in [
    ('provider', const ProviderDetailPage(providerId: 'custom-mygw')),
    ('subscription', const SubscriptionPage(subscription: Subscription.chatgpt)),
  ]) {
    testWidgets('$name native failure retries in place or cancels to the previous page', (tester) async {
      final retry = await _pump(tester, page: page, failNative: true, pushRoute: true);
      await _openPushed(tester);
      expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
      expect(find.text(zh.commonCancel), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings, isNotNull);

      final cancel = await _pump(tester, page: page, failNative: true, pushRoute: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(find.text('open-page'), findsOneWidget);
      expect(cancel.views.settings, isNull);
    });
  }
}
