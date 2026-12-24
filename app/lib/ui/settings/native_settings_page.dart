import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/native_card_theme.dart';
import '../theme/theme_style.dart';
import '../shell/page_frame.dart' show AppPageBackdrop;
import '../theme/backdrop.dart' show AppBackdrop;
import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../common/native_panel_host.dart';
import 'index/spot_anchor.dart';
import 'index/spots.dart';
import 'native_settings_list.dart';

typedef NativeRow = Map<String, Object?>;

/// One snapshot of translated labels, values and the operations they permit.
/// Only the serializable maps cross the channel.
class NativeSettingsData {
  NativeSettingsData(this.l10n);
  final L10n l10n;
  final panels = <String, NativeSettingsPanel>{};
  Map<String, String>? _filter;

  void filter(String hint, String query, ValueChanged<String> changed) {
    _filter = {'hint': hint, 'query': query, 'clear': l10n.commonClear};
    actions['filter-query'] = (value) {
      if (value is String) changed(value);
    };
  }

  final actions = <String, FutureOr<void> Function(Object?)>{};

  NativeRow panel(NativeSettingsPanel panel, String title, {SettingSpot? spot, String? footer}) {
    panels[panel.name] = panel;
    return {'id': panel.name, 'title': title, 'spot': ?spot?.id, 'footer': ?footer};
  }

  NativeRow group(String id, String title, List<NativeRow> rows, {SettingSpot? spot, String? footer}) => {
    'id': id,
    'title': title,
    'rows': rows,
    'spot': ?spot?.id,
    'footer': ?footer,
  };

  NativeRow info(String id, String title, String detail, {bool mono = false}) => {
    'id': id,
    'title': title,
    'detail': detail,
    'kind': 'info',
    'enabled': true,
    if (mono) 'mono': true,
  };

  NativeRow toggle(SettingSpot spot, String detail, bool value, Future<void> Function(bool)? set) =>
      switchRow(spot.id, spot.title(l10n), detail, value, set, spot);

  NativeRow switchRow(
    String id,
    String title,
    String detail,
    bool value,
    Future<void> Function(bool)? set, [
    SettingSpot? spot,
  ]) {
    if (set != null) {
      actions[id] = (next) async {
        if (next is! bool) return;
        Feel.toggle(next);
        await set(next);
      };
    }
    return {
      'id': id,
      'spot': ?spot?.id,
      'title': title,
      'detail': detail,
      'kind': 'toggle',
      'enabled': set != null,
      'value': value,
    };
  }

  NativeRow link(String id, String title, VoidCallback? open, {String? detail, SettingSpot? spot}) {
    if (open != null) {
      actions[id] = (value) {
        if (value != true) return;
        Feel.tap();
        open();
      };
    }
    return {'id': id, 'spot': ?spot?.id, 'title': title, 'detail': ?detail, 'kind': 'action', 'enabled': open != null};
  }
}

/// Shared route for a single Android settings viewport, including its app bar.
class NativeSettingsPage extends StatefulWidget {
  const NativeSettingsPage({
    super.key,
    required this.title,
    required this.data,
    required this.groups,
    this.scope,
    this.hub = false,
    this.subtitle,
    this.targetRow,
    this.observeRow,
    this.onRowVisible,
    this.onCancel,
  }) : assert((observeRow == null) == (onRowVisible == null));
  final String title;
  final NativeSettingsData data;
  final List<NativeRow> groups;
  final Object? scope;
  final bool hub;
  final String? subtitle;

  /// A validation error can be above the current scroll position.
  final String? targetRow;
  final String? observeRow;
  final VoidCallback? onRowVisible;
  final VoidCallback? onCancel;

  @override
  State<NativeSettingsPage> createState() => _NativeSettingsPageState();
}

class _NativeSettingsPageState extends State<NativeSettingsPage> {
  final _sequences = <String, NativePanelSequence>{};
  int _epoch = 1;
  bool _current = true;

  @override
  void didUpdateWidget(NativeSettingsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.scope != oldWidget.scope || widget.observeRow != oldWidget.observeRow) {
      _reset();
    } else {
      for (final name in oldWidget.data.panels.keys) {
        if (!widget.data.panels.containsKey(name)) _sequences[name]?.reset();
      }
    }
  }

  void _reset() {
    _epoch++;
    for (final sequence in _sequences.values) {
      sequence.reset();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_current && current) _reset();
    _current = current;
  }

  Future<void> _handle(MethodCall call) async {
    final args = call.arguments;
    if (!mounted || !_current || ModalRoute.of(context)?.isCurrent != true || args is! Map) return;
    final panel = widget.data.panels[args['panel']];
    if (panel != null) {
      final accepted = _sequences[panel.name]!.accept(panel, call);
      if (accepted != null) {
        if (mounted) setState(() {});
        await accepted;
      }
      return;
    }
    if (args.containsKey('panel') || args['viewEpoch'] is! int || args['viewEpoch'] != _epoch) return;
    if (call.method == 'visible') {
      final id = widget.observeRow;
      if (id != null &&
          args['id'] == id &&
          widget.groups.any((group) {
            final rows = group['rows'];
            return rows is List && rows.any((row) => row is Map && row['id'] == id);
          })) {
        widget.onRowVisible?.call();
      }
    } else if (call.method == 'back') {
      await Navigator.of(context).maybePop();
    } else if (call.method == 'row') {
      await widget.data.actions[args['id']]?.call(args['value']);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final groups = [
      for (final group in widget.groups)
        if (widget.data.panels[group['id']] case final panel?)
          {...group, 'panel': _sequences.putIfAbsent(panel.name, NativePanelSequence.new).render(panel, colors)}
        else
          group,
    ];
    return NativeSettingsScaffold(
      body: SafeArea(
        child: NativePanelHost(
          viewType: 'dsh/native/settings_page',
          eagerGestures: true,
          errorKey: const ValueKey('native-settings-page-error'),
          retryKey: const ValueKey('native-settings-page-retry'),
          errorMessage: l.commonFailedTryAgain,
          onRetry: () => setState(_reset),
          onCancel: widget.onCancel,
          onAction: _handle,
          model: {
            'viewEpoch': _epoch,
            if (widget.hub) 'hub': true,
            'title': widget.title,
            'subtitle': ?widget.subtitle,
            'filter': ?widget.data._filter,
            'observeRow': ?widget.observeRow,
            'backLabel': l.commonBack,
            'target': ?(widget.targetRow ?? SpotFocus.maybeOf(context)?.target),
            'bg': colors.surface.toARGB32(),
            ...nativeCardFields(context, colors.surfaceContainerLow),
            'fg': colors.onSurface.toARGB32(),
            'muted': colors.onSurfaceVariant.toARGB32(),
            'accent': colors.primary.toARGB32(),
            'divider': colors.outlineVariant.toARGB32(),
            'groups': groups,
          },
        ),
      ),
    );
  }
}

/// Native pages own their scroll view and toolbar. Flutter owns the same
/// full-window picture, texture and glow layer as the other settings pages.
class NativeSettingsScaffold extends StatelessWidget {
  const NativeSettingsScaffold({super.key, required this.body});
  final Widget body;

  @override
  Widget build(BuildContext context) {
    final packed = DshThemeStyle.of(context).pack != null;
    final custom = AppPageBackdrop.maybeOf(context);
    const canvas = SizedBox.expand();
    return Stack(
      fit: StackFit.expand,
      children: [
        if (packed) custom?.call(context, canvas) ?? const AppBackdrop(child: canvas),
        Scaffold(backgroundColor: packed ? Colors.transparent : null, body: body),
      ],
    );
  }
}
