// Android custom-provider form regression. Dart keeps every field, masked
// Flutter dialog, header/model draft, validation, discard guard and write. The
// native model carries only stable row ids and non-secret display summaries.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/providers_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/ui/providers/native_provider_form_page.dart';
import 'package:dsh_app/ui/providers/native_provider_model_page.dart';
import 'package:dsh_app/ui/providers/provider_form_page.dart';
import 'package:dsh_app/ui/providers/provider_model_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'support.dart';

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Opener extends StatefulWidget {
  const _Opener({this.existing});
  final CustomProvider? existing;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;
  Object? result;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          returned = false;
          result = await Navigator.of(context)
              .push<String>(MaterialPageRoute<String>(builder: (_) => ProviderFormPage(existing: widget.existing)));
          if (!mounted) return;
          setState(() => returned = true);
        },
        child: const Text('open'),
      ),
    ),
  );
}

class _DelayedDiscovery extends FakeProviderBackend {
  final pending = Completer<List<DiscoveredModel>>();

  @override
  Future<List<DiscoveredModel>> discover({
    String? provider,
    String? baseUrl,
    ProviderApi? api,
    String? apiKey,
    Map<String, String>? headers,
  }) {
    calls.add((
      'discover',
      {'provider': ?provider, 'baseURL': ?baseUrl, 'api': ?api?.wire, 'apiKey': ?apiKey, 'headers': ?headers},
    ));
    return pending.future;
  }
}

class _PendingCreate extends FakeProviderBackend {
  final pending = Completer<void>();
  int createAttempts = 0;

  @override
  Future<ProviderSettings> create(ProviderProfile profile, {int? expectedRevision}) async {
    createAttempts++;
    await pending.future;
    return super.create(profile, expectedRevision: expectedRevision);
  }
}

final _connectionProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
final _liveConnectionProvider = StateProvider<HostConnection?>((ref) => null);
final _readOnlyProvider = StateProvider<bool>((ref) => false);

typedef _Pumped = ({NativePageViews views, FakeProviderBackend backend, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  FakeProviderBackend? backend,
  CustomProvider? existing,
  String os = 'android',
  bool pushed = false,
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final fake = backend ?? FakeProviderBackend();
  final carrier = engine.FakeSettingsHost();
  final client = DshClient.withCarrier(carrier);
  addTearDown(client.close);
  await tester.runAsync(() => client.mux.ready());
  final connection = HostConnection(client: client, isLocal: fake.isLocal, kind: HostKind.local, label: fake.hostLabel);
  final host = _Host(HostRef.local);
  await tester.pumpWidget(
    goldenApp(
      home: pushed ? _Opener(existing: existing) : ProviderFormPage(existing: existing),
      brightness: Brightness.light,
      overrides: [
        for (final override in providerOverrides(fake))
          if (override.origin != activeConnectionProvider) override,
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionProvider)),
        _connectionProvider.overrideWith((ref) => AsyncData(connection)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => connection),
        readListIdentityProvider.overrideWithValue(null),
        providerListViewProvider.overrideWith((ref) {
          final source = ref.watch(customProvidersProvider);
          return ReadListView(
            authoritative: source.value != null && !source.isLoading && !source.hasError,
            readOnly: ref.watch(_readOnlyProvider) || source.isLoading || source.hasError,
            status: source.isLoading ? ReadListStatus.updating : ReadListStatus.current,
            value: source.value == null ? null : CachedProviders(source.value!),
          );
        }),
        _readOnlyProvider.overrideWith((ref) => false),
        modelCatalogProvider.overrideWith(
          (ref) async => const ModelCatalog(defaultSelection: null, routableProviders: [], groups: [], failures: []),
        ),
        operatingSystemProvider.overrideWithValue(os),
        ...extra,
      ],
    ),
  );
  await engine.flush(tester);
  if (pushed) {
    await tester.tap(find.text('open'));
    await _settle(tester);
  }
  return (views: views, backend: fake, host: host);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _edit(WidgetTester tester, NativePageViews views, String id, String value) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _dialogField(WidgetTester tester, int index, String value) async {
  await tester.enterText(
    find.descendant(of: find.byType(AlertDialog), matching: find.byType(TextField)).at(index),
    value,
  );
}

Future<void> _confirmDialog(WidgetTester tester) async {
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).commonSave));
  await _settle(tester);
}

