// Android usage regressions through the real native settings channel. Dart
// owns the snapshots, totals, navigation and every stale-callback fence.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/tavern/tavern_session_usage.dart';
import 'package:dsh_app/tavern/tavern_storage.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_usage_page.dart';
import 'package:dsh_app/ui/tavern/tavern_chat_page.dart';
import 'package:dsh_app/ui/tavern/tavern_usage_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../support/native_page_views.dart';
import '../support/test_fonts.dart';
import 'tavern_usage_page_test.dart' show UsageTavern;

const _page = TavernUsagePage();

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _connectionStateProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
final _liveConnectionProvider = StateProvider<HostConnection?>((ref) => null);

class _Opener extends StatefulWidget {
  const _Opener({required this.page});

  final Widget page;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: TextButton(
      onPressed: () async {
        returned = false;
        await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => widget.page));
        if (mounted) setState(() => returned = true);
      },
      child: const Text('open-page'),
    ),
  );
}

class _RecordingNavigatorObserver extends NavigatorObserver {
  final pushed = <Route<dynamic>>[];

  @override
  void didPush(Route<dynamic> route, Route<dynamic>? previousRoute) => pushed.add(route);
}

class _GatedUsage extends UsageTavern {
  final gate = Completer<List<TavernChatSummary>>();

  @override
  Stream<List<TavernChatSummary>> watchChats({String? characterId}) => Stream.fromFuture(gate.future);
}

class _ShortUsage extends UsageTavern {
  @override
  Stream<List<TavernChatSummary>> watchChats({String? characterId}) => Stream.value([
    TavernChatSummary(id: 'short', characterId: 'sample-innkeeper', title: '雨夜', updatedAt: DateTime(2026, 11, 11)),
  ]);
}

class _CharacterUsage extends UsageTavern {
  final characters = StreamController<List<TavernCharacter>>.broadcast(sync: true);

  @override
  Stream<List<TavernCharacter>> watchCharacters() => characters.stream;
}

typedef _Pumped = ({
  NativePageViews views,
  _Host host,
  GlobalKey<NavigatorState> navigatorKey,
  _RecordingNavigatorObserver observer,
});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _open(
  WidgetTester tester, {
  UsageTavern? tavern,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  String locale = 'zh',
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final navigatorKey = GlobalKey<NavigatorState>();
  final observer = _RecordingNavigatorObserver();
  final home = pushRoute ? _Opener(page: _page) : _page;
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        tavernProvider.overrideWith((ref) => tavern ?? UsageTavern()),
        tavernStorageProvider.overrideWith((ref) async => const TavernStorage()),
      ],
      child: MaterialApp(
        navigatorKey: navigatorKey,
        observers: [observer],
        theme: withTestFonts(buildLightTheme()),
        locale: locale == 'zh' ? const Locale('zh', 'CN') : const Locale('en'),
        supportedLocales: const [Locale('zh', 'CN'), Locale('en')],
        localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
        home: home,
      ),
    ),
  );
  await _settle(tester);
  return (views: views, host: host, navigatorKey: navigatorKey, observer: observer);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage, skipOffstage: false)).data.actions,
    );

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _expectNoPush(_Pumped result, Map<String, FutureOr<void> Function(Object?)> actions) async {
  final before = result.observer.pushed.length;
  await _invoke(actions, 'tavern-usage-chat-0');
  expect(result.observer.pushed, hasLength(before));
}

