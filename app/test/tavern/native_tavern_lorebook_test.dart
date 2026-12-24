// Android world-book list and editor regressions. The real native settings
// channel is exercised through NativePageViews; Dart keeps all book state.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_lorebook_entry_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_lorebook_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_lorebook_test_page.dart';
import 'package:dsh_app/ui/tavern/tavern_library_book_page.dart';
import 'package:dsh_app/ui/tavern/tavern_lorebook_page.dart';
import 'package:dsh_app/ui/tavern/tavern_lorebook_test_page.dart';
import 'package:dsh_app/ui/tavern/tavern_message_edit_page.dart';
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

const _character = 'sample-innkeeper';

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

class _ReadFailing extends PreviewTavern {
  _ReadFailing() : super(tick: Duration.zero);

  bool fail = true;

  @override
  Future<Map<String, Object?>?> characterFields(String characterId) async {
    if (fail) throw StateError('book read failed');
    return super.characterFields(characterId);
  }
}

class _WriteFailing extends PreviewTavern {
  _WriteFailing() : super(tick: Duration.zero);

  @override
  Future<TavernCharacter> updateCharacterBookEntry(String characterId, int index, Map<String, Object?> fields) =>
      Future.error(StateError('write refused'));
}

class _DeleteFailing extends PreviewTavern {
  _DeleteFailing() : super(tick: Duration.zero);

  @override
  Future<TavernCharacter> deleteCharacterBookEntry(String characterId, int index) =>
      Future.error(StateError('delete refused'));
}

class _Gated extends PreviewTavern {
  _Gated() : super(tick: Duration.zero);

  final gate = Completer<void>();
  bool hold = true;
  var calls = 0;

  @override
  Future<TavernCharacter> updateCharacterBookEntry(String characterId, int index, Map<String, Object?> fields) async {
    calls++;
    if (hold) await gate.future;
    return super.updateCharacterBookEntry(characterId, index, fields);
  }
}

/// A result already in flight when its page is retired. It reports the current
/// character without applying the old patch, as a cancelled/stale receipt.
class _LateWrite extends PreviewTavern {
  _LateWrite() : super(tick: Duration.zero);

  final gate = Completer<void>();
  var calls = 0;

