import 'package:dsh_app/desktop/platform.dart';
import 'package:dsh_app/speech/speech_settings.dart';
import 'package:dsh_app/state/agents_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/header_schedule_state.dart';
import 'package:dsh_app/state/schedule_editor_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/agents/header_agents.dart' show HeaderBack;
import 'package:dsh_app/ui/chat/chat_header.dart';
import 'package:dsh_app/ui/chat/model_sheet.dart' show ModelChip;
import 'package:dsh_app/ui/common/status_dot.dart' show StatusTone;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_client/dsh_client.dart' show ScheduleTask;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support/harness.dart';

const _viewType = 'dsh/native/chat_header';
const _kinds = {'menu', 'back', 'title', 'schedule', 'agents', 'model', 'hive', 'call', 'panel'};
const _retryKey = ValueKey('chat-header-retry');

/// Mock platform-view registry and view-local channels for `dsh/native/chat_header/$id`.
class _HeaderViews {
  void install() {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    _messenger = messenger;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      viewTypes.add(type);
      final id = args['id'];
      if (type == 'dsh/native/settings_page') {
        final settings = MethodChannel('$type/$id');
        messenger.setMockMethodCallHandler(settings, (call) async => null);
        addTearDown(() => messenger.setMockMethodCallHandler(settings, null));
      }
      if (type != _viewType) return id;
      final channel = MethodChannel('$_viewType/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method != 'render') return null;
        final data = Map<Object?, Object?>.from(request.arguments as Map);
        attempted[channel] = data;
        if (fail) throw PlatformException(code: 'render_failure');
        models[channel] = data;
        renderCount++;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return id;
    });
    // Harmless when the widget goes straight to a platform view; answers a capability probe if one is made.
    const base = MethodChannel(_viewType);
    messenger.setMockMethodCallHandler(base, (call) async => call.method == 'available' ? true : null);
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      messenger.setMockMethodCallHandler(base, null);
    });
  }

  late final TestDefaultBinaryMessenger _messenger;
  final viewTypes = <String>[];
  final channels = <MethodChannel>[];
  final models = <MethodChannel, Map<Object?, Object?>>{};
  final attempted = <MethodChannel, Map<Object?, Object?>>{};
  var renderCount = 0;
  var fail = false;
  var _event = 1000;

  MethodChannel get channel => channels.last;

  Map<Object?, Object?> get model => models[channel]!;

  int get revision => model['revision'] as int;

  List<Map<Object?, Object?>> get items => [
    for (final raw in model['items'] as List) Map<Object?, Object?>.from(raw as Map),
  ];

  Map<Object?, Object?>? itemOf(String kind) {
    for (final item in items) {
      if (item['kind'] == kind) return item;
    }
    return null;
  }

  int nextEvent() => ++_event;

  Future<void> send(Map<String, Object?> args, {MethodChannel? target, String method = 'pick'}) {
    final current = target ?? channel;
    return _messenger.handlePlatformMessage(
      current.name,
      current.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
  }

  Future<void> pick(
    String kind, {
    MethodChannel? target,
    int? revision,
    int? event,
    bool longPress = false,
    String method = 'pick',
  }) {
    if (event != null && event > _event) _event = event;
    return send(
      {'kind': kind, 'revision': revision ?? this.revision, 'event': event ?? nextEvent(), 'longPress': longPress},
      target: target,
      method: method,
    );
  }

  void expectValidModel({String? titleText}) {
    expect(revision, isA<int>().having((r) => r, 'revision', greaterThan(0)));
    final list = model['items'];
    expect(list, isA<List>());
    expect(list, isNotEmpty);
    final seen = <String>{};
    for (final item in items) {
      final kind = item['kind'];
      expect(kind, isA<String>());
      expect(_kinds, contains(kind), reason: 'unexpected item kind: $kind');
      expect(seen.add(kind as String), isTrue, reason: 'duplicate kind $kind');
      expect(kind, isNot('newChat'));
      expect(item['enabled'], isA<bool>(), reason: 'enabled of $kind');
      expect(item['label'], isA<String>().having((s) => s.trim(), 'non-blank label', isNotEmpty));
      if (item.containsKey('icon') && item['icon'] != null) expect(item['icon'], isA<int>());
      if (item.containsKey('dot') && item['dot'] != null) expect(item['dot'], isA<int>());
    }
    expect(seen, contains('title'));
    if (titleText != null) expect(itemOf('title')!['text'], titleText);
  }
}

