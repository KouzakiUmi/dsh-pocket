import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/chat/widgets/native_subagent_grant.dart';
import 'package:dsh_app/ui/theme/native_card_theme.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/composer_views.dart';
import 'support/harness.dart';

void main() {
  late ComposerViews views;
  late List<bool> changes;
  setUp(() {
    views = ComposerViews()..install();
    changes = [];
  });

  Future<void> show(WidgetTester tester, {Object owner = 'private-child', bool allowed = false}) async {
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SizedBox(
            width: 180,
            height: 34,
            child: NativeSubagentGrant(owner: owner, allowed: allowed, onChanged: changes.add),
          ),
        ),
      ),
    );
    await pumpFrames(tester);
  }

  int revision() => views.model('grant')['revision'] as int;

  testWidgets('grant sends just one localized item and the controlled state in the supplied bounds', (tester) async {
    await show(tester);
    final context = tester.element(find.byType(NativeSubagentGrant));
    final colors = Theme.of(context).colorScheme;
    expect(views.channel('grant').name, startsWith('dsh/native/composer_strip/'));
    expect(tester.getSize(find.byType(AndroidView)), const Size(180, 34));
    expect(views.model('grant'), {
      'mode': 'grant',
      'revision': greaterThan(0),
      'checked': false,
      'fg': colors.onSurface.toARGB32(),
      'muted': DshColors.of(context).textTertiary.toARGB32(),
      'surface': colors.surface.toARGB32(),
      'fill': Colors.transparent.toARGB32(),
      'size': MediaQuery.textScalerOf(context).scale(14),
      ...nativeSettingsFont(context),
      'items': [
        {'label': context.l10n.chatAllowSubagentMessages, 'icon': isA<int>()},
      ],
    });
    final before = revision();
    await show(tester);
    expect(revision(), before);
    expect(changes, isEmpty);
  });

  testWidgets('malformed actions cannot consume a pick or supply the next grant value', (tester) async {
    await show(tester);
    final channel = views.channel('grant');
    Future<void> pick(Map<String, Object> data) => tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('pick', data)),
      (_) {},
    );

    await views.pick('grant', method: 'remove', index: 0, event: 9);
    await views.pick('grant', event: 9);
    await views.pick('grant', index: 1, event: 9);
    await views.pick('grant', index: 0, event: 0);
    await pick({'revision': revision(), 'index': 0.0, 'event': 9});
    await pick({'revision': revision(), 'index': 0, 'event': '9'});
    await pick({'index': 0, 'event': 9});
    expect(changes, isEmpty);

    await pick({'revision': revision(), 'index': 0, 'event': 1});
    expect(changes, [true]);
    await show(tester, allowed: true);
    await pick({'revision': revision(), 'index': 0, 'event': 2, 'checked': true});
    expect(changes, [true, false]);
  });

  testWidgets('a second tap before rebuild and replayed events cannot toggle twice', (tester) async {
    await show(tester);
    final before = revision();
    await views.pick('grant', index: 0, event: 5);
    await views.pick('grant', index: 0, event: 6);
    expect(changes, [true]);

    // No parent update yet. Re-render the actual value and accept fresh input.
    await tester.pump();
    expect(views.model('grant')['checked'], isFalse);
    expect(revision(), greaterThan(before));
    await views.pick('grant', index: 0, event: 7, revision: before);
    await views.pick('grant', index: 0, event: 5);
    await views.pick('grant', index: 0, event: 4);
    expect(changes, [true]);
    await views.pick('grant', index: 0, event: 8);
    expect(changes, [true, true]);
  });

  testWidgets('owner and permission changes invalidate old taps even after a round trip', (tester) async {
    await show(tester);
    final first = revision();
    final firstChanges = changes;
    changes = [];
    await show(tester, owner: 'other-child');
    final other = revision();
    expect(other, greaterThan(first));
    expect(views.model('grant').toString(), isNot(contains('other-child')));
    await views.pick('grant', index: 0, revision: first);
    await show(tester, owner: 'other-child', allowed: true);
    final enabled = revision();
    expect(enabled, greaterThan(other));
    expect(views.model('grant')['checked'], isTrue);
    await views.pick('grant', index: 0, revision: other);
    await show(tester);
    for (final stale in [first, other, enabled]) {
      await views.pick('grant', index: 0, revision: stale);
    }
    expect(changes, isEmpty);
    await views.pick('grant', index: 0);
    expect(changes, [true]);
    expect(firstChanges, isEmpty);
  });

  testWidgets('retry sends the latest state and restarts events only for the new channel', (tester) async {
    await show(tester);
    final old = views.channel('grant');
    final before = revision();
    await views.pick('grant', index: 0, event: 9);
    views.fail = true;
    await show(tester, allowed: true);
    final retry = find.byKey(const ValueKey('native-subagent-grant-retry'));
    expect(retry, findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);

    views.fail = false;
    await tester.tap(retry);
    await pumpFrames(tester);
    expect(retry, findsNothing);
    expect(views.channel('grant').name, isNot(old.name));
    expect(views.model('grant')['checked'], isTrue);
    await views.pick('grant', target: old, index: 0, revision: revision(), event: 10);
    await views.pick('grant', index: 0, revision: before, event: 10);
    expect(changes, [true]);
    await views.pick('grant', index: 0, event: 1);
    expect(changes, [true, false]);
    expect(tester.takeException(), isNull);
  });
}
