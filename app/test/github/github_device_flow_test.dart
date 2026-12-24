import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/github/github_client.dart';
import 'package:dsh_app/github/github_device_flow.dart';
import 'package:dsh_app/github/github_http.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

Matcher _githubError(String code) => throwsA(isA<GitHubException>().having((error) => error.code, 'code', code));

void main() {
  test('requestCode parses the device code and sends client id and scope', () async {
    final http = FakeGitHubHttp(
      (method, url, headers, body) => githubJsonResponse({
        'device_code': 'device_secret_0123',
        'user_code': 'WDJB-MJHT',
        'verification_uri': 'https://github.com/login/device',
        'expires_in': 900,
        'interval': 5,
      }),
    );
    final flow = GitHubDeviceFlow((_) => http);
    final code = await flow.requestCode('client-id', scope: 'repo');
    expect(
      (code.deviceCode, code.userCode, code.verificationUri.toString()),
      ('device_secret_0123', 'WDJB-MJHT', 'https://github.com/login/device'),
    );
    expect((code.expiresIn, code.interval), (const Duration(seconds: 900), const Duration(seconds: 5)));
    final request = http.requests.single;
    expect((request.method, request.url.toString()), ('POST', 'https://github.com/login/device/code'));
    expect(Uri.splitQueryString(utf8.decode(request.body!)), {'client_id': 'client-id', 'scope': 'repo'});
    expect(code.toString(), isNot(contains('device_secret')));
  });

  test('requestCode rejects an untrusted verification URI', () async {
    final flow = GitHubDeviceFlow(
      (_) => FakeGitHubHttp(
        (method, url, headers, body) => githubJsonResponse({
          'device_code': 'device_secret',
          'user_code': 'WDJB-MJHT',
          'verification_uri': 'https://example.com/login/device',
          'expires_in': 900,
        }),
      ),
    );
    await expectLater(flow.requestCode('client-id'), _githubError('github_account_unavailable'));
  });

  test('pollToken maps OAuth pending, slow_down, expired and denied states', () async {
    final answers = <Object?>[
      {'error': 'authorization_pending'},
      {'error': 'slow_down'},
      {'error': 'expired_token'},
      {'error': 'access_denied'},
    ];
    final flow = GitHubDeviceFlow(
      (_) => FakeGitHubHttp((method, url, headers, body) => githubJsonResponse(answers.removeAt(0))),
    );
    const code = GitHubDeviceCode(
      deviceCode: 'device_secret',
      userCode: 'WDJB-MJHT',
      verificationUri: Uri.parse('https://github.com/login/device'),
      expiresIn: Duration(seconds: 900),
      interval: Duration(seconds: 5),
    );
    expect((await flow.pollToken('client-id', code)).status, GitHubPollStatus.pending);
    expect((await flow.pollToken('client-id', code)).status, GitHubPollStatus.slowDown);
    expect((await flow.pollToken('client-id', code)).status, GitHubPollStatus.expired);
    expect((await flow.pollToken('client-id', code)).status, GitHubPollStatus.denied);
  });

  test('token grants parse rotating refresh fields without exposing them', () async {
    final flow = GitHubDeviceFlow(
      (_) => FakeGitHubHttp(
        (method, url, headers, body) => githubJsonResponse({
          'access_token': 'gho_new',
          'refresh_token': 'ghr_new',
          'expires_in': 28800,
          'refresh_token_expires_in': 15811200,
        }),
      ),
    );
    final grant = await flow.refreshToken('client-id', 'ghr_old');
    expect((grant.token, grant.refreshToken), ('gho_new', 'ghr_new'));
    expect(grant.accessExpiresIn, const Duration(seconds: 28800));
    expect(grant.refreshExpiresIn, const Duration(seconds: 15811200));
    expect(grant.toString(), 'GitHubTokenGrant(redacted)');
  });

  test('refresh and user authentication failures use github_* codes', () async {
    final refresh = GitHubDeviceFlow(
      (_) => FakeGitHubHttp(
        (method, url, headers, body) => githubJsonResponse({'error': 'bad_refresh_token'}, status: 400),
      ),
    );
    await expectLater(refresh.refreshToken('client-id', 'ghr_old'), _githubError('github_account_auth_invalid'));

    final user = GitHubDeviceFlow(
      (_) =>
          FakeGitHubHttp((method, url, headers, body) => githubJsonResponse({'message': 'unauthorized'}, status: 401)),
    );
    await expectLater(user.user('gho_old'), _githubError('github_account_auth_invalid'));
  });

  test('network failures become stable transport errors', () async {
    final flow = GitHubDeviceFlow(
      (_) => FakeGitHubHttp((method, url, headers, body) => throw const SocketException('offline')),
    );
    await expectLater(flow.requestCode('client-id'), _githubError('github_network'));
  });

  test('the real transport only accepts GitHub origins and never crosses them', () async {
    expect(() => IoGitHubHttp(Uri.parse('https://example.com')), _githubError('github_untrusted_origin'));
    expect(() => IoGitHubHttp(Uri.parse('http://github.com')), _githubError('github_untrusted_origin'));
    expect(() => IoGitHubHttp(Uri.parse('https://github.com:444')), _githubError('github_untrusted_origin'));
    final web = IoGitHubHttp(githubWebOrigin);
    addTearDown(web.close);
    await expectLater(web.request('GET', githubApiOrigin.resolve('/user')), _githubError('github_untrusted_origin'));
  });
}
