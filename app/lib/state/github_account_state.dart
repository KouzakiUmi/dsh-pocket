// A GitHub account used by local Git tools, pull requests or star verification.
// Each caller owns its provider and secure-storage key; only this controller
// handles the opaque credential and token refresh.
//
//   restoring ─► signedOut ─startSignIn()─► awaitingCode ─approved─► signedIn
//                   ▲  ◄── cancelSignIn() / expired / denied ──┘          │
//                   └──────────────── signOut() / markInvalid() ◄──────────┘
//
// Signing out only forgets the token on this phone. Revoking the App's access
// is done on GitHub (Settings → Applications).

import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../github/github_client.dart';
import '../github/github_device_flow.dart';
import '../github/github_http.dart';
import '../remote/secret_store.dart' show SecretStore;
import '../secrets/secure_storage.dart';

/// The same OAuth App is used by every independent GitHub account binding.
const githubClientId = String.fromEnvironment('POCKET_GITHUB_CLIENT_ID', defaultValue: 'Ov23liKO5tYIbbbUrH1G');

enum GitHubAccountPhase { restoring, signedOut, awaitingCode, signedIn }

/// Why the last sign-in attempt ended without an account.
enum GitHubAccountError { expired, denied, network, rejected, unconfigured }

/// A new sign-in is a new account session even for the same GitHub user, so
/// nothing captured for the old token carries over. A refreshed token keeps
/// the same [session] identity.
class GitHubAccountCredential {
  const GitHubAccountCredential(
    this.token, {
    this.refreshToken,
    this.accessExpiresAtMs,
    this.refreshExpiresAtMs,
    this.session,
  });
  final String token;

  /// Rotating refresh token from GitHub's expiring-user-token flow; null for
  /// older stored accounts and non-expiring grants.
  final String? refreshToken;

  /// Epoch milliseconds after which [token] expires; null when unknown.
  final int? accessExpiresAtMs;

  /// Epoch milliseconds after which [refreshToken] can no longer refresh.
  final int? refreshExpiresAtMs;

  /// Stable across token rotation for one sign-in; a new sign-in gets a new
  /// object.
  final Object? session;
  @override
  String toString() => 'GitHubAccountCredential(redacted)';
}

/// Refresh this long before an access token expires.
const githubAccountRefreshSkew = Duration(minutes: 5);

class GitHubAccountState {
  const GitHubAccountState({
    required this.phase,
    this.userCode,
    this.verificationUri,
    this.expiresAt,
    this.id,
    this.login,
    this.credential,
    this.error,
  });
  final GitHubAccountPhase phase;

  /// While [GitHubAccountPhase.awaitingCode]: what to type, and where.
  final String? userCode;
  final Uri? verificationUri;
  final DateTime? expiresAt;

  /// While [GitHubAccountPhase.signedIn].
  final int? id;
  final String? login;
  final GitHubAccountCredential? credential;

  /// The last failed attempt; cleared when the next one starts.
  final GitHubAccountError? error;
}

class _SecureAccountStore implements SecretStore {
  const _SecureAccountStore();
  static const _storage = AppSecureStorage();
  @override
  Future<String?> read(String key) => _storage.read(key: key);
  @override
  Future<void> write(String key, String value) => _storage.write(key: key, value: value);
  @override
  Future<void> delete(String key) => _storage.delete(key: key);
}

/// Tests use MemorySecretStore.
final githubAccountStoreProvider = Provider<SecretStore>((ref) => const _SecureAccountStore());

final githubHttpFactoryProvider = Provider<GitHubHttp Function(Uri)>((ref) => IoGitHubHttp.new);

final githubDeviceFlowProvider = Provider<GitHubDeviceFlow>((ref) {
  final flow = GitHubDeviceFlow(ref.watch(githubHttpFactoryProvider));
  ref.onDispose(flow.close);
  return flow;
});

/// The pause between token polls; tests make it immediate.
final githubAccountWaitProvider = Provider<Future<void> Function(Duration)>(
  (ref) =>
      (interval) => Future<void>.delayed(interval),
);

/// Clock and timer seams for proactive token refresh; tests replace them.
final githubAccountClockProvider = Provider<DateTime Function()>((ref) => DateTime.now);
typedef GitHubAccountTimer = Timer Function(Duration delay, void Function() callback);
final githubAccountTimerProvider = Provider<GitHubAccountTimer>((ref) => Timer.new);

