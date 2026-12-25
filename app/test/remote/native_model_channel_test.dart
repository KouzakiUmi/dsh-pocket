// Android native add/edit model channel form: native row models, Flutter secret
// and confirmation overlays, complete save payload/order, staged and immediate
// user switches, delete/discard/focus behaviour, and stale host/connection/
// snapshot/overlay/result rejection. Non-Android keeps the original Flutter form.
//
//   flutter test test/remote/native_model_channel_test.dart

import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_live_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/common/masked_text_controller.dart';
import 'package:dsh_app/ui/providers/provider_form_page.dart' show ModelPickerSheet;
import 'package:dsh_app/ui/remote/model_channel_page.dart';
import 'package:dsh_app/ui/remote/native_model_channel_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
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
  fits: {'claude', 'codex', 'acp:pi'},
  uses: {'claude'},
  transport: 'gateway',
  note: '按量计费',
);

const _custom = ModelChannel(
  id: 'relay',
  name: 'Relay',
  endpoints: {'openai': 'https://relay.example.com/v1'},
  models: ['gpt-x', 'gpt-y'],
  keyTail: 'abcd',
  fits: {'claude', 'codex', 'acp:pi'},
  uses: {'acp:pi'},
  transport: 'gateway',
);

ModelChannels _state({List<ModelChannel>? channels, String? claudeOn = 'ds'}) => ModelChannels(
  channels: channels ?? const [_ds, _custom],
  targets: [
    ModelChannelTarget(backend: 'claude', label: 'Claude Code', installed: true, account: 'ok', active: claudeOn),
    const ModelChannelTarget(backend: 'codex', label: 'Codex', installed: true, account: 'missing'),
    const ModelChannelTarget(backend: 'acp:pi', label: 'Pi', installed: true, account: 'ok', many: true),
  ],
);

ModelChannel _copy(ModelChannel channel, {Set<String>? uses, String? dsh, bool clearDsh = false}) => ModelChannel(
  id: channel.id,
  name: channel.name,
  endpoints: channel.endpoints,
  models: channel.models,
  keyTail: channel.keyTail,
  piProvider: channel.piProvider,
  piModelProvider: channel.piModelProvider,
  piReasoningModels: channel.piReasoningModels,
  dsh: clearDsh ? null : dsh ?? channel.dsh,
  fits: channel.fits,
  uses: uses ?? channel.uses,
  note: channel.note,
  modelSlots: channel.modelSlots,
  authHeader: channel.authHeader,
  headers: channel.headers,
  extraEnv: channel.extraEnv,
  transport: channel.transport,
  fallbackIds: channel.fallbackIds,
  hasKey: channel.hasKey,
);

class _Box {
  _Box({List<ModelChannel>? channels, String? claudeOn = 'ds'})
    : state = _state(channels: channels, claudeOn: claudeOn);

  late ModelChannels state;

  void put(ModelChannel channel) {
    state = ModelChannels(
      channels: [
        for (final current in state.channels)
          if (current.id == channel.id) channel else current,
        if (!state.channels.any((current) => current.id == channel.id)) channel,
      ],
      targets: state.targets,
      gateway: state.gateway,
    );
  }

  void remove(String id) {
    state = ModelChannels(
      channels: [
        for (final channel in state.channels)
          if (channel.id != id) channel,
      ],
      targets: state.targets,
      gateway: state.gateway,
    );
  }

  void use(String id, String backend, bool on) {
    final channel = state.channels.firstWhere((entry) => entry.id == id);
    put(_copy(channel, uses: {...channel.uses.where((entry) => entry != backend), if (on) backend}));
  }

