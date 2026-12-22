// The channel form's models and its connection test. Models are asked of the
// service in one tap (an existing channel is asked with its saved key), then
// picked; a relay that will not list them is typed into by hand, so saving is
// never stuck on /models. The test asks the service, through the Host, whether
// it answers and how fast, right here before anything is saved.
//
// ```
//   模型                           选择  拉取模型
//   ( deepseek-chat ) ( deepseek-reasoner )
//   [ 手动添加模型名，回车添加            ]
//   测试连接                              测试
//   ✓ 128 ms · /models 返回 12 个模型
// ```

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' hide SettingsSection;
import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/model_channels_state.dart';
import '../../../state/models_state.dart' show modelSelectionScopeProvider;
import '../../common/capsule_chip.dart';
import '../../providers/provider_form_page.dart' show showModelPicker;
import '../../providers/provider_widgets.dart';
import '../../settings/settings_widgets.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../agent_sign_in_page.dart' show AgentRowSpinner;
import 'channel_bits.dart';
import 'channel_draft.dart';

class ChannelModelsSection extends ConsumerStatefulWidget {
  const ChannelModelsSection({
    super.key,
    required this.draft,
    required this.enabled,
    this.channelId,
    this.modelError,
    required this.onModelsEdited,
  });

  final ChannelDraft draft;
  final bool enabled;

  /// The saved channel, whose key the Host uses while none is typed.
  final String? channelId;
  final String? modelError;
  final VoidCallback onModelsEdited;

  @override
  ConsumerState<ChannelModelsSection> createState() => _ChannelModelsSectionState();
}

class _ChannelModelsSectionState extends ConsumerState<ChannelModelsSection> {
  final _typed = TextEditingController();

  /// What the service listed last; null before it was asked.
  List<String>? _listed;
  String? _listFailure;
  var _listing = false;

  ModelChannelTestResult? _probe;
  String? _probeFailure;
  var _probing = false;
  var _generation = 0;
  late int _sourceRevision;

  ChannelDraft get _draft => widget.draft;

  @override
  void initState() {
    super.initState();
    _sourceRevision = _draft.modelSourceRevision;
    _draft.addListener(_draftEdited);
  }

