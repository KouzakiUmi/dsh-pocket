// Android regex editing uses the shared native settings page. Dart retains the
// draft, change-only writes, diagnostics, discard guard, test route and every
// stale callback fence. Non-Android keeps the complete original Flutter form.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_regex_edit_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_regex_test_page.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_edit_page.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_page.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_test_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

final _source = jsonEncode([
  {
    'scriptName': '去掉思考',
    'findRegex': r'/<think>[\s\S]*?<\/think>/g',
    'replaceString': '',
    'trimStrings': ['<think>', '</think>'],
    'placement': [2],
    'markdownOnly': true,
    'promptOnly': true,
    'minDepth': 1,
    'maxDepth': 4,
    'substituteRegex': 2,
    'runOnEdit': true,
    'disabled': false,
    'x-card': {'keep': true},
  },
  {'scriptName': '状态栏', 'findRegex': r'/<status>(.*?)<\/status>/s', 'replaceString': '', 'disabled': false},
]);

typedef _Patch = ({String id, Map<String, Object?> patch});

/// The preview, counting edits, gating receipts or answering them with [answer].
class _Edits extends PreviewTavern {
  _Edits() : super(tick: Duration.zero);

  final patches = <_Patch>[];
  Future<TavernRegexScript> Function(String id, Map<String, Object?> patch)? answer;
  Completer<void>? gate;

  @override
  Future<TavernRegexScript> updateRegexScript(String regexId, Map<String, Object?> patch) async {
    patches.add((id: regexId, patch: Map<String, Object?>.of(patch)));
    final handler = answer;
    TavernRegexScript? result;
    Object? failure;
    try {
      result = await (handler != null ? handler(regexId, patch) : super.updateRegexScript(regexId, patch));
    } on Object catch (error) {
      failure = error;
    }
    final waiting = gate;
    if (waiting != null) await waiting.future;
    if (failure != null) throw failure;
    return result!;
  }
}

class _Diagnostics extends _Edits {
  _Diagnostics();

  @override
  Future<List<TavernRegexScript>> listRegexScripts() async => [
    for (final script in await super.listRegexScripts())
      TavernRegexScript(
        id: script.id,
        sourceText: script.sourceText,
        raw: script.raw,
        importedAt: script.importedAt,
        diagnostics: const [
          TavernRegexDiagnostic(
            path: r'$.findRegex',
            status: TavernRegexCompatibility.incompatible,
            code: 'invalid-script',
            message: 'bad pattern',
          ),
          TavernRegexDiagnostic(
            path: r'$.replaceString',
            status: TavernRegexCompatibility.deferred,
            code: 'macro',
            message: 'macro',
          ),
        ],
        importReport: script.importReport,
      ),
  ];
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
  const _Opener({required this.page});

  final Widget page;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          returned = false;
          await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => widget.page));
          if (mounted) setState(() => returned = true);
        },
        child: const Text('open-page'),
      ),
    ),
  );
}

typedef _Pumped = ({NativePageViews views, _Host host, _Edits tavern, TavernRegexScript script});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _Edits? using,
  String os = 'android',
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  final tavern = using ?? _Edits();
  await tester.runAsync(() => tavern.importRegexScripts(_source));
  final script = (await tester.runAsync(() => tavern.listRegexScripts()))!.first;
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  await tester.pumpWidget(
    goldenApp(
      home: _Opener(page: TavernRegexEditPage(script: script)),
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        tavernProvider.overrideWith((ref) => tavern),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, tavern: tavern, script: script);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage, skipOffstage: false)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _tapBrief(WidgetTester tester, NativePageViews views, String id) async {
  final channel = views.settingsChannel!;
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  await messenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': id, 'value': true}),
    ),
    (_) {},
  );
  for (var i = 0; i < 8; i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
}

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

Future<void> _editText(WidgetTester tester, NativePageViews views, String id, String text) async {
  await _tap(tester, views, id);
  expect(find.byKey(ValueKey(id)), findsOneWidget);
  await tester.enterText(find.byKey(ValueKey(id)), text);
  await tester.tap(find.byKey(ValueKey('$id-save')));
  await _settle(tester);
}

