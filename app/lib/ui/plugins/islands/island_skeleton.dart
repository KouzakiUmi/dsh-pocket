import 'dart:async';

import 'package:flutter/material.dart';

import '../../../l10n/l10n.dart';

/// Page islands announce their progress. Small, inline panels keep the quiet bars.
class IslandSkeleton extends StatelessWidget {
  const IslandSkeleton({super.key, this.rows = 6, this.page = false});

  final int rows;
  final bool page;

  @override
  Widget build(BuildContext context) {
    if (page) return const _PageProgress();
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final fill = theme.colorScheme.onSurface.withValues(alpha: theme.brightness == Brightness.dark ? 0.08 : 0.06);
    Widget bar(double height, {double? width}) => Container(
      width: width,
      height: height,
      decoration: ShapeDecoration(color: fill, shape: const StadiumBorder()),
    );
    final rowsColumn = Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        for (var i = 0; i < rows; i++)
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      FractionallySizedBox(widthFactor: i.isEven ? 0.7 : 0.5, child: bar(14)),
                      const SizedBox(height: 10),
                      FractionallySizedBox(widthFactor: i.isEven ? 0.9 : 0.8, child: bar(10)),
                    ],
                  ),
                ),
                const SizedBox(width: 24),
                bar(22, width: 44),
              ],
            ),
          ),
      ],
    );
    // As many rows as fit: a box shorter than the skeleton clips it.
    return Semantics(
      label: l10n.pluginsLoading,
      child: LayoutBuilder(
        builder: (context, constraints) => constraints.hasBoundedHeight
            ? ClipRect(
                child: OverflowBox(
                  alignment: Alignment.topCenter,
                  minHeight: 0,
                  maxHeight: double.infinity,
                  child: rowsColumn,
                ),
              )
            : rowsColumn,
      ),
    );
  }
}

class _PageProgress extends StatefulWidget {
  const _PageProgress();

  @override
  State<_PageProgress> createState() => _PageProgressState();
}

class _PageProgressState extends State<_PageProgress> {
  late final Timer _slow;
  bool _waiting = false;

  @override
  void initState() {
    super.initState();
    _slow = Timer(const Duration(seconds: 5), () => setState(() => _waiting = true));
  }

  @override
  void dispose() {
    _slow.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    return Center(
      child: SingleChildScrollView(
        padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const SizedBox.square(dimension: 26, child: CircularProgressIndicator(strokeWidth: 2.5)),
            const SizedBox(height: 16),
            Semantics(
              liveRegion: true,
              child: Text(
                _waiting ? l10n.pluginsIslandWaiting : l10n.pluginsIslandOpening,
                style: Theme.of(context).textTheme.bodyMedium,
                textAlign: TextAlign.center,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
