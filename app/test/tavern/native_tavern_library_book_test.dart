// Android standalone-lorebook entry regressions through the real native
// settings channel. Dart keeps the whole book, writes, child routes and every
// stale-callback fence; non-Android keeps the complete original Flutter page.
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
import 'package:dsh_app/ui/tavern/native_tavern_library_book_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_lorebook_entry_page.dart';
import 'package:dsh_app/ui/tavern/tavern_library_book_page.dart';
import 'package:dsh_app/ui/tavern/tavern_lorebook_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _world =
    '{"entries":{"0":{"uid":0,"key":["码头"],"content":"镇东有个小码头。","order":50,"disable":false},"1":{"uid":1,"key":["灯塔"],"content":"灯塔熄了十年。","order":100,"disable":false,"constant":true}}}';

class _Tavern extends PreviewTavern {
  _Tavern() : super(tick: Duration.zero);

  final events = <String>[];
  final writes = <({String id, Map<String, Object?> json})>[];
  var failRead = false;
  var failWrite = false;
  var applyAfterGate = true;
  Completer<void>? writeGate;

  @override
  Future<Map<String, Object?>?> lorebook(String id) async {
    events.add('read:$id');
    if (failRead) throw StateError('book read failed');
    return super.lorebook(id);
  }

  @override
  Future<List<TavernLorebookSummary>> listLorebooks() async {
    events.add('list');
    return super.listLorebooks();
  }

  @override
  Future<void> putLorebook(String id, Map<String, Object?> json) async {
    events.add('write:$id');
    writes.add((id: id, json: json));
    if (writeGate case final gate?) await gate.future;
    if (failWrite) throw StateError('write refused');
    if (applyAfterGate) await super.putLorebook(id, json);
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
    body: TextButton(
      onPressed: () async {
        returned = false;
        await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => widget.page));
        if (mounted) setState(() => returned = true);
      },
      child: const Text('open-page'),
    ),
  );
}

typedef _Pumped = ({NativePageViews views, _Host host, _Tavern tavern});
typedef _Opened = ({NativePageViews views, _Host host, _Tavern tavern, String bookId});

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<String> _import(WidgetTester tester, _Tavern tavern, String text, String name) async =>
    (await tester.runAsync(() => tavern.importLorebook(text, fileName: name)))!.book.id;

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
  _Tavern? tavern,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  final using = tavern ?? _Tavern();
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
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
        tavernProvider.overrideWith((ref) => using),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, tavern: using);
}

