// How the manifest wires the ways in (share sheet, launcher shortcuts, Quick
// Settings tile, the launcher icon's activity-aliases) — the parts a build
// accepts even when they're wrong, and a device only shows by doing nothing.

import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

final _manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();
const _packagePath = 'io/github/kouzakiumi/dsh_pocket';
const _shell = '../native/feature-shell/src/main/kotlin/$_packagePath/shell';
const _shortcutActivity = 'io.github.kouzakiumi.dsh_pocket.shell.ShellShortcutActivity';

Iterable<String> _filters(String xml) =>
    RegExp(r'<intent-filter\b[\s\S]*?</intent-filter>').allMatches(xml).map((m) => m.group(0)!);

/// The `<activity|service …>` element named [name], self-closing or with its
/// children.
String _component(String tag, String name) {
  final start = RegExp('<$tag\\s[^>]*android:name="${RegExp.escape(name)}"[^>]*>').firstMatch(_manifest);
  expect(start, isNotNull, reason: '$tag $name');
  final open = start!.group(0)!;
  if (open.endsWith('/>')) return open;
  final end = _manifest.indexOf('</$tag>', start.end);
  return _manifest.substring(start.start, end + '</$tag>'.length);
}

/// The private shortcut alias is not a launcher icon.
List<String> _aliases() => [
  for (final m in RegExp(r'<activity-alias\s[^>]*?(?:/>|>[\s\S]*?</activity-alias>)').allMatches(_manifest))
    if (m.group(0)!.contains(_launcher)) m.group(0)!,
];

const _launcher = 'android.intent.category.LAUNCHER';

void main() {
  test('one share sheet target takes SEND and SEND_MULTIPLE into the existing task', () {
    final main = _component('activity', '.MainActivity');
    expect(main, contains('android:exported="true"'));
    expect(main, contains('android:launchMode="singleTask"'));
    expect(main, contains('android:documentLaunchMode="never"'));
    final share = _filters(_manifest).where((filter) => filter.contains('android.intent.action.SEND')).single;
    expect(main, contains(share));
    expect(share, contains('android.intent.action.SEND"'));
    expect(share, contains('android.intent.action.SEND_MULTIPLE"'));
    expect(share, contains('android.intent.category.DEFAULT'));
    expect(share, contains('android:mimeType="*/*"'));
  });

  test('share codes open as files and links, separate from the share sheet filter', () {
    final views = _filters(_component('activity', '.MainActivity'))
        .where((filter) => filter.contains('android.intent.action.VIEW'));
    expect(views.any((view) => view.contains('android:scheme="dshgo" android:host="share"')), isTrue);
    expect(
      views.any((view) => view.contains('android:scheme="content" android:mimeType="application/vnd.dshgo+json"')),
      isTrue,
    );
    for (final view in views) {
      expect(view, isNot(contains('android.intent.action.SEND')));
    }
    final trampoline = _component('activity', '.links.LinkTrampolineActivity');
    expect(trampoline, contains('android:exported="false"'));
    expect(trampoline, isNot(contains('<intent-filter')));
  });

  test('pinned shortcuts keep their private alias and the tile uses the same private activity', () {
    final alias = _component('activity-alias', '.shortcuts.EntryActivity');
    expect(alias, contains('android:targetActivity="$_shortcutActivity"'));
    final entry = _component('activity', _shortcutActivity);
    for (final component in [alias, entry]) {
      expect(component, contains('android:exported="false"'));
      expect(component, isNot(contains('<intent-filter')));
    }
    expect(entry, contains('android:excludeFromRecents="true"'));
    expect(entry, contains('@android:style/Theme.NoDisplay'));
    final tile = File('$_shell/ShellShortcutTileService.kt').readAsStringSync();
    expect(tile, contains('ShellShortcuts.entry(this, ShellShortcut.NewChat)'));
  });

  test('the launcher entries are the aliases, each with the long-press shortcuts', () {
    final aliases = _aliases();
    expect(
      aliases.map((a) => RegExp(r'android:name="([^"]+)"').firstMatch(a)!.group(1)),
      unorderedEquals(['.LauncherMist', '.LauncherMistAlt', '.LauncherNight', '.LauncherFrost', '.LauncherInk']),
    );
    for (final alias in aliases) {
      expect(alias, contains('android:targetActivity=".MainActivity"'));
      expect(alias, contains('android:exported="true"'));
      expect(alias, contains('android.intent.action.MAIN"'));
      expect(alias, contains(_launcher));
      expect(alias, contains('android:name="android.app.shortcuts"'));
      expect(alias, contains('android:resource="@xml/pocket_shortcuts"'));
      // Only the launcher entry: shares, links and the tile stay on their activities.
      expect('<intent-filter'.allMatches(alias), hasLength(1));
      expect(alias, isNot(contains('android.intent.action.SEND')));
      expect(alias, isNot(contains('android.intent.action.VIEW')));
      expect(alias, isNot(contains('QS_TILE')));
    }
    // Exactly one is on for a fresh install.
    expect(aliases.where((a) => a.contains('android:enabled="true"')), hasLength(1));
    expect(aliases.where((a) => a.contains('android:enabled="false"')), hasLength(4));
  });

  test('no activity is a launcher entry of its own', () {
    final main = _component('activity', '.MainActivity');
    expect(main, isNot(contains(_launcher)));
    expect(_manifest, contains(r'android:label="${appLabel}"'));
    expect(_manifest, isNot(contains('flutterEmbedding')));
    expect(main, isNot(contains('android.app.shortcuts')));
    final activities = RegExp(r'<activity\s[\s\S]*?(?:/>|</activity>)').allMatches(_manifest);
    expect(activities, isNotEmpty);
    for (final a in activities) {
      expect(a.group(0), isNot(contains(_launcher)));
    }
  });

  test('the tile is bound only by the system', () {
    final tile = _component('service', '.tile.NewChatTileService');
    expect(tile, contains('android:exported="true"'));
    expect(tile, contains('android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"'));
    expect(tile, contains('android.service.quicksettings.action.QS_TILE'));
    expect(tile, contains('android:icon="@drawable/ic_shell_shortcut_tile"'));
    expect(tile, contains('android:label="@string/shell_tile_new_chat"'));
  });

  test('the installed activity delivers cold and warm intents to the native share and shortcut routes', () {
    final gradle = File('android/app/build.gradle.kts').readAsStringSync();
    expect(gradle, contains('implementation(project(":feature-shell"))'));
    expect(gradle, isNot(contains('dev.flutter.flutter-gradle-plugin')));
    final app = File('android/app/src/main/kotlin/$_packagePath/MainActivity.kt').readAsStringSync();
    expect(_manifest, contains('android:name=".PocketApplication"'));
    expect(app, contains('class MainActivity : NativeMainActivity()'));
    expect(app, contains('PocketLauncherIcons('));
    final activity = File('$_shell/NativeMainActivity.kt').readAsStringSync();
    expect(activity, contains('shell.receive(source)'));
    expect(activity, contains('shell.receive(intent)'));
    final inbox = File('$_shell/ShellInbox.kt').readAsStringSync();
    expect(inbox, contains('NativeShareIntake.read('));
    expect(inbox, contains('ShellShortcuts.take('));
    expect(inbox, contains('ShellEntry.Compose(voice = true)'));
  });
}
