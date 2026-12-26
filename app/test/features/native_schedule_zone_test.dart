// The native time-zone picker: one Android viewport owns search, the pinned
// device/selected rows, the 常用 / 全部 grouping and the picked IANA result.
// Row numbers keep their unfiltered position so a tap during a search cannot
// be reinterpreted, and once a pick is on its way out every row is inert.

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/features/schedule_editor/native_schedule_zone.dart';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';
import '../support/native_settings_view.dart';

class _Panels {
  _Panels() {
    mockNativeSettingsView((c, m) {
      channel = c;
      model = m;
    });
  }
  MethodChannel? channel;
  late Map model;

  List<Map> rows(String group) {
    for (final g in model['groups'] as List) {
      if ((g as Map)['id'] == group) return (g['rows'] as List).cast<Map>();
    }
    return const [];
  }

  List<String> ids(String group) => [for (final row in rows(group)) row['id'] as String];

  Map rowData(String id) =>
      [for (final g in model['groups']) ...(g['rows'] as List).cast<Map>()].singleWhere((r) => r['id'] == id);

  Future<void> row(WidgetTester tester, String id, {Object value = true, int? epoch}) async {
    await tap(tester, id, value: value, epoch: epoch);
    await tester.pumpAndSettle();
  }

  /// A tap without settling: the pick is counted before the route is gone.
  Future<void> tap(WidgetTester tester, String id, {Object value = true, int? epoch}) async {
    final c = channel!;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      c.name,
      c.codec.encodeMethodCall(MethodCall('row', {'id': id, 'value': value, 'viewEpoch': epoch ?? model['viewEpoch']})),
      (_) {},
    );
  }

  Future<void> back(WidgetTester tester) async {
    final c = channel!;
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      c.name,
      c.codec.encodeMethodCall(MethodCall('back', {'viewEpoch': model['viewEpoch']})),
      (_) {},
    );
    await tester.pumpAndSettle();
  }
}

