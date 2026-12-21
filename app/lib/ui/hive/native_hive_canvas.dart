part of 'hive_map.dart';

/// Only static geometry crosses the channel. Hit targets, semantics, zoom and
/// animation remain in the same Flutter stack, with no embedded platform view.
class _HiveCanvas extends StatefulWidget {
  const _HiveCanvas(this.ground, {required this.children});

  final List<Widget> children;

  final _Ground ground;

  @override
  State<_HiveCanvas> createState() => _HiveCanvasState();
}

class _HiveCanvasState extends State<_HiveCanvas> with WidgetsBindingObserver {
  static const _channel = MethodChannel('dsh/native/hive_ground');
  int? _texture;
  MethodChannel? _events;
  double? _density;
  bool _rendering = false, _dirty = false;
  Timer? _deadline;
  bool _failed = false;
  final bool _android = !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  bool _paused = false;
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    if (_android) WidgetsBinding.instance.addObserver(this);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (!_android) return;
    if (state == AppLifecycleState.paused && !_paused) {
      _paused = true;
      _retire(failed: false);
    } else if (state == AppLifecycleState.resumed && _paused) {
      _paused = false;
      _invalidate();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (!_android) return;
    final density = MediaQuery.devicePixelRatioOf(context);
    if (_density == density) return;
    _density = density;
    _invalidate();
  }

  @override
  void didUpdateWidget(_HiveCanvas oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (_android && widget.ground.shouldRepaint(oldWidget.ground)) _invalidate();
  }

  void _invalidate() {
    _dirty = true;
    if (!_rendering && !_paused && !_failed) unawaited(_render());
  }

  // At most one request per generation in flight. A resize during texture creation reuses
  // the returned texture and draws only the latest geometry.
  Future<void> _render() async {
    _rendering = true;
    while (mounted && _android && !_paused && _dirty) {
      final generation = _generation;
      final previous = _texture;
      _deadline = Timer(const Duration(seconds: 4), () => _retire(failed: true));
      _dirty = false;
      final scene = widget.ground, layout = scene.layout, tint = scene.tint;
      int? id;
      try {
        id = await _channel.invokeMethod<int>('render', {
          'texture': _texture,
          'width': layout.size.width,
          'height': layout.size.height,
          'density': _density,
          'radius': layout.radius,
          'dark': tint.dark,
          'honey': tint.honey.toARGB32(),
          'ghost': tint.ghost.toARGB32(),
          'plate': tint.plate.toARGB32(),
          'shadow': tint.shadow.toARGB32(),
          'nests': Float32List.fromList([
            for (final nest in scene.nests) ...[nest.at.dx, nest.at.dy, nest.reach],
          ]),
          'ghosts': Float32List.fromList([
            for (final ghost in layout.ghosts)
              if (ghost.fade > 0) ...[ghost.at.dx, ghost.at.dy, ghost.fade],
          ]),
          'links': [
            for (final link in layout.links)
              Float32List.fromList([
                for (final point in link.points) ...[point.dx, point.dy],
              ]),
          ],
          'cells': Float32List.fromList([
            for (final at in layout.cells.values) ...[at.dx, at.dy],
          ]),
        });
      } on MissingPluginException {
        id = null;
      } on PlatformException {
        id = null;
      }
      if (!mounted || generation != _generation) {
        // A pending creation still owns its new texture. A resize reuses
        // the old one, which was already released when we retired it.
        if (id != null && id != previous) unawaited(_release(id));
        return;
      }
      _deadline?.cancel();
      if (id == null || (previous != null && id != previous)) {
        if (id != null) unawaited(_release(id));
        _retire(failed: true);
        return;
      }
      if (_texture == null) {
        _events = MethodChannel('${_channel.name}/$id')
          ..setMethodCallHandler((call) async {
            if (mounted && generation == _generation && call.method == 'unavailable') _retire(failed: true);
            return null;
          });
        setState(() => _texture = id);
      }
    }
    _rendering = false;
  }

  void _retire({required bool failed}) {
    _generation++;
    _deadline?.cancel();
    _rendering = false;
    _events?.setMethodCallHandler(null);
    _events = null;
    if (_texture case final id?) unawaited(_release(id));
    setState(() {
      _texture = null;
      _failed = failed;
    });
  }

  void _retry() {
    setState(() => _failed = false);
    _invalidate();
  }

  static Future<void> _release(int id) async {
    try {
      await _channel.invokeMethod<void>('release', id);
    } on MissingPluginException {
      // Engine already detached.
    } on PlatformException {
      // The engine also releases any outstanding textures on detach.
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _deadline?.cancel();
    _events?.setMethodCallHandler(null);
    if (_texture case final id?) unawaited(_release(id));
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Stack(
    clipBehavior: Clip.none,
    children: [
      Positioned.fill(
        child: RepaintBoundary(
          child: !_android
              ? CustomPaint(painter: widget.ground)
              : _texture == null
              ? const SizedBox.shrink()
              : IgnorePointer(child: Texture(textureId: _texture!)),
        ),
      ),
      ...widget.children,
      if (_failed)
        PositionedDirectional(
          top: 0,
          end: 0,
          child: IconButton.filledTonal(
            tooltip: context.l10n.commonRetry,
            icon: const Icon(AppIcons.retry),
            onPressed: _retry,
          ),
        ),
    ],
  );
}
