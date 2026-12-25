import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_install_state.dart';
import '../../state/agent_known_state.dart';
import '../../state/connection_state.dart';
import '../chat/agent/agent_mark.dart';
import '../common/app_sheet.dart';
import '../common/sheet_title_bar.dart';
import '../common/status_chip.dart';
import '../settings/settings_widgets.dart';
import '../theme/app_icons.dart';
import 'agent_settings_page.dart';
import 'agent_setup.dart';
import 'agent_sign_in_page.dart';
import 'agents_page.dart';

/// Keep host actions stationary while a slow detection replaces its spinner.
/// Closing the host sheet (or switching hosts) drops the expanded state.
class HostAgentDisclosure extends ConsumerStatefulWidget {
  const HostAgentDisclosure({super.key});

  @override
  ConsumerState<HostAgentDisclosure> createState() => _HostAgentDisclosureState();
}

class _HostAgentDisclosureState extends ConsumerState<HostAgentDisclosure> {
  bool _expanded = false;

  @override
  Widget build(BuildContext context) {
    final reachable = ref.watch(activeConnectionProvider.select((c) => c.value?.client.canReachAgentBackends));
    if (reachable != true) return const SizedBox.shrink();
    final choice = ref.watch(agentBackendChoiceProvider);
    final label = choice == null
        ? context.l10n.agentBackendDsh
        : ref.watch(knownAgentsProvider).where((a) => a.id == choice).firstOrNull?.label ?? choice;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SheetGroup(
          margin: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 0, SheetTitleBar.inset, 12),
          children: [
            Semantics(
              expanded: _expanded,
              child: SettingsTile(
                leading: choice == null ? const AgentMark.dsh() : AgentMark(id: choice, label: label),
                title: context.l10n.agentBackendGroup,
                value: ConstrainedBox(
                  constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * .32),
                  child: Text(label, maxLines: 1, overflow: TextOverflow.ellipsis),
                ),
                trailing: Icon(_expanded ? AppIcons.collapse : AppIcons.expand, size: 18),
                onTap: () => setState(() => _expanded = !_expanded),
              ),
            ),
          ],
        ),
        if (_expanded)
          SizedBox(
            height: (MediaQuery.sizeOf(context).height * .36).clamp(144.0, 336.0),
            child: SingleChildScrollView(
              primary: false,
              child: switch (ref.watch(agentBackendsProvider)) {
                AsyncData(value: null) => Center(child: Text(context.l10n.agentSettingsUnavailable)),
                _ => const AgentBackendSection(title: false),
              },
            ),
          ),
      ],
    );
  }
}

/// 「Agent 引擎」 in the host sheet: which agent chats run on, DSH or one the
/// Host has, each with what detection found. Everything else about them
/// (other agents, sign-in, keys, defaults) is one row away, on [AgentsPage].
/// Absent when the Host cannot run external agents.
class AgentBackendSection extends ConsumerWidget {
  const AgentBackendSection({super.key, this.title = true});

  /// The group's own heading; off where the sheet around it already says it.
  final bool title;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final snapshot = ref.watch(agentBackendsProvider);
    if (snapshot case AsyncData(value: null)) return const SizedBox.shrink();
    final choice = ref.watch(agentBackendChoiceProvider);
    final backends = snapshot.value?.backends ?? const <AgentBackendInfo>[];
    final disabled = ref.watch(disabledAgentBackendsProvider).value ?? const <String>{};
    final hasNativeDsh = hostHasNativeDsh(
      connectionHasDsh: ref.watch(activeConnectionProvider.select((c) => c.value?.hasDsh)),
    );
    final acpDshInstalled = backends.any((b) => b.id == acpDshBackendId && b.installed);
    final showNativeDsh = hasNativeDsh || !acpDshInstalled;
    // Featured engines always show (they explain how to get them);
    // other ACP agents only once installed, the rest fold under 「更多」.
    final shown = [
      for (final b in backends)
        if (!disabled.contains(b.id) &&
            (!showNativeDsh || b.id != acpDshBackendId) &&
            (!b.acp ||
                agentAlwaysListed(b.id, installVersion: b.installVersion) ||
                b.installed ||
                b.id == choice ||
                (agentDetectionTimedOut(b) && terminalAgentSetup.containsKey(b.id))))
          b,
    ];
    final installs = ref.watch(agentInstallsProvider);

