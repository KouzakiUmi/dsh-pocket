import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart' show PlatformException;

import 'native_session_bridge.dart';

/// Preserve the ordering of one native drain across the async Dart boundary.
/// A baseline/turn start resets the rate window before its live samples apply.
typedef NativeChatUpdate = ({SessionFollowEpoch epoch, List<DshEvent> events, List<NativeRateSample> samples});

/// A direct link can open before the session list knows the parent route.
/// Switching to the child-aware reader is expected in that case.
final class NativeSubagentSession implements Exception {
  const NativeSubagentSession();
}

/// Adapts the passive native session bridge to the Dart chat event contract.
///
/// The adapter owns one native registration, but never owns the shared bridge.
/// Opening only establishes the registration and emits a sync marker; the
/// controller explicitly calls [requestSync] when it wants a snapshot or tail.
class NativeChatFollow {
  NativeChatFollow({
    required this.bridge,
    required this.client,
    required this.sessionId,
    required this.binding,
    required this.host,
    this.hostHeader,
    this.cookie,
  });

  static const _syncCoalescing = Duration(milliseconds: 32);
  static const _baselineTimeout = Duration(seconds: 15);
  static final _assistantRowKey = RegExp(r'^m[0-9]+\.[0-9]+$');

  final NativeSessionBridge bridge;
  final DshClient client;
  final String sessionId;
  final int binding;
  final String host;
  final String? hostHeader;
  final String? cookie;

  int Function() sinceSeq = () => -1;
  void Function(NativeSessionDraft?)? onDraft;
  void Function(Object error, StackTrace stack)? onFallback;

  bool _paused = false;
  bool get paused => _paused;
  set paused(bool value) {
    _paused = value;
    // During another Dart outage the next mux connection owns rebaseline.
    if (value) _wakePublicationWaiter();
  }

  StreamController<NativeChatUpdate> _eventsController = StreamController<NativeChatUpdate>.broadcast();
  StreamController<NativeSessionStopped> _stoppedController = StreamController<NativeSessionStopped>.broadcast();

  Object? _owner;
  int? _lifetime;
  int? _generation;
  int? _registration;
  int? _attempt;
  SessionFollowEpoch? _epoch;
  NativeSessionDraft? _draft;
  NativeSessionPublished? _earlyPublished;
  NativeSessionStopped? _earlyStopped;
  Completer<void>? _ready;
  var _isOpen = false;
  var _fallbackReported = false;
  var _lifecycle = 0;
  var _epochFresh = false;
  var _baselineReceived = false;

  StreamSubscription<NativeSessionPublished>? _publishedSubscription;
  StreamSubscription<int>? _authSubscription;
  StreamSubscription<NativeSessionStopped>? _stoppedSubscription;

  Future<NativeSessionOpened>? _openFuture;
  Future<void>? _closeFuture;
  Future<void>? _retiring;
  Timer? _syncTimer;
  var _syncRequested = false;
  var _baselineRequested = false;
  var _syncing = false;
  Completer<void>? _nextPublication;
  Completer<void>? _syncCompletion;
  Object? _syncCompletionOwner;

  Stream<NativeChatUpdate> get updates => _eventsController.stream;
  Stream<NativeSessionStopped> get stopped => _stoppedController.stream;
  NativeSessionDraft? get draft => _draft;
  bool get isOpen => _isOpen;

  bool _quiet = false;
  bool get quiet => _quiet;

  Future<NativeSessionOpened> open({bool force = false, bool quiet = false}) {
    if (quiet != _quiet) force = true;
    _quiet = quiet;
    if (!force && _openFuture != null) return _openFuture!;
    if (!force && _isOpen && _generation != null && _registration != null) {
      return Future.value(NativeSessionOpened(_generation!, _registration!));
    }

    final epoch = ++_lifecycle;
    final previous = _openFuture;
    final closing = _closeFuture;
    late final Future<NativeSessionOpened> tracked;
    tracked = _openSession(epoch, previous: previous, closing: closing).whenComplete(() {
      if (identical(_openFuture, tracked)) _openFuture = null;
    });
    _openFuture = tracked;
    return tracked;
  }

