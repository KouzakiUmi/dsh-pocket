// 「API 配置」: the API keys Claude Code or Codex can run on instead of its
// account, listed as 模型渠道 lists providers. The one new chats use has the
// check; a tap moves new chats to another, the menu edits or deletes one.
// The Host keeps the keys and only ever sends their last four characters.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_settings_state.dart';
import '../../state/model_channels_state.dart';
import '../../state/pi_channel_models.dart';
import '../bots/bot_sheets.dart' show confirmDelete;
import '../common/app_sheet.dart';
import '../common/fade_in.dart';
import '../common/list_page_row.dart';
import '../common/native_action_panel.dart';
import '../features/feature_format.dart';
import '../features/feature_widgets.dart';
import '../features/schedule_editor/schedule_pickers.dart' show SelectedMark;
import '../providers/provider_widgets.dart' show Monogram;
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_api_key_form_page.dart';
import 'agent_providers_page.dart' show agentSignsInPerService;
import 'agent_sign_in_page.dart' show AgentRowSpinner, agentApiKeyHint;

class AgentApiKeysPage extends ConsumerStatefulWidget {
  const AgentApiKeysPage({super.key, required this.backendId});

  static Route<void> route(String backendId) =>
      MaterialPageRoute<void>(builder: (_) => AgentApiKeysPage(backendId: backendId));

  /// `claude`, `codex` or `acp:agy`; with `acp:pi`, its custom endpoints.
  final String backendId;

  @override
  ConsumerState<AgentApiKeysPage> createState() => _AgentApiKeysPageState();
}

/// What one key's operations are called in its menu.
enum _KeyAction { use, edit, remove }

/// What a row shows of a key: its service, the last characters the Host sent
/// and its model, without the context-window tag (「[1m]」) that only crowds
/// the line. Nothing else of a key crosses to a row.
String _keyDetail(AgentApiKey key) {
  final tail = key.keyTail;
  return [
    if (tail == null || tail.isEmpty)
      'API Key'
    else
      'API Key …${tail.length <= 4 ? tail : tail.substring(tail.length - 4)}',
    ?key.model?.replaceFirst(RegExp(r'\s*\[[^\]]*\]$'), ''),
  ].join(' · ');
}

class _AgentApiKeysPageState extends ConsumerState<AgentApiKeysPage> {
  /// The key being switched to or removed; '' while going back to the account.
  String? _busy;

  String get _id => widget.backendId;

  bool _owns(AgentSettingsTarget? target) =>
      mounted && target != null && identical(target, ref.read(agentSettingsTargetProvider));

  /// pi: each saved row is an endpoint of its own, all of them on offer at
  /// once; there is no one key new chats run on, and no account to go back to.
  late final _endpoints = agentSignsInPerService(_id);

  /// Runs [change] on the Host, then reads the keys again; the row keeps its
  /// spinner until the list shows the outcome.
  Future<bool> _run(String busy, Future<void> Function(AgentChannel channel) change, {bool removing = false}) async {
    final target = ref.read(agentSettingsTargetProvider);
    if (target == null || _busy != null) return false;
    setState(() => _busy = busy);
    final channel = target.connection.client.openAgentChannel();
    try {
      await change(channel);
    } on DshException catch (error) {
      if (mounted && _owns(target)) {
        setState(() => _busy = null);
        _say(context.l10n.agentApiKeySwitchFailed(error.message));
      }
      return false;
    } finally {
      unawaited(channel.dispose());
    }
    if (!_owns(target)) return false;
    await _reload(target, removed: removing ? busy : null);
    if (!_owns(target)) return false;
    setState(() => _busy = null);
    return true;
  }

