import 'dart:convert';

import 'package:dsh_app/ui/chat/tool_view.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  ToolView view(String name, Map<String, Object?> args, Object result, {ToolStatus status = ToolStatus.succeeded}) =>
      ToolView.of(
        ToolChatItem(
          callId: 'c',
          name: name,
          arguments: jsonEncode(args),
          status: status,
          resultParts: [TextPart(jsonEncode(result))],
        ),
      );
  test('inspect directory lists providers and methods while retaining schema details', () {
    final v = view('cordis_inspect', {}, {
      'providers': [
        {
          'id': 'tools',
          'platform': 'host',
          'methods': [
            {
              'name': 'list',
              'inputSchema': {'type': 'object'},
            },
          ],
        },
      ],
    });
    expect(v.coreResult, 'host · tools · list');
    expect(v.resultText, contains('inputSchema'));
    expect(
      view('cordis_inspect', {}, {
        'providers': ['unknown'],
      }).coreResult,
      isNull,
    );
  });
  test('session delivery requires its successful receipt; trace identifies the event', () {
    final args = {'session_id': 's2', 'message': 'hello'};
    expect(view('session_send_message', args, {'message_id': 'm1'}).coreResult, contains('m1'));
    expect(view('session_send_message', args, {'message_id': 'm1'}, status: ToolStatus.failed).coreResult, isNull);
    expect(view('session_event_read', {'session_id': 's2', 'seq': 0}, '').summary, 's2 · #0');
    expect(view('change_host', {'host': 'local'}, '').summary, 'local');
  });
}