class GitHubAccountController extends Notifier<GitHubAccountState> {
  GitHubAccountController({
    required this.storageKey,
    this.scope = '',
    this.clientId = githubClientId,
    this.legacyStorageKeys = const [],
  });

  /// Where the account is kept, and the OAuth scopes it is asked for.
  final String storageKey, scope;

  /// Null or empty models a build without a configured OAuth App.
  final String? clientId;

  /// Old bindings are removed on restore so a stale token is never mirrored.
  /// Callers must not list credentials they intend to preserve.
  final List<String> legacyStorageKeys;

  /// Bumped by every start, cancel and sign-out, so a poll that is still
  /// running for an earlier attempt can tell it no longer applies.
  int _attempt = 0;
  int _refreshFailures = 0;
  Timer? _refreshTimer;
  Timer? _persistTimer;
  bool _persistDirty = false;
  bool _disposed = false;
  Future<void>? _refreshing;
  String? _validatedToken;
  bool _recheck = false;

  /// Revalidate the current grant, not necessarily rotate it. In particular,
  /// a tools account can be revoked even when it has no published expiry.
  void requestValidation() => _recheck = true;

  static const _signedOut = GitHubAccountState(phase: GitHubAccountPhase.signedOut);
  static const _refreshRetryDelays = [
    Duration(seconds: 30),
    Duration(minutes: 1),
    Duration(minutes: 2),
    Duration(minutes: 5),
  ];

  Future<void>? _restoring;
  Future<void> get ready => _restoring ?? Future<void>.value();

  @override
  GitHubAccountState build() {
    _disposed = false;
    ref.onDispose(() {
      _disposed = true;
      _cancelTimers();
    });
    _restoring = _restore(ref.read(githubAccountStoreProvider), _attempt);
    return const GitHubAccountState(phase: GitHubAccountPhase.restoring);
  }

  SecretStore get _store => ref.read(githubAccountStoreProvider);
  bool _live(int attempt) => !_disposed && ref.mounted && attempt == _attempt;

  /// Changes to the stored account, one after another: a cancelled attempt's
  /// write and its clean-up finish before a later attempt's write starts, so
  /// the clean-up can never delete what the later one saved.
  Future<void> _stored = Future<void>.value();
  Future<void> _inOrder(Future<void> Function() change) {
    final done = _stored.then((_) => change());
    _stored = done.catchError((Object _) {});
    return done;
  }

  Future<void> _restore(SecretStore store, int attempt) async {
    var next = _signedOut;
    try {
      for (final key in legacyStorageKeys) {
        if (key == storageKey) continue;
        try {
          await store.delete(key);
        } on Object {
          // The old key is ignored below even when storage cannot delete it.
        }
      }
      final saved = jsonDecode(await store.read(storageKey) ?? 'null');
      if (saved case {'token': final String token, 'id': final int id, 'login': final String login}
          when RegExp(r'^[A-Za-z0-9_]{1,255}$').hasMatch(token) && id > 0) {
        String? refreshToken;
        int? accessExpiresAtMs, refreshExpiresAtMs;
        if (saved.containsKey('refresh_token')) {
          final raw = saved['refresh_token'];
          if (raw is! String || !RegExp(r'^[A-Za-z0-9_]{1,255}$').hasMatch(raw)) {
            throw const FormatException('stored refresh token');
          }
          refreshToken = raw;
        }
        if (saved.containsKey('expires_at')) {
          final raw = saved['expires_at'];
          if (raw is! int || raw < 1) throw const FormatException('stored access expiry');
          accessExpiresAtMs = raw;
        }
        if (saved.containsKey('refresh_expires_at')) {
          final raw = saved['refresh_expires_at'];
          if (raw is! int || raw < 1) throw const FormatException('stored refresh expiry');
          refreshExpiresAtMs = raw;
        }
        next = GitHubAccountState(
          phase: GitHubAccountPhase.signedIn,
          id: id,
          login: login,
          credential: GitHubAccountCredential(
            token,
            refreshToken: refreshToken,
            accessExpiresAtMs: accessExpiresAtMs,
            refreshExpiresAtMs: refreshExpiresAtMs,
            session: Object(),
          ),
        );
      }
    } on Object {
      // An unreadable record reads as signed out; the next sign-in replaces it.
    }
    if (_live(attempt)) {
      _refreshFailures = 0;
      _validatedToken = null;
      state = next;
      if (next.phase == GitHubAccountPhase.signedIn) _scheduleRefresh();
    }
  }

