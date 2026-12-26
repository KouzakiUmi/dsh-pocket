import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/share_code/share_code_state.dart' show profileExportProvider;
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/settings/privacy_page.dart';
import 'package:dsh_app/ui/settings/index/spot_anchor.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart';
import 'package:dsh_app/ui/settings/usage_stats_section.dart';
import 'package:dsh_app/ui/share_code/profile_share_sheet.dart';
import 'package:dsh_app/share_hosted/hosted_link.dart';
import 'package:dsh_app/ui/share_hosted/hosted_links_page.dart';
import 'package:dsh_app/share_hosted/hosted_links_state.dart';
import 'package:dsh_app/ui/share_hosted/hosted_links_tile.dart';
import 'package:dsh_app/usage/usage_net.dart' show UsageBuild;
import 'package:dsh_app/usage/usage_stats.dart';
import 'package:dsh_client/dsh_client.dart' show DshClient;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/native_settings_view.dart';
import '../engine_settings/support.dart' as engine;

class _Links extends HostedLinksController {
  _Links(this.count);
  final int count;
  @override
  bool get isHarmonyOS => false;

  @override
  HostedLinksState build() => HostedLinksState(
    links: [
      for (var i = 0; i < count; i++)
        HostedLink(
          id: 'abcdefghi$i',
          key: 'key',
          deleteToken: 'token',
          title: 'Link $i',
          createdAt: DateTime.utc(2026),
          ttl: HostedTtl.forever,
        ),
    ],
    loaded: true,
  );
}

class _Usage extends UsageStatsController {
  final changes = <bool>[];
  var notices = 0;
  Completer<void>? gate;

  @override
  Future<void> setEnabled(bool enabled) async {
    changes.add(enabled);
    await gate?.future;
    await super.setEnabled(enabled);
  }

  @override
  Future<void> markNoticed() async {
    notices++;
    await super.markNoticed();
  }
}

