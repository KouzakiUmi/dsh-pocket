import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_history_sheet.dart';
import 'package:dsh_app/ui/common/empty_view.dart';
import 'package:dsh_app/ui/common/status_dot.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsTile;
import 'package:dsh_app/ui/shell/drawer/agent_session_list.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

class _Backend extends Notifier<String?> {
  _Backend(this.backend);

  String? backend;

  @override
  String? build() => backend;

  void switchTo(String? next) => state = next;
}

final _backendProvider = NotifierProvider<_Backend, String?>(() => _Backend('claude'));

class _Chat extends AgentChatController {
  _Chat({this.backend = 'claude', this.session});

  String backend;
  AgentLiveSession? session;
  int visit = 0;
  final resumed = <AgentSessionSummary>[];

  @override
  AgentChatView build() => AgentChatView(backendId: backend, conversation: visit, session: session);

  void switchConversation({String? nextBackend, AgentLiveSession? nextSession}) {
    visit++;
    if (nextBackend != null) backend = nextBackend;
    session = nextSession;
    state = build();
  }

  @override
  Future<void> resume(AgentSessionSummary summary, {bool fromRoom = false}) async {
    resumed.add(summary);
  }
}

class _Sessions extends AgentSessionsController {
  _Sessions(this.initial) : super(null);

  AgentSessionsState initial;
  int staleChecks = 0;
  int refreshes = 0;
  void Function(_Sessions self)? onRefresh;

  @override
  AgentSessionsState build() => initial;

  @override
  void refreshIfStale() {
    staleChecks++;
  }

  @override
  Future<void> refresh() async {
    refreshes++;
    onRefresh?.call(this);
  }

  void replace(AgentSessionsState next) => state = next;
}

// `agentBackendSessions` lives on `extension AgentBackendsApi on DshClient`, so a
// subclass override never runs; serve the wire reply through a fake carrier.
class _UnsupportedSessionsCarrier extends DshCarrier {
  final requests = <Map<String, Object?>>[];

  @override
  String get kind => 'test';

  @override
  DshTracer? get tracer => null;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    final request = args['request'] as Map<String, Object?>?;
    if (endpoint == agentBackendsCallEndpoint && request?['op'] == 'sessions') {
      requests.add(Map<String, Object?>.from(request!));
      return const RpcOk({
        'ok': false,
        'error': {'code': 'unsupported', 'message': 'ACP session/list is not advertised'},
      });
    }
    return const RpcOk({'ok': true, 'result': <String, Object?>{}});
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => Completer<DshMuxLink>().future;

  @override
  Future<void> close() async {}
}

final _sampleSessions = [
  AgentSessionSummary(
    id: 'secret-session-1',
    title: '修复导航栏',
    cwd: '/work/app',
    updatedAt: DateTime(2026, 12, 23, 9, 30),
  ),
  AgentSessionSummary(id: 'secret-session-2', title: '', cwd: '/work/native', updatedAt: DateTime(2026, 12, 23, 8, 15)),
];

const _currentSession = AgentLiveSession(
  key: 'claude/secret-session-1',
  backendId: 'claude',
  sessionId: 'secret-session-1',
  cwd: '/work/app',
  status: 'idle',
  title: '修复导航栏',
);

const _runningLive = AgentBackendsSnapshot(
  backends: [],
  live: [
    AgentLiveSession(
      key: 'claude/secret-session-2',
      backendId: 'claude',
      sessionId: 'secret-session-2',
      cwd: '/work/native',
      status: 'running',
    ),
  ],
);

Future<
  ({_Host host, _Backend backend, _Chat chat, _Sessions sessions, int Function() pickedCount})
