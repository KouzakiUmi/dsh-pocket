// Android conversation backups keep the store, transfers and stale-operation
// fences in Dart. These tests drive the same row/pick calls as Kotlin.
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/remote/relay/dsh_remote_backend.dart';
import 'package:dsh_app/remote/secret_store.dart';
import 'package:dsh_app/remote/session_backup/backup_store.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/session_backup_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_app/ui/remote/native_session_backup_page.dart';
import 'package:dsh_app/ui/remote/session_backup_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/shell/page_frame.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_remote/dsh_remote.dart' as remote;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';
import '../support/native_page_views.dart';

const _server = 'https://backup.example.invalid';
const _deviceId = 'original-device';
const _restoredId = 'known-restored-session';
const _backupTitle = 'Backup snapshot';
const _host = RelayHost(id: 'host-one', name: 'Backup Host', online: true, fingerprint: 'HOST FINGERPRINT');
const _peer = BackupPeer(
  server: _server,
  hostId: 'host-one',
  hostName: 'Backup Host',
  fingerprint: 'HOST FINGERPRINT',
  deviceId: _deviceId,
);
const _workspace = Workspace(
  workspaceId: 'target-workspace',
  path: '/workspace',
  title: 'Target workspace',
  sessionIds: ['source-session'],
);
const _otherWorkspace = Workspace(
  workspaceId: 'other-workspace',
  path: '/other',
  title: 'Other workspace',
  sessionIds: ['source-session'],
);
const _commitMethods = [
  'session.transfer.import.open',
  'session.transfer.import.chunk',
  'session.transfer.import.commit',
];

class _Host extends ActiveHostController {
  _Host(this.fixture);
  final _Fixture fixture;

  @override
  HostRef build() => fixture.selectedHost;

  void switchTo(HostRef next) {
    fixture.selectedHost = next;
    state = next;
  }
}

class _Account extends remote.RemoteAccount {
  _Account() : super(secrets: remote.MemorySecretStore(), serverUrl: _server);

  String deviceId = _deviceId;

  @override
  Future<remote.RemoteUser?> currentUser() async =>
      remote.RemoteUser(account: 'backup-fixture', deviceId: deviceId, serverUrl: serverUrl);
}

class _RelayAccount extends RelayAccountController {
  _RelayAccount(this.deviceId, {this.hosts = const [_host]});
  final String deviceId;
  final List<RelayHost> hosts;

  @override
  Future<RelayAccountState> build() async => RelayAccountState(
    available: true,
    user: RelayUser(id: deviceId, displayName: 'Backup fixture'),
    hosts: hosts,
  );
}

class _Workspaces extends WorkspacesController {
  _Workspaces(this.fixture);
  final _Fixture fixture;

  @override
  WorkspacesState build() => WorkspacesState(status: WorkspacesStatus.ready, workspaces: fixture.workspaceItems);

  void emit(List<Workspace> next) {
    fixture.workspaceItems = next;
    state = WorkspacesState(status: WorkspacesStatus.ready, workspaces: next);
  }
}

class _Sessions extends SessionsController {
  _Sessions(this.fixture);
  final _Fixture fixture;
  int refreshes = 0;

  @override
  Future<List<SessionSummary>> build() async => fixture.sessionItems;

  @override
  Future<void> refresh() async {
    refreshes++;
  }

  void emit(List<SessionSummary> next) {
    fixture.sessionItems = next;
    state = AsyncData(next);
  }
}

SessionSummary _summary(String id, String title) => SessionSummary(
  sessionId: id,
  updatedAt: DateTime.utc(2026, 12, 1),
  running: false,
  blank: false,
  agentAvailable: true,
  projections: SessionProjections(-1, {'title': title}),
);

class _Rpc implements remote.RemoteRpcClient {
  _Rpc(this.data);

  final remote.SessionTransferData data;
  final calls = <(String, Map<String, Object?>)>[];
  Future<void> Function(String method)? beforeCall;
  Object? exportFailure;
  bool statusUnknown = false;
  bool _closed = false;

  List<String> get methods => calls.map((entry) => entry.$1).toList();

  @override
  bool get isClosed => _closed;

