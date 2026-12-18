part of 'hive_map.dart';

/// Only static geometry crosses the channel. Hit targets, semantics, zoom and
/// animation remain in the same Flutter stack, with no embedded platform view.
class _HiveCanvas extends StatefulWidget {
  const _HiveCanvas(this.ground);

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
  bool _enabled = !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  bool _paused = false;
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    if (_enabled) WidgetsBinding.instance.addObserver(this);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (!_enabled) return;
    if (state == AppLifecycleState.paused && !_paused) {
      _suspend();
    } else if (state == AppLifecycleState.resumed && _paused) {
      _paused = false;
      _invalidate();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (!_enabled) return;
    final density = MediaQuery.devicePixelRatioOf(context);
    if (_density == density) return;
    _density = density;
    _invalidate();
  }

  @override
  void didUpdateWidget(_HiveCanvas oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (_enabled && widget.ground.shouldRepaint(oldWidget.ground)) _invalidate();
  }

  void _invalidate() {
    _dirty = true;
    if (!_rendering && !_paused) unawaited(_render());
  }

  // At most one request in flight. A resize during texture creation reuses
  // the returned texture and draws only the latest geometry.
  Future<void> _render() async {
    _rendering = true;
    while (mounted && _enabled && !_paused && _dirty) {
      final generation = _generation;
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
        // Desktop tests and engines without this plugin keep the painter.
      } on PlatformException {
        // Unsupported graphics backends also keep the painter.
      }
      if (!mounted || generation != _generation) {
        if (id != null) unawaited(_release(id));
        continue;
      }
      if (id == null) {
        _enabled = false;
        _suspend();
        return;
      }
      if (_texture == null) {
        _events = MethodChannel('${_channel.name}/$id')
          ..setMethodCallHandler((call) async {
            if (mounted && generation == _generation && call.method == 'unavailable') _suspend();
            return null;
          });
        setState(() => _texture = id);
      }
    }
    _rendering = false;
  }

  // Keep the painter while backgrounded. Release GPU resources and
  // invalidate in-flight replies, then re-create once on the next resume.
  void _suspend() {
    _paused = true;
    _generation++;
    _events?.setMethodCallHandler(null);
    if (_texture case final id?) {
      unawaited(_release(id));
      setState(() => _texture = null);
    }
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
    _events?.setMethodCallHandler(null);
    if (_texture case final id?) unawaited(_release(id));
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (_texture case final id?) return IgnorePointer(child: Texture(textureId: id));
    return CustomPaint(painter: widget.ground);
  }
}