/// Opens the picker as its own route and reports what it pops with.
Future<(_Panels, Future<String?>)> _open(
  WidgetTester tester, {
  String selected = 'Asia/Shanghai',
  String device = 'Asia/Shanghai',
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final panels = _Panels();
  usePhoneView(tester);
  final result = ValueNotifier<Future<String?>?>(null);
  await tester.pumpWidget(
    testApp(
      Builder(
        builder: (context) => Scaffold(
          body: FilledButton(
            onPressed: () {
              result.value = Navigator.of(context).push<String>(
                MaterialPageRoute(
                  builder: (_) => NativeScheduleZonePage(selected: selected, device: device),
                ),
              );
            },
            child: const Text('open'),
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('open'));
  await pumpFrames(tester);
  expect(find.byType(NativeScheduleZonePage), findsOneWidget);
  return (panels, result.value!);
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('one native viewport owns the search field and the zone rows', (tester) async {
    final (panels, _) = await _open(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(TextField), findsNothing);
    expect(panels.model['filter']['hint'], zh.featuresZoneSearchHint);
    expect(panels.model['filter']['query'], '');
    expect(panels.model['title'], zh.featuresTimeZone);
  });

  testWidgets('the device and selected zones lead, then 常用 and 全部', (tester) async {
    final (panels, _) = await _open(tester, selected: 'Europe/Paris', device: 'Asia/Shanghai');

    // Device first, the different selection right behind it, each once.
    final pinned = panels.rows('pinned');
    expect(pinned.map((r) => r['title']), [zh.featuresZoneShanghai, zh.featuresZoneParis]);
    expect(pinned.first['detail'], contains(zh.featuresZoneThisPhone('Asia/Shanghai')));
    expect(pinned.first['detail'], contains('UTC+08:00'));

    // The selected row carries the check; everything else can be picked.
    final paris = pinned[1];
    expect(paris['value'], true);
    expect(paris['enabled'], false);
    expect(pinned.first['value'], false);
    expect(pinned.first['enabled'], true);

    // Pinned zones are out of both sections; UTC has a localized name.
    final commonNames = [for (final r in panels.rows('common')) r['detail'] as String];
    expect(commonNames.any((d) => d.contains('Asia/Shanghai')), isFalse);
    expect(commonNames.any((d) => d.contains('Europe/Paris')), isFalse);
    expect(commonNames.any((d) => d.contains('Asia/Tokyo')), isTrue);
    expect(panels.rows('common').map((r) => r['title']), contains(zh.featuresZoneUTC));
    expect(panels.rows('all'), isNotEmpty);
  });

  testWidgets('a query narrows the list, keeps row numbers and shows no results', (tester) async {
    final (panels, _) = await _open(tester);

    // Rows keep their unfiltered position: the tapped id always names the
    // same zone, however deep the search is.
    final shanghai = panels.ids('pinned').single;
    final epoch = panels.model['viewEpoch'];
    await panels.row(tester, 'filter-query', value: 'shanghai');
    expect(panels.ids('all'), [shanghai]);
    expect(panels.rows('common'), isEmpty);
    expect(panels.rows('pinned'), isEmpty);

    // Typing never resets the view epoch, so the native field keeps focus.
    expect(panels.model['viewEpoch'], epoch);
    expect(panels.model['filter']['query'], 'shanghai');

    await panels.row(tester, 'filter-query', value: '没有这个时区');
    expect(panels.rowData('no-results')['title'], zh.featuresZonesNoMatch);
    expect(panels.model['viewEpoch'], epoch);

    // Clearing the query brings the whole grouping back.
    await panels.row(tester, 'filter-query', value: '');
    expect(panels.rows('common'), isNotEmpty);
    expect(panels.rows('all'), isNotEmpty);
    expect(panels.rows('pinned'), hasLength(1));
  });

  testWidgets('the first frame is bounded, but search can find a zone beyond the loaded rows', (tester) async {
    final (panels, result) = await _open(tester);
    final initial = panels.ids('all');
    expect(initial, hasLength(40));
    final more = panels.ids('paging').single;
    await panels.row(tester, more);
    expect(panels.ids('all'), hasLength(80));
    expect(panels.ids('all').take(40), initial);
    await panels.row(tester, more);
    expect(panels.ids('all'), hasLength(80));
    await panels.row(tester, 'filter-query', value: 'Pacific/Kiritimati');
    expect(panels.rows('paging'), isEmpty);
    expect(panels.rows('all').single['detail'], contains('Pacific/Kiritimati'));
    await panels.row(tester, panels.ids('all').single);
    expect(await result, 'Pacific/Kiritimati');
  });

  testWidgets('picking a row pops with its IANA name and late taps are inert', (tester) async {
    final (panels, result) = await _open(tester, selected: 'Asia/Shanghai', device: 'Asia/Shanghai');
    final tokyo = panels.ids('common').firstWhere((id) {
      final row = panels.rowData(id);
      return (row['detail'] as String).contains('Asia/Tokyo');
    });
    final other = panels.ids('common').firstWhere((id) => id != tokyo);

    // A tap reported against an older view belongs to rows that are gone.
    await panels.row(tester, tokyo, epoch: 0);
    expect(find.byType(NativeScheduleZonePage), findsOneWidget);

    // The first tap leaves with the zone; the double-tap behind it and a tap
    // on another row — both still in flight before the route settles — are
    // inert, so exactly one value ever comes back.
    await panels.tap(tester, tokyo);
    await panels.tap(tester, tokyo);
    await panels.tap(tester, other);
    await tester.pumpAndSettle();
    expect(await result, 'Asia/Tokyo');
    expect(find.byType(NativeScheduleZonePage), findsNothing);
  });

  testWidgets('the checked row cannot be re-picked and non-tap values are ignored', (tester) async {
    final (panels, result) = await _open(tester);
    final checked = panels.rows('pinned').single;
    expect(checked['value'], true);
    expect(checked['enabled'], false);

    // Even if the native side reported it, the checked row has no action.
    await panels.row(tester, checked['id'] as String);
    expect(find.byType(NativeScheduleZonePage), findsOneWidget);

    // A malformed value never pops either.
    final other = panels.ids('common').first;
    await panels.row(tester, other, value: 'yes');
    expect(find.byType(NativeScheduleZonePage), findsOneWidget);
    unawaited(result.then((_) {}));
  });

  testWidgets('leaving without a pick pops nothing', (tester) async {
    final (panels, result) = await _open(tester);
    await panels.back(tester);
    expect(await result, isNull);
    expect(find.byType(NativeScheduleZonePage), findsNothing);
  });
}
