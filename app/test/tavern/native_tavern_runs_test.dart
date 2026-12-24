// Android audit regressions through the real native settings channel. Dart
// owns the read, presentation rules, raw record and every stale-result fence.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/bots/bot_format.dart' show shortTime;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_runs_page.dart';
import 'package:dsh_app/ui/tavern/tavern_runs_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _chat = 'chat-a';

TavernAgentRun _run(
  String id,
  String kind,
  Map<String, Object?> result, {
  String chatId = _chat,
  String? nodeId = 'node-a',
  DateTime? at,
  Map<String, Object?>? usage,
}) => TavernAgentRun(
  id: id,
  chatId: chatId,
  nodeId: nodeId,
  kind: kind,
  at: at ?? DateTime.utc(2026, 12, 24, 15, 4, 5),
  usage: usage,
  result: result,
);

List<TavernAgentRun> _rows() => [
  _run(
    'raw-run-id',
    'state.user',
    {
      'path': '/stat_data/体力',
      'value': 500,
      'committed': false,
      'issues': [
        {'code': 'range', 'message': '超出 0–100'},
      ],
    },
    usage: {'input_tokens': 7},
  ),
  _run('model-run-id', 'state.tool_batch', {
    'changes': [
      for (final key in ['a', 'b', 'c', 'd', 'e']) {'path': '/$key', 'newExists': true, 'new': 1},
    ],
  }),
  _run('rules-run-id', 'state.rules', const {'committed': true}),
  _run('stopped-run-id', 'state.terminal', const {
    'issues': [
      {'code': 'cancelled'},
    ],
  }),
  _run('director-run-id', 'director.tick', const {'version': 1}, nodeId: null),
  _run('failed-run-id', 'director.secret_failure', const {'committed': true}),
  _run('event-run-id', 'director.event_apply', const {
    'issues': [
      {'code': 'event_failed', 'message': '事件失败'},
    ],
  }),
  _run('story-run-id', 'story.rules', const {'committed': true}),
  _run('secret-run-id', 'director.secret_bind', const {'committed': true}),
  _run('other-run-id', 'future.kind', const {
    'note': 'kept as is',
    'nested': {'ok': true},
  }),
];

class _Runs extends PreviewTavern {
  _Runs([List<TavernAgentRun>? rows]) : rows = rows ?? _rows(), super(tick: Duration.zero);

  List<TavernAgentRun> rows;
  var fail = false;
  var gated = false;
  final calls = <({String chatId, String? nodeId, int limit})>[];
  final pending = <Completer<List<TavernAgentRun>>>[];

