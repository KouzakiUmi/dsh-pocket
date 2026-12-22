part of 'chat_list.dart';

/// The two slivers share a center, but their slots and offsets grow in
/// opposite directions. Landings and history prepends use the same mapping.
class _ChatListLayout {
  final before = GlobalKey();
  final center = GlobalKey();

  /// A prepend favors a surviving forward row. For a native resize, scan
  /// from the top of the viewport even when both segments are visible.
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

  /// Only the reply crossing the reading edge needs an anchor inside it.
  /// Skip whole blocks above the edge and leave nested scrollers alone.
  _ReplyBlockAnchor? readingBlock(double edge, double bottom) {
    _ReplyBlockAnchor? result;
    void visit(RenderObject node) {
      if (result != null || node is! RenderBox || !node.hasSize || node is RenderAbstractViewport) return;
      if (node is PlatformViewRenderBox || node.parent is RenderFlex) {
        final top = node.localToGlobal(Offset.zero, ancestor: this).dy;
        if (!top.isFinite || top >= bottom || top + node.size.height <= edge) return;
        if (node is PlatformViewRenderBox) {
          // In a gap between blocks, follow the first visible block below it.
          result = _ReplyBlockAnchor(node, top);
          return;
        }
      }
      node.visitChildren(visit);
    }

    visitChildren(visit);
    return result;
  }
}

class _ReplyBlockAnchor {
  const _ReplyBlockAnchor(this.panel, this.top);
  final RenderBox panel;
  final double top;

  double shiftWithin(RenderBox body) {
    // A failed panel can be replaced by its retry button before layout.
    if (!panel.attached) return 0;
    RenderObject? ancestor = panel;
    while (ancestor != null && ancestor != body) {
      ancestor = ancestor.parent;
    }
    if (ancestor == null) return 0;
    final next = panel.localToGlobal(Offset.zero, ancestor: body).dy;
    return next.isFinite ? next - top : 0;
  }
}
