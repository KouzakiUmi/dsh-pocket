// Android gameplay-pack detail uses the shared native settings viewport.
// Dart retains catalog filtering, version/export/withdraw/cast operations,
// bindings, diagnostics and every stale-callback fence. Complex choices,
// confirmations and issue lists remain Flutter helpers. Non-Android keeps the
// complete original detail page.
import 'dart:async';
import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_pack_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_bindings_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_page.dart';
import 'package:dsh_app/ui/tavern/tavern_widgets.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _revision = TavernGameplayRevision(domainId: 'd1', revision: 2);

TavernPackVersion _version(
  String id,
  String version, {
  bool removed = false,
  bool rich = false,
  String? name,
}) => TavernPackVersion(
  ref: TavernPackVersionRef(installedPackId: 'i-$id', packVersion: version),
  externalPackId: id,
  digest: 'x',
  manifestRaw: '{}',
  manifest: {
    'formatVersion': 1,
    'packId': id,
    'packVersion': version,
    if (name != null) 'name': name,
    if (rich) ...{
      'dshgo': {
        'cast': [
          {
            'id': 'guard',
            'card': {'name': '守卫'},
          },
        ],
        'issues': [
          {'code': 'manifest_note', 'message': '清单提示'},
        ],
        'blocks': [
          {'status': 'executable'},
          {'status': 'absent'},
          {'status': 'unsupported', 'message': '声明阻塞'},
        ],
      },
      'resources': [
        {'localId': 'rules', 'kind': 'regex', 'path': 'regex/rules.json'},
        {'localId': 'card', 'kind': 'castCard', 'path': 'card.json'},
        {'localId': 'book', 'kind': 'lorebook', 'path': 'book.json'},
      ],
    },
  },
  inspection: rich
      ? const {
          'resources': [
            {
              'localId': 'rules',
              'reports': [
                {
                  'pointer': '/0',
                  'report': {
                    'findings': [
                      {'code': 'regex_flag', 'message': '不认识的标志', 'path': r'$.findRegex'},
                    ],
                  },
                },
              ],
              'regexDiagnostics': [
                {'status': 'incompatible', 'path': r'$.findRegex'},
              ],
            },
          ],
        }
      : const {},
  availability: _revision,
  removed: removed,
);

typedef _Removal = ({TavernPackVersionRef ref, TavernGameplayRevision expected, String operationId});
typedef _Cast = ({TavernCastSource source, String localId, String operationId, String? domainId});
typedef _Shared = ({String name, Uint8List bytes, String mime});

class _Packs extends PreviewTavern {
  _Packs() : super(tick: Duration.zero);

  var installed = <TavernPackVersion>[];
  final listFlags = <bool>[];
  var listCalls = 0;
  bool failRead = false;
  Completer<List<TavernPackVersion>>? listGate;

  final exports = <TavernPackVersionRef>[];
  Uint8List bytes = Uint8List.fromList([7, 8]);
  Object? exportError;
  Completer<void>? exportGate;

  final removals = <_Removal>[];
  Object? removalError;
  Completer<void>? removalGate;

  final casts = <_Cast>[];
  Object? castError;
  Completer<void>? castGate;
  List<TavernAuthoringIssue> castIssues = const [];

  @override
  Future<List<TavernPackVersion>> listGameplayPacks({bool includeRemoved = false}) async {
    listCalls++;
    listFlags.add(includeRemoved);
    if (listGate case final gate?) await gate.future;
    if (failRead) throw StateError('pack list failed');
    return installed;
  }

  @override
  Future<Uint8List> exportInstalledGameplayPack(TavernPackVersionRef ref) async {
    exports.add(ref);
    if (exportGate case final gate?) await gate.future;
    if (exportError case final error?) throw error;
    return bytes;
  }

