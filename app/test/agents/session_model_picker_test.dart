import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/session_model_picker.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);
  final ios = [operatingSystemProvider.overrideWithValue('ios')];

  testWidgets('long lists filter on model ID and label and keep exact selections', (tester) async {
    final picks = <String>[];
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SingleChildScrollView(
            child: SessionModelPicker(
              models: [for (var i = 0; i < 12; i++) AgentOption(id: 'test/$i', label: 'Model $i')],
              current: 'test/0',
              onPick: picks.add,
            ),
          ),
        ),
        overrides: ios,
      ),
    );
    await pumpFrames(tester);
    await tester.enterText(find.byType(TextField), 'test/11');
    await tester.pump();
    expect(find.text('Model 0'), findsNothing);
    await tester.tap(find.byKey(const ValueKey('test/11')));
    await tester.pump();
    expect(picks, ['test/11']);
    await tester.enterText(find.byType(TextField), 'MODEL 9');
    await tester.pump();
    expect(find.byKey(const ValueKey('test/9')), findsOneWidget);
  });
}