  /// Asks GitHub for a code, shows it (awaitingCode), then polls until the
  /// person approves it in the browser. Returns once the attempt has ended.
  Future<void> startSignIn() async {
    if (state.phase == GitHubAccountPhase.signedIn || state.phase == GitHubAccountPhase.awaitingCode) return;
    final attempt = ++_attempt;
    _cancelRefreshTimer();
    _refreshFailures = 0;
    _validatedToken = null;
    state = _signedOut;
    final github = ref.read(githubDeviceFlowProvider);
    final wait = ref.read(githubAccountWaitProvider);
    final store = _store;
    try {
      final clientId = await _resolveClientId();
      if (!_live(attempt)) return;
      if (clientId == null || clientId.isEmpty) githubInvalid('github_account_unconfigured');
      final code = await github.requestCode(clientId, scope: scope);
      if (!_live(attempt)) return;
      state = GitHubAccountState(
        phase: GitHubAccountPhase.awaitingCode,
        userCode: code.userCode,
        verificationUri: code.verificationUri,
        expiresAt: DateTime.now().add(code.expiresIn),
      );
      var interval = code.interval;
      while (true) {
        await wait(interval);
        if (!_live(attempt)) return;
        final poll = await github.pollToken(clientId, code);
        if (!_live(attempt)) return;
        switch (poll.status) {
          case GitHubPollStatus.pending:
            continue;
          case GitHubPollStatus.slowDown:
            interval += const Duration(seconds: 5);
            continue;
          case GitHubPollStatus.expired || GitHubPollStatus.denied:
            state = GitHubAccountState(
              phase: GitHubAccountPhase.signedOut,
              error: poll.status == GitHubPollStatus.expired ? GitHubAccountError.expired : GitHubAccountError.denied,
            );
            return;
          case GitHubPollStatus.token:
            final grant = poll.grant!;
            final token = grant.token;
            final user = await github.user(token);
            if (!_live(attempt)) return;
            _validatedToken = token;
            _recheck = false;
            final nowMs = _now().millisecondsSinceEpoch;
            final credential = GitHubAccountCredential(
              token,
              refreshToken: grant.refreshToken,
              accessExpiresAtMs: grant.accessExpiresIn == null ? null : nowMs + grant.accessExpiresIn!.inMilliseconds,
              refreshExpiresAtMs: grant.refreshExpiresIn == null
                  ? null
                  : nowMs + grant.refreshExpiresIn!.inMilliseconds,
              session: Object(),
            );
            // Written before the state changes, so a sign-out that arrives
            // meanwhile deletes after this write rather than before it.
            await _inOrder(() async {
              try {
                await store.write(storageKey, _accountJson(user.id, user.login, credential));
              } on Object {
                // Still signed in for this run; the next start asks again.
              }
              // Cancelled while the write ran: what was just stored must not
              // sign the person in on the next start.
              if (!_live(attempt)) {
                try {
                  await store.delete(storageKey);
                } on Object {
                  // Restored next start; the person can sign out from there.
                }
              }
            });
            if (!_live(attempt)) return;
            _refreshFailures = 0;
            state = GitHubAccountState(
              phase: GitHubAccountPhase.signedIn,
              id: user.id,
              login: user.login,
              credential: credential,
            );
            _scheduleRefresh();
            return;
        }
      }
    } on Object catch (error) {
      if (!_live(attempt)) return;
      final code = error is GitHubException ? error.code : null;
      final rejected =
          code == 'github_account_forbidden' ||
          code == 'github_account_auth_invalid' ||
          (error is GitHubException && error.status == 403);
      state = GitHubAccountState(
        phase: GitHubAccountPhase.signedOut,
        error: code == 'github_account_unconfigured'
            ? GitHubAccountError.unconfigured
            : rejected
            ? GitHubAccountError.rejected
            : GitHubAccountError.network,
      );
    }
  }

  /// Stops waiting for approval. A code already approved on GitHub just
  /// expires unused. A sheet closing as the app shuts down may call this late.
  void cancelSignIn() {
    if (!ref.mounted || state.phase == GitHubAccountPhase.restoring || state.phase == GitHubAccountPhase.signedIn)
      return;
    _attempt++;
    _cancelRefreshTimer();
    state = _signedOut;
  }

