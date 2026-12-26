part of 'message_selection.dart';

typedef _MessageRow = ({int index, double height, List<_MessageRun> cells});

typedef _NativeTableLook = ({
  MdTable table,
  TextStyle style,
  TextScaler scaler,
  TextDirection direction,
  ThemeData theme,
  String locale,
  double ratio,
});

typedef _NativeTableData = ({List<double> widths, List<String> aligns, List<List<_MessageRow>> bands, int weight});

// Table measurement shapes every cell with TextPainter. It is pure for a
// parsed table plus the current typography/theme, so reuse it when the same
// heavy message re-enters the viewport. The weighted LRU bounds retained text.
const _maxNativeTableCacheBytes = 8 * 1024 * 1024;
const _maxNativeTableCacheEntries = 24;
final _nativeTableCache = LinkedHashMap<_NativeTableLook, _NativeTableData>();
int _nativeTableCacheWeight = 0;

@visibleForTesting
int debugNativeTableLayoutCount = 0;

@visibleForTesting
int get debugNativeTableCacheWeight => _nativeTableCacheWeight;

@visibleForTesting
void clearNativeTableLayoutCache() {
  _nativeTableCache.clear();
  _nativeTableCacheWeight = 0;
}

/// Measure the whole table once so all platform views use the same columns.
/// Split exceptionally tall cells at line boundaries, never inside a span
/// without also rebasing its selection and link offsets.
Widget? _messageTable(
  BuildContext context,
  MessageSelection message,
  MdTable table,
  TextStyle style, {
  required bool live,
}) {
  watchNativeChatCacheMemory(clearNativeMessageCaches);
  final rows = [table.header, ...table.rows];
  final count = rows.fold(0, (n, row) => math.max(n, row.cells.length));
  if (count == 0) return null;
  final widths = List.filled(count, 24.0);
  final aligns = [
    for (var col = 0; col < count; col++)
      if (col < table.aligns.length && table.aligns[col] != MdAlign.none) table.aligns[col].name else 'start',
  ];
  final scaler = MediaQuery.textScalerOf(context);
  final direction = Directionality.of(context);
  final limit = math.min(1300.0, 3000 / MediaQuery.devicePixelRatioOf(context));
  final look = (
    table: table,
    style: style,
    scaler: scaler,
    direction: direction,
    theme: Theme.of(context),
    locale: context.l10n.localeName,
    ratio: MediaQuery.devicePixelRatioOf(context),
  );
  final cached = _nativeTableCache.remove(look);
  if (cached != null) {
    _nativeTableCache[look] = cached;
    return _ReplyTable(
      message: message,
      style: style,
      live: live,
      widths: cached.widths,
      aligns: cached.aligns,
      bands: cached.bands,
    );
  }
  debugNativeTableLayoutCount++;
  final bands = <List<_MessageRow>>[];
  var height = 0.0;
  for (final (index, row) in rows.indexed) {
    final slices = <List<_MessageRun>>[];
    final heights = <double>[];
    for (final (col, cell) in row.cells.indexed) {
      final document = NativeMessageDocument(context)..nodes(cell.content);
      if (!document.supportsInline) return null;
      final text = document.out.toString();
      final painter = TextPainter(
        text: TextSpan(
          text: text,
          style: index == 0 ? style.copyWith(fontWeight: FontWeight.w600) : style,
        ),
        textScaler: scaler,
        textDirection: direction,
      )..layout(maxWidth: MarkdownBody.maxColumnWidth - 24);
      final width = (painter.maxIntrinsicWidth.ceilToDouble() + 24).clamp(24.0, MarkdownBody.maxColumnWidth);
      widths[col] = math.max(widths[col], width);
      final parts = _messageParts(painter, text, math.max(1.0, limit - 16));
      painter.dispose();
      final _MessageRun run = (text: text, spans: document.spans, links: document.links);
      for (final (n, part) in parts.indexed) {
        if (n == slices.length) {
          slices.add(List.filled(count, _emptyRun));
          heights.add(0);
        }
        heights[n] = math.max(heights[n], part.height + 16);
        slices[n][col] = _messageRun(run, part);
      }
    }
    for (final (n, cells) in slices.indexed) {
      if (bands.isEmpty || height + heights[n] > limit) {
        bands.add([]);
        height = 0;
      }
      bands.last.add((index: index, height: heights[n], cells: cells));
      height += heights[n];
    }
  }
  final weight = bands.fold<int>(0, (total, band) {
    return total +
        band.fold<int>(0, (subtotal, row) {
          return subtotal +
              row.cells.fold<int>(0, (cellTotal, cell) {
                return cellTotal + cell.text.length * 2 + cell.links.length * 32 + cell.spans.length * 32;
              });
        });
  });
  for (final band in bands) {
    final bandWeight = band.fold<int>(64, (subtotal, row) {
      return subtotal +
          row.cells.fold<int>(64, (cellTotal, cell) {
            return cellTotal + cell.text.length * 2 + cell.links.length * 32 + cell.spans.length * 32 + 64;
          });
    });
    if (bandWeight > defaultMaxNativePanelPayloadBytes) throw _NativePayloadTooLarge();
  }
  if (weight <= _maxNativeTableCacheBytes) {
    while (_nativeTableCache.isNotEmpty &&
        (_nativeTableCache.length >= _maxNativeTableCacheEntries ||
            _nativeTableCacheWeight + weight > _maxNativeTableCacheBytes)) {
      _nativeTableCacheWeight -= _nativeTableCache.remove(_nativeTableCache.keys.first)!.weight;
    }
    _nativeTableCache[look] = (widths: widths, aligns: aligns, bands: bands, weight: weight);
    _nativeTableCacheWeight += weight;
  }
  return _ReplyTable(message: message, style: style, live: live, widths: widths, aligns: aligns, bands: bands);
}