Future<void> _expectChatPush(WidgetTester tester, _Pumped result, String chatId, {bool channel = false}) async {
  final before = result.observer.pushed.length;
  if (channel) {
    await _tap(tester, result.views, 'tavern-usage-chat-0');
  } else {
    await _invoke(_actions(tester), 'tavern-usage-chat-0');
  }
  expect(result.observer.pushed, hasLength(before + 1));
  final route = result.observer.pushed.last as MaterialPageRoute<void>;
  final page = route.builder(tester.element(find.byType(MaterialApp)));
  expect(page, isA<TavernChatPage>());
  expect((page as TavernChatPage).chatId, chatId);
  result.navigatorKey.currentState!.pop();
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native title, loading and empty state keep the original words', (tester) async {
    final tavern = _GatedUsage();
    addTearDown(() async {
      if (!tavern.gate.isCompleted) tavern.gate.complete(const []);
    });
    final result = await _open(tester, tavern: tavern);
    expect(find.byType(TavernUsagePage), findsOneWidget);
    expect(find.byType(NativeTavernUsagePage), findsOneWidget);
    expect(result.views.settings!['title'], zh.tavernUsageStats);
    expect(result.views.settingsRow('tavern-usage-loading')['title'], zh.commonInProgress);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-usage-none'), isFalse);

    tavern.gate.complete(const []);
    await _settle(tester);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-usage-loading'), isFalse);
    expect(result.views.settingsRow('tavern-usage-none')['title'], zh.tavernSessionUsageNone);
    expect(result.views.settingsRow('tavern-usage-none')['icon'], AppIcons.chart.codePoint);
  });

  testWidgets('totals, cache percentage, cost, unpriced replies and every chat summary stay exact', (tester) async {
    final result = await _open(tester);
    expect(result.views.settingsRow('tavern-usage-total-tokens-in')['title'], zh.tavernStageTokensIn);
    expect(result.views.settingsRow('tavern-usage-total-tokens-in')['detail'], '8.3万');
    expect(result.views.settingsRow('tavern-usage-total-cache')['title'], zh.tavernStageCache);
    expect(result.views.settingsRow('tavern-usage-total-cache')['detail'], '48%');
    expect(result.views.settingsRow('tavern-usage-total-tokens-out')['title'], zh.tavernStageTokensOut);
    expect(result.views.settingsRow('tavern-usage-total-tokens-out')['detail'], '4500');
    expect(result.views.settingsRow('tavern-usage-total-cost')['title'], zh.tavernSessionUsageCost('US\$0.0170'));
    expect(result.views.settingsRow('tavern-usage-total-unpriced')['title'], zh.tavernSessionUsageUnpriced(1));
    expect(result.views.settingsRow('tavern-usage-total-note')['title'], zh.tavernUsageAllNote);

    expect(result.views.settingsRow('tavern-usage-chat-0')['title'], '林晚 · 旅店');
    expect(result.views.settingsRow('tavern-usage-chat-0')['icon'], AppIcons.chat.codePoint);
    expect(result.views.settingsRow('tavern-usage-chat-0')['detail'], '4 条回复 · 回复 4000\n约\u00a0US\$0.0170\n8.4万');
    expect(result.views.settingsRow('tavern-usage-chat-1')['title'], '林晚 · 雨夜');
    expect(result.views.settingsRow('tavern-usage-chat-1')['detail'], '1 条回复 · 回复 500\n3500');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-usage-chat-2'), isFalse);
    for (final row in result.views.settingsRows) {
      for (final forbidden in ['long', 'short', 'quiet', 'sample-innkeeper', '林晚', '旅店', '雨夜']) {
        expect(row['id'], isNot(contains(forbidden)));
      }
    }
  });

  testWidgets('unpriced-only usage omits cost and keeps the unpriced count', (tester) async {
    final result = await _open(tester, tavern: _ShortUsage());
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-usage-total-cost'), isFalse);
    expect(result.views.settingsRow('tavern-usage-total-unpriced')['title'], zh.tavernSessionUsageUnpriced(1));
    expect(result.views.settingsRow('tavern-usage-chat-0')['detail'], '1 条回复 · 回复 500\n3500');
  });

  testWidgets('English keeps the original k token formatting', (tester) async {
    final result = await _open(tester, locale: 'en');
    expect(result.views.settingsRow('tavern-usage-total-tokens-in')['detail'], '83.0k');
    expect(result.views.settingsRow('tavern-usage-total-tokens-out')['detail'], '4.5k');
    expect(result.views.settingsRow('tavern-usage-chat-0')['detail'], contains('4.0k out'));
    expect(result.views.settingsRow('tavern-usage-chat-0')['detail'], endsWith('\n84.0k'));
  });

  testWidgets('a chat row opens that exact chat through TavernChatPage.route', (tester) async {
    final result = await _open(tester, pushRoute: true);
    await _openPushed(tester);
    await _expectChatPush(tester, result, 'long', channel: true);
  });

  testWidgets('usage A-B-A retires old row callbacks', (tester) async {
    final result = await _open(tester, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    final container = _container(tester);
    container.invalidate(tavernAllUsageProvider);
    await _settle(tester);
    final middle = _actions(tester);
    container.invalidate(tavernAllUsageProvider);
    await _settle(tester);
    await _expectNoPush(result, old);
    await _expectNoPush(result, middle);
    await _expectChatPush(tester, result, 'long');
  });

  testWidgets('character A-B-A retires callbacks even when the first list object returns', (tester) async {
    final tavern = _CharacterUsage();
    addTearDown(tavern.characters.close);
    final result = await _open(tester, tavern: tavern, pushRoute: true);
    await _openPushed(tester);
    final beforeCharacters = _actions(tester);
    const initial = [TavernCharacter(id: 'sample-innkeeper', name: '林晚')];
    tavern.characters.add(initial);
    await _settle(tester);
    final old = _actions(tester);
    expect(result.views.settingsRow('tavern-usage-chat-0')['title'], '林晚 · 旅店');
    tavern.characters.add(const [TavernCharacter(id: 'sample-innkeeper', name: '临时名字')]);
    await _settle(tester);
    tavern.characters.add(initial);
    await _settle(tester);
    await _expectNoPush(result, beforeCharacters);
    await _expectNoPush(result, old);
    expect(result.views.settingsRow('tavern-usage-chat-0')['title'], '林晚 · 旅店');
    await _expectChatPush(tester, result, 'long');
  });

  testWidgets('host A-B-A retires old row callbacks', (tester) async {
    final result = await _open(tester, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _expectNoPush(result, old);
    await _expectChatPush(tester, result, 'long');
  });

  testWidgets('connection A-B-A retires old row callbacks even when no client remains', (tester) async {
    final result = await _open(tester, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    final carrier = engine.FakeSettingsHost();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    await tester.runAsync(() => client.mux.ready());
    final container = _container(tester);
    container.read(_connectionStateProvider.notifier).state = AsyncData(HostConnection(client: client, isLocal: true));
    await _settle(tester);
    container.read(_connectionStateProvider.notifier).state = const AsyncData(null);
    await _settle(tester);
    await _expectNoPush(result, old);
    await _expectChatPush(tester, result, 'long');
  });

  testWidgets('live connection A-B-A retires old row callbacks', (tester) async {
    final result = await _open(tester, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    final carrier = engine.FakeSettingsHost();
    final client = DshClient.withCarrier(carrier);
    addTearDown(client.close);
    await tester.runAsync(() => client.mux.ready());
    final container = _container(tester);
    container.read(_liveConnectionProvider.notifier).state = HostConnection(client: client, isLocal: false);
    await _settle(tester);
    container.read(_liveConnectionProvider.notifier).state = null;
    await _settle(tester);
    await _expectNoPush(result, old);
    await _expectChatPush(tester, result, 'long');
  });

  testWidgets('an old route cannot open a chat or pop the reopened page', (tester) async {
    final result = await _open(tester, pushRoute: true);
    await _openPushed(tester);
    final old = _actions(tester);
    final oldChannel = result.views.settingsChannel;
    final oldEpoch = result.views.settings!['viewEpoch'] as int;
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.byType(NativeTavernUsagePage), findsNothing);

    await _openPushed(tester);
    await result.views.settingsBack(channel: oldChannel, epoch: oldEpoch);
    await _settle(tester);
    expect(find.byType(NativeTavernUsagePage), findsOneWidget);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isFalse);
    await _expectNoPush(result, old);
    await _expectChatPush(tester, result, 'long');
  });

  testWidgets('native render failure retries in place or cancels without a Flutter fallback', (tester) async {
    final retry = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernUsagePage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-usage-total')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], zh.tavernUsageStats);
    expect(retry.views.settingsRow('tavern-usage-total-tokens-in')['detail'], '8.3万');

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernUsagePage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final result = await _open(tester, os: 'linux');
    expect(find.byType(TavernUsagePage), findsOneWidget);
    expect(find.byType(NativeTavernUsagePage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-usage-total')), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-usage-long')), findsOneWidget);
    expect(find.text('1 条回复用的模型不在价目表里，没算进费用'), findsOneWidget);
  });
}
