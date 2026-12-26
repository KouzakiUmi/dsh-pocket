import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Capture the same view-local channels used by the live composer.
///
/// `models` holds non-editor composer views (keys, levels, strip) so their
/// assertions stay focused. The Android native editor is tracked separately in
/// [editorChannels] / [editorModels] and can be driven through native `edit`,
/// `focus` and `contentInserted` callbacks with [emitEditorEdit] and friends.
class ComposerViews {
  ComposerViews({this.permissive = false});

  /// When true, unrecognised native view types are still accepted by the mock
  /// platform view registry (useful for full-screen harnesses).
  final bool permissive;
  final _bus = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final models = <MethodChannel, Map>{};
  final editorChannels = <MethodChannel>[];
  final editorModels = <MethodChannel, Map>{};
  bool fail = false;
  bool failEditor = false;
  int _event = 0;
  int _editorSeq = 0;

  bool create(Map args) {
    final type = args['viewType'];
    // Full-screen composer, palette, reply and plus-grid fixtures share this
    // registry. Never count header renders as composer actions.
    if (type == 'dsh/native/chat_header') {
      final channel = MethodChannel('$type/${args['id']}');
      _bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        expect(call.arguments['items'], isNotEmpty);
        return null;
      });
      addTearDown(() => _bus.setMockMethodCallHandler(channel, null));
      return true;
    }
    if (type == 'dsh/native/composer_editor') {
      final channel = MethodChannel('$type/${args['id']}');
      if (!editorChannels.contains(channel)) editorChannels.add(channel);
      _bus.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        if (failEditor) throw PlatformException(code: 'render_failure');
        editorModels[channel] = Map<Object?, Object?>.of(render.arguments as Map);
        return null;
      });
      addTearDown(() => _bus.setMockMethodCallHandler(channel, null));
      return true;
    }
    if (!const {'dsh/native/composer_key', 'dsh/native/composer_levels', 'dsh/native/composer_strip'}.contains(type)) {
      return false;
    }
    final channel = MethodChannel("$type/${args['id']}");
    _bus.setMockMethodCallHandler(channel, (render) async {
      expect(render.method, 'render');
      if (fail) throw PlatformException(code: 'render_failure');
      models[channel] = render.arguments as Map;
      return null;
    });
    addTearDown(() => _bus.setMockMethodCallHandler(channel, null));
    return true;
  }

  void install() {
    _bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      if (create(args)) return args['id'];
      if (permissive) return args['id'];
      // `fail` is a bool field here, so the test runner's fail() is shadowed.
      throw TestFailure('Unexpected composer platform view: ${args['viewType']}');
    });
    addTearDown(() => _bus.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  MethodChannel channel(String mode) => models.keys.lastWhere((c) => models[c]!['mode'] == mode);
  Map model(String mode) => models[channel(mode)]!;

  MethodChannel get editorChannel => editorChannels.last;
  Map get editorModel => editorModels[editorChannel]!;

  Future<void> _sendEditor(String method, Map<String, Object?> args, [MethodChannel? target]) {
    final current = target ?? editorChannel;
    return _bus.handlePlatformMessage(current.name, current.codec.encodeMethodCall(MethodCall(method, args)), (_) {});
  }

  /// Emits a native user edit snapshot (text, selection and composing).
  Future<void> emitEditorEdit(
    String text, {
    int? selectionBase,
    int? selectionExtent,
    int? composingStart,
    int? composingEnd,
    int? viewEpoch,
    int? inputSeq,
    MethodChannel? channel,
  }) {
    final current = channel ?? editorChannel;
    final currentEpoch = viewEpoch ?? editorModels[current]!['viewEpoch'] as int;
    return _sendEditor('edit', {
      'viewEpoch': currentEpoch,
      'inputSeq': inputSeq ?? ++_editorSeq,
      'text': text,
      'selectionBase': selectionBase ?? text.length,
      'selectionExtent': selectionExtent ?? text.length,
      'composingStart': composingStart ?? -1,
      'composingEnd': composingEnd ?? -1,
    }, current);
  }

  Future<void> emitEditorFocus(bool focused, {MethodChannel? channel}) {
    final current = channel ?? editorChannel;
    final currentEpoch = editorModels[current]!['viewEpoch'] as int;
    return _sendEditor('focus', {'viewEpoch': currentEpoch, 'focused': focused}, current);
  }

  Future<void> emitEditorContent({
    required String mimeType,
    String uri = 'content://media/external/images/1',
    Uint8List? data,
    int? viewEpoch,
    MethodChannel? channel,
  }) {
    final current = channel ?? editorChannel;
    final currentEpoch = viewEpoch ?? editorModels[current]!['viewEpoch'] as int;
    return _sendEditor('contentInserted', {
      'viewEpoch': currentEpoch,
      'mimeType': mimeType,
      'uri': uri,
      'data': data ?? Uint8List.fromList(const [137, 80, 78, 71, 13, 10, 26, 10]),
    }, current);
  }

  /// Simulates native keyboard typing on Android through the editor channel.
  Future<void> enterEditorText(WidgetTester tester, String text, {int? caret, MethodChannel? channel}) async {
    await emitEditorFocus(true, channel: channel);
    await emitEditorEdit(text, selectionBase: caret, selectionExtent: caret, channel: channel);
    await tester.pump();
  }

  /// Simulates native EditText context-menu paste: reads the platform clipboard
  /// and delivers the pasted value as a native edit, without voice side effects.
  Future<void> pasteEditorClipboard(WidgetTester tester, {MethodChannel? channel}) async {
    await emitEditorFocus(true, channel: channel);
    final clip = await Clipboard.getData(Clipboard.kTextPlain);
    await emitEditorEdit(clip?.text ?? '', channel: channel);
    await tester.pump();
  }

  Future<void> pick(
    String mode, {
    String method = 'pick',
    int? event,
    int? revision,
    int? index,
    MethodChannel? target,
  }) {
    final current = target ?? channel(mode);
    final args = {
      'mode': mode,
      'event': event ?? ++_event,
      'revision': revision ?? models[current]!['revision'],
      'index': ?index,
    };
    return _bus.handlePlatformMessage(current.name, current.codec.encodeMethodCall(MethodCall(method, args)), (_) {});
  }
}
