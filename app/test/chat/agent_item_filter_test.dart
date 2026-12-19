import 'package:dsh_app/ui/chat/agent_item_filter.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

typedef Event = Map<String, Object?>;

Event _user(int seq, String text) => {
  'type': 'user.message',
  'id': 'u$seq',
  'anchor': 'u$seq',
  'seq': seq,
  'time': seq,
  'source': 'user',
  'text': text,
  'blocks': <Object?>[],
};

Event _assistant(int seq, String text, String attempt) => {
  'type': 'assistant.message',
  'attemptId': attempt,
  'seq': seq,
  'anchor': 'm$seq',
  'time': seq,
  'canonical': true,
  'blocks': [
    {'type': 'text', 'text': text},
  ],
};

Event _delta(String attempt, String text) => {
  'type': 'assistant.delta',
  'attemptId': attempt,
  'delta': {'kind': 'text', 'text': text},
};

List<Event> _history({required bool withEmpty, int turns = 120}) => [
  for (var i = 0; i < turns; i++) ...[
    _user(i * 2 + 1, 'question $i'),
    _assistant(i * 2 + 2, withEmpty && i % 5 == 0 ? (i % 10 == 0 ? '' : '   ') : 'answer $i', 'a$i'),
  ],
];

List<Event> _liveEvents({required bool withEmpty, required bool emptyDraft, int turns = 120}) => [
  ..._history(withEmpty: withEmpty, turns: turns),
  {'type': 'assistant.attempt.start', 'attemptId': 'live', 'turn': turns + 1, 'step': 1, 'time': 9000},
  if (!emptyDraft) _delta('live', 'draft'),
];

AgentItemsView _view(AgentTranscript transcript) => transcript.items as AgentItemsView;

bool _hidden(ChatItem item, {required bool fluid}) =>
    item is AssistantChatItem &&
    item.text.trim().isEmpty &&
    item.reasoning.trim().isEmpty &&
    !item.interrupted &&
    !(fluid && item.streaming);

List<ChatItem> _visible(List<ChatItem> items, {required bool fluid}) => [
  for (final item in items)
    if (!_hidden(item, fluid: fluid)) item,
];

void _expectRows(List<ChatItem> actual, List<ChatItem> expected) {
  expect(actual.length, expected.length);
  for (var i = 0; i < expected.length; i++) {
    expect(actual[i], same(expected[i]), reason: 'row $i should keep its identity');
  }
}

