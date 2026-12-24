// Android 「伙伴记忆」 keeps the archive, drafts and stale-operation fences in
// Dart. The native settings view receives only translated rows and positions.
import 'dart:async';
import 'dart:io';

import 'package:dsh_app/companion/companion_local.dart';
import 'package:dsh_app/companion/companion_memory.dart';
import 'package:dsh_app/companion/companion_widget.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/companion/companion_memory_page.dart';
import 'package:dsh_app/ui/companion/native_companion_memory_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_app/ui/theme/semantic_colors.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:sqlite3/sqlite3.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

const _now = 1800000000000;
const _channel = MethodChannel('test/native_companion_memory_widget');

class _Memory extends CompanionMemoryOwner {
  _Memory(CompanionMemoryStore store)
    : super(store, CompanionLocal.at(Directory.systemTemp), nowMilliseconds: () => _now);

  int readinessChecks = 0;
  ({bool available, String? reason}) readiness = (available: true, reason: null);
  Completer<void>? clearGate;

  @override
  Future<({bool available, String? reason})> maintenanceReadiness() async {
    readinessChecks++;
    return readiness;
  }

  @override
  Future<bool> clearWidget(CompanionWidget widget) async {
    if (clearGate != null) await clearGate!.future;
    return super.clearWidget(widget);
  }

  MemoryRow manual(String text) {
    store.saveManual(
      CompanionMemory(id: companionMemoryId(), text: text),
      expectedRowRev: null,
      currentValueChange: true,
      realityKnown: true,
    );
    return store.cards().singleWhere((row) => row['text'] == text);
  }

  MemoryRow notice([String text = '河边驿站包裹待取']) => store.rememberNotice(
    eventId: 'a' * 64,
    notificationKey: 'b' * 64,
    packageName: 'test.app',
    appName: '测试',
    text: text,
    observedAtMs: _now,
    expectedControlRevision: store.archive['control_revision'] as int,
  )!;
}

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _PageTarget {
  const _PageTarget(this.memory, this.characterId);

  final _Memory memory;
  final String? characterId;
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  required _Memory memory,
  CompanionWidget? widget,
  String os = 'android',
  bool failNative = false,
  _Host? host,
  ValueNotifier<_PageTarget>? target,
  Key pageKey = const ValueKey('memory-page'),
  ValueNotifier<bool>? ticker,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  usePhoneView(tester);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    memory.dispose();
  });
  await tester.pumpWidget(
    testApp(
      _page(target, ticker, pageKey, memory),
      overrides: [
        companionWidgetProvider.overrideWithValue(widget ?? CompanionWidget(_channel)),
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
        ...extra,
      ],
    ),
  );
  await pumpFrames(tester);
  return views;
}

