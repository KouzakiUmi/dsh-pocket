// The Android Agent API key list: rows carry only what the Flutter row shows,
// a key's operations live in a native menu, and a host that is no longer the
// active one cannot act through a sheet or a row it rendered earlier.
//
//   flutter test test/remote/native_agent_keys_test.dart

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/agent_settings_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/remote/agent_api_key_form_page.dart';
import 'package:dsh_app/ui/remote/agent_api_keys_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

/// One native view the page created, by its channel.
class _View {
  _View(this.type, this.channel);

  final String type;
  final MethodChannel channel;
  Map? model;

  List<Map> get rows => type == 'dsh/native/settings_page'
      ? [for (final group in (model!['groups'] as List).cast<Map>()) ...(group['rows'] as List).cast<Map>()]
      : ((model!['groups'] as List)[0]['rows'] as List).cast<Map>();

  Map? row(String id) => rows.where((row) => row['id'] == id).firstOrNull;
  List<String> get ids => [for (final row in rows) row['id'] as String];
  int get epoch => model!['viewEpoch'] as int;
}

/// Only Android platform view creation and taps are emulated; the page and its
/// providers are the real ones.
class _Views {
  _Views(WidgetTester tester) : messenger = tester.binding.defaultBinaryMessenger {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      expect(type, anyOf('dsh/native/settings_page', 'dsh/native/action_panel'));
      final channel = MethodChannel('$type/${args['id']}');
      final view = _View(type, channel);
      all.add(view);
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        view.model = render.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final TestDefaultBinaryMessenger messenger;
  final all = <_View>[];

  _View get page => all.firstWhere((view) => view.type == 'dsh/native/settings_page');
  List<_View> get panels => all.where((view) => view.type == 'dsh/native/action_panel').toList();
  _View? get panel => panels.lastOrNull;

  /// What the native page reports for a tapped row.
  Future<void> row(WidgetTester tester, String id, {int? epoch, Object? value = true}) async {
    final view = page;
    await messenger.handlePlatformMessage(
      view.channel.name,
      view.channel.codec.encodeMethodCall(
        MethodCall('row', {'viewEpoch': epoch ?? view.epoch, 'id': id, 'value': value}),
      ),
      (_) {},
    );
    await tester.pump();
  }

  /// What the native menu reports for a picked row.
  Future<void> pick(WidgetTester tester, int index, {int? revision, int group = 0}) async {
    final view = panel!;
    await messenger.handlePlatformMessage(
      view.channel.name,
      view.channel.codec.encodeMethodCall(
        MethodCall('pick', {'revision': revision ?? view.model!['revision'], 'group': group, 'index': index}),
      ),
      (_) {},
    );
    await tester.pump();
  }
}

/// The active host, switchable from a test.
class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

const _keys = AgentApiKeys(
  backend: 'claude',
  active: 'k1',
  keys: [
    AgentApiKey(
      id: 'k1',
      name: '日报 Key',
      keyTail: 'abcd',
      model: 'claude-opus-4 [1m]',
      baseUrl: 'https://api.example.com',
    ),
    AgentApiKey(id: 'k2', name: '周报 Key', keyTail: 'wxyz', model: 'deepseek-chat'),
  ],
);

Future<_Views> _pump(
  WidgetTester tester, {
  String os = 'android',
  String backend = 'claude',
  Future<AgentApiKeys?> Function(String backend)? keys,
  _Host? host,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = _Views(tester);
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      AgentApiKeysPage(backendId: backend),
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        activeConnectionProvider.overrideWithValue(AsyncData(fakeConnection)),
        agentBackendsProvider.overrideWith((ref) async => null),
        agentApiKeysProvider.overrideWith((ref, id) => keys?.call(id) ?? Future.value(_keys)),
      ],
    ),
  );
  await pumpFrames(tester);
  return views;
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('the keys come from the native page with masked rows and the check on the one in use', (tester) async {
    final views = await _pump(tester);

    expect(views.all, hasLength(1));
    final page = views.page;
    expect(page.model!['title'], zh.agentSettingsApi);
    expect(page.model!['subtitle'], contains(zh.agentApiKeysUses('日报 Key')));
    expect(page.ids, ['key-k1', 'key-k2', 'add', 'use-account']);

    // Only what the Flutter row shows: the name, the last characters the Host
    // sent and the model, without its context-window tag or the address.
    final used = page.row('key-k1')!;
    expect(used['title'], '日报 Key');
    expect(used['detail'], 'API Key …abcd · claude-opus-4');
    expect((used['kind'], used['value'], used['enabled']), ('radio', true, true));
    final other = page.row('key-k2')!;
    expect((other['kind'], other['value']), ('radio', false));
    expect(page.rows.map((row) => row.values.join('|')).join('|'), isNot(contains('api.example.com')));

    // The Flutter list is not built beside the native one.
    expect(find.text(zh.agentApiKeysAdd), findsNothing);
  });

  testWidgets('a key row opens its menu, which acts once, and delete still asks first', (tester) async {
    final views = await _pump(tester);

    await views.row(tester, 'key-k2');
    await tester.pumpAndSettle();
    expect(views.panels, hasLength(1));
    final menu = views.panel!;
    expect(
      [for (final row in menu.rows) row['label']],
      [zh.agentApiKeysUses('周报 Key'), zh.commonEdit, zh.commonDelete],
    );
    expect(menu.rows.last['danger'], isTrue);

    // A row of the page behind the sheet is not the current route: it does
    // not open a second menu.
    await views.row(tester, 'key-k1');
    await tester.pumpAndSettle();
    expect(views.panels, hasLength(1));

    // Deleting still asks, and cancelling leaves the key alone.
    await views.pick(tester, 2);
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyRemoveTitle('周报 Key')), findsOneWidget);
    await tester.tap(find.text(zh.commonCancel));
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyRemoveTitle('周报 Key')), findsNothing);
  });

  testWidgets('a host switch turns an open menu and an earlier row inert', (tester) async {
    final host = _Host(HostRef.local);
    final views = await _pump(tester, host: host);
    final before = views.page.epoch;

    await views.row(tester, 'key-k2');
    await tester.pumpAndSettle();
    host.switchTo(const HostRef.ssh('other'));
    await tester.pumpAndSettle();

    // The menu was opened for the host that just went away: picking delete
    // there does nothing.
    await views.pick(tester, 2);
    await tester.pumpAndSettle();
    expect(find.text(zh.agentApiKeyRemoveTitle('周报 Key')), findsNothing);

    // Neither does a tap that was on its way from the page it rendered.
    expect(views.page.epoch, isNot(before));
    await views.row(tester, 'add', epoch: before);
    await tester.pumpAndSettle();
    expect(find.byType(AgentApiKeyFormPage), findsNothing);
  });

  testWidgets('a failed read offers a retry that reads again', (tester) async {
    var reads = 0;
    final views = await _pump(
      tester,
      keys: (backend) async {
        reads++;
        if (reads == 1) throw StateError('boom');
        return _keys;
      },
    );

    expect(reads, 1);
    final retry = views.page.row('retry')!;
    expect((retry['title'], retry['enabled']), (zh.commonRetry, true));

    await views.row(tester, 'retry');
    await pumpFrames(tester);
    expect(reads, 2);
    expect(views.page.ids, containsAll(['key-k1', 'key-k2']));
  });

  testWidgets('a host without the op says so, and another OS keeps the Flutter list', (tester) async {
    final unsupported = await _pump(tester, keys: (backend) async => null);
    expect(unsupported.page.row('unsupported')!['title'], zh.agentApiKeysUnsupported);

    final flutter = await _pump(tester, os: 'ios');
    expect(flutter.all, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text(zh.agentApiKeysAdd), findsOneWidget);
  });
}