  /// Forgets the token on this phone. Throws, and stays signed in, when the
  /// stored copy cannot be deleted: it would come back on the next start.
  Future<void> signOut() async {
    _attempt++;
    _cancelTimers();
    final store = _store;
    try {
      await _inOrder(() => store.delete(storageKey));
    } on Object {
      if (_live(_attempt) && state.phase == GitHubAccountPhase.signedIn) {
        _scheduleRefresh();
        if (_persistDirty) _schedulePersistRetry();
      }
      rethrow;
    }
    _refreshFailures = 0;
    _persistDirty = false;
    _validatedToken = null;
    if (ref.mounted && !_disposed) state = _signedOut;
  }

  /// GitHub no longer accepts this token (revoked, or the App's access
  /// removed), so ask for a new sign-in.
  Future<void> markInvalid() async {
    if (state.phase != GitHubAccountPhase.signedIn) return;
    _attempt++;
    _cancelTimers();
    _refreshFailures = 0;
    _persistDirty = false;
    _validatedToken = null;
    if (ref.mounted && !_disposed) state = _signedOut;
    final store = _store;
    try {
      await _inOrder(() => store.delete(storageKey));
    } on Object {
      // The next start restores it and the caller refuses it again.
    }
  }

  /// Returns a usable credential, refreshing it first when it has expired or
  /// is within [githubAccountRefreshSkew] of expiry and a refresh token is
  /// stored. Returns null once the account is signed out. A transient refresh
  /// failure keeps the account and schedules a retry, then throws its stable
  /// transport error so callers do not use a failed refresh as a token.
  Future<GitHubAccountCredential?> ensureFresh({bool force = false, bool validate = false}) async {
    if (_disposed || !ref.mounted) return null;
    final current = state;
    final credential = current.credential;
    if (current.phase != GitHubAccountPhase.signedIn || credential == null) return null;
    final attempt = _attempt;
    final nowMs = _now().millisecondsSinceEpoch;
    if (_refreshTokenExpired(credential, nowMs)) {
      await _forgetInvalid(credential);
      return null;
    }
    var usable = credential;
    if (force || _needsRefresh(credential, nowMs)) {
      if (credential.refreshToken == null) {
        if (!validate) return credential;
      } else {
        await _awaitRefresh();
        if (!_live(attempt)) return null;
        final after = state;
        final next = after.phase == GitHubAccountPhase.signedIn ? after.credential : null;
        if (next == null || !identical(credential.session, next.session)) return null;
        usable = next;
      }
    }
    if (!validate || (!_recheck && _validatedToken == usable.token)) return usable;
    bool stillCurrent() => _live(attempt) && identical(state.credential, usable);
    try {
      final user = await ref.read(githubDeviceFlowProvider).user(usable.token);
      if (!stillCurrent()) return null;
      if (user.id != current.id) {
        await _forgetInvalid(usable);
        return null;
      }
      _validatedToken = usable.token;
      _recheck = false;
      return usable;
    } on GitHubException catch (error) {
      // A delayed 401 for the previous sign-in cannot revoke its replacement.
      if (!stillCurrent()) return null;
      // Only an explicit refusal invalidates the grant. A network or service
      // failure must not sign out a credential that GitHub may still accept.
      if (error.code != 'github_account_auth_invalid') {
        if (_recheck) rethrow;
        return usable;
      }
      final recovered = await recoverRefusedAccount();
      if (!recovered || !_live(attempt)) return null;
      final next = state.credential;
      if (next == null || !identical(usable.session, next.session)) return null;
      // A successful refresh response is already proof that GitHub issued the
      // replacement token; do not spend another API request validating it.
      _validatedToken = next.token;
      return next;
    }
  }

  /// Tries rotating a refused account's refresh token first; only a refused or
  /// expired refresh credential forgets the account. Transient failures keep
  /// it for a later try.
  Future<bool> recoverRefusedAccount() async {
    if (_disposed || !ref.mounted) return false;
    final current = state;
    final credential = current.credential;
    if (current.phase != GitHubAccountPhase.signedIn || credential == null) return false;
    if (credential.refreshToken == null) {
      await markInvalid();
      return false;
    }
    final nowMs = _now().millisecondsSinceEpoch;
    if (_refreshTokenExpired(credential, nowMs)) {
      await _forgetInvalid(credential);
      return false;
    }
    try {
      await _awaitRefresh();
    } on Object {
      return false;
    }
    if (_disposed || !ref.mounted) return false;
    final after = state;
    return after.phase == GitHubAccountPhase.signedIn &&
        after.credential != null &&
        !identical(after.credential, credential);
  }

