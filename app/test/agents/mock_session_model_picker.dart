import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

MethodChannel Function() mockSessionModelPicker(
  WidgetTester tester,
  List<Map> renders, {
  Future<void> Function()? onRender,
}) {
  late MethodChannel channel;
  var nextViewId = 7;
  final bus = tester.binding.defaultBinaryMessenger;
  bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
    if (call.method == 'resize') return call.arguments;
    if (call.method != 'create') return null;
    final args = call.arguments as Map;
    if (args['viewType'] == 'dsh/native/composer_palette') {
      final effort = MethodChannel("dsh/native/composer_palette/${args['id']}");
      addTearDown(() => bus.setMockMethodCallHandler(effort, null));
      bus.setMockMethodCallHandler(effort, (call) async {
        expect(call.method, 'render');
        return null;
      });
      return nextViewId++;
    }
    expect(args['viewType'], 'dsh/native/session_models');
    final created = channel = MethodChannel("dsh/native/session_models/${args['id']}");
    addTearDown(() => bus.setMockMethodCallHandler(created, null));
    bus.setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'render');
      renders.add(call.arguments as Map);
      await onRender?.call();
      return null;
    });
    return nextViewId++;
  });
  addTearDown(() {
    bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
  });
  return () => channel;
}
