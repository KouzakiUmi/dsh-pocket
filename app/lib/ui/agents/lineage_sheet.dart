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
              '$titlePrefix$cleanLabel',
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
              detail: [...meta, ?shortModel].join(' · '),
            );
            // Android knows the actual row width, typeface and accessibility scale.
            row['style'] = 'lineage';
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
