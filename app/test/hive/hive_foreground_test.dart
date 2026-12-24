import 'dart:async';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hive_private_chat.dart';
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/notify_state.dart' show appForegroundProvider;
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/notify/chat_alert_host.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _Local extends LocalConnectionController {
  _Local(this.connection);
  final HostConnection connection;
  @override
  Future<HostConnection?> build() async => connection;
}

class _Watch extends Fake implements HiveWatch {
  int refreshes = 0;
  @override
  Future<bool> start() async => true;
  @override
  HiveHostView get view => HiveHostView.empty;
  @override
  Stream<HiveHostView> get changes => const Stream.empty();
  @override
  void refresh({Duration timeout = const Duration(seconds: 8)}) => refreshes++;
}

class _RoomChat extends ChatController {
  _RoomChat(super.sessionId);
  int reads = 0;
  @override
  ChatState build() => const ChatState(running: true, loading: false);
  @override
  Future<bool> resync() async {
    reads++;
    state = const ChatState(loading: false);
    return true;
  }
}

void main() {
  testWidgets('one refresh per visible Host after hidden, including a room covered by its member', (tester) async {
    SharedPreferences.setMockInitialValues({});
    final watch = _Watch();
    final client = DshClient(DshConnection(Uri.parse('http://127.0.0.1:9')));
    addTearDown(client.close);
    final connection = HostConnection(client: client, isLocal: true);
    final container = ProviderContainer(
      overrides: [
        localConnectionProvider.overrideWith(() => _Local(connection)),
        activeConnectionProvider.overrideWithValue(AsyncData(connection)),
        hiveWatchProvider(client).overrideWithValue(watch),
        hostDisabledAgentBackendsProvider(HostRef.local).overrideWith((_) async => {}),
      ],
    );
    container.listen(hiveNearProvider, (_, _) {});
    container.listen(hiveNearProvider, (_, _) {});
    await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChatAlertHost()));
    await tester.pump();
    container.read(hiveNearProvider);
    final change = tester.binding.handleAppLifecycleStateChanged;
    change(AppLifecycleState.inactive);
    change(AppLifecycleState.resumed);
    expect(watch.refreshes, 0);
    void returnFromBackground() {
      change(AppLifecycleState.inactive);
      change(AppLifecycleState.hidden);
      change(AppLifecycleState.paused);
      change(AppLifecycleState.hidden);
      change(AppLifecycleState.inactive);
      change(AppLifecycleState.resumed);
    }

    returnFromBackground();
    expect(watch.refreshes, 1);
    await tester.pumpWidget(const SizedBox.shrink());
    container.dispose();
    returnFromBackground();
    expect(watch.refreshes, 1);
    await tester.pump();
  });

  testWidgets('a room DSH conversation recovers once and stops on dismissal', (tester) async {
    SharedPreferences.setMockInitialValues({});
    final chat = _RoomChat('s');
    final container = ProviderContainer(overrides: [chatProvider('s').overrideWith(() => chat)]);
    addTearDown(container.dispose);
    container.read(currentSessionProvider.notifier).select('s');
    final dismissed = Completer<void>();
    container
        .read(hivePrivateChatProvider('r').notifier)
        .follow(
          const HiveCell(id: 'dsh', device: 0, agent: 'dsh', name: 'DSH', session: 'dsh/s'),
          HostRef.local,
          dismissed.future,
        );
    final foreground = container.read(appForegroundProvider.notifier);
    foreground.set(false);
    foreground.set(true);
    await tester.pump();
    expect(chat.reads, 1);
    expect(container.read(chatProvider('s')).running, isFalse);
    dismissed.complete();
    await tester.pump();
    foreground.set(false);
    foreground.set(true);
    await tester.pump(Duration.zero);
    expect(chat.reads, 1);
  });
}
