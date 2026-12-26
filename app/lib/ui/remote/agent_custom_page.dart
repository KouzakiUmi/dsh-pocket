// 自定义 Agent: ACP agents the owner adds to the active Host, any CLI that
// speaks the Agent Client Protocol over stdio. The Host runs them; they join
// the host sheet's 「Agent 引擎」 list as `acp:custom-…` backends.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_settings_state.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../bots/bot_sheets.dart' show confirmDelete;
import '../chat/agent/agent_mark.dart';
import '../common/app_sheet.dart';
import '../common/capsule_chip.dart';
import '../common/list_page_row.dart';
import '../common/sheet_title_bar.dart';
import '../features/feature_format.dart';
import '../features/feature_widgets.dart';
import '../features/native_feature_page.dart';
import '../providers/provider_widgets.dart' show FormFieldBlock, FormFieldLabel;
import '../settings/native_offline_row.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';

/// Name and command line the add sheet fills in.
// Agents the Host does not already list (OpenCode, Qwen Code, Pi
// and Antigravity are built in; Claude Code and Codex are native).
const _presets = [
  ('TRAE CLI', 'traecli acp serve'),
  ('WorkBuddy Code CLI', 'codebuddy --acp'),
  ('WorkBuddy Code IDE 5+', 'buddy --acp'),
  ('Qoder CLI', 'qodercli --acp'),
  ('MiniMax Code', 'mcode acp'),
  ('Kiro CLI', 'kiro-cli acp'),
  ('Devin', 'devin acp'),
  ('Perch', 'perch acp'),
  ('Kimi', 'kimi acp'),
  ('GitHub Copilot', 'copilot --acp'),
  ('Cursor', 'cursor-agent acp'),
  ('Cline', 'cline --acp'),
  ('Kilo Code', 'kilo acp'),
  ('Mistral Vibe', 'vibe-acp'),
  ('Goose', 'goose acp'),
];

/// The active Host's custom agents; null without a connection.
final _customAgentsProvider = FutureProvider.autoDispose<List<AgentCustomAgent>?>((ref) async {
  final connection = ref.watch(agentSettingsTargetProvider)?.connection;
  if (connection == null) return null;
  return _withChannel(connection, (channel) => channel.customAgents());
}, retry: (_, _) => null);

Future<T> _withChannel<T>(HostConnection connection, Future<T> Function(AgentChannel channel) run) async {
  final channel = connection.client.openAgentChannel();
  try {
    return await run(channel);
  } finally {
    unawaited(channel.dispose());
  }
}

String _reason(Object error) => error is DshException ? error.message : '$error';

/// Splits a command line at spaces; '…' and "…" keep theirs. Backslashes
/// stay as typed (Windows paths).
List<String> splitCommandLine(String line) {
  final words = <String>[];
  final word = StringBuffer();
  String? quote;
  var inWord = false;
  for (final char in line.split('')) {
    if (quote != null) {
      if (char == quote) {
        quote = null;
      } else {
        word.write(char);
      }
    } else if (char == '"' || char == "'") {
      quote = char;
      inWord = true;
    } else if (char.trim().isEmpty) {
      if (inWord) words.add(word.toString());
      word.clear();
      inWord = false;
    } else {
      word.write(char);
      inWord = true;
    }
  }
  if (inWord) words.add(word.toString());
  return words;
}

/// The words as one line again, quoting those with spaces or quotes.
String joinCommandLine(Iterable<String> words) => words
    .map((w) => w.isNotEmpty && !w.contains(RegExp('[\\s\'"]')) ? w : (w.contains('"') ? "'$w'" : '"$w"'))
    .join(' ');

class AgentCustomAgentsPage extends ConsumerStatefulWidget {
  const AgentCustomAgentsPage({super.key});

  static Route<void> route() => MaterialPageRoute<void>(builder: (_) => const AgentCustomAgentsPage());

  @override
  ConsumerState<AgentCustomAgentsPage> createState() => _AgentCustomAgentsPageState();
}

class _AgentCustomAgentsPageState extends ConsumerState<AgentCustomAgentsPage> {
  final _removing = <AgentCustomAgent>{};

  void _changed() {
    ref.invalidate(_customAgentsProvider);
    ref.read(agentBackendsRefreshProvider.notifier).refresh();
  }

  bool _ownerCurrent(HostRef host, HostConnection connection) =>
      ref.read(activeHostProvider) == host && identical(ref.read(activeConnectionProvider).value, connection);

  // The host returns new objects on every list read. Even an identical
  // name and command cannot revive a menu from a previous visit.
  bool _currentAgent(AgentCustomAgent agent) => ref.read(_customAgentsProvider).asData?.value?.contains(agent) == true;

