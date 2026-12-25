// Android model editing uses the shared native settings page. Dart retains the
// original draft, validation, discard confirmation, save/pop contract and stale
// callback fences. Non-Android keeps the original Flutter form and goldens.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/providers_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/ui/providers/native_provider_model_page.dart';
import 'package:dsh_app/ui/providers/provider_model_page.dart';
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

const _qwen = ProviderModelSpec(
  id: 'qwen3-coder',
  name: 'Qwen3 Coder',
  contextWindow: 262144,
  maxTokens: 65536,
  extra: {
    'reasoningEfforts': {'off': null, 'high': 'high'},
  },
);

const _bare = ProviderModelSpec(
  id: 'kimi-k2-0905',
  input: [],
  extra: {
    'compat': {'chatTemplateKwargs': <String, Object?>{}, 'chatTemplateArgs': <String, Object?>{}},
  },
);

const _always = ProviderModelSpec(
  id: 'deepseek-reasoner',
  extra: {
    'reasoningEfforts': {'high': 'high', 'max': 'max'},
  },
);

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
  const _Opener({required this.model, this.defaults = const ModelDefaults(), this.onSave});

  final ProviderModelSpec model;
  final ModelDefaults defaults;
  final Future<void> Function(ProviderModelSpec model)? onSave;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;
  ProviderModelSpec? result;
  int opens = 0;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          opens++;
          returned = false;
          result = null;
          final value = await Navigator.of(context).push(
            MaterialPageRoute<ProviderModelSpec>(
              builder: (_) => ProviderModelPage(model: widget.model, defaults: widget.defaults, onSave: widget.onSave),
            ),
          );
          if (!mounted) return;
          setState(() {
            returned = true;
            result = value;
          });
        },
        child: const Text('open'),
      ),
    ),
  );
}

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  Widget? page,
  String os = 'android',
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  await tester.pumpWidget(
    goldenApp(
      home: page ?? const ProviderModelPage(model: _qwen),
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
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

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.widgetWithText(TextButton, 'open'));
  await _settle(tester);
}

