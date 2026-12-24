// Android regex testing uses the shared native settings page. Dart retains the
// input draft, protected worker, forced display rule, tickets and result mapping.
// Non-Android keeps the complete original Flutter page.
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
import 'package:dsh_app/ui/tavern/native_tavern_regex_test_page.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_test_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

typedef _Call = ({RegexScript rule, String input, RegexWorker worker, int placement});

class _Runner {
  final calls = <_Call>[];
  final pending = <Completer<RegexDisplayResult>>[];
  Future<RegexDisplayResult> Function(_Call call)? answer;
  bool gated = false;

  Future<RegexDisplayResult> call(RegexScript rule, String input, RegexWorker worker, int placement) {
    final call = (rule: rule, input: input, worker: worker, placement: placement);
    calls.add(call);
    final handler = answer;
    if (handler != null) return handler(call);
    if (gated) {
      final gate = Completer<RegexDisplayResult>();
      pending.add(gate);
      return gate.future;
    }
    return Future.value(RegexDisplayResult(text: input));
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

typedef _Pumped = ({NativePageViews views, _Host host, PreviewTavern tavern, TavernRegexScript script});

TavernRegexScript _script({
  String id = 'regex-sample',
  String find = r'/雨/g',
  String replace = '雪',
  Map<String, Object?> extra = const {},
}) {
  final raw = <String, Object?>{
    'scriptName': '测试规则',
    'findRegex': find,
    'replaceString': replace,
    ...extra,
  };
  return TavernRegexScript(
    id: id,
    sourceText: jsonEncode(raw),
    raw: raw,
    importedAt: DateTime.utc(2026, 1, 1),
  );
}

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
  required TavernRegexScript script,
  PreviewTavern? tavern,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  final selectedTavern = tavern ?? PreviewTavern(tick: Duration.zero);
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
        tavernProvider.overrideWith((ref) => selectedTavern),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, tavern: selectedTavern, script: script);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  TavernRegexScript? script,
  _Runner? runner,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) {
  final selected = script ?? _script();
  return _pump(
    tester,
    page: TavernRegexTestPage(script: selected, runDisplay: runner),
    script: selected,
    os: os,
    pushRoute: pushRoute,
    failNative: failNative,
  );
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

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _input(WidgetTester tester, NativePageViews views, String text) async {
  await _tap(tester, views, 'tavern-regex-test-input');
  final field = tester.widget<TextField>(find.byKey(const ValueKey('tavern-regex-test-input')));
  expect(field.autofocus, isTrue);
  expect(field.minLines, 3);
  expect(field.maxLines, 8);
  expect(field.keyboardType, TextInputType.multiline);
  expect(field.decoration?.hintText, lookupL10n(AppLocale.zhCN).tavernRegexTestHint);
  await tester.enterText(find.byKey(const ValueKey('tavern-regex-test-input')), text);
  await tester.tap(find.byKey(const ValueKey('tavern-regex-test-input-save')));
  await _settle(tester);
}

Future<void> _run(WidgetTester tester, NativePageViews views) => _tap(tester, views, 'tavern-regex-test-run');

Future<void> _runReal(WidgetTester tester, NativePageViews views) async {
  await _run(tester, views);
  for (var i = 0; i < 40; i++) {
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
    await tester.pump();
    if (views.settingsRow('tavern-regex-test-run')['enabled'] == true) break;
  }
  await _settle(tester);
}

Future<void> _leave(WidgetTester tester) async {
  await tester.pumpWidget(const SizedBox.shrink());
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 100)));
  await tester.pump(const Duration(seconds: 2));
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native title, stable summaries, multiline input, forced rule and execution arguments stay intact', (
    tester,
  ) async {
    final script = _script(
      find: r'/{{char}}/g',
      replace: '她',
      extra: {
        'disabled': true,
        'markdownOnly': false,
        'promptOnly': true,
        'placement': [1, 5],
        'minDepth': 4,
        'maxDepth': 9,
        'x-card': {'keep': true},
      },
    );
    final runner = _Runner()
      ..answer = (call) async => RegexDisplayResult(text: '替换后\n第二行', replacements: 2);
    final result = await _open(tester, script: script, runner: runner);
    final views = result.views;
    expect(find.byType(TavernRegexTestPage), findsOneWidget);
    expect(find.byType(NativeTavernRegexTestPage), findsOneWidget);
    expect(views.settings!['title'], zh.tavernRegexTest);
    expect(views.settingsRow('tavern-regex-test-find')['title'], zh.tavernRegexTestFind);
    expect(views.settingsRow('tavern-regex-test-find')['detail'], script.patternText);
    expect(views.settingsRow('tavern-regex-test-find')['mono'], isTrue);
    expect(views.settingsRow('tavern-regex-test-replace')['title'], zh.tavernRegexTestReplace);
    expect(views.settingsRow('tavern-regex-test-replace')['detail'], script.replacementText);
    expect(views.settingsRow('tavern-regex-test-replace')['mono'], isTrue);
    expect(views.settingsRow('tavern-regex-test-input')['title'], zh.tavernRegexTestInput);
    expect(views.settingsRow('tavern-regex-test-run')['title'], zh.tavernRegexTest);
    expect(
      views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-regex-test-fields')['footer'],
      '${zh.tavernRegexTestNote}\n${zh.tavernRegexTestMacros}',
    );
    expect(
      views.settingsRows.map((row) => row['id']).whereType<String>(),
      everyElement(isNot(anyOf(contains(script.id), contains(script.patternText)))),
    );

    await _input(tester, views, '第一行\n第二行');
    expect(views.settingsRow('tavern-regex-test-input')['detail'], '第一行');
    await _run(tester, views);
    final first = runner.calls.single;
    expect(first.input, '第一行\n第二行');
    expect(first.placement, RegexPlacement.aiOutput);
    // The execution view is built from raw ST fields; the library's internal
    // id is not part of that JSON and therefore remains empty, as before.
    expect(first.rule.id, isEmpty);
    expect(first.rule.findRegex, script.patternText);
    expect(first.rule.replaceString, script.replacementText);
    expect(first.rule.disabled, isFalse);
    expect(first.rule.markdownOnly, isTrue);
    expect(first.rule.promptOnly, isFalse);
    expect(first.rule.placement, [RegexPlacement.aiOutput]);
    expect(first.rule.minDepth, isNull);
    expect(first.rule.maxDepth, isNull);
    expect(
      views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-regex-test-output-group')['title'],
      '替换后（2 处）',
    );
    expect(views.settingsRow('tavern-regex-test-output')['title'], '替换后\n第二行');

    runner.answer = (call) async => RegexDisplayResult(text: call.input);
    await _input(tester, views, '没有匹配');
    await _run(tester, views);
    expect(runner.calls, hasLength(2));
    expect(identical(runner.calls.first.worker, runner.calls.last.worker), isTrue);
    expect(views.settingsRow('tavern-regex-test-none')['title'], zh.tavernRegexTestNone);
  });

  testWidgets('Android runs the real protected engine and keeps replacement output', (tester) async {
    final result = await _open(
      tester,
      script: _script(find: r'/\*([^*]+)\*/g', replace: '（$1）'),
    );
    await _input(tester, result.views, '*看了你一眼* 好啊。*笑*');
    await _runReal(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '（看了你一眼） 好啊。（笑）');
    await _leave(tester);
  });

  testWidgets('busy rejects duplicate tests and a result covered by the input dialog is discarded', (tester) async {
    final runner = _Runner()..gated = true;
    final result = await _open(tester, runner: runner);
    await _input(tester, result.views, '旧输入');
    final before = _actions(tester);
    await _run(tester, result.views);
    expect(runner.calls, hasLength(1));
    expect(result.views.settingsRow('tavern-regex-test-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRow('tavern-regex-test-run')['enabled'], isFalse);
    await Future<void>.sync(() => before['tavern-regex-test-run']!(true));
    expect(runner.calls, hasLength(1));

    await _tap(tester, result.views, 'tavern-regex-test-input');
    await tester.enterText(find.byKey(const ValueKey('tavern-regex-test-input')), '新输入');
    runner.pending.single.complete(RegexDisplayResult(text: '旧结果', replacements: 1));
    await _settle(tester);
    await tester.tap(find.byKey(const ValueKey('tavern-regex-test-input-save')));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-regex-test-input')['detail'], '新输入');
    expect(result.views.settingsRow('tavern-regex-test-run')['enabled'], isTrue);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-output'), isFalse);
  });

  testWidgets('a new busy test hides the previous result until its own receipt arrives', (tester) async {
    final runner = _Runner()
      ..answer = (call) async => RegexDisplayResult(text: '旧结果', replacements: 1);
    final result = await _open(tester, runner: runner);
    await _input(tester, result.views, '雨');
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '旧结果');

    runner.answer = null;
    runner.gated = true;
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-output'), isFalse);
    runner.pending.single.complete(RegexDisplayResult(text: '新结果', replacements: 1));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '新结果');
  });

  testWidgets('a failed test keeps the original error, clears old output and allows retry', (tester) async {
    final runner = _Runner()
      ..answer = (call) async => RegexDisplayResult(text: '旧输出', replacements: 1);
    final result = await _open(tester, runner: runner);
    await _input(tester, result.views, '雨');
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '旧输出');

    runner.answer = (call) async => throw StateError('engine closed');
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-error')['detail'], contains('没能试：'));
    expect(result.views.settingsRow('tavern-regex-test-error')['detail'], contains('engine closed'));
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-output'), isFalse);

    runner.answer = (call) async => RegexDisplayResult(text: '新输出', replacements: 1);
    await _run(tester, result.views);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-error'), isFalse);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '新输出');
  });

  testWidgets('warnings, no replacements and output keep their original result semantics', (tester) async {
    final runner = _Runner()
      ..answer = (call) async => RegexDisplayResult(
        text: '原文',
        warnings: const [
          RegexDisplayWarning(
            ruleId: 'regex-sample',
            ruleName: '测试规则',
            ruleIndex: 0,
            reason: 'incompatible-pattern',
            message: '这条规则被跳过。',
          ),
        ],
      );
    final result = await _open(tester, runner: runner);
    await _input(tester, result.views, '原文');
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-warning-0')['title'], '这条规则被跳过。');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-none'), isFalse);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-output'), isFalse);

    runner.answer = (call) async => RegexDisplayResult(text: call.input);
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-none')['title'], zh.tavernRegexTestNone);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-warning-0'), isFalse);

    runner.answer = (call) async => RegexDisplayResult(text: '', replacements: 1);
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], zh.tavernRegexTestResult(1));
  });

  testWidgets('host A-B-A retires old callbacks and an older ticket cannot overwrite a newer result or error', (
    tester,
  ) async {
    final runner = _Runner()..gated = true;
    final result = await _open(tester, runner: runner);
    await _input(tester, result.views, '旧输入');
    final old = _actions(tester);
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-regex-test-run')['enabled'], isFalse);

    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _input(tester, result.views, '新输入');
    await _run(tester, result.views);
    expect(runner.calls.map((call) => call.input), ['旧输入', '新输入']);
    runner.pending[1].complete(RegexDisplayResult(text: '新结果', replacements: 1));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '新结果');

    runner.pending[0].completeError(StateError('old error'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '新结果');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-test-error'), isFalse);
    await Future<void>.sync(() => old['tavern-regex-test-run']!(true));
    expect(runner.calls, hasLength(2));
  });

  testWidgets('script A-B-A retires old input and test closures and drops the first script result', (tester) async {
    final runner = _Runner()..gated = true;
    final a = _script(id: 'regex-a', find: '/甲/g');
    final b = _script(id: 'regex-b', find: '/乙/g');
    final selected = ValueNotifier<TavernRegexScript>(a);
    addTearDown(selected.dispose);
    final result = await _pump(
      tester,
      page: ValueListenableBuilder<TavernRegexScript>(
        valueListenable: selected,
        builder: (_, script, _) => TavernRegexTestPage(script: script, runDisplay: runner),
      ),
      script: a,
    );
    final old = _actions(tester);
    await _input(tester, result.views, '旧脚本输入');
    await _run(tester, result.views);
    selected.value = b;
    await _settle(tester);
    selected.value = a;
    await _settle(tester);
    await Future<void>.sync(() => old['tavern-regex-test-input']!(true));
    await Future<void>.sync(() => old['tavern-regex-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-regex-test-input')), findsNothing);
    expect(runner.calls, hasLength(1));
    expect(result.views.settingsRow('tavern-regex-test-find')['detail'], a.patternText);

    await _input(tester, result.views, '新脚本输入');
    await _run(tester, result.views);
    runner.pending[1].complete(RegexDisplayResult(text: '新脚本结果', replacements: 1));
    await _settle(tester);
    runner.pending[0].complete(RegexDisplayResult(text: '旧脚本结果', replacements: 1));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '新脚本结果');
    expect(runner.calls.map((call) => call.rule.findRegex), ['/甲/g', '/甲/g']);
  });

  testWidgets('active and live connection A-B-A retire old callbacks even when no client remains', (tester) async {
    final runner = _Runner()..gated = true;
    final result = await _open(tester, runner: runner);
    final old = _actions(tester);
    final carrier = engine.FakeSettingsHost();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    await tester.runAsync(() => client.mux.ready());
    final connection = HostConnection(client: client, isLocal: true);
    _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(connection);
    await _settle(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    await Future<void>.sync(() => old['tavern-regex-test-input']!(true));
    await Future<void>.sync(() => old['tavern-regex-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-regex-test-input')), findsNothing);
    expect(runner.calls, isEmpty);

    final beforeLive = _actions(tester);
    _container(tester).read(_liveConnectionProvider.notifier).state = connection;
    await _settle(tester);
    _container(tester).read(_liveConnectionProvider.notifier).state = null;
    await _settle(tester);
    await Future<void>.sync(() => beforeLive['tavern-regex-test-input']!(true));
    await Future<void>.sync(() => beforeLive['tavern-regex-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-regex-test-input')), findsNothing);
    expect(runner.calls, isEmpty);
  });

  testWidgets('a host change closes an old input dialog and discards its temporary text', (tester) async {
    final result = await _open(tester);
    await _tap(tester, result.views, 'tavern-regex-test-input');
    await tester.enterText(find.byKey(const ValueKey('tavern-regex-test-input')), '不保存');
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(result.views.settingsRow('tavern-regex-test-input')['detail'], isNull);
  });

  testWidgets('returning from an unrelated route retires closures captured before it', (tester) async {
    final runner = _Runner()..gated = true;
    final result = await _open(tester, runner: runner, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    final navigator = Navigator.of(tester.element(find.byType(NativeTavernRegexTestPage)));
    final covered = navigator.push<void>(
      MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
    );
    await _settle(tester);
    navigator.pop();
    await covered;
    await _settle(tester);
    await Future<void>.sync(() => old['tavern-regex-test-input']!(true));
    await Future<void>.sync(() => old['tavern-regex-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-regex-test-input')), findsNothing);
    expect(runner.calls, isEmpty);
  });

  testWidgets('a late result cannot pop or overwrite a replacement page', (tester) async {
    final runner = _Runner()..gated = true;
    final result = await _open(tester, runner: runner, pushRoute: true);
    await _openPushed(tester);
    await _input(tester, result.views, '旧页面');
    await _run(tester, result.views);
    Navigator.of(tester.element(find.byType(NativeTavernRegexTestPage))).pop();
    await _settle(tester);
    expect(find.byType(NativeTavernRegexTestPage), findsNothing);

    await _openPushed(tester);
    await _input(tester, result.views, '新页面');
    await _run(tester, result.views);
    runner.pending[0].complete(RegexDisplayResult(text: '旧页面结果', replacements: 1));
    await _settle(tester);
    expect(find.byType(NativeTavernRegexTestPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-regex-test-busy')['title'], zh.commonInProgress);
    runner.pending[1].complete(RegexDisplayResult(text: '新页面结果', replacements: 1));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-regex-test-output')['title'], '新页面结果');
  });

  testWidgets('unmount closes the worker and ignores a late result', (tester) async {
    final runner = _Runner()..gated = true;
    final result = await _open(tester, runner: runner);
    await _input(tester, result.views, '雨');
    await _run(tester, result.views);
    final worker = runner.calls.single.worker;
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.runAsync(() async {
      final closed = await worker.findCaptures('/雨/g', '雨', references: const [], maxMatches: 1);
      expect(closed.code, 'worker-closed');
      expect(closed.skipped, isTrue);
    });
    runner.pending.single.complete(RegexDisplayResult(text: '迟到结果', replacements: 1));
    await _settle(tester);
    expect(find.byType(NativeTavernRegexTestPage), findsNothing);
  });

  testWidgets('native render failure retries in place or cancels without a Flutter fallback', (tester) async {
    final retry = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernRegexTestPage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-regex-test-input')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.tavernRegexTest);

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernRegexTestPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final runner = _Runner();
    final result = await _open(tester, runner: runner, os: 'linux');
    expect(find.byType(TavernRegexTestPage), findsOneWidget);
    expect(find.byType(NativeTavernRegexTestPage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.text(result.script.patternText), findsOneWidget);
    final field = tester.widget<TextField>(find.byKey(const ValueKey('tavern-regex-test-input')));
    expect(field.autofocus, isTrue);
    expect(field.minLines, 3);
    expect(field.maxLines, 8);
    expect(field.keyboardType, TextInputType.multiline);
    expect(find.byKey(const ValueKey('tavern-regex-test-run')), findsOneWidget);
    expect(runner.calls, isEmpty);
  });
}
