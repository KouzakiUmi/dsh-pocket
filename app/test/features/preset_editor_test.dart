// Agent 预设: 新建 / 复制 / 编辑 hand creator mode the exact bundle (a new
// conversation switched to `cordis`, one request with both files), 删除
// removes the declaring bundle; goldens (light + dark). Regenerate with
// `flutter test --update-goldens test/features/preset_editor_test.dart`.

import 'dart:async';
import 'dart:io';

import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/schedule_editor_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/features/agent_presets_page.dart';
import 'package:dsh_app/ui/features/preset_editor/preset_editor_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../plugins/support/fake_plugin_host.dart';
import '../support/native_settings_view.dart';

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;

  void leave() => state = const HostRef.ssh('other');
}

class _PresetViews {
  _PresetViews(this.tester) {
    mockNativeSettingsView((channel, model) {
      final key = (model['groups'] as List).first['id'] as String;
      pages[key] = (channel, model);
    });
  }

  final WidgetTester tester;
  final pages = <String, (MethodChannel, Map)>{};
  Map get editor => pages['identity']!.$2;
  Iterable<Map> get rows => (editor['groups'] as List).cast<Map>().expand((g) => (g['rows'] as List).cast<Map>());
  Map row(String id) => rows.singleWhere((r) => r['id'] == id);

  Future<void> send(String id, {Object value = true, String page = 'identity', int? epoch, bool back = false}) async {
    final (channel, model) = pages[page]!;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall(back ? 'back' : 'row', {'viewEpoch': epoch ?? model['viewEpoch'], 'id': id, 'value': value}),
      ),
      (_) {},
    );
    await pumpFrames(tester, 8);
  }
}

String _fixture(String id) => File('test/features/fixtures/preset_$id.yaml').readAsStringSync();

class _Sessions extends SessionsController {
  int creates = 0;

  @override
  Future<List<SessionSummary>> build() async => const [];

  @override
  Future<String> createForConnection(
    HostConnection conn, {
    required bool Function() isCurrent,
    bool autoApprove = true,
    String? agentPreset,
    void Function(String?, String)? onPresetFallback,
  }) async {
    creates++;
    return 'new-1';
  }

  @override
  Future<void> refresh() async {}
}

class _Settings extends SettingsController {
  @override
  AppSettings build() => const AppSettings(loaded: true);
}

class _Current extends CurrentSessionController {
  @override
  String? build() => null;
}

const _reviewBundle = {
  'name': '@local/dsh-preset-review',
  'official': false,
  'availability': 'profile',
  'enabled': true,
  'installed': true,
  'optional': false,
  'removable': true,
  'rows': [
    {'rowId': 'preset-review', 'moduleName': '@deepseek-ai/dsh-agent-preset'},
  ],
  'overrides': <Object?>[],
};

