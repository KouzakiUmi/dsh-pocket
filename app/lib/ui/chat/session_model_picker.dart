import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';

import '../../l10n/l10n.dart';
import '../common/sheet_title_bar.dart';
import 'model_sheet.dart' show ModelCardGrid;
import 'native_model_list.dart';

/// Keep dismissal outside the scrollable catalog, even with the search
/// keyboard up or an Android list handling its own vertical gestures.
class SessionModelSheet extends StatelessWidget {
  const SessionModelSheet({super.key, required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) => SafeArea(
    top: false,
    child: Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SheetTitleBar(
            context.l10n.viewModelSelect,
            actions: [
              SheetIconButton(
                icon: Icons.close,
                tooltip: context.l10n.commonClose,
                onPressed: () => Navigator.of(context).maybePop(),
              ),
            ],
          ),
          Flexible(
            child: SingleChildScrollView(
              padding: const EdgeInsets.only(bottom: 20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                mainAxisSize: MainAxisSize.min,
                children: children,
              ),
            ),
          ),
        ],
      ),
    ),
  );
}

/// Shared by Hive and Agent conversations. Keys stay scoped to the open
/// sheet. Only display options cross the platform boundary.
class SessionModelPicker extends StatefulWidget {
  const SessionModelPicker({
    super.key,
    required this.models,
    required this.current,
    required this.onPick,
    this.keyPrefix = '',
  });

  final List<AgentOption> models;
  final String? current;
  final ValueChanged<String>? onPick;
  final String keyPrefix;

  @visibleForTesting
  static bool? debugUseNative;

  @override
  State<SessionModelPicker> createState() => _SessionModelPickerState();
}

class _SessionModelPickerState extends State<SessionModelPicker> {
  String _filter = '';
  bool _fallback = false;

  // Keep the same order in both renderers. Search only needs to change
  // which rows are visible, even when labels or descriptions are long.
  late List<AgentOption> _catalog = _uniqueModels();

  List<AgentOption> _uniqueModels() => <String, AgentOption>{
    for (final m in widget.models)
      if (m.id.trim().isNotEmpty) m.id: m,
  }.values.toList(growable: false);

  @override
  void didUpdateWidget(SessionModelPicker oldWidget) {
    super.didUpdateWidget(oldWidget);
    _catalog = _uniqueModels();
    if (widget.models.length <= 8) _filter = '';
  }

  @override
  Widget build(BuildContext context) {
    final searchable = widget.models.length > 8;
    final query = searchable ? _filter : '';
    final visible = [
      for (final (i, m) in _catalog.indexed)
        if (query.isEmpty || m.id.toLowerCase().contains(query) || m.label.toLowerCase().contains(query)) i,
    ];
    final useNative =
        !_fallback && NativeModelList.supported(context, platformOverride: SessionModelPicker.debugUseNative);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (searchable)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: TextField(
              decoration: InputDecoration(
                hintText: context.l10n.engineProviderSearchModels,
                prefixIcon: const Icon(Icons.search),
              ),
              onChanged: (text) => setState(() => _filter = text.trim().toLowerCase()),
            ),
          ),
        if (visible.isEmpty)
          Text(context.l10n.engineProviderNoMatchingModels)
        else if (useNative)
          NativeModelList(
            models: _catalog,
            visible: visible,
            current: widget.current,
            onPick: widget.onPick,
            onFailure: () {
              if (mounted) setState(() => _fallback = true);
            },
          )
        else
          ModelCardGrid<String>(
            entries: [
              for (final m in visible.map((i) => _catalog[i]))
                (
                  value: m.id,
                  key: ValueKey('${widget.keyPrefix}${m.id}'),
                  name: m.label,
                  description: (m.description?.trim().isEmpty ?? true) ? null : m.description,
                ),
            ],
            selected: widget.current == null ? null : ValueKey('${widget.keyPrefix}${widget.current}'),
            onPick: widget.onPick,
          ),
      ],
    );
  }
}
