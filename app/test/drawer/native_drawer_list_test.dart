import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/bots_state.dart';
import 'package:dsh_app/state/drawer_view_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/session_attention_state.dart';
import 'package:dsh_app/state/session_created_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_app/ui/bots/bots_page.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/shell/drawer/drawer_list.dart';
import 'package:dsh_app/ui/shell/drawer/session_tile.dart';
import 'package:dsh_app/ui/shell/drawer_drag.dart';
import 'package:dsh_app/ui/shell/sessions_drawer.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart' show loadTestFonts, pumpFrames;
import '../shell/golden_harness.dart';
import 'support.dart' show FixedPending;

class _Views {
  _Views() {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      expect(type, anyOf('dsh/native/session_list', 'dsh/native/action_panel', 'dsh/native/composer_strip'));
      final id = args['id'] as int;
      final channel = MethodChannel('$type/$id');
      final view = _ViewEntry(type, id, channel);
      all.add(view);
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        if (failList && type == 'dsh/native/session_list') {
          throw PlatformException(code: 'render_failure');
        }
        view.model = Map<String, Object?>.from(render.arguments as Map);
        view.renders.add(view.model!);
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return id;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
    });
  }

  final TestDefaultBinaryMessenger messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final List<_ViewEntry> all = [];
  bool failList = false;
  int _seq = 0;

  List<_ViewEntry> get lists => [
    for (final e in all)
      if (e.type == 'dsh/native/session_list') e,
  ];
  _ViewEntry get list => lists.last;
  List<_ViewEntry> get panels => [
    for (final e in all)
      if (e.type == 'dsh/native/action_panel') e,
  ];

  Future<void> send(
    WidgetTester tester,
    _ViewEntry target,
    String method, {
    int? index,
    int? key,
    int? revision,
    int? event,
    int? epoch,
  }) async {
    final model = target.model!;
    final rows = model['rows'] as List? ?? const [];
    final e = event ?? ++_seq;
    if (event != null && event > _seq) _seq = event;
    final row = index != null && index >= 0 && index < rows.length ? rows[index] as Map : null;
    final args = <String, Object?>{
      'viewEpoch': epoch ?? model['viewEpoch'],
      'revision': revision ?? model['revision'],
      'event': e,
      'index': index,
      'key': key ?? row?['key'],
    };
    await messenger.handlePlatformMessage(
      target.channel.name,
      target.channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await tester.pump();
  }
}

class _ViewEntry {
  _ViewEntry(this.type, this.id, this.channel);
  final String type;
  final int id;
  final MethodChannel channel;
  Map<String, Object?>? model;
  final List<Map<String, Object?>> renders = [];
}

class _FixedView extends DrawerViewController {
  _FixedView(DrawerView initial) : _initial = initial;

  final DrawerView _initial;

  @override
  DrawerView build() => _initial;

  @override
  Future<void> toggleCollapsed(String id) async {
    state = state.copyWith(
      folders: [
        for (final f in state.folders)
          if (f.id == id) f.copyWith(collapsed: !f.collapsed) else f,
      ],
    );
  }
}

class _FixedWorkspaces extends WorkspacesController {
  _FixedWorkspaces(List<String> pinned) : _pinned = List<String>.of(pinned);

  List<String> _pinned;

  @override
  WorkspacesState build() => WorkspacesState(status: WorkspacesStatus.ready, pinnedSessionIds: _pinned);

  void setPinned(List<String> next) {
    _pinned = List<String>.of(next);
    state = WorkspacesState(status: WorkspacesStatus.ready, pinnedSessionIds: _pinned);
  }
}

class _Created extends SessionCreatedController {
  final List<List<String>> ensured = [];

  @override
  Map<String, DateTime> build() => const {};

  @override
  void ensure(Iterable<String> ids) => ensured.add(ids.toList());
}

class _ReadyBot extends DsBotController {
  @override
  DsBotStatus build() => const DsBotStatus(availability: DsBotAvailability.ready, team: DsBotTeam(revision: 1));
}

class _Inbox extends DsBotInboxController {
  _Inbox(this.value);

  final DsBotInbox value;

  @override
  DsBotInbox build() => value;
}

SessionSummary _s(String id, String title, DateTime at, {bool running = false}) => SessionSummary(
  sessionId: id,
  updatedAt: at,
  running: running,
  blank: false,
  agentAvailable: running,
  projections: SessionProjections(1, {'title': title}),
);

