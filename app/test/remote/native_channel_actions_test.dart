// Android native quick channel switch (compact ChannelAgentView on
// NativeActionPanel) and native channel ⋯ menu (showChannelActions): row
// models, selected/busy, single vs Pi multi choice, danger confirmation, stale
// host/snapshot/route rejection without latching, and non-Android Flutter paths.
//
//   flutter test test/remote/native_channel_actions_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/remote/channels/agent_channel_sheet.dart';
import 'package:dsh_app/ui/remote/model_channel_page.dart';
import 'package:dsh_app/ui/remote/native_model_channel_page.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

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
  String os = 'android',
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

Future<NativePageViews> _pumpPage(
  WidgetTester tester,
  _Box box,
  _FakeActions Function(Ref ref) createActions, {
  String os = 'android',
  String backend = 'claude',
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  final views = NativePageViews(tester);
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
  return views;
}

Future<NativePageViews> _pumpSheet(
  WidgetTester tester,
  _Box box,
  _FakeActions Function(Ref ref) createActions, {
  String os = 'android',
  String backend = 'claude',
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  final views = NativePageViews(tester);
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
  return views;
}

// PanelAction.model omits 'selected' unless true; keep the flag readable as a bool.
Map<String, Object?> _row(NativeActionPanel panel, String label) {
  final row = panel.groups.expand((g) => g.rows).firstWhere((r) => r.label == label);
  return {...row.model, 'selected': row.selected};
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('missing Android target keeps the native sheet and a way back to the channel list', (tester) async {
    final box = _Box();
    final views = await _pumpSheet(tester, box, (ref) => _FakeActions(box, ref), backend: 'removed');
    expect(views.actionRows().first['label'], zh.modelChannelsUnsupported);
    expect(views.actionRows().first['info'], isTrue);
    await views.actionPick(zh.channelManage);
    await pumpFrames(tester, 12);
    expect(views.settingsRow('unsupported')['title'], zh.modelChannelsUnsupported);
    await views.settingsTap('channel-all');
    await pumpFrames(tester, 8);
    expect(views.settingsRow('channel-all-ds')['title'], 'DeepSeek');
  });

  testWidgets('Android quick panel exposes selected, hints, add/manage and busy disables rows once', (tester) async {
    final box = _Box(claudeActive: null);
    late final _FakeActions actions;
    final views = await _pumpSheet(
      tester,
      box,
      (ref) => actions = _FakeActions(box, ref)..switchGate = Completer<void>(),
    );

    expect(views.action, isNotNull);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).repeatable, isTrue);
    expect(views.action!['title'], zh.channelSheetTitleOf('Claude Code'));

    var panel = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel));
    final official = _row(panel, zh.channelOfficialTitle);
    expect(official['selected'], isTrue);
    // Already-selected official route is not re-switched.
    expect(official['enabled'], isFalse);
    expect('${official['hint']}', contains(zh.channelOauthSignedIn));

    final ds = _row(panel, 'DeepSeek');
    expect(ds['selected'], isFalse);
    expect('${ds['hint']}', contains(zh.channelTransportGateway));
    expect(_row(panel, 'Second Route')['enabled'], isTrue);
    expect(views.actionRows().any((r) => r['label'] == 'Codex Only'), isFalse);
    expect(_row(panel, zh.modelChannelsAdd)['enabled'], isTrue);
    expect(views.actionRows().any((r) => r['label'] == zh.channelManage), isTrue);
    // Compact native panel has no Flutter ChannelRow or ⋯ buttons.
    expect(find.byKey(const ValueKey('channel-row-ds')), findsNothing);
    expect(find.byKey(const ValueKey('channel-more-ds')), findsNothing);

    final dsTap = panel.groups.expand((g) => g.rows).firstWhere((r) => r.label == 'DeepSeek').onTap!;
    await views.actionPick('DeepSeek');
    await pumpFrames(tester, 4);
    expect(actions.switches, [('claude', 'ds')]);
    dsTap(); // Pre-busy closure also refuses while a switch is in flight.
    expect(actions.switches, hasLength(1));

    panel = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel));
    expect(views.action!['busy'], isTrue);
    expect(_row(panel, 'DeepSeek')['enabled'], isFalse);
    expect(panel.groups.expand((g) => g.rows).firstWhere((r) => r.label == 'DeepSeek').working, isTrue);
    expect(_row(panel, 'Second Route')['enabled'], isFalse);
    expect(_row(panel, zh.channelOfficialTitle)['enabled'], isFalse);
    expect(_row(panel, zh.modelChannelsAdd)['enabled'], isFalse);

    // Busy picks on either platform or direct closures do not re-dispatch.
    await views.actionPick('Second Route');
    await views.actionPick(zh.channelOfficialTitle);
    expect(actions.switches, hasLength(1));

    actions.switchGate!.complete();
    await pumpFrames(tester, 16);
    expect(actions.switches, hasLength(1));
    // Successful single-route switch closes the quick sheet.
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(box.state.targets.first.active, 'ds');
  });

  testWidgets('Android quick panel switches back to official and Pi toggles stay multi-select', (tester) async {
    final box = _Box(claudeActive: 'ds');
    late final _FakeActions actions;
    final views = await _pumpSheet(tester, box, (ref) => actions = _FakeActions(box, ref));

    var panel = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel));
    expect(_row(panel, zh.channelOfficialTitle)['selected'], isFalse);
    expect(_row(panel, 'DeepSeek')['selected'], isTrue);
    // Already-selected single route is not re-switched.
    expect(_row(panel, 'DeepSeek')['enabled'], isFalse);

    await views.actionPick(zh.channelOfficialTitle);
    await pumpFrames(tester, 16);
    expect(actions.switches, [('claude', null)]);
    expect(box.state.targets.first.active, isNull);

    // Pi: two toggles in a row reuse the same repeatable panel and keep it open.
    await tester.pumpWidget(const SizedBox.shrink());
    final piBox = _Box();
    late final _FakeActions piActions;
    final piViews = await _pumpSheet(tester, piBox, (ref) => piActions = _FakeActions(piBox, ref), backend: 'acp:pi');

    await piViews.actionPick('DeepSeek');
    await pumpFrames(tester, 10);
    expect(piActions.uses, [('ds', 'acp:pi', true)]);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    panel = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel));
    expect(_row(panel, 'DeepSeek')['selected'], isTrue);

    await piViews.actionPick('DeepSeek');
    await pumpFrames(tester, 10);
    expect(piActions.uses, [('ds', 'acp:pi', true), ('ds', 'acp:pi', false)]);
    expect(_row(tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)), 'DeepSeek')['selected'], isFalse);
    // Picking a different row afterwards also works (repeatable never latches).
    await piViews.actionPick('Second Route');
    await pumpFrames(tester, 10);
    expect(piActions.uses.last, ('k2', 'acp:pi', true));
  });

  testWidgets('Android page routes confirmed radio and Pi picks without closing the page', (tester) async {
    final box = _Box(claudeActive: null);
    late final _FakeActions actions;
    final views = await _pumpPage(tester, box, (ref) => actions = _FakeActions(box, ref));
    expect(views.settingsRow('channel-official')['value'], isTrue);
    expect(views.settingsRows.any((row) => row['id'] == 'channel-row-codex-only'), isFalse);
    final oldEpoch = views.settings!['viewEpoch'] as int;
    await views.settingsTap('channel-row-ds', value: false);
    expect(actions.switches, isEmpty);
    await views.settingsTap('channel-row-ds');
    await pumpFrames(tester, 12);
    expect(actions.switches, [('claude', 'ds')]);
    expect(views.settingsRow('channel-row-ds')['value'], isTrue);
    await views.settingsTap('channel-official', epoch: oldEpoch);
    expect(actions.switches, hasLength(1));
    await views.settingsTap('channel-view-picker', value: 3);
    await pumpFrames(tester, 8);
    final pi = views.settingsRow('channel-row-ds');
    expect(pi['kind'], 'toggle');
    expect(pi['awaitConfirmation'], isTrue);
    actions.useGate = Completer<void>();
    await views.settingsTap('channel-row-ds');
    await pumpFrames(tester, 4);
    expect(views.settingsRow('channel-row-ds')['value'], isFalse);
    expect(views.settingsRow('channel-more-k2')['enabled'], isFalse);
    await views.settingsTap('channel-row-k2');
    actions.useGate!.complete();
    await pumpFrames(tester, 10);
    expect(views.settingsRow('channel-row-ds')['value'], isTrue);
    await views.settingsTap('channel-row-ds', value: false);
    await pumpFrames(tester, 10);
    expect(actions.uses, [('ds', 'acp:pi', true), ('ds', 'acp:pi', false)]);
    expect(views.settingsRow('channel-row-ds')['value'], isFalse);
  });

  testWidgets('Android settings rows open the native edit/test/remove menu', (tester) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pumpPage(tester, box, (ref) => actions = _FakeActions(box, ref));

    expect(find.byKey(const ValueKey('channel-official')), findsNothing);
    expect(views.settingsRow('channel-more-ds')['enabled'], isTrue);

    // Probe through native menu, then reopen menu again (menu is not latched).
    await views.settingsTap('channel-more-ds');
    await pumpFrames(tester, 10);
    expect(views.action!['title'], 'DeepSeek');
    var rows = views.actionRows();
    expect(rows.map((r) => r['label']), [zh.channelEdit, zh.channelProbe, zh.modelChannelRemove]);
    expect(rows.last['danger'], isTrue);
    expect(rows.last['icon'], isNotNull);

    await views.actionPick(zh.channelProbe);
    await pumpFrames(tester, 12);
    expect(actions.probes, ['ds']);
    expect(views.settingsRow('channel-row-ds')['detail'], contains('128 ms'));

    // Remove asks for confirmation; cancel keeps the channel, confirm removes.
    await views.settingsTap('channel-more-ds');
    await pumpFrames(tester, 10);
    await views.actionPick(zh.modelChannelRemove);
    await pumpFrames(tester, 10);
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 10);
    expect(actions.removed, isEmpty);

    await views.settingsTap('channel-more-ds');
    await pumpFrames(tester, 10);
    await views.actionPick(zh.modelChannelRemove);
    await pumpFrames(tester, 10);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await pumpFrames(tester, 12);
    expect(actions.removed, ['ds']);
    expect(views.settingsRows.any((r) => r['id'] == 'channel-more-ds'), isFalse);

    // Edit opens the existing channel's form (add a fresh row first via k2).
    await views.settingsTap('channel-more-k2');
    await pumpFrames(tester, 10);
    await views.actionPick(zh.channelEdit);
    await pumpFrames(tester, 12);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    expect(find.byType(NativeModelChannelPage), findsOneWidget);
    expect(tester.widget<ModelChannelPage>(find.byType(ModelChannelPage)).existing?.id, 'k2');
  });

  testWidgets('stale host, snapshot and covered route clicks are rejected without locking current picks', (
    tester,
  ) async {
    for (final change in ['host', 'snapshot', 'cover', 'close']) {
      final box = _Box(claudeActive: null);
      late final _FakeActions actions;
      final host = _Host(HostRef.local);
      final views = await _pumpSheet(tester, box, (ref) => actions = _FakeActions(box, ref), host: host);
      final oldChannel = views.actionChannel!;
      final oldRevision = views.action!['revision'] as int;
      final panel = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel));
      final oldTap = panel.groups.expand((g) => g.rows).firstWhere((r) => r.label == 'DeepSeek').onTap!;

      final navigator = Navigator.of(tester.element(find.byType(NativeActionPanel)));
      if (change == 'host') {
        host.switchTo(const HostRef.ssh('other'));
        await pumpFrames(tester, 8);
      } else if (change == 'snapshot') {
        final scope = ProviderScope.containerOf(tester.element(find.byType(NativeActionPanel)));
        box.state = _Box._build(claudeActive: null);
        scope.invalidate(modelChannelsProvider);
        await pumpFrames(tester, 10);
      } else if (change == 'cover') {
        unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('covering')))));
        await pumpFrames(tester, 10);
      } else {
        navigator.pop();
        await pumpFrames(tester, 10);
      }

      // Old platform channel/revision and direct old closures cannot act.
      await views.actionPick('DeepSeek', channel: oldChannel, revision: oldRevision);
      oldTap();
      await pumpFrames(tester, 8);
      expect(actions.switches, isEmpty, reason: change);

      if (change == 'cover') {
        // Picks from the still-mounted but covered panel are ignored too.
        await views.actionPick('Second Route');
        expect(actions.switches, isEmpty);
        // Uncovering restores a fresh working panel; earlier closures stay dead.
        navigator.pop();
        await pumpFrames(tester, 10);
        oldTap();
        await views.actionPick('DeepSeek', channel: oldChannel, revision: oldRevision);
        expect(actions.switches, isEmpty);
      }

      if (change != 'close') {
        await views.actionPick('DeepSeek');
        await pumpFrames(tester, 16);
        expect(actions.switches, [('claude', 'ds')], reason: change);
      }
    }
  });

  testWidgets('held switch completion after host or snapshot change never closes a newer surface or new busy run', (
    tester,
  ) async {
    // 1a. External snapshot replacement while held: old completion must not close the sheet.
    final snapBox = _Box(claudeActive: null);
    late final _FakeActions snapActions;
    final snapViews = await _pumpSheet(
      tester,
      snapBox,
      (ref) => snapActions = _FakeActions(snapBox, ref)..switchGate = Completer<void>(),
    );
    await snapViews.actionPick('DeepSeek');
    await pumpFrames(tester, 4);
    expect(snapActions.switches, hasLength(1));

    // Switch would normally land on ds, but an external snapshot on official replaced it meanwhile.
    final external = _Box(claudeActive: null).state;
    snapBox.state = ModelChannels(channels: external.channels, targets: external.targets);
    final scope = ProviderScope.containerOf(tester.element(find.byType(NativeActionPanel)));
    scope.invalidate(modelChannelsProvider);
    await pumpFrames(tester, 8);

    snapActions.switchGate!.complete();
    await pumpFrames(tester, 16);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(snapActions.switches, hasLength(1));

    // 1b. Route change while held: completion must not pop a newer page placed on top.
    final gateRoute = Completer<void>();
    snapActions.switchGate = gateRoute;
    await snapViews.actionPick('Second Route');
    await pumpFrames(tester, 4);
    expect(snapActions.switches, hasLength(2));

    final sheetNavigator = Navigator.of(tester.element(find.byType(NativeActionPanel)));
    unawaited(sheetNavigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('newer-page')))));
    await pumpFrames(tester, 10);
    gateRoute.complete();
    await pumpFrames(tester, 16);
    expect(find.text('newer-page'), findsOneWidget);
    expect(snapActions.switches, hasLength(2));

    Navigator.of(tester.element(find.text('newer-page'))).pop();
    await pumpFrames(tester, 10);
    expect(find.byType(NativeActionPanel), findsOneWidget);

    // 2. Host change resets busy for a new run; old completion cannot clear new busy or close sheet.
    await tester.pumpWidget(const SizedBox.shrink());
    final host = _Host(HostRef.local);
    final box = _Box(claudeActive: null);
    final gate1 = Completer<void>();
    final gate2 = Completer<void>();
    late final _FakeActions actions;
    final views = await _pumpSheet(
      tester,
      box,
      (ref) => actions = _FakeActions(box, ref)..switchGate = gate1,
      host: host,
    );

    await views.actionPick('DeepSeek');
    await pumpFrames(tester, 4);
    expect(actions.switches, hasLength(1));

    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 8);
    expect(tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).busy, isFalse);

    actions.switchGate = gate2;
    await views.actionPick('Second Route');
    await pumpFrames(tester, 4);
    expect(actions.switches, hasLength(2));
    expect(tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).busy, isTrue);

    // Old gate finishes: new busy switch is untouched and sheet stays open.
    gate1.complete();
    await pumpFrames(tester, 16);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).busy, isTrue);

    // Current-source run finishes normally and closes the sheet.
    gate2.complete();
    await pumpFrames(tester, 16);
    expect(actions.switches, hasLength(2));
    expect(find.byType(NativeActionPanel), findsNothing);
  });

  testWidgets('a delete confirmation cannot remove the same channel ID on a replacement host', (tester) async {
    final box = _Box();
    late final _FakeActions actions;
    final host = _Host(HostRef.local);
    final views = await _pumpPage(tester, box, (ref) => actions = _FakeActions(box, ref), host: host);
    await views.settingsTap('channel-more-ds');
    await pumpFrames(tester, 10);
    await views.actionPick(zh.modelChannelRemove);
    await pumpFrames(tester, 10);
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 8);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await pumpFrames(tester, 12);
    expect(actions.removed, isEmpty);
    expect(views.settingsRow('channel-row-ds')['title'], 'DeepSeek');
  });

  testWidgets('native channel menu ignores picks after its host changes and stays unpopped', (tester) async {
    final box = _Box();
    late final _FakeActions actions;
    final host = _Host(HostRef.local);
    final views = await _pumpPage(tester, box, (ref) => actions = _FakeActions(box, ref), host: host);
    await views.settingsTap('channel-more-ds');
    await pumpFrames(tester, 10);
    final menuChannel = views.actionChannel!;
    final menuRevision = views.action!['revision'] as int;
    final oldEdit = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).groups.single.rows.first.onTap!;

    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 8);
    oldEdit();
    await views.actionPick(zh.channelEdit, channel: menuChannel, revision: menuRevision);
    await views.actionPick(zh.channelProbe);
    await pumpFrames(tester, 8);

    expect(actions.probes, isEmpty);
    expect(find.byType(ModelChannelPage), findsNothing);
    expect(find.byType(NativeActionPanel), findsOneWidget); // invalid pick did not close/latch the sheet
  });

  testWidgets('non-Android keeps Flutter quick sheet and Flutter channel actions menu', (tester) async {
    final box = _Box(claudeActive: null);
    late final _FakeActions actions;
    final views = await _pumpPage(tester, box, (ref) => actions = _FakeActions(box, ref), os: 'ios');
    expect(views.settings, isNull);
    await tester.tap(find.byKey(const ValueKey('channel-more-ds')));
    await pumpFrames(tester, 10);
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(find.text(zh.channelEdit), findsOneWidget);
    expect(find.text(zh.channelProbe), findsOneWidget);
    expect(find.text(zh.modelChannelRemove), findsOneWidget);
    Navigator.of(tester.element(find.text(zh.channelEdit))).pop();
    await pumpFrames(tester, 10);

    await tester.pumpWidget(const SizedBox.shrink());
    late final _FakeActions sheetActions;
    final sheetViews = await _pumpSheet(tester, box, (ref) => sheetActions = _FakeActions(box, ref), os: 'ios');
    expect(sheetViews.action, isNull);
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(find.byKey(const ValueKey('channel-official')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-row-ds')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-sheet-manage')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('channel-row-ds')));
    await pumpFrames(tester, 16);
    expect(sheetActions.switches, [('claude', 'ds')]);
    expect(find.byKey(const ValueKey('channel-sheet-manage')), findsNothing);
  });
}
