import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'workshop_account_state.dart';

/// Reuse GitHub's device flow, never a Workshop or pull request credential.
const pocketGitClientId = String.fromEnvironment(
  'POCKET_GITHUB_CLIENT_ID',
  defaultValue: 'Ov23liKO5tYIbbbUrH1G',
);
const pocketGitAccountKey = 'github.pocket.tools.account.v2';
const pocketGitLegacyAccountKey = 'github.pocket.tools.account.v1';
final pocketGitAccountProvider = NotifierProvider<WorkshopAccountController, WorkshopAccountState>(
  () => WorkshopAccountController(
    storageKey: pocketGitAccountKey,
    scope: 'repo read:org workflow',
    clientId: pocketGitClientId,
    legacyStorageKeys: const [pocketGitLegacyAccountKey],
  ),
);

const _channel = MethodChannel('dsh/pocket_github');

/// Mirror only this device's tools account. A restored signed-out state explicitly
/// clears the native account, but a pending restore must not clear a valid login.
/// Only the delivery result crosses into the UI. Never surface platform errors
/// because their details could contain method arguments.
final pocketGitBridgeProvider = FutureProvider<bool?>((ref) async {
  final (restoring, credential) = ref.watch(
    pocketGitAccountProvider.select((s) => (s.phase == WorkshopAccountPhase.restoring, s.credential)),
  );
  if (restoring) return null;
  try {
    return await _channel.invokeMethod<bool>('setAccount', credential?.token) == true;
  } on Object {
    return false;
  }
});
