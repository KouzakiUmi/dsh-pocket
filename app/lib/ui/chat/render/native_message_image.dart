part of 'markdown_image.dart';

/// Only for public web images. Authenticated media uses engineImageReaderProvider.
final markdownImageClientProvider = Provider<http.Client Function()>((ref) => http.Client.new);

// Dimensions only: no providers, image bytes, or client references are retained.
// Replacing the connection retires its cache even for an identical URL/path.
final _nativeImageSizesProvider = Provider((ref) {
  ref.watch(artifactFilesProvider.select((files) => files.connection?.client));
  return _NativeImageSizes();
});

typedef _NativeImageSizeKey = ({Object source, double width, double maxHeight});

_NativeImageSizeKey _nativeImageSizeKey(Object source, Size? hint, BoxConstraints constraints) => (
  source: source,
  width: math.min(constraints.maxWidth, math.min(hint?.width ?? AppSpace.readingWidth, AppSpace.readingWidth)),
  maxHeight: math.min(hint?.height ?? maxMarkdownImageHeight, maxMarkdownImageHeight),
);

double _nativeImageInitialHeight(_NativeImageSizeKey key, Size? hint) => hint == null
    ? math.min(key.width * .75, key.maxHeight)
    : math.min(key.width * hint.height / hint.width, key.maxHeight);

class _NativeImageSizes {
  final _sizes = <_NativeImageSizeKey, Size>{};

  // A data URI contains the entire picture. Keep a token only for the
  // lifetime of the decoded source in the existing byte cache.
  final _inlineIds = Expando<Object>();
  Object inlineId(Uint8List bytes) => _inlineIds[bytes] ??= Object();

  Size? lookup(_NativeImageSizeKey key) {
    final size = _sizes.remove(key);
    if (size != null) _sizes[key] = size;
    return size;
  }

  void remember(_NativeImageSizeKey key, double height) {
    if (!key.width.isFinite || key.width <= 0 || !height.isFinite || height <= 0 || height > key.maxHeight) return;
    _sizes.remove(key);
    _sizes[key] = Size(key.width, height);
    while (_sizes.length > 256) {
      _sizes.remove(_sizes.keys.first);
    }
  }
}

/// Fetch once per mounted source. Never pass a workspace path, engine cookie
/// or web address to a platform view. A retry creates a new state and channel.
class _NativeMessageImage extends ConsumerStatefulWidget {
  const _NativeMessageImage({
    super.key,
    required this.provider,
    required this.sizeCache,
    required this.sizeSource,
    required this.name,
    required this.hint,
    required this.emoji,
    required this.placeholder,
    required this.failed,
    required this.onLoaded,
    required this.onOpen,
    required this.onActions,
    required this.fallback,
  });

  final ImageProvider provider;
  final _NativeImageSizes sizeCache;
  final Object sizeSource;
  final String name;
  final Size? hint;
  final bool emoji;
  final Widget Function() placeholder;
  final Widget Function(Object?) failed;
  final ValueChanged<ImageProvider> onLoaded;
  final VoidCallback onOpen;
  final VoidCallback onActions;
  final Widget Function(Uint8List bytes) fallback;

  @override
  ConsumerState<_NativeMessageImage> createState() => _NativeMessageImageState();
}

class _NativeMessageImageState extends ConsumerState<_NativeMessageImage> {
  http.Client? _client;
  Uint8List? _bytes;
  Object? _error;
  int _revision = 0;
  Map<String, Object>? _model;

  @override
  void initState() {
    super.initState();
    final provider = widget.provider;
    if (provider is MemoryImage) {
      // The first frame already has bytes. There is no old layout to notify.
      _accept(provider.bytes);
    } else {
      unawaited(_read(provider));
    }
  }

  void _accept(Uint8List bytes) {
    if (bytes.length > maxMarkdownImageBytes) {
      _error = const ImageTooLarge();
    } else if (bytes.isEmpty) {
      _error = const ArtifactError('empty');
    } else {
      _bytes = bytes;
    }
  }

  Future<void> _read(ImageProvider provider) async {
    final Uint8List bytes;
    try {
      bytes = await _fetch(provider);
    } on Object catch (error) {
      if (mounted) {
        const NativePanelResizeNotification().dispatch(context);
        setState(() => _error = error);
      }
      return;
    } finally {
      _client?.close();
      _client = null;
    }
    if (!mounted) return;
    const NativePanelResizeNotification().dispatch(context);
    setState(() => _accept(bytes));
  }

