// 「换个 Agent 接着做」: pick another agent on this Host, see what this
// session hands over, then open a fresh chat there with it in the composer.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/app_sheet.dart';
import '../../common/native_action_panel.dart';
import '../../common/sheet_title_bar.dart';
import '../../settings/settings_widgets.dart' show SettingsTile;
import 'agent_mark.dart';
import 'agent_sheet_owner.dart';

Future<void> showAgentHandoffSheet(BuildContext context) {
  final owner = ProviderScope.containerOf(context, listen: false).read(_handoffScope);
  return showAppSheet<void>(context, isScrollControlled: true, builder: (_) => _HandoffSheet(owner));
}

/// The first message for the next agent: what was asked, done, left and run.
String agentHandoffText(L10n l10n, AgentHandoff handoff, String source) {
  String clip(String text) => text.length <= 400 ? text.trim() : '${text.substring(0, 400).trim()}…';
  final lines = [l10n.agentHandoffLead(source)];
  void block(String title, Iterable<String> items) {
    if (items.isEmpty) return;
    lines
      ..add('')
      ..add(title)
      ..addAll(items.map((item) => '- $item'));
  }

  if (handoff.goal case final goal?) {
    lines
      ..add('')
      ..add('${l10n.agentHandoffGoal}${clip(goal)}');
  }
  final asked = handoff.userMessages;
  block(l10n.agentHandoffAsked, asked.skip(asked.length > 6 ? asked.length - 6 : 0).map(clip));
  block(l10n.agentHandoffDone, handoff.completed.map(clip));
  block(l10n.agentHandoffTodo, handoff.todo.map(clip));
  block(l10n.agentHandoffFiles, handoff.changedFiles.take(30));
  final checks = handoff.checks;
  block(
    l10n.agentHandoffChecks,
    checks
        .skip(checks.length > 8 ? checks.length - 8 : 0)
        .map((c) => c.exitCode == null ? clip(c.title) : '${clip(c.title)} (${l10n.agentHandoffExit(c.exitCode!)})'),
  );
  lines
    ..add('')
    ..add(l10n.agentHandoffAsk);
  return lines.join('\n');
}

typedef _HandoffScope = ({
  HostRef host,
  HostConnection? connection,
  String backend,
  int conversation,
  String? session,
  bool connected,
});

final _handoffScope = Provider.autoDispose<_HandoffScope>((ref) {
  final chat = ref.watch(agentChatProvider.select((v) => (v.backendId, v.conversation, v.session?.key, v.connected)));
  return (
    host: ref.watch(activeHostProvider),
    connection: ref.watch(activeConnectionProvider.select((v) => v.value)),
    backend: chat.$1,
    conversation: chat.$2,
    session: chat.$3,
    connected: chat.$4,
  );
});

class _HandoffSheet extends ConsumerStatefulWidget {
  const _HandoffSheet(this.owner);
  final _HandoffScope owner;

  @override
  ConsumerState<_HandoffSheet> createState() => _HandoffSheetState();
}

class _HandoffSheetState extends ConsumerState<_HandoffSheet> {
  AgentBackendInfo? _target;
  Future<String>? _text;
  String? _source;
  bool _starting = false;
  bool _reading = false;
  bool _startFailed = false;
  bool _invalid = false;
  int _selection = 0;
  _HandoffScope? _destination;
  _HandoffScope get _owner => widget.owner;
  _HandoffScope get _scope => ref.read(_handoffScope);

  @override
  void initState() {
    super.initState();
    _invalid = !_sameSource;
  }

  bool get _sameHost =>
      ref.read(activeHostProvider) == _owner.host && ref.read(activeConnectionProvider).value == _owner.connection;

  bool get _sameSource => _scope == _owner;

  bool get _active => mounted && !_invalid && _sameSource && ModalRoute.isCurrentOf(context) != false;

