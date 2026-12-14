import 'package:dsh_app/state/market_stats.dart';
import 'package:dsh_app/usage/usage_net.dart';
import 'package:dsh_app/usage/usage_stats.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support.dart';

void main() {
  test('personal Android build ignores saved opt-in, endpoint overrides and market installs', () async {
    SharedPreferences.setMockInitialValues({
      UsageStatsController.enabledKey: true,
      UsageStatsController.iidKey: 'legacy',
      UsageStatsController.daysKey: '{}',
    });
    final http = FakeUsageHttp();
    var identities = 0;
    final container = ProviderContainer(
      overrides: [
        usageHttpProvider.overrideWithValue(http),
        marketVoterIdentityProvider.overrideWith((ref) async {
          identities++;
          throw StateError('unexpected identity access');
        }),
      ],
    );
    addTearDown(container.dispose);
    final stats = container.read(usageStatsProvider.notifier);
    await stats.setEnabled(true);
    expect(UsageBuild.active, isFalse);
    expect(container.read(usageStatsProvider).enabled, isFalse);
    expect(stats.observesDaily, isFalse);
    expect(stats.beginOperation(UsageOperation.phoneTask), isNull);
    stats.count(UsageCount.turns);
    await stats.foreground();
    await stats.send();
    await container.read(marketEngagementProvider.notifier).reportInstall('plugin:example');
    expect(http.requests, isEmpty);
    expect(identities, 0);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString(UsageStatsController.iidKey), 'legacy');
    expect(prefs.containsKey(UsageStatsController.v4LedgerKey), isFalse);
  }, skip: !const bool.fromEnvironment('DSH_ROOT_RELEASE'));
}
