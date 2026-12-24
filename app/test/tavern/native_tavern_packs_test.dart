// Android gameplay-pack library uses the shared native settings viewport.
// Dart retains grouping, per-file imports/notices, invalidation, withdrawn
// filtering, child routes and every stale callback fence. Non-Android keeps the
// complete original Flutter page.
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
import 'package:dsh_app/ui/tavern/native_tavern_packs_page.dart';
import 'package:dsh_app/ui/tavern/tavern_chat_files.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_bindings_page.dart';
import 'package:dsh_app/ui/tavern/tavern_pack_page.dart';
import 'package:dsh_app/ui/tavern/tavern_packs_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _revision = TavernGameplayRevision(domainId: 'd1', revision: 2);

TavernPackVersion _version(String id, String version, {bool removed = false, String? name}) => TavernPackVersion(
  ref: TavernPackVersionRef(installedPackId: 'i-$id', packVersion: version),
  externalPackId: id,
  digest: 'x',
  manifestRaw: '{}',
  manifest: {'formatVersion': 1, 'packId': id, 'packVersion': version, if (name != null) 'name': name},
  inspection: const {},
  availability: _revision,
  removed: removed,
);

class _Packs extends PreviewTavern {
  _Packs() : super(tick: Duration.zero);

  var installed = <TavernPackVersion>[];
  final imported = <Uint8List>[];
  final listFlags = <bool>[];
  var listCalls = 0;
  bool failRead = false;
  Completer<List<TavernPackVersion>>? listGate;
  Future<TavernPackImportResult> Function(Uint8List bytes)? onImport;

  @override
  Future<List<TavernPackVersion>> listGameplayPacks({bool includeRemoved = false}) async {
    listCalls++;
    listFlags.add(includeRemoved);
    if (listGate case final gate?) await gate.future;
    if (failRead) throw StateError('pack list failed');
    return [
      for (final version in installed)
        if (includeRemoved || !version.removed) version,
    ];
  }

  @override
  Future<TavernPackImportResult> importGameplayPack(Uint8List bytes) async {
    imported.add(bytes);
    if (onImport case final import?) return import(bytes);
    final version = _version('alpha', '1');
    installed = [version];
    return TavernPackImportResult(version: version, reused: false);
  }

  @override
  Future<TavernPackVersion?> readGameplayPack(TavernPackVersionRef ref) async =>
      installed.where((version) => version.ref.installedPackId == ref.installedPackId).firstOrNull;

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
  required _Packs tavern,
  List<TavernChatFile> picked = const [],
  Future<List<TavernChatFile>> Function()? picker,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final home = pushRoute ? _Opener(page: const TavernPacksPage()) : const TavernPacksPage();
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
        tavernProvider.overrideWith((ref) => tavern),
        tavernChatPickerProvider.overrideWithValue(picker ?? () async => picked),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _Packs? using,
  List<TavernChatFile> picked = const [],
  Future<List<TavernChatFile>> Function()? picker,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) => _pump(
  tester,
  tavern: using ?? _Packs(),
  picked: picked,
  picker: picker,
  os: os,
  pushRoute: pushRoute,
  failNative: failNative,
);

TavernChatFile _file(String name, int byte) => TavernChatFile(fileName: name, bytes: Uint8List.fromList([byte]));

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

