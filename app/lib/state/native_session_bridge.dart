import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart'
    show AssistantDisplay, AssistantMessageEvent, HistoryPage, MessageDisplayParts, SessionLogEvent, UserMessageEvent;
import 'package:flutter/services.dart';

/// Passive native session transport. Used by default for eligible Android local and forwarded main chats.
///
/// Call [attach] first: it starts a fresh native lifetime, retiring whatever an
/// earlier bridge instance (or isolate) left open. Every later call carries
/// that lifetime, and events from any other lifetime or generation are dropped.
/// When native reports `stale_lifetime` (another instance attached since), the
/// bridge stops accepting events and throws [NativeSessionStaleLifetime].
class NativeSessionBridge {
  NativeSessionBridge({MethodChannel? channel}) : _channel = channel ?? const MethodChannel('dsh/native/session') {
    _channel.setMethodCallHandler(_onMethod);
  }

  final MethodChannel _channel;
  final _published = StreamController<NativeSessionPublished>.broadcast();
  final _authRequired = StreamController<int>.broadcast();
  final _stopped = StreamController<NativeSessionStopped>.broadcast();
  int? _lifetime;
  var _generation = 0;
  int _attachRevision = 0;
  int _lastAttempt = 0;
  final _unconfirmed = <String, int>{};
  var _disposed = false;
  Future<void>? _disposeFuture;
  Future<NativeSessionAttached>? _attachFuture;
  Future<void>? _detachFuture;
  int? _detachingLifetime;

  Stream<NativeSessionPublished> get published => _published.stream;
  Stream<int> get authRequired => _authRequired.stream;
  Stream<NativeSessionStopped> get stopped => _stopped.stream;

  /// The attached native lifetime, or null before [attach], after [detach] or
  /// once native reported this lifetime stale.
  int? get lifetime => _lifetime;
  int get generation => _generation;

  Future<NativeSessionAttached> attach() {
    if (_disposed) return Future.error(StateError('NativeSessionBridge is disposed'));
    final revision = ++_attachRevision;
    // A failed replacement cannot prove the previous holder was retired.
    _detachingLifetime ??= _lifetime;
    _lifetime = null;
    late final Future<NativeSessionAttached> pending;
    pending = _attach(revision)
        .timeout(
          const Duration(seconds: 3),
          onTimeout: () {
            // MethodChannel cannot cancel a platform call. Invalidate its reply so
            // a late attach is detached by _attach when it eventually arrives.
            if (revision == _attachRevision) _attachRevision++;
            throw TimeoutException('NativeSessionBridge attach timed out');
          },
        )
        .whenComplete(() {
          if (identical(_attachFuture, pending)) _attachFuture = null;
        });
    _attachFuture = pending;
    return pending;
  }

  Future<NativeSessionAttached> _attach(int revision) async {
    final detaching = _detachFuture;
    if (detaching != null) {
      try {
        await detaching;
      } on Object {
        // A failed detach remains retryable, but a new attach can still
        // replace the native lifetime after the retry attempt completes.
      }
    }
    if (_disposed || revision != _attachRevision) throw StateError('NativeSessionBridge attach was superseded');
    final result = await _channel.invokeMethod<Object?>('attach');
    if (result is! Map || result['lifetime'] is! int || result['generation'] is! int) {
      throw const FormatException('Invalid native session lifetime');
    }
    final lifetime = result['lifetime'] as int;
    if (_disposed || revision != _attachRevision) {
      // A newer attach or detach superseded this request while in flight.
      // Retire only the lifetime named by this reply.
      await _detachLifetime(lifetime);
      throw StateError('NativeSessionBridge attach was superseded');
    }
    _lifetime = lifetime;
    _detachingLifetime = null;
    _unconfirmed.clear();
    _generation = result['generation'] as int;
    return NativeSessionAttached(_lifetime!, _generation);
  }

  /// Shares one cold attach between concurrent followers without changing
  /// [attach]'s explicit lifetime-restart semantics.
  Future<NativeSessionAttached> ensureAttached() {
    if (_disposed) return Future<NativeSessionAttached>.error(StateError('NativeSessionBridge is disposed'));
    if (_lifetime != null) return Future<NativeSessionAttached>.value(NativeSessionAttached(_lifetime!, _generation));
    return _attachFuture ?? attach();
  }

  /// Ends the attached lifetime; a later [attach] may start another one.
  Future<void> detach() => _detachFuture ??= _detach().whenComplete(() => _detachFuture = null);

  Future<void> _detach() async {
    final lifetime = _lifetime;
    if (_disposed) throw StateError('NativeSessionBridge is disposed');
    _attachRevision++;
    _attachFuture = null;
    final retiring = lifetime ?? _detachingLifetime;
    if (retiring == null) return;
    _lifetime = null;
    _detachingLifetime = retiring;
    await _detachLifetime(retiring);
    _detachingLifetime = null;
    // A detached native lifetime owns no registrations. Any failed close is
    // therefore retired with it and must not block the next Dart listener.
    _unconfirmed.clear();
  }