void main() {
  setUpAll(loadTestFonts);

  late FakePluginCarrier carrier;
  late DshClient client;
  late _Sessions sessions;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    carrier = FakePluginCarrier();
    client = DshClient.withCarrier(carrier);
    sessions = _Sessions();
    carrier.handlers['agentPresets/list'] = (_) => {
      'presets': [
        {'id': 'standard', 'order': 1, 'isDefault': true},
        {'id': 'ptc', 'order': 2, 'isDefault': false},
        {'id': 'minimal', 'order': 3, 'isDefault': false},
        {'id': 'cordis', 'order': 4, 'isDefault': false},
        {'id': 'review', 'order': 10, 'isDefault': false, 'name': '代码审查', 'description': '只读审查改动'},
      ],
    };
    carrier.handlers['agentPresets/read'] = (args) {
      final id = args['agentPreset']! as String;
      return {'agentPreset': id, 'content': _fixture(id == 'review' ? 'standard' : id)};
    };
    carrier.handlers['pluginManager/listBundles'] = (_) => [_reviewBundle];
    carrier.handlers['agentPresets/select'] = (args) => args['agentPreset'];
    carrier.handlers['session/prompt'] = (_) => {'accepted': true};
  });
  tearDown(() => client.close());

  List<Override> overrides() => [
    activeConnectionProvider.overrideWithValue(AsyncData(fakeHost(client))),
    sessionsProvider.overrideWith(() => sessions),
    currentSessionProvider.overrideWith(_Current.new),
    settingsProvider.overrideWith(_Settings.new),
    localRuntimeProvider.overrideWith(StaticRuntime.new),
    deviceTimeZoneProvider.overrideWith((ref) async => 'Asia/Shanghai'),
  ];

  Future<void> pump(WidgetTester tester, Widget page, {Brightness brightness = Brightness.light}) async {
    usePhoneView(tester);
    await tester.pumpWidget(testApp(page, brightness: brightness, overrides: overrides()));
    await pumpFrames(tester, 8);
  }

  Future<void> reveal(WidgetTester tester, Finder finder) async {
    await tester.scrollUntilVisible(finder, 200, scrollable: find.byType(Scrollable).first);
    await Scrollable.ensureVisible(tester.element(finder), alignment: 0.4);
    await pumpFrames(tester);
    // Clear of the pinned bottom bar.
    if (tester.getCenter(finder).dy > 600) {
      await tester.drag(find.byType(Scrollable).first, const Offset(0, -240));
      await tester.pumpAndSettle();
    }
  }

  String sentText() {
    final request = carrier.argsOf('session/prompt').single['request']! as Map;
    return ((request['content']! as List).single as Map)['text']! as String;
  }

  for (final description in <String?>['Saved custom preset', null]) {
    testWidgets('loading diagnostic is visible with description=$description', (tester) async {
      const broken = 'Cannot resolve @deepseek-ai/dsh-tool-subagent-control/list-agents';
      carrier.handlers['agentPresets/list'] = (_) => {
        'presets': [
          {'id': 'review', 'name': 'Broken preset', 'description': description, 'broken': broken},
        ],
      };
      await pump(tester, const AgentPresetsPage());
      await tester.tap(find.text('Broken preset'));
      await tester.pumpAndSettle();
      expect(find.text(broken), findsOneWidget);
      await tester.tap(find.text('设为新对话默认'));
      await tester.pumpAndSettle();
      expect(carrier.argsOf('settings/update'), isEmpty);
    });
  }

  testWidgets('healthy preset keeps its description', (tester) async {
    carrier.handlers['agentPresets/list'] = (_) => {
      'presets': [
        {'id': 'review', 'name': 'Healthy preset', 'description': 'Saved custom preset'},
      ],
    };
    await pump(tester, const AgentPresetsPage());
    await tester.tap(find.text('Healthy preset'));
    await tester.pumpAndSettle();
    // The list row shows the description too; look inside the sheet only.
    expect(find.descendant(of: find.byType(BottomSheet), matching: find.text('Saved custom preset')), findsOneWidget);
  });

  testWidgets('新建: creator mode gets the bundle, the chat opens', (tester) async {
    await pump(tester, const AgentPresetsPage());
    await tester.tap(find.byTooltip('新建'));
    await tester.pumpAndSettle();
    expect(find.text('新建 Agent 预设'), findsWidgets);

    await tester.enterText(find.widgetWithText(TextField, '比如：代码审查'), 'Code Review');
    await pumpFrames(tester);
    expect(find.widgetWithText(TextField, 'code-review'), findsOneWidget, reason: 'id follows the name');
    await tester.enterText(find.widgetWithText(TextField, '一句话说明它适合做什么'), '只读审查改动');
    await tester.enterText(
      find.widgetWithText(TextField, 'You are a coding agent powered by the {{model}} model.'),
      '你是代码审查员，只读不改。',
    );
    await reveal(tester, find.text('网页搜索与读取工具'));
    await tester.tap(find.text('网页搜索与读取工具'));
    await pumpFrames(tester);

    await tester.tap(find.text('开始创建'));
    await tester.pumpAndSettle();

    expect(sessions.creates, 1);
    expect(carrier.argsOf('agentPresets/select').single, {'agentId': 'new-1', 'agentPreset': 'cordis'});
    final text = sentText();
    expect(text, startsWith('新建 Agent 预设「Code Review」（code-review）：在工作区写下这两个文件（内容原样）'));
    expect(text, contains('"name": "@local/dsh-preset-code-review"'));
    expect(text, contains('    - id: preset-code-review\n'));
    expect(text, contains('        description: "只读审查改动"\n        order: 11\n'));
    expect(
      text,
      contains(
        '          - id: tool-web\n            name: \'@deepseek-ai/dsh-tool-web\'\n            disabled: true\n',
      ),
    );
    expect(text, contains('            prefix: "你是代码审查员，只读不改。"'));
    expect(find.byType(PresetEditorPage), findsNothing, reason: 'back to the chat');
    final container = ProviderScope.containerOf(tester.element(find.byType(AgentPresetsPage)));
    expect(container.read(currentSessionProvider), 'new-1');
  });

  testWidgets('复制: a free id and the source composition', (tester) async {
    await pump(tester, const AgentPresetsPage());
    await tester.tap(find.text('PTC 模式'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('复制为新预设'));
    await tester.pumpAndSettle();
    expect(find.text('复制 Agent 预设'), findsWidgets);
    expect(find.widgetWithText(TextField, 'PTC 模式 副本'), findsOneWidget);
    expect(find.widgetWithText(TextField, 'ptc-copy'), findsOneWidget);
    expect(find.text('基于'), findsNothing);
    expect((carrier.argsOf('agentPresets/read').last)['agentPreset'], 'ptc');
  });

  testWidgets('标识 already taken is flagged in place', (tester) async {
    await pump(tester, const PresetEditorPage());
    await tester.enterText(find.widgetWithText(TextField, '比如：代码审查'), 'Review');
    await pumpFrames(tester);
    await tester.enterText(find.widgetWithText(TextField, 'review-2'), 'review');
    await tester.tap(find.text('开始创建'));
    await tester.pumpAndSettle();
    expect(find.text('这个标识已被使用'), findsOneWidget);
    expect(carrier.argsOf('session/prompt'), isEmpty);
  });

  testWidgets('custom preset: 编辑 replaces its bundle, 删除 removes it', (tester) async {
    carrier.handlers['pluginManager/removeBundle'] = (_) => {'changed': true, 'application': 'applied'};
    await pump(tester, const AgentPresetsPage());
    await tester.tap(find.text('代码审查'));
    await tester.pumpAndSettle();
    expect(find.text('编辑'), findsOneWidget);
    expect(find.text('删除'), findsOneWidget);

    await tester.tap(find.text('编辑'));
    await tester.pumpAndSettle();
    expect(find.text('编辑 Agent 预设'), findsWidgets);
    final id = tester.widget<TextField>(find.widgetWithText(TextField, 'review'));
    expect(id.enabled, isFalse);
    await tester.tap(find.text('开始更新'));
    await tester.pumpAndSettle();
    final text = sentText();
    expect(text, startsWith('更新 Agent 预设「代码审查」（review）'));
    expect(text, contains('先移除组合包 `@local/dsh-preset-review`，再用 install_bundle 安装 `dsh-preset-review` 目录'));
    expect(text, contains('        order: 10\n'));
  });

  testWidgets('删除 asks, then removes the declaring bundle', (tester) async {
    carrier.handlers['pluginManager/removeBundle'] = (_) => {'changed': true, 'application': 'applied'};
    await pump(tester, const AgentPresetsPage());
    await tester.tap(find.text('代码审查'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('删除'));
    await tester.pumpAndSettle();
    expect(find.text('删除「代码审查」？'), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, '删除'));
    await tester.pumpAndSettle();
    expect(carrier.argsOf('pluginManager/removeBundle').single, {'name': '@local/dsh-preset-review'});
    expect(find.text('已删除'), findsOneWidget);
  });

  testWidgets('built-in presets offer no 编辑 / 删除', (tester) async {
    await pump(tester, const AgentPresetsPage());
    await tester.tap(find.text('标准模式'));
    await tester.pumpAndSettle();
    expect(find.text('复制为新预设'), findsOneWidget);
    expect(find.text('编辑'), findsNothing);
    expect(find.text('删除'), findsNothing);
  });

  Future<_PresetViews> android(WidgetTester tester, {String action = 'new'}) async {
    usePhoneView(tester);
    final views = _PresetViews(tester);
    await tester.pumpWidget(
      testApp(
        const AgentPresetsPage(),
        overrides: [
          ...overrides(),
          activeHostProvider.overrideWith(_Host.new),
          operatingSystemProvider.overrideWithValue('android'),
        ],
      ),
    );
    await pumpFrames(tester, 8);
    if (action == 'new') {
      await views.send('new', page: 'presets');
    } else {
      await views.send('preset-4', page: 'presets');
      await views.send(action, page: 'actions');
    }
    expect(find.byType(PresetEditorPage), findsOneWidget);
    expect(find.byType(TextField), findsNothing);
    expect(views.row('name')['kind'], 'draft');
    return views;
  }

  testWidgets('Android preset validates the generated ID and sends one explicit creator request', (tester) async {
    final gate = Completer<Object?>();
    carrier.handlers['agentPresets/select'] = (_) => gate.future;
    final v = await android(tester);
    expect(v.row('id')['followUntilEdited'], isTrue);
    await v.send('save');
    expect(v.editor['target'], 'name');
    final epoch = v.editor['viewEpoch'];
    await v.send('name', value: 'Review');
    expect(v.row('id')['value'], 'review-2');
    await v.send('id', value: 'review');
    await v.send('save');
    expect(v.row('id')['detail'], '这个标识已被使用');
    await v.send('id', value: 'my-review');
    await v.send('name', value: 'Code Review');
    expect(v.row('id')['value'], 'my-review');
    expect(v.row('id')['followUntilEdited'], isNull);
    expect(v.editor['viewEpoch'], epoch);
    await v.send('description', value: '只读审查');
    await v.send('prompt', value: '只读检查\n说明问题');
    await v.send('complete');
    final web = v.rows.singleWhere((r) => r['title'] == '网页搜索与读取工具');
    await v.send(web['id'] as String, value: false);
    expect(v.row(web['id'] as String)['value'], isFalse);
    expect(sessions.creates, 0);
    await v.send('save');
    expect(v.row('save')['enabled'], isFalse);
    await v.send('name', value: 'late');
    await v.send('save');
    expect(sessions.creates, 1);
    expect(carrier.argsOf('session/prompt'), isEmpty);
    gate.complete('cordis');
    await pumpFrames(tester, 10);
    expect(carrier.argsOf('agentPresets/select').single, {'agentId': 'new-1', 'agentPreset': 'cordis'});
    final text = sentText();
    expect(text, contains('@local/dsh-preset-my-review'));
    expect(text, contains('Code Review'));
    expect(text, contains('只读审查'));
    expect(text, contains(r'只读检查\n说明问题'));
    expect(text, contains('complete: true'));
    expect(text, contains("name: '@deepseek-ai/dsh-tool-web'\n            disabled: true"));
    expect(find.byType(PresetEditorPage), findsNothing);
  });

  testWidgets('Android preset base selection cancels, applies the new persona and rejects old events', (tester) async {
    final v = await android(tester);
    await v.send('name', value: 'Helper');
    final epoch = v.editor['viewEpoch'] as int;
    await v.send('base');
    await v.send('name', value: 'covered');
    await v.send('', page: 'choices', back: true);
    expect(v.row('base')['detail'], '标准模式');
    await v.send('base');
    await v.send('choice-2', page: 'choices');
    expect(carrier.argsOf('agentPresets/read').last['agentPreset'], 'minimal');
    expect(v.row('prompt')['value'], contains('helpful software engineer'));
    expect(v.row('complete')['value'], isTrue);
    await v.send('complete', value: false, epoch: epoch);
    expect(v.row('complete')['value'], isTrue);
    expect(v.row('name')['value'], 'Helper');
    await v.send('', back: true);
    expect(find.text('放弃修改？'), findsOneWidget);
    await tester.tap(find.text('继续编辑'));
    await pumpFrames(tester);
    expect(v.row('name')['value'], 'Helper');
    expect(sessions.creates, 0);
  });

  testWidgets('Android preset duplicate owns a fresh ID and keeps the source description', (tester) async {
    final v = await android(tester, action: 'duplicate');
    expect(v.row('id')['value'], 'review-copy');
    expect(v.row('description')['value'], '只读审查改动');
    expect(v.rows.any((row) => row['id'] == 'base'), isFalse);
    expect(v.row('id')['enabled'], isTrue);
    await v.send('id', value: 'copy-manual');
    await v.send('name', value: 'Another copy');
    expect(v.row('id')['value'], 'copy-manual');
    expect(sessions.creates, 0);
  });

  testWidgets('Android preset edit locks identity and preserves the original bundle and order', (tester) async {
    final v = await android(tester, action: 'edit');
    expect(v.row('id')['enabled'], isFalse);
    await v.send('id', value: 'wrong');
    await v.send('name', value: '审查新版');
    expect(v.row('id')['value'], 'review');
    await v.send('save');
    final text = sentText();
    expect(text, contains('先移除组合包 `@local/dsh-preset-review`'));
    expect(text, contains('        order: 10\n'));
    expect(text, isNot(contains('dsh-preset-wrong')));
    expect(carrier.argsOf('pluginManager/removeBundle'), isEmpty);
  });

  testWidgets('Android preset validates pasted text and cannot send after a host switch during selection', (
    tester,
  ) async {
    final gate = Completer<Object?>();
    carrier.handlers['agentPresets/select'] = (_) => gate.future;
    final v = await android(tester);
    await v.send('name', value: 'Helper');
    await v.send('description', value: '字' * 121);
    await v.send('save');
    expect(v.editor['target'], 'description');
    expect(sessions.creates, 0);
    await v.send('description', value: '字' * 120);
    await v.send('save');
    expect(carrier.argsOf('agentPresets/select'), hasLength(1));
    final container = ProviderScope.containerOf(tester.element(find.byType(PresetEditorPage)), listen: false);
    (container.read(activeHostProvider.notifier) as _Host).leave();
    gate.complete('cordis');
    await pumpFrames(tester);
    expect(carrier.argsOf('session/prompt'), isEmpty);
    expect(container.read(currentSessionProvider), isNull);
    expect(find.byType(PresetEditorPage), findsOneWidget);
  });

  testWidgets('Android preset rejects a mismatched document, retries and retires on host change', (tester) async {
    carrier.handlers['agentPresets/read'] = (_) => {'agentPreset': 'other', 'content': _fixture('minimal')};
    final v = await android(tester);
    expect(v.row('retry')['enabled'], isTrue);
    expect(v.row('save')['enabled'], isFalse);
    expect(v.rows.any((row) => row['id'] == 'prompt'), isFalse);
    carrier.handlers['agentPresets/read'] = (_) => {'agentPreset': 'standard', 'content': _fixture('standard')};
    await v.send('retry');
    expect(v.row('save')['enabled'], isTrue);
    await v.send('name', value: 'Helper');
    final container = ProviderScope.containerOf(tester.element(find.byType(PresetEditorPage)), listen: false);
    await v.send('base');
    (container.read(activeHostProvider.notifier) as _Host).leave();
    await pumpFrames(tester);
    await v.send('choice-2', page: 'choices');
    expect(v.pages['state']!.$2.toString(), contains('retired'));
    await v.send('save');
    expect(sessions.creates, 0);
    expect(carrier.argsOf('session/prompt'), isEmpty);
  });

  for (final brightness in Brightness.values) {
    final mode = brightness == Brightness.dark ? 'dark' : 'light';
    group('goldens ($mode)', () {
      testWidgets('new preset', (tester) async {
        await pump(tester, const PresetEditorPage(), brightness: brightness);
        await tester.enterText(find.widgetWithText(TextField, '比如：代码审查'), 'Code Review');
        await tester.enterText(find.widgetWithText(TextField, '一句话说明它适合做什么'), '只读审查改动，逐条列出问题');
        FocusManager.instance.primaryFocus?.unfocus();
        await pumpFrames(tester);
        await expectLater(find.byType(MaterialApp), matchesGoldenFile('goldens/preset_editor_new_$mode.png'));
      });

      testWidgets('tool switches', (tester) async {
        await pump(tester, const PresetEditorPage(), brightness: brightness);
        await reveal(tester, find.text('文件搜索工具'));
        await expectLater(find.byType(MaterialApp), matchesGoldenFile('goldens/preset_editor_tools_$mode.png'));
      });

      testWidgets('custom preset sheet', (tester) async {
        await pump(tester, const AgentPresetsPage(), brightness: brightness);
        await tester.tap(find.text('代码审查'));
        await tester.pumpAndSettle();
        await expectLater(find.byType(MaterialApp), matchesGoldenFile('goldens/preset_sheet_custom_$mode.png'));
      });
    });
  }
}
