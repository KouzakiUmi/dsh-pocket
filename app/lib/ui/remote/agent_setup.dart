import 'package:dsh_client/dsh_client.dart';

// Manual fallback for Hosts without an installer. `hint` is human-readable
// prose (or even a diagnostic), never shell input. Keep both actions local to
// the exact preset ID, not the display name a custom agent can also use.
const terminalAgentSetup = {
  'acp:opencode': (install: 'npm i -g opencode-ai', login: 'opencode auth login'),
  'acp:qwen': (install: 'npm i -g @qwen-code/qwen-code', login: 'qwen'),
  'acp:kiro': (install: 'curl -fsSL https://cli.kiro.dev/install | bash', login: 'kiro-cli login'),
  'acp:perch': (install: 'npm i -g perchai-cli', login: 'perch login'),
  'acp:devin': (install: 'curl -fsSL https://cli.devin.ai/install.sh | bash', login: 'devin auth login'),
};

// Like agy, these are listed whenever the Host returns them (an older Host
// does not, and a custom agent with the same name has another ID), even
// before they are installed. New Hosts can then offer a one-tap installer;
// older ones still explain the fixed manual command on the agent's own page.
const _alwaysListed = {'acp:agy', 'acp:kiro', 'acp:perch', 'acp:devin'};
bool agentAlwaysListed(String id, {String? installVersion}) =>
    _alwaysListed.contains(id) ||
    (installVersion != null && (id == 'acp:pi' || terminalAgentSetup.containsKey(id)));

// The current Host also advertises an installer on a timed-out probe.
bool agentDetectionTimedOut(AgentBackendInfo backend) =>
    !backend.installed && backend.hint?.trim() == 'detection timed out';

/// Only these fixed local actions may be submitted to a new shell. Never
/// concatenate a server command, provider name, URL or user-supplied argument.
String? agentLoginCommand(String id) =>
    id == 'acp:qwen' ? 'qwen --auth-type qwen-subscription' : terminalAgentSetup[id]?.login;

/// Fixed device-flow / manual-token commands for remote or headless hosts.
/// Shown as text only; nothing runs until the person acts in a terminal.
String? agentHeadlessLoginCommand(String id) => switch (id) {
  'acp:kiro' => 'kiro-cli login --use-device-flow',
  'acp:devin' => 'devin auth login --force-manual-token-flow',
  'acp:perch' => 'perch login',
  _ => null,
};