  Future<NativeSessionOpened> _openSession(
    int epoch, {
    Future<NativeSessionOpened>? previous,
    Future<void>? closing,
  }) async {
    if (previous != null) {
      // A forced resync can arrive while the original open is waiting for
      // publication or its baseline. Retire that registration and wake those
      // waiters now. Still wait for an outstanding bridge.open to clean up.
      if (_isOpen) await _shutdown();
      try {
        await previous;
      } on Object {
        // A forced open replaces a failed predecessor as well as a live one.
      }
    }
    if (closing != null) {
      try {
        await closing;
      } on Object {
        // Close is best effort; a later explicit open may still attach again.
      }
    }
    if (epoch != _lifecycle) throw StateError('Native chat follow was closed while opening');

    await _shutdown();
    if (epoch != _lifecycle) throw StateError('Native chat follow was closed while opening');

    final token = Object();
    _owner = token;
    _fallbackReported = false;
    _isOpen = true;
    paused = false;
    _earlyPublished = null;
    _earlyStopped = null;
    _baselineReceived = false;
    _ready = Completer<void>();
    try {
      if (bridge.lifetime == null) await bridge.ensureAttached();
      if (!identical(_owner, token) || epoch != _lifecycle) {
        throw StateError('Native chat follow was closed while attaching');
      }
      final lifetime = bridge.lifetime;
      if (lifetime == null) throw StateError('Native session bridge is not attached');
      _lifetime = lifetime;
      _subscribe(token);

      if (bridge.needsCleanup(sessionId)) {
        final retired = await bridge.confirmRetired(sessionId);
        if (!retired || !identical(_owner, token) || epoch != _lifecycle || bridge.lifetime != lifetime) {
          throw StateError('Native registration could not be replaced');
        }
      }
      final attempt = _attempt = bridge.nextAttempt();
      final opened = await bridge.open(
        attempt: attempt,
        binding: binding,
        host: host,
        hostHeader: hostHeader,
        cookie: cookie,
        session: sessionId,
        quiet: _quiet,
      );
      if (!identical(_owner, token) || epoch != _lifecycle || bridge.lifetime != lifetime) {
        await _closeRegistration(lifetime, opened.registration, attempt);
        throw StateError('Native chat follow was closed while opening');
      }

      _generation = opened.generation;
      _registration = opened.registration;
      _epoch = SessionFollowEpoch(generation: client.mux.generation);
      _epochFresh = true;
      _startEpoch(_epoch!);
      final earlyStopped = _earlyStopped;
      if (earlyStopped != null) {
        if (earlyStopped.registration == opened.registration) {
          throw StateError('Native session stopped while opening');
        }
        _earlyStopped = null;
      }
      final earlyPublished = _earlyPublished;
      if (earlyPublished != null) {
        if (earlyPublished.registration == opened.registration) {
          _completeReady();
        }
        _earlyPublished = null;
      }
      await _ready!.future.timeout(const Duration(seconds: 10));
      if (!identical(_owner, token) || epoch != _lifecycle || bridge.lifetime != lifetime) {
        throw StateError('Native chat follow changed while waiting for its baseline');
      }
      await requestSync(immediate: true, baseline: true).timeout(_baselineTimeout);
      if (!identical(_owner, token) || epoch != _lifecycle || bridge.lifetime != lifetime) {
        throw StateError('Native chat follow changed while waiting for its baseline');
      }
      if (!_baselineReceived) throw StateError('Native chat follow did not return its first baseline');
      return opened;
    } on Object catch (error, stack) {
      if (identical(_owner, token)) {
        await _fail(token, error, stack);
      } else if (_fallbackReported && epoch == _lifecycle) {
        // A transport failure wakes the first-publication waiter as it shuts
        // down. Let the original error reach onFallback before this open
        // reports that its registration was retired.
        await _retiring;
      }
      rethrow;
    }
  }

  void _startEpoch(SessionFollowEpoch epoch) =>
      _eventsController.add((epoch: epoch, events: [SessionSyncEvent(epoch)], samples: const []));

