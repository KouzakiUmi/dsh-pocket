// Agent 设置: one external agent on the active Host, laid out as a 模型渠道
// detail page. How it signs in and the API keys it can run on, what new chats
// with it start with, what its open conversation has loaded, and its version.
//
// ```
//   [✳]  Claude Agent                              [用它聊天]
//        ● 可用 · 2.0.30
//     账号与登录
//   ╭ ◯ 登录            API Key …wxyz · DeepSeek ● › ╮
//   ╰ ⚿ API 配置                     已保存 2 个 Key › ╯
//     新对话默认值
//   ╭ ▣ 模型                                   默认 › ╮
//   │ ◌ 思考深度                                 高 › │
//   ╰ ⛨ 权限模式                             计划模式 › ╯
//     扩展与指令                    (agent_inventory_pages.dart)
//   ╭ ⧉ MCP 服务器                             3 个 › ╮
//   │ ✦ 技能与子代理                             5 个 › │
//   ╰ ▤ 指令文件                                1 个 › ╯
//   ╭ ⓘ 版本                                 2.0.30 ╮
//   ╰ ↻ 检查更新                                      ╯
// ```

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_install_state.dart';
import '../../state/agent_known_state.dart' show acpDshBackendId;
import '../../state/agent_live_state.dart';
import '../../state/agent_settings_state.dart';
import '../../state/hosts_state.dart';
import '../../state/model_channels_state.dart';
import '../../state/pi_channel_models.dart';
import '../../state/models_state.dart' show modelSelectionScopeProvider;
import '../../state/connection_state.dart';
import '../bots/bots_page.dart' show BotTag;
import '../chat/agent/agent_mark.dart';
import '../chat/agent/agent_mode_sheet.dart' show agentModeSubtitle;
import '../chat/agent/agent_model_sheet.dart' show agentShortModel;
import '../chat/model_sheet.dart' show effortLabel;
import '../chat/native_model_list.dart' show usesAndroidModelPicker;
import '../chat/session_model_picker.dart';
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/list_page_row.dart';
import '../common/page_hero.dart';
import '../common/risk_notice.dart';
import '../common/sheet_title_bar.dart';
import '../common/status_chip.dart';
import '../common/think_glyph.dart';
import '../features/feature_widgets.dart';
import '../features/schedule_editor/schedule_pickers.dart';
import '../providers/provider_widgets.dart' show ProviderDot;
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_api_keys_page.dart';
import 'agent_custom_page.dart';
import 'agent_inventory_pages.dart';
import 'agent_providers_page.dart' show agentSignsInPerService;
import 'agent_setup.dart';
import 'agent_sign_in_page.dart';
import 'channels/channel_bits.dart' show agentRouteLabel, ChannelModelSummary;
import 'channels/channel_ops.dart' show openChannelForm;
import 'model_channels_page.dart';
import 'native_agent_settings_page.dart';

/// The host sheet's dot and word for [backend].
(StatusTone, String) agentBackendStatus(L10n l10n, AgentBackendInfo backend, {bool installing = false}) => installing
    ? (StatusTone.busy, l10n.agentBackendInstalling)
    : backend.unchecked
    ? (StatusTone.idle, l10n.agentNotChecked)
    : agentDetectionTimedOut(backend)
    ? (StatusTone.warn, l10n.agentDetectionTimeout)
    : !backend.installed
    ? (StatusTone.idle, l10n.agentBackendNotInstalled)
    : backend.installVersion != null
    ? (StatusTone.warn, l10n.agentBackendInstallComponent)
    : backend.stale
    ? (StatusTone.warn, l10n.agentBackendStale)
    : backend.signInMissing
    ? (StatusTone.warn, l10n.agentBackendNeedsLogin)
    : (StatusTone.ok, l10n.agentBackendReady);

/// Legacy Hosts omit `install` for an already-installed agent. Keep their
/// update and Pi repair actions, but never infer that a missing agent can be
/// installed: the Host must advertise `install.version` for that.
const _installable = {'claude', 'codex', 'acp:pi', 'acp:agy'};

