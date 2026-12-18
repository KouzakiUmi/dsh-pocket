import 'dart:async';
import 'dart:io' show Platform;

import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/l10n.dart';
import '../common/brief_notice.dart';
import 'chat_rows.dart';
import 'native_chat_projection.dart';

export 'native_chat_projection.dart' show nativeChatSnapshot;

const _channel = MethodChannel('io.github.kouzakiumi.dsh_pocket/native_chat_reader');
bool get nativeChatReaderAvailable => !kIsWeb && Platform.isAndroid;

typedef _Rows = List<Map<String, Object>>;

/// One visible Android window, fed from the chat's existing subscription.
/// Only bounded, redacted text and a local token cross the platform channel.
class NativeChatLink with WidgetsBindingObserver {
  NativeChatLink._({
    required this.scope,
    required this.isCurrent,
    required this.onClosed,
    required this.onQuote,
    required this.companion,
    required this.externalAgent,
    required this.shownImages,
    required this.labels,
  });

  static int _nextToken = 0;
  static NativeChatLink? _active;
  final int _token = ++_nextToken;
  final Object scope;
  final bool Function() isCurrent;
  final VoidCallback onClosed;
  final ValueChanged<String>? onQuote;
  final bool companion, externalAgent;
  final Set<String> Function()? shownImages;
  final L10n labels;
  final _projection = NativeChatProjection();
  late List<ChatRow> _source;
  late bool _running;
  late _Rows _sent;
  _Rows? _previous;
  late String _subtitle;
  int _revision = 0;
  Timer? _timer;
  bool _pending = false, _busy = true, _paused = false;

  bool get _visible => identical(this, _active);

  static NativeChatLink? open(
    BuildContext context,
    List<ChatRow> source, {
    required Object scope,
    required bool Function() isCurrent,
    required VoidCallback onClosed,
    required bool running,
    ValueChanged<String>? onQuote,
    bool companion = false,
    bool externalAgent = false,
    Set<String> Function()? shownImages,
  }) {
    final l = context.l10n;
    if (!isCurrent()) return null;
    final link =
        NativeChatLink._(
            scope: scope,
            isCurrent: isCurrent,
            onClosed: onClosed,
            onQuote: onQuote,
            companion: companion,
            externalAgent: externalAgent,
            shownImages: shownImages,
            labels: l,
          )
          .._source = source
          .._running = running;
    final initial = link._snapshot();
    if (initial.rows.isEmpty) {
      ScaffoldMessenger.maybeOf(context)?.showBriefNotice(l.nativeReaderUnavailable);
      return null;
    }
    _active?.close();
    _active = link;
    link._sent = initial.rows;
    link._subtitle = initial.subtitle;
    WidgetsBinding.instance.addObserver(link);
    _channel.setMethodCallHandler(link._onMessage);
    final colors = Theme.of(context).colorScheme;
    unawaited(
      link._show(context, {
        'token': link._token,
        'rows': link._sent,
        'labels': {
          'title': l.nativeReaderTitle,
          'subtitle': link._subtitle,
          'start': l.chatOutputToStart,
          'end': l.chatOutputToEnd,
          'copy': l.commonCopy,
          'copied': l.commonCopied,
          if (onQuote != null) 'quote': l.chatQuote,
          'close': l.commonClose,
          'search': l.nativeReaderSearch,
          'empty': l.nativeReaderEmpty,
          'clear': l.commonClear,
          'failed': l.commonFailed,
        },
        'colors': {
          'surface': colors.surface.toARGB32(),
          'text': colors.onSurface.toARGB32(),
          'muted': colors.onSurfaceVariant.toARGB32(),
          'mine': colors.primaryContainer.toARGB32(),
          'mineText': colors.onPrimaryContainer.toARGB32(),
          'other': colors.surfaceContainerHigh.toARGB32(),
        },
      }),
    );
    return link;
  }

  ({_Rows rows, String subtitle}) _snapshot() {
    final data = _projection.project(
      _source,
      you: labels.hiveYou,
      assistant: externalAgent ? labels.nativeReaderAgent : 'DSH',
      companion: companion,
      externalAgent: externalAgent,
      shownImages: shownImages,
    );
    final status = _running ? labels.commonRunning : labels.agentLiveIdle;
    return (
      rows: data.rows,
      subtitle: '$status · ${data.limited ? labels.nativeReaderLimited : labels.nativeReaderLive}',
    );
  }

  Future<bool> _invoke(String method, Map<String, Object> args) async {
    try {
      return await _channel.invokeMethod<bool>(method, args).timeout(const Duration(seconds: 5)) == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } on TimeoutException {
      return false;
    }
  }

