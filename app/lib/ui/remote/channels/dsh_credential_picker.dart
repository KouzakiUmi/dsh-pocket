// Two-step credential reference & endpoint picker and explicit import
// confirmation for importing a Host DSH credential identifier into a model
// channel. Only credential identifiers (`ref` / `names`) cross this UI; no real
// credential values are ever read, accepted or held here.

import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';
import '../../../state/model_channel_presets.dart';
import '../../common/app_dialog.dart';
import '../../common/app_sheet.dart';
import '../../common/empty_view.dart';
import '../../common/list_page_row.dart';
import '../../common/sheet_title_bar.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';

/// Prompts the user to search and pick a DSH credential identifier from [names],
/// then choose a service from [channelPresets] (showing full API endpoints) or
/// custom (`preset: null`). Returns `null` if cancelled or [names] is empty.
Future<({String ref, ChannelPreset? preset})?> pickDshCredential(
  BuildContext context,
  List<String> names,
) {
  final refs = <String>[];
  final seen = <String>{};
  for (final name in names) {
    if (name.isNotEmpty && seen.add(name)) refs.add(name);
  }
  return showAppSheet<({String ref, ChannelPreset? preset})>(
    context,
    isScrollControlled: true,
    dismissal: SheetDismissal.button,
    builder: (_) => _DshCredentialPickerSheet(refs: refs),
  );
}

/// Asks for explicit user confirmation before copying [ref] into the channel,
/// listing [ref], all target API [endpoints], and all selected [agents].
Future<bool> confirmDshCredential(
  BuildContext context, {
  required String ref,
  required Map<String, String> endpoints,
  required List<String> agents,
  void Function(ModalRoute<dynamic>?)? onRoute,
}) async {
  final ok = await showAppDialog<bool>(
    context: context,
    builder: (dialog) {
      onRoute?.call(ModalRoute.of(dialog));
      return _ConfirmDshCredentialDialog(ref: ref, endpoints: endpoints, agents: agents);
    },
  );
  return ok ?? false;
}

String _formatEndpoints(L10n l10n, Map<String, String> endpoints) {
  if (endpoints.isEmpty) return '—';
  return [
    for (final entry in endpoints.entries)
      '${channelProtocolLabel(entry.key)}: ${entry.value.isEmpty ? l10n.dshCredentialGeminiDefault : entry.value}',
  ].join('\n');
}

class _DshCredentialPickerSheet extends StatefulWidget {
  const _DshCredentialPickerSheet({required this.refs});

  final List<String> refs;

  @override
  State<_DshCredentialPickerSheet> createState() => _DshCredentialPickerSheetState();
}

class _DshCredentialPickerSheetState extends State<_DshCredentialPickerSheet> {
  final _search = TextEditingController();
  String? _selectedRef;

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  List<String> get _filteredRefs {
    final query = _search.text.trim().toLowerCase();
    if (query.isEmpty) return widget.refs;
    return [
      for (final ref in widget.refs)
        if (ref.toLowerCase().contains(query)) ref,
    ];
  }

  void _close() => Navigator.of(context).pop();

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final maxSheetHeight = MediaQuery.sizeOf(context).height * 0.82;
    final keyboardInset = MediaQuery.viewInsetsOf(context).bottom;

