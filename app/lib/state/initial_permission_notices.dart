import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Command ids created by the app's automatic local permission setup.
///
/// Only the session/command identities are retained. The command stays in the
/// Host log and in permission projections; this store only lets the chat omit
/// its setup notice after a restart.
class InitialPermissionNotices {
  InitialPermissionNotices({this.prefsKey = defaultPrefsKey});

  static const defaultPrefsKey = 'initial_permission_command_ids_v1';
  static const _maxSessions = 2048;

  final String prefsKey;
  final _bySession = <String, Set<String>>{};
  Future<void>? _load;
  Future<void> _writes = Future<void>.value();

  Future<void> ensureLoaded() => _load ??= _read();

  Future<void> _read() async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final raw = prefs.getString(prefsKey);
      if (raw == null || raw.isEmpty) return;
      final decoded = jsonDecode(raw);
      if (decoded is! Map) return;
      final recent = Map.of(_bySession);
      _bySession.clear();
      for (final entry in decoded.entries) {
        final sessionId = entry.key;
        final ids = entry.value;
        if (sessionId is! String || ids is! List) continue;
        final target = _bySession.putIfAbsent(sessionId, () => <String>{});
        for (final id in ids) {
          if (id is String && id.isNotEmpty) target.add(id);
        }
      }
      // A session may have been created before the initial read completed.
      for (final entry in recent.entries) {
        _bySession.putIfAbsent(entry.key, () => <String>{}).addAll(entry.value);
      }
      _trim();
    } catch (_) {
      // A missing or unreadable store must never prevent a chat from opening.
    }
  }

  Set<String> commandIds(String sessionId) {
    final ids = _bySession[sessionId];
    return ids == null ? const <String>{} : Set<String>.unmodifiable(ids);
  }

  bool contains(String sessionId, String commandId) => _bySession[sessionId]?.contains(commandId) ?? false;

  void _trim() {
    while (_bySession.length > _maxSessions) {
      _bySession.remove(_bySession.keys.first);
    }
  }

  void remember(String sessionId, CommandResult result) {
    final commandId = result.commandId;
    if (!result.success || commandId == null || commandId.isEmpty) return;
    if (!_bySession.putIfAbsent(sessionId, () => <String>{}).add(commandId)) return;
    _trim();
    // Serialize writes so an older snapshot cannot overwrite a newer marker.
    _writes = _writes.then((_) => _write());
  }

  Future<void> _write() async {
    try {
      await ensureLoaded();
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        prefsKey,
        jsonEncode({
          for (final entry in _bySession.entries) entry.key: entry.value.toList(growable: false),
        }),
      );
    } catch (_) {
      // The in-memory marker still covers the current app run.
    }
  }

  /// Waits for the identities remembered so far to reach preferences.
  Future<void> flush() async {
    await ensureLoaded();
    await _writes;
  }
}

final initialPermissionNotices = InitialPermissionNotices();