class _Env {
  _Env(List<SessionSummary> initial) : sessions = List<SessionSummary>.of(initial);

  List<SessionSummary> sessions;
  List<SessionSummary> bots = const [];
  List<String> pinned = const [];
  DrawerView view = const DrawerView(loaded: true);
  bool readOnly = false;
  Map<String, PendingKind> pending = const {};
  Set<String> unread = const {};
  String? currentId;
  bool inboxCreated = false;
  late final _FixedView viewCtrl;
  late final _FixedWorkspaces wsCtrl;
  final createdCtrl = _Created();
  final inboxCtrl = _Inbox(const DsBotInbox(unread: {'bot-room': 4}));

  void initControllers() {
    viewCtrl = _FixedView(view);
    wsCtrl = _FixedWorkspaces(pinned);
    inboxCreated = true;
  }

  DrawerScope get scope => DrawerScope(sessions: sessions, bots: bots, scoped: false, readOnly: readOnly);

  List<Override> overrides({String os = 'android', List<Override> extra = const []}) => [
    operatingSystemProvider.overrideWithValue(os),
    drawerScopeProvider.overrideWithValue(scope),
    drawerViewProvider.overrideWith(() => viewCtrl),
    workspacesProvider.overrideWith(() => wsCtrl),
    currentSessionProvider.overrideWith(() => FakeCurrentSession(currentId)),
    pendingInteractionsProvider.overrideWith(() => FixedPending(pending)),
    unreadSessionIdsProvider.overrideWithValue(unread),
    sessionCreatedProvider.overrideWith(() => createdCtrl),
    sessionsProvider.overrideWith(() => FakeSessions(sessions)),
    readListIdentityProvider.overrideWithValue(const ReadListIdentity('native-drawer-test')),
    dsBotProvider.overrideWith(_ReadyBot.new),
    dsBotInboxProvider.overrideWith(() => inboxCtrl),
    ...extra,
  ];

  Future<void> pumpList(
    WidgetTester tester, {
    String os = 'android',
    Widget? leading,
    DrawerLeadingModel? nativeLeading,
    VoidCallback? onLeadingTap,
    ValueChanged<String>? onOpen,
    void Function(SessionSummary)? onLongPress,
    VoidCallback? onNewChat,
    List<Override> extra = const [],
    Widget Function(Widget child)? wrap,
  }) async {
    if (!inboxCreated) initControllers();
    Widget child = DrawerConversationList(
      now: sampleNow,
      readOnly: readOnly,
      onOpen: onOpen ?? (_) {},
      onLongPress: onLongPress ?? (_) {},
      onNewChat: onNewChat,
      leading: leading,
      nativeLeading: nativeLeading,
      onLeadingTap: onLeadingTap,
    );
    if (wrap != null) child = wrap(child);
    await tester.pumpWidget(
      goldenApp(
        brightness: Brightness.light,
        overrides: overrides(os: os, extra: extra),
        home: Scaffold(
          body: Center(child: SizedBox(width: 320, height: 480, child: child)),
        ),
      ),
    );
    await tester.pump();
    await pumpFrames(tester, 3);
  }
}

List<Map> _rows(Map model) => [for (final r in model['rows'] as List) r as Map];

int _indexOfTitle(Map model, String title) => _rows(model).indexWhere((r) => r['title'] == title);

