part of 'native_process_row.dart';

/// Shared by the two slivers of one conversation. Only static, single-line
/// Android headers are cached. No callbacks, platform views or results in keys.
class ProcessRowCache extends StatefulWidget {
  const ProcessRowCache({super.key, required this.child});
  final Widget child;

  @override
  State<ProcessRowCache> createState() => _ProcessRowCacheState();
}

class _RowKey extends LocalKey {
  _RowKey(this.data);
  final Map<String, Object?> data;

  @override
  int get hashCode => Object.hash(data['kind'], data['label'], data['summary'], data['widthPx']);

  @override
  bool operator ==(Object other) => other is _RowKey && sameNativeField(data, other.data);
}

class _ProcessRowCacheState extends State<ProcessRowCache> with WidgetsBindingObserver {
  static const _channel = MethodChannel('dsh/native/process_snapshot');
  static const _budget = 12 * 1024 * 1024;
  final _images = <_RowKey, ui.Image>{};
  final _waiting = <_RowKey, Set<_RenderSnapshot>>{};
  final _drawing = <_RowKey>{};
  final _pending = <Completer<Uint8List?>, Timer>{};
  int _bytes = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  Widget build(BuildContext context) => widget.child;

  @override
  void didHaveMemoryPressure() {
    for (final image in _images.values) {
      image.dispose();
    }
    _images.clear();
    _bytes = 0;
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    didHaveMemoryPressure();
    _waiting.clear();
    _pending.forEach((request, deadline) {
      deadline.cancel();
      if (!request.isCompleted) request.complete();
    });
    _pending.clear();
    super.dispose();
  }

  ui.Image? lookup(_RowKey key) {
    final image = _images.remove(key);
    if (image != null) _images[key] = image;
    return image;
  }

  void request(_RenderSnapshot row) {
    (_waiting[row.id] ??= {}).add(row);
    _pump();
  }

  void cancel(_RenderSnapshot row) {
    final waiting = _waiting[row.id];
    if (waiting != null && waiting.remove(row) && waiting.isEmpty) _waiting.remove(row.id);
  }

  void _pump() {
    // Don't enqueue an entire fling on the platform thread. Detached rows
    // disappear from the queue before any pixels cross the channel.
    for (final key in _waiting.keys) {
      if (_drawing.length >= 2) break;
      if (_drawing.add(key)) unawaited(_draw(key));
    }
  }

  // A platform message can outlive its entire viewport. Complete the local
  // wait on disposal so its deadline is cancelled even if Android never replies.
  Future<Uint8List?> _pixels(_RowKey key) async {
    final request = Completer<Uint8List?>();
    final deadline = _pending[request] = Timer(const Duration(seconds: 4), () {
      if (!request.isCompleted) request.complete();
    });
    void finish(Uint8List? bytes) {
      if (!request.isCompleted) request.complete(bytes);
    }

    try {
      unawaited(
        _channel.invokeMethod<Uint8List>('draw', key.data).then<void>(finish, onError: (Object _) => finish(null)),
      );
      return await request.future;
    } finally {
      deadline.cancel();
      _pending.remove(request);
    }
  }

  Future<void> _draw(_RowKey key) async {
    ui.Image? image;
    try {
      final width = key.data['widthPx'] as int;
      final bytes = await _pixels(key);
      if (!mounted || !_waiting.containsKey(key)) return;
      if (bytes == null || bytes.isEmpty || bytes.length > 4194304 || bytes.length % (width * 4) != 0) {
        throw const FormatException('Invalid process row pixels');
      }
      final buffer = await ui.ImmutableBuffer.fromUint8List(bytes);
      try {
        final descriptor = ui.ImageDescriptor.raw(
          buffer,
          width: width,
          height: bytes.length ~/ (width * 4),
          pixelFormat: ui.PixelFormat.rgba8888,
        );
        try {
          final codec = await descriptor.instantiateCodec();
          try {
            image = (await codec.getNextFrame()).image;
          } finally {
            codec.dispose();
          }
        } finally {
          descriptor.dispose();
        }
      } finally {
        buffer.dispose();
      }
    } on Object {
      // Invalid native draws use the row's inline retry affordance.
    } finally {
      _drawing.remove(key);
      final listeners = _waiting.remove(key);
      if (listeners == null || !mounted) {
        image?.dispose();
      } else {
        if (image != null) {
          _images[key] = image;
          _bytes += image.width * image.height * 4;
          while (_bytes > _budget || _images.length > 96) {
            final oldest = _images.remove(_images.keys.first)!;
            _bytes -= oldest.width * oldest.height * 4;
            oldest.dispose();
          }
        }
        for (final row in listeners) {
          row.ready(image);
        }
      }
      _pump();
    }
  }
}

