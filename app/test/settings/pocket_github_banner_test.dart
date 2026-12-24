import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/remote/secret_store.dart' show MemorySecretStore;
import 'package:dsh_app/state/pocket_git_account.dart';
import 'package:dsh_app/state/pull_request/pull_request_state.dart' show pullRequestAccountKey;
import 'package:dsh_app/state/workshop_account_state.dart';
import 'package:dsh_app/state/workshop_dependencies.dart';
import 'package:dsh_app/ui/settings/settings_screen.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../state/workshop_auth_test_support.dart';
import '../workshop/support.dart' show FakeWorkshopHttp, workshopJsonResponse;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('dsh/pocket_github');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  test('restores only the local tools account and clears it without touching Workshop or PR', () async {
    final saved = jsonEncode({'token': 'fixture_local', 'login': 'test-user', 'id': 42});
    final other = jsonEncode({'token': 'fixture_other', 'login': 'unrelated', 'id': 7});
    final store = MemorySecretStore({
      pocketGitAccountKey: saved,
      workshopAccountKey: other,
      pullRequestAccountKey: other,
    });
    final calls = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'setAccount') return false;
      calls.add(switch (call.arguments) {
        'fixture_local' => 'local',
        null => 'clear',
        _ => 'unexpected',
      });
      return true;
    });
    final scope = ProviderContainer(overrides: [workshopAccountStoreProvider.overrideWithValue(store)]);
    addTearDown(scope.dispose);
    final sub = scope.listen(pocketGitBridgeProvider, (_, _) {}, fireImmediately: true);
    addTearDown(sub.close);
    final account = scope.read(pocketGitAccountProvider.notifier);
    expect(account.scope, 'repo read:org workflow');
    expect(account.storageKey, pocketGitAccountKey);
    expect(account.clientId, pocketGitClientId);
    await account.ready;
    expect(await scope.read(pocketGitBridgeProvider.future), isTrue);
    expect(calls, ['local']);
    await account.signOut();
    expect(await scope.read(pocketGitBridgeProvider.future), isTrue);
    expect(calls, ['local', 'clear']);
    expect(store.values.keys, unorderedEquals([workshopAccountKey, pullRequestAccountKey]));
    expect(store.values.values.every((value) => value == other), isTrue);
  });

  test('the dedicated Pocket account ignores and clears the legacy upstream binding', () async {
    final old = jsonEncode({'token': 'fixture_old', 'login': 'old-user', 'id': 7});
    final other = jsonEncode({'token': 'fixture_other', 'login': 'unrelated', 'id': 8});
    final store = MemorySecretStore({
      pocketGitLegacyAccountKey: old,
      workshopAccountKey: other,
      pullRequestAccountKey: other,
    });
    final calls = <Object?>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'setAccount') return false;
      calls.add(call.arguments);
      return true;
    });
    final scope = ProviderContainer(overrides: [workshopAccountStoreProvider.overrideWithValue(store)]);
    addTearDown(scope.dispose);
    final sub = scope.listen(pocketGitBridgeProvider, (_, _) {}, fireImmediately: true);
    addTearDown(sub.close);
    final account = scope.read(pocketGitAccountProvider.notifier);
    expect(account.clientId, pocketGitClientId);
    expect(account.legacyStorageKeys, contains(pocketGitLegacyAccountKey));
    await account.ready;
    expect(scope.read(pocketGitAccountProvider).phase, WorkshopAccountPhase.signedOut);
    expect(await scope.read(pocketGitBridgeProvider.future), isTrue);
    expect(calls, [null]);
    expect(store.values.containsKey(pocketGitLegacyAccountKey), isFalse);
    expect(store.values.keys, unorderedEquals([workshopAccountKey, pullRequestAccountKey]));
    expect(store.values.values.every((value) => value == other), isTrue);
  });

  testWidgets('device login, retries and sign-out only mirror the dedicated account', (tester) async {
    final account = AuthAccountController(authSignedOut);
    final workshop = AuthAccountController(authSignedIn());
    final calls = <bool>[];
    bool success = true;
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'setAccount') return false;
      calls.add(call.arguments is String);
      return success;
    });
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 560);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          pocketGitAccountProvider.overrideWith(() => account),
          workshopAccountProvider.overrideWith(() => workshop),
          workshopAccountStoreProvider.overrideWithValue(MemorySecretStore()),
        ],
        child: MaterialApp(
          theme: buildLightTheme(),
          locale: AppLocale.zhCN,
          supportedLocales: AppLocale.supported,
          localizationsDelegates: L10n.localizationsDelegates,
          home: const Scaffold(body: PocketGitHubBanner()),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final row = find.byKey(const ValueKey('settings-github-account'));
    expect(account.signInStarts, 0);
    expect(calls, [false]);
    await tester.tap(row);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    expect(account.signInStarts, 1);
    expect(workshop.signInStarts, 0);
    expect(find.text('TEST-CODE'), findsOneWidget);
    expect(find.textContaining('read:org'), findsOneWidget);
    expect(find.text('复制并打开 GitHub'), findsOneWidget);
    success = false;
    account.emit(authSignedIn());
    await tester.pumpAndSettle();
    expect(find.text('TEST-CODE'), findsNothing);
    expect(find.textContaining('@test-user'), findsOneWidget);
    expect(find.text('重试'), findsOneWidget);
    success = true;
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(find.textContaining('已接入本机工具'), findsOneWidget);
    expect(calls, [false, true, true]);
    await tester.tap(row);
    await tester.pumpAndSettle();
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(find.textContaining('@test-user'), findsOneWidget);
    await tester.tap(row);
    await tester.pumpAndSettle();
    success = false;
    await tester.tap(find.text('退出登录'));
    await tester.pumpAndSettle();
    expect(find.text('重试'), findsOneWidget);
    success = true;
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(find.textContaining('绑定后'), findsOneWidget);
    expect(calls, [false, true, true, false, false]);
    expect(account.signInStarts, 1);
    expect(workshop.signInStarts, 0);
  });

  test('an expired local tools token refreshes before the native bridge and updates storage', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final saved = jsonEncode({
      'token': 'fixture_old',
      'login': 'test-user',
      'id': 42,
      'refresh_token': 'fixture_refresh_old',
      'expires_at': nowMs - 1,
      'refresh_expires_at': nowMs + 100000000,
    });
    final other = jsonEncode({'token': 'fixture_other', 'login': 'unrelated', 'id': 7});
    final store = MemorySecretStore({
      pocketGitAccountKey: saved,
      workshopAccountKey: other,
      pullRequestAccountKey: other,
    });
    final timers = TestTimers();
    final calls = <Object?>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'setAccount') return false;
      calls.add(call.arguments);
      return true;
    });
    final http = FakeWorkshopHttp(
      (method, url, headers, body) => workshopJsonResponse({
        'access_token': 'fixture_new',
        'token_type': 'bearer',
        'scope': 'repo read:org workflow',
        'expires_in': 28800,
        'refresh_token': 'fixture_refresh_new',
        'refresh_token_expires_in': 15811200,
      }),
    );
    final scope = ProviderContainer(
      overrides: [
        workshopAccountStoreProvider.overrideWithValue(store),
        workshopHttpFactoryProvider.overrideWithValue((_) => http),
        workshopAccountClockProvider.overrideWithValue(() => now),
        workshopAccountTimerProvider.overrideWithValue(timers.call),
      ],
    );
    addTearDown(scope.dispose);
    final sub = scope.listen(pocketGitBridgeProvider, (_, _) {}, fireImmediately: true);
    addTearDown(sub.close);
    await scope.read(pocketGitAccountProvider.notifier).ready;
    await pumpEventQueue();
    expect(await scope.read(pocketGitBridgeProvider.future), isTrue);
    await pumpEventQueue();
    expect(calls, ['fixture_new']);
    expect(http.requests, hasLength(1));
    final request = http.requests.single;
    expect(request.url.path, '/login/oauth/access_token');
    expect(Uri.splitQueryString(utf8.decode(request.body!)), {
      'client_id': pocketGitClientId,
      'grant_type': 'refresh_token',
      'refresh_token': 'fixture_refresh_old',
    });
    final stored = jsonDecode(store.values[pocketGitAccountKey]!) as Map;
    expect(
      (stored['token'], stored['refresh_token'], stored['expires_at']),
      ('fixture_new', 'fixture_refresh_new', nowMs + 28800000),
    );
    expect(store.values[workshopAccountKey], other);
    expect(store.values[pullRequestAccountKey], other);
  });

  test('a failed refresh keeps the native bridge token and retry pushes the rotated one', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final saved = jsonEncode({
      'token': 'fixture_old',
      'login': 'test-user',
      'id': 42,
      'refresh_token': 'fixture_refresh_old',
      'expires_at': nowMs - 1,
      'refresh_expires_at': nowMs + 100000000,
    });
    final store = MemorySecretStore({pocketGitAccountKey: saved});
    final timers = TestTimers();
    final calls = <Object?>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'setAccount') return false;
      calls.add(call.arguments);
      return true;
    });
    var fail = true;
    final http = FakeWorkshopHttp((method, url, headers, body) {
      if (fail) throw const SocketException('offline');
      return workshopJsonResponse({
        'access_token': 'fixture_new',
        'token_type': 'bearer',
        'scope': 'repo read:org workflow',
        'expires_in': 28800,
        'refresh_token': 'fixture_refresh_new',
        'refresh_token_expires_in': 15811200,
      });
    });
    final scope = ProviderContainer(
      overrides: [
        workshopAccountStoreProvider.overrideWithValue(store),
        workshopHttpFactoryProvider.overrideWithValue((_) => http),
        workshopAccountClockProvider.overrideWithValue(() => now),
        workshopAccountTimerProvider.overrideWithValue(timers.call),
      ],
    );
    addTearDown(scope.dispose);
    final sub = scope.listen(pocketGitBridgeProvider, (_, _) {}, fireImmediately: true);
    addTearDown(sub.close);
    await scope.read(pocketGitAccountProvider.notifier).ready;
    await pumpEventQueue();
    expect(await scope.read(pocketGitBridgeProvider.future), isFalse);
    expect(calls, isEmpty);
    expect(scope.read(pocketGitAccountProvider).phase, WorkshopAccountPhase.signedIn);
    expect(scope.read(pocketGitAccountProvider).credential?.token, 'fixture_old');
    expect((jsonDecode(store.values[pocketGitAccountKey]!) as Map)['token'], 'fixture_old');
    fail = false;
    scope.invalidate(pocketGitBridgeProvider);
    await pumpEventQueue();
    expect(await scope.read(pocketGitBridgeProvider.future), isTrue);
    await pumpEventQueue();
    expect(calls, ['fixture_new']);
    expect((jsonDecode(store.values[pocketGitAccountKey]!) as Map)['token'], 'fixture_new');
  });

  test('a refused refresh token signs out and clears the native account', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final saved = jsonEncode({
      'token': 'fixture_old',
      'login': 'test-user',
      'id': 42,
      'refresh_token': 'fixture_refresh_old',
      'expires_at': nowMs - 1,
      'refresh_expires_at': nowMs + 100000000,
    });
    final store = MemorySecretStore({pocketGitAccountKey: saved});
    final timers = TestTimers();
    final calls = <Object?>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'setAccount') return false;
      calls.add(call.arguments);
      return true;
    });
    final http = FakeWorkshopHttp(
      (method, url, headers, body) => workshopJsonResponse({'error': 'bad_refresh_token'}, status: 400),
    );
    final scope = ProviderContainer(
      overrides: [
        workshopAccountStoreProvider.overrideWithValue(store),
        workshopHttpFactoryProvider.overrideWithValue((_) => http),
        workshopAccountClockProvider.overrideWithValue(() => now),
        workshopAccountTimerProvider.overrideWithValue(timers.call),
      ],
    );
    addTearDown(scope.dispose);
    final sub = scope.listen(pocketGitBridgeProvider, (_, _) {}, fireImmediately: true);
    addTearDown(sub.close);
    await scope.read(pocketGitAccountProvider.notifier).ready;
    await pumpEventQueue();
    expect(await scope.read(pocketGitBridgeProvider.future), isTrue);
    await pumpEventQueue();
    expect(calls, [null]);
    expect(scope.read(pocketGitAccountProvider).phase, WorkshopAccountPhase.signedOut);
    expect(store.values.containsKey(pocketGitAccountKey), isFalse);
  });
}