void main() {
  setUp(() => FlutterSecureStorage.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('Android renders add defaults and every edit field without secrets in row ids or models', (tester) async {
    final add = await _pump(tester);
    expect(find.byType(NativeProviderFormPage), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(add.views.settings!['title'], zh.engineProviderAdd);
    expect(add.views.settingsRow('provider-form-name')['value'], '');
    expect(add.views.settingsRow('provider-form-url')['hint'], 'https://api.example.com/v1');
    expect(add.views.settingsRow('provider-form-api-0')['value'], isTrue);
    expect(add.views.settingsRow('provider-form-api-1')['value'], isFalse);
    expect(add.views.settingsRow('provider-form-api-2')['value'], isFalse);
    expect(add.views.settingsRow('provider-form-key')['detail'], 'sk-…');
    expect(add.views.settingsRow('provider-form-save')['enabled'], isTrue);
    expect(add.views.settings.toString(), isNot(contains('sk-live-secret')));

    final backend = sampleBackend();
    final edit = await _pump(tester, backend: backend, existing: CustomProvider.fromProfile(gateway));
    expect(edit.views.settings!['title'], zh.engineProviderEdit);
    expect(edit.views.settingsRow('provider-form-name')['value'], gateway.displayName);
    expect(edit.views.settingsRow('provider-form-url')['value'], gateway.baseUrl);
    expect(edit.views.settingsRow('provider-form-key')['detail'], '••••••••');
    expect(edit.views.settingsRow('provider-form-model-0')['title'], 'Qwen3 Coder');
    expect(edit.views.settingsRow('provider-form-model-0')['detail'], contains('上下文 256K'));
    expect(edit.views.settings.toString(), isNot(contains('custom-mygw')));
    expect(edit.views.settings.toString(), isNot(contains('sk-gw')));

    final linux = await _pump(
      tester,
      backend: sampleBackend(),
      existing: CustomProvider.fromProfile(gateway),
      os: 'linux',
    );
    expect(find.byType(NativeProviderFormPage), findsNothing);
    expect(linux.views.settings, isNull);
    expect(find.byType(TextField), findsNWidgets(3));
    expect(find.text(zh.commonSave), findsOneWidget);
  });

  testWidgets('name, protocol and URL edits preserve exact input, clear errors and normalize only on save', (
    tester,
  ) async {
    final backend = sampleBackend(isLocal: false);
    final result = await _pump(tester, backend: backend, existing: CustomProvider.fromProfile(gateway), pushed: true);
    expect(result.views.settingsRow('provider-form-save')['enabled'], isTrue);
    await _edit(tester, result.views, 'provider-form-name', '  My Edited Gateway  ');
    expect(result.views.settingsRow('provider-form-name')['value'], '  My Edited Gateway  ');
    await _edit(tester, result.views, 'provider-form-name', 'x' * 40);
    expect((result.views.settingsRow('provider-form-name')['value'] as String).length, 32);
    await _edit(tester, result.views, 'provider-form-name', '  My Edited Gateway  ');
    await _tap(tester, result.views, 'provider-form-api-1');
    expect(result.views.settingsRow('provider-form-url')['hint'], 'https://api.example.com');
    await _edit(tester, result.views, 'provider-form-url', 'not a url');
    await _tap(tester, result.views, 'provider-form-save');
    expect(result.views.settingsRow('provider-form-url')['detail'], zh.stateProviderUrlInvalid);
    expect(result.views.settingsRow('provider-form-url')['detailColor'], isA<int>());
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
    await _edit(tester, result.views, 'provider-form-url', ' https://relay.example.com/v1/messages/ ');
    expect(result.views.settingsRow('provider-form-url')['detail'], isNull);
    await _tap(tester, result.views, 'provider-form-save');
    final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
    expect(state.returned, isTrue);
    expect(state.result, 'custom-mygw');
    expect(backend.callNames.where((call) => call != 'read'), ['update']);
    final update = backend.calls.singleWhere((call) => call.$1 == 'update').$2;
    expect(update['displayName'], 'My Edited Gateway');
    expect(update['api'], 'anthropic-messages');
    expect(update['baseURL'], 'https://relay.example.com');
    expect(update.containsKey('headers'), isFalse);
    expect(update.containsKey('apiKey'), isFalse);
  });

  testWidgets('API Key stays in a masked Flutter dialog with paste, cancel restoration, clear and separate write', (
    tester,
  ) async {
    final backend = sampleBackend(isLocal: false);
    final result = await _pump(tester, backend: backend, existing: CustomProvider.fromProfile(gateway), pushed: true);
    await _tap(tester, result.views, 'provider-form-key');
    final input = tester.widget<TextField>(
      find.descendant(of: find.byType(AlertDialog), matching: find.byType(TextField)),
    );
    expect(input.obscureText, isTrue);
    expect(input.enableSuggestions, isFalse);
    expect(input.enableIMEPersonalizedLearning, isFalse);
    await tester.tap(find.byTooltip(zh.engineFieldShow));
    await tester.pump();
    expect(tester.widget<TextField>(find.byType(TextField)).obscureText, isFalse);
    await _dialogField(tester, 0, '  sk-native-key\n');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-key')['detail'], '••••••••');
    expect(result.views.settings.toString(), isNot(contains('sk-native-key')));

    var reads = 0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.getData') {
        reads++;
        return {'text': '  sk-pasted-key\n'};
      }
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
    await _tap(tester, result.views, 'provider-form-key');
    await tester.tap(find.widgetWithText(TextButton, zh.commonPaste));
    await _settle(tester);
    expect(reads, 1);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'sk-pasted-key');
    await _confirmDialog(tester);
    expect(result.views.settingsRow('provider-form-key')['detail'], '••••');
    expect(result.views.settings.toString(), isNot(contains('sk-pasted-key')));
    await _tap(tester, result.views, 'provider-form-key-clear');
    expect(result.views.settingsRow('provider-form-key')['detail'], '••••••••');
    expect(result.views.settingsRows.any((row) => row['id'] == 'provider-form-key-clear'), isFalse);

    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-final-key');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-save');
    expect(backend.callNames.where((call) => call != 'read'), ['update', 'storeKey']);
    expect(backend.stored[gateway.apiKeyEnv], 'sk-final-key');
    expect(result.views.settings.toString(), isNot(contains('sk-final-key')));
  });

  testWidgets('headers stay masked, reserved rows stay locked, and add/edit/delete preserve request semantics', (
    tester,
  ) async {
    const profile = ProviderProfile(
      route: 'custom-headers',
      displayName: 'Headers',
      api: 'openai-completions',
      baseUrl: 'https://headers.example.com/v1',
      models: [ProviderModelSpec(id: 'm1')],
      headers: {'UsEr-AgEnT': 'legacy-agent', 'x-session': 'old-secret'},
    );
    final backend = FakeProviderBackend(profiles: const [profile], isLocal: false);
    final result = await _pump(tester, backend: backend, existing: CustomProvider.fromProfile(profile), pushed: true);
    await _tap(tester, result.views, 'provider-form-headers');
    expect(result.views.settingsRow('provider-form-header-0')['kind'], 'info');
    expect(result.views.settingsRow('provider-form-header-0')['detail'], contains('••••'));
    expect(result.views.settingsRow('provider-form-header-0')['detail'], contains(zh.engineProviderHeaderLocked));
    expect(result.views.settings.toString(), isNot(contains('old-secret')));
    expect(result.views.settings.toString(), isNot(contains('legacy-agent')));
    await _tap(tester, result.views, 'provider-form-header-1');
    await _dialogField(tester, 0, ' X-Trace ');
    await _dialogField(tester, 1, 'new-secret');
    await _confirmDialog(tester);
    expect(result.views.settings.toString(), isNot(contains('new-secret')));
    await _tap(tester, result.views, 'provider-form-header-add');
    await _dialogField(tester, 0, 'x-second');
    await _dialogField(tester, 1, 'second-value');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-header-remove-1');
    await _tap(tester, result.views, 'provider-form-save');
    final update = backend.calls.singleWhere((call) => call.$1 == 'update').$2;
    expect(update['headers'], {'UsEr-AgEnT': 'legacy-agent', 'x-second': 'second-value'});
    expect(result.views.settings.toString(), isNot(contains('second-value')));
  });

  testWidgets('manual model and native model editing return defaults and capabilities into the parent draft', (
    tester,
  ) async {
    final backend = FakeProviderBackend(isLocal: false);
    final result = await _pump(tester, backend: backend, pushed: true);
    await _edit(tester, result.views, 'provider-form-name', 'Models');
    await _edit(tester, result.views, 'provider-form-url', 'https://models.example.com/v1');
    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-models');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-model-add');
    await _dialogField(tester, 0, 'manual-model');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonAdd));
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-model-0')['title'], 'manual-model');
    await _tap(tester, result.views, 'provider-form-model-0');
    expect(find.byType(ProviderModelPage), findsOneWidget);
    expect(find.byType(NativeProviderModelPage), findsOneWidget);
    expect(result.views.settingsRow('provider-model-context')['hint'], zh.engineModelDefaultSize('1M'));
    await _tap(tester, result.views, 'provider-model-images', true);
    await _tap(tester, result.views, 'provider-model-thinking', true);
    await _tap(tester, result.views, 'provider-model-save');
    expect(result.views.settingsRow('provider-form-model-0')['detail'], contains('识图'));
    expect(result.views.settingsRow('provider-form-model-0')['detail'], contains('思考'));
    await _tap(tester, result.views, 'provider-form-model-add');
    await _dialogField(tester, 0, 'temporary-model');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonAdd));
    await _settle(tester);
    await _tap(tester, result.views, 'provider-form-model-remove-1');
    expect(result.views.settingsRows.any((row) => row['id'] == 'provider-form-model-1'), isFalse);
    await _tap(tester, result.views, 'provider-form-save');
    final create = backend.calls.singleWhere((call) => call.$1 == 'create').$2;
    expect(create['route'], 'custom-models');
    expect((create['models']! as List).single, {
      'id': 'manual-model',
      'input': ['text', 'image'],
      'reasoningEfforts': {'off': null, 'low': 'low', 'medium': 'medium', 'high': 'high'},
    });
    expect(backend.callNames.where((call) => call != 'read'), ['create', 'storeKey']);
  });

  testWidgets('duplicate header names block save on the headers row and remain correctable', (tester) async {
    const profile = ProviderProfile(
      route: 'custom-duplicate-headers',
      displayName: 'Duplicates',
      api: 'openai-completions',
      baseUrl: 'https://duplicate.example.com/v1',
      models: [ProviderModelSpec(id: 'm1')],
      headers: {'X-Trace': 'one'},
    );
    final backend = FakeProviderBackend(profiles: const [profile], isLocal: false);
    final result = await _pump(tester, backend: backend, existing: CustomProvider.fromProfile(profile), pushed: true);
    await _tap(tester, result.views, 'provider-form-headers');
    await _tap(tester, result.views, 'provider-form-header-add');
    await _dialogField(tester, 0, 'x-trace');
    await _dialogField(tester, 1, 'two');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-save');
    expect(result.views.settingsRow('provider-form-headers-error')['title'], zh.engineProviderHeaderDuplicate);
    expect(result.views.settingsRow('provider-form-save')['enabled'], isTrue);
    expect(backend.callNames.where((call) => call != 'read'), isEmpty);
    await _tap(tester, result.views, 'provider-form-header-remove-1');
    await _tap(tester, result.views, 'provider-form-save');
    expect(backend.callNames.where((call) => call != 'read'), ['update']);
  });

  testWidgets('discovery keeps Flutter picker results, endpoint fallback and late-result fences', (tester) async {
    final backend = _DelayedDiscovery();
    final result = await _pump(tester, backend: backend, pushed: true);
    await _edit(tester, result.views, 'provider-form-url', 'https://discover.example.com');
    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-discover');
    await _confirmDialog(tester);
    final oldSave = _actions(tester)['provider-form-save']!;
    await _tap(tester, result.views, 'provider-form-discover');
    expect(result.views.settingsRow('provider-form-discover')['title'], zh.engineProviderFetchingModels);
    await Future<void>.sync(() => oldSave(true));
    expect(backend.callNames.where((call) => call != 'read'), ['discover']);
    backend.pending.complete(discovered);
    await _settle(tester);
    expect(find.byType(ModelPickerSheet), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, zh.engineProviderAddModels(3)));
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-model-0')['title'], 'DeepSeek V4 Pro');
    expect(result.views.settingsRow('provider-form-model-1')['detail'], contains('上下文 256K'));
    expect(result.views.settingsRow('provider-form-discover')['title'], zh.engineProviderFetchModels);
  });

  testWidgets('empty and invalid save errors stay on their fields and discovery maps endpoint errors', (tester) async {
    final backend = FakeProviderBackend(isLocal: false)
      ..discoverError = listingRefused('https://bad.example.com/v1', 401);
    final result = await _pump(tester, backend: backend, pushed: true);
    await _tap(tester, result.views, 'provider-form-save');
    expect(result.views.settingsRow('provider-form-url')['detail'], zh.stateProviderUrlRequired);
    expect(result.views.settingsRow('provider-form-key-error')['title'], zh.stateProviderKeyRequired);
    expect(result.views.settingsRow('provider-form-models')['title'], zh.engineProviderNeedModel);
    await _edit(tester, result.views, 'provider-form-url', 'https://bad.example.com/v1');
    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-bad');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-discover');
    expect(result.views.settingsRow('provider-form-models')['title'], zh.stateProviderKeyRejected);
    expect(result.views.settingsRow('provider-form-models')['tint'], isA<int>());
    expect(backend.callNames.where((call) => call != 'read'), ['discover']);
  });

  testWidgets('discovery fallback records the completed /v1 URL and saving does not strip it twice', (tester) async {
    final backend = FakeProviderBackend(isLocal: false)
      ..discoverFor = (url) => url == 'https://fallback.example.com/v1' ? discovered : listingRefused(url!, 404);
    final result = await _pump(tester, backend: backend, pushed: true);
    await _edit(tester, result.views, 'provider-form-url', 'https://fallback.example.com');
    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-fallback');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-discover');
    expect(result.views.settingsRow('provider-form-url')['value'], 'https://fallback.example.com/v1');
    expect(
      result.views.settingsRow('provider-form-url')['detail'],
      zh.engineProviderCompletedUrl('https://fallback.example.com/v1'),
    );
    await tester.tap(find.widgetWithText(FilledButton, zh.engineProviderAddModels(3)));
    await _settle(tester);
    await _tap(tester, result.views, 'provider-form-save');
    final create = backend.calls.singleWhere((call) => call.$1 == 'create').$2;
    expect(create['baseURL'], 'https://fallback.example.com/v1');
    final listings = backend.calls.where((call) => call.$1 == 'discover').map((call) => call.$2['baseURL']);
    expect(listings, ['https://fallback.example.com', 'https://fallback.example.com/v1']);
  });

  testWidgets('partial create becomes an edit retry, failures restore busy and headers survive', (tester) async {
    final backend = FakeProviderBackend()..storeKeyError = const ProviderFailure('Key write refused');
    final result = await _pump(tester, backend: backend, pushed: true);
    await _edit(tester, result.views, 'provider-form-url', 'https://partial.example.com/v1');
    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-partial');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-headers');
    await _tap(tester, result.views, 'provider-form-header-add');
    await _dialogField(tester, 0, 'x-session');
    await _dialogField(tester, 1, 'partial-value');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-model-add');
    await _dialogField(tester, 0, 'm1');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonAdd));
    await _settle(tester);
    await _tap(tester, result.views, 'provider-form-save');
    expect(
      result.views.settingsRow('provider-form-error')['detail'],
      zh.stateProviderKeySaveFailed('Key write refused'),
    );
    expect(result.views.settingsRow('provider-form-save')['enabled'], isTrue);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
    backend.storeKeyError = null;
    await _tap(tester, result.views, 'provider-form-save');
    expect(backend.callNames.where((call) => call == 'create'), hasLength(1));
    expect(backend.callNames.where((call) => call == 'update'), hasLength(1));
    expect(backend.profiles.single.headers, {'x-session': 'partial-value'});
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
  });

  testWidgets('cancel and native back keep discard confirmation; header-only edits are dirty too', (tester) async {
    final result = await _pump(tester, existing: CustomProvider.fromProfile(gateway), pushed: true);
    await _tap(tester, result.views, 'provider-form-cancel');
    expect(find.text(zh.botsDiscardTitle), findsNothing);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    await tester.tap(find.text('open'));
    await _settle(tester);
    await _tap(tester, result.views, 'provider-form-headers');
    await _tap(tester, result.views, 'provider-form-header-add');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.text(zh.botsKeepEditing));
    await _settle(tester);
    expect(find.byType(NativeProviderFormPage), findsOneWidget);
  });

  testWidgets('read-only, refreshed snapshots and host round trips reject old callbacks', (tester) async {
    final result = await _pump(tester, existing: CustomProvider.fromProfile(gateway));
    final old = _actions(tester);
    _container(tester).invalidate(customProvidersProvider);
    await engine.flush(tester);
    await Future<void>.sync(() => old['provider-form-name']!('stale snapshot'));
    await Future<void>.sync(() => old['provider-form-save']!(true));
    await Future<void>.sync(() => old['provider-form-key']!(true));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(result.views.settingsRow('provider-form-name')['value'], gateway.displayName);
    expect(result.backend.callNames.where((call) => call != 'read'), isEmpty);

    final connection = _container(tester).read(_connectionProvider);
    final oldConnection = _actions(tester);
    _container(tester).read(_connectionProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    _container(tester).read(_connectionProvider.notifier).state = connection;
    await _settle(tester);
    await Future<void>.sync(() => oldConnection['provider-form-name']!('stale connection'));
    await Future<void>.sync(() => oldConnection['provider-form-save']!(true));
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-name')['value'], gateway.displayName);
    expect(result.backend.callNames.where((call) => call != 'read'), isEmpty);

    final beforeHost = _actions(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await Future<void>.sync(() => beforeHost['provider-form-name']!('stale host'));
    await Future<void>.sync(() => beforeHost['provider-form-save']!(true));
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-name')['value'], gateway.displayName);
    expect(result.backend.callNames.where((call) => call != 'read'), isEmpty);

    _container(tester).read(_readOnlyProvider.notifier).state = true;
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-name')['enabled'], isFalse);
    expect(result.views.settingsRow('provider-form-save')['enabled'], isFalse);
    expect(result.views.settingsRow('provider-form-readonly-note')['title'], zh.engineProvidersReadOnly);
  });

  testWidgets('host changes close old key/model overlays without applying their late results', (tester) async {
    final result = await _pump(tester, existing: CustomProvider.fromProfile(gateway));
    final parentChannel = result.views.settingsChannel;
    await _tap(tester, result.views, 'provider-form-key');
    expect(find.byType(AlertDialog), findsOneWidget);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    expect(result.views.settingsChannel, same(parentChannel));
    expect(result.views.settingsRow('provider-form-key')['detail'], 'sk-…');

    await _tap(tester, result.views, 'provider-form-model-0');
    expect(find.byType(ProviderModelPage), findsOneWidget);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.byType(ProviderModelPage), findsNothing);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    expect(result.views.settingsChannel, same(parentChannel));
    expect(result.views.settingsRow('provider-form-model-0')['title'], 'Qwen3 Coder');
    expect(result.backend.callNames.where((call) => call != 'read'), isEmpty);
  });

  testWidgets('host change removes only the owned model child and keeps an unrelated cover', (tester) async {
    final result = await _pump(tester, existing: CustomProvider.fromProfile(gateway));
    await _tap(tester, result.views, 'provider-form-model-0');
    final cover = Navigator.of(tester.element(find.byType(ProviderModelPage))).push(
      MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
    );
    await _settle(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.text('cover'), findsOneWidget);
    expect(find.byType(ProviderModelPage), findsNothing);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    expect(find.text('cover'), findsOneWidget);
    Navigator.of(tester.element(find.text('cover'))).pop();
    await cover;
    await _settle(tester);
    expect(result.views.settingsRow('provider-form-model-0')['title'], 'Qwen3 Coder');
  });

  testWidgets('late create result cannot pop a replacement form after unmount', (tester) async {
    final backend = _PendingCreate();
    final result = await _pump(tester, backend: backend, pushed: true);
    await _edit(tester, result.views, 'provider-form-url', 'https://late.example.com/v1');
    await _tap(tester, result.views, 'provider-form-key');
    await _dialogField(tester, 0, 'sk-late');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'provider-form-model-add');
    await _dialogField(tester, 0, 'late-model');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonAdd));
    await _settle(tester);
    final duplicate = _actions(tester)['provider-form-save']!;
    await _tap(tester, result.views, 'provider-form-save');
    expect(result.views.settingsRow('provider-form-save')['title'], zh.engineProviderSaving);
    await Future<void>.sync(() => duplicate(true));
    expect(backend.createAttempts, 1);
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.byType(NativeProviderFormPage), findsNothing);
    await tester.tap(find.text('open'));
    await _settle(tester);
    backend.pending.complete();
    await _settle(tester);
    expect(find.byType(NativeProviderFormPage), findsOneWidget);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
    expect(result.views.settingsRow('provider-form-name')['value'], '');
  });

  testWidgets('native render failure retries in place or cancels to the opener', (tester) async {
    final retry = await _pump(tester, pushed: true, failNative: true);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.engineProviderAdd);

    final cancel = await _pump(tester, pushed: true, failNative: true);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
  });
}