  Future<void> _add() async {
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).value;
    final list = ref.read(_customAgentsProvider).asData?.value;
    if (connection == null || list == null) return;
    final added = await showAppSheet<bool>(
      context,
      dismissal: SheetDismissal.button,
      isScrollControlled: true,
      builder: (_) => _AddAgentSheet(connection: connection, list: list),
    );
    if (added == true && mounted && _ownerCurrent(host, connection)) _changed();
  }

  void _copy(AgentCustomAgent agent) {
    Feel.tick();
    unawaited(Clipboard.setData(ClipboardData(text: joinCommandLine([agent.command, ...agent.args]))));
    ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(context.l10n.commonCopied)));
  }

  Future<void> _openActions(HostRef host, HostConnection connection, AgentCustomAgent agent) async {
    if (!mounted || _removing.contains(agent) || !_ownerCurrent(host, connection) || !_currentAgent(agent)) return;
    final picked = await showAppSheet<String>(
      context,
      isScrollControlled: true,
      builder: (sheet) => SafeArea(
        top: false,
        child: Consumer(
          builder: (context, ref, _) {
            final currentHost = ref.watch(activeHostProvider);
            final currentConnection = ref.watch(activeConnectionProvider).value;
            final agents = ref.watch(_customAgentsProvider).asData?.value;
            final available =
                currentHost == host && identical(currentConnection, connection) && agents?.contains(agent) == true;
            final l10n = context.l10n;
            void choose(String action) {
              if (available) Navigator.of(sheet).pop(action);
            }

            return NativeActionPanel(
              title: agent.label,
              groups: [
                PanelActionGroup([
                  PanelAction(
                    l10n.agentCustomCopyCommand,
                    available ? () => choose('copy') : null,
                    icon: AppIcons.copy,
                  ),
                  PanelAction(
                    l10n.commonDelete,
                    available ? () => choose('remove') : null,
                    icon: AppIcons.delete,
                    danger: true,
                  ),
                ]),
              ],
            );
          },
        ),
      ),
    );
    if (!mounted || picked == null || !_ownerCurrent(host, connection) || !_currentAgent(agent)) return;
    if (picked == 'copy') {
      _copy(agent);
    } else if (picked == 'remove') {
      await _remove(host, connection, agent);
    }
  }

  Future<void> _remove(HostRef host, HostConnection connection, AgentCustomAgent agent) async {
    final l10n = context.l10n;
    if (!mounted || !_ownerCurrent(host, connection) || !_currentAgent(agent)) return;
    final sure = await confirmDelete(
      context,
      title: l10n.agentCustomRemoveTitle(agent.label),
      body: l10n.agentCustomRemoveBody,
    );
    if (!sure || !mounted || !_ownerCurrent(host, connection) || !_currentAgent(agent)) return;
    setState(() => _removing.add(agent));
    try {
      await _withChannel(connection, (channel) => channel.removeCustomAgent(agent.id));
    } catch (error) {
      if (!mounted || !_ownerCurrent(host, connection) || !_currentAgent(agent)) return;
      setState(() => _removing.remove(agent));
      ScaffoldMessenger.maybeOf(context)
          ?.showSnackBar(SnackBar(content: Text(l10n.agentCustomRemoveFailed(_reason(error)))));
      return;
    }
    if (!mounted || !_ownerCurrent(host, connection) || !_currentAgent(agent)) return;
    Feel.thud();
    // The chat should not stay on an agent that is gone.
    if (ref.read(agentBackendChoiceProvider) == agent.id) {
      unawaited(ref.read(agentBackendChoiceProvider.notifier).select(null));
    }
    _changed();
  }

  Widget _nativePage(
    BuildContext context, {
    required HostRef host,
    required HostConnection? connection,
    required AsyncValue<List<AgentCustomAgent>?> agents,
  }) {
    final l10n = context.l10n;
    final data = NativeSettingsData(l10n);
    final list = agents.asData?.value;
    final rows = <NativeRow>[];
    if (connection == null || (list == null && !agents.hasError && !agents.isLoading)) {
      rows.add(nativeOfflineRow(ref, data));
    } else if (list == null && agents.hasError) {
      rows.add(
        data.link(
          'retry',
          l10n.commonRetry,
          () => ref.invalidate(_customAgentsProvider),
          detail: featureErrorText(l10n.agentCustomLoadFailed, agents.error!),
        ),
      );
    } else if (list == null) {
      rows.add(data.info('loading', l10n.stateLoading, ''));
    } else {
      for (var i = 0; i < list.length; i++) {
        final agent = list[i];
        final busy = _removing.contains(agent);
        rows.add({
          ...data.link(
            'agent-$i',
            agent.label,
            busy ? null : () => unawaited(_openActions(host, connection, agent)),
            detail: busy ? l10n.agentHostRemoving : null,
          ),
          'icon': AppIcons.bot.codePoint,
        });
      }
      if (list.isEmpty) rows.add(data.info('empty', l10n.agentCustomEmpty, ''));
      rows.add(data.entry('add', l10n.agentCustomAdd, AppIcons.add, () => unawaited(_add())));
    }
    return NativeSettingsPage(
      title: l10n.agentCustomTitle,
      subtitle: l10n.agentCustomIntro,
      data: data,
      scope: (host, connection?.client, list, agents.hasError),
      groups: [data.group('agents', '', rows)],
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final agents = ref.watch(_customAgentsProvider);
    _removing.retainAll(agents.asData?.value ?? const <AgentCustomAgent>[]);
    if (ref.watch(nativeActionsProvider)) {
      return _nativePage(context, host: host, connection: connection, agents: agents);
    }
    return AppPage.list(
      title: l10n.agentCustomTitle,
      subtitle: Text(l10n.agentCustomIntro),
      children: [
        switch (agents) {
          AsyncValue(value: final list?) when list.isEmpty => Padding(
            padding: const EdgeInsets.fromLTRB(32, 40, 32, 24),
            child: Column(
              children: [
                Text(
                  l10n.agentCustomEmpty,
                  textAlign: TextAlign.center,
                  style: theme.textTheme.bodyMedium?.copyWith(color: DshColors.of(context).textTertiary),
                ),
                const SizedBox(height: 16),
                OutlinedButton(
                  onPressed: _add,
                  style: OutlinedButton.styleFrom(
                    minimumSize: const Size(0, 44),
                    padding: const EdgeInsets.symmetric(horizontal: 20),
                  ),
                  child: Text(l10n.agentCustomAdd),
                ),
              ],
            ),
          ),
          AsyncValue(value: final list?) => ListPageCard(
            children: [
              for (final agent in list)
                _AgentRow(
                  agent: agent,
                  busy: _removing.contains(agent),
                  onCopy: () => _copy(agent),
                  onRemove: () {
                    if (connection != null) unawaited(_remove(host, connection, agent));
                  },
                ),
              ListPageRow(icon: AppIcons.add, title: l10n.agentCustomAdd, chevron: false, onTap: _add),
            ],
          ),
          AsyncError(:final error) => FeatureMessage.error(
            title: l10n.agentCustomLoadFailed,
            error: error,
            onRetry: () => ref.invalidate(_customAgentsProvider),
          ),
          AsyncData() => const FeatureOffline(),
          _ => const FeatureLoading(),
        },
      ],
    );
  }
}