>
_openSheet(
  WidgetTester tester, {
  AgentSessionsState? initial,
  AgentLiveSession? currentSession = _currentSession,
  AgentBackendsSnapshot? snapshot = _runningLive,
}) async {
  final host = _Host(HostRef.local);
  final backend = _Backend('claude');
  final chat = _Chat(backend: 'claude', session: currentSession);
  final sessions = _Sessions(initial ?? AgentSessionsState(sessions: _sampleSessions, loaded: true));
  var picked = 0;

  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Builder(
        builder: (context) => Scaffold(
          body: TextButton(
            onPressed: () => showAgentHistorySheet(context, label: 'Claude', onPicked: () => picked++),
            child: const Text('open'),
          ),
        ),
      ),
      overrides: [
        activeHostProvider.overrideWith(() => host),
        _backendProvider.overrideWith(() => backend),
        activeAgentBackendProvider.overrideWith((ref) => ref.watch(_backendProvider)),
        activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
        agentBackendsProvider.overrideWith((ref) async => snapshot),
        agentChatProvider.overrideWith(() => chat),
        agentSessionsProvider(null).overrideWith(() => sessions),
      ],
    ),
  );
  await tester.tap(find.text('open'));
  await pumpFrames(tester, 16);
  return (host: host, backend: backend, chat: chat, sessions: sessions, pickedCount: () => picked);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  VoidCallback tapRow(WidgetTester tester, String id) =>
      tester.widget<SettingsTile>(find.byKey(ValueKey(id))).onTap!;

  testWidgets('cached history shows running sessions and opens one conversation per selection', (
    tester,
  ) async {
    final harness = await _openSheet(tester);
    expect(harness.sessions.staleChecks, 1);
    expect(find.byType(SettingsTile), findsNWidgets(2));
    expect(find.byType(StatusDot), findsOneWidget);
    expect(find.text('修复导航栏'), findsOneWidget);
    expect(find.text(zh.commonNewChat), findsOneWidget);
    expect(find.textContaining('secret-session-'), findsNothing);
    final pick = tapRow(tester, 'secret-session-2');
    pick();
    pick();
    await pumpFrames(tester, 16);

    expect(harness.chat.resumed.map((s) => s.id), ['secret-session-2']);
    expect(harness.pickedCount(), 1);
  });

  testWidgets('history preserves loading, empty, failed retry and cached rows on failed refresh', (tester) async {
    await _openSheet(
      tester,
      initial: const AgentSessionsState(loaded: false, refreshing: true),
      currentSession: null,
    );
    expect(find.byType(AgentSessionSkeleton), findsOneWidget);

    await tester.pumpWidget(const SizedBox.shrink());
    await _openSheet(tester, initial: const AgentSessionsState(loaded: true), currentSession: null);
    expect(find.text(zh.agentBackendHistoryEmpty), findsOneWidget);

    await tester.pumpWidget(const SizedBox.shrink());
    final failed = await _openSheet(
      tester,
      initial: const AgentSessionsState(loaded: false, failed: true),
      currentSession: null,
    );
    expect(find.byType(EmptyView), findsOneWidget);
    expect(find.text(zh.agentBackendHistoryFailed), findsOneWidget);

    failed.sessions.onRefresh = (self) {
      self.replace(AgentSessionsState(sessions: _sampleSessions, loaded: true));
    };
    await tester.tap(find.text(zh.commonRetry));
    await pumpFrames(tester);
    expect(failed.sessions.refreshes, 1);
    expect(find.byType(SettingsTile), findsNWidgets(2));

    await tester.pumpWidget(const SizedBox.shrink());
    final cachedFail = await _openSheet(
      tester,
      initial: AgentSessionsState(sessions: _sampleSessions, loaded: true, failed: true),
    );
    expect(find.byType(SettingsTile), findsNWidgets(2));
    await tester.tap(find.byKey(const ValueKey('secret-session-2')));
    await pumpFrames(tester, 16);
    expect(cachedFail.chat.resumed.map((s) => s.id), ['secret-session-2']);
  });

  testWidgets('late clicks after host, backend, conversation or list replacement are ignored', (tester) async {
    // Host switch (including round-trip back to the original host).
    final hostCase = await _openSheet(tester);
    final pickHost = tapRow(tester, 'secret-session-1');
    hostCase.host.switchTo(const HostRef.ssh('other'));
    hostCase.host.switchTo(HostRef.local);
    await pumpFrames(tester);
    expect(find.text(zh.engineSecretTargetChanged), findsOneWidget);
    pickHost();
    expect(hostCase.chat.resumed, isEmpty);
    expect(hostCase.pickedCount(), 0);

    // Backend switch.
    await tester.pumpWidget(const SizedBox.shrink());
    final backendCase = await _openSheet(tester);
    final pickBackend = tapRow(tester, 'secret-session-1');
    backendCase.backend.switchTo('codex');
    await pumpFrames(tester);
    pickBackend();
    expect(backendCase.chat.resumed, isEmpty);
    expect(backendCase.pickedCount(), 0);

    // Conversation switch on the same host and backend.
    await tester.pumpWidget(const SizedBox.shrink());
    final chatCase = await _openSheet(tester);
    final pickChat = tapRow(tester, 'secret-session-2');
    chatCase.chat.switchConversation(
      nextSession: const AgentLiveSession(
        key: 'claude/other-session',
        backendId: 'claude',
        sessionId: 'other-session',
        cwd: '/work/app',
        status: 'idle',
      ),
    );
    await pumpFrames(tester);
    pickChat();
    expect(chatCase.chat.resumed, isEmpty);
    expect(chatCase.pickedCount(), 0);

    // Same visible labels and length, different session IDs.
    await tester.pumpWidget(const SizedBox.shrink());
    final listCase = await _openSheet(
      tester,
      currentSession: null,
      initial: const AgentSessionsState(
        sessions: [
          AgentSessionSummary(id: 'id-a', title: '相同标题', cwd: '/work'),
          AgentSessionSummary(id: 'id-b', title: '相同标题', cwd: '/work'),
        ],
        loaded: true,
      ),
    );
    final pickOld = tapRow(tester, 'id-a');
    listCase.sessions.replace(
      const AgentSessionsState(
        sessions: [
          AgentSessionSummary(id: 'id-c', title: '相同标题', cwd: '/work'),
          AgentSessionSummary(id: 'id-d', title: '相同标题', cwd: '/work'),
        ],
        loaded: true,
      ),
    );
    await pumpFrames(tester);
    pickOld();
    expect(listCase.chat.resumed, isEmpty);
    expect(listCase.pickedCount(), 0);
  });

  test('agent-backends/unsupported maps to unsupported session state rather than failed or empty', () async {
    final carrier = _UnsupportedSessionsCarrier();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    final container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => _Host(HostRef.ssh('pc-history-unsupported'))),
        activeAgentBackendProvider.overrideWith((ref) => 'acp:kiro'),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(
            HostConnection(client: client, isLocal: false, kind: HostKind.ssh, hostId: 'pc-history-unsupported'),
          ),
        ),
      ],
    );
    addTearDown(container.dispose);
    final sub = container.listen(agentSessionsProvider(null), (_, _) {});
    addTearDown(sub.close);
    await container.read(agentSessionsProvider(null).notifier).refresh();
    expect(carrier.requests, hasLength(1));
    expect(carrier.requests.single['backend'], 'acp:kiro');
    final state = container.read(agentSessionsProvider(null));
    expect(state.unsupported, isTrue);
    expect(state.failed, isFalse);
    expect(state.loaded, isTrue);
    expect(state.sessions, isEmpty);
  });

  test('session summary without updatedAt or with 0 never renders 1970', () {
    for (final raw in [null, 0]) {
      final summary = AgentSessionSummary.fromJson({
        'id': 's1',
        'title': 'Untimed',
        'cwd': '/work/project',
        if (raw != null) 'updatedAt': raw,
      });
      expect(summary.updatedAt, isNull);
      final detail = agentSessionDetail(summary, path: true);
      expect(detail, isNot(contains('1970')));
      expect(detail, contains('/work/project'));
    }
    final dated = AgentSessionSummary.fromJson({
      'id': 's2',
      'cwd': '/work',
      'updatedAt': DateTime(2026, 12, 24, 10).millisecondsSinceEpoch,
    });
    expect(dated.updatedAt, isNotNull);
    expect(agentSessionDetail(dated), contains(':'));
  });

  testWidgets('unsupported session list shows a dedicated explanation', (tester) async {
    const state = AgentSessionsState(loaded: true, unsupported: true);
    await _openSheet(tester, currentSession: null, snapshot: null, initial: state);
    expect(find.text(zh.agentBackendHistoryUnsupported), findsOneWidget);
    expect(find.text(zh.agentBackendHistoryEmpty), findsNothing);
    expect(find.text(zh.agentBackendHistoryFailed), findsNothing);
  });
}
