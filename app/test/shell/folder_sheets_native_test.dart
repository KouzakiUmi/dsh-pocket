// The drawer's list menus on Android: 对话列表, 移到文件夹 and a folder's
// actions come from registered native panels; what a row does stays in Dart.
//
//   flutter test test/shell/folder_sheets_native_test.dart

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/drawer_view_state.dart';
import 'package:dsh_app/ui/shell/drawer/folder_sheets.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

/// One native panel the sheet created, by its channel.
class _Panel {
  _Panel(this.type, this.channel);

  final String type;
  final MethodChannel channel;
  Map? model;

  List<Map> get rows => type == 'dsh/native/composer_palette'
      ? (model!['rows'] as List).cast<Map>()
      : ((model!['groups'] as List)[0]['rows'] as List).cast<Map>();

  List<String> get labels => [for (final row in rows) row['label'] ?? row['title'] as String];
}

/// Only Android platform view creation and picks are emulated; the sheets are
/// the real ones.
class _Panels {
  _Panels(WidgetTester tester) : messenger = tester.binding.defaultBinaryMessenger {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'] as String;
      expect(type, anyOf('dsh/native/composer_palette', 'dsh/native/action_panel'));
      final channel = MethodChannel('$type/${args['id']}');
      final panel = _Panel(type, channel);
      all.add(panel);
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        panel.model = render.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final TestDefaultBinaryMessenger messenger;
  final all = <_Panel>[];
  _Panel get last => all.last;

  Future<void> pick(WidgetTester tester, _Panel panel, int index, {int? revision, int group = 0}) async {
    await send(panel, index, revision: revision, group: group);
    await tester.pump();
  }

  Future<void> send(_Panel panel, int index, {int? revision, int group = 0}) async {
    final args = {'revision': revision ?? panel.model!['revision'], 'index': index};
    if (panel.type == 'dsh/native/action_panel') args['group'] = group;
    await messenger.handlePlatformMessage(
      panel.channel.name,
      panel.channel.codec.encodeMethodCall(MethodCall('pick', args)),
      (_) {},
    );
  }
}

/// The view of a host that is never asked to load: sorting only changes here.
class _View extends DrawerViewController {
  _View(this._initial);

  final DrawerView _initial;

  @override
  DrawerView build() => _initial;

