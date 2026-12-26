import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/state/workspaces_state.dart';
import 'package:dsh_app/ui/common/list_page_row.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/common/search_capsule.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/workspace/workspace_switcher.dart';
import 'package:dsh_app/ui/workspace/workspaces_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart'
    show FakeCurrentSession, FakeRuntime, FakeSettings, loadGoldenFonts, runningStatus;
import 'support.dart';

final _testConnectionProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

List<Map<String, Object?>> _maps(Object? value) => [
  for (final item in value as List? ?? const []) Map<String, Object?>.from(item as Map),
];

/// The two existing native viewports used by the workspace UI, on real
/// channels. Tests send the same row/pick calls the Kotlin views send.
class _NativeViews {
  _NativeViews(this.tester) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'];
      expect(type, anyOf('dsh/native/settings_page', 'dsh/native/action_panel'));
      final channel = MethodChannel('$type/${args['id']}');
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        final model = Map<String, Object?>.from(render.arguments as Map);
        if (type == 'dsh/native/settings_page') {
          if (failSettings) throw PlatformException(code: 'render_failure');
          settings = model;
          settingsChannel = channel;
        } else {
          if (failAction) throw PlatformException(code: 'render_failure');
          action = model;
          actionChannel = channel;
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final WidgetTester tester;
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  bool failSettings = false;
  bool failAction = false;
  Map<String, Object?>? settings;
  Map<String, Object?>? action;
  MethodChannel? settingsChannel;
  MethodChannel? actionChannel;

  List<Map<String, Object?>> get settingsGroups => _maps(settings?['groups']);
  List<Map<String, Object?>> get settingsRows => [for (final group in settingsGroups) ..._maps(group['rows'])];
  List<Map<String, Object?>> actionGroups() => _maps(action?['groups']);
  List<Map<String, Object?>> actionRows() => [for (final group in actionGroups()) ..._maps(group['rows'])];
  String workspaceRow(String title) => settingsRows.singleWhere((row) => row['title'] == title)['id'] as String;

  Map<String, Object?> settingsRow(String id) => settingsRows.singleWhere((row) => row['id'] == id);

  Future<void> _emit(MethodChannel channel, String method, Object args) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await engine.flush(tester);
  }

  Future<void> settingsTap(String id) async {
    expect(settingsChannel, isNotNull);
    await _emit(settingsChannel!, 'row', {'viewEpoch': settings!['viewEpoch'], 'id': id, 'value': true});
  }

  Future<void> actionPick(String label, {int? revision, String method = 'pick'}) async {
    expect(actionChannel, isNotNull);
    final groups = actionGroups();
    for (final (groupIndex, group) in groups.indexed) {
      final rows = _maps(group['rows']);
      final index = rows.indexWhere((row) => row['label'] == label);
      if (index >= 0) {
        await _emit(actionChannel!, method, {
          'revision': revision ?? action!['revision'],
          'group': groupIndex,
          'index': index,
        });
        return;
      }
    }
    throw TestFailure('No native action labelled $label in $groups');
  }
}

class _RetryWorkspaces extends WorkspacesController {
  _RetryWorkspaces(this.ready);

  final List<Map<String, Object?>> ready;
  int builds = 0;

  @override
  WorkspacesState build() {
    builds++;
    if (builds == 1) return const WorkspacesState(status: WorkspacesStatus.failed);
    return WorkspacesState(status: WorkspacesStatus.ready, workspaces: ready.map(Workspace.fromJson).toList());
  }
}

List<Override> _dynamicOverrides(FakeWorkspaceHost host, StateProvider<AsyncValue<HostConnection?>> connection) => [
  activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
  localRuntimeProvider.overrideWith(() => FakeRuntime(const LocalRuntimeState(loaded: true, status: runningStatus))),
  settingsProvider.overrideWith(() => FakeSettings(AppSettings(loaded: true, phoneStorage: true))),
  workspacePrefsProvider.overrideWith(() => FixedWorkspacePrefs(const WorkspacePrefs(loaded: true))),
  currentSessionProvider.overrideWith(() => FakeCurrentSession('s2')),
];

