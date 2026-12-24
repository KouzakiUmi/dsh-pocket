// Android draft editing uses the shared native settings viewport. Dart retains
// the complete authoring state machine and stale callback fences; non-Android
// keeps the original Flutter page. Heavy verification belongs to CI.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_authoring.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_draft_history_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_draft_page.dart';
import 'package:dsh_app/ui/tavern/tavern_character_page.dart';
import 'package:dsh_app/ui/tavern/tavern_draft_prompt_page.dart';
import 'package:dsh_app/ui/tavern/tavern_draft_page.dart';
import 'package:dsh_app/ui/tavern/tavern_draft_trial_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _card = TavernAuthoringTarget(kind: TavernAuthoringTargetKind.character, id: 'sample-innkeeper');
const _authority = TavernAuthorityRevision(domainId: 'domain-a', revision: 3);

TavernAuthoringChange _change(String id, String path, Object? value, {List<String> dependsOn = const []}) =>
    TavernAuthoringChange(
      id: id,
      physicalResourceId: _card.physicalResourceId,
      path: path,
      operation: TavernAuthoringChangeKind.set,
      value: value,
      dependsOn: dependsOn,
    );

TavernAuthoringDraft _draft({
  String id = 'draft1',
  int revision = 4,
  List<TavernAuthoringChange>? changes,
  TavernAuthoringSourceOrigin origin = TavernAuthoringSourceOrigin.existing,
}) => TavernAuthoringDraft(
  id: id,
  draftRevision: revision,
  sources: [
    TavernAuthoringSource(
      target: _card,
      sourceFormat: 'chara_card_v3',
      base: const {
        'spec': 'chara_card_v3',
        'data': {'name': '林晚', 'first_mes': '欢迎。'},
      },
      authorityRevision: _authority,
      applySupported: origin == TavernAuthoringSourceOrigin.existing,
      origin: origin,
    ),
  ],
  changes:
      changes ??
      [
        _change('c1', '/data/first_mes', '你又来了。'),
        _change('c2', '/data/character_book/entries/0/content', '旧城的钟每晚响一次'),
        _change('c3', '/data/character_book/entries/0/keys', ['钟'], dependsOn: ['c2']),
      ],
  createdAt: DateTime.utc(2026, 12, 1),
  updatedAt: DateTime.utc(2026, 12, 1),
);

typedef _ApplyCall = ({
  String draftId,
  int draftRevision,
  String physicalResourceId,
  List<String> changeIds,
  TavernAuthorityRevision expected,
  String operationId,
});

typedef _SaveAsCall = ({
  String draftId,
  int draftRevision,
  String physicalResourceId,
  List<String> changeIds,
  String operationId,
  TavernAuthoringMediaSelection media,
});

typedef _EditCall = ({String draftId, int draftRevision, List<TavernAuthoringChange> changes});
typedef _RebaseCall = ({String draftId, int draftRevision, List<TavernAuthoringChange> changes});
typedef _DeleteCall = ({String draftId, int draftRevision});

TavernAuthoringReceipt _receipt(
  String physicalResourceId,
  String operationId,
  TavernAuthoringOperationState state, {
  TavernAuthoringIssue? issue,
}) => TavernAuthoringReceipt(
  domainId: 'domain-a',
  operationId: operationId,
  physicalResourceId: physicalResourceId,
  state: state,
  adoptedRevision: state == TavernAuthoringOperationState.adopted ? 4 : null,
  historyPending: false,
  issue: issue,
);

class _Run implements TavernAuthoringRun {
  final controller = StreamController<TavernAuthoringRunEvent>.broadcast();
  final done = Completer<TavernAuthoringRunSnapshot>();
  var cancels = 0;

  @override
  String get runId => 'run1';

  @override
  Stream<TavernAuthoringRunEvent> get events => controller.stream;

  @override
  Future<TavernAuthoringRunSnapshot> get result => done.future;

  @override
  Future<void> cancel() async => cancels++;

  void say(String text) => controller.add(
    TavernAuthoringRunEvent(
      runId: runId,
      seq: 1,
      kind: TavernAuthoringRunEventKind.text,
      status: TavernAuthoringRunStatus.running,
      draftRevision: 4,
      delta: text,
    ),
  );
}

