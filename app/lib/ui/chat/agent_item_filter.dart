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

bool _tailMatches(List<int> previous, int start, List<int> tail) {
  for (var i = 0; i < tail.length; i++) {
    if (previous[start + i] != tail[i]) return false;
  }
  return true;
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
  if (previous is _FilteredAgentItems && items is _FilteredAgentItems) {
    final sourceChanged = items.source.firstChangedIndex(previous.source);
    if (sourceChanged == null) return null;
    if (identical(previous.indices, items.indices)) return _lowerBound(items.indices, sourceChanged);
    final limit = previous.indices.length < items.indices.length ? previous.indices.length : items.indices.length;
    var count = 0;
    while (count < limit &&
        previous.indices[count] == items.indices[count] &&
        items.indices[count] < sourceChanged) {
      count++;
    }
    return count;
  }
  if (previous is _FilteredAgentItems && items is AgentItemsView) {
    final sourceChanged = items.firstChangedIndex(previous.source);
    if (sourceChanged == null) return null;
    final limit = previous.indices.length < items.length ? previous.indices.length : items.length;
    var count = 0;
    while (count < limit && previous.indices[count] == count && count < sourceChanged) {
      count++;
    }
    return count;
  }
  if (previous is AgentItemsView && items is _FilteredAgentItems) {
    final sourceChanged = items.source.firstChangedIndex(previous);
    if (sourceChanged == null) return null;
    final limit = previous.length < items.indices.length ? previous.length : items.indices.length;
    var count = 0;
    while (count < limit && items.indices[count] == count && count < sourceChanged) {
      count++;
    }
    return count;
  }
  return null;
}

/// Incrementally hides empty external-agent assistant rows, mirroring DSH.
///
/// For [AgentItemsView] snapshots that share a base list, only slots from
/// [AgentItemsView.firstChangedIndex] onward are checked. Unchanged snapshots
/// perform zero visibility checks. When nothing is hidden, the original
/// [items] instance is returned.
class AgentItemFilter {
  AgentItemsView? _source;
  List<int>? _indices;
  List<ChatItem>? _output;
  bool? _fluid;
  int _debugChecks = 0;

  /// Number of visibility checks performed by the most recent [project] call.
  @visibleForTesting
  int get debugChecks => _debugChecks;

  /// Projects [items] with empty assistant rows removed (unless [fluid] keeps
  /// an unstarted streaming reply in place).
  List<ChatItem> project(List<ChatItem> items, {required bool fluid}) {
    _debugChecks = 0;
    if (items is! AgentItemsView) {
      _source = null;
      _indices = null;
      _output = null;
      _fluid = null;
      return _projectPlain(items, fluid: fluid);
    }

    final prevSource = _source;
    final prevIndices = _indices;
    final prevOutput = _output;
    if (identical(prevSource, items) && _fluid == fluid && prevOutput != null) {
      return prevOutput;
    }

    if (prevSource != null && prevIndices != null && prevOutput != null && _fluid == fluid) {
      final changed = items.firstChangedIndex(prevSource);
      if (changed != null) {
        if (changed == items.length) {
          _source = items;
          final output = prevIndices.length == items.length ? items : _FilteredAgentItems(items, prevIndices);
          _output = output;
          return output;
        }
        final keptCount = _lowerBound(prevIndices, changed);
        final tailIndices = <int>[];
        for (var i = changed; i < items.length; i++) {
          _debugChecks++;
          if (!_isHidden(items[i], fluid: fluid)) tailIndices.add(i);
        }
        final sameIndices =
            keptCount + tailIndices.length == prevIndices.length && _tailMatches(prevIndices, keptCount, tailIndices);
        final nextIndices = sameIndices
            ? prevIndices
            : <int>[...prevIndices.sublist(0, keptCount), ...tailIndices];
        _source = items;
        _indices = nextIndices;
        final output = nextIndices.length == items.length ? items : _FilteredAgentItems(items, nextIndices);
        _output = output;
        return output;
      }
    }

    final indices = <int>[];
    for (var i = 0; i < items.length; i++) {
      _debugChecks++;
      if (!_isHidden(items[i], fluid: fluid)) indices.add(i);
    }
    _source = items;
    _indices = indices;
    _fluid = fluid;
    final output = indices.length == items.length ? items : _FilteredAgentItems(items, indices);
    _output = output;
    return output;
  }

  List<ChatItem> _projectPlain(List<ChatItem> items, {required bool fluid}) {
    List<ChatItem>? filtered;
    for (var i = 0; i < items.length; i++) {
      final item = items[i];
      _debugChecks++;
      if (_isHidden(item, fluid: fluid)) {
        filtered ??= items.sublist(0, i);
      } else {
        filtered?.add(item);
      }
    }
    return filtered ?? items;
  }
}