  Future<HistoryPage> history({
    required int before,
    required int through,
    bool lookupOnly = false,
    bool receiptLookup = false,
  }) async {
    final epoch = _epoch;
    final registration = _registration;
    bool current() =>
        !paused &&
        _isOpen &&
        _baselineReceived &&
        epoch != null &&
        identical(_epoch, epoch) &&
        epoch.isCurrent &&
        identical(epoch.generation, client.mux.generation) &&
        _registration == registration &&
        bridge.generation == _generation &&
        bridge.lifetime == _lifetime;
    if (registration == null || !current()) throw StateError('Native history is not ready');
    try {
      final page = await bridge.history(
        sessionId,
        registration,
        before: before,
        through: through,
        lookupOnly: lookupOnly,
        receiptLookup: receiptLookup,
      );
      if (!current()) throw StateError('Native history request was retired');
      return page;
    } on PlatformException catch (error) {
      if (error.code != 'payload_too_large' || !current() || client.subagentRoute(sessionId) != null) rethrow;
      // A single large record cannot be split. Read just that message over
      // the existing RPC connection, without restarting the live subscription.
      // Read-only lookups must retain their original fork/receipt boundaries.
      final page = lookupOnly
          ? await client.history(sessionId, throughSeq: before - 1, turnWindow: const TurnWindow(4, 2))
          : await client.history(
              sessionId,
              throughSeq: through,
              beforeSeq: before,
              maxMessages: receiptLookup ? 500 : 1,
            );
      if (!current() || client.subagentRoute(sessionId) != null) throw StateError('History owner changed');
      final first = before - page.events.length;
      if (first < 0 || page.events.isEmpty) throw const FormatException('Missing history prefix');
      for (var i = 0; i < page.events.length; i++) {
        final event = page.events[i];
        if (event.seq != first + i || event.type.isEmpty) throw const FormatException('Invalid history sequence');
      }
      return page;
    }
  }

  Future<void> rebaseline({bool immediate = true}) async {
    // Until open returns, it owns creation of the first mux-bound epoch.
    if (!_isOpen || paused || _registration == null) return;
    final token = _owner;
    if (token == null) return;
    _baselineReceived = false;
    _epoch?.retire();
    final epoch = _epoch = SessionFollowEpoch(generation: client.mux.generation);
    _epochFresh = true;
    _startEpoch(epoch);
    // Reconnect can precede the first publication. The in-flight open will
    // request its baseline for this fresh epoch once the bridge is ready.
    if (_ready?.isCompleted != true) return;
    try {
      await requestSync(immediate: immediate, baseline: true).timeout(_baselineTimeout);
      if (identical(_owner, token) && identical(_epoch, epoch) && !paused && !_baselineReceived) {
        throw StateError('Native chat follow did not return a fresh baseline');
      }
    } on Object catch (error, stack) {
      if (identical(_owner, token) && identical(_epoch, epoch) && !paused) await _fail(token, error, stack);
    }
  }

  Future<void> requestSync({bool immediate = false, bool baseline = false}) {
    if (!_isOpen || paused || _ready?.isCompleted != true) return Future<void>.value();
    if (baseline) _baselineRequested = true;

    final completion = _syncCompletion ??= Completer<void>();
    _syncCompletionOwner ??= _owner;
    _syncRequested = true;
    _wakePublicationWaiter();
    if (immediate) {
      _syncTimer?.cancel();
      _syncTimer = null;
      _startSync();
    } else if (!_syncing && _syncTimer == null) {
      _syncTimer = Timer(_syncCoalescing, () {
        _syncTimer = null;
        _startSync();
      });
    }
    return completion.future;
  }

  void _startSync() {
    if (_syncing || !_syncRequested || !_isOpen || paused) return;
    _syncing = true;
    unawaited(_drainSync(_owner!));
  }

  Future<void> _drainSync(Object token) async {
    try {
      while (identical(_owner, token) && _isOpen && !paused && _syncRequested) {
        final baseline = _baselineRequested;
        _baselineRequested = false;
        _syncRequested = false;
        final lifetime = _lifetime;
        final generation = _generation;
        final registration = _registration;
        if (lifetime == null || generation == null || registration == null) break;
        await _syncOnce(token, lifetime, generation, registration, baseline: baseline);
      }
    } on Object catch (error, stack) {
      if (identical(_owner, token)) await _fail(token, error, stack);
    } finally {
      // A retired bridge request can finish after the next registration
      // started draining. It owns neither the new lock nor its completion.
      _completeSync(token);
      if (identical(_owner, token)) {
        _syncing = false;
        if (_isOpen && _syncRequested) _startSync();
      }
    }
  }

