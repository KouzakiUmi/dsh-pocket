import 'package:flutter/widgets.dart';

/// Marks a mounted content region whose horizontal drags belong to its own
/// Scrollable or native panel. Drawer/quick-panel recognizers consult this
/// registry only while closed, so an open drawer keeps its reverse swipe.
class HorizontalDragRegion extends StatefulWidget {
  const HorizontalDragRegion({super.key, required this.child, this.enabled = true});

  final Widget child;
  final bool enabled;

  @override
  State<HorizontalDragRegion> createState() => _HorizontalDragRegionState();
}

class _HorizontalDragRegionState extends State<HorizontalDragRegion> {
  final _key = GlobalKey();

  @override
  void initState() {
    super.initState();
    if (widget.enabled) _regions.add(_key);
  }

  @override
  void didUpdateWidget(HorizontalDragRegion oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.enabled == widget.enabled) return;
    if (widget.enabled) {
      _regions.add(_key);
    } else {
      _regions.remove(_key);
    }
  }

  @override
  void dispose() {
    _regions.remove(_key);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => KeyedSubtree(key: _key, child: widget.child);
}

final _regions = <GlobalKey>{};

/// Whether [position] is inside a currently mounted horizontal content region.
bool isInHorizontalDragRegion(Offset position) {
  for (final key in _regions.toList(growable: false)) {
    final context = key.currentContext;
    if (context == null || ModalRoute.of(context)?.isCurrent == false || !TickerMode.of(context)) continue;
    final box = context.findRenderObject();
    if (box is! RenderBox || !box.attached || !box.hasSize) continue;
    if ((Offset.zero & box.size).contains(box.globalToLocal(position))) return true;
  }
  return false;
}
