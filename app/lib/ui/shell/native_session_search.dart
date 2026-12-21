part of 'session_search_page.dart';

/// Android owns the editor, keyboard and scrolling. The existing controller
/// owns host requests, debounce, title folding and archive membership.
class _NativeSessionSearch extends ConsumerStatefulWidget {
  const _NativeSessionSearch({super.key, required this.archivedOnly, this.now});

  final bool archivedOnly;
  final DateTime? now;

  @override
  ConsumerState<_NativeSessionSearch> createState() => _NativeSessionSearchState();
}

class _NativeSessionSearchState extends ConsumerState<_NativeSessionSearch> {
  int _epoch = 1;
  int _revision = 0;
  int _inputSeq = 0;
  bool _opening = false;

  void _acceptInput(Map args) {
    final seq = args['inputSeq'];
    final text = args['query'];
    final start = args['composingStart'];
    final end = args['composingEnd'];
    if (seq is! int || seq <= _inputSeq || text is! String || text.length > 200 || start is! int || end is! int) {
      return;
    }
    final noComposition = start == -1 && end == -1;
    if (!noComposition && (start < 0 || start > end || end > text.length)) return;
    // Acknowledge even a spans-only change when the controller does not
    // need another request. The editor keeps its own selection.
    setState(() => _inputSeq = seq);
    ref
        .read(sessionSearchProvider.notifier)
        .setInput(
          TextEditingValue(
            text: text,
            composing: noComposition ? TextRange.empty : TextRange(start: start, end: end),
          ),
        );
  }

  void _retryPanel() {
    setState(() {
      _epoch++;
      _inputSeq = 0;
    });
    // Preserve the controller's query and composing state. Recreating a
    // platform view is not a user commit of the unfinished word.
  }

  @override
  Widget build(BuildContext context) {
    final content = _searchContent(context, ref, widget.archivedOnly);
    final view = content.view;
    final results = content.results;
    final sessions = ref.watch(sessionsProvider);
    final owner = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final generation = connection?.client.mux.generation;
    final current = ref.watch(currentSessionProvider);
    final query = ref.watch(sessionSearchProvider.select((state) => state.text));
    final l = context.l10n;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final revision = ++_revision;
    final now = widget.now ?? DateTime.now();
    final status = content.icon == null ? view.content : ContentSearchStatus.idle;
    final pending = status == ContentSearchStatus.pending;
    final noHits = content.icon == null && results.isEmpty && !pending;
    final footer = switch (status) {
      ContentSearchStatus.pending => l.shellSearchingMessages,
      ContentSearchStatus.unsupported => l.shellHostTitleSearchOnly,
      ContentSearchStatus.failed => l.shellContentSearchFailed,
      ContentSearchStatus.ready when view.hasMore => l.shellContentSearchLimit,
      _ => null,
    };
    final rows = [...results.active, ...results.archived];
    bool ownsHost() =>
        mounted &&
        ModalRoute.of(context)?.isCurrent != false &&
        owner == ref.read(activeHostProvider) &&
        identical(connection, ref.read(activeConnectionProvider).value) &&
        identical(generation, connection?.client.mux.generation);

    Future<void> handle(MethodCall call) async {
      final args = call.arguments;
      if (!mounted ||
          args is! Map ||
          args['viewEpoch'] is! int ||
          args['viewEpoch'] != _epoch ||
          ModalRoute.of(context)?.isCurrent == false) {
        return;
      }
      if (call.method == 'back') {
        await Navigator.of(context).maybePop();
        return;
      }
      if (call.method == 'input') {
        _acceptInput(args);
        return;
      }
      // A platform view can still be showing the previous result set while
      // a new model crosses the channel. Never resolve its index against a
      // different query, host, connection, or inventory.
      if (_opening ||
          args['revision'] is! int ||
          args['revision'] != revision ||
          args['inputSeq'] is! int ||
          args['inputSeq'] != _inputSeq ||
          !ownsHost() ||
          !identical(sessions, ref.read(sessionsProvider)) ||
          !identical(view, ref.read(sessionSearchViewProvider))) {
        return;
      }
      if (call.method == 'retry') {
        if (content.retryList) {
          await ref.read(sessionsProvider.notifier).refresh();
        } else if (status == ContentSearchStatus.failed) {
          ref.read(sessionSearchProvider.notifier).retry();
        }
        return;
      }
      final index = args['index'];
      if (call.method != 'pick' || index is! int || index < 0 || index >= rows.length) return;
      final row = rows[index];
      _opening = true;
      if (!row.archived) {
        Navigator.of(context).pop(row.session.sessionId);
        return;
      }
      try {
        await _openArchived(context, ref, row.session, (id) {
          if (ownsHost()) Navigator.of(context).pop(id);
        });
      } finally {
        _opening = false;
      }
    }

    return AnnotatedRegion<SystemUiOverlayStyle>(
      value: dshSystemOverlay(theme.brightness),
      child: AppBackdrop(
        child: Scaffold(
          backgroundColor: Colors.transparent,
          body: SafeArea(
            child: NativePanelHost(
              viewType: 'dsh/native/session_search',
              eagerGestures: true,
              errorKey: const ValueKey('native-session-search-error'),
              retryKey: const ValueKey('native-session-search-retry'),
              errorMessage: l.commonFailedTryAgain,
              onRetry: _retryPanel,
              onCancel: () => Navigator.of(context).maybePop(),
              onAction: handle,
              model: {
                'viewEpoch': _epoch,
                'revision': revision,
                'inputSeq': _inputSeq,
                'query': query,
                'archivedOnly': widget.archivedOnly,
                'hint': widget.archivedOnly ? l.shellArchived : l.shellSearchChats,
                'backLabel': l.commonBack,
                'clearLabel': l.commonClear,
                'archivedLabel': l.shellArchived,
                'bg': Colors.transparent.toARGB32(),
                'fg': colors.onSurface.toARGB32(),
                'muted': colors.onSurfaceVariant.toARGB32(),
                'accent': colors.primary.toARGB32(),
                'divider': colors.outlineVariant.toARGB32(),
                'selectedFill': sessionSelectionColor(context).toARGB32(),
                ...nativeCardFields(context, SearchCapsule.fillOf(context)),
                'notice': ?(noHits ? l.shellNoMatchingChats : content.title),
                'detail': ?(noHits ? l.shellSearchDifferentKeywords : content.detail),
                'footer': ?footer,
                'loading': pending || content.icon == AppIcons.loading,
                if (content.retryList || status == ContentSearchStatus.failed) 'retryLabel': l.commonRetry,
                'rows': [for (final row in rows) _nativeResult(context, row, results, current, now)],
              },
            ),
          ),
        ),
      ),
    );
  }
}

List<int> _offsets(List<MatchRange> ranges) => [
  for (final range in ranges) ...[range.start, range.end],
];

Map<String, Object> _nativeResult(
  BuildContext context,
  SessionSearchResult result,
  SessionSearchResults results,
  String? current,
  DateTime now,
) {
  final row = _SearchRow(context, result, results.terms, results.showFolders, now);
  return {
    'title': row.title,
    'titleRanges': _offsets(row.titleRanges),
    'date': row.date,
    'semantics': row.semantics,
    'archived': result.archived,
    'running': result.session.running,
    'current': current == result.session.sessionId,
    'folder': ?row.folder,
    if (row.folder != null) 'folderRanges': _offsets(row.folderRanges),
    if (row.excerpt case final excerpt?) ...{'excerpt': excerpt.text, 'excerptRanges': _offsets(excerpt.ranges)},
  };
}
