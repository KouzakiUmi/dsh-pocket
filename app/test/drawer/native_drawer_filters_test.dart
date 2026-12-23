import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/drawer_view_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_cache.dart';
import 'package:dsh_app/state/session_attention_state.dart';
import 'package:dsh_app/ui/common/capsule_chip.dart';
import 'package:dsh_app/ui/common/read_list_status.dart';
import 'package:dsh_app/ui/shell/drawer/drawer_filter_bar.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/composer_views.dart';
import '../chat/support/harness.dart';
import '../shell/golden_harness.dart' show sampleSessions;
import 'support.dart';

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;

  void change() => state = const HostRef.ssh('other-host');
}

void main() {
  late ComposerViews views;
  late _Host host;
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    views = ComposerViews()..install();
    host = _Host();
  });

  Future<ProviderContainer> show(
    WidgetTester tester, {
    bool offline = false,
    bool empty = false,
    String os = 'android',
  }) async {
    final scope = DrawerScope(
      sessions: empty ? const [] : sampleSessions().take(2).toList(),
      bots: const [],
      scoped: true,
      readOnly: offline,
      status: offline ? ReadListStatus.offline : ReadListStatus.current,
    );
    await tester.pumpWidget(
      testApp(
        const Scaffold(body: Center(child: SizedBox(width: 240, child: DrawerFilterBar()))),
        overrides: [
          operatingSystemProvider.overrideWithValue(os),
          activeHostProvider.overrideWith(() => host),
          drawerScopeProvider.overrideWithValue(scope),
          pendingInteractionsProvider.overrideWith(
            () => FixedPending(const {'s1': PendingKind.approval, 's3': PendingKind.question}),
          ),
          unreadSessionIdsProvider.overrideWithValue(const {'s1', 's2', 's3'}),
        ],
      ),
    );
    await pumpFrames(tester);
    return ProviderScope.containerOf(tester.element(find.byType(DrawerFilterBar)));
  }

  List<String> labels() => [for (final row in views.model('filters')['items'] as List) row['label'] as String];

  testWidgets('only scoped counts cross the channel; picks are versioned and host-local', (tester) async {
    final c = await show(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(CapsuleChoiceChip), findsNothing);
    final original = views.channel('filters');
    final model = views.model('filters');
    expect(model['selected'], DrawerFilter.all.index);
    expect(labels(), [
      DrawerFilter.all.label,
      DrawerFilter.running.label,
      '${DrawerFilter.pending.label} 1',
      '${DrawerFilter.unread.label} 2',
    ]);
    for (final row in model['items'] as List) {
      expect((row as Map).keys, unorderedEquals(['label', 'hint']));
    }
    await views.pick('filters', index: -1, event: 7);
    await views.pick('filters', index: 4, event: 7);
    await views.pick('filters', index: 2, event: 7, method: 'remove');
    expect(c.read(drawerFilterProvider), DrawerFilter.all);
    await views.pick('filters', index: 2, event: 7);
    await pumpFrames(tester);
    expect(c.read(drawerFilterProvider), DrawerFilter.pending);
    expect(views.model('filters')['selected'], 2);
    await views.pick('filters', index: 1, event: 7);
    await views.pick('filters', index: 1, event: 8, revision: model['revision'] as int);
    expect(c.read(drawerFilterProvider), DrawerFilter.pending);

    host.change();
    await views.pick('filters', target: original, index: 3, event: 9);
    await pumpFrames(tester);
    expect(c.read(drawerFilterProvider), DrawerFilter.all);
    expect(views.channel('filters'), isNot(same(original)));
    await views.pick('filters', target: original, index: 2, event: 10);
    expect(c.read(drawerFilterProvider), DrawerFilter.all);
    await views.pick('filters', index: 1, event: 1);
    expect(c.read(drawerFilterProvider), DrawerFilter.running);
  });

  testWidgets('offline heading follows the selected chip and live counts stay hidden', (tester) async {
    await show(tester, offline: true);
    await views.pick('filters', index: 3);
    await pumpFrames(tester);
    expect(labels(), [
      DrawerFilter.all.label,
      DrawerFilter.running.label,
      DrawerFilter.pending.label,
      readListHeading(DrawerFilter.unread.label, ReadListStatus.offline),
    ]);
  });

  testWidgets('failed render offers inline retry, never a second filter implementation', (tester) async {
    views.fail = true;
    final c = await show(tester);
    expect(find.byType(CapsuleChoiceChip), findsNothing);
    views.fail = false;
    await tester.tap(find.byKey(const ValueKey('native-drawer-filters-retry')));
    await pumpFrames(tester);
    await views.pick('filters', index: 3);
    expect(c.read(drawerFilterProvider), DrawerFilter.unread);
  });

  testWidgets('empty unfiltered scope mounts no strip', (tester) async {
    await show(tester, empty: true);
    expect(find.byType(AndroidView), findsNothing);
    expect(views.models, isEmpty);
  });

  testWidgets('other mobile platforms retain Flutter capsules', (tester) async {
    await show(tester, os: 'ios');
    expect(find.byType(CapsuleChoiceChip), findsNWidgets(4));
    expect(views.models, isEmpty);
  });
}