/// Name, the command line in mono, and copy / delete behind a menu.
class _AgentRow extends StatelessWidget {
  const _AgentRow({required this.agent, required this.busy, required this.onCopy, required this.onRemove});

  final AgentCustomAgent agent;
  final bool busy;
  final VoidCallback onCopy;
  final VoidCallback onRemove;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return ConstrainedBox(
      constraints: const BoxConstraints(minHeight: 64),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(ListPageRow.horizontal, 10, 4, 10),
        child: Row(
          children: [
            AgentMark(id: agent.id, label: agent.label, size: 32),
            const SizedBox(width: ListPageRow.gap),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    agent.label,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.bodyLarge?.copyWith(fontSize: 15, height: 1.4),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    joinCommandLine([agent.command, ...agent.args]),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: AppType.monoSmall(color: scheme.onSurfaceVariant),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 4),
            SizedBox.square(
              dimension: 48,
              child: busy
                  ? const Center(
                      child: SizedBox.square(dimension: 16, child: CircularProgressIndicator(strokeWidth: 1.8)),
                    )
                  : PopupMenuButton<VoidCallback>(
                      icon: Icon(AppIcons.more, size: 18, color: DshColors.of(context).textTertiary),
                      tooltip: l10n.commonMore,
                      onSelected: (run) => run(),
                      itemBuilder: (_) => [
                        PopupMenuItem(value: onCopy, child: Text(l10n.agentCustomCopyCommand)),
                        PopupMenuItem(value: onRemove, child: Text(l10n.commonDelete)),
                      ],
                    ),
            ),
          ],
        ),
      ),
    );
  }
}

/// 「添加 Agent」: presets, a name, one command line and what it will run.
class _AddAgentSheet extends ConsumerStatefulWidget {
  const _AddAgentSheet({required this.connection, required this.list});

  final HostConnection connection;
  final List<AgentCustomAgent> list;

