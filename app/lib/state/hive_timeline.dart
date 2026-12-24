// Local-only timeline for a hive room: the room's own events, private-chat
// events for this room, and direct member-to-member messages between people
// in this room. Nothing here writes or forwards to the room or the Host.

import 'hive_state.dart';

/// Events shown for [room], oldest first. Ties keep their original order.
///
/// Includes:
/// - [model]'s own events for this room (`event.room == room.id`);
/// - [privateEvents] whose id starts with `private:` and whose room is this
///   room;
/// - direct member messages from [model.events] (`event.room == null`) whose
///   sender and recipients are all in this room, sent after the room existed.
///
/// Original room events are shown as they are. Events from other rooms,
/// outsiders, anything before the room was created, and exact duplicates are
/// excluded. Inputs are never modified.
List<HiveEvent> roomTimeline(HiveModel model, HiveRoom room, List<HiveEvent> privateEvents) {
  final members = <String>{HiveCell.you, ...room.cells.values};
  final createdAt = room.log.all.firstOrNull?.time ?? room.view.records.firstOrNull?.time;

  bool afterRoomCreated(HiveEvent event) => createdAt == null || event.time >= createdAt;
  bool isMemberMessage(HiveEvent event) =>
      members.contains(event.from) && event.to.isNotEmpty && event.to.every(members.contains);

  final merged = <HiveEvent>[];
  var ordered = true;
  final seen = <String>{};
  void add(HiveEvent event) {
    final identity =
        '${event.id}\u0000${event.time}\u0000${event.kind.index}\u0000'
        '${event.from}\u0000${event.to.join(',')}\u0000${event.room}';
    if (!seen.add(identity)) return;
    if (merged.isNotEmpty && merged.last.time > event.time) ordered = false;
    merged.add(event);
  }

  for (final event in model.events) {
    if (event.room == room.id) {
      // The room's own events stay visible as before.
      add(event);
    } else if (event.room == null && afterRoomCreated(event) && isMemberMessage(event)) {
      add(event);
    }
  }
  for (final event in privateEvents) {
    if (!event.id.startsWith('private:') || event.room != room.id) continue;
    if (!afterRoomCreated(event) || !isMemberMessage(event)) continue;
    add(event);
  }

  if (ordered) return merged;
  // Stable sort by time: equal timestamps keep the order they had in the
  // room's model events and private list.
  final indexed = merged.asMap().entries.toList()
    ..sort((a, b) {
      final byTime = a.value.time.compareTo(b.value.time);
      return byTime != 0 ? byTime : a.key.compareTo(b.key);
    });
  return [for (final entry in indexed) entry.value];
}