void _checkLongHistory({required bool withEmpty}) {
  final transcript = AgentTranscript()..reset(_liveEvents(withEmpty: withEmpty, emptyDraft: false));
  final source = _view(transcript);
  final hiddenBefore = source.where((item) => _hidden(item, fluid: false)).length;
  expect(hiddenBefore, withEmpty ? 24 : 0);

  final filter = AgentItemFilter();
  final shown = filter.project(source, fluid: false);
  expect(filter.debugChecks, source.length);
  _expectRows(shown, _visible(source, fluid: false));
  expect(identical(shown, source), !withEmpty);
  if (!withEmpty) {
    expect(shown, same(source));
  }
  expect((shown.last as AssistantChatItem).text, 'draft');

  final again = filter.project(source, fluid: false);
  expect(filter.debugChecks, 0);
  expect(again, same(shown));

  expect(agentUnchangedPrefix(source, source), source.length);
  expect(agentUnchangedPrefix(shown, shown), shown.length);

  final originalLast = source.last;
  var expectedText = 'draft';
  var previousSource = source;
  var previousShown = shown;
  for (var i = 0; i < 8; i++) {
    expectedText += '$i';
    transcript.apply([_delta('live', '$i')]);
    final nextSource = _view(transcript);
    expect(identical(nextSource, previousSource), isFalse);
    expect(nextSource.length, source.length);
    expect((nextSource.last as AssistantChatItem).text, expectedText);

    final nextShown = filter.project(nextSource, fluid: false);
    expect(filter.debugChecks, lessThanOrEqualTo(2));
    expect(filter.debugChecks, greaterThan(0));
    _expectRows(nextShown, _visible(nextSource, fluid: false));
    expect(nextShown.last, same(nextSource.last));
    expect(previousShown.last, isNot(same(nextShown.last)));

    expect(agentUnchangedPrefix(previousSource, nextSource), source.length - 1);
    expect(agentUnchangedPrefix(nextSource, previousSource), source.length - 1);
    expect(agentUnchangedPrefix(previousShown, nextShown), shown.length - 1);
    expect(agentUnchangedPrefix(nextShown, previousShown), shown.length - 1);

    previousSource = nextSource;
    previousShown = nextShown;
  }

  // The first snapshots were never rewritten by later projects.
  expect(source.length, 241);
  expect(source.last, same(originalLast));
  expect((source.last as AssistantChatItem).text, 'draft');
  expect(shown.last, same(originalLast));
  expect(shown.length, 241 - hiddenBefore);
  expect(previousShown.last, isNot(same(originalLast)));

  // A structural change gives a new base: prefix cannot be proven and the
  // filter must rebuild fully instead of reusing the old indices.
  final beforeStructural = previousShown;
  final beforeStructuralSource = previousSource;
  transcript.apply([_user(10000, 'new steer')]);
  final afterView = _view(transcript);
  expect(afterView.length, source.length + 1);
  expect(agentUnchangedPrefix(beforeStructuralSource, afterView), isNull);
  final afterShown = filter.project(afterView, fluid: false);
  expect(filter.debugChecks, afterView.length);
  _expectRows(afterShown, _visible(afterView, fluid: false));
  expect(afterShown.length, beforeStructural.length + 1);
  expect(beforeStructural.length, shown.length);
  expect(beforeStructural.last, same(beforeStructuralSource.last));
  expect((beforeStructural.last as AssistantChatItem).text, 'draft01234567');
  expect(agentUnchangedPrefix(beforeStructural, afterShown), isNull);
}