  @override
  Future<TavernPackRemovalReceipt> removeGameplayPackVersion(
    TavernPackVersionRef ref, {
    required TavernGameplayRevision expected,
    required String operationId,
  }) async {
    removals.add((ref: ref, expected: expected, operationId: operationId));
    if (removalGate case final gate?) await gate.future;
    if (removalError case final error?) throw error;
    installed = [
      for (final version in installed)
        if (version.ref.installedPackId == ref.installedPackId && version.ref.packVersion == ref.packVersion)
          _version(
            version.externalPackId,
            version.ref.packVersion,
            removed: true,
            rich: version.manifest.containsKey('dshgo'),
            name: version.manifest['name'] as String?,
          )
        else
          version,
    ];
    return TavernPackRemovalReceipt(ref: ref, operationId: operationId, availability: expected, changed: true);
  }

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
        issues: castIssues,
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

  @override
  Future<TavernPackScopeSnapshot> readGameplayBindings(TavernPackScopeTarget scope) async =>
      TavernPackScopeSnapshot(scope: scope, token: _revision, bindings: const []);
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

typedef _Pumped = ({NativePageViews views, _Host host, List<_Shared> shared});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required _Packs tavern,
  TavernPackVersionRef? packRef,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  Future<void> Function()? onSink,
  ValueNotifier<TavernPackVersionRef>? packRefChanges,
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final ref = packRef ?? TavernPackVersionRef(installedPackId: 'i-alpha', packVersion: '1');
  final page = TavernPackPage(packRef: ref);
  final home = packRefChanges == null
      ? page
      : ValueListenableBuilder<TavernPackVersionRef>(
          valueListenable: packRefChanges,
          builder: (_, ref, _) => TavernPackPage(packRef: ref),
        );
  final shared = <_Shared>[];
  await tester.pumpWidget(
    goldenApp(
      home: pushRoute ? _Opener(page: page) : home,
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        tavernProvider.overrideWith((ref) => tavern),
        tavernCardSinkProvider.overrideWith(
          (ref) => (name, bytes, mime) async {
            shared.add((name: name, bytes: bytes, mime: mime));
            if (onSink case final sink?) await sink();
          },
        ),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, shared: shared);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) => Map<String, FutureOr<void> Function(Object?)>.of(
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

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and version selection', () {
    testWidgets('renders title, subtitle, version, cast, resources and declaration with stable row ids', (tester) async {
      final result = await _pump(tester, tavern: _Packs()..installed = [_version('alpha', '1', rich: true, name: 'Alpha Pack')]);
      expect(find.byType(NativeTavernPackPage), findsOneWidget);
      expect(result.views.settings!['title'], 'Alpha Pack');
      expect(result.views.settings!['subtitle'], 'alpha');
      expect(result.views.settingsRow('tavern-pack-version')['detail'], '1');
      expect(result.views.settingsRow('tavern-pack-global')['title'], zh.tavernPackAddGlobal);
      expect(result.views.settingsRow('tavern-pack-cast-0')['title'], '守卫');
      expect(result.views.settingsRow('tavern-pack-cast-1')['detail'], contains(zh.tavernPackCastFromCard));
      expect(result.views.settingsRow('tavern-pack-resource-0')['detail'], contains(zh.tavernPackIssueCount(2)));
      expect(result.views.settingsRow('tavern-pack-resource-2')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-pack-declaration')['detail'], zh.tavernPackIssueCount(2));
      expect(result.views.settingsRow('tavern-pack-export')['title'], zh.tavernPackExportOriginal);
      expect(result.views.settingsRow('tavern-pack-withdraw')['tint'], isNotNull);
      final ids = result.views.settingsRows.map((row) => row['id']).join('\n');
      expect(ids, isNot(contains('i-alpha')));
      expect(ids, isNot(contains('guard')));
      expect(ids, isNot(contains('rules')));
    });

    testWidgets('missing version is not found and a pending catalog loads in place', (tester) async {
      final missing = await _pump(tester, tavern: _Packs()..installed = [_version('beta', '1')]);
      expect(missing.views.settings!['title'], zh.tavernPacks);
      expect(missing.views.settingsRow('tavern-pack-not-found')['title'], zh.tavernPackVersionNotFound);

      final gate = Completer<List<TavernPackVersion>>();
      final loading = await _pump(tester, tavern: _Packs()..listGate = gate);
      expect(loading.views.settingsRow('tavern-pack-loading')['title'], zh.commonInProgress);
      gate.complete([_version('alpha', '1')]);
      await _settle(tester);
      expect(loading.views.settingsRow('tavern-pack-version')['detail'], '1');
    });

    testWidgets('a catalog error is shown and retried in place', (tester) async {
      final tavern = _Packs()..failRead = true;
      final result = await _pump(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-pack-load-error')['detail'], contains('pack list failed'));
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-pack-retry');
      expect(result.views.settingsRow('tavern-pack-load-error'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-pack-not-found')['title'], zh.tavernPackVersionNotFound);
    });

    testWidgets('version sheet switches the selected version and retires old row closures', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1'), _version('alpha', '2', name: 'Second')];
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-pack-version');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-version-1')));
      await _settle(tester);
      expect(result.views.settings!['title'], 'alpha');
      expect(result.views.settingsRow('tavern-pack-version')['detail'], '1');
      await _invoke(old, 'tavern-pack-export');
      expect(tavern.exports, isEmpty);
    });

    testWidgets('a withdrawn version keeps export but removes global and withdraw actions', (tester) async {
      final result = await _pump(
        tester,
        tavern: _Packs()..installed = [_version('alpha', '1', removed: true)],
      );
      expect(result.views.settingsRow('tavern-pack-version')['detail'], zh.tavernPackWithdrawnShort('1'));
      expect(() => result.views.settingsRow('tavern-pack-global'), throwsA(isA<StateError>()));
      expect(() => result.views.settingsRow('tavern-pack-withdraw'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-pack-export')['enabled'], isTrue);
    });
  });

  group('export and withdrawal', () {
    testWidgets('export sends the original bytes and sink arguments once while busy', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1', name: 'Alpha Pack')]
        ..exportGate = gate;
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-pack-export');
      expect(tavern.exports.single.packVersion, '1');
      expect(result.views.settingsRow('tavern-pack-export')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-pack-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-pack-export');
      expect(tavern.exports, hasLength(1));
      gate.complete();
      await _settle(tester);
      expect(result.shared.single.name, 'Alpha Pack 1.dshpack');
      expect(result.shared.single.bytes, [7, 8]);
      expect(result.shared.single.mime, 'application/zip');
      expect(result.views.settingsRow('tavern-pack-export')['enabled'], isTrue);
    });

    testWidgets('an export failure uses the original error text', (tester) async {
      final tavern = _Packs()
        ..installed = [_version('alpha', '1')]
        ..exportError = StateError('export failed\ninternal');
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-export');
      expect(find.text('Bad state: export failed', skipOffstage: false), findsOneWidget);
      expect(result.shared, isEmpty);
    });

    testWidgets('withdraw cancellation does nothing; confirmation preserves expected and operation id', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1', rich: true)];
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-withdraw');
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tavern.removals, isEmpty);
      await _tap(tester, result.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(tavern.removals.single.ref.packVersion, '1');
      expect(tavern.removals.single.expected.domainId, 'd1');
      expect(tavern.removals.single.expected.revision, 2);
      expect(tavern.removals.single.operationId, isNotEmpty);
      expect(tavern.listFlags.every((flag) => flag), isTrue);
      expect(() => result.views.settingsRow('tavern-pack-withdraw'), throwsA(isA<StateError>()));
      expect(result.views.settingsRow('tavern-pack-export')['enabled'], isTrue);
    });

    testWidgets('an unanswered withdrawal retries the same operation; a refusal starts a new one', (tester) async {
      final tavern = _Packs()
        ..installed = [_version('alpha', '1')]
        ..removalError = StateError('offline');
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      final first = tavern.removals.single.operationId;
      tavern.removalError = null;
      await _tap(tester, result.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(tavern.removals.last.operationId, first);

      final refused = _Packs()
        ..installed = [_version('alpha', '1')]
        ..removalError = const TavernGameplayException(code: 'version_conflict', message: 'stale');
      final second = await _pump(tester, tavern: refused);
      await _tap(tester, second.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(find.text(zh.tavernPackVersionConflict, skipOffstage: false), findsOneWidget);
      final refusedId = refused.removals.single.operationId;
      refused.removalError = null;
      await _tap(tester, second.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(refused.removals.last.operationId, isNot(refusedId));
    });

    testWidgets('busy rejects a duplicate withdrawal until the removal answers', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1')]
        ..removalGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      final old = _actions(tester);
      await _invoke(old, 'tavern-pack-withdraw');
      await _invoke(old, 'tavern-pack-export');
      expect(tavern.removals, hasLength(1));
      expect(tavern.exports, isEmpty);
      gate.complete();
      await _settle(tester);
    });
  });

  group('bindings, cast and diagnostics', () {
    testWidgets('global bindings receives the exact version and cannot reopen from an old row', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-pack-global');
      final bindings = tester.widget<TavernPackBindingsPage>(find.byType(TavernPackBindingsPage));
      expect(bindings.scope, (kind: TavernGameplayScope.global, targetId: null));
      expect(bindings.adding?.packVersion, '1');
      Navigator.of(tester.element(find.byType(TavernPackBindingsPage))).pop();
      await _settle(tester);
      await _invoke(old, 'tavern-pack-global');
      expect(find.byType(TavernPackBindingsPage), findsNothing);
    });

    testWidgets('cast import asks, keeps source namespaces and blocks a duplicate while busy', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1', rich: true)]
        ..castGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-cast-0');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(tavern.casts.single.source.kind, TavernCastSourceKind.packManifest);
      expect(tavern.casts.single.localId, 'guard');
      final old = _actions(tester);
      await _invoke(old, 'tavern-pack-cast-1');
      expect(tavern.casts, hasLength(1));
      gate.complete();
      await _settle(tester);
      expect(find.text(zh.tavernPackCastImported('守卫'), skipOffstage: false), findsOneWidget);
      await _tap(tester, result.views, 'tavern-pack-cast-1');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      expect(tavern.casts.last.source.kind, TavernCastSourceKind.packResource);
      expect(tavern.casts.last.localId, 'card');
    });

    testWidgets('resource and declaration issues open the original diagnostic sheets', (tester) async {
      final result = await _pump(tester, tavern: _Packs()..installed = [_version('alpha', '1', rich: true)]);
      await _tap(tester, result.views, 'tavern-pack-resource-0');
      expect(find.textContaining('不认识的标志'), findsOneWidget);
      expect(find.textContaining('incompatible'), findsOneWidget);
      Navigator.of(tester.element(find.byType(NativeTavernPackPage))).pop();
      await _settle(tester);
      await _tap(tester, result.views, 'tavern-pack-declaration');
      expect(find.textContaining('清单提示'), findsOneWidget);
      expect(find.textContaining('声明阻塞'), findsOneWidget);
      expect(find.text(zh.tavernPackDeclarationNote), findsOneWidget);
    });
  });