  Future<void> _detachLifetime(int lifetime) async {
    try {
      await _channel.invokeMethod<Object?>('detach', {'lifetime': lifetime});
    } on PlatformException catch (error) {
      // Someone else already replaced this lifetime: nothing left to close.
      if (error.code != 'stale_lifetime') rethrow;
    }
  }

  /// [binding] names the host identity (see [NativeSessionBindings]); a new
  /// binding or [hostHeader] makes native switch hosts even for the same URL.
  /// [quiet] disables the native assistant stream for this follow.
  Future<NativeSessionOpened> open({
    required int binding,
    required String host,
    String? hostHeader,
    String? cookie,
    required String session,
    bool quiet = false,
    int? attempt,
  }) async {
    final lifetime = _lifetime;
    final result = await _invoke('open', {
      'binding': binding,
      'host': host,
      'hostHeader': ?hostHeader,
      'cookie': ?cookie,
      'session': session,
      if (quiet) 'quiet': true,
      'attempt': ?attempt,
    }).timeout(const Duration(seconds: 3));
    if (result is! Map || result['registration'] is! int) {
      throw const FormatException('Invalid native session registration');
    }
    return NativeSessionOpened(_updateGeneration(result, lifetime), result['registration'] as int);
  }

  /// Closes [session] only while [registration] is still its current holder;
  /// returns whether native cancelled the follow.
  Future<bool> close(String session, int registration) async {
    final result = await _invoke('close', {'session': session, 'registration': registration});
    if (result is! bool) {
      throw const FormatException('Invalid native session close result');
    }
    return result;
  }

  // Native registration IDs are assigned only after open reaches Android.
  // Send a separate attempt number so even a lost reply can be retired.
  int nextAttempt() => ++_lastAttempt;

  bool needsCleanup(String session) => _unconfirmed.containsKey(session);

  Future<void> abandon(String session, int attempt) async {
    final lifetime = _lifetime;
    if (lifetime == null) return;
    // MethodChannel dispatches commands FIFO. A newer open replaces the
    // previous holder of this session, so only its latest attempt can survive.
    if ((_unconfirmed[session] ?? 0) > attempt) return;
    _unconfirmed[session] = attempt;
    try {
      final result = await _invoke('abandon', {
        'session': session,
        'attempt': attempt,
      }).timeout(const Duration(seconds: 2));
      if (result is! bool) throw const FormatException('Invalid native cancellation response');
      // false means that this attempt no longer holds a registration.
    } on Object {
      // Failure is not confirmation, even if a detach is in progress.
      return;
    }
    if (_unconfirmed[session] == attempt) _unconfirmed.remove(session);
  }

  Future<bool> confirmRetired(String session) async {
    final pending = _unconfirmed[session];
    if (pending != null) await abandon(session, pending);
    return !needsCleanup(session);
  }

  Future<void> background() => _invoke('background');

  Future<void> foreground() => _invoke('foreground');

  Future<void> resume(String cookie) => _invoke('resume', {'cookie': cookie});

  Future<void> dispose() => _disposeFuture ??= _dispose();

  Future<void> _dispose() async {
    _disposed = true;
    final lifetime = _lifetime ?? _detachingLifetime;
    _lifetime = null;
    // A replacement bridge can install its handler while detach is in flight.
    _channel.setMethodCallHandler(null);
    try {
      if (lifetime != null) await _detachLifetime(lifetime);
    } finally {
      // Start all closes together: a paused subscriber on one stream must not
      // delay closing the other streams.
      await Future.wait([_published.close(), _authRequired.close(), _stopped.close()]);
    }
  }

  /// A diagnostic read must not advance or retire the active generation. A
  /// delayed stats reply may arrive after another host has already opened.
  Future<int?> subscriptionCount() async {
    final lifetime = _lifetime;
    if (lifetime == null) return 0;
    final generation = _generation;
    final result = await _channel.invokeMethod<Object?>('stats', {'lifetime': lifetime});
    if (_lifetime != lifetime || _generation != generation || result is! Map) return null;
    if (result['lifetime'] != lifetime || result['generation'] != generation) return null;
    final count = result['subscriptions'];
    return count is int && count >= 0 ? count : null;
  }

  Future<Map<String, Object?>> stats() async {
    final lifetime = _lifetime;
    final result = await _invoke('stats');
    if (result is! Map || result['lifetime'] != lifetime) {
      throw StateError('Native session stats lifetime changed');
    }
    _updateGeneration(result, lifetime);
    return Map<String, Object?>.from(result);
  }

  /// Copies the current bounded native row projection. The response must still
  /// belong to the generation that issued the request; rows never advance the
  /// generation gate itself (only open/stats do).
  Future<NativeSessionRows> rows(String session) async {
    if (session.trim().isEmpty) throw ArgumentError.value(session, 'session');
    final requestGeneration = _generation;
    final requestLifetime = _lifetime;
    final result = await _invoke('rows', {'session': session});
    if (result is! Map) {
      throw const FormatException('Invalid native session rows');
    }
    if (_lifetime != requestLifetime) {
      throw StateError('Native session rows lifetime changed');
    }
    if (_generation != requestGeneration || result['generation'] is! int || result['generation'] != requestGeneration) {
      throw StateError('Native session rows generation changed');
    }
    if (result['session'] != session) {
      throw StateError('Native session rows session changed');
    }
    return NativeSessionRows._fromMap(result, requestGeneration);
  }

