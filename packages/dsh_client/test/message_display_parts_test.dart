import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

Message _assistantMessage(List<Part> parts, {String id = 'm1'}) => Message(
  id: id,
  role: MessageRole.assistant,
  parts: parts,
  source: const MessageSource('model', {'kind': 'model', 'model': 'm-test'}),
);

Message _userMessage(List<Part> parts, {String id = 'u1', String kind = 'user'}) => Message(
  id: id,
  role: MessageRole.user,
  parts: parts,
  source: MessageSource(kind, {'kind': kind, if (kind == 'user') 'rpcId': 'req-1'}),
);

void main() {
  final image = const ImageAttachment(attachmentId: 'img-1', mediaType: 'image/png', name: 'a.png');
  final file = const FileAttachment(attachmentId: 'file-1', name: 'a.txt', bytes: 12);
  final call1 = const ToolCallPart(id: 'c1', name: 'read', arguments: '{"path":"a"}');
  final call2 = const ToolCallPart(id: 'c2', name: 'write', arguments: '{"path":"b"}');

  group('MessageDisplayParts.fromLayout', () {
    test('verifies every tag and groups all part kinds in one pass', () {
      final message = _assistantMessage([
        const TextPart('he'),
        const ReasoningPart('think '),
        ImagePart(image),
        FilePart(file),
        call1,
        const UnknownPart('future-block', {'type': 'future-block'}),
        const TextPart('llo'),
        const ReasoningPart('more'),
        call2,
      ]);

      final grouped = MessageDisplayParts.fromLayout(message, 'trifcxtrc');
      expect(grouped, isNotNull);
      expect(grouped!.text, 'hello');
      expect(grouped.reasoning, 'think more');
      expect(grouped.images, hasLength(1));
      expect(identical(grouped.images.single, image), isTrue);
      expect(grouped.files, hasLength(1));
      expect(identical(grouped.files.single, file), isTrue);
      expect(grouped.toolCalls, hasLength(2));
      expect(identical(grouped.toolCalls[0], call1), isTrue);
      expect(identical(grouped.toolCalls[1], call2), isTrue);
      expect(() => grouped.images.add(image), throwsUnsupportedError);
      expect(() => grouped.files.add(file), throwsUnsupportedError);
      expect(() => grouped.toolCalls.add(call1), throwsUnsupportedError);
    });

    test('handles single text, single reasoning, and empty parts', () {
      final single = _assistantMessage(const [TextPart('only'), ReasoningPart('why')]);
      final grouped = MessageDisplayParts.fromLayout(single, 'tr')!;
      expect(grouped.text, 'only');
      expect(grouped.reasoning, 'why');
      expect(grouped.images, isEmpty);
      expect(grouped.files, isEmpty);
      expect(grouped.toolCalls, isEmpty);

      final empty = MessageDisplayParts.fromLayout(_assistantMessage(const []), '');
      expect(empty, isNotNull);
      expect(empty!.text, '');
      expect(empty.reasoning, '');
      expect(empty.images, isEmpty);
      expect(empty.files, isEmpty);
      expect(empty.toolCalls, isEmpty);
    });

    test('returns null on length or tag mismatch', () {
      final message = _assistantMessage([
        const TextPart('a'),
        const ReasoningPart('b'),
        ImagePart(image),
        FilePart(file),
        call1,
        const UnknownPart('u', {'type': 'u'}),
      ]);

      for (final bad in [
        '',
        'trifc',
        'trifcxx',
        'xrifcx',
        'ttifcx',
        'trcfcx',
        'trifxx',
        'trifct',
        'trifcr',
        'TRIFCX',
        'trifc中',
      ]) {
        expect(MessageDisplayParts.fromLayout(message, bad), isNull, reason: 'layout="$bad"');
      }
    });
  });

  group('event displayParts accessors', () {
    final time = DateTime.fromMillisecondsSinceEpoch(1760000000000, isUtc: true);

    test('fromJson leaves displayParts null', () {
      final user = SessionLogEvent.fromJson({
        'seq': 1,
        'time': 1760000000001,
        'type': 'user/message',
        'data': {
          'id': 'u1',
          'role': 'user',
          'content': [
            {'type': 'text', 'text': 'hi'},
          ],
          'source': {'kind': 'user'},
          'displayParts': {'text': 'spoofed'},
        },
      }) as UserMessageEvent;
      expect(user.displayParts, isNull);

      final assistant = SessionLogEvent.fromJson({
        'seq': 2,
        'time': 1760000000002,
        'type': 'assistant/message',
        'data': {
          'turn': 1,
          'step': 1,
          'message': {
            'id': 'm2',
            'role': 'assistant',
            'content': [
              {'type': 'text', 'text': 'reply'},
            ],
            'source': {'kind': 'model'},
          },
          'displayParts': {'text': 'spoofed'},
        },
      }) as AssistantMessageEvent;
      expect(assistant.displayParts, isNull);
    });

    test('withDisplayParts returns same event type and withDisplay preserves it', () {
      final userMsg = _userMessage(const [TextPart('hi')]);
      final userParts = MessageDisplayParts.fromLayout(userMsg, 't')!;
      final userEvent = UserMessageEvent(1, time, const {'k': 'v'}, message: userMsg);
      final userAttached = userEvent.withDisplayParts(userParts);
      expect(userAttached, isA<UserMessageEvent>());
      expect(userAttached.seq, 1);
      expect(userAttached.time, time);
      expect(userAttached.data, const {'k': 'v'});
      expect(identical(userAttached.message, userMsg), isTrue);
      expect(identical(userAttached.displayParts, userParts), isTrue);

      final assistantMsg = _assistantMessage(const [TextPart('ans')]);
      final assistantParts = MessageDisplayParts.fromLayout(assistantMsg, 't')!;
      const usage = TokenUsage(inputTokens: 1, outputTokens: 2);
      final display = (time: time, screenLine: true, isFinalAnswer: true);
      final assistantEvent = AssistantMessageEvent(
        2,
        time,
        const {'a': 1},
        turn: 3,
        step: 4,
        message: assistantMsg,
        usage: usage,
        interrupted: true,
      );
      final withParts = assistantEvent.withDisplayParts(assistantParts);
      expect(withParts, isA<AssistantMessageEvent>());
      expect(withParts.turn, 3);
      expect(withParts.step, 4);
      expect(identical(withParts.usage, usage), isTrue);
      expect(withParts.interrupted, isTrue);
      expect(identical(withParts.displayParts, assistantParts), isTrue);

      final withBoth = withParts.withDisplay(display);
      expect(withBoth, isA<AssistantMessageEvent>());
      expect(withBoth.display, display);
      expect(identical(withBoth.displayParts, assistantParts), isTrue);
    });
  });

  group('ChatTranscript fold with displayParts', () {
    final time = DateTime.fromMillisecondsSinceEpoch(1760000000000, isUtc: true);

    test('prefers displayParts for user, assistant, and tool rows', () {
      final userOverride = MessageDisplayParts(
        text: 'from-parts-user',
        reasoning: '',
        images: [image],
        files: [file],
        toolCalls: const [],
      );
      final assistantOverride = MessageDisplayParts(
        text: 'from-parts-assistant',
        reasoning: 'from-parts-reasoning',
        images: const [],
        files: const [],
        toolCalls: [call1],
      );
      final toolOnlyOverride = MessageDisplayParts(
        text: '',
        reasoning: '',
        images: const [],
        files: const [],
        toolCalls: [call2],
      );

      final transcript = ChatTranscript();
      transcript.apply(
        UserMessageEvent(
          1,
          time,
          const {},
          message: _userMessage(const [TextPart('raw-user')]),
        ).withDisplayParts(userOverride),
      );
      transcript.apply(
        AssistantMessageEvent(
          2,
          time,
          const {},
          turn: 1,
          step: 1,
          message: _assistantMessage(const [TextPart('raw-assistant')]),
        ).withDisplayParts(assistantOverride),
      );
      transcript.apply(
        AssistantMessageEvent(
          3,
          time,
          const {},
          turn: 1,
          step: 2,
          message: _assistantMessage(const []),
        ).withDisplayParts(toolOnlyOverride),
      );

      final items = transcript.items;
      expect(items, hasLength(4));

      final userItem = items[0] as UserChatItem;
      expect(userItem.text, 'from-parts-user');
      expect(identical(userItem.images.single, image), isTrue);
      expect(identical(userItem.files.single, file), isTrue);

      final assistantItem = items[1] as AssistantChatItem;
      expect(assistantItem.text, 'from-parts-assistant');
      expect(assistantItem.reasoning, 'from-parts-reasoning');

      final firstTool = items[2] as ToolChatItem;
      expect(firstTool.callId, 'c1');
      expect(firstTool.name, 'read');
      expect(firstTool.arguments, '{"path":"a"}');

      final secondTool = items[3] as ToolChatItem;
      expect(secondTool.callId, 'c2');
      expect(secondTool.name, 'write');
      expect(secondTool.arguments, '{"path":"b"}');
    });

    test('falls back to original message parts when displayParts is absent', () {
      final transcript = ChatTranscript();
      transcript.apply(
        UserMessageEvent(
          1,
          time,
          const {},
          message: _userMessage([const TextPart('plain'), ImagePart(image), FilePart(file)]),
        ),
      );
      transcript.apply(
        AssistantMessageEvent(
          2,
          time,
          const {},
          turn: 1,
          step: 1,
          message: _assistantMessage([const TextPart('reply'), const ReasoningPart('note'), call1]),
        ),
      );

      final items = transcript.items;
      expect(items, hasLength(3));
      final userItem = items[0] as UserChatItem;
      expect(userItem.text, 'plain');
      expect(identical(userItem.images.single, image), isTrue);
      expect(identical(userItem.files.single, file), isTrue);

      final assistantItem = items[1] as AssistantChatItem;
      expect(assistantItem.text, 'reply');
      expect(assistantItem.reasoning, 'note');

      final toolItem = items[2] as ToolChatItem;
      expect(toolItem.callId, 'c1');
    });
  });
}
