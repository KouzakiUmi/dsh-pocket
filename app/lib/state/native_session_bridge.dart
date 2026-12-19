import 'dart:async';

import 'package:flutter/services.dart';

/// Passive native session transport. Disabled by default and not wired to chat.
class NativeSessionBridge {
  NativeSessionBridge({MethodChannel? channel}) : _channel = channel ?? const MethodChannel('dsh/native/session') {
    _channel.setMethodCallHandler(_onMethod);
  }

  static const enabled = bool.fromEnvironment('DSH_NATIVE_SESSION');

  final MethodChannel _channel;
  final _published = StreamController<NativeSessionPublished>.broadcast();
  final _authRequired = StreamController<int>.broadcast();
  final _stopped = StreamController<NativeSessionStopped>.broadcast();
  var _generation = 0;
  var _disposed = false;

  Stream<NativeSessionPublished> get published => _published.stream;
  Stream<int> get authRequired => _authRequired.stream;
  Stream<NativeSessionStopped> get stopped => _stopped.stream;

  Future<int> open({required String host, String? cookie, required String session}) async {
    final result = await _invoke('open', {'host': host, 'cookie': ?cookie, 'session': session});
    return _updateGeneration(result);
  }

  Future<void> close(String session) => _invoke('close', {'session': session});

  Future<void> background() => _invoke('background');

  Future<void> foreground() => _invoke('foreground');

  Future<void> resume(String cookie) => _invoke('resume', {'cookie': cookie});

  Future<void> dispose() async {
    if (_disposed) return;
    _disposed = true;
    try {
      await _channel.invokeMethod<Object?>('dispose');
    } finally {
      _channel.setMethodCallHandler(null);
      await _published.close();
      await _authRequired.close();
      await _stopped.close();
    }
  }

  Future<Map<String, Object?>> stats() async {
    final result = await _invoke('stats');
    if (result is Map) _updateGeneration(result);
    return Map<String, Object?>.from(result as Map);
  }

  Future<Object?> _invoke(String method, [Map<String, Object?>? args]) {
    if (_disposed) throw StateError('NativeSessionBridge is disposed');
    return _channel.invokeMethod<Object?>(method, args);
  }

  int _updateGeneration(Object? result) {
    if (result is Map && result['generation'] is num) {
      _generation = (result['generation'] as num).toInt();
    }
    return _generation;
  }

  Future<Object?> _onMethod(MethodCall call) async {
    final args = call.arguments;
    if (_disposed || args is! Map || args['generation'] is! num) return null;
    if ((args['generation'] as num).toInt() != _generation) return null;
    switch (call.method) {
      case 'published':
        final session = args['session'];
        final cursor = args['cursor'];
        if (session is String && cursor is int) {
          _published.add(NativeSessionPublished(session, cursor));
        }
      case 'authRequired':
        _authRequired.add(_generation);
      case 'stopped':
        final session = args['session'];
        final reason = args['reason'];
        if (session is String && reason is String) {
          _stopped.add(NativeSessionStopped(session, reason));
        }
    }
    return null;
  }
}

class NativeSessionPublished {
  const NativeSessionPublished(this.session, this.cursor);

  final String session;
  final int cursor;
}

class NativeSessionStopped {
  const NativeSessionStopped(this.session, this.reason);

  final String session;
  final String reason;
}