class _Drafts extends PreviewTavern {
  _Drafts() : super(tick: Duration.zero) {
    current = _draft();
  }

  TavernAuthoringDraft? current;
  TavernAuthoringDraft? replacement;
  var readCalls = 0;
  var runListCalls = 0;
  var failRead = false;
  Completer<TavernAuthoringDraft?>? readGate;
  final previews = <({String draftId, int revision, List<String> ids})>[];
  final previewIssues = <String, List<TavernImportFinding>>{};
  Completer<TavernAuthoringPreview>? previewGate;

  final applied = <_ApplyCall>[];
  Completer<TavernAuthoringReceipt>? applyGate;
  Object? applyFailure;
  var applyState = TavernAuthoringOperationState.adopted;
  TavernAuthoringIssue? applyIssue;

  final saved = <_SaveAsCall>[];
  Completer<TavernAuthoringSaveAsReceipt>? saveGate;
  Object? saveFailure;
  var saveState = TavernAuthoringOperationState.adopted;
  TavernAuthoringTarget? saveTarget = const TavernAuthoringTarget(
    kind: TavernAuthoringTargetKind.character,
    id: 'created-card',
  );

  final rebased = <_RebaseCall>[];
  Completer<TavernAuthoringDraft>? rebaseGate;
  final edited = <_EditCall>[];
  Completer<TavernAuthoringDraft>? editGate;
  final deleted = <_DeleteCall>[];
  Completer<void>? deleteGate;

  List<TavernAuthoringRunSummary> runs = const [];
  TavernAuthoringRunSnapshot? runSnapshot;
  Completer<TavernAuthoringRunSnapshot?>? runReadGate;
  Object? runReadFailure;
  TavernAuthoringRunRequest? asked;
  final run = _Run();

  @override
  Future<TavernAuthoringDraft?> readAuthoringDraft(String draftId) async {
    readCalls++;
    if (readGate case final gate?) await gate.future;
    if (failRead) throw StateError('draft read failed');
    if (replacement case final replacement?) {
      current = replacement;
      this.replacement = null;
    }
    return current;
  }

  @override
  Future<List<TavernAuthoringRunSummary>> listAuthoringRuns({
    String? draftId,
    int limit = 30,
    String? beforeRunId,
  }) async {
    runListCalls++;
    return runs;
  }

  @override
  Future<TavernAuthoringRunSnapshot?> readAuthoringRun(String runId) async {
    if (runReadGate case final gate?) await gate.future;
    if (runReadFailure case final failure?) throw failure;
    return runSnapshot;
  }

  @override
  Future<TavernAuthoringPreview> previewAuthoringDraft(
    String draftId, {
    required int draftRevision,
    required List<String> changeIds,
  }) async {
    previews.add((draftId: draftId, revision: draftRevision, ids: changeIds));
    if (previewGate case final gate?) await gate.future;
    return TavernAuthoringPreview(
      draftId: draftId,
      draftRevision: draftRevision,
      changeIds: changeIds,
      candidates: const {},
      diffs: const [],
      reports: const {},
      issues: previewIssues,
    );
  }

  @override
  Future<TavernAuthoringReceipt> applyAuthoringChanges(
    String draftId, {
    required int draftRevision,
    required String physicalResourceId,
    required List<String> changeIds,
    required TavernAuthorityRevision expectedAuthorityRevision,
    required String operationId,
  }) async {
    final call = (
      draftId: draftId,
      draftRevision: draftRevision,
      physicalResourceId: physicalResourceId,
      changeIds: changeIds,
      expected: expectedAuthorityRevision,
      operationId: operationId,
    );
    applied.add(call);
    if (applyGate case final gate?) await gate.future;
    if (applyFailure case final failure?) throw failure;
    return _receipt(physicalResourceId, operationId, applyState, issue: applyIssue);
  }

  @override
  Future<TavernAuthoringSaveAsReceipt> saveAuthoringAsNew(
    String draftId, {
    required int draftRevision,
    required String physicalResourceId,
    required List<String> changeIds,
    required String operationId,
    required TavernAuthoringMediaSelection media,
  }) async {
    final call = (
      draftId: draftId,
      draftRevision: draftRevision,
      physicalResourceId: physicalResourceId,
      changeIds: changeIds,
      operationId: operationId,
      media: media,
    );
    saved.add(call);
    if (saveGate case final gate?) await gate.future;
    if (saveFailure case final failure?) throw failure;
    return TavernAuthoringSaveAsReceipt(
      outcome: _receipt(physicalResourceId, operationId, saveState),
      newTarget: saveState == TavernAuthoringOperationState.adopted ? saveTarget : null,
    );
  }

