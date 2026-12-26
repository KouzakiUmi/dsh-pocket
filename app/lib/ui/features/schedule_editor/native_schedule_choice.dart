// The Android alternative to `showChoiceSheet`: one native settings page whose
// rows are radio entries. Only positions and labels cross the channel — never
// the typed values — so a duplicate title, an empty id (新对话 / 默认) or a
// reused row can never resolve to the wrong value. The first valid tap pops
// the route with the original typed value; back or a swipe leaves it with
// null, exactly like the Flutter sheet.

import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../native_feature_page.dart';
import 'schedule_pickers.dart' show Choice;

/// A single-choice list as a full native page; pops with the tapped value.
class NativeScheduleChoicePage<T> extends StatefulWidget {
  const NativeScheduleChoicePage({super.key, required this.title, required this.choices, required this.selected});

  final String title;
  final List<Choice<T>> choices;
  final T selected;

  @override
  State<NativeScheduleChoicePage<T>> createState() => _NativeScheduleChoicePageState<T>();
}

class _NativeScheduleChoicePageState<T> extends State<NativeScheduleChoicePage<T>> {
  /// Once a row is accepted the page is leaving. Taps of the same row (a
  /// double tap) or another one that arrive before the route finishes its
  /// transition must not pop again.
  bool _picked = false;

  void _pick(T value) {
    if (_picked || !mounted) return;
    _picked = true;
    Navigator.of(context).pop(value);
  }

  @override
  Widget build(BuildContext context) {
    final data = NativeSettingsData(context.l10n);
    final rows = <NativeRow>[];
    for (final (index, choice) in widget.choices.indexed) {
      final checked = choice.value == widget.selected;
      final detail = [?choice.subtitle, if (!checked) ?choice.meta].join(' · ');
      rows.add({
        ...data.link('choice-$index', choice.title, checked ? null : () => _pick(choice.value), detail: detail),
        'kind': 'radio',
        'icon': ?choice.icon?.codePoint,
        'value': checked,
      });
    }
    return NativeSettingsPage(
      title: widget.title,
      scope: (widget.choices, widget.selected),
      data: data,
      groups: [data.group('choices', '', rows)],
    );
  }
}
