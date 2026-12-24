// Android draft history uses the shared native settings viewport. Dart retains
// the version future, restore confirmation, operation identity, receipts,
// notices, invalidation and every stale callback fence. Non-Android keeps the
// complete original Flutter page.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_authoring.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/bots/bot_format.dart' show shortTime;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_draft_history_page.dart';
import 'package:dsh_app/ui/tavern/tavern_draft_history_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _resource = 'character:sample-innkeeper';
const _characterId = 'sample-innkeeper';

TavernAuthoringSource _source({String id = _characterId, String name = '林晚'}) => TavernAuthoringSource(
  target: TavernAuthoringTarget(kind: TavernAuthoringTargetKind.character, id: id),
  sourceFormat: 'chara_card_v3',
  base: {
    'spec': 'chara_card_v3',
    'data': {'name': name},
  },
);

TavernAuthoringRevisionSummary _version(int revision, {String domain = 'domain-a', String resource = _resource}) =>
    TavernAuthoringRevisionSummary(
      domainId: domain,
      physicalResourceId: resource,
      revision: revision,
      operationId: 'saved-$revision',
      at: DateTime.utc(2026, 12, revision, 10),
    );

List<TavernAuthoringRevisionSummary> _rows() => [_version(3), _version(2), _version(1)];

typedef _RestoreCall = ({
  String physicalResourceId,
  TavernAuthorityRevision revision,
  TavernAuthorityRevision expectedAuthorityRevision,
  String operationId,
});

TavernAuthoringReceipt _receipt(
  _RestoreCall call,
  TavernAuthoringOperationState state, {
  TavernAuthoringIssue? issue,
}) => TavernAuthoringReceipt(
  domainId: call.revision.domainId,
  operationId: call.operationId,
  physicalResourceId: call.physicalResourceId,
  state: state,
  historyPending: false,
  issue: issue,
);

class _History extends PreviewTavern {
  _History() : super(tick: Duration.zero);

  var rows = _rows();
  final listed = <String>[];
  final restored = <_RestoreCall>[];
  var characterCalls = 0;
  var failRead = false;
  Completer<List<TavernAuthoringRevisionSummary>>? listGate;
  Completer<TavernAuthoringReceipt>? restoreGate;
  Object? restoreFailure;
  Future<TavernAuthoringReceipt> Function(_RestoreCall call)? answer;

  @override
  Future<List<TavernAuthoringRevisionSummary>> listAuthoringRevisions(String physicalResourceId) async {
    listed.add(physicalResourceId);
    if (listGate case final gate?) await gate.future;
    if (failRead) throw StateError('history failed');
    return rows;
  }

  @override
  Future<TavernAuthoringReceipt> restoreAuthoringRevision(
    String physicalResourceId, {
    required TavernAuthorityRevision revision,
    required TavernAuthorityRevision expectedAuthorityRevision,
    required String operationId,
  }) async {
    final call = (
      physicalResourceId: physicalResourceId,
      revision: revision,
      expectedAuthorityRevision: expectedAuthorityRevision,
      operationId: operationId,
    );
    restored.add(call);
    if (restoreGate case final gate?) await gate.future;
    if (restoreFailure case final failure?) throw failure;
    if (answer case final answer?) return answer(call);
    return _receipt(call, TavernAuthoringOperationState.adopted);
  }