/// Installs [backend] on the active Host and says how it went, if whoever
/// asked is still on screen (the install itself carries on either way).
Future<void> installAgentWithNotice(BuildContext context, WidgetRef ref, AgentBackendInfo backend) async {
  final host = ref.read(activeHostProvider);
  final connection = ref.read(activeConnectionProvider).value;
  if (connection == null || ref.read(agentInstallsProvider).containsKey(backend.id)) return;
  bool current() =>
      context.mounted &&
      ref.read(activeHostProvider) == host &&
      identical(connection, ref.read(activeConnectionProvider).value);
  final messenger = ScaffoldMessenger.maybeOf(context);
  final l10n = context.l10n;
  final failure = await ref.read(agentInstallsProvider.notifier).install(backend);
  // The install may outlive this route, but its result must never be announced
  // as belonging to a Host the person switched to while it was running.
  if (!current()) return;
  if (failure == null) Feel.finished();
  messenger?.showSnackBar(
    SnackBar(
      content: Text(
        failure == null ? l10n.agentBackendInstalled(backend.label) : l10n.agentBackendInstallFailed(failure),
      ),
    ),
  );
}

Future<void> _uninstallAgent(BuildContext context, WidgetRef ref, AgentBackendInfo backend) async {
  // Never apply the confirmation on a different host, even if its IDs match.
  final client = ref.read(activeConnectionProvider).value?.client;
  if (client == null) return;
  final l10n = context.l10n;
  final accepted = await showAppDialog<bool>(
    context: context,
    builder: (dialog) => AlertDialog(
      title: Text('${l10n.agentUninstallTitle}: ${backend.label}'),
      content: Text(l10n.agentUninstallBody),
      actions: [
        TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
        FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.agentUninstallTitle)),
      ],
    ),
  );
  if (accepted != true || !context.mounted) return;
  final messenger = ScaffoldMessenger.maybeOf(context);
  try {
    await ref.read(agentUninstallsProvider.notifier).uninstall(backend.id, client);
    if (context.mounted) {
      Feel.finished();
      messenger?.showSnackBar(SnackBar(content: Text(l10n.agentUninstallDone)));
    }
  } catch (error) {
    if (!context.mounted) return;
    final key = error is DshRemoteException ? error.code : '';
    messenger?.showSnackBar(
      SnackBar(
        content: Text(key == 'agent-backends/agent-in-use' ? l10n.agentUninstallBusy : l10n.agentUninstallFailed),
      ),
    );
  }
}

class AgentSettingsPage extends ConsumerWidget {
  const AgentSettingsPage({super.key, required this.backendId});

  static Route<void> route(String backendId) =>
      MaterialPageRoute<void>(builder: (_) => AgentSettingsPage(backendId: backendId));

  final String backendId;

  @override
  Widget build(BuildContext context, WidgetRef ref) => ref.watch(operatingSystemProvider) == 'android'
      ? NativeAgentSettingsPage(backendId: backendId)
      : _FlutterAgentSettingsPage(backendId: backendId);
}

/// The original settings layout, kept intact for non-Android platforms.
class _FlutterAgentSettingsPage extends ConsumerWidget {
  const _FlutterAgentSettingsPage({super.key, required this.backendId});

  final String backendId;

  String get _id => backendId;

