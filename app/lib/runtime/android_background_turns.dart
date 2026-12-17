import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../state/agent_backend_state.dart';
import '../state/android_features.dart';
import '../state/connection_state.dart';
import '../state/hosts_state.dart';
import '../state/phone_state.dart';
import '../state/ui_mode_state.dart';
import 'phone_session_lifecycle.dart';
import 'runtime_state.dart';

/// How often the live list is read again while agent work is held: the only
/// way a turn nobody watches any more is seen to end. Idle, nothing is asked.
const agentLivePollInterval = Duration(seconds: 30);

/// The local external-agent sessions known to be working, from two sources:
/// the chat on screen, which sees its own session live, and the Host's live
/// list (`agentBackends(only: [])`, which detects nothing and starts nothing).
///
/// Neither alone is enough. A session detached for a new chat, another
/// backend or another Host keeps its turn on the Host, where the chat no
/// longer looks; the live list still names it. And a snapshot taken before a
/// completion the chat already saw must not resurrect the key: what the chat
/// observes always wins over a list read.
class AgentLiveWorkTracker {
  final _keys = <String>{};
  var _pendingChat = false;
  String? _chatKey;
  var _chatWitness = false;

  /// Work worth holding the phone awake for: any session known busy, or a
  /// message on its way into a chat that has no session yet.
  bool get busy => _keys.isNotEmpty || _pendingChat;

  /// For tests and diagnostics: the sessions held as working.
  Set<String> get keys => Set.unmodifiable(_keys);

  /// The chat's own report. [key] is its conversation (`null`: a new chat or
  /// nothing local), [busy] that a turn runs or waits for input in it,
  /// [attached] that its session is adopted (its transcript is the Host's
  /// own events, not a stale memory), [connected] the channel's state.
  void observeChat({required String? key, required bool busy, required bool attached, required bool connected}) {
    _chatKey = key;
    // First-hand only while the events still arrive: a dropped socket turns
    // the transcript into the same kind of hearsay the live list is.
    _chatWitness = attached && connected;
    _pendingChat = busy && key == null;
    if (!busy) {
      // Idle in an adopted session is a completion seen first-hand; nothing
      // a snapshot says about it is newer. A dropped socket proves nothing.
      if (key != null && _chatWitness) _keys.remove(key);
      return;
    }
    if (key != null) _keys.add(key);
  }

  /// A fresh read of the Host's live sessions. Busy is `running` or
  /// `requires-action`; a turn ended or a session gone drops its key. While
  /// the chat witnesses its own session that key is exempt: a list read can
  /// only be the older word for it, neither adding it back nor dropping it.
  void applyLive(Iterable<({String key, String status})> sessions) {
    final busyKeys = {
      for (final session in sessions)
        if (session.status == 'running' || session.status == 'requires-action') session.key,
    };
    final exempt = _chatWitness ? _chatKey : null;
    _keys.removeWhere((key) => !busyKeys.contains(key) && key != exempt);
    for (final key in busyKeys) {
      if (key != exempt) _keys.add(key);
    }
  }
}

/// The local agent chat's own work, as the tracker consumes it:
/// (key, busy, attached, connected); key null when nothing local is on
/// screen, which a remote Host or no backend selected also maps to.
typedef _AgentChatWork = (String?, bool, bool, bool);

// Agent sessions use a different channel from DSH's mux. The Host keeps a
// detached turn running, so local work is the chat's own report plus the
// Host's live list, never just the conversation on screen. Do not open a
// native conversation on a web launch.
final _localAgentChat = Provider.autoDispose<_AgentChatWork>((ref) {
  if (!ref.watch(activeHostProvider).isLocal) return (null, false, false, false);
  final mode = ref.watch(uiModeProvider);
  if (!mode.loaded || (mode.web && !ref.exists(agentChatProvider))) return (null, false, false, false);
  final backend = ref.watch(activeAgentBackendProvider);
  if (backend == null) return (null, false, false, false);
  return ref.watch(
    agentChatProvider.select(
      (view) => view.backendId != backend
          ? (null, false, false, false)
          : (
              view.conversationKey,
              view.pending != null || (view.started && view.running),
              view.session != null,
              view.connected,
            ),
    ),
  );
});

