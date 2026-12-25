import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine_settings/support.dart' as engine;

List<Map<String, Object?>> _maps(Object? value) => [
  for (final item in value as List? ?? const []) Map<String, Object?>.from(item as Map),
];

/// The existing settings page, action panel and model picker on their real
/// channels. Tests emit the same row/pick calls as Kotlin, including stale
/// view revisions.
class NativePageViews {
  NativePageViews(this.tester) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method == 'dispose') return null;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'];
      expect(type, anyOf('dsh/native/settings_page', 'dsh/native/action_panel', 'dsh/native/session_models'));
      final channel = MethodChannel('$type/${args['id']}');
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        final model = Map<String, Object?>.from(render.arguments as Map);
        if (type == 'dsh/native/settings_page') {
          if (failSettings) throw PlatformException(code: 'render_failure');
          settings = model;
          settingsChannel = channel;
        } else if (type == 'dsh/native/action_panel') {
          if (failAction) throw PlatformException(code: 'render_failure');
          action = model;
          actionChannel = channel;
        } else {
          modelPicker = model;
          modelPickerChannel = channel;
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    // AndroidView controllers can dispose after test tear-down has started. Keep
    // a quiet handler so that late dispose calls do not become plugin errors.
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async => null));
  }

  final WidgetTester tester;
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  bool failSettings = false;
  bool failAction = false;
  Map<String, Object?>? settings;
  Map<String, Object?>? action;
  Map<String, Object?>? modelPicker;
  MethodChannel? settingsChannel;
  MethodChannel? actionChannel;
  MethodChannel? modelPickerChannel;

  List<Map<String, Object?>> get settingsGroups => _maps(settings?['groups']);
  List<Map<String, Object?>> get settingsRows => [for (final group in settingsGroups) ..._maps(group['rows'])];

  Map<String, Object?> settingsRow(String id) => settingsRows.singleWhere((row) => row['id'] == id);

  List<Map<String, Object?>> actionRows() => [for (final group in _maps(action?['groups'])) ..._maps(group['rows'])];

  Future<void> _emit(MethodChannel channel, String method, Map<String, Object?> args) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await engine.flush(tester);
  }

  Future<void> settingsTap(String id, {MethodChannel? channel, int? epoch, Object? value = true}) async {
    final target = channel ?? settingsChannel;
    expect(target, isNotNull);
    await _emit(target!, 'row', {'viewEpoch': epoch ?? settings!['viewEpoch'], 'id': id, 'value': value});
  }

  Future<void> settingsBack({MethodChannel? channel, int? epoch}) async {
    final target = channel ?? settingsChannel;
    expect(target, isNotNull);
    await _emit(target!, 'back', {'viewEpoch': epoch ?? settings!['viewEpoch']});
  }

  Future<void> actionPick(String label, {MethodChannel? channel, int? revision}) async {
    final target = channel ?? actionChannel;
    expect(target, isNotNull);
    for (final (group, data) in _maps(action?['groups']).indexed) {
      final index = _maps(data['rows']).indexWhere((row) => row['label'] == label);
      if (index < 0) continue;
      await _emit(target!, 'pick', {'revision': revision ?? action!['revision'], 'group': group, 'index': index});
      return;
    }
    fail('No native action labelled $label in ${actionRows()}');
  }

  Future<void> modelPick(String id, {int? revision}) async {
    final channel = modelPickerChannel;
    expect(channel, isNotNull);
    await _emit(channel!, 'pick', {'revision': revision ?? modelPicker!['revision'], 'id': id});
  }
}
