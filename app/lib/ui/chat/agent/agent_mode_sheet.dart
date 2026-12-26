// An external agent's permission mode: the capsule above the composer (beside
// the run strip while a turn runs) and the sheet it opens, DSH's 「本对话的权限」.
//
// ```
//                    ───
//   权限模式                               (×)
//   ╭──────────────────────────────────╮
//   │ 默认                           ✓ │
//   │ 改文件、跑命令前都先问你            │
//   │ 计划模式                          │
//   │ 只读，先拿出方案，你同意后再动手      │
//   │ 跳过权限确认                     ⚠ │
//   ╰──────────────────────────────────╯
//          新对话默认：默认
//          设为新对话默认 ›
// ```

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show AgentOption;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../desktop/platform.dart';
import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/agent_settings_state.dart';
import '../../../state/hosts_state.dart';
import '../../common/app_sheet.dart';
import '../../common/fluid_bits.dart';
import '../../common/list_page_row.dart';
import '../../common/native_action_panel.dart';
import '../../common/risk_notice.dart';
import '../../common/sheet_title_bar.dart';
import '../../common/smooth_size.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../widgets/permission_pill.dart' show StripRiskChip;
import 'agent_sheet_owner.dart';

/// The modes that skip approvals: DSH's 「完全权限」 tone, asked before.
bool agentModeRisky(String mode) => agentModeIsBypass(mode);

/// The safe default mode for [backendId] among [modes], used as fallback display
/// and when tapping quick-reset on a bypass capsule.
String agentSafeDefaultMode(String backendId, [List<AgentOption> modes = const []]) {
  final preferred = backendId == 'codex' ? 'auto' : 'default';
  if (modes.any((o) => o.id == preferred)) return preferred;
  final nonBypass = modes.where((o) => !agentModeIsBypass(o.id)).firstOrNull;
  return nonBypass?.id ?? preferred;
}

/// Resolves the currently displayed mode option for [view], falling back to the
/// backend's default option so the permission entry stays visible on new chats.
AgentOption? agentActiveModeOption(AgentChatView view) {
  final modes = view.capabilities.modes;
  if (modes.isEmpty && view.mode == null) return null;
  final target = view.mode ?? agentSafeDefaultMode(view.backendId, modes);
  return modes.where((o) => o.id == target).firstOrNull ?? AgentOption(id: target, label: target);
}

/// What a mode does, for DSH, Claude, Codex, agy and generic ACP backends when
/// the backend sent no description (or when phone has no sandbox for Codex).
String? agentModeHint(L10n l10n, String backend, String mode) => switch ((backend, mode)) {
  ('claude', 'default') => l10n.agentControlModeDefault,
  ('claude', 'acceptEdits') => l10n.agentControlModeAcceptEdits,
  ('claude', 'plan') => l10n.agentControlModePlan,
  ('claude', 'auto') => l10n.agentControlModeAuto,
  ('claude', 'dontAsk') => l10n.agentControlModeDontAsk,
  ('claude', 'bypassPermissions') => l10n.agentControlModeBypass,
  ('codex', 'read-only') => l10n.agentControlModeReadOnly,
  ('codex', 'auto') => !isDesktop ? l10n.agentControlModeCodexPhone : l10n.agentControlModeWorkspace,
  ('dsh', 'danger-full-access') => l10n.agentControlModeFullAccess,
  ('codex', 'full-access' || 'danger-full-access') => l10n.agentControlModeFullAccess,
  ('codex', 'plan') => l10n.agentControlModeCodexPlan,
  ('codex', 'custom') => l10n.agentControlModeCustom,
  ('acp:agy', 'default') => l10n.agentControlModeAgyDefault,
  ('acp:agy', 'accept-edits') => l10n.agentControlModeAcceptEdits,
  ('acp:agy', 'auto') => l10n.agentControlModeAgyAuto,
  ('acp:agy', 'plan') => l10n.agentControlModePlan,
  ('acp:agy', 'bypassPermissions') => l10n.agentControlModeBypass,
  (_, 'default') => l10n.agentControlModeDefault,
  (_, 'bypassPermissions') => l10n.agentControlModeBypass,
  _ => null,
};