  Future<Uint8List> _fetch(ImageProvider provider) async {
    if (provider is FileImage) return _bounded(provider.file.openRead());
    if (provider is! NetworkImage) throw const ArtifactError('unsupported');
    // Authenticated engine resources have already been read as memory images.
    final client = _client = ref.read(markdownImageClientProvider)();
    final request = http.Request('GET', Uri.parse(provider.url));
    final response = await client.send(request).timeout(const Duration(seconds: 20));
    if (response.statusCode != 200) throw const ArtifactError('download');
    if ((response.contentLength ?? 0) > maxMarkdownImageBytes) throw const ImageTooLarge();
    return _bounded(response.stream).timeout(const Duration(seconds: 20));
  }

  Future<Uint8List> _bounded(Stream<List<int>> stream) async {
    final result = await stream.fold(BytesBuilder(copy: false), (buffer, chunk) {
      if (!mounted) throw const ArtifactError('cancelled');
      if (buffer.length + chunk.length > maxMarkdownImageBytes) throw const ImageTooLarge();
      return buffer..add(chunk);
    });
    return result.takeBytes();
  }

  @override
  void dispose() {
    _client?.close();
    _client = null;
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (_error != null) return widget.failed(_error);
    final bytes = _bytes;
    if (bytes == null) return widget.placeholder();
    if (!nativePayloadFits(bytes, defaultMaxNativePanelPayloadBytes)) return widget.fallback(bytes);
    return LayoutBuilder(builder: (context, constraints) => _panel(context, constraints, bytes));
  }

  Widget _panel(BuildContext context, BoxConstraints constraints, Uint8List bytes) {
    // Reuse the exact web response for preview, saving and sharing. The
    // public URL may return different content on a later request.
    if (widget.provider is NetworkImage) widget.onLoaded(MemoryImage(bytes));
    final hint = widget.hint;
    final sizeKey = _nativeImageSizeKey(widget.sizeSource, hint, constraints);
    final width = sizeKey.width;
    final height = sizeKey.maxHeight;
    if (width <= 0) return const SizedBox.shrink();
    final style = DshThemeStyle.of(context);
    final radius = widget.emoji ? 0.0 : style.scaleRadius(AppShape.md);
    final edge = widget.emoji ? 0 : Theme.of(context).colorScheme.outlineVariant.withValues(alpha: .6).toARGB32();
    final card = widget.emoji || style.pack == null
        ? null
        : nativeCardTheme(context, modelRadius: BorderRadius.circular(radius));
    final data = <String, Object>{
      'bytes': bytes,
      // The source cannot change within this keyed view.
      'source': 1,
      'maxWidth': width,
      'maxHeight': height,
      'name': widget.name,
      'edge': edge,
      'radius': radius,
      if (card != null) 'cardStyle': card.style,
    };
    if (!nativePayloadFits(data, defaultMaxNativePanelPayloadBytes)) return widget.fallback(bytes);
    final old = _model;
    if (old == null ||
        !mapEquals(old['cardStyle'] as Map?, data['cardStyle'] as Map?) ||
        data.entries.any((entry) => entry.key != 'cardStyle' && old[entry.key] != entry.value)) {
      _model = {...data, 'revision': ++_revision};
    }
    final revision = _revision;
    return NativePanelHost(
      // A new width must retire the old channel before accepting measurements.
      key: ValueKey(sizeKey),
      viewType: 'dsh/native/message_image',
      model: _model!,
      viewWidth: width,
      initialHeight:
          (widget.emoji ? null : widget.sizeCache.lookup(sizeKey)?.height) ??
          (widget.emoji ? height : _nativeImageInitialHeight(sizeKey, hint)),
      onMeasuredHeight: (double measured) {
        if (!mounted || _error != null || widget.emoji || revision != _revision) return;
        widget.sizeCache.remember(sizeKey, measured);
      },
      textGestures: true,
      autoResize: true,
      inlineRetry: true,
      retryKey: const ValueKey('message-image-retry'),
      onAction: (call) async {
        if (!mounted || _error != null || revision != _revision) return;
        if (call.arguments case {'revision': final int current} when current == revision) {
          switch (call.method) {
            case 'open':
              widget.onOpen();
            case 'actions':
              widget.onActions();
            case 'error':
              const NativePanelResizeNotification().dispatch(context);
              setState(() => _error = const ArtifactError('decode'));
          }
        }
      },
    );
  }
}