  @override
  Future<List<TavernAgentRun>> readAgentRuns(String chatId, {String? nodeId, int limit = 50}) async {
    calls.add((chatId: chatId, nodeId: nodeId, limit: limit));
    if (gated) {
      final gate = Completer<List<TavernAgentRun>>();
      pending.add(gate);
      await gate.future;
    }
    if (fail) throw StateError('runs failed\ninternal');
    return rows;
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

typedef _Pumped = ({NativePageViews views, _Host host, _Runs tavern, ValueNotifier<String> chat});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _Runs? using,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final tavern = using ?? _Runs();
  final chat = ValueNotifier<String>(_chat);
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  addTearDown(chat.dispose);
  final host = _Host(HostRef.local);
  final page = ValueListenableBuilder<String>(
    valueListenable: chat,
    builder: (_, value, _) => TavernRunsPage(chatId: value),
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
  return (views: views, host: host, tavern: tavern, chat: chat);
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

Future<void> _closeRaw(WidgetTester tester) async {
  Navigator.of(tester.element(find.byKey(const ValueKey('tavern-run-whole')))).pop();
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('Android keeps the title, exact read arguments, loading, empty and error retry', (tester) async {
    final tavern = _Runs()..gated = true;
    final result = await _open(tester, using: tavern);
    expect(find.byType(TavernRunsPage), findsOneWidget);
    expect(find.byType(NativeTavernRunsPage), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(result.views.settings!['title'], zh.tavernRuns);
    expect(result.views.settingsRow('tavern-runs-loading')['title'], zh.commonInProgress);
    expect(tavern.calls, [(chatId: _chat, nodeId: null, limit: TavernRunsPage.limit)]);
    expect(TavernRunsPage.limit, 100);

    tavern.pending.single.complete([]);
    await _settle(tester);
    expect(result.views.settingsRow('tavern-runs-empty')['title'], zh.tavernRunsEmpty);
    expect(result.views.settingsRow('tavern-runs-empty')['detail'], zh.tavernRunsEmptyMessage);
    expect(result.views.settingsRow('tavern-runs-empty')['icon'], AppIcons.history.codePoint);

    tavern.gated = false;
    tavern.fail = true;
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-runs-empty')['detail'], contains('runs failed'));
    expect(result.views.settingsRow('tavern-runs-empty')['detailColor'], isNotNull);
    expect(result.views.settingsRow('tavern-runs-retry')['title'], zh.commonRetry);
    tavern.fail = false;
    await _tap(tester, result.views, 'tavern-runs-retry');
    expect(result.views.settingsRow('tavern-run-0')['title'], zh.tavernRunUser);
  });

  testWidgets('all family labels, icons, change/issue/kept/gone/time lines and danger stay exact', (tester) async {
    final tavern = _Runs();
    final result = await _open(tester, using: tavern);
    final labels = [
      zh.tavernRunUser,
      zh.tavernRunModel,
      zh.tavernRunRules,
      zh.tavernRunStopped,
      zh.tavernRunDirector,
      zh.tavernRunDirectorFailed,
      zh.tavernRunEvent,
      zh.tavernRunStory,
      zh.tavernRunSecret,
      'future.kind',
    ];
    const icons = [
      AppIcons.edit,
      AppIcons.model,
      AppIcons.workflow,
      AppIcons.stopped,
      AppIcons.askAi,
      AppIcons.failed,
      AppIcons.announcement,
      AppIcons.article,
      AppIcons.lock,
      AppIcons.history,
    ];
    for (final (index, label) in labels.indexed) {
      final row = result.views.settingsRow('tavern-run-$index');
      expect(row['title'], label);
      expect(row['icon'], icons[index].codePoint);
      expect(row['enabled'], isTrue);
    }
    expect(
      result.views.settingsRow('tavern-run-0')['detail'],
      'stat_data › 体力 → 500 · ${zh.tavernRunNotKept}：超出 0–100 · ${shortTime(tavern.rows[0].at)}',
    );
    expect(
      result.views.settingsRow('tavern-run-1')['detail'],
      'a → 1；b → 1；c → 1；${zh.tavernRunMore(2)} · ${shortTime(tavern.rows[1].at)}',
    );
    expect(result.views.settingsRow('tavern-run-3')['detail'], 'cancelled · ${shortTime(tavern.rows[3].at)}');
    expect(result.views.settingsRow('tavern-run-4')['detail'], '${zh.tavernRunGone} · ${shortTime(tavern.rows[4].at)}');
    expect(result.views.settingsRow('tavern-run-6')['detail'], '事件失败 · ${shortTime(tavern.rows[6].at)}');
    final danger = DshColors.of(tester.element(find.byType(NativeTavernRunsPage))).danger.toARGB32();
    expect(result.views.settingsRow('tavern-run-0')['tint'], danger);
    expect(result.views.settingsRow('tavern-run-5')['tint'], danger);
    expect(result.views.settingsRow('tavern-run-1')['tint'], isNull);
    final group = result.views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-runs-list');
    expect(group['footer'], zh.tavernRunsNote);
    final ids = result.views.settingsRows.map((row) => row['id']).join('\n');
    expect(ids, isNot(contains('run-id')));
    expect(ids, isNot(contains('node-a')));
    expect(ids, isNot(contains('kept as is')));
  });

  testWidgets('a run opens its exact raw record and returning retires the old row closure', (tester) async {
    final tavern = _Runs();
    final result = await _open(tester, using: tavern);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-run-9');
    final run = tavern.rows[9];
    final whole = tester.widget<SelectableText>(find.byKey(const ValueKey('tavern-run-whole'))).data!;
    expect(
      whole,
      const JsonEncoder.withIndent('  ').convert({
        'kind': run.kind,
        'at': run.at.toIso8601String(),
        'nodeId': run.nodeId,
        'usage': ?run.usage,
        'result': run.result,
      }),
    );
    expect(whole, contains('"note": "kept as is"'));
    expect(find.text('future.kind'), findsWidgets);
    await _invoke(old, 'tavern-run-9');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsOneWidget);
    await _closeRaw(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
    expect(tavern.calls, hasLength(1));
    expect(result.views.settingsRow('tavern-run-9')['enabled'], isTrue);
    await _invoke(old, 'tavern-run-9');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
  });

  testWidgets('chat A-B-A retires the first row closure and keeps the exact chat read', (tester) async {
    final tavern = _Runs();
    final result = await _open(tester, using: tavern);
    final old = _actions(tester);
    result.chat.value = 'chat-b';
    await _settle(tester);
    result.chat.value = _chat;
    await _settle(tester);
    await _invoke(old, 'tavern-run-9');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
    expect(tavern.calls.map((call) => call.chatId), [_chat, 'chat-b', _chat]);
    expect(tavern.calls.every((call) => call.limit == 100 && call.nodeId == null), isTrue);
  });

  testWidgets('host, connection, live connection and tavern A-B-A retire old row closures', (tester) async {
    final tavern = _Runs();
    final result = await _open(tester, using: tavern);
    final old = _actions(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _invoke(old, 'tavern-run-9');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);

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
    final afterConnections = _actions(tester);
    container.read(_tavernStateProvider.notifier).state = _Runs();
    await _settle(tester);
    container.read(_tavernStateProvider.notifier).state = tavern;
    await _settle(tester);
    await _invoke(old, 'tavern-run-9');
    await _invoke(afterConnections, 'tavern-run-9');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
  });

  testWidgets('a replacement run list retires a closure for the old positional run', (tester) async {
    final tavern = _Runs();
    final result = await _open(tester, using: tavern);
    final old = _actions(tester);
    tavern.rows = [
      _run('new-run-id', 'state.user', const {'path': '/new', 'value': 2}),
    ];
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-run-0')['detail'], contains('new → 2'));
    await _invoke(old, 'tavern-run-0');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
  });

  testWidgets('late success and error after a host round trip cannot replace the current read', (tester) async {
    final tavern = _Runs()..gated = true;
    final result = await _open(tester, using: tavern);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    expect(tavern.pending, hasLength(3));
    tavern.pending[0].complete([
      _run('stale-run-id', 'state.user', const {'path': '/old', 'value': 1}),
    ]);
    tavern.pending[1].completeError(StateError('old host failed'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-runs-loading')['title'], zh.commonInProgress);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-runs-empty'), isFalse);
    tavern.pending[2].complete(tavern.rows);
    await _settle(tester);
    expect(result.views.settingsRow('tavern-run-0')['title'], zh.tavernRunUser);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-runs-empty'), isFalse);
  });

  testWidgets('host change closes an old raw sheet without letting its return pop or open another route', (
    tester,
  ) async {
    final result = await _open(tester);
    await _tap(tester, result.views, 'tavern-run-9');
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsOneWidget);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
    expect(find.byType(NativeTavernRunsPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-run-9')['enabled'], isTrue);
  });

  testWidgets('an unrelated route return retires old row callbacks', (tester) async {
    final result = await _open(tester);
    final old = _actions(tester);
    final navigator = Navigator.of(tester.element(find.byType(NativeTavernRunsPage)));
    final covered = navigator.push<void>(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
    await _settle(tester);
    navigator.pop();
    await covered;
    await _settle(tester);
    await _invoke(old, 'tavern-run-9');
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-run-whole')), findsNothing);
    expect(find.text('cover'), findsNothing);
  });

  testWidgets('unmount ignores a late read failure', (tester) async {
    final tavern = _Runs()..gated = true;
    final result = await _open(tester, using: tavern, pushRoute: true);
    await _openPushed(tester);
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.byType(NativeTavernRunsPage), findsNothing);
    tavern.pending.single.completeError(StateError('late read failed'));
    await _settle(tester);
    expect(find.byType(NativeTavernRunsPage), findsNothing);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
  });

  testWidgets('native render failure retries in place or cancels back without a Flutter fallback', (tester) async {
    final retry = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernRunsPage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-runs')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.tavernRuns);

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernRunsPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page, raw sheet and no native viewport', (tester) async {
    final tavern = _Runs();
    final result = await _open(tester, using: tavern, os: 'linux');
    expect(find.byType(TavernRunsPage), findsOneWidget);
    expect(find.byType(NativeTavernRunsPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-runs')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-run-other-run-id')), findsOneWidget);
    expect(find.text('future.kind'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tavern-run-other-run-id')));
    await _settle(tester);
    final whole = tester.widget<SelectableText>(find.byKey(const ValueKey('tavern-run-whole'))).data!;
    expect(whole, contains('"kind": "future.kind"'));
    expect(whole, contains('"note": "kept as is"'));
  });
}