    return SafeArea(
      top: false,
      child: Padding(
        padding: EdgeInsets.only(bottom: keyboardInset),
        child: ConstrainedBox(
          constraints: BoxConstraints(maxHeight: maxSheetHeight),
          child: widget.refs.isEmpty
              ? Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    SheetTitleBar(l10n.dshCredentialImport),
                    EmptyView(
                      key: const ValueKey('dsh-credential-empty'),
                      icon: AppIcons.lock,
                      title: l10n.dshCredentialImport,
                      message: l10n.dshCredentialEmpty,
                      compact: true,
                      actionLabel: l10n.commonClose,
                      onAction: _close,
                    ),
                    const SizedBox(height: 12),
                  ],
                )
              : _selectedRef == null
              ? _buildRefStep(context, l10n)
              : _buildPresetStep(context, l10n, _selectedRef!),
        ),
      ),
    );
  }

  Widget _buildRefStep(BuildContext context, L10n l10n) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final matches = _filteredRefs;
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SheetTitleBar(l10n.dshCredentialImport),
        Padding(
          padding: const EdgeInsets.fromLTRB(kSheetGutter, 4, kSheetGutter, 8),
          child: TextField(
            key: const ValueKey('dsh-credential-search'),
            controller: _search,
            autocorrect: false,
            textInputAction: TextInputAction.search,
            onChanged: (_) => setState(() {}),
            decoration: InputDecoration(
              hintText: l10n.dshCredentialSearchHint,
              prefixIcon: const Icon(AppIcons.search, size: 18),
              suffixIcon: _search.text.isEmpty
                  ? null
                  : IconButton(
                      key: const ValueKey('dsh-credential-search-clear'),
                      tooltip: l10n.commonClear,
                      icon: const Icon(AppIcons.close, size: 18),
                      onPressed: () {
                        _search.clear();
                        setState(() {});
                      },
                    ),
            ),
          ),
        ),
        Flexible(
          child: SingleChildScrollView(
            padding: const EdgeInsets.only(bottom: 16),
            child: matches.isEmpty
                ? Padding(
                    padding: const EdgeInsets.fromLTRB(kSheetGutter, 20, kSheetGutter, 20),
                    child: Text(
                      l10n.dshCredentialNoMatches,
                      key: const ValueKey('dsh-credential-no-matches'),
                      textAlign: TextAlign.center,
                      style: theme.textTheme.bodyMedium?.copyWith(color: scheme.onSurfaceVariant),
                    ),
                  )
                : SheetGroup(
                    title: l10n.dshCredentialStepRef,
                    children: [
                      for (final ref in matches)
                        ListPageRow(
                          key: ValueKey('dsh-credential-ref-$ref'),
                          icon: AppIcons.lock,
                          title: ref,
                          titleStyle: AppType.mono(size: 15, color: scheme.onSurface),
                          chevron: true,
                          onTap: () => setState(() => _selectedRef = ref),
                        ),
                    ],
                  ),
          ),
        ),
      ],
    );
  }

  Widget _buildPresetStep(BuildContext context, L10n l10n, String ref) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final slack = (44.0 - SheetTitleBar.keySize) / 2;
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: EdgeInsets.fromLTRB(kSheetGutter - slack, 0, kSheetGutter - slack, 8),
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 44),
            child: Row(
              children: [
                SheetIconButton(
                  key: const ValueKey('dsh-credential-back'),
                  icon: AppIcons.back,
                  tooltip: l10n.commonBack,
                  onPressed: () => setState(() => _selectedRef = null),
                ),
                const SizedBox(width: 4),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        l10n.dshCredentialImport,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: theme.textTheme.titleLarge,
                      ),
                      Text(
                        ref,
                        key: const ValueKey('dsh-credential-picked-ref'),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: AppType.monoSmall(color: scheme.onSurfaceVariant),
                      ),
                    ],
                  ),
                ),
                SheetIconButton(
                  key: const ValueKey('dsh-credential-close'),
                  icon: AppIcons.close,
                  tooltip: l10n.commonClose,
                  onPressed: _close,
                ),
              ],
            ),
          ),
        ),
        Flexible(
          child: SingleChildScrollView(
            padding: const EdgeInsets.only(bottom: 16),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SheetGroup(
                  title: l10n.dshCredentialStepService,
                  children: [
                    for (final preset in channelPresets)
                      ListPageRow(
                        key: ValueKey('dsh-credential-preset-${preset.id}'),
                        title: preset.name,
                        subtitle: _formatEndpoints(l10n, preset.endpoints),
                        subtitleMaxLines: preset.endpoints.length + 1,
                        chevron: true,
                        onTap: () => Navigator.of(context).pop((ref: ref, preset: preset)),
                      ),
                  ],
                ),
                SheetGroup(
                  children: [
                    ListPageRow(
                      key: const ValueKey('dsh-credential-preset-custom'),
                      title: l10n.agentApiKeyCustom,
                      subtitle: l10n.dshCredentialCustomEndpoint,
                      subtitleMaxLines: 2,
                      chevron: true,
                      onTap: () => Navigator.of(context).pop((ref: ref, preset: null)),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

class _ConfirmDshCredentialDialog extends StatelessWidget {
  const _ConfirmDshCredentialDialog({
    required this.ref,
    required this.endpoints,
    required this.agents,
  });

  final String ref;
  final Map<String, String> endpoints;
  final List<String> agents;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final colors = DshColors.of(context);
    final labelStyle = theme.textTheme.labelMedium?.copyWith(color: colors.textTertiary);

    Widget detailBlock({
      Key? valueKey,
      required String label,
      required String value,
      bool mono = false,
    }) => Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(label, style: labelStyle),
        const SizedBox(height: 4),
        Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerHighest.withValues(alpha: 0.55),
            borderRadius: BorderRadius.circular(AppShape.sm),
          ),
          child: Text(
            value,
            key: valueKey,
            style: mono ? AppType.monoSmall(color: scheme.onSurface) : theme.textTheme.bodyMedium,
          ),
        ),
      ],
    );

    return AlertDialog(
      key: const ValueKey('dsh-credential-confirm-dialog'),
      title: Text(l10n.dshCredentialConfirmTitle),
      content: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 420),
        child: SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(l10n.dshCredentialConfirmBody, style: theme.textTheme.bodyMedium),
              const SizedBox(height: 12),
              detailBlock(
                valueKey: const ValueKey('dsh-credential-confirm-ref'),
                label: l10n.dshCredentialRefLabel,
                value: ref,
                mono: true,
              ),
              const SizedBox(height: 10),
              detailBlock(
                valueKey: const ValueKey('dsh-credential-confirm-endpoints'),
                label: l10n.channelEndpoints,
                value: _formatEndpoints(l10n, endpoints),
                mono: true,
              ),
              const SizedBox(height: 10),
              detailBlock(
                valueKey: const ValueKey('dsh-credential-confirm-agents'),
                label: l10n.dshCredentialAgentsLabel,
                value: agents.isEmpty ? '—' : agents.join('\n'),
              ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('dsh-credential-confirm-cancel'),
          onPressed: () => Navigator.of(context).pop(false),
          child: Text(l10n.commonCancel),
        ),
        FilledButton(
          key: const ValueKey('dsh-credential-confirm-ok'),
          onPressed: () => Navigator.of(context).pop(true),
          child: Text(l10n.commonConfirm),
        ),
      ],
    );
  }
}
