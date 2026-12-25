// Android plugin configuration uses the shared native settings viewport while
// Dart retains the original controller, lazy reads, drafts, save lifecycle,
// discard guard, field sheets and stale-callback ownership.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/plugin_config/plugin_config_state.dart';
import 'package:dsh_app/state/plugins_state.dart' show localSafeModeProvider;
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/engine_settings/schema_form.dart' show SchemaFieldView, SchemaFieldTile;
import 'package:dsh_app/ui/plugins/config/native_plugin_config_page.dart';
import 'package:dsh_app/ui/plugins/config/plugin_config_page.dart';
import 'package:dsh_app/ui/plugins/seats/seat_links.dart' show seatWebOpenerProvider;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/web/web_target.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show FakeSettings, goldenApp;
import '../support/native_page_views.dart';
import 'plugin_config_memory.dart';
import 'support.dart';

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;
  @override
  HostRef build() => host;
  void switchTo(HostRef next) => state = next;
}

final _apiState = StateProvider<MemoryPluginConfigApi?>((ref) => null);
final _connectionState = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _Read {
  _Read(this.snapshot);
  final Future<PluginConfigForm?> snapshot;
  final result = Completer<PluginConfigForm?>();
  Future<void> succeed() async => result.complete(await snapshot);
  void fail() => result.completeError(const PluginConfigFailure(PluginConfigFailureKind.rejected, 'form read failed'));
}

class _LazyApi extends MemoryPluginConfigApi {
  _LazyApi() : super([translatorEntry()], lazy: true);
  final reads = <_Read>[];
  @override
  Future<PluginConfigForm?> read(String ns) {
    final read = _Read(super.read(ns));
    reads.add(read);
    return read.result.future;
  }
}

typedef _Pumped = ({
  NativePageViews views,
  _Host host,
  StateController<MemoryPluginConfigApi?> api,
  StateController<AsyncValue<HostConnection?>> connection,
  DshClient client,
});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester,
  MemoryPluginConfigApi api, {
  String ns = 'weather',
  String? title,
  String os = 'android',
  bool local = false,
  bool pushed = false,
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  const remoteHostId = 'plugin-config-host';
  final host = _Host(local ? HostRef.local : HostRef.ssh(remoteHostId));
  final carrier = engine.FakeSettingsHost()..bundles = configBundles();
  final client = DshClient.withCarrier(carrier);
  addTearDown(client.close);
  final connection = HostConnection(
    client: client,
    label: local ? '本机' : '电脑 · SSH',
    isLocal: local,
    kind: local ? HostKind.local : HostKind.ssh,
    hostId: local ? null : remoteHostId,
  );
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final page = PluginConfigPage(ns: ns, title: title);
  final home = pushed
      ? Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page)),
                child: const Text('open-page'),
              ),
            ),
          ),
        )
      : page;
  await tester.pumpWidget(
    goldenApp(
      home: home,
      brightness: Brightness.light,
      overrides: [
        localSafeModeProvider.overrideWithValue(false),
        settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
        readListIdentityProvider.overrideWithValue(null),
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionState)),
        pluginConfigApiProvider.overrideWith((ref) => ref.watch(_apiState)),
        _apiState.overrideWith((ref) => api),
        _connectionState.overrideWith((ref) => AsyncData(connection)),
        ...extra,
      ],
    ),
  );
  if (pushed) {
    await tester.tap(find.text('open-page'));
    await _settle(tester);
  }
  await engine.flush(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  return (
    views: views,
    host: host,
    api: container.read(_apiState.notifier),
    connection: container.read(_connectionState.notifier),
    client: client,
  );
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(PluginConfigPage)), listen: false);

Map<String, Object?> _row(NativePageViews views, String title) =>
    views.settingsRows.singleWhere((row) => row['title'] == title);

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _edit(WidgetTester tester, NativePageViews views, String title, {bool openEditor = true}) async {
  final row = _row(views, title);
  await _tap(tester, views, row['id']! as String);
  expect(find.byType(SchemaFieldView), findsOneWidget);
  if (openEditor) {
    await tester.tap(find.text(title));
    await _settle(tester);
  }
}

Future<void> _closeSheet(WidgetTester tester) async {
  Navigator.of(tester.element(find.byType(SchemaFieldView))).pop();
  await _settle(tester);
}