  @override
  Future<TavernCharacter> updateCharacterBookEntry(String characterId, int index, Map<String, Object?> fields) async {
    calls++;
    await gate.future;
    return (await super.character(characterId))!;
  }
}

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
  PreviewTavern? tavern,
  String os = 'android',
  bool pushRoute = false,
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
      home: pushRoute ? _Opener(page: page) : page,
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        tavernProvider.overrideWith((ref) => tavern ?? PreviewTavern(tick: Duration.zero)),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<_Pumped> _openList(
  WidgetTester tester, {
  PreviewTavern? tavern,
  String characterId = _character,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) => _pump(
  tester,
  page: TavernLorebookPage(characterId: characterId),
  tavern: tavern,
  os: os,
  pushRoute: pushRoute,
  failNative: failNative,
);

Future<TavernBookEntry> _entry(WidgetTester tester, PreviewTavern tavern, [String characterId = _character]) async {
  final fields = (await tester.runAsync(() => tavern.characterFields(characterId)))!;
  final book = fields['character_book'] as Map;
  final entries = <TavernBookEntry>[
    for (final (index, raw) in (book['entries'] as List).indexed)
      if (raw is Map<String, Object?>) (index: index, entry: raw),
  ]..sort(tavernCompareBookEntries);
  return entries.first;
}

Future<_Pumped> _openEntry(
  WidgetTester tester, {
  required PreviewTavern tavern,
  TavernBookEntry? entry,
  bool pushRoute = true,
  bool failNative = false,
}) async {
  final target = entry ?? await _entry(tester, tavern);
  final result = await _pump(
    tester,
    page: TavernLorebookEntryPage(home: TavernCardBookHome(_character), entry: target),
    tavern: tavern,
    pushRoute: pushRoute,
    failNative: failNative,
  );
  if (pushRoute) await _openPushed(tester);
  return result;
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

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<Map<String, Object?>> _raw(WidgetTester tester, PreviewTavern tavern) async =>
    (await tester.runAsync(() => tavern.characterFields(_character)))!;

Future<List<Map<String, Object?>>> _entries(WidgetTester tester, PreviewTavern tavern) async {
  final book = (await _raw(tester, tavern))['character_book'] as Map;
  return (book['entries'] as List).cast<Map<String, Object?>>();
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  group('native list', () {
    testWidgets('renders the ordered book, summaries, switches, add and test actions', (tester) async {
      final result = await _openList(tester);
      expect(find.byType(NativeTavernLorebookPage), findsOneWidget);
      expect(result.views.settings!['title'], '雨镇');
      expect(result.views.settingsGroups.singleWhere((g) => g['id'] == 'tavern-lorebook-entries')['title'], '2 条');
      expect(result.views.settingsRow('tavern-lorebook-0')['title'], '地下室');
      expect(result.views.settingsRow('tavern-lorebook-0')['detail'], '关键词：地下室、酒窖');
      expect(result.views.settingsRow('tavern-lorebook-1')['detail'], contains('常驻'));
      expect(result.views.settingsRow('tavern-lorebook-toggle-0')['value'], isTrue);
      expect(result.views.settingsRow('tavern-lorebook-edit-0')['enabled'], isTrue);
      expect(result.views.settingsRow('tavern-lorebook-add')['enabled'], isTrue);
      expect(result.views.settingsRow('tavern-lorebook-test')['enabled'], isTrue);
      expect(result.views.settingsRows.map((row) => row['id']), everyElement(isNot(contains('sample-innkeeper'))));
    });

    testWidgets('a switch writes only enabled and refreshes the row', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _openList(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-lorebook-toggle-0', false);
      final entries = await _entries(tester, tavern);
      final cellar = entries.firstWhere((e) => '${e['keys']}'.contains('地下室'));
      expect(cellar['enabled'], isFalse);
      expect(cellar['content'], '旅店地下室名义上是酒窖，钥匙只有林晚有。');
      expect(result.views.settingsRow('tavern-lorebook-toggle-0')['value'], isFalse);
    });

    testWidgets('an empty card keeps the empty state and add, but offers no test', (tester) async {
      final result = await _openList(tester, characterId: 'sample-navigator');
      expect(result.views.settingsRow('tavern-lorebook-empty-row')['detail'], zh.tavernLorebookStart);
      expect(result.views.settingsRow('tavern-lorebook-add')['enabled'], isTrue);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lorebook-test'), isFalse);
      expect(result.views.settings!['filter'], isNull);
    });

    testWidgets('the native list pushes the native test page', (tester) async {
      final result = await _openList(tester);
      await _tap(tester, result.views, 'tavern-lorebook-test');
      expect(find.byType(TavernLorebookTestPage), findsOneWidget);
      expect(find.byType(NativeTavernLorebookTestPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernLoreTestTitle);
      expect(result.views.settingsRow('tavern-lore-test-input')['enabled'], isTrue);
    });
  });

  group('native editor', () {
    testWidgets('shows every original field and saves name, keys and multiline content', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _openEntry(tester, tavern: tavern);
      expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernLorebookEntryEdit);
      expect(result.views.settingsRow('tavern-entry-name')['value'], '地下室');
      expect(result.views.settingsRow('tavern-entry-keys')['value'], '地下室，酒窖');
      expect(result.views.settingsRow('tavern-entry-content')['detail'], '旅店地下室名义上是酒窖，钥匙只有林晚有。');
      expect(result.views.settingsRow('tavern-entry-enabled')['value'], isTrue);
      expect(result.views.settingsRow('tavern-entry-order')['value'], '100');
      expect(result.views.settingsRow('tavern-entry-position-0')['value'], isTrue);
      expect(result.views.settingsRow('tavern-entry-chance')['value'], '100');

      await _tap(tester, result.views, 'tavern-entry-name', '地窖');
      await _tap(tester, result.views, 'tavern-entry-keys', '地窖, 酒窖, 钥匙');
      await _tap(tester, result.views, 'tavern-entry-content');
      expect(find.byType(TavernMessageEditPage), findsOneWidget);
      await tester.enterText(find.byKey(const ValueKey('tavern-message-field')), '地下室锁着。\n钥匙挂在林晚腰上。');
      await tester.tap(find.byKey(const ValueKey('tavern-message-save')));
      await _settle(tester);
      await _tap(tester, result.views, 'tavern-entry-save');

      final entries = await _entries(tester, tavern);
      final cellar = entries.firstWhere((e) => '${e['keys']}'.contains('钥匙'));
      expect(cellar['comment'], '地窖');
      expect(cellar['keys'], ['地窖', '酒窖', '钥匙']);
      expect(cellar['content'], '地下室锁着。\n钥匙挂在林晚腰上。');
      expect(cellar['insertion_order'], 100);
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    });

    testWidgets('position, depth, role, logic, chance, case and whole-word fields keep ST semantics', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _openEntry(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-entry-position-2');
      expect(result.views.settingsRow('tavern-entry-depth')['value'], '4');
      await _tap(tester, result.views, 'tavern-entry-depth', '101');
      expect(result.views.settingsRow('tavern-entry-depth')['value'], '4');
      await _tap(tester, result.views, 'tavern-entry-depth', '5');
      await _tap(tester, result.views, 'tavern-entry-role-1');
      await _tap(tester, result.views, 'tavern-entry-secondary', '守门人');
      await _tap(tester, result.views, 'tavern-entry-logic-2');
      await _tap(tester, result.views, 'tavern-entry-chance', '95');
      await _tap(tester, result.views, 'tavern-entry-case-1');
      await _tap(tester, result.views, 'tavern-entry-whole-2');
      await _tap(tester, result.views, 'tavern-entry-save');

      final entries = await _entries(tester, tavern);
      final cellar = entries.firstWhere((e) => '${e['keys']}'.contains('地下室'));
      final ext = cellar['extensions']! as Map<String, Object?>;
      expect(cellar['position'], 'after_char');
      expect((ext['position'], ext['depth'], ext['role'], ext['selectiveLogic']), (4, 5, 1, 2));
      expect(
        (ext['probability'], ext['useProbability'], ext['case_sensitive'], ext['match_whole_words']),
        (95, true, true, false),
      );
      expect(cellar['secondary_keys'], ['守门人']);
      expect(cellar['selective'], isTrue);
    });

    testWidgets('an ST-only position is shown and can be changed', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final entry = await _entry(tester, tavern);
      await tester.runAsync(
        () => tavern.updateCharacterBookEntry(_character, entry.index, {
          'extensions': {'position': 5},
        }),
      );
      final result = await _openEntry(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-entry-position-3')['title'], zh.tavernLorePosExampleTop);
      expect(result.views.settingsRow('tavern-entry-position-3')['value'], isTrue);
      await _tap(tester, result.views, 'tavern-entry-position-1');
      await _tap(tester, result.views, 'tavern-entry-save');
      final cellar = (await _entries(tester, tavern)).firstWhere((e) => '${e['keys']}'.contains('地下室'));
      expect((cellar['extensions']! as Map)['position'], 1);
    });

    testWidgets('add saves a complete new entry; delete confirms and removes it', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _openList(tester, tavern: tavern);
      await _tap(tester, result.views, 'tavern-lorebook-add');
      expect(result.views.settings!['title'], zh.tavernLorebookEntryNew);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-entry-delete'), isFalse);
      await _tap(tester, result.views, 'tavern-entry-name', '码头');
      await _tap(tester, result.views, 'tavern-entry-keys', '码头, 船');
      await _tap(tester, result.views, 'tavern-entry-content');
      await tester.enterText(find.byKey(const ValueKey('tavern-message-field')), '镇东有个小码头。');
      await tester.tap(find.byKey(const ValueKey('tavern-message-save')));
      await _settle(tester);
      await _tap(tester, result.views, 'tavern-entry-save');
      var entries = await _entries(tester, tavern);
      expect(entries, hasLength(3));
      expect(entries.last['keys'], ['码头', '船']);
      expect(entries.last['content'], '镇东有个小码头。');
      expect(entries.last['enabled'], isTrue);

      await _tap(tester, result.views, 'tavern-lorebook-edit-1');
      await _tap(tester, result.views, 'tavern-entry-delete');
      expect(find.text('删除条目「码头」？'), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, '删除'));
      await _settle(tester);
      entries = await _entries(tester, tavern);
      expect(entries, hasLength(2));
      expect(result.views.settingsRow('tavern-lorebook-1')['title'], '常驻');
    });

    testWidgets('save and delete failures keep the editor and use the original messages', (tester) async {
      final failing = _WriteFailing();
      final result = await _openEntry(tester, tavern: failing);
      await _tap(tester, result.views, 'tavern-entry-name', '仍保存失败');
      await _tap(tester, result.views, 'tavern-entry-save');
      expect(result.views.settingsRow('tavern-entry-error-row')['detail'], zh.commonSaveFailed);
      expect(result.views.settingsRow('tavern-entry-save')['enabled'], isTrue);
      expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);

      final deleting = _DeleteFailing();
      final deleted = await _openEntry(tester, tavern: deleting);
      await _tap(tester, deleted.views, 'tavern-entry-delete');
      await tester.tap(find.widgetWithText(TextButton, '删除'));
      await _settle(tester);
      expect(find.text(zh.commonSaveFailed), findsWidgets);
      expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);
    });

    testWidgets('busy rejects a duplicate save', (tester) async {
      final gated = _Gated();
      final result = await _openEntry(tester, tavern: gated);
      await _tap(tester, result.views, 'tavern-entry-name', '只写一次');
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-entry-save');
      expect(gated.calls, 1);
      expect(result.views.settingsRow('tavern-entry-save')['enabled'], isFalse);
      await Future<void>.sync(() => old['tavern-entry-save']!(true));
      expect(gated.calls, 1);
      gated.gate.complete();
      await _settle(tester);
    });

    testWidgets('the editor also pushes the native test page', (tester) async {
      final result = await _openEntry(tester, tavern: PreviewTavern(tick: Duration.zero));
      await _tap(tester, result.views, 'tavern-entry-test');
      expect(find.byType(TavernLorebookTestPage), findsOneWidget);
      expect(find.byType(NativeTavernLorebookTestPage), findsOneWidget);
    });

    testWidgets('a library home edits in its own stored shape', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final imported = (await tester.runAsync(
        () => tavern.importLorebook('{"entries":[{"keys":["雨"],"content":"雨下了三天。"}]}', fileName: '雨.json'),
      ))!;
      final raw = (await tester.runAsync(() => tavern.lorebook(imported.book.id)))!;
      final TavernBookEntry entry = (index: 0, entry: (raw['entries'] as List).first as Map<String, Object?>);
      final result = await _pump(
        tester,
        tavern: tavern,
        page: TavernLorebookEntryPage(home: TavernLibraryBookHome(imported.book.id), entry: entry),
        pushRoute: true,
      );
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-entry-keys', '雨，雪');
      await _tap(tester, result.views, 'tavern-entry-save');
      final saved = (await tester.runAsync(() => tavern.lorebook(imported.book.id)))!;
      expect(((saved['entries'] as List).first as Map)['keys'], ['雨', '雪']);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-entry-test'), isFalse);
    });
  });

  group('errors and native failure', () {
    testWidgets('a read error retries in place and then renders the book', (tester) async {
      final tavern = _ReadFailing();
      final result = await _openList(tester, tavern: tavern);
      expect(result.views.settingsRow('tavern-lorebook-loading')['detail'], contains('book read failed'));
      tavern.fail = false;
      await _tap(tester, result.views, 'tavern-lorebook-refresh');
      expect(result.views.settings!['title'], '雨镇');
    });

    testWidgets('native render failure retries in place or cancels to the opener', (tester) async {
      final retry = await _openList(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], '雨镇');

      final cancel = await _openList(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('the editor native failure also retries and cancels without a Flutter fallback', (tester) async {
      final retry = await _openEntry(
        tester,
        tavern: PreviewTavern(tick: Duration.zero),
        pushRoute: true,
        failNative: true,
      );
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], zh.tavernLorebookEntryEdit);

      final cancel = await _openEntry(
        tester,
        tavern: PreviewTavern(tick: Duration.zero),
        pushRoute: true,
        failNative: true,
      );
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    });
  });

  group('stale ownership', () {
    testWidgets('host A-B-A retires old list and editor callbacks', (tester) async {
      final gated = _Gated();
      final list = await _openList(tester, tavern: gated);
      final oldList = _actions(tester);
      list.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      list.host.switchTo(HostRef.local);
      await _settle(tester);
      await Future<void>.sync(() => oldList['tavern-lorebook-toggle-0']!(false));
      expect(gated.calls, 0);
      expect(list.views.settingsRow('tavern-lorebook-toggle-0')['enabled'], isTrue);

      final editor = await _openEntry(tester, tavern: gated);
      final oldEditor = _actions(tester);
      editor.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      editor.host.switchTo(HostRef.local);
      await _settle(tester);
      await Future<void>.sync(() => oldEditor['tavern-entry-name']!('旧主机'));
      await Future<void>.sync(() => oldEditor['tavern-entry-save']!(true));
      expect(gated.calls, 0);
      expect(editor.views.settingsRow('tavern-entry-name')['value'], '地下室');
      expect(editor.views.settingsRow('tavern-entry-save')['enabled'], isTrue);
    });

    testWidgets('connection A-B-A retires callbacks even when no client returns', (tester) async {
      final gated = _Gated();
      final result = await _openEntry(tester, tavern: gated);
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
      await Future<void>.sync(() => old['tavern-entry-name']!('旧连接'));
      await Future<void>.sync(() => old['tavern-entry-save']!(true));
      expect(gated.calls, 0);
      expect(result.views.settingsRow('tavern-entry-name')['value'], '地下室');
    });

    testWidgets('an entry A-B-A document round trip retires old list callbacks', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final entry = await _entry(tester, tavern);
      final result = await _openList(tester, tavern: tavern);
      final old = _actions(tester);
      await tester.runAsync(() => tavern.updateCharacterBookEntry(_character, entry.index, {'comment': '临时名字'}));
      await _settle(tester);
      await tester.runAsync(() => tavern.updateCharacterBookEntry(_character, entry.index, {'comment': '地下室'}));
      await _settle(tester);
      await Future<void>.sync(() => old['tavern-lorebook-toggle-0']!(false));
      final entries = await _entries(tester, tavern);
      expect(entries[entry.index]['enabled'], isTrue);
      expect(result.views.settingsRow('tavern-lorebook-toggle-0')['value'], isTrue);
    });

    testWidgets('a replacement entry retires old draft callbacks', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final first = await _entry(tester, tavern);
      final fields = await _raw(tester, tavern);
      final book = fields['character_book'] as Map;
      final TavernBookEntry second = (index: 1, entry: (book['entries'] as List)[1] as Map<String, Object?>);
      final selected = ValueNotifier<TavernBookEntry>(first);
      addTearDown(selected.dispose);
      final result = await _pump(
        tester,
        tavern: tavern,
        page: ValueListenableBuilder<TavernBookEntry>(
          valueListenable: selected,
          builder: (_, entry, _) => TavernLorebookEntryPage(home: TavernCardBookHome(_character), entry: entry),
        ),
      );
      final old = _actions(tester);
      selected.value = second;
      await _settle(tester);
      await Future<void>.sync(() => old['tavern-entry-name']!('写进旧条目'));
      await Future<void>.sync(() => old['tavern-entry-save']!(true));
      expect(result.views.settingsRow('tavern-entry-name')['value'], '常驻');
      final entries = await _entries(tester, tavern);
      expect(entries[0]['comment'], '地下室');
    });

    testWidgets('an external entry change disables the stale draft instead of overwriting it', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final entry = await _entry(tester, tavern);
      final result = await _openEntry(tester, tavern: tavern, entry: entry);
      final old = _actions(tester);
      await tester.runAsync(() => tavern.updateCharacterBookEntry(_character, entry.index, {'comment': '外面改了'}));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-entry-target-changed')['detail'], zh.tavernLorebookNone);
      expect(result.views.settingsRow('tavern-entry-save')['enabled'], isFalse);
      await Future<void>.sync(() => old['tavern-entry-name']!('旧草稿'));
      await Future<void>.sync(() => old['tavern-entry-save']!(true));
      final entries = await _entries(tester, tavern);
      expect(entries[entry.index]['comment'], '外面改了');
    });

    testWidgets('a retired content callback cannot open a new editor', (tester) async {
      final result = await _openEntry(tester, tavern: PreviewTavern(tick: Duration.zero));
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await Future<void>.sync(() => old['tavern-entry-content']!(true));
      await _settle(tester);
      expect(find.byType(TavernMessageEditPage), findsNothing);
    });

    testWidgets('an external document change during save retires the receipt instead of popping', (tester) async {
      final tavern = _Gated();
      final entry = await _entry(tester, tavern);
      final result = await _openEntry(tester, tavern: tavern, entry: entry);
      await _tap(tester, result.views, 'tavern-entry-name', '保存中的名字');
      await _tap(tester, result.views, 'tavern-entry-save');
      expect(tavern.calls, 1);
      tavern.hold = false;
      await tester.runAsync(() => tavern.updateCharacterBookEntry(_character, entry.index, {'content': '外面同时改了内容'}));
      await _settle(tester);
      tavern.gate.complete();
      await _settle(tester);
      expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);
      expect(result.views.settingsRow('tavern-entry-target-changed')['detail'], zh.tavernLorebookNone);
      expect((await _entries(tester, tavern))[entry.index]['content'], '外面同时改了内容');
    });

    testWidgets('a late save receipt cannot pop or write a replacement editor', (tester) async {
      final tavern = _LateWrite();
      final first = await _entry(tester, tavern);
      final result = await _openEntry(tester, tavern: tavern, entry: first, pushRoute: true);
      await _tap(tester, result.views, 'tavern-entry-name', '迟到的草稿');
      await _tap(tester, result.views, 'tavern-entry-save');
      expect(tavern.calls, 1);
      Navigator.of(tester.element(find.byType(NativeTavernLorebookEntryPage))).pop();
      await _settle(tester);
      expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
      await _openPushed(tester);
      tavern.gate.complete();
      await _settle(tester);
      expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);
      expect(result.views.settingsRow('tavern-entry-name')['value'], '地下室');
      expect((await _entries(tester, tavern))[first.index]['comment'], '地下室');
    });
  });

  testWidgets('non-Android keeps both complete Flutter pages and no native viewport', (tester) async {
    final result = await _openList(tester, os: 'linux');
    expect(find.byType(TavernLorebookPage), findsOneWidget);
    expect(find.byType(NativeTavernLorebookPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-lore-0')), findsOneWidget);
    await tester.tap(find.text('地下室').first);
    await tester.pumpAndSettle();
    expect(find.byType(TavernLorebookEntryPage), findsOneWidget);
    expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    expect(find.byKey(const ValueKey('tavern-lore-name')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-lore-save')), findsOneWidget);
    expect(result.views.settings, isNull);
  });
}