  /// Chats run on this agent from now on; back to the conversation. One that
  /// still has to sign in does that first.
  Future<void> _use(BuildContext context, WidgetRef ref, AgentBackendInfo backend) async {
    final navigator = Navigator.of(context);
    if (backend.signInMissing) {
      unawaited(navigator.push(AgentSignInPage.route(_id, choose: true)));
      return;
    }
    Feel.tick();
    await ref.read(agentBackendChoiceProvider.notifier).select(_id);
    if (navigator.mounted) navigator.popUntil((route) => route.isFirst);
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    void push(Route<void> route) => unawaited(Navigator.of(context).push(route));
    final snapshot = ref.watch(agentBackendsProvider);
    final backend = snapshot.value?.backends.where((b) => b.id == _id).firstOrNull;
    if (backend == null) {
      return AppPage.list(
        title: l10n.agentSettingsTitle,
        children: [
          if (ref.watch(activeConnectionProvider).value == null)
            const FeatureOffline()
          else if (snapshot.isLoading)
            const FeatureLoading()
          else if (snapshot.hasError)
            FeatureMessage.error(
              title: l10n.agentBackendDetectFailed,
              error: snapshot.error!,
              onRetry: () => ref.read(agentBackendsRefreshProvider.notifier).refresh(),
            )
          else
            FeatureMessage(
              icon: AppIcons.unsupported,
              title: snapshot.value == null ? l10n.agentSettingsUnavailable : l10n.agentSettingsGone,
            ),
        ],
      );
    }

    final keys = agentTakesKeys(_id) ? ref.watch(agentApiKeysProvider(_id)).value : null;
    final signIn = agentSignInSummary(l10n, backend, keys: keys);
    final progress = ref.watch(agentInstallsProvider)[_id];
    final installing = progress != null;
    final removing = ref.watch(agentUninstallsProvider).contains(_id);
    final (tone, state) = snapshot.hasError
        ? (StatusTone.warn, l10n.agentBackendDetectFailed)
        : snapshot.isLoading
        ? (StatusTone.busy, l10n.agentBackendDetecting)
        : agentBackendStatus(l10n, backend, installing: installing);
    final keyHint = agentApiKeyHint(l10n, _id);
    final channels = ref.watch(modelChannelsProvider).value;
    final current = ref.watch(agentBackendChoiceProvider) == _id;
    final availability = ref.watch(disabledAgentBackendsProvider);
    final disabled = availability.value?.contains(_id) ?? false;
    final verified = backend.installed && !backend.unchecked && !agentDetectionTimedOut(backend);
    final canDisable = verified && !snapshot.hasError && _id != acpDshBackendId && _id != 'dsh';
    final checking = snapshot.isLoading || snapshot.hasError || installing || removing;

    Future<void> setEnabled(bool enabled) async {
      if (!canDisable || checking) return;
      try {
        await ref.read(disabledAgentBackendsProvider.notifier).setDisabled(_id, !enabled);
      } catch (_) {
        if (context.mounted) {
          ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(l10n.commonSaveFailedRetry)));
        }
      }
    }

    final canInstall = backend.installVersion != null;
    final timedOut = agentDetectionTimedOut(backend);
    const gap = SizedBox(height: 24);

    return AppPage(
      title: backend.label,
      hero: PageHero(
        leading: AgentMark(id: _id, label: backend.label, size: 56),
        title: backend.label,
        subtitle: Row(
          children: [
            ProviderDot(tone),
            const SizedBox(width: 6),
            Flexible(
              child: Text(
                [state, ?backend.version, if (backend.acp) l10n.agentBackendAcp].join(' · '),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ],
        ),
        trailing: !verified || disabled || checking
            ? null
            : current
            ? BotTag(l10n.agentsInUse)
            : FilledButton.tonal(
                style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                onPressed: () => unawaited(_use(context, ref, backend)),
                child: Text(l10n.agentsUse),
              ),
      ),
      slivers: [
        SliverList.list(
          children: [
            if (canDisable)
              ListPageCard(
                children: [
                  ListPageRow(
                    icon: AppIcons.configure,
                    title: l10n.engineFieldEnabled,
                    chevron: false,
                    trailing: Switch.adaptive(
                      key: const ValueKey('agent-settings-enabled'),
                      value: !disabled,
                      onChanged: availability.isLoading || checking ? null : setEnabled,
                    ),
                  ),
                ],
              ),
            Center(
              child: TextButton.icon(
                key: const ValueKey('agent-settings-detect'),
                icon: const Icon(AppIcons.refresh, size: 18),
                label: Text(snapshot.isLoading ? l10n.agentBackendDetecting : l10n.agentCheckAgain),
                onPressed: snapshot.isLoading || installing || removing
                    ? null
                    : () => ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _id),
              ),
            ),
            if (_id == 'acp:pi' && backend.canUninstall && !backend.stale && !backend.unchecked)
              ListPageCard(
                children: [
                  ListPageRow(
                    key: const ValueKey('agent-settings-repair'),
                    icon: AppIcons.refresh,
                    title: installing ? state : l10n.agentRepairInstall,
                    subtitle: installing && progress.isNotEmpty ? progress : l10n.agentRepairPiHint,
                    chevron: false,
                    onTap: checking ? null : () => unawaited(installAgentWithNotice(context, ref, backend)),
                  ),
                ],
              ),
            if (backend.canUninstall)
              ListPageCard(
                children: [
                  ListPageRow(
                    key: const ValueKey('agent-settings-uninstall'),
                    icon: AppIcons.delete,
                    danger: true,
                    title: l10n.agentUninstallTitle,
                    trailing: removing ? const AgentRowSpinner() : null,
                    chevron: false,
                    onTap: installing || removing ? null : () => unawaited(_uninstallAgent(context, ref, backend)),
                  ),
                ],
              )
            else if (backend.installed && _installable.contains(_id))
              FeatureNote(l10n.agentUninstallUnmanaged),
            if (!backend.unchecked && !backend.installed) ...[
              // Nothing else applies until it is on the Host.
              if (canInstall && !timedOut && !(_id == 'acp:pi' && backend.canUninstall))
                ListPageCard(
                  children: [
                    ListPageRow(
                      key: const ValueKey('agent-settings-install'),
                      icon: AppIcons.download,
                      title: installing ? state : l10n.agentSettingsInstall,
                      subtitle: installing && progress.isNotEmpty ? progress : l10n.agentsInstallHint(backend.label),
                      trailing: installing ? const AgentRowSpinner() : null,
                      chevron: false,
                      onTap: checking ? null : () => unawaited(installAgentWithNotice(context, ref, backend)),
                    ),
                  ],
                )
              else if (!timedOut && !canInstall) ...[
                FeatureNote(l10n.agentBackendHowToInstall(backend.label)),
                if (terminalAgentSetup[_id] case final setup?)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 12, 16, 0),
                    child: AgentCommandBox(command: setup.install),
                  )
                else if (backend.hint?.trim() case final hint? when hint.isNotEmpty)
                  FeatureNote(hint),
              ],
              if (timedOut) ...[
                // A timeout says nothing about whether it is installed: check
                // again first. The bundled presets' install command stays one
                // expansion away, for when it truly is missing — and only ever
                // the preset's own fixed command, never custom-agent prose.
                FeatureNote(l10n.agentDetectionTimeoutHint),
                if (terminalAgentSetup[_id] case final setup?)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 12, 16, 0),
                    child: ExpansionTile(
                      tilePadding: const EdgeInsets.symmetric(horizontal: 12),
                      childrenPadding: const EdgeInsets.fromLTRB(0, 4, 0, 8),
                      title: Text(l10n.agentManualSetup, style: Theme.of(context).textTheme.bodyMedium),
                      subtitle: Text(l10n.agentManualSetupHint),
                      children: [AgentCommandBox(command: setup.install)],
                    ),
                  ),
              ],
              if (!timedOut) FeatureNote(l10n.agentsAfterInstall),
            ] else if (verified) ...[
              ListPageCard(
                title: l10n.agentSettingsSignInGroup,
                children: [
                  ListPageRow(
                    icon: AppIcons.account,
                    title: l10n.agentSettingsSignIn,
                    subtitle: signIn.text,
                    trailing: ProviderDot(signIn.tone),
                    chevron: true,
                    onTap: () => push(AgentSignInPage.route(_id)),
                  ),
                  // The Host's shared channels, where it has them; else the agent's own keys.
                  if (channels?.targets.where((target) => target.backend == _id).firstOrNull case final target?)
                    ListPageRow(
                      key: const ValueKey('agent-settings-channels'),
                      icon: AppIcons.apiKey,
                      title: l10n.agentSettingsChannels,
                      // What new chats run on now: the official sign-in or a channel.
                      subtitle: !target.many
                          ? agentRouteLabel(l10n, backend.activeChannel)
                          : switch ([
                              for (final channel in channels!.channels)
                                if (channel.uses.contains(_id)) channel.name,
                            ]) {
                              [] => keyHint,
                              final used => used.join('、'),
                            },
                      onTap: () => push(ModelChannelsPage.route(_id)),
                    )
                  else if (agentTakesKeys(_id))
                    ListPageRow(
                      icon: AppIcons.apiKey,
                      title: l10n.agentSettingsApi,
                      subtitle: keys == null || keys.keys.isEmpty
                          ? keyHint
                          : l10n.agentSettingsKeysSaved(keys.keys.length),
                      onTap: () => push(AgentApiKeysPage.route(_id)),
                    )
                  else if (agentSignsInPerService(_id))
                    ListPageRow(
                      icon: AppIcons.link,
                      title: l10n.agentProvidersCustom,
                      subtitle: l10n.agentProvidersCustomHint,
                      subtitleMaxLines: 2,
                      onTap: () => push(AgentApiKeysPage.route(_id)),
                    ),
                ],
              ),
              gap,
              _NewChatDefaults(backendId: _id, label: backend.label),
              if (_id == 'codex') const _CodexExtendedContextSection(),
              AgentInventoryCard(backendId: _id),
              ListPageCard(
                children: [
                  ListPageRow(icon: AppIcons.info, title: l10n.commonVersion, value: backend.version ?? '—'),
                  // Only a missing or too-old agent: installing pins DSH Go's version, which
                  // would take a newer one the host already has back down.
                  if (_installable.contains(_id) && (installing || backend.stale))
                    ListPageRow(
                      icon: AppIcons.refresh,
                      title: installing ? l10n.agentSettingsUpdating : l10n.agentSettingsUpdate,
                      subtitle: installing && progress.isNotEmpty ? progress : l10n.agentSettingsUpdateHint,
                      trailing: installing ? const AgentRowSpinner() : null,
                      chevron: false,
                      onTap: checking ? null : () => unawaited(installAgentWithNotice(context, ref, backend)),
                    ),
                ],
              ),
            ],
            if (_id.startsWith('acp:custom-')) ...[
              gap,
              ListPageCard(
                children: [
                  ListPageRow(
                    icon: AppIcons.configure,
                    title: l10n.agentCustomTitle,
                    subtitle: l10n.agentCustomEntryHint,
                    onTap: () => push(AgentCustomAgentsPage.route()),
                  ),
                ],
              ),
            ],
          ],
        ),
      ],
    );
  }
}