  void active(String backend, String? id) {
    state = ModelChannels(
      channels: [
        for (final channel in state.channels)
          _copy(channel, uses: {...channel.uses.where((entry) => entry != backend), if (channel.id == id) backend}),
      ],
      targets: [
        for (final target in state.targets)
          if (target.backend == backend)
            ModelChannelTarget(
              backend: target.backend,
              label: target.label,
              installed: target.installed,
              many: target.many,
              active: id,
              account: target.account,
              oauth: target.oauth,
              oauthDetail: target.oauthDetail,
              nativeProtocol: target.nativeProtocol,
              gatewayActive: target.gatewayActive,
              liveCount: target.liveCount,
            )
          else
            target,
      ],
      gateway: state.gateway,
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
  _FakeActions(this.ref, this.box) : super(ref);

  final Ref ref;
  final _Box box;
  final calls = <String>[];
  final saves = <Map<String, Object?>>[];
  final listed = <Map<String, Object?>>[];
  final probes = <Map<String, Object?>>[];
  final uses = <(String, String, bool)>[];
  final switches = <(String, String?)>[];
  final gives = <(String, String)>[];
  final takes = <String>[];
  final removes = <String>[];

  Set<String> saveFits = const {};
  String? saveDsh;
  Object? saveError;
  Object? switchError;
  Object? useError;
  Object? giveError;
  Object? removeError;
  Object? modelsError;
  bool restart = false;
  bool applyUse = true;
  Completer<void>? saveGate;
  Completer<void>? switchGate;
  Completer<void>? useGate;
  Completer<void>? giveGate;
  Completer<void>? removeGate;
  Completer<void>? modelsGate;

  @override
  Future<ModelChannel> save({
    String? id,
    required String name,
    required Map<String, String> endpoints,
    required List<String> models,
    String? key,
    String? dshImport,
    String? piProvider,
    List<String>? piReasoningModels,
    String note = '',
    Map<String, String> modelSlots = const {},
    String authHeader = 'auto',
    Map<String, String> headers = const {},
    Map<String, String> extraEnv = const {},
    String transport = 'gateway',
    List<String> fallbackIds = const [],
  }) async {
    calls.add('save');
    saves.add({
      'id': id,
      'name': name,
      'endpoints': endpoints,
      'models': models,
      'key': key,
      'dshImport': dshImport,
      'piProvider': piProvider,
      'piReasoningModels': piReasoningModels,
      'note': note,
      'modelSlots': modelSlots,
      'authHeader': authHeader,
      'headers': headers,
      'extraEnv': extraEnv,
      'transport': transport,
      'fallbackIds': fallbackIds,
    });
    if (saveGate case final gate?) await gate.future;
    if (saveError case final error?) throw error;
    final saved = ModelChannel(
      id: id ?? 'new',
      name: name,
      endpoints: endpoints,
      models: models,
      keyTail: key?.isEmpty == false ? key!.substring(key!.length > 4 ? key!.length - 4 : 0) : null,
      piProvider: piProvider,
      piReasoningModels: piReasoningModels ?? const [],
      dsh: saveDsh,
      fits: saveFits,
      note: note,
      modelSlots: modelSlots,
      authHeader: authHeader,
      headers: headers,
      extraEnv: extraEnv,
      transport: transport,
      fallbackIds: fallbackIds,
    );
    box.put(saved);
    ref.invalidate(modelChannelsProvider);
    return saved;
  }

  @override
  Future<List<String>> models(
    Map<String, String> endpoints, {
    String? key,
    String? channelId,
    String? authHeader,
    Map<String, String>? headers,
  }) async {
    calls.add('models');
    listed.add({
      'endpoints': endpoints,
      'key': key,
      'channelId': channelId,
      'authHeader': authHeader,
      'headers': headers,
    });
    if (modelsGate case final gate?) await gate.future;
    if (modelsError case final error?) throw error;
    return const ['deepseek-chat', 'deepseek-reasoner'];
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
    calls.add('test');
    probes.add({
      'channelId': channelId,
      'protocol': protocol,
      'baseUrl': baseUrl,
      'key': key,
      'model': model,
      'authHeader': authHeader,
      'headers': headers,
    });
    return const ModelChannelTestResult(ok: true, latencyMs: 128, method: 'models', modelCount: 12);
  }

  @override
  Future<ModelChannel> use(String channelId, String backend, {required bool on}) async {
    calls.add('use');
    uses.add((channelId, backend, on));
    if (useGate case final gate?) await gate.future;
    if (useError case final error?) throw error;
    if (applyUse) {
      box.use(channelId, backend, on);
      ref.invalidate(modelChannelsProvider);
    }
    return box.state.channels.firstWhere((channel) => channel.id == channelId);
  }

  @override
  Future<ModelChannelUseResult> switchChannel({required String backend, String? channelId, String? current}) async {
    calls.add('switch');
    switches.add((backend, channelId));
    if (switchGate case final gate?) await gate.future;
    if (switchError case final error?) throw error;
    box.active(backend, channelId);
    ref.invalidate(modelChannelsProvider);
    return ModelChannelUseResult(state: box.state, hotSwitched: true, restartRequired: restart);
  }

  @override
  Future<ModelChannel> giveToDsh(ModelChannel channel, String key) async {
    calls.add('give');
    gives.add((channel.id, key));
    if (giveGate case final gate?) await gate.future;
    if (giveError case final error?) throw error;
    final changed = _copy(channel, dsh: 'dsh-${channel.id}');
    box.put(changed);
    ref.invalidate(modelChannelsProvider);
    return changed;
  }

  @override
  Future<ModelChannel> takeFromDsh(ModelChannel channel) async {
    calls.add('take');
    takes.add(channel.id);
    final changed = _copy(channel, clearDsh: true);
    box.put(changed);
    ref.invalidate(modelChannelsProvider);
    return changed;
  }

  @override
  Future<void> remove(ModelChannel channel) async {
    calls.add('remove');
    removes.add(channel.id);
    if (removeGate case final gate?) await gate.future;
    if (removeError case final error?) throw error;
    box.remove(channel.id);
    ref.invalidate(modelChannelsProvider);
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester,
  _Box box,
  _FakeActions Function(Ref ref) createActions, {
  ModelChannel? existing,
  String? forBackend,
  String? focusPiModel,
  String os = 'android',
  _Host? host,
  HostConnection? connection,
  Override? connectionOverride,
  List<AgentLiveSession> live = const [],
  List<Override> extraOverrides = const [],
  bool failSettings = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  final views = NativePageViews(tester)..failSettings = failSettings;
  await tester.pumpWidget(
    testApp(
      Consumer(
        builder: (context, ref, _) => Scaffold(
          body: Center(
            child: TextButton(
              onPressed: () => unawaited(
                Navigator.of(context).push(
                  MaterialPageRoute<void>(
                    builder: (_) => ModelChannelPage(
                      existing: existing,
                      all: box.state,
                      forBackend: forBackend,
                      focusPiModel: focusPiModel,
                    ),
                  ),
                ),
              ),
              child: const Text('open'),
            ),
          ),
        ),
      ),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        connectionOverride ??
            activeConnectionProvider.overrideWithValue(AsyncData<HostConnection?>(connection ?? fakeConnection)),
        modelChannelsProvider.overrideWith((ref) async => box.state),
        modelChannelActionsProvider.overrideWith(createActions),
        agentLiveProvider.overrideWith((ref) async => live),
        agentBackendsProvider.overrideWith((ref) async => const AgentBackendsSnapshot(backends: [], live: [])),
        ...extraOverrides,
      ],
    ),
  );
  await pumpFrames(tester, 10);
  await tester.tap(find.text('open'));
  await pumpFrames(tester, 10);
  return views;
}

Map<String, Object?> _row(NativePageViews views, String id) => views.settingsRow(id);

Future<void> _draft(NativePageViews views, String id, String value) async {
  await views.settingsTap(id, value: value);
  await pumpFrames(views.tester, 4);
}

Future<void> _dialogField(WidgetTester tester, int index, String value) async {
  await tester.enterText(find.byType(TextField).at(index), value);
}

Future<void> _confirmDialog(WidgetTester tester) async {
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).commonSave));
  await pumpFrames(tester, 10);
}

