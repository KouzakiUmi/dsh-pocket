import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/state/hive_private_chat.dart';
import 'package:dsh_app/state/hive_state.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  final time = DateTime(2026, 12, 18, 11, 15);
  final pending = PendingPrompt(requestId: 'mine', text: 'check status', time: time);
  UserChatItem user(String id) =>
      UserChatItem(requestId: id, seq: 1, text: 'check status', time: time, images: const [], files: const []);
  const draft = AssistantChatItem(id: 'draft', text: 'partial', reasoning: '', streaming: true);
  final reply = AssistantChatItem(
    id: 'a',
    text: 'done',
    reasoning: 'not in room',
    time: time.add(const Duration(seconds: 1)),
  );

  test('private exchange ignores old history and matches local IDs even after leaving the chat', () {
    final visit = PrivateExchange('r', 'pc/codex');
    expect(visit.update([user('old'), reply], [], running: false), isEmpty);
    expect(visit.update([], [pending], running: false), isEmpty);
    final sent = visit.update([user('mine'), draft], [], running: true, accepting: false).single;
    expect((sent.room, sent.from, sent.to.single, sent.text), ('r', HiveCell.you, 'pc/codex', 'check status'));
    expect(sent.time, time.millisecondsSinceEpoch);
    expect(sent.id, startsWith('private:'));
    expect(visit.update([user('mine'), draft], [], running: true), isEmpty);
    final received = visit.update([user('mine'), reply], [], running: false, accepting: false).single;
    expect((received.from, received.to.single, received.text), ('pc/codex', HiveCell.you, 'done'));
    expect(received.time, greaterThan(sent.time));
    expect(visit.waiting, isFalse);
    expect(visit.update([user('mine'), reply], [], running: false), isEmpty);
    expect(visit.update([user('other'), reply], [pending], running: false, accepting: false), isEmpty);
  });

  test('an unrelated turn does not become a private reply', () {
    final visit = PrivateExchange('r', 'pc/codex');
    visit.update([], [pending], running: false);
    expect(visit.update([user('mine')], [], running: true), hasLength(1));
    expect(visit.update([user('mine'), user('elsewhere'), reply], [], running: false), isEmpty);
    expect(visit.waiting, isFalse);
  });
}
