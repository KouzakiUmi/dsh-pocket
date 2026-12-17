import 'package:dsh_client/dsh_client.dart';

// The bundled ACP presets without a Host installer. `hint` is human-readable
// prose (or even a diagnostic), never shell input. Keep both actions local to
// the exact preset ID, not the display name a custom agent can also use.
const terminalAgentSetup = {
  'acp:opencode': (install: 'npm i -g opencode-ai', login: 'opencode auth login'),
  'acp:gemini': (install: 'npm i -g @google/gemini-cli', login: 'gemini'),
  'acp:qwen': (install: 'npm i -g @qwen-code/qwen-code', login: 'qwen'),
};

// The current Host also advertises an installer on a timed-out probe.
bool agentDetectionTimedOut(AgentBackendInfo backend) =>
    !backend.installed && backend.hint?.trim() == 'detection timed out';