  Future<void> _syncOnce(Object token, int lifetime, int generation, int registration, {required bool baseline}) async {
    final requestEpoch = _epoch;
    try {
      final cursor = sinceSeq();
      if (cursor < -1) throw StateError('Invalid native chat follow cursor');
      if (requestEpoch == null ||
          !requestEpoch.isCurrent ||
          !identical(requestEpoch.generation, client.mux.generation)) {
        throw StateError('Invalid native chat follow request epoch');
      }

      final result = await bridge.sync(sessionId, registration, sinceSeq: cursor, baseline: baseline);
      if (!identical(_owner, token)) return;
      if (bridge.lifetime != lifetime) throw StateError('Native chat follow lifetime changed');
      if (!_syncIsCurrent(token, lifetime, generation, registration) || paused) return;
      if (!identical(_epoch, requestEpoch) ||
          !requestEpoch.isCurrent ||
          !identical(requestEpoch.generation, client.mux.generation)) {
        return;
      }
      if (baseline && !result.baseline) {
        throw StateError('Native chat follow baseline was not returned');
      }
      if (result.generation != generation ||
          result.registration != registration ||
          result.session != sessionId ||
          result.cursor < -1 ||
          result.draft.durableCursor != result.cursor ||
          !result.baseline && result.cursor < cursor) {
        throw StateError('Invalid native chat follow sync result');
      }

      var epoch = requestEpoch;

      final List<DshEvent> pending;
      if (result.baseline) {
        final frame = parseFollowFrame(sessionId, result.snapshot, isResync: true);
        if (frame is! SessionSnapshotEvent ||
            frame.sessionId != sessionId ||
            frame.cursor != result.cursor ||
            !frame.isResync) {
          throw const FormatException('Invalid native chat follow baseline');
        }
        // Do not publish a draft, speed sample or control-ready snapshot
        // for a child reached through the ordinary main-session route.
        if (frame.header.origin == 'subagent' || client.subagentRoute(sessionId) != null) {
          throw const NativeSubagentSession();
        }
        if (!_epochFresh) {
          epoch.retire();
          epoch = SessionFollowEpoch(generation: client.mux.generation);
          _epoch = epoch;
          _epochFresh = true;
          _startEpoch(epoch);
        }
        _epochFresh = false;
        _baselineReceived = true;
        final events = result.assistantDisplay.isEmpty && result.messageLayout.isEmpty
            ? frame.events
            : frame.events.map(result.project).toList(growable: false);
        pending = [frame.withEvents(events, followEpoch: epoch)];
      } else {
        _epochFresh = false;
        var expected = cursor + 1;
        final events = <SessionLogEvent>[];
        for (final raw in result.events) {
          final event = SessionLogEvent.fromJson(raw);
          if (event.seq != expected) throw const FormatException('Invalid native chat follow event sequence');
          expected++;
          events.add(result.project(event));
        }
        if (result.cursor != expected - 1) {
          throw const FormatException('Invalid native chat follow event cursor');
        }
        pending = events;
      }

      if (!_syncIsCurrent(token, lifetime, generation, registration)) return;
      _draft = result.draft;
      onDraft?.call(result.draft);
      if (!_syncIsCurrent(token, lifetime, generation, registration)) return;
      final samples = _quiet ? const <NativeRateSample>[] : result.pulse;
      if (pending.isNotEmpty || samples.isNotEmpty) {
        _eventsController.add((epoch: epoch, events: pending, samples: samples));
      }
    } on NativeSessionAwaitingSnapshot {
      // Dart may reconnect first. Keep the registration, but block control
      // until native publishes a new baseline. A publication arriving while
      // sync was in flight has already queued the next drain.
      if (!identical(_owner, token) || !identical(_epoch, requestEpoch) || paused) return;
      if (!_epochFresh) {
        requestEpoch?.retire();
        _epoch = SessionFollowEpoch(generation: client.mux.generation);
        _epochFresh = true;
        _baselineReceived = false;
        _startEpoch(_epoch!);
      }
      _baselineRequested = true;
      if (!_syncRequested) {
        final waiter = _nextPublication = Completer<void>();
        await waiter.future.timeout(_baselineTimeout);
      }
    } on Object catch (error, stack) {
      // A reconnect or rebuild may have queued a new baseline on the same
      // registration. Give it the same protection from late errors as data.
      if (identical(_owner, token) && identical(_epoch, requestEpoch) && !paused) {
        await _fail(token, error, stack);
      }
    }
  }

  bool _syncIsCurrent(Object token, int lifetime, int generation, int registration) =>
      identical(_owner, token) &&
      _isOpen &&
      _lifetime == lifetime &&
      _generation == generation &&
      _registration == registration;