  Future<void> _reload(AgentSettingsTarget target, {String? removed, AgentApiKeys? saved}) async {
    final host = target.host;
    final previous = ref.read(agentApiKeysProvider(_id)).value;
    if (_endpoints || removed == null || previous?.active == removed) {
      final defaults = ref.read(agentHostDefaultsProvider((host: host, backend: _id)).notifier);
      if (_endpoints) {
        // Saving can replace an existing endpoint under its original id.
        // Keep only selections that the updated provider still offers.
        final before = {for (final key in previous?.keys ?? const <AgentApiKey>[]) key.id: key};
        final endpoints = [
          for (final key in saved?.keys ?? const <AgentApiKey>[])
            if (before[key.id]?.model != key.model ||
                before[key.id]?.name != key.name ||
                before[key.id]?.baseUrl != key.baseUrl ||
                before[key.id]?.api != key.api)
              piEndpointChannel(key),
        ];
        final retained = {
          for (final endpoint in endpoints)
            for (final model in endpoint.models) 'dsh-go-${endpoint.id}/$model',
        };
        await defaults.resetModels(
          providers: {
            if (removed != null) 'dsh-go-$removed',
            for (final endpoint in endpoints) 'dsh-go-${endpoint.id}',
          },
          retained: retained,
          offOnly: retained,
        );
      } else {
        await defaults.resetModels();
      }
    }
    if (!_owns(target)) return;
    ref.invalidate(modelChannelsProvider);
    ref.read(agentBackendsRefreshProvider.notifier).refresh();
    ref.invalidate(agentApiKeysProvider(_id));
    try {
      await ref.read(agentApiKeysProvider(_id).future);
    } catch (_) {
      // The page shows the failure itself.
    }
  }

