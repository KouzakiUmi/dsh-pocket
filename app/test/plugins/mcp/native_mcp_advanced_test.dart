// Android native MCP advanced-options regression. Dart keeps the row read,
// every field and validator, ordered ops/revision write, discard guard and all
// stale-callback fences. The native model contains only stable row ids and
// display values, never the server id, entry id or revision.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/plugin_config/plugin_config_api.dart';
import 'package:dsh_app/ui/plugins/mcp/mcp_server_advanced_page.dart';
import 'package:dsh_app/ui/plugins/mcp/native_mcp_server_advanced_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../chat/support/harness.dart';
import '../../support/native_page_views.dart';

CustomMcpServer _server() => const CustomMcpServer(
  id: 'mcp-server-docs',
  name: 'docs',
  inherited: false,
  state: 'on',
  raw: {'transport': 'streamable-http', 'url': 'https://mcp.example.com/v1'},
);

PluginConfigEntryDetail _detail(
  String id,
  String revision,
  Map<String, Object?> value, {
  Map<String, Object?>? base,
  bool writable = true,
}) => PluginConfigEntryDetail(
  entryId: id,
  revision: revision,
  schema: SchemaNode.fromJson({'type': 'object'}),
  value: value,
  base: base,
  writable: writable,
);

class _RowApi {
  _RowApi(this.detail);

  PluginConfigEntryDetail detail;
  final reads = <String>[];
  final writes = <({String id, String revision, List<SettingsOp> ops})>[];
  Object? readError;
  Object? writeError;
  Completer<void>? readGate;
  Completer<void>? writeGate;

  McpServerRowApi get api => (read: read, write: write);

  Future<PluginConfigEntryDetail> read(String id) async {
    reads.add(id);
    await readGate?.future;
    if (readError case final error?) throw error;
    return detail;
  }

  Future<PluginConfigEntryDetail> write(String id, String revision, List<SettingsOp> ops) async {
    writes.add((id: id, revision: revision, ops: ops));
    await writeGate?.future;
    if (writeError case final error?) throw error;
    return detail;
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Opener extends StatefulWidget {
  const _Opener(this.server);
  final CustomMcpServer server;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;
  Object? result;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          returned = false;
          result = await Navigator.of(context)
              .push<bool>(MaterialPageRoute<bool>(builder: (_) => McpServerAdvancedPage(server: widget.server)));
          if (!mounted) return;
          setState(() => returned = true);
        },
        child: const Text('open'),
      ),
    ),
  );
}

final _connectionState = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
final _rowApiState = StateProvider<McpServerRowApi?>((ref) => null);

typedef _Pumped = ({NativePageViews views, _Host host, ProviderContainer container});

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  McpServerRowApi? rowApi,
  String os = 'android',
  _Host? host,
  bool failNative = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  final views = NativePageViews(tester)..failSettings = failNative;
  final activeHost = host ?? _Host(HostRef.local);
  await tester.pumpWidget(
    testApp(
      _Opener(_server()),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => activeHost),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionState)),
        _connectionState.overrideWith((ref) => AsyncData(fakeConnection)),
        _rowApiState.overrideWith((ref) => rowApi),
        mcpServerRowApiProvider.overrideWith((ref) => ref.watch(_rowApiState)),
      ],
    ),
  );
  await _settle(tester);
  await tester.tap(find.text('open'));
  await _settle(tester);
  return (
    views: views,
    host: activeHost,
    container: ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false),
  );
}

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _editNumber(WidgetTester tester, NativePageViews views, String id, String value) async {
  await _tap(tester, views, id);
  expect(find.byType(AlertDialog), findsOneWidget);
  await tester.enterText(find.descendant(of: find.byType(AlertDialog), matching: find.byType(TextField)), value);
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).commonSave));
  await _settle(tester);
}

