part of 'schedule_editor_page.dart';

/// The channel carries only civil date/time components or ISO day numbers.
/// Conversion to a real instant (including DST gaps) stays in ScheduleDraft.
class _TimingPicker<T> extends StatefulWidget {
  const _TimingPicker(this.mode, this.initial, this.decode, {this.first});

  final String mode;
  final List<int> initial;
  final List<int>? first;
  final T? Function(List<int>) decode;

  static _TimingPicker<(int, int)> clock(ScheduleDraft draft) =>
      _TimingPicker<(int, int)>('clock', [draft.hour, draft.minute], (v) {
        if (v.length != 2 || v[0] < 0 || v[0] > 23 || v[1] < 0 || v[1] > 59) return null;
        return (v.first, v.last);
      });

  static _TimingPicker<DateTime> date(DateTime date, DateTime first) {
    final last = DateTime.utc(first.year + 5, 12, 31);
    List<int> fields(DateTime d) => [d.year, d.month, d.day];
    return _TimingPicker<DateTime>('date', fields(date.isAfter(last) ? last : date), (v) {
      if (v.length != 3 || v[0] < first.year || v[0] > last.year || v[1] < 1 || v[1] > 12 || v[2] < 1 || v[2] > 31) {
        return null;
      }
      final result = DateTime.utc(v[0], v[1], v[2]);
      return result.month != v[1] || result.isBefore(first) ? null : result;
    }, first: fields(first));
  }

  static _TimingPicker<Set<int>> days(Set<int> days, {required bool weekly}) {
    final count = weekly ? 7 : 31;
    return _TimingPicker<Set<int>>(weekly ? 'weekly' : 'monthly', days.toList()..sort(), (v) {
      if (v.isEmpty || v.length > count || v.any((n) => n < 1 || n > count)) return null;
      final picked = v.toSet();
      return picked.length == v.length ? picked : null;
    });
  }

  @override
  State<_TimingPicker<T>> createState() => _TimingPickerState<T>();
}

class _TimingPickerState<T> extends State<_TimingPicker<T>> {
  int _epoch = 1;
  bool _leaving = false;

  void _leave([T? value]) {
    if (_leaving || !mounted || ModalRoute.of(context)?.isCurrent != true) return;
    _leaving = true;
    Navigator.of(context).pop<T>(value);
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final mode = widget.mode;
    final labels = switch (mode) {
      'clock' => [l.featuresCronHour, l.featuresCronMinute],
      'date' => ['YYYY', l.featuresCronMonth, l.featuresDate],
      'weekly' => weekdayNames,
      _ => [for (var i = 1; i <= 31; i++) '$i'],
    };
    return Scaffold(
      body: SafeArea(
        child: NativePanelHost(
          viewType: 'dsh/native/schedule_picker',
          eagerGestures: true,
          retryKey: const ValueKey('schedule-picker-retry'),
          errorMessage: l.commonFailedTryAgain,
          onRetry: () => setState(() => _epoch++),
          onCancel: () => _leave(),
          model: {
            ...nativeSettingsFont(context),
            'viewEpoch': _epoch,
            'title': switch (mode) {
              'clock' => l.featuresTime,
              'weekly' => l.featuresCronWeekday,
              _ => l.featuresDate,
            },
            'backLabel': l.commonBack,
            'doneLabel': l.commonDone,
            'mode': mode,
            'initial': widget.initial,
            'first': ?widget.first,
            'labels': labels,
            if (mode == 'weekly') 'descriptions': [for (final name in labels) l.featuresWeekdayName(name)],
            if (mode == 'monthly') 'descriptions': [for (var i = 1; i <= 31; i++) l.featuresMonthDayChoice(i)],
            'bg': colors.surface.toARGB32(),
            'fg': colors.onSurface.toARGB32(),
            'accent': colors.primary.toARGB32(),
            'onAccent': colors.onPrimary.toARGB32(),
          },
          onAction: (call) async {
            final args = call.arguments;
            if (!mounted || _leaving || args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _epoch) {
              return;
            }
            if (call.method == 'back') {
              _leave();
              return;
            }
            final raw = args['value'];
            if (call.method != 'pick' ||
                args['mode'] != mode ||
                raw is! List ||
                raw.length > 31 ||
                raw.any((n) => n is! int)) {
              return;
            }
            final value = widget.decode(raw.cast<int>());
            if (value != null) _leave(value);
          },
        ),
      ),
    );
  }
}
