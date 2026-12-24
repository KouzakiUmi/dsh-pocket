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
    data.filter(l10n.featuresZoneSearchHint, _query, (query) => setState(() => _query = query));
    final searching = _query.trim().isNotEmpty;
    final visible = {
      for (final z in _zones)
        if (z.matches(_query)) z,
    };

    // Device first, then the selected zone when it differs; a zone known to
    // the catalog is pinned once, whatever the search shows.
    final pinned = <ZoneChoice>[
      for (final name in {widget.device, widget.selected})
        if (!searching) ?_zones.where((z) => z.name == name).firstOrNull,
    ];
    final pinnedNames = {for (final z in pinned) z.name};
    final common = <ZoneChoice>[
      for (final z in _zones)
        if (!pinnedNames.contains(z.name) && isCommonZone(z.name) && visible.contains(z)) z,
    ];
    final rest = <ZoneChoice>[
      for (final z in _zones)
        if (!pinnedNames.contains(z.name) && !isCommonZone(z.name) && visible.contains(z)) z,
    ];

    NativeRow zone(ZoneChoice z) {
      final i = _zones.indexOf(z);
      final id = 'zone-$i';
      final checked = z.name == widget.selected;
      if (!checked) {
        data.actions[id] = (value) {
          if (value != true) return;
          _pick(z.name);
        };
      }
      final offset = z.offsetLabel;
      return {
        'id': id,
        'kind': 'radio',
        'title': z.city,
        'detail': z.name == widget.device
            ? '$offset · ${l10n.featuresZoneThisPhone(z.name)}'
            : '$offset · ${z.name}',
        'value': checked,
        'enabled': !checked && !_leaving,
      };
    }

    final groups = <NativeRow>[
      if (pinned.isNotEmpty) data.group('pinned', '', [for (final z in pinned) zone(z)]),
      if (common.isNotEmpty) data.group('common', l10n.featuresZonesCommon, [for (final z in common) zone(z)]),
      if (rest.isNotEmpty) data.group('all', l10n.featuresZonesAll, [for (final z in rest) zone(z)]),
      if (pinned.isEmpty && common.isEmpty && rest.isEmpty)
        data.group('state', '', [
          data.info('no-results', l10n.featuresZonesNoMatch, ''),
        ]),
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