  void _subscribe(Object token) {
    _publishedSubscription = bridge.published.listen((event) {
      if (!_matches(token, session: event.session, registration: event.registration)) return;
      if (_registration == null) {
        _earlyPublished = event;
        return;
      }
      final wasReady = _ready?.isCompleted ?? false;
      _completeReady();
      if (wasReady) unawaited(requestSync());
    });
    _authSubscription = bridge.authRequired.listen((generation) {
      if (!_matchesGeneration(token, generation)) return;
      final lifetime = _lifetime;
      final currentGeneration = _generation;
      if (lifetime == null || currentGeneration == null) return;
      unawaited(_fail(token, NativeSessionAuthorizationRequired(lifetime, currentGeneration), StackTrace.current));
    });
    _stoppedSubscription = bridge.stopped.listen((event) {
      if (!_matches(token, session: event.session, registration: event.registration)) return;
      if (_registration == null) {
        _earlyStopped = event;
        return;
      }
      unawaited(_retireStopped(token, event));
    });
  }

  bool _matches(Object token, {required String session, required int registration}) =>
      identical(_owner, token) &&
      _isOpen &&
      session == sessionId &&
      (_registration == null || registration == _registration) &&
      bridge.lifetime == _lifetime;

  bool _matchesGeneration(Object token, int generation) =>
      identical(_owner, token) &&
      _isOpen &&
      _generation != null &&
      generation == _generation &&
      bridge.lifetime == _lifetime;

  Future<void> _retireStopped(Object token, NativeSessionStopped event) async {
    if (!identical(_owner, token) || !_isOpen) return;
    _isOpen = false;
    paused = true;
    _syncTimer?.cancel();
    _syncTimer = null;
    final registration = _registration;
    final lifetime = _lifetime;
    if (registration != null && lifetime != null) {
      // A stopped notification already confirms that native retired the holder.
      await _closeRegistration(lifetime, registration, null);
    }
    // A manual resync can have installed a new registration during close.
    if (!identical(_owner, token)) return;
    final subscriptions = _clearLocal(completeSync: true);
    _stoppedController.add(event);
    await _cancelSubscriptions(subscriptions);
  }

  void _completeReady() {
    final ready = _ready;
    if (ready != null && !ready.isCompleted) ready.complete();
  }

  Future<void> _fail(Object token, Object error, StackTrace stack) async {
    if (!identical(_owner, token) || _fallbackReported) return;
    _fallbackReported = true;
    final lifecycle = _lifecycle;
    await _shutdown(completeSync: false);
    if (lifecycle != _lifecycle) return;
    try {
      onFallback?.call(error, stack);
    } on Object {
      // Fallback is diagnostic; cleanup and the original failure remain primary.
    }
  }

  Future<void> close() {
    final existing = _closeFuture;
    if (existing != null) return existing;

    _lifecycle++;
    late final Future<void> tracked;
    tracked = _closeInternal().whenComplete(() {
      if (identical(_closeFuture, tracked)) _closeFuture = null;
    });
    _closeFuture = tracked;
    return tracked;
  }

  Future<void> _closeInternal() async {
    final opening = _openFuture;
    await _shutdown();
    if (opening != null) {
      try {
        await opening;
      } on Object {
        // An open retired by close has already discarded its registration.
      }
    }
    unawaited(_eventsController.close());
    unawaited(_stoppedController.close());
    _eventsController = StreamController<NativeChatUpdate>.broadcast();
    _stoppedController = StreamController<NativeSessionStopped>.broadcast();
  }

  Future<void> _shutdown({bool completeSync = true}) {
    final pending = _retiring;
    if (pending != null) {
      if (completeSync) _completeSync();
      return pending;
    }
    final registration = _registration;
    final lifetime = _lifetime;
    final wasOpen = _isOpen;
    final attempt = _attempt;
    final subscriptions = _clearLocal(completeSync: completeSync);
    late final Future<void> tracked;
    tracked = _cancelSubscriptions(subscriptions)
        .then((_) async {
          if (!wasOpen || lifetime == null || bridge.lifetime != lifetime) return;
          if (registration != null) {
            await _closeRegistration(lifetime, registration, attempt);
          } else if (attempt != null) {
            await bridge.abandon(sessionId, attempt);
          }
        })
        .whenComplete(() {
          if (identical(_retiring, tracked)) _retiring = null;
        });
    _retiring = tracked;
    return tracked;
  }

  Future<void> _closeRegistration(int lifetime, int registration, int? openAttempt) async {
    // close is idempotent for this session + registration within one lifetime.
    // A lost reply must not stall fallback indefinitely or detach other chats.
    for (var attempt = 0; attempt < 2 && bridge.lifetime == lifetime; attempt++) {
      try {
        await bridge.close(sessionId, registration).timeout(const Duration(seconds: 2));
        return; // false also means this registration is no longer current.
      } on Object {
        // Retry the same holder only. Local listeners are already retired.
      }
    }
    if (openAttempt != null && bridge.lifetime == lifetime) {
      await bridge.abandon(sessionId, openAttempt);
    }
  }