  /// One older page, scoped to the same holder as the live stream.
  /// For a fork lookup the bounds both identify the prompt. The native
  /// reader fetches its immediate prefix without extending scrollback.
  /// Receipt lookups retain the original snapshot cursor across pages,
  /// including a snapshot whose first record has not been loaded yet.
  Future<HistoryPage> history(
    String session,
    int registration, {
    required int before,
    required int through,
    bool lookupOnly = false,
    bool receiptLookup = false,
    bool Function()? stillCurrent,
  }) async {
    if (lookupOnly && (receiptLookup || before <= 0 || through != before)) {
      throw ArgumentError('Invalid native prompt boundary');
    }
    final validBounds = receiptLookup ? before > 0 && before - 1 <= through : before >= 0 && through >= before;
    if (session.trim().isEmpty || registration < 1 || !validBounds) {
      throw ArgumentError('Invalid native history request');
    }
    final life = _lifetime;
    final generation = _generation;
    final request = <String, Object?>{
      'session': session,
      'registration': registration,
      'beforeSeq': before,
      'throughSeq': through,
      if (lookupOnly) 'lookupOnly': true,
      if (receiptLookup) 'receiptLookup': true,
    };
    late final Map page;
    late final List records;
    String? transfer;
    var offset = 0;
    // Decode incrementally. Only the final event graph survives the transfer.
    late final decoder = json.decoder.startChunkedConversion(
      ChunkedConversionSink<dynamic>.withCallback((values) {
        if (values.length != 1 || values.single is! List) throw const FormatException('Invalid history records');
        records = values.single as List;
      }),
    );
    while (true) {
      final reply = await _invoke('history', request);
      if (life != _lifetime ||
          generation != _generation ||
          stillCurrent?.call() == false ||
          reply is! Map ||
          reply['session'] != session ||
          _field<int>(reply, 'generation') != generation ||
          _field<int>(reply, 'registration') != registration ||
          _field<int>(reply, 'beforeSeq') != before) {
        throw StateError('Native history page changed ownership');
      }
      if (transfer == null && !reply.containsKey('transfer')) {
        records = _field<List>(reply, 'events');
        page = reply;
        break;
      }
      final id = _field<String>(reply, 'transfer');
      final chunk = _field<String>(reply, 'chunk');
      final done = _field<bool>(reply, 'done');
      if (id.isEmpty || id.length > 64 || (transfer != null && transfer != id) ||
          _field<int>(reply, 'offset') != offset || reply.containsKey('events') ||
          chunk.isEmpty || chunk.length > 192 * 1024 || offset + chunk.length > 64 * 1024 * 1024 ||
          (!done && chunk.length < 128 * 1024)) {
        throw const FormatException('Invalid native history continuation');
      }
      decoder.add(chunk);
      if (done) {
        decoder.close();
        page = reply;
        break;
      }
      transfer = id;
      offset += chunk.length;
      request['transfer'] = id;
      request['offset'] = offset;
    }
    final more = _field<bool>(page, 'hasMore');
    final first = before - records.length;
    if (first < 0 || ((lookupOnly || more) && records.isEmpty)) {
      throw const FormatException('Invalid native history page sequence');
    }
    // The live cursor can advance while the page is in flight. Only accept
    // display rows belonging to this page's own half-open interval.
    final display = _assistantDisplay(page['assistantDisplay'], before - 1, first: first);
    final layouts = _messageLayout(page['messageLayout'], first: first, cursor: before - 1);
    final events = List<SessionLogEvent>.generate(records.length, (index) {
      final event = SessionLogEvent.fromJson(_eventFromMap(records[index]));
      if (event.seq != first + index || event.type.isEmpty) {
        throw const FormatException('Invalid native history page sequence');
      }
      return _projectMessage(event, display, layouts);
    }, growable: false);
    return HistoryPage(events, more);
  }

  /// Drains durable events after [sinceSeq] and returns the current live draft
  /// tail from the same native queue task. When [baseline] is true, native
  /// returns a full snapshot even if its cursor has advanced beyond [sinceSeq].
  /// Incremental responses carry `snapshot: null`.
  ///
  /// Like [rows], the response is rejected if its lifetime, generation or
  /// registration changed while native was copying it.
  Future<NativeSessionSync> sync(
    String session,
    int registration, {
    required int sinceSeq,
    bool baseline = false,
  }) async {
    if (session.trim().isEmpty) throw ArgumentError.value(session, 'session');
    if (registration < 1) {
      throw ArgumentError.value(registration, 'registration');
    }
    if (sinceSeq < -1) throw ArgumentError.value(sinceSeq, 'sinceSeq');
    final requestGeneration = _generation;
    final requestLifetime = _lifetime;
    final result = await _invoke('sync', {
      'session': session,
      'registration': registration,
      'sinceSeq': sinceSeq,
      if (baseline) 'baseline': true,
    });
    if (result is! Map) {
      throw const FormatException('Invalid native session sync');
    }
    if (_lifetime != requestLifetime) {
      throw StateError('Native session sync lifetime changed');
    }
    if (_generation != requestGeneration || _field<int>(result, 'generation') != requestGeneration) {
      throw StateError('Native session sync generation changed');
    }
    if (_field<int>(result, 'registration') != registration) {
      throw StateError('Native session sync registration changed');
    }
    return NativeSessionSync._fromMap(result, session, sinceSeq);
  }

