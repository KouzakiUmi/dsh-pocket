import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/chat_rows_cache.dart';
import 'package:dsh_app/ui/chat/media/media_paths.dart';
import 'package:dsh_app/ui/share/share_content.dart';
import 'package:dsh_app/ui/share/share_panel.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';
import 'support/sample_chat.dart' show user;

void main() {
  const original = AssistantChatItem(id: 'a4', seq: 4, turn: 7, step: 2, rowKey: 'm7.2', text: 'new', reasoning: '');
  const earlier = AssistantChatItem(id: 'a2', seq: 2, turn: 7, step: 2, rowKey: 'm7.2', text: 'old', reasoning: '');
  const current = AssistantChatItem(
    id: 'a4',
    seq: 4,
    turn: 7,
    step: 2,
    text: 'new',
    reasoning: 'thought',
    isFinalAnswer: true,
    screenLine: true,
  );
  final initial = ChatState(items: [user(3, 'my question'), original], loading: false);
  final updated = ChatState(
    items: [user(1, 'earlier question'), earlier, user(3, 'my question'), current],
    loading: false,
  );

  test('a shared reply follows the event when an older step takes the widget key', () {
    final card = shareContentForReply(updated, original, tools: false);
    expect(card.blocks.whereType<ShareQuestion>().single.text, 'my question');
    final answer = card.blocks.whereType<ShareAnswer>().single;
    expect((answer.markdown, answer.turn), ('new', 7));
    expect(initialSelection(updated.items, original), {'u3', 'a4'});
    expect(initialSelection([earlier], original), isEmpty);
    expect(replyImageTurn(current), 7);
    final trimmed = replyWithText(current, 'shorter');
    expect((trimmed.turn, trimmed.step, trimmed.screenLine), (7, 2, true));
    const legacy = AssistantChatItem(id: 'a1', rowKey: 'm5.1', text: '', reasoning: '');
    expect(replyImageTurn(legacy), 5);
  });

  test('folded reasoning and reply keep the same turn without a shared row key', () {
    final rows = deriveRows(
      items: [
        user(2, 'my question'),
        const ToolChatItem(seq: 3, callId: 'call', name: 'read', arguments: '{}', status: ToolStatus.succeeded),
        current,
      ],
      turns: [
        TurnTrace(
          turn: 7,
          startSeq: 1,
          endSeq: 5,
          start: DateTime(2026),
          end: DateTime(2026, 1, 2),
          endReason: const TurnEndReason('completed'),
          spans: const [],
        ),
      ],
      foldTurns: true,
    );
    final process = rows.whereType<TurnProcessRow>().single;
    final reasoning = process.rows.whereType<AssistantRow>().single.item;
    final answer = rows.whereType<AssistantRow>().single.item;
    expect((reasoning.turn, reasoning.step, reasoning.reasoning), (7, 2, 'thought'));
    expect((answer.turn, answer.step, answer.text, answer.screenLine), (7, 2, 'new', true));
  });

  test('an unchanged draft body picks up its turn and step after a refresh', () {
    final cache = ChatRowsCache();
    AssistantChatItem render(int? turn, int? step) {
      final draft = AssistantChatItem(
        id: 'dattempt',
        text: 'draft',
        reasoning: '',
        streaming: true,
        turn: turn,
        step: step,
      );
      final rows = cache.update(ChatState(items: [draft], running: true), foldTurns: false);
      return rows.whereType<AssistantRow>().single.item;
    }

    expect(render(null, null).turn, isNull);
    expect(render(7, 1).turn, 7);
    expect(render(7, 2).step, 2);
  });

  testWidgets('a picker opened before history arrives keeps the chosen reply', (tester) async {
    final controller = FakeChatController('s1', initial);
    late WidgetRef ref;
    await tester.pumpWidget(
      ProviderScope(
        overrides: [chatProvider.overrideWith2((id) => controller)],
        child: Consumer(
          builder: (_, value, _) {
            ref = value;
            return const SizedBox();
          },
        ),
      ),
    );
    final model = SharePanelModel(
      subject: const ConversationSubject(sessionId: 's1', reply: original),
      ref: ref,
      clock: DateTime.now,
    );
    addTearDown(model.dispose);
    final choices = model.shareable;
    expect(model.keys, {'u3', 'm7.2'});
    controller.emit(updated);
    model.chatChanged();
    expect(model.anchor, same(current));
    expect(model.keys, {'u3', 'a4'});
    model.pick({'m7.2'}, items: choices);
    expect(model.keys, {'a4'});
    expect(model.card!.blocks.whereType<ShareAnswer>().single.markdown, 'new');
    controller.emit(initial);
    expect(model.keys, {'m7.2'});
  });
}