void main() {
  test('long history without empty assistant rows reuses the source on tail updates', () {
    _checkLongHistory(withEmpty: false);
  });

  test('long history with historical empty assistant rows stays cheap on tail updates', () {
    _checkLongHistory(withEmpty: true);
  });

  test('fluid switches keep empty streaming drafts and preserve empty-to-visible updates', () {
    final transcript = AgentTranscript()..reset(_liveEvents(withEmpty: true, emptyDraft: true));
    final source = _view(transcript);
    expect(source.length, 241);
    expect((source.last as AssistantChatItem).streaming, isTrue);
    expect((source.last as AssistantChatItem).text, '');

    final filter = AgentItemFilter();
    final solid = filter.project(source, fluid: false);
    expect(filter.debugChecks, source.length);
    _expectRows(solid, _visible(source, fluid: false));
    expect(solid.any((item) => identical(item, source.last)), isFalse);
    expect(solid.length, 216);

    final fluid = filter.project(source, fluid: true);
    expect(filter.debugChecks, source.length);
    _expectRows(fluid, _visible(source, fluid: true));
    expect(fluid.last, same(source.last));
    expect(fluid.length, solid.length + 1);
    expect(solid.any((item) => identical(item, source.last)), isFalse);
    expect(solid.length, 216);

    final solidAgain = filter.project(source, fluid: false);
    expect(filter.debugChecks, source.length);
    _expectRows(solidAgain, _visible(source, fluid: false));
    expect(solidAgain.any((item) => identical(item, source.last)), isFalse);
    expect((source.last as AssistantChatItem).text, '');

    // The empty streaming draft turns visible without rebuilding the history.
    transcript.apply([_delta('live', 'now visible')]);
    final visibleSource = _view(transcript);
    final visible = filter.project(visibleSource, fluid: false);
    expect(filter.debugChecks, lessThanOrEqualTo(2));
    _expectRows(visible, _visible(visibleSource, fluid: false));
    expect(visible.length, solidAgain.length + 1);
    expect(visible.last, same(visibleSource.last));
    expect((visible.last as AssistantChatItem).text, 'now visible');
    expect(solidAgain.length, 216);
    expect((source.last as AssistantChatItem).text, '');
  });

  test('session switches and empty-to-nonempty snapshots rebuild instead of reusing indices', () {
    final first = AgentTranscript()..reset(const []);
    final emptyView = _view(first);
    expect(emptyView.length, 0);
    final filter = AgentItemFilter();
    final emptyShown = filter.project(emptyView, fluid: false);
    expect(filter.debugChecks, 0);
    expect(emptyShown, same(emptyView));
    expect(agentUnchangedPrefix(emptyView, emptyView), 0);

    first.apply([_user(1, 'hello')]);
    final oneView = _view(first);
    expect(oneView.length, 1);
    expect(agentUnchangedPrefix(emptyView, oneView), isNull);
    final oneShown = filter.project(oneView, fluid: false);
    expect(filter.debugChecks, 1);
    expect(oneShown, same(oneView));
    expect(emptyShown, isEmpty);

    final other = AgentTranscript()..reset(_liveEvents(withEmpty: true, emptyDraft: false));
    final otherView = _view(other);
    final otherShown = filter.project(otherView, fluid: false);
    expect(filter.debugChecks, otherView.length);
    _expectRows(otherShown, _visible(otherView, fluid: false));
    expect(otherShown.length, otherView.length - 24);
    expect(oneShown.length, 1);
    expect((oneShown.single as UserChatItem).text, 'hello');
    expect(agentUnchangedPrefix(oneView, otherView), isNull);
    expect(agentUnchangedPrefix(oneShown, otherShown), isNull);

    final oneAgain = filter.project(oneView, fluid: false);
    expect(filter.debugChecks, 1);
    expect(oneAgain, same(oneView));
    expect(otherShown.length, otherView.length - 24);
    expect((otherShown.last as AssistantChatItem).text, 'draft');
    expect(agentUnchangedPrefix(otherShown, otherShown), otherShown.length);
  });

  test('plain item lists keep full-scan filtering and original list reuse', () {
    final transcript = AgentTranscript()..reset(_liveEvents(withEmpty: true, emptyDraft: false, turns: 8));
    final plain = List<ChatItem>.of(transcript.items);
    final filter = AgentItemFilter();
    final filtered = filter.project(plain, fluid: false);
    expect(filter.debugChecks, plain.length);
    expect(filtered, isNot(same(plain)));
    _expectRows(filtered, _visible(plain, fluid: false));

    final filteredAgain = filter.project(plain, fluid: false);
    expect(filter.debugChecks, plain.length);
    expect(filteredAgain, isNot(same(plain)));
    _expectRows(filteredAgain, _visible(plain, fluid: false));
    expect(filtered.length, plain.length - 2);

    final cleanTranscript = AgentTranscript()..reset(_liveEvents(withEmpty: false, emptyDraft: false, turns: 8));
    final clean = List<ChatItem>.of(cleanTranscript.items);
    final cleanFiltered = filter.project(clean, fluid: false);
    expect(filter.debugChecks, clean.length);
    expect(cleanFiltered, same(clean));

    final liveTranscript = AgentTranscript()..reset(_liveEvents(withEmpty: false, emptyDraft: true, turns: 8));
    final live = List<ChatItem>.of(liveTranscript.items);
    final solid = filter.project(live, fluid: false);
    expect(filter.debugChecks, live.length);
    expect(solid.any((item) => identical(item, live.last)), isFalse);
    final fluid = filter.project(live, fluid: true);
    expect(filter.debugChecks, live.length);
    expect(fluid, same(live));
    expect(fluid.last, same(live.last));

    expect(agentUnchangedPrefix(plain, plain), plain.length);
    expect(agentUnchangedPrefix(plain, List<ChatItem>.of(plain)), isNull);
  });
}
