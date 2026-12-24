// Android composition preview uses the shared native settings viewport.
// Dart retains resolution arguments, every diagnostic/state line, recursive
// plain formatting and stale-callback ownership. Definition issues keep the
// original Flutter sheet; non-Android keeps the complete original page.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_pack_preview_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_preview_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_widgets.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'tavern_packs_test.dart' show PacksFake;

const _context = TavernGameplayContext(characterId: 'lin', chatId: 'chat');
const _otherContext = TavernGameplayContext(characterId: 'other', chatId: 'other-chat');
const _proposed = [
  TavernPackScopePreview(
    scope: TavernGameplayScope.character,
    targetId: 'lin',
    bindings: [
      TavernPackBindingPreview(
        bindingId: 'binding-a',
        packRef: TavernPackVersionRef(installedPackId: 'i-alpha', packVersion: '1'),
      ),
    ],
  ),
];
const _otherProposed = [
  TavernPackScopePreview(
    scope: TavernGameplayScope.character,
    targetId: 'other',
    bindings: [
      TavernPackBindingPreview(
        bindingId: 'binding-b',
        packRef: TavernPackVersionRef(installedPackId: 'i-beta', packVersion: '2'),
      ),
    ],
  ),
];

typedef _CurrentState = ({
  Map<String, Object?> source,
  bool valueExists,
  Object? value,
  bool validated,
  List<Map<String, Object?>> issues,
});

TavernGameplayResolution _resolution({
  TavernGameplayContext context = _context,
  List<Map<String, Object?>> sources = const [],
  List<Map<String, Object?>> definitions = const [],
  List<Map<String, Object?>> conflicts = const [],
  List<Map<String, Object?>> fieldSources = const [],
  List<Map<String, Object?>> resources = const [],
  _CurrentState? currentState,
}) => TavernGameplayResolution(
  context: context,
  hostCharacterId: context.characterId,
  rawPresent: true,
  raw: const {},
  effective: const {},
  sources: sources,
  fieldSources: fieldSources,
  resources: resources,
  definitions: definitions,
  conflicts: conflicts,
  effectiveConfigId: 'config-${context.characterId}',
  currentState: currentState,
);

class _PreviewFake extends PacksFake {
  _PreviewFake(this.resolution);

  TavernGameplayResolution resolution;
  TavernGameplayResolution Function(TavernGameplayContext)? resolve;
  final calls = <({TavernGameplayContext context, List<TavernPackScopePreview> proposed, bool validate})>();
  Completer<void>? gate;
  Object? error;
  Object? Function(TavernGameplayContext)? errorFor;

