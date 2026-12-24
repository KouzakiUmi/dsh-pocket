import 'dart:async';

import 'package:dsh_app/speech/call/agent_call.dart';
import 'package:dsh_app/speech/call/voice_call.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

class _Mux extends DshMux {
  _Mux(super.carrier);

  MuxGeneration? current = const MuxGeneration(1, 'agent-call-client', '/tmp');

  @override
  MuxGeneration? get generation => current;

  @override
  Stream<DshConnectionState> get states => const Stream.empty();
}

class _Client extends DshClient {
  _Client() : super(DshConnection(Uri.parse('http://127.0.0.1:9')));

  late final testMux = _Mux(carrier);

  @override
  DshMux get mux => testMux;
}

class _Host extends ActiveHostController {
  _Host(this.initial);

  final HostRef initial;

  @override
  HostRef build() => initial;

  void switchTo(HostRef next) => state = next;
}

AgentLiveSession _session({String id = 's1', AgentTurnTarget? turn}) => AgentLiveSession(
  key: 'claude/$id',
  backendId: 'claude',
  sessionId: id,
  cwd: '/work',
  status: turn == null ? 'idle' : 'running',
  turn: turn,
);

AgentTranscript _history() => AgentTranscript()
  ..reset([
    {
      'type': 'assistant.message',
      'attemptId': 'old',
      'seq': 1,
      'blocks': [
        {'type': 'text', 'text': 'old reply'},
      ],
    },
  ]);

AgentTranscript _running({String text = 'new reply', String request = 'call-1'}) => _history()
  ..apply([
    {'type': 'turn.start', 'turn': 1, 'time': 2},
    {'type': 'user.message', 'id': request, 'text': 'hello', 'seq': 2},
    {'type': 'assistant.attempt.start', 'attemptId': 'new', 'turn': 1, 'step': 1, 'time': 3},
    {
      'type': 'assistant.delta',
      'attemptId': 'new',
      'time': 4,
      'delta': {'kind': 'text', 'text': text},
    },
  ]);

AgentTranscript _finished({String text = 'new reply'}) => _history()
  ..apply([
    {'type': 'turn.start', 'turn': 1, 'time': 2},
    {'type': 'user.message', 'id': 'call-1', 'text': 'hello', 'seq': 2},
    {
      'type': 'assistant.message',
      'attemptId': 'new',
      'seq': 3,
      'turn': 1,
      'step': 1,
      'time': 4,
      'blocks': [
        {'type': 'text', 'text': text},
      ],
    },
    {
      'type': 'turn.end',
      'turn': 1,
      'time': 5,
      'reason': {'kind': 'completed'},
    },
  ]);

AgentChatView _view({
  AgentTranscript? transcript,
  AgentLiveSession? session,
  bool connected = true,
  int conversation = 0,
}) => AgentChatView(
  backendId: 'claude',
  transcript: transcript ?? _history(),
  session: session ?? _session(),
  connected: connected,
  conversation: conversation,
);

class _Chat extends AgentChatController {
  _Chat(this.initial);

  final AgentChatView initial;
  final sent = <String>[];
  final stopped = <String?>[];
  var answers = 0;

  @override
  AgentChatView build() {
    ref.keepAlive();
    return initial;
  }

  void emit(AgentChatView next) => state = next;

  @override
  AgentTurnTarget? get liveTurn => state.session?.turn;

  @override
  Future<bool> sendCallTurn(String text, void Function(String) onRequest) async {
    onRequest('call-1');
    sent.add(text);
    return true;
  }

  @override
  Future<void> stop() async {
    stopped.add(state.session?.key);
  }

  @override
  Future<void> answer(UserQuestionRequest request, List<QuestionAnswer> answers) async {
    this.answers++;
  }
}

class _Rig {
  _Rig({AgentChatView? initial}) : chat = _Chat(initial ?? _view()) {
    container = ProviderContainer(
      overrides: [
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWithValue(
          AsyncData<HostConnection?>(HostConnection(client: client, isLocal: true)),
        ),
        activeAgentBackendProvider.overrideWithValue('claude'),
        agentChatProvider.overrideWith(() => chat),
      ],
    );
  }

  final host = _Host(HostRef.local);
  final client = _Client();
  final _Chat chat;
  late final ProviderContainer container;

