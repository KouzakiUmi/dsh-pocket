import 'dart:async';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/agent_transcript_cache.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_effort_picker.dart';
import 'package:dsh_app/ui/chat/agent/agent_model_sheet.dart';
import 'package:dsh_app/ui/common/native_option_list.dart';
import 'package:dsh_app/ui/common/sheet_title_bar.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import 'fake_agent_server.dart';

const _backendId = 'acp:opencode';
const _models = [AgentOption(id: 'm1', label: 'Model One'), AgentOption(id: 'm2', label: 'Model Two')];
const _efforts = [AgentOption(id: 'low', label: 'Low'), AgentOption(id: 'high', label: 'High')];

class _FixedChoice extends AgentBackendChoiceController {
  _FixedChoice(this._backend);
  final String _backend;
  @override
  String? build() => _backend;
}

class _FixedHost extends ActiveHostController {
  _FixedHost(this.host);
  HostRef host;
  @override
  HostRef build() => host;

  void change(HostRef next) => state = next;
}

Map<String, Object?> _caps(
  String current, {
  List<AgentOption> models = _models,
  List<AgentOption> efforts = _efforts,
  String? effort = 'low',
}) => {
  'models': {
    'current': current,
    'options': [
      for (final model in models) {'id': model.id, 'label': model.label},
    ],
  },
  'effort': {
    'current': effort,
    'levels': [
      for (final level in efforts) {'id': level.id, 'label': level.label},
    ],
  },
};

Map<String, Object?> _attachment(
  String sessionId, {
  String backendId = _backendId,
  String model = 'm1',
  List<AgentOption> efforts = _efforts,
  String? effort = 'low',
}) => {
  'key': '$backendId/$sessionId',
  'backendId': backendId,
  'sessionId': sessionId,
  'cwd': '/work',
  'status': 'idle',
  'capabilities': _caps(model, efforts: efforts, effort: effort),
  'events': const <Object?>[],
};

class _NativeViews {
  _NativeViews(this.tester);
  final WidgetTester tester;
  final options = <Map>[];
  final optionChannels = <MethodChannel>[];
  final modelChannels = <MethodChannel>[];
  final stripModels = <Map>[];
  final stripChannels = <MethodChannel>[];
  var failOptions = false;
  var _event = 0;

  void install() {
    var nextId = 41;
    final bus = tester.binding.defaultBinaryMessenger;
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      expect(type, anyOf('dsh/native/composer_palette', 'dsh/native/session_models', 'dsh/native/composer_strip'));
      final channel = MethodChannel('$type/${args['id']}');
      if (type == 'dsh/native/composer_palette') {
        optionChannels.add(channel);
      } else if (type == 'dsh/native/composer_strip') {
        stripChannels.add(channel);
      } else {
        modelChannels.add(channel);
      }
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        if (type == 'dsh/native/composer_strip') {
          stripModels.add(call.arguments as Map);
          if (failOptions) throw PlatformException(code: 'test_failure');
        } else if (type == 'dsh/native/composer_palette') {
          options.add(call.arguments as Map);
        }
        return null;
      });
      return nextId++;
    });
    addTearDown(() {
      bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in [...optionChannels, ...modelChannels]) {
        bus.setMockMethodCallHandler(channel, null);
      }
      for (final channel in stripChannels) {
        bus.setMockMethodCallHandler(channel, null);
      }
    });
  }

  Future<void> pick(MethodChannel channel, Map render, int index, {int? event}) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': render['revision'], 'index': index, 'event': event ?? ++_event}),
      ),
      (_) {},
    );
    await tester.pump();
  }
}

