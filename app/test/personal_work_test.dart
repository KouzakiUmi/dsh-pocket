import 'package:dsh_app/notify/live_activity.dart';
import 'package:dsh_app/pets/pet_mood.dart';
import 'package:dsh_app/pets/pet_signals.dart' show workStepOf;
import 'package:dsh_app/pets/pet_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/run_activity.dart';
import 'package:dsh_app/state/slim_mode_state.dart';
import 'package:dsh_app/state/app_mode_state.dart';
import 'package:dsh_app/state/subscriptions_state.dart';
import 'package:dsh_app/ui/chat/widgets/disclosure_column.dart';
import 'package:dsh_app/ui/chat/render/code_pill.dart';
import 'package:dsh_app/ui/workshop/workshop_screen.dart' show workshopAvailableProvider;
import 'package:shared_preferences/shared_preferences.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('expanded row pins, responds at the painted position and exits with its body', (tester) async {
    final scroller = ScrollController();
    addTearDown(scroller.dispose);
    var taps = 0;
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            controller: scroller,
            child: Column(
              children: [
                const SizedBox(height: 120),
                DisclosureColumn(
                  expanded: true,
                  children: [
                    GestureDetector(
                      onTap: () => taps++,
                      behavior: HitTestBehavior.opaque,
                      child: const SizedBox(height: 44, child: Text('header')),
                    ),
                    const SizedBox(height: 1000),
                  ],
                ),
                const SizedBox(height: 800),
              ],
            ),
          ),
        ),
      ),
    );
    scroller.jumpTo(500);
    await tester.pump();
    expect(tester.getTopLeft(find.text('header')).dy, 0);
    await tester.tapAt(const Offset(100, 20));
    expect(taps, 1);
    scroller.jumpTo(1200);
    await tester.pump();
    expect(tester.getBottomLeft(find.text('header')).dy, lessThan(0));
  });

  testWidgets('shell tokens use syntax colors and preserve exact text', (tester) async {
    const sample = r'git diff --stat "$HOME" && cat src/main.dart';
    await tester.pumpWidget(const MaterialApp(home: SizedBox()));
    final span = pillSpan(tester.element(find.byType(SizedBox).last), sample);
    expect(span.toPlainText(), sample);
    expect(
      span.children!.whereType<TextSpan>().map((s) => s.style?.color).nonNulls.toSet().length,
      greaterThanOrEqualTo(3),
    );
    expect(scriptLanguage('#!/usr/bin/env python3\nprint(42)'), 'python');
    expect(scriptLanguage('some prose'), isNull);
  });

  test('work stages use only the matching conversation and real checklist counts', () {
    const local = HostRef.local;
    const task = RunActivity(
      kind: ActivityKind.tool,
      title: 'private',
      detail: 'secret command',
      toolName: 'bash',
      todoDone: 2,
      todoTotal: 3,
    );
    final step = workStepOf(task);
    expect(step, (phase: 'shell', done: 2, total: 3));
    LiveActivity show(HostRef host) => liveActivityOf(
      pet: const PetState(
        state: PetStateName.working,
        target: PetTarget(local, 'one'),
        foreground: false,
        packId: 'deepy',
      ),
      runs: const [PetRun(local, 'one')],
      pending: const [],
      focus: PetFocus(host: host, sessionId: 'one', step: step, activity: PetActivity.working),
    )!;
    expect(show(local).toMap()['done'], 2);
    expect(show(local).text, contains('2/3'));
    expect(show(local).toMap().toString(), isNot(contains('secret')));
    expect(show(const HostRef.ssh('other')).step, isNull);
  });

  test('work only from first frame, no subscription connection', () {
    final c = ProviderContainer();
    addTearDown(c.dispose);
    expect(c.read(appModeProvider).startup, AppMode.work);
    expect(c.read(slimModeProvider).modes, [AppMode.work]);
    expect(SlimModeState.choices, contains(SlimFeature.tavern));
    expect(c.read(workshopAvailableProvider), isFalse);
    expect(c.read(petsShownProvider), isFalse);
    expect(c.read(subscriptionBackendProvider), isNull);
  }, skip: !const bool.fromEnvironment('DSH_ROOT_RELEASE'));

  group('Pocket optional surfaces', () {
    Future<ProviderContainer> boot() async {
      final c = ProviderContainer();
      addTearDown(c.dispose);
      await c.read(slimModeProvider.notifier).ready;
      return c;
    }

    test('old wizard defaults and old startup choices do not opt in', () async {
      for (final old in [<String>[], ['community']]) {
        SharedPreferences.setMockInitialValues({SlimModeController.key: old, AppModeController.key: 'tavern'});
        final c = await boot();
        final slim = c.read(slimModeProvider);
        expect(slim.modes, [AppMode.work]);
        expect(c.read(workshopAvailableProvider), isFalse);
        expect(c.read(petsShownProvider), isFalse);
        expect(slim.shows(SlimFeature.community), old.isEmpty);
      }
    });

    test('independent opt-ins survive launch; disabling keeps pack and session data', () async {
      SharedPreferences.setMockInitialValues({'pet.pack': 'user-finch', 'app_mode.startup': 'work'});
      final c = await boot();
      final controller = c.read(slimModeProvider.notifier);
      await controller.show(SlimFeature.workshop, true);
      expect(c.read(workshopAvailableProvider), isTrue);
      expect(c.read(petsShownProvider), isFalse);
      expect(c.read(slimModeProvider).modes, [AppMode.work]);
      await controller.show(SlimFeature.companion, true);
      await controller.show(SlimFeature.tavern, true);
      await controller.show(SlimFeature.pets, true);
      final second = await boot();
      expect(second.read(slimModeProvider).modes, AppMode.values);
      expect(second.read(petsShownProvider), isTrue);
      expect(second.read(workshopAvailableProvider), isTrue);
      final prefs = await SharedPreferences.getInstance();
      expect(prefs.getBool('pocket.show.companion'), isTrue);
      await second.read(slimModeProvider.notifier).set(SlimModeState.defaults);
      final third = await boot();
      expect(third.read(slimModeProvider).hidden, SlimModeState.defaults);
      expect(prefs.getBool('pocket.show.companion'), isFalse);
      expect(prefs.getString('pet.pack'), 'user-finch');
      expect(prefs.getString(AppModeController.key), 'work');
    });
  }, skip: !const bool.fromEnvironment('DSH_ROOT_RELEASE'));
}
