// One agent's route: its official sign-in on top, never hidden by a channel,
// then every channel it can run on. One tap switches (the agent runs on one
// at a time; pi holds several); ⋯ edits, tests or removes a channel.
//
// ```
//     官方登录
//   ╭ ◎  官方登录（OAuth）  [使用中]      ● 已登录  ✓ ╮
//     自定义与第三方渠道
//   ╭ D  DeepSeek  [网关]                       ⋯  ◯ │
//   │ +  添加渠道                                     │
//   ╰─────────────────────────────────────────────────╯
// ```

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/model_channels_state.dart';
import '../../common/fade_in.dart';
import '../../common/list_page_row.dart';
import '../../features/feature_widgets.dart';
import '../../theme/app_icons.dart';
import '../agent_sign_in_page.dart';
import 'channel_bits.dart';
import 'channel_ops.dart';
import 'channel_rows.dart';
import 'channel_switch_flow.dart';

typedef _ChannelSource = ({
  Object? host,
  Object? client,
  ModelChannels? providerSnapshot,
  ModelChannels all,
  String backend,
  bool compact,
  int epoch,
  int lifetime,
});

class ChannelAgentView extends ConsumerStatefulWidget {
  const ChannelAgentView({
    super.key,
    required this.all,
    required this.target,
    this.compact = false,
    this.onSwitched,
  });

  final ModelChannels all;
  final ModelChannelTarget target;

  /// The quick sheet's: just the choice, no editing.
  final bool compact;

  /// After a switch went through.
  final VoidCallback? onSwitched;

  @override
  ConsumerState<ChannelAgentView> createState() => _ChannelAgentViewState();
}

class _ChannelAgentViewState extends ConsumerState<ChannelAgentView> {
  /// The route being switched to; '' while going back to the official sign-in.
  String? _busy;

  /// Each tested channel's last line (「测速中…」 while it runs).
  final _probes = <String, String>{};

  /// Retires callbacks across host, connection or session hops, even if
  /// a transient change was coalesced back to the same value in one frame.
  int _epoch = 0;
  int _lifetime = 0;
  bool? _routeCurrent;
  Object? _busyToken;

  ModelChannelTarget get _target => widget.target;
  String get _backend => _target.backend;

  /// The channel new chats run on, for an agent that runs on one.
  String? get _current => _target.many ? null : _target.active ?? widget.all.usedBy(_backend)?.id;