  Future<Object?> _invoke(String method, [Map<String, Object?>? args]) async {
    if (_disposed) throw StateError('NativeSessionBridge is disposed');
    final lifetime = _lifetime;
    if (lifetime == null) {
      throw StateError('NativeSessionBridge is not attached');
    }
    try {
      return await _channel.invokeMethod<Object?>(method, {'lifetime': lifetime, ...?args});
    } on PlatformException catch (error) {
      if (method == 'sync' && error.code == 'awaiting_snapshot') throw const NativeSessionAwaitingSnapshot();
      if (error.code == 'auth_required' && error.details is int) {
        throw NativeSessionAuthorizationRequired(lifetime, error.details as int);
      }
      if (error.code != 'stale_lifetime') rethrow;
      // Only retire the lifetime this call named; a newer attach stays live.
      if (_lifetime == lifetime) {
        _lifetime = null;
        _unconfirmed.clear();
      }
      throw NativeSessionStaleLifetime(lifetime);
    }
  }

  int _updateGeneration(Object? result, int? lifetime) {
    if (result is! Map || result['generation'] is! int) {
      throw const FormatException('Invalid native session generation');
    }
    final generation = result['generation'] as int;
    if (_lifetime != lifetime || generation < _generation) {
      throw StateError('Native session reply belongs to a retired host');
    }
    _generation = generation;
    return _generation;
  }

  Future<Object?> _onMethod(MethodCall call) async {
    final args = call.arguments;
    if (_disposed || _lifetime == null || args is! Map) return null;
    if (args['lifetime'] is! int || args['lifetime'] != _lifetime) return null;
    if (args['generation'] is! int || args['generation'] != _generation) {
      return null;
    }
    switch (call.method) {
      case 'published':
        final session = args['session'];
        final cursor = args['cursor'];
        final registration = args['registration'];
        if (session is String && session.trim().isNotEmpty && cursor is int && registration is int) {
          _published.add(NativeSessionPublished(session, cursor, registration));
        }
      case 'authRequired':
        _authRequired.add(_generation);
      case 'stopped':
        final session = args['session'];
        final reason = args['reason'];
        final registration = args['registration'];
        final code = args['code'];
        if (session is String &&
            session.trim().isNotEmpty &&
            reason is String &&
            reason.trim().isNotEmpty &&
            registration is int &&
            (code == null || (code is String && code.trim().isNotEmpty))) {
          _stopped.add(NativeSessionStopped(session, reason, registration, code as String?));
        }
    }
    return null;
  }
}

/// The registration is live but its socket has not published a baseline yet.
class NativeSessionAwaitingSnapshot implements Exception {
  const NativeSessionAwaitingSnapshot();
}

/// Thrown when native no longer has the lifetime this bridge called with.
class NativeSessionStaleLifetime implements Exception {
  const NativeSessionStaleLifetime(this.lifetime);

  final int lifetime;

  @override
  String toString() => 'NativeSessionStaleLifetime($lifetime)';
}

/// A transport wide authentication pause. All native follows on the same
/// generation observe this event, so it must not count as separate session
/// failures when deciding whether to open the process fallback circuit.
class NativeSessionAuthorizationRequired implements Exception {
  const NativeSessionAuthorizationRequired(this.lifetime, this.generation);

  final int lifetime;
  final int generation;

  @override
  String toString() => 'NativeSessionAuthorizationRequired';
}

class NativeSessionAttached {
  const NativeSessionAttached(this.lifetime, this.generation);

  final int lifetime;
  final int generation;
}

class NativeSessionOpened {
  const NativeSessionOpened(this.generation, this.registration);

  final int generation;

  /// Per-session holder id; pass it back to [NativeSessionBridge.close].
  final int registration;
}

/// Allocates the `binding` passed to [NativeSessionBridge.open]: one
/// increasing id per host, client and login. The native owner serves one
/// host at a time. Replacing the client or its credential retires the old ID.
class NativeSessionBindings {
  var _id = 0;
  Object? _host;
  Object? _client;
  String? _cookie;

  int of(Object host, Object client, {String? cookie}) {
    if (_id == 0 || host != _host || !identical(client, _client) || cookie != _cookie) {
      _id++;
      _host = host;
      _client = client;
      _cookie = cookie;
    }
    return _id;
  }
}

class NativeSessionPublished {
  const NativeSessionPublished(this.session, this.cursor, this.registration);

  final String session;
  final int cursor;
  final int registration;
}

class NativeSessionStopped {
  const NativeSessionStopped(this.session, this.reason, this.registration, this.code);

  final String session;
  final String reason;
  final int registration;
  final String? code;
}

