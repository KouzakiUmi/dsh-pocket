import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/remote/channels/agent_channel_sheet.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

const _ds = ModelChannel(
  id: 'ds',
  name: 'DeepSeek',
  endpoints: {'anthropic': 'https://api.deepseek.com/anthropic', 'openai': 'https://api.deepseek.com'},
  models: ['deepseek-chat'],
  keyTail: '9f3c',
  fits: {'claude', 'acp:pi'},
  transport: 'gateway',
  note: '按量计费',
);

const _k2 = ModelChannel(
  id: 'k2',
  name: 'Second Route',
  endpoints: {'anthropic': 'https://k2.example.com/anthropic'},
  keyTail: 'abcd',
  fits: {'claude', 'acp:pi'},
  transport: 'direct',
);

const _codexOnly = ModelChannel(
  id: 'codex-only',
  name: 'Codex Only',
  endpoints: {'openai': 'https://codex.example.com/v1'},
  fits: {'codex'},
  transport: 'direct',
);

ModelChannel _withUses(ModelChannel c, Set<String> uses) => ModelChannel(
  id: c.id,
  name: c.name,
  endpoints: c.endpoints,
  models: c.models,
  keyTail: c.keyTail,
  fits: c.fits,
  uses: uses,
  transport: c.transport,
  note: c.note,
);

class _Box {
  _Box({String? claudeActive = 'ds'}) : state = _build(claudeActive: claudeActive);

  late ModelChannels state;

  static ModelChannels _build({String? claudeActive, Set<String> piUses = const {}, bool dsRemoved = false}) {
    final base = [if (!dsRemoved) _ds, _k2, _codexOnly];
    return ModelChannels(
      channels: [
        for (final c in base) _withUses(c, {if (c.id == claudeActive) 'claude', if (piUses.contains(c.id)) 'acp:pi'}),
      ],
      targets: [
        ModelChannelTarget(
          backend: 'claude',
          label: 'Claude Code',
          installed: true,
          account: 'ok',
          active: claudeActive,
        ),
        const ModelChannelTarget(backend: 'codex', label: 'Codex', installed: true, account: 'missing'),
        const ModelChannelTarget(backend: 'acp:pi', label: 'Pi', installed: true, account: 'ok', many: true),
      ],
    );
  }

  Set<String> get _piUses => {
    for (final c in state.channels)
      if (c.uses.contains('acp:pi')) c.id,
  };

  bool get _dsRemoved => !state.channels.any((c) => c.id == 'ds');

  void switched(String backend, String? channelId) {
    if (backend == 'claude') {
      state = _build(claudeActive: channelId, piUses: _piUses, dsRemoved: _dsRemoved);
    }
  }

  void piUse(String channelId, bool on) {
    state = _build(
      claudeActive: state.targets.first.active,
      piUses: {..._piUses.where((id) => id != channelId), if (on) channelId},
      dsRemoved: _dsRemoved,
    );
  }

  void removed(String id) {
    state = ModelChannels(
      channels: [
        for (final c in state.channels)
          if (c.id != id) c,
      ],
      targets: state.targets,
    );
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _FakeActions extends ModelChannelActions {
  _FakeActions(this.box, this.ref) : super(ref);

  final Ref ref;
  final _Box box;
  final switches = <(String, String?)>[];
  final uses = <(String, String, bool)>[];
  final removed = <String>[];
  final probes = <String>[];
  Completer<void>? switchGate;
  Completer<void>? useGate;

  @override
  Future<ModelChannelUseResult> switchChannel({required String backend, String? channelId, String? current}) async {
    switches.add((backend, channelId));
    box.switched(backend, channelId);
    ref.invalidate(modelChannelsProvider);
    if (switchGate case final gate?) await gate.future;
    return ModelChannelUseResult(state: box.state, hotSwitched: true);
  }

  @override
  Future<ModelChannel> use(String channelId, String backend, {required bool on}) async {
    uses.add((channelId, backend, on));
    if (useGate case final gate?) await gate.future;
    box.piUse(channelId, on);
    ref.invalidate(modelChannelsProvider);
    return box.state.channels.firstWhere((c) => c.id == channelId);
  }

  @override
  Future<ModelChannelTestResult> test({
    String? channelId,
    String? protocol,
    String? baseUrl,
    String? key,
    String? model,
    String? authHeader,
    Map<String, String>? headers,
  }) async {
    probes.add(channelId ?? '');
    return const ModelChannelTestResult(ok: true, latencyMs: 128, method: 'models', modelCount: 12);
  }

  @override
  Future<void> remove(ModelChannel channel) async {
    removed.add(channel.id);
    box.removed(channel.id);
    ref.invalidate(modelChannelsProvider);
  }
}

List<Override> _overrides(
  _Box box,
  _FakeActions Function(Ref ref) createActions, {
  String os = 'ios',
  _Host? host,
}) => [
  operatingSystemProvider.overrideWithValue(os),
  activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
  activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
  modelChannelsProvider.overrideWith((ref) async => box.state),
  modelChannelActionsProvider.overrideWith((ref) => createActions(ref)),
  agentLiveProvider.overrideWith((ref) async => const <AgentLiveSession>[]),
  agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
];

Future<void> _pumpPage(
  WidgetTester tester,
  _Box box,
  _FakeActions Function(Ref ref) createActions, {
  String os = 'ios',
  String backend = 'claude',
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
  });
  await tester.pumpWidget(
    testApp(
      ModelChannelsPage(backendId: backend),
      overrides: _overrides(box, createActions, os: os, host: host),
    ),
  );
  await pumpFrames(tester, 10);
  ProviderScope.containerOf(tester.element(find.byType(ModelChannelsPage))).read(modelChannelActionsProvider);
}

Future<void> _pumpSheet(
  WidgetTester tester,
  _Box box,
  _FakeActions Function(Ref ref) createActions, {
  String os = 'ios',
  String backend = 'claude',
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
  });
  await tester.pumpWidget(
    testApp(
      Consumer(
        builder: (context, ref, _) => Scaffold(
          body: Center(
            child: TextButton(onPressed: () => showAgentChannelSheet(context, ref, backend), child: const Text('open')),
          ),
        ),
      ),
      overrides: _overrides(box, createActions, os: os, host: host),
    ),
  );
  await pumpFrames(tester);
  await tester.tap(find.text('open'));
  await pumpFrames(tester, 12);
  ProviderScope.containerOf(tester.element(find.text('open'))).read(modelChannelActionsProvider);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('channel actions and quick switch are available on iOS', (tester) async {
    final box = _Box(claudeActive: null);
    await _pumpPage(tester, box, (ref) => _FakeActions(box, ref), os: 'ios');
    await tester.tap(find.byKey(const ValueKey('channel-more-ds')));
    await pumpFrames(tester, 10);
    expect(find.text(zh.channelEdit), findsOneWidget);
    expect(find.text(zh.channelProbe), findsOneWidget);
    expect(find.text(zh.modelChannelRemove), findsOneWidget);
    Navigator.of(tester.element(find.text(zh.channelEdit))).pop();
    await pumpFrames(tester, 10);

    await tester.pumpWidget(const SizedBox.shrink());
    late final _FakeActions sheetActions;
    await _pumpSheet(tester, box, (ref) => sheetActions = _FakeActions(box, ref), os: 'ios');
    expect(find.byKey(const ValueKey('channel-official')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-row-ds')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-sheet-manage')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('channel-row-ds')));
    await pumpFrames(tester, 16);
    expect(sheetActions.switches, [('claude', 'ds')]);
    expect(find.byKey(const ValueKey('channel-sheet-manage')), findsNothing);
  });
}