/// 新对话默认值: the model, thinking depth and permission mode a new chat
/// with this agent starts on, picked from what its last session offered.
/// Left out once a session has shown the agent offers none of them.
class _NewChatDefaults extends ConsumerWidget {
  const _NewChatDefaults({required this.backendId, required this.label});

  final String backendId;
  final String label;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final defaults = ref.watch(agentChatDefaultsProvider(backendId));
    final channel = ref.watch(singleAgentChannelProvider(backendId));
    final scopeModels = backendId == 'acp:pi' ? ref.watch(piChannelModelsProvider) : null;
    final models = ref.watch(agentDefaultModelsProvider(backendId));
    final controller = ref.read(agentChatDefaultsProvider(backendId).notifier);
    // A previous thinking default must remain clearable even after the new
    // model reports no levels at all.
    final efforts = ref.watch(agentDefaultEffortsProvider(backendId));
    final agy = backendId == 'acp:agy' ? ref.watch(agyCatalogProvider) : null;
    final choice = agy == null ? (model: defaults.model, effort: defaults.effort) : agyChoice(defaults, models);
    final unavailable =
        choice.model != null &&
        (scopeModels?.allows(choice.model!) == false ||
            (agy?.isLoading != true && !models.any((m) => m.id == choice.model)));
    final preferred = agy == null ? null : agyChoice(const AgentChatDefaults(), models).model;
    final preferredName = models.where((m) => m.id == preferred).firstOrNull?.label;
    final automaticEffort = agy != null && choice.model == 'gemini-helium' && efforts.any((e) => e.id == 'high')
        ? effortLabel('high')
        : null;
    final endpoint = scopeModels?.endpointFor(defaults.model);
    final showEffort = efforts.isNotEmpty || defaults.effort != null;
    if (agy == null &&
        channel == null &&
        !unavailable &&
        defaults.learned &&
        models.isEmpty &&
        defaults.modes.isEmpty &&
        !showEffort) {
      return const SizedBox.shrink();
    }