Widget _host(Widget header) => Scaffold(
  body: Align(alignment: Alignment.topCenter, child: header),
);

void main() {
  setUpAll(loadTestFonts);

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    debugDesktop = false;
  });

  tearDown(() {
    debugDesktop = null;
  });

  ProviderContainer containerOf(WidgetTester tester) =>
      ProviderScope.containerOf(tester.element(find.byType(ChatHeader)));

  testWidgets('Android native DSH header sends title, status and items without newChat or default call', (
    tester,
  ) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final harness = ChatHarness(session: 's1');
    var drawer = 0, title = 0, fresh = 0, call = 0;
    await tester.pumpWidget(
      testApp(
        _host(
          ChatHeader(
            title: '修复登录页',
            status: const HeaderStatus(StatusTone.ok, '本机'),
            detail: '工作区 dsh',
            onOpenDrawer: () => drawer++,
            onTitleTap: () => title++,
            onNewChat: () => fresh++,
            onCall: () => call++,
          ),
        ),
        overrides: [
          ...harness.overrides,
          operatingSystemProvider.overrideWithValue('android'),
          headerAgentsProvider.overrideWith((ref, id) => const HeaderAgents(children: 2, running: 1)),
        ],
      ),
    );
    await pumpFrames(tester);

    expect(views.viewTypes, contains(_viewType));
    expect(views.channels, isNotEmpty);
    expect(views.channel.name, startsWith('$_viewType/'));
    views.expectValidModel(titleText: '修复登录页');

    final titleItem = views.itemOf('title')!;
    expect(titleItem['text'], '修复登录页');
    expect(titleItem['label'], contains('修复登录页'));
    expect(titleItem['label'], contains('本机'));
    final statusLine = titleItem['detail'] as String?;
    expect(statusLine, isNotNull);
    expect(statusLine, contains('本机'));
    expect(statusLine, contains('工作区 dsh'));
    expect(statusLine, contains('·'));

    // Top-bar 新对话 is not part of the Android native header; call is opt-in.
    expect(views.itemOf('call'), isNull);
    expect(views.itemOf('newChat'), isNull);
    expect(views.itemOf('menu'), isNotNull);
    expect(find.byKey(const ValueKey('chat-new-chat')), findsNothing);
    expect(find.byKey(const ValueKey('chat-call')), findsNothing);
    expect(find.byKey(const ValueKey('chat-title-pill')), findsNothing);

    await views.pick('menu');
    await pumpFrames(tester, 3);
    expect(drawer, 1);
    await views.pick('title');
    await pumpFrames(tester, 3);
    expect(title, 1);
    await views.pick('newChat');
    await pumpFrames(tester, 3);
    expect(fresh, 0);
    expect(call, 0);
    expect(tester.takeException(), isNull);
  });

  for (final dsh in [true, false]) {
    testWidgets('native call item follows showInChatHeader and pick works (dshSession: $dsh)', (tester) async {
      usePhoneView(tester);
      final views = _HeaderViews()..install();
      final harness = ChatHarness(session: 's1');
      var call = 0, fresh = 0;
      await tester.pumpWidget(
        testApp(
          _host(
            ChatHeader(
              title: dsh ? '普通 DSH 会话' : '外部 Agent 会话',
              status: const HeaderStatus(StatusTone.ok, '本机'),
              dshSession: dsh,
              onOpenDrawer: () {},
              onCall: () => call++,
              onNewChat: () => fresh++,
            ),
          ),
          overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('android')],
        ),
      );
      await pumpFrames(tester);

      views.expectValidModel(titleText: dsh ? '普通 DSH 会话' : '外部 Agent 会话');
      expect(views.itemOf('call'), isNull);
      expect(views.itemOf('newChat'), isNull);
      expect(find.byKey(const ValueKey('chat-new-chat')), findsNothing);

      final container = containerOf(tester);
      await container.read(callSettingsProvider.notifier).edit((saved) => saved.copyWith(showInChatHeader: true));
      await pumpFrames(tester);

      expect(container.read(callSettingsProvider).showInChatHeader, isTrue);
      views.expectValidModel(titleText: dsh ? '普通 DSH 会话' : '外部 Agent 会话');
      final callItem = views.itemOf('call');
      expect(callItem, isNotNull);
      expect(callItem!['enabled'], isTrue);
      expect(views.itemOf('newChat'), isNull);
      expect(find.byKey(const ValueKey('chat-call')), findsNothing);

      await views.pick('call', longPress: true);
      await pumpFrames(tester, 2);
      expect(call, 0, reason: 'call is not a long-press target');

      await views.pick('call');
      await pumpFrames(tester, 3);
      expect(call, 1);
      final shown = views.revision;
      await container.read(callSettingsProvider.notifier).edit((saved) => saved.copyWith(showInChatHeader: false));
      await views.pick('call', revision: shown);
      await pumpFrames(tester);
      expect(views.itemOf('call'), isNull);
      await views.pick('call');
      expect(call, 1, reason: 'A hidden call action is no longer valid');
      expect(fresh, 0);
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('native title model carries status, detail and spoken text', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final harness = ChatHarness(session: 's1');
    final overrides = [...harness.overrides, operatingSystemProvider.overrideWithValue('android')];

    Future<void> show(String? spoken) async {
      await tester.pumpWidget(
        testApp(
          _host(
            ChatHeader(
              title: '数据迁移评审',
              status: HeaderStatus(StatusTone.warn, '等待审批', spoken: spoken),
              detail: '工作区 alpha',
              onOpenDrawer: () {},
              onTitleTap: () {},
            ),
          ),
          overrides: overrides,
        ),
      );
      await pumpFrames(tester);
    }

    await show('有一项删除审批等待处理');
    views.expectValidModel(titleText: '数据迁移评审');
    final spokenTitle = views.itemOf('title')!;
    expect(spokenTitle['text'], '数据迁移评审');
    final detailLine = spokenTitle['detail'] as String?;
    expect(detailLine, isNotNull);
    expect(detailLine, contains('等待审批'));
    expect(detailLine, contains('工作区 alpha'));
    expect(detailLine, contains('·'));
    expect(spokenTitle['label'], contains('数据迁移评审'));
    expect(spokenTitle['label'], contains('有一项删除审批等待处理'));

    await show(null);
    views.expectValidModel(titleText: '数据迁移评审');
    final plainTitle = views.itemOf('title')!;
    expect(plainTitle['label'], contains('数据迁移评审'));
    expect(plainTitle['label'], contains('等待审批'));
    expect(tester.takeException(), isNull);
  });

  testWidgets('stale revision, repeated or bad events, unknown actions and disabled picks never fire', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final harness = ChatHarness(session: 's1');
    final overrides = [...harness.overrides, operatingSystemProvider.overrideWithValue('android')];
    var drawer = 0, title = 0, fresh = 0;

    Future<void> show({String status = '本机', VoidCallback? onOpenDrawer}) async {
      await tester.pumpWidget(
        testApp(
          _host(
            ChatHeader(
              title: '防误触测试',
              status: HeaderStatus(StatusTone.ok, status),
              onOpenDrawer: onOpenDrawer ?? () => drawer++,
              onTitleTap: null,
              onNewChat: () => fresh++,
            ),
          ),
          overrides: overrides,
        ),
      );
      await pumpFrames(tester);
    }

    await show(onOpenDrawer: () => drawer++);
    views.expectValidModel(titleText: '防误触测试');
    final staleRev = views.revision;
    await show(status: '已重连', onOpenDrawer: () => drawer++);
    final currentRev = views.revision;
    expect(currentRev, isNot(staleRev));
    expect(views.itemOf('title')!['enabled'], isFalse);

    // Stale revision even with a brand-new event.
    await views.pick('menu', revision: staleRev, event: views.nextEvent());
    // Non-positive or non-int events and missing fields.
    await views.pick('menu', revision: currentRev, event: 0);
    await views.pick('menu', revision: currentRev, event: -5);
    await views.send({'kind': 'menu', 'revision': currentRev, 'longPress': false});
    await views.send({'kind': 'menu', 'revision': currentRev, 'event': '12', 'longPress': false});
    await views.send({'revision': currentRev, 'event': views.nextEvent(), 'longPress': false});
    // Unknown method and unknown or removed kinds.
    await views.pick('menu', method: 'remove', event: views.nextEvent());
    await views.pick('menu', method: 'open', event: views.nextEvent());
    await views.pick('not-a-kind', event: views.nextEvent());
    await views.pick('newChat', event: views.nextEvent());
    // Long press on non-hive kinds is ignored.
    await views.pick('menu', longPress: true, event: views.nextEvent());
    await views.pick('title', longPress: true, event: views.nextEvent());
    // Disabled title item with a valid-looking envelope.
    await views.pick('title', event: views.nextEvent());
    await pumpFrames(tester, 3);
    expect(drawer, 0);
    expect(title, 0);
    expect(fresh, 0);

    // One valid tap, then replays of the same or an older event.
    await views.pick('menu', event: 500);
    await pumpFrames(tester, 3);
    expect(drawer, 1);
    await views.pick('menu', event: 500);
    await views.pick('menu', event: 499);
    await pumpFrames(tester, 3);
    expect(drawer, 1);
    expect(fresh, 0);

    // Removing the drawer callback disables menu picks too.
    await tester.pumpWidget(
      testApp(
        _host(
          ChatHeader(
            title: '防误触测试',
            status: const HeaderStatus(StatusTone.ok, '已重连'),
            onOpenDrawer: null,
            onTitleTap: null,
          ),
        ),
        overrides: overrides,
      ),
    );
    await pumpFrames(tester);
    expect(views.itemOf('menu')?['enabled'], isFalse);
    await views.pick('menu', event: views.nextEvent());
    await pumpFrames(tester, 3);
    expect(drawer, 1);
    expect(tester.takeException(), isNull);
  });

  testWidgets('switching back target retires picks from the old back item', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final harness = ChatHarness(session: 's1');
    final overrides = [...harness.overrides, operatingSystemProvider.overrideWithValue('android')];
    final events = <String>[];

    Future<void> show(HeaderBack? back) async {
      await tester.pumpWidget(
        testApp(
          _host(
            ChatHeader(
              title: '返回键切换',
              status: const HeaderStatus(StatusTone.ok, '本机'),
              back: back,
              onOpenDrawer: () => events.add('menu'),
            ),
          ),
          overrides: overrides,
        ),
      );
      await pumpFrames(tester);
    }

    await show((label: '上级甲', onTap: () => events.add('back-a')));
    views.expectValidModel(titleText: '返回键切换');
    expect(views.itemOf('back'), isNotNull);
    final firstChannel = views.channel;
    final firstRev = views.revision;

    await show((label: '上级乙', onTap: () => events.add('back-b')));
    final secondChannel = views.channel;
    final secondRev = views.revision;
    expect(secondRev, isNot(firstRev));

    await views.pick('back', target: firstChannel, revision: firstRev, event: views.nextEvent());
    await views.pick('back', revision: firstRev, event: views.nextEvent());
    if (secondChannel != firstChannel) {
      await views.pick('back', target: firstChannel, revision: secondRev, event: views.nextEvent());
    }
    await pumpFrames(tester, 3);
    expect(events, isEmpty);

    await views.pick('back', revision: secondRev, event: views.nextEvent());
    await pumpFrames(tester, 3);
    expect(events, ['back-b']);

    // Switching from back to menu also ignores a late back pick.
    await show(null);
    final menuRev = views.revision;
    await views.pick('back', revision: firstRev, event: views.nextEvent());
    await views.pick('back', revision: menuRev, event: views.nextEvent());
    await pumpFrames(tester, 3);
    expect(events, ['back-b']);
    expect(tester.takeException(), isNull);
  });

  testWidgets('the Android clock opens the conversation schedule directly on its native page', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    const task = ScheduleTask(
      id: 'private-id',
      sessionId: 's1',
      kind: 'every',
      title: '检查构建',
      everySeconds: 7200,
      prompt: 'private instruction',
      active: true,
      record: {},
    );
    await tester.pumpWidget(
      testApp(
        _host(const ChatHeader(title: '会话', status: HeaderStatus(StatusTone.ok, '本机'))),
        overrides: [
          ...ChatHarness(session: 's1').overrides,
          operatingSystemProvider.overrideWithValue('android'),
          sessionSchedulesProvider.overrideWith((ref, key) async => const [task]),
          deviceTimeZoneProvider.overrideWith((ref) async => 'UTC'),
        ],
      ),
    );
    await pumpFrames(tester);
    expect(views.itemOf('schedule')?['label'], contains(task.title));
    await views.pick('schedule');
    await pumpFrames(tester);
    expect(views.viewTypes, contains('dsh/native/settings_page'));
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).title, task.title);
  });

  testWidgets('switching sessions with the same title retires picks from the old session', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final harness = ChatHarness(session: 's1');
    final overrides = [...harness.overrides, operatingSystemProvider.overrideWithValue('android')];
    final taps = <String>[];

    Widget app(String owner) => testApp(
      _host(
        ChatHeader(
          title: '同名会话',
          status: const HeaderStatus(StatusTone.ok, '本机'),
          onOpenDrawer: () => taps.add('menu-$owner'),
          onTitleTap: () => taps.add('title-$owner'),
        ),
      ),
      overrides: overrides,
    );

    await tester.pumpWidget(app('first'));
    await pumpFrames(tester);
    final firstChannel = views.channel;
    final firstRev = views.revision;
    expect(containerOf(tester).read(currentSessionProvider), 's1');

    containerOf(tester).read(currentSessionProvider.notifier).select('s2');
    await tester.pumpWidget(app('second'));
    await pumpFrames(tester);
    expect(containerOf(tester).read(currentSessionProvider), 's2');
    views.expectValidModel(titleText: '同名会话');
    final currentChannel = views.channel;
    final currentRev = views.revision;

    // Old channel and old revision must not reach either session's closure.
    await views.pick('menu', target: firstChannel, revision: firstRev, event: views.nextEvent());
    await views.pick('title', target: firstChannel, revision: firstRev, event: views.nextEvent());
    if (currentChannel != firstChannel) {
      await views.pick('menu', target: firstChannel, revision: currentRev, event: views.nextEvent());
      await views.pick('menu', target: currentChannel, revision: firstRev, event: views.nextEvent());
    }
    await pumpFrames(tester, 3);
    expect(taps, isEmpty);

    await views.pick('menu', target: currentChannel, revision: currentRev, event: views.nextEvent());
    await pumpFrames(tester, 3);
    expect(taps, ['menu-second']);
    expect(tester.takeException(), isNull);
  });

  testWidgets('non-Android keeps the legacy header entries and spoken semantics', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final semantics = tester.ensureSemantics();
    try {
      final harness = ChatHarness(session: 's1');
      var call = 0, fresh = 0;

      await tester.pumpWidget(
        testApp(
          _host(
            ChatHeader(
              title: '旧版顶栏标题',
              status: const HeaderStatus(StatusTone.warn, '等待审批', spoken: '有一项删除审批等待处理'),
              onOpenDrawer: () {},
              onCall: () => call++,
              onNewChat: () => fresh++,
            ),
          ),
          overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('ios')],
        ),
      );
      await pumpFrames(tester);

      expect(views.viewTypes, isNot(contains(_viewType)));
      expect(views.channels, isEmpty);
      expect(find.byKey(const ValueKey('chat-title-pill')), findsOneWidget);
      expect(find.byKey(const ValueKey('chat-new-chat')), findsOneWidget);
      expect(find.byKey(const ValueKey('chat-call')), findsOneWidget);
      expect(find.text('旧版顶栏标题'), findsWidgets);

      final live = find.descendant(
        of: find.byType(ChatHeader),
        matching: find.byWidgetPredicate((w) => w is Semantics && w.properties.liveRegion == true),
      );
      expect(live, findsWidgets);
      expect(tester.getSemantics(live.first).getSemanticsData().label, '有一项删除审批等待处理');

      await tester.tap(find.byKey(const ValueKey('chat-call')));
      await pumpFrames(tester, 3);
      await tester.tap(find.byKey(const ValueKey('chat-new-chat')));
      await pumpFrames(tester, 3);
      expect(call, 1);
      expect(fresh, 1);
      expect(tester.takeException(), isNull);
    } finally {
      semantics.dispose();
    }
  });

  testWidgets('render failure shows chat-header-retry and recovers on a fresh channel', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    views.fail = true;
    final harness = ChatHarness(session: 's1');
    var drawer = 0;

    await tester.pumpWidget(
      testApp(
        _host(
          ChatHeader(title: '重试后恢复', status: const HeaderStatus(StatusTone.ok, '本机'), onOpenDrawer: () => drawer++),
        ),
        overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await pumpFrames(tester, 10);

    final retry = find.byKey(_retryKey);
    expect(retry, findsOneWidget);
    final failedChannel = views.channels.isEmpty ? null : views.channel;
    final failedRev = failedChannel == null ? null : views.attempted[failedChannel]?['revision'] as int?;
    final rendersBefore = views.renderCount;

    views.fail = false;
    await tester.tap(retry);
    await pumpFrames(tester, 12);

    expect(retry, findsNothing);
    expect(views.renderCount, greaterThan(rendersBefore));
    views.expectValidModel(titleText: '重试后恢复');

    final liveChannel = views.channel;
    if (failedChannel != null && failedChannel != liveChannel) {
      await views.pick('menu', target: failedChannel, revision: failedRev, event: views.nextEvent());
      await pumpFrames(tester, 3);
      expect(drawer, 0);
    }
    await views.pick('menu', event: views.nextEvent());
    await pumpFrames(tester, 3);
    expect(drawer, 1);
    expect(tester.takeException(), isNull);
  });

  testWidgets('new-chat native header tolerates a ModelChip trailing without newChat key', (tester) async {
    usePhoneView(tester);
    final views = _HeaderViews()..install();
    final harness = ChatHarness(session: null);

    await tester.pumpWidget(
      testApp(
        _host(
          ChatHeader(
            title: '新对话',
            status: const HeaderStatus(StatusTone.ok, '本机'),
            trailing: ModelChip(selection: testCatalog.defaultSelection, onSelected: (_) {}, grouped: true),
            onOpenDrawer: () {},
          ),
        ),
        overrides: [...harness.overrides, operatingSystemProvider.overrideWithValue('android')],
      ),
    );
    await pumpFrames(tester);

    views.expectValidModel(titleText: '新对话');
    expect(views.itemOf('model')?['enabled'], isTrue);
    expect(views.itemOf('newChat'), isNull);
    expect(find.byKey(const ValueKey('chat-new-chat')), findsNothing);
    expect(tester.takeException(), isNull);
  });
}