void main() {
  late Map model;
  late MethodChannel channel;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    FlutterSecureStorage.setMockInitialValues({});
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
    });
  });

  List<Map> rows() => [
    for (final group in model['groups'] as List)
      for (final row in group['rows'] as List) row as Map,
  ];

  Map rowById(String id) => rows().firstWhere((row) => row['id'] == id);

  bool hasRow(String id) => rows().any((row) => row['id'] == id);

  Future<void> emit(WidgetTester tester, String method, Map args, {bool pump = true}) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    if (pump) await tester.pumpAndSettle();
  }

  Future<ProviderContainer> pump(
    WidgetTester tester, {
    String os = 'android',
    engine.FakeSettingsHost? host,
    int linkCount = 0,
    _Usage? usage,
    bool focusUsage = false,
  }) async {
    await engine.pumpPage(
      tester,
      focusUsage ? SpotFocus(target: Spots.usageStats.id, child: const PrivacyPage()) : const PrivacyPage(),
      overrides: [
        ...engine.engineOverrides(DshClient.withCarrier(host ?? engine.FakeSettingsHost())),
        operatingSystemProvider.overrideWithValue(os),
        profileExportProvider.overrideWith((ref) async => null),
        hostedLinksProvider.overrideWith(() => _Links(linkCount)),
        if (usage != null) usageStatsProvider.overrideWith(() => usage),
      ],
    );
    return ProviderScope.containerOf(tester.element(find.byType(PrivacyPage)));
  }

  testWidgets('Android keeps link counts, sharing, OCR disclosure and visible-only usage notice', (tester) async {
    final usage = _Usage();
    await pump(tester, linkCount: 2, usage: usage);
    final l10n = lookupL10n(AppLocale.zhCN);
    final shared = SettingsIndex.entry(SettingsPageId.sharedLinks);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(rowById(shared.id)['detail'], '2');
    expect(rowById(shared.id)['kind'], 'action');
    expect(rowById(Spots.shareConfig.id)['kind'], 'action');
    expect(rowById('local-ocr-disclosure')['kind'], 'info');
    expect(rowById('local-ocr-disclosure')['detail'], contains(l10n.phoneLocalOcrDetails));
    expect(rowById('local-ocr-open')['enabled'], isTrue);

    if (UsageBuild.blocked) {
      expect(hasRow(Spots.usageStats.id), isFalse);
      expect(model.containsKey('observeRow'), isFalse);
    } else {
      expect(rowById(Spots.usageStats.id)['kind'], 'toggle');
      expect(model['observeRow'], Spots.usageStats.id);
      expect(usage.notices, 0);
      await emit(tester, 'visible', {'viewEpoch': model['viewEpoch'], 'id': 'other'});
      await emit(tester, 'visible', {'viewEpoch': 0, 'id': Spots.usageStats.id});
      expect(usage.notices, 0);
      await emit(tester, 'visible', {'viewEpoch': model['viewEpoch'], 'id': Spots.usageStats.id});
      expect(usage.notices, 1);
      await emit(tester, 'visible', {'viewEpoch': model['viewEpoch'], 'id': Spots.usageStats.id});
      expect(usage.notices, 1);
    }

    await emit(tester, 'row', {'viewEpoch': model['viewEpoch'], 'id': Spots.shareConfig.id, 'value': true});
    expect(find.byType(ProfileShareSheet), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    await emit(tester, 'row', {'viewEpoch': model['viewEpoch'], 'id': shared.id, 'value': true});
    expect(find.byType(HostedLinksPage), findsOneWidget);
  });

  testWidgets('failed views and covered pages cannot acknowledge a usage notice', (tester) async {
    final usage = _Usage();
    var fail = true;
    mockNativeSettingsView((created, snapshot) {
      channel = created;
      model = snapshot;
      if (fail) throw PlatformException(code: 'failed');
    });
    await pump(tester, usage: usage, focusUsage: true);
    expect(find.byType(Switch), findsNothing);
    final old = channel;
    final oldEpoch = model['viewEpoch'];
    await emit(tester, 'visible', {'viewEpoch': oldEpoch, 'id': Spots.usageStats.id});
    expect(usage.notices, 0);
    fail = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await tester.pumpAndSettle();
    expect(channel.name, isNot(old.name));
    expect(model['target'], Spots.usageStats.id);
    await emit(tester, 'visible', {'viewEpoch': oldEpoch, 'id': Spots.usageStats.id});
    expect(usage.notices, 0);
    final nav = tester.state<NavigatorState>(find.byType(Navigator));
    nav.push(MaterialPageRoute<void>(builder: (_) => const Scaffold()));
    await tester.pumpAndSettle();
    await emit(tester, 'visible', {'viewEpoch': model['viewEpoch'], 'id': Spots.usageStats.id});
    expect(usage.notices, 0);
    nav.pop();
    await tester.pumpAndSettle();
    await emit(tester, 'visible', {'viewEpoch': model['viewEpoch'], 'id': Spots.usageStats.id});
    expect(usage.notices, UsageBuild.blocked ? 0 : 1);
  });

  testWidgets('usage toggles are serialized and the last choice wins', (tester) async {
    if (UsageBuild.blocked) {
      await pump(tester);
      expect(hasRow(Spots.usageStats.id), isFalse);
      return;
    }
    final usage = _Usage()..gate = Completer<void>();
    final container = await pump(tester, usage: usage);
    final first = emit(tester, 'row', {
      'viewEpoch': model['viewEpoch'],
      'id': Spots.usageStats.id,
      'value': false,
    }, pump: false);
    final second = emit(tester, 'row', {
      'viewEpoch': model['viewEpoch'],
      'id': Spots.usageStats.id,
      'value': true,
    }, pump: false);
    await tester.pump();
    expect(usage.changes, [false]);
    expect(rowById(Spots.usageStats.id)['value'], isTrue);
    usage.gate!.complete();
    await Future.wait([first, second]);
    await tester.pumpAndSettle();
    expect(usage.changes, [false, true]);
    expect(container.read(usageStatsProvider).enabled, isTrue);
  });

  testWidgets('log upload requires confirmation before the guarded schema write', (tester) async {
    final host = engine.FakeSettingsHost();
    host.namespaces['session-log-deepseek']!.base['enabled'] = false;
    await pump(tester, host: host);
    expect(rowById(Spots.chatLogUpload.id)['kind'], 'toggle');
    expect(rowById(Spots.chatLogUpload.id)['value'], isFalse);
    expect(rowById(Spots.chatLogUpload.id)['enabled'], isTrue);

    final cancel = emit(tester, 'row', {
      'viewEpoch': model['viewEpoch'],
      'id': Spots.chatLogUpload.id,
      'value': true,
    }, pump: false);
    await tester.pumpAndSettle();
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(host.mutates(), isEmpty);
    await tester.tap(find.text(lookupL10n(AppLocale.zhCN).commonCancel));
    await engine.flush(tester);
    await cancel;
    expect(host.mutates(), isEmpty);

    final confirm = emit(tester, 'row', {
      'viewEpoch': model['viewEpoch'],
      'id': Spots.chatLogUpload.id,
      'value': true,
    }, pump: false);
    await tester.pumpAndSettle();
    await tester.tap(find.text(lookupL10n(AppLocale.zhCN).commonConfirm));
    await engine.flush(tester);
    await confirm;
    final mutation = host.mutates().single;
    expect(mutation['ns'], 'session-log-deepseek');
    expect(mutation['ops'], [
      {
        'op': 'set',
        'path': ['enabled'],
        'value': true,
      },
    ]);
  });

  testWidgets('read-only log schema cannot open confirmation or write', (tester) async {
    final host = engine.FakeSettingsHost(writable: false);
    await pump(tester, host: host);
    expect(rowById(Spots.chatLogUpload.id)['enabled'], isFalse);
    await emit(tester, 'row', {'viewEpoch': model['viewEpoch'], 'id': Spots.chatLogUpload.id, 'value': true});
    expect(find.byType(AlertDialog), findsNothing);
    expect(host.mutates(), isEmpty);
  });

  testWidgets('non-Android keeps the original Flutter privacy tree', (tester) async {
    await pump(tester, os: 'ohos', linkCount: 1);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(UsageStatsSection), UsageBuild.blocked ? findsNothing : findsOneWidget);
    expect(find.byType(HostedLinksSettingsTile), findsOneWidget);
    expect(find.byType(SettingsSection), findsWidgets);
  });
}
