import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';

/// Pins only the first child, within the expanded row. No overlay, duplicate
/// semantics, extra scroll area, or rebuild of the streamed body on scroll.
class DisclosureColumn extends MultiChildRenderObjectWidget {
  const DisclosureColumn({super.key, required this.expanded, required super.children});
  final bool expanded;

  ScrollPosition? _position(BuildContext context) =>
      expanded ? Scrollable.maybeOf(context, axis: Axis.vertical)?.position : null;

  @override
  RenderObject createRenderObject(BuildContext context) => _DisclosureRender()..position = _position(context);

  @override
  void updateRenderObject(BuildContext context, covariant RenderFlex renderObject) {
    (renderObject as _DisclosureRender).position = _position(context);
  }
}

class _DisclosureRender extends RenderFlex {
  _DisclosureRender()
    : super(direction: Axis.vertical, mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch);

  ScrollPosition? _position;
  double _dy = 0;
  final _bodyClip = LayerHandle<ClipRectLayer>();

  @override
  void dispose() {
    _bodyClip.layer = null;
    super.dispose();
  }

  set position(ScrollPosition? value) {
    if (identical(_position, value)) return;
    if (attached) _position?.removeListener(markNeedsPaint);
    _position = value;
    if (attached) value?.addListener(markNeedsPaint);
    markNeedsPaint();
  }

  @override
  void attach(PipelineOwner owner) {
    super.attach(owner);
    _position?.addListener(markNeedsPaint);
  }

  @override
  void detach() {
    _position?.removeListener(markNeedsPaint);
    super.detach();
  }

  @override
  void paint(PaintingContext context, Offset offset) {
    final header = firstChild!;
    final viewport = _position == null ? null : RenderAbstractViewport.maybeOf(this);
    _dy = 0;
    if (viewport != null && size.height > header.size.height) {
      final top = localToGlobal(Offset.zero, ancestor: viewport).dy;
      if (top.isFinite) _dy = (-top).clamp(0.0, size.height - header.size.height);
    }
    if (_dy == 0) {
      _bodyClip.layer = null;
      super.paint(context, offset);
      return;
    }
    // A result can push its own header against the viewport. Exclude the
    // scrolled output, not the wallpaper behind the transparent header.
    final bodyTop = _dy + header.size.height;
    if (bodyTop < size.height) {
      _bodyClip.layer = context.pushClipRect(
        needsCompositing,
        offset,
        Rect.fromLTRB(0, bodyTop, size.width, size.height),
        _paintBody,
        oldLayer: _bodyClip.layer,
      );
    } else {
      _bodyClip.layer = null;
    }
    context.paintChild(header, offset.translate(0, _dy));
  }

  void _paintBody(PaintingContext context, Offset offset) {
    for (var child = childAfter(firstChild!); child != null; child = childAfter(child)) {
      context.paintChild(child, offset + (child.parentData! as FlexParentData).offset);
    }
  }

  @override
  bool hitTestChildren(BoxHitTestResult result, {required Offset position}) {
    if (_dy == 0) return super.hitTestChildren(result, position: position);
    final header = firstChild!;
    if (position.dy >= _dy && position.dy < _dy + header.size.height) {
      return result.addWithPaintOffset(
        offset: Offset(0, _dy),
        position: position,
        hitTest: (result, local) => header.hitTest(result, position: local),
      );
    }
    return position.dy >= header.size.height && super.hitTestChildren(result, position: position);
  }

  @override
  void applyPaintTransform(RenderBox child, Matrix4 transform) {
    super.applyPaintTransform(child, transform);
    if (child == firstChild) transform.translateByDouble(0, _dy, 0, 1);
  }
}
