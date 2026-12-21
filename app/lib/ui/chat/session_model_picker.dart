import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';

import '../../l10n/l10n.dart';
import '../common/sheet_title_bar.dart';
import 'model_sheet.dart' show ModelCardGrid, ModelSearchField;
import 'model_search_index.dart';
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
    this.channel,
    this.agentCards = false,
  });

  final List<AgentOption> models;
  final String? current;
  final ValueChanged<String>? onPick;
  final String keyPrefix;
  final Widget? channel;
  final bool agentCards;

  @visibleForTesting
  static bool? debugUseNative;

  @override
  State<SessionModelPicker> createState() => _SessionModelPickerState();
}

class _SessionModelPickerState extends State<SessionModelPicker> {
  String _filter = '';
  final _controller = TextEditingController();

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _clear() {
    _controller.clear();
    setState(() => _filter = '');
  }

  late _ModelCatalog _catalog = _ModelCatalog(widget.models);

  @override
  void didUpdateWidget(SessionModelPicker oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.models, widget.models) && !_catalog.matches(widget.models)) {
      _catalog = _ModelCatalog(widget.models);
    }
    if (_catalog.models.length <= 8 && widget.channel == null && _filter.isNotEmpty) {
      _controller.clear();
      _filter = '';
    }
  }

  @override
  Widget build(BuildContext context) {
    final models = _catalog.models;
    final searchable = models.length > 8 || widget.channel != null;
    final visible = _catalog.search.visible(searchable ? _filter : '');
    final useNative = NativeModelList.supported(platformOverride: SessionModelPicker.debugUseNative);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (searchable)
          Padding(
            padding: const EdgeInsets.only(bottom: 10),
            child: LayoutBuilder(
              builder: (context, constraints) => Row(
                children: [
                  Expanded(
                    child: ModelSearchField(
                      controller: _controller,
                      query: _filter,
                      onChanged: (text) => setState(() => _filter = text),
                      onClear: _clear,
                    ),
                  ),
                  if (widget.channel case final channel?) ...[
                    const SizedBox(width: 8),
                    ConstrainedBox(
                      constraints: BoxConstraints(maxWidth: constraints.maxWidth * 0.43),
                      child: channel,
                    ),
                  ],
                ],
              ),
            ),
          ),
        if (visible.isEmpty)
          Text(context.l10n.engineProviderNoMatchingModels)
        else if (useNative)
          NativeModelList(
            layout: widget.agentCards ? ModelCardLayout.agent : ModelCardLayout.hive,
            models: models,
            visible: visible,
            current: widget.current,
            onPick: widget.onPick,
          )
        else
          ModelCardGrid<String>(
            layout: widget.agentCards ? ModelCardLayout.agent : ModelCardLayout.hive,
            entries: [
              for (final m in visible.map((i) => models[i]))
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

/// An equal RPC response may contain entirely new AgentOption instances.
/// Preserve the native catalog and the search index until a row changes.
/// Duplicate IDs keep their first entry to match NativeModelPicker and callers.
class _ModelCatalog {
  _ModelCatalog(List<AgentOption> options) : models = _normalize(options);

  static List<AgentOption> _normalize(List<AgentOption> options) {
    final seen = <String>{};
    final result = <AgentOption>[];
    for (final m in options) {
      if (m.id.trim().isEmpty || !seen.add(m.id)) continue;
      result.add(m);
    }
    return List.unmodifiable(result);
  }

  final List<AgentOption> models;
  late final search = ModelSearchIndex(models.length, (i) => (models[i].id, models[i].label));

  bool matches(List<AgentOption> options) {
    final seen = <String>{};
    var idx = 0;
    for (final b in options) {
      if (b.id.trim().isEmpty || !seen.add(b.id)) continue;
      if (idx >= models.length) return false;
      final a = models[idx++];
      if (!identical(a, b) && (a.id != b.id || a.label != b.label || a.description != b.description)) return false;
    }
    return idx == models.length;
  }
}