    // A sheet can outlive the host or connection that supplied its choices.
    final androidPicker = usesAndroidModelPicker(ref);
    final scope = ref.watch(modelSelectionScopeProvider);
    final catalog = agentModelScopeProvider((host: ref.watch(activeHostProvider), backend: backendId));
    final revision = ref.watch(catalog);
    bool stillHere() => context.mounted && identical(scope, ref.read(modelSelectionScopeProvider));

    // The choice sheet: 「默认」 first ('' stands for it; null is a dismissed sheet).
    Future<void> pick({
      required String title,
      required List<AgentOption> options,
      required String? current,
      required String Function(AgentOption option) labelOf,
      String? Function(AgentOption option)? subtitleOf,
      ModelChannel? thinkingChannel,
      String? automatic,
      required FutureOr<void> Function(String? picked) onPicked,
    }) async {
      final picked = await showChoiceSheet<Object>(
        context,
        title: title,
        selected: current ?? '',
        choices: [
          Choice('', l10n.commonDefault, subtitle: automatic ?? l10n.agentSettingsDefaultChoice(label)),
          for (final option in options)
            Choice(
              option.id,
              labelOf(option),
              subtitle: subtitleOf != null
                  ? subtitleOf(option)
                  : switch (option.description) {
                      final description? when description.isNotEmpty => description,
                      _ => null,
                    },
            ),
          if (thinkingChannel != null)
            Choice(thinkingChannel, l10n.channelPiReasoning, icon: AppIcons.settings, subtitle: l10n.piThinkingOffOnly),
        ],
      );
      if (picked == null || picked == (current ?? '') || !stillHere()) return;
      Feel.tick();
      if (picked is ModelChannel) {
        final model = defaults.model;
        if (model == null || model != ref.read(agentChatDefaultsProvider(backendId)).model) return;
        final all = ref.read(modelChannelsProvider).value;
        final target = ref.read(piChannelModelsProvider)?.endpointFor(model);
        if (all == null || target == null || target.channel.id != picked.id || !context.mounted) return;
        await openChannelForm(context, ref, all, channel: target.channel, focusPiModel: target.model);
        return;
      }
      if (picked is! String) return;
      await onPicked(picked.isEmpty ? null : picked);
    }

