import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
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