const _importTicket = '0123456789abcdef0123456789abcdef';

typedef _ImportRig = ({
  NativePageViews views,
  _FakeActions actions,
  _Host host,
  List<MethodCall> calls,
  Completer<String> approval,
});

Future<_ImportRig> _openImport(WidgetTester tester) async {
  const channel = MethodChannel('dsh/native/credential_import');
  final calls = <MethodCall>[];
  final approval = Completer<String>();
  final messenger = tester.binding.defaultBinaryMessenger;
  // Record first. Flutter test assertions inside a channel handler can throw
  // during pump and be encoded as a platform failure instead of a test failure.
  messenger.setMockMethodCallHandler(channel, (call) {
    calls.add(call);
    return switch (call.method) {
      'names' => Future.value(['WORK_API_KEY']),
      'approve' => approval.future,
      _ => throw MissingPluginException(call.method),
    };
  });
  addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
  final box = _Box();
  final host = _Host(HostRef.local);
  late final _FakeActions actions;
  final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), host: host, forBackend: 'claude');
  actions.saveFits = {'claude'};
  await views.settingsTap('model-channel-import');
  await pumpFrames(tester, 10);
  await tester.tap(find.byKey(const ValueKey('dsh-credential-ref-WORK_API_KEY')));
  await pumpFrames(tester, 6);
  await tester.tap(find.byKey(const ValueKey('dsh-credential-preset-deepseek')));
  await pumpFrames(tester, 12);
  expect(calls.map((call) => call.method), ['names']);
  expect(views.settingsRows.any((row) => row['id'] == 'model-channel-key'), isFalse);
  expect(_row(views, 'model-channel-import')['detail'], 'WORK_API_KEY');
  expect(_row(views, 'model-channel-user-claude')['value'], isFalse);
  await views.settingsTap('model-channel-user-claude');
  expect(_row(views, 'model-channel-user-claude')['value'], isTrue);
  return (views: views, host: host, actions: actions, calls: calls, approval: approval);
}

