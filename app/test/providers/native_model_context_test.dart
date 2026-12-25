// Android context editing uses the shared native settings page. Dart retains the
// original token draft, validation, override write, pop contract, discard guard
// and stale-callback fences. Non-Android keeps the original Flutter form.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/providers_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/subscriptions_state.dart';
import 'package:dsh_app/ui/providers/model_context_page.dart';
import 'package:dsh_app/ui/providers/native_model_context_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'support.dart';

const _modelId = 'gpt-6.1-sol';
const _modelName = 'GPT-6.1 Sol';
const _profile = ProviderProfile(route: 'openai-codex', displayName: 'ChatGPT');

class _Backend extends FakeProviderBackend {
  _Backend({List<ProviderProfile> profiles = const [_profile]}) : super(profiles: profiles);

  Future<void> Function(int attempt)? beforeSet;
  Future<void> Function(int attempt)? beforeClear;
  Object? setError;
  Object? clearError;
  int setAttempts = 0;
  int clearAttempts = 0;

  @override
  Future<ProviderSettings> setModelOverride(
    String route,
    String modelId,
    ModelOverride override, {
    int? expectedRevision,
  }) async {
    setAttempts++;
    final before = beforeSet;
    if (before != null) await before(setAttempts);
    if (setError case final error?) throw error;
    return super.setModelOverride(route, modelId, override, expectedRevision: expectedRevision);
  }

  @override
  Future<ProviderSettings> clearModelOverride(
    String route,
    String modelId, {
    bool last = false,
    int? expectedRevision,
  }) async {
    clearAttempts++;
    final before = beforeClear;
    if (before != null) await before(clearAttempts);
    if (clearError case final error?) throw error;
    return super.clearModelOverride(route, modelId, last: last, expectedRevision: expectedRevision);
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _connectionStateProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
final _liveConnectionProvider = StateProvider<HostConnection?>((ref) => null);

class _Opener extends StatefulWidget {
  const _Opener({this.current, this.route = 'openai-codex', this.modelId = _modelId, this.modelName = _modelName});

  final ModelOverride? current;
  final String route;
  final String modelId;
  final String modelName;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;
  int opens = 0;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          opens++;
          returned = false;
          await Navigator.of(context).push(
            MaterialPageRoute<void>(
              builder: (_) => ModelContextPage(
                subscription: Subscription.chatgpt,
                route: widget.route,
                modelId: widget.modelId,
                modelName: widget.modelName,
                current: widget.current,
              ),
            ),
          );
          if (!mounted) return;
          setState(() => returned = true);
        },
        child: const Text('open'),
      ),
    ),
  );
}

typedef _Pumped = ({NativePageViews views, _Host host, _Backend backend});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  Widget? page,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  _Backend? backend,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final activeBackend = backend ?? _Backend();
  final target =
      page ??
      const ModelContextPage(
        subscription: Subscription.chatgpt,
        route: 'openai-codex',
        modelId: _modelId,
        modelName: _modelName,
      );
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
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        providerBackendProvider.overrideWithValue(activeBackend),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, backend: activeBackend);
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