void main() {
  setUpAll(loadTestFonts);

  Future<({FakeAgentServer server, ProviderContainer container, void Function(String?) reportEffort})> mount(
    WidgetTester tester, {
    String os = 'android',
    String backendId = _backendId,
    String sessionId = 's1',
    List<AgentOption> efforts = _efforts,
    bool applyEffort = true,
  }) async {
    usePhoneView(tester);
    String? currentEffort = 'low';
    void reportEffort(String? value) => currentEffort = value;
    final host = HostRef.ssh('pc-native-effort');
    final tempDir = (await tester.runAsync(() => Directory.systemTemp.createTemp('native_effort_')))!;
    addTearDown(() => tester.runAsync(() => tempDir.delete(recursive: true)));
    // ignore: invalid_use_of_visible_for_testing_member
    SharedPreferences.setMockInitialValues({});
    final server = FakeAgentServer();
    server.handlers['open'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(sessionId, backendId: backendId, efforts: efforts),
    });
    server.handlers['submit'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });
    server.handlers['detach'] = (req, socket) =>
        socket.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    server.handlers['effort'] = (req, socket) {
      if (applyEffort) currentEffort = req['effort'] as String?;
      socket.push({'id': req['id'], 'ok': true, 'result': <String, Object?>{}});
    };
    server.handlers['capabilities'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': _attachment(sessionId, backendId: backendId, efforts: efforts, effort: currentEffort)['capabilities'],
    });
    final client = server.client();
    addTearDown(client.close);
    const openKey = ValueKey('open-native-effort');
    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                key: openKey,
                onPressed: () => unawaited(showAgentModelSheet(context)),
                child: const Text('open'),
              ),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue(os),
          activeHostProvider.overrideWith(() => _FixedHost(host)),
          agentBackendChoiceProvider.overrideWith(() => _FixedChoice(backendId)),
          agentTranscriptCacheProvider.overrideWithValue(AgentTranscriptCache(root: () async => tempDir)),
          activeConnectionProvider.overrideWithValue(
            AsyncData<HostConnection?>(
              HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: host.id),
            ),
          ),
          agentBackendsProvider.overrideWith(
            (_) async => AgentBackendsSnapshot(
              backends: [AgentBackendInfo(id: backendId, label: backendId, acp: true, installed: true)],
              live: const [],
            ),
          ),
          modelChannelsProvider.overrideWith((_) async => const ModelChannels(channels: [])),
        ],
      ),
    );
    await pumpFrames(tester, 3);
    final container = ProviderScope.containerOf(tester.element(find.byKey(openKey)));
    container.read(agentChatProvider);
    await pumpFrames(tester, 4);
    expect(await container.read(agentChatProvider.notifier).send('hi'), isTrue);
    await pumpFrames(tester, 3);
    return (server: server, container: container, reportEffort: reportEffort);
  }

  Future<void> open(WidgetTester tester) async {
    await tester.tap(find.byKey(const ValueKey('open-native-effort')));
    await pumpFrames(tester, 4);
  }

  const stripKey = ValueKey('agent-effort-native-strip');

  List<String> labels(_NativeViews views) => [
    for (final item in (views.stripModels.last['items'] as List).cast<Map>()) item['label'] as String,
  ];

  testWidgets('Android uses a horizontal native strip, disambiguates labels, emits raw ids and ignores duplicates', (
    tester,
  ) async {
    final views = _NativeViews(tester)..install();
    final (:server, :container, reportEffort: _) = await mount(
      tester,
      efforts: const [
        AgentOption(id: 'low', label: 'Low'),
        AgentOption(id: 'off', label: 'Off'),
        AgentOption(id: 'none', label: 'None'),
        AgentOption(id: 'xhigh', label: 'Extra'),
        AgentOption(id: 'ultra', label: '超高'),
      ],
    );
    await open(tester);
    expect(find.byType(NativeOptionList), findsNothing);
    expect(find.byKey(stripKey), findsOneWidget);
    expect(find.byType(AgentEffortPicker), findsNothing);
    final render = views.stripModels.last;
    expect(render['mode'], 'levels');
    expect(render['enabled'], isTrue);
    final stripSize = tester.getSize(find.byKey(stripKey));
    expect(stripSize.height, 40);
    expect(stripSize.width, greaterThan(200));
    expect(find.descendant(of: find.byKey(stripKey), matching: find.byType(Wrap)), findsNothing);
    expect(labels(views), ['默认', '低', '不思考 (off)', '不思考 (none)', '超高 (xhigh)', '超高 (ultra)']);
    expect(render['selected'], 1);

    final channel = views.stripChannels.single;
    await views.pick(channel, render, 4, event: 10);
    await pumpFrames(tester, 2);
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['xhigh']);
    expect(container.read(agentChatProvider).effort, 'xhigh');
    // A duplicate event or retired revision before or after the write cannot queue another one.
    await views.pick(channel, render, 4, event: 10);
    await views.pick(channel, render, 4, event: 11);
    await tester.pump(const Duration(milliseconds: 500));
    await pumpFrames(tester, 4);
    expect(server.requests.where((r) => r['op'] == 'effort'), hasLength(1));
    expect(find.byKey(stripKey), findsNothing);
  });

  testWidgets('an old native revision cannot pick an effort removed by a capabilities refresh', (tester) async {
    final views = _NativeViews(tester)..install();
    final (:server, :container, reportEffort: _) = await mount(tester);
    await open(tester);
    final oldChannel = views.stripChannels.single;
    final oldRender = views.stripModels.last;
    server.handlers['capabilities'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': _caps(
        'm1',
        efforts: const [AgentOption(id: 'max', label: 'Maximum')],
      ),
    });
    expect(await container.read(agentChatProvider.notifier).refreshSessionModels(), isTrue);
    await pumpFrames(tester, 4);
    expect(labels(views), ['默认', '最高']);
    expect(views.stripModels.last['revision'], isNot(oldRender['revision']));
    await views.pick(oldChannel, oldRender, 2);
    await views.pick(views.stripChannels.single, oldRender, 2);
    expect(server.requests.where((r) => r['op'] == 'effort'), isEmpty);
  });

  testWidgets('model and host scope changes retire earlier native row revisions', (tester) async {
    final views = _NativeViews(tester)..install();
    final (:server, :container, reportEffort: _) = await mount(tester);
    await open(tester);
    final oldChannel = views.stripChannels.single;
    final oldRender = views.stripModels.last;
    server.handlers['capabilities'] = (req, socket) =>
        socket.push({'id': req['id'], 'ok': true, 'result': _caps('m2')});
    expect(await container.read(agentChatProvider.notifier).refreshSessionModels(), isTrue);
    await pumpFrames(tester, 4);
    final modelRender = views.stripModels.last;
    expect(modelRender['revision'], isNot(oldRender['revision']));
    await views.pick(oldChannel, oldRender, 2);
    expect(server.requests.where((r) => r['op'] == 'effort'), isEmpty);

    (container.read(activeHostProvider.notifier) as _FixedHost).change(HostRef.ssh('other-host'));
    await pumpFrames(tester, 4);
    // A replaced platform view starts its own revision counter at one.
    expect(views.stripChannels.last != oldChannel || find.byKey(stripKey).evaluate().isEmpty, isTrue);
    await views.pick(oldChannel, modelRender, 2);
    expect(server.requests.where((r) => r['op'] == 'effort'), isEmpty);
  });

  testWidgets('a retired session channel cannot select the next session effort', (tester) async {
    final views = _NativeViews(tester)..install();
    final (:server, :container, reportEffort: _) = await mount(tester);
    await open(tester);
    final oldChannel = views.stripChannels.single;
    final oldRender = views.stripModels.last;
    await tester.tap(find.descendant(of: find.byType(SheetTitleBar), matching: find.byIcon(Icons.close)));
    await pumpFrames(tester, 4);
    expect(find.byKey(stripKey), findsNothing);

    server.handlers['open'] = (req, socket) => socket.push({'id': req['id'], 'ok': true, 'result': _attachment('s2')});
    final chat = container.read(agentChatProvider.notifier);
    await chat.newChat();
    expect(await chat.send('next'), isTrue);
    await pumpFrames(tester, 4);
    await open(tester);
    expect(container.read(agentChatProvider).sessionId, 's2');
    expect(views.stripChannels, hasLength(2));
    await views.pick(oldChannel, oldRender, 2);
    expect(server.requests.where((r) => r['op'] == 'effort'), isEmpty);
    await views.pick(views.stripChannels.last, views.stripModels.last, 2);
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['high']);
  });

  testWidgets('reopening while a native effort write is pending keeps rows locked until its reply', (tester) async {
    final views = _NativeViews(tester)..install();
    final (:server, :container, :reportEffort) = await mount(tester);
    final reply = Completer<void>();
    server.handlers['effort'] = (req, socket) {
      unawaited(
        reply.future.then((_) {
          reportEffort(req['effort'] as String?);
          socket.push({'id': req['id'], 'ok': true, 'result': <Object, Object?>{}});
        }),
      );
    };
    await open(tester);
    await views.pick(views.stripChannels.single, views.stripModels.last, 2);
    await tester.pump(const Duration(milliseconds: 500));
    await pumpFrames(tester, 4);
    // ACP readback keeps the sheet open and locked while the write is pending.
    expect(find.byKey(stripKey), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    await tester.tap(find.descendant(of: find.byType(SheetTitleBar), matching: find.byIcon(Icons.close)));
    await pumpFrames(tester, 4);
    expect(find.byKey(stripKey), findsNothing);
    await open(tester);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    expect(find.byKey(stripKey), findsOneWidget);
    final busy = views.stripModels.last;
    expect(busy['enabled'], isFalse);
    // A fresh event and current revision still cannot pick while locked.
    await views.pick(views.stripChannels.last, busy, 1);
    expect(server.requests.where((r) => r['op'] == 'effort'), hasLength(1));

    reply.complete();
    await pumpFrames(tester, 12);
    expect(container.read(agentChatProvider).effort, 'high');
    expect(find.byType(LinearProgressIndicator), findsNothing);
    await views.pick(views.stripChannels.last, views.stripModels.last, 2);
    expect(server.requests.where((r) => r['op'] == 'effort'), hasLength(1));
  });

  testWidgets('native failure exposes retry without falling back to Flutter and retry preserves options', (
    tester,
  ) async {
    final views = _NativeViews(tester)..install();
    final harness = await mount(tester);
    final server = harness.server;
    final container = harness.container;
    await open(tester);
    // Advance the native event watermark with a harmless tap on the already-selected level (index 1).
    await views.pick(views.stripChannels.single, views.stripModels.last, 1, event: 9);
    expect(server.requests.where((r) => r['op'] == 'effort'), isEmpty);

    // A later render fails on the live strip channel and surfaces the explicit retry instead of Flutter.
    views.failOptions = true;
    server.handlers['capabilities'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': _caps(
        'm1',
        efforts: const [
          AgentOption(id: 'low', label: 'Low'),
          AgentOption(id: 'high', label: 'High'),
          AgentOption(id: 'max', label: 'Max'),
        ],
      ),
    });
    expect(await container.read(agentChatProvider.notifier).refreshSessionModels(), isTrue);
    await pumpFrames(tester, 4);
    expect(find.byType(NativeOptionList), findsNothing);
    expect(find.byKey(stripKey), findsOneWidget);
    expect(find.byType(AgentEffortPicker), findsNothing);
    expect(find.byKey(const ValueKey('native-agent-effort-retry')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-agent-effort-error')), findsOneWidget);
    expect(find.text(appL10n.commonRetry), findsOneWidget);

    views.failOptions = false;
    await tester.ensureVisible(find.byKey(const ValueKey('native-agent-effort-retry')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('native-agent-effort-retry')));
    await pumpFrames(tester, 4);
    expect(views.stripChannels, hasLength(2));
    expect(find.byKey(const ValueKey('native-agent-effort-retry')), findsNothing);
    expect(labels(views), ['默认', '低', '高', '最高']);
    // The rebuilt native view restarts its event sequence at 1; retry must reset the Dart watermark.
    await views.pick(views.stripChannels.last, views.stripModels.last, 2, event: 1);
    expect(server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']), ['high']);
  });

  testWidgets('non-Android keeps the Flutter effort selector', (tester) async {
    _NativeViews(tester).install();
    await mount(tester, os: 'ios');
    await open(tester);
    expect(find.byType(NativeOptionList), findsNothing);
    expect(find.byType(AgentEffortPicker), findsOneWidget);
    expect(find.text(appL10n.commonDefault), findsOneWidget);
  });

  testWidgets('ACP effort readback mismatch shows unconfirmed error and keeps the real level', (tester) async {
    final views = _NativeViews(tester)..install();
    final harness = await mount(tester, applyEffort: false);
    await open(tester);
    await views.pick(views.stripChannels.single, views.stripModels.last, 2);
    await pumpFrames(tester, 4);
    expect(harness.server.requests.where((r) => r['op'] == 'capabilities'), isNotEmpty);
    final view = harness.container.read(agentChatProvider);
    expect(view.effort, 'low');
    expect(view.error, appL10n.agentEffortUnconfirmed);
    expect(find.text(appL10n.agentEffortUnconfirmed), findsOneWidget);
  });

  testWidgets('live Pi with one effort keeps its text and does not offer a default row', (tester) async {
    final views = _NativeViews(tester)..install();
    await mount(
      tester,
      backendId: 'acp:pi',
      efforts: const [AgentOption(id: 'off', label: 'Off')],
    );
    await open(tester);
    expect(find.text(appL10n.piThinkingOffOnly), findsOneWidget);
    expect(find.byType(NativeOptionList), findsNothing);
    expect(find.byKey(stripKey), findsNothing);
    expect(find.byType(AgentEffortPicker), findsNothing);
    expect(views.stripModels, isEmpty);
  });

  testWidgets('live Pi strip omits default and maps index 0 to an option id rather than null', (tester) async {
    final views = _NativeViews(tester)..install();
    final harness = await mount(
      tester,
      backendId: 'acp:pi',
      efforts: const [
        AgentOption(id: 'off', label: 'Off'),
        AgentOption(id: 'high', label: 'High'),
      ],
    );
    await open(tester);
    expect(labels(views), ['不思考', '高']);
    expect(views.stripModels.last['selected'], -1);
    await views.pick(views.stripChannels.single, views.stripModels.last, 0);
    await pumpFrames(tester, 8);
    final picked = harness.server.requests.where((r) => r['op'] == 'effort').map((r) => r['effort']).toList();
    expect(picked, ['off']);
    expect(harness.container.read(agentChatProvider).effort, 'off');
  });
}