  Future<void> _show(BuildContext context, Map<String, Object> args) async {
    final ok = await _invoke('open', args);
    if (!_visible) return;
    if (!ok || !isCurrent()) {
      close();
      if (!ok && context.mounted) ScaffoldMessenger.maybeOf(context)?.showBriefNotice(labels.nativeReaderUnavailable);
      return;
    }
    _busy = false;
    _schedule();
  }

  Future<void> _onMessage(MethodCall call) async {
    final args = call.arguments;
    if (!_visible || call.method != 'closed' || args is! Map || args['token'] != _token) return;
    final quote = args['quote'];
    final acceptQuote =
        !_paused &&
        onQuote != null &&
        quote is String &&
        (_sent.any((r) => r['text'] == quote) || (_previous?.any((r) => r['text'] == quote) ?? false)) &&
        isCurrent();
    _detach();
    if (acceptQuote) onQuote!(quote);
  }

  void update(List<ChatRow> source, {required Object scope, required bool running, required bool needsInput}) {
    if (!_visible) return;
    if (scope != this.scope || needsInput || !isCurrent()) {
      close();
      return;
    }
    if (identical(source, _source) && running == _running) return;
    _source = source;
    _running = running;
    _pending = true;
    _schedule();
  }

  // Coalesce fast token arrivals, including updates while Android is still
  // constructing the dialog. At most one revision awaits acknowledgement.
  void _schedule() {
    if (!_visible || _busy || _paused || !_pending) return;
    _timer ??= Timer(const Duration(milliseconds: 80), _flush);
  }

  Future<void> _flush() async {
    _timer = null;
    if (!_visible || _paused || _busy) return;
    if (!isCurrent()) return close();
    _pending = false;
    final next = _snapshot();
    final delta = _windowSlide(_sent, next.rows) ?? nativeChatDelta(_sent, next.rows);
    if (delta == null && next.subtitle == _subtitle) return;
    _busy = true;
    // A quote can race an update already queued on the Android main thread.
    _previous = _sent;
    _sent = next.rows;
    _subtitle = next.subtitle;
    final ok = await _invoke('update', {
      'token': _token,
      'revision': ++_revision,
      'subtitle': _subtitle,
      ..._wireDelta(delta, _previous!),
    });
    if (!_visible) return;
    if (!ok) return close();
    _previous = null;
    _busy = false;
    _schedule();
  }

  // Stable messages reuse their immutable, redacted display maps. Prove
  // identity before comparing by content so even identical consecutive
  // messages can advance the window. Fall back on any edit or cache miss.
  Map<String, Object>? _windowSlide(_Rows previous, _Rows next) {
    if (previous.length < 2 || next.length < 2 || identical(previous.first, next.first)) return null;
    final drop = previous.indexWhere((row) => identical(row, next.first), 1);
    if (drop < 1) return null;
    final retained = previous.length - drop;
    if (retained >= next.length) return null;
    for (var i = 1; i < retained; i++) {
      if (!identical(previous[drop + i], next[i])) return null;
    }
    return {'drop': drop, 'rows': next.sublist(retained)};
  }

  // Compute prefixes only on already redacted, displayable content. Changes to
  // masks, roles, truncation or earlier words always replace the affected rows.
  Map<String, Object> _wireDelta(Map<String, Object>? delta, _Rows previous) {
    if (delta == null) return const {'start': 0, 'delete': 0, 'rows': []};
    final rows = delta['rows'] as _Rows;
    if (delta['delete'] == 1 && rows.length == 1) {
      final start = delta['start'] as int;
      final old = previous[start], next = rows.single;
      final before = old['text'] as String, after = next['text'] as String;
      if (old['author'] == next['author'] &&
          old['mine'] == next['mine'] &&
          after.length > before.length &&
          after.startsWith(before)) {
        return {'start': start, 'append': after.substring(before.length)};
      }
    }
    return delta;
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // A foreground Android dialog owns window focus. Flutter can be
    // inactive for its entire lifetime, including after screen unlock.
    _paused =
        state == AppLifecycleState.paused || state == AppLifecycleState.hidden || state == AppLifecycleState.detached;
    if (_paused) {
      _timer?.cancel();
      _timer = null;
    } else {
      _pending = true;
      _schedule();
    }
  }

  void close() {
    if (!_visible) return;
    _detach();
    unawaited(_invoke('close', {'token': _token}));
  }

  void _detach() {
    _active = null;
    _channel.setMethodCallHandler(null);
    WidgetsBinding.instance.removeObserver(this);
    _timer?.cancel();
    _projection.clear();
    _source = const [];
    _previous = null;
    _sent = const [];
    onClosed();
  }
}
