import 'dart:async';

import 'package:dsh_app/ui/chat/chat_rows.dart';
import 'package:dsh_app/ui/chat/native_chat_reader.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';

/// Replay only synthetic messages through the same bounded projection, patch
/// encoder and Android dialog used by a live conversation.
class NativeReaderReplay extends StatefulWidget {
  const NativeReaderReplay({super.key});

  @override
  State<NativeReaderReplay> createState() => _NativeReaderReplayState();
}

class _NativeReaderReplayState extends State<NativeReaderReplay> {
  NativeChatLink? _link;
  Timer? _timer;

  AssistantRow _row(int id, String text, {bool draft = false}) => AssistantRow(
    AssistantChatItem(id: 'probe-$id', seq: draft ? null : id, text: text, reasoning: '', streaming: draft),
  );

  void _open() {
    if (_link != null) return;
    final history = [for (var i = 1; i < 500; i++) _row(i, i % 3 == 0 ? '第 $i 条 · 春风' : '第 $i 条 · 晴天')];
    var id = 500;
    String prefix() => '第 $id 条 · ';
    var body = prefix();
    final link = _link = NativeChatLink.open(
      context,
      [...history, _row(id, body, draft: true)],
      scope: this,
      isCurrent: () => mounted,
      onClosed: () {
        _timer?.cancel();
        _link = null;
      },
      running: true,
    );
    if (link == null) return;

    // The search term crosses two updates. Every fourth update commits the
    // draft, drops the oldest row and starts a new draft in the same patch.
    const pieces = ['春', '风', '拂', '面'];
    var step = 0;
    _timer = Timer.periodic(const Duration(milliseconds: 250), (timer) {
      final phase = step++ % pieces.length;
      body += pieces[phase];
      if (phase == pieces.length - 1) {
        history.removeAt(0);
        history.add(_row(id++, body));
        body = prefix();
      }
      final done = step >= 240;
      if (done) timer.cancel();
      link.update(
        [...history, _row(id, done ? '回放结束' : body, draft: !done)],
        scope: this,
        running: !done,
        needsInput: false,
      );
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    _link?.close();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => OutlinedButton(
    key: const ValueKey('probe-native-reader'),
    onPressed: _open,
    child: const Text('回放 500 条消息，搜索「春风」'),
  );
}