/// Read-only native projection. These typed rows mirror the display fields of
/// transcript.dart ChatItem without importing or reparsing dsh_client logs.
class NativeSessionRows {
  NativeSessionRows._({
    required this.generation,
    required this.session,
    required this.cursor,
    required this.revision,
    required this.ready,
    required this.durableLength,
    required this.totalLength,
    required this.windowStart,
    required this.truncated,
    required this.items,
  });

  static NativeSessionRows _fromMap(Map<Object?, Object?> map, int generation) {
    final rawItems = _field<List>(map, 'items');
    return NativeSessionRows._(
      generation: generation,
      session: _field<String>(map, 'session'),
      cursor: _field<int>(map, 'cursor'),
      revision: _field<int>(map, 'revision'),
      ready: _field<bool>(map, 'ready'),
      durableLength: _field<int>(map, 'durableLength'),
      totalLength: _field<int>(map, 'totalLength'),
      windowStart: _field<int>(map, 'windowStart'),
      truncated: _field<bool>(map, 'truncated'),
      items: List.unmodifiable(rawItems.map(_rowFromMap)),
    );
  }

  final int generation;
  final String session;
  final int cursor;
  final int revision;
  final bool ready;

  /// Durable row count before the bounded window was applied.
  final int durableLength;

  /// Row count and absolute first-row index before/after windowing.
  final int totalLength;
  final int windowStart;
  final bool truncated;
  final List<NativeSessionRow> items;

  /// Durable rows actually present at the start of [items].
  int get windowDurableLength => (durableLength - windowStart).clamp(0, items.length).toInt();
}

/// Live-only rate information, never the underlying message or tool arguments.
typedef NativeRateSample = ({String attemptId, int index, int? time, int? units, int? outputTokens, bool ended});

// This extension is optional. A malformed metric must not interrupt an
// otherwise valid conversation or trip the native transport circuit.
List<NativeRateSample> _rateSamples(Object? raw) {
  if (raw is! List || raw.length > 256) return const [];
  final samples = <NativeRateSample>[];
  for (final item in raw) {
    if (item is! Map) continue;
    final id = item['attemptId'];
    final index = item['index'];
    if (id is! String || id.isEmpty || id.length > 1024 || index is! int || index < 0 || index > 0x7fffffff) continue;
    final time = item['time'];
    final units = item['units'];
    final output = item['outputTokens'];
    if (item.length == 4 &&
        time is int &&
        time >= 0 &&
        time <= 8640000000000000 - 3600000 &&
        units is int &&
        units > 0 &&
        units <= 0x7fffffff) {
      samples.add((attemptId: id, index: index, time: time, units: units, outputTokens: null, ended: false));
    } else if (item.length == 3 && output is int && output >= 0 && output <= 0x7fffffff) {
      samples.add((attemptId: id, index: index, time: null, units: null, outputTokens: output, ended: false));
    } else if (item.length == 3 && item['ended'] == true) {
      samples.add((attemptId: id, index: index, time: null, units: null, outputTokens: null, ended: true));
    }
  }
  return List.unmodifiable(samples);
}

// Optional, bounded and separate from raw events. Older plugins and omitted
// rows fall back to the portable fold without affecting cursor progression.
Map<int, AssistantDisplay> _assistantDisplay(Object? raw, int cursor, {int first = 0}) {
  if (raw is! List || raw.length > 500) return const {};
  final rows = <int, AssistantDisplay>{};
  for (final row in raw) {
    if (row case {
      'seq': final int seq,
      'time': final int time,
      'screenLine': final bool screenLine,
      'isFinalAnswer': final bool isFinalAnswer,
    }) {
      if (seq < first || seq > cursor || rows.containsKey(seq) || time < 0 || time > 8640000000000000) return const {};
      rows[seq] = (
        time: DateTime.fromMillisecondsSinceEpoch(time),
        screenLine: screenLine,
        isFinalAnswer: isFinalAnswer,
      );
    } else {
      return const {};
    }
  }
  return Map.unmodifiable(rows);
}

// Only part kinds cross this optional side channel. Text, attachment
// references and tool arguments come from the corresponding durable event.
Map<int, String> _messageLayout(Object? raw, {required int first, required int cursor}) {
  if (raw is! List || raw.isEmpty || raw.length > 500) return const {};
  final layouts = <int, String>{};
  var remaining = 8192;
  var previous = first - 1;
  for (final row in raw) {
    if (row case {'seq': final int seq, 'parts': final String parts}) {
      if (seq <= previous || seq > cursor || parts.isEmpty || parts.length > remaining) return const {};
      previous = seq;
      remaining -= parts.length;
      layouts[seq] = parts;
    } else {
      return const {};
    }
  }
  return Map.unmodifiable(layouts);
}

SessionLogEvent _projectMessage(SessionLogEvent event, Map<int, AssistantDisplay> rows, Map<int, String> layouts) {
  if (event is AssistantMessageEvent) {
    final display = rows[event.seq];
    final layout = layouts[event.seq];
    final parts = layout == null ? null : MessageDisplayParts.fromLayout(event.message, layout);
    if (display != null && display.screenLine == event.message.id.startsWith('screen:')) {
      return event.withDisplay(display, parts: parts);
    }
    return parts == null ? event : event.withDisplayParts(parts);
  }
  if (event is UserMessageEvent && event.isHumanPrompt) {
    final layout = layouts[event.seq];
    if (layout == null) return event;
    final parts = MessageDisplayParts.fromLayout(event.message, layout);
    if (parts != null) return event.withDisplayParts(parts);
  }
  return event;
}

