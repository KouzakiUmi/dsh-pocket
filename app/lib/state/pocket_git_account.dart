import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'github_account_state.dart';

/// The local tools binding has its own key and is independent of PR/star accounts.
const pocketGitClientId = githubClientId;
const pocketGitAccountKey = 'github.pocket.tools.account.v2';
const pocketGitLegacyAccountKey = 'github.pocket.tools.account.v1';
final pocketGitAccountProvider = NotifierProvider<GitHubAccountController, GitHubAccountState>(
  () => GitHubAccountController(
    storageKey: pocketGitAccountKey,
    scope: 'repo read:org workflow',
    clientId: pocketGitClientId,
    legacyStorageKeys: const [pocketGitLegacyAccountKey],
  ),
);

const _channel = MethodChannel('dsh/pocket_github');

/// Serializes native pushes so an older in-flight token can never overwrite a
/// newer one, and shares concurrent pushes of the same token.
class _PocketGitBridge {
  Future<bool?>? _pending;
  String? _pendingToken;
  String? _lastToken;
  bool? _lastResult;

  Future<bool?> sync(String? token) {
    final pending = _pending;
    if (pending != null && _pendingToken == token) return pending;
    if (pending == null && _lastResult == true && _lastToken == token) {
      return Future<bool?>.value(true);
    }
    final Future<bool?> run;
    if (pending == null) {
      run = _invoke(token);
    } else {
      run = pending.then((_) => _invoke(token), onError: (Object _) => _invoke(token));
    }
    late final Future<bool?> tracked;
    tracked = run.whenComplete(() {
      if (identical(_pending, tracked)) {
        _pending = null;
        _pendingToken = null;
      }
    });
    _pending = tracked;
    _pendingToken = token;
    return tracked;
  }

  Future<bool?> _invoke(String? token) async {
    if (_lastResult == true && _lastToken == token) return true;
    try {
      final result = await _channel.invokeMethod<bool>('setAccount', token) == true;
      _lastToken = token;
      _lastResult = result;
      return result;
    } on Object {
      _lastToken = token;
      _lastResult = false;
      return false;
    }
  }
}

final _pocketGitBridgeProvider = Provider<_PocketGitBridge>((ref) => _PocketGitBridge());

/// Mirror only this device's tools account. A restored signed-out state explicitly
/// clears the native account, but a pending restore must not clear a valid login.
/// Only the delivery result crosses into the UI. Never surface platform errors
/// because their details could contain method arguments.
final pocketGitBridgeProvider = FutureProvider<bool?>((ref) async {
  final (restoring, _) = ref.watch(
    pocketGitAccountProvider.select((s) => (s.phase == GitHubAccountPhase.restoring, s.credential)),
  );
  if (restoring) return null;
  final account = ref.read(pocketGitAccountProvider);
  String? token;
  if (account.phase == GitHubAccountPhase.signedIn) {
    final GitHubAccountCredential? fresh;
    try {
      fresh = await ref.read(pocketGitAccountProvider.notifier).ensureFresh(validate: true);
    } on Object {
      // A transient refresh failure must not clear a token native already has;
      // keep the existing failed UI state and let retry try again.
      return false;
    }
    if (!ref.mounted) return null;
    if (fresh == null) return false;
    final latest = ref.read(pocketGitAccountProvider);
    final latestCredential = latest.credential;
    if (latest.phase != GitHubAccountPhase.signedIn ||
        latestCredential == null ||
        !identical(latestCredential.session, fresh.session)) {
      return false;
    }
    token = latestCredential.token;
  }
  // A signed-out or unreadable account, or an invalid refresh, explicitly
  // clears the native binding. Other phases have no credential to mirror.
  try {
    return await ref.read(_pocketGitBridgeProvider).sync(token);
  } on Object {
    return false;
  }
});
