// 设置 › 引擎与扩展, under 「插件」: a row per settings section and general
// settings item the host's plugins add to DSH Web (`settings.section`,
// `settings.general.item`; docs/design/plugin-seams.md §3). Nothing without
// them, so the hub is unchanged.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show PluginBundle;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../plugins/seams/seams.dart';
import '../../../state/plugin_config/plugin_config_state.dart';
import '../../../state/plugins_state.dart';
import '../../engine_settings/engine_settings_page.dart' show openSettingsPage, namespaceTitle;
import '../../engine_settings/schema_form.dart' show SchemaUnsupportedField;
import '../../settings/settings_widgets.dart';
import '../../theme/app_icons.dart';
import '../../web/dsh_web_launcher.dart' show openDshWeb;
import '../../web/web_target.dart' show DshWebTarget;
import '../config/plugin_config_entries.dart';
import 'plugin_seat_page.dart';
import 'seat_links.dart';

/// The slots the hub seats, in order.
const pluginSettingsSlots = [Slots.settingsSection, Slots.generalItem];

typedef _PluginSettingsSnapshot = ({
  List<(SeatContext, SeatItem)> seats,
  List<String> forms,
  SeatInventory? inventory,
  PluginConfigState? config,
  List<PluginBundle>? bundles,
});

_PluginSettingsSnapshot _collectPluginSettings(WidgetRef ref) {
  final inventory = ref.watch(seatInventoryProvider);
  // Config may arrive before the first registration list. An older host
  // that answers without the bridge can offer its Config immediately after.
  final waitingForRegistry = ref.watch(bridgeInventoryProvider.select((s) => s.isLoading && !s.hasValue));
  final config = ref.watch(pluginConfigProvider).value;
  final bundles = ref.watch(installedPluginsProvider.select((s) => s.value));
  final overrides = ref.watch(seatOverridesProvider);
  // A package may expose its settings in several places in DSH Web. Keep
  // separate registered pages at the same level, preferring the Settings
  // entries over components that live on the plugin's bundle or row card.
  final owners = <String>{};
  final seats = <(SeatContext, SeatItem)>[];
  for (final slots in const [
    pluginSettingsSlots,
    [Slots.bundleConfig],
    [Slots.rowConfig],
  ]) {
    for (final slot in slots) {
      seats.addAll(
        _items(ref, slot).where((entry) {
          final o = entry.$2.occupant;
          return !owners.contains(o.package) && (inventory?.reports(o) ?? false);
        }),
      );
    }
    owners.addAll(seats.map((entry) => entry.$2.occupant.package));
    // A cached web registration can be unreachable on this transport. Let a
    // lower-priority native form show, while respecting explicit UI overrides.
    for (final slot in slots) {
      for (final o in inventory?.occupancy?[slot] ?? const <SlotOccupant>[]) {
        if (overrides.lookup(slot, o.package) != null) owners.add(o.package);
      }
    }
  }
  final forms = [
    if (!waitingForRegistry)
      for (final ns in pluginConfigEntries(config))
        if (pluginConfigBundle(ns, bundles, state: config) case final bundle? when !bundle.official)
          if (!owners.contains(bundle.name) &&
              !owners.contains(config?.entries[ns]?.package) &&
              overrides.lookup(Slots.settingsSection, bundle.name) == null)
            ns,
  ];
  return (seats: seats, forms: forms, inventory: inventory, config: config, bundles: bundles);
}

String _seatEntryKey(SeatItem item) =>
    [item.occupant.slot, item.occupant.package, item.occupant.cell, ?item.configNamespace].join('|');

String _unsupportedSeatTitle(List<PluginBundle>? bundles, SeatItem item, String ns) =>
    seatBundleOf(bundles, item.occupant.package)?.rows.where((row) => row.rowId == ns).firstOrNull?.meta?.title?.resolve() ??
    namespaceTitle(ns);

({String title, String detail}) _configEntryCopy(
  BuildContext context,
  String ns,
  List<PluginBundle>? bundles,
  PluginConfigState? config,
) {
  final l10n = context.l10n;
  final title = pluginConfigTitle(ns, bundles, state: config, l10n: l10n);
  final label = l10n.stateConfigLabel;
  final note = pluginConfigReadOnlyNote(config, ns, l10n: l10n);
  return (title: title, detail: note == null ? label : l10n.pluginConfigEntryTitle(label, note));
}