  void _say(String text) => ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));

  Future<void> _use(AgentApiKey key) async {
    if (!await _run(key.id, (channel) => channel.useApiKey(_id, key.id)) || !mounted) return;
    Feel.finished();
    _say(context.l10n.agentApiKeySwitched(key.name));
  }

  Future<void> _useAccount() async {
    if (!await _run('', (channel) => channel.useApiKey(_id, null)) || !mounted) return;
    Feel.finished();
    _say(context.l10n.agentSignInUsesAccount);
  }

  Future<void> _remove(AgentApiKey key) async {
    final l10n = context.l10n;
    final target = ref.read(agentSettingsTargetProvider);
    final keys = ref.read(agentApiKeysProvider(_id)).asData?.value;
    if (keys == null || !keys.keys.contains(key)) return;
    final sure = await confirmDelete(
      context,
      title: l10n.agentApiKeyRemoveTitle(key.name),
      body: l10n.agentApiKeyRemoveBody,
    );
    if (!sure || !_owns(target) || !identical(ref.read(agentApiKeysProvider(_id)).asData?.value, keys)) return;
    if (await _run(key.id, (channel) => channel.removeApiKey(_id, key.id), removing: true)) Feel.thud();
  }

  /// Adds a key, or replaces [existing]'s; the saved one is what new chats use.
  Future<void> _edit(AgentApiKeys keys, [AgentApiKey? existing]) async {
    final target = ref.read(agentSettingsTargetProvider);
    if (target == null) return;
    final saved = await Navigator.of(context).push(
      MaterialPageRoute<AgentApiKeys>(
        builder: (_) => AgentApiKeyFormPage(backend: _id, saved: keys, existing: existing, target: target),
      ),
    );
    if (saved == null || !_owns(target)) return;
    await _reload(target, saved: saved);
    if (!mounted || !_owns(target)) return;
    _say(_endpoints ? context.l10n.agentEndpointsNote : context.l10n.agentApiKeySwitched(saved.current?.name ?? ''));
  }

  /// One key's operations, in the native menu. Every row closes the sheet
  /// with its action, so the one-shot native panel is exactly this menu's
  /// shape; a sheet of a host that is no longer the active one closes
  /// without acting.
  Future<void> _keyMenu(AgentApiKeys keys, AgentApiKey key, bool Function() current) async {
    if (_busy != null) return;
    final action = await showAppSheet<_KeyAction>(
      context,
      builder: (sheet) {
        final l10n = sheet.l10n;
        void pick(_KeyAction value) {
          Navigator.of(sheet).pop(current() ? value : null);
        }

        return SafeArea(
          top: false,
          child: NativeActionPanel(
            title: key.name,
            detail: _keyDetail(key),
            groups: [
              PanelActionGroup([
                if (!_endpoints && key.id != keys.active)
                  PanelAction(l10n.agentApiKeysUses(key.name), () => pick(_KeyAction.use), icon: AppIcons.selected),
                PanelAction(l10n.commonEdit, () => pick(_KeyAction.edit), icon: AppIcons.edit),
                PanelAction(l10n.commonDelete, () => pick(_KeyAction.remove), icon: AppIcons.delete, danger: true),
              ]),
            ],
          ),
        );
      },
    );
    if (action == null || !mounted || !current()) return;
    switch (action) {
      case _KeyAction.use:
        await _use(key);
      case _KeyAction.edit:
        await _edit(keys, key);
      case _KeyAction.remove:
        await _remove(key);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final label =
        ref.watch(
          agentBackendsProvider.select((s) => s.value?.backends.where((b) => b.id == _id).firstOrNull?.label),
        ) ??
        _id;
    final async = ref.watch(agentApiKeysProvider(_id));
    final keys = async.asData?.value;
    ref.listen(agentSettingsTargetProvider, (_, _) {
      if (_busy != null) setState(() => _busy = null);
    });
    final connected = ref.watch(agentSettingsTargetProvider) != null;
    if (ref.watch(nativeActionsProvider)) {
      return _nativePage(label: label, async: async, connected: connected);
    }
    return AppPage.list(
      title: _endpoints ? l10n.agentEndpointsTitle : l10n.agentSettingsApi,
      subtitle: keys == null || _endpoints
          ? Text(label)
          : Text(
              [
                label,
                if (keys.current case final key?)
                  l10n.agentApiKeysUses(key.name)
                else
                  l10n.agentSignInBackToAccountHint(label),
              ].join(' · '),
            ),
      children: [
        switch (async) {
          AsyncValue(value: final keys?) => _list(context, keys, label),
          AsyncError(:final error) => FeatureMessage.error(
            title: l10n.agentApiKeysLoadFailed,
            error: error,
            onRetry: () => ref.invalidate(agentApiKeysProvider(_id)),
          ),
          AsyncData() when !connected => const FeatureOffline(),
          AsyncData() => FeatureMessage(icon: AppIcons.unsupported, title: l10n.agentApiKeysUnsupported),
          _ => const FeatureLoading(),
        },
      ],
    );
  }

  /// The same list on Android, as the registered native settings page: one
  /// row per saved key carrying only what the Flutter row shows, the key's
  /// operations in a native menu, and the same add, account and failure
  /// rows. A row is inert while an operation runs and once the page's host
  /// is no longer the active one.
  Widget _nativePage({required String label, required AsyncValue<AgentApiKeys?> async, required bool connected}) {
    final l10n = context.l10n;
    final data = NativeSettingsData(l10n);
    final target = ref.watch(agentSettingsTargetProvider);
    final keys = async.asData?.value;
    bool current() =>
        _owns(target) && _busy == null && identical(ref.read(agentApiKeysProvider(_id)).asData?.value, keys);
    VoidCallback? when(VoidCallback run) => _busy == null
        ? () {
            if (current()) run();
          }
        : null;
    final groups = <NativeRow>[];
    if (!connected) {
      groups.add(data.group('state', '', [nativeOfflineRow(ref, data)]));
    } else if (async.hasError) {
      groups.add(
        data.group('state', '', [
          data.link(
            'retry',
            l10n.commonRetry,
            when(() => ref.invalidate(agentApiKeysProvider(_id))),
            detail: featureErrorText(l10n.agentApiKeysLoadFailed, async.error!),
          ),
        ]),
      );
    } else if (async.isLoading) {
      groups.add(data.group('state', '', [data.info('loading', l10n.stateLoading, '')]));
    } else if (keys == null) {
      groups.add(data.group('state', '', [data.info('unsupported', l10n.agentApiKeysUnsupported, '')]));
    } else {
      groups.add(
        data.group('keys', keys.keys.isEmpty ? '' : (_endpoints ? l10n.agentEndpointsSaved : l10n.agentApiKeysSaved), [
          // A selected radio cannot be tapped on Android. Keep the active
          // key's edit and delete menu available with a checked action row.
          for (final (index, key) in keys.keys.indexed)
            {
              ...data.link(
                'key-$index',
                key.name,
                when(() => unawaited(_keyMenu(keys, key, current))),
                detail: _keyDetail(key),
              ),
              if (!_endpoints && key.id == keys.active) 'icon': AppIcons.selected.codePoint,
            },
          data.link(
            'add',
            _endpoints ? l10n.agentEndpointsAdd : l10n.agentApiKeysAdd,
            when(() => unawaited(_edit(keys))),
            detail: keys.keys.isNotEmpty
                ? null
                : _endpoints
                ? l10n.agentEndpointsHint
                : agentApiKeyHint(l10n, _id),
          ),
        ], footer: _endpoints ? l10n.agentEndpointsNote : l10n.agentApiKeyNewChatsOnly),
      );
      if (!_endpoints && keys.active != null) {
        groups.add(
          data.group('account', '', [
            data.link(
              'use-account',
              l10n.agentSignInBackToAccount,
              when(() => unawaited(_useAccount())),
              detail: l10n.agentSignInBackToAccountHint(label),
            ),
          ]),
        );
      }
    }
    return NativeSettingsPage(
      title: _endpoints ? l10n.agentEndpointsTitle : l10n.agentSettingsApi,
      subtitle: keys == null || _endpoints
          ? label
          : [
              label,
              if (keys.current case final key?)
                l10n.agentApiKeysUses(key.name)
              else
                l10n.agentSignInBackToAccountHint(label),
            ].join(' · '),
      data: data,
      groups: groups,
      // The page's own host, list and operation: a retired page's rows are
      // turned off, never re-armed for the host that replaced it.
      scope: (target, _id, keys, async.isLoading, async.hasError, _busy),
    );
  }

  Widget _list(BuildContext context, AgentApiKeys keys, String label) {
    final l10n = context.l10n;
    final idle = _busy == null;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        ListPageCard(
          title: keys.keys.isEmpty
              ? null
              : _endpoints
              ? l10n.agentEndpointsSaved
              : l10n.agentApiKeysSaved,
          children: [
            for (final (index, key) in keys.keys.indexed)
              FadeSlideIn(
                key: ValueKey(key.id),
                index: index,
                child: _KeyRow(
                  apiKey: key,
                  active: key.id == keys.active,
                  busy: _busy == key.id,
                  onTap: !idle
                      ? null
                      : _endpoints
                      ? () => unawaited(_edit(keys, key))
                      : key.id != keys.active
                      ? () => unawaited(_use(key))
                      : null,
                  onEdit: idle ? () => unawaited(_edit(keys, key)) : null,
                  onRemove: idle ? () => unawaited(_remove(key)) : null,
                ),
              ),
            ListPageRow(
              icon: AppIcons.add,
              iconColor: idle ? Theme.of(context).colorScheme.primary : null,
              title: _endpoints ? l10n.agentEndpointsAdd : l10n.agentApiKeysAdd,
              subtitle: keys.keys.isNotEmpty
                  ? null
                  : _endpoints
                  ? l10n.agentEndpointsHint
                  : agentApiKeyHint(l10n, _id),
              subtitleMaxLines: 2,
              chevron: false,
              onTap: idle ? () => unawaited(_edit(keys)) : null,
            ),
          ],
        ),
        FeatureNote(_endpoints ? l10n.agentEndpointsNote : l10n.agentApiKeyNewChatsOnly),
        if (keys.active != null) ...[
          const SizedBox(height: 24),
          ListPageCard(
            children: [
              ListPageRow(
                icon: AppIcons.account,
                title: l10n.agentSignInBackToAccount,
                subtitle: l10n.agentSignInBackToAccountHint(label),
                chevron: false,
                trailing: _busy == '' ? const AgentRowSpinner() : null,
                onTap: idle ? () => unawaited(_useAccount()) : null,
              ),
            ],
          ),
        ],
      ],
    );
  }
}

