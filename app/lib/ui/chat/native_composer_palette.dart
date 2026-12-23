import 'package:flutter/foundation.dart' show kIsWeb, mapEquals;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../state/android_features.dart';
import '../../state/settings_state.dart' show UiFontChoice;
import '../common/native_panel_host.dart';
import '../theme/app_icons.dart';
import '../theme/native_card_theme.dart';
import '../theme/semantic_colors.dart';
import '../theme/theme_style.dart';
import '../theme/typography.dart';
import 'composer_popover.dart';

bool usesAndroidPalette(WidgetRef ref) => !kIsWeb && ref.watch(operatingSystemProvider) == 'android';

/// The wire model contains presentation only. Command execution, file paths
/// and reference tokens stay with the draft that supplied the callbacks.
class ComposerPaletteRow {
  const ComposerPaletteRow(this.fields, {this.pick, this.drill});

  final Map<String, Object> fields;
  final VoidCallback? pick;
  final VoidCallback? drill;
}

class NativeComposerPalette extends StatefulWidget {
  const NativeComposerPalette({super.key, required this.rows, required this.scope, required this.isCurrent});

  final List<ComposerPaletteRow> rows;
  final Object scope;
  final bool Function() isCurrent;

  @override
  State<NativeComposerPalette> createState() => _NativeComposerPaletteState();
}

class _NativeComposerPaletteState extends State<NativeComposerPalette> {
  int _revision = 1;
  bool _consumed = false;
  bool _current = true;
  NativeThemeFont? _themeFont;
  Object? _corners;
  Map<String, Object>? _highlight;
  String? _family;
  Map<String, Object> _fontFields = const {};
  late List<Map<String, Object>> _fields = _snapshot();

  List<Map<String, Object>> _snapshot() => [for (final row in widget.rows) row.fields];

  void _retire() {
    _revision++;
    _consumed = false;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_current && current) _retire();
    _current = current;
  }

  @override
  void didUpdateWidget(NativeComposerPalette oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.scope == widget.scope &&
        _fields.length == widget.rows.length &&
        !widget.rows.indexed.any((entry) => !mapEquals(entry.$2.fields, _fields[entry.$1]))) {
      return;
    }
    _fields = _snapshot();
    _retire();
  }

  Future<void> _handle(MethodCall call) async {
    final args = call.arguments;
    if (!_current || _consumed || args is! Map || args['revision'] is! int || args['revision'] != _revision) return;
    final index = args['index'];
    if (index is! int || index < 0 || index >= widget.rows.length) return;
    final row = widget.rows[index];
    final action = switch (call.method) {
      'pick' => row.pick,
      'drill' => row.drill,
      _ => null,
    };
    if (action == null || !widget.isCurrent()) return;
    // AnimatedSwitcher keeps the outgoing view alive during its exit.
    _consumed = true;
    action();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final style = DshThemeStyle.of(context);
    final explicitUi = AppType.uiFont != UiFontChoice.followTheme;
    final font = explicitUi ? null : nativeThemeFont(style);
    // The selection is inset from the sheet, with no second stroke or rim.
    // Preserve map identity across streamed updates, just like the font below.
    final corners = style.pack == null ? null : (style.shapes.cornerStyle, style.composerRadius);
    if (_corners != corners) {
      _corners = corners;
      _highlight = null;
      if (corners != null) {
        final radius = (style.composerRadius - ComposerPopover.rowInset).clamp(0.0, 44.0);
        final card = nativeCardTheme(context, modelRadius: BorderRadius.circular(radius));
        if (card != null) _highlight = {...card.style, 'stroke': 0, 'rim': 0, 'width': 0.0};
      }
    }
    final family = explicitUi ? (AppType.sansFamily ?? 'system') : theme.textTheme.bodyMedium?.fontFamily;
    // NativePanel compares the model shallowly. Keep the nested font map
    // stable so an unrelated streaming update doesn't rebind the whole list.
    if (font != _themeFont || family != _family) {
      _themeFont = font;
      _family = family;
      _fontFields = nativeFontFields(font, family);
    }
    return ConstrainedBox(
      constraints: const BoxConstraints(maxHeight: 308),
      child: NativePanelHost(
        viewType: 'dsh/native/composer_palette',
        eagerGestures: true,
        autoResize: true,
        initialHeight: 48,
        errorKey: const ValueKey('native-composer-palette-error'),
        retryKey: const ValueKey('native-composer-palette-retry'),
        onRetry: () => setState(_retire),
        onAction: _handle,
        model: {
          'revision': _revision,
          'fg': colors.onSurface.toARGB32(),
          'muted': colors.onSurfaceVariant.toARGB32(),
          'subtle': DshColors.of(context).textTertiary.toARGB32(),
          'accent': colors.primary.toARGB32(),
          'enterIcon': AppIcons.enterKey.codePoint,
          'drillIcon': AppIcons.disclosure.codePoint,
          'cardStyle': ?_highlight,
          ..._fontFields,
          'rows': _fields,
        },
      ),
    );
  }
}
