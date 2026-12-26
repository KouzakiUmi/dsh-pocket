// An external agent's model and thinking depth: the header's model capsule
// and the sheet it opens, DSH's model sheet with the agent's own models.
//
// ```
//                    ───
//   选择模型                               (×)
//     Claude Agent
//   [ Search models          ] [ Channel ]
//   ╭─────────────────────────────────────╮
//   │ Opus 4.5                         ✓  │
//   │ 最强，适合复杂任务                  │
//   ╰─────────────────────────────────────╯
//     思考深度
//   (( 默认 )  低    中    高    最高   )
//               Agent 设置 ›
// ```
//
// A model applies at once and the sheet stays; a depth applies and the sheet
// closes once the thumb has landed, as DSH's does. Before the chat has a
// session, they show and set what new chats start on (the agent's settings'
// 新对话默认值), as DSH's sheet does for its new chat.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show MethodCall;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/agent_backend_state.dart';
import '../../../state/agent_settings_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/model_channels_state.dart';
import '../../../state/pi_channel_models.dart';
import '../../common/app_sheet.dart';
import '../../common/native_action_panel.dart' show nativeActionsProvider;
import '../../common/native_panel_host.dart';
import '../../common/sheet_title_bar.dart';
import '../../common/smooth_size.dart';
import '../../remote/agent_settings_page.dart';
import '../../remote/channels/agent_route_chip.dart';
import '../../remote/channels/channel_bits.dart' show agentHasChannels, ChannelModelSummary;
import '../../theme/app_icons.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';
import '../composer.dart' show Composer;
import '../model_sheet.dart' show ComposerFootPill, effortLabel, pickerControlHeight;
import '../session_model_picker.dart';
import 'agent_effort_picker.dart';

/// A model id the backend gave no label for, without its vendor path and
/// release date: `anthropic/claude-sonnet-4-5-20250929` → `claude-sonnet-4-5`.
String? agentShortModel(String? id) => id?.split('/').last.replaceFirst(RegExp(r'-\d{8}$'), '');

/// What the model capsules say ([agentChatControlsProvider]): the model and
/// the depth; 「默认模型」 where the agent picks it itself (a new chat that
/// leaves it to the agent or knows none yet, an agent that names none).
({String name, String? effort}) _modelLabel(L10n l10n, WidgetRef ref) {
  final view = ref.watch(agentChatControlsProvider).view;
  final caps = view.capabilities;
  final model = view.model;
  if (view.backendId == 'acp:pi' && model != null && ref.watch(piChannelModelsProvider)?.allows(model) == false) {
    return (name: l10n.sessionModelUnknown, effort: null);
  }
  final name =
      caps.models.where((o) => o.id == model).firstOrNull?.label ??
      agentShortModel(model) ??
      (caps.models.isEmpty || !view.started ? l10n.agentModelDefault : l10n.viewModelSelect);
  final effort = switch (view.effort) {
    final id? => effortLabel(id, caps.efforts.where((o) => o.id == id).firstOrNull?.label),
    null => null,
  };
  return (name: name, effort: effort);
}

/// The header's right capsule: 「Opus 4.5 · 高 ⌄」, the glass, type and
/// insets of DSH's ModelChip. A tap opens [showAgentModelSheet].
class AgentModelChip extends ConsumerWidget {
  const AgentModelChip({super.key});

