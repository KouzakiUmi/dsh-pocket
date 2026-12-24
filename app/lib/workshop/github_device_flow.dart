// GitHub's OAuth device flow, how authors sign in to the Creative Workshop:
// the App needs neither a client secret nor a redirect back into itself.
//
//   requestCode()  POST github.com/login/device/code → a short code the person
//                  types at github.com/login/device
//   pollToken()    POST github.com/login/oauth/access_token, every `interval`,
//                  until they approve, decline, or the code expires
//   user()         GET api.github.com/user → the account's id and login
//
// The workshop asks for no scope, so its token can only read the public
// profile, which is all the Worker checks; the pull request account asks for
// `repo` (state/pull_request/). Both hosts go through the workshop's no-redirect
// transport, one per origin, and no token appears in an error or toString.

import 'dart:convert';

import 'workshop_client.dart' show workshopResponseJson, workshopTransportError;
import 'workshop_http.dart';
import 'workshop_models.dart';

final githubWebOrigin = Uri.parse('https://github.com');
final githubApiOrigin = Uri.parse('https://api.github.com');
final _token = RegExp(r'^[A-Za-z0-9_]{1,255}$');

/// A token answer from GitHub's OAuth endpoint. [refreshToken] and the
/// expiries are absent for older GitHub Apps and stored accounts.
class GitHubTokenGrant {
  const GitHubTokenGrant({required this.token, this.refreshToken, this.accessExpiresIn, this.refreshExpiresIn});
  final String token;
  final String? refreshToken;
  final Duration? accessExpiresIn, refreshExpiresIn;
  @override
  String toString() => 'GitHubTokenGrant(redacted)';
}

class GitHubDeviceCode {
  const GitHubDeviceCode({
    required this.deviceCode,
    required this.userCode,
    required this.verificationUri,
    required this.expiresIn,
    required this.interval,
  });

  /// Whoever holds this and the public client id can collect the token.
  final String deviceCode;
  final String userCode;
  final Uri verificationUri;
  final Duration expiresIn, interval;
  @override
  String toString() => 'GitHubDeviceCode(redacted)';
}

enum GitHubPollStatus { pending, slowDown, expired, denied, token }

class GitHubTokenPoll {
  const GitHubTokenPoll._(this.status, {this.grant});
  final GitHubPollStatus status;

  /// Set only for [GitHubPollStatus.token].
  final GitHubTokenGrant? grant;
  String? get token => grant?.token;
  String? get refreshToken => grant?.refreshToken;
  Duration? get accessExpiresIn => grant?.accessExpiresIn;
  Duration? get refreshExpiresIn => grant?.refreshExpiresIn;
  @override
  String toString() => 'GitHubTokenPoll(${status.name})';
}

class GitHubDeviceFlow {
  GitHubDeviceFlow(WorkshopHttp Function(Uri origin) createHttp)
    : _web = createHttp(githubWebOrigin),
      _api = createHttp(githubApiOrigin);
  final WorkshopHttp _web, _api;

  void close() {
    _web.close();
    _api.close();
  }

  Future<GitHubDeviceCode> requestCode(String clientId, {String scope = ''}) async {
    final m = await _form('/login/device/code', {'client_id': clientId, 'scope': scope});
    if (const {'incorrect_client_credentials', 'device_flow_disabled'}.contains(m['error'])) {
      workshopInvalid('workshop_account_unconfigured');
    }
    final device = m['device_code'], user = m['user_code'], expires = m['expires_in'];
    final interval = m['interval'] ?? 5;
    final verification = m['verification_uri'] is String ? Uri.tryParse(m['verification_uri'] as String) : null;
    if (!workshopText(device, 255) ||
        user is! String ||
        !RegExp(r'^[A-Z0-9-]{1,32}$').hasMatch(user) ||
        verification == null ||
        verification.scheme != 'https' ||
        verification.host != 'github.com' ||
        verification.hasPort ||
        verification.userInfo.isNotEmpty ||
        expires is! int ||
        expires < 1 ||
        interval is! int ||
        interval < 1) {
      workshopInvalid('workshop_account_unavailable');
    }
    return GitHubDeviceCode(
      deviceCode: device as String,
      userCode: user,
      verificationUri: verification,
      expiresIn: Duration(seconds: expires),
      interval: Duration(seconds: interval),
    );
  }