Map<String, Object?> _group(NativePageViews views, String id) =>
    views.settingsGroups.singleWhere((group) => group['id'] == id);

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering', () {
    testWidgets('Android renders the original title, fields, defaults, switches and level order', (tester) async {
      final result = await _pump(tester);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], 'Qwen3 Coder');
      expect(result.views.settings!['subtitle'], 'qwen3-coder');
      expect(result.views.settingsRow('provider-model-name'), {
        'id': 'provider-model-name',
        'kind': 'draft',
        'title': zh.commonName,
        'value': 'Qwen3 Coder',
        'enabled': true,
        'hint': 'qwen3-coder',
        'maxChars': 64,
      });
      expect(result.views.settingsRow('provider-model-context')['value'], '256K');
      expect(result.views.settingsRow('provider-model-context')['hint'], '默认 1M');
      expect(result.views.settingsRow('provider-model-context-preset-262144')['kind'], 'toggle');
      expect(result.views.settingsRow('provider-model-context-preset-262144')['value'], isTrue);
      expect(result.views.settingsRow('provider-model-context-preset-131072')['value'], isFalse);
      expect(result.views.settingsRow('provider-model-max-output')['value'], '64K');
      expect(result.views.settingsRow('provider-model-max-output')['hint'], '默认 128K');
      expect(result.views.settingsRow('provider-model-max-output-preset-65536')['value'], isTrue);
      expect(result.views.settingsRow('provider-model-images')['value'], isFalse);
      expect(result.views.settingsRow('provider-model-images')['detail'], zh.engineModelInputText);
      expect(result.views.settingsRow('provider-model-thinking')['value'], isTrue);
      expect(_group(result.views, 'provider-model-basic')['title'], zh.engineProviderBasicInfo);
      expect(_group(result.views, 'provider-model-limits')['title'], zh.engineModelTokenLimits);
      expect(_group(result.views, 'provider-model-capabilities')['title'], zh.engineModelCapabilities);
      expect(
        result.views.settingsRows
            .where((row) => row['id'].toString().startsWith('provider-model-level-'))
            .map((row) => row['id']),
        [
          'provider-model-level-low',
          'provider-model-level-medium',
          'provider-model-level-high',
          'provider-model-level-xhigh',
          'provider-model-level-max',
        ],
      );
      for (final (level, selected) in [
        ('low', false),
        ('medium', false),
        ('high', true),
        ('xhigh', false),
        ('max', false),
      ]) {
        expect(result.views.settingsRow('provider-model-level-$level')['value'], selected);
      }
      expect(result.views.settingsRow('provider-model-save')['title'], zh.commonDone);
      expect(result.views.settingsRow('provider-model-cancel')['title'], zh.commonCancel);
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains('qwen3-coder')));
      expect(result.views.settings.toString(), isNot(contains('sk-')));
    });

    testWidgets('an empty entry shows route defaults and folds the level choices away', (tester) async {
      final result = await _pump(
        tester,
        page: const ProviderModelPage(
          model: _bare,
          defaults: ModelDefaults(contextWindow: 131072, maxTokens: 8192, input: ['text', 'image']),
        ),
      );
      expect(result.views.settings!['title'], 'kimi-k2-0905');
      expect(result.views.settings!['subtitle'], isNull);
      expect(result.views.settingsRow('provider-model-name')['value'], '');
      expect(result.views.settingsRow('provider-model-name')['hint'], 'kimi-k2-0905');
      expect(result.views.settingsRow('provider-model-context')['value'], '');
      expect(result.views.settingsRow('provider-model-context')['hint'], '默认 128K');
      expect(result.views.settingsRow('provider-model-max-output')['value'], '');
      expect(result.views.settingsRow('provider-model-max-output')['hint'], '默认 8K');
      expect(result.views.settingsRow('provider-model-context-preset-131072')['value'], isFalse);
      expect(result.views.settingsRow('provider-model-images')['value'], isTrue);
      expect(result.views.settingsRow('provider-model-images')['detail'], zh.engineModelInputTextImage);
      expect(result.views.settingsRow('provider-model-thinking')['value'], isFalse);
      expect(
        result.views.settingsRows.where((row) => row['id'].toString().startsWith('provider-model-level-')),
        isEmpty,
      );
    });

    testWidgets('non-Android keeps the complete Flutter form', (tester) async {
      final result = await _pump(tester, os: 'linux');
      expect(find.byType(ProviderModelPage), findsOneWidget);
      expect(find.byType(NativeProviderModelPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byType(TextField), findsNWidgets(3));
      expect(find.text('Qwen3 Coder'), findsWidgets);
      expect(find.text(zh.commonDone), findsOneWidget);
      expect(find.text('256K'), findsWidgets);
    });
  });

  group('draft editing and validation', () {
    testWidgets('name and capacities parse K/M, preserve exact edits and map field errors', (tester) async {
      final opener = _Opener(model: _qwen);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _edit(tester, result.views, 'provider-model-name', '  Qwen Coder  ');
      await _edit(tester, result.views, 'provider-model-context', '12k3');
      await _edit(tester, result.views, 'provider-model-max-output', '12k3');
      await _tap(tester, result.views, 'provider-model-save');
      expect(result.views.settingsRow('provider-model-context')['detail'], zh.stateProviderTokenCountInvalid);
      expect(result.views.settingsRow('provider-model-context')['detailColor'], isA<int>());
      expect(result.views.settingsRow('provider-model-max-output')['detail'], zh.stateProviderTokenCountInvalid);
      await _edit(tester, result.views, 'provider-model-context', '1.5M');
      expect(result.views.settingsRow('provider-model-context')['value'], '1.5M');
      expect(result.views.settingsRow('provider-model-context')['detail'], isNull);
      await _tap(tester, result.views, 'provider-model-save');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRow('provider-model-max-output')['detail'], zh.stateProviderTokenCountInvalid);
      await _edit(tester, result.views, 'provider-model-context', '12k3');
      await _edit(tester, result.views, 'provider-model-max-output', '16000');
      await _tap(tester, result.views, 'provider-model-save');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRow('provider-model-context')['detail'], zh.stateProviderTokenCountInvalid);
      expect(result.views.settingsRow('provider-model-context')['detailColor'], isA<int>());
      expect(result.views.settingsRow('provider-model-max-output')['detail'], isNull);
      await _edit(tester, result.views, 'provider-model-context', '1.5M');
      expect(result.views.settingsRow('provider-model-context')['detail'], isNull);
      await _tap(tester, result.views, 'provider-model-save');
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.returned, isTrue);
      expect(state.result!.name, 'Qwen Coder');
      expect(state.result!.contextWindow, 1500000);
      expect(state.result!.maxTokens, 16000);
      expect(state.result!.input, isNull);
      expect(state.result!.extra, _qwen.extra);
    });

    testWidgets('quick picks use the original selected-again-clears rule', (tester) async {
      final opener = _Opener(model: _qwen);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-model-context-preset-262144', false);
      expect(result.views.settingsRow('provider-model-context')['value'], '');
      expect(result.views.settingsRow('provider-model-context-preset-262144')['value'], isFalse);
      await _tap(tester, result.views, 'provider-model-save');
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.contextWindow, isNull);
      expect(state.result!.maxTokens, 65536);
    });

    testWidgets('image editing keeps the original input unless its effective value changes', (tester) async {
      const model = ProviderModelSpec(
        id: 'route-default',
        input: [],
        extra: {
          'compat': {'keep': true},
        },
      );
      final opener = _Opener(
        model: model,
        defaults: const ModelDefaults(input: ['text', 'image']),
      );
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      expect(result.views.settingsRow('provider-model-images')['value'], isTrue);
      await _tap(tester, result.views, 'provider-model-images', false);
      await _tap(tester, result.views, 'provider-model-save');
      var state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.input, ['text']);
      expect(state.result!.extra, model.extra);

      await tester.tap(find.text('open'));
      await _settle(tester);
      await _tap(tester, result.views, 'provider-model-images', false);
      await _tap(tester, result.views, 'provider-model-images', true);
      await _tap(tester, result.views, 'provider-model-save');
      state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.toJson(), model.toJson(), reason: 'a round trip keeps the stored empty input list');
    });
  });

  group('thinking levels', () {
    testWidgets('thinking on starts with low/medium/high, requires one and preserves extras', (tester) async {
      final opener = _Opener(model: _bare);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-model-thinking', true);
      for (final level in ['low', 'medium', 'high']) {
        expect(result.views.settingsRow('provider-model-level-$level')['value'], isTrue);
      }
      for (final level in ['low', 'medium', 'high']) {
        await _tap(tester, result.views, 'provider-model-level-$level', false);
      }
      await _tap(tester, result.views, 'provider-model-save');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRow('provider-model-effort-error')['detail'], zh.engineModelNeedLevel);
      await _tap(tester, result.views, 'provider-model-level-xhigh', true);
      expect(result.views.settingsRows.any((row) => row['id'] == 'provider-model-effort-error'), isFalse);
      await _tap(tester, result.views, 'provider-model-save');
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.toJson(), {
        'compat': {'chatTemplateKwargs': <String, Object?>{}, 'chatTemplateArgs': <String, Object?>{}},
        'reasoningEfforts': {'off': null, 'xhigh': 'xhigh'},
        'id': 'kimi-k2-0905',
        'input': <String>[],
      });
    });

    testWidgets('a model declared without off keeps always-thinking semantics', (tester) async {
      final opener = _Opener(model: _always);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      expect(result.views.settingsRow('provider-model-level-high')['value'], isTrue);
      expect(result.views.settingsRow('provider-model-level-max')['value'], isTrue);
      await _tap(tester, result.views, 'provider-model-level-medium', true);
      await _tap(tester, result.views, 'provider-model-save');
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.reasoningEfforts, {'medium': 'medium', 'high': 'high', 'max': 'max'});
    });

    testWidgets('thinking off retains levels for restore and writes no efforts when saved off', (tester) async {
      final opener = _Opener(model: _qwen);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-model-thinking', false);
      expect(
        result.views.settingsRows.where((row) => row['id'].toString().startsWith('provider-model-level-')),
        isEmpty,
      );
      await _tap(tester, result.views, 'provider-model-thinking', true);
      expect(result.views.settingsRow('provider-model-level-high')['value'], isTrue);
      expect(result.views.settingsRow('provider-model-level-low')['value'], isFalse);
      await _tap(tester, result.views, 'provider-model-thinking', false);
      await _tap(tester, result.views, 'provider-model-save');
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.toJson().containsKey('reasoningEfforts'), isFalse);
      expect(state.result!.thinks, isFalse);
    });

    testWidgets('unchanged declared sets keep configured effort values and skip withReasoningEfforts', (tester) async {
      const model = ProviderModelSpec(
        id: 'configured',
        extra: {
          'reasoningEfforts': {'off': 'none', 'high': 'high', 'max': 'xhigh'},
          'compat': {'supportsDeveloperRole': false},
        },
      );
      final opener = _Opener(model: model);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-model-level-max', false);
      await _tap(tester, result.views, 'provider-model-level-max', true);
      await _tap(tester, result.views, 'provider-model-save');
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.result!.toJson(), model.toJson());
      expect(state.result!.reasoningEfforts, model.reasoningEfforts);
    });
  });

  group('save and leave contracts', () {
    testWidgets('the pop entry returns the edited spec; a clean onSave entry does not write', (tester) async {
      final popOpener = _Opener(model: _qwen);
      final popped = await _pump(tester, page: popOpener);
      await _openPushed(tester);
      await _edit(tester, popped.views, 'provider-model-name', 'Qwen Edited');
      await _tap(tester, popped.views, 'provider-model-save');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result!.name, 'Qwen Edited');
      await tester.tap(find.text('open'));
      await _settle(tester);
      await _edit(tester, popped.views, 'provider-model-name', '   ');
      await _tap(tester, popped.views, 'provider-model-save');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result!.name, isNull);

      var calls = 0;
      ProviderModelSpec? saved;
      final saveOpener = _Opener(
        model: _qwen,
        onSave: (model) async {
          calls++;
          saved = model;
        },
      );
      final savedPage = await _pump(tester, page: saveOpener);
      await _openPushed(tester);
      expect(savedPage.views.settingsRow('provider-model-save')['title'], zh.commonSave);
      await _tap(tester, savedPage.views, 'provider-model-save');
      expect(calls, 0, reason: 'the original clean save only pops');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result!.toJson(), _qwen.toJson());

      await tester.tap(find.text('open'));
      await _settle(tester);
      await _edit(tester, savedPage.views, 'provider-model-name', 'Qwen Saved');
      await _tap(tester, savedPage.views, 'provider-model-save');
      expect(calls, 1);
      expect(saved!.name, 'Qwen Saved');
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result!.toJson(), saved!.toJson());
    });

    testWidgets('save failure keeps the draft, blocks duplicates while busy and restores editing', (tester) async {
      final gate = Completer<void>();
      var calls = 0;
      var waiting = true;
      Object? failure = StateError('raw-secret');
      final opener = _Opener(
        model: _qwen,
        onSave: (model) async {
          calls++;
          if (waiting) await gate.future;
          if (failure != null) throw failure!;
        },
      );
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _edit(tester, result.views, 'provider-model-name', 'Qwen Pending');
      final oldName = _actions(tester)['provider-model-name']!;
      final oldSave = _actions(tester)['provider-model-save']!;
      await _tap(tester, result.views, 'provider-model-save');
      {
        expect(calls, 1);
        expect(result.views.settingsRow('provider-model-save')['title'], zh.engineProviderSaving);
        expect(result.views.settingsRow('provider-model-save')['enabled'], isFalse);
        expect(result.views.settingsRow('provider-model-name')['enabled'], isFalse);
        expect(result.views.settingsRow('provider-model-thinking')['enabled'], isFalse);
        expect(result.views.settingsRow('provider-model-context-preset-262144')['enabled'], isFalse);
        expect(_actions(tester), isNot(contains('provider-model-name')));
        await Future<void>.sync(() => oldName('busy edit'));
        await _settle(tester);
        expect(result.views.settingsRow('provider-model-name')['value'], 'Qwen Pending');
        await Future<void>.sync(() => oldSave(true));
        expect(calls, 1);
      }
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('provider-model-error')['detail'], contains('没能保存：'));
      expect(result.views.settingsRow('provider-model-error')['detailColor'], isA<int>());
      expect(result.views.settingsRow('provider-model-save')['enabled'], isTrue);
      expect(result.views.settingsRow('provider-model-name')['enabled'], isTrue);
      expect(result.views.settingsRow('provider-model-name')['value'], 'Qwen Pending');
      waiting = false;
      failure = null;
      await _edit(tester, result.views, 'provider-model-name', 'Qwen Retried');
      await _tap(tester, result.views, 'provider-model-save');
      expect(calls, 2);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result!.name, 'Qwen Retried');
    });

    testWidgets('cancel and native back retain the original unsaved-discard confirmation', (tester) async {
      final opener = _Opener(model: _qwen);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-model-images', true);
      await _tap(tester, result.views, 'provider-model-cancel');
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.text(zh.botsKeepEditing));
      await _settle(tester);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.text(zh.botsDiscard));
      await _settle(tester);
      final state = tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false));
      expect(state.returned, isTrue);
      expect(state.result, isNull);
    });
  });

  group('stale ownership and native failure', () {
    testWidgets('host A-B-A and old connection callbacks cannot edit or save the replacement', (tester) async {
      var calls = 0;
      final result = await _pump(
        tester,
        page: ProviderModelPage(
          model: _qwen,
          onSave: (_) async {
            calls++;
          },
        ),
      );
      final oldHost = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await Future<void>.sync(() => oldHost['provider-model-name']!('old host'));
      await Future<void>.sync(() => oldHost['provider-model-save']!(true));
      await _settle(tester);
      expect(calls, 0);
      expect(result.views.settingsRow('provider-model-name')['value'], 'Qwen3 Coder');

      final oldConnection = _actions(tester);
      final carrier = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(
        HostConnection(client: client, isLocal: true),
      );
      await _settle(tester);
      _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
      await _settle(tester);
      await Future<void>.sync(() => oldConnection['provider-model-name']!('old connection'));
      await Future<void>.sync(() => oldConnection['provider-model-save']!(true));
      await _settle(tester);
      expect(calls, 0);
      expect(result.views.settingsRow('provider-model-name')['value'], 'Qwen3 Coder');
    });

    testWidgets('a late save after a host round trip neither pops nor reports an old error', (tester) async {
      final gate = Completer<void>();
      var calls = 0;
      final opener = _Opener(
        model: _qwen,
        onSave: (_) async {
          calls++;
          await gate.future;
          throw StateError('late-secret');
        },
      );
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _edit(tester, result.views, 'provider-model-name', 'Qwen Pending');
      await _tap(tester, result.views, 'provider-model-save');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(calls, 1);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRows.any((row) => row['id'] == 'provider-model-error'), isFalse);
      expect(result.views.settingsRow('provider-model-save')['enabled'], isTrue);
    });

    testWidgets('a replacement model snapshot retires old input and save closures', (tester) async {
      final model = ValueNotifier<ProviderModelSpec>(_qwen);
      addTearDown(model.dispose);
      var calls = 0;
      final result = await _pump(
        tester,
        page: ValueListenableBuilder<ProviderModelSpec>(
          valueListenable: model,
          builder: (_, value, _) => ProviderModelPage(
            model: value,
            onSave: (_) async {
              calls++;
            },
          ),
        ),
      );
      final old = _actions(tester);
      model.value = _bare;
      await _settle(tester);
      await Future<void>.sync(() => old['provider-model-name']!('stale'));
      await Future<void>.sync(() => old['provider-model-save']!(true));
      await _settle(tester);
      expect(calls, 0);
      expect(result.views.settings!['title'], 'kimi-k2-0905');
      expect(result.views.settingsRow('provider-model-name')['value'], '');
      expect(result.views.settingsRow('provider-model-thinking')['value'], isFalse);
      await _edit(tester, result.views, 'provider-model-name', 'Current');
      expect(result.views.settingsRow('provider-model-name')['value'], 'Current');
    });

    testWidgets('replacement defaults retire the old snapshot and update both placeholders', (tester) async {
      final defaults = ValueNotifier<ModelDefaults>(const ModelDefaults());
      addTearDown(defaults.dispose);
      var calls = 0;
      final result = await _pump(
        tester,
        page: ValueListenableBuilder<ModelDefaults>(
          valueListenable: defaults,
          builder: (_, value, _) => ProviderModelPage(
            model: _qwen,
            defaults: value,
            onSave: (_) async {
              calls++;
            },
          ),
        ),
      );
      final old = _actions(tester);
      defaults.value = const ModelDefaults(contextWindow: 131072, maxTokens: 8192);
      await _settle(tester);
      await Future<void>.sync(() => old['provider-model-name']!('stale'));
      await Future<void>.sync(() => old['provider-model-save']!(true));
      await _settle(tester);
      expect(calls, 0);
      expect(result.views.settingsRow('provider-model-context')['hint'], '默认 128K');
      expect(result.views.settingsRow('provider-model-max-output')['hint'], '默认 8K');
    });

    testWidgets('retiring a covered model leaves an unrelated page on top', (tester) async {
      final result = await _pump(tester, page: const _Opener(model: _qwen));
      await _openPushed(tester);
      final navigator = Navigator.of(tester.element(find.byType(NativeProviderModelPage)));
      final cover = navigator.push<void>(MaterialPageRoute(builder: (_) => const Scaffold(body: Text('cover'))));
      await _settle(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      expect(find.text('cover'), findsOneWidget);
      navigator.pop();
      await _settle(tester);
      await cover;
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
    });

    testWidgets('a host change closes an old discard dialog and cannot pop the current page', (tester) async {
      final opener = _Opener(model: _qwen);
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _tap(tester, result.views, 'provider-model-images', true);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsNothing);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
    });

    testWidgets('unmount ignores a late save and cannot pop a newly opened model page', (tester) async {
      final gate = Completer<void>();
      var calls = 0;
      final opener = _Opener(
        model: _qwen,
        onSave: (_) async {
          calls++;
          await gate.future;
        },
      );
      final result = await _pump(tester, page: opener);
      await _openPushed(tester);
      await _edit(tester, result.views, 'provider-model-name', 'First');
      await _tap(tester, result.views, 'provider-model-save');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeProviderModelPage), findsNothing);
      await tester.tap(find.text('open'));
      await _settle(tester);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      gate.complete();
      await _settle(tester);
      expect(calls, 1);
      expect(find.byType(NativeProviderModelPage), findsOneWidget);
      expect(result.views.settingsRow('provider-model-name')['value'], 'Qwen3 Coder');
    });

    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final opener = _Opener(model: _qwen);
      final retry = await _pump(tester, page: opener, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], 'Qwen3 Coder');

      final cancel = await _pump(tester, page: opener, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });
  });
}