  ({String name, String? effort, VoidCallback open}) headerAction(BuildContext context, WidgetRef ref) {
    final (:name, :effort) = _modelLabel(context.l10n, ref);
    return (name: name, effort: effort, open: () => unawaited(showAgentModelSheet(context)));
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final (name: label, :effort, :open) = headerAction(context, ref);
    final theme = Theme.of(context);
    final em = MediaQuery.textScalerOf(context).scale(13);
    return GlassSurface(
      tier: GlassTier.chrome,
      style: DshThemeStyle.of(context).headerGlass(theme.colorScheme),
      stadium: true,
      grouped: true,
      onTap: open,
      child: Semantics(
        label: [
          l10n.viewModelLabel(label),
          if (effort != null) l10n.viewModelEffortLabel(effort),
        ].join(l10n.viewListSeparator),
        button: true,
        onTap: open,
        excludeSemantics: true,
        child: ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 44),
          child: Padding(
            // ModelChip's 12 + the 5 before its words; the chevron's glyph
            // carries its own air on the right.
            padding: const EdgeInsets.fromLTRB(17, 0, 8, 0),
            child: SmoothSize(
              duration: AppMotion.of(context, AppMotion.standard),
              curve: AppMotion.std,
              alignment: Alignment.centerRight,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Flexible(
                    child: AnimatedSwitcher(
                      duration: AppMotion.of(context, AppMotion.quick),
                      layoutBuilder: (current, previous) =>
                          Stack(alignment: Alignment.centerLeft, children: [...previous, ?current]),
                      child: ConstrainedBox(
                        key: ValueKey('$label\u0000$effort'),
                        constraints: BoxConstraints(maxWidth: em * 10),
                        child: Text.rich(
                          TextSpan(
                            children: [
                              TextSpan(text: label),
                              if (effort != null)
                                TextSpan(
                                  text: ' · $effort',
                                  style: TextStyle(
                                    color: theme.colorScheme.onSurfaceVariant,
                                    fontWeight: FontWeight.w400,
                                  ),
                                ),
                            ],
                          ),
                          maxLines: 1,
                          softWrap: false,
                          overflow: TextOverflow.ellipsis,
                          style: theme.textTheme.labelMedium?.copyWith(fontSize: 13),
                        ),
                      ),
                    ),
                  ),
                  Icon(AppIcons.expand, size: 16, color: theme.colorScheme.onSurfaceVariant),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

(String, int, String?) _owner(AgentChatView view) => (view.backendId, view.conversation, view.conversationKey);

Future<void> showAgentModelSheet(BuildContext context) => showAppSheet<void>(
  context,
  isScrollControlled: true,
  builder: (_) => Consumer(
    builder: (context, ref, _) {
      final owner = ref.watch(agentChatProvider.select(_owner));
      final scope = ref.watch(agentModelScopeProvider((host: ref.watch(activeHostProvider), backend: owner.$1)));
      return _ModelSheet(owner, scope);
    },
  ),
);

class _ModelSheet extends ConsumerStatefulWidget {
  _ModelSheet(this.owner, this.scope) : super(key: ValueKey((owner, scope)));
  final Object scope;
  final (String, int, String?) owner;

  @override
  ConsumerState<_ModelSheet> createState() => _ModelSheetState();
}

class _ModelSheetState extends ConsumerState<_ModelSheet> {
  // A provider can change before the keyed sheet is rebuilt.
  bool get _sameConversation =>
      _owner(ref.read(agentChatProvider)) == widget.owner &&
      identical(
        widget.scope,
        ref.read(agentModelScopeProvider((host: ref.read(activeHostProvider), backend: widget.owner.$1))),
      );

  bool _busy = false;
  String? _failure;

  @override
  void initState() {
    super.initState();
    final view = ref.read(agentChatControlsProvider).view;
    final pending = ref.read(agentChatProvider.notifier).pendingModelRequest;
    if (pending != null) {
      _busy = true;
      unawaited(_resume(pending));
      return;
    }
    if (view.started && (view.backendId == 'acp:agy' || view.capabilities.models.isEmpty) && view.connected) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && _sameConversation) unawaited(_refresh());
      });
    }
  }

  Future<void> _resume(({bool refresh, Future<bool> result}) pending) async {
    try {
      final success = await pending.result;
      if (!mounted || !_sameConversation || success) return;
      final view = ref.read(agentChatProvider);
      _failure = pending.refresh
          ? context.l10n.sessionModelUnavailable
          : view.error ?? context.l10n.sessionModelMismatch;
    } finally {
      if (mounted && _sameConversation) setState(() => _busy = false);
    }
  }

  Future<void> _refresh() async {
    if (!mounted || !_sameConversation || _busy) return;
    final view = ref.read(agentChatProvider);
    final controller = ref.read(agentChatProvider.notifier);
    final channels = ref.read(modelChannelsProvider).asData;
    final legacyPi = view.backendId == 'acp:pi' && channels != null && channels.value == null;
    if (legacyPi) ref.invalidate(agentApiKeysProvider('acp:pi'));
    ref.invalidate(modelChannelsProvider);
    if (!view.started && !view.asleep) {
      setState(() {
        _busy = true;
        _failure = null;
      });
      try {
        await Future.wait<Object?>([
          ref.read(modelChannelsProvider.future),
          if (legacyPi) ref.read(agentApiKeysProvider('acp:pi').future),
          if (view.backendId == 'acp:agy') ref.refresh(agyCatalogProvider.future),
        ]);
      } catch (_) {
        if (mounted && _sameConversation) _failure = context.l10n.modelChannelsLoadFailed;
      } finally {
        if (mounted && _sameConversation) setState(() => _busy = false);
      }
      return;
    }
    setState(() {
      _busy = true;
      _failure = null;
    });
    try {
      if (view.asleep) await controller.wake();
      if (!mounted || !_sameConversation) return;
      final live = ref.read(agentChatProvider);
      if (!live.started ||
          ((!view.asleep || !live.capabilities.canSwitchModel) && !await controller.refreshSessionModels())) {
        if (mounted && _sameConversation) {
          _failure = context.l10n.sessionModelUnavailable;
        }
      }
    } finally {
      if (mounted && _sameConversation) setState(() => _busy = false);
    }
  }

  /// Picked here and not yet applied; `(null,)` is the agent's default.
  (String?,)? _effort;

  /// Closes the sheet once the depth's thumb has landed.
  Timer? _close;

  @override
  void dispose() {
    _close?.cancel();
    super.dispose();
  }

  Future<void> _pickModel(String id) async {
    if (!mounted || !_sameConversation || _busy) return;
    final view = ref.read(agentChatProvider);
    final options = ref.read(agentChatControlsProvider).view.capabilities.models;
    if (!options.any((m) => m.id == id)) return;
    if (view.backendId == 'acp:pi' && ref.read(piChannelModelsProvider)?.allows(id) == false) return;
    _close?.cancel();
    Feel.tick();
    setState(() {
      _busy = true;
      _failure = null;
    });
    try {
      await pickAgentModel(ref, id);
      if (!mounted || !_sameConversation) return;
      final now = ref.read(agentChatProvider);
      if (view.started && (now.model != id || now.error != null)) {
        _failure = now.error ?? context.l10n.sessionModelMismatch;
      }
    } finally {
      if (mounted && _sameConversation) setState(() => _busy = false);
    }
  }

  Future<void> _pickEffort(String? effort, String? shownModel) async {
    if (!mounted || !_sameConversation || _busy || _effort != null) return;
    final view = ref.read(agentChatProvider);
    final current = ref.read(agentChatControlsProvider).view;
    if (current.model != shownModel || current.effort == effort || current.opening || current.saved != null) return;
    if (view.started && !view.connected) return;
    if (effort != null && !current.capabilities.efforts.any((e) => e.id == effort)) return;
    final model = current.model;
    if (view.backendId == 'acp:pi' && model != null && ref.read(piChannelModelsProvider)?.allows(model) == false) {
      return;
    }
    final live = view.started;
    final verify = live && view.backendId.startsWith('acp:');
    if (live && view.backendId == 'acp:pi' && effort == null) return;
    setState(() {
      _failure = null;
      _effort = (effort,);
      _busy = live;
    });
    _close?.cancel();
    final settle = AppMotion.reduced(context) ? Duration.zero : AppMotion.standard + const Duration(milliseconds: 120);
    void closeAfterPick() => _close = Timer(settle, () {
      if (mounted && _sameConversation && ModalRoute.of(context)?.isCurrent == true) Navigator.of(context).maybePop();
    });
    if (!verify) closeAfterPick();
    try {
      await pickAgentEffort(ref, effort);
      if (verify && mounted && _sameConversation) {
        final now = ref.read(agentChatProvider);
        if (now.error == null && now.effort == effort) {
          closeAfterPick();
        } else {
          _failure =
              now.error ??
              (view.backendId == 'acp:pi' ? context.l10n.piConfigUnconfirmed : context.l10n.agentEffortUnconfirmed);
        }
      }
    } finally {
      if (mounted && _sameConversation && _effort == (effort,)) {
        setState(() {
          _effort = null;
          _busy = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final (:view, :unknown) = ref.watch(agentChatControlsProvider);
    final caps = view.capabilities;
    final agent =
        ref.watch(
          agentBackendsProvider.select(
            (s) => s.value?.backends.where((b) => b.id == view.backendId).firstOrNull?.label,
          ),
        ) ??
        view.backendId;
    final routes = ref.watch(
      agentBackendsProvider.select(
        (s) => agentHasChannels(s.value?.backends.where((b) => b.id == view.backendId).firstOrNull),
      ),
    );
    final channel = ref.watch(singleAgentChannelProvider(view.backendId));
    final channelModels = view.backendId == 'acp:pi' ? ref.watch(piChannelModelsProvider) : null;
    final model = view.model;
    final unavailable = model != null && channelModels?.allows(model) == false;
    // A blank Pi chat already has a channel-scoped catalog. Never repopulate
    // an empty one from a stale preference. Live chats use only ACP options.
    final options = view.started ? channelModels?.filter(caps.models) ?? caps.models : caps.models;
    final models = options.isEmpty && model != null && !unavailable
        ? [AgentOption(id: model, label: agentShortModel(model) ?? model)]
        : options;
    final saved = view.saved != null;
    // A changed route does not add options to an already-running CLI.
    final offered = {for (final m in options) m.id};
    final missingConfigured =
        view.started &&
        ref.watch(configuredAgentModelsProvider(view.backendId)).any((candidate) => !offered.contains(candidate.id));
    final locked = _busy || view.opening || saved || (view.started && !view.connected);
    final efforts = unavailable ? const <AgentOption>[] : caps.efforts;
    final livePi = view.started && view.backendId == 'acp:pi';
    final effort = _effort == null ? view.effort : _effort!.$1;
    final native = ref.watch(nativeActionsProvider);
    const inset = SheetTitleBar.inset;

    return SessionModelSheet(
      children: [
        // What the models below come from; a tap switches it.
        if (routes && (saved || models.isEmpty))
          Padding(
            padding: const EdgeInsets.fromLTRB(inset, 0, inset, 8),
            child: Row(
              spacing: 8,
              children: [
                Text(
                  l10n.channelCurrent,
                  style: Theme.of(context).textTheme.bodySmall?.copyWith(color: DshColors.of(context).textTertiary),
                ),
                Flexible(
                  child: AgentRouteChip(backendId: view.backendId, sessionKey: view.session?.key, height: 28),
                ),
              ],
            ),
          ),
        // Pi can read older hosts' custom endpoints without opening a session.
        if (saved ||
            view.started ||
            routes ||
            channel != null ||
            view.backendId == 'acp:agy' ||
            view.backendId == 'acp:pi')
          TextButton(
            key: const ValueKey('agent-session-model-refresh'),
            onPressed: _busy || view.opening || !view.connected ? null : _refresh,
            child: Text(saved ? l10n.sessionModelWake : l10n.sessionModelRefresh),
          ),
        if (_busy ||
            (!view.started && !saved && view.backendId == 'acp:agy' && ref.watch(agyCatalogProvider).isLoading))
          const LinearProgressIndicator(),
        if (!_busy &&
            _failure == null &&
            !view.started &&
            !saved &&
            view.backendId == 'acp:agy' &&
            ref.watch(agyCatalogProvider).hasError)
          Text(l10n.modelChannelsLoadFailed),
        if (unavailable) Text(l10n.piConfigUnconfirmed),
        if (channel != null &&
            (missingConfigured || options.isEmpty || !const {'codex', 'acp:opencode'}.contains(view.backendId)))
          Material(type: MaterialType.transparency, child: ChannelModelSummary(channel)),
        if (missingConfigured && !_busy) Text(l10n.channelSavedRestartHint),
        if (_failure case final failure?)
          Padding(
            padding: const EdgeInsets.all(12),
            child: Text(failure, style: TextStyle(color: Theme.of(context).colorScheme.error)),
          ),
        if (!saved && !unavailable && !_busy && _failure == null && (unknown || (options.isEmpty && efforts.isEmpty)))
          Padding(
            padding: const EdgeInsets.fromLTRB(inset, 4, inset, 4),
            child: Text(
              unknown ? l10n.agentModelLater(agent) : l10n.agentModelOwn(agent),
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: DshColors.of(context).textTertiary),
            ),
          ),
        if (!saved && models.isNotEmpty) ...[
          SheetSectionLabel(agent),
          if (livePi && !unavailable)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: inset, vertical: 4),
              child: Text(model ?? l10n.sessionModelUnknown, key: const ValueKey('pi-current-model')),
            ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: inset),
            child: SessionModelPicker(
              agentCards: true,
              channel: routes
                  ? AgentRouteChip(
                      backendId: view.backendId,
                      sessionKey: view.session?.key,
                      height: pickerControlHeight(context),
                    )
                  : null,
              key: ValueKey((view.backendId, view.conversation, view.conversationKey)),
              models: models,
              current: unavailable ? null : model,
              onPick: locked || options.isEmpty
                  ? null
                  : (id) {
                      if (id != model) unawaited(_pickModel(id));
                    },
            ),
          ),
        ],
        if (!saved && efforts.isNotEmpty) ...[
          if (models.isNotEmpty) const SizedBox(height: 16),
          SheetSectionLabel(l10n.viewModelEffort),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: inset),
            child: livePi && efforts.length == 1
                ? Text(
                    efforts.single.id == 'off'
                        ? l10n.piThinkingOffOnly
                        : effortLabel(efforts.single.id, efforts.single.label),
                  )
                : native
                ? _nativeEfforts(
                    l10n: l10n,
                    model: model,
                    efforts: efforts,
                    selected: efforts.any((e) => e.id == effort) ? effort : null,
                    includeDefault: !livePi,
                    locked: locked,
                  )
                : AgentEffortPicker(
                    height: 40,
                    efforts: efforts,
                    includeDefault: !livePi,
                    defaultLabel: l10n.commonDefault,
                    selected: efforts.any((e) => e.id == effort) ? effort : null,
                    onChanged: locked ? null : (next) => unawaited(_pickEffort(next, model)),
                  ),
          ),
          if (!livePi && channelModels?.offOnly(model) == true)
            Padding(
              padding: const EdgeInsets.fromLTRB(inset, 8, inset, 0),
              child: Text(l10n.piThinkingOffOnly, style: Theme.of(context).textTheme.bodySmall),
            ),
        ],
        const SizedBox(height: 12),
        // As 「管理模型 ›」 under DSH's: the agent's settings, over the sheet.
        Center(
          child: TextButton(
            onPressed: () => unawaited(Navigator.of(context).push(AgentSettingsPage.route(view.backendId))),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(l10n.agentSettingsTitle),
                const SizedBox(width: 2),
                const Icon(AppIcons.disclosure, size: 14),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _nativeEfforts({
    required L10n l10n,
    required String? model,
    required List<AgentOption> efforts,
    required String? selected,
    required bool includeDefault,
    required bool locked,
  }) {
    final choices = disambiguateEffortChoices([
      if (includeDefault) (value: null, label: l10n.commonDefault),
      for (final option in efforts) (value: option.id, label: effortLabel(option.id, option.label)),
    ]);
    return _NativeEffortStrip(
      scope: (widget.owner, widget.scope, model, selected, includeDefault, locked),
      choices: choices,
      selected: selected,
      locked: locked,
      onPick: (value) => unawaited(_pickEffort(value, model)),
    );
  }
}

/// Android thinking depth: one horizontally scrolling row of native pills on
/// `dsh/native/composer_strip` (`levels`), instead of a vertical option list.
/// Revisions bump on any label, selection, lock or scope change so a retired
/// native view or an older model can never pick the current effort.
class _NativeEffortStrip extends StatefulWidget {
  const _NativeEffortStrip({
    required this.scope,
    required this.choices,
    required this.selected,
    required this.locked,
    required this.onPick,
  });

  final Object scope;
  final List<EffortChoice> choices;
  final String? selected;
  final bool locked;
  final ValueChanged<String?> onPick;

  @override
  State<_NativeEffortStrip> createState() => _NativeEffortStripState();
}

class _NativeEffortStripState extends State<_NativeEffortStrip> {
  static const _rowKey = ValueKey('agent-effort-native-strip');
  int _revision = 0;
  int _lastEvent = 0;
  Object? _scope;
  Map<String, Object> _fields = const {};

  Future<void> _handle(MethodCall call) async {
    if (!mounted || call.method != 'pick' || widget.locked || ModalRoute.isCurrentOf(context) == false) return;
    if (call.arguments case {'revision': int revision, 'index': int index, 'event': int event}) {
      if (revision != _revision || event <= _lastEvent || index < 0 || index >= widget.choices.length) return;
      _lastEvent = event;
      final choice = widget.choices[index];
      if (choice.value == widget.selected) return;
      widget.onPick(choice.value);
    }
  }

  @override
  Widget build(BuildContext context) {
    if (widget.choices.isEmpty) return const SizedBox.shrink();
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dark = theme.brightness == Brightness.dark;
    final size = MediaQuery.textScalerOf(context).scale(13);
    final height = (size * 1.4 + 12).clamp(40.0, double.infinity).toDouble();
    final skin = DshThemeStyle.of(context);
    final card = skin.pack == null ? null : nativeCardTheme(context, modelRadius: skin.scaledBorderRadius(height / 2));
    final selectedIndex = widget.choices.indexWhere((choice) => choice.value == widget.selected);
    final fields = <String, Object>{
      'mode': 'levels',
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'fill': (dark ? Colors.white.withValues(alpha: .07) : colors.onSurface.withValues(alpha: .06)).toARGB32(),
      'surface': colors.surface.toARGB32(),
      'selectedFill': colors.primary.withValues(alpha: dark ? .22 : .14).toARGB32(),
      'selectedFg': colors.onSurface.toARGB32(),
      'selectedStroke': colors.primary.toARGB32(),
      'size': size,
      ...nativeSettingsFont(context),
      'cardStyle': ?card?.style,
      'enabled': !widget.locked,
      'selected': selectedIndex,
      'items': [
        for (final choice in widget.choices) {'label': choice.label, 'hint': choice.label},
      ],
    };
    if (_scope != widget.scope || !sameNativeField(_fields, fields)) {
      _scope = widget.scope;
      _fields = fields;
      _revision++;
    }
    return SizedBox(
      key: _rowKey,
      height: height,
      width: double.infinity,
      child: NativePanelHost(
        viewType: 'dsh/native/composer_strip',
        horizontalDrag: true,
        inlineRetry: true,
        retryKey: const ValueKey('native-agent-effort-retry'),
        errorKey: const ValueKey('native-agent-effort-error'),
        onRetry: () => _lastEvent = 0,
        onAction: _handle,
        model: {..._fields, 'revision': _revision},
      ),
    );
  }
}

/// The agent's model at the composer's foot on a phone while typing, where
/// DSH puts its own (a new chat's too: what it will start on).
class AgentComposerModelPill extends ConsumerWidget {
  const AgentComposerModelPill({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final (:name, :effort) = _modelLabel(l10n, ref);
    return ComposerFootPill(
      label: effort == null ? name : '$name $effort',
      semanticsLabel: [
        l10n.viewModelLabel(name),
        if (effort != null) l10n.viewModelEffortLabel(effort),
      ].join(l10n.viewListSeparator),
      onTap: () {
        Composer.prepareFooterAction(context);
        unawaited(showAgentModelSheet(context));
      },
    );
  }
}
