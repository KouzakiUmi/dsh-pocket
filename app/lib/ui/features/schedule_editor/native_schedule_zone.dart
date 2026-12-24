// The time-zone picker of the run-time editor as one native Android
// viewport: the same catalog, grouping and search rules as the Flutter sheet
// (`showZoneSheet` in schedule_pickers.dart), drawn by the registered
// settings page so scrolling and the search field never round-trip. Pushed
// as a `MaterialPageRoute<String>` from the editor's Android branch; it pops
// with the chosen IANA name, or nothing when the user leaves.

import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../../../state/time_zones.dart';
import '../native_feature_page.dart';

/// The searchable zone list: this phone's zone first, then 常用 and 全部.
/// Row numbers keep their position in the unfiltered catalog, so a tap that
/// arrives while a search is being typed cannot be read as another zone.
class NativeScheduleZonePage extends StatefulWidget {
  const NativeScheduleZonePage({super.key, required this.selected, required this.device, this.at});

  /// The zone the editor uses now (its row is checked).
  final String selected;

  /// The phone's own zone (pinned first, labeled 本机).
  final String device;

  /// Instant the UTC offsets are computed for; now when null.
  final DateTime? at;

  @override
  State<NativeScheduleZonePage> createState() => _NativeScheduleZonePageState();
}

class _NativeScheduleZonePageState extends State<NativeScheduleZonePage> {
  late final _zones = allZones(at: widget.at);
  // Settings rows live in a ScrollView. Don't inflate the entire IANA
  // database on the first frame or after clearing a search.
  static const _batch = 40;
  int _limit = _batch;
  String _query = '';

  /// Once a pick is on its way out, later rows are inert: a second tap that
  /// was already in flight must not reopen the navigator on a dead route.
  bool _leaving = false;

  void _pick(String name) {
    if (_leaving || !mounted) return;
    _leaving = true;
    Navigator.of(context).pop(name);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final data = NativeSettingsData(l10n);
    final query = _query;
    final limit = _limit;
    data.filter(l10n.featuresZoneSearchHint, query, (next) {
      if (next == _query || _leaving) return;
      setState(() {
        _query = next;
        _limit = _batch;
      });
    });
    final searching = query.trim().isNotEmpty;
    final pinned = <NativeRow>[];
    final common = <NativeRow>[];
    final rest = <NativeRow>[];
    var more = false;
    // Keep the unfiltered ordinal and offset order in a single pass. Search
    // results are a flat list, including matches from the pinned section.
    for (final (i, z) in _zones.indexed) {
      if (searching && !z.matches(query)) continue;
      final checked = z.name == widget.selected;
      final device = z.name == widget.device;
      final isCommon = !searching && isCommonZone(z.name);
      if ((searching || (!device && !checked && !isCommon)) && rest.length >= limit) {
        more = true;
        continue;
      }
      final name = device ? l10n.featuresZoneThisPhone(z.name) : z.name;
      final row = <String, Object?>{
        ...data.link(
          'zone-$i',
          z.city,
          checked
              ? null
              : () {
                  if (_query == query) _pick(z.name);
                },
          detail: '${z.offsetLabel} · $name',
        ),
        'kind': 'radio',
        'value': checked,
      };
      if (searching) {
        rest.add(row);
      } else if (device) {
        pinned.insert(0, row);
      } else if (checked) {
        pinned.add(row);
      } else {
        (isCommon ? common : rest).add(row);
      }
    }

    final groups = <NativeRow>[
      if (pinned.isNotEmpty) data.group('pinned', '', pinned),
      if (common.isNotEmpty) data.group('common', l10n.featuresZonesCommon, common),
      if (rest.isNotEmpty) data.group('all', searching ? '' : l10n.featuresZonesAll, rest),
      if (more)
        data.group('paging', '', [
          data.link('more-$limit', l10n.workshopMineLoadMore, () {
            if (!_leaving && _query == query && _limit == limit) setState(() => _limit += _batch);
          }),
        ]),
      if (pinned.isEmpty && common.isEmpty && rest.isEmpty)
        data.group('state', '', [data.info('no-results', l10n.featuresZonesNoMatch, '')]),
    ];
    return NativeSettingsPage(
      title: l10n.featuresTimeZone,
      data: data,
      groups: groups,
      // The catalog never changes while the page is open: the view epoch
      // survives every keystroke, so typing is never interrupted.
      scope: _zones,
    );
  }
}
