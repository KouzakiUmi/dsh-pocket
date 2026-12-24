// Android standalone-lorebook library regressions through the real native
// settings/action channels. Dart keeps all books, bindings, imports, exports,
// deletes and stale-callback fences. Non-Android keeps the complete Flutter
// list; Android never falls back to it when the native viewport fails.
import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_lorebooks_page.dart';
import 'package:dsh_app/ui/tavern/tavern_chat_files.dart';
import 'package:dsh_app/ui/tavern/tavern_library_book_page.dart';
import 'package:dsh_app/ui/tavern/tavern_lorebooks_page.dart';
import 'package:dsh_app/ui/tavern/tavern_report_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _world =
    '{"entries":{"0":{"uid":0,"key":["雨镇"],"content":"镇上的雨下了三天。"},"1":{"uid":1,"key":["地下室"],"content":"地下室锁着。"}}}';

TavernChatFile _file(String name, String text) =>
    TavernChatFile(fileName: name, bytes: Uint8List.fromList(utf8.encode(text)));

class _Lorebooks extends PreviewTavern {
  _Lorebooks() : super(tick: Duration.zero);

  var listCalls = 0;
  var failRead = false;
  var failBind = false;
  var failExport = false;
  var failDelete = false;
  final imported = <String>[];
  final binds = <List<String>>[];
  final calls = <String>[];
  Completer<void>? bindGate;
  Completer<void>? exportGate;
  Completer<void>? deleteGate;

  @override
  Future<List<TavernLorebookSummary>> listLorebooks() async {
    listCalls++;
    if (failRead) throw StateError('lorebook list failed');
    return super.listLorebooks();
  }

  @override
  Future<TavernLorebookImportResult> importLorebook(String text, {String? fileName}) {
    imported.add(fileName ?? '');
    calls.add('import:${fileName ?? ''}');
    return super.importLorebook(text, fileName: fileName);
  }

  @override
  Future<void> bindLorebooks(
    List<String> ids, {
    WorldInfoSource source = WorldInfoSource.global,
    String? chatId,
    String? characterId,
    String? personaId,
  }) async {
    binds.add([...ids]);
    calls.add('bind:${ids.join(',')}');
    if (bindGate case final gate?) await gate.future;
    if (failBind) throw StateError('bind refused');
    await super.bindLorebooks(ids, source: source, chatId: chatId, characterId: characterId, personaId: personaId);
  }

  @override
  Future<String> exportLorebook(String id) async {
    calls.add('export:$id');
    if (exportGate case final gate?) await gate.future;
    if (failExport) throw StateError('export refused');
    return super.exportLorebook(id);
  }

  @override
  Future<void> deleteLorebook(String id) async {
    calls.add('delete:$id');
    if (deleteGate case final gate?) await gate.future;
    if (failDelete) throw StateError('delete refused');
    await super.deleteLorebook(id);
  }
}

class _Asked extends _Lorebooks {
  final asked = <(TavernImportKind, String)>[];

  @override
  Future<TavernImportReport?> readImportReport(TavernImportKind kind, String assetId) async {
    asked.add((kind, assetId));
    return null;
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

typedef _Pumped = ({NativePageViews views, _Host host, _Lorebooks tavern, List<List<TavernChatFile>> shared});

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

Future<_Pumped> _open(
  WidgetTester tester, {
  _Lorebooks? using,
  bool imported = false,
  List<TavernChatFile> picked = const [],
  Future<List<TavernChatFile>> Function()? picker,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final tavern = using ?? _Lorebooks();
  if (imported) {
    await tester.runAsync(() => tavern.importLorebook(_world, fileName: '雨镇.json'));
  }
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final shared = <List<TavernChatFile>>[];
  final home = pushRoute ? _Opener(page: const TavernLorebooksPage()) : const TavernLorebooksPage();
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
        tavernChatSinkProvider.overrideWithValue((files) async => shared.add(files)),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, tavern: tavern, shared: shared);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage, skipOffstage: false)).data.actions,
    );

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async =>
    Future<void>.sync(() => actions[id]!(value));

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

/// NativePageViews' normal flush outlives a brief import notice.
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

