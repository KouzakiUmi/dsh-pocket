// Android preset editing uses the shared native settings page. Dart retains the
// original numbers, prefill, prompt/order mutations and every stale callback
// fence. Non-Android keeps the complete Flutter page.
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
import 'package:dsh_app/ui/tavern/native_tavern_preset_page.dart';
import 'package:dsh_app/ui/tavern/tavern_message_edit_page.dart';
import 'package:dsh_app/ui/tavern/tavern_preset_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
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

final _preset = jsonEncode({
  'temperature': 1.0,
  'openai_max_context': 16384,
  'openai_max_tokens': 1000,
  'top_p': '0.9',
  'presence_penalty': -0.5,
  'frequency_penalty': 0,
  'assistant_prefill': '你好，继续。',
  'extensions': {
    'dshgo': {
      'prefill': {'enabled': false, 'target': 'content'},
    },
  },
  'prompts': [
    {'identifier': 'main', 'name': '主提示', 'content': '你是林晚。'},
    {'identifier': 'chatHistory', 'name': 'Chat History', 'marker': true},
    {'identifier': 'jailbreak', 'name': '收尾指令', 'content': '保持角色。'},
  ],
  'prompt_order': [
    {
      'character_id': 100000,
      'order': [
        {'identifier': 'jailbreak', 'enabled': true},
      ],
    },
    {
      'character_id': 100001,
      'order': [
        {'identifier': 'main', 'enabled': true},
        {'identifier': 'chatHistory', 'enabled': true},
        {'identifier': 'jailbreak', 'enabled': false},
      ],
    },
  ],
});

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

class _ReadFailing extends PreviewTavern {
  _ReadFailing() : super(tick: Duration.zero);

  bool fail = true;

  @override
  Future<TavernPreset?> preset(String id) async {
    if (fail) throw StateError('preset read failed');
    return super.preset(id);
  }
}

class _WriteFailing extends PreviewTavern {
  _WriteFailing() : super(tick: Duration.zero);

  @override
  Future<TavernPresetImportResult> updatePreset(String presetId, Map<String, Object?> patch, {String? name}) =>
      Future.error(StateError('write refused'));
}

class _Refusing extends PreviewTavern {
  _Refusing() : super(tick: Duration.zero);

  @override
  Future<TavernPresetImportResult> updatePresetPrompt(String presetId, String identifier, Map<String, Object?> patch) =>
      Future.error(
        TavernPresetImportError([
          TavernPresetIssue(path: 'prompts[0].role', code: 'role', message: '这一条暂时不能改', identifier: identifier),
        ]),
      );
}

class _Gated extends PreviewTavern {
  _Gated() : super(tick: Duration.zero);

  final gate = Completer<void>();
  int calls = 0;

  @override
  Future<TavernPresetImportResult> updatePreset(String presetId, Map<String, Object?> patch, {String? name}) async {
    calls++;
    await gate.future;
    return super.updatePreset(presetId, patch, name: name);
  }
}

class _GatedOrder extends PreviewTavern {
  _GatedOrder() : super(tick: Duration.zero);

  final gate = Completer<void>();
  int calls = 0;