  group('stale ownership', () {
    testWidgets('packRef A-B-A retires closures even when the first pack object returns', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1'), _version('beta', '1')];
      final refs = ValueNotifier(
        const TavernPackVersionRef(installedPackId: 'i-alpha', packVersion: '1'),
      );
      addTearDown(refs.dispose);
      final result = await _pump(tester, tavern: tavern, packRefChanges: refs);
      final old = _actions(tester);
      refs.value = const TavernPackVersionRef(installedPackId: 'i-beta', packVersion: '1');
      await _settle(tester);
      expect(result.views.settings!['title'], 'beta');
      refs.value = const TavernPackVersionRef(installedPackId: 'i-alpha', packVersion: '1');
      await _settle(tester);
      await _invoke(old, 'tavern-pack-export');
      expect(tavern.exports, isEmpty);
      expect(result.views.settings!['title'], 'alpha');
    });

    testWidgets('host A-B-A retires old export, global, cast and withdraw closures', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1', rich: true)];
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-pack-export');
      await _invoke(old, 'tavern-pack-global');
      await _invoke(old, 'tavern-pack-cast-0');
      await _invoke(old, 'tavern-pack-withdraw');
      await _settle(tester);
      expect(tavern.exports, isEmpty);
      expect(tavern.casts, isEmpty);
      expect(tavern.removals, isEmpty);
      expect(find.byType(TavernPackBindingsPage), findsNothing);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _pump(tester, tavern: tavern);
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
      await _invoke(old, 'tavern-pack-export');
      await _invoke(old, 'tavern-pack-global');
      expect(tavern.exports, isEmpty);
      expect(find.byType(TavernPackBindingsPage), findsNothing);
    });