  @override
  Future<Object?> call(String method, Object? params, {Duration? timeout}) async {
    final args = Map<String, Object?>.from(params! as Map);
    calls.add((method, args));
    await beforeCall?.call(method);
    switch (method) {
      case 'session.transfer.export.open':
        if (exportFailure case final error?) throw error;
        return {
          'handle': 'export-handle',
          'chunkBytes': 256 * 1024,
          'sessions': [
            {'sessionId': 'source-session', 'throughSeq': 42},
          ],
        };
      case 'session.transfer.export.read':
        return {
          'offset': 0,
          'data': base64Encode(data.gzipBytes),
          'totalBytes': data.totalBytes,
          'sha256': data.sha256,
        };
      case 'session.transfer.export.close':
        return const {};
      case 'session.transfer.import.open':
        return {'handle': 'import-handle', 'chunkBytes': 256 * 1024, 'maxBytes': 8 * 1024 * 1024};
      case 'session.transfer.import.chunk':
        return {'receivedBytes': (args['offset']! as int) + base64Decode(args['data']! as String).length};
      case 'session.transfer.import.commit':
      case 'session.transfer.import.status':
        if (method.endsWith('.status') && statusUnknown) return {'status': 'unknown'};
        return {
          if (method.endsWith('.status')) 'status': 'completed',
          'sessionId': _restoredId,
          'workspaceAttached': false,
        };
      default:
        throw StateError('Unexpected RPC $method');
    }
  }

  @override
  Future<void> close() async {
    _closed = true;
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _Carrier implements remote.RemoteTunnelCarrier {
  _Carrier(this.session);

  @override
  remote.RemoteHostSession? session;

  @override
  Stream<remote.RemoteHostSession> get sessions => const Stream.empty();

  @override
  Stream<remote.RemoteConnectionState> get states => const Stream.empty();

  @override
  Future<void> close() async {
    await session?.close();
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _Fixture {
  _Fixture._(
    this.root,
    this.secrets,
    this.store,
    this.data,
    this.backup,
    this.pending,
    this.account,
    this.rpc,
    this.carrier,
    this.client,
  ) {
    active = StateProvider<AsyncValue<HostConnection?>>(
      (ref) => connected ? AsyncData(_connection(client)) : const AsyncData(null),
    );
    live = StateProvider<HostConnection?>((ref) => connected ? _connection(client) : null);
  }

  final Directory root;
  final MemorySecretStore secrets;
  SessionBackupStore store;
  final remote.SessionTransferData data;
  final SessionBackup backup;
  final BackupRestore pending;
  final _Account account;
  final _Rpc rpc;
  final _Carrier carrier;
  final DshClient client;
  late _Host host;
  late _Workspaces workspaces;
  late _Sessions sessions;
  HostRef selectedHost = const HostRef.relay('host-one');
  List<Workspace> workspaceItems = const [_workspace];
  List<SessionSummary> sessionItems = [_summary('source-session', 'Source conversation')];
  late final StateProvider<AsyncValue<HostConnection?>> active;
  late final StateProvider<HostConnection?> live;
  final storeEpoch = StateProvider<int>((ref) => 0);
  Future<SessionBackupStore>? storeLoad;
  ProviderContainer? container;
  bool connected = true;
  bool _disposed = false;

  static HostConnection _connection(DshClient client) =>
      HostConnection(client: client, isLocal: false, kind: HostKind.relay, hostId: _host.id);

  static Future<_Fixture> open({
    List<String> capabilities = const ['session.transfer.export.v1', 'session.transfer.import.v1'],
  }) async {
    final root = await Directory.systemTemp.createTemp('native-session-backup-');
    final secrets = MemorySecretStore();
    final store = await SessionBackupStore.open(root, secrets);
    final bytes = Uint8List.fromList(gzip.encode(utf8.encode('private snapshot')));
    final data = remote.SessionTransferData(
      gzipBytes: bytes,
      totalBytes: bytes.length,
      sha256: crypto.sha256.convert(bytes).toString(),
    );
    final backup = SessionBackup(
      id: '00000000000000000000000000000001',
      source: _peer,
      workspaceId: 'source-workspace',
      sessionId: 'source-session',
      title: _backupTitle,
      throughSeq: 42,
      createdAt: DateTime.utc(2026, 11, 19),
      totalBytes: data.totalBytes,
      sha256: data.sha256,
    );
    await store.add(backup, data);
    final pending = BackupRestore(
      backupId: backup.id,
      target: _peer,
      workspaceId: _workspace.workspaceId,
      batchId: 'original-batch',
      requestId: 'original-request',
    );
    final account = _Account();
    final rpc = _Rpc(data);
    final carrier = _Carrier(remote.RemoteHostSession(rpc: rpc, capabilities: capabilities));
    final client = DshClient.withCarrier(carrier);
    return _Fixture._(root, secrets, store, data, backup, pending, account, rpc, carrier, client);
  }

  List<Override> overrides({String deviceId = _deviceId, List<RelayHost> hosts = const [_host]}) => [
    activeHostProvider.overrideWith(() => host = _Host(this)),
    activeConnectionProvider.overrideWith((ref) => ref.watch(active)),
    readListLiveConnectionProvider.overrideWith((ref) => ref.watch(live)),
    relayBackendProvider.overrideWithValue(DshRemoteRelayBackend(secrets: secrets, account: account)),
    relayAccountProvider.overrideWith(() => _RelayAccount(deviceId, hosts: hosts)),
    sessionsProvider.overrideWith(() => sessions = _Sessions(this)),
    workspacesProvider.overrideWith(() => workspaces = _Workspaces(this)),
    sessionBackupStoreProvider.overrideWith((ref) async {
      ref.watch(storeEpoch);
      return await (storeLoad ?? Future.value(store));
    }),
  ];

  Future<void> replaceStore() async {
    store = await SessionBackupStore.open(root, secrets);
    bumpStore();
  }

  void bumpStore() {
    final controller = container!.read(storeEpoch.notifier);
    controller.state = controller.state + 1;
  }

  Future<void> dispose() async {
    if (_disposed) return;
    _disposed = true;
    await client.close();
    await rpc.close();
    await account.close();
    await root.delete(recursive: true);
  }
}

Future<void> _until(WidgetTester tester, bool Function() done, String reason) async {
  for (var i = 0; i < 400; i++) {
    if (done()) return;
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 5)));
    await tester.pump(const Duration(milliseconds: 5));
  }
  fail('Did not settle: $reason');
}

Future<void> _frames(WidgetTester tester, [int count = 12]) async {
  for (var i = 0; i < count; i++) {
    await tester.pump(const Duration(milliseconds: 16));
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester,
  _Fixture fixture, {
  String os = 'android',
  bool failNative = false,
  bool pushed = false,
  bool connected = true,
  String deviceId = _deviceId,
  List<RelayHost> hosts = const [_host],
}) async {
  fixture.connected = connected;
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      pushed ? const Scaffold(body: Text('previous')) : const SessionBackupPage(),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        ...fixture.overrides(deviceId: deviceId, hosts: hosts),
      ],
    ),
  );
  fixture.container = ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);
  if (pushed) {
    unawaited(
      tester
          .state<NavigatorState>(find.byType(Navigator))
          .push(MaterialPageRoute<void>(builder: (_) => const SessionBackupPage())),
    );
  }
  await _frames(tester, pushed ? 28 : 12);
  if (!failNative && os == 'android') {
    await _until(tester, () => views.settings != null, 'native settings render');
  }
  return views;
}