Future<_Opened> _open(
  WidgetTester tester, {
  _Tavern? tavern,
  String text = _world,
  String name = '雨镇.json',
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final using = tavern ?? _Tavern();
  final id = await _import(tester, using, text, name);
  final result = await _pump(
    tester,
    page: TavernLibraryBookPage(bookId: id),
    tavern: using,
    os: os,
    pushRoute: pushRoute,
    failNative: failNative,
  );
  return (views: result.views, host: result.host, tavern: using, bookId: id);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async =>
    Future<void>.sync(() => actions[id]!(value));

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<Map<String, Object?>> _raw(WidgetTester tester, _Tavern tavern, String id) async =>
    (await tester.runAsync(() => tavern.lorebook(id)))!;

Map<String, Object?> _copy(Map<String, Object?> raw) => jsonDecode(jsonEncode(raw)) as Map<String, Object?>;

Future<void> _replace(WidgetTester tester, _Tavern tavern, String id, Map<String, Object?> raw) async {
  await tester.runAsync(() => tavern.putLorebook(id, raw));
  _container(tester).invalidate(tavernLibraryBookProvider(id));
  await _settle(tester);
}

Future<void> _popEntry(WidgetTester tester) async {
  Navigator.of(tester.element(find.byType(NativeTavernLorebookEntryPage))).pop();
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  group('native rendering and writes', () {
    testWidgets('renders the ordered entries, summaries, switches, add and note with stable ids', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernLibraryBookPage), findsOneWidget);
      expect(result.views.settings!['title'], '雨镇');
      final group = result.views.settingsGroups.singleWhere((item) => item['id'] == 'tavern-library-book-entries');
      expect(group['title'], '2 条');
      expect(group['footer'], zh.tavernLibraryBookNote);
      expect(result.views.settingsRow('tavern-library-book-entry-0')['title'], '灯塔');
      expect(result.views.settingsRow('tavern-library-book-entry-0')['detail'], '关键词：灯塔 · 常驻');
      expect(result.views.settingsRow('tavern-library-book-entry-1')['title'], '码头');
      expect(result.views.settingsRow('tavern-library-book-entry-1')['detail'], '关键词：码头');
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['value'], isTrue);
      expect(result.views.settingsRow('tavern-library-book-entry-0-edit')['enabled'], isTrue);
      expect(result.views.settingsRow('tavern-library-book-add')['enabled'], isTrue);
      for (final row in result.views.settingsRows) {
        final id = '${row['id']}';
        expect(id, isNot(contains(result.bookId)));
        expect(id, isNot(contains('灯塔')));
        expect(id, isNot(contains('镇东')));
      }
    });

    testWidgets('an empty book keeps the original empty state and add action', (tester) async {
      final result = await _open(tester, text: '{"entries":{}}', name: '空书.json');
      expect(result.views.settings!['title'], '空书');
      expect(result.views.settingsRow('tavern-library-book-empty-row')['detail'], zh.tavernLorebookStart);
      expect(result.views.settingsRow('tavern-library-book-add')['enabled'], isTrue);
      expect(result.views.settingsGroups.any((group) => group['id'] == 'tavern-library-book-entries'), isFalse);
    });

    testWidgets('a switch updates the whole book once, then refreshes both providers', (tester) async {
      final result = await _open(tester);
      result.tavern.events.clear();
      await _tap(tester, result.views, 'tavern-library-book-entry-0-enabled', false);
      expect(result.tavern.writes, hasLength(1));
      final write = result.tavern.writes.single;
      expect(write.id, result.bookId);
      final entries = write.json['entries']! as Map<String, Object?>;
      expect((entries['1']! as Map<String, Object?>)['disable'], isTrue);
      expect((entries['0']! as Map<String, Object?>)['key'], ['码头']);
      expect(result.tavern.events.take(2), ['read:${result.bookId}', 'write:${result.bookId}']);
      expect(result.tavern.events.skip(2), contains('list'));
      expect(result.tavern.events.skip(2), contains('read:${result.bookId}'));
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['value'], isFalse);
    });

    testWidgets('add and edit push routeIn with the same library home and entry snapshot', (tester) async {
      final result = await _open(tester);
      await _tap(tester, result.views, 'tavern-library-book-add');
      final added = tester.widget<NativeTavernLorebookEntryPage>(find.byType(NativeTavernLorebookEntryPage));
      expect(added.home, isA<TavernLibraryBookHome>());
      expect((added.home as TavernLibraryBookHome).bookId, result.bookId);
      expect(added.entry, isNull);
      await _popEntry(tester);

      await _tap(tester, result.views, 'tavern-library-book-entry-0-edit');
      final edited = tester.widget<NativeTavernLorebookEntryPage>(find.byType(NativeTavernLorebookEntryPage));
      expect((edited.home as TavernLibraryBookHome).bookId, result.bookId);
      expect(edited.entry?.index, 1);
      expect(edited.entry?.entry['keys'], ['灯塔']);
    });

    testWidgets('a write failure stays on the native page with the original save message', (tester) async {
      final tavern = _Tavern()..failWrite = true;
      final result = await _open(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-library-book-entry-0-enabled', false);
      expect(result.views.settingsRow('tavern-library-book-error-row')['title'], zh.commonSaveFailed);
      expect(result.views.settingsRow('tavern-library-book-error-row')['detail'], 'write refused');
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['enabled'], isTrue);
      expect(find.byType(NativeTavernLibraryBookPage), findsOneWidget);
    });
  });

  group('loading and native failure', () {
    testWidgets('a read error retries in place and then renders the book', (tester) async {
      final tavern = _Tavern()..failRead = true;
      final result = await _open(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-library-book-loading')['detail'], contains('book read failed'));
      final old = _actions(tester);
      final reads = tavern.events.where((event) => event.startsWith('read:')).length;
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-library-book-refresh');
      await _settle(tester);
      expect(tavern.events.where((event) => event.startsWith('read:')), hasLength(reads));
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-library-book-refresh');
      expect(result.views.settings!['title'], '雨镇');
      expect(result.views.settingsRow('tavern-library-book-entry-0')['title'], '灯塔');
    });

    testWidgets('native render failure retries in place or cancels to the opener', (tester) async {
      final retry = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], '雨镇');

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });
  });

  group('stale ownership and busy operations', () {
    testWidgets('host A-B-A retires old toggle, add and edit closures', (tester) async {
      final result = await _open(tester);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-library-book-entry-0-enabled', false);
      await _invoke(old, 'tavern-library-book-add');
      await _invoke(old, 'tavern-library-book-entry-0-edit');
      await _settle(tester);
      expect(result.tavern.writes, isEmpty);
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['enabled'], isTrue);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final result = await _open(tester);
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
      await _invoke(old, 'tavern-library-book-entry-0-enabled', false);
      await _invoke(old, 'tavern-library-book-add');
      await _settle(tester);
      expect(result.tavern.writes, isEmpty);
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    });

    testWidgets('book A-B-A retires closures from the first page state', (tester) async {
      final tavern = _Tavern();
      final first = await _import(tester, tavern, _world, '第一本.json');
      final second = await _import(tester, tavern, _world, '第二本.json');
      final selected = ValueNotifier<String>(first);
      addTearDown(selected.dispose);
      final result = await _pump(
        tester,
        tavern: tavern,
        page: ValueListenableBuilder<String>(
          valueListenable: selected,
          builder: (_, id, _) => TavernLibraryBookPage(bookId: id),
        ),
      );
      final old = _actions(tester);
      selected.value = second;
      await _settle(tester);
      expect(result.views.settings!['title'], '第二本');
      selected.value = first;
      await _settle(tester);
      await _invoke(old, 'tavern-library-book-entry-0-enabled', false);
      await _invoke(old, 'tavern-library-book-add');
      await _invoke(old, 'tavern-library-book-entry-0-edit');
      await _settle(tester);
      expect(tavern.writes, isEmpty);
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
      expect(result.views.settings!['title'], '第一本');
    });

    testWidgets('an entry A-B-A document round trip retires old row closures', (tester) async {
      final result = await _open(tester);
      final old = _actions(tester);
      final original = await _raw(tester, result.tavern, result.bookId);
      final changed = _copy(original);
      ((changed['entries']! as Map<String, Object?>)['1']! as Map<String, Object?>)['comment'] = '临时灯塔';
      await _replace(tester, result.tavern, result.bookId, changed);
      expect(result.views.settingsRow('tavern-library-book-entry-0')['title'], '临时灯塔');
      await _replace(tester, result.tavern, result.bookId, _copy(original));
      await _invoke(old, 'tavern-library-book-entry-0-enabled', false);
      await _invoke(old, 'tavern-library-book-entry-0-edit');
      await _settle(tester);
      expect(result.tavern.writes, hasLength(2));
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['value'], isTrue);
    });

    testWidgets('a removed entry or book retires closures instead of opening or writing a replacement', (tester) async {
      final result = await _open(tester);
      final old = _actions(tester);
      final raw = await _raw(tester, result.tavern, result.bookId);
      (raw['entries']! as Map<String, Object?>).remove('1');
      await _replace(tester, result.tavern, result.bookId, raw);
      expect(result.views.settingsRow('tavern-library-book-entry-0')['title'], '码头');
      await _invoke(old, 'tavern-library-book-entry-0-enabled', false);
      await _invoke(old, 'tavern-library-book-entry-0-edit');
      await _settle(tester);
      expect(result.tavern.writes, hasLength(1));
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);

      await tester.runAsync(() => result.tavern.deleteLorebook(result.bookId));
      _container(tester).invalidate(tavernLibraryBookProvider(result.bookId));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-library-book-loading')['detail'], zh.commonFailedTryAgain);
      await _invoke(old, 'tavern-library-book-add');
      await _settle(tester);
      expect(result.tavern.writes, hasLength(1));
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    });

    testWidgets('busy rejects a duplicate switch and add', (tester) async {
      final tavern = _Tavern()..writeGate = Completer<void>();
      final result = await _open(tester, tavern: tavern);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-library-book-entry-0-enabled', false);
      expect(tavern.writes, hasLength(1));
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-library-book-add')['enabled'], isFalse);
      await _invoke(old, 'tavern-library-book-entry-0-enabled', true);
      await _invoke(old, 'tavern-library-book-add');
      await _settle(tester);
      expect(tavern.writes, hasLength(1));
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
      tavern.writeGate!.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-library-book-add')['enabled'], isTrue);
    });

    testWidgets('a late write after a host round trip neither refreshes nor reports an old error', (tester) async {
      final tavern = _Tavern()
        ..writeGate = Completer<void>()
        ..applyAfterGate = false
        ..failWrite = true;
      final result = await _open(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-library-book-entry-0-enabled', false);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      tavern.events.clear();
      tavern.writeGate!.complete();
      await _settle(tester);
      expect(tavern.events, isEmpty);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-library-book-error-row'), isFalse);
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['value'], isTrue);
    });

    testWidgets('a late write cannot refresh or fail a replacement book', (tester) async {
      final tavern = _Tavern()
        ..writeGate = Completer<void>()
        ..applyAfterGate = false
        ..failWrite = true;
      final first = await _import(tester, tavern, _world, '第一本.json');
      final second = await _import(tester, tavern, _world, '第二本.json');
      final selected = ValueNotifier<String>(first);
      addTearDown(selected.dispose);
      final result = await _pump(
        tester,
        tavern: tavern,
        page: ValueListenableBuilder<String>(
          valueListenable: selected,
          builder: (_, id, _) => TavernLibraryBookPage(bookId: id),
        ),
      );
      await _tap(tester, result.views, 'tavern-library-book-entry-0-enabled', false);
      selected.value = second;
      await _settle(tester);
      tavern.events.clear();
      tavern.writeGate!.complete();
      await _settle(tester);
      expect(tavern.events, isEmpty);
      expect(tavern.writes, hasLength(1));
      expect(result.views.settings!['title'], '第二本');
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-library-book-error-row'), isFalse);
      expect(result.views.settingsRow('tavern-library-book-entry-0-enabled')['value'], isTrue);
    });

    testWidgets('unmount ignores a late write result', (tester) async {
      final tavern = _Tavern()
        ..writeGate = Completer<void>()
        ..applyAfterGate = false;
      final result = await _open(tester, tavern: tavern, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-library-book-entry-0-enabled', false);
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernLibraryBookPage), findsNothing);
      tavern.events.clear();
      tavern.writeGate!.complete();
      await _settle(tester);
      expect(tavern.events, isEmpty);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final result = await _open(tester, os: 'linux');
    expect(find.byType(TavernLibraryBookPage), findsOneWidget);
    expect(find.byType(NativeTavernLibraryBookPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-library-book')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-library-entry-0')), findsOneWidget);
    expect(find.text('灯塔'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tavern-library-book-add')));
    await tester.pumpAndSettle();
    expect(find.byType(TavernLorebookEntryPage), findsOneWidget);
    expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    expect(find.byKey(const ValueKey('tavern-lore-name')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-lore-save')), findsOneWidget);
    expect(result.views.settings, isNull);
  });
}
