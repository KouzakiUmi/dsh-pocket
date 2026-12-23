import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../engine/engine_screen.dart';
import '../../features/all_features_page.dart';
import '../../plugins/plugins_screen.dart';
import '../../remote/remote_screen.dart';
import '../../settings/search/settings_search_page.dart';
import '../../settings/settings_screen.dart';
import '../../web/dsh_web_launcher.dart';
import 'drawer_destination.dart';

/// Open over the caller's route, whether home or a conversation above the hive.
void openDrawerDestination(BuildContext context, WidgetRef ref, DrawerDestination destination) {
  final page = switch (destination) {
    DrawerDestination.web => null,
    DrawerDestination.remote => const RemoteScreen(),
    DrawerDestination.plugins => const PluginsScreen(),
    DrawerDestination.engine => const EngineScreen(),
    DrawerDestination.settings => const SettingsScreen(),
    DrawerDestination.settingsSearch => const SettingsSearchPage(),
    DrawerDestination.features => const AllFeaturesPage(),
  };
  if (page == null) {
    openDshWeb(context, ref);
  } else {
    Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page));
  }
}
