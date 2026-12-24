// Room-only display of the person's direct conversations. These rows live in
// this app process, never in the room log, relay, or prompts sent to agents.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'agent_backend_state.dart';
import 'chat_state.dart';
import 'hive_state.dart';
import 'hosts_state.dart';
import 'notify_state.dart' show appForegroundProvider;
import 'sessions_state.dart';

final hivePrivateChatProvider = NotifierProvider.family<HivePrivateChat, List<HiveEvent>, String>(HivePrivateChat.new);

/// Match a local send to its confirmed user row. Do not replay previous
/// private history, injected messages, drafts, or unrelated later turns.
class PrivateExchange {
  PrivateExchange(this.room, this.cell);

  final String room;
  final String cell;
  final _sent = <String, PendingPrompt>{};
  String? _waiting;
  int _lastSize = -1;
  bool _pending = false;
  bool get waiting => _waiting != null || _sent.isNotEmpty;

  List<HiveEvent> update(
    List<ChatItem> items,
    Iterable<PendingPrompt> pending, {
    required bool running,
    bool accepting = true,
  }) {
    final hadPending = _pending;
    _pending = pending.isNotEmpty;
    for (final prompt in pending) {
      if (accepting && !prompt.failed && prompt.sourceKind == 'user' && prompt.text.trim().isNotEmpty) {
        _sent[prompt.requestId] = prompt;
      }
    }
    if (!waiting || (running && items.length == _lastSize && hadPending == _pending)) return const [];
    final events = <HiveEvent>[];
    if (_sent.isNotEmpty && (items.length != _lastSize || !running || pending.isEmpty)) {
      for (final row in items.reversed.whereType<UserChatItem>()) {
        final prompt = _sent.remove(row.requestId);
        if (prompt == null) continue;
        events.add(
          HiveEvent(
            id: 'private:$room:$cell:${prompt.requestId}:user',
            room: room,
            time: prompt.time.millisecondsSinceEpoch,
            kind: HiveEventKind.say,
            from: HiveCell.you,
            to: [cell],
            text: prompt.text,
          ),
        );
        if (_sent.isEmpty) break;
      }
      if (events.isNotEmpty) _waiting = events.first.id;
    }
    _lastSize = items.length;
    if (!running && pending.isEmpty) {
      _sent.clear();
      if (_waiting != null) {
        final user = items.lastIndexWhere((item) => item is UserChatItem);
        if (user >= 0) {
          final prompt = items[user] as UserChatItem;
          final id = 'private:$room:$cell:${prompt.requestId}:user';
          if (id == _waiting) {
            final reply = items
                .skip(user + 1)
                .whereType<AssistantChatItem>()
                .where((item) => !item.streaming && !item.interrupted && item.text.trim().isNotEmpty)
                .lastOrNull;
            if (reply != null) {
              events.add(
                HiveEvent(
                  id: '$id:reply',
                  room: room,
                  time: (reply.time ?? DateTime.now()).millisecondsSinceEpoch,
                  kind: HiveEventKind.say,
                  from: cell,
                  to: const [HiveCell.you],
                  text: reply.text,
                ),
              );
              _waiting = null;
            }
          } else {
            _waiting = null;
          }
        }
      }
    }
    return events;
  }
}

class HivePrivateChat extends Notifier<List<HiveEvent>> {
  HivePrivateChat(this.room);
  final String room;

  @override
  List<HiveEvent> build() => const [];

  /// Only the route opened by tapping this member can begin a private exchange.
  /// Let an already-sent prompt finish if the person returns to the room early.
  void follow(HiveCell member, HostRef host, Future<void> dismissed) {
    final exchange = PrivateExchange(room, member.id);
    final container = ref.container;
    final close = <void Function()>[];
    var accepting = true;
    var closed = false;
    Timer? expiry;
    void stop() {
      if (closed) return;
      closed = true;
      expiry?.cancel();
      for (final cancel in close) {
        cancel();
      }
    }

    close.add(ref.onDispose(stop));
    void take(List<ChatItem> items, Iterable<PendingPrompt> pending, bool running) {
      if (closed || !ref.mounted) return;
      final added = exchange.update(items, pending, running: running, accepting: accepting);
      if (added.isNotEmpty) {
        final byId = {
          for (final event in [...state, ...added]) event.id: event,
        };
        state = byId.values.skip(byId.length > 200 ? byId.length - 200 : 0).toList(growable: false);
      }
      if (!accepting && !exchange.waiting) stop();
    }

    close.add(
      container.listen(activeHostProvider, (_, current) {
        if (current != host) stop();
      }).close,
    );
    var session = member.session?.split('/').skip(1).join('/');
    if (member.agent == 'dsh') {
      void observe(String id) {
        session = id;
        close.add(
          container.listen(chatProvider(id), (_, next) {
            if (!next.loading && !next.syncing && !next.streamLost) take(next.items, next.pending, next.running);
          }).close,
        );
      }

      // Room tasks can finish without any further push. Only recover the
      // member being viewed, never a different conversation on this Host.
      close.add(
        container.listen(appForegroundProvider, (previous, visible) {
          if (previous != false || !visible) return;
          scheduleMicrotask(() {
            final id = session;
            if (closed ||
                !accepting ||
                id == null ||
                container.read(currentSessionProvider) != id ||
                !container.read(appForegroundProvider)) {
              return;
            }
            final current = container.read(chatProvider(id));
            if (current.syncing && !current.streamLost || current.loading || current.resyncing) return;
            unawaited(container.read(chatProvider(id).notifier).resync());
          });
        }).close,
      );
      if (session != null) observe(session!);
      close.add(
        container.listen(currentSessionProvider, (_, id) {
          if (session == null && id != null) {
            observe(id);
          } else if (session != null && id != session) {
            stop();
          }
        }).close,
      );
    } else {
      close.add(
        container.listen(agentChatProvider, (_, next) {
          if (next.backendId != member.agent || (session != null && next.sessionId != session)) {
            stop();
            return;
          }
          session ??= next.sessionId;
          if (next.connected && !next.loading) take(next.items, [?next.pending], next.running);
        }).close,
      );
    }
    unawaited(
      dismissed.whenComplete(() {
        accepting = false;
        if (closed) return;
        if (!exchange.waiting) {
          stop();
        } else {
          expiry = Timer(const Duration(minutes: 30), stop);
        }
      }),
    );
  }
}
