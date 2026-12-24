// A voice call pinned to one already-connected external-agent conversation.
// Opening the call never starts, attaches or wakes a session: the person can
// only speak into the live conversation that was on screen when they tapped.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/widgets.dart' show BuildContext, ModalRoute;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../ui/speech/voice_call_page.dart' show openVoiceCall;
import '../speech_settings.dart' show callSettingsProvider;
import 'voice_call.dart';

/// Everything that makes one call's conversation unique. A same-named or
/// same-id session on another Host, connection generation, backend or controller
/// is deliberately not interchangeable with this one.
class AgentCallBinding {
  const AgentCallBinding({
    required this.host,
    required this.backendId,
    required this.sessionKey,
    required this.sessionId,
    required this.controller,
    required this.connection,
    required this.generation,
    required this.conversation,
    required this.title,
  });

  final HostRef host;
  final String backendId;
  final String sessionKey;
  final String sessionId;
  final AgentChatController controller;
  final HostConnection connection;
  final MuxGeneration generation;
  final int conversation;
  final String title;

  bool matches(ProviderContainer container) {
    final connection = container.read(activeConnectionProvider).asData?.value;
    final view = container.read(agentChatProvider);
    return container.read(activeHostProvider) == host &&
        container.read(activeAgentBackendProvider) == backendId &&
        identical(connection, this.connection) &&
        identical(this.connection.client.mux.generation, generation) &&
        identical(container.read(agentChatProvider.notifier), controller) &&
        view.connected &&
        view.conversation == conversation &&
        view.backendId == backendId &&
        view.session?.backendId == backendId &&
        view.session?.key == sessionKey &&
        view.session?.sessionId == sessionId;
  }

  /// Idle and safe for a new utterance. In particular, do not let a spoken
  /// message queue behind, steer, wake or replace work already in flight.
  bool canSend(ProviderContainer container) {
    if (!matches(container)) return false;
    final view = container.read(agentChatProvider);
    return view.started &&
        !view.opening &&
        !view.waking &&
        !view.loading &&
        !view.stopping &&
        !view.running &&
        view.pending == null &&
        controller.liveTurn == null &&
        view.transcript.queued.isEmpty &&
        view.approvals.isEmpty &&
        view.questions.isEmpty;
  }
}

/// The conversation currently safe to call, or null. This is read-only: it
/// never asks the controller to attach, wake or create anything.
AgentCallBinding? bindAgentCall(ProviderContainer container) {
  final connection = container.read(activeConnectionProvider).asData?.value;
  final generation = connection?.client.mux.generation;
  if (connection == null || generation == null) return null;
  final controller = container.read(agentChatProvider.notifier);
  final view = container.read(agentChatProvider);
  final backend = container.read(activeAgentBackendProvider);
  final session = view.session;
  if (backend == null ||
      backend != view.backendId ||
      session == null ||
      session.backendId != backend ||
      session.key.isEmpty ||
      session.sessionId.isEmpty) {
    return null;
  }
  final binding = AgentCallBinding(
    host: container.read(activeHostProvider),
    backendId: backend,
    sessionKey: session.key,
    sessionId: session.sessionId,
    controller: controller,
    connection: connection,
    generation: generation,
    conversation: view.conversation,
    title: view.title?.trim().isNotEmpty == true ? view.title!.trim() : appL10n.commonNewChat,
  );
  return binding.canSend(container) ? binding : null;
}

/// Gives the microphone back to dictation's stop first, then rechecks every
/// piece of the binding. A callback retained across that await cannot open a
/// call on whatever conversation happens to be on screen afterwards.
Future<AgentCallConversation?> prepareAgentCall(
  ProviderContainer container, {
  required Future<void> Function() cancelDictation,
  AgentCallBinding? expected,
}) async {
  AgentCallBinding? binding;
  try {
    binding = expected ?? bindAgentCall(container);
    if (binding == null || !binding.canSend(container)) return null;
  } catch (_) {
    return null;
  }
  try {
    await cancelDictation();
  } catch (_) {
    return null;
  }
  try {
    if (!binding.canSend(container)) return null;
  } catch (_) {
    return null;
  }
  return AgentCallConversation(container, binding);
}

/// Opens the normal voice-call page over the pinned Agent conversation.
Future<void> openAgentCall(
  BuildContext context, {
  required Future<void> Function() cancelDictation,
  AgentCallBinding? expected,
}) async {
  final container = ProviderScope.containerOf(context, listen: false);
  final call = await prepareAgentCall(container, cancelDictation: cancelDictation, expected: expected);
  if (call == null) return;
  if (!context.mounted ||
      ModalRoute.isCurrentOf(context) == false ||
      !container.read(callSettingsProvider).showInChatHeader ||
      !call._binding.canSend(container)) {
    call.dispose();
    return;
  }
  try {
    await openVoiceCall(context, title: call.title, conversation: call, returnToChat: call.returnToChat);
  } finally {
    call.dispose();
  }
}

/// The call's view of one Agent chat. It only follows replies that appear
/// after its own accepted send, and it never answers an approval or question.
class AgentCallConversation implements CallConversation {
  AgentCallConversation(this._container, this._binding) {
    _listen();
  }

