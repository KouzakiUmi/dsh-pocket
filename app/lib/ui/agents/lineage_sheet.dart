// The header's 「N 个子代理」 sheet (DSH Web opens the
// same catalog as a dropdown under its session header).

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agents_state.dart';
import '../../state/sessions_state.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../chat/run_info.dart' show formatSpan;
import '../chat/widgets/live_clock.dart';
import '../features/native_feature_page.dart';
import '../common/app_sheet.dart';
import '../common/empty_view.dart';
import '../common/feature_tile.dart';
import '../common/sheet_title_bar.dart';
import 'agent_widgets.dart';

/// Horizontal space outside a native lineage row's text column (16 list inset +
/// 16*2 row padding + 12 text margin + 24 chevron + slack).
const double kLineageNativeTextInset = 92;

double _lineWidth(String text, double fontSize, TextScaler textScaler, TextDirection textDirection) {
  final painter = TextPainter(
    text: TextSpan(
      text: text,
      style: TextStyle(fontSize: fontSize),
    ),
    textDirection: textDirection,
    textScaler: textScaler,
    maxLines: 1,
  )..layout();
  final width = painter.width;
  painter.dispose();
  return width;
}

/// Fits a native row string on a single line (the default settings row allows
/// multi-line titles/details). Full facts travel in `semanticLabel` instead.
String fitLineageNativeLine(
  String text, {
  required double maxWidth,
  required double fontSize,
  required TextScaler textScaler,
  required TextDirection textDirection,
}) {
  if (_lineWidth(text, fontSize, textScaler, textDirection) <= maxWidth) return text;
  final chars = text.characters.toList();
  var lo = 1, hi = chars.length, best = 0;
  while (lo <= hi) {
    final mid = (lo + hi) >> 1;
    if (_lineWidth('${chars.take(mid).join()}…', fontSize, textScaler, textDirection) <= maxWidth) {
      best = mid;
      lo = mid + 1;
    } else {
      hi = mid - 1;
    }
  }
  return best == 0 ? chars.first : '${chars.take(best).join()}…';
}

/// One-line compact detail: status · mode · time · child count, then the short
/// model name. Reserves room for the model first so narrow rows never eat the
/// model name off the end of the line.
String fitLineageNativeDetail({
  required List<String> meta,
  required String? model,
  required double maxWidth,
  required double fontSize,
  required TextScaler textScaler,
  required TextDirection textDirection,
}) {
  String fit(String value, double budget) => fitLineageNativeLine(
    value,
    maxWidth: budget.clamp(1.0, maxWidth),
    fontSize: fontSize,
    textScaler: textScaler,
    textDirection: textDirection,
  );
  final metaText = meta.join(' · ');
  if (model == null || model.isEmpty) return fit(metaText, maxWidth);
  const sep = ' · ';
  final full = '$metaText$sep$model';
  if (_lineWidth(full, fontSize, textScaler, textDirection) <= maxWidth) return full;
  final modelBudget = _lineWidth(model, fontSize, textScaler, textDirection).clamp(maxWidth * 0.3, maxWidth * 0.6);
  final fittedModel = fit(model, modelBudget);
  final metaBudget =
      (maxWidth -
              _lineWidth(fittedModel, fontSize, textScaler, textDirection) -
              _lineWidth(sep, fontSize, textScaler, textDirection))
          .clamp(24.0, maxWidth);
  return '${fit(metaText, metaBudget)}$sep$fittedModel';
}

/// The lineage under [sessionId] as a sheet; a row opens that conversation.
Future<void> showLineageSheet(BuildContext context, {required String sessionId}) {
  // Fresh activity for the rows (the list hints refresh on status events).
  final container = ProviderScope.containerOf(context, listen: false);
  container.read(sessionsProvider.notifier).refresh().ignore();
  if (container.read(nativeActionsProvider)) {
    return Navigator.of(context).push<void>(MaterialPageRoute(builder: (_) => LineageSheet(sessionId: sessionId)));
  }
  return showAppSheet<void>(context, isScrollControlled: true, builder: (_) => LineageSheet(sessionId: sessionId));
}

class LineageSheet extends ConsumerWidget {
  const LineageSheet({super.key, required this.sessionId});