Future<void> _pump(WidgetTester tester, Widget home, List<Override> overrides) async {
  await engine.pumpPage(tester, home, overrides: overrides, height: 1000);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
}

Future<void> _openSwitcher(WidgetTester tester) async {
  await tester.tap(find.descendant(of: find.byType(WorkspaceSwitcher), matching: find.byType(InkWell)));
  await engine.flush(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUpAll(loadGoldenFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  tearDown(() => AppLocale.use(AppLocale.zhCN));

  testWidgets('Android overview owns native rows and opens the native workspace actions', (tester) async {
    final host = sampleWorkspaceHost();
    final views = _NativeViews(tester);
    await _pump(tester, const WorkspacesPage(), [
      ...workspaceOverrides(host),
      operatingSystemProvider.overrideWithValue('android'),
    ]);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ListPageCard), findsNothing);
    expect(views.settings, isNotNull);
    expect(views.settings!['title'], zh.remoteWorkspace);
    expect(views.settings!['subtitle'], zh.remoteWorkspaceCount(3));
    expect(
      views.settingsRows.map((row) => row['id']),
      containsAll(['add-workspace', 'workspace-0', 'workspace-1', 'workspace-2']),
    );
    final ids = views.settingsRows.map((row) => row['id']).toList();
    expect(ids.toSet(), hasLength(ids.length));
    expect(views.settingsGroups.map((group) => group['title']), containsAll(['置顶', '个人', '其他']));
    final blog = views.settingsRow(views.workspaceRow('博客'));
    expect(blog['detail'], contains('手机存储'));
    expect(blog['detail'], contains(zh.remoteWorkspaceChatCount(1)));

    await views.settingsTap(views.workspaceRow('dsh-app'));
    expect(views.action, isNotNull);
    expect(views.action!['title'], 'dsh-app');
    expect(views.action!['detail'], contains('~/code/dsh-app'));
    expect(views.action!['detail'], contains(zh.remoteWorkspaceChatCount(4)));
    expect(
      views.actionRows().map((row) => row['label']),
      containsAll([
        zh.remoteWorkspaceNewChatHere,
        zh.commonRename,
        zh.remoteWorkspaceUnpin,
        zh.remoteWorkspaceGroup,
        zh.remoteWorkspaceRemoveAction,
      ]),
    );
    expect(find.byType(ListPageRow), findsNothing);
  });

  testWidgets('native overview keeps the empty add action', (tester) async {
    final views = _NativeViews(tester);
    await _pump(tester, const WorkspacesPage(), [
      ...workspaceOverrides(FakeWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('android'),
    ]);
    expect(views.settingsRow('workspaces-empty')['title'], zh.remoteWorkspaceEmpty);
    expect(views.settingsRow('add-workspace')['enabled'], isTrue);
    expect(find.byType(ListPageCard), findsNothing);
  });

  testWidgets('native overview retries a failed registry without a Flutter fallback', (tester) async {
    final host = sampleWorkspaceHost();
    final registry = _RetryWorkspaces(host.workspaces);
    final views = _NativeViews(tester);
    await _pump(tester, const WorkspacesPage(), [
      ...workspaceOverrides(host),
      operatingSystemProvider.overrideWithValue('android'),
      workspacesProvider.overrideWith(() => registry),
    ]);

    expect(views.settingsRow('workspaces-failed')['title'], zh.remoteWorkspaceErrLoad);
    expect(find.byType(ListPageCard), findsNothing);
    await views.settingsTap('workspaces-retry');
    expect(registry.builds, 2);
    expect(views.settingsRow(views.workspaceRow('dsh-app'))['title'], 'dsh-app');
  });

  testWidgets('native overview exposes failure and retry when its platform view fails', (tester) async {
    final views = _NativeViews(tester)..failSettings = true;
    await _pump(tester, const WorkspacesPage(), [
      ...workspaceOverrides(sampleWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('android'),
    ]);

    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(ListPageCard), findsNothing);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await engine.flush(tester);
    expect(views.settings, isNotNull);
    expect(views.settingsRow(views.workspaceRow('dsh-app'))['title'], 'dsh-app');
  });

  testWidgets('native switcher filters, selects and manages workspaces', (tester) async {
    final host = sampleWorkspaceHost()
      ..seedWorkspace('/root/code/site', title: 'Launch Pad')
      ..seedWorkspace('/root/code/tools');
    var managed = false;
    final views = _NativeViews(tester);
    await _pump(tester, Scaffold(body: WorkspaceSwitcher(onManage: () => managed = true)), [
      ...workspaceOverrides(host),
      operatingSystemProvider.overrideWithValue('android'),
    ]);
    final container = ProviderScope.containerOf(tester.element(find.byType(WorkspaceSwitcher)));
    await _openSwitcher(tester);

    expect(views.action, isNotNull);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(find.byType(SearchCapsule), findsOneWidget);
    expect(find.byType(WorkspaceSheet), findsNothing);
    expect(find.byType(ListPageRow), findsNothing);
    expect(views.actionRows().map((row) => row['label']), contains('博客'));

    await views._emit(views.actionChannel!, 'height', 1200.0);
    final panel = tester.getRect(find.byType(AndroidView));
    expect(panel.height, inExclusiveRange(160, 800));
    expect(panel.top, greaterThanOrEqualTo(tester.getBottomLeft(find.byType(SearchCapsule)).dy));
    expect(panel.bottom, lessThanOrEqualTo(1000));
    await views.actionPick('博客', method: 'longPress');
    expect(views.action!['title'], '博客');
    expect(container.read(workspacePrefsProvider).selected, isNot('ws-2'));
    await tester.binding.handlePopRoute();
    await engine.flush(tester);
    await tester.enterText(find.byType(SearchCapsule), '博客');
    await engine.flush(tester);
    expect(views.actionRows().map((row) => row['label']), contains('博客'));
    expect(views.actionRows().map((row) => row['label']), isNot(contains('dsh-app')));
    await views.actionPick('博客');
    expect(container.read(workspacePrefsProvider).selected, 'ws-2');
    expect(find.byType(NativeActionPanel), findsNothing);

    await _openSwitcher(tester);
    expect(views.actionRows().map((row) => row['label']), contains('dsh-app'));
    await views.actionPick(zh.remoteWorkspaceManage);
    expect(managed, isTrue);
  });

  testWidgets('native switcher exposes failure and retry without a Flutter list', (tester) async {
    final host = sampleWorkspaceHost()
      ..seedWorkspace('/root/code/site', title: 'Launch Pad')
      ..seedWorkspace('/root/code/tools');
    final views = _NativeViews(tester)..failAction = true;
    await _pump(tester, Scaffold(body: WorkspaceSwitcher(onManage: () {})), [
      ...workspaceOverrides(host),
      operatingSystemProvider.overrideWithValue('android'),
    ]);
    await _openSwitcher(tester);

    expect(find.byKey(const ValueKey('native-action-retry')), findsOneWidget);
    expect(find.byType(WorkspaceSheet), findsNothing);
    expect(find.byType(ListPageRow), findsNothing);
    views.failAction = false;
    await tester.tap(find.byKey(const ValueKey('native-action-retry')));
    await engine.flush(tester);
    expect(views.action, isNotNull);
    expect(views.actionRows().map((row) => row['label']), contains('dsh-app'));
  });

  testWidgets('native workspace actions keep pin and nested group preferences usable', (tester) async {
    final views = _NativeViews(tester);
    final container = await _pumpContainer(tester, const WorkspacesPage(), [
      ...workspaceOverrides(sampleWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('android'),
    ]);
    await views.settingsTap(views.workspaceRow('dsh-app'));
    await views.actionPick(zh.remoteWorkspaceUnpin);
    expect(container.read(workspacePrefsProvider).pinned, isNot(contains('ws-3')));
    expect(views.actionRows().map((row) => row['label']), contains(zh.commonPin));

    await views.actionPick(zh.remoteWorkspaceGroup);
    expect(views.action!['title'], zh.remoteWorkspaceGroup);
    expect(views.actionRows().map((row) => row['label']), containsAll(['个人', zh.remoteWorkspaceNewGroup]));
    await views.actionPick(zh.remoteWorkspaceNewGroup);
    expect(find.byType(TextField), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await engine.flush(tester);
    expect(views.actionRows().map((row) => row['label']), contains(zh.remoteWorkspaceNewGroup));
    await views.actionPick('个人');
    expect(container.read(workspacePrefsProvider).groups['ws-3'], '个人');
    expect(views.actionRows().singleWhere((row) => row['label'] == zh.remoteWorkspaceGroup)['hint'], '个人');
  });

  testWidgets('a stale native switcher tap cannot select a workspace from the previous host', (tester) async {
    final first = sampleWorkspaceHost();
    final second = FakeWorkspaceHost(home: '/root')..seedWorkspace('/root/other', title: 'Other Host');
    final views = _NativeViews(tester);
    await _pump(tester, Scaffold(body: WorkspaceSwitcher(onManage: () {})), [
      ..._dynamicOverrides(first, _testConnectionProvider),
      operatingSystemProvider.overrideWithValue('android'),
      _testConnectionProvider.overrideWith((ref) => AsyncData(workspaceHost(first))),
    ]);
    final container = ProviderScope.containerOf(tester.element(find.byType(WorkspaceSwitcher)));
    await _openSwitcher(tester);
    final staleRevision = views.action!['revision'] as int;

    container.read(_testConnectionProvider.notifier).state = AsyncData(workspaceHost(second));
    await engine.flush(tester);
    expect(views.actionRows().map((row) => row['label']), contains('Other Host'));
    await views.actionPick('Other Host', revision: staleRevision);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(container.read(workspacePrefsProvider).selected, isNull);

    await views.actionPick('Other Host');
    expect(container.read(workspacePrefsProvider).selected, second.workspaces.single['workspaceId']);
  });

  for (final roundTrip in [false, true]) {
    testWidgets('changing hosts retires the remove dialog even for reused IDs, round trip = $roundTrip', (
      tester,
    ) async {
      final first = sampleWorkspaceHost();
      final second = sampleWorkspaceHost();
      final initial = workspaceHost(first);
      final views = _NativeViews(tester);
      final container = await _pumpContainer(tester, const WorkspacesPage(), [
        ..._dynamicOverrides(first, _testConnectionProvider),
        operatingSystemProvider.overrideWithValue('android'),
        _testConnectionProvider.overrideWith((ref) => AsyncData(initial)),
      ]);
      await views.settingsTap(views.workspaceRow('dsh-app'));
      await views.actionPick(zh.remoteWorkspaceRemoveAction);
      expect(find.text(zh.remoteWorkspaceRemoveTitle('dsh-app')), findsOneWidget);
      final connection = container.read(_testConnectionProvider.notifier);
      connection.state = AsyncData(workspaceHost(second));
      await engine.flush(tester);
      if (roundTrip) {
        connection.state = AsyncData(initial);
        await engine.flush(tester);
      }
      await tester.tap(find.text(zh.remoteWorkspaceRemove));
      await engine.flush(tester);
      expect(first.argsOf('workspace/delete'), isEmpty);
      expect(second.argsOf('workspace/delete'), isEmpty);
    });
  }

  testWidgets('non-Android overview keeps the Flutter page', (tester) async {
    await _pump(tester, const WorkspacesPage(), [
      ...workspaceOverrides(sampleWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('ios'),
    ]);
    expect(find.byType(ListPageCard), findsWidgets);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(AndroidView), findsNothing);
  });

  testWidgets('non-Android switcher keeps the Flutter sheet', (tester) async {
    await _pump(tester, Scaffold(body: WorkspaceSwitcher(onManage: () {})), [
      ...workspaceOverrides(sampleWorkspaceHost()),
      operatingSystemProvider.overrideWithValue('ios'),
    ]);
    await _openSwitcher(tester);
    expect(find.byType(WorkspaceSheet), findsOneWidget);
    expect(find.byType(ListPageRow), findsWidgets);
    expect(find.byType(NativeActionPanel), findsNothing);
    expect(find.byType(AndroidView), findsNothing);
  });
}

Future<ProviderContainer> _pumpContainer(WidgetTester tester, Widget home, List<Override> overrides) async {
  await _pump(tester, home, overrides);
  return ProviderScope.containerOf(tester.element(find.byType(home.runtimeType).first));
}
