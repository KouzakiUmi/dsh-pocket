import 'package:dsh_app/ui/remote/channels/channel_draft.dart';
import 'package:dsh_app/ui/remote/channels/channel_form_advanced.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

Widget _host(ChannelDraft draft) => testApp(
  Scaffold(
    body: SingleChildScrollView(
      child: ListenableBuilder(
        listenable: draft,
        builder: (_, _) => ChannelAdvancedSection(draft: draft, enabled: true, others: const [], initiallyOpen: true),
      ),
    ),
  ),
);

void main() {
  setUpAll(loadTestFonts);

  test('draft loads valid piReasoningModels, tracks signature changes and clears on preset fill', () {
    const channel = ModelChannel(
      id: 'pi-ch',
      name: 'Pi Channel',
      endpoints: {'openai': 'https://example.com/v1'},
      models: ['m1', 'm2', 'm3'],
      piReasoningModels: ['m2', 'stale-removed', 'm2'],
    );
    final draft = ChannelDraft(channel);
    addTearDown(draft.dispose);

    expect(draft.piReasoningModelList, ['m2']);
    final initialSig = draft.signature();

    draft.edit(() => draft.piReasoningModels.add('m1'));
    expect(draft.piReasoningModelList, ['m1', 'm2']);
    expect(draft.signature(), isNot(initialSig));

    draft.edit(() => draft.piReasoningModels.remove('m2'));
    expect(draft.piReasoningModelList, ['m1']);

    draft.edit(draft.piReasoningModels.clear);
    expect(draft.piReasoningModelList, isEmpty);
    expect(draft.signature(), isNot(initialSig));

    draft.edit(() => draft.piReasoningModels.add('m1'));
    draft.fill(null);
    expect(draft.piReasoningModelList, isEmpty);
  });

  testWidgets('advanced section loads existing Pi reasoning ticks, toggles and clears', (tester) async {
    const channel = ModelChannel(
      id: 'pi-small',
      name: 'Pi Small',
      endpoints: {'openai': 'https://example.com/v1'},
      models: ['alpha', 'beta', 'gamma'],
      piReasoningModels: ['beta'],
    );
    final draft = ChannelDraft(channel);
    addTearDown(draft.dispose);

    await tester.pumpWidget(_host(draft));
    await pumpFrames(tester);

    await tester.ensureVisible(find.byKey(const ValueKey('channel-pi-reasoning')));
    await tester.pump();
    expect(find.byKey(const ValueKey('channel-pi-reasoning')), findsOneWidget);
    expect(find.byKey(const ValueKey('channel-pi-reasoning-search')), findsNothing);

    bool valueOf(String id) => tester.widget<CheckboxListTile>(find.byKey(ValueKey('channel-pi-reasoning-$id'))).value!;

    expect(valueOf('alpha'), isFalse);
    expect(valueOf('beta'), isTrue);
    expect(valueOf('gamma'), isFalse);

    await tester.tap(find.byKey(const ValueKey('channel-pi-reasoning-alpha')));
    await pumpFrames(tester, 2);
    expect(valueOf('alpha'), isTrue);
    expect(draft.piReasoningModelList, ['alpha', 'beta']);

    await tester.tap(find.byKey(const ValueKey('channel-pi-reasoning-beta')));
    await tester.tap(find.byKey(const ValueKey('channel-pi-reasoning-alpha')));
    await pumpFrames(tester, 2);
    expect(valueOf('alpha'), isFalse);
    expect(valueOf('beta'), isFalse);
    expect(draft.piReasoningModelList, isEmpty);
  });

  testWidgets('one checked Pi model is visible without scrolling inside the field', (tester) async {
    usePhoneView(tester);
    tester.view.padding = const FakeViewPadding(top: 112, bottom: 60);
    final draft = ChannelDraft(
      const ModelChannel(
        id: 'one',
        name: 'One',
        endpoints: {'openai': 'https://example.com/v1'},
        models: ['gpt-6.1-sol'],
        piReasoningModels: ['gpt-6.1-sol'],
      ),
    );
    addTearDown(draft.dispose);
    await tester.pumpWidget(_host(draft));
    await pumpFrames(tester);
    final field = find.byKey(const ValueKey('channel-pi-reasoning'));
    await tester.ensureVisible(field);
    await tester.pump();
    final target = find.byKey(const ValueKey('channel-pi-reasoning-gpt-6.1-sol'));
    expect(find.descendant(of: field, matching: find.byType(ListView)), findsNothing);
    expect(target.hitTestable(), findsOneWidget);
    await tester.tap(target);
    await tester.pump();
    expect(draft.piReasoningModelList, isEmpty);
  });

  testWidgets('advanced section lazily builds 1000 models and filters by model ID', (tester) async {
    final models = [for (var i = 0; i < 1000; i++) 'm-$i'];
    final channel = ModelChannel(
      id: 'pi-large',
      name: 'Pi Large',
      endpoints: const {'openai': 'https://example.com/v1'},
      models: models,
      piReasoningModels: const ['m-999'],
    );
    final draft = ChannelDraft(channel);
    addTearDown(draft.dispose);

    await tester.pumpWidget(_host(draft));
    await pumpFrames(tester);

    expect(find.byKey(const ValueKey('channel-pi-reasoning-search')), findsOneWidget);
    expect(find.byType(CheckboxListTile).evaluate().length, lessThan(20));

    await tester.enterText(find.byKey(const ValueKey('channel-pi-reasoning-search')), 'm-999');
    await pumpFrames(tester, 2);

    final target = find.byKey(const ValueKey('channel-pi-reasoning-m-999'));
    expect(target, findsOneWidget);
    expect(tester.widget<CheckboxListTile>(target).value, isTrue);

    await tester.ensureVisible(target);
    await tester.pump();
    await tester.tap(target);
    await pumpFrames(tester, 2);
    expect(tester.widget<CheckboxListTile>(target).value, isFalse);
    expect(draft.piReasoningModelList, isEmpty);
  });
}