    return SheetGroup(
      title: title ? l10n.agentBackendGroup : null,
      margin: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 0, SheetTitleBar.inset, 12),
      children: [
        if (showNativeDsh)
          _row(
            context,
            leading: const AgentMark.dsh(),
            title: l10n.agentBackendDsh,
            subtitle: l10n.agentBackendDshSubtitle,
            selected: choice == null,
            onTap: () => _choose(context, ref, null),
          ),
        if (snapshot.isLoading && backends.isEmpty)
          SettingsTile(
            leading: const SizedBox.square(dimension: 16, child: CircularProgressIndicator.adaptive(strokeWidth: 2)),
            title: l10n.agentBackendDetecting,
          )
        else if (snapshot.hasError && backends.isEmpty)
          SettingsTile(
            icon: AppIcons.refresh,
            tinted: false,
            title: l10n.agentBackendDetectFailed,
            onTap: () => ref.read(agentBackendsRefreshProvider.notifier).refresh(),
          ),
        for (final backend in shown) _backendRow(context, ref, backend, choice, installs[backend.id]),
        if (backends.isNotEmpty)
          SettingsTile(
            leading: const AgentMark.icon(AppIcons.configure),
            title: l10n.agentsManage,
            subtitle: l10n.agentsManageHint,
            onTap: () => _open(context, AgentsPage.route()),
          ),
      ],
    );
  }

  Widget _backendRow(BuildContext context, WidgetRef ref, AgentBackendInfo backend, String? choice, String? progress) {
    final l10n = context.l10n;
    final installing = progress != null;
    final (tone, state) = agentBackendStatus(l10n, backend, installing: installing);
    final subtitle = installing && progress.isNotEmpty
        ? progress
        : [
            if (backend.version != null) backend.version!,
            if (backend.acp) l10n.agentBackendAcp,
            if (backend.apiKey case final key?) 'API Key · ${key.name}',
          ].join(' · ');
    return _row(
      context,
      leading: AgentMark(id: backend.id, label: backend.label),
      title: backend.label,
      subtitle: subtitle.isEmpty ? null : subtitle,
      status: (tone, state),
      selected: choice == backend.id,
      onTap: installing ? null : () => _tap(context, ref, backend),
      // Its own page without choosing it.
      onSettings: installing ? null : () => _open(context, AgentSettingsPage.route(backend.id)),
    );
  }

  Widget _row(
    BuildContext context, {
    required Widget leading,
    required String title,
    String? subtitle,
    (StatusTone, String)? status,
    required bool selected,
    VoidCallback? onTap,
    VoidCallback? onSettings,
  }) {
    final scheme = Theme.of(context).colorScheme;
    final check = selected ? Icon(AppIcons.selected, size: 20, color: scheme.primary) : const SizedBox(width: 20);
    return Semantics(
      selected: selected,
      inMutuallyExclusiveGroup: true,
      onLongPressHint: onSettings == null ? null : context.l10n.agentSettingsTitle,
      child: SettingsTile(
        leading: leading,
        title: title,
        subtitle: subtitle,
        onTap: onTap,
        onLongPress: onSettings,
        value: status == null
            ? null
            : Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  AnimatedStatusDot(tone: status.$1, size: 7),
                  const SizedBox(width: 6),
                  Text(status.$2),
                ],
              ),
        trailing: check,
      ),
    );
  }

  /// Leaves the sheet for a page.
  void _open(BuildContext context, Route<void> route) {
    final navigator = Navigator.of(context);
    navigator.pop();
    unawaited(navigator.push(route));
  }

  Future<void> _choose(BuildContext context, WidgetRef ref, String? backend) async {
    final navigator = Navigator.of(context);
    await ref.read(agentBackendChoiceProvider.notifier).select(backend);
    if (navigator.mounted) navigator.pop();
  }

  Future<void> _tap(BuildContext context, WidgetRef ref, AgentBackendInfo backend) async {
    // A timed-out probe decides nothing: its page offers 重新检测 and, for the
    // bundled presets, the manual install instructions.
    if (backend.unchecked || agentDetectionTimedOut(backend))
      return _open(context, AgentSettingsPage.route(backend.id));
    if (!backend.installed && backend.installVersion != null) return installAgentWithNotice(context, ref, backend);
    // How to get it, on its own page.
    if (!backend.installed) return _open(context, AgentSettingsPage.route(backend.id));
    // Signing in first; the page chooses it once it can run, or on 「仍然使用」.
    if (backend.signInMissing) return _open(context, AgentSignInPage.route(backend.id, choose: true));
    await _choose(context, ref, backend.id);
  }
}
