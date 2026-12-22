import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Capture the same view-local channels used by the live composer.
class ComposerViews {
  final _bus = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final models = <MethodChannel, Map>{};
  bool fail = false;
  int _event = 0;

  bool create(Map args) {
    final type = args['viewType'];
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
      expect(create(args), isTrue, reason: '${args['viewType']}');
      return args['id'];
    });
    addTearDown(() => _bus.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  MethodChannel channel(String mode) => models.keys.lastWhere((c) => models[c]!['mode'] == mode);
  Map model(String mode) => models[channel(mode)]!;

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
