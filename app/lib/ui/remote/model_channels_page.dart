// 「模型渠道」: the channel center. A row of capsules on top picks the view:
// 「全部渠道」 (every channel the Host keeps, what each agent runs on, the
// gateway) or one agent (its official sign-in first, then the channels that
// fit it). Opened for one agent, it starts on that agent. On Android the
// overview and each agent's choices use the native settings viewport.
//
// ```
//   Claude Code 的模型渠道
//   ( 全部渠道 ) ( Claude Code ) ( Codex ) ( Antigravity ) …
//     官方登录
//   ╭ ◎  官方登录（OAuth）                ● 已登录  ✓ ╮
//     自定义与第三方渠道
//   ╭ D  DeepSeek  [网关]                       ⋯  ◯ │
//   ╰ +  添加渠道                                     ╯
// ```

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/model_channels_state.dart';
import '../common/capsule_chip.dart';
import '../common/status_chip.dart' show StatusDot;
import '../features/feature_format.dart';
import '../features/feature_widgets.dart';
import '../features/native_feature_page.dart' show FeatureRows;
import '../providers/providers_page.dart';
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import 'agent_settings_page.dart';
import 'channels/channel_agent_view.dart';
import 'channels/channel_bits.dart';
import 'channels/channel_gateway.dart';
import 'channels/channel_overview.dart';
import 'channels/channel_ops.dart';

class ModelChannelsPage extends ConsumerStatefulWidget {
  const ModelChannelsPage({super.key, this.backendId});

  static Route<void> route([String? backendId]) =>
      MaterialPageRoute<void>(builder: (_) => ModelChannelsPage(backendId: backendId));

  /// The agent to start on; null: all channels.
  final String? backendId;

  @override
  ConsumerState<ModelChannelsPage> createState() => _ModelChannelsPageState();
}