/// One atomic native sync response. [events] retain the original wire fields
/// for `SessionLogEvent.fromJson`; [snapshot] is the original baseline frame
/// without a live `activeAttempt`, because [draft] already owns that tail.
class NativeSessionSync {
  NativeSessionSync._({
    required this.generation,
    required this.registration,
    required this.session,
    required this.baseline,
    required this.cursor,
    required this.events,
    required this.snapshot,
    required this.draft,
    required this.pulse,
    required this.assistantDisplay,
    required this.messageLayout,
  });

  static NativeSessionSync _fromMap(Map<Object?, Object?> map, String session, int sinceSeq) {
    final generation = _field<int>(map, 'generation');
    final baseline = _field<bool>(map, 'baseline');
    final cursor = _field<int>(map, 'cursor');
    if (cursor < -1) {
      throw const FormatException('Invalid native session sync cursor');
    }
    final events = _field<List>(map, 'events').map(_eventFromMap).toList(growable: false);
    final rawSnapshot = map['snapshot'];
    final Map<String, Object?>? snapshot;
    if (baseline) {
      if (events.isNotEmpty || rawSnapshot is! Map) {
        throw const FormatException('Invalid native session sync baseline');
      }
      snapshot = _stringMap(rawSnapshot, 'snapshot');
      _field<List>(snapshot, 'records');
      if (_field<int>(snapshot, 'cursor') != cursor || _field<bool>(snapshot, 'isResync') != true) {
        throw const FormatException('Invalid native session sync snapshot');
      }
    } else {
      if (rawSnapshot != null) {
        throw const FormatException('Invalid native session sync snapshot');
      }
      var expected = sinceSeq + 1;
      for (final event in events) {
        if (_field<int>(event, 'seq') != expected) {
          throw const FormatException('Invalid native session sync event sequence');
        }
        expected++;
      }
      if (cursor != expected - 1) {
        throw const FormatException('Invalid native session sync event cursor');
      }
      snapshot = null;
    }
    final draft = NativeSessionDraft._fromMap(_field<Map>(map, 'draft'), cursor);
    return NativeSessionSync._(
      generation: generation,
      registration: _field<int>(map, 'registration'),
      session: session,
      baseline: baseline,
      cursor: cursor,
      events: List<Map<String, Object?>>.unmodifiable(events),
      snapshot: snapshot == null ? null : Map<String, Object?>.unmodifiable(snapshot),
      draft: draft,
      pulse: _rateSamples(map['pulse']),
      assistantDisplay: _assistantDisplay(map['assistantDisplay'], cursor),
      messageLayout: _messageLayout(map['messageLayout'], first: baseline ? 0 : sinceSeq + 1, cursor: cursor),
    );
  }

  final int generation;
  final int registration;
  final String session;
  final bool baseline;
  final int cursor;
  final List<Map<String, Object?>> events;
  final Map<String, Object?>? snapshot;

  /// Live draft tail, independent of durable message projections.
  final NativeSessionDraft draft;
  final List<NativeRateSample> pulse;
  final Map<int, AssistantDisplay> assistantDisplay;
  final Map<int, String> messageLayout;

  SessionLogEvent project(SessionLogEvent event) => _projectMessage(event, assistantDisplay, messageLayout);
}

/// Bounded native draft tail. [truncated] reports omitted draft rows, not
/// historical windowing or the per-row `*Truncated` text-field flags.
class NativeSessionDraft {
  NativeSessionDraft._({required this.durableCursor, required this.items, required this.truncated});

  static NativeSessionDraft _fromMap(Map<Object?, Object?> map, int cursor) {
    final durableCursor = _field<int>(map, 'durableCursor');
    if (durableCursor != cursor) {
      throw const FormatException('Invalid native session draft cursor');
    }
    return NativeSessionDraft._(
      durableCursor: durableCursor,
      items: List<NativeSessionRow>.unmodifiable(_field<List>(map, 'items').map(_rowFromMap)),
      truncated: _field<bool>(map, 'truncated'),
    );
  }

  /// Cursor of the durable prefix this draft belongs to.
  final int durableCursor;
  final List<NativeSessionRow> items;

  /// Whether any draft rows were omitted by the row/UTF-16 budget.
  final bool truncated;
}

Map<String, Object?> _eventFromMap(Object? value) {
  final event = _stringMap(value, 'event');
  _field<int>(event, 'seq');
  _field<int>(event, 'time');
  _field<String>(event, 'type');
  return event;
}

Map<String, Object?> _stringMap(Object? value, String name) {
  if (value is! Map) throw FormatException('Invalid native session $name');
  final result = <String, Object?>{};
  for (final entry in value.entries) {
    final key = entry.key;
    if (key is! String) throw FormatException('Invalid native session $name');
    result[key] = entry.value;
  }
  return Map<String, Object?>.unmodifiable(result);
}

