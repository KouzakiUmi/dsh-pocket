import 'dart:collection';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart' show visibleForTesting;

bool _isHidden(ChatItem item, {required bool fluid}) =>
    item is AssistantChatItem &&
    item.text.trim().isEmpty &&
    item.reasoning.trim().isEmpty &&
    !item.interrupted &&
    !(fluid && item.streaming);

int _lowerBound(List<int> sorted, int target) {
  var low = 0;
  var high = sorted.length;
  while (low < high) {
    final mid = (low + high) >> 1;
    if (sorted[mid] < target) {
      low = mid + 1;
    } else {
      high = mid;
    }
  }
  return low;
}

final class _FilteredAgentItems extends ListBase<ChatItem> {
  _FilteredAgentItems(this.source, this.indices);

  final AgentItemsView source;
  final List<int> indices;

  @override
  int get length => indices.length;

  @override
  set length(int value) => throw UnsupportedError('read-only');

  @override
  ChatItem operator [](int index) => source[indices[index]];

  @override
  void operator []=(int index, ChatItem value) => throw UnsupportedError('read-only');
}

/// Returns the number of leading visible items guaranteed unchanged between
/// [previous] and [items], or `null` when that cannot be proven from shared
/// [AgentItemsView] base identity.
int? agentUnchangedPrefix(List<ChatItem> previous, List<ChatItem> items) {
  if (identical(previous, items)) return items.length;
  if (previous is AgentItemsView && items is AgentItemsView) {
    return items.firstChangedIndex(previous);
  }
  if (previous is _FilteredAgentItems && items is _FilteredAgentItems && identical(previous.indices, items.indices)) {
    final changed = items.source.firstChangedIndex(previous.source);
    if (changed != null) return _lowerBound(items.indices, changed);
  }
  // If rows appeared or disappeared, let the caller compare visible identities.
  return null;
}

/// Keeps the mapping from visible rows to immutable agent snapshot slots.
/// Ordinary lists have no proof of shared history and are filtered afresh.
class AgentItemFilter {
  AgentItemsView? _source;
  List<ChatItem>? _output;
  bool? _fluid;

  @visibleForTesting
  int debugChecks = 0;

  List<ChatItem> project(List<ChatItem> items, {required bool fluid}) {
    debugChecks = 0;
    if (items is! AgentItemsView) {
      _source = null;
      _output = null;
      List<ChatItem>? filtered;
      for (var i = 0; i < items.length; i++) {
        final item = items[i];
        debugChecks++;
        if (_isHidden(item, fluid: fluid)) {
          filtered ??= items.take(i).toList();
        } else {
          filtered?.add(item);
        }
      }
      return filtered ?? items;
    }

    final old = _source;
    final previous = _output;
    final changed = old != null && fluid == _fluid ? items.firstChangedIndex(old) : null;
    if (changed == items.length && previous != null) return previous;

    // No index array for unfiltered histories. Allocate one only on the first
    // hidden row, or when a changed slot actually changes visibility.
    final indices = changed != null && previous is _FilteredAgentItems ? previous.indices : null;
    var visible = indices == null ? changed ?? 0 : _lowerBound(indices, changed!);
    List<int>? next;
    for (var i = changed ?? 0; i < items.length; i++) {
      debugChecks++;
      final show = !_isHidden(items[i], fluid: fluid);
      final wasShown = indices == null || (visible < indices.length && indices[visible] == i);
      if (next == null && show != wasShown) {
        next = indices == null ? List<int>.generate(i, (j) => j) : indices.sublist(0, visible);
      }
      if (show) next?.add(i);
      if (wasShown) visible++;
    }
    _source = items;
    _fluid = fluid;
    final slots = next ?? indices;
    return _output = slots == null || slots.length == items.length ? items : _FilteredAgentItems(items, slots);
  }
}