Future<void> _pickAction(WidgetTester tester, NativePageViews views, String item, String action) async {
  await _tap(tester, views, item);
  expect(find.byType(NativeActionPanel), findsOneWidget);
  await views.actionPick(action);
  await _settle(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

Future<List<TavernLorebookSummary>> _books(WidgetTester tester, _Lorebooks tavern) async =>
    (await tester.runAsync(() => tavern.listLorebooks()))!;

Future<List<Object?>?> _global(WidgetTester tester, _Lorebooks tavern) async =>
    ((await tester.runAsync(() => tavern.readSettings()))['lorebooks'] as Map<String, Object?>?)?['global']
        as List<Object?>?;

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  group('native rendering and imports', () {
    testWidgets('renders the title, import and empty state with stable positional ids', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernLorebooksPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernLorebooks);
      expect(result.views.settingsRow('tavern-lorebooks-import')['title'], zh.tavernLorebookImport);
      expect(result.views.settingsRow('tavern-lorebooks-empty')['title'], zh.tavernLorebooksEmpty);
      expect(result.views.settingsRow('tavern-lorebooks-empty')['detail'], zh.tavernLorebooksEmptyMessage);
      expect(result.views.settingsRows.map((row) => row['id']), everyElement(isNot(contains('book-0'))));
    });

    testWidgets('an imported book shows its name, entry count and global state', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      final book = (await _books(tester, tavern)).single;
      await tester.runAsync(() => tavern.bindLorebooks([book.id]));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['title'], '雨镇');
      expect(
        result.views.settingsRow('tavern-lorebooks-book-0')['detail'],
        '${zh.tavernLorebookEntries(2)} · ${zh.tavernLorebookGlobal}',
      );
      expect(result.views.settingsRows.map((row) => row['id']), everyElement(isNot(contains(book.id))));
    });

    testWidgets('import keeps its notice and invalidates the list', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, picked: [_file('雨镇.json', _world)]);
      final before = tavern.listCalls;
      await _tapBrief(tester, result.views, 'tavern-lorebooks-import');
      expect(tavern.imported, ['雨镇.json']);
      expect((await _books(tester, tavern)).single.name, '雨镇');
      expect(tavern.listCalls, greaterThan(before));
      expect(find.text('已导入「雨镇」，2 条'), findsOneWidget);
      expect(result.views.settingsRow('tavern-lorebooks-book-0'), isNotNull);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lorebooks-empty'), isFalse);
    });

    testWidgets('a non-lorebook keeps the original import failure text', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, picked: [_file('预设.json', '{"temperature":1}')]);
      await _tapBrief(tester, result.views, 'tavern-lorebooks-import');
      expect(await _books(tester, tavern), isEmpty);
      expect(find.textContaining('没能导入'), findsOneWidget);
      expect(result.views.settingsRow('tavern-lorebooks-empty')['detail'], zh.tavernLorebooksEmptyMessage);
    });

    testWidgets('multiple picked files import in order and each keeps its file name', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, picked: [_file('甲.json', _world), _file('乙.json', _world)]);
      await _tapBrief(tester, result.views, 'tavern-lorebooks-import');
      expect(tavern.imported, ['甲.json', '乙.json']);
      expect((await _books(tester, tavern)).map((book) => book.name), ['甲', '乙']);
      expect(result.views.settingsRow('tavern-lorebooks-book-1')['title'], '乙');
    });

    testWidgets('a load error retries in place and then renders the list', (tester) async {
      final tavern = _Lorebooks()..failRead = true;
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-lorebooks-loading')['detail'], contains('lorebook list failed'));
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-lorebooks-refresh');
      expect(result.views.settingsRow('tavern-lorebooks-empty')['detail'], zh.tavernLorebooksEmptyMessage);
    });
  });

  group('global bindings and item actions', () {
    testWidgets('global bind and unbind preserve order and refresh the summary', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      final first = (await _books(tester, tavern)).single;
      await tester.runAsync(() => tavern.importLorebook(_world, fileName: '第二本.json'));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);
      final books = await _books(tester, tavern);
      final second = books.last;
      await tester.runAsync(() => tavern.bindLorebooks([second.id]));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);

      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookBindGlobal);
      expect(await _global(tester, tavern), [second.id, first.id]);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['detail'], contains(zh.tavernLorebookGlobal));
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookUnbindGlobal);
      expect(await _global(tester, tavern), [second.id]);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['detail'], zh.tavernLorebookEntries(2));
    });

    testWidgets('actions keep their original order and open the entries and report helpers', (tester) async {
      final tavern = _Asked();
      final result = await _open(tester, using: tavern, imported: true);
      final book = (await _books(tester, tavern)).single;
      await _tap(tester, result.views, 'tavern-lorebooks-book-0');
      expect(result.views.actionRows().map((row) => row['label']), [
        zh.tavernLibraryBookOpen,
        zh.tavernLorebookBindGlobal,
        zh.tavernReport,
        zh.tavernLorebookExport,
        zh.tavernLorebookDelete,
      ]);
      await result.views.actionPick(zh.tavernLibraryBookOpen);
      await _settle(tester);
      expect(find.byType(TavernLibraryBookPage), findsOneWidget);
      final raw = jsonDecode(_world) as Map<String, Object?>;
      (raw['entries'] as Map)['2'] = {
        'uid': 2,
        'key': ['灯塔'],
        'content': '灯塔熄了十年。',
      };
      await tester.runAsync(() => tavern.putLorebook(book.id, raw));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);
      expect(find.byType(TavernLibraryBookPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernLibraryBookPage))).pop();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['detail'], zh.tavernLorebookEntries(3));

      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernReport);
      expect(find.byType(TavernImportReportPage), findsOneWidget);
      expect(tavern.asked, contains((TavernImportKind.lorebook, book.id)));
    });

    testWidgets('export hands over the exact source under the lorebook file name', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookExport);
      expect(result.shared.single.single.fileName, '雨镇.json');
      expect(jsonDecode(utf8.decode(result.shared.single.single.bytes)), jsonDecode(_world));
    });

    testWidgets('delete cancellation keeps the book; confirmation unbinds before deleting', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      final book = (await _books(tester, tavern)).single;
      await tester.runAsync(() => tavern.bindLorebooks([book.id]));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);
      tavern.calls.clear();

      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookDelete);
      expect(find.text('删除世界书「雨镇」？'), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
      await _settle(tester);
      expect((await _books(tester, tavern)).single.id, book.id);
      expect(tavern.calls, isEmpty);

      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      expect(tavern.calls, ['bind:', 'delete:${book.id}']);
      expect(await _books(tester, tavern), isEmpty);
      expect(await _global(tester, tavern), isEmpty);
      expect(result.views.settingsRow('tavern-lorebooks-empty')['detail'], zh.tavernLorebooksEmptyMessage);
    });

    testWidgets('bind, export and delete failures stay on the native page with their failure text', (tester) async {
      final tavern = _Lorebooks()..failBind = true;
      var result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookBindGlobal);
      expect(result.views.settingsRow('tavern-lorebooks-error-row')['title'], zh.commonSaveFailed);
      expect(result.views.settingsRow('tavern-lorebooks-error-row')['detail'], 'bind refused');

      tavern.failBind = false;
      tavern.failExport = true;
      result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookExport);
      expect(result.views.settingsRow('tavern-lorebooks-error-row')['detail'], 'export refused');
      expect(result.shared, isEmpty);

      tavern.failExport = false;
      tavern.failDelete = true;
      result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-lorebooks-error-row')['detail'], 'delete refused');
      expect(await _books(tester, tavern), hasLength(1));
    });
  });

  group('stale ownership and busy operations', () {
    testWidgets('host A-B-A retires old import and item closures', (tester) async {
      var picks = 0;
      final result = await _open(
        tester,
        imported: true,
        picker: () async {
          picks++;
          return [];
        },
      );
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-lorebooks-import');
      await _invoke(old, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(picks, 0);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final result = await _open(tester, imported: true);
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
      await _invoke(old, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('a changed book retires old rows and closes an old action sheet', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-lorebooks-book-0');
      final channel = result.views.actionChannel;
      final revision = result.views.action!['revision'] as int;
      await tester.runAsync(() => tavern.importLorebook(_world, fileName: '新书.json'));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      await result.views.actionPick(zh.tavernLibraryBookOpen, channel: channel, revision: revision);
      await _settle(tester);
      expect(find.byType(TavernLibraryBookPage), findsNothing);
      await _invoke(old, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('a changed global binding retires the previous row closure', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      final book = (await _books(tester, tavern)).single;
      final old = _actions(tester);
      await tester.runAsync(() => tavern.bindLorebooks([book.id]));
      _container(tester).invalidate(tavernLorebooksProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['detail'], contains(zh.tavernLorebookGlobal));
    });

    testWidgets('busy rejects a second picker and disables every mutation row', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      var calls = 0;
      final result = await _open(
        tester,
        imported: true,
        picker: () {
          calls++;
          return picked.future;
        },
      );
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-lorebooks-import');
      expect(calls, 1);
      expect(result.views.settingsRow('tavern-lorebooks-import')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-lorebooks-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-lorebooks-import');
      expect(calls, 1);
      picked.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-lorebooks-import')['enabled'], isTrue);
    });

    testWidgets('busy rejects duplicate bind, export and delete writes', (tester) async {
      final tavern = _Lorebooks()..bindGate = Completer<void>();
      var result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookBindGlobal);
      final oldBind = _actions(tester);
      await _invoke(oldBind, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(tavern.binds, hasLength(1));
      tavern.bindGate!.complete();
      await _settle(tester);

      tavern.exportGate = Completer<void>();
      result = await _open(tester, using: tavern);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookExport);
      final oldExport = _actions(tester);
      await _invoke(oldExport, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(tavern.calls.where((call) => call.startsWith('export:')), hasLength(1));
      tavern.exportGate!.complete();
      await _settle(tester);

      tavern.deleteGate = Completer<void>();
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      final oldDelete = _actions(tester);
      await _invoke(oldDelete, 'tavern-lorebooks-book-0');
      await _settle(tester);
      expect(tavern.calls.where((call) => call.startsWith('delete:')), hasLength(1));
      tavern.deleteGate!.complete();
      await _settle(tester);
    });

    testWidgets('a late export after a host round trip neither shares nor reports an old error', (tester) async {
      final tavern = _Lorebooks()..exportGate = Completer<void>();
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookExport);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      tavern.failExport = true;
      tavern.exportGate!.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lorebooks-error-row'), isFalse);
    });

    testWidgets('returning from an unrelated route retires a pending export', (tester) async {
      final tavern = _Lorebooks()..exportGate = Completer<void>();
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookExport);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernLorebooksPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      tavern.exportGate!.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(result.views.settingsRow('tavern-lorebooks-book-0')['enabled'], isTrue);
    });

    testWidgets('a host change closes an old delete confirmation without deleting the book', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-lorebooks-book-0', zh.tavernLorebookDelete);
      expect(find.byType(AlertDialog), findsOneWidget);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(await _books(tester, tavern), hasLength(1));
      expect(tavern.calls.any((call) => call.startsWith('delete:')), isFalse);
    });

    testWidgets('unmount ignores a late picker result and cannot import into a replacement page', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, picker: () => picked.future, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-lorebooks-import');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernLorebooksPage), findsNothing);
      picked.complete([_file('迟到.json', _world)]);
      await _settle(tester);
      expect(await _books(tester, tavern), isEmpty);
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
      expect(retry.views.settings!['title'], zh.tavernLorebooks);

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter list and no native viewport', (tester) async {
      final tavern = _Lorebooks();
      final result = await _open(tester, using: tavern, imported: true, os: 'linux');
      final book = (await _books(tester, tavern)).single;
      expect(find.byType(TavernLorebooksPage), findsOneWidget);
      expect(find.byType(NativeTavernLorebooksPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-lorebook-import')), findsOneWidget);
      expect(find.byKey(ValueKey('tavern-lorebook-${book.id}')), findsOneWidget);
      expect(find.text('雨镇'), findsWidgets);
      expect(find.text('2 条'), findsOneWidget);
    });
  });
}
