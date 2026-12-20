import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'hosts_state.dart';
import 'native_chat_follow.dart';
import 'native_session_bridge.dart';

final nativeSessionBridgeProvider = Provider<NativeSessionBridge>((ref) {
  final bridge = NativeSessionBridge();
  ref.onDispose(() => unawaited(bridge.dispose()));
  return bridge;
});

final nativeSessionBindingsProvider = Provider<NativeSessionBindings>((ref) => NativeSessionBindings());

typedef NativeChatFollowKey = ({
  DshClient client,
  HostRef host,
  String sessionId,
  int binding,
  String baseUri,
  String? hostHeader,
  String? cookie,
});

final nativeChatFollowProvider = Provider.autoDispose.family<NativeChatFollow, NativeChatFollowKey>((ref, key) {
  final follow = NativeChatFollow(
    bridge: ref.read(nativeSessionBridgeProvider),
    client: key.client,
    sessionId: key.sessionId,
    binding: key.binding,
    host: key.baseUri,
    hostHeader: key.hostHeader,
    cookie: key.cookie,
  );
  ref.onDispose(() => unawaited(follow.close()));
  return follow;
});

/// Process-level circuit for repeated native follow failures on distinct chats.
class NativeSessionFallbackCircuit {
  static final _sessionIds = <String>{};
  static final _connectionKeys = <String>{};
  static var _open = false;

  static bool get open => _open;

  static void record(String sessionId) {
    if (_open) return;
    _sessionIds.add(sessionId);
    if (_sessionIds.length + _connectionKeys.length < 3) return;
    _open = true;
    debugPrint('Native session fallback circuit opened');
  }

  static void recordConnection(int lifetime, int generation) {
    if (_open) return;
    _connectionKeys.add('$lifetime:$generation');
    if (_sessionIds.length + _connectionKeys.length < 3) return;
    _open = true;
    debugPrint('Native session fallback circuit opened');
  }

  @visibleForTesting
  static void reset() {
    _sessionIds.clear();
    _connectionKeys.clear();
    _open = false;
  }
}