void main() {
  setUpAll(loadTestFonts);
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('Android renders the title, server subtitle, every section and stable non-secret row ids', (
    tester,
  ) async {
    final api = _RowApi(
      _detail('entry-advanced', 'revision-7', const {
        'toolLoading': 'eager',
        'toolCallTimeoutMs': 60000,
        'startupTimeoutMs': 30000,
        'closeTimeoutMs': 5000,
        'reconnect': {'enabled': true, 'maxAttempts': 4, 'initialDelayMs': 500, 'maxDelayMs': 30000},
        'oauth': {'requestTimeoutMs': 10000, 'authorizationTimeoutMs': 600000},
      }),
    );
    final result = await _pump(tester, rowApi: api.api);
    expect(find.byType(NativeMcpServerAdvancedPage), findsOneWidget);
    expect(result.views.settings!['title'], zh.mcpAdvanced);
    expect(result.views.settings!['subtitle'], 'docs');
    expect(
      result.views.settingsGroups.map((group) => group['title']),
      containsAll([zh.mcpToolLoading, zh.mcpTimeouts, zh.mcpReconnect, 'OAuth']),
    );
    expect(result.views.settingsRow('mcp-advanced-tool-loading-eager')['value'], isTrue);
    expect(result.views.settingsRow('mcp-advanced-tool-call')['detail'], '60');
    expect(result.views.settingsRow('mcp-advanced-startup')['detail'], '30');
    expect(result.views.settingsRow('mcp-advanced-close')['detail'], '5');
    expect(result.views.settingsRow('mcp-advanced-attempts')['detail'], '4');
    expect(result.views.settingsRow('mcp-advanced-initial-delay')['detail'], '0.5');
    expect(result.views.settingsRow('mcp-advanced-max-delay')['detail'], '30');
    expect(result.views.settingsRow('mcp-advanced-oauth-request')['detail'], '10');
    expect(result.views.settingsRow('mcp-advanced-oauth-authorization')['detail'], '600');
    expect(result.views.settingsRow('mcp-advanced-save')['enabled'], isTrue);
    expect(result.views.settingsRows.map((row) => row['id']), everyElement(startsWith('mcp-advanced-')));
    expect(result.views.settings.toString(), isNot(contains('mcp-server-docs')));
    expect(result.views.settings.toString(), isNot(contains('entry-advanced')));
    expect(result.views.settings.toString(), isNot(contains('revision-7')));
  });

  testWidgets('loading, unavailable and read errors retry in place while read-only rows stay disabled', (tester) async {
    final unavailable = await _pump(tester);
    expect(unavailable.views.settingsRow('mcp-advanced-load-error')['title'], zh.mcpAdvancedUnavailable);
    expect(unavailable.views.settingsRow('mcp-advanced-retry')['enabled'], isTrue);

    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    api.readError = const DshRemoteException('plugin-config/entry-unavailable', 'gone');
    final failed = await _pump(tester, rowApi: api.api);
    expect(failed.views.settingsRow('mcp-advanced-load-error')['title'], zh.mcpAdvancedUnavailable);
    api.readError = null;
    final retry = _actions(tester)['mcp-advanced-retry']!;
    api.readGate = Completer<void>();
    await Future<void>.sync(() => retry(true));
    await _settle(tester);
    await Future<void>.sync(() => retry(true));
    expect(api.reads, ['mcp-server-docs', 'mcp-server-docs']);
    api.readGate!.complete();
    await _settle(tester);
    expect(failed.views.settingsRow('mcp-advanced-tool-loading-eager')['value'], isTrue);

    final gate = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    gate.readGate = Completer<void>();
    final loading = await _pump(tester, rowApi: gate.api);
    expect(loading.views.settingsRow('mcp-advanced-loading')['title'], zh.commonInProgress);
    gate.readGate!.complete();
    await _settle(tester);
    expect(loading.views.settingsRow('mcp-advanced-save')['enabled'], isTrue);

    final readOnlyApi = _RowApi(
      _detail(
        'entry',
        'r1',
        const {'toolLoading': 'eager'},
        base: const {
          'toolCallTimeoutMs': 45000,
          'reconnect': {'maxAttempts': 7},
        },
        writable: false,
      ),
    );
    final readOnly = await _pump(tester, rowApi: readOnlyApi.api);
    expect(readOnly.views.settingsRow('mcp-advanced-readonly-note')['title'], zh.mcpAdvancedReadOnly);
    expect(readOnly.views.settingsRow('mcp-advanced-tool-call')['detail'], '${zh.commonNotSet}\n45');
    expect(readOnly.views.settingsRow('mcp-advanced-attempts')['detail'], '${zh.commonNotSet}\n7');
    expect(readOnly.views.settingsRow('mcp-advanced-tool-loading-on-demand')['enabled'], isFalse);
    expect(readOnly.views.settingsRow('mcp-advanced-tool-call')['enabled'], isFalse);
    expect(readOnly.views.settingsRow('mcp-advanced-reconnect-enabled')['enabled'], isFalse);
    expect(readOnly.views.settingsRow('mcp-advanced-save')['enabled'], isFalse);
    expect(readOnly.views.settingsRow('mcp-advanced-cancel')['enabled'], isTrue);
  });

  testWidgets('field editors preserve values, validate and write only ordered changes including OAuth', (tester) async {
    final api = _RowApi(
      _detail('entry-advanced', 'revision-7', const {
        'toolLoading': 'eager',
        'toolCallTimeoutMs': 60000,
        'startupTimeoutMs': 30000,
        'oauth': <String, Object?>{},
      }),
    );
    final result = await _pump(tester, rowApi: api.api);
    await _tap(tester, result.views, 'mcp-advanced-tool-loading-on-demand');
    await _editNumber(tester, result.views, 'mcp-advanced-tool-call', '45');
    await _editNumber(tester, result.views, 'mcp-advanced-oauth-request', '12.5');
    expect(result.views.settingsRow('mcp-advanced-tool-loading-on-demand')['value'], isTrue);
    expect(result.views.settingsRow('mcp-advanced-tool-call')['detail'], '45');
    expect(result.views.settingsRow('mcp-advanced-oauth-request')['detail'], '12.5');

    await _editNumber(tester, result.views, 'mcp-advanced-startup', '0');
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(api.writes, isEmpty);
    expect(result.views.settingsRow('mcp-advanced-error')['detail'], zh.mcpPositiveSeconds);
    expect(result.views.settingsRow('mcp-advanced-startup')['detail'], contains(zh.mcpPositiveSeconds));
    expect(result.views.settingsRow('mcp-advanced-startup')['detailColor'], isA<int>());
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'mcp-advanced-startup');

    await _editNumber(tester, result.views, 'mcp-advanced-startup', '20');
    await _tap(tester, result.views, 'mcp-advanced-save');
    final write = api.writes.single;
    expect((write.id, write.revision), ('entry-advanced', 'revision-7'));
    expect(
      [for (final op in write.ops) op.toJson()],
      [
        {
          'op': 'set',
          'path': ['toolLoading'],
          'value': 'on-demand',
        },
        {
          'op': 'set',
          'path': ['toolCallTimeoutMs'],
          'value': 45000,
        },
        {
          'op': 'set',
          'path': ['startupTimeoutMs'],
          'value': 20000,
        },
        {
          'op': 'set',
          'path': ['oauth', 'requestTimeoutMs'],
          'value': 12500,
        },
      ],
    );
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result, isTrue);
  });

  testWidgets('reconnect count and delay order use the existing field validators', (tester) async {
    final api = _RowApi(
      _detail('entry', 'r1', const {
        'toolLoading': 'eager',
        'reconnect': {'enabled': true, 'maxAttempts': 2, 'initialDelayMs': 1000, 'maxDelayMs': 30000},
      }),
    );
    final result = await _pump(tester, rowApi: api.api);
    await _editNumber(tester, result.views, 'mcp-advanced-attempts', '0');
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(result.views.settingsRow('mcp-advanced-error')['detail'], zh.mcpWholeNumber);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'mcp-advanced-attempts');
    expect(api.writes, isEmpty);

    await _editNumber(tester, result.views, 'mcp-advanced-attempts', '3');
    await _editNumber(tester, result.views, 'mcp-advanced-initial-delay', '40');
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(result.views.settingsRow('mcp-advanced-error')['detail'], zh.mcpReconnectOrder);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'mcp-advanced-max-delay');
    expect(api.writes, isEmpty);
  });

  testWidgets('an unchanged form pops false without writing', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final result = await _pump(tester, rowApi: api.api);
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(api.writes, isEmpty);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result, isFalse);
    expect(find.byType(NativeMcpServerAdvancedPage), findsNothing);
  });

  testWidgets('conflict and other plugin-config failures keep the original messages and restore save', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final result = await _pump(tester, rowApi: api.api);
    await _tap(tester, result.views, 'mcp-advanced-tool-loading-on-demand');
    api.writeError = const DshRemoteException('plugin-config/conflict', 'conflict');
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(result.views.settingsRow('mcp-advanced-error')['detail'], zh.mcpChangedElsewhere);
    expect(result.views.settingsRow('mcp-advanced-save')['enabled'], isTrue);

    api.writeError = const DshRemoteException('plugin-config/entry-unavailable', 'gone');
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(result.views.settingsRow('mcp-advanced-error')['detail'], pluginConfigFailureOf(api.writeError!).message);
    expect(result.views.settingsRow('mcp-advanced-save')['enabled'], isTrue);
    expect(api.writes, hasLength(2));
  });

  testWidgets('PopScope blocks back while saving and a duplicate save closure is rejected', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final result = await _pump(tester, rowApi: api.api);
    await _tap(tester, result.views, 'mcp-advanced-tool-loading-on-demand');
    final duplicate = _actions(tester)['mcp-advanced-save']!;
    api.writeGate = Completer<void>();
    await _tap(tester, result.views, 'mcp-advanced-save');
    expect(api.writes, hasLength(1));
    expect(result.views.settingsRow('mcp-advanced-save')['enabled'], isFalse);
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(find.byType(NativeMcpServerAdvancedPage), findsOneWidget);
    await Future<void>.sync(() => duplicate(true));
    expect(api.writes, hasLength(1));
    api.writeGate!.complete();
    await _settle(tester, 16);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result, isTrue);
  });

  testWidgets('DiscardGuard asks before leaving a dirty native page', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final result = await _pump(tester, rowApi: api.api);
    await _tap(tester, result.views, 'mcp-advanced-tool-loading-on-demand');
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.botsKeepEditing));
    await _settle(tester);
    expect(find.byType(NativeMcpServerAdvancedPage), findsOneWidget);
    await result.views.settingsBack();
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.botsDiscard));
    await _settle(tester);
    expect(find.byType(NativeMcpServerAdvancedPage), findsNothing);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
  });

  testWidgets('host round trips, connection replacement and row API replacement retire old closures', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager', 'toolCallTimeoutMs': 60000}));
    final host = _Host(HostRef.local);
    final result = await _pump(tester, rowApi: api.api, host: host);
    final oldField = _actions(tester)['mcp-advanced-tool-call']!;
    final oldSave = _actions(tester)['mcp-advanced-save']!;
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await Future<void>.sync(() => oldField(true));
    await Future<void>.sync(() => oldSave(true));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(api.writes, isEmpty);
    expect(result.views.settingsRow('mcp-advanced-tool-call')['detail'], '60');

    final connection = await _pump(tester, rowApi: api.api);
    final oldConnectionSave = _actions(tester)['mcp-advanced-save']!;
    final before = connection.container.read(_connectionState);
    connection.container.read(_connectionState.notifier).state = const AsyncData(null);
    await _settle(tester);
    connection.container.read(_connectionState.notifier).state = before;
    await _settle(tester);
    await Future<void>.sync(() => oldConnectionSave(true));
    expect(api.writes, isEmpty);
    expect(connection.views.settingsRow('mcp-advanced-tool-call')['detail'], '60');

    final replacement = _RowApi(_detail('entry-other', 'r2', const {'toolLoading': 'eager'}));
    final apiRoundTrip = await _pump(tester, rowApi: api.api);
    final oldApiSave = _actions(tester)['mcp-advanced-save']!;
    apiRoundTrip.container.read(_rowApiState.notifier).state = replacement.api;
    await _settle(tester);
    apiRoundTrip.container.read(_rowApiState.notifier).state = api.api;
    await _settle(tester);
    await Future<void>.sync(() => oldApiSave(true));
    expect(api.writes, isEmpty);
    expect(replacement.writes, isEmpty);
    expect(apiRoundTrip.views.settingsRow('mcp-advanced-tool-call')['detail'], '60');
  });

  testWidgets('an open field editor is retired on host change and cannot apply its late result', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager', 'toolCallTimeoutMs': 60000}));
    final host = _Host(HostRef.local);
    final result = await _pump(tester, rowApi: api.api, host: host);
    await _tap(tester, result.views, 'mcp-advanced-tool-call');
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.enterText(find.byType(TextField), '45');
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    host.switchTo(HostRef.local);
    await _settle(tester);
    expect(result.views.settingsRow('mcp-advanced-tool-call')['detail'], '60');
    expect(api.writes, isEmpty);
  });

  testWidgets('late load and save results cannot update or pop a retired page', (tester) async {
    final loadingApi = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager', 'toolCallTimeoutMs': 60000}));
    loadingApi.readGate = Completer<void>();
    final host = _Host(HostRef.local);
    final loading = await _pump(tester, rowApi: loadingApi.api, host: host);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    loadingApi.readGate!.complete();
    await _settle(tester, 16);
    expect(loading.views.settingsRow('mcp-advanced-load-error')['title'], zh.mcpAdvancedUnavailable);
    expect(loading.views.settingsRow('mcp-advanced-retry')['enabled'], isTrue);
    expect(loading.views.settingsRows.any((row) => row['id'] == 'mcp-advanced-tool-call'), isFalse);
    await _tap(tester, loading.views, 'mcp-advanced-retry');
    expect(loading.views.settingsRow('mcp-advanced-tool-call')['detail'], '60');

    final savingApi = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final saving = await _pump(tester, rowApi: savingApi.api);
    await _tap(tester, saving.views, 'mcp-advanced-tool-loading-on-demand');
    savingApi.writeGate = Completer<void>();
    await _tap(tester, saving.views, 'mcp-advanced-save');
    saving.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    savingApi.writeGate!.complete();
    await _settle(tester, 16);
    expect(savingApi.writes, hasLength(1));
    expect(find.byType(NativeMcpServerAdvancedPage), findsOneWidget);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
  });

  testWidgets('a late save cannot pop a newer route', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final result = await _pump(tester, rowApi: api.api);
    await _tap(tester, result.views, 'mcp-advanced-tool-loading-on-demand');
    api.writeGate = Completer<void>();
    await _tap(tester, result.views, 'mcp-advanced-save');
    final navigator = Navigator.of(tester.element(find.byType(NativeMcpServerAdvancedPage)));
    final replacement = navigator.push<void>(
      MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('replacement'))),
    );
    await _settle(tester);
    api.writeGate!.complete();
    await _settle(tester, 16);
    expect(find.text('replacement'), findsOneWidget);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
    navigator.pop();
    await replacement;
    await _settle(tester);
  });

  testWidgets('native render failure retries in place and cancel returns to the opener', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager'}));
    final retry = await _pump(tester, rowApi: api.api, failNative: true);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.mcpAdvanced);

    final cancel = await _pump(tester, rowApi: api.api, failNative: true);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
  });

  testWidgets('non-Android keeps the complete Flutter advanced page', (tester) async {
    final api = _RowApi(_detail('entry', 'r1', const {'toolLoading': 'eager', 'oauth': <String, Object?>{}}));
    final result = await _pump(tester, rowApi: api.api, os: 'linux');
    expect(find.byType(NativeMcpServerAdvancedPage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.text(zh.mcpAdvanced), findsWidgets);
    expect(find.text('docs'), findsOneWidget);
    expect(find.text(zh.mcpOAuthWait), findsOneWidget);
    expect(find.byKey(const ValueKey('mcp-advanced-save')), findsOneWidget);
  });
}