    testWidgets('a replaced version and an A-B-A catalog round trip cannot revive old closures', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      tavern.installed = [_version('alpha', '1', name: 'Replacement')];
      _container(tester).invalidate(tavernPacksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-pack-export');
      tavern.installed = [_version('alpha', '1')];
      _container(tester).invalidate(tavernPacksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-pack-export');
      expect(tavern.exports, isEmpty);
    });

    testWidgets('switching version while export is pending rejects its late bytes', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1'), _version('alpha', '2')]
        ..exportGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-export');
      await _tap(tester, result.views, 'tavern-pack-version');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-version-2')));
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(result.views.settingsRow('tavern-pack-version')['detail'], '2');
    });

    testWidgets('a late removal after a host round trip neither announces nor invalidates again', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1')]
        ..removalGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-withdraw');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      final lists = tavern.listCalls;
      gate.complete();
      await _settle(tester);
      expect(tavern.listCalls, lists);
      expect(find.byType(SnackBar), findsNothing);
      expect(result.views.settingsRow('tavern-pack-withdraw')['enabled'], isTrue);
    });

    testWidgets('a late cast result after a host round trip cannot announce or open issues', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1', rich: true)]
        ..castGate = gate
        ..castIssues = const [TavernAuthoringIssue(type: 'media', message: 'late media')];
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-cast-0');
      await tester.tap(find.byKey(const ValueKey('tavern-pack-confirm')));
      await _settle(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(find.text(zh.tavernPackCastImported('守卫'), skipOffstage: false), findsNothing);
      expect(find.text(zh.tavernPackCastImported('守卫'), findsNothing);
      expect(find.textContaining('late media'), findsNothing);
    });

    testWidgets('returning from an unrelated route retires the row closure that opened it', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _pump(tester, tavern: tavern);
      final old = _actions(tester);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      await _invoke(old, 'tavern-pack-export');
      expect(tavern.exports, isEmpty);
    });

    testWidgets('a covered page rejects a late export instead of sharing over the new route', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1')]
        ..exportGate = gate;
      final result = await _pump(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-pack-export');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPackPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(find.text('cover'), findsOneWidget);
      navigator.pop();
      await covered;
      await _settle(tester);
    });

    testWidgets('unmount ignores a late export and cannot share into a replacement page', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..installed = [_version('alpha', '1')]
        ..exportGate = gate;
      final result = await _pump(tester, tavern: tavern, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-pack-export');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernPackPage), findsNothing);
      gate.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _pump(
        tester,
        tavern: _Packs()..installed = [_version('alpha', '1')],
        pushRoute: true,
        failNative: true,
      );
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], 'alpha');

      final cancel = await _pump(tester, tavern: _Packs(), pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter detail page and no native viewport', (tester) async {
      final result = await _pump(
        tester,
        tavern: _Packs()..installed = [_version('alpha', '1', rich: true)],
        os: 'linux',
      );
      expect(find.byType(TavernPackPage), findsOneWidget);
      expect(find.byType(NativeTavernPackPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-pack-version')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-enable-global')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-cast-m-guard')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-resource-rules')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-declaration')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-export')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-withdraw')), findsOneWidget);
    });
  });
}