Widget _page(ValueNotifier<_PageTarget>? target, ValueNotifier<bool>? ticker, Key pageKey, _Memory memory) {
  final page = target == null
      ? CompanionMemoryPage(key: pageKey, memory: memory)
      : ValueListenableBuilder<_PageTarget>(
          valueListenable: target,
          builder: (_, value, _) =>
              CompanionMemoryPage(key: pageKey, memory: value.memory, characterId: value.characterId),
        );
  if (ticker == null) return page;
  return ValueListenableBuilder<bool>(
    valueListenable: ticker,
    builder: (_, enabled, child) => TickerMode(enabled: enabled, child: child!),
    child: page,
  );
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
      _channel,
      (_) async => true,
    );
  });
  tearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null),
  );

  testWidgets('native page renders title, scope, positional cards, tags, icons and identity tint', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    const text = '喜欢海边散步';
    memory.manual(text);
    final views = await _pump(tester, memory: memory);

    expect(find.byType(NativeCompanionMemoryPage), findsOneWidget);
    expect(views.settings!['title'], zh.companionMemoryTitle);
    expect(views.settings!['subtitle'], zh.companionMemoryScope(zh.commonThisPhone));
    expect(views.settingsRow('memory-add')['title'], zh.companionMemoryAdd);
    final card = views.settingsRow('memory-card-0');
    expect(card['title'], text);
    expect(card['detail'], zh.companionMemoryCard);
    expect(card['kind'], 'action');
    final context = tester.element(find.byType(NativeSettingsPage));
    final expectedTint = DshColors.of(context).identity.first.toARGB32();
    expect(card['tint'], expectedTint);
    expect(card['icon'], AppIcons.bookmark.codePoint);
    expect(views.settings.toString(), isNot(contains(memory.store.cards().single['id'] as String)));
  });

  testWidgets('empty state and add entry keep the original copy', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    final views = await _pump(tester, memory: memory);
    expect(views.settingsRow('memory-empty')['title'], zh.companionMemoryEmpty);
    expect(views.settingsRow('memory-empty')['detail'], zh.companionMemoryEmptyHint);
    expect(views.settingsRow('memory-add')['enabled'], isTrue);

    await views.settingsTap('memory-add');
    await pumpFrames(tester, 8);
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(find.text(zh.companionMemoryEdit), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    expect(find.byType(AlertDialog), findsNothing);
  });

  testWidgets('paused reason uses a native info row', (tester) async {
    final paused = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now))
      ..readiness = (available: false, reason: 'phone_key_required');
    final pausedViews = await _pump(tester, memory: paused);
    expect(pausedViews.settingsRow('memory-paused')['title'], zh.companionMemoryPaused);
    expect(pausedViews.settingsRow('memory-paused')['detail'], zh.companionMemoryPausedKey);
    expect(pausedViews.settingsRows.map((row) => row['id']), isNot(contains('memory-waiting')));
  });

  testWidgets('maintenance waiting uses a native info row', (tester) async {
    final waiting = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    waiting.maintenanceWork.value = CompanionMemoryWork.waiting;
    final waitingViews = await _pump(tester, memory: waiting);
    expect(waitingViews.settingsRow('memory-waiting')['title'], zh.companionMemoryWaiting);
    expect(waitingViews.settingsRows.map((row) => row['id']), isNot(contains('memory-paused')));
  });

  testWidgets('filter panel switches to notice-only cards and notice cards are read-only', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    memory.manual('我的咖啡甜度是无糖');
    const notice = '河边驿站包裹待取';
    memory.notice(notice);
    final views = await _pump(tester, memory: memory);
    expect(views.settingsRows.map((row) => row['id']), contains('memory-filter'));

    await views.settingsTap('memory-filter');
    await pumpFrames(tester, 8);
    expect(views.actionRows().map((row) => row['label']), [zh.companionMemoryAll, zh.companionMemoryFromNotices]);
    await views.actionPick(zh.companionMemoryFromNotices);
    await pumpFrames(tester, 8);
    expect(views.settingsRow('memory-filter')['title'], zh.companionMemoryFromNotices);
    final noticeRow = views.settingsRow('memory-card-0');
    expect(noticeRow['title'], notice);
    expect(noticeRow['kind'], 'info');
    expect(noticeRow['detail'], startsWith('测试 · '));
    expect(views.settingsRows.map((row) => row['id']), isNot(contains('memory-card-1')));
    expect(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions.keys,
      isNot(contains('memory-card-0')),
    );
    expect(views.settingsRows.map((row) => row['id']), contains('memory-clear-notices'));
    expect(views.settingsRow('memory-clear-notices')['tint'], isNotNull);

    await views.settingsTap('memory-filter');
    await pumpFrames(tester, 8);
    await views.actionPick(zh.companionMemoryAll);
    await pumpFrames(tester, 8);
    expect(views.settingsRows.map((row) => row['id']), contains('memory-card-1'));
    expect(views.settingsRows.map((row) => row['id']), isNot(contains('memory-clear-notices')));
  });

  testWidgets('editor validates runes, preserves metadata and saves with the captured row revision', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    const text = '我的咖啡甜度是低糖';
    final row = memory.manual(text);
    final views = await _pump(tester, memory: memory);
    await views.settingsTap('memory-card-0');
    await pumpFrames(tester, 8);
    await views.actionPick(zh.companionMemoryEdit);
    await pumpFrames(tester, 8);
    final field = find.byType(TextFormField);
    expect(tester.widget<EditableText>(find.byType(EditableText)).controller.text, text);

    await tester.enterText(field, '😀' * 513);
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemorySave));
    await pumpFrames(tester, 8);
    expect(find.text(zh.engineFieldMaxCharacters(512)), findsOneWidget);
    expect(memory.store.cards().single['row_rev'], row['row_rev']);

    const edited = '我的咖啡甜度是无糖';
    await tester.enterText(field, edited);
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemorySave));
    await pumpFrames(tester, 12);
    expect(find.byType(AlertDialog), findsNothing);
    final saved = memory.store.cards().single;
    expect(saved['text'], edited);
    expect(saved['row_rev'], (row['row_rev']! as int) + 1);
    expect(saved['keywords'], row['keywords']);
    expect(memory.store.messages(), isEmpty);
    expect(views.settingsRow('memory-card-0')['title'], edited);
  });

  testWidgets('a later same-owner change reports conflict instead of overwriting it', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    const text = '我的咖啡甜度是低糖';
    final row = memory.manual(text);
    final views = await _pump(tester, memory: memory);
    await views.settingsTap('memory-card-0');
    await pumpFrames(tester, 8);
    await views.actionPick(zh.companionMemoryEdit);
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextFormField), '我的咖啡甜度是无糖');
    memory.store.saveManual(
      CompanionMemory(id: row['id']! as String, text: '我的咖啡甜度是半糖'),
      expectedRowRev: row['row_rev']! as int,
      currentValueChange: true,
      realityKnown: true,
    );
    memory.changed();
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemorySave));
    await pumpFrames(tester, 12);
    expect(memory.store.cards().single['text'], '我的咖啡甜度是半糖');
    expect(find.text(zh.companionMemoryConflict), findsOneWidget);
  });

  testWidgets('forget confirmation can be cancelled and deletes only after confirmation', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    memory.manual('我的咖啡甜度是无糖');
    final views = await _pump(tester, memory: memory);
    await views.settingsTap('memory-card-0');
    await pumpFrames(tester, 8);
    expect(views.actionRows().map((row) => row['label']), [zh.companionMemoryEdit, zh.companionMemoryForget]);
    expect(views.actionRows().last['danger'], isTrue);

    await views.actionPick(zh.companionMemoryForget);
    await pumpFrames(tester, 8);
    expect(find.text(zh.companionMemoryForgetTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    expect(memory.store.cards(), hasLength(1));

    await views.settingsTap('memory-card-0');
    await pumpFrames(tester, 8);
    await views.actionPick(zh.companionMemoryForget);
    await pumpFrames(tester, 8);
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemoryForget));
    await pumpFrames(tester, 12);
    expect(memory.store.cards(), isEmpty);
    expect(memory.store.archive['widget_clear_pending'], 0);
  });

  testWidgets('clear notices requires confirmation and clearing returns to all memory', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    memory.manual('我的咖啡甜度是无糖');
    memory.notice();
    final views = await _pump(tester, memory: memory);
    await views.settingsTap('memory-filter');
    await pumpFrames(tester, 8);
    await views.actionPick(zh.companionMemoryFromNotices);
    await pumpFrames(tester, 8);
    await views.settingsTap('memory-clear-notices');
    await pumpFrames(tester, 8);
    expect(find.text(zh.companionMemoryNoticesClearBody), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    expect(memory.store.noticeMemories(), hasLength(1));

    await views.settingsTap('memory-clear-notices');
    await pumpFrames(tester, 8);
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemoryNoticesClear));
    await pumpFrames(tester, 12);
    expect(memory.store.noticeMemories(), isEmpty);
    expect(views.settingsRows.map((row) => row['id']), isNot(contains('memory-filter')));
    expect(views.settingsRow('memory-card-0')['title'], '我的咖啡甜度是无糖');
  });

  testWidgets('busy disables write rows and rejects a captured add callback', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now))
      ..clearGate = Completer<void>();
    final views = await _pump(tester, memory: memory);
    final oldAdd = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions['memory-add']!;
    await views.settingsTap('memory-add');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextFormField), ' busy 期间不能再添加 ');
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemorySave));
    await pumpFrames(tester);
    expect(views.settingsRow('memory-add')['enabled'], isFalse);
    await oldAdd(true);
    await pumpFrames(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(memory.store.cards(), hasLength(1));
    memory.clearGate!.complete();
    await pumpFrames(tester, 12);
    expect(views.settingsRow('memory-add')['enabled'], isTrue);
  });

  testWidgets('owner, character, host, connection and route changes reject captured callbacks', (tester) async {
    final first = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    final second = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    addTearDown(second.dispose);
    final target = ValueNotifier<_PageTarget>(_PageTarget(first, null));
    addTearDown(target.dispose);
    final host = _Host(HostRef.local);
    final connection = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
    final views = await _pump(
      tester,
      memory: first,
      target: target,
      host: host,
      extra: [activeConnectionProvider.overrideWith((ref) => ref.watch(connection))],
    );
    NativeSettingsData data() => tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data;

    final oldAdd = data().actions['memory-add']!;
    target.value = _PageTarget(second, null);
    await pumpFrames(tester);
    await oldAdd(true);
    await pumpFrames(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(second.store.cards(), isEmpty);

    await views.settingsTap('memory-add');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextFormField), '旧角色草稿');
    target.value = _PageTarget(second, 'other-character');
    await tester.pump();
    await tester.tap(find.widgetWithText(FilledButton, zh.companionMemorySave));
    await pumpFrames(tester, 12);
    expect(second.store.cards(), isEmpty);

    final beforeHost = data().actions['memory-add']!;
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    await beforeHost(true);
    await pumpFrames(tester);
    expect(find.byType(AlertDialog), findsNothing);

    final beforeConnection = data().actions['memory-add']!;
    ProviderScope.containerOf(tester.element(find.byType(NativeSettingsPage)))
        .read(connection.notifier)
        .state = AsyncData<HostConnection?>(
      fakeConnection,
    );
    await pumpFrames(tester);
    await beforeConnection(true);
    await pumpFrames(tester);
    expect(find.byType(AlertDialog), findsNothing);

    final offRoute = data().actions['memory-add']!;
    final navigator = Navigator.of(tester.element(find.byType(NativeSettingsPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('next')))));
    await pumpFrames(tester, 8);
    await offRoute(true);
    await pumpFrames(tester);
    expect(find.byType(AlertDialog), findsNothing);

    navigator.pop();
    await pumpFrames(tester, 8);
    final beforeRebuild = data().actions['memory-add']!;
    await tester.pumpWidget(
      testApp(
        CompanionMemoryPage(key: const ValueKey('rebuilt'), memory: second, characterId: 'other-character'),
        overrides: [
          companionWidgetProvider.overrideWithValue(CompanionWidget(_channel)),
          operatingSystemProvider.overrideWithValue('android'),
          activeHostProvider.overrideWith(() => _Host(const HostRef.ssh('other'))),
          activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
        ],
      ),
    );
    await pumpFrames(tester);
    await beforeRebuild(true);
    await pumpFrames(tester);
    expect(find.byType(AlertDialog), findsNothing);
  });

  testWidgets('native view failure retries in place and cancel returns to the previous page', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    final views = await _pump(tester, memory: memory, failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await pumpFrames(tester, 8);
    expect(views.settings, isNotNull);

    final navigator = Navigator.of(tester.element(find.byType(NativeSettingsPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('previous')))));
    await pumpFrames(tester, 8);
    views.failSettings = true;
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => CompanionMemoryPage(memory: memory))));
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    expect(find.text('previous'), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
  });

  testWidgets('readiness polling follows lifecycle and TickerMode without duplicate timers', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now))
      ..readiness = (available: false, reason: 'phone_key_required');
    final ticker = ValueNotifier(true);
    addTearDown(ticker.dispose);
    await _pump(tester, memory: memory, ticker: ticker);
    final initial = memory.readinessChecks;
    await tester.pump(const Duration(seconds: 6));
    expect(memory.readinessChecks, initial + 2);
    ticker.value = false;
    await tester.pump();
    final offstage = memory.readinessChecks;
    await tester.pump(const Duration(seconds: 12));
    expect(memory.readinessChecks, offstage);
    ticker.value = true;
    await tester.pump();
    await tester.pump();
    final onstage = memory.readinessChecks;
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();
    final background = onstage;
    await tester.pump(const Duration(seconds: 12));
    expect(memory.readinessChecks, background);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();
    await tester.pump();
    expect(memory.readinessChecks, background + 1);
  });

  testWidgets('non-Android keeps the original Flutter empty page', (tester) async {
    final memory = _Memory(CompanionMemoryStore(sqlite3.openInMemory(), nowMilliseconds: () => _now));
    await _pump(tester, memory: memory, os: 'ios');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byKey(const ValueKey('empty')), findsOneWidget);
    expect(find.text(zh.companionMemoryEmpty), findsOneWidget);
  });
}