  AgentCallConversation call() => AgentCallConversation(container, bindAgentCall(container)!);

  Future<void> close() async {
    container.dispose();
    await client.close();
  }
}

Future<void> _drain() => Future<void>.delayed(Duration.zero);

void main() {
  late _Rig rig;

  setUp(() => rig = _Rig());
  tearDown(() => rig.close());

  test('a call sends once and reads only the new reply, in order', () async {
    final call = rig.call();
    final replies = <CallReply>[];
    final sub = call.replies.listen(replies.add);
    addTearDown(sub.cancel);
    addTearDown(call.dispose);

    expect(await call.send('hello'), isTrue);
    expect(rig.chat.sent, ['hello']);

    rig.chat.emit(
      _view(
        transcript: _running(text: 'checking'),
        session: _session(turn: const (instanceId: 'inst-1', turnToken: 7)),
      ),
    );
    await _drain();
    expect(replies.map((r) => (r.text, r.done)), [('checking', false)]);

    rig.chat.emit(
      _view(
        transcript: _running(text: 'checking files'),
        session: _session(turn: const (instanceId: 'inst-1', turnToken: 7)),
      ),
    );
    await _drain();
    expect(replies.last.text, 'checking files');

    rig.chat.emit(_view(transcript: _finished(text: 'checked files')));
    await _drain();
    expect(replies.last.text, 'checked files');
    expect(replies.last.done, isTrue);
    expect(replies.any((r) => r.text.contains('old reply')), isFalse);
  });

  test('switching conversations retires the call; switching back does not revive it', () async {
    final call = rig.call();
    final replies = <CallReply>[];
    final sub = call.replies.listen(replies.add);
    addTearDown(sub.cancel);
    addTearDown(call.dispose);
    expect(await call.send('hello'), isTrue);

    rig.chat.emit(
      _view(
        transcript: _finished(text: 'other session reply'),
        session: _session(id: 's2'),
        conversation: 1,
      ),
    );
    await _drain();
    expect(replies, isEmpty);
    expect(await call.send('wrong session'), isFalse);
    await call.interrupt();
    expect(rig.chat.sent, ['hello']);
    expect(rig.chat.stopped, isEmpty);

    rig.chat.emit(_view(transcript: _finished(text: 'late old callback')));
    await _drain();
    expect(replies, isEmpty);
  });

  test('a same-id session on another controller is not this call', () async {
    final binding = bindAgentCall(rig.container)!;
    final other = _Rig();
    addTearDown(other.close);
    final call = AgentCallConversation(other.container, binding);
    addTearDown(call.dispose);

    expect(await call.send('wrong controller'), isFalse);
    await call.interrupt();
    expect(other.chat.sent, isEmpty);
    expect(other.chat.stopped, isEmpty);
    expect(rig.chat.sent, isEmpty);
  });

  test('a retained entry callback rechecks the binding after dictation stops', () async {
    final gate = Completer<void>();
    final pending = prepareAgentCall(
      rig.container,
      cancelDictation: () => gate.future,
      expected: bindAgentCall(rig.container),
    );
    rig.chat.emit(
      _view(
        transcript: _history(),
        session: _session(id: 's2'),
        conversation: 1,
      ),
    );
    gate.complete();

    expect(await pending, isNull);
    expect(rig.chat.sent, isEmpty);
  });

  test('a retained entry callback cannot cross a mux generation', () async {
    final gate = Completer<void>();
    final pending = prepareAgentCall(
      rig.container,
      cancelDictation: () => gate.future,
      expected: bindAgentCall(rig.container),
    );
    rig.client.testMux.current = const MuxGeneration(2, 'agent-call-client', '/tmp');
    gate.complete();

    expect(await pending, isNull);
  });

  test('a retained entry callback cannot cross to another Host', () async {
    final gate = Completer<void>();
    final pending = prepareAgentCall(
      rig.container,
      cancelDictation: () => gate.future,
      expected: bindAgentCall(rig.container),
    );
    rig.host.switchTo(const HostRef.ssh('another-host'));
    gate.complete();

    expect(await pending, isNull);
  });

  test('hang-up releases the subscription and never stops the Agent turn', () async {
    final call = rig.call();
    final replies = <CallReply>[];
    final sub = call.replies.listen(replies.add);
    addTearDown(sub.cancel);
    expect(await call.send('hello'), isTrue);
    rig.chat.emit(
      _view(
        transcript: _running(text: 'before hang-up'),
        session: _session(turn: const (instanceId: 'inst-1', turnToken: 7)),
      ),
    );
    await _drain();
    final heard = replies.length;

    call.dispose();
    rig.chat.emit(_view(transcript: _finished(text: 'after hang-up')));
    await _drain();
    await call.interrupt();
    expect(replies, hasLength(heard));
    expect(rig.chat.stopped, isEmpty);
  });

  test('busy work and unanswered approvals or questions are never interjected or answered', () async {
    final call = rig.call();
    addTearDown(call.dispose);
    const turn = (instanceId: 'inst-1', turnToken: 7);
    rig.chat.emit(
      _view(
        transcript: _running(),
        session: _session(turn: turn),
      ),
    );
    expect(await call.send('queue this'), isFalse);

    rig.chat.emit(
      _view(
        transcript: AgentTranscript()
          ..reset([
            {
              'type': 'question.request',
              'request': {
                'requestId': 'q1',
                'questions': [
                  {'question': 'Which one?'},
                ],
              },
            },
          ]),
      ),
    );
    expect(call.waiting, isTrue);
    await call.returnToChat.timeout(const Duration(seconds: 1));
    expect(await call.send('Which one?'), isFalse);

    rig.chat.emit(
      _view(
        transcript: AgentTranscript()
          ..reset([
            {
              'type': 'permission.request',
              'request': {'requestId': 'a1', 'toolName': 'bash'},
            },
          ]),
      ),
    );
    expect(call.waiting, isTrue);
    expect(await call.send('allow it'), isFalse);
    expect(rig.chat.sent, isEmpty);
    expect(rig.chat.answers, 0);
  });

  test('interrupt stops only the exact turn that followed the call send', () async {
    final call = rig.call();
    addTearDown(call.dispose);
    const owned = (instanceId: 'inst-1', turnToken: 7);
    expect(await call.send('hello'), isTrue);
    rig.chat.emit(
      _view(
        transcript: _running(),
        session: _session(turn: owned),
      ),
    );
    await _drain();
    await call.interrupt();
    expect(rig.chat.stopped, ['claude/s1']);

    rig.chat.emit(_view());
    final replacement = rig.call();
    addTearDown(replacement.dispose);
    expect(await replacement.send('hello again'), isTrue);
    rig.chat.emit(
      _view(
        transcript: _running(),
        session: _session(turn: owned),
      ),
    );
    await _drain();
    rig.chat.emit(
      _view(
        transcript: _running(text: 'replacement turn'),
        session: _session(turn: const (instanceId: 'inst-1', turnToken: 8)),
      ),
    );
    await _drain();
    await replacement.interrupt();
    expect(rig.chat.stopped, ['claude/s1']);
  });

  test('a competing turn cannot be read or stopped even in the same conversation', () async {
    final call = rig.call();
    addTearDown(call.dispose);
    final replies = <CallReply>[];
    final sub = call.replies.listen(replies.add);
    addTearDown(sub.cancel);
    expect(await call.send('hello'), isTrue);
    rig.chat.emit(
      _view(
        transcript: _running(request: 'other-client'),
        session: _session(turn: const (instanceId: 'other', turnToken: 99)),
      ),
    );
    await _drain();
    await call.interrupt();
    expect(replies, isEmpty);
    expect(rig.chat.stopped, isEmpty);
  });

  test('reopening the same session does not revive a pinned call', () async {
    final call = rig.call();
    addTearDown(call.dispose);
    rig.chat.emit(_view(conversation: 2));
    expect(await call.send('wrong selection'), isFalse);
    expect(rig.chat.sent, isEmpty);
  });

  test('an asleep or disconnected conversation is not callable', () {
    // Bind the live fixture first so the notifier is mounted before state changes.
    expect(bindAgentCall(rig.container), isNotNull);
    rig.chat.emit(AgentChatView(backendId: 'claude', saved: (sessionId: 's1', cwd: '/work', title: 'asleep')));
    expect(bindAgentCall(rig.container), isNull);

    rig.chat.emit(_view(connected: false));
    expect(bindAgentCall(rig.container), isNull);
    expect(rig.chat.sent, isEmpty);
  });
}
