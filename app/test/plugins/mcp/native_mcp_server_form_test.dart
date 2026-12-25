// Android native custom MCP form regression. Dart keeps the complete draft,
// masked Flutter dialogs, validation, discard guard and connectors calls. The
// native model carries only stable row ids and non-secret display summaries.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/custom_mcp_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/common/masked_text_controller.dart';
import 'package:dsh_app/ui/plugins/connector_accounts.dart';
import 'package:dsh_app/ui/plugins/mcp/mcp_server_advanced_page.dart';
import 'package:dsh_app/ui/plugins/mcp/mcp_server_form_page.dart';
import 'package:dsh_app/ui/plugins/mcp/native_mcp_server_advanced_page.dart';
import 'package:dsh_app/ui/plugins/mcp/native_mcp_server_form_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../../chat/support/harness.dart';
import '../../support/native_page_views.dart';

const _docsRaw = <String, Object?>{
  'transport': 'streamable-http',
  'url': 'https://mcp.example.com/v1',
  'headers': {'Authorization': r'Bearer ${credential:MCP_DOCS_TOKEN}', 'X-Trace': 'trace-value'},
};

CustomMcpServer _server({
  String id = 'mcp-server-docs',
  String name = 'docs',
  Map<String, Object?>? raw,
  bool inherited = false,
  String state = 'on',
}) => CustomMcpServer(id: id, name: name, inherited: inherited, state: state, raw: raw ?? _docsRaw);

final _connectionState = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Actions extends CustomMcpActions {
  _Actions(super.ref);

  List<CustomMcpServer> servers = [];
  final saves = <({McpServerDraft draft, CustomMcpServer? base})>[];
  final removes = <CustomMcpServer>[];
  var ensureCalls = 0;
  Object? saveError;
  Object? removeError;
  Object? ensureError;
  Completer<void>? saveGate;
  Completer<void>? removeGate;
  Completer<void>? ensureGate;

  @override
  Future<CustomMcpServerList> ensure() async {
    ensureCalls++;
    await ensureGate?.future;
    if (ensureError case final error?) throw error;
    return CustomMcpServerList(available: true, revision: 'r1', servers: servers);
  }

  @override
  Future<void> save(McpServerDraft draft, {CustomMcpServer? base}) async {
    saves.add((draft: draft, base: base));
    await saveGate?.future;
    if (saveError case final error?) throw error;
  }

  @override
  Future<void> remove(CustomMcpServer base) async {
    removes.add(base);
    await removeGate?.future;
    if (removeError case final error?) throw error;
  }
}

class _Opener extends StatefulWidget {
  const _Opener({this.existing});
  final CustomMcpServer? existing;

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
              .push<bool>(MaterialPageRoute<bool>(builder: (_) => McpServerFormPage(existing: widget.existing)));
          if (!mounted) return;
          setState(() => returned = true);
        },
        child: const Text('open'),
      ),
    ),
  );
}

typedef _Pumped = ({NativePageViews views, _Actions actions, _Host host, ProviderContainer container});

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  CustomMcpServer? existing,
  List<CustomMcpServer> servers = const [],
  List<ConnectorAccount> accounts = const [],
  McpServerRowApi? rowApi,
  String os = 'android',
  _Host? host,
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  usePhoneView(tester);
  final views = NativePageViews(tester)..failSettings = failNative;
  late _Actions actions;
  final connection = fakeConnection;
  final activeHost = host ?? _Host(HostRef.local);
  await tester.pumpWidget(
    testApp(
      _Opener(existing: existing),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => activeHost),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionState)),
        _connectionState.overrideWith((ref) => AsyncData(connection)),
        customMcpActionsProvider.overrideWith((ref) => actions = _Actions(ref)),
        customMcpServersProvider.overrideWith(
          (ref) => Stream.value(CustomMcpServerList(available: true, revision: 'r1', servers: servers)),
        ),
        connectorAccountsProvider.overrideWith((ref) => Stream.value(accounts)),
        mcpServerRowApiProvider.overrideWithValue(rowApi),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  await tester.tap(find.text('open'));
  await _settle(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  actions = container.read(customMcpActionsProvider) as _Actions;
  actions.servers = servers;
  return (views: views, actions: actions, host: activeHost, container: container);
}

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _draft(WidgetTester tester, NativePageViews views, String id, String value) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _dialogField(WidgetTester tester, int index, String value) async {
  await tester.enterText(
    find.descendant(of: find.byType(AlertDialog), matching: find.byType(TextField)).at(index),
    value,
  );
}