  DateTime _now() => ref.read(githubAccountClockProvider)();

  bool _needsRefresh(GitHubAccountCredential credential, int nowMs) {
    final expiresAt = credential.accessExpiresAtMs;
    return credential.refreshToken != null &&
        expiresAt != null &&
        nowMs >= expiresAt - githubAccountRefreshSkew.inMilliseconds;
  }

  bool _refreshTokenExpired(GitHubAccountCredential credential, int nowMs) {
    final expiresAt = credential.refreshExpiresAtMs;
    return credential.refreshToken != null && expiresAt != null && nowMs >= expiresAt;
  }

  Future<void> _awaitRefresh() => _refreshing ?? _refreshShared();

  Future<void> _refreshShared() {
    final pending = _refreshing;
    if (pending != null) return pending;
    late final Future<void> run;
    run = _refreshCredential().whenComplete(() {
      if (identical(_refreshing, run)) _refreshing = null;
    });
    _refreshing = run;
    return run;
  }

  Future<void> _refreshCredential() async {
    if (_disposed || !ref.mounted) return;
    final start = state;
    final previous = start.credential;
    final id = start.id;
    final login = start.login;
    if (start.phase != GitHubAccountPhase.signedIn || previous == null || id == null || login == null) return;
    final refreshToken = previous.refreshToken;
    if (refreshToken == null) return;
    final attempt = _attempt;
    final nowMs = _now().millisecondsSinceEpoch;
    if (_refreshTokenExpired(previous, nowMs)) {
      await _forgetInvalid(previous);
      return;
    }
    final String? clientId;
    try {
      clientId = await _resolveClientId();
    } on Object catch (error) {
      if (!_live(attempt) || !identical(state.credential, previous)) return;
      _recordRefreshFailure();
      throw githubTransportError(error);
    }
    if (!_live(attempt) || !identical(state.credential, previous)) return;
    if (clientId == null || clientId.isEmpty) {
      _recordRefreshFailure();
      throw const GitHubException('github_account_unconfigured');
    }
    final GitHubTokenGrant grant;
    try {
      grant = await ref.read(githubDeviceFlowProvider).refreshToken(clientId, refreshToken);
    } on Object catch (error) {
      final failure = githubTransportError(error);
      if (!_live(attempt) || !identical(state.credential, previous)) return;
      if (failure.code == 'github_account_auth_invalid') {
        await _forgetInvalid(previous);
        return;
      }
      _recordRefreshFailure();
      throw failure;
    }
    if (!_live(attempt) || !identical(state.credential, previous)) return;
    final refreshedAtMs = _now().millisecondsSinceEpoch;
    final newCredential = GitHubAccountCredential(
      grant.token,
      refreshToken: grant.refreshToken ?? refreshToken,
      accessExpiresAtMs: grant.accessExpiresIn == null ? null : refreshedAtMs + grant.accessExpiresIn!.inMilliseconds,
      refreshExpiresAtMs: grant.refreshExpiresIn == null
          ? previous.refreshExpiresAtMs
          : refreshedAtMs + grant.refreshExpiresIn!.inMilliseconds,
      session: previous.session ?? Object(),
    );
    final nextState = GitHubAccountState(
      phase: GitHubAccountPhase.signedIn,
      id: id,
      login: login,
      credential: newCredential,
    );
    var persisted = true;
    await _inOrder(() async {
      if (!_live(attempt) || !identical(state.credential, previous)) return;
      try {
        await _store.write(storageKey, _accountJson(id, login, newCredential));
      } on Object {
        persisted = false;
      }
      if (!_live(attempt)) {
        try {
          await _store.delete(storageKey);
        } on Object {
          // The next start will ask for a new sign-in.
        }
      }
    });
    if (!_live(attempt)) return;
    _refreshFailures = 0;
    _validatedToken = grant.token;
    _recheck = false;
    state = nextState;
    if (persisted) {
      _persistDirty = false;
      _cancelPersistTimer();
    } else {
      // The old refresh token was already consumed on GitHub. Keep the new
      // credential in memory and rewrite storage on a short timer instead of
      // ever falling back to the consumed token.
      _persistDirty = true;
      _schedulePersistRetry();
    }
    _scheduleRefresh();
  }

  Future<String?> _resolveClientId() async => clientId;

  void _recordRefreshFailure() {
    _refreshFailures++;
    _scheduleRefresh();
  }