  Future<GitHubTokenPoll> pollToken(String clientId, GitHubDeviceCode code) async {
    final m = await _form('/login/oauth/access_token', {
      'client_id': clientId,
      'device_code': code.deviceCode,
      'grant_type': 'urn:ietf:params:oauth:grant-type:device_code',
    });
    final status = switch (m['error']) {
      'authorization_pending' => GitHubPollStatus.pending,
      'slow_down' => GitHubPollStatus.slowDown,
      'expired_token' => GitHubPollStatus.expired,
      'access_denied' => GitHubPollStatus.denied,
      null => GitHubPollStatus.token,
      _ => workshopInvalid('workshop_account_unavailable'),
    };
    if (status != GitHubPollStatus.token) return GitHubTokenPoll._(status);
    return GitHubTokenPoll._(status, grant: _readGrant(m));
  }

  /// Exchanges the rotating refresh token from a device-flow grant for a new
  /// access token. GitHub invalidates both the old access and refresh token as
  /// soon as this succeeds, so callers must persist the new answer before
  /// publishing it. A refused or revoked refresh token reads as
  /// `workshop_account_auth_invalid`; network and server failures remain
  /// retryable through the transport error codes.
  Future<GitHubTokenGrant> refreshToken(String clientId, String refreshToken) async {
    if (!_token.hasMatch(refreshToken)) workshopInvalid('workshop_account_auth_invalid');
    final m = await _form('/login/oauth/access_token', {
      'client_id': clientId,
      'grant_type': 'refresh_token',
      'refresh_token': refreshToken,
    }, unauthorizedCode: 'workshop_account_auth_invalid');
    final error = m['error'];
    if (error != null) {
      if (error == 'bad_refresh_token' || error == 'invalid_grant') {
        workshopInvalid('workshop_account_auth_invalid');
      }
      if (error == 'incorrect_client_credentials' || error == 'device_flow_disabled') {
        workshopInvalid('workshop_account_unconfigured');
      }
      workshopInvalid('workshop_account_unavailable');
    }
    return _readGrant(m, refresh: true);
  }

  /// Parses the optional expiring-user-token fields GitHub includes when the
  /// App has expiring tokens enabled. Invalid optional fields are a bad
  /// response; omitting them keeps the legacy non-expiring behaviour.
  GitHubTokenGrant _readGrant(Map<String, Object?> m, {bool refresh = false}) {
    final token = m['access_token'];
    if (token is! String || !_token.hasMatch(token)) {
      workshopInvalid('workshop_account_unavailable');
    }
    final int? expires = switch (m['expires_in']) {
      null => null,
      final int seconds when seconds > 0 => seconds,
      _ => throw const WorkshopException('workshop_account_unavailable'),
    };
    final String? refreshToken = switch (m['refresh_token']) {
      null => null,
      final String value when _token.hasMatch(value) => value,
      _ => throw const WorkshopException('workshop_account_unavailable'),
    };
    final int? refreshExpires = switch (m['refresh_token_expires_in']) {
      null => null,
      final int seconds when seconds > 0 => seconds,
      _ => throw const WorkshopException('workshop_account_unavailable'),
    };
    if (refresh && (expires == null || refreshToken == null)) {
      workshopInvalid('workshop_account_unavailable');
    }
    return GitHubTokenGrant(
      token: token,
      refreshToken: refreshToken,
      accessExpiresIn: expires == null ? null : Duration(seconds: expires),
      refreshExpiresIn: refreshExpires == null ? null : Duration(seconds: refreshExpires),
    );
  }

