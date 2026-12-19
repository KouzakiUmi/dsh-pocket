import 'dart:async';

import 'package:flutter/services.dart';

/// Passive native session transport. Disabled by default and not wired to chat.
class NativeSessionBridge {
  NativeSessionBridge({MethodChannel? channel}) : _channel = channel ?? const MethodChannel('dsh/native/session') {
    _channel.setMethodCallHandler(_onMethod);
  }

  static const enabled = bool.fromEnvironment('DSH_NATIVE_SESSION');

  final MethodChannel _channel;
  final _published = StreamController<NativeSessionPublished>.broadcast();
  final _authRequired = StreamController<int>.broadcast();
  final _stopped = StreamController<NativeSessionStopped>.broadcast();
  var _generation = 0;
  var _disposed = false;
  Future<void>? _disposeFuture;

  Stream<NativeSessionPublished> get published => _published.stream;
  Stream<int> get authRequired => _authRequired.stream;
  Stream<NativeSessionStopped> get stopped => _stopped.stream;

  Future<int> open({required String host, String? cookie, required String session}) async {
    final result = await _invoke('open', {'host': host, 'cookie': ?cookie, 'session': session});
    return _updateGeneration(result);
  }

  Future<void> close(String session) => _invoke('close', {'session': session});

  Future<void> background() => _invoke('background');

  Future<void> foreground() => _invoke('foreground');

  Future<void> resume(String cookie) => _invoke('resume', {'cookie': cookie});

  Future<void> dispose() => _disposeFuture ??= _dispose();

  Future<void> _dispose() async {
    _disposed = true;
    try {
      await _channel.invokeMethod<Object?>('dispose');
    } finally {
      _channel.setMethodCallHandler(null);
      // Start all closes together: a paused subscriber on one stream must not
      // delay closing the other streams.
      await Future.wait([_published.close(), _authRequired.close(), _stopped.close()]);
    }
  }

  Future<Map<String, Object?>> stats() async {
    final result = await _invoke('stats');
    if (result is Map) _updateGeneration(result);
    return Map<String, Object?>.from(result as Map);
  }

  /// Copies the current bounded native row projection. The response must still
  /// belong to the generation that issued the request; rows never advance the
  /// generation gate itself (only open/stats do).
  Future<NativeSessionRows> rows(String session) async {
    if (session.trim().isEmpty) throw ArgumentError.value(session, 'session');
    final requestGeneration = _generation;
    final result = await _invoke('rows', {'session': session});
    if (result is! Map) throw const FormatException('Invalid native session rows');
    if (result['generation'] is! int || result['generation'] != requestGeneration) {
      throw StateError('Native session rows generation changed');
    }
    if (result['session'] != session) {
      throw StateError('Native session rows session changed');
    }
    return NativeSessionRows._fromMap(result, requestGeneration);
  }

  Future<Object?> _invoke(String method, [Map<String, Object?>? args]) {
    if (_disposed) throw StateError('NativeSessionBridge is disposed');
    return _channel.invokeMethod<Object?>(method, args);
  }

  int _updateGeneration(Object? result) {
    if (result is! Map || result['generation'] is! int) {
      throw const FormatException('Invalid native session generation');
    }
    _generation = result['generation'] as int;
    return _generation;
  }

  Future<Object?> _onMethod(MethodCall call) async {
    final args = call.arguments;
    if (_disposed || args is! Map || args['generation'] is! int) return null;
    if (args['generation'] != _generation) return null;
    switch (call.method) {
      case 'published':
        final session = args['session'];
        final cursor = args['cursor'];
        if (session is String && session.trim().isNotEmpty && cursor is int) {
          _published.add(NativeSessionPublished(session, cursor));
        }
      case 'authRequired':
        _authRequired.add(_generation);
      case 'stopped':
        final session = args['session'];
        final reason = args['reason'];
        if (session is String && session.trim().isNotEmpty && reason is String && reason.trim().isNotEmpty) {
          _stopped.add(NativeSessionStopped(session, reason));
        }
    }
    return null;
  }
}

class NativeSessionPublished {
  const NativeSessionPublished(this.session, this.cursor);

  final String session;
  final int cursor;
}

class NativeSessionStopped {
  const NativeSessionStopped(this.session, this.reason);

  final String session;
  final String reason;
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

sealed class NativeSessionRow {
  const NativeSessionRow({required this.key});

  final String key;
}

final class NativeSessionUserRow extends NativeSessionRow {
  const NativeSessionUserRow({
    required super.key,
    required this.seq,
    required this.time,
    required this.text,
    required this.sourceKind,
    this.textTruncated = false,
  });

  final int seq;
  final DateTime time;
  final String text;
  final String sourceKind;
  final bool textTruncated;
}

final class NativeSessionAssistantRow extends NativeSessionRow {
  const NativeSessionAssistantRow({
    required super.key,
    required this.id,
    required this.seq,
    required this.text,
    required this.reasoning,
    required this.streaming,
    required this.interrupted,
    required this.isFinalAnswer,
    required this.model,
    this.textTruncated = false,
    this.reasoningTruncated = false,
  });

  final String id;
  final int? seq;
  final String text;
  final String reasoning;
  final bool streaming;
  final bool interrupted;
  final bool isFinalAnswer;
  final String? model;
  final bool textTruncated;
  final bool reasoningTruncated;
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
  final bool argumentsTruncated;
  final bool resultTruncated;
}

final class NativeSessionNoticeRow extends NativeSessionRow {
  const NativeSessionNoticeRow({
    required super.key,
    required this.seq,
    required this.kind,
    required this.text,
    this.textTruncated = false,
  });

  final int seq;
  final String kind;
  final String text;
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
      textTruncated: _optionalBool(map, 'textTruncated'),
    ),
    'assistant' => NativeSessionAssistantRow(
      key: key,
      id: _field<String>(map, 'id'),
      seq: _optionalInt(map, 'seq'),
      text: _field<String>(map, 'text'),
      reasoning: _field<String>(map, 'reasoning'),
      streaming: _field<bool>(map, 'streaming'),
      interrupted: _field<bool>(map, 'interrupted'),
      isFinalAnswer: _field<bool>(map, 'isFinalAnswer'),
      model: _optionalString(map, 'model'),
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
      argumentsTruncated: _optionalBool(map, 'argumentsTruncated'),
      resultTruncated: _optionalBool(map, 'resultTruncated'),
    ),
    'notice' => NativeSessionNoticeRow(
      key: key,
      seq: _field<int>(map, 'seq'),
      kind: _field<String>(map, 'kind'),
      text: _field<String>(map, 'text'),
      textTruncated: _optionalBool(map, 'textTruncated'),
    ),
    _ => throw const FormatException('Unknown native session row type'),
  };
}
