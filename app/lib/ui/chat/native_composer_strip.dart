import 'dart:async';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';

import '../../state/attachments.dart';
import '../common/native_panel_host.dart';
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import 'widgets/quote_chip.dart' show ClosingTrayChild;

/// Identity and callbacks never leave Dart. The image channel gets a bounded
/// first-frame preview, even when the selected file is a large animated image.
class ComposerStripItem {
  const ComposerStripItem(
    this.identity,
    this.label,
    this.icon, {
    this.hint,
    this.tint,
    this.fill,
    this.badge,
    this.dimmed = false,
    this.photo,
    this.onOpen,
    this.onRemove,
    this.removeLabel,
  });

  final Object identity;
  final String label;
  final IconData icon;
  final String? hint, badge, removeLabel;
  final Color? tint, fill;
  final bool dimmed;
  final DraftAttachment? photo;
  final VoidCallback? onOpen, onRemove;
}

class NativeComposerStrip extends StatefulWidget {
  const NativeComposerStrip({super.key, required this.mode, required this.height, required this.items});

  final String mode;
  final double height;
  final List<ComposerStripItem> items;

  @override
  State<NativeComposerStrip> createState() => _NativeComposerStripState();
}

class _NativeComposerStripState extends State<NativeComposerStrip> {
  int _revision = 1;
  int _lastEvent = 0;
  final _previews = <DraftAttachment, Uint8List?>{};
  bool _loading = false;
  Map<String, Object> _model = const {};

  @override
  void initState() {
    super.initState();
    unawaited(_loadPhotos());
  }

  @override
  void didUpdateWidget(NativeComposerStrip oldWidget) {
    super.didUpdateWidget(oldWidget);
    List<Object> bindings(NativeComposerStrip strip) => [
      for (final item in strip.items) (item.identity, item.onOpen != null, item.onRemove != null),
    ];
    if (widget.mode != oldWidget.mode || !listEquals(bindings(widget), bindings(oldWidget))) {
      _revision++;
      _previews.removeWhere((photo, _) => !widget.items.any((item) => item.photo == photo));
      unawaited(_loadPhotos());
    }
  }

  Future<void> _loadPhotos() async {
    if (_loading) return;
    _loading = true;
    try {
      while (mounted) {
        final photo = widget.items
            .map((e) => e.photo)
            .whereType<DraftAttachment>()
            .where((p) => !_previews.containsKey(p))
            .firstOrNull;
        if (photo == null) return;
        final preview = await composerPreview(photo.bytes);
        if (mounted && widget.items.any((item) => item.photo == photo)) {
          _previews[photo] = preview;
        }
      }
    } finally {
      _loading = false;
      if (mounted && _previews.isNotEmpty) setState(() {});
    }
  }

  bool get _closing {
    var closing = false;
    context.visitAncestorElements((ancestor) {
      if (ancestor.widget case ClosingTrayChild(child: null)) closing = true;
      return !closing;
    });
    return closing;
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final next = <String, Object>{
      'revision': _revision,
      'mode': widget.mode,
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'fill': colors.onSurface.withValues(alpha: .06).toARGB32(),
      'surface': colors.surface.toARGB32(),
      'close': AppIcons.close.codePoint,
      'broken': AppIcons.imageBroken.codePoint,
      'size': MediaQuery.textScalerOf(context).scale(widget.mode == 'quote' ? 14 : 13),
      ...nativeSettingsFont(context),
      'items': [
        for (final item in widget.items)
          {
            'label': item.label,
            'icon': item.icon.codePoint,
            'hint': ?item.hint,
            'tint': ?item.tint?.toARGB32(),
            'fill': ?item.fill?.toARGB32(),
            'badge': ?item.badge,
            'dimmed': item.dimmed,
            'image': item.photo != null,
            'preview': ?_previews[item.photo],
            'open': item.onOpen != null,
            'remove': ?item.removeLabel,
          },
      ],
    };
    if (!sameNativeField(_model, next)) _model = next;
    return SizedBox(
      height: widget.height,
      width: double.infinity,
      child: NativePanelHost(
        viewType: 'dsh/native/composer_strip',
        inlineRetry: true,
        horizontalDrag: widget.mode != 'quote',
        retryKey: ValueKey('native-${widget.mode}-retry'),
        model: _model,
        onRetry: () => _lastEvent = 0,
        onAction: (call) async {
          if (!mounted || _closing) return;
          if (call.arguments case {'revision': int revision, 'index': int index, 'event': int event}) {
            if (revision != _revision || event <= _lastEvent || index < 0 || index >= widget.items.length) return;
            final item = widget.items[index];
            final callback = switch (call.method) {
              'pick' => item.onOpen,
              'remove' => item.onRemove,
              _ => null,
            };
            if (callback == null) return;
            _lastEvent = event;
            callback();
          }
        },
      ),
    );
  }
}

/// Release both the encoded data and descriptor even when the file is broken.
/// For very wide or tall inputs keep the shorter side at least one pixel.
Future<Uint8List?> composerPreview(Uint8List bytes) async {
  final buffer = await ui.ImmutableBuffer.fromUint8List(bytes);
  ui.ImageDescriptor? descriptor;
  ui.Codec? codec;
  ui.Image? image;
  try {
    descriptor = await ui.ImageDescriptor.encoded(buffer);
    final width = descriptor.width;
    final height = descriptor.height;
    final longest = width > height ? width : height;
    int dimension(int size) => longest <= 160 ? size : (160 * size / longest).round().clamp(1, 160);
    codec = await descriptor.instantiateCodec(targetWidth: dimension(width), targetHeight: dimension(height));
    image = (await codec.getNextFrame()).image;
    return (await image.toByteData(format: ui.ImageByteFormat.png))?.buffer.asUint8List();
  } on Exception {
    // The broken thumbnail remains removable. The gallery owns the original.
    return null;
  } finally {
    image?.dispose();
    codec?.dispose();
    descriptor?.dispose();
    buffer.dispose();
  }
}