    Future<void> pickModel() async {
      Future<void> applyModel(String? id, String? shown, Object source) async {
        if (!stillHere() || !identical(source, ref.read(catalog))) return;
        final latest = ref.read(agentChatDefaultsProvider(backendId));
        final available = ref.read(agentDefaultModelsProvider(backendId));
        if (latest.model != shown || (id != null && !available.any((m) => m.id == id))) return;
        await controller.pick(model: id);
      }

      if (!androidPicker && models.length <= 8) {
        await pick(
          title: l10n.agentControlModel,
          options: models,
          automatic: preferredName,
          current: defaults.model,
          labelOf: (o) => o.label,
          onPicked: (id) => applyModel(id, defaults.model, revision),
        );
        return;
      }
      final picked = await showAppSheet<({String? id, String? shown, Object source})>(
        context,
        isScrollControlled: true,
        builder: (sheet) => Consumer(
          builder: (_, ref, _) {
            // A different host must not take ownership of an open picker.
            final sameHost = identical(scope, ref.watch(modelSelectionScopeProvider));
            final source = ref.watch(catalog);
            final shown = sameHost ? ref.watch(agentChatDefaultsProvider(backendId)).model : defaults.model;
            void choose(String? id) => Navigator.pop(sheet, (id: id, shown: shown, source: source));
            return Padding(
              padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(sheet).bottom),
              child: SafeArea(
                top: false,
                child: SingleChildScrollView(
                  padding: const EdgeInsets.only(bottom: 20),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      SheetTitleBar(l10n.agentControlModel),
                      SheetGroup(
                        children: [
                          ListPageRow(
                            key: const ValueKey('agent-default-model-clear'),
                            title: l10n.commonDefault,
                            subtitle: preferredName ?? l10n.agentSettingsDefaultChoice(label),
                            trailing: shown == null ? const SelectedMark() : null,
                            chevron: false,
                            onTap: () => choose(null),
                          ),
                        ],
                      ),
                      const SizedBox(height: 12),
                      Padding(
                        padding: const EdgeInsets.symmetric(horizontal: SheetTitleBar.inset),
                        child: SessionModelPicker(
                          key: ValueKey(source),
                          agentCards: true,
                          models: sameHost ? ref.watch(agentDefaultModelsProvider(backendId)) : models,
                          current: shown,
                          keyPrefix: 'agent-default-model-',
                          onPick: choose,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            );
          },
        ),
      );
      if (picked == null || picked.id == picked.shown || !context.mounted) return;
      Feel.tick();
      await applyModel(picked.id, picked.shown, picked.source);
    }

    String valueOf(String? id, List<AgentOption> options, String Function(String id, String? label) name) =>
        id == null ? l10n.commonDefault : name(id, options.where((o) => o.id == id).firstOrNull?.label);

    final iconColor = Theme.of(context).colorScheme.onSurfaceVariant;
    return Padding(
      padding: const EdgeInsets.only(bottom: 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ListPageCard(
            title: l10n.agentSettingsDefaults,
            children: [
              if (agy != null)
                ListPageRow(
                  icon: AppIcons.refresh,
                  title: agy.hasError ? l10n.modelChannelsLoadFailed : l10n.sessionModelRefresh,
                  chevron: false,
                  trailing: agy.isLoading
                      ? const SizedBox.square(dimension: 16, child: CircularProgressIndicator(strokeWidth: 2))
                      : null,
                  onTap: agy.isLoading ? null : () => ref.invalidate(agyCatalogProvider),
                ),
              if (channel != null && models.isEmpty) ChannelModelSummary(channel),
              if ((!defaults.learned || channel != null) && models.isEmpty)
                ListPageRow(
                  icon: AppIcons.model,
                  iconColor: DshColors.of(context).textTertiary,
                  title: defaults.modes.isEmpty
                      ? l10n.agentSettingsDefaultsUnknown
                      : l10n.agentSettingsDefaultsUnknownModels,
                  subtitle: l10n.agentSettingsDefaultsLater,
                ),
              if (models.isNotEmpty || unavailable)
                ListPageRow(
                  icon: AppIcons.model,
                  title: l10n.agentControlModel,
                  value: unavailable
                      ? l10n.sessionModelUnknown
                      : valueOf(choice.model, models, (id, name) => name ?? agentShortModel(id) ?? id),
                  onTap: () => unawaited(pickModel()),
                ),
              if (showEffort)
                ListPageRow(
                  leading: ThinkGlyph(size: 20, color: iconColor),
                  title: l10n.engineFieldReasoningEffort,
                  value: choice.effort != null && !efforts.any((e) => e.id == choice.effort)
                      ? defaults.effort == null
                            ? l10n.commonDefault
                            : l10n.sessionModelUnknown
                      : valueOf(choice.effort, efforts, effortLabel),
                  onTap: () => pick(
                    title: l10n.engineFieldReasoningEffort,
                    options: efforts,
                    automatic: automaticEffort,
                    thinkingChannel: endpoint?.reasoning == false ? endpoint?.channel : null,
                    current: defaults.effort,
                    labelOf: (o) => effortLabel(o.id, o.label),
                    onPicked: (effort) async {
                      final latest = ref.read(agentChatDefaultsProvider(backendId));
                      if (!identical(revision, ref.read(catalog))) return;
                      if (latest.model != defaults.model || latest.effort != defaults.effort) return;
                      final available = ref.read(agentDefaultEffortsProvider(backendId));
                      if (effort != null && !available.any((option) => option.id == effort)) return;
                      await controller.pick(effort: effort);
                    },
                  ),
                ),
              if (defaults.modes.isNotEmpty)
                ListPageRow(
                  icon: AppIcons.permissions,
                  title: l10n.agentControlMode,
                  value: valueOf(defaults.mode, defaults.modes, (id, name) => name ?? id),
                  onTap: () => unawaited(
                    pick(
                      title: l10n.agentControlMode,
                      options: defaults.modes,
                      current: defaults.mode,
                      labelOf: (o) => o.label,
                      subtitleOf: (o) => agentModeSubtitle(l10n, backendId, o),
                      onPicked: (mode) async {
                        if (agentModeIsBypass(mode) && !await confirmRisk(context, RiskNotices.fullAccess)) return;
                        if (stillHere()) await controller.pick(mode: mode);
                      },
                    ),
                  ),
                ),
            ],
          ),
          FeatureNote(
            preferredName == null
                ? l10n.agentSettingsDefaultsHint(label)
                : '${l10n.agentModelDefault} · $preferredName',
          ),
        ],
      ),
    );
  }
}

/// Host-level Codex extended context toggle (shown only when the Host reports
/// [AgentHostSettings.codexExtendedContext] as non-null).
class _CodexExtendedContextSection extends ConsumerStatefulWidget {
  const _CodexExtendedContextSection();