Future<void> _enter(WidgetTester tester, NativePageViews views, String value) async {
  await _tap(tester, views, 'model-context-window');
  expect(find.byType(TextField), findsOneWidget);
  await tester.enterText(find.byType(TextField), value);
  await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.byType(FilledButton)));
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

  group('native rendering', () {
    testWidgets('Android renders the original title, formatted value, presets and actions', (tester) async {
      final result = await _pump(
        tester,
        page: const ModelContextPage(
          subscription: Subscription.chatgpt,
          route: 'openai-codex',
          modelId: _modelId,
          modelName: _modelName,
          current: ModelOverride(contextWindow: 1000000),
        ),
      );
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], _modelName);
      expect(result.views.settings!['subtitle'], _modelId);
      expect(result.views.settingsRow('model-context-window'), {
        'id': 'model-context-window',
        'title': zh.engineModelContextLength,
        'detail': '1M',
        'kind': 'action',
        'enabled': true,
      });
      expect(_group(result.views, 'model-context-limits')['title'], zh.engineModelTokenLimits);
      expect(_group(result.views, 'model-context-limits')['footer'], zh.engineModelContextOverrideHint);
      expect(
        result.views.settingsRows
            .where((row) => row['id'].toString().startsWith('model-context-preset-'))
            .map((row) => row['id']),
        [
          for (final preset in [32768, 65536, 131072, 200000, 262144, 1000000]) 'model-context-preset-$preset',
        ],
      );
      expect(result.views.settingsRow('model-context-preset-1000000')['value'], isTrue);
      expect(result.views.settingsRow('model-context-save')['title'], zh.commonSave);
      expect(result.views.settingsRow('model-context-cancel')['title'], zh.commonCancel);
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains(_modelId)));
    });

    testWidgets('an empty entry shows the catalog default and no selected preset', (tester) async {
      final result = await _pump(tester);
      expect(result.views.settingsRow('model-context-window')['detail'], zh.commonDefault);
      expect(
        result.views.settingsRows
            .where((row) => row['id'].toString().startsWith('model-context-preset-'))
            .every((row) => row['value'] == false),
        isTrue,
      );
    });

    testWidgets('non-Android keeps the complete Flutter form', (tester) async {
      final result = await _pump(
        tester,
        os: 'linux',
        page: const ModelContextPage(
          subscription: Subscription.chatgpt,
          route: 'openai-codex',
          modelId: _modelId,
          modelName: _modelName,
          current: ModelOverride(contextWindow: 1000000),
        ),
      );
      expect(find.byType(ModelContextPage), findsOneWidget);
      expect(find.byType(NativeModelContextPage), findsNothing);
      expect(find.byType(NativeSettingsPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byType(TextField), findsOneWidget);
      expect(tester.widget<TextField>(find.byType(TextField)).controller?.text, '1M');
      expect(find.text(zh.commonSave), findsOneWidget);
      expect(find.text(_modelName), findsWidgets);
    });
  });

  group('draft editing and validation', () {
    testWidgets('exact input is retained and saves the parsed context before popping', (tester) async {
      final opener = const _Opener(current: ModelOverride(contextWindow: 1000000));
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _enter(tester, result.views, '1500000');
      expect(result.views.settingsRow('model-context-window')['detail'], '1500000');
      await _tap(tester, result.views, 'model-context-save');
      expect(result.backend.setAttempts, 1);
      final call = result.backend.calls.lastWhere((call) => call.$1 == 'setModelOverride');
      expect(call.$2['route'], 'openai-codex');
      expect(call.$2['modelId'], _modelId);
      expect(call.$2['override'], {'contextWindow': 1500000});
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('K and M input parses with the original decimal scale', (tester) async {
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _enter(tester, result.views, '1.5M');
      await _tap(tester, result.views, 'model-context-save');
      final call = result.backend.calls.lastWhere((call) => call.$1 == 'setModelOverride');
      expect(call.$2['override'], {'contextWindow': 1500000});

      await tester.tap(find.text('open'));
      await _settle(tester);
      await _enter(tester, result.views, '256k');
      await _tap(tester, result.views, 'model-context-save');
      final second = result.backend.calls.lastWhere((call) => call.$1 == 'setModelOverride');
      expect(second.$2['override'], {'contextWindow': 256000});
    });

    testWidgets('clearing the last override drops the dictionary entry', (tester) async {
      const current = ModelOverride(contextWindow: 1000000);
      final backend = _Backend(
        profiles: const [
          ProviderProfile(route: 'openai-codex', modelOverrides: {_modelId: current}),
        ],
      );
      final opener = const _Opener(current: current);
      final result = await _pump(tester, page: opener, pushRoute: true, backend: backend);
      await _openPushed(tester);
      final profile = _container(tester).listen(subscriptionProfileProvider(Subscription.chatgpt), (_, _) {});
      addTearDown(profile.close);
      await _container(tester).read(subscriptionProfileProvider(Subscription.chatgpt).future);
      await _settle(tester);
      await _enter(tester, result.views, '');
      await _tap(tester, result.views, 'model-context-save');
      final call = backend.calls.lastWhere((call) => call.$1 == 'clearModelOverride');
      expect(call.$2['route'], 'openai-codex');
      expect(call.$2['modelId'], _modelId);
      expect(call.$2['last'], isTrue);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('saving preserves name, max output, input and unmodeled override fields', (tester) async {
      const current = ModelOverride(
        name: 'Sol',
        maxTokens: 65536,
        input: ['text', 'image'],
        extra: {
          'compat': {'keep': true},
        },
      );
      final opener = const _Opener(current: current);
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _enter(tester, result.views, '1.5M');
      await _tap(tester, result.views, 'model-context-save');
      final call = result.backend.calls.lastWhere((call) => call.$1 == 'setModelOverride');
      expect(call.$2['override'], {
        'name': 'Sol',
        'contextWindow': 1500000,
        'maxTokens': 65536,
        'input': ['text', 'image'],
        'compat': {'keep': true},
      });
    });

    testWidgets('clearing context keeps an override that still has other fields', (tester) async {
      const current = ModelOverride(
        maxTokens: 65536,
        extra: {
          'compat': {'keep': true},
        },
      );
      final opener = const _Opener(current: current);
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _enter(tester, result.views, '');
      await _tap(tester, result.views, 'model-context-save');
      expect(result.backend.clearAttempts, 0);
      final call = result.backend.calls.lastWhere((call) => call.$1 == 'setModelOverride');
      expect(call.$2['override'], {
        'maxTokens': 65536,
        'compat': {'keep': true},
      });
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('invalid input stays on the page with the original error and never reaches the wire', (tester) async {
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _enter(tester, result.views, '..');
      expect(result.views.settingsRow('model-context-error')['detail'], zh.stateProviderTokenCountInvalid);
      expect(result.views.settingsRow('model-context-error')['detailColor'], isA<int>());
      await _tap(tester, result.views, 'model-context-save');
      expect(result.backend.setAttempts, 0);
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      await _enter(tester, result.views, '1.5M');
      expect(result.views.settingsRows.any((row) => row['id'] == 'model-context-error'), isFalse);
      await _tap(tester, result.views, 'model-context-save');
      expect(result.backend.setAttempts, 1);
    });

    testWidgets('the editor retains the original filters and twelve-character limit', (tester) async {
      final result = await _pump(tester);
      await _tap(tester, result.views, 'model-context-window');
      final field = tester.widget<TextField>(find.byType(TextField));
      expect(field.inputFormatters, hasLength(2));
      expect(field.autocorrect, isFalse);
      expect(field.enableSuggestions, isFalse);
      expect(field.textInputAction, TextInputAction.done);
      await tester.enterText(find.byType(TextField), '123456789012345');
      expect(field.controller?.text, '123456789012');
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
    });

    testWidgets('a selected preset clears back to the catalog default when tapped again', (tester) async {
      final result = await _pump(
        tester,
        page: const ModelContextPage(
          subscription: Subscription.chatgpt,
          route: 'openai-codex',
          modelId: _modelId,
          modelName: _modelName,
          current: ModelOverride(contextWindow: 262144),
        ),
      );
      await _tap(tester, result.views, 'model-context-preset-262144', false);
      expect(result.views.settingsRow('model-context-window')['detail'], zh.commonDefault);
      expect(result.views.settingsRow('model-context-preset-262144')['value'], isFalse);
      await _tap(tester, result.views, 'model-context-preset-131072', true);
      expect(result.views.settingsRow('model-context-window')['detail'], '128K');
      expect(result.views.settingsRow('model-context-preset-131072')['value'], isTrue);
    });
  });

  group('save and leave contracts', () {
    testWidgets('save failure keeps the draft, blocks duplicates while busy and allows retry', (tester) async {
      final gate = Completer<void>();
      addTearDown(() {
        if (!gate.isCompleted) gate.complete();
      });
      final backend = _Backend()
        ..beforeSet = (attempt) async {
          if (attempt == 1) await gate.future;
        }
        ..setError = StateError('raw-secret');
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true, backend: backend);
      await _openPushed(tester);
      await _enter(tester, result.views, '1.5M');
      final oldWindow = _actions(tester)['model-context-window']!;
      final oldSave = _actions(tester)['model-context-save']!;
      await _tap(tester, result.views, 'model-context-save');
      expect(backend.setAttempts, 1);
      expect(result.views.settingsRow('model-context-save')['title'], zh.engineProviderSaving);
      expect(result.views.settingsRow('model-context-save')['enabled'], isFalse);
      expect(result.views.settingsRow('model-context-window')['enabled'], isFalse);
      expect(result.views.settingsRow('model-context-preset-131072')['enabled'], isFalse);
      await Future<void>.sync(() => oldWindow(true));
      await Future<void>.sync(() => oldSave(true));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(backend.setAttempts, 1);
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('model-context-save-error')['detail'], contains('没能保存：'));
      expect(result.views.settingsRow('model-context-save-error')['detailColor'], isA<int>());
      expect(result.views.settingsRow('model-context-save')['enabled'], isTrue);
      expect(result.views.settingsRow('model-context-window')['detail'], '1.5M');
      backend.setError = null;
      await _tap(tester, result.views, 'model-context-save');
      expect(backend.setAttempts, 2);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('cancel and native back retain the unsaved-discard confirmation', (tester) async {
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _enter(tester, result.views, '1.5M');
      await _tap(tester, result.views, 'model-context-cancel');
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.text(zh.botsKeepEditing));
      await _settle(tester);
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.text(zh.botsDiscard));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(result.backend.setAttempts, 0);
    });
  });

  group('stale ownership and native failure', () {
    testWidgets('host A-B-A retires old input and save closures', (tester) async {
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await Future<void>.sync(() => old['model-context-window']!(true));
      await Future<void>.sync(() => old['model-context-save']!(true));
      await Future<void>.sync(() => old['model-context-preset-131072']!(true));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(result.backend.setAttempts, 0);
      expect(result.views.settingsRow('model-context-window')['detail'], zh.commonDefault);
      await _enter(tester, result.views, '1.5M');
      await _tap(tester, result.views, 'model-context-save');
      expect(result.backend.setAttempts, 1);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('connection A-B-A retires callbacks even when the same connection returns', (tester) async {
      final result = await _pump(tester);
      final carrier = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      final connection = HostConnection(client: client, isLocal: true);
      _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(connection);
      await _settle(tester);
      final old = _actions(tester);
      _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
      await _settle(tester);
      _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(connection);
      await _settle(tester);
      await Future<void>.sync(() => old['model-context-window']!(true));
      await Future<void>.sync(() => old['model-context-save']!(true));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(result.backend.setAttempts, 0);
      expect(result.views.settingsRow('model-context-window')['detail'], zh.commonDefault);
    });

    testWidgets('a replacement override snapshot retires old input and save closures', (tester) async {
      final current = ValueNotifier<ModelOverride?>(const ModelOverride(contextWindow: 1000000));
      addTearDown(current.dispose);
      final result = await _pump(
        tester,
        page: ValueListenableBuilder<ModelOverride?>(
          valueListenable: current,
          builder: (_, value, _) => ModelContextPage(
            subscription: Subscription.chatgpt,
            route: 'openai-codex',
            modelId: _modelId,
            modelName: _modelName,
            current: value,
          ),
        ),
      );
      final old = _actions(tester);
      current.value = const ModelOverride(contextWindow: 262144);
      await _settle(tester);
      await Future<void>.sync(() => old['model-context-window']!(true));
      await Future<void>.sync(() => old['model-context-save']!(true));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(result.backend.setAttempts, 0);
      expect(result.views.settingsRow('model-context-window')['detail'], '256K');
    });

    testWidgets('a host change closes the old editor and its result cannot update the page', (tester) async {
      final opener = const _Opener(current: ModelOverride(contextWindow: 1000000));
      final result = await _pump(tester, page: opener, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'model-context-window');
      await tester.enterText(find.byType(TextField), '9M');
      final dialog = find.byType(AlertDialog);
      final oldAccept = tester
          .widget<FilledButton>(find.descendant(of: dialog, matching: find.byType(FilledButton)))
          .onPressed!;
      final oldCancel = tester
          .widget<TextButton>(find.descendant(of: dialog, matching: find.byType(TextButton)))
          .onPressed!;
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      oldAccept();
      oldCancel();
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      expect(result.views.settingsRow('model-context-window')['detail'], '1M');
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _tap(tester, result.views, 'model-context-window');
      expect(tester.widget<TextField>(find.byType(TextField)).controller?.text, '1M');
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
    });

    testWidgets('a late save after a host round trip neither pops nor reports an old error', (tester) async {
      final gate = Completer<void>();
      addTearDown(() {
        if (!gate.isCompleted) gate.complete();
      });
      final backend = _Backend()
        ..beforeSet = (_) async {
          await gate.future;
        }
        ..setError = StateError('late-secret');
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true, backend: backend);
      await _openPushed(tester);
      await _enter(tester, result.views, '1.5M');
      await _tap(tester, result.views, 'model-context-save');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(backend.setAttempts, 1);
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRows.any((row) => row['id'] == 'model-context-save-error'), isFalse);
      expect(result.views.settingsRow('model-context-save')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late save and cannot pop a newly opened context page', (tester) async {
      final gate = Completer<void>();
      addTearDown(() {
        if (!gate.isCompleted) gate.complete();
      });
      final backend = _Backend()
        ..beforeSet = (attempt) async {
          if (attempt == 1) await gate.future;
        };
      final opener = const _Opener();
      final result = await _pump(tester, page: opener, pushRoute: true, backend: backend);
      await _openPushed(tester);
      await _enter(tester, result.views, '1.5M');
      await _tap(tester, result.views, 'model-context-save');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeModelContextPage), findsNothing);
      await tester.tap(find.text('open'));
      await _settle(tester);
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      gate.complete();
      await _settle(tester);
      expect(backend.setAttempts, 1);
      expect(find.byType(NativeModelContextPage), findsOneWidget);
      expect(result.views.settingsRow('model-context-window')['detail'], zh.commonDefault);
    });

    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final opener = const _Opener();
      final retry = await _pump(tester, page: opener, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], _modelName);

      final cancel = await _pump(tester, page: opener, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });
  });
}
