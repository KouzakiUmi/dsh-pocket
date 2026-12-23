import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../state/android_features.dart';
import '../theme/native_card_theme.dart';
import 'native_panel_host.dart';

final nativeActionsProvider = Provider<bool>((ref) => !kIsWeb && ref.watch(operatingSystemProvider) == 'android');

class PanelAction {
  const PanelAction(
    this.label,
    this.onTap, {
    this.icon,
    this.onLongPress,
    this.hint,
    this.danger = false,
    this.selected = false,
    this.key,
    this.working = false,
  }) : info = false,
       meter = null;

  /// Read-only content, not a disabled button. A meter always has a spoken
  /// equivalent in the label or hint.
  const PanelAction.info(this.label, {this.hint, this.meter})
    : info = true,
      onTap = null,
      onLongPress = null,
      icon = null,
      danger = false,
      selected = false,
      key = null,
      working = false;

  final String label;
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;
  final IconData? icon;
  final String? hint;
  final bool danger;
  final bool selected;
  final Key? key;
  final bool working;
  final bool info;
  final (double, Color)? meter;

  Map<String, Object> get model => {
    'label': label,
    'hint': ?hint,
    'icon': ?icon?.codePoint,
    'enabled': onTap != null && !working,
    'danger': danger,
    if (info) 'info': true,
    'fraction': ?meter?.$1,
    'meterColor': ?meter?.$2.toARGB32(),
    if (selected) 'selected': true,
    if (onLongPress != null) 'longPress': true,
  };
}

class PanelActionGroup {
  const PanelActionGroup(this.rows, {this.title});
  final List<PanelAction> rows;
  final String? title;
}

/// One-shot menu by default. Only visible text, styling and
/// coordinates cross the channel. All operations stay with the owning route.
class NativeActionPanel extends StatefulWidget {
  const NativeActionPanel({
    super.key,
    this.title,
    this.detail,
    this.preview,
    this.groups = const [],
    this.busy = false,
    this.repeatable = false,
    this.canCancel = true,
    this.scope,
  });

  /// Opt into reusing an unchanged presentation across streamed updates. Include
  /// every target identity, even for rows with identical labels. Never sent to Android.
  final Object? scope;
  final String? title, detail, preview;
  final List<PanelActionGroup> groups;
  final bool busy;
  final bool repeatable;
  final bool canCancel;

  @override
  State<NativeActionPanel> createState() => _NativeActionPanelState();
}

class _NativeActionPanelState extends State<NativeActionPanel> {
  int _revision = 0;
  bool _picked = false;
  Object? _scope;
  Map<String, Object>? _model;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final groups = widget.groups.where((group) => group.rows.isNotEmpty).toList();
    final fields = <String, Object>{
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'danger': colors.error.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
      ...nativeCardFields(context, colors.surfaceContainerLow),
      'title': ?widget.title,
      'detail': ?widget.detail,
      'preview': ?widget.preview,
      'busy': widget.busy,
      'groups': [
        for (final group in groups)
          {
            'title': ?group.title,
            'rows': [for (final row in group.rows) row.model],
          },
      ],
    };
    final previous = _model;
    if (widget.scope == null ||
        !sameNativeField(widget.scope, _scope) ||
        previous == null ||
        previous.length != fields.length + 1 ||
        !fields.entries.every((e) => sameNativeField(previous[e.key], e.value))) {
      _scope = widget.scope;
      _model = fields..['revision'] = ++_revision;
    }
    final revision = _revision;
    return NativePanelHost(
      viewType: 'dsh/native/action_panel',
      initialHeight: widget.busy ? 88 : 160,
      autoResize: true,
      eagerGestures: true,
      retryKey: const ValueKey('native-action-retry'),
      onCancel: widget.busy || !widget.canCancel ? null : () => Navigator.of(context).maybePop(),
      model: _model!,
      onAction: (call) async {
        if (!mounted || revision != _revision || _picked || widget.busy || ModalRoute.isCurrentOf(context) == false) {
          return;
        }
        if (call.method != 'pick' && call.method != 'longPress') return;
        if (call.arguments case {'revision': int version, 'group': int group, 'index': int index}) {
          if (version != revision || group < 0 || group >= groups.length) return;
          final rows = groups[group].rows;
          if (index < 0 || index >= rows.length || rows[index].working) return;
          final tap = rows[index].onTap;
          if (tap == null) return;
          if (call.method == 'longPress') {
            rows[index].onLongPress?.call();
            return;
          }
          _picked = !widget.repeatable;
          tap();
        }
      },
    );
  }
}
