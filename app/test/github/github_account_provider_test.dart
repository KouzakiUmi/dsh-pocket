import 'dart:convert';

import 'package:dsh_app/github/github_client.dart';
import 'package:dsh_app/remote/secret_store.dart' show MemorySecretStore;
import 'package:dsh_app/state/github_account_state.dart';
import 'package:dsh_app/state/pocket_git_account.dart';
import 'package:dsh_app/state/pull_request/pull_request_state.dart'
    show pullRequestAccountKey, pullRequestAccountProvider;
import 'package:dsh_app/state/stargazer_verify_state.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

void main() {
  test('PR, star and local-tools providers keep independent keys and scopes', () async {
    final store = MemorySecretStore({
      pullRequestAccountKey: jsonEncode({'token': 'gho_pr', 'id': 1, 'login': 'pr-user'}),
      githubStargazerAccountKey: jsonEncode({'token': 'gho_star', 'id': 2, 'login': 'star-user'}),
      pocketGitAccountKey: jsonEncode({'token': 'gho_local', 'id': 3, 'login': 'local-user'}),
    });
    final container = ProviderContainer(overrides: [githubAccountStoreProvider.overrideWithValue(store)]);
    addTearDown(container.dispose);

    final pulls = container.read(pullRequestAccountProvider.notifier);
    final star = container.read(githubStargazerAccountProvider.notifier);
    final local = container.read(pocketGitAccountProvider.notifier);
    expect((pulls.storageKey, pulls.scope, pulls.clientId), (pullRequestAccountKey, 'repo', githubClientId));
    expect((star.storageKey, star.scope, star.clientId), (githubStargazerAccountKey, '', githubClientId));
    expect(
      (local.storageKey, local.scope, local.clientId),
      (pocketGitAccountKey, 'repo read:org workflow', githubClientId),
    );
    expect(star.legacyStorageKeys, isEmpty);

    await Future.wait([pulls.ready, star.ready, local.ready]);
    expect(container.read(pullRequestAccountProvider).login, 'pr-user');
    expect(container.read(githubStargazerAccountProvider).login, 'star-user');
    expect(container.read(pocketGitAccountProvider).login, 'local-user');
    expect(store.values, hasLength(3));
  });

  test('PR device login uses the default OAuth App without a Workshop client', () async {
    final store = MemorySecretStore();
    final http = FakeGitHubHttp((method, url, headers, body) {
      if (url.path == '/login/device/code') {
        return githubJsonResponse({
          'device_code': 'device_secret',
          'user_code': 'WDJB-MJHT',
          'verification_uri': 'https://github.com/login/device',
          'expires_in': 900,
          'interval': 1,
        });
      }
      if (url.path == '/login/oauth/access_token') {
        return githubJsonResponse({'access_token': 'gho_pr_new'});
      }
      if (url.path == '/user') return githubJsonResponse({'id': 7, 'login': 'octo-cat'});
      throw StateError('unexpected GitHub path ${url.path}');
    });
    final container = ProviderContainer(
      overrides: [
        githubAccountStoreProvider.overrideWithValue(store),
        githubHttpFactoryProvider.overrideWithValue((_) => http),
        githubAccountWaitProvider.overrideWithValue((_) => Future<void>.value()),
      ],
    );
    addTearDown(container.dispose);
    final controller = container.read(pullRequestAccountProvider.notifier);
    await controller.ready;
    await controller.startSignIn();

    expect(container.read(pullRequestAccountProvider).phase, GitHubAccountPhase.signedIn);
    expect(container.read(pullRequestAccountProvider).login, 'octo-cat');
    expect(jsonDecode(store.values[pullRequestAccountKey]!), {'token': 'gho_pr_new', 'id': 7, 'login': 'octo-cat'});
    final code = http.requests.firstWhere((request) => request.url.path == '/login/device/code');
    expect(Uri.splitQueryString(utf8.decode(code.body!)), {'client_id': githubClientId, 'scope': 'repo'});
  });

  test('an unconfigured OAuth App maps to the generic unconfigured state', () async {
    final provider = NotifierProvider<GitHubAccountController, GitHubAccountState>(
      () => GitHubAccountController(storageKey: 'test.unconfigured', clientId: null),
    );
    final container = ProviderContainer(
      overrides: [
        githubAccountStoreProvider.overrideWithValue(MemorySecretStore()),
        githubHttpFactoryProvider.overrideWithValue(
          (_) => FakeGitHubHttp((method, url, headers, body) => throw StateError('must not call GitHub')),
        ),
      ],
    );
    addTearDown(container.dispose);
    await container.read(provider.notifier).ready;
    await container.read(provider.notifier).startSignIn();
    expect(container.read(provider).phase, GitHubAccountPhase.signedOut);
    expect(container.read(provider).error, GitHubAccountError.unconfigured);
  });

  test('stable GitHub errors do not contain response text', () {
    const error = GitHubException('github_network');
    expect(error.toString(), 'GitHubException(github_network)');
    expect(githubTransportError(const FormatException('secret response body')).code, 'github_bad_response');
  });
}
