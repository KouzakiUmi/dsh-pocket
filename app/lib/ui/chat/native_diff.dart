part of 'diff_page.dart';

String _counts(int added, int removed) =>
    [if (added > 0 || removed == 0) '+$added', if (removed > 0) '−$removed'].join(' ');

List<String> _fileFacts(FileChange file, L10n l10n) => [
  if (file.operationWithoutHunks case final op? when file.hunks.isEmpty)
    op.label
  else if (file.created)
    l10n.activityDiffNewFile
  else if (file.edits > 1)
    l10n.activityDiffEditCount(file.edits),
  if (!file.created && file.hunks.isNotEmpty && !file.hunks.any((h) => h.numbered)) l10n.activityDiffUnknownLines,
];

// Only the selected file crosses the channel. Split very long visual lines
// without splitting a surrogate pair or assigning extra source line numbers.
Iterable<List<List<Object?>>> _batches(FileChange file) sync* {
  var batch = <List<Object?>>[];
  var chars = 0;
  for (final row in _rowsOf(file)) {
    final (kind, text, oldNo, newNo) = switch (row) {
      _HunkRow(:final text) => ('hunk', text, null, null),
      _LineRow(:final kind, :final text, :final oldNo, :final newNo) => (kind.name, text, oldNo, newNo),
    };
    var start = 0;
    do {
      var end = math.min(start + 16000, text.length);
      if (end < text.length && (text.codeUnitAt(end - 1) & 0xfc00) == 0xd800) end--;
      if (batch.length == 512 || chars + end - start > 64000) {
        yield batch;
        batch = [];
        chars = 0;
      }
      batch.add([kind, text.substring(start, end), start == 0 ? oldNo : null, start == 0 ? newNo : null]);
      chars += end - start;
      start = end;
    } while (start < text.length);
  }
  if (batch.isNotEmpty) yield batch;
}

Map<String, Object> _displayFile(FileChange file, L10n l) {
  final counts = _counts(file.added, file.removed);
  return {
    'name': file.fileName,
    'directory': file.directory,
    'change': file.hunks.isEmpty ? file.operationWithoutHunks?.label ?? counts : counts,
    'complete': file.hasCompletePatch,
    'facts': [
      if (file.hasCompletePatch || file.hunks.isNotEmpty) counts,
      ..._fileFacts(file, l),
      if (!file.hasCompletePatch) file.hunks.isEmpty ? l.alpha4NoPatchHunks : l.alpha4SomePatchHunks,
    ].join(' · '),
    'semantics': file.hasCompletePatch
        ? l.activityDiffFileSemantics(file.shownPath, file.added, file.removed)
        : '${file.shownPath} · ${l.alpha4NoPatchHunks}',
  };
}

class _NativeDiff extends StatefulWidget {
  const _NativeDiff({
    super.key,
    required this.files,
    required this.index,
    required this.wrap,
    required this.title,
    required this.summary,
    required this.onAction,
  });

  final List<FileChange> files;
  final int index;
  final bool wrap;
  final String title, summary;
  final Future<void> Function(String, int, bool) onAction;

  @override
  State<_NativeDiff> createState() => _NativeDiffState();
}

class _NativeDiffState extends State<_NativeDiff> {
  static const _name = 'dsh/native/change_diff';
  MethodChannel? _channel;
  Timer? _timeout;
  int _attempt = 0;
  int _revision = 0;
  late int _index = widget.index;
  late bool _wrap = widget.wrap;
  bool _available = false;
  bool _ready = false;
  bool _failed = false;

  @override
  void initState() {
    super.initState();
    _start();
  }

  void _start() {
    _available = _failed = _ready = false;
    _revision = 0;
    _timeout = Timer(const Duration(seconds: 4), _fail);
    unawaited(_check(++_attempt));
  }

  Future<void> _check(int attempt) async {
    try {
      final available = await const MethodChannel(_name).invokeMethod<bool>('available');
      if (!mounted || _failed || attempt != _attempt) return;
      if (available != true) return _fail();
      setState(() => _available = true);
    } on Object {
      if (attempt == _attempt) _fail();
    }
  }