Future<void> _requestApproval(WidgetTester tester, _ImportRig rig) async {
  await rig.views.settingsTap('model-channel-save');
  await pumpFrames(tester, 10);
  expect(find.byKey(const ValueKey('dsh-credential-confirm-dialog')), findsOneWidget);
  expect(find.text('WORK_API_KEY'), findsOneWidget);
  expect(find.text('Claude Code'), findsOneWidget);
  expect(rig.calls.map((call) => call.method), ['names']);
  await tester.tap(find.byKey(const ValueKey('dsh-credential-confirm-ok')));
  await pumpFrames(tester, 10);
  expect(find.byKey(const ValueKey('dsh-credential-confirm-dialog')), findsNothing);
  expect(rig.calls.map((call) => call.method), ['names', 'approve']);
  expect(rig.calls.last.arguments, {'ref': 'WORK_API_KEY', 'name': _ds.name, 'endpoints': _ds.endpoints});
  expect(_row(rig.views, 'model-channel-save')['enabled'], isFalse);
  expect(rig.actions.saves, isEmpty, reason: 'Consent alone is not a native import ticket');
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('native new/edit rows prefill the draft and expose import only for a new local Android form', (
    tester,
  ) async {
    final box = _Box();
    final views = await _pump(tester, box, (ref) => _FakeActions(ref, box), forBackend: 'claude');
    expect(find.byType(NativeModelChannelPage), findsOneWidget);
    expect(views.settings!['title'], zh.modelChannelsAdd);
    expect(views.settings!['subtitle'], isNull);
    expect(_row(views, 'model-channel-name')['value'], 'DeepSeek');
    expect(_row(views, 'model-channel-endpoint-0')['value'], 'https://api.deepseek.com/anthropic');
    expect(_row(views, 'model-channel-endpoint-1')['value'], 'https://api.deepseek.com');
    expect(_row(views, 'model-channel-import')['enabled'], isTrue);
    expect(_row(views, 'model-channel-key')['detail'], contains(zh.agentApiKeyStaysOnHost));
    expect(_row(views, 'model-channel-user-claude')['value'], isTrue);
    expect(_row(views, 'model-channel-user-acp:pi')['value'], isTrue);
    expect(_row(views, 'model-channel-user-claude')['kind'], 'toggle');
    expect(_row(views, 'model-channel-user-claude')['awaitConfirmation'], isTrue);
    expect(_row(views, 'model-channel-save')['enabled'], isTrue);
    expect(views.settingsRows.any((row) => row['id'] == 'model-channel-remove'), isFalse);
    expect(
      views.settingsRows.where((row) => row['kind'] == 'draft').map((row) => row['title']),
      isNot(contains('API Key')),
    );

    await tester.pumpWidget(const SizedBox.shrink());
    final editViews = await _pump(tester, box, (ref) => _FakeActions(ref, box), existing: _ds);
    expect(editViews.settings!['title'], 'DeepSeek');
    expect(editViews.settings!['subtitle'], 'API Key …9f3c');
    expect(_row(editViews, 'model-channel-name')['value'], 'DeepSeek');
    expect(editViews.settingsRows.any((row) => row['id'] == 'model-channel-import'), isFalse);
    expect(_row(editViews, 'model-channel-remove')['enabled'], isTrue);

    await tester.pumpWidget(const SizedBox.shrink());
    const lost = ModelChannel(
      id: 'lost',
      name: 'Lost',
      endpoints: {'anthropic': 'https://lost.example.com'},
      models: const ['m'],
      hasKey: false,
    );
    final lostViews = await _pump(tester, box, (ref) => _FakeActions(ref, box), existing: lost);
    expect(lostViews.settings!['subtitle'], zh.channelKeyLostShort);
    expect(_row(lostViews, 'model-channel-key')['detail'], contains(zh.channelKeyLost));

    await tester.pumpWidget(const SizedBox.shrink());
    final remote = HostConnection(client: DshClient(DshConnection(Uri.parse('http://127.0.0.1:9'))), isLocal: false);
    final remoteViews = await _pump(tester, box, (ref) => _FakeActions(ref, box), connection: remote);
    expect(remoteViews.settingsRows.any((row) => row['id'] == 'model-channel-import'), isFalse);
  });

  testWidgets('validation locates endpoint/key/model errors and key paste is masked with cancel restoration', (
    tester,
  ) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box));
    await views.settingsTap('model-channel-preset-custom');
    await _draft(views, 'model-channel-endpoint-0', 'not a url');
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 10);
    expect(actions.saves, isEmpty);
    expect(_row(views, 'model-channel-endpoint-0')['detail'], zh.agentApiKeyUrlInvalid);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'model-channel-endpoint-0');
    expect(_row(views, 'model-channel-models')['title'], zh.channelModelsMissing);

    await _draft(views, 'model-channel-endpoint-0', 'https://relay.example.com/v1');
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    final keyEditor = tester.widget<TextField>(find.byType(TextField)).controller!;
    expect(keyEditor, isA<MaskedTextController>());
    expect((keyEditor as MaskedTextController).masked, isTrue);
    await tester.enterText(find.byType(TextField), 'sk-cancelled');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 8);
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);

    const clipboard = SystemChannels.platform;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(clipboard, (call) async {
      if (call.method == 'Clipboard.getData') return {'text': '  sk-secret  '};
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(clipboard, null));
    await tester.tap(find.widgetWithText(TextButton, zh.commonPaste));
    await pumpFrames(tester, 8);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, 'sk-secret');
    await _confirmDialog(tester);
    expect(_row(views, 'model-channel-key')['detail'], contains('••••'));
    expect(jsonEncode(views.settings), isNot(contains('sk-secret')));

    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 8);
    expect(actions.saves, isEmpty);
    expect(_row(views, 'model-channel-models')['title'], zh.channelModelsMissing);
    await views.settingsTap('model-channel-models-add');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'manual-model');
    await _confirmDialog(tester);
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 16);
    expect(actions.saves.single['key'], 'sk-secret');
    expect(actions.saves.single['models'], ['manual-model']);
    expect(find.byType(ModelChannelPage), findsNothing);
  });

  testWidgets('Host field errors map back to the native key or endpoint row and leave the form editable', (
    tester,
  ) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box));
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'sk-invalid');
    await _confirmDialog(tester);
    actions.saveError = const DshRemoteException('agent-backends/api-key-invalid', 'invalid key');
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 16);
    expect(actions.saves, hasLength(1));
    expect(_row(views, 'model-channel-key')['detail'], contains(zh.agentApiKeyInvalid));
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'model-channel-key');
    expect(_row(views, 'model-channel-save')['enabled'], isTrue);
    expect(find.byType(ModelChannelPage), findsOneWidget);

    actions.saveError = const DshRemoteException('agent-backends/api-key-url-invalid', 'invalid url');
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 16);
    expect(actions.saves, hasLength(2));
    expect(_row(views, 'model-channel-endpoint-0')['detail'], zh.agentApiKeyUrlInvalid);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'model-channel-endpoint-0');
  });

  testWidgets('save sends the whole draft and applies targets in order before DSH and the restart hint', (
    tester,
  ) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), forBackend: 'claude');
    await views.settingsTap('model-channel-preset-custom');
    await _draft(views, 'model-channel-name', 'Company Relay');
    await _draft(views, 'model-channel-endpoint-0', 'https://relay.example.com/v1');
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'sk-save');
    await _confirmDialog(tester);
    await views.settingsTap('model-channel-models-add');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'm1, m2');
    await _confirmDialog(tester);

    await views.settingsTap('model-channel-advanced');
    await pumpFrames(tester, 8);
    await _draft(views, 'model-channel-advanced-note', 'note');
    await _draft(views, 'model-channel-advanced-slot-opus', 'big');
    await views.settingsTap('model-channel-advanced-auth-x-api-key');
    await views.settingsTap('model-channel-advanced-fallback-0');
    await views.settingsTap('model-channel-advanced-pi-reasoning');
    await pumpFrames(tester, 8);
    await tester.tap(find.text('m1'));
    await _confirmDialog(tester);

    await views.settingsTap('model-channel-advanced-headers-add');
    await pumpFrames(tester, 8);
    await _dialogField(tester, 0, 'x-token');
    await _dialogField(tester, 1, 'header-secret');
    await _confirmDialog(tester);
    await views.settingsTap('model-channel-advanced-extra-env-add');
    await pumpFrames(tester, 8);
    await _dialogField(tester, 0, 'ENV_TOKEN');
    await _dialogField(tester, 1, 'env-secret');
    await _confirmDialog(tester);
    expect(jsonEncode(views.settings), isNot(contains('header-secret')));
    expect(jsonEncode(views.settings), isNot(contains('env-secret')));

    await views.settingsTap('model-channel-user-dsh');
    actions.saveFits = {'claude', 'acp:pi'};
    actions.restart = true;
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 24);
    expect(actions.calls, ['save', 'switch', 'use', 'give']);
    expect(actions.switches, [('claude', 'new')]);
    expect(actions.uses, [('new', 'acp:pi', true)]);
    expect(actions.gives.single.$2, 'sk-save');
    final saved = actions.saves.single;
    expect(saved['name'], 'Company Relay');
    expect(saved['endpoints'], {'anthropic': 'https://relay.example.com/v1'});
    expect(saved['models'], ['m1', 'm2']);
    expect(saved['piReasoningModels'], ['m1']);
    expect(saved['note'], 'note');
    expect(saved['modelSlots'], {'opus': 'big'});
    expect(saved['authHeader'], 'x-api-key');
    expect(saved['headers'], {'x-token': 'header-secret'});
    expect(saved['extraEnv'], {'ENV_TOKEN': 'env-secret'});
    expect(saved['fallbackIds'], ['ds']);
    expect(find.text(zh.channelSavedRestartHint), findsOneWidget);
    expect(find.byType(ModelChannelPage), findsNothing);
  });

  testWidgets('partial target failures are reported and still close the saved form', (tester) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), forBackend: 'claude');
    await views.settingsTap('model-channel-preset-custom');
    await _draft(views, 'model-channel-endpoint-0', 'https://relay.example.com/v1');
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'sk-save');
    await _confirmDialog(tester);
    await views.settingsTap('model-channel-models-add');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'm1');
    await _confirmDialog(tester);
    await views.settingsTap('model-channel-user-dsh');
    actions.saveFits = {'claude', 'acp:pi'};
    actions.switchError = const DshRemoteException('agent-backends/bad-request', 'switch failed');
    actions.useError = const DshRemoteException('agent-backends/bad-request', 'use failed');
    actions.giveError = StateError('give failed');
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 24);
    expect(actions.calls, ['save', 'switch', 'use', 'give']);
    expect(find.text(zh.modelChannelGiveFailed('Claude Code、Pi、DSH')), findsOneWidget);
    expect(find.byType(ModelChannelPage), findsNothing);
  });

  testWidgets('model discovery uses the saved key, then manual and reasoning choices update the draft', (tester) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), existing: _ds);
    await views.settingsTap('model-channel-models-fetch');
    await pumpFrames(tester, 12);
    expect(actions.listed.single['channelId'], 'ds');
    expect(find.byType(ModelPickerSheet), findsOneWidget);
    expect(find.widgetWithText(FilledButton, zh.modelChannelModelsUse(1)), findsOneWidget);
    await tester.tap(find.descendant(of: find.byType(ModelPickerSheet), matching: find.text('deepseek-reasoner')));
    await tester.pump();
    await tester.tap(find.widgetWithText(FilledButton, zh.modelChannelModelsUse(2)));
    await pumpFrames(tester, 12);
    expect(_row(views, 'model-channel-model-0')['title'], 'deepseek-chat');
    expect(_row(views, 'model-channel-model-1')['title'], 'deepseek-reasoner');

    await views.settingsTap('model-channel-models-add');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'manual-x');
    await _confirmDialog(tester);
    expect(_row(views, 'model-channel-model-2')['title'], 'manual-x');
    await views.settingsTap('model-channel-advanced');
    await pumpFrames(tester, 8);
    await views.settingsTap('model-channel-advanced-pi-reasoning');
    await pumpFrames(tester, 8);
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text('manual-x')));
    await _confirmDialog(tester);
    expect(_row(views, 'model-channel-advanced-pi-reasoning')['detail'], zh.channelPiReasoningCount(1, 3));
    await views.settingsTap('model-channel-probe');
    await pumpFrames(tester, 12);
    expect(actions.probes.single['channelId'], 'ds');
    expect(_row(views, 'model-channel-probe')['detail'], contains('128 ms'));
  });

  testWidgets('advanced rows keep names but mask header/env values and preserve slots, transport and fallback limits', (
    tester,
  ) async {
    const rich = ModelChannel(
      id: 'rich',
      name: 'Rich',
      endpoints: {'openai': 'https://rich.example.com/v1'},
      models: ['m1', 'm2'],
      keyTail: '1234',
      fits: {'claude', 'acp:pi'},
      modelSlots: {'opus': 'big', 'future-tier': 'kept'},
      headers: {'x-old': 'old-header-secret'},
      extraEnv: {'OLD_ENV': 'old-env-secret'},
      piReasoningModels: ['m1'],
      fallbackIds: const ['ds', 'relay'],
    );
    final box = _Box(
      channels: [
        rich,
        _ds,
        _custom,
        const ModelChannel(id: 'third', name: 'Third', endpoints: {'openai': 'https://third.example.com/v1'}),
      ],
    );
    final views = await _pump(tester, box, (ref) => _FakeActions(ref, box), existing: rich);
    expect(_row(views, 'model-channel-advanced-slot-opus')['value'], 'big');
    expect(_row(views, 'model-channel-advanced-headers-0')['title'], 'x-old');
    expect(_row(views, 'model-channel-advanced-headers-0')['detail'], '••••');
    expect(_row(views, 'model-channel-advanced-extra-env-0')['detail'], '••••');
    expect(jsonEncode(views.settings), isNot(contains('old-header-secret')));
    expect(jsonEncode(views.settings), isNot(contains('old-env-secret')));
    expect(_row(views, 'model-channel-advanced-fallback-0')['value'], isTrue);
    expect(_row(views, 'model-channel-advanced-fallback-1')['value'], isTrue);
    expect(_row(views, 'model-channel-advanced-fallback-2')['enabled'], isFalse);

    await _draft(views, 'model-channel-advanced-slot-opus', 'bigger');
    await views.settingsTap('model-channel-advanced-transport-direct');
    expect(_row(views, 'model-channel-advanced-transport-direct')['value'], isTrue);
    expect(views.settingsRows.any((row) => row['id'] == 'model-channel-advanced-fallback-0'), isFalse);
    await views.settingsTap('model-channel-advanced-transport-gateway');
    await views.settingsTap('model-channel-advanced-fallback-1', value: false);
    expect(_row(views, 'model-channel-advanced-fallback-1')['value'], isFalse);
  });

  testWidgets(
    'new user switches are staged; existing Pi and DSH switches act immediately and reject duplicates while busy',
    (tester) async {
      final box = _Box();
      late final _FakeActions actions;
      final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), forBackend: 'claude');
      await views.settingsTap('model-channel-user-claude', value: false);
      await views.settingsTap('model-channel-user-acp:pi', value: false);
      expect(actions.calls, isEmpty);
      expect(_row(views, 'model-channel-user-claude')['value'], isFalse);

      await tester.pumpWidget(const SizedBox.shrink());
      final editBox = _Box();
      late final _FakeActions editActions;
      final editViews = await _pump(
        tester,
        editBox,
        (ref) => editActions = _FakeActions(ref, editBox),
        existing: _custom,
      );
      await editViews.settingsTap('model-channel-user-dsh');
      await pumpFrames(tester, 8);
      expect(editActions.gives, isEmpty);
      expect(_row(editViews, 'model-channel-key')['detail'], contains(zh.modelChannelDshNeedsKey));
      await editViews.settingsTap('model-channel-key');
      await pumpFrames(tester, 8);
      await tester.enterText(find.byType(TextField), 'sk-dsh');
      await _confirmDialog(tester);
      editActions.giveGate = Completer<void>();
      final giving = editViews.settingsTap('model-channel-user-dsh');
      await pumpFrames(tester, 6);
      expect(editActions.gives, hasLength(1));
      expect(_row(editViews, 'model-channel-user-dsh')['enabled'], isFalse);
      await editViews.settingsTap('model-channel-user-dsh');
      expect(editActions.gives, hasLength(1));
      editActions.giveGate!.complete();
      await giving;
      await pumpFrames(tester, 16);
      expect(_row(editViews, 'model-channel-user-dsh')['value'], isTrue);
      await editViews.settingsTap('model-channel-user-dsh', value: false);
      await pumpFrames(tester, 16);
      expect(editActions.takes, ['relay']);
      expect(_row(editViews, 'model-channel-user-dsh')['value'], isFalse);
      await editViews.settingsTap('model-channel-user-acp:pi', value: false);
      await pumpFrames(tester, 16);
      expect(editActions.uses, [('relay', 'acp:pi', false)]);
    },
  );

  testWidgets('single-agent switch keeps the existing risk dialog and cancel leaves the route unchanged', (
    tester,
  ) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(
      tester,
      box,
      (ref) => actions = _FakeActions(ref, box),
      existing: _custom,
      live: const [
        AgentLiveSession(key: 'claude/c1', backendId: 'claude', sessionId: 'c1', cwd: '/work', status: 'idle'),
      ],
    );
    final switching = views.settingsTap('model-channel-user-claude');
    await pumpFrames(tester, 12);
    expect(find.text(zh.channelRestartTitle), findsOneWidget);
    // Dismissing the risk dialog cancels the switch. 「稍后」 is not cancel:
    // it keeps live sessions running but still switches new chats below.
    Navigator.of(tester.element(find.byType(AlertDialog))).pop();
    await pumpFrames(tester, 12);
    await switching;
    expect(actions.switches, isEmpty);
    expect(box.state.usedBy('claude')?.id, _ds.id);
    expect(_row(views, 'model-channel-user-claude')['value'], isFalse);
    final secondSwitch = views.settingsTap('model-channel-user-claude');
    await pumpFrames(tester, 12);
    await tester.tap(find.widgetWithText(TextButton, zh.channelRestartLater));
    await pumpFrames(tester, 16);
    await secondSwitch;
    expect(actions.switches, [('claude', 'relay')]);
    expect(box.state.channels.singleWhere((entry) => entry.id == _ds.id).uses, isNot(contains('claude')));
    expect(box.state.channels.singleWhere((entry) => entry.id == _custom.id).uses, containsAll(['claude', 'acp:pi']));
    expect(_row(views, 'model-channel-user-claude')['value'], isTrue);
  });

  testWidgets('delete asks first, cancel keeps the form and confirm removes then pops only that route', (tester) async {
    final box = _Box();
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), existing: _ds);
    await views.settingsTap('model-channel-remove');
    await pumpFrames(tester, 10);
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 10);
    expect(actions.removes, isEmpty);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    actions.removeGate = Completer<void>();
    await views.settingsTap('model-channel-remove');
    await pumpFrames(tester, 10);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await pumpFrames(tester, 6);
    expect(actions.removes, ['ds']);
    await views.settingsTap('model-channel-remove');
    expect(actions.removes, ['ds']);
    actions.removeGate!.complete();
    await pumpFrames(tester, 16);
    expect(actions.removes, ['ds']);
    expect(find.byType(ModelChannelPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });

  testWidgets('DiscardGuard and focusPiModel keep native back and advanced targeting semantics', (tester) async {
    final box = _Box();
    final views = await _pump(tester, box, (ref) => _FakeActions(ref, box), existing: _custom, focusPiModel: 'gpt-x');
    expect(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow,
      'model-channel-advanced-pi-reasoning',
    );
    expect(_row(views, 'model-channel-advanced')['enabled'], isTrue);
    await _draft(views, 'model-channel-name', 'Changed');
    await views.settingsBack();
    await pumpFrames(tester, 10);
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.botsKeepEditing));
    await pumpFrames(tester, 10);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    await views.settingsBack();
    await pumpFrames(tester, 10);
    await tester.tap(find.widgetWithText(FilledButton, zh.botsDiscard));
    await pumpFrames(tester, 12);
    expect(find.byType(ModelChannelPage), findsNothing);
  });

  testWidgets('host round trips, connection replacement and snapshot replacement retire captured row closures', (
    tester,
  ) async {
    final box = _Box();
    final host = _Host(HostRef.local);
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), host: host);
    final oldName = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['model-channel-name']!;
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 8);
    host.switchTo(HostRef.local);
    await pumpFrames(tester, 8);
    await oldName('must-not-land');
    await pumpFrames(tester, 8);
    expect(views.settingsRows.any((row) => row['id'] == 'model-channel-name'), isFalse);
    expect(_row(views, 'model-channel-unavailable')['title'], zh.commonEngineUnreachable);

    await tester.pumpWidget(const SizedBox.shrink());
    final connectionState = StateProvider<AsyncValue<HostConnection?>>((ref) => AsyncData(fakeConnection));
    final connectionViews = await _pump(
      tester,
      box,
      (ref) => _FakeActions(ref, box),
      connectionOverride: activeConnectionProvider.overrideWith((ref) => ref.watch(connectionState)),
    );
    final oldConnectionName = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['model-channel-name']!;
    final container = ProviderScope.containerOf(tester.element(find.byType(ModelChannelPage)));
    container.read(connectionState.notifier).state = AsyncData(
      HostConnection(client: DshClient(DshConnection(Uri.parse('http://127.0.0.1:10'))), isLocal: true),
    );
    await pumpFrames(tester, 8);
    await oldConnectionName('wrong-connection');
    expect(connectionViews.settingsRows.any((row) => row['id'] == 'model-channel-name'), isFalse);
    expect(_row(connectionViews, 'model-channel-unavailable')['title'], zh.commonEngineUnreachable);

    await tester.pumpWidget(const SizedBox.shrink());
    final snapBox = _Box();
    final snapViews = await _pump(tester, snapBox, (ref) => _FakeActions(ref, snapBox));
    final oldSnapshotName = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['model-channel-name']!;
    snapBox.state = _state();
    ProviderScope.containerOf(tester.element(find.byType(ModelChannelPage))).invalidate(modelChannelsProvider);
    await pumpFrames(tester, 10);
    await oldSnapshotName('wrong-snapshot');
    expect(_row(snapViews, 'model-channel-name')['value'], 'DeepSeek');
    await snapViews.settingsTap('model-channel-name', value: 'right-snapshot');
    await pumpFrames(tester, 8);
    expect(_row(snapViews, 'model-channel-name')['value'], 'right-snapshot');
    expect(actions.saves, isEmpty);
  });

  testWidgets('late save and toggle results cannot pop or overwrite a replacement host/snapshot', (tester) async {
    final box = _Box();
    final host = _Host(HostRef.local);
    late final _FakeActions actions;
    final views = await _pump(tester, box, (ref) => actions = _FakeActions(ref, box), host: host, forBackend: 'claude');
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    await tester.enterText(find.byType(TextField), 'sk-late');
    await _confirmDialog(tester);
    actions.saveGate = Completer<void>();
    await views.settingsTap('model-channel-save');
    await pumpFrames(tester, 6);
    expect(actions.saves, hasLength(1));
    await views.settingsTap('model-channel-save');
    expect(actions.saves, hasLength(1));
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 8);
    actions.saveGate!.complete();
    await pumpFrames(tester, 16);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    expect(actions.calls, ['save']);

    await tester.pumpWidget(const SizedBox.shrink());
    final toggleBox = _Box();
    late final _FakeActions toggleActions;
    final toggleViews = await _pump(
      tester,
      toggleBox,
      (ref) => toggleActions = _FakeActions(ref, toggleBox),
      existing: _custom,
    );
    toggleActions.useGate = Completer<void>();
    toggleActions.applyUse = false;
    final toggling = toggleViews.settingsTap('model-channel-user-acp:pi', value: false);
    await pumpFrames(tester, 6);
    toggleBox.state = _state(channels: [_ds, _custom]);
    ProviderScope.containerOf(tester.element(find.byType(ModelChannelPage))).invalidate(modelChannelsProvider);
    await pumpFrames(tester, 10);
    toggleActions.useGate!.complete();
    await toggling;
    await pumpFrames(tester, 16);
    expect(_row(toggleViews, 'model-channel-user-acp:pi')['value'], isTrue);
    expect(find.byType(ModelChannelPage), findsOneWidget);
  });

  testWidgets('a host round trip retires an open key overlay and its late clipboard result', (tester) async {
    final box = _Box();
    final host = _Host(HostRef.local);
    final views = await _pump(tester, box, (ref) => _FakeActions(ref, box), host: host);
    final clipboard = Completer<Map<String, dynamic>?>();
    const platform = SystemChannels.platform;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(platform, (call) async {
      if (call.method == 'Clipboard.getData') return clipboard.future;
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(platform, null));
    await views.settingsTap('model-channel-key');
    await pumpFrames(tester, 8);
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonPaste));
    await pumpFrames(tester, 4);
    host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 8);
    host.switchTo(HostRef.local);
    await pumpFrames(tester, 8);
    expect(find.byType(AlertDialog), findsNothing);
    clipboard.complete({'text': 'sk-too-late'});
    await pumpFrames(tester, 12);
    expect(tester.takeException(), isNull);
    expect(_row(views, 'model-channel-unavailable')['title'], zh.commonEngineUnreachable);
    expect(jsonEncode(views.settings), isNot(contains('sk-too-late')));
  });

  testWidgets('DSH credential import can cancel, then confirm and save only the approved ticket', (tester) async {
    final rig = await _openImport(tester);
    await rig.views.settingsTap('model-channel-save');
    await pumpFrames(tester, 10);
    await tester.tap(find.byKey(const ValueKey('dsh-credential-confirm-cancel')));
    await pumpFrames(tester, 10);
    expect(find.byKey(const ValueKey('dsh-credential-confirm-dialog')), findsNothing);
    expect(rig.actions.saves, isEmpty);
    expect(rig.calls.map((call) => call.method), ['names']);
    expect(_row(rig.views, 'model-channel-save')['enabled'], isTrue);

    await _requestApproval(tester, rig);
    rig.approval.complete(_importTicket);
    await pumpFrames(tester, 20);
    expect(rig.actions.saves.single['dshImport'], _importTicket);
    expect(rig.actions.saves.single['key'], isNull);
    expect(rig.actions.saves.single['endpoints'], _ds.endpoints);
    expect(rig.actions.switches, [('claude', 'new')]);
    expect(rig.calls.map((call) => call.method), ['names', 'approve']);
    expect(find.byType(ModelChannelPage), findsNothing);
  });

  testWidgets('DSH credential import rejects approval after the host changes', (tester) async {
    final rig = await _openImport(tester);
    await _requestApproval(tester, rig);
    rig.host.switchTo(const HostRef.ssh('other'));
    await pumpFrames(tester, 6);
    rig.approval.complete(_importTicket);
    await pumpFrames(tester, 20);
    expect(rig.actions.calls, isEmpty);
    expect(find.byType(ModelChannelPage), findsOneWidget);
    expect(_row(rig.views, 'model-channel-unavailable')['title'], zh.commonEngineUnreachable);
  });

  testWidgets('DSH credential import rejects malformed tickets without saving or switching', (tester) async {
    final rig = await _openImport(tester);
    await _requestApproval(tester, rig);
    rig.approval.complete('invalid-ticket');
    await pumpFrames(tester, 10);
    expect(rig.actions.calls, isEmpty);
    expect(_row(rig.views, 'model-channel-error')['title'], zh.dshCredentialFailed);
    expect(_row(rig.views, 'model-channel-save')['enabled'], isTrue);
  });

  testWidgets('native render failure retries in place and cancel keeps the original back semantics', (tester) async {
    final box = _Box();
    final views = await _pump(tester, box, (ref) => _FakeActions(ref, box), failSettings: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await pumpFrames(tester, 12);
    expect(views.settings, isNotNull);
    expect(_row(views, 'model-channel-save')['enabled'], isTrue);
    views.failSettings = true;
    await views.settingsTap('model-channel-advanced');
    await pumpFrames(tester, 8);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await pumpFrames(tester, 12);
    expect(find.byType(ModelChannelPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });

  testWidgets('non-Android keeps the complete Flutter form and its original keys', (tester) async {
    final box = _Box();
    final views = await _pump(tester, box, (ref) => _FakeActions(ref, box), os: 'ios');
    expect(views.settings, isNull);
    expect(find.byType(NativeModelChannelPage), findsNothing);
    expect(find.byKey(const ValueKey('channel-name')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-url-anthropic')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-key')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-save')), findsOneWidget);
  });
}
