// The native choice page of the schedule editor: rows mirror the sheet's
// choices, taps resolve by position — never by title or an id that could
// repeat — and the route returns the original typed value exactly once.
//
//   flutter test test/features/native_schedule_choice_test.dart

import 'dart:async';

import 'package:dsh_app/ui/features/schedule_editor/native_schedule_choice.dart';
import 'package:dsh_app/ui/features/schedule_editor/schedule_pickers.dart' show Choice;
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_settings_view.dart';

enum _Kind { once, daily, weekly }

class _Panel {
  MethodChannel? channel;
  Map? model;

  void hook() {
    mockNativeSettingsView((c, m) {
      channel = c;
      model = m;
    });
  }

  List<Map> get rows =>
      [for (final group in model!['groups'] as List) ...((group as Map)['rows'] as List).cast<Map>()];

  Map row(String id) => rows.singleWhere((row) => row['id'] == id);

  Future<void> tap(WidgetTester tester, String id, {Object? value = true, int? epoch}) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel!.name,
      channel!.codec.encodeMethodCall(
        MethodCall('row', {'id': id, 'value': value, 'viewEpoch': epoch ?? model!['viewEpoch']}),
      ),
      (_) {},
    );
    await tester.pump();
  }

  Future<void> back(WidgetTester tester) async {
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel!.name,
      channel!.codec.encodeMethodCall(MethodCall('back', {'viewEpoch': model!['viewEpoch']})),
      (_) {},
    );
    await tester.pumpAndSettle();
  }
}

/// Pushes the page and reports the route result.
class _Opener<T> extends StatelessWidget {
  const _Opener({required this.choices, required this.selected, required this.result});

  final List<Choice<T>> choices;
  final T selected;
  final Completer<Object?> result;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Builder(
      builder: (context) => FilledButton(
        onPressed: () async {
          final picked = await Navigator.of(context).push<T>(
            MaterialPageRoute(
              builder: (_) => NativeScheduleChoicePage<T>(title: '重复', choices: choices, selected: selected),
            ),
          );
          if (!result.isCompleted) result.complete(picked);
        },
        child: const Text('open'),
      ),
    ),
  );
}