class _ReplyTable extends ConsumerStatefulWidget {
  const _ReplyTable({
    required this.message,
    required this.style,
    required this.live,
    required this.widths,
    required this.aligns,
    required this.bands,
  });

  final MessageSelection message;
  final TextStyle style;
  final bool live;
  final List<double> widths;
  final List<String> aligns;
  final List<List<_MessageRow>> bands;

  @override
  ConsumerState<_ReplyTable> createState() => _ReplyTableState();
}

class _ReplyTableState extends ConsumerState<_ReplyTable> {
  // Local to one mounted table. Never use session or message identifiers.
  static int _nextGroup = 0;
  final _group = ++_nextGroup;

  @override
  Widget build(BuildContext context) {
    final theme = DshThemeStyle.of(context);
    final style = widget.style;
    final role = theme.components.useReadingFontForReply ? theme.typography.readingFont : 'system';
    final font = nativeUiFontFields(theme, role: role, family: style.fontFamily);
    final table = MarkdownBody.replyTheme(context, tint: ref.watch(tableTintProvider)).styleSheet.table!;
    int fill(int index) {
      if (index == 0) return table.headerBackground!.toARGB32();
      return index.isEven ? table.rowStripeColor?.toARGB32() ?? 0 : 0;
    }

    // Android rounds each cell and grid line independently to whole pixels.
    final ratio = MediaQuery.devicePixelRatioOf(context);
    final rule = math.max(1, (ratio * .5).round());
    final total =
        (widget.widths.fold(0, (px, w) => px + (w * ratio).round()) + rule * (widget.widths.length + 1)) / ratio;
    return LayoutBuilder(
      builder: (context, constraints) {
        final width = math.min(
          total,
          constraints.hasBoundedWidth ? constraints.maxWidth : MediaQuery.sizeOf(context).width,
        );
        final bands = widget.bands;
        return Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            for (final (index, band) in bands.indexed)
              // Tall tables mount only the bands near the viewport.
              _LazyNativePart(
                key: ValueKey('native-part-$index'),
                lazy: bands.length > 1,
                width: width,
                height: band.fold(0.0, (h, row) => h + row.height),
                builder: (height, onMeasuredHeight, onSelection) => _InlineMessage(
                  width: width,
                  message: widget.message,
                  run: _emptyRun,
                  cells: [for (final row in band) row.cells],
                  fields: {
                    'group': _group,
                    'grid': table.borderColor!.toARGB32(),
                    'widths': widget.widths,
                    'aligns': widget.aligns,
                    'rows': [
                      for (final row in band)
                        {
                          'header': row.index == 0,
                          'fill': fill(row.index),
                          'cells': [for (final cell in row.cells) cell.model],
                        },
                    ],
                  },
                  first: index == 0,
                  split: true,
                  markdown: true,
                  live: widget.live && index == bands.length - 1,
                  style: style,
                  font: font,
                  initialHeight: height,
                  onMeasuredHeight: onMeasuredHeight,
                  onSelection: onSelection,
                ),
              ),
          ],
        );
      },
    );
  }
}