  Future<void> _forgetInvalid(GitHubAccountCredential failed) async {
    if (_disposed || !ref.mounted) return;
    if (state.phase != GitHubAccountPhase.signedIn || !identical(state.credential, failed)) return;
    await markInvalid();
  }

  void _scheduleRefresh() {
    _cancelRefreshTimer();
    if (_disposed || !ref.mounted) return;
    final current = state;
    final credential = current.credential;
    if (current.phase != GitHubAccountPhase.signedIn || credential == null || credential.refreshToken == null) {
      return;
    }
    final nowMs = _now().millisecondsSinceEpoch;
    int? dueMs;
    if (_refreshFailures > 0) {
      dueMs = nowMs + _retryDelay(_refreshFailures).inMilliseconds;
    } else {
      final expiresAt = credential.accessExpiresAtMs;
      if (expiresAt != null) {
        final scheduled = expiresAt - githubAccountRefreshSkew.inMilliseconds;
        dueMs = scheduled <= nowMs ? nowMs : scheduled;
      }
    }
    final refreshExpiresAt = credential.refreshExpiresAtMs;
    if (refreshExpiresAt != null) {
      final expiryDue = refreshExpiresAt <= nowMs ? nowMs : refreshExpiresAt;
      if (dueMs == null || expiryDue < dueMs) dueMs = expiryDue;
    }
    if (dueMs == null) return;
    final delay = dueMs <= nowMs ? Duration.zero : Duration(milliseconds: dueMs - nowMs);
    _refreshTimer = ref.read(githubAccountTimerProvider)(delay, () {
      _refreshTimer = null;
      unawaited(_onRefreshTimer());
    });
  }

  Duration _retryDelay(int failures) {
    final index = failures < 1
        ? 0
        : failures > _refreshRetryDelays.length
        ? _refreshRetryDelays.length - 1
        : failures - 1;
    return _refreshRetryDelays[index];
  }

  Future<void> _onRefreshTimer() async {
    if (_disposed || !ref.mounted) return;
    try {
      await ensureFresh();
    } on Object {
      // The failure already recorded its retry timer.
    }
    if (_disposed || !ref.mounted) return;
    if (state.phase == GitHubAccountPhase.signedIn && _refreshTimer == null) _scheduleRefresh();
  }

  void _schedulePersistRetry() {
    _cancelPersistTimer();
    if (_disposed || !ref.mounted) return;
    _persistTimer = ref.read(githubAccountTimerProvider)(const Duration(seconds: 30), () {
      _persistTimer = null;
      unawaited(_retryPersist());
    });
  }

  Future<void> _retryPersist() async {
    if (_disposed || !ref.mounted) return;
    final current = state;
    final credential = current.credential;
    if (!_persistDirty ||
        current.phase != GitHubAccountPhase.signedIn ||
        credential == null ||
        current.id == null ||
        current.login == null) {
      _persistDirty = false;
      return;
    }
    final id = current.id!, login = current.login!;
    final attempt = _attempt;
    var persisted = true;
    await _inOrder(() async {
      if (!_live(attempt) || !identical(state.credential, credential)) return;
      try {
        await _store.write(storageKey, _accountJson(id, login, credential));
      } on Object {
        persisted = false;
      }
      if (!_live(attempt)) {
        try {
          await _store.delete(storageKey);
        } on Object {
          // The next start will ask for a new sign-in.
        }
      }
    });
    if (_disposed || !ref.mounted || !_live(attempt)) return;
    if (persisted && identical(state.credential, credential)) {
      _persistDirty = false;
      _cancelPersistTimer();
    } else if (_persistDirty) {
      _schedulePersistRetry();
    }
  }

  void _cancelRefreshTimer() {
    _refreshTimer?.cancel();
    _refreshTimer = null;
  }

  void _cancelPersistTimer() {
    _persistTimer?.cancel();
    _persistTimer = null;
  }

  void _cancelTimers() {
    _cancelRefreshTimer();
    _cancelPersistTimer();
  }

  String _accountJson(int id, String login, GitHubAccountCredential credential) => jsonEncode({
    'token': credential.token,
    'id': id,
    'login': login,
    if (credential.refreshToken != null) 'refresh_token': credential.refreshToken,
    if (credential.accessExpiresAtMs != null) 'expires_at': credential.accessExpiresAtMs,
    if (credential.refreshExpiresAtMs != null) 'refresh_expires_at': credential.refreshExpiresAtMs,
  });
}
