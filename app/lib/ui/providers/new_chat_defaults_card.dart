import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/engine_settings_state.dart';
import '../../state/models_state.dart';
import '../common/list_page_row.dart';
import '../common/segmented_pill.dart';
import '../features/feature_widgets.dart';
import '../theme/app_icons.dart';
import 'new_chat_defaults_actions.dart';

/// Host settings only: changing these defaults never selects a model in the
/// conversation currently open behind the settings page.
class NewChatDefaultsCard extends ConsumerStatefulWidget {
  const NewChatDefaultsCard({super.key});

  @override
  ConsumerState<NewChatDefaultsCard> createState() => _NewChatDefaultsCardState();
}

class _NewChatDefaultsCardState extends ConsumerState<NewChatDefaultsCard> {
  bool _saving = false;
  String? _error;

  NewChatDefaultsActions _actions() => NewChatDefaultsActions(
    ref: ref,
    current: () => mounted,
    l10n: () => context.l10n,
    onSavingChanged: (value) {
      if (mounted) setState(() => _saving = value);
    },
    onErrorChanged: (value) {
      if (mounted) setState(() => _error = value);
    },
  );

  Future<void> _save(EngineSettings snapshot, ModelSelection selection, bool? remember) async {
    if (_saving) return;
    await _actions().save(snapshot, selection, remember);
  }

  Future<void> _pick(EngineSettings snapshot, ModelSelection? current, bool? remember) =>
      _actions().pick(context, snapshot, current, remember);

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final defaults = newChatDefaultsPresentation(ref, l10n, saving: _saving);
    return Padding(
      padding: const EdgeInsets.only(bottom: 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ListPageCard(
            title: defaults.remember ? l10n.engineNewChatDefaultsLast : l10n.engineNewChatDefaultsFixed,
            children: [
              if (defaults.modeSupported)
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
                  child: SegmentedPill<bool>(
                    height: 40,
                    segments: [
                      PillSegment(true, l10n.engineNewChatUseLast),
                      PillSegment(false, l10n.engineNewChatUseFixed),
                    ],
                    selected: defaults.remember,
                    onChanged: !defaults.modeEditable || defaults.selection == null
                        ? null
                        : (value) => _save(defaults.settings!, defaults.selection!, value),
                  ),
                ),
              ListPageRow(
                icon: AppIcons.model,
                title: defaults.description,
                titleMaxLines: 2,
                subtitle: _saving ? l10n.engineNewChatDefaultsSaving : defaults.reason,
                subtitleMaxLines: 2,
                trailing: defaults.settingsAsync.hasError || defaults.catalogAsync.hasError || _error != null
                    ? IconButton(
                        tooltip: l10n.commonRetry,
                        icon: const Icon(AppIcons.refresh),
                        onPressed: _saving
                            ? null
                            : () {
                                setState(() => _error = null);
                                ref.invalidate(engineSettingsProvider);
                                ref.invalidate(modelCatalogProvider);
                              },
                      )
                    : null,
                onTap: defaults.editable && defaults.catalog != null
                    ? () => _pick(
                        defaults.settings!,
                        defaults.selection,
                        defaults.modeSupported ? defaults.remember : null,
                      )
                    : null,
              ),
            ],
          ),
          FeatureNote(l10n.engineNewChatDefaultsHint),
          if (defaults.active && !defaults.modeSupported) FeatureNote(l10n.engineNewChatDefaultsLegacy),
          if (_error case final error?) FeatureNote(error),
        ],
      ),
    );
  }
}