/// Report live local turns to Android for DshService WakeLock gating and optional background protection.
final androidBackgroundTurnsProvider = Provider.autoDispose<void>((ref) {
  if (ref.watch(operatingSystemProvider) != 'android') return;
  // A local parked screen or in-flight local reply can outlive selecting another host in the shell.
  ref.watch(_phoneSessionLifecycleProvider);
  final client = ref.watch(localConnectionProvider.select((value) => value.value?.client));
  if (client == null) return;
  final bridge = ref.watch(runtimeBridgeProvider);
  var isLocal = ref.read(activeHostProvider).isLocal;

  Future<void> reportTurn(bool running) async {
    try {
      await bridge.setTurnRunning(running);
    } on MissingPluginException {
      // An older native host.
    } on PlatformException {
      // Without this signal, the native enhancement stays idle.
    }
  }

  Future<void> reportLocalWork(bool running) async {
    try {
      await bridge.setLocalWorkRunning(running);
    } on MissingPluginException {
      // An older native host.
    } on PlatformException {
      // Without this signal, the native enhancement stays idle.
    }
  }

  final mux = client.mux;
  MuxGeneration? generation;
  final running = <String>{};
  Set<String>? touched;
  final tracker = AgentLiveWorkTracker();
  Timer? livePoll;
  var reportedTurn = false;
  var reportedLocalWork = false;

  // One live-list read at a time; a trigger during one runs again after it,
  // so what applies is never older than what asked for it.
  var liveReading = false;
  var liveDirty = false;
  var liveFailures = 0;
  late final void Function() publish;

  Future<void> readLive() async {
    liveReading = true;
    final expected = mux.generation;
    try {
      final snapshot = await client.agentBackends(only: const []);
      if (ref.mounted && !liveDirty && identical(expected, mux.generation)) {
        liveFailures = 0;
        tracker.applyLive(snapshot.live.map((session) => (key: session.key, status: session.status)));
      }
    } on Exception {
      // A temporary outage is not a completion. Don't hold a wake lock
      // indefinitely for detached sessions if the endpoint stays unavailable.
      if (ref.mounted && !liveDirty && identical(expected, mux.generation) && ++liveFailures >= 3) {
        tracker.applyLive(const []);
      }
    } finally {
      liveReading = false;
    }
    if (!ref.mounted) return;
    // Also after a failure: a busy poll re-arms here, never silently stopping.
    publish();
    if (liveDirty) {
      liveDirty = false;
      unawaited(readLive());
    }
  }

  void refreshLive() {
    if (!ref.mounted) return;
    if (liveReading) {
      liveDirty = true;
      return;
    }
    liveDirty = false;
    unawaited(readLive());
  }

  publish = () {
    final hasWork = running.isNotEmpty || tracker.busy;
    if (reportedLocalWork != hasWork) {
      reportedLocalWork = hasWork;
      unawaited(reportLocalWork(hasWork));
    }
    // While agent work is held the live list is read again every so often:
    // the end of a detached turn reaches us no other way. Nothing is asked
    // while idle, and never at chat-event frequency.
    if (tracker.busy && !liveReading) {
      livePoll ??= Timer(agentLivePollInterval, () {
        livePoll = null;
        if (!liveReading) refreshLive();
      });
    } else {
      livePoll?.cancel();
      livePoll = null;
    }
    // Don't change eligibility for optional audio/location protection.
    final nextTurn = isLocal && running.isNotEmpty;
    if (reportedTurn != nextTurn) {
      reportedTurn = nextTurn;
      unawaited(reportTurn(nextTurn));
    }
  };

  Future<void> snapshot(MuxGeneration expected, Set<String> changes) async {
    try {
      final sessions = await client.listSessions();
      if (!ref.mounted || !identical(mux.generation, expected) || !identical(touched, changes)) return;
      running.addAll(sessions.where((s) => s.running && !changes.contains(s.sessionId)).map((s) => s.sessionId));
      publish();
    } on DshException {
      // Keep only live edges if the initial snapshot could not be read.
    } finally {
      if (identical(touched, changes)) touched = null;
    }
  }

  void refreshSnapshot() {
    final current = mux.generation;
    if (current == null) return;
    final changes = <String>{};
    touched = changes;
    unawaited(snapshot(current, changes));
  }

  void syncGeneration() {
    final current = mux.generation;
    if (identical(current, generation)) return;
    generation = current;
    running.clear();
    touched = null;
    publish();
    if (current != null) {
      refreshSnapshot();
      // A restarted Host has no agent sessions left; a reconnected one may
      // still run them. Either way the live list is the only answer.
      refreshLive();
    }
  }

  ref.listen<bool>(activeHostProvider.select((host) => host.isLocal), (_, next) {
    if (isLocal == next) return;
    isLocal = next;
    publish();
    if (isLocal) {
      refreshSnapshot();
      // Back on the local Host: agent sessions detached while away may
      // still be at work there.
      refreshLive();
    }
  });

  ref.listen<_AgentChatWork>(_localAgentChat, (previous, next) {
    final (key, busy, attached, connected) = next;
    if (busy && previous?.$2 != true) liveFailures = 0;
    tracker.observeChat(key: key, busy: busy, attached: attached, connected: connected);
    publish();
    // The conversation goes quiet or another takes the screen: a turn that
    // ended while nobody watched, or one still running in a detached
    // session, is only visible in the live list.
    final wasBusy = previous != null && previous.$2;
    final abandoned = previous != null && previous.$1 != null && previous.$1 != key;
    if ((wasBusy && !busy) || abandoned) refreshLive();
  }, fireImmediately: true);

  final states = mux.states.listen((_) => syncGeneration());
  final events = mux.hostEventReceipts.listen((receipt) {
    if (!receipt.provenance.current) return;
    syncGeneration();
    final (id, active) = switch (receipt.event) {
      SessionStatusEvent(:final sessionId, :final running) => (sessionId, running),
      SessionRemovedEvent(:final sessionId) => (sessionId, false),
      _ => (null, false),
    };
    if (id == null) return;
    touched?.add(id);
    if (active) {
      running.add(id);
    } else {
      running.remove(id);
    }
    publish();
  });
  ref.onDispose(() {
    livePoll?.cancel();
    unawaited(events.cancel());
    unawaited(states.cancel());
    if (reportedTurn) unawaited(reportTurn(false));
    if (reportedLocalWork) unawaited(reportLocalWork(false));
  });
  // The first generation sync also reads the live list; a mux that connects
  // later fires it again through the states listener.
  syncGeneration();
});

/// Consume only deletion receipts from the current local mux, including when background audio is off.
final _phoneSessionLifecycleProvider = Provider.autoDispose<void>((ref) {
  final client = ref.watch(localConnectionProvider.select((value) => value.value?.client));
  if (client == null) return;
  final channel = ref.watch(phoneChannelProvider);
  Future<void> signal(int launch, String session, bool removed) async {
    try {
      if (removed) {
        await channel.localSessionRemoved(launch, session);
      } else {
        await channel.localTurnStarted(launch, session);
      }
    } on MissingPluginException {
      // An older native host has no parked displays.
    } on PlatformException {
      // The native idle timer remains armed.
    }
  }

  ref.onDispose(
    observePhoneSessionLifecycle(client.mux, () async => (await channel.status()).callerCapability?.launch, signal),
  );
});