  @override
  Future<TavernCharacter?> character(String id) async {
    characterCalls++;
    return super.character(id);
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

typedef _Pumped = ({NativePageViews views, _Host host, _History tavern, ValueNotifier<TavernAuthoringSource> source});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _History? using,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final tavern = using ?? _History();
  final source = ValueNotifier<TavernAuthoringSource>(_source());
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  addTearDown(source.dispose);
  final host = _Host(HostRef.local);
  final page = ValueListenableBuilder<TavernAuthoringSource>(
    valueListenable: source,
    builder: (_, value, _) => TavernDraftHistoryPage(source: value),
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
  return (views: views, host: host, tavern: tavern, source: source);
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

Future<void> _confirm(WidgetTester tester) async {
  await tester.tap(find.byKey(const ValueKey('tavern-draft-history-restore-confirm')));
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering', () {
    testWidgets('Android renders title, subtitle, loading, empty state and error retry', (tester) async {
      final gate = Completer<List<TavernAuthoringRevisionSummary>>();
      final tavern = _History()..listGate = gate;
      final result = await _open(tester, using: tavern);
      expect(find.byType(NativeTavernDraftHistoryPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernDraftHistory);
      expect(result.views.settings!['subtitle'], '林晚');
      expect(result.views.settingsRow('tavern-draft-history-loading')['title'], zh.commonInProgress);
      expect(tavern.listed, [_resource]);

      gate.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-draft-history-empty')['title'], zh.tavernDraftHistoryEmpty);

      tavern.failRead = true;
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-draft-history-empty')['detail'], contains('history failed'));
      expect(result.views.settingsRow('tavern-draft-history-empty')['detailColor'], isNotNull);
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-draft-history-retry');
      expect(result.views.settingsRow('tavern-draft-history-empty')['detail'], '');
    });

    testWidgets('version rows keep revision, current marker and time under stable positional ids', (tester) async {
      final tavern = _History();
      final result = await _open(tester, using: tavern);
      final current = result.views.settingsRow('tavern-draft-history-version-0');
      expect(current['title'], zh.tavernDraftVersion(3));
      expect(current['detail'], contains(zh.tavernDraftVersionCurrent));
      expect(current['detail'], contains(shortTime(tavern.rows.first.at.toLocal())));
      expect(result.views.settingsRow('tavern-draft-history-version-1')['title'], zh.tavernDraftVersion(2));
      expect(result.views.settingsRow('tavern-draft-history-restore-1')['title'], zh.tavernDraftRestore);
      expect(() => result.views.settingsRow('tavern-draft-history-restore-0'), throwsA(isA<StateError>()));
      final group = result.views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-draft-history-list');
      expect(group['footer'], zh.tavernDraftHistoryNote);
      final ids = result.views.settingsRows.map((row) => row['id']).join('\n');
      expect(ids, isNot(contains(_resource)));
      expect(ids, isNot(contains('domain-a')));
    });
  });

  group('restore operations', () {
    testWidgets('confirmation cancel and accept preserve parameters, notice, invalidation and refresh', (tester) async {
      final tavern = _History();
      final result = await _open(tester, using: tavern);
      final container = _container(tester);
      final detail = container.listen(tavernCharacterDetailProvider(_characterId), (_, _) {});
      addTearDown(detail.close);
      await _settle(tester);
      final detailBefore = tavern.characterCalls;
      final listBefore = tavern.listed.length;

      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      expect(find.text(zh.tavernDraftRestoreTitle(2)), findsOneWidget);
      expect(find.text(zh.tavernDraftRestoreBody), findsOneWidget);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tavern.restored, isEmpty);

      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      final call = tavern.restored.single;
      expect(call.physicalResourceId, _resource);
      expect(call.revision, const TavernAuthorityRevision(domainId: 'domain-a', revision: 2));
      expect(call.expectedAuthorityRevision, const TavernAuthorityRevision(domainId: 'domain-a', revision: 3));
      expect(call.operationId, matches(RegExp(r'^dshgo-[0-9a-f]{32}$')));
      expect(find.text(zh.tavernDraftRestored(2)), findsOneWidget);
      expect(result.views.settingsRow('tavern-draft-history-notice')['detail'], zh.tavernDraftRestored(2));
      expect(result.views.settingsRow('tavern-draft-history-restore-1')['enabled'], isTrue);
      expect(tavern.characterCalls, greaterThan(detailBefore));
      expect(tavern.listed.length, greaterThan(listBefore));
    });

    testWidgets('receipt false and null keep their distinct original messages', (tester) async {
      final notApplied = _History()
        ..answer = (call) async => _receipt(
          call,
          TavernAuthoringOperationState.notAdopted,
          issue: const TavernAuthoringIssue(type: 'write_failed', message: 'disk full'),
        );
      final failed = await _open(tester, using: notApplied);
      await _tap(tester, failed.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(find.text(zh.tavernDraftNotApplied('disk full')), findsOneWidget);
      expect(failed.views.settingsRow('tavern-draft-history-restore-1')['enabled'], isTrue);

      final unconfirmed = _History()
        ..answer = (call) async => _receipt(call, TavernAuthoringOperationState.unconfirmed);
      final unknown = await _open(tester, using: unconfirmed);
      await _tap(tester, unknown.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(find.text(zh.tavernDraftUnconfirmed), findsOneWidget);
      expect(unknown.views.settingsRow('tavern-draft-history-notice')['detail'], zh.tavernDraftUnconfirmed);
    });

    testWidgets('authority conflict, authoring errors and unknown errors keep original notices and operation ids', (
      tester,
    ) async {
      final conflict = _History()..restoreFailure = const TavernAuthoringException('authority_conflict', 'moved');
      final moved = await _open(tester, using: conflict);
      await _tap(tester, moved.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(find.text(zh.tavernDraftRestoreMoved), findsOneWidget);
      expect(moved.views.settingsRow('tavern-draft-history-notice')['detailColor'], isNotNull);

      final authoring = _History()..restoreFailure = const TavernAuthoringException('restore_failed', 'bad restore');
      final rejected = await _open(tester, using: authoring);
      await _tap(tester, rejected.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(find.text('bad restore'), findsOneWidget);

      final unknownError = StateError('offline\ninternal');
      final unknown = _History()..restoreFailure = unknownError;
      final retry = await _open(tester, using: unknown);
      await _tap(tester, retry.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(find.text(zh.tavernDraftApplyUnknown('$unknownError'.split('\n').first)), findsOneWidget);
      final firstId = unknown.restored.single.operationId;
      unknown.restoreFailure = null;
      await _tap(tester, retry.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(unknown.restored, hasLength(2));
      expect(unknown.restored.last.operationId, firstId);
    });

    testWidgets('busy rejects duplicate restore callbacks until the receipt returns', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _History()..restoreGate = gate;
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      expect(tavern.restored, hasLength(1));
      expect(result.views.settingsRow('tavern-draft-history-busy')['title'], zh.commonInProgress);
      expect(result.views.settingsRow('tavern-draft-history-restore-1')['enabled'], isFalse);
      await _invoke(old, 'tavern-draft-history-restore-1');
      await result.views.settingsTap('tavern-draft-history-restore-1');
      await _settle(tester);
      expect(tavern.restored, hasLength(1));
      expect(find.byType(AlertDialog), findsNothing);
      gate.complete(_receipt(tavern.restored.single, TavernAuthoringOperationState.adopted));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-draft-history-restore-1')['enabled'], isTrue);
    });
  });

  group('stale ownership', () {
    testWidgets('source A-B-A retires the first restore closure', (tester) async {
      final tavern = _History();
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      result.source.value = _source(id: 'other-character', name: '另一个');
      await _settle(tester);
      expect(result.views.settings!['subtitle'], '另一个');
      result.source.value = _source();
      await _settle(tester);
      await _invoke(old, 'tavern-draft-history-restore-1');
      await _settle(tester);
      expect(tavern.restored, isEmpty);
      expect(find.byType(AlertDialog), findsNothing);
    });

    testWidgets('a refreshed version list retires the old positional restore closure', (tester) async {
      final tavern = _History();
      tavern.answer = (call) async {
        tavern.rows = [_version(4), _version(3), _version(1)];
        return _receipt(call, TavernAuthoringOperationState.adopted);
      };
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-draft-history-restore-2');
      await _confirm(tester);
      expect(tavern.restored, hasLength(1));
      expect(result.views.settingsRow('tavern-draft-history-version-0')['title'], zh.tavernDraftVersion(4));
      await _invoke(old, 'tavern-draft-history-restore-1');
      await _settle(tester);
      expect(tavern.restored, hasLength(1));
      expect(find.byType(AlertDialog), findsNothing);
    });

    testWidgets('host A-B-A retires old restore closures', (tester) async {
      final tavern = _History();
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-draft-history-restore-1');
      await _settle(tester);
      expect(tavern.restored, isEmpty);
      expect(find.byType(AlertDialog), findsNothing);
    });

    testWidgets('a confirmation returning after a host change cannot start a restore', (tester) async {
      final tavern = _History();
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      expect(find.byType(AlertDialog), findsOneWidget);
      result.host.switchTo(const HostRef.ssh('other'));
      Navigator.of(tester.element(find.byType(AlertDialog))).pop(true);
      await _settle(tester);
      expect(tavern.restored, isEmpty);
      expect(find.byType(AlertDialog), findsNothing);
    });

    testWidgets('connection, live connection and tavern A-B-A retire old restore closures', (tester) async {
      final tavern = _History();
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
      container.read(_tavernStateProvider.notifier).state = _History();
      await _settle(tester);
      container.read(_tavernStateProvider.notifier).state = tavern;
      await _settle(tester);
      await _invoke(old, 'tavern-draft-history-restore-1');
      await _settle(tester);
      expect(tavern.restored, isEmpty);
      expect(find.byType(AlertDialog), findsNothing);
    });

    testWidgets('late restore success after a host round trip cannot notice or invalidate', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _History()..restoreGate = gate;
      final result = await _open(tester, using: tavern);
      final detail = _container(tester).listen(tavernCharacterDetailProvider(_characterId), (_, _) {});
      addTearDown(detail.close);
      await _settle(tester);
      final detailBefore = tavern.characterCalls;
      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete(_receipt(tavern.restored.single, TavernAuthoringOperationState.adopted));
      await _settle(tester);
      expect(find.text(zh.tavernDraftRestored(2)), findsNothing);
      expect(tavern.characterCalls, detailBefore);
      expect(result.views.settingsRow('tavern-draft-history-restore-1')['enabled'], isTrue);
    });

    testWidgets('late restore failure after an unrelated route shows no old error', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _History()
        ..restoreGate = gate
        ..restoreFailure = const TavernAuthoringException('late', 'late restore failure');
      final result = await _open(tester, using: tavern);
      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernDraftHistoryPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      gate.complete(_receipt(tavern.restored.single, TavernAuthoringOperationState.adopted));
      await _settle(tester);
      expect(find.textContaining('late restore failure'), findsNothing);
      expect(result.views.settingsRow('tavern-draft-history-restore-1')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late restore receipt without notice or invalidation', (tester) async {
      final gate = Completer<TavernAuthoringReceipt>();
      final tavern = _History()..restoreGate = gate;
      final result = await _open(tester, using: tavern, pushRoute: true);
      await _openPushed(tester);
      final detail = _container(tester).listen(tavernCharacterDetailProvider(_characterId), (_, _) {});
      addTearDown(detail.close);
      await _settle(tester);
      final detailBefore = tavern.characterCalls;
      await _tap(tester, result.views, 'tavern-draft-history-restore-1');
      await _confirm(tester);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernDraftHistoryPage), findsNothing);
      gate.complete(_receipt(tavern.restored.single, TavernAuthoringOperationState.adopted));
      await _settle(tester);
      expect(tavern.characterCalls, detailBefore);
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
      expect(retry.views.settings!['title'], zh.tavernDraftHistory);

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final result = await _open(tester, os: 'linux');
      expect(find.byType(TavernDraftHistoryPage), findsOneWidget);
      expect(find.byType(NativeTavernDraftHistoryPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-draft-history')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-draft-version-2')), findsOneWidget);
    });
  });
}
