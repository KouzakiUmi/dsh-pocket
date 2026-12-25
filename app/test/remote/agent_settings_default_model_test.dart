import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_app/ui/remote/agent_settings_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  List<AgentOption> models(int count) => [
    for (var i = 0; i < count; i++) AgentOption(id: 'vendor/model-$i', label: 'Model $i'),
  ];

  const backend = AgentBackendInfo(
    id: 'claude',
    label: 'Claude Agent',
    acp: false,
    installed: true,
    auth: 'ok',
    version: '2.1.0',
  );

  Future<ProviderContainer> openSettings(
    WidgetTester tester, {
    required List<AgentOption> modelOptions,
    String? initialModel,
    ModelChannels? piChannels,
    AgyCatalog? agy,
    ModelChannels Function()? readChannels,
    String initialMode = 'plan',
    String initialEffort = 'high',
    String hostId = 'pc-defaults',
    bool seedPrefs = true,
    List<AgentOption>? effortOptions,
    TextScaler textScaler = TextScaler.noScaling,
    String os = 'ios',
  }) async {
    usePhoneView(tester);
    final scale = textScaler.scale(16) / 16;
    if (scale != 1.0) {
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    }
    final host = HostRef.ssh(hostId);
    final selected = agy != null
        ? const AgentBackendInfo(id: 'acp:agy', label: 'Antigravity', acp: true, installed: true)
        : piChannels == null
        ? backend
        : const AgentBackendInfo(id: 'acp:pi', label: 'Pi', acp: true, installed: true);
    final defaultsKey = 'agent_defaults.ssh.$hostId.${selected.id}';
    SharedPreferences.setMockInitialValues(
      seedPrefs
          ? {
              defaultsKey: jsonEncode({
                'model': ?initialModel,
                'mode': initialMode,
                'effort': initialEffort,
                'learned': true,
                'models': [
                  for (final m in modelOptions) {'id': m.id, 'label': m.label},
                ],
                'modes': const [
                  {'id': 'default', 'label': '默认'},
                  {'id': 'plan', 'label': '计划'},
                ],
                'efforts': effortOptions == null
                    ? const [
                        {'id': 'low', 'label': '低'},
                        {'id': 'high', 'label': '高'},
                      ]
                    : [
                        for (final e in effortOptions) {'id': e.id, 'label': e.label},
                      ],
              }),
            }
          : {},
    );

    await tester.pumpWidget(
      testApp(
        overrides: [
          operatingSystemProvider.overrideWithValue(os),
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
          agentBackendsProvider.overrideWith(
            (ref) async => AgentBackendsSnapshot(backends: [selected], live: const []),
          ),
          modelChannelsProvider.overrideWith((ref) async => readChannels?.call() ?? piChannels),
          agentApiKeysProvider.overrideWith((ref, id) async => null),
          if (agy != null) agyCatalogProvider.overrideWith((_) async => agy),
          agentInventoryProvider.overrideWith((ref, id) async => null),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(selected.id)),
        ],
        AgentSettingsPage(backendId: selected.id),
      ),
    );
    await pumpFrames(tester);
    return ProviderScope.containerOf(tester.element(find.byType(AgentSettingsPage)), listen: false);
  }

  MethodChannel Function() mockNativePicker(WidgetTester tester, List<Map> renders) {
    late MethodChannel pickerChannel;
    var nextId = 11;
    final bus = tester.binding.defaultBinaryMessenger;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'];
      expect(type, anyOf('dsh/native/settings_page', 'dsh/native/session_models'));
      final created = MethodChannel('$type/${args['id']}');
      if (type == 'dsh/native/session_models') pickerChannel = created;
      addTearDown(() => bus.setMockMethodCallHandler(created, null));
      bus.setMockMethodCallHandler(created, (call) async {
        expect(call.method, 'render');
        if (type == 'dsh/native/session_models') renders.add(call.arguments as Map);
        return null;
      });
      return nextId++;
    });
    addTearDown(() => bus.setMockMethodCallHandler(SystemChannels.platform_views, null));
    return () => pickerChannel;
  }

  Future<void> openModel(WidgetTester tester) async {
    final page = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage));
    page.data.actions['agent-settings-new-chat-model']!(true);
    await pumpFrames(tester);
  }

  testWidgets('agy settings show the real Helium default and remember a manual choice before first chat', (
    tester,
  ) async {
    final container = await openSettings(
      tester,
      modelOptions: const [],
      seedPrefs: false,
      agy: const (
        models: [
          AgentOption(id: 'gemini-helium', label: 'Gemini Helium'),
          AgentOption(id: 'gemini-4-neon', label: 'Gemini Neon'),
        ],
        efforts: {
          'gemini-helium': [AgentOption(id: 'high', label: 'High')],
        },
      ),
    );
    expect(find.text('Gemini Helium'), findsOneWidget);
    expect(container.read(agentChatDefaultsProvider('acp:agy')).model, isNull);
    await tester.ensureVisible(find.text('Gemini Helium'));
    await tester.tap(find.text('Gemini Helium'));
    await pumpFrames(tester);
    await tester.tap(find.text('Gemini Neon'));
    await pumpFrames(tester);
    expect(container.read(agentChatDefaultsProvider('acp:agy')).model, 'gemini-4-neon');
    expect(find.text('Gemini Neon'), findsOneWidget);
  });

  testWidgets('Android defaults replace a provider while open, even when the model name is reused', (tester) async {
    final renders = <Map>[];
    final getChannel = mockNativePicker(tester, renders);
    final bus = tester.binding.defaultBinaryMessenger;
    ModelChannels source(String id) => ModelChannels(
      channels: [
        ModelChannel(id: id, name: id, models: const ['same'], uses: const {'acp:pi'}),
      ],
    );
    var current = source('first');
    final container = await openSettings(
      tester,
      os: 'android',
      modelOptions: const [],
      seedPrefs: false,
      piChannels: current,
      readChannels: () => current,
    );
    await openModel(tester);
    await tester.pumpAndSettle();
    expect(renders.last['models'].single['id'], 'dsh-go-first/same');
    final stalePick = tester.widget<SessionModelPicker>(find.byType(SessionModelPicker)).onPick!;
    current = source('second');
    container.invalidate(modelChannelsProvider);
    await tester.pumpAndSettle();
    expect(renders.last['models'].single['id'], 'dsh-go-second/same');
    stalePick('dsh-go-first/same');
    await tester.pumpAndSettle();
    expect(container.read(agentChatDefaultsProvider('acp:pi')).model, isNull);
    expect(find.byType(SessionModelPicker), findsOneWidget);
    final channel = getChannel();
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': renders.last['revision'], 'id': 'dsh-go-second/same'}),
      ),
      (_) {},
    );
    await tester.pumpAndSettle();
    await container
        .read(agentHostDefaultsProvider((host: HostRef.ssh('pc-defaults'), backend: 'acp:pi')).notifier)
        .forNewChat();
    await tester.pump();
    expect(container.read(agentChatDefaultsProvider('acp:pi')).model, 'dsh-go-second/same');
  });

  testWidgets('Pi settings drop an unchecked saved default from the cached catalog', (tester) async {
    await openSettings(
      tester,
      modelOptions: const [
        AgentOption(id: 'dsh-go-alpha/old', label: 'Unchecked'),
        AgentOption(id: 'dsh-go-alpha/keep', label: 'Allowed'),
      ],
      initialModel: 'dsh-go-alpha/old',
      piChannels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['keep'], uses: {'acp:pi'}),
        ],
      ),
    );
    await tester.scrollUntilVisible(find.text('模型'), 200);
    expect(find.text('Unchecked'), findsNothing);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);
    expect(find.text('Allowed'), findsOneWidget);
    expect(find.text('Unchecked'), findsNothing);
  });

  testWidgets('Pi settings offer channel models without cached catalog and persist selection', (tester) async {
    const hostId = 'pc-pi-empty-cache';
    final container = await openSettings(
      tester,
      modelOptions: const [],
      hostId: hostId,
      seedPrefs: false,
      piChannels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['org/model-v1'], uses: {'acp:pi'}),
          ModelChannel(id: 'beta', name: 'Beta', models: ['unused/model'], uses: {'claude'}),
        ],
      ),
    );
    await tester.scrollUntilVisible(find.text('模型'), 200);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);

    expect(find.text('org/model-v1 (Alpha)'), findsOneWidget);
    expect(find.text('unused/model (Beta)'), findsNothing);
    expect(find.text('unused/model'), findsNothing);

    await tester.tap(find.text('org/model-v1 (Alpha)'));
    await pumpFrames(tester);

    expect(container.read(agentChatDefaultsProvider('acp:pi')).model, 'dsh-go-alpha/org/model-v1');
    final saved = await readAgentChatDefaults(HostRef.ssh(hostId), 'acp:pi');
    expect(saved.model, 'dsh-go-alpha/org/model-v1');
  });

  testWidgets('Pi settings keep cached external options while adding newly configured channel models', (tester) async {
    await openSettings(
      tester,
      modelOptions: const [AgentOption(id: 'external/keep-me', label: 'External Model')],
      hostId: 'pc-pi-merge-cache',
      piChannels: const ModelChannels(
        channels: [
          ModelChannel(id: 'alpha', name: 'Alpha', models: ['org/model-v1'], uses: {'acp:pi'}),
          ModelChannel(id: 'beta', name: 'Beta', models: ['unused/model'], uses: {'codex'}),
        ],
      ),
    );
    await tester.scrollUntilVisible(find.text('模型'), 200);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);

    expect(find.text('External Model'), findsOneWidget);
    expect(find.text('org/model-v1 (Alpha)'), findsOneWidget);
    expect(find.text('unused/model (Beta)'), findsNothing);
    expect(find.text('unused/model'), findsNothing);
  });

  testWidgets('changing Pi defaults keeps compatible effort but drops it on an off-only endpoint', (tester) async {
    const hostId = 'pc-pi-effort-switch';
    final container = await openSettings(
      tester,
      hostId: hostId,
      modelOptions: const [],
      initialModel: 'dsh-go-alpha/first',
      piChannels: const ModelChannels(
        channels: [
          ModelChannel(
            id: 'alpha',
            name: 'Alpha',
            uses: {'acp:pi'},
            models: ['first', 'second', 'plain'],
            piReasoningModels: ['first', 'second'],
          ),
        ],
      ),
    );
    Future<void> selectModel(String name) async {
      await tester.scrollUntilVisible(find.text('模型'), 200);
      await tester.tap(find.text('模型'));
      await pumpFrames(tester);
      await tester.tap(find.text('$name (Alpha)'));
      await pumpFrames(tester);
    }

    await selectModel('second');
    expect(container.read(agentChatDefaultsProvider('acp:pi')).effort, 'high');
    await selectModel('plain');
    final saved = await readAgentChatDefaults(const HostRef.ssh(hostId), 'acp:pi');
    expect(saved.model, 'dsh-go-alpha/plain');
    expect(saved.effort, isNull);
    expect(saved.mode, 'plan');
    expect(find.text('思考深度'), findsOneWidget);
  });

  testWidgets('off-only Pi default links to the right channel and focuses the exact model without enabling it', (
    tester,
  ) async {
    const id = 'org/deepseek-v4.1-flash-1214';
    const hostId = 'pc-pi-channel-link';
    await openSettings(
      tester,
      hostId: hostId,
      modelOptions: const [],
      initialModel: 'dsh-go-ant/$id',
      initialEffort: 'off',
      piChannels: ModelChannels(
        channels: [
          const ModelChannel(id: 'other', name: 'Other', models: [id], uses: {'acp:pi'}, piReasoningModels: [id]),
          ModelChannel(
            id: 'ant-plan',
            name: 'Ant',
            piModelProvider: 'dsh-go-ant',
            endpoints: const {'openai': 'https://example.invalid/v1'},
            hasKey: true,
            uses: const {'acp:pi'},
            models: [for (var i = 0; i < 50; i++) 'model-$i', id],
          ),
        ],
      ),
    );
    await tester.scrollUntilVisible(find.text('思考深度'), 200);
    await tester.tap(find.text('思考深度'));
    await pumpFrames(tester);
    expect(find.text('高'), findsNothing);
    await tester.tap(find.text('Pi 思考模型'));
    await pumpFrames(tester);
    final row = find.byKey(const ValueKey('channel-pi-reasoning-$id'));
    expect(row.hitTestable(), findsOneWidget);
    expect(tester.widget<CheckboxListTile>(row).value, isFalse);
    expect((await readAgentChatDefaults(const HostRef.ssh(hostId), 'acp:pi')).effort, 'off');
  });

  testWidgets('Pi can clear a saved effort even when the new session offers no levels', (tester) async {
    const hostId = 'pc-pi-clear-effort';
    final container = await openSettings(
      tester,
      modelOptions: const [],
      hostId: hostId,
      piChannels: const ModelChannels(),
    );
    final provider = agentChatDefaultsProvider('acp:pi');
    await container.read(provider.notifier).learn(const AgentSessionCapabilities());
    await pumpFrames(tester);
    expect(container.read(provider).effort, 'high');
    expect(container.read(provider).efforts, isEmpty);
    await tester.scrollUntilVisible(find.text('思考深度'), 200);
    await tester.tap(find.text('思考深度'));
    await pumpFrames(tester);
    await tester.tap(find.text('默认').last);
    await pumpFrames(tester);
    expect((await readAgentChatDefaults(const HostRef.ssh(hostId), 'acp:pi')).effort, isNull);
  });

  testWidgets('Pi reasoning model can pick and persist high effort without prior chat cache', (tester) async {
    const hostId = 'pc-pi-reasoning-no-cache';
    final container = await openSettings(
      tester,
      hostId: hostId,
      modelOptions: const [],
      seedPrefs: false,
      piChannels: const ModelChannels(
        channels: [
          ModelChannel(
            id: 'alpha',
            name: 'Alpha',
            uses: {'acp:pi'},
            models: ['reason-v1'],
            piReasoningModels: ['reason-v1'],
          ),
        ],
      ),
    );
    await tester.scrollUntilVisible(find.text('模型'), 200);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);
    await tester.tap(find.text('reason-v1 (Alpha)'));
    await pumpFrames(tester);

    await tester.scrollUntilVisible(find.text('思考深度'), 200);
    await tester.tap(find.text('思考深度'));
    await pumpFrames(tester);
    await tester.tap(find.text('高'));
    await pumpFrames(tester);

    expect(container.read(agentChatDefaultsProvider('acp:pi')).effort, 'high');
    final saved = await readAgentChatDefaults(const HostRef.ssh(hostId), 'acp:pi');
    expect(saved.model, 'dsh-go-alpha/reason-v1');
    expect(saved.effort, 'high');
  });

  testWidgets('Pi reasoning model can pick and persist high effort when cached efforts only had off', (tester) async {
    const hostId = 'pc-pi-reasoning-off-only-cache';
    final container = await openSettings(
      tester,
      hostId: hostId,
      modelOptions: const [],
      initialModel: 'dsh-go-alpha/reason-v1',
      initialEffort: 'off',
      effortOptions: const [AgentOption(id: 'off', label: '关闭')],
      piChannels: const ModelChannels(
        channels: [
          ModelChannel(
            id: 'alpha',
            name: 'Alpha',
            uses: {'acp:pi'},
            models: ['reason-v1'],
            piReasoningModels: ['reason-v1'],
          ),
        ],
      ),
    );
    await tester.scrollUntilVisible(find.text('思考深度'), 200);
    await tester.tap(find.text('思考深度'));
    await pumpFrames(tester);
    await tester.tap(find.text('高'));
    await pumpFrames(tester);

    expect(container.read(agentChatDefaultsProvider('acp:pi')).effort, 'high');
    final saved = await readAgentChatDefaults(const HostRef.ssh(hostId), 'acp:pi');
    expect(saved.model, 'dsh-go-alpha/reason-v1');
    expect(saved.effort, 'high');
  });

  testWidgets('long default model list uses native SessionModelPicker, keeps clear and leaves mode/effort intact', (
    tester,
  ) async {
    final renders = <Map>[];
    final getChannel = mockNativePicker(tester, renders);
    final bus = tester.binding.defaultBinaryMessenger;
    final container = await openSettings(
      tester,
      modelOptions: models(12),
      initialModel: 'vendor/model-1',
      hostId: 'pc-defaults-native',
      os: 'android',
    );

    await openModel(tester);
    await pumpFrames(tester);

    expect(find.byType(SessionModelPicker), findsOneWidget);
    expect(find.byType(AndroidView), findsNWidgets(2));
    expect(find.byKey(const ValueKey('agent-default-model-clear')), findsOneWidget);
    expect(renders.last['models'], hasLength(12));
    expect(renders.last['agentCards'], isTrue);
    expect(renders.last['columns'], 1);
    expect(renders.last['current'], 'vendor/model-1');

    // Filter on model ID/label and pick via native callback.
    await tester.enterText(find.byType(TextField), 'model-10');
    await pumpFrames(tester);
    expect(renders.last['visible'], isA<Int32List>());
    expect(renders.last['visible'], [10]);
    final channel = getChannel();
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': renders.last['revision'], 'id': 'vendor/model-10'}),
      ),
      (_) {},
    );
    await pumpFrames(tester);

    final afterPick = container.read(agentChatDefaultsProvider('claude'));
    expect(afterPick.model, 'vendor/model-10');
    expect(afterPick.mode, 'plan');
    expect(afterPick.effort, 'high');
    expect(find.byType(SessionModelPicker), findsNothing);

    // Reopen and clear back to default.
    await openModel(tester);
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('agent-default-model-clear')));
    await pumpFrames(tester);

    final afterClear = container.read(agentChatDefaultsProvider('claude'));
    expect(afterClear.model, isNull);
    expect(afterClear.mode, 'plan');
    expect(afterClear.effort, 'high');
  });

  testWidgets('switching hosts while a default model sheet is open discards its late pick', (tester) async {
    final container = await openSettings(tester, modelOptions: models(12), initialModel: 'vendor/model-1');
    await tester.scrollUntilVisible(find.text('模型'), 200);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);
    await tester.enterText(find.byType(TextField), 'model-10');
    await pumpFrames(tester);
    container.read(activeHostProvider.notifier).select(HostRef.ssh('other-host'));
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('agent-default-model-vendor/model-10')));
    await pumpFrames(tester);
    expect(container.read(agentChatDefaultsProvider('claude')).model, isNull);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.containsKey('agent_defaults.ssh.other-host.claude'), isFalse);
    expect(jsonDecode(prefs.getString('agent_defaults.ssh.pc-defaults.claude')!)['model'], 'vendor/model-1');
  });

  testWidgets('a stale Pi effort sheet cannot overwrite another host or a new model', (tester) async {
    const hostId = 'pc-pi-effort-owner';
    final container = await openSettings(
      tester,
      hostId: hostId,
      modelOptions: models(2),
      initialModel: 'vendor/model-0',
      piChannels: const ModelChannels(),
    );
    final provider = agentChatDefaultsProvider('acp:pi');
    Future<void> openEffort() async {
      await tester.scrollUntilVisible(find.text('思考深度'), 200);
      await tester.tap(find.text('思考深度'));
      await pumpFrames(tester);
    }

    await openEffort();
    await container.read(provider.notifier).pick(model: 'vendor/model-1');
    await pumpFrames(tester);
    await tester.tap(find.text('低'));
    await pumpFrames(tester);
    expect(container.read(provider).effort, 'high');

    await openEffort();
    container.read(activeHostProvider.notifier).select(const HostRef.ssh('pi-other-host'));
    await pumpFrames(tester);
    await tester.tap(find.text('低'));
    await pumpFrames(tester);
    expect(container.read(provider).effort, isNull);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.containsKey('agent_defaults.ssh.pi-other-host.acp:pi'), isFalse);
    expect((await readAgentChatDefaults(const HostRef.ssh(hostId), 'acp:pi')).effort, 'high');
  });

  testWidgets('dismissing the long model sheet does not change saved defaults', (tester) async {
    final container = await openSettings(
      tester,
      modelOptions: models(10),
      initialModel: 'vendor/model-2',
      hostId: 'pc-defaults-dismiss',
    );

    await tester.scrollUntilVisible(find.text('模型'), 200);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);
    expect(find.byType(SessionModelPicker), findsOneWidget);

    Navigator.of(tester.element(find.byType(SessionModelPicker))).pop();
    await pumpFrames(tester);

    final saved = container.read(agentChatDefaultsProvider('claude'));
    expect(saved.model, 'vendor/model-2');
    expect(saved.mode, 'plan');
    expect(saved.effort, 'high');
  });

  testWidgets('large text keeps native SessionModelPicker on Android and ignores unchanged picks', (tester) async {
    final renders = <Map>[];
    final getChannel = mockNativePicker(tester, renders);
    final bus = tester.binding.defaultBinaryMessenger;
    final container = await openSettings(
      tester,
      modelOptions: models(10),
      initialModel: 'vendor/model-3',
      hostId: 'pc-defaults-large-text',
      textScaler: const TextScaler.linear(1.5),
      os: 'android',
    );

    await openModel(tester);
    await pumpFrames(tester);

    expect(find.byType(SessionModelPicker), findsOneWidget);
    expect(find.byType(AndroidView), findsNWidgets(2));
    expect(renders.last['textScale'], 1.5);
    expect(find.byKey(const ValueKey('agent-default-model-clear')), findsOneWidget);

    // Search and pick a different model through the native picker.
    await tester.enterText(find.byType(TextField), 'vendor/model-9');
    await pumpFrames(tester);
    expect(renders.last['visible'], [9]);
    final channel = getChannel();
    await bus.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': renders.last['revision'], 'id': 'vendor/model-9'}),
      ),
      (_) {},
    );
    await pumpFrames(tester);

    final updated = container.read(agentChatDefaultsProvider('claude'));
    expect(updated.model, 'vendor/model-9');
    expect(updated.mode, 'plan');
    expect(updated.effort, 'high');

    // Tapping the already-selected model or clear when already default leaves state unchanged.
    await openModel(tester);
    await pumpFrames(tester);
    final reopened = getChannel();
    await bus.handlePlatformMessage(
      reopened.name,
      reopened.codec.encodeMethodCall(
        MethodCall('pick', {'revision': renders.last['revision'], 'id': 'vendor/model-9'}),
      ),
      (_) {},
    );
    await pumpFrames(tester);
    expect(container.read(agentChatDefaultsProvider('claude')).model, 'vendor/model-9');

    await tester.tap(find.byKey(const ValueKey('agent-default-model-clear')));
    await pumpFrames(tester);
    expect(container.read(agentChatDefaultsProvider('claude')).model, isNull);

    await openModel(tester);
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('agent-default-model-clear')));
    await pumpFrames(tester);
    final stillDefault = container.read(agentChatDefaultsProvider('claude'));
    expect(stillDefault.model, isNull);
    expect(stillDefault.mode, 'plan');
    expect(stillDefault.effort, 'high');
  });

  testWidgets('Android short catalogs use native Agent cards and keep clear without a search box', (tester) async {
    final renders = <Map>[];
    final getChannel = mockNativePicker(tester, renders);
    final container = await openSettings(
      tester,
      modelOptions: models(3),
      initialModel: 'vendor/model-0',
      hostId: 'pc-defaults-short',
      os: 'android',
    );

    await openModel(tester);
    await pumpFrames(tester);

    expect(find.byType(AndroidView), findsNWidgets(2));
    expect(find.byType(TextField), findsNothing);
    expect(find.byKey(const ValueKey('agent-default-model-clear')), findsOneWidget);
    expect(renders.last['models'], hasLength(3));
    expect(renders.last['agentCards'], isTrue);
    expect(renders.last['columns'], 1);
    final channel = getChannel();
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': renders.last['revision'], 'id': 'vendor/model-2'}),
      ),
      (_) {},
    );
    await pumpFrames(tester);

    final updated = container.read(agentChatDefaultsProvider('claude'));
    expect(updated.model, 'vendor/model-2');
    expect(updated.mode, 'plan');
    expect(updated.effort, 'high');
  });

  testWidgets('iOS short default model list keeps the existing choice sheet', (tester) async {
    final container = await openSettings(
      tester,
      modelOptions: models(3),
      initialModel: 'vendor/model-0',
      hostId: 'pc-defaults-short',
      os: 'ios',
    );

    await tester.scrollUntilVisible(find.text('模型'), 200);
    await tester.tap(find.text('模型'));
    await pumpFrames(tester);

    expect(find.byType(SessionModelPicker), findsNothing);
    expect(find.byType(AndroidView), findsNothing);
    await tester.tap(find.text('Model 2'));
    await pumpFrames(tester);

    final updated = container.read(agentChatDefaultsProvider('claude'));
    expect(updated.model, 'vendor/model-2');
    expect(updated.mode, 'plan');
    expect(updated.effort, 'high');
  });
}

class _FixedHost extends ActiveHostController {
  _FixedHost(this._host);
  final HostRef _host;
  @override
  HostRef build() => _host;
}

class _FixedChoice extends AgentBackendChoiceController {
  _FixedChoice(this._value);
  final String _value;
  @override
  String? build() => _value;
}
