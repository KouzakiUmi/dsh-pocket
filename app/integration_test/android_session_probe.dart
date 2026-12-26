// Offline Android development entry, never imported by the production app.
// Run on a clean .rootdev installation. The native picker, Flutter sheet and
// controller are real. All Agent RPCs go to an in-memory test socket.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/dev/frame_probe.dart';
import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_model_sheet.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../test/agents/fake_agent_server.dart';
import 'support/live_draft_probe.dart';
import 'support/native_reader_replay.dart';
import 'support/native_session_probe.dart';

Future<void> main() => runWithFrameProbe(() async {
  WidgetsFlutterBinding.ensureInitialized();
  SharedPreferences.setMockInitialValues({});
  runApp(const AndroidSessionProbe());
});

class _Host extends ActiveHostController {
  @override
  HostRef build() => const HostRef.ssh('offline-model-probe');
}

class AndroidSessionProbe extends StatefulWidget {
  const AndroidSessionProbe({super.key});

  @override
  State<AndroidSessionProbe> createState() => _AndroidSessionProbeState();
}

enum _Response { slow, refuse, timeout }

class _AndroidSessionProbeState extends State<AndroidSessionProbe> {
  final _server = FakeAgentServer();
  late final _client = _server.client();
  String _backend = 'acp:opencode';
  String _current = 'model-0';
  _Response _response = _Response.slow;
  final _reports = <String>[];
  var _running = false;

  Map<String, Object?> _caps() => {
    'models': {
      'current': _current,
      'options': [
        for (var i = 0; i < 50; i++) {'id': 'model-$i', 'label': '离线模型 $i'},
      ],
    },
  };

  @override
  void initState() {
    super.initState();
    _server.handlers['open'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {
        'key': '$_backend/probe',
        'sessionId': 'probe',
        'backendId': _backend,
        'cwd': '/offline',
        'status': 'idle',
        'capabilities': _caps(),
        'events': const [],
      },
    });
    _server.handlers['submit'] = (req, socket) => socket.push({
      'id': req['id'],
      'ok': true,
      'result': {'accepted': true},
    });
    _server.handlers['model'] = (req, socket) async {
      final response = _response;
      if (response == _Response.timeout) return;
      await Future<void>.delayed(const Duration(seconds: 3));
      if (!mounted || socket.incoming.isClosed) return;
      if (response == _Response.slow) _current = req['model'] as String;
      socket.push({
        'id': req['id'],
        'ok': true,
        'result': {'kind': response == _Response.slow ? 'switched' : 'refused'},
      });
    };
    _server.handlers['capabilities'] = (req, socket) async {
      await Future<void>.delayed(const Duration(seconds: 3));
      socket.push({'id': req['id'], 'ok': true, 'result': _caps()});
    };
  }

  @override
  void dispose() {
    _client.close();
    super.dispose();
  }

  Future<void> _measure() async {
    if (_running) return;
    setState(() {
      _running = true;
      _reports.clear();
    });
    try {
      await probeLiveDraft(
        report: (row) {
          final line = jsonEncode(row);
          debugPrint('DSH_DRAFT_PROBE $line');
          _reports.add(line);
        },
      );
    } catch (error) {
      _reports.add('测量失败 $error');
    } finally {
      if (mounted) setState(() => _running = false);
    }
  }

  // Keep the same host connection when changing delay or reporting results.
  late final _overrides = [
    operatingSystemProvider.overrideWithValue('android'),
    activeHostProvider.overrideWith(_Host.new),
    activeAgentBackendProvider.overrideWith((_) => _backend),
    agentNewChatCwdProvider.overrideWithValue('/offline'),
    activeConnectionProvider.overrideWithValue(
      AsyncData<HostConnection?>(
        HostConnection(client: _client, isLocal: false, kind: HostKind.ssh, hostId: 'offline-model-probe'),
      ),
    ),
    agentBackendsProvider.overrideWith((_) async => const AgentBackendsSnapshot(backends: [], live: [])),
  ];

  @override
  Widget build(BuildContext context) => ProviderScope(
    overrides: _overrides,
    child: MaterialApp(
      theme: buildLightTheme(),
      locale: const Locale('zh', 'CN'),
      supportedLocales: const [Locale('zh', 'CN')],
      localizationsDelegates: GlobalMaterialLocalizations.delegates,
      home: Scaffold(
        appBar: AppBar(title: const Text('模型面板离线测试')),
        body: Consumer(
          builder: (context, ref, _) {
            final chat = ref.watch(agentChatProvider);
            final controller = ref.read(agentChatProvider.notifier);
            int count(String op) => _server.requests.where((r) => r['op'] == op).length;
            return ListView(
              padding: const EdgeInsets.all(20),
              children: [
                const Text('使用模拟会话，选择模型和回读各等待 3 秒。切换期间可关闭再重开面板。'),
                if (!chat.started)
                  for (final name in ['opencode', 'pi'])
                    FilledButton(
                      onPressed: chat.loading || chat.opening
                          ? null
                          : () async {
                              _backend = 'acp:$name';
                              _current = 'model-0';
                              _server.requests.clear();
                              ref.invalidate(activeAgentBackendProvider);
                              await WidgetsBinding.instance.endOfFrame;
                              if (context.mounted) await ref.read(agentChatProvider.notifier).send('offline');
                            },
                      child: Text('模拟 $name'),
                    )
                else ...[
                  Text('${chat.backendId}  ·  ${chat.model}'),
                  Text('切换 ${count('model')} 次，回读 ${count('capabilities')} 次'),
                  DropdownButton<_Response>(
                    value: _response,
                    items: const [
                      DropdownMenuItem(value: _Response.slow, child: Text('延迟成功')),
                      DropdownMenuItem(value: _Response.refuse, child: Text('拒绝切换')),
                      DropdownMenuItem(value: _Response.timeout, child: Text('不回应，等待超时')),
                    ],
                    onChanged: (value) => setState(() => _response = value!),
                  ),
                  FilledButton(onPressed: () => showAgentModelSheet(context), child: const Text('打开模型面板')),
                  TextButton(onPressed: () => controller.newChat(), child: const Text('结束模拟对话')),
                ],
                if (chat.error case final error?) Text(error),
                const Divider(),
                const NativeSessionProbe(),
                const NativeReaderReplay(),
                OutlinedButton(onPressed: _running ? null : _measure, child: Text(_running ? '测量中' : '测量分片合并')),
                for (final row in _reports) SelectableText(row),
              ],
            );
          },
        ),
      ),
    ),
  );
}