  @override
  void didUpdateWidget(ChannelModelsSection oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.draft, widget.draft)) {
      oldWidget.draft.removeListener(_draftEdited);
      _draft.addListener(_draftEdited);
      _retireSource();
    } else if (oldWidget.channelId != widget.channelId) {
      _retireSource();
    }
    _sourceRevision = _draft.modelSourceRevision;
  }

  @override
  void dispose() {
    _draft.removeListener(_draftEdited);
    _typed.dispose();
    super.dispose();
  }

  void _draftEdited() {
    if (!mounted) return;
    setState(() {
      if (_draft.modelSourceRevision != _sourceRevision) _retireSource();
      _sourceRevision = _draft.modelSourceRevision;
    });
  }

  void _retireSource() {
    _generation++;
    _listed = null;
    _listFailure = null;
    _listing = false;
    _probe = null;
    _probeFailure = null;
    _probing = false;
  }

  bool _isCurrent(int generation, int revision, String? channelId) =>
      mounted && generation == _generation && revision == _draft.modelSourceRevision && channelId == widget.channelId;

  /// The key to ask with, or the saved channel's when none is typed.
  ({String? key, String? channelId}) get _credentials {
    final key = _draft.typedKey;
    return (key: key.isEmpty ? null : key, channelId: key.isEmpty ? widget.channelId : null);
  }

  /// Always sent whole: an empty map means none, where null would let the
  /// Host fall back to the saved channel's.
  Map<String, String> get _headers => ChannelDraft.pairsOf(_draft.headers);

  bool get _canAsk => _draft.badEndpoint == null && (_credentials.key != null || _credentials.channelId != null);

  Future<void> _list() async {
    final l10n = context.l10n;
    if (!_canAsk) {
      setState(() => _listFailure = l10n.channelNeedsAddressAndKey);
      return;
    }
    final generation = _generation;
    final revision = _draft.modelSourceRevision;
    final channelId = widget.channelId;
    final credentials = _credentials;
    setState(() {
      _listing = true;
      _listFailure = null;
    });
    try {
      final listed = await ref
          .read(modelChannelActionsProvider)
          .models(
            _draft.endpointMap,
            key: credentials.key,
            channelId: credentials.channelId,
            authHeader: _draft.authHeader,
            headers: _headers,
          );
      if (!_isCurrent(generation, revision, channelId)) return;
      setState(() {
        _listing = false;
        _listed = listed;
      });
      await _choose();
    } on DshException catch (error) {
      if (_isCurrent(generation, revision, channelId)) {
        setState(() {
          _listing = false;
          _listFailure = error.message;
        });
      }
    }
  }

  Future<void> _choose() async {
    final generation = _generation;
    final revision = _draft.modelSourceRevision;
    final channelId = widget.channelId;
    final before = [..._draft.models];
    final chosen = await showModelPicker(
      context,
      // What was typed by hand stays choosable.
      candidates: [
        for (final id in {...before, ...?_listed}) DiscoveredModel(id: id),
      ],
      added: const {},
      picked: {...before},
      confirmLabel: context.l10n.modelChannelModelsUse,
    );
    if (chosen == null || !_isCurrent(generation, revision, channelId) || !listEquals(before, _draft.models)) return;
    final ids = [for (final model in chosen) model.id];
    // What was chosen before keeps its place, so the default stays first.
    _draft.edit(() => _draft.models = [...before.where(ids.contains), ...ids.where((id) => !before.contains(id))]);
    widget.onModelsEdited();
  }

  void _addTyped() {
    final names = [
      for (final part in _typed.text.split(RegExp(r'[,，\s]+')))
        if (part.trim().isNotEmpty && !_draft.models.contains(part.trim())) part.trim(),
    ];
    _typed.clear();
    if (names.isEmpty) return;
    Feel.tick();
    _draft.edit(() => _draft.models = [..._draft.models, ...names]);
    widget.onModelsEdited();
  }

  Future<void> _test() async {
    final l10n = context.l10n;
    final endpoint = _draft.endpoints.where((e) => e.url.text.trim().isNotEmpty || e.protocol == 'gemini').firstOrNull;
    if (endpoint == null || !_canAsk) {
      setState(() {
        _probe = null;
        _probeFailure = l10n.channelNeedsAddressAndKey;
      });
      return;
    }
    final generation = _generation;
    final revision = _draft.modelSourceRevision;
    final channelId = widget.channelId;
    final credentials = _credentials;
    setState(() {
      _probing = true;
      _probe = null;
      _probeFailure = null;
    });
    try {
      final result = await ref
          .read(modelChannelActionsProvider)
          .test(
            channelId: credentials.channelId,
            protocol: endpoint.protocol,
            baseUrl: endpoint.url.text.trim(),
            key: credentials.key,
            model: _draft.models.firstOrNull ?? _draft.slotMap['default'],
            authHeader: _draft.authHeader,
            headers: _headers,
          );
      if (!_isCurrent(generation, revision, channelId)) return;
      result.ok ? Feel.finished() : Feel.thud();
      setState(() {
        _probing = false;
        _probe = result;
      });
    } on DshException catch (error) {
      if (_isCurrent(generation, revision, channelId)) {
        setState(() {
          _probing = false;
          _probeFailure = error.message;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(modelSelectionScopeProvider, (_, _) => setState(_retireSource));
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = DshColors.of(context);
    final models = _draft.models;
    final enabled = widget.enabled;
    final quiet = theme.textTheme.bodyMedium?.copyWith(color: colors.textTertiary);
    return SettingsSection(
      title: l10n.agentEndpointModels,
      children: [
        FormFieldGroup(
          children: [
            FormFieldBlock(
              label: l10n.agentEndpointModels,
              error: widget.modelError,
              helper: _listFailure != null
                  ? l10n.modelChannelModelsManual(_listFailure!)
                  : models.length > 1
                  ? l10n.modelChannelModelsDefaultHint
                  : l10n.channelModelsHint,
              trailing: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (models.isNotEmpty || _listed != null)
                    FormSmallButton(
                      label: l10n.modelChannelModelsChoose,
                      onPressed: enabled && !_listing ? () => unawaited(_choose()) : null,
                    ),
                  FormSmallButton(
                    key: const ValueKey('channel-models-fetch'),
                    label: _listing ? l10n.engineProviderFetchingModels : l10n.channelModelsFetch,
                    onPressed: enabled && !_listing ? () => unawaited(_list()) : null,
                  ),
                ],
              ),
              below: TextField(
                key: const ValueKey('channel-model-typed'),
                controller: _typed,
                enabled: enabled,
                style: AppType.mono(size: 14, color: theme.colorScheme.onSurface, height: 1.4),
                autocorrect: false,
                textInputAction: TextInputAction.done,
                onSubmitted: (_) => _addTyped(),
                decoration: InputDecoration(
                  hintText: l10n.channelModelTypeHint,
                  suffixIcon: IconButton(
                    tooltip: l10n.channelModelAdd,
                    icon: const Icon(AppIcons.add, size: 20),
                    onPressed: enabled ? _addTyped : null,
                  ),
                ),
              ),
              child: models.isEmpty
                  ? Padding(
                      padding: const EdgeInsets.symmetric(vertical: 4),
                      child: _listing
                          ? Row(
                              spacing: 10,
                              children: [
                                const AgentRowSpinner(),
                                Text(l10n.engineProviderFetchingModels, style: quiet),
                              ],
                            )
                          : Text(l10n.channelModelsEmpty, style: quiet),
                    )
                  : Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: [
                        for (final id in models)
                          CapsuleChoiceChip(
                            key: ValueKey('channel-model-$id'),
                            label: id,
                            selected: id == models.first,
                            onSelected: () {
                              if (!enabled || id == models.first) return;
                              _draft.edit(() => _draft.models = [id, ...models.where((each) => each != id)]);
                            },
                          ),
                      ],
                    ),
            ),
            FormFieldBlock(
              label: l10n.channelProbeTitle,
              trailing: FormSmallButton(
                key: const ValueKey('channel-probe'),
                label: l10n.channelProbeRun,
                onPressed: enabled && !_probing ? () => unawaited(_test()) : null,
              ),
              child: _probeLine(context),
            ),
          ],
        ),
      ],
    );
  }

  Widget _probeLine(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = DshColors.of(context);
    final (icon, color, text) = switch ((_probing, _probe, _probeFailure)) {
      (true, _, _) => (null, colors.textTertiary, l10n.channelProbing),
      (_, final result?, _) when result.ok => (AppIcons.success, colors.success, channelProbeLine(l10n, result)),
      (_, final result?, _) => (AppIcons.error, colors.danger, channelProbeLine(l10n, result)),
      (_, _, final failure?) => (AppIcons.error, colors.danger, failure),
      _ => (null, colors.textTertiary, l10n.channelProbeIdle),
    };
    return Semantics(
      liveRegion: true,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          spacing: 8,
          children: [
            if (_probing)
              const AgentRowSpinner()
            else if (icon != null)
              Padding(
                padding: const EdgeInsets.only(top: 1),
                child: Icon(icon, size: 18, color: color),
              ),
            Expanded(
              key: const ValueKey('channel-probe-line'),
              child: Text(text, style: theme.textTheme.bodyMedium?.copyWith(color: color)),
            ),
          ],
        ),
      ),
    );
  }
}