  final String sessionId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final nodes = ref.watch(subagentLineageProvider(sessionId));
    if (ref.watch(nativeActionsProvider)) {
      final client = ref.watch(activeConnectionProvider).value?.client;
      final owner = ref.watch(activeHostProvider);
      final since = nodes
          .expand((node) => node.flattened)
          .where((node) => node.running)
          .map((node) => node.timing?.activeSince)
          .whereType<DateTime>()
          .firstOrNull;
      return LiveElapsed(
        since: since,
        builder: (context, _) {
          final data = NativeSettingsData(l10n);
          final rows = <NativeRow>[];
          final scaler = MediaQuery.textScalerOf(context);
          final direction = Directionality.of(context);
          final maxTextWidth = (MediaQuery.sizeOf(context).width - kLineageNativeTextInset).clamp(64.0, 2000.0);
          void add(SubagentNode node, int depth) {
            final timing = node.timing;
            final start = timing?.activeSince;
            final time = node.running && start != null
                ? timing!.settled + LiveElapsed.elapsedSince(start, Duration.zero)
                : timing?.total;
            final cleanLabel = node.label.replaceAll(RegExp(r'\s+'), ' ').trim();
            final titlePrefix = depth > 0 ? '${'↳' * depth} ' : '';
            final meta = [
              node.state.label,
              subagentModeLabel(node.mode),
              if (time != null && time > Duration.zero) formatSpan(time),
              if (node.children.isNotEmpty) l10n.botsChildCount(node.children.length),
            ];
            final model = node.model;
            final shortModel = model == null ? null : compactSubagentModelName(model.model, provider: model.provider);
            final row = data.link(
              'child-${rows.length}',
              fitLineageNativeLine(
                '$titlePrefix$cleanLabel',
                maxWidth: maxTextWidth,
                fontSize: 15,
                textScaler: scaler,
                textDirection: direction,
              ),
              node.openable
                  ? () {
                      if (owner != ref.read(activeHostProvider) ||
                          !identical(client, ref.read(activeConnectionProvider).value?.client)) {
                        return;
                      }
                      selectSubagent(ref, node.address);
                      Navigator.of(context).pop();
                    }
                  : null,
              detail: fitLineageNativeDetail(
                meta: meta,
                model: shortModel,
                maxWidth: maxTextWidth,
                fontSize: 13,
                textScaler: scaler,
                textDirection: direction,
              ),
            );
            // Accessibility keeps the complete untruncated label and provider/model.
            row['semanticLabel'] = [
              '$titlePrefix$cleanLabel',
              ...meta,
              if (model != null) l10n.viewModelLabel('${model.provider} / ${model.model}'),
            ].join(' · ');
            rows.add(row);
            for (final child in node.children) {
              add(child, depth + 1);
            }
          }

          for (final node in nodes) {
            add(node, 0);
          }
          return NativeSettingsPage(
            title: nodes.isEmpty ? l10n.botsSubagents : lineageTitle(nodes),
            subtitle: lineageSubtitle(nodes),
            data: data,
            scope: (owner, client, sessionId, nodes),
            groups: [
              data.group('tree', '', rows.isEmpty ? [data.info('empty', l10n.botsNoSubagents, '')] : rows),
            ],
          );
        },
      );
    }
    final bottom = MediaQuery.paddingOf(context).bottom;
    return ConstrainedBox(
      constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.8),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SheetTitleBar(nodes.isEmpty ? l10n.botsSubagents : lineageTitle(nodes)),
          if (lineageSubtitle(nodes) != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(kSheetGutter, 0, kSheetGutter, 12),
              child: Align(
                alignment: Alignment.centerLeft,
                child: LineageSummary(nodes: nodes),
              ),
            ),
          Flexible(
            child: SingleChildScrollView(
              padding: EdgeInsets.only(bottom: bottom + 16),
              child: nodes.isEmpty
                  ? EmptyView(
                      art: FeatureTile(FeatureKind.subagents, size: FeatureTile.compact),
                      title: l10n.botsNoSubagents,
                      compact: true,
                    )
                  : SubagentTreeCard(
                      nodes: nodes,
                      margin: const EdgeInsets.symmetric(horizontal: kSheetGutter),
                      onOpen: (node) {
                        selectSubagent(ref, node.address);
                        Navigator.of(context).pop();
                      },
                    ),
            ),
          ),
        ],
      ),
    );
  }
}