  void _sourceChanged() {
    if (_invalid) return;
    // The one source change caused by our own successful continuation is
    // expected. Any other change retires this sheet, including switching away
    // and back before a delayed native callback arrives.
    if (_starting &&
        _sameHost &&
        ref.read(agentBackendChoiceProvider) == _target?.id &&
        _scope.backend == _target?.id) {
      _destination ??= _scope;
      if (_scope == _destination) return;
    }
    setState(() => _invalid = true);
  }

  bool _eligible(String id) {
    final disabled = ref.read(disabledAgentBackendsProvider);
    if (disabled.isLoading || disabled.hasError || disabled.value?.contains(id) != false) return false;
    final inventory = ref.read(agentBackendsProvider);
    if (inventory.isLoading || inventory.hasError) return false;
    return inventory.value?.backends.any(
          (b) => b.id == id && b.id != _owner.backend && b.installed && !b.stale && b.installVersion == null,
        ) ==
        true;
  }

  void _back(int selection) {
    if (!_active || _starting || selection != _selection) return;
    setState(() {
      _selection++;
      _target = null;
      _source = null;
      _text = null;
      _reading = false;
      _startFailed = false;
    });
  }

  void _pick(AgentBackendInfo target, String source, int selection) {
    if (!_active || _starting || _target != null || selection != _selection || !_eligible(target.id)) return;
    Feel.tick();
    setState(() {
      _target = target;
      _source = source;
    });
    _preview(target, source, selection);
  }

  void _preview(AgentBackendInfo target, String source, int selection) {
    if (!_active || _starting || _reading || selection != _selection || _target != target) return;
    final l10n = context.l10n;
    setState(() {
      _startFailed = false;
      _reading = true;
      _text = Future.sync(() => ref.read(agentChatProvider.notifier).handoff())
          .then((h) => agentHandoffText(l10n, h, source))
          .whenComplete(() {
            if (mounted && selection == _selection && _target == target) _reading = false;
          });
      // A synchronous Host failure can arrive before FutureBuilder subscribes
      // next frame. Keep it available to the preview without an unhandled error.
      _text!.ignore();
    });
  }

  Future<void> _start(AgentBackendInfo target, String text, int selection) async {
    if (!_active || _starting || selection != _selection || _target != target) return;
    if (!_eligible(target.id)) {
      setState(() => _startFailed = true);
      return;
    }
    Feel.tick();
    final route = ModalRoute.of(context);
    final navigator = Navigator.of(context);
    setState(() {
      _starting = true;
      _startFailed = false;
    });
    try {
      await continueInAgent(ref, target.id, text, stillCurrent: () => _active && _eligible(target.id));
      // Selecting a backend replaces the source chat. Close only this sheet,
      // and only if continuation actually selected the requested destination.
      if (mounted &&
          !_invalid &&
          _sameHost &&
          ref.read(agentBackendChoiceProvider) == target.id &&
          route?.isCurrent == true) {
        navigator.pop();
      } else if (mounted) {
        setState(() => _startFailed = true);
      }
    } catch (_) {
      if (mounted) setState(() => _startFailed = true);
    } finally {
      if (mounted) setState(() => _starting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    listenForAgentSheetChanges(ref, _sourceChanged);
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final current = ref.watch(agentChatProvider.select((v) => v.backendId));
    final inventory = ref.watch(agentBackendsProvider);
    final available = ref.watch(disabledAgentBackendsProvider);
    final backends = inventory.value?.backends ?? const <AgentBackendInfo>[];
    final disabled = available.value ?? const <String>{};
    final source = backends.where((b) => b.id == current).firstOrNull?.label ?? current;
    final targets = [
      for (final b in backends)
        if (!disabled.contains(b.id) && b.id != current && b.installed && !b.stale && b.installVersion == null) b,
    ];
    final hint = theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant);
    final target = _target;
    final selection = _selection;
    final native = ref.watch(nativeActionsProvider);
    final loading = available.isLoading || inventory.isLoading;
    final failed = available.hasError || inventory.hasError;

    if (_invalid) {
      return SafeArea(
        top: false,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            SheetTitleBar(l10n.agentHandoffTitle),
            Text(l10n.agentHandoffFailed, style: hint),
            TextButton(onPressed: () => Navigator.of(context).maybePop(), child: Text(l10n.commonCancel)),
          ],
        ),
      );
    }