/// NativePageViews' normal flush outlives a brief notice; emit the same row
/// call directly when the assertion must still see that notice.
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

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and navigation', () {
    testWidgets('Android renders title, import, global scope, empty state and withdrawn filter', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernPacksPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernPacks);
      expect(result.views.settingsRow('tavern-packs-import')['title'], zh.tavernPackImport);
      expect(result.views.settingsRow('tavern-packs-global')['title'], zh.tavernPackScopeGlobal);
      expect(result.views.settingsRow('tavern-packs-empty')['title'], zh.tavernPacksEmpty);
      expect(result.views.settingsRow('tavern-packs-empty')['detail'], zh.tavernPacksEmptyNote);
      expect(result.views.settingsRow('tavern-packs-withdrawn')['value'], isFalse);
      expect(
        result.views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-packs-scope')['footer'],
        zh.tavernPacksSubtitle,
      );
    });

    testWidgets('loading waits in place and then renders the empty state', (tester) async {
      final gate = Completer<List<TavernPackVersion>>();
      final result = await _open(tester, using: _Packs()..listGate = gate);
      expect(result.views.settingsRow('tavern-packs-loading')['title'], zh.commonInProgress);
      gate.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-packs-empty')['detail'], zh.tavernPacksEmptyNote);
    });

    testWidgets('a pack list error retries in place with the original error text', (tester) async {
      final tavern = _Packs()..failRead = true;
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-packs-empty')['detail'], contains('pack list failed'));
      expect(result.views.settingsRow('tavern-packs-empty')['detailColor'], isNotNull);
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-packs-refresh');
      expect(result.views.settingsRow('tavern-packs-empty')['detail'], zh.tavernPacksEmptyNote);
    });

    testWidgets('packs group by installed id, show the newest summary and include withdrawn only on request', (
      tester,
    ) async {
      final tavern = _Packs()
        ..installed = [
          _version('alpha', '1'),
          _version('alpha', '2'),
          _version('beta', '1'),
          _version('gamma', '1', removed: true),
        ];
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-packs-pack-0')['title'], 'alpha');
      expect(result.views.settingsRow('tavern-packs-pack-0')['detail'], '${zh.tavernPackVersionCount(2)} · 2');
      expect(result.views.settingsRow('tavern-packs-pack-1')['detail'], '1');
      expect(() => result.views.settingsRow('tavern-packs-pack-2'), throwsA(isA<StateError>()));

      await _tap(tester, result.views, 'tavern-packs-withdrawn', true);
      expect(tavern.listFlags.last, isTrue);
      expect(result.views.settingsRow('tavern-packs-withdrawn')['value'], isTrue);
      expect(result.views.settingsRow('tavern-packs-pack-2')['detail'], zh.tavernPackWithdrawnShort('1'));
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains('i-alpha')));
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains('alpha')));

      await _tap(tester, result.views, 'tavern-packs-pack-0');
      expect(find.byType(TavernPackPage), findsOneWidget);
      expect(tester.widget<TavernPackPage>(find.byType(TavernPackPage)).packRef.packVersion, '2');
    });

    testWidgets('global bindings opens the original scope page', (tester) async {
      final result = await _open(tester);
      await _tap(tester, result.views, 'tavern-packs-global');
      final page = tester.widget<TavernPackBindingsPage>(find.byType(TavernPackBindingsPage));
      expect(page.scope, (kind: TavernGameplayScope.global, targetId: null));
    });
  });

  group('imports', () {
    testWidgets('a reused single file is announced, invalidated and opened', (tester) async {
      final tavern = _Packs();
      tavern.onImport = (_) async {
        final version = _version('alpha', '1');
        tavern.installed = [version];
        return TavernPackImportResult(version: version, reused: true);
      };
      final result = await _open(tester, using: tavern, picked: [_file('same.dshpack', 7)]);
      final before = tavern.listCalls;
      await _tapBrief(tester, result.views, 'tavern-packs-import');
      expect(tavern.imported.single, [7]);
      expect(tavern.listCalls, greaterThan(before));
      expect(find.text(zh.tavernPackAlreadyInstalled('alpha', '1'), skipOffstage: false), findsOneWidget);
      expect(find.byType(TavernPackPage), findsOneWidget);
      expect(tester.widget<TavernPackPage>(find.byType(TavernPackPage)).packRef.packVersion, '1');
    });

    testWidgets('each file gets its own notice and multiple files do not open a pack page', (tester) async {
      final second = Completer<void>();
      final third = Completer<void>();
      final tavern = _Packs();
      tavern.onImport = (bytes) async {
        if (bytes.single == 2) {
          await second.future;
          throw StateError('bad pack\ninternal detail');
        }
        if (bytes.single == 3) await third.future;
        final version = _version(bytes.single == 1 ? 'alpha' : 'beta', '1');
        tavern.installed = [...tavern.installed, version];
        return TavernPackImportResult(version: version, reused: false);
      };
      final result = await _open(
        tester,
        using: tavern,
        picked: [_file('one.dshpack', 1), _file('two.dshpack', 2), _file('three.dshpack', 3)],
      );
      final before = tavern.listCalls;
      await _tapBrief(tester, result.views, 'tavern-packs-import');
      expect(find.text(zh.tavernPackInstalled('alpha', '1')), findsOneWidget);
      second.complete();
      await _settleBrief(tester);
      expect(find.text(zh.tavernImportFileFailed('two.dshpack', 'bad pack')), findsOneWidget);
      third.complete();
      await _settleBrief(tester);
      expect(find.text(zh.tavernPackInstalled('beta', '1')), findsOneWidget);
      expect(tavern.imported.map((bytes) => bytes.single), [1, 2, 3]);
      expect(tavern.listCalls, greaterThan(before));
      expect(find.byType(TavernPackPage), findsNothing);
      expect(result.views.settingsRow('tavern-packs-pack-1')['title'], 'beta');
    });

    testWidgets('busy rejects a duplicate import until the picker answers', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      var calls = 0;
      final result = await _open(
        tester,
        picker: () {
          calls++;
          return picked.future;
        },
      );
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-packs-import');
      expect(calls, 1);
      expect(result.views.settingsRow('tavern-packs-import')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-packs-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-packs-import');
      expect(calls, 1);
      picked.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-packs-import')['enabled'], isTrue);
    });
  });

  group('stale ownership', () {
    testWidgets('host A-B-A retires old import, global and pack closures', (tester) async {
      var picks = 0;
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _open(
        tester,
        using: tavern,
        picker: () async {
          picks++;
          return <TavernChatFile>[];
        },
      );
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-packs-import');
      await _invoke(old, 'tavern-packs-global');
      await _invoke(old, 'tavern-packs-pack-0');
      await _settle(tester);
      expect(picks, 0);
      expect(find.byType(TavernPackBindingsPage), findsNothing);
      expect(find.byType(TavernPackPage), findsNothing);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _open(tester, using: tavern);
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
      await _invoke(old, 'tavern-packs-global');
      await _invoke(old, 'tavern-packs-pack-0');
      await _settle(tester);
      expect(find.byType(TavernPackBindingsPage), findsNothing);
      expect(find.byType(TavernPackPage), findsNothing);
    });

    testWidgets('a replaced pack and an A-B-A catalog round trip cannot revive an old row', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1'), _version('beta', '1')];
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      tavern.installed = [_version('beta', '1')];
      _container(tester).invalidate(tavernPacksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-packs-pack-0');
      tavern.installed = [_version('alpha', '1'), _version('beta', '1')];
      _container(tester).invalidate(tavernPacksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-packs-pack-0');
      await _settle(tester);
      expect(find.byType(TavernPackPage), findsNothing);
    });

    testWidgets('a withdrawn toggle retires the previous filter and row closures', (tester) async {
      var picks = 0;
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _open(
        tester,
        using: tavern,
        picker: () async {
          picks++;
          return <TavernChatFile>[];
        },
      );
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-packs-withdrawn', true);
      final calls = tavern.listFlags.length;
      await _invoke(old, 'tavern-packs-withdrawn', false);
      await _invoke(old, 'tavern-packs-import');
      await _invoke(old, 'tavern-packs-pack-0');
      await _settle(tester);
      expect(result.views.settingsRow('tavern-packs-withdrawn')['value'], isTrue);
      expect(tavern.listFlags.length, calls);
      expect(picks, 0);
      expect(find.byType(TavernPackPage), findsNothing);
    });

    testWidgets('returning from a pack page retires the row closure that opened it', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-packs-pack-0');
      expect(find.byType(TavernPackPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernPackPage))).pop();
      await _settle(tester);
      await _invoke(old, 'tavern-packs-pack-0');
      await _settle(tester);
      expect(find.byType(TavernPackPage), findsNothing);
    });

    testWidgets('a late import receipt after a host round trip neither opens nor announces itself', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs();
      tavern.onImport = (_) async {
        await gate.future;
        final version = _version('alpha', '1');
        tavern.installed = [version];
        return TavernPackImportResult(version: version, reused: false);
      };
      final result = await _open(tester, using: tavern, picked: [_file('late.dshpack', 1)]);
      await _tap(tester, result.views, 'tavern-packs-import');
      expect(tavern.imported, hasLength(1));
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(find.byType(TavernPackPage), findsNothing);
      expect(find.text(zh.tavernPackInstalled('alpha', '1')), findsNothing);
    });

    testWidgets('returning from an unrelated route retires a pending import', (tester) async {
      final gate = Completer<void>();
      final tavern = _Packs()
        ..onImport = (_) async {
          await gate.future;
          throw StateError('late failure');
        };
      final result = await _open(tester, using: tavern, picked: [_file('late.dshpack', 1)]);
      await _tap(tester, result.views, 'tavern-packs-import');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPacksPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      gate.complete();
      await _settle(tester);
      expect(find.textContaining('late failure'), findsNothing);
      expect(result.views.settingsRow('tavern-packs-import')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late picker result and cannot import into a replacement page', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      final tavern = _Packs();
      final result = await _open(tester, using: tavern, picker: () => picked.future, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-packs-import');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernPacksPage), findsNothing);
      picked.complete([_file('late.dshpack', 1)]);
      await _settle(tester);
      expect(tavern.imported, isEmpty);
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
      expect(retry.views.settings!['title'], zh.tavernPacks);

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final tavern = _Packs()..installed = [_version('alpha', '1')];
      final result = await _open(tester, using: tavern, os: 'linux');
      expect(find.byType(TavernPacksPage), findsOneWidget);
      expect(find.byType(NativeTavernPacksPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-packs-import')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-packs-global')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-pack-i-alpha')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-packs-withdrawn')), findsOneWidget);
    });
  });
}