sealed class NativeSessionRow {
  const NativeSessionRow({required this.key});

  final String key;
}

/// Display metadata only. The bridge never retains raw attachment payloads.
typedef NativeImageAttachment = ({
  String attachmentId,
  String mediaType,
  int? bytes,
  int? width,
  int? height,
  String? name,
});
typedef NativeFileAttachment = ({String? attachmentId, String? name, int? bytes});

Iterable<T> _attachments<T>(Object? value, T Function(Map<Object?, Object?>) decode) sync* {
  if (value == null) return;
  if (value is! List) throw const FormatException('Invalid native session attachments');
  for (final item in value) {
    if (item is! Map) throw const FormatException('Invalid native session attachment');
    yield decode(item);
  }
}

final class NativeSessionUserRow extends NativeSessionRow {
  NativeSessionUserRow({
    required super.key,
    required this.seq,
    required this.time,
    required this.text,
    required this.sourceKind,
    this.requestId,
    Iterable<NativeImageAttachment> images = const [],
    Iterable<NativeFileAttachment> files = const [],
    this.attachmentsTruncated = false,
    this.textTruncated = false,
  }) : images = List.unmodifiable(images),
       files = List.unmodifiable(files);

  final int seq;
  final DateTime time;
  final String text;
  final String sourceKind;
  final String? requestId;
  final List<NativeImageAttachment> images;
  final List<NativeFileAttachment> files;

  /// Native omitted the entire attachment list to preserve the message body.
  final bool attachmentsTruncated;
  final bool textTruncated;
}

typedef NativeTokenUsage = ({
  int inputTokens,
  int outputTokens,
  int? totalTokens,
  int? cacheReadTokens,
  int? cacheWriteTokens,
  int? reasoningTokens,
});

NativeTokenUsage? _usage(Object? value) {
  if (value == null) return null;
  if (value is! Map) throw const FormatException('Invalid native session usage');
  return (
    inputTokens: _field<int>(value, 'inputTokens'),
    outputTokens: _field<int>(value, 'outputTokens'),
    totalTokens: _optionalInt(value, 'totalTokens'),
    cacheReadTokens: _optionalInt(value, 'cacheReadTokens'),
    cacheWriteTokens: _optionalInt(value, 'cacheWriteTokens'),
    reasoningTokens: _optionalInt(value, 'reasoningTokens'),
  );
}

final class NativeSessionAssistantRow extends NativeSessionRow {
  const NativeSessionAssistantRow({
    required super.key,
    required this.id,
    required this.seq,
    this.turn,
    this.step,
    required this.text,
    required this.reasoning,
    required this.streaming,
    required this.interrupted,
    required this.isFinalAnswer,
    required this.model,
    this.time,
    this.screenLine = false,
    this.usage,
    this.textTruncated = false,
    this.reasoningTruncated = false,
  });

  final String id;
  final int? seq;

  /// Optional so older native plugins still decode with unknown coordinates.
  final int? turn;
  final int? step;
  final String text;
  final String reasoning;
  final bool streaming;
  final bool interrupted;
  final bool isFinalAnswer;
  final String? model;
  final DateTime? time;
  final bool screenLine;
  final NativeTokenUsage? usage;
  final bool textTruncated;
  final bool reasoningTruncated;
}

typedef NativeToolFailure = ({String name, String code, String? reason, bool reasonTruncated});
typedef NativeNoticeFailure = ({String code, String message, int? status, bool messageTruncated});

NativeToolFailure? _toolFailure(Object? value) {
  if (value == null) return null;
  if (value is! Map) throw const FormatException('Invalid native tool failure');
  return (
    name: _field<String>(value, 'name'),
    code: _field<String>(value, 'code'),
    reason: _optionalString(value, 'reason'),
    reasonTruncated: _optionalBool(value, 'reasonTruncated'),
  );
}

NativeNoticeFailure? _noticeFailure(Object? value) {
  if (value == null) return null;
  if (value is! Map) throw const FormatException('Invalid native notice failure');
  return (
    code: _field<String>(value, 'code'),
    message: _field<String>(value, 'message'),
    status: _optionalInt(value, 'status'),
    messageTruncated: _optionalBool(value, 'messageTruncated'),
  );
}

final class NativeSessionToolRow extends NativeSessionRow {
  const NativeSessionToolRow({
    required super.key,
    required this.callId,
    required this.name,
    required this.arguments,
    required this.status,
    required this.resultText,
    required this.seq,
    this.callSeq,
    this.phoneRunId,
    this.approvalOutcome,
    this.failure,
    this.argumentsTruncated = false,
    this.resultTruncated = false,
  });

  final String callId;
  final String name;
  final String arguments;

  /// Kotlin ToolStatus enum name, for example SUCCEEDED or STREAMING.
  final String status;
  final String resultText;
  final int? seq;

  /// Dispatch sequence, distinct from the row's originating message.
  final int? callSeq;
  final String? phoneRunId;

  /// Recorded outcome for display only. Live permissions stay with the Host.
  final String? approvalOutcome;
  final NativeToolFailure? failure;
  final bool argumentsTruncated;
  final bool resultTruncated;
}