    return SafeArea(
      top: false,
      child: Padding(
        padding: const EdgeInsets.only(bottom: 12),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(target == null ? l10n.agentHandoffTitle : l10n.agentHandoffTo(target.label)),
            if (target == null) ...[
              if (native && !failed)
                Flexible(
                  child: NativeActionPanel(
                    key: ValueKey((
                      selection,
                      loading,
                      Object.hashAll(targets.map((b) => (b.id, b.label, b.version, b.signInMissing))),
                    )),
                    detail: loading
                        ? null
                        : targets.isEmpty
                        ? l10n.agentHandoffNone
                        : l10n.agentHandoffIntro,
                    busy: loading,
                    groups: [
                      PanelActionGroup([
                        for (final b in targets)
                          PanelAction(
                            b.label,
                            () => _pick(b, source, selection),
                            hint: b.signInMissing ? l10n.agentBackendNeedsLogin : b.version,
                          ),
                      ]),
                    ],
                  ),
                )
              else ...[
                Padding(
                  padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 4, 0, SheetTitleBar.inset + 4, 12),
                  child: Text(
                    failed
                        ? l10n.agentHandoffFailed
                        : targets.isEmpty
                        ? l10n.agentHandoffNone
                        : l10n.agentHandoffIntro,
                    style: hint,
                  ),
                ),
                if (failed)
                  TextButton(
                    onPressed: () {
                      ref.invalidate(agentBackendsProvider);
                      ref.invalidate(disabledAgentBackendsProvider);
                    },
                    child: Text(l10n.commonRetry),
                  )
                else if (!native && targets.isNotEmpty)
                  SheetGroup(
                    margin: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                    children: [
                      for (final b in targets)
                        SettingsTile(
                          leading: AgentMark(id: b.id, label: b.label),
                          title: b.label,
                          subtitle: b.signInMissing ? l10n.agentBackendNeedsLogin : b.version,
                          onTap: () => _pick(b, source, selection),
                        ),
                    ],
                  ),
              ],
            ] else
              FutureBuilder<String>(
                key: ObjectKey(_text),
                future: _text,
                builder: (context, snapshot) {
                  final text = snapshot.hasError ? null : snapshot.data;
                  return Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Padding(
                        padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 4, 0, SheetTitleBar.inset + 4, 10),
                        child: Text(
                          snapshot.hasError || _startFailed ? l10n.agentHandoffFailed : l10n.agentHandoffPreview,
                          style: hint,
                        ),
                      ),
                      Container(
                        margin: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                        constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.42),
                        decoration: BoxDecoration(
                          color: theme.colorScheme.surfaceContainerHighest.withValues(alpha: 0.6),
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: snapshot.hasError
                            ? TextButton(
                                onPressed: () => _preview(target, _source!, selection),
                                child: Text(l10n.commonRetry),
                              )
                            : text == null
                            ? const SizedBox(
                                height: 96,
                                child: Center(child: CircularProgressIndicator.adaptive(strokeWidth: 2)),
                              )
                            : SingleChildScrollView(
                                padding: const EdgeInsets.fromLTRB(14, 12, 14, 12),
                                child: SelectableText(text, style: theme.textTheme.bodySmall?.copyWith(height: 1.5)),
                              ),
                      ),
                      Padding(
                        padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 14, SheetTitleBar.inset, 0),
                        child: Row(
                          mainAxisAlignment: MainAxisAlignment.end,
                          children: [
                            TextButton(
                              onPressed: _starting ? null : () => _back(selection),
                              child: Text(l10n.agentHandoffBack),
                            ),
                            const SizedBox(width: 8),
                            FilledButton(
                              onPressed: text == null || _starting
                                  ? null
                                  : () => unawaited(_start(target, text, selection)),
                              child: Text(l10n.agentHandoffStart(target.label)),
                            ),
                          ],
                        ),
                      ),
                    ],
                  );
                },
              ),
          ],
        ),
      ),
    );
  }
}