Future<void> _confirmDialog(WidgetTester tester) async {
  await tester.tap(find.widgetWithText(FilledButton, lookupL10n(AppLocale.zhCN).commonSave));
  await _settle(tester);
}

PluginConfigEntryDetail _advancedRow(String id, [Map<String, Object?> value = const {'toolLoading': 'eager'}]) =>
    PluginConfigEntryDetail(entryId: id, revision: 'r1', schema: SchemaNode.fromJson({'type': 'object'}), value: value);

void main() {
  setUpAll(loadTestFonts);
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('Android renders add/edit defaults and non-Android keeps the complete Flutter form', (tester) async {
    final add = await _pump(tester);
    expect(find.byType(NativeMcpServerFormPage), findsOneWidget);
    expect(add.views.settings!['title'], zh.mcpAddTitle);
    expect(add.views.settingsRow('mcp-name')['value'], '');
    expect(add.views.settingsRow('mcp-transport-http')['value'], isTrue);
    expect(add.views.settingsRow('mcp-url')['hint'], 'https://example.com/mcp');
    expect(add.views.settingsRows.any((row) => row['id'] == 'mcp-token'), isFalse);
    expect(add.views.settingsRow('mcp-save')['enabled'], isTrue);

    final docs = _server();
    final edit = await _pump(tester, existing: docs, servers: [docs]);
    expect(edit.views.settings!['title'], 'docs');
    expect(edit.views.settings!['subtitle'], zh.connectorsServers);
    expect(edit.views.settingsRow('mcp-name')['value'], 'docs');
    expect(edit.views.settingsRow('mcp-name')['enabled'], isFalse);
    expect(edit.views.settingsRow('mcp-auth-token')['value'], isTrue);
    expect(edit.views.settingsRow('mcp-token')['detail'], contains('••••••••'));
    expect(edit.views.settingsRow('mcp-token')['detail'], contains(zh.mcpSecretKept));
    expect(edit.views.settingsRow('mcp-header-0')['title'], 'X-Trace');
    expect(edit.views.settings.toString(), isNot(contains('trace-value')));
    expect(edit.views.settings.toString(), isNot(contains('MCP_DOCS_TOKEN')));

    final linux = await _pump(tester, existing: docs, servers: [docs], os: 'linux');
    expect(find.byType(NativeMcpServerFormPage), findsNothing);
    expect(linux.views.settings, isNull);
    expect(find.byKey(const ValueKey('mcp-name')), findsOneWidget);
    expect(find.byKey(const ValueKey('mcp-url')), findsOneWidget);
    expect(find.text(zh.commonSave), findsOneWidget);
  });

  testWidgets('four required checks locate errors and token cancel preserves the draft', (tester) async {
    final result = await _pump(tester);
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves, isEmpty);
    expect(result.views.settingsRow('mcp-name')['detail'], zh.mcpNameRequired);
    expect(result.views.settingsRow('mcp-url')['detail'], zh.mcpUrlRequired);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'mcp-name');

    await _draft(tester, result.views, 'mcp-name', 'remote');
    await _draft(tester, result.views, 'mcp-url', 'https://remote.example.com/mcp');
    await _tap(tester, result.views, 'mcp-auth-token');
    await _tap(tester, result.views, 'mcp-save');
    expect(result.views.settingsRow('mcp-token')['detailColor'], isA<int>());
    expect(result.actions.saves, isEmpty);

    await _tap(tester, result.views, 'mcp-token');
    final editor = tester.widget<TextField>(find.byType(TextField));
    expect(editor.controller, isA<MaskedTextController>());
    expect((editor.controller! as MaskedTextController).masked, isTrue);
    await tester.enterText(find.byType(TextField), 'cancelled-token');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves, isEmpty);

    await _tap(tester, result.views, 'mcp-token');
    await tester.enterText(find.byType(TextField), 'token-value');
    await _confirmDialog(tester);
    expect(result.views.settings.toString(), isNot(contains('token-value')));
    await _tap(tester, result.views, 'mcp-transport-stdio');
    expect(result.views.settingsRows.any((row) => row['id'] == 'mcp-url'), isFalse);
    expect(result.views.settingsRows.any((row) => row['id'] == 'mcp-token'), isFalse);
    await _tap(tester, result.views, 'mcp-save');
    expect(result.views.settingsRow('mcp-command')['detail'], zh.mcpCommandRequired);
    expect(result.actions.saves, isEmpty);
  });

  testWidgets('HTTP token/header save keeps tokenRef, masks values and sends the original base', (tester) async {
    final docs = _server();
    final result = await _pump(tester, existing: docs, servers: [docs]);
    await _draft(tester, result.views, 'mcp-url', ' https://remote.example.com/v2 ');
    await _tap(tester, result.views, 'mcp-token');
    await tester.enterText(find.byType(TextField), 'replacement-token');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'mcp-header-add');
    await _dialogField(tester, 0, 'X-Secret');
    // Distinct from the native switch IDs (mcp-header-secret-<index>).
    const headerValue = 'private-header-fixture-731';
    await _dialogField(tester, 1, headerValue);
    await tester.tap(find.byType(SwitchListTile));
    await tester.pump();
    await _confirmDialog(tester);
    expect(result.views.settings.toString(), isNot(contains(headerValue)));
    expect(result.views.settings.toString(), isNot(contains('replacement-token')));
    expect(result.views.settingsRow('mcp-header-1')['detail'], contains('••••'));
    await _tap(tester, result.views, 'mcp-save');
    final saved = result.actions.saves.single;
    expect(saved.base, same(docs));
    expect(saved.draft.name, 'docs');
    expect(saved.draft.url, 'https://remote.example.com/v2');
    expect(saved.draft.token, 'replacement-token');
    expect(saved.draft.tokenRef, 'MCP_DOCS_TOKEN');
    expect(saved.draft.headers.last.key, 'X-Secret');
    expect(saved.draft.headers.last.value, headerValue);
    expect(saved.draft.headers.last.secret, isTrue);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result, isTrue);
  });

  testWidgets('OAuth clientId/scope stay in the HTTP draft and are cropped for stdio', (tester) async {
    final oauth = _server(
      raw: const {
        'transport': 'streamable-http',
        'url': 'https://oauth.example.com/mcp',
        'oauth': {'clientId': 'client-old', 'scope': 'read old'},
      },
    );
    final result = await _pump(tester, existing: oauth, servers: [oauth]);
    expect(result.views.settingsRow('mcp-auth-oauth')['value'], isTrue);
    expect(result.views.settingsRow('mcp-client-id')['value'], 'client-old');
    expect(result.views.settingsRow('mcp-scope')['value'], 'read old');
    await _draft(tester, result.views, 'mcp-client-id', ' client-new ');
    await _draft(tester, result.views, 'mcp-scope', ' read write ');
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves.single.draft.clientId, 'client-new');
    expect(result.actions.saves.single.draft.scope, 'read write');

    final next = await _pump(tester, existing: oauth, servers: [oauth]);
    await _tap(tester, next.views, 'mcp-transport-stdio');
    await _draft(tester, next.views, 'mcp-command', 'tool');
    await _tap(tester, next.views, 'mcp-save');
    final local = next.actions.saves.single.draft;
    expect(local.auth, McpAuthentication.none);
    expect(local.clientId, isEmpty);
    expect(local.scope, isEmpty);
    expect(local.url, isEmpty);
    expect(local.headers, isEmpty);
  });

  testWidgets('stdio keeps args/cwd and env auto-secret while cropping every HTTP field', (tester) async {
    final remote = _server();
    final result = await _pump(tester, existing: remote, servers: [remote]);
    await _tap(tester, result.views, 'mcp-transport-stdio');
    await _draft(tester, result.views, 'mcp-command', ' npx ');
    await _tap(tester, result.views, 'mcp-arg-add');
    await _draft(tester, result.views, 'mcp-arg-0', '--flag');
    await _tap(tester, result.views, 'mcp-arg-add');
    await _draft(tester, result.views, 'mcp-arg-1', ' value ');
    await _draft(tester, result.views, 'mcp-cwd', ' /work ');
    await _tap(tester, result.views, 'mcp-env-add');
    await tester.tap(find.byTooltip(zh.engineFieldShow));
    await tester.pump();
    final valueEditor = tester.widget<TextField>(find.byType(TextField).last);
    expect((valueEditor.controller! as MaskedTextController).masked, isFalse);
    await _dialogField(tester, 0, 'SERVICE_TOKEN');
    const envValue = 'private-env-fixture-482';
    await _dialogField(tester, 1, envValue);
    expect(tester.widget<SwitchListTile>(find.byType(SwitchListTile)).value, isTrue);
    expect((valueEditor.controller! as MaskedTextController).masked, isTrue);
    await _confirmDialog(tester);
    expect(result.views.settings.toString(), isNot(contains(envValue)));
    expect(result.views.settingsRow('mcp-env-0')['detail'], contains('••••'));
    await _tap(tester, result.views, 'mcp-save');
    final draft = result.actions.saves.single.draft;
    expect(draft.transport, McpTransport.stdio);
    expect(draft.command, 'npx');
    expect(draft.args, ['--flag', ' value ']);
    expect(draft.cwd, '/work');
    expect(draft.env.single.key, 'SERVICE_TOKEN');
    expect(draft.env.single.value, envValue);
    expect(draft.env.single.secret, isTrue);
    expect(draft.url, isEmpty);
    expect(draft.headers, isEmpty);
    expect(draft.auth, McpAuthentication.none);
    expect(draft.token, isEmpty);
    expect(draft.tokenRef, isNull);
  });

  testWidgets('stored header/env refs stay secret and masked through edit and delete', (tester) async {
    final local = _server(
      raw: const {
        'transport': 'stdio',
        'command': 'tool',
        'args': ['one'],
        'env': {'API_KEY': r'${credential:LOCAL_KEY}'},
      },
    );
    final result = await _pump(tester, existing: local, servers: [local]);
    expect(result.views.settingsRow('mcp-env-0')['detail'], contains('••••'));
    expect(result.views.settingsRow('mcp-env-0')['detail'], contains(zh.mcpSecretKept));
    await _tap(tester, result.views, 'mcp-env-0');
    await _dialogField(tester, 1, 'replacement');
    await _confirmDialog(tester);
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves.single.draft.env.single.ref, 'LOCAL_KEY');
    expect(result.actions.saves.single.draft.env.single.secret, isTrue);
    expect(result.views.settings.toString(), isNot(contains('replacement')));

    final remote = _server();
    final headers = await _pump(tester, existing: remote, servers: [remote]);
    await _tap(tester, headers.views, 'mcp-header-delete-0');
    expect(headers.views.settingsRows.any((row) => row['id'] == 'mcp-header-0'), isFalse);
    await _tap(tester, headers.views, 'mcp-save');
    expect(headers.actions.saves.single.draft.headers, isEmpty);
  });

  testWidgets('advanced return refreshes only an unchanged base and retires older save closures', (tester) async {
    final docs = _server();
    final updated = _server(raw: {..._docsRaw, 'toolLoading': 'on-demand'});
    var advancedWrites = 0;
    final McpServerRowApi api = (
      read: (id) async => _advancedRow(id),
      write: (id, revision, ops) async {
        advancedWrites++;
        return _advancedRow(id, const {'toolLoading': 'on-demand'});
      },
    );
    final result = await _pump(tester, existing: docs, servers: [docs], rowApi: api);
    final oldSave = _actions(tester)['mcp-save']!;
    result.actions.servers = [updated];
    await _tap(tester, result.views, 'mcp-advanced');
    expect(find.byType(NativeMcpServerAdvancedPage), findsOneWidget);
    await _tap(tester, result.views, 'mcp-advanced-tool-loading-on-demand');
    await _tap(tester, result.views, 'mcp-advanced-save');
    await _settle(tester, 16);
    expect(advancedWrites, 1);
    expect(result.actions.ensureCalls, 1);
    await Future<void>.sync(() => oldSave(true));
    await _settle(tester);
    expect(result.actions.saves, isEmpty);
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves.single.base, same(updated));

    final changed = _server(raw: {..._docsRaw, 'url': 'https://elsewhere.example.com/v2'});
    final moved = await _pump(tester, existing: docs, servers: [docs], rowApi: api);
    moved.actions.servers = [changed];
    await _tap(tester, moved.views, 'mcp-advanced');
    await _tap(tester, moved.views, 'mcp-advanced-tool-loading-on-demand');
    await _tap(tester, moved.views, 'mcp-advanced-save');
    await _settle(tester, 16);
    await _tap(tester, moved.views, 'mcp-save');
    expect(moved.actions.saves.single.base, same(docs));
  });

  testWidgets('delete asks first, cancel keeps the form, confirm is single-flight and failures restore busy', (
    tester,
  ) async {
    final docs = _server();
    final result = await _pump(tester, existing: docs, servers: [docs]);
    await _tap(tester, result.views, 'mcp-delete');
    expect(find.text(zh.mcpDeleteTitle('docs')), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(result.actions.removes, isEmpty);

    final duplicate = _actions(tester)['mcp-delete']!;
    result.actions.removeGate = Completer<void>();
    await _tap(tester, result.views, 'mcp-delete');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await _settle(tester);
    expect(result.actions.removes, [docs]);
    await Future<void>.sync(() => duplicate(true));
    expect(result.actions.removes, hasLength(1));
    result.actions.removeGate!.complete();
    await _settle(tester, 16);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result, isTrue);

    final failed = await _pump(tester, existing: docs, servers: [docs]);
    failed.actions.removeError = StateError('remove failed');
    await _tap(tester, failed.views, 'mcp-delete');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await _settle(tester, 16);
    expect(failed.views.settingsRow('mcp-error')['detail'], zh.connectorsFailed);
    expect(failed.views.settingsRow('mcp-delete')['enabled'], isTrue);
    expect(find.byType(NativeMcpServerFormPage), findsOneWidget);
  });

  testWidgets('save is single-flight and DiscardGuard keeps native back semantics', (tester) async {
    final result = await _pump(tester);
    await _draft(tester, result.views, 'mcp-name', 'dirty');
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.botsKeepEditing));
    await _settle(tester);
    expect(find.byType(NativeMcpServerFormPage), findsOneWidget);

    await _draft(tester, result.views, 'mcp-url', 'https://busy.example.com/mcp');
    final duplicate = _actions(tester)['mcp-save']!;
    result.actions.saveGate = Completer<void>();
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves, hasLength(1));
    await Future<void>.sync(() => duplicate(true));
    expect(result.actions.saves, hasLength(1));
    result.actions.saveGate!.complete();
    await _settle(tester, 16);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).result, isTrue);
  });

  testWidgets('save failures use the existing MCP error mapping and leave the form editable', (tester) async {
    final result = await _pump(tester);
    await _draft(tester, result.views, 'mcp-name', 'remote');
    await _draft(tester, result.views, 'mcp-url', 'https://remote.example.com/mcp');
    result.actions.saveError = const DshRemoteException('connectors/conflict', 'conflict');
    await _tap(tester, result.views, 'mcp-save');
    expect(result.actions.saves, hasLength(1));
    expect(result.views.settingsRow('mcp-error')['detail'], zh.mcpConflict);
    expect(result.views.settingsRow('mcp-save')['enabled'], isTrue);
    expect(find.byType(NativeMcpServerFormPage), findsOneWidget);
  });

  testWidgets('host round trips and connection replacement retire captured callbacks and open dialogs', (tester) async {
    final docs = _server();
    final host = _Host(HostRef.local);
    final result = await _pump(tester, existing: docs, servers: [docs], host: host);
    final oldName = _actions(tester)['mcp-url']!;
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await Future<void>.sync(() => oldName('https://stale-host.example.com/mcp'));
    await _settle(tester);
    expect(result.views.settingsRow('mcp-unavailable')['title'], zh.commonEngineUnreachable);
    expect(result.actions.saves, isEmpty);

    final next = await _pump(tester, existing: docs, servers: [docs]);
    final oldConnection = _actions(tester)['mcp-url']!;
    final connection = next.container.read(_connectionState);
    next.container.read(_connectionState.notifier).state = const AsyncData(null);
    await _settle(tester);
    next.container.read(_connectionState.notifier).state = connection;
    await _settle(tester);
    await Future<void>.sync(() => oldConnection('stale-connection'));
    await _settle(tester);
    expect(next.views.settingsRow('mcp-unavailable')['title'], zh.commonEngineUnreachable);

    final overlay = await _pump(tester, existing: docs, servers: [docs]);
    await _tap(tester, overlay.views, 'mcp-token');
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.enterText(find.byType(TextField), 'discard-on-host-change');
    overlay.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);
    overlay.host.switchTo(HostRef.local);
    await _settle(tester);
    expect(overlay.views.settingsRow('mcp-unavailable')['title'], zh.commonEngineUnreachable);
    expect(overlay.views.settingsRow('mcp-save')['enabled'], isFalse);
    expect(overlay.views.settingsRows.any((row) => row['id'] == 'mcp-token'), isFalse);
    expect(overlay.views.settings.toString(), isNot(contains('discard-on-host-change')));
    expect(overlay.actions.saves, isEmpty);
    await _tap(tester, overlay.views, 'mcp-cancel');
    await tester.tap(find.text('open'));
    await _settle(tester);
    expect(overlay.views.settingsRow('mcp-token')['detail'], contains('••••••••'));
  });

  testWidgets('retiring a covered MCP dialog does not pop the unrelated cover', (tester) async {
    final docs = _server();
    final form = await _pump(tester, existing: docs, servers: [docs]);
    await _tap(tester, form.views, 'mcp-token');
    final navigator = Navigator.of(tester.element(find.byType(AlertDialog)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('other page')))));
    await _settle(tester);
    form.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    expect(find.text('other page'), findsOneWidget);
    expect(find.byType(AlertDialog, skipOffstage: false), findsNothing);
    navigator.pop();
    await _settle(tester);
    expect(form.views.settingsRow('mcp-unavailable')['title'], zh.commonEngineUnreachable);
    expect(form.actions.saves, isEmpty);
  });

  testWidgets('old overlay closures cannot reopen and late save/delete cannot pop a replacement form', (tester) async {
    final docs = _server();
    final result = await _pump(tester, existing: docs, servers: [docs]);
    final oldToken = _actions(tester)['mcp-token']!;
    await _tap(tester, result.views, 'mcp-token');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    await Future<void>.sync(() => oldToken(true));
    await _settle(tester);
    expect(find.byType(AlertDialog), findsNothing);

    result.actions.saveGate = Completer<void>();
    await _tap(tester, result.views, 'mcp-save');
    await result.views.settingsBack();
    await _settle(tester);
    await tester.tap(find.text('open'));
    await _settle(tester);
    result.actions.saveGate!.complete();
    await _settle(tester, 16);
    expect(find.byType(NativeMcpServerFormPage), findsOneWidget);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);

    final deleting = await _pump(tester, existing: docs, servers: [docs]);
    deleting.actions.removeGate = Completer<void>();
    await _tap(tester, deleting.views, 'mcp-delete');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonDelete));
    await _settle(tester);
    await deleting.views.settingsBack();
    await _settle(tester);
    await tester.tap(find.text('open'));
    await _settle(tester);
    deleting.actions.removeGate!.complete();
    await _settle(tester, 16);
    expect(find.byType(NativeMcpServerFormPage), findsOneWidget);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
  });

  testWidgets('native render failure retries in place and cancel returns to the opener', (tester) async {
    final retry = await _pump(tester, failNative: true);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.mcpAddTitle);

    final cancel = await _pump(tester, failNative: true);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
  });
}