class _ModelChannelsPageState extends ConsumerState<ModelChannelsPage> {
  late String? _backend = widget.backendId;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final async = ref.watch(modelChannelsProvider);
    final host = ref.watch(activeHostProvider);
    final client = ref.watch(activeConnectionProvider.select((c) => c.value?.client));
    final connected = client != null;
    final target = async.value?.targets.where((t) => t.backend == _backend).firstOrNull;
    if (ref.watch(operatingSystemProvider) == 'android') {
      if (target != null) {
        return ChannelAgentView(
          key: ValueKey(target.backend),
          all: async.value!,
          target: target,
          onPickBackend: (backend) => setState(() => _backend = backend),
        );
      }
      return _nativeOverview(l10n, host: host, client: client, async: async);
    }
    return AppPage.list(
      title: target == null ? l10n.modelChannelsTitle : l10n.modelChannelsOf(target.label),
      subtitle: Text(
        target == null
            ? l10n.modelChannelsSubtitle
            : target.many
            ? l10n.modelChannelsManyHint
            : l10n.channelAgentSubtitle,
      ),
      children: [
        switch (async) {
          AsyncValue(value: final all?) => Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              _ViewPicker(all: all, selected: _backend, onChanged: (backend) => setState(() => _backend = backend)),
              const SizedBox(height: 16),
              if (_backend == null)
                ChannelOverview(all: all, onPickAgent: (backend) => setState(() => _backend = backend))
              else if (target == null)
                FeatureMessage(icon: AppIcons.unsupported, title: l10n.modelChannelsUnsupported)
              else
                ChannelAgentView(key: ValueKey(target.backend), all: all, target: target),
            ],
          ),
          AsyncError(:final error) => FeatureMessage.error(
            title: l10n.modelChannelsLoadFailed,
            error: error,
            onRetry: () => ref.invalidate(modelChannelsProvider),
          ),
          AsyncData() when !connected => const FeatureOffline(),
          AsyncData() => FeatureMessage(icon: AppIcons.unsupported, title: l10n.modelChannelsUnsupported),
          _ => const FeatureLoading(),
        },
      ],
    );
  }

  /// Android overview, including loading, missing agent and retry states.
  Widget _nativeOverview(
    L10n l10n, {
    required HostRef host,
    required DshClient? client,
    required AsyncValue<ModelChannels?> async,
  }) {
    final data = NativeSettingsData(l10n);
    final all = async.value;
    bool sameHostAndClient() =>
        mounted &&
        ref.read(activeHostProvider) == host &&
        identical(ref.read(activeConnectionProvider).value?.client, client);
    bool stillCurrent() =>
        sameHostAndClient() && _backend == null && identical(ref.read(modelChannelsProvider).value, all);

    void push(Route<void> route) => unawaited(Navigator.of(context).push(route));

    final groups = <NativeRow>[];
    if (all == null && client == null) {
      groups.add(data.group('state', '', [nativeOfflineRow(ref, data)]));
    } else if (all != null && _backend != null) {
      groups.add(data.group('state', '', [
        data.info('unsupported', l10n.modelChannelsUnsupported, ''),
        data.link('channel-all', l10n.channelAllView, () {
          if (sameHostAndClient()) setState(() => _backend = null);
        }),
      ]));
    } else if (all != null) {
      groups.add(
        data.group('keys', l10n.modelChannelsKeys, [
          for (final channel in all.channels)
            data.entry(
              'channel-all-${channel.id}',
              channel.name,
              AppIcons.cloud,
              () {
                if (stillCurrent()) unawaited(openChannelForm(context, ref, all, channel: channel));
              },
              detail: [
                channelTransportLabel(l10n, channel.transport),
                if (channel.endpoints.length > 1) l10n.channelProtocolCount(channel.endpoints.length),
                channelAbout(all, l10n, channel),
              ].join(' · '),
            ),
          data.entry('channel-add', l10n.modelChannelsAdd, AppIcons.add, () {
            if (stillCurrent()) unawaited(openChannelForm(context, ref, all));
          }, detail: all.channels.isEmpty ? l10n.modelChannelsAddHint : null),
        ]),
      );
      groups.add(
        data.group('accounts', l10n.modelChannelsAccounts, [
          for (final target in all.targets)
            {
              ...data.entry('channel-target-${target.backend}', target.label, AppIcons.pending, () {
                if (!stillCurrent()) return;
                if (target.installed) {
                  setState(() => _backend = target.backend);
                } else {
                  push(AgentSettingsPage.route(target.backend));
                }
              }, detail: channelRoute(all, l10n, target)),
              'tint': StatusDot.colorFor(context, channelRouteTone(all, l10n, target)).toARGB32(),
            },
          data.entry('channel-dsh', 'DSH', AppIcons.bot, () {
            if (stillCurrent()) push(MaterialPageRoute<void>(builder: (_) => const ProvidersPage()));
          }, detail: l10n.modelChannelsDshHint),
        ], footer: l10n.channelAccountsNote),
      );
      final gateway = all.gateway;
      if (gateway != null && gatewayStatusVisible(all)) {
        final labels = {for (final target in all.targets) target.backend: target.label};
        groups.add(
          data.group('gateway', '', [
            data.entry('channel-gateway', l10n.channelGateway, AppIcons.diagram, () {
              if (stillCurrent()) unawaited(showGatewaySheet(context, labels));
            }, detail: gatewaySummary(l10n, gateway)),
          ]),
        );
      }
    } else if (async.hasError) {
      groups.add(
        data.group('state', '', [
          data.link('retry', l10n.commonRetry, () {
            if (sameHostAndClient()) ref.invalidate(modelChannelsProvider);
          }, detail: featureErrorText(l10n.modelChannelsLoadFailed, async.error!)),
        ]),
      );
    } else if (async.isLoading || async.isRefreshing) {
      groups.add(data.group('state', '', [data.info('loading', l10n.stateLoading, '')]));
    } else {
      groups.add(data.group('state', '', [data.info('unsupported', l10n.modelChannelsUnsupported, '')]));
    }

    return NativeSettingsPage(
      title: l10n.modelChannelsTitle,
      subtitle: l10n.modelChannelsSubtitle,
      data: data,
      groups: groups,
      scope: (host, client, all, _backend, async.hasError, async.isLoading),
    );
  }
}

/// 「全部渠道」 and each agent on the Host, one capsule each, scrolled sideways.
class _ViewPicker extends StatelessWidget {
  const _ViewPicker({required this.all, required this.selected, required this.onChanged});

  final ModelChannels all;
  final String? selected;
  final ValueChanged<String?> onChanged;

  @override
  Widget build(BuildContext context) {
    final targets = [
      for (final target in all.targets)
        if (target.installed || target.backend == selected) target,
    ];
    return SingleChildScrollView(
      key: const ValueKey('channel-view-picker'),
      scrollDirection: Axis.horizontal,
      padding: const EdgeInsets.symmetric(horizontal: 16),
      child: Row(
        spacing: 8,
        children: [
          CapsuleChoiceChip(
            label: context.l10n.channelAllView,
            selected: selected == null,
            onSelected: () => onChanged(null),
          ),
          for (final target in targets)
            CapsuleChoiceChip(
              key: ValueKey('channel-view-${target.backend}'),
              label: target.label,
              selected: selected == target.backend,
              onSelected: () => onChanged(target.backend),
            ),
        ],
      ),
    );
  }
}