String _rowText(NativePageViews views, String id) {
  final Map<String, Object?> row;
  try {
    row = views.settingsRow(id);
  } on StateError {
    return '';
  }
  return '${row['title'] ?? ''}\n${row['detail'] ?? ''}';
}

NativeSettingsData _data(WidgetTester tester) =>
    tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data;

Future<void> _restoreDialog(WidgetTester tester, NativePageViews views) async {
  await views.settingsTap('backup-item-0');
  await _frames(tester);
  await views.actionPick(lookupL10n(AppLocale.zhCN).backupRestore);
  await _until(tester, () => find.byType(AlertDialog).evaluate().isNotEmpty, 'restore confirmation');
}

Future<void> _answer(WidgetTester tester, bool confirm) async {
  final l10n = lookupL10n(AppLocale.zhCN);
  await tester.tap(find.widgetWithText(TextButton, confirm ? l10n.commonConfirm : l10n.commonCancel));
  await _frames(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);
  late _Fixture fixture;

  setUp(() async => fixture = await _Fixture.open());
  tearDown(() async => fixture.dispose());

  testWidgets('native rendering shows host, choices, export, backup details and completed result', (tester) async {
    await tester.runAsync(
      () => fixture.store.saveRestore(
        fixture.pending.completed(const remote.SessionImportResult(sessionId: _restoredId, workspaceAttached: false)),
      ),
    );
    final views = await _pump(tester, fixture);
    expect(find.byType(NativeSessionBackupPage), findsOneWidget);
    expect(views.settings!['title'], zh.backupTitle);
    expect(views.settings!['subtitle'], zh.backupHint);
    expect(views.settingsGroups.singleWhere((g) => g['id'] == 'backup-host')['title'], _host.name);
    expect(views.settingsRow('backup-workspace')['title'], _workspace.title);
    expect(views.settingsRow('backup-session')['title'], zh.backupWorkspace);
    expect(views.settingsRow('backup-save')['title'], zh.backupToPhone);
    expect(views.settingsRow('backup-save')['enabled'], isTrue);
    expect(views.settingsRow('backup-item-0')['title'], _backupTitle);
    expect(_rowText(views, 'backup-item-0'), contains('Backup Host · '));
    expect(_rowText(views, 'backup-item-0'), contains(zh.backupRestoredDetached(_restoredId)));
    expect(views.settings.toString(), isNot(contains(fixture.backup.id)));
    expect(views.settings.toString(), isNot(contains(fixture.backup.sessionId)));
  });

  testWidgets('no connection and no workspace keep the original explanatory rows', (tester) async {
    var views = await _pump(tester, fixture, connected: false);
    expect(_rowText(views, 'backup-connect'), contains(zh.backupConnectHost));
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('backup-save')));
    fixture.workspaces.emit(const []);
    await _frames(tester);
    views = await _pump(tester, fixture);
    expect(_rowText(views, 'backup-no-workspace'), contains(zh.backupNoWorkspace));
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('backup-save')));
  });

  testWidgets('unsupported export/import and empty catalog use native info rows', (tester) async {
    await tester.runAsync(fixture.dispose);
    fixture = (await tester.runAsync(() => _Fixture.open(capabilities: const [])))!;
    var views = await _pump(tester, fixture);
    expect(_rowText(views, 'backup-export-unsupported'), contains(zh.backupExportUnsupported));
    expect(_rowText(views, 'backup-import-unsupported'), contains(zh.backupImportUnsupported));
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('backup-save')));
    await views.settingsTap('backup-item-0');
    await _frames(tester);
    expect(views.actionRows().singleWhere((r) => r['label'] == zh.backupRestore)['enabled'], isFalse);
    expect(views.actionRows().singleWhere((r) => r['label'] == zh.commonDelete)['enabled'], isTrue);
    await tester.runAsync(() async {
      final empty = await SessionBackupStore.open(fixture.root, fixture.secrets);
      await empty.delete(fixture.backup);
      fixture.store = empty;
      fixture.bumpStore();
    });
    await _frames(tester);
    views = await _pump(tester, fixture);
    expect(_rowText(views, 'backup-empty'), contains(zh.backupEmpty));
    expect(views.settingsRows.any((r) => r['id'] == 'backup-item-0'), isFalse);
  });

  testWidgets('workspace and session panels preserve options, selection and reset rules', (tester) async {
    fixture.workspaceItems = const [_workspace, _otherWorkspace];
    final views = await _pump(tester, fixture);
    await views.settingsTap('backup-workspace');
    await _frames(tester);
    expect(views.actionRows().map((r) => r['label']), [_workspace.title, _otherWorkspace.title]);
    expect(views.actionRows().first['selected'], isTrue);
    await views.actionPick(_otherWorkspace.title);
    await _frames(tester);
    expect(views.settingsRow('backup-workspace')['title'], _otherWorkspace.title);

    await views.settingsTap('backup-session');
    await _frames(tester);
    expect(views.actionRows().map((r) => r['label']), [zh.backupWorkspace, 'Source conversation']);
    await views.actionPick('Source conversation');
    await _frames(tester);
    expect(views.settingsRow('backup-session')['title'], 'Source conversation');

    await views.settingsTap('backup-workspace');
    await _frames(tester);
    await views.actionPick(_workspace.title);
    await _frames(tester);
    expect(views.settingsRow('backup-session')['title'], zh.backupWorkspace);
    await views.settingsTap('backup-save');
    await _until(tester, () => fixture.rpc.methods.contains('session.transfer.export.open'), 'workspace export');
    expect(fixture.rpc.calls.first.$2['scope'], {'kind': 'workspace', 'workspaceId': _workspace.workspaceId});
    await _until(tester, () => fixture.store.backups.length == 2, 'workspace export saved');
    await _until(tester, () => !views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'workspace export finished');
  });

  testWidgets('session export uses the selected session and reports progress/cancellation/completion', (tester) async {
    final gate = Completer<void>();
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.export.read') await gate.future;
    };
    final views = await _pump(tester, fixture);
    await views.settingsTap('backup-session');
    await _frames(tester);
    await views.actionPick('Source conversation');
    await _frames(tester);
    await views.settingsTap('backup-save');
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'busy export');
    expect(views.settingsRow('backup-save')['enabled'], isFalse);
    expect(views.settingsRow('backup-item-0')['enabled'], isFalse);
    expect(views.settingsRow('backup-cancel')['enabled'], isTrue);
    await views.settingsTap('backup-cancel');
    gate.complete();
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupCancelled), 'cancelled export');
    expect(fixture.rpc.calls.first.$2['scope'], {'kind': 'session', 'sessionId': 'source-session'});
    expect(fixture.store.backups, hasLength(1));

    fixture.rpc.beforeCall = null;
    await views.settingsTap('backup-save');
    await _until(tester, () => fixture.store.backups.length == 2, 'saved export');
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupSaved(1)), 'saved export message');
    expect(views.settingsRow('backup-item-0')['title'], 'Source conversation');
    expect(views.settingsRow('backup-item-1')['title'], _backupTitle);
  });

  testWidgets('backup failures retain l10n error mapping including storage and unavailable Host', (tester) async {
    final views = await _pump(tester, fixture);
    const code = 'SESSION_TRANSFER_EXPORT_FAILED';
    fixture.rpc.exportFailure = const remote.RemoteRpcException(code, 'failed');
    await views.settingsTap('backup-save');
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupFailed(code)), 'RPC failure');
    fixture.rpc.exportFailure = StateError('BACKUP_HOST_UNAVAILABLE');
    await views.settingsTap('backup-save');
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupFailed('BACKUP_HOST_UNAVAILABLE')),
      'state failure',
    );
    fixture.rpc.exportFailure = const FormatException('broken');
    await views.settingsTap('backup-save');
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupFailed('BACKUP_UNREADABLE')),
      'other failure',
    );
    fixture.rpc.exportFailure = null;
    await tester.runAsync(() => Directory('${fixture.root.path}/catalog.enc.tmp').create());
    await views.settingsTap('backup-save');
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupFailed('BACKUP_STORAGE_ERROR')),
      'storage failure',
    );
  });

  testWidgets('an unapproved relay fingerprint fails before any transfer', (tester) async {
    final views = await _pump(
      tester,
      fixture,
      hosts: const [RelayHost(id: 'host-one', name: 'Backup Host', online: true)],
    );
    await views.settingsTap('backup-save');
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupFailed('BACKUP_HOST_UNAVAILABLE')),
      'unavailable Host',
    );
    expect(fixture.rpc.calls, isEmpty);
  });

  testWidgets('restore confirmation can cancel; committing disables cancel and saves a detached result', (
    tester,
  ) async {
    final gate = Completer<void>();
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.import.commit') await gate.future;
    };
    final views = await _pump(tester, fixture);
    await _restoreDialog(tester, views);
    await _answer(tester, false);
    expect(fixture.rpc.calls, isEmpty);
    expect(fixture.store.restores, isEmpty);

    await _restoreDialog(tester, views);
    await _answer(tester, true);
    await _until(
      tester,
      () =>
          fixture.rpc.methods.contains('session.transfer.import.commit') &&
          views.settingsRows.any((r) => r['id'] == 'backup-cancel' && r['enabled'] == false),
      'committing',
    );
    expect(views.settingsRow('backup-cancel')['enabled'], isFalse);
    expect(views.settingsRow('backup-item-0')['enabled'], isFalse);
    gate.complete();
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupRestoredDetached(_restoredId)),
      'saved restore',
    );
    expect(fixture.rpc.methods, _commitMethods);
    expect(fixture.store.restores.single.pending, isFalse);
    expect(fixture.sessions.refreshes, 1);
  });

  testWidgets('restore cancellation before commit creates no pending record', (tester) async {
    final gate = Completer<void>();
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.import.open') await gate.future;
    };
    final views = await _pump(tester, fixture);
    await _restoreDialog(tester, views);
    await _answer(tester, true);
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'busy import');
    await views.settingsTap('backup-cancel');
    gate.complete();
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupCancelled), 'cancelled import');
    expect(fixture.store.restores, isEmpty);
    expect(fixture.rpc.methods, isNot(contains('session.transfer.import.commit')));
  });

  testWidgets('unknown restore result stays pending and manual status never reimports', (tester) async {
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.import.commit') {
        throw const remote.RemoteRpcException('RPC_TIMEOUT', 'lost', isLocal: true);
      }
    };
    final views = await _pump(tester, fixture);
    await _restoreDialog(tester, views);
    await _answer(tester, true);
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupUnknown), 'unknown outcome');
    final saved = fixture.store.restores.single;
    expect(saved.pending, isTrue);
    expect(saved.batchId, fixture.rpc.calls.first.$2['batchId']);
    expect(saved.requestId, fixture.rpc.calls.last.$2['requestId']);
    fixture.rpc.beforeCall = null;
    fixture.rpc.statusUnknown = true;
    await views.settingsTap('backup-pending-0-check');
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupUnknown), 'unknown status');
    expect(fixture.store.restores.single.toJson(), saved.toJson());
    expect(fixture.rpc.methods.where((m) => m == 'session.transfer.import.commit'), hasLength(1));
    fixture.rpc.statusUnknown = false;
    await views.settingsTap('backup-pending-0-check');
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupRestoredDetached(_restoredId)),
      'manual status completion',
    );
    expect(fixture.rpc.methods, [
      ..._commitMethods,
      'session.transfer.import.status',
      'session.transfer.import.status',
    ]);
  });

  testWidgets('pending partial result, acknowledgement cancellation and confirmation are preserved', (tester) async {
    const id = 'incomplete-session';
    await tester.runAsync(
      () => fixture.store.saveRestore(
        fixture.pending.partialFailure(
          const remote.RemoteRpcException('SESSION_TRANSFER_WRITE_FAILED', 'failed', details: {'sessionId': id}),
        )!,
      ),
    );
    final views = await _pump(tester, fixture);
    expect(_rowText(views, 'backup-pending-0'), contains(zh.backupPartial(id)));
    expect(views.settingsRow('backup-pending-0-check')['enabled'], isTrue);
    await views.settingsTap('backup-pending-0-acknowledge');
    await _frames(tester);
    expect(find.text(zh.backupAcknowledgeConfirm), findsOneWidget);
    await _answer(tester, false);
    expect(fixture.store.restores, hasLength(1));
    await views.settingsTap('backup-pending-0-acknowledge');
    await _frames(tester);
    await _answer(tester, true);
    await _until(tester, () => fixture.store.restores.isEmpty, 'acknowledged restore');
    await _until(tester, () => !views.settingsRows.any((r) => r['id'] == 'backup-pending-0'), 'pending row removed');
    expect(fixture.rpc.calls, isEmpty);
  });

  testWidgets('another device cannot check or bypass the original pending request', (tester) async {
    await tester.runAsync(() => fixture.store.saveRestore(fixture.pending));
    fixture.account.deviceId = 'replacement-device';
    final views = await _pump(tester, fixture, deviceId: 'replacement-device');
    await views.settingsTap('backup-pending-0-check');
    await _until(tester, () => _rowText(views, 'backup-message').contains(zh.backupOriginalDevice), 'device refusal');
    await views.settingsTap('backup-item-0');
    await _frames(tester);
    await views.actionPick(zh.backupRestore);
    await _frames(tester);
    expect(find.byType(AlertDialog), findsNothing);
    expect(_rowText(views, 'backup-message'), contains(zh.backupUnknown));
    expect(fixture.rpc.calls, isEmpty);
  });

  testWidgets('delete confirmation cancellation preserves data and confirmation removes it', (tester) async {
    final views = await _pump(tester, fixture);
    await views.settingsTap('backup-item-0');
    await _frames(tester);
    expect(views.actionRows().last['danger'], isTrue);
    await views.actionPick(zh.commonDelete);
    await _frames(tester);
    expect(find.text(zh.backupDeleteConfirm), findsOneWidget);
    await _answer(tester, false);
    expect(fixture.store.backups, hasLength(1));
    await views.settingsTap('backup-item-0');
    await _frames(tester);
    await views.actionPick(zh.commonDelete);
    await _frames(tester);
    await _answer(tester, true);
    await _until(tester, () => fixture.store.backups.isEmpty, 'deleted backup');
    await _until(tester, () => _rowText(views, 'backup-empty').contains(zh.backupEmpty), 'empty backup row');
  });

  testWidgets('busy rejects duplicate writes and a stale carrier cancels before import', (tester) async {
    await tester.runAsync(
      () => fixture.store.saveRestore(
        BackupRestore(
          backupId: 'unrelated-backup',
          target: _peer,
          workspaceId: _workspace.workspaceId,
          batchId: 'unrelated-batch',
          requestId: 'unrelated-request',
        ),
      ),
    );
    final gate = Completer<void>();
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.export.read') await gate.future;
    };
    final views = await _pump(tester, fixture);
    final oldSave = _data(tester).actions['backup-save']!;
    await views.settingsTap('backup-save');
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'busy');
    expect(views.settingsRow('backup-save')['enabled'], isFalse);
    expect(views.settingsRow('backup-item-0')['enabled'], isFalse);
    expect(views.settingsRow('backup-pending-0-check')['enabled'], isFalse);
    expect(views.settingsRow('backup-pending-0-acknowledge')['enabled'], isFalse);
    await oldSave(true);
    expect(fixture.rpc.methods.where((m) => m == 'session.transfer.export.open'), hasLength(1));
    gate.complete();
    await _until(tester, () => fixture.store.backups.length == 2, 'backup finished');
    await _until(tester, () => views.settingsRow('backup-item-0')['enabled'] == true, 'backup rows re-enabled');
    await views.settingsTap('backup-item-0');
    await _frames(tester);
    await views.actionPick(zh.backupRestore);
    await _frames(tester);
    fixture.carrier.session = null;
    await _answer(tester, true);
    await _until(
      tester,
      () => _rowText(views, 'backup-message').contains(zh.backupCancelled),
      'retired carrier cancellation',
    );
    expect(fixture.rpc.methods, isNot(contains('session.transfer.import.open')));
  });

  testWidgets('host changes including switch-back, connection and store replacement reject old callbacks', (
    tester,
  ) async {
    fixture.workspaceItems = const [_workspace, _otherWorkspace];
    final views = await _pump(tester, fixture);
    await views.settingsTap('backup-workspace');
    await _frames(tester);
    await views.actionPick(_otherWorkspace.title);
    await _frames(tester);
    expect(views.settingsRow('backup-workspace')['title'], _otherWorkspace.title);
    final beforeHost = _data(tester).actions['backup-save']!;
    fixture.host.switchTo(const HostRef.relay('host-two'));
    await _frames(tester);
    fixture.host.switchTo(const HostRef.relay('host-one'));
    await _frames(tester);
    expect(views.settingsRow('backup-workspace')['title'], _workspace.title);
    expect(views.settingsRow('backup-session')['title'], zh.backupWorkspace);
    await beforeHost(true);
    await _frames(tester);
    expect(fixture.rpc.calls, isEmpty);

    await views.settingsTap('backup-workspace');
    await _frames(tester);
    await views.actionPick(_otherWorkspace.title);
    await _frames(tester);
    final beforeConnection = _data(tester).actions['backup-save']!;
    final replacement = HostConnection(
      client: DshClient.withCarrier(
        _Carrier(
          remote.RemoteHostSession(
            rpc: fixture.rpc,
            capabilities: const ['session.transfer.export.v1', 'session.transfer.import.v1'],
          ),
        ),
      ),
      isLocal: false,
      kind: HostKind.relay,
      hostId: _host.id,
    );
    final container = ProviderScope.containerOf(tester.element(find.byType(NativeSettingsPage)), listen: false);
    addTearDown(replacement.client.close);
    container.read(fixture.active.notifier).state = AsyncData(replacement);
    container.read(fixture.live.notifier).state = replacement;
    await _frames(tester);
    expect(views.settingsRow('backup-workspace')['title'], _workspace.title);
    expect(views.settingsRow('backup-session')['title'], zh.backupWorkspace);
    await beforeConnection(true);
    await _frames(tester);
    expect(fixture.rpc.calls, isEmpty);

    await tester.runAsync(fixture.replaceStore);
    await _frames(tester);
    final beforeStore = _data(tester).actions['backup-save']!;
    await tester.runAsync(fixture.replaceStore);
    await _frames(tester);
    await beforeStore(true);
    await _frames(tester);
    expect(fixture.rpc.calls, isEmpty);
  });

  testWidgets('route departure rejects old callbacks and stale confirmations/results', (tester) async {
    final views = await _pump(tester, fixture, pushed: true);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator));
    final oldSave = _data(tester).actions['backup-save']!;
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('next')))));
    await _frames(tester);
    await oldSave(true);
    await _frames(tester);
    expect(fixture.rpc.calls, isEmpty);
    navigator.pop();
    await _frames(tester);
    await oldSave(true);
    await _frames(tester);
    expect(fixture.rpc.calls, isEmpty);

    await views.settingsTap('backup-item-0');
    await _frames(tester);
    await views.actionPick(zh.backupRestore);
    await _frames(tester);
    fixture.host.switchTo(const HostRef.relay('host-two'));
    await _frames(tester);
    await _answer(tester, true);
    expect(fixture.rpc.calls, isEmpty);
    expect(find.byType(AlertDialog), findsOneWidget);
    await _answer(tester, false);
    expect(find.byType(AlertDialog), findsNothing);
  });

  testWidgets('a late commit from a retired generation cannot publish an old result', (tester) async {
    final gate = Completer<void>();
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.import.commit') await gate.future;
    };
    final views = await _pump(tester, fixture);
    await _restoreDialog(tester, views);
    await _answer(tester, true);
    await _until(tester, () => fixture.rpc.methods.contains('session.transfer.import.commit'), 'commit started');
    fixture.host.switchTo(const HostRef.relay('host-two'));
    await _frames(tester);
    gate.complete();
    await _until(tester, () => !views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'old operation finished');
    expect(views.settingsRows.map((r) => r['id']), isNot(contains('backup-message')));
  });

  testWidgets('PopScope blocks busy back navigation and permits it after completion', (tester) async {
    final gate = Completer<void>();
    fixture.rpc.beforeCall = (method) async {
      if (method == 'session.transfer.export.read') await gate.future;
    };
    final views = await _pump(tester, fixture, pushed: true);
    final navigator = tester.state<NavigatorState>(find.byType(Navigator));
    await views.settingsTap('backup-save');
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'busy');
    await navigator.maybePop();
    await _frames(tester);
    expect(find.text('previous'), findsNothing);
    expect(find.byType(NativeSessionBackupPage), findsOneWidget);
    await views.settingsTap('backup-cancel');
    gate.complete();
    await _until(tester, () => !views.settingsRows.any((r) => r['id'] == 'backup-busy'), 'finished');
    await navigator.maybePop();
    await _frames(tester);
    expect(find.text('previous'), findsOneWidget);
  });

  testWidgets('storage loading/error retry and native view retry/cancel stay in place', (tester) async {
    final loading = Completer<SessionBackupStore>();
    fixture.storeLoad = loading.future;
    var views = await _pump(tester, fixture);
    expect(_rowText(views, 'backup-storage-loading'), contains(zh.stateLoading));
    loading.complete(fixture.store);
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-item-0'), 'loaded store');
    final failure = Completer<SessionBackupStore>();
    fixture.storeLoad = failure.future;
    fixture.bumpStore();
    await _until(tester, () => fixture.container!.read(sessionBackupStoreProvider).isLoading, 'store reload started');
    failure.completeError(StateError('BACKUP_KEY_MISSING'));
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-storage-retry'), 'store error');
    expect(_rowText(views, 'backup-storage-retry'), contains(zh.backupStorageFailed));
    fixture.storeLoad = null;
    await views.settingsTap('backup-storage-retry');
    await _until(tester, () => views.settingsRows.any((r) => r['id'] == 'backup-item-0'), 'retried store');

    await tester.pumpWidget(const SizedBox.shrink());
    views = await _pump(tester, fixture, failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _frames(tester, 12);
    expect(views.settings, isNotNull);

    await tester.pumpWidget(const SizedBox.shrink());
    await _pump(tester, fixture, failNative: true, pushed: true);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _frames(tester);
    expect(find.text('previous'), findsOneWidget);
  });

  testWidgets('non-Android keeps the original Flutter page', (tester) async {
    await _pump(tester, fixture, os: 'ios');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(NativeSessionBackupPage), findsNothing);
    expect(find.widgetWithText(ListTile, _backupTitle), findsOneWidget);
    // The large heading and the compact scroll bar share this page title.
    expect(tester.widget<AppPage>(find.byType(AppPage)).title, zh.backupTitle);
  });
}
