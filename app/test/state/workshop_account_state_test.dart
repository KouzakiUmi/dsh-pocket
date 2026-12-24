import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/remote/secret_store.dart';
import 'package:dsh_app/update/update_http.dart';
import 'package:dsh_app/state/workshop_account_state.dart';
import 'package:dsh_app/state/workshop_dependencies.dart';
import 'package:dsh_app/workshop/workshop_models.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../workshop/support.dart';
import 'workshop_auth_test_support.dart' show AuthClient, TestTimers;

/// The real controller over an in-memory store, a scripted GitHub and a
/// pause between polls that the test releases (or skips).
class _World {
  _World({
    Map<String, String>? stored,
    String? clientId = 'Iv1.test',
    this.manualWait = false,
    MemorySecretStore? store,
    this.explicitClientId,
    this.storageKey,
    this.legacyStorageKeys = const [],
    DateTime Function()? clock,
    TestTimers? timers,
  }) : store = store ?? MemorySecretStore(stored),
       _clock = clock ?? DateTime.now,
       timers = timers ?? TestTimers() {
    client.value = WorkshopCapabilities.fromJson(workshopCaps(clientId: clientId));
    container = ProviderContainer(
      overrides: [
        if (explicitClientId != null || storageKey != null || legacyStorageKeys.isNotEmpty)
          workshopAccountProvider.overrideWith(
            () => WorkshopAccountController(
              storageKey: storageKey ?? workshopAccountKey,
              clientId: explicitClientId,
              legacyStorageKeys: legacyStorageKeys,
              scope: 'repo read:org workflow',
            ),
          ),
        workshopAccountStoreProvider.overrideWithValue(this.store),
        workshopHttpFactoryProvider.overrideWithValue((_) => http),
        workshopClientProvider.overrideWith((ref) async => client),
        workshopAccountClockProvider.overrideWithValue(_clock),
        workshopAccountTimerProvider.overrideWithValue(this.timers.call),
        workshopAccountWaitProvider.overrideWithValue((interval) {
          waits.add(interval);
          if (!manualWait) return Future<void>.value();
          release = Completer<void>();
          return release!.future;
        }),
      ],
    );
  }
  final MemorySecretStore store;
  final client = AuthClient();
  final bool manualWait;
  final String? explicitClientId;
  final String? storageKey;
  final List<String> legacyStorageKeys;
  final DateTime Function() _clock;
  final TestTimers timers;
  final waits = <Duration>[];
  Completer<void>? release;
  late final ProviderContainer container;

  /// GitHub's answers, in order, keyed by path.
  final answers = <String, List<Object?>>{};
  late final http = FakeWorkshopHttp((method, url, headers, body) {
    final next = answers[url.path]!.removeAt(0);
    if (next is Exception) throw next;
    if (next is UpdateHttpResponse) return next;
    return workshopJsonResponse(next);
  });

  WorkshopAccountController get controller => container.read(workshopAccountProvider.notifier);
  WorkshopAccountState get state => container.read(workshopAccountProvider);
  Future<void> restored() async {
    state;
    await pumpEventQueue();
  }
}

Map<String, Object?> _code() => {
  'device_code': 'device_secret_0123',
  'user_code': 'WDJB-MJHT',
  'verification_uri': 'https://github.com/login/device',
  'expires_in': 900,
  'interval': 5,
};

String _savedAccount({
  String token = 'gho_saved',
  int id = 7,
  String login = 'octo',
  String? refreshToken,
  int? expiresAtMs,
  int? refreshExpiresAtMs,
}) => jsonEncode({
  'token': token,
  'id': id,
  'login': login,
  if (refreshToken != null) 'refresh_token': refreshToken,
  if (expiresAtMs != null) 'expires_at': expiresAtMs,
  if (refreshExpiresAtMs != null) 'refresh_expires_at': refreshExpiresAtMs,
});

Map<String, Object?> _refreshed({
  String token = 'gho_refreshed',
  String refresh = 'ghr_refreshed',
  int expiresIn = 28800,
  int refreshExpiresIn = 15811200,
}) => {
  'access_token': token,
  'token_type': 'bearer',
  'scope': 'repo read:org workflow',
  'expires_in': expiresIn,
  'refresh_token': refresh,
  'refresh_token_expires_in': refreshExpiresIn,
};

