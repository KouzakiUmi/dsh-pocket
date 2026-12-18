import 'dart:async';
import 'dart:io' show Platform;

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/l10n.dart';
import 'model_sheet.dart' show ModelCardGrid;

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
        (SessionModelPicker.debugUseNative ?? (!kIsWeb && Platform.isAndroid)) &&
        !_fallback &&
        MediaQuery.textScalerOf(context).scale(16) <= 22;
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
          _NativePicker(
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

class _NativePicker extends StatefulWidget {
  const _NativePicker({
    required this.models,
    required this.visible,
    required this.current,
    required this.onPick,
    required this.onFailure,
  });
  final List<AgentOption> models;
  final String? current;
  final ValueChanged<String>? onPick;
  final VoidCallback onFailure;
  final List<int> visible;
  @override
  State<_NativePicker> createState() => _NativePickerState();
}

class _NativePickerState extends State<_NativePicker> {
  static const _name = 'dsh/native/session_models';
  MethodChannel? _channel;
  Timer? _timeout;
  int _revision = 0;
  ColorScheme? _theme;
  // Only reuse an acknowledged catalog. A new view or overlapping render
  // gets a complete snapshot even if an earlier render is still in flight.
  List<AgentOption>? _acknowledged;

  @override
  void initState() {
    super.initState();
    _timeout = Timer(const Duration(seconds: 4), widget.onFailure);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final colors = Theme.of(context).colorScheme;
    if (_theme != colors) {
      _theme = colors;
      if (_channel != null) unawaited(_render());
    }
  }

  @override
  void didUpdateWidget(_NativePicker old) {
    super.didUpdateWidget(old);
    if (_channel != null &&
        (widget.current != old.current ||
            (widget.onPick == null) != (old.onPick == null) ||
            !listEquals(old.visible, widget.visible) ||
            !listEquals(old.models, widget.models))) {
      unawaited(_render());
    }
  }

  void _created(int id) {
    if (!mounted) return;
    _channel?.setMethodCallHandler(null);
    _acknowledged = null;
    _channel = MethodChannel('$_name/$id')
      ..setMethodCallHandler((call) async {
        final args = call.arguments;
        if (!mounted || call.method != 'pick' || args is! Map || args['revision'] != _revision) return;
        final choice = args['id'];
        if (choice is String && choice != widget.current && widget.visible.any((i) => widget.models[i].id == choice)) {
          widget.onPick?.call(choice);
        }
      });
    unawaited(_render());
  }

  Future<void> _render() async {
    final colors = _theme!;
    final revision = ++_revision;
    final models = widget.models;
    final reuse = listEquals(_acknowledged, models);
    _acknowledged = null;
    try {
      await _channel!
          .invokeMethod<void>('render', {
            'revision': revision,
            if (reuse)
              'baseRevision': revision - 1
            else
              'models': [
                for (final m in models) {'id': m.id, 'label': m.label, 'description': ?m.description},
              ],
            if (widget.visible.length != models.length) 'visible': Int32List.fromList(widget.visible),
            'current': widget.current,
            'enabled': widget.onPick != null,
            'colors': {
              'surface': colors.surface.toARGB32(),
              'primary': colors.primary.toARGB32(),
              'text': colors.onSurface.toARGB32(),
              'muted': colors.onSurfaceVariant.toARGB32(),
              'outline': colors.outlineVariant.toARGB32(),
            },
          })
          .timeout(const Duration(seconds: 4));
      if (!mounted || revision != _revision) return;
      _acknowledged = models;
      _timeout?.cancel();
    } on Object {
      if (mounted && revision == _revision) widget.onFailure();
    }
  }

  @override
  void dispose() {
    _timeout?.cancel();
    _channel?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => SizedBox(
    height: 68.0 * widget.visible.length.clamp(1, 5),
    child: AndroidView(
      viewType: _name,
      onPlatformViewCreated: _created,
      gestureRecognizers: widget.visible.length > 5
          ? const {Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new)}
          : const {},
    ),
  );
}