  @override
  Future<void> setSort(DrawerSort sort) async => state = state.copyWith(sort: sort);
}

Future<void> _open(
  WidgetTester tester,
  String os,
  Future<void> Function(BuildContext) open, {
  List<Override> overrides = const [],
}) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Scaffold(
        body: Builder(
          builder: (context) => Center(
            child: TextButton(onPressed: () => open(context), child: const Text('打开')),
          ),
        ),
      ),
      overrides: [operatingSystemProvider.overrideWithValue(os), ...overrides],
    ),
  );
  await tester.tap(find.text('打开'));
  await tester.pumpAndSettle();
}

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));
  final zh = lookupL10n(AppLocale.zhCN);

  testWidgets('对话列表: sorting taps repeatedly without closing, the other rows close it', (tester) async {
    final panels = _Panels(tester);
    DrawerViewAction? result;
    var closed = false;
    await _open(tester, 'android', (context) async {
      result = await showDrawerViewSheet(context);
      closed = true;
    }, overrides: [drawerViewProvider.overrideWith(() => _View(const DrawerView(loaded: true)))]);

    expect(panels.all, hasLength(1));
    final panel = panels.last;
    expect(panel.type, 'dsh/native/composer_palette');
    // 排序 heading, the two orders, then 新建文件夹 / 归档 / 多选 (no folders yet).
    expect(panel.labels, [
      zh.shellSort,
      zh.shellRecentActivity,
      zh.shellCreatedTime,
      zh.shellNewFolder,
      zh.shellArchived,
      zh.shellMultiSelect,
    ]);
    expect(panel.rows[0]['kind'], 'heading');
    expect(panel.rows[1]['selected'], isTrue);
    expect(panel.rows[2]['selected'], isFalse);

    // A stale model answers nothing.
    final revision = panel.model!['revision'] as int;
    await panels.pick(tester, panel, 2, revision: revision - 1);
    expect(closed, isFalse);

    // Sorting applies at once and can be tapped again, and never closes.
    await panels.pick(tester, panel, 2);
    await tester.pumpAndSettle();
    expect(closed, isFalse);
    expect(panels.last.rows[1]['selected'], isFalse);
    expect(panels.last.rows[2]['selected'], isTrue);
    await panels.pick(tester, panel, 1);
    await tester.pumpAndSettle();
    expect(closed, isFalse);
    expect(panels.last.rows[1]['selected'], isTrue);

    // A second selection can arrive before the sheet's first closing frame.
    await panels.send(panel, 5);
    await panels.send(panel, 4);
    await tester.pumpAndSettle();
    expect(closed, isTrue);
    expect(result, DrawerViewAction.select);
    expect(find.text('打开'), findsOneWidget);
  });

  testWidgets('移到文件夹: mark, count, current selection and inert picks', (tester) async {
    final panels = _Panels(tester);
    final folders = [
      const DrawerFolder(id: 'plain', name: '普通'),
      const DrawerFolder(id: 'tint', name: '有色', tint: 2),
      const DrawerFolder(id: 'emoji', name: '表情', emoji: '📚'),
    ];
    FolderPick? result;
    var closed = false;
    await _open(tester, 'android', (context) async {
      result = await showMoveToFolderSheet(
        context,
        folders: folders,
        counts: {'tint': 3},
        currentFolder: 'tint',
        anyFiled: true,
      );
      closed = true;
    });

    final panel = panels.last;
    expect(panel.type, 'dsh/native/composer_palette');
    expect(panel.labels, ['普通', '有色', '表情', zh.shellNewFolder, zh.shellMoveOutOfFolder]);
    final rows = panel.rows;
    expect(rows[0]['icon'], AppIcons.folder.codePoint);
    expect(rows[0]['detail'], isNull);
    expect(rows[1]['icon'], AppIcons.folderMark.codePoint);
    expect(rows[1]['iconTint'], isA<int>());
    expect(rows[2]['emoji'], '📚');
    expect(rows[1]['detail'], '3');
    expect(rows[1]['selected'], isTrue);
    expect(rows[2]['icon'], '📚'.runes.first);
    expect(rows[2]['selected'], isFalse);
    expect(rows[3]['icon'], AppIcons.newFolder.codePoint);

    // Out of range and stale picks do nothing.
    final revision = panel.model!['revision'] as int;
    await panels.pick(tester, panel, 99);
    await panels.pick(tester, panel, 0, revision: revision - 1);
    await tester.pumpAndSettle();
    expect(closed, isFalse);

    await panels.send(panel, 2);
    await panels.send(panel, 2);
    await tester.pumpAndSettle();
    expect(closed, isTrue);
    expect(find.text('打开'), findsOneWidget);
    expect(result, isA<PickFolder>().having((p) => p.folderId, 'folderId', 'emoji'));
  });

  testWidgets('a folder long-press menu: one pick closes it with its action', (tester) async {
    final panels = _Panels(tester);
    const folder = DrawerFolder(id: 'f1', name: '工作');
    FolderAction? result;
    var closed = false;
    await _open(tester, 'android', (context) async {
      result = await showFolderActionSheet(context, folder);
      closed = true;
    });

    final panel = panels.last;
    expect(panel.type, 'dsh/native/action_panel');
    expect(panel.model!['title'], '工作');
    expect(panel.labels, [zh.commonNewChat, zh.commonEdit, zh.shellDeleteFolder]);
    expect(panel.rows[2]['danger'], isTrue);
    for (final row in panel.rows) {
      expect(row['enabled'], isTrue);
    }

    // A stale model and a second pick are inert.
    await panels.pick(tester, panel, 1, revision: (panel.model!['revision'] as int) - 1);
    await tester.pumpAndSettle();
    expect(closed, isFalse);

    await panels.pick(tester, panel, 2);
    await tester.pumpAndSettle();
    expect(closed, isTrue);
    expect(result, FolderAction.delete);
  });

  testWidgets('another OS keeps the Flutter sheets', (tester) async {
    final panels = _Panels(tester);
    await _open(tester, 'ios', (context) => showFolderActionSheet(context, const DrawerFolder(id: 'f1', name: '工作')));
    expect(panels.all, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
  });
}