void main() {
  test('restores a stored account and treats an unreadable record as signed out', () async {
    final good = _World(
      stored: {
        workshopAccountKey: jsonEncode({'token': 'gho_saved', 'id': 7, 'login': 'octo'}),
      },
    );
    final bad = _World(stored: {workshopAccountKey: '{"token":"has space","id":7,"login":"octo"}'});
    final none = _World();
    addTearDown(good.container.dispose);
    addTearDown(bad.container.dispose);
    addTearDown(none.container.dispose);
    expect(good.state.phase, WorkshopAccountPhase.restoring);
    await Future.wait([good.restored(), bad.restored(), none.restored()]);
    expect(
      (good.state.phase, good.state.id, good.state.login, good.state.credential!.token),
      (WorkshopAccountPhase.signedIn, 7, 'octo', 'gho_saved'),
    );
    expect(good.state.credential.toString(), isNot(contains('gho_')));
    expect(bad.state.phase, WorkshopAccountPhase.signedOut);
    expect(none.state.phase, WorkshopAccountPhase.signedOut);
  });

  test('signs in: shows the code, slows down when asked, then stores the account', () async {
    final world = _World();
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [_code()];
    world.answers['/login/oauth/access_token'] = [
      {'error': 'authorization_pending'},
      {'error': 'slow_down'},
      {'access_token': 'gho_new_token', 'token_type': 'bearer', 'scope': ''},
    ];
    world.answers['/user'] = [
      {'id': 583231, 'login': 'octo-cat'},
    ];
    final seen = <WorkshopAccountState>[];
    world.container.listen(workshopAccountProvider, (_, next) => seen.add(next));
    await world.controller.startSignIn();
    final waiting = seen.firstWhere((s) => s.phase == WorkshopAccountPhase.awaitingCode);
    expect((waiting.userCode, waiting.verificationUri.toString()), ('WDJB-MJHT', 'https://github.com/login/device'));
    expect(waiting.expiresAt, isNotNull);
    expect(world.waits, [const Duration(seconds: 5), const Duration(seconds: 5), const Duration(seconds: 10)]);
    expect(
      (world.state.phase, world.state.id, world.state.login, world.state.error),
      (WorkshopAccountPhase.signedIn, 583231, 'octo-cat', null),
    );
    expect(jsonDecode(world.store.values[workshopAccountKey]!), {
      'token': 'gho_new_token',
      'id': 583231,
      'login': 'octo-cat',
    });
  });

  for (final (answer, error) in [
    ('expired_token', WorkshopAccountError.expired),
    ('access_denied', WorkshopAccountError.denied),
  ]) {
    test('$answer ends signed out with ${error.name}', () async {
      final world = _World();
      addTearDown(world.container.dispose);
      await world.restored();
      world.answers['/login/device/code'] = [_code()];
      world.answers['/login/oauth/access_token'] = [
        {'error': answer},
      ];
      await world.controller.startSignIn();
      expect((world.state.phase, world.state.error), (WorkshopAccountPhase.signedOut, error));
      expect(world.store.values, isEmpty);
    });
  }

  test('no client id means unconfigured, and GitHub is never asked', () async {
    final world = _World(clientId: null);
    addTearDown(world.container.dispose);
    await world.restored();
    await world.controller.startSignIn();
    expect(world.state.error, WorkshopAccountError.unconfigured);
    expect(world.http.requests, isEmpty);
  });

  test('a transport failure reads as network', () async {
    final world = _World();
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [const SocketException('offline')];
    await world.controller.startSignIn();
    expect((world.state.phase, world.state.error), (WorkshopAccountPhase.signedOut, WorkshopAccountError.network));
  });

  test('a GitHub rejection reads as rejected, not network', () async {
    final world = _World();
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [
      workshopJsonResponse({'message': 'Forbidden'}, status: 403),
    ];
    await world.controller.startSignIn();
    expect((world.state.phase, world.state.error), (WorkshopAccountPhase.signedOut, WorkshopAccountError.rejected));
  });

  test('an explicit client id skips Workshop capabilities and uses that app', () async {
    final world = _World(explicitClientId: 'Ov23liKO5tYIbbbUrH1G');
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [_code()];
    world.answers['/login/oauth/access_token'] = [
      {'access_token': 'gho_new_token', 'token_type': 'bearer'},
    ];
    world.answers['/user'] = [
      {'id': 42, 'login': 'octo'},
    ];
    await world.controller.startSignIn();
    expect(world.client.capabilityReads, 0);
    expect(world.state.phase, WorkshopAccountPhase.signedIn);
    final body = Uri.splitQueryString(utf8.decode(world.http.requests.first.body!));
    expect(body['client_id'], 'Ov23liKO5tYIbbbUrH1G');
  });

  test('cancelling stops the poll; a later approval is never collected', () async {
    final world = _World(manualWait: true);
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [_code()];
    world.answers['/login/oauth/access_token'] = [
      {'access_token': 'gho_late', 'token_type': 'bearer'},
    ];
    final signingIn = world.controller.startSignIn();
    await pumpEventQueue();
    expect(world.state.phase, WorkshopAccountPhase.awaitingCode);
    world.controller.cancelSignIn();
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    world.release!.complete();
    await signingIn;
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    expect(world.http.requests.map((r) => r.url.path), ['/login/device/code']);
    expect(world.store.values, isEmpty);
  });

  test('cancelling while the account is being stored leaves nothing stored', () async {
    final store = _GatedStore();
    final world = _World(store: store);
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [_code()];
    world.answers['/login/oauth/access_token'] = [
      {'access_token': 'gho_new_token', 'token_type': 'bearer', 'scope': ''},
    ];
    world.answers['/user'] = [
      {'id': 583231, 'login': 'octo-cat'},
    ];
    final done = world.controller.startSignIn();
    await store.writing.future;
    world.controller.cancelSignIn();
    store.gate.complete();
    await done;
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    expect(store.values, isEmpty);
  });

  test("a cancelled attempt's clean-up never deletes what the next attempt saved", () async {
    final store = _GatedStore();
    final world = _World(store: store);
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [_code(), _code()];
    world.answers['/login/oauth/access_token'] = [
      {'access_token': 'gho_first', 'token_type': 'bearer', 'scope': ''},
      {'access_token': 'gho_second', 'token_type': 'bearer', 'scope': ''},
    ];
    world.answers['/user'] = [
      {'id': 1, 'login': 'first'},
      {'id': 2, 'login': 'second'},
    ];
    final first = world.controller.startSignIn();
    await store.writing.future;
    world.controller.cancelSignIn();
    final second = world.controller.startSignIn();
    await pumpEventQueue();
    store.gate.complete();
    await Future.wait([first, second]);
    expect((world.state.phase, world.state.login), (WorkshopAccountPhase.signedIn, 'second'));
    expect(jsonDecode(store.values[workshopAccountKey]!), {'token': 'gho_second', 'id': 2, 'login': 'second'});
  });

  test('signing out and a refused token both forget the stored account', () async {
    for (final forget in [
      (WorkshopAccountController c) => c.signOut(),
      (WorkshopAccountController c) => c.markInvalid(),
    ]) {
      final world = _World(
        stored: {
          workshopAccountKey: jsonEncode({'token': 'gho_saved', 'id': 7, 'login': 'octo'}),
        },
      );
      addTearDown(world.container.dispose);
      await world.restored();
      expect(world.state.phase, WorkshopAccountPhase.signedIn);
      await forget(world.controller);
      expect((world.state.phase, world.state.credential), (WorkshopAccountPhase.signedOut, null));
      expect(world.store.values, isEmpty);
    }
  });

  test('restores optional refresh and expiry fields; legacy or corrupt records keep old behaviour', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final expiresAt = nowMs + const Duration(hours: 8).inMilliseconds;
    final refreshExpiresAt = nowMs + const Duration(days: 30).inMilliseconds;
    final withRefresh = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_saved',
          refreshToken: 'ghr_saved',
          expiresAtMs: expiresAt,
          refreshExpiresAtMs: refreshExpiresAt,
        ),
      },
    );
    final legacy = _World(stored: {workshopAccountKey: _savedAccount()});
    final corruptRefresh = _World(stored: {workshopAccountKey: _savedAccount(refreshToken: 'has space')});
    final corruptExpiry = _World(
      stored: {
        workshopAccountKey: jsonEncode({'token': 'gho_saved', 'id': 7, 'login': 'octo', 'expires_at': 'soon'}),
      },
    );
    for (final world in [withRefresh, legacy, corruptRefresh, corruptExpiry]) {
      addTearDown(world.container.dispose);
    }
    await Future.wait([withRefresh.restored(), legacy.restored(), corruptRefresh.restored(), corruptExpiry.restored()]);
    final credential = withRefresh.state.credential!;
    expect(withRefresh.state.phase, WorkshopAccountPhase.signedIn);
    expect((credential.token, credential.refreshToken), ('gho_saved', 'ghr_saved'));
    expect((credential.accessExpiresAtMs, credential.refreshExpiresAtMs), (expiresAt, refreshExpiresAt));
    expect(credential.toString(), 'WorkshopAccountCredential(redacted)');
    expect(credential.toString(), isNot(contains('gho_')));
    expect(credential.toString(), isNot(contains('ghr_')));
    expect(withRefresh.timers.active, hasLength(1));
    expect(withRefresh.timers.active.single.delay, const Duration(hours: 8) - const Duration(minutes: 5));
    expect(legacy.state.phase, WorkshopAccountPhase.signedIn);
    expect((legacy.state.credential!.refreshToken, legacy.state.credential!.accessExpiresAtMs), (null, null));
    expect(legacy.timers.active, isEmpty);
    expect(corruptRefresh.state.phase, WorkshopAccountPhase.signedOut);
    expect(corruptExpiry.state.phase, WorkshopAccountPhase.signedOut);
  });

  test('signing in with expiring-token fields persists them and schedules refresh', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(clock: () => now);
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/device/code'] = [_code()];
    world.answers['/login/oauth/access_token'] = [_refreshed()];
    world.answers['/user'] = [
      {'id': 583231, 'login': 'octo-cat'},
    ];
    await world.controller.startSignIn();
    final credential = world.state.credential!;
    expect((credential.token, credential.refreshToken), ('gho_refreshed', 'ghr_refreshed'));
    expect((credential.accessExpiresAtMs, credential.refreshExpiresAtMs), (nowMs + 28800000, nowMs + 15811200000));
    expect(jsonDecode(world.store.values[workshopAccountKey]!), {
      'token': 'gho_refreshed',
      'id': 583231,
      'login': 'octo-cat',
      'refresh_token': 'ghr_refreshed',
      'expires_at': nowMs + 28800000,
      'refresh_expires_at': nowMs + 15811200000,
    });
    expect(world.timers.active, hasLength(1));
    expect(world.timers.active.single.delay, const Duration(hours: 8) - const Duration(minutes: 5));
  });

  test('an expired restored account refreshes on schedule and updates state and storage', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_old',
          refreshToken: 'ghr_old',
          expiresAtMs: nowMs - 1,
          refreshExpiresAtMs: nowMs + 100000000,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    expect((world.state.phase, world.state.credential!.token), (WorkshopAccountPhase.signedIn, 'gho_old'));
    expect(world.timers.active.single.delay, Duration.zero);
    world.answers['/login/oauth/access_token'] = [_refreshed(token: 'gho_new', refresh: 'ghr_new')];
    await world.timers.fireNext();
    expect((world.state.credential!.token, world.state.credential!.refreshToken), ('gho_new', 'ghr_new'));
    expect((world.state.phase, world.state.id, world.state.login), (WorkshopAccountPhase.signedIn, 7, 'octo'));
    final stored = jsonDecode(world.store.values[workshopAccountKey]!) as Map;
    expect((stored['token'], stored['refresh_token'], stored['expires_at']), ('gho_new', 'ghr_new', nowMs + 28800000));
    final request = world.http.requests.single;
    expect(request.url.path, '/login/oauth/access_token');
    expect(Uri.splitQueryString(utf8.decode(request.body!)), {
      'client_id': 'Iv1.test',
      'grant_type': 'refresh_token',
      'refresh_token': 'ghr_old',
    });
    expect(world.timers.active.single.delay, const Duration(hours: 8) - const Duration(minutes: 5));
  });

  test('concurrent ensureFresh shares one refresh and persists the rotated token', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_old',
          refreshToken: 'ghr_old',
          expiresAtMs: nowMs - 1,
          refreshExpiresAtMs: nowMs + 100000000,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/oauth/access_token'] = [_refreshed(token: 'gho_new', refresh: 'ghr_new')];
    final credentials = await Future.wait([
      world.controller.ensureFresh(),
      world.controller.ensureFresh(),
      world.controller.ensureFresh(),
    ]);
    expect(credentials.map((credential) => credential?.token).toList(), ['gho_new', 'gho_new', 'gho_new']);
    expect(world.http.requests, hasLength(1));
    expect((world.state.credential!.token, world.state.credential!.refreshToken), ('gho_new', 'ghr_new'));
    expect((jsonDecode(world.store.values[workshopAccountKey]!) as Map)['refresh_token'], 'ghr_new');
  });

  test('a transient refresh failure keeps the account and retries', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_old',
          refreshToken: 'ghr_old',
          expiresAtMs: nowMs - 1,
          refreshExpiresAtMs: nowMs + 100000000,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/oauth/access_token'] = [
      const SocketException('offline'),
      _refreshed(token: 'gho_new', refresh: 'ghr_new'),
    ];
    await expectLater(
      world.controller.ensureFresh(),
      throwsA(isA<WorkshopException>().having((error) => error.code, 'code', 'workshop_network')),
    );
    expect(world.state.phase, WorkshopAccountPhase.signedIn);
    expect((world.state.credential!.token, world.state.credential!.refreshToken), ('gho_old', 'ghr_old'));
    expect((jsonDecode(world.store.values[workshopAccountKey]!) as Map)['token'], 'gho_old');
    expect(world.timers.active, hasLength(1));
    expect(world.timers.active.single.delay, const Duration(seconds: 30));
    await world.timers.fireNext();
    expect((world.state.credential!.token, world.state.credential!.refreshToken), ('gho_new', 'ghr_new'));
    expect(world.http.requests, hasLength(2));
  });

  test('a refused refresh token signs out and clears storage', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_old',
          refreshToken: 'ghr_old',
          expiresAtMs: nowMs - 1,
          refreshExpiresAtMs: nowMs + 100000000,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/oauth/access_token'] = [
      workshopJsonResponse({'error': 'bad_refresh_token'}, status: 400),
    ];
    expect(await world.controller.ensureFresh(), isNull);
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    expect(world.state.credential, isNull);
    expect(world.store.values, isEmpty);
    expect(world.timers.active, isEmpty);
  });

  test('an expired refresh token is cleared without asking GitHub', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_old',
          refreshToken: 'ghr_old',
          expiresAtMs: nowMs + 100000000,
          refreshExpiresAtMs: nowMs - 1,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    expect(await world.controller.ensureFresh(), isNull);
    expect(world.http.requests, isEmpty);
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    expect(world.store.values, isEmpty);
    expect(world.timers.active, isEmpty);
  });

  test('a failed storage write after refresh keeps the rotated token in memory and rewrites', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final store = _FailingStore({
      workshopAccountKey: _savedAccount(
        token: 'gho_old',
        refreshToken: 'ghr_old',
        expiresAtMs: nowMs - 1,
        refreshExpiresAtMs: nowMs + 100000000,
      ),
    })..failWrites = 1;
    final world = _World(store: store, clock: () => now);
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/oauth/access_token'] = [_refreshed(token: 'gho_new', refresh: 'ghr_new')];
    final fresh = await world.controller.ensureFresh();
    expect(fresh?.token, 'gho_new');
    expect(world.state.phase, WorkshopAccountPhase.signedIn);
    expect((world.state.credential!.token, world.state.credential!.refreshToken), ('gho_new', 'ghr_new'));
    expect((jsonDecode(store.values[workshopAccountKey]!) as Map)['token'], 'gho_old');
    final retry = world.timers.active.firstWhere((timer) => timer.delay == const Duration(seconds: 30));
    await world.timers.fire(retry);
    final stored = jsonDecode(store.values[workshopAccountKey]!) as Map;
    expect((stored['token'], stored['refresh_token']), ('gho_new', 'ghr_new'));
    expect((await world.controller.ensureFresh())?.token, 'gho_new');
    expect(world.http.requests, hasLength(1));
  });

  test('a rotated refresh token stays authoritative after a failed storage write', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final store = _FailingStore({
      workshopAccountKey: _savedAccount(
        token: 'gho_old',
        refreshToken: 'ghr_old',
        expiresAtMs: nowMs - 1,
        refreshExpiresAtMs: nowMs + 100000000,
      ),
    })..failWrites = 1;
    final world = _World(store: store, clock: () => now);
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/oauth/access_token'] = [
      _refreshed(token: 'gho_mid', refresh: 'ghr_mid', expiresIn: 1),
      _refreshed(token: 'gho_next', refresh: 'ghr_next'),
    ];
    final first = await world.controller.ensureFresh();
    expect((first?.token, first?.refreshToken), ('gho_mid', 'ghr_mid'));
    final second = await world.controller.ensureFresh();
    expect((second?.token, second?.refreshToken), ('gho_next', 'ghr_next'));
    expect(world.http.requests, hasLength(2));
    expect(Uri.splitQueryString(utf8.decode(world.http.requests.last.body!))['refresh_token'], 'ghr_mid');
    expect((jsonDecode(store.values[workshopAccountKey]!) as Map)['token'], 'gho_next');
  });

  test('recoverRefusedAccount rotates a stored refresh token before forgetting', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_old',
          refreshToken: 'ghr_old',
          expiresAtMs: nowMs + 100000000,
          refreshExpiresAtMs: nowMs + 200000000,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    world.answers['/login/oauth/access_token'] = [_refreshed(token: 'gho_new', refresh: 'ghr_new')];
    expect(await world.controller.recoverRefusedAccount(), isTrue);
    expect(world.state.phase, WorkshopAccountPhase.signedIn);
    expect((world.state.credential!.token, world.state.credential!.refreshToken), ('gho_new', 'ghr_new'));
    expect((jsonDecode(world.store.values[workshopAccountKey]!) as Map)['token'], 'gho_new');
  });

  test('recoverRefusedAccount without a refresh token signs out', () async {
    final world = _World(stored: {workshopAccountKey: _savedAccount()});
    addTearDown(world.container.dispose);
    await world.restored();
    expect(await world.controller.recoverRefusedAccount(), isFalse);
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    expect(world.store.values, isEmpty);
  });

  test('signing out and disposal cancel scheduled refresh timers', () async {
    final now = DateTime.utc(2026, 12, 24, 12);
    final nowMs = now.millisecondsSinceEpoch;
    final world = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_saved',
          refreshToken: 'ghr_saved',
          expiresAtMs: nowMs + const Duration(hours: 8).inMilliseconds,
          refreshExpiresAtMs: nowMs + 100000000,
        ),
      },
    );
    addTearDown(world.container.dispose);
    await world.restored();
    expect(world.timers.active, hasLength(1));
    await world.controller.signOut();
    expect(world.state.phase, WorkshopAccountPhase.signedOut);
    expect(world.store.values, isEmpty);
    expect(world.timers.active, isEmpty);

    final disposed = _World(
      clock: () => now,
      stored: {
        workshopAccountKey: _savedAccount(
          token: 'gho_saved',
          refreshToken: 'ghr_saved',
          expiresAtMs: nowMs + const Duration(hours: 8).inMilliseconds,
          refreshExpiresAtMs: nowMs + 100000000,
        ),
      },
    );
    await disposed.restored();
    expect(disposed.timers.active, hasLength(1));
    disposed.container.dispose();
    expect(disposed.timers.active, isEmpty);
  });
}

/// Holds the first write open until the test lets it finish.
class _GatedStore extends MemorySecretStore {
  final writing = Completer<void>(), gate = Completer<void>();

  @override
  Future<void> write(String key, String value) async {
    if (!writing.isCompleted) {
      writing.complete();
      await gate.future;
    }
    await super.write(key, value);
  }
}

class _FailingStore extends MemorySecretStore {
  _FailingStore([Map<String, String>? initial]) : super(initial);
  int failWrites = 0;

  @override
  Future<void> write(String key, String value) async {
    if (failWrites > 0) {
      failWrites--;
      throw StateError('write failed');
    }
    await super.write(key, value);
  }
}
