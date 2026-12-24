// Android scope bindings use the shared native settings viewport. Dart keeps
// snapshot ordering, every edit/save receipt, operation retry, cast imports,
// preview composition and stale-callback fences. Complex choices stay in the
// original Flutter sheets; non-Android keeps the complete original page.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_packs.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_pack_bindings_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_bindings_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_preview_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'tavern_packs_test.dart' show PacksFake, packsTestRevision, testPackBinding, testPackVersion;

const _scope = (kind: TavernGameplayScope.character, targetId: 'lin');
const _otherScope = (kind: TavernGameplayScope.character, targetId: 'other');

typedef _Cast = ({TavernCastSource source, String localId, String operationId, String? domainId});

class _BindingsFake extends PacksFake {
  final casts = <_Cast>[];
  Object? castError;
  Completer<void>? castGate;

  @override
  Future<TavernCastImportResult> importDshgoCastMember(
    TavernCastSource source,
    String localCastId, {
    required String operationId,
    String? domainId,
  }) async {
    casts.add((source: source, localId: localCastId, operationId: operationId, domainId: domainId));
    if (castGate case final gate?) await gate.future;
    if (castError case final error?) throw error;
    return TavernCastImportResult(
      receipt: TavernAuthoringSaveAsReceipt(
        outcome: TavernAuthoringReceipt(
          domainId: 'd1',
          operationId: operationId,
          physicalResourceId: 'new-card',
          state: TavernAuthoringOperationState.adopted,
          adoptedRevision: 1,
          historyPending: false,
        ),
        issues: const [],
      ),
      mapping: TavernCastMapping(
        source: source,
        localCastId: localCastId,
        characterId: 'new-card',
        domainId: 'd1',
        operationId: operationId,
      ),
    );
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

Future<void> _settleBrief(WidgetTester tester) async {
  for (var i = 0; i < 8; i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required _BindingsFake tavern,
  TavernPackScopeKey scope = _scope,
  TavernPackVersionRef? adding,
  String? characterId = 'lin',
  String? chatId,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  ValueNotifier<TavernPackScopeKey>? scopeChanges,
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  Widget page({TavernPackScopeKey key = scope, TavernPackVersionRef? add}) =>
      TavernPackBindingsPage(scope: key, adding: add, characterId: characterId, chatId: chatId);
  final home = scopeChanges == null
      ? page(add: adding)
      : ValueListenableBuilder<TavernPackScopeKey>(
          valueListenable: scopeChanges,
          builder: (_, key, _) => page(key: key, add: adding),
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
        tavernProvider.overrideWith((ref) => tavern),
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
  await _settleBrief(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

_BindingsFake _loaded() => _BindingsFake()
  ..installed = [
    testPackVersion('alpha', '1'),
    testPackVersion('alpha', '2'),
    testPackVersion('beta', '1'),
    testPackVersion('gamma', '1'),
  ]
  ..bindings = [testPackBinding('b', 'beta', 1), testPackBinding('a', 'alpha', 0)];

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and loading', () {
    testWidgets('renders sorted bindings, summaries, actions and stable positional ids', (tester) async {
      final result = await _pump(tester, tavern: _loaded());
      expect(find.byType(NativeTavernPackBindingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernPackScopeCharacter);
      expect(result.views.settings!['subtitle'], zh.tavernPackBindingsSubtitle);
      expect(result.views.settingsRow('tavern-bindings-row-0')['title'], 'alpha');
      expect(result.views.settingsRow('tavern-bindings-row-1')['title'], 'beta');
      expect(result.views.settingsRow('tavern-bindings-row-0-enabled')['value'], isTrue);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-bindings-preview')['title'], zh.tavernPackPreview);
      expect(result.views.settingsRow('tavern-bindings-add')['title'], zh.tavernPackAdd);
      final ids = result.views.settingsRows.map((row) => row['id']).join('\n');
      expect(ids, isNot(contains('i-alpha')));
      expect(ids, isNot(contains('i-beta')));
      expect(ids, isNot(contains('binding-a')));
      expect(ids, isNot(contains('alpha')));
    });

    testWidgets('an empty global scope has add but no preview and shows the order note', (tester) async {
      final result = await _pump(
        tester,
        tavern: _BindingsFake(),
        scope: (kind: TavernGameplayScope.global, targetId: null),
        characterId: null,
      );
      expect(result.views.settingsRow('tavern-bindings-add')['enabled'], isTrue);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
      expect(() => result.views.settingsRow('tavern-bindings-preview'), throwsA(isA<StateError>()));
      expect(
        result.views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-bindings-list')['footer'],
        zh.tavernPackOrderNote,
      );
    });

    testWidgets('loading waits in place and then shows the sorted snapshot', (tester) async {
      final gate = Completer<void>();
      final result = await _pump(tester, tavern: _BindingsFake()..readGate = gate);
      expect(result.views.settingsRow('tavern-bindings-loading')['title'], zh.commonInProgress);
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-row-0')['title'], 'alpha');
    });

    testWidgets('a read error retries in place with the original error text', (tester) async {
      final tavern = _BindingsFake()..failRead = true;
      final result = await _pump(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-bindings-loading')['detail'], contains('binding read failed'));
      expect(result.views.settingsRow('tavern-bindings-loading')['detailColor'], isNotNull);
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-bindings-retry');
      expect(result.views.settingsRow('tavern-bindings-add')['enabled'], isTrue);
    });

    testWidgets('snapshot issues and removed bindings remain visible', (tester) async {
      final tavern = _loaded()
        ..snapshotIssues = const [
          {'code': 'target_not_found', 'message': '目标不见了'},
        ]
        ..bindings = [testPackBinding('a', 'alpha', 0, removed: true)];
      final result = await _pump(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-bindings-issue-0')['title'], contains('目标不见了'));
      expect(result.views.settingsRow('tavern-bindings-row-0')['detail'], contains(zh.tavernPackRemovedBindings));
      expect(() => result.views.settingsRow('tavern-bindings-row-0-enabled'), throwsA(isA<StateError>()));
    });
  });

  group('edits and save receipts', () {
    testWidgets('reorder/create/version/remove/enabled/reset/cast edits save in the original order', (tester) async {
      final tavern = _loaded();
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tap(tester, result.views, 'tavern-bindings-row-1');
      await tester.tap(find.text(zh.tavernPackMoveUp));
      await _settle(tester);

      await _tap(tester, result.views, 'tavern-bindings-row-1');
      await tester.tap(find.text(zh.tavernPackPickVersion));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-pick-2')));
      await _settle(tester);

      await _tap(tester, result.views, 'tavern-bindings-row-1');
      await tester.tap(find.text(zh.tavernPackResetOnce));
      await _settle(tester);
      await _tap(tester, result.views, 'tavern-bindings-row-1');
      await tester.tap(find.text(zh.tavernPackCast));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-map-guard')));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      Navigator.of(tester.element(find.byKey(const ValueKey('tavern-pack-map-guard')))).pop();
      await _settle(tester);

      await _tap(tester, result.views, 'tavern-bindings-row-0');
      await tester.tap(find.text(zh.tavernPackRemoveBinding));
      await _settle(tester);
      await _tap(tester, result.views, 'tavern-bindings-add');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-add-i-gamma')));
      await _settle(tester);

      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      expect(tavern.saves.single.expected, packsTestRevision);
      expect(tavern.operations.single, isNotEmpty);
      final edits = tavern.saves.single.edits;
      expect(edits.map((edit) => edit['kind']), [
        'reorder',
        'remove',
        'selectVersion',
        'setEnabled',
        'resetOnce',
        'setCastImports',
        'create',
      ]);
      expect(edits.first['bindingIds'], ['b', 'a']);
      expect(edits[1]['bindingId'], 'b');
      expect(edits[2], containsPair('packVersion', '2'));
      expect(edits[3], containsPair('enabled', false));
      expect(edits[5]['imports'], contains('guard'));
      expect(edits[6]['packRef'], containsPair('installedPackId', 'i-gamma'));
      expect(find.text(zh.tavernPackSaved, skipOffstage: false), findsOneWidget);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
    });

    testWidgets('an unanswered save retries the same operation and a new edit starts a new one', (tester) async {
      final tavern = _loaded()..saveError = StateError('offline');
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      final first = tavern.operations.single;
      expect(find.textContaining('没收到结果', skipOffstage: false), findsOneWidget);
      tavern.saveError = null;
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      expect(tavern.operations.last, first);

      await _tap(tester, result.views, 'tavern-bindings-row-1-enabled', false);
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      expect(tavern.operations.last, isNot(first));
    });

    testWidgets('a committed receipt adopts its snapshot and announces the original outcome', (tester) async {
      final tavern = _loaded()
        ..saveError = TavernGameplayCommittedException<TavernPackBindingReceipt>(
          result: TavernPackBindingReceipt(
            operationId: 'done',
            snapshot: TavernPackScopeSnapshot(
              scope: const TavernPackScopeTarget(kind: TavernGameplayScope.character, targetId: 'lin'),
              token: packsTestRevision,
              bindings: [testPackBinding('a', 'alpha', 0, enabled: false)],
            ),
            createdBindings: const {},
            changed: true,
          ),
          cause: StateError('publication'),
        );
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      expect(find.text(zh.tavernPackCommitted, skipOffstage: false), findsOneWidget);
      expect(result.views.settingsRow('tavern-bindings-row-0-enabled')['value'], isFalse);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
    });

    testWidgets('revision conflict reloads once, keeps the notice and does not resend', (tester) async {
      final tavern = _loaded()..saveError = const TavernGameplayException(code: 'revision_conflict', message: 'stale');
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      final reads = tavern.reads;
      final lists = tavern.listCalls;
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      expect(tavern.reads, reads + 1);
      expect(tavern.listCalls, greaterThan(lists));
      expect(tavern.saves, hasLength(1));
      expect(find.text(zh.tavernPackRevisionConflict, skipOffstage: false), findsOneWidget);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
    });

    testWidgets('timer policy details open the original issue sheet', (tester) async {
      final tavern = _loaded()
        ..saveError = const TavernGameplayException(
          code: 'timer_policy_conflict',
          message: 'sticky',
          details: {'message': '同时重置一次性状态'},
        );
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tap(tester, result.views, 'tavern-bindings-save');
      expect(find.text(zh.tavernPackTimerConflict), findsOneWidget);
      expect(find.textContaining('同时重置一次性状态'), findsOneWidget);
    });

    testWidgets('busy rejects duplicate saves and old edit closures until the receipt answers', (tester) async {
      final gate = Completer<void>();
      final tavern = _loaded()..saveGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-bindings-save');
      expect(result.views.settingsRow('tavern-bindings-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-bindings-save');
      await _invoke(old, 'tavern-bindings-row-1-enabled', false);
      await _invoke(old, 'tavern-bindings-add');
      expect(tavern.saves, hasLength(1));
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
    });
  });

  group('helpers and preview', () {
    testWidgets('adding is applied once on opening and is not recreated after a host change', (tester) async {
      final result = await _pump(
        tester,
        tavern: _BindingsFake(),
        scope: (kind: TavernGameplayScope.global, targetId: null),
        characterId: null,
        adding: const TavernPackVersionRef(installedPackId: 'i-alpha', packVersion: '1'),
      );
      expect(result.views.settingsRow('tavern-bindings-row-0')['detail'], contains(zh.tavernPackUnsaved));
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      expect(() => result.views.settingsRow('tavern-bindings-row-0'), throwsA(isA<StateError>()));
    });

    testWidgets('adding uses the newest installed version and an empty catalog keeps the original empty view', (
      tester,
    ) async {
      final tavern = _loaded();
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-add');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-add-i-alpha')));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-row-2')['detail'], contains('2'));
      expect(result.views.settingsRow('tavern-bindings-row-2')['detail'], contains(zh.tavernPackUnsaved));

      final empty = await _pump(tester, tavern: _BindingsFake());
      await _tap(tester, empty.views, 'tavern-bindings-add');
      expect(find.text(zh.tavernPacksEmpty), findsOneWidget);
    });

    testWidgets('cast import preserves source, operation and mapping edit', (tester) async {
      final tavern = _loaded();
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0');
      await tester.tap(find.text(zh.tavernPackCast));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-map-guard')));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(tavern.casts.single.source.kind, TavernCastSourceKind.packManifest);
      expect(tavern.casts.single.localId, 'guard');
      expect(tavern.casts.single.operationId, isNotEmpty);
      Navigator.of(tester.element(find.byKey(const ValueKey('tavern-pack-map-guard')))).pop();
      await _settle(tester);
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      final edit = tavern.saves.single.edits.singleWhere((edit) => edit['kind'] == 'setCastImports');
      expect(edit['imports'], {
        'guard': {'domainId': 'd1', 'operationId': tavern.casts.single.operationId},
      });
    });

    testWidgets('preview receives the current proposed rows and retires its opener on return', (tester) async {
      final result = await _pump(tester, tavern: _loaded(), chatId: 'chat');
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-bindings-preview');
      final preview = tester.widget<TavernPackPreviewPage>(find.byType(TavernPackPreviewPage));
      expect(preview.gameplayContext.characterId, 'lin');
      expect(preview.gameplayContext.chatId, 'chat');
      expect(preview.proposed.single.bindings.map((binding) => binding.bindingId), ['a', 'b']);
      Navigator.of(tester.element(find.byType(TavernPackPreviewPage))).pop();
      await _settle(tester);
      await _invoke(old, 'tavern-bindings-preview');
      expect(find.byType(TavernPackPreviewPage), findsNothing);
    });

    testWidgets('DiscardGuard keeps dirty edits or discards them on native back', (tester) async {
      final result = await _pump(tester, tavern: _loaded(), pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.text(zh.botsDiscardTitle), findsOneWidget);
      await tester.tap(find.text(zh.botsKeepEditing));
      await _settle(tester);
      expect(find.byType(NativeTavernPackBindingsPage), findsOneWidget);
      await result.views.settingsBack();
      await _settle(tester);
      await tester.tap(find.text(zh.botsDiscard));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    });
  });

  group('stale ownership', () {
    testWidgets('scope A-B-A retires every old row and action closure', (tester) async {
      final scopes = ValueNotifier<TavernPackScopeKey>(_scope);
      addTearDown(scopes.dispose);
      final result = await _pump(tester, tavern: _loaded(), scopeChanges: scopes);
      final old = _actions(tester);
      scopes.value = _otherScope;
      await _settle(tester);
      scopes.value = _scope;
      await _settle(tester);
      await _invoke(old, 'tavern-bindings-row-0-enabled', false);
      await _invoke(old, 'tavern-bindings-row-0');
      await _invoke(old, 'tavern-bindings-add');
      await _invoke(old, 'tavern-bindings-preview');
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-row-0-enabled')['value'], isTrue);
      expect(find.byType(TavernPackPreviewPage), findsNothing);
      expect(find.byKey(const ValueKey('tavern-pack-add-i-alpha')), findsNothing);
    });

    testWidgets('a late load from scope A cannot overwrite scope B', (tester) async {
      final gate = Completer<void>();
      final tavern = _BindingsFake()
        ..bindings = [testPackBinding('a', 'alpha', 0)]
        ..readGate = gate;
      final scopes = ValueNotifier<TavernPackScopeKey>(_scope);
      addTearDown(scopes.dispose);
      final result = await _pump(tester, tavern: tavern, scopeChanges: scopes);
      expect(tavern.reads, 1);
      scopes.value = _otherScope;
      tavern.readGate = null;
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-row-0')['title'], 'alpha');
      expect(tavern.reads, 2);
    });

    testWidgets('host A-B-A retires callbacks even when the first host object returns', (tester) async {
      final result = await _pump(tester, tavern: _loaded());
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-bindings-row-0-enabled', false);
      await _invoke(old, 'tavern-bindings-row-0');
      await _invoke(old, 'tavern-bindings-add');
      await _invoke(old, 'tavern-bindings-preview');
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-row-0-enabled')['value'], isTrue);
      expect(find.byType(TavernPackPreviewPage), findsNothing);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final result = await _pump(tester, tavern: _loaded());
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
      await _invoke(old, 'tavern-bindings-row-0-enabled', false);
      await _invoke(old, 'tavern-bindings-add');
      expect(result.views.settingsRow('tavern-bindings-row-0-enabled')['value'], isTrue);
    });

    testWidgets('catalog replacement and A-B-A round trip cannot revive old row closures', (tester) async {
      final tavern = _loaded();
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      tavern.installed = [testPackVersion('gamma', '1')];
      _container(tester).invalidate(tavernPacksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-bindings-row-0');
      tavern.installed = [testPackVersion('alpha', '1')];
      _container(tester).invalidate(tavernPacksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-bindings-row-0');
      await _settle(tester);
      expect(find.text(zh.tavernPackPickVersion), findsNothing);
    });

    testWidgets('changing a row version retires closures carrying its old row and pack ref', (tester) async {
      final result = await _pump(tester, tavern: _loaded());
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-bindings-row-0');
      await tester.tap(find.text(zh.tavernPackPickVersion));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-pick-2')));
      await _settle(tester);
      await _invoke(old, 'tavern-bindings-row-0');
      await _invoke(old, 'tavern-bindings-row-0-enabled', false);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-bindings-row-0')['detail'], contains('2'));
      expect(result.views.settingsRow('tavern-bindings-row-0-enabled')['value'], isTrue);
      expect(find.text(zh.tavernPackPickVersion), findsNothing);
    });

    testWidgets('a late save after a scope change neither announces nor invalidates the new scope', (tester) async {
      final gate = Completer<void>();
      final tavern = _loaded()..saveGate = gate;
      final scopes = ValueNotifier<TavernPackScopeKey>(_scope);
      addTearDown(scopes.dispose);
      final result = await _pump(tester, tavern: tavern, scopeChanges: scopes);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tap(tester, result.views, 'tavern-bindings-save');
      scopes.value = _otherScope;
      await _settle(tester);
      final lists = tavern.listCalls;
      gate.complete();
      await _settle(tester);
      expect(tavern.listCalls, lists);
      expect(find.byType(SnackBar), findsNothing);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isFalse);
    });

    testWidgets('a late cast after a host round trip cannot announce or map into the new page', (tester) async {
      final gate = Completer<void>();
      final tavern = _loaded()..castGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0');
      await tester.tap(find.text(zh.tavernPackCast));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-map-guard')));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(find.text(zh.tavernPackCastImported('守卫'), skipOffstage: false), findsNothing);
      await _tapBrief(tester, result.views, 'tavern-bindings-save');
      expect(tavern.saves, isEmpty);
    });

    testWidgets('returning from an unrelated route retires a pending save', (tester) async {
      final gate = Completer<void>();
      final tavern = _loaded()..saveGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tap(tester, result.views, 'tavern-bindings-save');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackBindingsPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(find.byType(SnackBar), findsNothing);
      expect(result.views.settingsRow('tavern-bindings-save')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late save and cannot announce into a replacement page', (tester) async {
      final gate = Completer<void>();
      final tavern = _loaded()..saveGate = gate;
      final result = await _pump(tester, tavern: tavern, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-bindings-row-0-enabled', false);
      await _tap(tester, result.views, 'tavern-bindings-save');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernPackBindingsPage), findsNothing);
      gate.complete();
      await _settle(tester);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _pump(tester, tavern: _loaded(), pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], zh.tavernPackScopeCharacter);

      final cancel = await _pump(tester, tavern: _loaded(), pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final result = await _pump(tester, tavern: _loaded(), os: 'linux');
      expect(find.byType(TavernPackBindingsPage), findsOneWidget);
      expect(find.byType(NativeTavernPackBindingsPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-pack-binding-on-a')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-add')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-save')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-preview')), findsOneWidget);
    });
  });
}