  Future<({int id, String login})> user(String token) async {
    try {
      final response = await _api.request(
        'GET',
        githubApiOrigin.resolve('/user'),
        headers: {
          'authorization': 'Bearer $token',
          'accept': 'application/vnd.github+json',
          'x-github-api-version': '2022-11-28',
        },
      );
      if (response.status != 200) {
        await response.discard();
        workshopInvalid(response.status == 401 ? 'workshop_account_auth_invalid' : 'workshop_account_unavailable');
      }
      final m = workshopMap(await workshopResponseJson(response, maxBytes: 64 * 1024));
      final id = m['id'], login = m['login'];
      if (id is! int || id < 1 || login is! String || !RegExp(r'^[A-Za-z0-9-]{1,39}$').hasMatch(login)) {
        workshopInvalid('workshop_account_unavailable');
      }
      return (id: id, login: login);
    } on Object catch (error) {
      throw workshopTransportError(error);
    }
  }

  /// Checks whether the authenticated user has starred [ownerRepo] (`owner/repo`).
  ///
  /// GitHub answers `204 No Content` when starred and `404 Not Found` when not;
  /// even a zero-scope (`scope: ""`) OAuth token can read public star status.
  /// When `204` confirms the star, a best-effort single-page read with
  /// `application/vnd.github.star+json` extracts the exact `starred_at` instant.
  Future<({bool starred, int? starredAtMs})> checkRepoStarred(String token, String ownerRepo) async {
    try {
      final response = await _api.request(
        'GET',
        githubApiOrigin.resolve('/user/starred/$ownerRepo'),
        headers: {
          'authorization': 'Bearer $token',
          'accept': 'application/vnd.github+json',
          'x-github-api-version': '2022-11-28',
        },
      );
      await response.discard();
      if (response.status == 404) return (starred: false, starredAtMs: null);
      if (response.status == 401) workshopInvalid('workshop_account_auth_invalid');
      if (response.status != 204) workshopInvalid('workshop_account_unavailable');
      final starredAtMs = await _tryReadStarredAt(token, ownerRepo);
      return (starred: true, starredAtMs: starredAtMs);
    } on Object catch (error) {
      throw workshopTransportError(error);
    }
  }

  Future<int?> _tryReadStarredAt(String token, String ownerRepo) async {
    try {
      final response = await _api.request(
        'GET',
        githubApiOrigin.resolve('/user/starred?per_page=50&sort=created&direction=desc'),
        headers: {
          'authorization': 'Bearer $token',
          'accept': 'application/vnd.github.star+json',
          'x-github-api-version': '2022-11-28',
        },
      );
      if (response.status != 200) {
        await response.discard();
        return null;
      }
      final decoded = await workshopResponseJson(response, maxBytes: 512 * 1024);
      if (decoded is! List) return null;
      final target = ownerRepo.toLowerCase();
      for (final item in decoded) {
        if (item is! Map) continue;
        final repo = item['repo'];
        final fullName = repo is Map ? repo['full_name'] : null;
        final starredAt = item['starred_at'];
        if (fullName is String && fullName.toLowerCase() == target && starredAt is String) {
          final parsed = DateTime.tryParse(starredAt);
          if (parsed != null) return parsed.toUtc().millisecondsSinceEpoch;
        }
      }
      return null;
    } on Object {
      return null;
    }
  }

  /// OAuth answers its errors in a JSON body, with 200 from GitHub and 400 per
  /// RFC 8628; anything else (a redirect, an outage page) is not an answer.
  Future<Map<String, Object?>> _form(
    String path,
    Map<String, String> fields, {
    String unauthorizedCode = 'workshop_account_unavailable',
  }) async {
    try {
      final response = await _web.request(
        'POST',
        githubWebOrigin.resolve(path),
        headers: {'accept': 'application/json', 'content-type': 'application/x-www-form-urlencoded'},
        body: utf8.encode(Uri(queryParameters: fields).query),
      );
      final status = response.status;
      if (status != 200 && status != 400) {
        await response.discard();
        if (status == 401) workshopInvalid(unauthorizedCode);
        if (status == 403) workshopInvalid('workshop_account_forbidden');
        workshopInvalid('workshop_account_unavailable');
      }
      return workshopMap(await workshopResponseJson(response, maxBytes: 64 * 1024));
    } on Object catch (error) {
      throw workshopTransportError(error);
    }
  }
}
