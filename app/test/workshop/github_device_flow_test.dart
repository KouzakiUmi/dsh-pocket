import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/update/update_http.dart';
import 'package:dsh_app/workshop/github_device_flow.dart';
import 'package:dsh_app/workshop/workshop_models.dart' show WorkshopException;
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

Map<String, Object?> deviceCodeJson({String uri = 'https://github.com/login/device'}) => {
  'device_code': 'device_secret_0123',
  'user_code': 'WDJB-MJHT',
  'verification_uri': uri,
  'expires_in': 900,
  'interval': 5,
};

GitHubDeviceCode _code() => GitHubDeviceCode(
  deviceCode: 'device_secret_0123',
  userCode: 'WDJB-MJHT',
  verificationUri: Uri.parse('https://github.com/login/device'),
  expiresIn: const Duration(minutes: 15),
  interval: const Duration(seconds: 5),
);

void main() {
  late FakeWorkshopHttp http;
  late GitHubDeviceFlow flow;
  final origins = <Uri>[];

  setUp(() {
    origins.clear();
    http = FakeWorkshopHttp((method, url, headers, body) => throw StateError('unexpected $url'));
    flow = GitHubDeviceFlow((origin) {
      origins.add(origin);
      return http;
    });
  });

  test('asks github.com for a code with no scope and reads it', () async {
    http.route = (method, url, headers, body) => workshopJsonResponse(deviceCodeJson());
    final code = await flow.requestCode('Iv1.test');
    expect(origins, [Uri.parse('https://github.com'), Uri.parse('https://api.github.com')]);
    final request = http.requests.single;
    expect((request.method, request.url.toString()), ('POST', 'https://github.com/login/device/code'));
    expect(request.headers['accept'], 'application/json');
    expect(Uri.splitQueryString(utf8.decode(request.body!)), {'client_id': 'Iv1.test', 'scope': ''});
    expect((code.userCode, code.verificationUri.toString()), ('WDJB-MJHT', 'https://github.com/login/device'));
    expect((code.expiresIn, code.interval), (const Duration(minutes: 15), const Duration(seconds: 5)));
    expect(code.toString(), isNot(contains('device_secret')));
  });

  test('a verification page that is not https on github.com is refused', () async {
    for (final uri in [
      'http://github.com/login/device',
      'https://github.com.example/login/device',
      'https://evil.example/login/device',
      'https://user@github.com/login/device',
    ]) {
      http.route = (method, url, headers, body) => workshopJsonResponse(deviceCodeJson(uri: uri));
      await expectLater(flow.requestCode('Iv1.test'), workshopError('workshop_account_unavailable'), reason: uri);
    }
  });

  test('a disabled device flow or unknown client reads as unconfigured', () async {
    http.route = (method, url, headers, body) => workshopJsonResponse({'error': 'device_flow_disabled'}, status: 400);
    await expectLater(flow.requestCode('Iv1.test'), workshopError('workshop_account_unconfigured'));
  });

  test('a 403 response reads as rejected instead of unavailable', () async {
    http.route = (method, url, headers, body) => workshopJsonResponse({'message': 'Forbidden'}, status: 403);
    await expectLater(flow.requestCode('Iv1.test'), workshopError('workshop_account_forbidden'));
  });

  test('a redirect is not an answer', () async {
    http.route = (method, url, headers, body) => UpdateHttpResponse(
      status: 302,
      headers: const {'location': 'https://elsewhere.example/'},
      body: const Stream.empty(),
    );
    await expectLater(flow.requestCode('Iv1.test'), workshopError('workshop_account_unavailable'));
  });

  test('polling reads pending, slow_down, then the token, sending the device grant', () async {
    final answers = [
      {'error': 'authorization_pending'},
      {'error': 'slow_down', 'interval': 10},
      {'access_token': 'gho_test_token_1', 'token_type': 'bearer', 'scope': ''},
    ];
    http.route = (method, url, headers, body) => workshopJsonResponse(answers.removeAt(0));
    final code = _code();
    final polls = [for (var i = 0; i < 3; i++) await flow.pollToken('Iv1.test', code)];
    expect(polls.map((poll) => poll.status), [
      GitHubPollStatus.pending,
      GitHubPollStatus.slowDown,
      GitHubPollStatus.token,
    ]);
    expect(polls.last.token, 'gho_test_token_1');
    expect(polls.last.toString(), isNot(contains('gho_')));
    final request = http.requests.first;
    expect(request.url.toString(), 'https://github.com/login/oauth/access_token');
    expect(Uri.splitQueryString(utf8.decode(request.body!)), {
      'client_id': 'Iv1.test',
      'device_code': 'device_secret_0123',
      'grant_type': 'urn:ietf:params:oauth:grant-type:device_code',
    });
  });

  test('expired and denied codes end the poll; other errors are failures', () async {
    final code = _code();
    for (final (error, status) in [
      ('expired_token', GitHubPollStatus.expired),
      ('access_denied', GitHubPollStatus.denied),
    ]) {
      http.route = (method, url, headers, body) => workshopJsonResponse({'error': error}, status: 400);
      expect((await flow.pollToken('Iv1.test', code)).status, status);
    }
    http.route = (method, url, headers, body) => workshopJsonResponse({'error': 'incorrect_device_code'});
    await expectLater(flow.pollToken('Iv1.test', code), workshopError('workshop_account_unavailable'));
    http.route = (method, url, headers, body) => workshopJsonResponse({'access_token': 'not a token'});
    await expectLater(flow.pollToken('Iv1.test', code), workshopError('workshop_account_unavailable'));
  });

  test('reads the profile from api.github.com with the token', () async {
    http.route = (method, url, headers, body) =>
        workshopJsonResponse({'id': 583231, 'login': 'octo-cat', 'name': 'Octo'});
    expect(await flow.user('gho_test_token_1'), (id: 583231, login: 'octo-cat'));
    final request = http.requests.single;
    expect((request.method, request.url.toString()), ('GET', 'https://api.github.com/user'));
    expect(request.headers, {
      'authorization': 'Bearer gho_test_token_1',
      'accept': 'application/vnd.github+json',
      'x-github-api-version': '2022-11-28',
    });
    http.route = (method, url, headers, body) => workshopJsonResponse({'message': 'Bad credentials'}, status: 401);
    await expectLater(flow.user('gho_test_token_1'), workshopError('workshop_account_auth_invalid'));
    http.route = (method, url, headers, body) => throw const SocketException('offline');
    await expectLater(flow.user('gho_test_token_1'), workshopError('workshop_network'));
  });

  test('checks whether KouzakiUmi/dsh-pocket is starred (204 with starred_at, 404 unstarred, 401 invalid)', () async {
    http.route = (method, url, headers, body) {
      if (url.path == '/user/starred/KouzakiUmi/dsh-pocket') {
        expect(headers['authorization'], 'Bearer gho_test_token_1');
        expect(headers['accept'], 'application/vnd.github+json');
        return UpdateHttpResponse(status: 204, headers: const {}, body: const Stream.empty());
      }
      if (url.path == '/user/starred') {
        expect(headers['accept'], 'application/vnd.github.star+json');
        return workshopJsonResponse([
          {
            'starred_at': '2026-12-01T08:30:00Z',
            'repo': {'full_name': 'KouzakiUmi/DSH-Pocket'},
          },
        ]);
      }
      throw StateError('unexpected $url');
    };
    final starred = await flow.checkRepoStarred('gho_test_token_1', 'KouzakiUmi/dsh-pocket');
    expect(starred.starred, isTrue);
    expect(starred.starredAtMs, DateTime.utc(2026, 12, 1, 8, 30).millisecondsSinceEpoch);

    // 204 still succeeds even if the optional starred_at feed is unavailable.
    http.route = (method, url, headers, body) {
      if (url.path == '/user/starred/KouzakiUmi/dsh-pocket') {
        return UpdateHttpResponse(status: 204, headers: const {}, body: const Stream.empty());
      }
      return workshopJsonResponse({'message': 'server error'}, status: 502);
    };
    expect(await flow.checkRepoStarred('gho_test_token_1', 'KouzakiUmi/dsh-pocket'), (
      starred: true,
      starredAtMs: null,
    ));

    // 404 means the account has not starred the repository yet.
    http.route = (method, url, headers, body) =>
        UpdateHttpResponse(status: 404, headers: const {}, body: const Stream.empty());
    expect(await flow.checkRepoStarred('gho_test_token_1', 'KouzakiUmi/dsh-pocket'), (
      starred: false,
      starredAtMs: null,
    ));

    // 401 surfaces expired/revoked OAuth credential cleanly.
    http.route = (method, url, headers, body) => workshopJsonResponse({'message': 'Bad credentials'}, status: 401);
    await expectLater(
      flow.checkRepoStarred('gho_test_token_1', 'KouzakiUmi/dsh-pocket'),
      workshopError('workshop_account_auth_invalid'),
    );
  });

  test('polling reads optional expiry and refresh rotation fields', () async {
    http.route = (method, url, headers, body) => workshopJsonResponse({
      'access_token': 'gho_test_token_1',
      'token_type': 'bearer',
      'scope': '',
      'expires_in': 28800,
      'refresh_token': 'ghr_refresh_1',
      'refresh_token_expires_in': 15811200,
    });
    final poll = await flow.pollToken('Iv1.test', _code());
    expect(poll.status, GitHubPollStatus.token);
    expect((poll.token, poll.refreshToken), ('gho_test_token_1', 'ghr_refresh_1'));
    expect(poll.accessExpiresIn, const Duration(hours: 8));
    expect(poll.refreshExpiresIn, const Duration(days: 183));
    expect(poll.toString(), isNot(contains('gho_')));
    expect(poll.grant!.toString(), isNot(contains('gho_')));
    expect(poll.grant!.toString(), isNot(contains('ghr_')));
  });

  test('a token answer without expiry fields stays non-expiring', () async {
    http.route = (method, url, headers, body) =>
        workshopJsonResponse({'access_token': 'gho_test_token_1', 'token_type': 'bearer'});
    final poll = await flow.pollToken('Iv1.test', _code());
    expect(poll.status, GitHubPollStatus.token);
    expect(poll.token, 'gho_test_token_1');
    expect((poll.refreshToken, poll.accessExpiresIn, poll.refreshExpiresIn), (null, null, null));
  });

  test('malformed optional expiry or refresh fields are refused', () async {
    final bad = <Map<String, Object?>>[
      {'access_token': 'gho_test_token_1', 'expires_in': 0},
      {'access_token': 'gho_test_token_1', 'expires_in': '28800'},
      {'access_token': 'gho_test_token_1', 'refresh_token': 'not a token'},
      {'access_token': 'gho_test_token_1', 'refresh_token': ''},
      {'access_token': 'gho_test_token_1', 'refresh_token': 7},
      {'access_token': 'gho_test_token_1', 'refresh_token_expires_in': -1},
      {'access_token': 'gho_test_token_1', 'refresh_token_expires_in': 1.5},
    ];
    for (final answer in bad) {
      http.route = (method, url, headers, body) => workshopJsonResponse(answer);
      await expectLater(
        flow.pollToken('Iv1.test', _code()),
        workshopError('workshop_account_unavailable'),
        reason: '$answer',
      );
    }
  });

  test('refreshing exchanges the rotation token for a new grant', () async {
    http.route = (method, url, headers, body) => workshopJsonResponse({
      'access_token': 'gho_new_token_2',
      'token_type': 'bearer',
      'scope': 'repo',
      'expires_in': 28800,
      'refresh_token': 'ghr_refresh_2',
      'refresh_token_expires_in': 15811200,
    });
    final grant = await flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1');
    expect((grant.token, grant.refreshToken), ('gho_new_token_2', 'ghr_refresh_2'));
    expect((grant.accessExpiresIn, grant.refreshExpiresIn), (const Duration(hours: 8), const Duration(days: 183)));
    expect(grant.toString(), 'GitHubTokenGrant(redacted)');
    expect(grant.toString(), isNot(contains('gho_')));
    expect(grant.toString(), isNot(contains('ghr_')));
    final request = http.requests.single;
    expect((request.method, request.url.toString()), ('POST', 'https://github.com/login/oauth/access_token'));
    expect(request.headers['accept'], 'application/json');
    expect(request.headers['content-type'], 'application/x-www-form-urlencoded');
    expect(Uri.splitQueryString(utf8.decode(request.body!)), {
      'client_id': 'Ov23liKO5tYIbbbUrH1G',
      'grant_type': 'refresh_token',
      'refresh_token': 'ghr_refresh_1',
    });
    expect(Uri.splitQueryString(utf8.decode(request.body!)).containsKey('client_secret'), isFalse);
  });

  test('a refused or revoked refresh token has its own invalid failure', () async {
    for (final (answer, status) in [
      ({'error': 'bad_refresh_token', 'error_description': 'The refresh token is invalid'}, 400),
      ({'error': 'invalid_grant'}, 400),
      ({'message': 'Bad credentials'}, 401),
    ]) {
      http.route = (method, url, headers, body) => workshopJsonResponse(answer, status: status);
      try {
        await flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1');
        fail('expected refresh failure');
      } on WorkshopException catch (error) {
        expect(error.code, 'workshop_account_auth_invalid');
        expect(error.toString(), isNot(contains('ghr_')));
        expect(error.toString(), isNot(contains('gho_')));
      }
    }
    final before = http.requests.length;
    await expectLater(
      flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'not a refresh token'),
      workshopError('workshop_account_auth_invalid'),
    );
    expect(http.requests, hasLength(before));
  });

  test('refresh network, timeout and server failures stay retryable', () async {
    http.route = (method, url, headers, body) => throw const SocketException('offline');
    await expectLater(flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1'), workshopError('workshop_network'));
    http.route = (method, url, headers, body) => throw TimeoutException('slow');
    await expectLater(flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1'), workshopError('workshop_timeout'));
    http.route = (method, url, headers, body) => workshopJsonResponse({'message': 'server error'}, status: 502);
    await expectLater(
      flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1'),
      workshopError('workshop_account_unavailable'),
    );
    http.route = (method, url, headers, body) =>
        workshopJsonResponse({'error': 'incorrect_client_credentials'}, status: 400);
    await expectLater(
      flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1'),
      workshopError('workshop_account_unconfigured'),
    );
  });

  test('a refresh answer without a rotated token or expiry is refused', () async {
    final bad = <Map<String, Object?>>[
      {'access_token': 'gho_new_token_2', 'expires_in': 28800},
      {'access_token': 'gho_new_token_2', 'refresh_token': 'ghr_refresh_2'},
      {'access_token': 'not a token', 'expires_in': 28800, 'refresh_token': 'ghr_refresh_2'},
      {'access_token': 'gho_new_token_2', 'expires_in': 28800, 'refresh_token': 'bad token'},
    ];
    for (final answer in bad) {
      http.route = (method, url, headers, body) => workshopJsonResponse(answer);
      await expectLater(
        flow.refreshToken('Ov23liKO5tYIbbbUrH1G', 'ghr_refresh_1'),
        workshopError('workshop_account_unavailable'),
        reason: '$answer',
      );
    }
  });
}