  @override
  Future<TavernAuthoringDraft> rebaseAuthoringDraft(
    String draftId, {
    required int draftRevision,
    required List<TavernAuthoringChange> changes,
  }) async {
    rebased.add((draftId: draftId, draftRevision: draftRevision, changes: changes));
    if (rebaseGate case final gate?) await gate.future;
    current = _draft(id: draftId, revision: draftRevision + 1, changes: changes);
    return current!;
  }

  @override
  Future<TavernAuthoringDraft> editAuthoringDraft(
    String draftId, {
    required int draftRevision,
    required List<TavernAuthoringChange> changes,
  }) async {
    edited.add((draftId: draftId, draftRevision: draftRevision, changes: changes));
    if (editGate case final gate?) await gate.future;
    current = _draft(id: draftId, revision: draftRevision + 1, changes: changes);
    return current!;
  }

  @override
  Future<void> deleteAuthoringDraft(String draftId, {required int draftRevision}) async {
    deleted.add((draftId: draftId, draftRevision: draftRevision));
    if (deleteGate case final gate?) await gate.future;
    current = null;
  }

  @override
  Future<List<TavernAuthoringRevisionSummary>> listAuthoringRevisions(String physicalResourceId) async => const [];

  @override
  TavernAuthoringRun startAuthoringRun(
    TavernAuthoringRunRequest request, {
    TavernAuthoringPromptHost? promptHost,
    TavernAuthoringPreviewHost? renderHost,
  }) {
    asked = request;
    return run;
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _tavernStateProvider = StateProvider<Tavern?>((ref) => null);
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

typedef _Pumped = ({NativePageViews views, _Host host, _Drafts tavern, ValueNotifier<String> draftId});

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _Drafts? using,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  String draftId = 'draft1',
}) async {
  final tavern = using ?? _Drafts();
  final id = ValueNotifier(draftId);
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  addTearDown(id.dispose);
  final host = _Host(HostRef.local);
  final page = ValueListenableBuilder<String>(
    valueListenable: id,
    builder: (_, value, _) => TavernDraftPage(draftId: value),
  );
  await tester.pumpWidget(
    goldenApp(
      home: pushRoute ? _Opener(page: page) : page,
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        _tavernStateProvider.overrideWith((ref) => tavern),
        tavernProvider.overrideWith((ref) => ref.watch(_tavernStateProvider)!),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, tavern: tavern, draftId: id);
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

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _pop(WidgetTester tester, Type page) async {
  Navigator.of(tester.element(find.byType(page))).pop();
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and loading', () {
    testWidgets('Android renders title, subtitle, initial selection and stable positional ids', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernDraftPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], '林晚');
      expect(result.views.settings!['subtitle'], zh.tavernDraftSubtitle);
      expect(result.tavern.readCalls, 1);
      expect(result.tavern.runListCalls, 1);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['title'], zh.tavernGreeting);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['value'], isTrue);
      expect(result.views.settingsRow('tavern-draft-field-0-2')['value'], isTrue);
      expect(result.views.settingsRow('tavern-draft-save-0')['title'], zh.tavernDraftApply(3));
      expect(result.views.settingsRow('tavern-draft-save-as-0')['title'], zh.tavernDraftSaveNew);
      expect(result.views.settingsRow('tavern-draft-history')['title'], zh.tavernDraftHistory);
      expect(result.views.settingsRow('tavern-draft-test')['title'], zh.tavernDraftTrial);
      final ids = result.views.settingsRows.map((row) => row['id']).join('\n');
      expect(ids, isNot(contains('draft1')));
      expect(ids, isNot(contains('林晚')));
      expect(ids, isNot(contains('你又来了')));
    });

    testWidgets('loading, read error retry and gone state stay in the native page', (tester) async {
      final gate = Completer<TavernAuthoringDraft?>();
      final tavern = _Drafts()..readGate = gate;
      final loading = await _open(tester, using: tavern);
      expect(loading.views.settingsRow('tavern-draft-loading')['title'], zh.commonInProgress);
      gate.complete(tavern.current);
      await _settle(tester);
      expect(loading.views.settingsRow('tavern-draft-field-0-0')['value'], isTrue);

      final failedTavern = _Drafts()..failRead = true;
      final failed = await _open(tester, using: failedTavern);
      expect(failed.views.settingsRow('tavern-draft-error')['detail'], contains('draft read failed'));
      expect(failed.views.settingsRow('tavern-draft-error')['detailColor'], isNotNull);
      failedTavern.failRead = false;
      await _tap(tester, failed.views, 'tavern-draft-retry');
      expect(failed.views.settingsRow('tavern-draft-field-0-0')['value'], isTrue);

      final goneTavern = _Drafts()..current = null;
      final gone = await _open(tester, using: goneTavern);
      expect(gone.views.settingsRow('tavern-draft-gone')['title'], zh.tavernDraftGone);
      expect(gone.views.settingsRow('tavern-draft-cancel')['title'], zh.commonCancel);
    });
  });

  group('selection, validation and writes', () {
    testWidgets('dependency selection, validation, apply and catch-up preserve the original parameters', (
      tester,
    ) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-field-0-1', false);
      expect(result.views.settingsRow('tavern-draft-field-0-1')['value'], isFalse);
      expect(result.views.settingsRow('tavern-draft-field-0-2')['value'], isFalse);
      expect(tavern.previews.last.ids, ['c1']);
      expect(result.views.settingsRow('tavern-draft-save-0')['title'], zh.tavernDraftApply(1));

      tavern.previewIssues[_card.physicalResourceId] = [
        const TavernImportFinding(
          kind: TavernImportFindingKind.invalid,
          code: 'empty_greeting',
          message: '开场白不能为空',
          path: '/data/first_mes',
        ),
      ];
      await _tap(tester, result.views, 'tavern-draft-field-0-0', false);
      await _tap(tester, result.views, 'tavern-draft-field-0-0', true);
      expect(result.views.settingsRow('tavern-draft-finding-0-0')['title'], '开场白不能为空');
      expect(result.views.settingsRow('tavern-draft-finding-0-0')['detailColor'], isNotNull);

      await _tap(tester, result.views, 'tavern-draft-save-0');
      final call = tavern.applied.single;
      expect(call.draftId, 'draft1');
      expect(call.draftRevision, 4);
      expect(call.physicalResourceId, _card.physicalResourceId);
      expect(call.changeIds, ['c1']);
      expect(call.expected, _authority);
      expect(call.operationId, matches(RegExp(r'^dshgo-[0-9a-f]{32}$')));
      expect(result.views.settingsRow('tavern-draft-outcome-0')['title'], zh.tavernDraftApplied('林晚'));
      expect(result.views.settingsRow('tavern-draft-field-0-0')['enabled'], isFalse);

      await _tap(tester, result.views, 'tavern-draft-catch-up-0');
      expect(tavern.rebased.single.draftId, 'draft1');
      expect(tavern.rebased.single.draftRevision, 4);
      expect(tavern.rebased.single.changes.map((change) => change.id), ['c2', 'c3']);
      expect(
        result.views.settingsRow('tavern-draft-field-0-0')['title'],
        tavernDraftPlace(zh, '/data/character_book/entries/0/content'),
      );
      expect(() => result.views.settingsRow('tavern-draft-field-0-2'), throwsA(isA<StateError>()));
    });

    testWidgets('apply conflict and unknown outcome keep original notices and retry operation identity', (
      tester,
    ) async {
      final conflictTavern = _Drafts()..applyFailure = const TavernAuthoringException('authority_conflict', 'moved');
      final conflict = await _open(tester, using: conflictTavern);
      await _tap(tester, conflict.views, 'tavern-draft-save-0');
      expect(conflict.views.settingsRow('tavern-draft-outcome-0')['title'], zh.tavernDraftBehind('林晚'));
      expect(conflict.views.settingsRow('tavern-draft-catch-up-0')['title'], zh.tavernDraftCatchUp);

      final unknownTavern = _Drafts()..applyFailure = StateError('offline\ninternal');
      final unknown = await _open(tester, using: unknownTavern);
      await _tap(tester, unknown.views, 'tavern-draft-save-0');
      final first = unknownTavern.applied.single.operationId;
      expect(
        unknown.views.settingsRow('tavern-draft-outcome-0')['title'],
        zh.tavernDraftApplyUnknown('Bad state: offline'),
      );
      unknownTavern.applyFailure = null;
      await _tap(tester, unknown.views, 'tavern-draft-save-0');
      expect(unknownTavern.applied, hasLength(2));
      expect(unknownTavern.applied.last.operationId, first);
    });

    testWidgets('save-as sends selected changes and media, opens a character and refreshes after returning', (
      tester,
    ) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-field-0-1', false);
      final before = tavern.readCalls;
      await _tap(tester, result.views, 'tavern-draft-save-as-0');
      final call = tavern.saved.single;
      expect(call.draftId, 'draft1');
      expect(call.draftRevision, 4);
      expect(call.physicalResourceId, _card.physicalResourceId);
      expect(call.changeIds, ['c1']);
      expect(call.media, TavernAuthoringMediaSelection.currentSource);
      expect(call.operationId, matches(RegExp(r'^dshgo-[0-9a-f]{32}$')));
      expect(find.byType(TavernCharacterPage), findsOneWidget);
      expect(tester.widget<TavernCharacterPage>(find.byType(TavernCharacterPage)).characterId, 'created-card');
      await _pop(tester, TavernCharacterPage);
      expect(tavern.readCalls, greaterThan(before));
      expect(result.views.settingsRow('tavern-draft-outcome-0')['title'], zh.tavernDraftSavedNew);
    });

    testWidgets('seed save-as uses captured media and never offers apply', (tester) async {
      final tavern = _Drafts()..current = _draft(origin: TavernAuthoringSourceOrigin.seed);
      final result = await _open(tester, using: tavern);
      expect(() => result.views.settingsRow('tavern-draft-save-0'), throwsA(isA<StateError>()));
      expect(
        result.views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-draft-source-0')['title'],
        zh.tavernDraftNewSource('林晚'),
      );
      await _tap(tester, result.views, 'tavern-draft-save-as-0');
      expect(tavern.saved.single.media, TavernAuthoringMediaSelection.seedCaptured);
      await _pop(tester, TavernCharacterPage);
    });

    testWidgets('busy rejects duplicate apply callbacks until the receipt returns', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _Drafts()..applyGate = gate;
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-draft-save-0');
      expect(tavern.applied, hasLength(1));
      expect(result.views.settingsRow('tavern-draft-save-0')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-draft-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-draft-save-0');
      await _invoke(old, 'tavern-draft-save-as-0');
      expect(tavern.applied, hasLength(1));
      expect(tavern.saved, isEmpty);
      gate.complete(
        _receipt(_card.physicalResourceId, tavern.applied.single.operationId, TavernAuthoringOperationState.adopted),
      );
      await _settle(tester);
      expect(() => result.views.settingsRow('tavern-draft-busy'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-draft-catch-up-0')['enabled'], isTrue);
    });
  });

  group('child routes and AI', () {
    testWidgets('history, prompt and trial open from native rows and refresh on return', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      var before = tavern.readCalls;
      await _tap(tester, result.views, 'tavern-draft-history');
      expect(find.byType(NativeTavernDraftHistoryPage), findsOneWidget);
      await _pop(tester, NativeTavernDraftHistoryPage);
      expect(tavern.readCalls, greaterThan(before));

      before = tavern.readCalls;
      await _tap(tester, result.views, 'tavern-draft-test');
      expect(find.byType(TavernDraftTrialPage), findsOneWidget);
      await _pop(tester, TavernDraftTrialPage);
      expect(tavern.readCalls, greaterThan(before));

      before = tavern.readCalls;
      await _tap(tester, result.views, 'tavern-draft-prompt');
      expect(find.byType(TavernDraftPromptPage), findsOneWidget);
      await _pop(tester, TavernDraftPromptPage);
      expect(tavern.readCalls, greaterThan(before));
    });

    testWidgets('AI ask keeps draft revision, streams the answer, finishes and reloads', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-ask', '开场白冷淡一点');
      await _tap(tester, result.views, 'tavern-draft-send');
      expect(tavern.asked!.instruction, '开场白冷淡一点');
      expect(tavern.asked!.draftId, 'draft1');
      expect(tavern.asked!.draftRevision, 4);
      expect(result.views.settingsRow('tavern-draft-send')['title'], zh.tavernDraftAiStop);
      tavern.run.say('改好了开场白。');
      await _settle(tester);
      expect(result.views.settingsRow('tavern-draft-ai-status')['detail'], contains('改好了开场白。'));
      final before = tavern.readCalls;
      tavern.run.done.complete(
        TavernAuthoringRunSnapshot(
          runId: 'run1',
          draftId: 'draft1',
          startRevision: 4,
          currentRevision: 5,
          status: TavernAuthoringRunStatus.completed,
          answer: '改好了开场白。',
          request: tavern.asked!.toJson(),
          model: const {},
          requests: const [],
          receipts: const [],
          usage: const {},
          issues: const [],
          createdAt: DateTime.utc(2026, 12, 1),
          updatedAt: DateTime.utc(2026, 12, 1),
        ),
      );
      await _settle(tester);
      expect(result.views.settingsRow('tavern-draft-ai-status')['title'], zh.tavernDraftAiDone);
      expect(result.views.settingsRow('tavern-draft-send')['title'], zh.tavernDraftAiSend);
      expect(tavern.readCalls, greaterThan(before));
    });

    testWidgets('a stale run read cannot open an old transcript after a host round trip', (tester) async {
      final gate = Completer<TavernAuthoringRunSnapshot?>();
      final tavern = _Drafts()
        ..runs = [
          TavernAuthoringRunSummary(
            runId: 'run1',
            draftId: 'draft1',
            startRevision: 3,
            currentRevision: 4,
            status: TavernAuthoringRunStatus.completed,
            createdAt: DateTime.utc(2026, 12, 1),
            updatedAt: DateTime.utc(2026, 12, 1),
          ),
        ]
        ..runReadGate = gate;
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-run-0');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete(null);
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(result.views.settingsRow('tavern-draft-run-0')['enabled'], isTrue);
    });
  });

  group('discard, delete and busy routes', () {
    testWidgets('DiscardGuard keeps editing or discards a changed selection', (tester) async {
      final result = await _open(tester, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-draft-field-0-0', false);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.text(zh.botsKeepEditing));
      await _settle(tester);
      expect(find.byType(NativeTavernDraftPage), findsOneWidget);
      await result.views.settingsBack();
      await _settle(tester);
      await tester.tap(find.text(zh.botsDiscard));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('delete confirms, sends the revision, invalidates and pops only its own route', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-draft-delete');
      expect(find.text(zh.tavernDraftDeleteTitle), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('tavern-draft-delete-confirm')));
      await _settle(tester);
      expect(tavern.deleted.single, (draftId: 'draft1', draftRevision: 4));
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });

    testWidgets('change sheet removal is rejected after the host changes', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-change-0-0');
      expect(find.byKey(const ValueKey('tavern-draft-change-remove')), findsOneWidget);
      final sheet = tester.element(find.byKey(const ValueKey('tavern-draft-change-remove')));
      result.host.switchTo(const HostRef.ssh('other'));
      Navigator.of(sheet).pop(true);
      await _settle(tester);
      expect(tavern.edited, isEmpty);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['enabled'], isTrue);
    });
  });

  group('stale ownership', () {
    testWidgets('host A-B-A retires old field, save, save-as, history and test closures', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-draft-field-0-0', false);
      await _invoke(old, 'tavern-draft-save-0');
      await _invoke(old, 'tavern-draft-save-as-0');
      await _invoke(old, 'tavern-draft-history');
      await _invoke(old, 'tavern-draft-test');
      await _settle(tester);
      expect(tavern.applied, isEmpty);
      expect(tavern.saved, isEmpty);
      expect(find.byType(NativeTavernDraftHistoryPage), findsNothing);
      expect(find.byType(TavernDraftTrialPage), findsNothing);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['value'], isTrue);
    });

    testWidgets('connection, live connection and tavern A-B-A retire old callbacks', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      final carrier = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      final connection = HostConnection(client: client, isLocal: true);
      final replacement = HostConnection(client: client, isLocal: false);
      final container = _container(tester);
      container.read(_connectionStateProvider.notifier).state = AsyncData(connection);
      await _settle(tester);
      container.read(_connectionStateProvider.notifier).state = AsyncData(replacement);
      await _settle(tester);
      container.read(_connectionStateProvider.notifier).state = AsyncData(connection);
      await _settle(tester);
      container.read(_liveConnectionProvider.notifier).state = replacement;
      await _settle(tester);
      container.read(_liveConnectionProvider.notifier).state = connection;
      await _settle(tester);
      container.read(_tavernStateProvider.notifier).state = _Drafts();
      await _settle(tester);
      container.read(_tavernStateProvider.notifier).state = tavern;
      await _settle(tester);
      await _invoke(old, 'tavern-draft-save-0');
      await _settle(tester);
      expect(tavern.applied, isEmpty);
    });

    testWidgets('draft id A-B-A retires the first page closures', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      result.draftId.value = 'draft2';
      await _settle(tester);
      result.draftId.value = 'draft1';
      await _settle(tester);
      await _invoke(old, 'tavern-draft-save-0');
      await _settle(tester);
      expect(tavern.applied, isEmpty);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['enabled'], isTrue);
    });

    testWidgets('draft content A-B-A retires closures from the first snapshot', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      tavern.replacement = _draft(changes: [_change('c2', '/data/description', 'B')]);
      await _tap(tester, result.views, 'tavern-draft-history');
      await _pop(tester, NativeTavernDraftHistoryPage);
      expect(
        result.views.settingsRows.where((row) => row['id'].toString().startsWith('tavern-draft-field-')),
        hasLength(1),
      );

      tavern.replacement = _draft();
      await _tap(tester, result.views, 'tavern-draft-history');
      await _pop(tester, NativeTavernDraftHistoryPage);
      await _invoke(old, 'tavern-draft-save-0');
      await _settle(tester);
      expect(tavern.applied, isEmpty);
      expect(result.views.settingsRow('tavern-draft-field-0-0')['value'], isTrue);
    });

    testWidgets('late apply success after a host round trip cannot publish an old outcome', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _Drafts()..applyGate = gate;
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-save-0');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete(
        _receipt(_card.physicalResourceId, tavern.applied.single.operationId, TavernAuthoringOperationState.adopted),
      );
      await _settle(tester);
      expect(() => result.views.settingsRow('tavern-draft-outcome-0'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-draft-save-0')['enabled'], isTrue);
    });

    testWidgets('late save-as success after a host round trip cannot open a character', (tester) async {
      final gate = Completer<TavernAuthoringSaveAsReceipt>();
      final tavern = _Drafts()..saveGate = gate;
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-save-as-0');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete(
        TavernAuthoringSaveAsReceipt(
          outcome: _receipt(
            _card.physicalResourceId,
            tavern.saved.single.operationId,
            TavernAuthoringOperationState.adopted,
          ),
          newTarget: tavern.saveTarget,
        ),
      );
      await _settle(tester);
      expect(find.byType(TavernCharacterPage), findsNothing);
      expect(result.views.settingsRow('tavern-draft-save-as-0')['enabled'], isTrue);
    });

    testWidgets('an unrelated route return retires an in-flight apply result', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _Drafts()..applyGate = gate;
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-save-0');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernDraftPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      gate.complete(
        _receipt(_card.physicalResourceId, tavern.applied.single.operationId, TavernAuthoringOperationState.adopted),
      );
      await _settle(tester);
      expect(() => result.views.settingsRow('tavern-draft-outcome-0'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-draft-save-0')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late apply failure without a notice', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _Drafts()
        ..applyGate = gate
        ..applyFailure = const TavernAuthoringException('late', 'late apply failure');
      final result = await _open(tester, using: tavern, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-draft-save-0');
      await result.views.settingsBack();
      await _settle(tester);
      gate.completeError(tavern.applyFailure!);
      await _settle(tester);
      expect(find.textContaining('late apply failure'), findsNothing);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], '林晚');

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final result = await _open(tester, os: 'linux');
      expect(find.byType(TavernDraftPage), findsOneWidget);
      expect(find.byType(NativeTavernDraftPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-draft-change-c1')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-draft-ask')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-draft-history')), findsOneWidget);
    });
  });
}
