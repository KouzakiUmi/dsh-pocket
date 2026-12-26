
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/chat/output_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

final _ios = [operatingSystemProvider.overrideWithValue('ios')];

void main() {
  setUpAll(loadTestFonts);

  testWidgets('OutputPage.route shows plain output on iOS', (tester) async {

    await tester.pumpWidget(
      testApp(
        Builder(
          builder: (context) => TextButton(
            onPressed: () => Navigator.of(context).push(OutputPage.route(context, title: '输出', text: 'plain')),
            child: const Text('open'),
          ),
        ),
        overrides: _ios,
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.byType(OutputPage), findsOneWidget);
    expect(find.text('plain', findRichText: true), findsOneWidget);
  });
}