VoidCallback _seatOpenAction(
  BuildContext context,
  WidgetRef ref,
  SeatItem item, {
  required SeatInventory? inventory,
  required String title,
}) {
  final o = item.occupant;
  if (item.mode == SeatMode.native) {
    // One settings namespace opens the same page the plugin's detail does.
    final info = inventory?.infoOf(o.package);
    final namespaces = item.adapter is SchemaConfigAdapter && info != null
        ? SchemaConfigAdapter.namespacesFor(o, info)
        : const <String>[];
    if (namespaces.length == 1) {
      final ns = namespaces.single;
      return () {
        if (!context.mounted) return;
        unawaited(openSettingsPage(context, ns, title: title));
      };
    }
  }
  // 不再退回「网页版」:点开由页面自己渲染(面板或表单),渲染不出来时
  // 页面会给「在网页版打开」入口。
  return () {
    if (!context.mounted) return;
    unawaited(
      Navigator.of(context).push(
        PluginSeatPage.route(
          title: title,
          request: SeatRequest(slot: o.slot, placement: SeatPlacement.page, package: o.package, cell: o.cell),
        ),
      ),
    );
  };
}

/// Shared plugin row data for the Android-native settings hub.
///
/// Reuses the exact host filtering, slot priority, deduplication, copy and
/// open actions of [pluginSettingsTiles] with stable unique ids.
List<({String id, String title, String? detail, VoidCallback? open})> pluginSettingsEntries(
  BuildContext context,
  WidgetRef ref,
) {
  final collected = _collectPluginSettings(ref);
  final seen = <String>{};
  final entries = <({String id, String title, String? detail, VoidCallback? open})>[];
  for (final (_, item) in collected.seats) {
    final id = 'plugin-seat:${_seatEntryKey(item)}';
    if (!seen.add(id)) continue;
    final o = item.occupant;
    final bundle = seatBundleOf(collected.bundles, o.package);
    if (item.configNamespace case final ns?) {
      entries.add((
        id: id,
        title: _unsupportedSeatTitle(collected.bundles, item, ns),
        detail: context.l10n.engineFieldEditOnWeb,
        open: () {
          if (!context.mounted) return;
          openDshWeb(context, ref, target: DshWebTarget(pluginItem: [ns]));
        },
      ));
      continue;
    }
    final title = seatEntryTitle(o, inventory: collected.inventory, bundle: bundle);
    entries.add((
      id: id,
      title: title,
      detail: null,
      open: _seatOpenAction(context, ref, item, inventory: collected.inventory, title: title),
    ));
  }
  for (final ns in collected.forms) {
    final id = 'plugin-config:$ns';
    if (!seen.add(id)) continue;
    final copy = _configEntryCopy(context, ns, collected.bundles, collected.config);
    entries.add((
      id: id,
      title: copy.title,
      detail: copy.detail,
      open: () {
        if (!context.mounted) return;
        unawaited(openSettingsPage(context, ns, title: copy.title));
      },
    ));
  }
  return entries;
}

/// The rows, for the 「插件」 group's card; watches the seats' plans. [tint]
/// is the group's hue.
List<Widget> pluginSettingsTiles(WidgetRef ref, {int tint = 0}) {
  final collected = _collectPluginSettings(ref);
  return [
    for (final (seat, item) in collected.seats)
      PluginSettingsTile(
        key: ValueKey(_seatEntryKey(item)),
        seat: seat,
        item: item,
        tint: tint,
      ),
    for (final ns in collected.forms)
      Builder(
        key: ValueKey('plugin-config:$ns'),
        builder: (context) {
          final copy = _configEntryCopy(context, ns, collected.bundles, collected.config);
          return SettingsTile(
            icon: AppIcons.configure,
            tint: tint,
            title: copy.title,
            subtitle: copy.detail,
            onTap: () => unawaited(openSettingsPage(context, ns, title: copy.title)),
          );
        },
      ),
  ];
}

Iterable<(SeatContext, SeatItem)> _items(WidgetRef ref, String slot) {
  final plan = ref.watch(seatPlanProvider(SeatRequest(slot: slot, placement: SeatPlacement.row)));
  return [for (final item in plan.visible) (plan.seat, item)];
}

/// One plugin section as a hub row: the plugin's own page, which draws its
/// settings form or its island — and offers 「在网页版打开」 when neither can.
class PluginSettingsTile extends ConsumerWidget {
  const PluginSettingsTile({super.key, required this.seat, required this.item, this.tint = 0});

  final SeatContext seat;
  final SeatItem item;
  final int tint;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final o = item.occupant;
    final bundles = ref.watch(installedPluginsProvider.select((s) => s.value));
    final bundle = seatBundleOf(bundles, o.package);
    if (item.configNamespace case final ns?) {
      final title = _unsupportedSeatTitle(bundles, item, ns);
      return SchemaUnsupportedField(title: title, ns: ns);
    }
    final inventory = ref.watch(seatInventoryProvider);
    final title = seatEntryTitle(o, inventory: inventory, bundle: bundle);
    final open = _seatOpenAction(context, ref, item, inventory: inventory, title: title);
    return SettingsTile(icon: AppIcons.plugin, tint: tint, title: title, onTap: open);
  }
}
