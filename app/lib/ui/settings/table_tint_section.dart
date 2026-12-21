import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/table_tint_state.dart';
import '../theme/app_icons.dart';
import '../theme/table_tint.dart';
import 'native_settings_list.dart';
import 'settings_widgets.dart';

extension on TableTint {
  String title(L10n l10n) => switch (this) {
    TableTint.follow => l10n.hubTableTintFollow,
    TableTint.fill => l10n.hubTableTintFill,
    TableTint.none => l10n.hubTableTintNone,
  };

  String detail(L10n l10n) => switch (this) {
    TableTint.follow => l10n.hubTableTintFollowHint,
    TableTint.fill => l10n.hubTableTintFillHint,
    TableTint.none => l10n.hubTableTintNoneHint,
  };

  Map<String, Object?> row(ThemeData theme, L10n l10n) {
    final fills = tableTintColors(theme, this);
    return {
      'id': name,
      'title': title(l10n),
      'detail': detail(l10n),
      'header': fills.header.toARGB32(),
      'stripe': fills.stripe?.toARGB32(),
    };
  }
}

class TableTintSection extends ConsumerWidget {
  const TableTintSection({super.key});

  static NativeSettingsPanel nativePanel(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final selected = ref.watch(tableTintProvider);
    return NativeSettingsPanel(
      name: 'table_tint',
      method: 'select',
      rows: [for (final tint in TableTint.values) tint.row(theme, l10n)],
      options: {'selected': selected.name},
      onAction: (id, _) {
        final tint = TableTint.values.asNameMap()[id];
        if (tint == null) return null;
        Feel.tap();
        return ref.read(tableTintProvider.notifier).set(tint);
      },
    );
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final selected = ref.watch(tableTintProvider);
    return SettingsSection(
      title: l10n.hubTableTint,
      spot: Spots.tableTint,
      children: [
        if (ref.watch(operatingSystemProvider) == 'android')
          NativeSettingsList(nativePanel(context, ref))
        else
          for (final tint in TableTint.values)
            Semantics(
              checked: tint == selected,
              inMutuallyExclusiveGroup: true,
              child: SettingsTile(
                key: ValueKey('table-tint-${tint.name}'),
                title: tint.title(l10n),
                subtitle: tint.detail(l10n),
                trailing: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    _TableTintPreview(tint: tint, selected: tint == selected),
                    const SizedBox(width: 10),
                    Icon(
                      tint == selected ? AppIcons.radioOn : AppIcons.radioOff,
                      size: 24,
                      color: tint == selected ? theme.colorScheme.primary : null,
                    ),
                  ],
                ),
                onTap: () => unawaited(ref.read(tableTintProvider.notifier).set(tint)),
              ),
            ),
      ],
    );
  }
}

/// 表格底色每档的迷你示意：两列三行，表头一档、隔行一档，和正文表格
/// 用同一套颜色，深浅主题都对得上。
class _TableTintPreview extends StatelessWidget {
  const _TableTintPreview({required this.tint, required this.selected});

  final TableTint tint;
  final bool selected;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final fills = tableTintColors(Theme.of(context), tint);
    return SizedBox(
      width: 58,
      height: 38,
      child: CustomPaint(
        painter: _TableTintPainter(
          header: fills.header,
          stripe: fills.stripe,
          line: colors.outlineVariant,
          border: selected ? colors.primary : colors.outlineVariant,
          borderWidth: selected ? 1.4 : 0.8,
        ),
      ),
    );
  }
}

class _TableTintPainter extends CustomPainter {
  const _TableTintPainter({
    required this.header,
    required this.stripe,
    required this.line,
    required this.border,
    required this.borderWidth,
  });

  final Color header;
  final Color? stripe;
  final Color line;
  final Color border;
  final double borderWidth;

  @override
  void paint(Canvas canvas, Size size) {
    final row = size.height / 3;
    final outline = RRect.fromRectAndRadius(Offset.zero & size, const Radius.circular(5));

    // 填充和网格都裁进圆角里，和修好之后的正文表格一个规矩。
    canvas.save();
    canvas.clipRRect(outline);
    final fill = Paint();
    if (header.a > 0) {
      canvas.drawRect(Rect.fromLTWH(0, 0, size.width, row), fill..color = header);
    }
    if (stripe != null) {
      canvas.drawRect(Rect.fromLTWH(0, row * 2, size.width, row), fill..color = stripe!);
    }
    final grid = Paint()
      ..color = line
      ..strokeWidth = 0.7
      ..style = PaintingStyle.stroke;
    canvas.drawPath(
      Path()
        ..moveTo(size.width / 2, 0)
        ..lineTo(size.width / 2, size.height)
        ..moveTo(0, row)
        ..lineTo(size.width, row)
        ..moveTo(0, row * 2)
        ..lineTo(size.width, row * 2),
      grid,
    );
    canvas.restore();

    canvas.drawRRect(
      outline,
      Paint()
        ..color = border
        ..strokeWidth = borderWidth
        ..style = PaintingStyle.stroke,
    );
  }

  @override
  bool shouldRepaint(_TableTintPainter old) =>
      old.header != header ||
      old.stripe != stripe ||
      old.line != line ||
      old.border != border ||
      old.borderWidth != borderWidth;
}