Future<(_Panel, Completer<Object?>)> _pump<T>(
  WidgetTester tester, {
  required List<Choice<T>> choices,
  required T selected,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final panel = _Panel()..hook();
  usePhoneView(tester);
  final result = Completer<Object?>();
  await tester.pumpWidget(testApp(_Opener<T>(choices: choices, selected: selected, result: result)));
  await tester.pumpAndSettle();
  await tester.tap(find.text('open'));
  await tester.pumpAndSettle();
  expect(find.byType(NativeScheduleChoicePage<T>), findsOneWidget);
  expect(panel.model, isNotNull);
  return (panel, result);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('rows keep titles, icons, subtitles, meta and the radio state', (tester) async {
    final (panel, _) = await _pump<_Kind>(
      tester,
      selected: _Kind.daily,
      choices: const [
        Choice(_Kind.once, '一次', subtitle: '只运行一次', meta: '适合临时提醒', icon: AppIcons.chat),
        Choice(_Kind.daily, '每天', subtitle: '每个自然日'),
        Choice(_Kind.weekly, '每周', meta: '周末'),
      ],
    );

    expect(panel.model!['title'], '重复');
    final rows = panel.rows;
    expect(rows.map((row) => row['id']), ['choice-0', 'choice-1', 'choice-2']);
    expect(rows.map((row) => row['title']), ['一次', '每天', '每周']);
    expect(rows.every((row) => row['kind'] == 'radio'), isTrue);

    final once = panel.row('choice-0');
    expect(once['icon'], AppIcons.chat.codePoint);
    expect(once['detail'], '只运行一次 · 适合临时提醒');
    expect(once['value'], isFalse);
    expect(once['enabled'], isTrue);

    final daily = panel.row('choice-1');
    expect(daily['value'], isTrue);
    expect(daily['enabled'], isFalse);
    expect(daily['detail'], '每个自然日');

    // A row without a subtitle keeps its meta alone.
    expect(panel.row('choice-2')['detail'], '周末');
  });

  testWidgets('a tap pops the route once with the original typed value', (tester) async {
    final (panel, result) = await _pump<_Kind>(
      tester,
      selected: _Kind.once,
      choices: const [Choice(_Kind.once, '一次'), Choice(_Kind.daily, '每天')],
    );

    await panel.tap(tester, 'choice-1');
    await tester.pumpAndSettle();
    expect(find.byType(NativeScheduleChoicePage<_Kind>), findsNothing);
    expect(result.isCompleted, isTrue);
    expect(await result.future, _Kind.daily);
  });

  testWidgets('the empty-string choice is its own value, never confused by title', (tester) async {
    final (panel, result) = await _pump<String>(
      tester,
      selected: 's-real',
      choices: const [
        Choice('', '新对话', icon: AppIcons.chat),
        Choice('s-real', '新对话', subtitle: '同名会话'),
      ],
    );

    // Both rows carry the same title; their ids and outcomes stay distinct.
    expect(panel.row('choice-0')['title'], '新对话');
    expect(panel.row('choice-1')['title'], '新对话');
    expect(panel.row('choice-1')['value'], isTrue);

    await panel.tap(tester, 'choice-0');
    await tester.pumpAndSettle();
    expect(await result.future, '');
  });

  testWidgets('leaving without a tap completes with null', (tester) async {
    final (panel, result) = await _pump<_Kind>(
      tester,
      selected: _Kind.once,
      choices: const [Choice(_Kind.once, '一次'), Choice(_Kind.daily, '每天')],
    );

    await panel.back(tester);
    expect(find.byType(NativeScheduleChoicePage<_Kind>), findsNothing);
    expect(result.isCompleted, isTrue);
    expect(await result.future, isNull);
  });

  testWidgets('the selected row reports nothing, and stale rows never pop', (tester) async {
    final (panel, result) = await _pump<String>(
      tester,
      selected: '',
      choices: const [Choice('', '新对话'), Choice('s-1', '会话甲')],
    );

    // The native side never sends events for a checked radio; if one still
    // arrives, the Dart side has no action for it either.
    await panel.tap(tester, 'choice-0');
    await tester.pumpAndSettle();
    expect(find.byType(NativeScheduleChoicePage<String>), findsOneWidget);
    expect(result.isCompleted, isFalse);

    // A row event with a retired view epoch must not be honoured.
    await panel.tap(tester, 'choice-1', epoch: (panel.model!['viewEpoch'] as int) - 1);
    await tester.pumpAndSettle();
    expect(find.byType(NativeScheduleChoicePage<String>), findsOneWidget);
    expect(result.isCompleted, isFalse);
  });

  testWidgets('a double tap of one row pops the route exactly once', (tester) async {
    final (panel, result) = await _pump<_Kind>(
      tester,
      selected: _Kind.once,
      choices: const [Choice(_Kind.once, '一次'), Choice(_Kind.daily, '每天')],
    );

    // Two events before the pop animation finishes must resolve to one pop.
    await panel.tap(tester, 'choice-1');
    await panel.tap(tester, 'choice-1');
    await tester.pumpAndSettle();
    expect(find.byType(NativeScheduleChoicePage<_Kind>), findsNothing);
    expect(await result.future, _Kind.daily);
    // The opener's route is gone too: a second pop would have removed it.
    expect(find.text('open'), findsNothing);
  });

  testWidgets('taps on different rows in flight still yield the first value once', (tester) async {
    final (panel, result) = await _pump<_Kind>(
      tester,
      selected: _Kind.once,
      choices: const [Choice(_Kind.once, '一次'), Choice(_Kind.daily, '每天'), Choice(_Kind.weekly, '每周')],
    );

    await panel.tap(tester, 'choice-2');
    await panel.tap(tester, 'choice-1');
    await tester.pumpAndSettle();
    expect(await result.future, _Kind.weekly);
    expect(find.text('open'), findsNothing);
  });
}