  @override
  void didUpdateWidget(ChannelAgentView oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.all, widget.all)) {
      _epoch++;
      _probes.clear();
    }
  }

  void _retireSource({bool resetBusy = false}) {
    if (!mounted) return;
    setState(() {
      _epoch++;
      if (resetBusy) {
        _lifetime++;
        _probes.clear();
        _busy = null;
        _busyToken = null;
      }
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.of(context)?.isCurrent ?? true;
    if (_routeCurrent != null && current != _routeCurrent) _epoch++;
    _routeCurrent = current;
  }

  _ChannelSource _captureSource(ModelChannels? providerSnapshot) => (
    host: ref.read(activeHostProvider),
    client: ref.read(activeConnectionProvider).value?.client,
    providerSnapshot: providerSnapshot,
    all: widget.all,
    backend: _backend,
    compact: widget.compact,
    epoch: _epoch,
    lifetime: _lifetime,
  );

  bool _sourceMatches(_ChannelSource source) =>
      mounted &&
      source.lifetime == _lifetime &&
      ref.read(activeHostProvider) == source.host &&
      identical(ref.read(activeConnectionProvider).value?.client, source.client) &&
      identical(ref.read(modelChannelsProvider).value, source.providerSnapshot) &&
      identical(widget.all, source.all) &&
      _backend == source.backend &&
      widget.compact == source.compact;

  bool _quickCurrent(_ChannelSource source) =>
      _sourceMatches(source) && source.epoch == _epoch && ModalRoute.isCurrentOf(context) != false;

  /// After an awaited switch, the list legitimately refreshed to the route we
  /// switched to. Never close a sheet whose host, connection, backend, route or
  /// non-switch snapshot moved on in the meantime.
  bool _completionCurrent(_ChannelSource source, String? channelId) {
    if (!mounted ||
        source.lifetime != _lifetime ||
        ref.read(activeHostProvider) != source.host ||
        !identical(ref.read(activeConnectionProvider).value?.client, source.client) ||
        _backend != source.backend ||
        widget.compact != source.compact ||
        ModalRoute.isCurrentOf(context) == false) {
      return false;
    }
    final current = ref.read(modelChannelsProvider).value;
    if (current == null) return false;
    if (identical(current, source.providerSnapshot)) return true;
    final targets = current.targets.where((t) => t.backend == _backend);
    if (targets.isEmpty || targets.first.many) return false;
    final target = targets.first;
    final active = target.active ?? current.usedBy(_backend)?.id;
    return active == channelId;
  }

  Future<void> _switch(ModelChannel? channel, _ChannelSource source) async {
    if (_busy != null) return;
    if (!_quickCurrent(source)) return;
    final token = _busyToken = Object();
    setState(() => _busy = channel?.id ?? '');
    var switched = false;
    try {
      switched = await switchChannelWithNotice(
        context,
        ref,
        backend: _backend,
        agentLabel: _target.label,
        channel: channel,
        current: _current,
      );
      if (!mounted || !switched || !identical(_busyToken, token)) return;
      await ref.read(modelChannelsProvider.future).catchError((_) => null);
    } finally {
      if (mounted && identical(_busyToken, token)) {
        _busyToken = null;
        setState(() => _busy = null);
      }
    }
    if (!switched || !mounted) return;
    if (!_completionCurrent(source, channel?.id)) return;
    widget.onSwitched?.call();
  }

  /// Signs in on its own page; its state is read again on the way back.
  Future<void> _signIn() async {
    await Navigator.of(context).push(AgentSignInPage.route(_backend));
    if (mounted) ref.invalidate(modelChannelsProvider);
  }

  /// pi holds several: each one is handed over or taken back on its own.
  Future<void> _toggle(ModelChannel channel, _ChannelSource source) async {
    if (_busy != null) return;
    if (!_quickCurrent(source)) return;
    final messenger = ScaffoldMessenger.maybeOf(context);
    final l10n = context.l10n;
    final token = _busyToken = Object();
    setState(() => _busy = channel.id);
    try {
      await ref.read(modelChannelActionsProvider).use(channel.id, _backend, on: !channel.uses.contains(_backend));
      if (!mounted || !identical(_busyToken, token)) return;
      Feel.tick();
      ref.read(agentBackendsRefreshProvider.notifier).refresh();
      await ref.read(modelChannelsProvider.future).catchError((_) => null);
    } on DshException catch (error) {
      if (!mounted || !identical(_busyToken, token)) return;
      messenger?.showSnackBar(SnackBar(content: Text(l10n.agentApiKeySwitchFailed(error.message))));
    } finally {
      if (mounted && identical(_busyToken, token)) {
        _busyToken = null;
        setState(() => _busy = null);
      }
    }
  }

  Future<void> _more(ModelChannel channel) async {
    final source = _captureSource(ref.read(modelChannelsProvider).value);
    final action = await showChannelActions(
      context,
      channel,
      current: () => _sourceMatches(source),
    );
    if (!mounted) return;
    if (!_sourceMatches(source) || ModalRoute.isCurrentOf(context) == false) return;
    switch (action) {
      case ChannelAction.edit:
        await openChannelForm(context, ref, widget.all, channel: channel);
      case ChannelAction.test:
        setState(() => _probes[channel.id] = context.l10n.channelProbing);
        final line = await probeChannel(context, ref, channel);
        if (_sourceMatches(source)) setState(() => _probes[channel.id] = line);
      case ChannelAction.remove:
        await removeChannelWithConfirm(
          context,
          ref,
          channel,
          current: () => _sourceMatches(source),
        );
      case null:
        break;
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider.select((c) => c.value?.client));
    final source = _captureSource(ref.watch(modelChannelsProvider).value);
    ref.listen(activeHostProvider, (_, _) => _retireSource(resetBusy: true));
    ref.listen(activeConnectionProvider, (_, _) => _retireSource(resetBusy: true));

    final all = widget.all;
    final l10n = context.l10n;
    final scheme = Theme.of(context).colorScheme;
    final fitting = [
      for (final channel in all.channels)
        if (channel.fits.contains(_backend)) channel,
    ];
    final current = _current;
    final idle = _busy == null;
    final compact = widget.compact;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        ListPageCard(
          title: compact ? null : l10n.channelOfficialGroup,
          children: [
            OfficialLoginRow(
              target: _target,
              selected: !_target.many && current == null,
              busy: _busy == '',
              onSelect: idle ? () => unawaited(_switch(null, source)) : null,
              onSignIn: idle ? () => unawaited(_signIn()) : null,
            ),
          ],
        ),
        SizedBox(height: compact ? 12 : 24),
        ListPageCard(
          title: compact ? (fitting.isEmpty ? null : l10n.channelCustomGroup) : l10n.channelCustomGroup,
          children: [
            for (final (index, channel) in fitting.indexed)
              FadeSlideIn(
                key: ValueKey(channel.id),
                index: index,
                child: ChannelRow(
                  channel: channel,
                  selected: _target.many ? channel.uses.contains(_backend) : current == channel.id,
                  busy: _busy == channel.id,
                  translated: channelTranslatesFor(_target, channel),
                  probe: _probes[channel.id],
                  onSelect: !idle
                      ? null
                      : _target.many
                      ? () => unawaited(_toggle(channel, source))
                      : current == channel.id
                      ? null
                      : () => unawaited(_switch(channel, source)),
                  actions: !compact,
                  onMore: idle ? () => unawaited(_more(channel)) : null,
                ),
              ),
            if (!compact || fitting.isEmpty)
              ListPageRow(
                key: const ValueKey('channel-add'),
                icon: AppIcons.add,
                iconColor: scheme.primary,
                title: l10n.modelChannelsAdd,
                subtitle: fitting.isEmpty ? l10n.channelAddForAgent(_target.label) : null,
                subtitleMaxLines: 2,
                chevron: false,
                onTap: idle ? () => unawaited(openChannelForm(context, ref, all, forBackend: _backend)) : null,
              ),
          ],
        ),
        if (!compact) FeatureNote(_target.many ? l10n.modelChannelsManyHint : l10n.channelAgentNote),
      ],
    );
  }
}
