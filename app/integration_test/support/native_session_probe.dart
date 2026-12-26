import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'probe_session_server.dart';

/// Offline-only controls for the Android passive session subscription channel.
/// Servers are bound only after the first open; production chat is untouched.
class NativeSessionProbe extends StatefulWidget {
  const NativeSessionProbe({super.key});

  @override
  State<NativeSessionProbe> createState() => _NativeSessionProbeState();
}

class _NativeSessionProbeState extends State<NativeSessionProbe> {
  static const _channel = MethodChannel('dsh/native/session_probe');
  static const _cookie = 'probe-auth=1';
  static const _freshCookie = 'probe-auth=2';

  final _hosts = <String, ProbeSessionServer?>{'A': null, 'B': null};
  final _opened = <String, String>{};
  String _host = 'A';
  final _logs = <String>[];
  final _logKinds = <String>[];
  Map<String, Object?> _stats = const {};
  var _busy = false;
  var _generation = 0;
  var _foreground = true;
  var _usedChannel = false;
  var _disposed = false;
  var _authPending = false;
  var _auth401 = false;
  var _pageDelayed = false;

  @override
  void initState() {
    super.initState();
    _channel.setMethodCallHandler(_onMethod);
  }

  Future<Object?> _onMethod(MethodCall call) async {
    final args = call.arguments;
    final map = args is Map ? args : const {};
    final generation = (map['generation'] as num?)?.toInt();
    if (generation != null && generation != _generation) return null;
    if (!mounted) return null;
    setState(() {
      if (call.method == 'published') {
        _log('gen=${map['generation']} ${map['session']} cursor=${map['cursor']}', 'published');
      } else if (call.method == 'authRequired') {
        _authPending = true;
        _log('gen=${map['generation']} 等待新凭据，请恢复', 'auth');
      } else if (call.method == 'stopped') {
        _log('gen=${map['generation']} ${map['session']} 停止：${map['reason']}', 'stopped');
      }
    });
    return null;
  }

  void _log(String line, String kind) {
    _logs.add(line);
    _logKinds.add(kind);
    if (_logs.length > 50) {
      _logs.removeAt(0);
      _logKinds.removeAt(0);
    }
  }

  Future<ProbeSessionServer> _server(String host) async {
    final existing = _hosts[host];
    if (existing != null) return existing;
    final server = await ProbeSessionServer.start();
    if (!mounted) {
      unawaited(server.close());
      throw StateError('探针已移除');
    }
    _hosts[host] = server;
    return server;
  }

  Future<Object?> _invoke(String method, [Map<String, Object?> args = const {}]) async {
    _usedChannel = true;
    return _channel.invokeMethod<Object?>(method, args);
  }

  Future<void> _refresh() async {
    if (_disposed) return;
    final result = await _invoke('stats');
    if (!mounted || result is! Map) return;
    setState(() {
      _stats = Map<String, Object?>.from(result);
      _generation = (_stats['generation'] as num?)?.toInt() ?? _generation;
      _foreground = _stats['foreground'] as bool? ?? _foreground;
      final registered = (_stats['sessions'] as List?)?.cast<String>() ?? const <String>[];
      _opened
        ..clear()
        ..addAll(<String, String>{for (final session in registered) session: _host});
    });
  }

