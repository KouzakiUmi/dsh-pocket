// Android bookmark regressions through the real native settings channel.
// Dart owns the list, branch switch, jump, removal and stale-result fences.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_bookmarks.dart';
import 'package:dsh_app/tavern/tavern_jump.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/bots/bot_format.dart' show shortTime;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_bookmarks_page.dart';
import 'package:dsh_app/ui/tavern/tavern_bookmarks_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/haptics.dart';
import '../support/native_page_views.dart';
import 'tavern_bookmarks_test.dart' show BackupPreviewTavern;

const _chat = 'chat-a';
const _node = 'node-a';
const _otherNode = 'node-b';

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

class _Gated extends PreviewTavern {
  _Gated() : super(tick: Duration.zero);

  final calls = <(String, String)>[];
  final pending = <Completer<void>>[];

  @override
  Future<void> selectSibling(String chatId, String nodeId, [int? index]) {
    calls.add((chatId, nodeId));
    final gate = Completer<void>();
    pending.add(gate);
    return gate.future;
  }
}

class _Failing extends PreviewTavern {
  _Failing() : super(tick: Duration.zero);

  @override
  Future<void> selectSibling(String chatId, String nodeId, [int? index]) =>
      Future.error(StateError('line disappeared'));
}

typedef _Pumped = ({NativePageViews views, _Host host});