  @override
  ConsumerState<_AddAgentSheet> createState() => _AddAgentSheetState();
}

class _AddAgentSheetState extends ConsumerState<_AddAgentSheet> {
  final _name = TextEditingController();
  final _command = TextEditingController();
  bool _saving = false;
  String? _error;

  @override
  void dispose() {
    _name.dispose();
    _command.dispose();
    super.dispose();
  }

  void _edited() => setState(() => _error = null);

  void _fill((String, String) preset) {
    _name.text = preset.$1;
    _command.text = preset.$2;
    _edited();
  }

  bool get _current =>
      mounted &&
      identical(ref.read(_customAgentsProvider).asData?.value, widget.list) &&
      identical(ref.read(activeConnectionProvider).value, widget.connection);

  Future<void> _save(List<String> words) async {
    if (!_current || _saving) return;
    setState(() {
      _saving = true;
      _error = null;
    });
    try {
      await _withChannel(
        widget.connection,
        (channel) => channel.addCustomAgent(label: _name.text.trim(), command: words.first, args: words.sublist(1)),
      );
      if (!mounted || !_current) return;
      final route = ModalRoute.of(context);
      if (route == null || !route.isActive) return;
      Feel.finished();
      if (route.isCurrent) {
        Navigator.of(context).pop(true);
      } else {
        Navigator.of(context).removeRoute(route, true);
      }
    } catch (error) {
      if (!_current) return;
      setState(() {
        _saving = false;
        _error = _reason(error);
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final colors = DshColors.of(context);
    final words = splitCommandLine(_command.text);
    final current = identical(ref.watch(_customAgentsProvider).asData?.value, widget.list);
    final ready = current && !_saving && _name.text.trim().isNotEmpty && words.isNotEmpty;
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        top: false,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(l10n.agentCustomAdd),
            Flexible(
              child: SingleChildScrollView(
                padding: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    FormFieldBlock(
                      label: l10n.agentCustomPresets,
                      child: Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: [
                          for (final preset in _presets)
                            CapsuleChoiceChip(
                              label: preset.$1,
                              selected: _name.text == preset.$1 && _command.text == preset.$2,
                              onSelected: () {
                                if (!_saving) _fill(preset);
                              },
                            ),
                        ],
                      ),
                    ),
                    FormFieldBlock(
                      label: l10n.commonName,
                      child: TextField(
                        controller: _name,
                        enabled: !_saving,
                        textInputAction: TextInputAction.next,
                        onChanged: (_) => _edited(),
                      ),
                    ),
                    FormFieldBlock(
                      label: l10n.agentCustomCommand,
                      helper: l10n.agentCustomCommandHelper,
                      below: words.isEmpty ? null : _Preview(words),
                      child: TextField(
                        controller: _command,
                        enabled: !_saving,
                        style: AppType.mono(size: 15, color: scheme.onSurface, height: 1.4),
                        autocorrect: false,
                        // iOS would turn `--flag` into `—flag` and quotes into curly ones.
                        smartDashesType: SmartDashesType.disabled,
                        smartQuotesType: SmartQuotesType.disabled,
                        decoration: const InputDecoration(hintText: 'my-agent acp'),
                        onChanged: (_) => _edited(),
                      ),
                    ),
                    if ((current ? _error : l10n.voiceScribeHostChanged) case final error?)
                      Padding(
                        padding: const EdgeInsets.symmetric(horizontal: FormFieldLabel.indent),
                        child: Semantics(
                          liveRegion: true,
                          child: Text(error, style: theme.textTheme.bodySmall?.copyWith(color: colors.danger)),
                        ),
                      ),
                  ],
                ),
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 12, SheetTitleBar.inset, 16),
              child: FilledButton(
                onPressed: ready ? () => _save(words) : null,
                child: Text(current && _saving ? l10n.agentCustomAdding : l10n.commonAdd),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// 「将运行」 and the words the Host gets: the program first, then each
/// argument in its own pill, so a quoted one shows as one.
class _Preview extends StatelessWidget {
  const _Preview(this.words);

  final List<String> words;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: FormFieldLabel.indent),
      child: Wrap(
        spacing: 6,
        runSpacing: 6,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Text(
            context.l10n.agentCustomRuns,
            style: theme.textTheme.bodySmall?.copyWith(color: DshColors.of(context).textTertiary),
          ),
          for (final (index, word) in words.indexed)
            DecoratedBox(
              decoration: BoxDecoration(
                color: scheme.onSurface.withValues(alpha: 0.06),
                borderRadius: BorderRadius.circular(6),
              ),
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                child: Text(
                  word,
                  style: AppType.monoSmall(color: index == 0 ? scheme.onSurface : scheme.onSurfaceVariant),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
