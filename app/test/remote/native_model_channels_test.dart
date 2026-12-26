// Android 「全部渠道」 native overview: rows and summaries on NativePanelHost,
// in-page Agent / edit / gateway actions with the current viewEpoch, and stale
// actions rejected after the host or channel snapshot changes. Non-Android
// keeps the Flutter ChannelOverview.
//
//   flutter test test/remote/native_model_channels_test.dart

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/remote/channels/channel_agent_view.dart';
import 'package:dsh_app/ui/remote/model_channel_page.dart';
import 'package:dsh_app/ui/remote/native_model_channel_page.dart';
import 'package:dsh_app/ui/remote/model_channels_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

const _deepseek = ModelChannel(
  id: 'ds',
  name: 'DeepSeek',
  endpoints: {'anthropic': 'https://api.deepseek.com/anthropic', 'openai': 'https://api.deepseek.com'},
  models: ['deepseek-chat'],
  keyTail: '9f3c',
  fits: {'claude', 'codex'},
  uses: {'claude'},
  transport: 'gateway',
  note: '按量计费',
);

const _relay = ModelChannel(
  id: 'relay',
  name: 'My Relay',
  endpoints: {'openai': 'https://relay.example.com/v1'},
  models: ['gpt-x'],
  keyTail: 'abcd',
  fits: {'codex'},
  uses: {'acp:pi'},
  transport: 'direct',
);

