import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import 'feature_format.dart';

export '../common/native_action_panel.dart'
    show nativeActionsProvider, NativeActionPanel, PanelAction, PanelActionGroup;
export '../settings/native_settings_page.dart' show NativeRow, NativeSettingsPage, NativeSettingsData;

/// NativeSettingsPageModel bounds toolbar text at 512 UTF-16 units. Legacy
/// tasks may use the first line of a much longer instruction as their title.
String nativeToolbarText(String text) {
  if (text.length <= 512) return text;
  final end = text.codeUnitAt(510);
  return '${text.substring(0, end >= 0xd800 && end <= 0xdbff ? 510 : 511)}…';
}

extension FeatureRows on NativeSettingsData {
  NativeRow entry(String id, String title, IconData icon, VoidCallback? open, {String? detail}) => {
    ...link(id, title, open, detail: detail),
    'icon': icon.codePoint,
  };
}

/// Keep host and list identity on this side of the channel. A delayed tap on a
/// reused row number must never target a different command, skill or preset.
Widget nativeFeatureList<T>(
  WidgetRef ref, {
  required String title,
  required String subtitle,
  required AsyncValue<List<T>?> source,
  required String failure,
  required VoidCallback retry,
  required List<NativeRow> Function(NativeSettingsData data, List<T> list) groups,
  String? sessionId,
}) {
  final data = NativeSettingsData(ref.context.l10n);
  final client = ref.watch(activeConnectionProvider).value?.client;
  final list = source.value;
  final NativeRow? status;
  if (client == null) {
    status = nativeOfflineRow(ref, data);
  } else if (list != null) {
    status = null;
  } else if (source.hasError) {
    status = data.link('retry', data.l10n.commonRetry, retry, detail: featureErrorText(failure, source.error!));
  } else {
    status = data.info('loading', data.l10n.stateLoading, '');
  }
  return NativeSettingsPage(
    title: title,
    subtitle: subtitle,
    scope: (ref.watch(activeHostProvider), client, sessionId, list, status?['id']),
    data: data,
    groups: status == null
        ? groups(data, list!)
        : [
            data.group('state', '', [status]),
          ],
  );
}
