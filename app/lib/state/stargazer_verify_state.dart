// Verifies a person's GitHub Star on the project repository. Whale Island and
// companion social claims are removed; their old local data is left untouched.

import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../github/github_client.dart';
import '../update/update_config.dart' show projectRepo;
import 'easter_egg_state.dart';
import 'github_account_state.dart';
import 'star_prompt.dart';

/// Kept at the original key so an existing star-verification login still
/// restores. This legacy-named credential is never deleted merely because the
/// Creative Workshop was removed.
const githubStargazerAccountKey = 'workshop.github.account.v1';
final githubStargazerAccountProvider = NotifierProvider<GitHubAccountController, GitHubAccountState>(
  () => GitHubAccountController(storageKey: githubStargazerAccountKey, scope: ''),
);

enum StargazerVerifyPhase { idle, checking, notStarred, authRequired, unconfigured, networkError, verified }

class StargazerVerifyState {
  const StargazerVerifyState({this.phase = StargazerVerifyPhase.idle, this.checkedLogin, this.newlyForged = false});

  final StargazerVerifyPhase phase;
  final String? checkedLogin;
  final bool newlyForged;
}

typedef StargazerRepoCheck = Future<({bool starred, int? starredAtMs})> Function(Ref ref, String token);

final stargazerRepoCheckProvider = Provider<StargazerRepoCheck>((_) {
  return (ref, token) => ref.read(githubDeviceFlowProvider).checkRepoStarred(token, projectRepo);
});

final stargazerVerifyProvider = NotifierProvider.autoDispose<StargazerVerifyController, StargazerVerifyState>(
  StargazerVerifyController.new,
);

class StargazerVerifyController extends Notifier<StargazerVerifyState> {
  @override
  StargazerVerifyState build() {
    final existing = ref.read(easterEggProvider).stargazer;
    if (existing != null) {
      return StargazerVerifyState(phase: StargazerVerifyPhase.verified, checkedLogin: existing.login);
    }
    return const StargazerVerifyState();
  }

  /// Verifies the signed-in GitHub account's star status and records the local
  /// Stargazer medal. Returns true only when GitHub confirms the star.
  Future<bool> verifySignedInAccount() async {
    final account = ref.read(githubStargazerAccountProvider);
    final credential = account.credential;
    final id = account.id;
    final login = account.login;
    if (account.phase != GitHubAccountPhase.signedIn || credential == null || id == null || login == null) {
      state = const StargazerVerifyState(phase: StargazerVerifyPhase.authRequired);
      return false;
    }

    state = StargazerVerifyState(phase: StargazerVerifyPhase.checking, checkedLogin: login);
    try {
      final fresh = await ref.read(githubStargazerAccountProvider.notifier).ensureFresh();
      if (!ref.mounted) return false;
      if (fresh == null || ref.read(githubStargazerAccountProvider).phase != GitHubAccountPhase.signedIn) {
        state = const StargazerVerifyState(phase: StargazerVerifyPhase.authRequired);
        return false;
      }
      final check = ref.read(stargazerRepoCheckProvider);
      final res = await check(ref, fresh.token);
      if (!ref.mounted) return false;
      if (!res.starred) {
        state = StargazerVerifyState(phase: StargazerVerifyPhase.notStarred, checkedLogin: login);
        return false;
      }

      final egg = ref.read(easterEggProvider.notifier);
      await egg.ready;
      final newlyForged = egg.recordVerifiedStargazer(githubId: id, login: login, starredAtMs: res.starredAtMs);
      unawaited(ref.read(starPromptProvider.notifier).finish());
      if (!ref.mounted) return true;
      state = StargazerVerifyState(phase: StargazerVerifyPhase.verified, checkedLogin: login, newlyForged: newlyForged);
      return true;
    } on GitHubException catch (e) {
      if (!ref.mounted) return false;
      if (e.code == 'github_account_auth_invalid') {
        final recovered = await ref.read(githubStargazerAccountProvider.notifier).recoverRefusedAccount();
        if (ref.mounted) {
          state = StargazerVerifyState(
            phase: recovered ? StargazerVerifyPhase.networkError : StargazerVerifyPhase.authRequired,
            checkedLogin: login,
          );
        }
        return false;
      }
      state = StargazerVerifyState(
        phase: e.code == 'github_account_unconfigured'
            ? StargazerVerifyPhase.unconfigured
            : StargazerVerifyPhase.networkError,
        checkedLogin: login,
      );
      return false;
    } on Object {
      if (ref.mounted) state = StargazerVerifyState(phase: StargazerVerifyPhase.networkError, checkedLogin: login);
      return false;
    }
  }
}