ModelChannels _state({List<ModelChannel>? channels, AgentGatewayStatus? gateway}) => ModelChannels(
  channels: channels ?? const [_deepseek, _relay],
  targets: const [
    ModelChannelTarget(backend: 'claude', label: 'Claude Code', installed: true, account: 'ok', active: 'ds'),
    ModelChannelTarget(backend: 'codex', label: 'Codex', installed: true, account: 'missing'),
    ModelChannelTarget(backend: 'acp:pi', label: 'Pi', installed: false, many: true),
  ],
  gateway:
      gateway ??
      const AgentGatewayStatus(
        running: true,
        port: 47821,
        routes: [AgentGatewayRoute(backend: 'claude', channelId: 'ds', channelName: 'DeepSeek', requests: 3)],
      ),
);

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _FakeActions extends ModelChannelActions {
  _FakeActions(super.ref, this.gateway);

  final AgentGatewayStatus? gateway;

  @override
  Future<AgentGatewayStatus> gatewayStatus() async => gateway!;

  @override
  Future<List<String>> models(
    Map<String, String> endpoints, {
    String? key,
    String? channelId,
    String? authHeader,
    Map<String, String>? headers,
  }) async => const ['deepseek-chat'];
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  String os = 'android',
  _Host? host,
  Future<ModelChannels?> Function()? channels,
  ModelChannels? initial,
}) async {
  final resolved = initial ?? _state();
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester);
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      const ModelChannelsPage(),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
        modelChannelsProvider.overrideWith((ref) => channels?.call() ?? Future.value(resolved)),
        modelChannelActionsProvider.overrideWith((ref) => _FakeActions(ref, resolved.gateway)),
        agentLiveProvider.overrideWith((ref) async => const <AgentLiveSession>[]),
        agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
      ],
    ),
  );
  await pumpFrames(tester);
  return views;
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  Map<String, Object?> nativeModel(WidgetTester tester) =>
      tester.widget<NativePanelHost>(find.byType(NativePanelHost)).model;

  List<Map<String, Object?>> groups(Map<String, Object?> model) => [
    for (final group in model['groups'] as List) Map<String, Object?>.from(group as Map),
  ];

  List<Map<String, Object?>> rows(Map<String, Object?> model) => [
    for (final group in groups(model)) ...[
      for (final row in group['rows'] as List) Map<String, Object?>.from(row as Map),
    ],
  ];

  testWidgets('native overview shows channels, add row, routes, DSH, footer and gateway summaries', (tester) async {
    final views = await _pump(tester);
    expect(views.settings, isNotNull);
    expect(find.byType(NativeSettingsPage), findsOneWidget);

    final model = nativeModel(tester);
    expect(model['title'], zh.modelChannelsTitle);
    expect(model['subtitle'], zh.modelChannelsSubtitle);
    expect(views.settings!['viewEpoch'], model['viewEpoch']);

    final byId = {for (final row in rows(model)) row['id'] as String: row};
    final ds = byId['channel-all-ds']!;
    expect(ds['title'], 'DeepSeek');
    expect(ds['kind'], 'action');
    expect(ds['enabled'], isTrue);
    expect(ds['detail'], contains(zh.channelTransportGateway));
    expect(ds['detail'], contains(zh.channelProtocolCount(2)));
    expect(ds['detail'], contains('api.deepseek.com'));
    expect(ds['detail'], contains('…9f3c'));
    expect(ds['detail'], contains('按量计费'));
    expect(ds['detail'], contains('Claude Code'));

    final relay = byId['channel-all-relay']!;
    expect(relay['detail'], contains(zh.channelTransportDirect));
    expect(relay['detail'], isNot(contains(zh.channelProtocolCount(1))));
    expect(relay['detail'], contains('Pi'));

    final add = byId['channel-add']!;
    expect(add['title'], zh.modelChannelsAdd);
    expect(add['detail'], isNull);

    final claude = byId['channel-target-claude']!;
    expect(claude['title'], 'Claude Code');
    expect(claude['detail'], 'DeepSeek · ${zh.channelTransportGateway}');
    expect(claude['tint'], isA<int>());

    final codex = byId['channel-target-codex']!;
    expect(codex['detail'], isNotEmpty);

    final pi = byId['channel-target-acp:pi']!;
    expect(pi['detail'], zh.agentBackendNotInstalled);

    expect(byId['channel-dsh']!['title'], 'DSH');
    expect(byId['channel-dsh']!['detail'], zh.modelChannelsDshHint);

    expect(byId['channel-gateway']!['title'], zh.channelGateway);
    expect(byId['channel-gateway']!['detail'], contains('127.0.0.1:47821'));
    expect(byId['channel-gateway']!['detail'], contains(zh.channelGatewayRoutes(1)));

    final accounts = groups(model).singleWhere((g) => g['id'] == 'accounts');
    expect(accounts['title'], zh.modelChannelsAccounts);
    expect(accounts['footer'], zh.channelAccountsNote);

    // The Agent capsule picker is not duplicated on the native overview.
    expect(find.byKey(const ValueKey('channel-view-picker')), findsNothing);
  });

  testWidgets('add row shows the empty hint and gateway row follows GatewayStatusCard visibility', (tester) async {
    final emptyViews = await _pump(
      tester,
      initial: ModelChannels(
        channels: const [],
        targets: const [],
        gateway: const AgentGatewayStatus(running: false, port: 47821),
      ),
    );
    final model = nativeModel(tester);
    final byId = {for (final row in rows(model)) row['id'] as String: row};
    expect(byId['channel-add']!['detail'], zh.modelChannelsAddHint);
    // Gateway off and no channel through the gateway: GatewayStatusCard is hidden.
    expect(byId.containsKey('channel-gateway'), isFalse);
    expect(emptyViews.settingsRows.any((r) => r['id'] == 'channel-gateway'), isFalse);

    // Gateway off but a channel still uses gateway transport: shown with the off summary.
    await _pump(
      tester,
      initial: _state(
        channels: [
          const ModelChannel(
            id: 'gw',
            name: 'GW Channel',
            endpoints: {'anthropic': 'https://gw.example.com'},
            transport: 'gateway',
          ),
        ],
        gateway: const AgentGatewayStatus(running: false, port: 47821),
      ),
    );
    final gwModel = nativeModel(tester);
    final gwRow = rows(gwModel).singleWhere((r) => r['id'] == 'channel-gateway');
    expect(gwRow['detail'], zh.channelGatewayOff);
  });

  testWidgets('current viewEpoch opens in-page agent view, edit/add forms and the gateway sheet', (tester) async {
    final views = await _pump(tester);

    // Installed agents stay in the native viewport, including the picker.
    await views.settingsTap('channel-target-claude');
    await pumpFrames(tester, 10);
    expect(find.byType(ChannelAgentView), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settingsRow('channel-official')['kind'], 'radio');
    expect(views.settingsRow('channel-view-picker')['options'], [zh.channelAllView, 'Claude Code', 'Codex']);
    expect(views.settingsRow('channel-view-picker')['value'], 1);
    await views.settingsTap('channel-view-picker', value: 2);
    await pumpFrames(tester);
    expect(views.settingsRow('channel-view-picker')['value'], 2);
    expect(views.settingsRow('channel-login')['enabled'], isTrue);
    expect(views.settingsRow('channel-row-relay')['title'], 'My Relay');

    await views.settingsTap('channel-view-picker', value: 0);
    await pumpFrames(tester);
    expect(find.byType(NativeSettingsPage), findsOneWidget);

    // Channel row opens the edit form for that exact channel.
    await views.settingsTap('channel-all-ds');
    await pumpFrames(tester, 10);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    expect(find.byType(NativeModelChannelPage), findsOneWidget);
    expect(tester.widget<ModelChannelPage>(find.byType(ModelChannelPage)).existing?.id, 'ds');
    Navigator.of(tester.element(find.byType(ModelChannelPage))).pop();
    await pumpFrames(tester, 10);

    // Add row opens the blank form.
    await views.settingsTap('channel-add');
    await pumpFrames(tester, 10);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    expect(find.byType(NativeModelChannelPage), findsOneWidget);
    expect(tester.widget<ModelChannelPage>(find.byType(ModelChannelPage)).existing, isNull);
    Navigator.of(tester.element(find.byType(ModelChannelPage))).pop();
    await pumpFrames(tester, 10);

    // Gateway row opens the original gateway sheet.
    await views.settingsTap('channel-gateway');
    await pumpFrames(tester, 10);
    expect(find.textContaining('127.0.0.1:47821'), findsWidgets);
  });

  testWidgets('a host switch or a new list snapshot rejects old viewEpochs and captured actions', (tester) async {
    final host = _Host(HostRef.local);
    final views = await _pump(tester, host: host);
    final before = nativeModel(tester)['viewEpoch'] as int;
    final staleEdit = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions['channel-all-ds'];
    final staleAgent = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['channel-target-claude'];
    expect(staleEdit, isNotNull);
    expect(staleAgent, isNotNull);

    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester);
    final after = nativeModel(tester)['viewEpoch'] as int;
    expect(after, isNot(before));

    // A platform message still carrying the retired viewEpoch is ignored.
    await views.settingsTap('channel-all-ds', epoch: before);
    await views.settingsTap('channel-target-claude', epoch: before);
    // Even a directly invoked old closure bound to the old snapshot refuses to act.
    await staleEdit!(true);
    await staleAgent!(true);
    await pumpFrames(tester, 10);
    expect(find.byType(ModelChannelPage), findsNothing);
    expect(find.byType(ChannelAgentView), findsNothing);
  });

  testWidgets('replacing the ModelChannels snapshot with equal IDs retires earlier actions', (tester) async {
    var current = _state();
    final views = await _pump(tester, channels: () async => current);
    final element = tester.element(find.byType(ModelChannelsPage));
    final scope = ProviderScope.containerOf(element);
    final staleEpoch = nativeModel(tester)['viewEpoch'] as int;
    final staleEdit = tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions['channel-all-ds'];

    current = _state(
      channels: [
        const ModelChannel(
          id: 'ds',
          name: 'DeepSeek New',
          endpoints: {'anthropic': 'https://new.deepseek.example.com'},
          transport: 'direct',
        ),
      ],
    );
    scope.invalidate(modelChannelsProvider);
    await pumpFrames(tester, 8);

    expect(nativeModel(tester)['viewEpoch'] as int, isNot(staleEpoch));
    await views.settingsTap('channel-all-ds', epoch: staleEpoch);
    await staleEdit!(true);
    await pumpFrames(tester, 10);
    expect(find.byType(ModelChannelPage), findsNothing);
    expect(rows(nativeModel(tester)).firstWhere((r) => r['id'] == 'channel-all-ds')['title'], 'DeepSeek New');
  });

  testWidgets('load failure offers a retry and loading/offline states render native rows', (tester) async {
    var reads = 0;
    final views = await _pump(
      tester,
      channels: () async {
        reads++;
        if (reads == 1) throw StateError('boom');
        return _state();
      },
    );
    expect(reads, 1);
    expect(views.settingsRow('retry')['enabled'], isTrue);
    expect(views.settingsRow('retry')['detail'], contains(zh.modelChannelsLoadFailed));
    await views.settingsTap('retry');
    await pumpFrames(tester, 8);
    expect(reads, 2);
    expect(views.settingsRows.map((r) => r['id']), contains('channel-all-ds'));

    // Loading: an unresolved future shows the loading info row.
    final pending = Completer<ModelChannels?>();
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pumpWidget(
      testApp(
        const ModelChannelsPage(),
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          activeHostProvider.overrideWith(() => _Host(HostRef.local)),
          activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(fakeConnection)),
          modelChannelsProvider.overrideWith((ref) => pending.future),
        ],
      ),
    );
    await pumpFrames(tester);
    expect(rows(nativeModel(tester)).map((r) => r['id']), contains('loading'));

    // Offline without cached channels: the native offline row replaces the list.
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pumpWidget(
      testApp(
        const ModelChannelsPage(),
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          activeHostProvider.overrideWith(() => _Host(HostRef.local)),
          activeConnectionProvider.overrideWithValue(const AsyncData<HostConnection?>(null)),
          modelChannelsProvider.overrideWith((ref) async => null),
        ],
      ),
    );
    await pumpFrames(tester);
    final offlineIds = rows(nativeModel(tester)).map((r) => r['id']).toList();
    expect(offlineIds, hasLength(1));
    expect(offlineIds.single, anyOf('offline', 'engine-retry'));
  });

  testWidgets('non-Android keeps the Flutter ChannelOverview with its capsule picker', (tester) async {
    final views = await _pump(tester, os: 'ios');
    expect(views.settings, isNull);
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byKey(const ValueKey('channel-view-picker')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-all-ds')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-target-claude')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-gateway')), findsOneWidget);
    expect(find.text('DeepSeek · ${zh.channelTransportGateway}'), findsOneWidget);
  });
}