  @override
  ConsumerState<_CodexExtendedContextSection> createState() => _CodexExtendedContextSectionState();
}

class _CodexExtendedContextSectionState extends ConsumerState<_CodexExtendedContextSection> {
  var _saving = false;
  bool? _optimistic;

  Future<void> _toggle(bool value) async {
    if (_saving) return;
    Feel.tick();
    setState(() {
      _saving = true;
      _optimistic = value;
    });
    final messenger = ScaffoldMessenger.maybeOf(context);
    final l10n = context.l10n;
    try {
      final failure = await setAgentHostSettings(ref, codexExtendedContext: value);
      if (!mounted) return;
      if (failure == null) {
        try {
          await ref.read(agentHostSettingsProvider.future);
        } catch (_) {
          // Keep the control usable if the follow-up refresh fails.
        }
      } else if (mounted) {
        messenger?.showSnackBar(
          SnackBar(content: Text(failure.isEmpty ? l10n.commonSaveFailedRetry : l10n.agentLimitsFailed(failure))),
        );
      }
    } finally {
      if (mounted) {
        setState(() {
          _saving = false;
          _optimistic = null;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final settings = ref.watch(agentHostSettingsProvider).value;
    final value = _optimistic ?? settings?.codexExtendedContext;
    if (value == null) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ListPageCard(
            children: [
              ListPageRow(
                icon: AppIcons.modes,
                title: l10n.agentCodexExtendedContextTitle,
                chevron: false,
                trailing: Switch.adaptive(
                  key: const ValueKey('codex-extended-context'),
                  value: value,
                  onChanged: _saving ? null : (next) => unawaited(_toggle(next)),
                ),
              ),
            ],
          ),
          FeatureNote(l10n.agentCodexExtendedContextHint),
        ],
      ),
    );
  }
}