void main() {
  setUpAll(loadTestFonts);

  setUp(() {
    SharedPreferences.setMockInitialValues({});
  });

  final now = sampleNow;

  testWidgets('Android renders one native list model with folders, pins, day groups and markers, no IDs', (
    tester,
  ) async {
    final env = _Env([
      _s('id-alpha-1', 'Pinned Top', now.subtract(const Duration(minutes: 1))),
      _s('id-beta-2', 'Folder Pinned', now.subtract(const Duration(minutes: 2))),
      _s('id-gamma-3', 'Folder Member', now.subtract(const Duration(minutes: 3))),
      _s('id-delta-4', 'Hidden Collapsed', now.subtract(const Duration(minutes: 4))),
      _s('id-eps-5', 'Today Unread', now.subtract(const Duration(hours: 2))),
    ]);
    env.pinned = const ['id-alpha-1', 'id-beta-2'];
    env.currentId = 'id-eps-5';
    env.pending = const {'id-gamma-3': PendingKind.question};
    env.unread = const {'id-eps-5', 'id-delta-4'};
    env.view = const DrawerView(
      loaded: true,
      folders: [
        DrawerFolder(id: 'folder-secret-1', name: 'Work', tint: 2, sessionIds: ['id-beta-2', 'id-gamma-3']),
        DrawerFolder(id: 'folder-secret-2', name: 'Lab', emoji: '🧪', collapsed: true, sessionIds: ['id-delta-4']),
      ],
    );
    final views = _Views();
    await env.pumpList(tester);

    expect(find.byType(NativePanelHost), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ListView), findsNothing);
    expect(find.byType(SessionTile), findsNothing);

    final model = views.list.model!;
    final rows = _rows(model);
    expect(rows.map((r) => r['kind']), [
      'header', // pinned label
      'session', // s-alpha pinned top
      'header', // folders label
      'folder', // Work open
      'session', // beta folder pinned
      'session', // gamma pending question
      'folder', // Lab collapsed emoji
      'header', // today
      'session', // eps today current+unread
    ]);
    expect(rows[0]['title'], isNotEmpty);
    expect(rows[1]['pinned'], isFalse); // top-level pin is carried by the label
    expect(rows[1]['canLongPress'], isTrue);
    final work = rows[3];
    expect(work['open'], isTrue);
    expect(work['count'], 2);
    expect(work['emoji'], isNull);
    expect(rows[4]['pinned'], isTrue);
    expect(rows[4]['indent'], 30.0);
    expect(rows[5]['pending'], appL10n.stateQuestionPending);
    expect(rows[6]['emoji'], '🧪');
    expect(rows[6]['open'], isFalse);
    expect(rows.last['highlighted'], isTrue);
    expect(rows.last['bold'], isTrue);
    expect(rows.last['unread'], isTrue);
    expect(rows.last['pending'], isNull);
    expect(_indexOfTitle(model, 'Hidden Collapsed'), -1);

    final encoded = jsonEncode(model);
    for (final id in [
      'id-alpha-1',
      'id-beta-2',
      'id-gamma-3',
      'id-delta-4',
      'id-eps-5',
      'folder-secret-1',
      'folder-secret-2',
    ]) {
      expect(encoded.contains(id), isFalse, reason: 'ID leaked to native model: $id');
    }
    for (final row in rows) {
      expect(row['key'], isA<int>());
      expect(row.containsKey('sessionId'), isFalse);
      expect(row.containsKey('folderId'), isFalse);
    }
    final host = tester.widget<NativePanelHost>(find.byType(NativePanelHost));
    expect(host.longPress, isTrue);
    expect(host.eagerGestures, isFalse);
    expect(host.inlineRetry, isFalse);
    expect(views.list.model!['rows'], hasLength(rows.length));
  });

  testWidgets('non-Android keeps Flutter ListView and arbitrary leading widget', (tester) async {
    final env = _Env([_s('id-ios-1', 'IOS One', now), _s('id-ios-2', 'IOS Two', now)]);
    final views = _Views();
    await env.pumpList(
      tester,
      os: 'ios',
      leading: const Text('CUSTOM-FLUTTER-LEADING'),
      nativeLeading: const DrawerLeadingModel(title: 'Native Lead', semanticsLabel: 'Native Lead'),
    );
    expect(views.all, isEmpty);
    expect(find.byType(ListView), findsOneWidget);
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.text('CUSTOM-FLUTTER-LEADING'), findsOneWidget);
    expect(find.byType(SessionTile), findsNWidgets(2));
  });

  testWidgets('showBots=true on DrawerSessionList renders native leading row and opens BotsPage once', (tester) async {
    final botSession = _s('id-bot-owned', 'Bot room', now, running: true);
    final env = _Env([botSession, _s('id-human-1', 'Human chat', now.subtract(const Duration(minutes: 1)))]);
    env.bots = [botSession];
    env.sessions = [env.sessions[1]]; // DrawerScope normally excludes bot-owned sessions
    env.pinned = const [];
    env.initControllers();
    final views = _Views();
    var closed = 0;

    await tester.pumpWidget(
      goldenApp(
        brightness: Brightness.light,
        overrides: env.overrides(
          extra: [
            dsBotOwnedSessionsProvider.overrideWithValue(const {'id-bot-owned'}),
          ],
        ),
        home: Scaffold(
          body: SizedBox(width: 320, height: 600, child: DrawerSessionList(onClose: () => closed++)),
        ),
      ),
    );
    await tester.pump();
    await pumpFrames(tester, 5);

    expect(views.lists, isNotEmpty);
    expect(find.byType(DsBotDrawerRow), findsNothing);
    final model = views.list.model!;
    final first = _rows(model).first;
    expect(first['kind'], 'leading');
    expect(first['title'], 'DS Bot');
    expect(first['running'], isTrue);
    expect(first['unreadCount'], 4);
    expect(jsonEncode(model).contains('id-bot-owned'), isFalse);

    final leadingIndex = 0;
    await views.send(tester, views.list, 'tap', index: leadingIndex, event: 1);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds: 2));
    expect(find.byType(BotsPage), findsOneWidget);
    await views.send(tester, views.list, 'tap', index: 0, event: 2);
    await tester.pump(const Duration(seconds: 2));
    expect(find.byType(BotsPage), findsOneWidget);
    expect(closed, 1);
  });

  testWidgets('tap, long press and multi-select toggle each fire once and ignore duplicates', (tester) async {
    final a = _s('id-a-100', 'Chat A', now.subtract(const Duration(minutes: 2)));
    final b = _s('id-b-200', 'Chat B', now.subtract(const Duration(minutes: 1)));
    final env = _Env([b, a]);
    final opened = <String>[];
    final held = <String>[];
    final views = _Views();
    await env.pumpList(tester, onOpen: opened.add, onLongPress: (s) => held.add(s.sessionId));

    var model = views.list.model!;
    var ia = _indexOfTitle(model, 'Chat A');
    var ib = _indexOfTitle(model, 'Chat B');
    final rev = model['revision'] as int;

    await views.send(tester, views.list, 'tap', index: ia, event: 10);
    await views.send(tester, views.list, 'tap', index: ia, event: 10);
    await views.send(tester, views.list, 'tap', index: ia, revision: rev - 1, event: 11);
    await views.send(tester, views.list, 'tap', index: -1, event: 12);
    await views.send(tester, views.list, 'tap', index: ib, key: 99999, event: 13);
    expect(opened, ['id-a-100']);

    await views.send(tester, views.list, 'longPress', index: ib, event: 14);
    await views.send(tester, views.list, 'longPress', index: ib, event: 14);
    expect(held, ['id-b-200']);

    final container = ProviderScope.containerOf(tester.element(find.byType(DrawerConversationList)));
    container.read(drawerSelectionProvider.notifier).start('id-a-100');
    await tester.pump();
    model = views.list.model!;
    expect(_rows(model).firstWhere((r) => r['title'] == 'Chat A')['selecting'], isTrue);
    ia = _indexOfTitle(model, 'Chat A');
    ib = _indexOfTitle(model, 'Chat B');
    await views.send(tester, views.list, 'tap', index: ib, event: 20);
    expect(container.read(drawerSelectionProvider), {'id-a-100', 'id-b-200'});
    expect(opened, ['id-a-100']);
    await views.send(tester, views.list, 'longPress', index: ia, event: 21);
    expect(container.read(drawerSelectionProvider), {'id-b-200'});
    expect(held, ['id-b-200']);
  });

  testWidgets('folder tap toggles once; folder long press runs folderActionsFlow once', (tester) async {
    final env = _Env([_s('id-fm-1', 'Member', now.subtract(const Duration(minutes: 1)))]);
    env.view = const DrawerView(
      loaded: true,
      folders: [
        DrawerFolder(id: 'fold-toggle', name: 'FolderX', sessionIds: ['id-fm-1']),
      ],
    );
    final views = _Views();
    await env.pumpList(tester);

    var model = views.list.model!;
    var fi = _indexOfTitle(model, 'FolderX');
    await views.send(tester, views.list, 'tap', index: fi, event: 1);
    await tester.pump();
    expect(env.viewCtrl.state.byId('fold-toggle')!.collapsed, isTrue);
    expect(_indexOfTitle(views.list.model!, 'Member'), -1);

    // Same event replay must not toggle back.
    await views.send(tester, views.list, 'tap', index: fi, event: 1);
    await tester.pump();
    expect(env.viewCtrl.state.byId('fold-toggle')!.collapsed, isTrue);

    model = views.list.model!;
    fi = _indexOfTitle(model, 'FolderX');
    await views.send(tester, views.list, 'tap', index: fi, event: 2);
    await tester.pump();
    expect(env.viewCtrl.state.byId('fold-toggle')!.collapsed, isFalse);

    model = views.list.model!;
    fi = _indexOfTitle(model, 'FolderX');
    await views.send(tester, views.list, 'longPress', index: fi, event: 3);
    await tester.pumpAndSettle();
    expect(views.panels, hasLength(1));
    expect(views.panels.single.model!['title'], 'FolderX');
    // Second delivery after the sheet opened must not open another sheet.
    await views.send(tester, views.list, 'longPress', index: fi, event: 4);
    await tester.pumpAndSettle();
    expect(views.panels, hasLength(1));

    final ctx = tester.element(find.byType(DrawerConversationList));
    Navigator.of(ctx).pop();
    await tester.pumpAndSettle();
    expect(find.byType(DrawerConversationList), findsOneWidget);
  });

  testWidgets('readOnly disables stale and current session/folder long press and hides markers', (tester) async {
    final s = _s('id-ro-1', 'ReadOnlyOne', now, running: true);
    final env = _Env([s])
      ..view = const DrawerView(
        loaded: true,
        folders: [
          DrawerFolder(id: 'ro-fold', name: 'ROFolder', sessionIds: ['id-ro-1']),
        ],
      )
      ..pending = const {'id-ro-1': PendingKind.approval}
      ..unread = const {'id-ro-1'};
    final held = <String>[];
    final opened = <String>[];
    final views = _Views();
    await env.pumpList(tester, onLongPress: (s) => held.add(s.sessionId), onOpen: opened.add);

    final beforeModel = views.list.model!;
    final beforeRow = _rows(beforeModel).firstWhere((r) => r['title'] == 'ReadOnlyOne');
    expect(beforeRow['pending'], appL10n.stateCordisPending);
    expect(beforeRow['unread'], isTrue);
    final roSessionIndex = _indexOfTitle(beforeModel, 'ReadOnlyOne');
    final oldRevision = beforeModel['revision'] as int;

    env.readOnly = true;
    await env.pumpList(tester, onLongPress: (s) => held.add(s.sessionId), onOpen: opened.add);
    final model = views.list.model!;
    final rows = _rows(model);
    final sessionRow = rows.firstWhere((r) => r['title'] == 'ReadOnlyOne');
    final folderRow = rows.firstWhere((r) => r['kind'] == 'folder');
    expect(sessionRow['canLongPress'], isFalse);
    expect(folderRow['canLongPress'], isFalse);
    expect(sessionRow['unread'], isFalse);
    expect(sessionRow['pending'], isNull);

    final si = _indexOfTitle(model, 'ReadOnlyOne');
    final fi = _indexOfTitle(model, 'ROFolder');
    // Old revision long press after switching readOnly is rejected.
    await views.send(tester, views.list, 'longPress', index: si, revision: oldRevision, event: 1);
    // Even a fresh event matching current revision is rejected in readOnly.
    await views.send(tester, views.list, 'longPress', index: si, event: 2);
    await views.send(tester, views.list, 'longPress', index: fi, event: 3);
    await tester.pumpAndSettle();
    expect(held, isEmpty);
    expect(views.panels, isEmpty);
    expect(roSessionIndex, greaterThanOrEqualTo(0));

    // Taps still open conversations in readOnly (same as Flutter).
    await views.send(tester, views.list, 'tap', index: si, event: 4);
    expect(opened, ['id-ro-1']);
  });

  testWidgets('stale revision/index and same-ID replacement cannot target moved or new sessions', (tester) async {
    final s1 = _s('id-move-1', 'MoveOne', now.subtract(const Duration(minutes: 5)));
    final s2 = _s('id-move-2', 'MoveTwo', now.subtract(const Duration(minutes: 1)));
    final env = _Env([s1, s2]); // s2 sorts first by updatedAt
    final opened = <String>[];
    final views = _Views();
    await env.pumpList(tester, onOpen: opened.add);

    final first = views.list.model!;
    final firstRows = _rows(first);
    final s1Index = _indexOfTitle(first, 'MoveOne');
    final s1Row = firstRows[s1Index];
    final oldRevision = first['revision'] as int;

    // Reorder: s1 becomes newest and moves to a different index.
    env.sessions = [_s('id-move-1', 'MoveOne', now.add(const Duration(minutes: 1))), s2];
    // Note: s1 replacement instance is at env.sessions[0], but updatedAt changes sort order too.
    await env.pumpList(tester, onOpen: opened.add);
    final moved = views.list.model!;
    expect(moved['revision'], isNot(oldRevision));
    await views.send(
      tester,
      views.list,
      'tap',
      index: s1Index,
      key: s1Row['key'] as int,
      revision: oldRevision,
      event: 1,
    );
    expect(opened, isEmpty);

    // Fresh revision and current index/key targets the expected session.
    final newIndex = _indexOfTitle(moved, 'MoveOne');
    await views.send(tester, views.list, 'tap', index: newIndex, event: 2);
    expect(opened, ['id-move-1']);

    // Same ID replaced by a distinct SessionSummary instance with identical display fields
    // bumps the revision even though wire display fields are unchanged.
    final replacement = _s(s1.sessionId, 'MoveOne', now.add(const Duration(minutes: 1)));
    final currentBeforeReplacement = views.list.model!;
    env.sessions = [replacement, env.sessions[1]];
    await env.pumpList(tester, onOpen: opened.add);
    expect(views.list.model!['revision'], isNot(currentBeforeReplacement['revision']));
    await views.send(
      tester,
      views.list,
      'tap',
      index: _indexOfTitle(views.list.model!, 'MoveOne'),
      revision: currentBeforeReplacement['revision'] as int,
      event: 3,
    );
    expect(opened, ['id-move-1']);

    // Filter changes also invalidate old indices.
    final container = ProviderScope.containerOf(tester.element(find.byType(DrawerConversationList)));
    final filteredModel = views.list.model!;
    container.read(drawerFilterProvider.notifier).set(DrawerFilter.running);
    await tester.pump();
    await views.send(tester, views.list, 'tap', index: 0, revision: filteredModel['revision'] as int, event: 4);
    expect(opened, ['id-move-1']);
  });

  testWidgets('created sort still calls sessionCreatedProvider.ensure', (tester) async {
    final env = _Env([
      _s('id-cr-1', 'CreatedOne', now.subtract(const Duration(minutes: 2))),
      _s('id-cr-2', 'CreatedTwo', now.subtract(const Duration(minutes: 1))),
    ])..view = const DrawerView(loaded: true, sort: DrawerSort.created);
    final views = _Views();
    await env.pumpList(tester);
    await tester.pump();
    expect(views.lists, isNotEmpty);
    expect(env.createdCtrl.ensured, isNotEmpty);
    final allIds = {for (final list in env.createdCtrl.ensured) ...list};
    expect(allIds, {'id-cr-1', 'id-cr-2'});
  });

  testWidgets('render failure uses NativePanelHost in-place retry and retires old channel', (tester) async {
    final env = _Env([_s('id-retry-1', 'RetryChat', now)]);
    final opened = <String>[];
    final views = _Views();
    await env.pumpList(tester, onOpen: opened.add);
    final oldChannel = views.list.channel;
    final oldModel = views.list.model!;

    // A subsequent failing render switches NativePanelHost to its own retry UI.
    views.failList = true;
    env.unread = const {'id-retry-1'};
    await env.pumpList(tester, onOpen: opened.add);
    expect(find.byKey(const ValueKey('native-drawer-list-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-drawer-list-retry')), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ListView), findsNothing);

    views.failList = false;
    await tester.tap(find.byKey(const ValueKey('native-drawer-list-retry')));
    await tester.pump();
    await pumpFrames(tester, 4);
    expect(find.byKey(const ValueKey('native-drawer-list-error')), findsNothing);
    expect(views.lists.length, greaterThan(1));
    final freshModel = views.list.model!;
    expect(freshModel['viewEpoch'], greaterThan(oldModel['viewEpoch'] as int));

    // Old retired channel taps are ignored; new channel taps work.
    final oldRows = _rows(oldModel);
    final retryIndex = oldRows.indexWhere((r) => r['title'] == 'RetryChat');
    await messengerSend(tester, oldChannel, {
      'viewEpoch': oldModel['viewEpoch'],
      'revision': oldModel['revision'],
      'event': 50,
      'index': retryIndex,
      'key': oldRows[retryIndex]['key'],
    });
    expect(opened, isEmpty);

    final freshRowIndex = _indexOfTitle(freshModel, 'RetryChat');
    await views.send(tester, views.list, 'tap', index: freshRowIndex, event: 60);
    expect(opened, ['id-retry-1']);
  });

  testWidgets('hidden TickerMode keeps State but rejects native actions until shown again', (tester) async {
    final env = _Env([_s('id-hidden-1', 'HiddenChat', now)]);
    final opened = <String>[];
    final views = _Views();
    var enabled = true;
    void Function() toggleTicker = () {};
    await env.pumpList(
      tester,
      onOpen: opened.add,
      wrap: (child) => StatefulBuilder(
        builder: (context, setLocal) {
          toggleTicker = () => setLocal(() => enabled = !enabled);
          return TickerMode(enabled: enabled, child: child);
        },
      ),
    );
    final entry = views.list;
    final index = _indexOfTitle(entry.model!, 'HiddenChat');
    toggleTicker();
    await tester.pump();
    expect(tester.widgetList<NativePanelHost>(find.byType(NativePanelHost)), hasLength(1));
    await views.send(tester, entry, 'tap', index: index, event: 1);
    expect(opened, isEmpty);
    toggleTicker();
    await tester.pump();
    await views.send(tester, entry, 'tap', index: index, event: 2);
    expect(opened, ['id-hidden-1']);
  });

  testWidgets('gesture arena: horizontal drawer swipe is not stolen; vertical is not claimed by drawer', (
    tester,
  ) async {
    final env = _Env(List.generate(12, (i) => _s('id-g-$i', 'Gesture $i', now.subtract(Duration(minutes: i)))));
    final opened = <String>[];
    var dragStarts = 0;
    var dxTotal = 0.0;
    final views = _Views();
    await env.pumpList(
      tester,
      onOpen: opened.add,
      wrap: (child) => RawGestureDetector(
        behavior: HitTestBehavior.deferToChild,
        gestures: {
          DrawerDragRecognizer: GestureRecognizerFactoryWithHandlers<DrawerDragRecognizer>(
            () => DrawerDragRecognizer(
              isOpen: () => true,
              onStart: () => dragStarts++,
              onDelta: (dx) => dxTotal += dx,
              onEnd: (_) {},
            ),
            (r) {},
          ),
        },
        child: child,
      ),
    );

    final android = find.byType(AndroidView);
    expect(android, findsOneWidget);
    final view = tester.widget<AndroidView>(android);
    expect(view.gestureRecognizers!.map((f) => f.type), contains(LongPressGestureRecognizer));
    expect(view.gestureRecognizers!.map((f) => f.type), isNot(contains(EagerGestureRecognizer)));

    final start = tester.getCenter(android);
    final horizontal = await tester.startGesture(start);
    for (var i = 1; i <= 8; i++) {
      await horizontal.moveBy(Offset(-4 * i.toDouble(), 1));
      await tester.pump();
    }
    await horizontal.up();
    await tester.pump();
    expect(dragStarts, 1);
    expect(dxTotal, lessThan(0));
    expect(opened, isEmpty);
    expect(views.lists, isNotEmpty);

    final vertical = await tester.startGesture(start);
    for (var i = 1; i <= 8; i++) {
      await vertical.moveBy(Offset(1, 12.0 * i));
      await tester.pump();
    }
    await vertical.up();
    await tester.pump();
    expect(dragStarts, 1, reason: 'vertical drag must be rejected by DrawerDragRecognizer');
  });

  test('NativeActionPanelPlugin and shared engine register the native drawer list', () {
    final plugin = File(
      'android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeActionPanelPlugin.kt',
    ).readAsStringSync();
    expect(plugin, contains('binding.register("dsh/native/session_list")'));
    expect(plugin, contains('NativeSessionList(context, action)'));
    final engine = File('android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/DshFlutterEngine.kt')
        .readAsStringSync();
    expect(engine, contains('NativeActionPanelPlugin()'));
  });
}

Future<void> messengerSend(WidgetTester tester, MethodChannel channel, Map<String, Object?> args) async {
  await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(MethodCall('tap', args)),
    (_) {},
  );
  await tester.pump();
}