/// Subtitle for [option] on [backend]: prefers the phone-specific Codex warning
/// on `auto`, else any backend description, else [agentModeHint].
String? agentModeSubtitle(L10n l10n, String backend, AgentOption option) {
  if (!isDesktop && backend == 'codex' && option.id == 'auto') return l10n.agentControlModeCodexPhone;
  final desc = option.description?.trim();
  if (desc != null && desc.isNotEmpty) return desc;
  return agentModeHint(l10n, backend, option.id);
}

/// Whether the permission mode entry should appear for [view]: always visible
/// whenever the backend exposes modes (including default / auto).
bool agentShowsMode(AgentChatView view) => view.capabilities.modes.isNotEmpty || view.mode != null;

/// The permission mode above the composer: calm and subtle on default, accent
/// on plan, and warning-tinted with a one-tap reset key on bypass/full-access.
class AgentModeCapsule extends ConsumerStatefulWidget {
  const AgentModeCapsule({super.key, required this.view});

  final AgentChatView view;

  static const height = 34.0;

  @override
  ConsumerState<AgentModeCapsule> createState() => _AgentModeCapsuleState();
}

class _AgentModeCapsuleState extends ConsumerState<AgentModeCapsule> {
  bool _resetting = false;

  Future<void> _resetBypass() async {
    if (_resetting) return;
    Feel.tick();
    final safe = agentSafeDefaultMode(widget.view.backendId, widget.view.capabilities.modes);
    setState(() => _resetting = true);
    final error = await pickAgentMode(ref, safe);
    if (!mounted) return;
    setState(() => _resetting = false);
    if (error != null && error.trim().isNotEmpty) {
      ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(error.trim())));
    }
  }

  @override
  Widget build(BuildContext context) {
    final view = widget.view;
    final option = agentActiveModeOption(view);
    if (option == null) return const SizedBox.shrink();
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final dsh = DshColors.of(context);
    final risky = agentModeIsBypass(option.id);
    final calm = option.id == 'default' || (view.backendId == 'codex' && option.id == 'auto');
    final (icon, glyph, text, chevron) = risky
        ? (AppIcons.permissionRisky, dsh.onWarningContainer, dsh.onWarningContainer, dsh.onWarningContainer)
        : option.id == 'plan'
        ? (AppIcons.planMode, scheme.primary, scheme.primary, dsh.textTertiary)
        : calm
        ? (AppIcons.permissions, dsh.textTertiary, scheme.onSurfaceVariant, dsh.textTertiary)
        : (AppIcons.permissions, scheme.onSurfaceVariant, scheme.onSurface, dsh.textTertiary);
    void open() => unawaited(showAgentModeSheet(context));

    final Widget capsule;
    if (risky) {
      final fg = dsh.onWarningContainer;
      capsule = Material(
        color: Color.alphaBlend(dsh.warningContainer.withValues(alpha: 0.94), scheme.surface),
        shape: StadiumBorder(side: BorderSide(color: dsh.warning.withValues(alpha: 0.35), width: 0.5)),
        clipBehavior: Clip.antiAlias,
        child: SizedBox(
          height: AgentModeCapsule.height,
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Flexible(
                child: Semantics(
                  button: true,
                  label: l10n.agentControlModeSemantics(option.label),
                  onTap: open,
                  excludeSemantics: true,
                  child: InkWell(
                    onTap: open,
                    child: Padding(
                      padding: const EdgeInsetsDirectional.fromSTEB(10, 0, 6, 0),
                      child: SizedBox(
                        height: AgentModeCapsule.height,
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(icon, size: 16, color: glyph),
                            const SizedBox(width: 6),
                            Flexible(
                              child: Text(
                                option.label,
                                maxLines: 1,
                                softWrap: false,
                                overflow: TextOverflow.ellipsis,
                                style: theme.textTheme.labelMedium?.copyWith(color: text, fontWeight: FontWeight.w600),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
              ),
              Tooltip(
                message: l10n.agentControlModeResetBypass,
                child: Semantics(
                  button: true,
                  label: l10n.agentControlModeResetBypass,
                  onTap: _resetting ? null : () => unawaited(_resetBypass()),
                  excludeSemantics: true,
                  child: InkWell(
                    key: const ValueKey('agent-mode-quick-reset'),
                    onTap: _resetting ? null : () => unawaited(_resetBypass()),
                    child: Padding(
                      padding: const EdgeInsetsDirectional.fromSTEB(2, 0, 8, 0),
                      child: SizedBox(
                        height: AgentModeCapsule.height,
                        child: Center(
                          child: Container(
                            width: 18,
                            height: 18,
                            decoration: BoxDecoration(color: fg.withValues(alpha: 0.14), shape: BoxShape.circle),
                            child: Center(
                              child: _resetting
                                  ? SizedBox.square(
                                      dimension: 10,
                                      child: CircularProgressIndicator(strokeWidth: 1.6, color: fg),
                                    )
                                  : Icon(AppIcons.close, size: 11, color: fg),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
      );
    } else {
      final content = SizedBox(
        height: AgentModeCapsule.height,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 10),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icon, size: calm ? 15 : 16, color: glyph),
              const SizedBox(width: 6),
              Flexible(
                child: Text(
                  option.label,
                  maxLines: 1,
                  softWrap: false,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.labelMedium?.copyWith(color: text),
                ),
              ),
              const SizedBox(width: 4),
              SizedBox.square(dimension: 16, child: Icon(AppIcons.disclosure, size: 13, color: chevron)),
            ],
          ),
        ),
      );
      capsule = Semantics(
        button: true,
        label: l10n.agentControlModeSemantics(option.label),
        onTap: open,
        excludeSemantics: true,
        child: GlassSurface(tier: GlassTier.chrome, stadium: true, onTap: open, child: content),
      );
    }

    return SmoothSize(
      duration: AppMotion.of(context, AppMotion.standard),
      curve: AppMotion.std,
      alignment: Alignment.centerLeft,
      child: AnimatedSwitcher(
        duration: AppMotion.of(context, AppMotion.quick),
        layoutBuilder: (current, previous) => Stack(alignment: Alignment.centerLeft, children: [...previous, ?current]),
        child: KeyedSubtree(key: ValueKey('${option.id}-$risky'), child: capsule),
      ),
    );
  }
}

/// The mode right of the run strip while a turn runs, as high as it: DSH's
/// 「⚠ 完全权限」 chip for the modes that skip approvals, else the mode's glyph
/// on the strip's glass. Either opens the sheet.
class AgentModeStripChip extends StatelessWidget {
  const AgentModeStripChip({super.key, required this.view});

  final AgentChatView view;

  @override
  Widget build(BuildContext context) {
    final option = agentActiveModeOption(view);
    if (option == null) return const SizedBox.shrink();
    final l10n = context.l10n;
    void open() => unawaited(showAgentModeSheet(context));
    if (agentModeIsBypass(option.id)) {
      return StripRiskChip(
        icon: AppIcons.permissionRisky,
        label: option.label,
        semanticsLabel: l10n.agentControlModeSemantics(option.label),
        onTap: open,
      );
    }
    final scheme = Theme.of(context).colorScheme;
    final plan = option.id == 'plan';
    return Semantics(
      button: true,
      label: l10n.agentControlModeSemantics(option.label),
      onTap: open,
      excludeSemantics: true,
      child: GlassSurface(
        tier: GlassTier.chrome,
        stadium: true,
        onTap: open,
        child: SizedBox.square(
          dimension: StripRiskChip.height,
          child: Icon(
            plan ? AppIcons.planMode : AppIcons.permissions,
            size: StripRiskChip.glyph,
            color: plan ? scheme.primary : scheme.onSurfaceVariant,
          ),
        ),
      ),
    );
  }
}

// A mode pick writes to a different destination on a fresh, asleep or live chat.
// Pin that destination before the first frame, including the conversation visit.
final _modeTarget = Provider.autoDispose((ref) {
  final host = ref.watch(activeHostProvider);
  final chat = ref.watch(
    agentChatProvider.select((v) => (v.backendId, v.conversation, v.conversationKey, v.started, v.connected)),
  );
  return (host, chat);
});

Future<void> showAgentModeSheet(BuildContext context) {
  final target = ProviderScope.containerOf(context, listen: false).read(_modeTarget);
  return showAppSheet<void>(context, isScrollControlled: true, builder: (_) => _ModeSheet(target));
}

class _ModeSheet extends ConsumerStatefulWidget {
  const _ModeSheet(this.target);
  final (HostRef, (String, int, String?, bool, bool)) target;

  @override
  ConsumerState<_ModeSheet> createState() => _ModeSheetState();
}

class _ModeSheetState extends ConsumerState<_ModeSheet> {
  /// Picked here and not yet switched.
  String? _picked;

  /// Inline error from the last live `setMode` attempt.
  String? _error;

  bool _busy = false;
  bool _retired = false;
  int _attempt = 0;

  bool get _ownsSheet =>
      mounted && !_retired && ModalRoute.isCurrentOf(context) != false && ref.read(_modeTarget) == widget.target;

  String? _current(AgentChatView view) =>
      view.mode ??
      (!view.started && view.saved != null ? null : agentSafeDefaultMode(view.backendId, view.capabilities.modes));

  Future<void> _pick(String mode, String? current, {bool asDefault = false}) async {
    if (_busy || !_ownsSheet) return;
    if (!asDefault && mode == current) {
      Navigator.of(context).pop();
      return;
    }
    _busy = true;
    try {
      if (agentModeIsBypass(mode) && !await confirmRisk(context, RiskNotices.fullAccess)) return;
      if (!_ownsSheet) return;
      final view = ref.read(agentChatControlsProvider).view;
      if (_current(view) != current || (!asDefault && !view.capabilities.modes.any((o) => o.id == mode))) return;
      Feel.tick();
      setState(() {
        if (!asDefault) _picked = mode;
        _error = null;
      });
      if (asDefault) {
        await ref.read(agentChatDefaultsProvider(view.backendId).notifier).pick(mode: mode);
        return;
      }
      final error = (await pickAgentMode(ref, mode))?.trim();
      if (!mounted || !_ownsSheet) return;
      if (error == null || error.isEmpty) {
        Navigator.of(context).pop();
      } else {
        _error = error;
      }
    } catch (_) {
      if (mounted && _ownsSheet) _error = context.l10n.commonSaveFailed;
    } finally {
      // NativeActionPanel accepts one pick. Re-arm it on cancel, failure or
      // saving a default, but never replay a late pick from the previous view.
      if (mounted && ModalRoute.isActiveOf(context) != false) {
        setState(() {
          _busy = false;
          _picked = null;
          _attempt++;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final dsh = DshColors.of(context);
    final native = ref.watch(nativeActionsProvider);
    listenForAgentSheetChanges(ref, () {
      if (!_retired) setState(() => _retired = true);
    });
    if (_retired || ref.watch(_modeTarget) != widget.target) {
      return SafeArea(
        top: false,
        child: native
            ? NativeActionPanel(title: l10n.agentControlMode, detail: l10n.engineSecretTargetChanged)
            : SheetTitleBar(l10n.engineSecretTargetChanged),
      );
    }
    // Before a session: what new chats start on (or an asleep chat's own mode).
    final view = ref.watch(agentChatControlsProvider).view;
    final modes = view.capabilities.modes;
    final asleep = !view.started && view.saved != null;
    final current = _picked ?? _current(view);
    final agent =
        ref.watch(
          agentBackendsProvider.select(
            (s) => s.value?.backends.where((b) => b.id == view.backendId).firstOrNull?.label,
          ),
        ) ??
        view.backendId;
    // What new chats start on (agent_settings_page's 新对话默认值).
    final defaults = ref.watch(agentChatDefaultsProvider(view.backendId));
    final startsOn = switch (defaults.mode) {
      final id? => modes.where((o) => o.id == id).firstOrNull?.label ?? id,
      null => l10n.agentSettingsDefaultChoice(agent),
    };
    final canDefault = (view.started || asleep) && current != null && current != defaults.mode && !_busy;

    if (native) {
      return SafeArea(
        top: false,
        child: NativeActionPanel(
          key: ValueKey(_attempt),
          title: l10n.agentControlMode,
          busy: _busy,
          detail: [
            ?_error,
            if (asleep) l10n.agentControlModeAsleepHint,
            if (view.syntheticBypass) l10n.agentControlModeSyntheticNote,
            l10n.nearbyNewChatDefault(startsOn),
          ].join('\n'),
          groups: [
            PanelActionGroup([
              for (final option in modes)
                PanelAction(
                  option.label,
                  () => unawaited(_pick(option.id, current)),
                  hint: agentModeSubtitle(l10n, view.backendId, option),
                  selected: option.id == current,
                  danger: agentModeIsBypass(option.id),
                  icon: option.id == current
                      ? AppIcons.selected
                      : agentModeIsBypass(option.id)
                      ? AppIcons.permissionRisky
                      : null,
                ),
            ]),
            if (canDefault)
              PanelActionGroup([
                PanelAction(
                  l10n.nearbySetAsDefault,
                  () => unawaited(_pick(current, current, asDefault: true)),
                  danger: agentModeIsBypass(current),
                ),
              ]),
          ],
        ),
      );
    }

    Widget busyGlyph() => AppMotion.fluid(context)
        ? QuietArc(size: 18, color: theme.colorScheme.primary)
        : SizedBox.square(
            dimension: 18,
            child: CircularProgressIndicator(strokeWidth: 2, color: theme.colorScheme.primary),
          );

    return SafeArea(
      top: false,
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(l10n.agentControlMode),
            if (asleep)
              Padding(
                padding: const EdgeInsets.fromLTRB(kSheetGutter, 0, kSheetGutter, 10),
                child: Text(
                  l10n.agentControlModeAsleepHint,
                  key: const ValueKey('agent-mode-asleep-hint'),
                  style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                ),
              ),
            if (_error case final error?)
              Padding(
                padding: const EdgeInsets.fromLTRB(kSheetGutter, 0, kSheetGutter, 10),
                child: DecoratedBox(
                  key: const ValueKey('agent-mode-error'),
                  decoration: BoxDecoration(color: dsh.danger.withValues(alpha: 0.10), borderRadius: AppShape.radiusSm),
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(12, 8, 12, 8),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      spacing: 8,
                      children: [
                        Padding(
                          padding: const EdgeInsets.only(top: 1),
                          child: Icon(AppIcons.error, size: 15, color: dsh.danger),
                        ),
                        Expanded(
                          child: Text(
                            error,
                            style: theme.textTheme.bodySmall?.copyWith(color: dsh.danger, height: 1.35),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            SheetGroup(
              children: [
                for (final option in modes)
                  Semantics(
                    selected: option.id == current,
                    inMutuallyExclusiveGroup: true,
                    child: ListPageRow(
                      title: option.label,
                      subtitle: agentModeSubtitle(l10n, view.backendId, option),
                      subtitleMaxLines: 2,
                      onTap: !_busy ? () => unawaited(_pick(option.id, current)) : null,
                      trailing: _picked == option.id
                          ? busyGlyph()
                          : option.id == current
                          ? Icon(AppIcons.selected, size: 22, color: theme.colorScheme.primary)
                          : agentModeIsBypass(option.id)
                          ? Icon(AppIcons.permissionRisky, size: 18, color: dsh.warning)
                          : const SizedBox.square(dimension: 22),
                    ),
                  ),
              ],
            ),
            if (view.syntheticBypass)
              Padding(
                padding: const EdgeInsets.fromLTRB(kSheetGutter, 10, kSheetGutter, 0),
                child: Text(
                  l10n.agentControlModeSyntheticNote,
                  key: const ValueKey('agent-mode-synthetic-note'),
                  textAlign: TextAlign.center,
                  style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
                ),
              ),
            const SizedBox(height: 8),
            Text(
              l10n.nearbyNewChatDefault(startsOn),
              textAlign: TextAlign.center,
              style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
            ),
            if (canDefault)
              Center(
                child: TextButton(
                  key: const ValueKey('agent-mode-set-default'),
                  onPressed: () => unawaited(_pick(current, current, asDefault: true)),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(l10n.nearbySetAsDefault),
                      const SizedBox(width: 2),
                      const Icon(AppIcons.disclosure, size: 14),
                    ],
                  ),
                ),
              ),
            const SizedBox(height: 16),
          ],
        ),
      ),
    );
  }
}
