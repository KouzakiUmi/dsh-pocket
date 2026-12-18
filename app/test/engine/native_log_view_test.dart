import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/engine/log_view.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);

  test('nativeLogDelta sends only appended lines and ring-trim deltas', () {
    expect(nativeLogDelta(['a', 'b', 'c'], ['a', 'b', 'c']), isNull);
    expect(nativeLogDelta(['a', 'b'], ['a', 'b', 'c', 'd']), {
      'reset': false,
      'drop': 0,
      'lines': ['c', 'd'],
    });
    // The 1000-line log ring drops from the front and appends at the end.
    expect(nativeLogDelta(['a', 'b', 'c', 'd'], ['b', 'c', 'd', 'e', 'f']), {
      'reset': false,
      'drop': 1,
      'lines': ['e', 'f'],
    });
    expect(nativeLogDelta(['a', 'b', 'c'], ['b', 'c']), {'reset': false, 'drop': 1, 'lines': <String>[]});
    expect(nativeLogDelta(['a', 'b'], ['x', 'y', 'z']), {
      'reset': true,
      'drop': 0,
      'lines': ['x', 'y', 'z'],
    });
    expect(nativeLogDelta(const ['a', 'b'], const []), {'reset': false, 'drop': 2, 'lines': <String>[]});
    expect(nativeLogDelta(const [], const ['a']), {
      'reset': false,
      'drop': 0,
      'lines': ['a'],
    });
  });

  testWidgets('native log style reuses translations, theme colors and terminal palette', (tester) async {
    late Map<String, Object?> normal;
    late Map<String, Object?> terminal;
    late L10n l10n;
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(
            builder: (context) {
              l10n = context.l10n;
              normal = nativeLogStyleFor(context: context, terminal: false, emptyText: null);
              terminal = nativeLogStyleFor(context: context, terminal: true, emptyText: 'custom empty');
              return const SizedBox();
            },
          ),
        ),
      ),
    );
    expect(normal['emptyText'], l10n.phoneLogEmpty);
    expect(normal['terminal'], isFalse);
    expect(normal['background'], isA<int>());
    expect(normal['textColor'], isA<int>());
    expect(normal['dangerColor'], isA<int>());
    expect(normal['borderWidth'], 0.5);
    expect(normal['textSizePx'], greaterThan(0));
    expect(terminal['emptyText'], 'custom empty');
    expect(terminal['terminal'], isTrue);
    expect(terminal['background'], isA<int>());
  });

  testWidgets('engine search persists over new lines and exits before sharing the full log', (tester) async {
    LogView.debugUseNativeOverride = false;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    Future<void> show(List<String> lines) async {
      await tester.pumpWidget(
        testApp(
          Scaffold(
            body: SizedBox(
              width: 280,
              child: TerminalCard(height: 260, title: 'Long engine log title', lines: lines, searchable: true),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    await show(['before', 'Error one']);
    final material = MaterialLocalizations.of(tester.element(find.byType(TerminalCard)));
    await tester.tap(find.byTooltip(material.searchFieldLabel));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('engine-log-filter')), 'error');
    await show(['before', 'Error one', 'ERROR two']);
    expect(find.text('ERROR two', findRichText: true), findsOneWidget);
    expect(find.text('before', findRichText: true), findsNothing);
    expect(find.byType(IconButton), findsOneWidget);
    await tester.tap(find.byType(IconButton));
    await tester.pumpAndSettle();
    expect(find.text('before', findRichText: true), findsOneWidget);
    expect(find.byType(IconButton), findsNWidgets(3));
  });

  testWidgets('LogView keeps the Flutter fallback and filters ANSI-free lines', (tester) async {
    LogView.debugUseNativeOverride = false;
    addTearDown(() => LogView.debugUseNativeOverride = null);
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SizedBox(
            height: 300,
            child: LogView(
              lines: ['\x1B[32mok line\x1B[0m', 'runtime error here', '[dsh-app] ready'],
              filter: 'ERROR',
              emptyText: 'nothing here',
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('runtime error here', findRichText: true), findsOneWidget);
    expect(find.text('ok line', findRichText: true), findsNothing);
    expect(find.text('[dsh-app] ready', findRichText: true), findsNothing);

    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SizedBox(
            height: 300,
            child: LogView(lines: [], emptyText: 'nothing here'),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('nothing here', findRichText: true), findsOneWidget);
  });

  testWidgets('LogView defaults to Flutter outside Android without a native channel', (tester) async {
    LogView.debugUseNativeOverride = null;
    await tester.pumpWidget(
      testApp(
        const Scaffold(
          body: SizedBox(height: 300, child: LogView(lines: ['engine started'])),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('engine started', findRichText: true), findsOneWidget);
  });
}