  Future<void> _run(Future<void> Function() action) async {
    if (_busy || _disposed) return;
    setState(() => _busy = true);
    try {
      await action();
      await _refresh();
    } catch (error) {
      if (mounted) setState(() => _log('操作失败：$error', 'stopped'));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _openSession(String session) async {
    final previousGeneration = _generation;
    final server = await _server(_host);
    final result = await _invoke('open', {'host': server.baseUrl, 'cookie': _cookie, 'session': session});
    if (!mounted) return;
    final generation = result is Map ? (result['generation'] as num?)?.toInt() : null;
    if (generation != null) _generation = generation;
    _opened[session] = _host;
    if (generation != null && generation != previousGeneration) _authPending = false;
  }

  Future<void> _close(String session) async {
    await _invoke('close', {'session': session});
    _opened.remove(session);
  }

  Future<void> _switchHost() async {
    _host = _host == 'A' ? 'B' : 'A';
    if (_opened.isEmpty) return;
    final sessions = _opened.keys.toList();
    final server = await _server(_host);
    _auth401 = false;
    _pageDelayed = false;
    server.upgradeStatus = 200;
    server.pageStatus = 200;
    server.pageDelay = Duration.zero;
    for (final session in sessions) {
      final result = await _invoke('open', {
        'host': server.baseUrl,
        'cookie': _authPending ? _freshCookie : _cookie,
        'session': session,
      });
      final generation = result is Map ? (result['generation'] as num?)?.toInt() : null;
      if (generation != null) _generation = generation;
      _opened[session] = _host;
    }
    _authPending = false;
  }

  Future<void> _toggle401() async {
    final server = await _server(_host);
    _auth401 = !_auth401;
    server.upgradeStatus = _auth401 ? 401 : 200;
    server.pageStatus = _auth401 ? 401 : 200;
  }

  Future<void> _togglePageDelay() async {
    final server = await _server(_host);
    _pageDelayed = !_pageDelayed;
    server.pageDelay = _pageDelayed ? const Duration(seconds: 5) : Duration.zero;
  }

  Future<void> _resume() async {
    for (final server in _hosts.values) {
      server?.upgradeStatus = 200;
      server?.pageStatus = 200;
    }
    await _invoke('resume', {'cookie': _freshCookie});
    _authPending = false;
    _auth401 = false;
  }

  Future<void> _disposeChannel() async {
    _disposed = true;
    _opened.clear();
    _stats = const {};
    _authPending = false;
    if (_usedChannel) await _invoke('dispose');
    final result = await _invoke('stats');
    if (result is Map) _stats = Map<String, Object?>.from(result);
    for (final server in _hosts.values) {
      unawaited(server?.close());
    }
  }

  @override
  void dispose() {
    _channel.setMethodCallHandler(null);
    if (_usedChannel && !_disposed) unawaited(_channel.invokeMethod<Object?>('dispose'));
    for (final server in _hosts.values) {
      unawaited(server?.close());
    }
    super.dispose();
  }

  int _count(String key) => (_stats[key] as num?)?.toInt() ?? 0;

  Widget _button(String key, String label, Future<void> Function() action, {bool primary = false}) {
    final child = Text(label);
    return primary
        ? FilledButton(key: ValueKey(key), onPressed: _busy || _disposed ? null : () => _run(action), child: child)
        : OutlinedButton(key: ValueKey(key), onPressed: _busy || _disposed ? null : () => _run(action), child: child);
  }

  Widget _serverLine(String host, ProbeSessionServer? server) => Padding(
    padding: const EdgeInsets.only(top: 2),
    child: Text(
      '主机 $host：连接 ${server?.connections ?? 0} · 跟随 ${server?.follows.values.fold<int>(0, (sum, count) => sum + count) ?? 0} · 取消 ${server?.cancels ?? 0} · 补页 ${server?.pageRequests ?? 0}',
    ),
  );

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final sessions = (_stats['sessions'] as List?)?.cast<String>() ?? const <String>[];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const SizedBox(height: 12),
        const Text('原生只读会话探针', style: TextStyle(fontWeight: FontWeight.bold)),
        const Text('使用合成回环主机与临时凭据；不读取正式会话，也不记录凭据或正文。'),
        Text('当前主机：$_host'),
        Wrap(
          spacing: 8,
          runSpacing: 4,
          children: [
            _button('probe-session-open-a', '打开会话 A', () => _openSession('probe-a'), primary: true),
            _button('probe-session-open-b', '打开会话 B', () => _openSession('probe-b'), primary: true),
            _button('probe-session-close-a', '关闭 A', () => _close('probe-a')),
            _button('probe-session-close-b', '关闭 B', () => _close('probe-b')),
            _button('probe-session-background', '切后台', () => _invoke('background')),
            _button('probe-session-foreground', '恢复前台', () => _invoke('foreground')),
            _button('probe-session-switch-host', '切换主机', _switchHost),
            _button('probe-session-page-delay', _pageDelayed ? '补页延迟：5 秒' : '延迟补页：关', _togglePageDelay),
            _button('probe-session-auth-401', _auth401 ? '取消 401 拒绝' : '下次握手/补页 401', _toggle401),
            Container(
              decoration: _authPending
                  ? BoxDecoration(color: colors.errorContainer, borderRadius: BorderRadius.circular(8))
                  : null,
              child: _button('probe-session-resume', _authPending ? '等待新凭据 · 恢复' : '恢复凭据', _resume, primary: true),
            ),
            _button('probe-session-dispose', '销毁探针', _disposeChannel),
          ],
        ),
        const SizedBox(height: 8),
        Text(
          'generation=${_count('generation')} · ${_foreground ? '前台' : '后台'} · 会话 ${sessions.join('、')}',
          key: const ValueKey('probe-session-status'),
        ),
        Text(
          '订阅 ${_count('subscriptions')} · 连接 ${_count('connections')} · 补页 ${_count('pages')} · 取消补页 ${_count('pagesCanceled')}',
        ),
        Text('发布 ${_count('publishes')} · 丢弃旧帧 ${_count('staleDrops')} · 鉴权暂停 ${_count('authPauses')}'),
        _serverLine('A', _hosts['A']),
        _serverLine('B', _hosts['B']),
        if (_disposed) const Text('探针已销毁'),
        for (var i = 0; i < _logs.length; i++)
          Padding(
            padding: const EdgeInsets.only(top: 2),
            child: Text(
              _logs[i],
              key: ValueKey('probe-session-log-$i'),
              style: TextStyle(
                color: _logKinds[i] == 'stopped'
                    ? colors.error
                    : _logKinds[i] == 'auth'
                    ? colors.primary
                    : null,
              ),
            ),
          ),
      ],
    );
  }
}