class _SnapshotBox extends SingleChildRenderObjectWidget {
  const _SnapshotBox({
    required _RowKey id,
    required this.cache,
    required this.position,
    required this.onResize,
    required this.onFailure,
    required super.child,
  }) : super(key: id);

  final _ProcessRowCacheState cache;
  final ScrollPosition? position;
  final VoidCallback onResize;
  final VoidCallback onFailure;

  @override
  RenderObject createRenderObject(BuildContext context) => _RenderSnapshot(this);

  @override
  void updateRenderObject(BuildContext context, _RenderSnapshot renderObject) => renderObject.widget = this;
}

/// Request pixels on paint, not during layout of a long expanded group.
/// Look up the image again on each repaint so evicted pixels aren't held by
/// every offscreen child in a Column.
class _RenderSnapshot extends RenderProxyBox {
  _RenderSnapshot(this._widget) {
    final image = widget.cache.lookup(id);
    if (image != null) _height = _logicalHeight(image);
  }

  _SnapshotBox _widget;
  _SnapshotBox get widget => _widget;
  set widget(_SnapshotBox value) {
    if (attached && value.position != widget.position) {
      widget.position?.removeListener(_scroll);
      value.position?.addListener(_scroll);
    }
    _widget = value;
  }

  // A single sliver child can contain hundreds of expanded tools. Their
  // Column paints all children, even well beyond the viewport.
  bool _visible = false;
  bool _scheduled = false;

  bool get _nearViewport {
    final RenderObject? viewport = RenderAbstractViewport.maybeOf(this);
    if (viewport is! RenderBox || !viewport.hasSize) return true;
    final top = localToGlobal(Offset.zero, ancestor: viewport).dy;
    return top >= -size.height * 2 && top <= viewport.size.height + size.height;
  }

  void _scroll() {
    if (_scheduled) return;
    _scheduled = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _scheduled = false;
      if (!attached || !hasSize || _visible == _nearViewport) return;
      if (_visible) widget.cache.cancel(this);
      markNeedsPaint();
    });
  }

  @override
  bool get isRepaintBoundary => true;

  @override
  void attach(PipelineOwner owner) {
    super.attach(owner);
    widget.position?.addListener(_scroll);
  }

  _RowKey get id => widget.key! as _RowKey;
  double _height = StreamRow.minHeight;
  double _logicalHeight(ui.Image image) {
    final measured = image.height / (id.data['density'] as double);
    return (measured - StreamRow.minHeight).abs() < 0.5 ? StreamRow.minHeight : measured;
  }

  void ready(ui.Image? image) {
    if (!attached) return;
    if (image == null) {
      widget.onFailure();
      return;
    }
    final height = _logicalHeight(image);
    if ((height - _height).abs() >= 0.5) {
      widget.onResize();
      _height = height;
      markNeedsLayout();
    }
    markNeedsPaint();
  }

  @override
  void detach() {
    widget.position?.removeListener(_scroll);
    widget.cache.cancel(this);
    super.detach();
  }

  @override
  Size computeDryLayout(BoxConstraints constraints) => constraints.constrain(Size(constraints.maxWidth, _height));

  @override
  void performLayout() {
    size = computeDryLayout(constraints);
    child!.layout(BoxConstraints.tight(size));
  }

  @override
  void paint(PaintingContext context, Offset offset) {
    _visible = _nearViewport;
    if (!_visible) {
      super.paint(context, offset);
      return;
    }
    final image = widget.cache.lookup(id);
    if (image != null) {
      paintImage(canvas: context.canvas, rect: offset & size, image: image, fit: BoxFit.fill);
      return;
    }
    super.paint(context, offset);
    widget.cache.request(this);
  }
}
