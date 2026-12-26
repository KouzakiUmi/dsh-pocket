part of 'chat_list.dart';

/// The two slivers share a center, but their slots and offsets grow in
/// opposite directions. Landings and history prepends use the same mapping.
class _ChatListLayout {
  final before = GlobalKey();
  final center = GlobalKey();

  /// Prepending history favors a surviving forward row.
  Iterable<({int index, RenderBox child, double offset})> children(
    int count,
    int split, {
    bool historyFirst = false,
  }) sync* {
    for (final forward in [!historyFirst, historyFirst]) {
      final key = forward ? center : before;
      final sliver = key.currentContext?.findRenderObject();
      if (sliver is! RenderSliverMultiBoxAdaptor) continue;
      for (
        RenderBox? child = forward ? sliver.firstChild : sliver.lastChild;
        child != null;
        child = forward ? sliver.childAfter(child) : sliver.childBefore(child)
      ) {
        final data = child.parentData! as SliverMultiBoxAdaptorParentData;
        final slot = data.index;
        final offset = data.layoutOffset;
        if (slot == null || offset == null || !child.hasSize) continue;
        final index = forward ? split + slot : split - 1 - slot;
        if (index < 0 || index >= count) continue;
        // A reverse child's layoutOffset measures from the center to its bottom.
        yield (index: index, child: child, offset: forward ? offset : -offset);
      }
    }
  }

  /// Use the edge closest to the center, excluding the inter-message gap.
  /// For history this is the bottom, which needs no child size read during
  /// viewport layout. For forward rows skip the padding above the body.
  Iterable<({String key, RenderBox body, double offset, bool forward})> bodies(
    List<ChatRow> rows,
    int split, {
    bool historyFirst = false,
  }) sync* {
    for (final row in children(rows.length, split, historyFirst: historyFirst)) {
      RenderBox? box = row.child;
      while (box != null && box is! RenderPadding) {
        box = switch (box) {
          RenderProxyBox(:final child) || RenderShiftedBox(:final child) => child,
          _ => null,
        };
      }
      if (box case RenderPadding(child: final body?) when body.hasSize) {
        final forward = row.index >= split;
        yield (
          forward: forward,
          key: rows[row.index].key,
          body: body,
          offset: forward ? row.offset + body.localToGlobal(Offset.zero, ancestor: row.child).dy : row.offset,
        );
      }
    }
  }
}

/// The existing full-width box inside a reply's padding. A reverse sliver
/// knows the row's bottom. Record its measured height here so the viewport
/// can recover the top without reading a descendant's size during layout.
class _ReplyBodyBox extends SizedBox {
  const _ReplyBodyBox({required super.child}) : super(width: double.infinity);

  @override
  RenderConstrainedBox createRenderObject(BuildContext context) => _RenderReplyBody();
}

class _RenderReplyBody extends RenderConstrainedBox {
  _RenderReplyBody() : super(additionalConstraints: const BoxConstraints.tightFor(width: double.infinity));

  double measuredHeight = 0;

  @override
  void performLayout() {
    super.performLayout();
    measuredHeight = size.height;
  }
}
