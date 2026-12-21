import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Emulates creation and resize, leaving each page on its own real channel.
/// Always unhook the channel created for that view, even after pushing a child.
void mockNativeSettingsView([void Function(MethodChannel channel, Map model)? onRender]) {
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
    if (call.method == 'resize') return call.arguments;
    if (call.method != 'create') return null;
    final args = call.arguments as Map;
    expect(args['viewType'], 'dsh/native/settings_page');
    final channel = MethodChannel("dsh/native/settings_page/${args['id']}");
    messenger.setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'render');
      onRender?.call(channel, call.arguments as Map);
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    return 700 + (args['id'] as int);
  });
  addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
}