  List<StreamSubscription<dynamic>> _clearLocal({required bool completeSync}) {
    _wakePublicationWaiter();
    _owner = null;
    _isOpen = false;
    _epoch?.retire();
    _epoch = null;
    _epochFresh = false;
    _baselineReceived = false;
    _earlyPublished = null;
    _earlyStopped = null;
    _completeReady();
    _ready = null;
    _lifetime = null;
    _generation = null;
    _registration = null;
    _attempt = null;
    _draft = null;
    _syncTimer?.cancel();
    _syncTimer = null;
    _syncing = false;
    _syncRequested = false;
    _baselineRequested = false;
    if (completeSync) _completeSync();

    final subscriptions = <StreamSubscription<dynamic>>[
      ?_publishedSubscription,
      ?_authSubscription,
      ?_stoppedSubscription,
    ];
    _publishedSubscription = null;
    _authSubscription = null;
    _stoppedSubscription = null;
    return subscriptions;
  }

  Future<void> _cancelSubscriptions(List<StreamSubscription<dynamic>> subscriptions) async {
    await Future.wait([for (final subscription in subscriptions) subscription.cancel().catchError((Object _) {})]);
  }

  void _wakePublicationWaiter() {
    final waiter = _nextPublication;
    _nextPublication = null;
    waiter?.complete();
  }

  void _completeSync([Object? owner]) {
    if (owner != null && !identical(_syncCompletionOwner, owner)) return;
    final completion = _syncCompletion;
    _syncCompletion = null;
    _syncCompletionOwner = null;
    if (completion != null && !completion.isCompleted) completion.complete();
  }

  List<ChatItem> get draftItems {
    final draft = _draft;
    if (draft == null) return const [];
    if (draft.truncated) throw StateError('Native chat draft is truncated');

    final items = <ChatItem>[];
    final keys = <String>{};
    for (final row in draft.items) {
      final ChatItem item;
      switch (row) {
        case NativeSessionAssistantRow():
          if (row.textTruncated ||
              row.reasoningTruncated ||
              row.id.isEmpty ||
              row.key != row.id && !_assistantRowKey.hasMatch(row.key)) {
            throw StateError('Invalid native assistant draft row');
          }
          item = AssistantChatItem(
            id: row.id,
            rowKey: row.key,
            seq: row.seq,
            turn: row.turn,
            step: row.step,
            text: row.text,
            reasoning: row.reasoning,
            streaming: row.streaming,
            interrupted: row.interrupted,
            isFinalAnswer: row.isFinalAnswer,
            model: row.model,
            time: row.time,
            screenLine: row.screenLine,
            usage: switch (row.usage) {
              null => null,
              final u => TokenUsage(
                inputTokens: u.inputTokens,
                outputTokens: u.outputTokens,
                totalTokens: u.totalTokens,
                cacheReadTokens: u.cacheReadTokens,
                cacheWriteTokens: u.cacheWriteTokens,
                reasoningTokens: u.reasoningTokens,
              ),
            },
          );
        case NativeSessionToolRow():
          if (row.argumentsTruncated || row.resultTruncated || row.callId.isEmpty || row.key != 't${row.callId}') {
            throw StateError('Invalid native tool draft row');
          }
          item = ToolChatItem(
            callId: row.callId,
            name: row.name,
            arguments: row.arguments,
            status: _toolStatus(row.status),
            seq: row.seq,
            resultParts: row.resultText.isEmpty ? const [] : [TextPart(row.resultText)],
          );
          if (item.key != row.key || item.key != 't${row.callId}') {
            throw StateError('Inconsistent native tool draft key');
          }
        case NativeSessionUserRow():
        case NativeSessionNoticeRow():
          throw StateError('Unexpected native chat draft row');
      }
      if (!keys.add(item.key)) throw StateError('Duplicate native chat draft key');
      items.add(item);
    }
    return List.unmodifiable(items);
  }

  static ToolStatus _toolStatus(String status) => switch (status) {
    'STREAMING' => ToolStatus.streaming,
    'RUNNING' => ToolStatus.running,
    'AWAITING_APPROVAL' => ToolStatus.awaitingApproval,
    'SUCCEEDED' => ToolStatus.succeeded,
    'FAILED' => ToolStatus.failed,
    'DENIED' => ToolStatus.denied,
    'CANCELLED' => ToolStatus.cancelled,
    _ => throw StateError('Unknown native tool status'),
  };
}
