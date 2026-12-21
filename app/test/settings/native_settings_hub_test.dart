import 'package:dsh_app/remote/secret_store.dart';
import 'package:dsh_app/runtime/runtime_bridge.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/account_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/notify_state.dart' show notifyChannelProvider;
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/remote/remote_screen.dart';
import 'package:dsh_app/ui/settings/index/spot_anchor.dart';
import 'package:dsh_app/ui/settings/settings_screen.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../account/support.dart' show FixedAccount;
import '../notify/support.dart' show FakeNotifyChannel;
import '../phone/support.dart' show FixedActiveHost, FixedHosts;
import '../shell/golden_harness.dart';

void main() {
  const hub = 'dsh/native/settings_page';
  const search = 'dsh/native/settings_search';
  late Map catalog;
  late Map notifications;
  late MethodChannel searchChannel;
  late MethodChannel notificationsChannel;
  const secret = 'sk-0123456789abcdef';
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  late Map model;
  late MethodChannel channel;
  late List<String> views;
  bool fail = false;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    views = [];
    fail = false;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      views.add(type);
      final created = MethodChannel("$type/${args['id']}");
      messenger.setMockMethodCallHandler(created, (call) async {
        if (call.method != 'render') return null;
        final page = call.arguments as Map;
        if (type == search) {
          catalog = page;
          searchChannel = created;
        } else if (type == hub && page['target'] == Spots.notifyEnabled.id) {
          notifications = page;
          notificationsChannel = created;
        } else if (page['hub'] == true) {
          expect(type, hub);
          channel = created;
          model = page;
          if (fail) throw PlatformException(code: 'render_failed');
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(created, null));
      return 600 + (args['id'] as int);
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  });

  Future<void> open(WidgetTester tester, {bool remote = false}) async {
    usePhoneSurface(tester);
    const missing = RuntimeStatus(phase: RuntimePhase.notInstalled, bundledVersion: 'r5', abi: 'arm64-v8a');
    await tester.pumpWidget(
      goldenApp(
        home: const SpotFocus(target: 'chat-text-size', child: SettingsScreen()),
        brightness: Brightness.dark,
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          notifyChannelProvider.overrideWithValue(FakeNotifyChannel()),
          localRuntimeProvider.overrideWith(
            () => FakeRuntime(LocalRuntimeState(loaded: true, status: remote ? missing : runningStatus)),
          ),
          settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true, apiKey: secret))),
          accountProvider.overrideWith(() => FixedAccount(const AccountState(phase: AccountPhase.signedOut))),
          activeHostProvider.overrideWith(() => FixedActiveHost(remote ? const HostRef.ssh('lab') : HostRef.local)),
          hostsProvider.overrideWith(FixedHosts.new),
          hostLinkStatusProvider.overrideWith(
            (ref, host) => Stream.value(const HostLinkStatus(HostLinkPhase.connected)),
          ),
          networkKicksProvider.overrideWithValue(const Stream.empty()),
          secretStoreProvider.overrideWithValue(MemorySecretStore()),
        ],
      ),
    );
    await tester.pumpAndSettle();
  }

  Iterable<Map> rows() => (model['groups'] as List).expand((g) => (g['rows'] as List).cast<Map>());
  Map row(String id) => rows().singleWhere((r) => r['id'] == id);
  Future<void> tap(String id, {int? epoch, Object value = true, MethodChannel? source}) async {
    final target = source ?? channel;
    await messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(
        MethodCall('row', {'id': id, 'viewEpoch': epoch ?? model['viewEpoch'], 'value': value}),
      ),
      (_) {},
    );
  }

  testWidgets('Android hub renders a single native page, search, all groups and a masked account', (tester) async {
    await open(tester);
    expect(views, [hub]);
    expect(find.byType(SettingsTile), findsNothing);
    expect(model['target'], 'chat-text-size');
    expect(model.toString(), isNot(contains(secret)));
    expect(row('page:account')['style'], 'overview');
    expect(row('page:account')['detail'], 'sk-…cdef');
    expect(row('settings-search')['style'], 'search');
    expect(rows().map((r) => r['id']).toSet(), hasLength(rows().length));
    expect(
      (model['groups'] as List).map((g) => g['id']),
      containsAllInOrder(['ai', 'abilities', 'appearance', 'general', 'hosts', 'help']),
    );
    expect(
      rows().map((r) => r['id']),
      containsAll([
        'overview-engine',
        'settings-github-account',
        'page:interface',
        'page:systemAccess',
        'page:models',
        'page:engine',
        'page:personalization',
        'page:about',
      ]),
    );
    await tap('settings-search');
    await tester.pumpAndSettle();
    expect(views.last, 'dsh/native/settings_search');
    await tap('fold-turns', value: false);
    tester.state<NavigatorState>(find.byType(Navigator).first).pop();
    await tester.pumpAndSettle();
    expect(row('fold-turns')['value'], isTrue);
  });

  testWidgets('Android hub search opens the notification switch and reflects changes on return', (tester) async {
    await open(tester);
    expect(row('page:notifications')['detail'], '已开启');
    await tap('settings-search');
    await tester.pumpAndSettle();
    final id = Spots.notifyEnabled.id;
    final hit = (catalog['entries'] as List).singleWhere((e) => e['id'] == 'spot:$id');
    Future<void> send(MethodChannel source, String method, Map args) async {
      await messenger.handlePlatformMessage(
        source.name,
        source.codec.encodeMethodCall(MethodCall(method, args)),
        (_) {},
      );
      await tester.pumpAndSettle();
    }

    final query = hit['title'];
    final searchEpoch = catalog['viewEpoch'];
    await send(searchChannel, 'open', {'viewEpoch': searchEpoch, 'query': query, 'id': hit['id']});
    expect(views, [hub, search, hub]);
    expect(notifications['target'], id);
    await tap(id, source: notificationsChannel, epoch: notifications['viewEpoch'] as int, value: false);
    await tester.pumpAndSettle();
    await send(notificationsChannel, 'back', {'viewEpoch': notifications['viewEpoch']});
    expect(catalog['recent'], [query]);
    expect(catalog['viewEpoch'], greaterThan(searchEpoch));
    await send(searchChannel, 'back', {'viewEpoch': catalog['viewEpoch']});
    expect(find.byType(AndroidView), findsOneWidget);
    expect(row('page:notifications')['detail'], '已关闭');
    expect((await SharedPreferences.getInstance()).getBool('notify_enabled'), isFalse);
  });

  testWidgets('Android hub retries without fallback and ignores retired and stale toggle messages', (tester) async {
    fail = true;
    await open(tester);
    final retired = channel;
    final old = model['viewEpoch'] as int;
    expect(find.byType(SettingsTile), findsNothing);
    fail = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await tester.pumpAndSettle();
    expect(views, [hub, hub]);
    expect(model['viewEpoch'], greaterThan(old));
    await tap('fold-turns', value: false, source: retired);
    await tap('fold-turns', value: false, epoch: old);
    await tap('fold-turns', value: 'false');
    await tester.pumpAndSettle();
    expect(row('fold-turns')['value'], isTrue);
    await tap('fold-turns', value: false);
    await tester.pumpAndSettle();
    expect(row('fold-turns')['value'], isFalse);
    expect((await SharedPreferences.getInstance()).getBool('fold_completed_turns'), isFalse);
  });

  for (final (id, type) in [
    ('language', 'language'),
    ('chat-text-size', 'chat_text_size'),
    ('page:interface', 'settings_page'),
  ]) {
    testWidgets('Android hub opens native $id and blocks late actions on return', (tester) async {
      await open(tester);
      final old = model['viewEpoch'] as int;
      await tap(id);
      await tester.pumpAndSettle();
      expect(views, [hub, 'dsh/native/$type']);
      tester.state<NavigatorState>(find.byType(Navigator).first).pop();
      await tester.pumpAndSettle();
      expect(model['viewEpoch'], greaterThan(old));
      await tap(id, epoch: old);
      await tester.pumpAndSettle();
      expect(views, hasLength(2));
    });
  }

  testWidgets('Android hub remote-only overview opens the connected host instead of the key', (tester) async {
    await open(tester, remote: true);
    expect(row('page:account')['title'], '实验室服务器');
    expect(row('page:account')['semanticLabel'], contains('已连接'));
    expect(model.toString(), isNot(contains('cdef')));
    await tap('page:account');
    await tester.pumpAndSettle();
    expect(find.byType(RemoteScreen), findsOneWidget);
  });
}
