// Android quick-reply regressions through the real native settings channel.
// Dart owns the list, dialog result, writes and every stale-result fence.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/tavern/tavern_quick_replies.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_quick_replies_page.dart';
import 'package:dsh_app/ui/tavern/tavern_quick_replies_page.dart';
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

typedef _Call = ({String kind, int? index, String? text});

class _GatedReplies extends TavernQuickReplies {
  _GatedReplies(this.initial);

  final List<String> initial;
  final calls = <_Call>[];
  final pending = <Completer<void>>[];

  @override
  List<String> build() => List.unmodifiable(initial);

  void apply(List<String> replies) => state = List.unmodifiable(replies);

  Future<void> _gate() {
    final gate = Completer<void>();
    pending.add(gate);
    return gate.future;
  }

  @override
  Future<void> add(String reply) {
    calls.add((kind: 'add', index: null, text: reply));
    return _gate();
  }

  @override
  Future<void> replaceAt(int index, String reply) {
    calls.add((kind: 'replace', index: index, text: reply));
    return _gate();
  }

  @override
  Future<void> removeAt(int index) {
    calls.add((kind: 'remove', index: index, text: null));
    return _gate();
  }
}

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 12]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
  _GatedReplies? replies,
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
        tavernProvider.overrideWith((ref) => PreviewTavern(tick: Duration.zero)),
        if (replies != null) tavernQuickRepliesProvider.overrideWith(() => replies),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _GatedReplies? replies,
  List<String>? initial,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) => _pump(
  tester,
  page: const TavernQuickRepliesPage(),
  replies: replies,
  prefs: {if (initial != null) TavernQuickReplies.key: initial},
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

Future<void> _saveReply(WidgetTester tester, String text) async {
  await tester.enterText(find.byKey(const ValueKey('tavern-qr-field')), text);
  await tester.tap(find.byKey(const ValueKey('tavern-qr-save')));
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native title, empty state, list summaries and positional ids keep their text', (tester) async {
    final empty = await _open(tester);
    expect(find.byType(TavernQuickRepliesPage), findsOneWidget);
    expect(find.byType(NativeTavernQuickRepliesPage), findsOneWidget);
    expect(empty.views.settings!['title'], zh.tavernQuickReplies);
    expect(empty.views.settingsRow('tavern-qr-empty')['title'], zh.tavernQuickRepliesEmpty);
    expect(empty.views.settingsRow('tavern-qr-empty')['detail'], zh.tavernQuickRepliesNote);
    expect(empty.views.settingsRow('tavern-qr-add')['title'], zh.tavernQuickReplyAdd);
    expect(empty.views.settingsRow('tavern-qr-add')['enabled'], isTrue);

    final filled = await _open(tester, initial: ['*环顾四周*', '你叫什么名字？']);
    expect(filled.views.settingsRow('tavern-qr-row-0')['title'], '*环顾四周*');
    expect(filled.views.settingsRow('tavern-qr-row-1')['title'], '你叫什么名字？');
    expect(filled.views.settingsRow('tavern-qr-delete-0')['title'], zh.commonDelete);
    expect(filled.views.settingsRow('tavern-qr-delete-0')['enabled'], isTrue);
    expect(filled.views.settingsGroups.single['footer'], zh.tavernQuickRepliesNote);
    final ids = filled.views.settingsRows.map((row) => row['id']).cast<String>();
    expect(ids, everyElement(isNot(contains('环顾四周'))));
    expect(ids, everyElement(isNot(contains('你叫什么名字'))));
  });

  testWidgets('add, edit, blank cancel, dialog cancel and delete keep the original calls and preferences', (
    tester,
  ) async {
    final result = await _open(tester);
    await _tap(tester, result.views, 'tavern-qr-add');
    expect(find.text(zh.tavernQuickReplyAdd), findsOneWidget);
    expect(
      tester.widget<TextField>(find.byKey(const ValueKey('tavern-qr-field'))).decoration!.hintText,
      zh.tavernQuickReplyHint,
    );
    await _saveReply(tester, '*环顾四周*');
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], '*环顾四周*');

    await _tap(tester, result.views, 'tavern-qr-add');
    await _saveReply(tester, '   ');
    expect(result.views.settingsRows.where((row) => row['id'] == 'tavern-qr-row-0'), hasLength(1));
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), ['*环顾四周*']);

    await _tap(tester, result.views, 'tavern-qr-row-0');
    await _saveReply(tester, '   ');
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), ['*环顾四周*']);

    await _tap(tester, result.views, 'tavern-qr-add');
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), ['*环顾四周*']);

    await _tap(tester, result.views, 'tavern-qr-row-0');
    expect(find.text(zh.commonEdit), findsOneWidget);
    expect(tester.widget<TextField>(find.byKey(const ValueKey('tavern-qr-field'))).controller!.text, '*环顾四周*');
    await _saveReply(tester, '*推开门*');
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], '*推开门*');
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), ['*推开门*']);

    final felt = recordHaptics(tester);
    await _tap(tester, result.views, 'tavern-qr-delete-0');
    expect(felt, ['HapticFeedbackType.heavyImpact']);
    expect(result.views.settingsRow('tavern-qr-empty')['title'], zh.tavernQuickRepliesEmpty);
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), isEmpty);
  });

  testWidgets('an own removal receipt keeps its lease, rejects duplicate writes and then clears busy', (tester) async {
    final replies = _GatedReplies(['第一条', '第二条']);
    final result = await _open(tester, replies: replies);
    final before = _actions(tester);

    await _tap(tester, result.views, 'tavern-qr-delete-0');
    expect(replies.calls, [(kind: 'remove', index: 0, text: null)]);
    expect(result.views.settingsRow('tavern-qr-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRow('tavern-qr-delete-0')['enabled'], isFalse);
    await _invoke(before, 'tavern-qr-delete-0');
    await _invoke(before, 'tavern-qr-row-1');
    await _invoke(before, 'tavern-qr-add');
    expect(replies.calls, hasLength(1));

    replies.apply(['第二条']);
    await _settle(tester);
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], '第二条');
    expect(result.views.settingsRow('tavern-qr-busy')['title'], zh.commonInProgress);
    replies.pending.single.complete();
    await _settle(tester);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-busy'), isFalse);
    expect(result.views.settingsRow('tavern-qr-delete-0')['enabled'], isTrue);
  });

  testWidgets('edit and add pass the exact untrimmed text, index and call order once', (tester) async {
    final replies = _GatedReplies([' 原文 ']);
    final result = await _open(tester, replies: replies);
    await _tap(tester, result.views, 'tavern-qr-row-0');
    await _saveReply(tester, ' 修改 ');
    expect(replies.calls, [(kind: 'replace', index: 0, text: ' 修改 ')]);
    expect(result.views.settingsRow('tavern-qr-busy')['title'], zh.commonInProgress);
    replies.pending.single.complete();
    await _settle(tester);

    await _tap(tester, result.views, 'tavern-qr-add');
    await _saveReply(tester, ' 新增 ');
    expect(replies.calls, [(kind: 'replace', index: 0, text: ' 修改 '), (kind: 'add', index: null, text: ' 新增 ')]);
    replies.pending[1].complete();
    await _settle(tester);
  });

  testWidgets('a list change retires old index closures and a late error cannot affect the replacement row', (
    tester,
  ) async {
    final replies = _GatedReplies(['旧', '保留']);
    final result = await _open(tester, replies: replies);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-qr-delete-0');

    replies.apply(['新', '保留']);
    await _settle(tester);
    await _invoke(old, 'tavern-qr-delete-0');
    await _invoke(old, 'tavern-qr-row-0');
    replies.pending.single.completeError(StateError('late list error'));
    await _settle(tester);
    expect(replies.calls, hasLength(1));
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], '新');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);
    expect(result.views.settingsRow('tavern-qr-delete-0')['enabled'], isTrue);

    await _tap(tester, result.views, 'tavern-qr-delete-0');
    expect(replies.calls, [(kind: 'remove', index: 0, text: null), (kind: 'remove', index: 0, text: null)]);
  });

  testWidgets('list A-B-A retires old closures even when the original rows return', (tester) async {
    final replies = _GatedReplies(['A', 'B']);
    final result = await _open(tester, replies: replies);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-qr-delete-0');
    replies.apply(['B']);
    await _settle(tester);
    replies.apply(['A', 'B']);
    await _settle(tester);
    replies.pending.single.completeError(StateError('late A-B-A error'));
    await _settle(tester);
    await _invoke(old, 'tavern-qr-delete-0');
    await _invoke(old, 'tavern-qr-row-0');
    expect(replies.calls, hasLength(1));
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], 'A');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);
  });

  testWidgets('a dialog return cannot write its initial row after the list changed', (tester) async {
    final result = await _open(tester, initial: ['旧', '保留']);
    await _tap(tester, result.views, 'tavern-qr-row-0');
    final field = find.byKey(const ValueKey('tavern-qr-field'));
    expect(tester.widget<TextField>(field).controller!.text, '旧');
    await _container(tester).read(tavernQuickRepliesProvider.notifier).set(['新', '保留']);
    Navigator.of(tester.element(field)).pop('迟到的编辑');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-qr-field')), findsNothing);
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], '新');
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), ['新', '保留']);
  });

  testWidgets('host and connection A-B-A retire old input and in-flight errors', (tester) async {
    final replies = _GatedReplies(['目标']);
    final result = await _open(tester, replies: replies, pushRoute: true);
    await _openPushed(tester);
    final oldHost = _actions(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _invoke(oldHost, 'tavern-qr-row-0');
    await _invoke(oldHost, 'tavern-qr-delete-0');
    await _invoke(oldHost, 'tavern-qr-add');
    expect(replies.calls, isEmpty);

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
    await _invoke(oldConnection, 'tavern-qr-delete-0');
    expect(replies.calls, isEmpty);

    await _tap(tester, result.views, 'tavern-qr-delete-0');
    expect(replies.calls, hasLength(1));
    _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(
      HostConnection(client: client, isLocal: true),
    );
    await _settle(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    replies.pending.single.completeError(StateError('late host error'));
    await _settle(tester);
    expect(find.byType(NativeTavernQuickRepliesPage), findsOneWidget);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);
    expect(result.views.settingsRow('tavern-qr-delete-0')['enabled'], isTrue);
  });

  testWidgets('a dialog opened before a host A-B-A cannot add its late text', (tester) async {
    final replies = _GatedReplies([]);
    final result = await _open(tester, replies: replies);
    await _tap(tester, result.views, 'tavern-qr-add');
    final field = find.byKey(const ValueKey('tavern-qr-field'));
    result.host.switchTo(const HostRef.ssh('other'));
    await Future<void>.value();
    result.host.switchTo(HostRef.local);
    await Future<void>.value();
    Navigator.of(tester.element(field)).pop('迟到的添加');
    await _settle(tester);
    expect(replies.calls, isEmpty);
    expect(result.views.settingsRow('tavern-qr-empty')['title'], zh.tavernQuickRepliesEmpty);
  });

  testWidgets('a covered route rejects a late error and returning does not revive the old request', (tester) async {
    final replies = _GatedReplies(['目标']);
    final result = await _open(tester, replies: replies, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-qr-delete-0');
    final navigator = Navigator.of(tester.element(find.byType(NativeTavernQuickRepliesPage)));
    final cover = MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('other page')));
    unawaited(navigator.push(cover));
    await _settle(tester);
    replies.pending.single.completeError(StateError('late covered error'));
    await _settle(tester);
    expect(cover.isCurrent, isTrue);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);

    navigator.pop();
    await _settle(tester);
    expect(find.byType(NativeTavernQuickRepliesPage), findsOneWidget);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);
    expect(result.views.settingsRow('tavern-qr-delete-0')['enabled'], isTrue);
    await _invoke(old, 'tavern-qr-delete-0');
    expect(replies.calls, hasLength(1));
  });

  testWidgets('a disposed page ignores its late result and cannot clear the replacement request busy state', (
    tester,
  ) async {
    final replies = _GatedReplies(['目标']);
    final result = await _open(tester, replies: replies, pushRoute: true);
    await _openPushed(tester);
    await _tap(tester, result.views, 'tavern-qr-delete-0');
    Navigator.of(tester.element(find.byType(NativeTavernQuickRepliesPage))).pop();
    await _settle(tester);
    expect(find.byType(NativeTavernQuickRepliesPage), findsNothing);

    await _openPushed(tester);
    await _tap(tester, result.views, 'tavern-qr-delete-0');
    expect(replies.calls, hasLength(2));
    replies.pending[0].completeError(StateError('late disposed error'));
    await _settle(tester);
    expect(find.byType(NativeTavernQuickRepliesPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-qr-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);
    replies.pending[1].complete();
    await _settle(tester);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-busy'), isFalse);
  });

  testWidgets('a current write error is shown once and a later list change clears it', (tester) async {
    final replies = _GatedReplies(['目标']);
    final result = await _open(tester, replies: replies);
    await _tap(tester, result.views, 'tavern-qr-delete-0');
    replies.pending.single.completeError(StateError('write failed\nsecond line'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-qr-error')['title'], zh.commonSaveFailed);
    expect(result.views.settingsRow('tavern-qr-error')['detail'], 'write failed');
    expect(result.views.settingsRow('tavern-qr-row-0')['title'], '目标');
    replies.apply(['新']);
    await _settle(tester);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-qr-error'), isFalse);
  });

  testWidgets('native render failure retries in place or cancels without a Flutter fallback', (tester) async {
    final retry = await _open(tester, initial: ['目标'], pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernQuickRepliesPage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-qr-row-0')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.tavernQuickReplies);
    expect(retry.views.settingsRow('tavern-qr-row-0')['title'], '目标');

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernQuickRepliesPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final result = await _open(tester, initial: ['原文'], os: 'linux', pushRoute: true);
    await _openPushed(tester);
    expect(find.byType(TavernQuickRepliesPage), findsOneWidget);
    expect(find.byType(NativeTavernQuickRepliesPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-qr-row-0')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tavern-qr-row-0')));
    await _settle(tester);
    expect(tester.widget<TextField>(find.byKey(const ValueKey('tavern-qr-field'))).controller!.text, '原文');
    await _saveReply(tester, '修改后');
    expect((await SharedPreferences.getInstance()).getStringList(TavernQuickReplies.key), ['修改后']);
  });
}