/// A saved key: its service, its last characters and model, the check when
/// new chats use it, and 编辑 / 删除 behind a menu.
class _KeyRow extends StatelessWidget {
  const _KeyRow({
    required this.apiKey,
    required this.active,
    required this.busy,
    required this.onTap,
    required this.onEdit,
    required this.onRemove,
  });

  final AgentApiKey apiKey;
  final bool active;
  final bool busy;
  final VoidCallback? onTap;
  final VoidCallback? onEdit;
  final VoidCallback? onRemove;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final menu = PopupMenuButton<VoidCallback>(
      enabled: onEdit != null,
      padding: EdgeInsets.zero,
      icon: Icon(AppIcons.more, size: 18, color: DshColors.of(context).textTertiary),
      tooltip: l10n.commonMore,
      onSelected: (run) => run(),
      itemBuilder: (_) => [
        PopupMenuItem(value: onEdit, child: Text(l10n.commonEdit)),
        PopupMenuItem(value: onRemove, child: Text(l10n.commonDelete)),
      ],
    );
    return Semantics(
      selected: active,
      child: ListPageRow(
        leading: Monogram(apiKey.name),
        title: apiKey.name,
        subtitle: _keyDetail(apiKey),
        chevron: false,
        trailing: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (active) const SelectedMark(),
            // The menu's glyph ends on the rows' 16 edge, as a chevron's does.
            Transform.translate(
              offset: const Offset(9, 0),
              child: SizedBox.square(dimension: 36, child: busy ? const Center(child: AgentRowSpinner()) : menu),
            ),
          ],
        ),
        onTap: onTap,
      ),
    );
  }
}