void main() {
  setUp(() => AppLocale.use(AppLocale.zhCN));
  tearDown(() => AppLocale.use(AppLocale.zhCN));

  testWidgets('Android renders title, remote host, summaries and masked secrets without Flutter fallback', (
    tester,
  ) async {
    final api = sampleConfigApi();
    api.entries['weather']!.secrets['apiKey'] = 'k-123';
    final result = await _pump(tester, api);
    expect(find.byType(NativePluginConfigPage), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byType(SchemaFieldTile), findsNothing);
    expect(result.views.settings!['title'], '天气');
    expect(result.views.settings!['subtitle'], '电脑 · SSH');
    final key = _row(result.views, 'API Key');
    expect(key['kind'], 'action');
    expect(key['detail'], contains('已设置'));
    expect(result.views.settings.toString(), isNot(contains('k-123')));
    expect(result.views.settingsRows.map((row) => row['id']), everyElement(startsWith('plugin-config-')));
    expect(result.views.settings.toString(), isNot(contains('speech-to-text-sensevoice')));
  });

  testWidgets('non-Android keeps the complete Flutter page and field tiles', (tester) async {
    final result = await _pump(tester, sampleConfigApi(), os: 'ohos');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(SchemaFieldTile), findsWidgets);
    expect(find.text('城市'), findsOneWidget);
    expect(result.views.settings, isNull);
  });

  testWidgets('lazy load waits for its own form and a current failure can retry', (tester) async {
    final api = _LazyApi();
    final result = await _pump(tester, api, ns: 'translator');
    expect(api.reads, hasLength(1));
    expect(result.views.settingsRow('plugin-config-loading')['kind'], 'info');
    api.reads.single.fail();
    await _settle(tester);
    expect(result.views.settingsRow('plugin-config-error')['detail'], 'form read failed');
    await _tap(tester, result.views, 'plugin-config-retry');
    expect(api.reads, hasLength(2));
    await api.reads.last.succeed();
    await _settle(tester);
    expect(_row(result.views, '翻译服务')['kind'], 'action');
  });

  testWidgets('search auto-expands advanced matches, clears, and reports no match', (tester) async {
    final api = sampleConfigApi();
    final result = await _pump(tester, api, ns: 'speech-to-text-sensevoice');
    expect(_row(result.views, '高级')['kind'], 'action');
    expect(result.views.settingsRows.any((row) => row['title'] == '识别超时'), isFalse);
    await _tap(tester, result.views, 'filter-query', 'timeout');
    expect(_row(result.views, '识别超时')['kind'], 'action');
    final timeoutId = _row(result.views, '识别超时')['id'];
    expect(result.views.settingsRows.any((row) => row['title'] == '自动加标点'), isFalse);
    expect(result.views.settingsRows.any((row) => row['title'] == '高级'), isFalse);
    await _tap(tester, result.views, 'filter-query', 'zzz');
    expect(result.views.settingsRow('plugin-config-no-match')['title'], '没有匹配的设置');
    await _tap(tester, result.views, 'filter-query', '');
    expect(result.views.settingsRows.any((row) => row['id'] == timeoutId), isFalse);
    await _tap(tester, result.views, 'plugin-config-section-advanced-toggle');
    expect(_row(result.views, '识别超时')['kind'], 'action');
    expect(_row(result.views, '识别超时')['id'], timeoutId);
  });

  testWidgets('a field summary opens the original editor and writes through the same controller', (tester) async {
    final api = sampleConfigApi();
    final result = await _pump(tester, api);
    await _edit(tester, result.views, '城市');
    await tester.enterText(find.byType(TextField), '上海');
    await tester.tap(find.widgetWithText(FilledButton, '完成'));
    await _settle(tester);
    await _closeSheet(tester);
    expect(api.entries['weather']!.user['city'], isNull);
    expect(_row(result.views, '城市')['detail'], contains('未保存'));
    expect(_row(result.views, '城市')['detail'], contains('上海'));
    await _tap(tester, result.views, 'plugin-config-save');
    expect(api.entries['weather']!.user['city'], '上海');
    expect(_row(result.views, '城市')['detail'], contains('上海'));
  });

  testWidgets('a field sheet opened on an old settings snapshot cannot write after a refresh', (tester) async {
    final api = sampleConfigApi();
    final result = await _pump(tester, api);
    await _edit(tester, result.views, '城市');
    await tester.enterText(find.byType(TextField), '北京');
    api.externalSet('weather', ['units'], 'imperial');
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, '完成'));
    await _settle(tester);
    expect(api.entries['weather']!.user['city'], isNull);
    expect(api.entries['weather']!.user['units'], 'imperial');
    expect(_container(tester).read(pluginConfigProvider).value!.hasDraft('weather'), isFalse);
    expect(find.text('没能保存'), findsOneWidget);
    expect(find.byType(SchemaFieldView), findsOneWidget);
  });

  testWidgets('save, busy rejection, applied status and discard use the original lifecycle', (tester) async {
    final api = sampleConfigApi()..gate = Completer<void>();
    final result = await _pump(tester, api, ns: 'speech-to-text-sensevoice');
    await _edit(tester, result.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    expect(result.views.settingsRow('plugin-config-status')['title'], '1 项更改 · 保存后重新载入插件');
    final oldSave = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['plugin-config-save']!;
    await _tap(tester, result.views, 'plugin-config-save');
    await oldSave(true);
    await oldSave(true);
    expect(api.calls.where((call) => call.$1 == 'apply'), hasLength(1));
    expect(result.views.settingsRow('plugin-config-save')['enabled'], isFalse);
    expect(result.views.settingsRow('plugin-config-status')['title'], '正在保存…');
    final gate = api.gate!;
    api.gate = Completer<void>();
    gate.complete();
    await _settle(tester);
    expect(result.views.settingsRow('plugin-config-status')['title'], '正在重新载入…');
    api.gate!.complete();
    await _settle(tester);
    expect(result.views.settingsRow('plugin-config-status')['title'], '已生效');
    expect(api.entries['speech-to-text-sensevoice']!.user['punctuation'], isFalse);
    await tester.pump(PluginConfigController.doneFor);
    await _settle(tester);
    expect(result.views.settingsRows.any((row) => row['id'] == 'plugin-config-status'), isFalse);
  });

  testWidgets('failed reload offers retry, and an undo failure offers rollback', (tester) async {
    final api = sampleConfigApi()..failNextReload = 'model missing';
    final result = await _pump(tester, api, ns: 'speech-to-text-sensevoice');
    await _edit(tester, result.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    await _tap(tester, result.views, 'plugin-config-save');
    expect(result.views.settingsRow('plugin-config-save')['title'], '重试');
    expect(result.views.settingsRow('plugin-config-status')['title'], '没能生效 · 已恢复原设置');
    // settingsTap already advances 1.2 s; the shared helper's extra frames
    // would run past the controller's 1.6 s success indicator.
    await result.views.settingsTap('plugin-config-save');
    expect(result.views.settingsRow('plugin-config-status')['title'], '已生效');
    expect(api.entries['speech-to-text-sensevoice']!.user['punctuation'], isFalse);
    expect(api.calls.where((call) => call.$1 == 'apply'), hasLength(2));
    await tester.pump(PluginConfigController.doneFor);
    await _settle(tester);
    expect(result.views.settingsRows.any((row) => row['id'] == 'plugin-config-status'), isFalse);

    await tester.pumpWidget(const SizedBox.shrink());
    final broken = sampleConfigApi()
      ..failNextReload = 'crashed'
      ..undoFails = true;
    final second = await _pump(tester, broken, ns: 'speech-to-text-sensevoice');
    await _edit(tester, second.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    await _tap(tester, second.views, 'plugin-config-save');
    expect(second.views.settingsRow('plugin-config-discard')['title'], '恢复原设置');
    await _tap(tester, second.views, 'plugin-config-discard');
    expect(broken.entries['speech-to-text-sensevoice']!.user, isEmpty);
    expect(broken.entries['speech-to-text-sensevoice']!.failed, isFalse);
  });

  testWidgets('reset all asks first and writes through the original controller', (tester) async {
    final api = sampleConfigApi();
    api.entries['translator']!.user = {'provider': 'google'};
    final result = await _pump(tester, api, ns: 'translator');
    await _tap(tester, result.views, 'plugin-config-reset');
    expect(find.text('全部恢复默认？'), findsOneWidget);
    await tester.tap(find.text('恢复'));
    await _settle(tester);
    expect(api.entries['translator']!.user, isEmpty);
  });

  testWidgets('web edit asks before dropping held edits and keeps them when cancelled', (tester) async {
    final api = sampleConfigApi();
    final opened = <DshWebTarget>[];
    final result = await _pump(
      tester,
      api,
      ns: 'speech-to-text-sensevoice',
      extra: [seatWebOpenerProvider.overrideWithValue((context, ref, target) => opened.add(target))],
    );
    await _edit(tester, result.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    await _tap(tester, result.views, 'plugin-config-web');
    expect(find.text('放弃修改？'), findsOneWidget);
    await tester.tap(find.text('继续编辑'));
    await _settle(tester);
    expect(opened, isEmpty);
    expect(_container(tester).read(pluginConfigProvider).value!.hasDraft('speech-to-text-sensevoice'), isTrue);
    await _tap(tester, result.views, 'plugin-config-web');
    await tester.tap(find.text('放弃').last);
    await _settle(tester);
    expect(opened, hasLength(1));
    expect(_container(tester).read(pluginConfigProvider).value!.hasDraft('speech-to-text-sensevoice'), isFalse);
    // The web page resolves the owning bundle's card, not its child row.
    expect(opened.single.pluginItem, ['语音输入', 'Voice input', '@deepseek-ai/dsh-experimental-voice-input-bundle']);
  });

  testWidgets('read-only and failed forms remain inspectable with exact notes and errors', (tester) async {
    final api = sampleConfigApi()..writable = false;
    final result = await _pump(tester, api);
    expect(result.views.settingsRow('plugin-config-readonly')['title'], '引擎设置是只读的，这里只能查看');
    expect(_row(result.views, '城市')['enabled'], isFalse);
    await tester.pumpWidget(const SizedBox.shrink());
    final failed = sampleConfigApi();
    failed.entries['weather']!.failed = true;
    failed.entries['weather']!.error = 'bad city';
    final second = await _pump(tester, failed);
    expect(second.views.settingsRow('plugin-config-failed')['detail'], 'bad city');
    expect(_row(second.views, '城市')['enabled'], isTrue);
  });

  testWidgets('forms with no visible fields show the original empty message', (tester) async {
    final empty = MemoryPluginConfigApi([
      MemoryPluginEntry(
        ns: 'weather',
        schema: fields({
          'internal': {
            'type': 'string',
            'meta': {'hidden': true},
          },
        }),
      ),
    ]);
    final result = await _pump(tester, empty);
    expect(result.views.settingsRow('plugin-config-empty')['title'], '没有可设置的项');
    expect(result.views.settingsRows.where((row) => (row['id'] as String).startsWith('plugin-config-field-')), isEmpty);
  });

  testWidgets('an open-ended object keeps its schema web editor row', (tester) async {
    final api = MemoryPluginConfigApi([MemoryPluginEntry(ns: 'weather', schema: fields({}))]);
    final opened = <DshWebTarget>[];
    final result = await _pump(
      tester,
      api,
      extra: [seatWebOpenerProvider.overrideWithValue((context, ref, target) => opened.add(target))],
    );
    expect(result.views.settingsRow('plugin-config-field-0')['kind'], 'action');
    await _tap(tester, result.views, 'plugin-config-field-0');
    expect(opened.single.pluginItem, ['天气', 'Weather', '@acme/dsh-weather']);
  });

  testWidgets('DiscardGuard asks before leaving and dispose drops idle held edits', (tester) async {
    final api = sampleConfigApi();
    final result = await _pump(tester, api, ns: 'speech-to-text-sensevoice', pushed: true);
    final container = _container(tester);
    await _edit(tester, result.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.text('放弃修改？'), findsOneWidget);
    await tester.tap(find.text('放弃').last);
    await _settle(tester);
    expect(find.byType(PluginConfigPage), findsNothing);
    expect(container.read(pluginConfigProvider).value!.hasDraft('speech-to-text-sensevoice'), isFalse);
  });

  testWidgets('host A-B-A and an obsolete native channel cannot run an old row action', (tester) async {
    final api = sampleConfigApi();
    final result = await _pump(tester, api, ns: 'speech-to-text-sensevoice');
    await _edit(tester, result.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    final oldSave = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['plugin-config-save']!;
    final oldChannel = result.views.settingsChannel!;
    final oldEpoch = result.views.settings!['viewEpoch'] as int;
    final originalHost = result.host.host;
    result.host.switchTo(const HostRef.ssh('b'));
    await _settle(tester);
    result.host.switchTo(originalHost);
    await _settle(tester);
    await oldSave(true);
    expect(api.calls.where((call) => call.$1 == 'apply'), isEmpty);
    await result.views.settingsTap('plugin-config-save', channel: oldChannel, epoch: oldEpoch);
    expect(api.calls.where((call) => call.$1 == 'apply'), isEmpty);
  });

  testWidgets('a save completing after a connection change cannot pop or mutate the new page', (tester) async {
    final api = sampleConfigApi()..gate = Completer<void>();
    final result = await _pump(tester, api, ns: 'speech-to-text-sensevoice');
    await _edit(tester, result.views, '自动加标点', openEditor: false);
    await tester.tap(find.text('自动加标点'));
    await _settle(tester);
    await _closeSheet(tester);
    await _tap(tester, result.views, 'plugin-config-save');
    final replacement = sampleConfigApi();
    result.connection.state = const AsyncData(null);
    result.api.state = replacement;
    await _settle(tester);
    api.gate!.complete();
    await _settle(tester);
    expect(find.byType(NativePluginConfigPage), findsOneWidget);
    expect(replacement.entries['speech-to-text-sensevoice']!.user['punctuation'], isNull);
    expect(tester.takeException(), isNull);
  });

  testWidgets('native render failure stays in place with retry and cancel, never Flutter fallback', (tester) async {
    final result = await _pump(tester, sampleConfigApi(), failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(SchemaFieldTile), findsNothing);
    result.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(result.views.settings!['title'], '天气');
    expect(find.byType(SchemaFieldTile), findsNothing);
  });

  testWidgets('native render failure can cancel back to the previous route', (tester) async {
    await _pump(tester, sampleConfigApi(), failNative: true, pushed: true);
    await tester.tap(find.text('取消'));
    await _settle(tester);
    expect(find.byType(PluginConfigPage), findsNothing);
    expect(find.text('open-page'), findsOneWidget);
  });
}
