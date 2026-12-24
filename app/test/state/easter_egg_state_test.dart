import 'dart:convert';

import 'package:dsh_app/state/easter_egg_state.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

Future<ProviderContainer> boot() async {
  final container = ProviderContainer();
  addTearDown(container.dispose);
  container.read(easterEggProvider);
  await container.read(easterEggProvider.notifier).ready;
  return container;
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('ten knocks unlock the pass and only remaining badges', () {
    final c = ProviderContainer();
    addTearDown(c.dispose);
    final result = c.read(easterEggProvider.notifier).unlockFromKnocks(now: DateTime(2026, 12, 1, 10));
    expect(result.newlyUnlocked, isTrue);
    expect(result.newBadges, contains(EasterEggBadgeId.chimneyKnocker));
    expect(c.read(easterEggProvider).unlockedCount, 1);
    expect(c.read(easterEggProvider).callsign, isNotEmpty);
  });

  test('late-night and remote-host badges are still granted', () async {
    SharedPreferences.setMockInitialValues({
      'remote_ssh_hosts': jsonEncode([
        {'id': 'lab'},
      ]),
    });
    final c = await boot();
    final result = c.read(easterEggProvider.notifier).unlockFromKnocks(now: DateTime(2026, 12, 1, 2));
    expect(result.newBadges, containsAll([EasterEggBadgeId.nightWatch, EasterEggBadgeId.horizonVoyager]));
  });

  test('a verified GitHub star records the medal and survives restart', () async {
    final c = await boot();
    expect(
      c
          .read(easterEggProvider.notifier)
          .recordVerifiedStargazer(
            githubId: 42,
            login: 'octocat',
            starredAtMs: 1700000000000,
            now: DateTime.utc(2026, 12, 1),
          ),
      isTrue,
    );
    final saved = c.read(easterEggProvider);
    expect(saved.stargazer?.login, 'octocat');
    expect(saved.hasBadge(EasterEggBadgeId.stargazer), isTrue);
    final raw = (await SharedPreferences.getInstance()).getString(easterEggStorageKey)!;
    final restored = EasterEggState.fromJsonString(raw);
    expect(restored.stargazer?.githubId, 42);
    expect(restored.hasBadge(EasterEggBadgeId.stargazer), isTrue);
  });

  test('legacy companion/workshop/whale fields and badge ids are ignored', () {
    final restored = EasterEggState.fromJsonString(
      jsonEncode({
        'unlockedAtMs': 1700000000000,
        'pendingCompanionEcho': true,
        'pendingStargazerEcho': true,
        'workshopLikeMilestone': 50,
        'workshopDownloadMilestone': 100,
        'pendingWorkshopEcho': {'kind': 'likes', 'milestone': 50, 'total': 50},
        'badges': {
          'chimney_knocker': 1700000000000,
          'cabin_confidant': 1700000000000,
          'workshop_creator': 1700000000000,
        },
        'stargazer': {
          'githubId': 42,
          'login': 'octocat',
          'starredAtMs': 1700000000000,
          'verifiedAtMs': 1700000000000,
          'serialNo': 42,
          'islandDna': {'theme': 'deepsea'},
        },
      }),
    );
    expect(restored.isUnlocked, isTrue);
    expect(restored.badges.keys.toSet(), {EasterEggBadgeId.chimneyKnocker, EasterEggBadgeId.stargazer});
    expect(restored.stargazer?.login, 'octocat');
    expect(restored.toJson().containsKey('pendingCompanionEcho'), isFalse);
    expect(restored.toJson().containsKey('workshopLikeMilestone'), isFalse);
  });

  test('visiting the horizon lights the remaining badge once unlocked', () {
    final c = ProviderContainer();
    addTearDown(c.dispose);
    c.read(easterEggProvider.notifier).unlockFromKnocks(now: DateTime(2026, 12, 1, 10));
    expect(c.read(easterEggProvider.notifier).markHorizonVisited(now: DateTime(2026, 12, 1, 11)), isTrue);
    expect(c.read(easterEggProvider).hasBadge(EasterEggBadgeId.horizonVoyager), isTrue);
  });
}