  @override
  Future<TavernPresetImportResult> setPresetOrder(String presetId, List<String> identifiers) async {
    calls++;
    await gate.future;
    return super.setPresetOrder(presetId, identifiers);
  }
}

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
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
  final home = pushRoute ? _Opener(page: page) : page;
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
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<(PreviewTavern, String)> _import(WidgetTester tester, PreviewTavern tavern, [String? preset]) async {
  SharedPreferences.setMockInitialValues({});
  final id = (await tester.runAsync(() => tavern.importPreset(preset ?? _preset, fileName: '长篇小说.json')))!.preset.id;
  return (tavern, id);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  PreviewTavern? using,
  String? preset,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final tavern = using ?? PreviewTavern(tick: Duration.zero);
  final (_, id) = await _import(tester, tavern, preset);
  return _pump(
    tester,
    page: TavernPresetPage(presetId: id),
    os: os,
    pushRoute: pushRoute,
    failNative: failNative,
    extra: [tavernProvider.overrideWith((ref) => tavern)],
  );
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

Future<Map<String, Object?>> _raw(WidgetTester tester, PreviewTavern tavern, String id) async =>
    (await tester.runAsync(() => tavern.preset(id)))!.raw;

Map<String, Object?> _prefill(Map<String, Object?> raw) => switch (raw['extensions']) {
  {'dshgo': {'prefill': final Map<String, Object?> p}} => p,
  _ => const {},
};

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

Future<void> _drag(WidgetTester tester, String id, int rows) async {
  final row = find.byKey(ValueKey('tavern-preset-order-$id'));
  final handle = find.descendant(of: row, matching: find.byIcon(AppIcons.dragHandle));
  final finger = await tester.startGesture(tester.getCenter(handle));
  await tester.pump(const Duration(milliseconds: 100));
  final height = tester.getSize(row).height;
  for (var i = 0; i < 12; i++) {
    await finger.moveBy(Offset(0, height * rows / 12));
    await tester.pump(const Duration(milliseconds: 16));
  }
  await tester.pump(const Duration(milliseconds: 300));
  await finger.up();
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and edits', () {
    testWidgets('Android renders the title, numbers, prefill and ordered prompt summaries', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernPresetPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], '长篇小说');
      expect(result.views.settingsRow('tavern-preset-context')['detail'], '16384');
      expect(result.views.settingsRow('tavern-preset-context-preset-16384')['value'], isTrue);
      expect(result.views.settingsRow('tavern-preset-reply')['detail'], '1000');
      expect(result.views.settingsRow('tavern-preset-temperature')['detail'], '1');
      expect(result.views.settingsRow('tavern-preset-top-p')['detail'], '0.9');
      expect(result.views.settingsRow('tavern-preset-prefill')['value'], isFalse);
      expect(result.views.settingsRow('tavern-preset-prefill-text')['detail'], '你好，继续。');
      expect(result.views.settingsRow('tavern-preset-prompt-0')['title'], '主提示');
      expect(result.views.settingsRow('tavern-preset-prompt-0')['detail'], contains('系统'));
      expect(result.views.settingsRow('tavern-preset-prompt-0')['detail'], contains('你是林晚。'));
      expect(result.views.settingsRow('tavern-preset-prompt-1')['detail'], zh.tavernPresetMarker);
      expect(result.views.settingsRow('tavern-preset-prompt-2')['value'], isFalse);
      expect(result.views.settingsRow('tavern-preset-prompt-2')['detail'], contains(zh.tavernPresetPromptOff));
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains('preset-0')));
    });

    testWidgets('numbers keep their presets and custom range; prefill keeps every merged field', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final (_, id) = await _import(tester, tavern);
      final result = await _pump(
        tester,
        page: TavernPresetPage(presetId: id),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _tap(tester, result.views, 'tavern-preset-context-preset-32768');
      await _tap(tester, result.views, 'tavern-preset-temperature-preset-1.3');
      var raw = await _raw(tester, tavern, id);
      expect((raw['openai_max_context'], raw['temperature']), (32768, 1.3));

      await _tap(tester, result.views, 'tavern-preset-context');
      await tester.enterText(find.byType(TextField).last, '12');
      await tester.tap(find.text(zh.commonSave));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsOneWidget);
      expect((await _raw(tester, tavern, id))['openai_max_context'], 32768);
      await tester.enterText(find.byType(TextField).last, '2000000');
      await tester.tap(find.text(zh.commonSave));
      await _settle(tester);
      expect((await _raw(tester, tavern, id))['openai_max_context'], 2000000);

      await _tap(tester, result.views, 'tavern-preset-prefill', true);
      await _tap(tester, result.views, 'tavern-preset-prefill-target-reasoning');
      await _tap(tester, result.views, 'tavern-preset-prefill-text');
      expect(find.byType(TavernMessageEditPage), findsOneWidget);
      await tester.enterText(find.byKey(const ValueKey('tavern-message-field')), '新的开头\n第二行');
      await tester.tap(find.byKey(const ValueKey('tavern-message-save')));
      await _settle(tester);
      raw = await _raw(tester, tavern, id);
      expect(_prefill(raw), {'enabled': true, 'target': 'reasoning'});
      expect(raw['assistant_prefill'], '新的开头\n第二行');
      expect(raw['prompts'], isA<List<Object?>>().having((p) => p.length, 'length', 3));
    });

    testWidgets('a prompt edits text, role, position, depth, order and override lock', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final (_, id) = await _import(tester, tavern);
      final result = await _pump(
        tester,
        page: TavernPresetPage(presetId: id),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _tap(tester, result.views, 'tavern-preset-prompt-0-edit');
      await tester.tap(find.byKey(const ValueKey('tavern-prompt-content')));
      await _settle(tester);
      await tester.enterText(find.byKey(const ValueKey('tavern-message-field')), '你是林晚，旅店的老板娘。');
      await tester.tap(find.byKey(const ValueKey('tavern-message-save')));
      await _settle(tester);
      await tester.tap(
        find.descendant(of: find.byKey(const ValueKey('tavern-prompt-role')), matching: find.text('用户')),
      );
      await _settle(tester);
      await tester.tap(
        find.descendant(of: find.byKey(const ValueKey('tavern-prompt-position')), matching: find.text('对话中')),
      );
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-prompt-depth-up')));
      await _settle(tester);
      await tester.tap(find.byKey(const ValueKey('tavern-prompt-order-down')));
      await _settle(tester);
      final forbid = find.byKey(const ValueKey('tavern-prompt-forbid'));
      await tester.ensureVisible(forbid);
      await tester.tap(find.descendant(of: forbid, matching: find.byType(Switch)));
      await _settle(tester);
      final saved = ((await _raw(tester, tavern, id))['prompts'] as List).first as Map<String, Object?>;
      expect(saved['content'], '你是林晚，旅店的老板娘。');
      expect(
        (
          saved['role'],
          saved['injection_position'],
          saved['injection_depth'],
          saved['injection_order'],
          saved['forbid_overrides'],
        ),
        ('user', 1, 5, 99, true),
      );
      Navigator.of(tester.element(find.byKey(const ValueKey('tavern-prompt-content')))).pop();
      await _settle(tester);
      final detail = result.views.settingsRow('tavern-preset-prompt-0')['detail'] as String;
      expect(detail, contains('用户'));
      expect(detail, contains('对话中'));
      expect(detail, contains('深度 5'));
      expect(detail, contains('同深度的先后 99'));
      expect(detail, contains('不让角色卡覆盖'));
    });

    testWidgets('drag ordering saves the complete order and keeps each enabled flag', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final (_, id) = await _import(tester, tavern);
      final result = await _pump(
        tester,
        page: TavernPresetPage(presetId: id),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _tap(tester, result.views, 'tavern-preset-order');
      expect(find.text('拖右侧把手排序。提示词按此顺序发出，关闭的项留在原位。'), findsOneWidget);
      await _drag(tester, 'jailbreak', -2);
      final prompts = tavernPresetPrompts(await _raw(tester, tavern, id));
      expect(prompts.map((p) => p.id), ['jailbreak', 'main', 'chatHistory']);
      expect(prompts.map((p) => p.enabled), [false, true, true]);
    });

    testWidgets('a prompt switch saves without opening its editor', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final (_, id) = await _import(tester, tavern);
      final result = await _pump(
        tester,
        page: TavernPresetPage(presetId: id),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _tap(tester, result.views, 'tavern-preset-prompt-2', true);
      expect(tavernPresetPrompts(await _raw(tester, tavern, id)).last.enabled, isTrue);
      expect(find.byKey(const ValueKey('tavern-prompt-content')), findsNothing);
    });
  });

  group('errors and native failure', () {
    testWidgets('a preset read error retries in place and then renders the preset', (tester) async {
      final tavern = _ReadFailing();
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-preset-loading')['detail'], contains('preset read failed'));
      tavern.fail = false;
      await _tap(tester, result.views, 'tavern-preset-refresh');
      expect(result.views.settings!['title'], '长篇小说');
    });

    testWidgets('write and prompt errors keep the page editable and show the original messages', (tester) async {
      final failing = _WriteFailing();
      final result = await _open(tester, using: failing);
      await _tap(tester, result.views, 'tavern-preset-prefill', true);
      expect(result.views.settingsRow('tavern-preset-error')['detail'], zh.commonSaveFailed);
      expect(result.views.settingsRow('tavern-preset-prefill')['enabled'], isTrue);

      final refusing = _Refusing();
      final refused = await _open(tester, using: refusing);
      await _tap(tester, refused.views, 'tavern-preset-prompt-0-edit');
      await tester.tap(
        find.descendant(of: find.byKey(const ValueKey('tavern-prompt-role')), matching: find.text('助手')),
      );
      await _settle(tester);
      expect(find.text('这一条暂时不能改'), findsOneWidget);
    });

    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], '长篇小说');

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });
  });

  group('stale ownership and busy writes', () {
    testWidgets('host A-B-A retires old row closures', (tester) async {
      final gated = _Gated();
      final result = await _open(tester, using: gated);
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await Future<void>.sync(() => old['tavern-preset-temperature-preset-1.3']!(true));
      await _settle(tester);
      expect(gated.calls, 0);
      expect(result.views.settingsRow('tavern-preset-temperature')['detail'], '1');
    });

    testWidgets('busy rejects duplicate writes and a late host-round-trip error is ignored', (tester) async {
      final gated = _Gated();
      final result = await _open(tester, using: gated);
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-preset-temperature-preset-1.3');
      expect(gated.calls, 1);
      expect(result.views.settingsRow('tavern-preset-temperature')['enabled'], isFalse);
      await Future<void>.sync(() => old['tavern-preset-temperature-preset-1.5']!(true));
      expect(gated.calls, 1);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gated.gate.complete();
      await _settle(tester);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-preset-error'), isFalse);
      expect(result.views.settingsRow('tavern-preset-temperature')['enabled'], isTrue);
    });

    testWidgets('connection A-B-A retires callbacks even when the same client returns', (tester) async {
      final gated = _Gated();
      final result = await _open(tester, using: gated);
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
      await Future<void>.sync(() => old['tavern-preset-prefill']!(true));
      await _settle(tester);
      expect(gated.calls, 0);
      expect(result.views.settingsRow('tavern-preset-prefill')['value'], isFalse);
    });

    testWidgets('an external preset document change retires an open prompt editor', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final (_, id) = await _import(tester, tavern);
      final result = await _pump(
        tester,
        page: TavernPresetPage(presetId: id),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _tap(tester, result.views, 'tavern-preset-prompt-0-edit');
      expect(find.byKey(const ValueKey('tavern-prompt-content')), findsOneWidget);
      await tester.runAsync(() => tavern.updatePreset(id, {'temperature': 1.2}));
      await _settle(tester);
      expect(find.byKey(const ValueKey('tavern-prompt-content')), findsNothing);
      expect(result.views.settingsRow('tavern-preset-temperature')['detail'], '1.2');
    });

    testWidgets('a replacement preset retires old rows and a late text editor cannot write the new preset', (
      tester,
    ) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final (_, first) = await _import(tester, tavern);
      final second = (await tester.runAsync(() => tavern.importPreset(_preset, fileName: '另一个.json')))!.preset.id;
      final selected = ValueNotifier(first);
      addTearDown(selected.dispose);
      final result = await _pump(
        tester,
        page: ValueListenableBuilder<String>(
          valueListenable: selected,
          builder: (_, id, _) => TavernPresetPage(presetId: id),
        ),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-preset-prompt-0-edit');
      await tester.tap(find.byKey(const ValueKey('tavern-prompt-content')));
      await _settle(tester);
      selected.value = second;
      await _settle(tester);
      await Future<void>.sync(() => old['tavern-preset-temperature-preset-1.3']!(true));
      expect((await _raw(tester, tavern, second))['temperature'], 1.0);
      await tester.enterText(find.byKey(const ValueKey('tavern-message-field')), '迟到的旧文本');
      await tester.tap(find.byKey(const ValueKey('tavern-message-save')));
      await _settle(tester);
      expect(tavernPresetPrompts(await _raw(tester, tavern, second)).first.content, '你是林晚。');
      expect(result.views.settings!['title'], '另一个');
    });

    testWidgets('unmount ignores a late write and cannot pop a newly opened preset page', (tester) async {
      final gated = _Gated();
      final tavern = gated;
      final (_, first) = await _import(tester, tavern);
      final second = (await tester.runAsync(() => tavern.importPreset(_preset, fileName: '第二个.json')))!.preset.id;
      final selected = ValueNotifier(first);
      addTearDown(selected.dispose);
      final result = await _pump(
        tester,
        page: ValueListenableBuilder<String>(
          valueListenable: selected,
          builder: (_, id, _) => TavernPresetPage(presetId: id),
        ),
        pushRoute: true,
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-preset-temperature-preset-1.3');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernPresetPage), findsNothing);
      await _openPushed(tester);
      selected.value = second;
      await _settle(tester);
      gated.gate.complete();
      await _settle(tester);
      expect(find.byType(NativeTavernPresetPage), findsOneWidget);
      expect(result.views.settings!['title'], '第二个');
      expect((await _raw(tester, tavern, second))['temperature'], 1.0);
    });

    testWidgets('a late order receipt cannot change the replacement preset', (tester) async {
      final tavern = _GatedOrder();
      final (_, first) = await _import(tester, tavern);
      final second = (await tester.runAsync(() => tavern.importPreset(_preset, fileName: '替换.json')))!.preset.id;
      final selected = ValueNotifier(first);
      addTearDown(selected.dispose);
      final result = await _pump(
        tester,
        page: ValueListenableBuilder<String>(
          valueListenable: selected,
          builder: (_, id, _) => TavernPresetPage(presetId: id),
        ),
        extra: [tavernProvider.overrideWith((ref) => tavern)],
      );
      await _tap(tester, result.views, 'tavern-preset-order');
      await _drag(tester, 'jailbreak', -2);
      expect(tavern.calls, 1);
      Navigator.of(tester.element(find.byKey(const ValueKey('tavern-preset-order-list')))).pop();
      await _settle(tester);
      selected.value = second;
      await _settle(tester);
      tavern.gate.complete();
      await _settle(tester);
      expect(tavernPresetPrompts(await _raw(tester, tavern, second)).map((p) => p.id), [
        'main',
        'chatHistory',
        'jailbreak',
      ]);
      expect(result.views.settings!['title'], '替换');
    });
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final result = await _open(tester, os: 'linux');
    expect(find.byType(TavernPresetPage), findsOneWidget);
    expect(find.byType(NativeTavernPresetPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-preset-context')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-preset-prefill')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-preset-prompt-main')), findsOneWidget);
    expect(find.text('长篇小说'), findsWidgets);
  });
}