Map<String, Object?> _mark(
  String nodeId,
  String preview, {
  String speaker = 'You',
  String at = '2026-11-11T08:00:00.000',
}) => {'nodeId': nodeId, 'siblingIndex': 0, 'speaker': speaker, 'preview': preview, 'at': at};

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
  PreviewTavern? tavern,
  Map<String, Object> prefs = const {},
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  SharedPreferences.setMockInitialValues(prefs);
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
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  PreviewTavern? tavern,
  List<Object?>? marks,
  String chatId = _chat,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) => _pump(
  tester,
  page: TavernBookmarksPage(chatId: chatId),
  tavern: tavern,
  prefs: {if (marks != null) 'tavern.bookmarks.$chatId': jsonEncode(marks)},
  os: os,
  pushRoute: pushRoute,
  failNative: failNative,
);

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

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id) async {
  await Future<void>.sync(() => actions[id]!(true));
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native title, empty state and bookmark summaries keep their text and positional ids', (tester) async {
    final empty = await _open(tester);
    expect(find.byType(TavernBookmarksPage), findsOneWidget);
    expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
    expect(empty.views.settings!['title'], zh.tavernBookmarks);
    expect(empty.views.settingsRow('tavern-bookmarks-empty')['title'], zh.tavernBookmarksEmpty);
    expect(empty.views.settingsRow('tavern-bookmarks-empty')['detail'], zh.tavernBookmarksEmptyMessage);

    final at = DateTime.parse('2026-11-11T08:00:00.000');
    final filled = await _open(
      tester,
      marks: [
        _mark(_node, '她推开门。', speaker: 'Guide', at: at.toIso8601String()),
        _mark(_otherNode, ''),
      ],
    );
    expect(filled.views.settingsRow('tavern-bookmark-0')['title'], '她推开门。');
    expect(filled.views.settingsRow('tavern-bookmark-0')['detail'], 'Guide · ${shortTime(at)}');
    expect(filled.views.settingsRow('tavern-bookmark-1')['title'], '…');
    expect(filled.views.settingsRow('tavern-bookmark-remove-0')['title'], zh.tavernBookmarkRemove);
    expect(filled.views.settingsRow('tavern-bookmark-remove-0')['enabled'], isTrue);
    final ids = filled.views.settingsRows.map((row) => row['id']).cast<String>();
    expect(ids, everyElement(isNot(contains(_chat))));
    expect(ids, everyElement(isNot(contains(_node))));
    expect(ids, everyElement(isNot(contains('她推开门'))));
  });

  testWidgets('jump keeps selectSibling arguments, rejects busy duplicates, then ticks, jumps and pops', (
    tester,
  ) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern, marks: [_mark(_node, '目标')], pushRoute: true);
    await _openPushed(tester);
    final before = _actions(tester);
    final felt = recordHaptics(tester);

    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(tavern.calls, [(_chat, _node)]);
    expect(result.views.settingsRow('tavern-bookmarks-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRow('tavern-bookmark-0')['enabled'], isFalse);
    await _invoke(before, 'tavern-bookmark-0');
    await _invoke(before, 'tavern-bookmark-remove-0');
    await _settle(tester);
    expect(tavern.calls, hasLength(1));
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-bookmark-0'), isTrue);

    tavern.pending.single.complete();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(_container(tester).read(tavernJumpProvider(_chat)), _node);
    expect(felt, ['HapticFeedbackType.lightImpact', 'HapticFeedbackType.selectionClick']);
  });

  testWidgets('backup busy keeps the bookmark and notice, and a later successful retry still jumps', (tester) async {
    final tavern = BackupPreviewTavern()..capturing = true;
    final chat = await tavern.createChat('sample-innkeeper');
    final node = (await tavern.path(chat)).last.nodeId;
    final saved = jsonEncode([_mark(node, '目标')]);
    final result = await _open(tester, tavern: tavern, chatId: chat, marks: [_mark(node, '目标')], pushRoute: true);
    await _openPushed(tester);

    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(result.views.settingsRow('tavern-bookmark-error')['title'], zh.tavernBackingUp);
    expect(result.views.settingsRow('tavern-bookmark-0')['title'], '目标');
    expect(_container(tester).read(tavernJumpProvider(chat)), isNull);
    expect((await SharedPreferences.getInstance()).getString('tavern.bookmarks.$chat'), saved);

    tavern.capturing = false;
    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);
    expect(_container(tester).read(tavernJumpProvider(chat)), node);
    expect((await SharedPreferences.getInstance()).getString('tavern.bookmarks.$chat'), saved);
  });

  testWidgets('a gone line reports the original message and removes only its bookmark', (tester) async {
    final result = await _open(tester, tavern: _Failing(), marks: [_mark(_node, '不在了')]);
    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(result.views.settingsRow('tavern-bookmark-error')['title'], zh.tavernBookmarkGone);
    expect(result.views.settingsRow('tavern-bookmarks-empty')['title'], zh.tavernBookmarksEmpty);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-bookmark-0'), isFalse);
    expect(_container(tester).read(tavernJumpProvider(_chat)), isNull);
    expect((await SharedPreferences.getInstance()).getString('tavern.bookmarks.$chat'), isNull);
  });

  testWidgets('remove deletes the captured bookmark and compacts stable positional rows', (tester) async {
    final result = await _open(tester, marks: [_mark(_node, '第一条'), _mark(_otherNode, '第二条')]);
    await _tap(tester, result.views, 'tavern-bookmark-remove-0');
    expect(result.views.settingsRow('tavern-bookmark-0')['title'], '第二条');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-bookmark-1'), isFalse);
    final kept = jsonDecode((await SharedPreferences.getInstance()).getString('tavern.bookmarks.$chat')!) as List;
    expect(kept.single['nodeId'], _otherNode);
  });

  testWidgets('chat A-B-A retires old closures and an old result cannot pop the newer request', (tester) async {
    final tavern = _Gated();
    final selected = ValueNotifier<String>(_chat);
    addTearDown(selected.dispose);
    final result = await _pump(
      tester,
      tavern: tavern,
      prefs: {
        'tavern.bookmarks.$_chat': jsonEncode([_mark(_node, '目标')]),
      },
      pushRoute: true,
      page: ValueListenableBuilder<String>(
        valueListenable: selected,
        builder: (_, chatId, _) => TavernBookmarksPage(chatId: chatId),
      ),
    );
    await _openPushed(tester);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-bookmark-0');
    selected.value = 'chat-b';
    await _settle(tester);
    selected.value = _chat;
    await _settle(tester);
    await _invoke(old, 'tavern-bookmark-0');
    await _invoke(old, 'tavern-bookmark-remove-0');
    expect(tavern.calls, hasLength(1));

    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(tavern.calls, [(_chat, _node), (_chat, _node)]);
    tavern.pending[0].complete();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-bookmarks-busy')['title'], zh.commonInProgress);
    expect(_container(tester).read(tavernJumpProvider(_chat)), isNull);
    tavern.pending[1].complete();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);
    expect(_container(tester).read(tavernJumpProvider(_chat)), _node);
  });

  testWidgets('a disposed page ignores its late result and cannot pop the replacement page', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern, marks: [_mark(_node, '目标')], pushRoute: true);
    await _openPushed(tester);
    await _tap(tester, result.views, 'tavern-bookmark-0');
    Navigator.of(tester.element(find.byType(NativeTavernBookmarksPage))).pop();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);

    await _openPushed(tester);
    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(tavern.calls, [(_chat, _node), (_chat, _node)]);
    tavern.pending[0].complete();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-bookmarks-busy')['title'], zh.commonInProgress);
    expect(_container(tester).read(tavernJumpProvider(_chat)), isNull);
    tavern.pending[1].complete();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);
    expect(_container(tester).read(tavernJumpProvider(_chat)), _node);
  });

  testWidgets('a bookmark change retires the old row and its remove closure cannot delete the new row', (tester) async {
    final tavern = _Gated();
    final result = await _open(
      tester,
      tavern: tavern,
      marks: [_mark(_node, '旧书签'), _mark(_otherNode, '新书签')],
      pushRoute: true,
    );
    await _openPushed(tester);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-bookmark-0');
    await _container(tester).read(tavernBookmarksProvider(_chat).notifier).remove(_node);
    await _settle(tester);
    await _invoke(old, 'tavern-bookmark-remove-0');
    tavern.pending.single.complete();
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-bookmark-0')['title'], '新书签');
    expect(_container(tester).read(tavernJumpProvider(_chat)), isNull);
    final kept = jsonDecode((await SharedPreferences.getInstance()).getString('tavern.bookmarks.$chat')!) as List;
    expect(kept.single['nodeId'], _otherNode);
  });

  testWidgets('host and connection A-B-A retire old input and in-flight results', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern, marks: [_mark(_node, '目标')], pushRoute: true);
    await _openPushed(tester);
    final oldHost = _actions(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _invoke(oldHost, 'tavern-bookmark-0');
    await _invoke(oldHost, 'tavern-bookmark-remove-0');
    expect(tavern.calls, isEmpty);

    final carrier = engine.FakeSettingsHost();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    await tester.runAsync(() => client.mux.ready());
    final oldConnection = _actions(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(
      HostConnection(client: client, isLocal: true),
    );
    await _settle(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    await _invoke(oldConnection, 'tavern-bookmark-0');
    await _invoke(oldConnection, 'tavern-bookmark-remove-0');
    expect(tavern.calls, isEmpty);

    await _tap(tester, result.views, 'tavern-bookmark-0');
    expect(tavern.calls, hasLength(1));
    _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(
      HostConnection(client: client, isLocal: true),
    );
    await _settle(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    tavern.pending.single.completeError(StateError('late host error'));
    await _settle(tester);
    expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-bookmark-error'), isFalse);
    expect(_container(tester).read(tavernJumpProvider(_chat)), isNull);
  });

  for (final fail in [false, true]) {
    testWidgets('a covered route rejects a late ${fail ? 'error' : 'success'} even after returning', (tester) async {
      final tavern = _Gated();
      final result = await _open(tester, tavern: tavern, marks: [_mark(_node, '目标')], pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-bookmark-0');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernBookmarksPage)));
      final cover = MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('other page')));
      unawaited(navigator.push(cover));
      await _settle(tester);
      final felt = recordHaptics(tester);
      if (fail) {
        tavern.pending.single.completeError(StateError('late error'));
      } else {
        tavern.pending.single.complete();
      }
      await _settle(tester);
      expect(cover.isCurrent, isTrue);
      expect(_container(tester).read(tavernJumpProvider(_chat)), isNull);
      expect(felt, isEmpty);

      navigator.pop();
      await _settle(tester);
      expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-bookmark-error'), isFalse);
      expect(result.views.settingsRow('tavern-bookmark-0')['enabled'], isTrue);
    });
  }

  testWidgets('native render failure retries in place or cancels without a Flutter fallback', (tester) async {
    final retry = await _open(tester, marks: [_mark(_node, '目标')], pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernBookmarksPage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-bookmark-$_node')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.tavernBookmarks);
    expect(retry.views.settingsRow('tavern-bookmark-0')['title'], '目标');

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern, marks: [_mark(_node, '目标')], os: 'linux', pushRoute: true);
    await _openPushed(tester);
    expect(find.byType(TavernBookmarksPage), findsOneWidget);
    expect(find.byType(NativeTavernBookmarksPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-bookmark-$_node')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tavern-bookmark-$_node')));
    await _settle(tester);
    expect(tavern.calls, [(_chat, _node)]);
    tavern.pending.single.complete();
    await _settle(tester);
    expect(find.byType(TavernBookmarksPage), findsNothing);
    expect(_container(tester).read(tavernJumpProvider(_chat)), _node);
  });
}
