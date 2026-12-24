// Android world-book test regressions through the real native settings
// channel. Dart owns the draft, preview calls, tickets and result mapping.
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
import 'package:dsh_app/ui/tavern/native_tavern_lorebook_test_page.dart';
import 'package:dsh_app/ui/tavern/tavern_lorebook_test_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'tavern_lorebook_test_page_test.dart' show TracedPreviewTavern;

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

class _Gated extends PreviewTavern {
  _Gated() : super(tick: Duration.zero);

  final calls = <({String characterId, String text})>[];
  final pending = <Completer<Map<String, Object?>>>[];

  @override
  Future<Map<String, Object?>> previewCharacterBook(String characterId, String text, {String? chatId, int seed = 0}) {
    calls.add((characterId: characterId, text: text));
    final gate = Completer<Map<String, Object?>>();
    pending.add(gate);
    return gate.future;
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
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  PreviewTavern? tavern,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) => _pump(
  tester,
  page: const TavernLorebookTestPage(characterId: _character),
  tavern: tavern,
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
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _input(WidgetTester tester, NativePageViews views, String text) async {
  await _tap(tester, views, 'tavern-lore-test-input');
  final field = tester.widget<TextField>(find.byKey(const ValueKey('tavern-lore-test-input')));
  expect(field.autofocus, isTrue);
  expect(field.minLines, 2);
  expect(field.maxLines, 6);
  expect(field.keyboardType, TextInputType.multiline);
  await tester.enterText(find.byKey(const ValueKey('tavern-lore-test-input')), text);
  await tester.tap(find.byKey(const ValueKey('tavern-lore-test-input-save')));
  await _settle(tester);
}

Future<void> _run(WidgetTester tester, NativePageViews views) => _tap(tester, views, 'tavern-lore-test-run');

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native title, multiline draft, trim and preview arguments are unchanged', (tester) async {
    final tavern = TracedPreviewTavern();
    final result = await _open(tester, tavern: tavern);
    expect(find.byType(TavernLorebookTestPage), findsOneWidget);
    expect(find.byType(NativeTavernLorebookTestPage), findsOneWidget);
    expect(result.views.settings!['title'], zh.tavernLoreTestTitle);
    expect(result.views.settingsRow('tavern-lore-test-input')['title'], zh.tavernLoreTestInput);
    expect(result.views.settingsRow('tavern-lore-test-run')['title'], zh.tavernLoreTest);
    expect(
      result.views.settingsGroups.singleWhere((g) => g['id'] == 'tavern-lore-test-input-group')['footer'],
      zh.tavernLoreTestNote,
    );

    await _input(tester, result.views, '  地下室\n第二行  ');
    expect(result.views.settingsRow('tavern-lore-test-input')['detail'], '地下室');
    await _run(tester, result.views);
    expect(tavern.characterIds, [_character]);
    expect(tavern.lines, ['地下室\n第二行']);
    expect(result.views.settingsRows.map((row) => row['id']), everyElement(isNot(contains(_character))));
  });

  testWidgets('busy shows progress and rejects a duplicate test', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern);
    await _input(tester, result.views, '地下室');
    await _run(tester, result.views);
    expect(tavern.calls, [(characterId: _character, text: '地下室')]);
    expect(result.views.settingsRow('tavern-lore-test-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRow('tavern-lore-test-run')['enabled'], isFalse);
    final busy = _actions(tester);
    await Future<void>.sync(() => busy['tavern-lore-test-run']!(true));
    expect(tavern.calls, hasLength(1));
    await _tap(tester, result.views, 'tavern-lore-test-input');
    tavern.pending.single.complete({'activated': []});
    await _settle(tester);
    await tester.tap(find.byKey(const ValueKey('tavern-lore-test-input-save')));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-test-run')['enabled'], isTrue);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lore-test-none'), isFalse);
  });

  testWidgets('a failed preview keeps the original error and shows no old hits', (tester) async {
    final tavern = TracedPreviewTavern();
    final result = await _open(tester, tavern: tavern);
    await _input(tester, result.views, '地下室');
    await _run(tester, result.views);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lore-test-hits'), isTrue);
    tavern.fail = true;
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-lore-test-error')['detail'], contains('没能测：'));
    expect(result.views.settingsRow('tavern-lore-test-error')['detail'], contains('engine closed'));
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lore-test-hits'), isFalse);
  });

  testWidgets('no hits and overflow keep their original messages', (tester) async {
    final empty = await _open(tester, tavern: TracedPreviewTavern(answer: {'activated': []}));
    await _input(tester, empty.views, '今天天气不错');
    await _run(tester, empty.views);
    expect(empty.views.settingsRow('tavern-lore-test-none')['title'], zh.tavernLoreTestNone);

    final overflow = await _open(tester, tavern: TracedPreviewTavern(answer: {'activated': [], 'overflowed': true}));
    await _input(tester, overflow.views, '酒窖');
    await _run(tester, overflow.views);
    expect(overflow.views.settingsRow('tavern-lore-test-overflow')['title'], zh.tavernLoreTestOverflow);
  });

  testWidgets('hits keep title, reasons, positions, keywords, content and positional ids', (tester) async {
    final result = await _open(
      tester,
      tavern: TracedPreviewTavern(
        answer: {
          'overflowed': true,
          'activated': [
            {
              'uid': '0',
              'reason': 'keywords',
              'primaryKey': '酒窖',
              'secondaryMatches': ['钥匙'],
              'position': 4,
              'depth': 2,
              'order': 100,
              'content': '展开后的内容',
            },
            {'uid': '9', 'reason': 'sticky', 'position': 2, 'order': 5, 'content': '别的书来的\n第二行'},
            {'uid': '1', 'reason': 'decorator-activate', 'position': 7, 'order': 90, 'content': ''},
          ],
        },
      ),
    );
    await _input(tester, result.views, '酒窖的钥匙');
    await _run(tester, result.views);
    expect(result.views.settingsGroups.singleWhere((g) => g['id'] == 'tavern-lore-test-hits')['title'], '会带进提示词的（3）');
    expect(result.views.settingsRow('tavern-lore-hit-0')['title'], '地下室');
    expect(result.views.settingsRow('tavern-lore-hit-0')['detail'], contains('关键词「酒窖」 + 「钥匙」 · 倒数第 2 条消息处 · 顺序 100'));
    expect(result.views.settingsRow('tavern-lore-hit-0')['detail'], contains('展开后的内容'));
    expect(result.views.settingsRow('tavern-lore-hit-1')['title'], '别的书来的');
    expect(result.views.settingsRow('tavern-lore-hit-1')['detail'], contains('粘性，还在生效 · 作者注释旁 · 顺序 5'));
    expect(result.views.settingsRow('tavern-lore-hit-1')['enabled'], isFalse);
    expect(result.views.settingsRow('tavern-lore-hit-2')['title'], '常驻');
    expect(result.views.settingsRow('tavern-lore-hit-2')['detail'], contains('装饰器 · 出口 · 顺序 90'));
    expect(result.views.settingsRow('tavern-lore-test-overflow')['title'], zh.tavernLoreTestOverflow);
  });

  testWidgets('a hit opens the original entry editor and returning retries the last line', (tester) async {
    final tavern = TracedPreviewTavern();
    final result = await _open(tester, tavern: tavern);
    await _input(tester, result.views, '酒窖');
    await _run(tester, result.views);
    expect(tavern.lines, ['酒窖']);

    await _tap(tester, result.views, 'tavern-lore-hit-0');
    expect(find.byType(NativeTavernLorebookEntryPage), findsOneWidget);
    await _tap(tester, result.views, 'tavern-entry-constant', true);
    await _tap(tester, result.views, 'tavern-entry-save');
    expect(find.byType(NativeTavernLorebookTestPage), findsOneWidget);
    expect(tavern.lines, ['酒窖', '酒窖']);
    expect(result.views.settingsRow('tavern-lore-hit-0')['detail'], contains('常驻'));
  });

  testWidgets('cancelled input is discarded and an old input closure cannot open a new editor', (tester) async {
    final result = await _open(tester);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-lore-test-input');
    await tester.enterText(find.byKey(const ValueKey('tavern-lore-test-input')), '不保存');
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-test-input')['detail'], isNull);
    await _input(tester, result.views, '地下室');
    await Future<void>.sync(() => old['tavern-lore-test-input']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-lore-test-input')), findsNothing);
    expect(result.views.settingsRow('tavern-lore-test-input')['detail'], '地下室');
  });

  testWidgets('an older ticket cannot overwrite a newer preview or run again', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern);
    final old = _actions(tester);
    await _input(tester, result.views, '旧 line');
    await _run(tester, result.views);
    expect(result.views.settingsRow('tavern-lore-test-run')['enabled'], isFalse);

    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _input(tester, result.views, '新 line');
    await _run(tester, result.views);
    expect(tavern.calls, [(characterId: _character, text: '旧 line'), (characterId: _character, text: '新 line')]);
    tavern.pending[1].complete({'activated': []});
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-test-none')['title'], zh.tavernLoreTestNone);
    tavern.pending[0].complete({
      'activated': [
        {'uid': '0', 'reason': 'constant', 'position': 0, 'content': '旧结果'},
      ],
    });
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-test-none')['title'], zh.tavernLoreTestNone);
    await Future<void>.sync(() => old['tavern-lore-test-run']!(true));
    expect(tavern.calls, hasLength(2));
  });

  testWidgets('a late result cannot pop or write a replacement page', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern, pushRoute: true);
    await _openPushed(tester);
    await _input(tester, result.views, '旧页面');
    await _run(tester, result.views);
    Navigator.of(tester.element(find.byType(NativeTavernLorebookTestPage))).pop();
    await _settle(tester);
    expect(find.byType(NativeTavernLorebookTestPage), findsNothing);
    await _openPushed(tester);
    await _input(tester, result.views, '新页面');
    await _run(tester, result.views);
    tavern.pending[0].complete({'activated': []});
    await _settle(tester);
    expect(find.byType(NativeTavernLorebookTestPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-lore-test-busy')['title'], zh.commonInProgress);
    tavern.pending[1].complete({
      'activated': [
        {'uid': '0', 'reason': 'constant', 'position': 0, 'content': '新结果'},
      ],
    });
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-hit-0')['detail'], contains('新结果'));
  });

  testWidgets('a late error cannot replace a newer successful result', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern);
    await _input(tester, result.views, '旧错误');
    await _run(tester, result.views);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _input(tester, result.views, '新结果');
    await _run(tester, result.views);
    tavern.pending[1].complete({'activated': []});
    await _settle(tester);
    tavern.pending[0].completeError(StateError('old error'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-test-none')['title'], zh.tavernLoreTestNone);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lore-test-error'), isFalse);
  });

  testWidgets('character A-B-A retires old callbacks and drops the first character result', (tester) async {
    final tavern = _Gated();
    final selected = ValueNotifier<String>(_character);
    addTearDown(selected.dispose);
    final result = await _pump(
      tester,
      tavern: tavern,
      page: ValueListenableBuilder<String>(
        valueListenable: selected,
        builder: (_, characterId, _) => TavernLorebookTestPage(characterId: characterId),
      ),
    );
    final old = _actions(tester);
    await _input(tester, result.views, '旧角色');
    await _run(tester, result.views);
    selected.value = 'sample-navigator';
    await _settle(tester);
    selected.value = _character;
    await _settle(tester);
    await Future<void>.sync(() => old['tavern-lore-test-input']!(true));
    await Future<void>.sync(() => old['tavern-lore-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-lore-test-input')), findsNothing);
    expect(tavern.calls, hasLength(1));

    await _input(tester, result.views, '新角色');
    await _run(tester, result.views);
    tavern.pending[1].complete({'activated': []});
    await _settle(tester);
    tavern.pending[0].complete({
      'activated': [
        {'uid': '0', 'reason': 'constant', 'position': 0, 'content': '旧角色结果'},
      ],
    });
    await _settle(tester);
    expect(result.views.settingsRow('tavern-lore-test-none')['title'], zh.tavernLoreTestNone);
    expect(tavern.calls.map((call) => call.characterId), [_character, _character]);
  });

  testWidgets('host and connection A-B-A retire old input and test callbacks', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern);
    final old = _actions(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await Future<void>.sync(() => old['tavern-lore-test-input']!(true));
    await Future<void>.sync(() => old['tavern-lore-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-lore-test-input')), findsNothing);
    expect(tavern.calls, isEmpty);

    final carrier = engine.FakeSettingsHost();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    await tester.runAsync(() => client.mux.ready());
    final beforeConnection = _actions(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(
      HostConnection(client: client, isLocal: true),
    );
    await _settle(tester);
    _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    await Future<void>.sync(() => beforeConnection['tavern-lore-test-input']!(true));
    await Future<void>.sync(() => beforeConnection['tavern-lore-test-run']!(true));
    await _settle(tester);
    expect(find.byKey(const ValueKey('tavern-lore-test-input')), findsNothing);
    expect(tavern.calls, isEmpty);
  });

  testWidgets('an external entry change retires the captured hit and its raw snapshot', (tester) async {
    final tavern = PreviewTavern(tick: Duration.zero);
    final result = await _open(tester, tavern: tavern);
    await _input(tester, result.views, '酒窖');
    await _run(tester, result.views);
    final old = _actions(tester);
    await tester.runAsync(() => tavern.updateCharacterBookEntry(_character, 0, {'content': '外面改了内容'}));
    await _settle(tester);
    await Future<void>.sync(() => old['tavern-lore-hit-0']!(true));
    await _settle(tester);
    expect(find.byType(NativeTavernLorebookEntryPage), findsNothing);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-lore-hit-0'), isFalse);
  });

  testWidgets('native render failure retries in place or cancels without a Flutter fallback', (tester) async {
    final retry = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernLorebookTestPage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-lore-test-input')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.tavernLoreTestTitle);

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernLorebookTestPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final result = await _open(tester, os: 'linux');
    expect(find.byType(TavernLorebookTestPage), findsOneWidget);
    expect(find.byType(NativeTavernLorebookTestPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-lore-test-input')), findsOneWidget);
    await tester.enterText(find.byKey(const ValueKey('tavern-lore-test-input')), '地下室');
    await tester.tap(find.byKey(const ValueKey('tavern-lore-test-run')));
    await tester.pumpAndSettle();
    expect(find.text('地下室'), findsWidgets);
  });
}