  @override
  Future<TavernGameplayResolution> resolveGameplayConfig(
    TavernGameplayContext context, {
    List<TavernPackScopePreview> proposedScopes = const [],
    bool validateCurrentState = false,
  }) async {
    calls.add((context: context, proposed: proposedScopes, validate: validateCurrentState));
    if (gate case final gate?) await gate.future;
    final failure = errorFor?.call(context) ?? error;
    if (failure != null) throw failure;
    return resolve?.call(context) ?? resolution;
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
final _tavernStateProvider = StateProvider<Tavern>((ref) => throw StateError('tavern not installed'));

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

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required _PreviewFake tavern,
  TavernGameplayContext context = _context,
  List<TavernPackScopePreview> proposed = _proposed,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  ValueNotifier<TavernGameplayContext>? contextChanges,
  ValueNotifier<List<TavernPackScopePreview>>? proposedChanges,
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  Widget page(TavernGameplayContext gameplayContext, List<TavernPackScopePreview> scopes) =>
      TavernPackPreviewPage(gameplayContext: gameplayContext, proposed: scopes);
  final home = contextChanges == null
      ? proposedChanges == null
            ? page(context, proposed)
            : ValueListenableBuilder<List<TavernPackScopePreview>>(
                valueListenable: proposedChanges,
                builder: (_, scopes, _) => page(context, scopes),
              )
      : ValueListenableBuilder<TavernGameplayContext>(
          valueListenable: contextChanges,
          builder: (_, gameplayContext, _) => proposedChanges == null
              ? page(gameplayContext, proposed)
              : ValueListenableBuilder<List<TavernPackScopePreview>>(
                  valueListenable: proposedChanges,
                  builder: (_, scopes, _) => page(gameplayContext, scopes),
                ),
        );
  await tester.pumpWidget(
    goldenApp(
      home: pushRoute ? _Opener(page: home) : home,
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        _tavernStateProvider.overrideWith((ref) => tavern),
        tavernProvider.overrideWith((ref) => ref.watch(_tavernStateProvider)),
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
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage, skipOffstage: false)).data.actions,
    );

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

Map<String, Object?> _group(NativePageViews views, String id) =>
    views.settingsGroups.singleWhere((group) => group['id'] == id);

_PreviewFake _rich() {
  final definition = <String, Object?>{
    'domain': 'rules',
    'path': 'packs/alpha/rules.json',
    'kind': 'regex',
    'issues': [
      {'code': 'regex_flag', 'message': '不认识的标志', 'path': r'$.findRegex'},
    ],
  };
  return _PreviewFake(
    _resolution(
      sources: [
        {'scope': 'character', 'pack': 'alpha'},
      ],
      definitions: [definition, {'domain': 'book', 'path': 'book.json', 'kind': 'lorebook'}],
      conflicts: [
        {'code': 'collision', 'message': '两个定义冲突', 'path': 'rules', 'blocking': true},
      ],
      fieldSources: [
        {'path': 'rules', 'enabled': true},
      ],
      resources: [
        {'localId': 'rules', 'kind': 'regex', 'path': 'regex/rules.json'},
      ],
      currentState: (
        source: const {},
        valueExists: true,
        value: const {'rules': true},
        validated: true,
        issues: const [],
      ),
    ),
  );
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and loading', () {
    testWidgets('renders the title, subtitle, resolution sections and stable positional ids', (tester) async {
      final tavern = _rich();
      final result = await _pump(tester, tavern: tavern);
      expect(find.byType(NativeTavernPackPreviewPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernPackPreview);
      expect(result.views.settings!['subtitle'], zh.tavernPackPreviewSubtitle);
      expect(tavern.calls, hasLength(1));
      expect(identical(tavern.calls.single.context, _context), isTrue);
      expect(tavern.calls.single.proposed.single.scope, _proposed.single.scope);
      expect(tavern.calls.single.proposed.single.targetId, _proposed.single.targetId);
      expect(tavern.calls.single.proposed.single.bindings.single.bindingId, 'binding-a');
      expect(tavern.calls.single.proposed.single.bindings.single.packRef.packVersion, '1');
      expect(tavern.calls.single.validate, isTrue);
      expect(_group(result.views, 'tavern-pack-preview-sources')['title'], zh.tavernPackPreviewSources);
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'scope: character · pack: alpha');
      expect(_group(result.views, 'tavern-pack-preview-definitions')['title'], zh.tavernPackPreviewDefinitions);
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['title'], 'rules');
      expect(
        result.views.settingsRow('tavern-pack-preview-definition-0')['detail'],
        'kind: regex · ${zh.tavernPackIssueCount(1)}',
      );
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['enabled'], isTrue);
      expect(result.views.settingsRow('tavern-pack-preview-definition-1')['enabled'], isFalse);
      expect(_group(result.views, 'tavern-pack-preview-conflicts')['title'], zh.tavernPackPreviewConflicts);
      expect(result.views.settingsRow('tavern-pack-preview-conflict-0')['detail'], '✕ collision · 两个定义冲突 · rules');
      expect(_group(result.views, 'tavern-pack-preview-fields')['title'], zh.tavernPackPreviewFields);
      expect(result.views.settingsRow('tavern-pack-preview-field-0')['detail'], 'path: rules · enabled: true');
      expect(_group(result.views, 'tavern-pack-preview-resources')['title'], zh.tavernPackResources);
      expect(
        result.views.settingsRow('tavern-pack-preview-resource-0')['detail'],
        'localId: rules · kind: regex · path: regex/rules.json',
      );
      expect(_group(result.views, 'tavern-pack-preview-state')['title'], zh.tavernPackPreviewState);
      expect(result.views.settingsRow('tavern-pack-preview-state-value')['detail'], zh.tavernPackStateValid);
      expect(result.views.settingsRow('tavern-pack-preview-note-row')['detail'], zh.tavernPackPreviewNote);
      final ids = result.views.settingsRows.map((row) => row['id']).join('\n');
      expect(ids, isNot(contains('i-alpha')));
      expect(ids, isNot(contains('binding-a')));
      expect(ids, isNot(contains('regex/rules.json')));
      expect(ids, isNot(contains('两个定义冲突')));
    });

    testWidgets('loading waits in place and then renders the resolution', (tester) async {
      final gate = Completer<void>();
      final tavern = _rich()..gate = gate;
      final result = await _pump(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-pack-preview-loading-row')['detail'], zh.commonInProgress);
      expect(result.views.settingsGroups.any((group) => group['id'] == 'tavern-pack-preview-sources'), isFalse);
      gate.complete();
      await _settle(tester);
      expect(() => result.views.settingsRow('tavern-pack-preview-loading-row'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], contains('alpha'));
    });

    testWidgets('an error retries with the same context and proposed snapshot', (tester) async {
      final tavern = _rich()..error = StateError('resolve failed');
      final result = await _pump(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-pack-preview-error-row')['title'], zh.commonFailedTryAgain);
      expect(result.views.settingsRow('tavern-pack-preview-error-row')['detail'], contains('resolve failed'));
      expect(result.views.settingsRow('tavern-pack-preview-retry')['enabled'], isTrue);
      final old = _actions(tester);
      tavern.error = null;
      await _tap(tester, result.views, 'tavern-pack-preview-retry');
      expect(tavern.calls, hasLength(2));
      expect(identical(tavern.calls.last.context, _context), isTrue);
      expect(tavern.calls.last.proposed.single.bindings.single.bindingId, 'binding-a');
      expect(tavern.calls.last.validate, isTrue);
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['enabled'], isTrue);
      await _invoke(old, 'tavern-pack-preview-retry');
      await _settle(tester);
      expect(tavern.calls, hasLength(2));
    });

    testWidgets('empty sources and definitions remain visible and a character-only preview has no state group', (
      tester,
    ) async {
      final context = const TavernGameplayContext(characterId: 'lin');
      final tavern = _PreviewFake(_resolution(context: context));
      final result = await _pump(
        tester,
        tavern: tavern,
        context: context,
        proposed: const [],
      );
      expect(identical(tavern.calls.single.context, context), isTrue);
      expect(tavern.calls.single.validate, isFalse);
      expect(result.views.settingsGroups.map((group) => group['id']), [
        'tavern-pack-preview-sources',
        'tavern-pack-preview-definitions',
        'tavern-pack-preview-conflicts',
        'tavern-pack-preview-note',
      ]);
      expect(_group(result.views, 'tavern-pack-preview-sources')['rows'], isEmpty);
      expect(_group(result.views, 'tavern-pack-preview-definitions')['rows'], isEmpty);
      expect(result.views.settingsRow('tavern-pack-preview-conflicts-empty')['detail'], zh.tavernPackNothingNoted);
      expect(() => result.views.settingsRow('tavern-pack-preview-state-value'), throwsA(isA<StateError>()));
      expect(find.byType(NativeTavernPackPreviewPage), findsOneWidget);
    });

    testWidgets('current state distinguishes unavailable, unvalidated, valid and invalid with missing value/issues', (
      tester,
    ) async {
      final cases = <({_CurrentState? state, String label, bool missing, int issues})>[
        (state: null, label: zh.tavernPackStateUnavailable, missing: false, issues: 0),
        (
          state: (source: const {}, valueExists: true, value: null, validated: false, issues: const []),
          label: zh.tavernPackStateNotValidated,
          missing: false,
          issues: 0,
        ),
        (
          state: (source: const {}, valueExists: true, value: const {}, validated: true, issues: const []),
          label: zh.tavernPackStateValid,
          missing: false,
          issues: 0,
        ),
        (
          state: (
            source: const {},
            valueExists: false,
            value: null,
            validated: true,
            issues: [
              {'code': 'bad_state', 'message': '值不匹配', 'blocking': true},
            ],
          ),
          label: zh.tavernPackStateInvalid,
          missing: true,
          issues: 1,
        ),
      ];
      for (final testCase in cases) {
        final result = await _pump(
          tester,
          tavern: _PreviewFake(_resolution(currentState: testCase.state)),
        );
        expect(result.views.settingsRow('tavern-pack-preview-state-value')['detail'], testCase.label);
        expect(
          result.views.settingsRows.any((row) => row['id'] == 'tavern-pack-preview-state-missing'),
          testCase.missing,
        );
        expect(
          result.views.settingsRows.where((row) => '${row['id']}'.startsWith('tavern-pack-preview-state-issue-')),
          hasLength(testCase.issues),
        );
        if (testCase.missing) {
          expect(result.views.settingsRow('tavern-pack-preview-state-missing')['detail'], zh.tavernPackStateMissing);
          expect(result.views.settingsRow('tavern-pack-preview-state-issue-0')['detail'], '✕ bad_state · 值不匹配');
        }
      }
    });

    testWidgets('plain rows recurse through winner and shadowed sources and collapse pack refs to versions', (
      tester,
    ) async {
      final result = await _pump(
        tester,
        tavern: _PreviewFake(
          _resolution(
            fieldSources: [
              {
                'path': 'rules',
                'pack': {'installedPackId': 'i-alpha', 'packVersion': '7'},
                'winner': {
                  'bindingId': 'a',
                  'source': {'installedPackId': 'i-alpha', 'packVersion': '7'},
                },
                'shadowed': [
                  {
                    'bindingId': 'b',
                    'source': {'installedPackId': 'i-beta', 'packVersion': '2'},
                  },
                ],
                'nested': {'ignored': 'value'},
                'tags': ['ignored'],
              },
            ],
          ),
        ),
      );
      expect(
        result.views.settingsRow('tavern-pack-preview-field-0')['detail'],
        'path: rules · pack: 7 · winner: (bindingId: a · source: 7) · shadowed: (bindingId: b · source: 2)',
      );
      expect(result.views.settingsRow('tavern-pack-preview-field-0')['mono'], isTrue);
    });
  });

  group('definition issues', () {
    testWidgets('opens the original issues sheet and retires its row closure on a clean return', (tester) async {
      final result = await _pump(tester, tavern: _rich());
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-pack-preview-definition-0');
      expect(find.byType(TavernPackIssueText), findsOneWidget);
      expect(find.textContaining('不认识的标志'), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernPackIssueText))).pop();
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      final afterReturn = _actions(tester);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackPreviewPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover-after-sheet'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      await _invoke(afterReturn, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
    });

    testWidgets('an unrelated route above the issues sheet retires the old issue closure on return', (tester) async {
      final tavern = _rich();
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-pack-preview-definition-0');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackPreviewPage)));
      final covered = navigator.push<void>(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      Navigator.of(tester.element(find.byType(TavernPackIssueText))).pop();
      await _settle(tester);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(tavern.calls, hasLength(2));
    });
  });

  group('stale ownership', () {
    testWidgets('context A-B-A retires old issue closures even when the first context object returns', (tester) async {
      final contexts = ValueNotifier<TavernGameplayContext>(_context);
      addTearDown(contexts.dispose);
      final result = await _pump(tester, tavern: _rich(), contextChanges: contexts);
      final old = _actions(tester);
      contexts.value = _otherContext;
      await _settle(tester);
      contexts.value = _context;
      await _settle(tester);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['enabled'], isTrue);
    });

    testWidgets('proposed A-B-A retires old issue closures even when the first list returns', (tester) async {
      final proposals = ValueNotifier<List<TavernPackScopePreview>>(_proposed);
      addTearDown(proposals.dispose);
      final result = await _pump(tester, tavern: _rich(), proposedChanges: proposals);
      final old = _actions(tester);
      proposals.value = _otherProposed;
      await _settle(tester);
      proposals.value = _proposed;
      await _settle(tester);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['enabled'], isTrue);
    });

    testWidgets('the request keeps an isolated proposed snapshot and rejects a result after that input changes', (
      tester,
    ) async {
      final gate = Completer<void>();
      final scopes = [
        TavernPackScopePreview(
          scope: _proposed.single.scope,
          targetId: _proposed.single.targetId,
          bindings: [..._proposed.single.bindings],
        ),
      ];
      final tavern = _rich()..gate = gate;
      final result = await _pump(tester, tavern: tavern, proposed: scopes);
      final requested = tavern.calls.single.proposed;
      scopes.single.bindings.clear();
      expect(requested.single.bindings.single.bindingId, 'binding-a');
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-pack-preview-loading-row')['detail'], zh.commonInProgress);
      expect(() => result.views.settingsRow('tavern-pack-preview-source-0'), throwsA(isA<StateError>()));
    });

    testWidgets('a late context A resolution cannot overwrite context B', (tester) async {
      final gate = Completer<void>();
      final tavern = _rich()
        ..gate = gate
        ..resolve = (context) => _resolution(
          context: context,
          sources: [
            {'character': context.characterId},
          ],
        );
      final contexts = ValueNotifier<TavernGameplayContext>(_context);
      addTearDown(contexts.dispose);
      final result = await _pump(tester, tavern: tavern, contextChanges: contexts);
      expect(tavern.calls, hasLength(1));
      contexts.value = _otherContext;
      tavern.gate = null;
      await _settle(tester);
      expect(tavern.calls, hasLength(2));
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'character: other');
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'character: other');
    });

    testWidgets('a late context A error cannot replace context B with an old error', (tester) async {
      final gate = Completer<void>();
      final tavern = _rich()
        ..gate = gate
        ..errorFor = (context) => context.characterId == 'lin' ? StateError('old context failed') : null;
      final contexts = ValueNotifier<TavernGameplayContext>(_context);
      addTearDown(contexts.dispose);
      final result = await _pump(tester, tavern: tavern, contextChanges: contexts);
      contexts.value = _otherContext;
      tavern.gate = null;
      await _settle(tester);
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'scope: character · pack: alpha');
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'scope: character · pack: alpha');
      expect(() => result.views.settingsRow('tavern-pack-preview-error-row'), throwsA(isA<StateError>()));
    });

    testWidgets('host A-B-A retires old issue closures and a late host A result', (tester) async {
      final gate = Completer<void>();
      final tavern = _rich()..gate = gate;
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      tavern.gate = null;
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      gate.complete();
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['enabled'], isTrue);
      expect(tavern.calls, hasLength(3));
    });

    testWidgets('connection A-B-A retires old issue closures even when no client remains', (tester) async {
      final result = await _pump(tester, tavern: _rich());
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
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['enabled'], isTrue);
    });

    testWidgets('replacing the tavern retires old issue closures and resolves against the replacement', (tester) async {
      final first = _rich();
      final result = await _pump(tester, tavern: first);
      final old = _actions(tester);
      final second = _PreviewFake(
        _resolution(
          sources: [
            {'tavern': 'replacement'},
          ],
        ),
      );
      _container(tester).read(_tavernStateProvider.notifier).state = second;
      await _settle(tester);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(second.calls, hasLength(1));
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'tavern: replacement');
    });

    testWidgets('covering and returning retires old issue closures and reloads the resolution', (tester) async {
      final tavern = _rich();
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackPreviewPage)));
      final covered = navigator.push<void>(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      await _invoke(old, 'tavern-pack-preview-definition-0');
      await _settle(tester);
      expect(find.byType(TavernPackIssueText), findsNothing);
      expect(tavern.calls, hasLength(2));
      expect(result.views.settingsRow('tavern-pack-preview-definition-0')['enabled'], isTrue);
    });

    testWidgets('a resolution pending across an unrelated route cannot overwrite the reload', (tester) async {
      final gate = Completer<void>();
      late final _PreviewFake tavern;
      tavern = _rich()
        ..gate = gate
        ..resolve = (_) => _resolution(
          sources: [
            {'read': tavern.calls.length},
          ],
        );
      final result = await _pump(tester, tavern: tavern);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackPreviewPage)));
      final covered = navigator.push<void>(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
      await _settle(tester);
      tavern.gate = null;
      navigator.pop();
      await covered;
      await _settle(tester);
      expect(tavern.calls, hasLength(2));
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'read: 2');
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-pack-preview-source-0')['detail'], 'read: 2');
    });

    testWidgets('unmount ignores a late resolution and cannot render into a replacement page', (tester) async {
      final gate = Completer<void>();
      final tavern = _rich()..gate = gate;
      final result = await _pump(tester, tavern: tavern, pushRoute: true);
      await _openPushed(tester);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernPackPreviewPage), findsNothing);
      gate.complete();
      await _settle(tester);
      expect(find.byType(NativeTavernPackPreviewPage), findsNothing);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _pump(tester, tavern: _rich(), pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      expect(find.byType(NativeTavernPackPreviewPage), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview-sources')), findsNothing);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], zh.tavernPackPreview);

      final cancel = await _pump(tester, tavern: _rich(), pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final result = await _pump(tester, tavern: _rich(), os: 'linux');
      expect(find.byType(TavernPackPreviewPage), findsOneWidget);
      expect(find.byType(NativeTavernPackPreviewPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-pack-preview-sources')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview-definitions')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview-conflicts')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview-fields')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview-resources')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview-state')), findsOneWidget);
      expect(find.text(zh.tavernPackPreviewSubtitle), findsOneWidget);
      expect(find.text(zh.tavernPackPreviewNote), findsOneWidget);
      expect(find.text(zh.tavernPackStateValid), findsOneWidget);
    });
  });
}
