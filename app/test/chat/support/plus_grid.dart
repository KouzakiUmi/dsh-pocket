import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'composer_views.dart';

/// Exercise the real sheet and its view-local channels without an Android engine.
class PlusGridHarness {
  final composer = ComposerViews();
  PlusGridHarness() {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      if (composer.create(args)) return args['id'];
      expect(args['viewType'], 'dsh/native/plus_grid');
      final channel = MethodChannel("dsh/native/plus_grid/${args['id']}");
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        if (failRender) throw PlatformException(code: 'render_failed');
        model = render.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final channels = <MethodChannel>[];
  bool failRender = false;
  late Map model;
  int get revision => model['revision'] as int;
  List<Map> get tiles => (model['tiles'] as List).cast<Map>();

  Future<void> emit(Object? arguments, {MethodChannel? channel, String method = 'pick'}) {
    final target = channel ?? channels.last;
    return messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall(method, arguments)),
      (_) {},
    );
  }

  Future<void> pick(int index, {MethodChannel? channel}) =>
      emit({'index': index, 'revision': revision}, channel: channel);
}
