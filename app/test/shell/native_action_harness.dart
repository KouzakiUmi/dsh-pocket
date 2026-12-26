import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Real routes with only Android platform view creation and taps emulated.
class NativeActionHarness {
  NativeActionHarness(WidgetTester tester) : messenger = tester.binding.defaultBinaryMessenger {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'];
      expect(
        type,
        anyOf(
          'dsh/native/action_panel',
          'dsh/native/session_list',
          'dsh/native/session_search',
          'dsh/native/composer_palette',
          'dsh/native/composer_strip',
        ),
      );
      final channel = MethodChannel('$type/${args['id']}');
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        if (type == 'dsh/native/action_panel') {
          if (failRender) throw PlatformException(code: 'render_failure');
          panel = render.arguments as Map;
          panelChannel = channel;
        } else if (type == 'dsh/native/composer_palette') {
          palette = render.arguments as Map;
          paletteChannel = channel;
        } else if (type == 'dsh/native/session_search') {
          search = render.arguments as Map;
          searchChannel = channel;
        } else if (type == 'dsh/native/session_list') {
          list = render.arguments as Map;
          listChannel = channel;
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final TestDefaultBinaryMessenger messenger;
  bool failRender = false;
  late Map panel, search, palette, list;
  late MethodChannel panelChannel, searchChannel, paletteChannel, listChannel;
  int _listEvent = 0;
  List<Map> rows([int group = 0]) => (panel['groups'][group]['rows'] as List).cast<Map>();
  List<Map> listRows() => (list['rows'] as List).cast<Map>();

  /// Display index of a session row in the native drawer list, or -1.
  int listIndexOfTitle(String title) =>
      listRows().indexWhere((row) => row['kind'] == 'session' && row['title'] == title);

  Future<void> _pick(MethodChannel channel, Map args) =>
      messenger.handlePlatformMessage(channel.name, channel.codec.encodeMethodCall(MethodCall('pick', args)), (_) {});

  Future<void> resize(double height) => messenger.handlePlatformMessage(
    panelChannel.name,
    panelChannel.codec.encodeMethodCall(MethodCall('height', height)),
    (_) {},
  );

  Future<void> pick(int index, {int group = 0, int? revision}) =>
      _pick(panelChannel, {'revision': revision ?? panel['revision'], 'group': group, 'index': index});

  /// Sends a native drawer list `tap`/`longPress` with matching watermarks and row key.
  Future<void> listAction(String method, int index, {int? revision, int? key, int? event}) {
    final rows = listRows();
    final row = index >= 0 && index < rows.length ? rows[index] : null;
    return messenger.handlePlatformMessage(
      listChannel.name,
      listChannel.codec.encodeMethodCall(
        MethodCall(method, {
          'viewEpoch': list['viewEpoch'],
          'revision': revision ?? list['revision'],
          'event': event ?? ++_listEvent,
          'index': index,
          'key': key ?? row?['key'],
        }),
      ),
      (_) {},
    );
  }

  Future<void> longPressList(int index, {int? revision, int? key, int? event}) =>
      listAction('longPress', index, revision: revision, key: key, event: event);

  Future<void> tapList(int index, {int? revision, int? key, int? event}) =>
      listAction('tap', index, revision: revision, key: key, event: event);

  Future<void> pickOption(String title) {
    final rows = (palette['rows'] as List).cast<Map>();
    final item = rows.singleWhere((row) => row['kind'] == 'item' && row['title'] == title);
    return _pick(paletteChannel, {'revision': palette['revision'], 'index': rows.indexOf(item)});
  }

  Future<void> openArchived() => _pick(searchChannel, {
    'viewEpoch': search['viewEpoch'],
    'revision': search['revision'],
    'inputSeq': search['inputSeq'],
    'index': 0,
  });
}