  final ProviderContainer _container;
  final AgentCallBinding _binding;
  final _replies = StreamController<CallReply>.broadcast();
  final _leave = Completer<void>();
  Future<void> get returnToChat => _leave.future;
  ProviderSubscription<AgentChatView>? _sub;
  String? _requestId;
  bool _retired = false;
  bool _tracking = false;
  bool _sending = false;
  bool _sawRunning = false;
  bool _disposed = false;
  String _last = '';
  AgentTurnTarget? _ownedTurn;
  Timer? _idle;

  String get title => _binding.title;

  @override
  Stream<CallReply> get replies => _replies.stream;

  @override
  bool get waiting {
    final view = _current();
    return view != null && (view.approvals.isNotEmpty || view.questions.isNotEmpty);
  }

  AgentChatView? _current() {
    if (_disposed || _retired || !_binding.matches(_container)) {
      _retire();
      return null;
    }
    return _container.read(agentChatProvider);
  }

  void _listen() {
    if (_disposed || _sub != null) return;
    _sub = _container.listen<AgentChatView>(agentChatProvider, (_, next) {
      if (!_binding.matches(_container)) {
        _retire();
        return;
      }
      // Only the chat has the real Agent approval and question cards. Give
      // control back to the user there without sending an answer or a stop.
      if (next.approvals.isNotEmpty || next.questions.isNotEmpty) {
        if (!_leave.isCompleted) _leave.complete();
        return;
      }
      _changed(next);
    });
  }

  void _closeSubscription() {
    final sub = _sub;
    _sub = null;
    sub?.close();
  }

  @override
  Future<bool> send(String text) async {
    if (_disposed || _retired || _leave.isCompleted || _sending || _tracking) return false;
    final view = _current();
    if (view == null || !_binding.canSend(_container)) return false;
    _sending = true;
    _requestId = null;
    _tracking = true;
    _sawRunning = false;
    _ownedTurn = null;
    _last = '';
    _idle?.cancel();
    _listen();
    var ok = false;
    try {
      ok = await _binding.controller.sendCallTurn(text, (id) => _requestId = id);
    } catch (_) {
      ok = false;
    } finally {
      _sending = false;
    }
    if (!ok) {
      _tracking = false;
      return false;
    }
    // The send may have completed after a switch or after hang-up. Its late
    // success must not start following the replacement conversation.
    if (_disposed || _retired || !_binding.matches(_container)) {
      _retire();
      return false;
    }
    if (_tracking) {
      _changed(_container.read(agentChatProvider));
    }
    if (_tracking) {
      _idle?.cancel();
      _idle = Timer(const Duration(seconds: 90), () {
        if (_tracking && !_sawRunning) _done();
      });
    }
    return true;
  }

  void _changed(AgentChatView state) {
    if (!_tracking || _sending || _leave.isCompleted || _requestId == null) return;
    // Don't claim whichever client happened to start work next. Only the
    // server echo of our own message authorizes reading or interrupting it.
    final items = state.items;
    final start = items.lastIndexWhere((item) => item is UserChatItem);
    if (start < 0 || (items[start] as UserChatItem).requestId != _requestId) {
      if (_sawRunning) _done();
      return;
    }
    final turn = _binding.controller.liveTurn;
    if (_ownedTurn case final owned? when turn != null && turn != owned) {
      // Our turn ended and another took its place without an observed idle
      // edge. Finish ours; never read or stop the replacement's work.
      _done();
      return;
    }
    if (state.running && !_sawRunning) _ownedTurn = turn;
    if (state.running) _sawRunning = true;
    final steps = [
      for (final item in items.skip(start + 1))
        if (item is AssistantChatItem && item.text.trim().isNotEmpty) item.text.trim(),
    ];
    final text = steps.join('\n');
    if (text != _last) {
      _last = text;
      if (!_replies.isClosed) _replies.add(CallReply(text, done: false));
    }
    if ((_sawRunning || steps.isNotEmpty) && !state.running) _done();
  }

  void _done() {
    if (!_tracking) return;
    _tracking = false;
    _idle?.cancel();
    _idle = null;
    if (!_replies.isClosed) _replies.add(CallReply(_last, done: true));
  }

  @override
  Future<void> interrupt() async {
    if (_disposed || !_tracking) return;
    final view = _current();
    if (view == null || !_sawRunning || !view.running) return;
    final owned = _ownedTurn;
    // Without the exact active-turn target there is no safe way to distinguish
    // our turn from somebody else's. Leave it running rather than stop it.
    if (owned == null || _binding.controller.liveTurn != owned || view.stopping || waiting) return;
    _tracking = false;
    _idle?.cancel();
    _idle = null;
    await _binding.controller.stop();
  }

  void _retire() {
    if (!_leave.isCompleted) _leave.complete();
    _retired = true;
    _tracking = false;
    _sending = false;
    _ownedTurn = null;
    _idle?.cancel();
    _idle = null;
    _closeSubscription();
  }

  @override
  void dispose() {
    if (_disposed) return;
    _disposed = true;
    _retire();
    unawaited(_replies.close());
  }
}