final class NativeSessionNoticeRow extends NativeSessionRow {
  const NativeSessionNoticeRow({
    required super.key,
    required this.seq,
    required this.kind,
    required this.text,
    this.senderSessionId,
    this.details,
    this.detailsTruncated = false,
    this.failure,
    this.textTruncated = false,
  });

  final int seq;
  final String kind;
  final String text;
  final String? senderSessionId;
  final String? details;
  final bool detailsTruncated;
  final NativeNoticeFailure? failure;
  final bool textTruncated;
}

T _field<T>(Map<Object?, Object?> map, String name) {
  final value = map[name];
  if (value is! T) throw FormatException('Invalid native session rows field: $name');
  return value;
}

int? _optionalInt(Map<Object?, Object?> map, String name) {
  final value = map[name];
  if (value != null && value is! int) {
    throw FormatException('Invalid native session rows field: $name');
  }
  return value as int?;
}

String? _optionalString(Map<Object?, Object?> map, String name) {
  final value = map[name];
  if (value != null && value is! String) {
    throw FormatException('Invalid native session rows field: $name');
  }
  return value as String?;
}

bool _optionalBool(Map<Object?, Object?> map, String name) {
  final value = map[name];
  if (value != null && value is! bool) {
    throw FormatException('Invalid native session rows field: $name');
  }
  return value as bool? ?? false;
}

NativeSessionRow _rowFromMap(Object? value) {
  if (value is! Map) throw const FormatException('Invalid native session row');
  final map = Map<Object?, Object?>.from(value);
  final key = _field<String>(map, 'key');
  return switch (_field<String>(map, 'type')) {
    'user' => NativeSessionUserRow(
      key: key,
      seq: _field<int>(map, 'seq'),
      time: DateTime.fromMillisecondsSinceEpoch(_field<int>(map, 'time')),
      text: _field<String>(map, 'text'),
      sourceKind: _field<String>(map, 'sourceKind'),
      requestId: _optionalString(map, 'requestId'),
      attachmentsTruncated: _optionalBool(map, 'attachmentsTruncated'),
      images: _attachments(
        map['images'],
        (image) => (
          attachmentId: _field<String>(image, 'attachmentId'),
          mediaType: _field<String>(image, 'mediaType'),
          bytes: _optionalInt(image, 'bytes'),
          width: _optionalInt(image, 'width'),
          height: _optionalInt(image, 'height'),
          name: _optionalString(image, 'name'),
        ),
      ),
      files: _attachments(
        map['files'],
        (file) => (
          attachmentId: _optionalString(file, 'attachmentId'),
          name: _optionalString(file, 'name'),
          bytes: _optionalInt(file, 'bytes'),
        ),
      ),
      textTruncated: _optionalBool(map, 'textTruncated'),
    ),
    'assistant' => NativeSessionAssistantRow(
      key: key,
      id: _field<String>(map, 'id'),
      seq: _optionalInt(map, 'seq'),
      turn: _optionalInt(map, 'turn'),
      step: _optionalInt(map, 'step'),
      text: _field<String>(map, 'text'),
      reasoning: _field<String>(map, 'reasoning'),
      streaming: _field<bool>(map, 'streaming'),
      interrupted: _field<bool>(map, 'interrupted'),
      isFinalAnswer: _field<bool>(map, 'isFinalAnswer'),
      model: _optionalString(map, 'model'),
      time: switch (_optionalInt(map, 'time')) {
        null => null,
        final ms => DateTime.fromMillisecondsSinceEpoch(ms),
      },
      screenLine: _optionalBool(map, 'screenLine'),
      usage: _usage(map['usage']),
      textTruncated: _optionalBool(map, 'textTruncated'),
      reasoningTruncated: _optionalBool(map, 'reasoningTruncated'),
    ),
    'tool' => NativeSessionToolRow(
      key: key,
      callId: _field<String>(map, 'callId'),
      name: _field<String>(map, 'name'),
      arguments: _field<String>(map, 'arguments'),
      status: _field<String>(map, 'status'),
      resultText: _field<String>(map, 'resultText'),
      seq: _optionalInt(map, 'seq'),
      callSeq: _optionalInt(map, 'callSeq'),
      phoneRunId: _optionalString(map, 'phoneRunId'),
      approvalOutcome: _optionalString(map, 'approvalOutcome'),
      failure: _toolFailure(map['failure']),
      argumentsTruncated: _optionalBool(map, 'argumentsTruncated'),
      resultTruncated: _optionalBool(map, 'resultTruncated'),
    ),
    'notice' => NativeSessionNoticeRow(
      key: key,
      seq: _field<int>(map, 'seq'),
      kind: _field<String>(map, 'kind'),
      senderSessionId: _optionalString(map, 'senderSessionId'),
      details: _optionalString(map, 'details'),
      detailsTruncated: _optionalBool(map, 'detailsTruncated'),
      failure: _noticeFailure(map['failure']),
      text: _field<String>(map, 'text'),
      textTruncated: _optionalBool(map, 'textTruncated'),
    ),
    _ => throw const FormatException('Unknown native session row type'),
  };
}