Future<List<TavernRegexScript>> _scripts(WidgetTester tester, _Edits tavern) async =>
    (await tester.runAsync(() => tavern.listRegexScripts()))!;

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and draft edits', () {
    testWidgets('Android renders every field, four phases, placements and flags with stable ids', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final views = result.views;
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
      expect(views.settings!['title'], zh.tavernRegexEdit);
      expect(views.settingsRow('tavern-regex-edit-name'), {
        'id': 'tavern-regex-edit-name',
        'kind': 'draft',
        'title': zh.tavernRegexFieldName,
        'value': '去掉思考',
        'enabled': true,
      });
      expect(views.settingsRow('tavern-regex-edit-find')['title'], zh.tavernRegexTestFind);
      expect(views.settingsRow('tavern-regex-edit-find')['detail'], r'/<think>[\s\S]*?<\/think>/g');
      expect(views.settingsRow('tavern-regex-edit-replace')['detail'], '');
      expect(views.settingsRow('tavern-regex-edit-trim')['detail'], '<think>');
      expect(views.settingsRow('tavern-regex-edit-min-depth')['value'], '1');
      expect(views.settingsRow('tavern-regex-edit-max-depth')['value'], '4');
      expect(views.settingsRow('tavern-regex-edit-placement-user')['value'], isFalse);
      expect(views.settingsRow('tavern-regex-edit-placement-ai')['value'], isTrue);
      expect(views.settingsRow('tavern-regex-edit-placement-slash')['value'], isFalse);
      expect(views.settingsRow('tavern-regex-edit-placement-world')['value'], isFalse);
      expect(views.settingsRow('tavern-regex-edit-placement-reasoning')['value'], isFalse);
      for (final phase in ['write', 'display', 'prompt', 'both']) {
        expect(views.settingsRow('tavern-regex-edit-phase-$phase')['kind'], 'radio');
        expect(views.settingsRow('tavern-regex-edit-phase-$phase')['value'], phase == 'both');
      }
      expect(views.settingsRow('tavern-regex-edit-substitute-none')['value'], isFalse);
      expect(views.settingsRow('tavern-regex-edit-substitute-raw')['value'], isFalse);
      expect(views.settingsRow('tavern-regex-edit-substitute-escaped')['value'], isTrue);
      expect(views.settingsRow('tavern-regex-edit-run-on-edit')['value'], isTrue);
      expect(views.settingsRow('tavern-regex-edit-enabled')['value'], isTrue);
      expect(
        views.settingsRows.map((row) => row['id']).whereType<String>().where((id) => id.contains(result.script.id)),
        isEmpty,
      );
      for (final phase in ['write', 'prompt', 'both', 'display']) {
        await _tap(tester, views, 'tavern-regex-edit-phase-$phase');
        for (final candidate in ['write', 'display', 'prompt', 'both']) {
          expect(views.settingsRow('tavern-regex-edit-phase-$candidate')['value'], candidate == phase);
        }
      }
    });

    testWidgets('diagnostics keep incompatible and deferred compatibility notices', (tester) async {
      final result = await _open(tester, using: _Diagnostics());
      await _openPushed(tester);
      expect(result.views.settingsRow('tavern-regex-edit-diagnostic-0')['title'], 'bad pattern');
      expect(result.views.settingsRow('tavern-regex-edit-diagnostic-deferred')['title'], zh.tavernRegexDeferred);
    });

    testWidgets('all draft controls save only changed fields and keep the rule identity and extra raw data', (
      tester,
    ) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final views = result.views;
      await _tap(tester, views, 'tavern-regex-edit-name', '藏起思考');
      await _tap(tester, views, 'tavern-regex-edit-placement-user');
      await _tap(tester, views, 'tavern-regex-edit-phase-display');
      await _tap(tester, views, 'tavern-regex-edit-min-depth', '2');
      await _tap(tester, views, 'tavern-regex-edit-substitute-raw');
      await _tap(tester, views, 'tavern-regex-edit-run-on-edit', false);
      await _tap(tester, views, 'tavern-regex-edit-enabled', false);
      await _editText(tester, views, 'tavern-regex-edit-find', '/早安/g');
      await _editText(tester, views, 'tavern-regex-edit-replace', '晚安');
      await _editText(tester, views, 'tavern-regex-edit-trim', '甲\n乙');
      await _tap(tester, views, 'tavern-regex-edit-save');

      expect(result.tavern.patches.single.id, result.script.id);
      expect(result.tavern.patches.single.patch, {
        'scriptName': '藏起思考',
        'findRegex': '/早安/g',
        'replaceString': '晚安',
        'trimStrings': ['甲', '乙'],
        'placement': [1, 2],
        'promptOnly': false,
        'minDepth': 2,
        'substituteRegex': 1,
        'runOnEdit': false,
        'disabled': true,
      });
      final rules = await _scripts(tester, result.tavern);
      expect(rules.first.id, result.script.id);
      expect(rules.first.raw['x-card'], {'keep': true});
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('nothing changed: 保存 just goes back without a write', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.tavern.patches, isEmpty);
      expect(find.byType(NativeTavernRegexEditPage), findsNothing);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('a depth emptied means any depth again: written as null, not left out', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-regex-edit-max-depth', '');
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.tavern.patches.single.patch, {'maxDepth': null});
      final raw = (await _scripts(tester, result.tavern)).first.raw;
      expect(raw.containsKey('maxDepth'), isTrue);
      expect(raw['maxDepth'], isNull);
    });

    testWidgets('multiline dialog cancellation discards the temporary text', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-regex-edit-find');
      await tester.enterText(find.byKey(const ValueKey('tavern-regex-edit-find')), '/未保存/g');
      await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-regex-edit-find')['detail'], result.script.patternText);
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.tavern.patches, isEmpty);
    });
  });

  group('save results and try', () {
    testWidgets('save invalidates display rules and keeps the incompatible-saved notice', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final invalidations = <Object>[];
      final sub = _container(tester).listen(tavernDisplayRulesProvider, (_, next) => invalidations.add(next));
      addTearDown(sub.close);
      result.tavern.answer = (id, patch) async => TavernRegexScript(
        id: id,
        sourceText: result.script.sourceText,
        raw: {...result.script.raw, ...patch},
        importedAt: result.script.importedAt,
        diagnostics: const [
          TavernRegexDiagnostic(
            path: r'$.findRegex',
            status: TavernRegexCompatibility.incompatible,
            code: 'invalid-script',
            message: 'bad',
          ),
        ],
      );
      await _tap(tester, result.views, 'tavern-regex-edit-name', '新名字');
      await _tapBrief(tester, result.views, 'tavern-regex-edit-save');
      expect(invalidations, isNotEmpty);
      expect(find.text(zh.tavernRegexSavedIncompatible), findsOneWidget);
      expect(find.byType(NativeTavernRegexEditPage), findsNothing);
    });

    testWidgets('a gone rule keeps the page and shows the original gone message', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      result.tavern.answer = (id, patch) async => throw const TavernImportError('missing');
      await _tap(tester, result.views, 'tavern-regex-edit-name', '新名字');
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.views.settingsRow('tavern-regex-edit-error')['detail'], zh.tavernRegexGone);
      expect(result.views.settingsRow('tavern-regex-edit-save')['enabled'], isTrue);
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
    });

    testWidgets('other save errors keep the original failure text and allow retry', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      result.tavern.answer = (id, patch) async => throw StateError('write refused');
      await _tap(tester, result.views, 'tavern-regex-edit-name', '新名字');
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.views.settingsRow('tavern-regex-edit-error')['detail'], '${zh.commonSaveFailed}：write refused');
      expect(result.views.settingsRow('tavern-regex-edit-save')['enabled'], isTrue);
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
    });

    testWidgets('试一下 uses the current unsaved fields and never writes', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      await _editText(tester, result.views, 'tavern-regex-edit-find', '/早安/g');
      await _tap(tester, result.views, 'tavern-regex-edit-try');
      expect(find.byType(TavernRegexTestPage), findsOneWidget);
      expect(find.byType(NativeTavernRegexTestPage), findsOneWidget);
      expect(result.views.settingsRow('tavern-regex-test-find')['detail'], '/早安/g');
      expect(result.tavern.patches, isEmpty);
      Navigator.of(tester.element(find.byType(TavernRegexTestPage))).pop();
      await _settle(tester);
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
    });

    testWidgets('DiscardGuard keeps edits or discards them with the original actions', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-regex-edit-name', '未保存');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, zh.botsKeepEditing));
      await _settle(tester);
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
      expect(result.views.settingsRow('tavern-regex-edit-name')['value'], '未保存');

      await result.views.settingsBack();
      await _settle(tester);
      await tester.tap(find.widgetWithText(FilledButton, zh.botsDiscard));
      await _settle(tester);
      expect(find.byType(NativeTavernRegexEditPage), findsNothing);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(result.tavern.patches, isEmpty);
    });
  });

  group('stale ownership and busy operations', () {
    testWidgets('host A-B-A retires old field and save closures', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-regex-edit-name', '旧主机');
      await _invoke(old, 'tavern-regex-edit-save');
      await _invoke(old, 'tavern-regex-edit-try');
      await _settle(tester);
      expect(result.tavern.patches, isEmpty);
      expect(result.views.settingsRow('tavern-regex-edit-name')['value'], '去掉思考');
      expect(find.byType(TavernRegexTestPage), findsNothing);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final old = _actions(tester);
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
      await _invoke(old, 'tavern-regex-edit-name', '旧连接');
      await _invoke(old, 'tavern-regex-edit-save');
      await _invoke(old, 'tavern-regex-edit-try');
      await _settle(tester);
      expect(result.tavern.patches, isEmpty);
      expect(result.views.settingsRow('tavern-regex-edit-name')['value'], '去掉思考');
      expect(find.byType(TavernRegexTestPage), findsNothing);
    });

    testWidgets('script A-B-A retires old closures after each replacement', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final old = _actions(tester);
      await tester.runAsync(() => result.tavern.updateRegexScript(result.script.id, {'scriptName': '外部名字'}));
      _container(tester).invalidate(tavernRegexProvider);
      await _settle(tester);
      await tester.runAsync(() => result.tavern.updateRegexScript(result.script.id, {'scriptName': '去掉思考'}));
      _container(tester).invalidate(tavernRegexProvider);
      await _settle(tester);
      result.tavern.patches.clear();
      await _invoke(old, 'tavern-regex-edit-name', '旧脚本');
      await _invoke(old, 'tavern-regex-edit-save');
      await _invoke(old, 'tavern-regex-edit-try');
      await _settle(tester);
      expect(result.tavern.patches, isEmpty);
      expect(result.views.settingsRow('tavern-regex-edit-name')['value'], '去掉思考');
      expect(find.byType(TavernRegexTestPage), findsNothing);
    });

    testWidgets('a host change closes an old multiline dialog and discards its temporary text', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-regex-edit-find');
      await tester.enterText(find.byKey(const ValueKey('tavern-regex-edit-find')), '/迟到/g');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(result.views.settingsRow('tavern-regex-edit-find')['detail'], result.script.patternText);
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.tavern.patches, isEmpty);
    });

    testWidgets('busy rejects duplicate saves and a late host-round-trip receipt cannot pop or report an old error', (
      tester,
    ) async {
      final result = await _open(tester);
      await _openPushed(tester);
      result.tavern.gate = Completer<void>();
      result.tavern.answer = (id, patch) async => throw StateError('old failure');
      await _tap(tester, result.views, 'tavern-regex-edit-name', '未保存');
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      expect(result.tavern.patches, hasLength(1));
      expect(result.views.settingsRow('tavern-regex-edit-save')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-regex-edit-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-regex-edit-save');
      expect(result.tavern.patches, hasLength(1));

      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      result.tavern.gate!.complete();
      await _settle(tester);
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-edit-error'), isFalse);
      expect((await _scripts(tester, result.tavern)).first.name, '去掉思考');
    });

    testWidgets('a late save receipt cannot pop a newer route above the editor', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      result.tavern.gate = Completer<void>();
      await _tap(tester, result.views, 'tavern-regex-edit-name', '未保存');
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernRegexEditPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      result.tavern.gate!.complete();
      await _settle(tester);
      expect(find.text('cover'), findsOneWidget);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-edit-error'), isFalse);
      navigator.pop();
      await covered;
      await _settle(tester);
    });

    testWidgets('a script replacement during save retires the old receipt without popping or reporting its error', (
      tester,
    ) async {
      final result = await _open(tester);
      await _openPushed(tester);
      final gate = Completer<void>();
      result.tavern.gate = gate;
      await _tap(tester, result.views, 'tavern-regex-edit-name', '未保存');
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      result.tavern.gate = null;
      await tester.runAsync(() => result.tavern.updateRegexScript(result.script.id, {'scriptName': '外部名字'}));
      _container(tester).invalidate(tavernRegexProvider);
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(find.byType(NativeTavernRegexEditPage), findsOneWidget);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-edit-error'), isFalse);
      expect(result.views.settingsRow('tavern-regex-edit-name')['value'], '外部名字');
      expect((await _scripts(tester, result.tavern)).first.name, '外部名字');
    });

    testWidgets('unmount ignores a late save receipt without a second write or notice', (tester) async {
      final result = await _open(tester);
      await _openPushed(tester);
      result.tavern.gate = Completer<void>();
      await _tap(tester, result.views, 'tavern-regex-edit-name', '未保存');
      await _tap(tester, result.views, 'tavern-regex-edit-save');
      await tester.pumpWidget(const SizedBox.shrink());
      result.tavern.gate!.complete();
      await _settle(tester);
      expect(result.tavern.patches, hasLength(1));
      expect((await _scripts(tester, result.tavern)).first.name, '未保存');
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _open(tester, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], zh.tavernRegexEdit);

      final cancel = await _open(tester, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter form and no native viewport', (tester) async {
      final result = await _open(tester, os: 'linux');
      await _openPushed(tester);
      expect(find.byType(NativeTavernRegexEditPage), findsNothing);
      expect(find.byType(NativeSettingsPage), findsNothing);
      expect(result.views.settings, isNull);
      final name = tester.widget<TextField>(find.byKey(const ValueKey('tavern-regex-edit-name')));
      expect(name.controller!.text, '去掉思考');
      expect(find.byKey(const ValueKey('tavern-regex-edit-find')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-regex-edit-replace')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-regex-edit-trim')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-regex-edit-save')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-regex-edit-try')), findsOneWidget);
    });
  });
}