  void _fail() {
    if (!mounted || _failed) return;
    _timeout?.cancel();
    _channel?.setMethodCallHandler(null);
    _channel = null;
    setState(() => _failed = true);
  }

  Future<void> _sendRows(MethodChannel channel, int revision) async {
    bool current() => mounted && identical(channel, _channel) && revision == _revision;
    try {
      final index = _index;
      final batches = _batches(widget.files[index]).iterator;
      var more = batches.moveNext();
      do {
        final rows = more ? batches.current : const [];
        more = more && batches.moveNext();
        final accepted = await channel
            .invokeMethod<bool>('rows', {'index': index, 'revision': revision, 'rows': rows, 'last': !more})
            .timeout(const Duration(seconds: 4));
        if (!current()) return;
        if (accepted != true) return _fail();
      } while (more);
    } on Object {
      if (current()) _fail();
    }
  }

  Future<void> _created(int id, int attempt) async {
    if (!mounted || _failed || attempt != _attempt) return;
    _channel?.setMethodCallHandler(null);
    _ready = false;
    _revision = 0;
    final channel = _channel = MethodChannel('$_name/$id');
    final l = context.l10n;
    final c = Theme.of(context).colorScheme;
    final d = DshColors.of(context);
    channel.setMethodCallHandler((call) async {
      if (!mounted || !_ready || _failed || !identical(channel, _channel)) return;
      if (call.arguments case {'index': final int index, 'wrap': final bool wrap, 'revision': final int revision}) {
        if (index < 0 || index >= widget.files.length || revision < _revision) return;
        if (call.method == 'state') {
          _wrap = wrap;
          if (revision > _revision) {
            _index = index;
            _revision = revision;
            unawaited(_sendRows(channel, revision));
          }
        }
        if (revision != _revision || index != _index) return;
        await widget.onAction(call.method, index, wrap);
      }
    });
    try {
      final accepted = await channel.invokeMethod<bool>('render', {
        'index': _index,
        'wrap': _wrap,
        'title': widget.title,
        'summary': widget.summary,
        'back': l.commonBack,
        'copyPath': l.activityDiffCopyPath,
        'copyPatch': l.activityDiffCopy,
        'wrapLabel': l.activityDiffWrap,
        'noWrapLabel': l.activityDiffNoWrap,
        'empty': l.activityDiffEmpty,
        'colors': {
          'surface': c.surface.toARGB32(),
          'primary': c.primary.toARGB32(),
          'active': c.primaryContainer.toARGB32(),
          'activeText': c.onPrimaryContainer.toARGB32(),
          'well': d.codeWellBg.toARGB32(),
          'text': d.codeWellFg.toARGB32(),
          'number': d.lineNumberFg.toARGB32(),
          'hunkBg': d.codeWellHeader.toARGB32(),
          'hunkFg': d.diffHunkFg.toARGB32(),
          'addBg': d.diffAddBg.toARGB32(),
          'addFg': d.diffAddFg.toARGB32(),
          'delBg': d.diffDelBg.toARGB32(),
          'delFg': d.diffDelFg.toARGB32(),
          'muted': d.textTertiary.toARGB32(),
        },
        'files': [for (final file in widget.files) _displayFile(file, l)],
      });
      if (!mounted || _failed || !identical(channel, _channel)) return;
      if (accepted != true) return _fail();
      _timeout?.cancel();
      _ready = true;
      await _sendRows(channel, _revision);
    } on Object {
      if (identical(channel, _channel)) _fail();
    }
  }

  @override
  void dispose() {
    _timeout?.cancel();
    _channel?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (_failed) {
      final l = context.l10n;
      return Center(
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(l.commonFailedTryAgain),
              Wrap(
                children: [
                  TextButton(onPressed: () => Navigator.of(context).maybePop(), child: Text(l.commonBack)),
                  FilledButton(onPressed: () => setState(_start), child: Text(l.commonRetry)),
                ],
              ),
            ],
          ),
        ),
      );
    }
    if (!_available) return const Center(child: CircularProgressIndicator());
    final attempt = _attempt;
    return AndroidView(
      viewType: _name,
      onPlatformViewCreated: (id) => _created(id, attempt),
      gestureRecognizers: const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)},
    );
  }
}
