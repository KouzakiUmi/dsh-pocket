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

import '../chat/support/harness.dart';
import '../shell/golden_harness.dart' show sampleSessions;
import 'support.dart';

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;

  void change() => state = const HostRef.ssh('other-host');
}

void main() {
  late _Host host;
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    host = _Host();
  });

  Future<ProviderContainer> show(
    WidgetTester tester, {
    bool offline = false,
    bool empty = false,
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
          operatingSystemProvider.overrideWithValue('ios'),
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

  List<String> labels(WidgetTester tester) => [
    for (final chip in tester.widgetList<CapsuleChoiceChip>(find.byType(CapsuleChoiceChip))) chip.label,
  ];

  testWidgets('filters count only scoped conversations and reset on a host switch', (tester) async {
    final container = await show(tester);
    expect(labels(tester), [
      DrawerFilter.all.label,
      DrawerFilter.running.label,
      '${DrawerFilter.pending.label} 1',
      '${DrawerFilter.unread.label} 2',
    ]);
    final pending = find.byType(CapsuleChoiceChip).at(DrawerFilter.pending.index);
    await tester.ensureVisible(pending);
    await tester.tap(pending);
    await pumpFrames(tester);
    expect(container.read(drawerFilterProvider), DrawerFilter.pending);
    host.change();
    await pumpFrames(tester);
    expect(container.read(drawerFilterProvider), DrawerFilter.all);
  });

  testWidgets('offline heading follows the selected chip and live counts stay hidden', (tester) async {
    final container = await show(tester, offline: true);
    container.read(drawerFilterProvider.notifier).set(DrawerFilter.unread);
    await pumpFrames(tester);
    expect(labels(tester), [
      DrawerFilter.all.label,
      DrawerFilter.running.label,
      DrawerFilter.pending.label,
      readListHeading(DrawerFilter.unread.label, ReadListStatus.offline),
    ]);
  });

  testWidgets('empty unfiltered scope has no chips', (tester) async {
    await show(tester, empty: true);
    expect(find.byType(CapsuleChoiceChip), findsNothing);
  });
}
