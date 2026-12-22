import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show MethodCall;

import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import '../theme/theme.dart';
import 'native_panel_host.dart';

class NativeOptionRow {
  const NativeOptionRow(this.fields, {this.pick});

  final Map<String, Object?> fields;
  final VoidCallback? pick;
}

/// Repeatable selections. Only labels, presentation and coordinates cross the
/// channel. Scope also changes when the same labels refer to different data.
class NativeOptionList extends StatefulWidget {
  const NativeOptionList({super.key, required this.rows, required this.scope, required this.id});
  final String id;
  final Object scope;

  final List<NativeOptionRow> rows;

  @override
  State<NativeOptionList> createState() => _NativeOptionListState();
}

class _NativeOptionListState extends State<NativeOptionList> {
  int _revision = 0;
  Object? _scope;
  List<Map<String, Object?>> _fields = const [];

  Future<void> _handle(MethodCall call) async {
    final args = call.arguments;
    if (!mounted || ModalRoute.isCurrentOf(context) == false || call.method != 'pick' || args is! Map) return;
    if (args['revision'] != _revision) return;
    final index = args['index'];
    if (index is! int || index < 0 || index >= widget.rows.length) return;
    if (_fields[index]['kind'] != 'item') return;
    widget.rows[index].pick?.call();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final next = [for (final row in widget.rows) row.fields];
    if (_scope != widget.scope || !sameNativeField(_fields, next)) {
      _scope = widget.scope;
      _fields = next;
      _revision++;
    }
    return ConstrainedBox(
      constraints: const BoxConstraints(maxHeight: 308),
      child: NativePanelHost(
        viewType: 'dsh/native/composer_palette',
        eagerGestures: true,
        autoResize: true,
        initialHeight: 48,
        errorKey: ValueKey('native-${widget.id}-error'),
        retryKey: ValueKey('native-${widget.id}-retry'),
        onAction: _handle,
        model: {
          'revision': _revision,
          'fg': colors.onSurface.toARGB32(),
          'muted': colors.onSurfaceVariant.toARGB32(),
          'subtle': DshColors.of(context).textTertiary.toARGB32(),
          'accent': colors.primary.toARGB32(),
          'enterIcon': AppIcons.selected.codePoint,
          'drillIcon': AppIcons.disclosure.codePoint,
          ...nativeFontFields(nativeThemeFont(DshThemeStyle.of(context)), theme.textTheme.bodyMedium?.fontFamily),
          'rows': _fields,
        },
      ),
    );
  }
}
