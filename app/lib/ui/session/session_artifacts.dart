// Every file a session delivered or generated, on the 对话详情 「文件」 tab and its own
// page (the chat shows them turn by turn).

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/artifact_files.dart';
import '../../state/artifacts.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../chat/artifact_preview.dart';
import '../chat/widgets/artifact_card.dart';
import '../chat/widgets/change_card.dart' show copyPath;
import '../common/empty_view.dart';
import '../common/list_page_row.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../share/share_entry.dart' show shareArtifact;
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'workspace_files.dart' show formatBytes;

/// Newest first, each path once (its latest turn).
List<Artifact> latestArtifacts(List<TurnArtifacts> groups) {
  final seen = <String>{};
  return [
    for (final group in groups.reversed)
      for (final file in group.files)
        if (seen.add(file.path)) file,
  ];
}

/// The block atop the 「文件」 tab: the latest few delivered files, and the way
/// to the full list. Takes no room while the conversation has delivered none.
class SessionArtifactsSection extends ConsumerWidget {
  const SessionArtifactsSection({super.key, required this.sessionId});

  final String sessionId;

  static const shownCount = 3;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final groups = ref.watch(sessionArtifactsProvider(sessionId));
    final files = latestArtifacts(groups);
    if (files.isEmpty) return const SizedBox.shrink();
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dsh = DshColors.of(context);
    final shown = files.take(shownCount).toList();

    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
      child: GlassSurface(
        tier: GlassTier.card,
        borderRadius: AppShape.radiusLg,
        child: Material(
          type: MaterialType.transparency,
          clipBehavior: Clip.antiAlias,
          shape: const RoundedSuperellipseBorder(borderRadius: AppShape.radiusLg),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            children: [
              Semantics(
                button: true,
                label: l10n.featuresArtifactsSemantic(files.length),
                excludeSemantics: true,
                child: InkWell(
                  onTap: () => Navigator.of(context).push(SessionArtifactsPage.route(sessionId)),
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
                    child: Row(
                      children: [
                        Icon(AppIcons.artifacts, size: 16, color: colors.onSurfaceVariant),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            l10n.featuresArtifactsTitle,
                            style: theme.textTheme.titleSmall?.copyWith(fontSize: 14, height: 1.3),
                          ),
                        ),
                        Text(
                          files.length > shownCount
                              ? l10n.featuresArtifactsAllCount(files.length)
                              : l10n.featuresArtifactsCount(files.length),
                          style: theme.textTheme.bodySmall?.copyWith(color: dsh.textTertiary),
                        ),
                        Icon(AppIcons.disclosure, size: 18, color: dsh.textTertiary),
                      ],
                    ),
                  ),
                ),
              ),
              for (final file in shown) ArtifactTile(key: ValueKey(file.path), sessionId: sessionId, artifact: file),
              const SizedBox(height: 4),
            ],
          ),
        ),
      ),
    );
  }
}

/// Every file the conversation delivered, grouped by round, newest first.
class SessionArtifactsPage extends ConsumerWidget {
  const SessionArtifactsPage({super.key, required this.sessionId});

  final String sessionId;

  static Route<void> route(String sessionId) =>
      MaterialPageRoute<void>(builder: (_) => SessionArtifactsPage(sessionId: sessionId));

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (ref.watch(nativeActionsProvider)) {
      final connection = ref.watch(activeConnectionProvider).value;
      return _NativeSessionArtifactsPage(
        // Host identity owns every row, note and in-flight operation on this page.
        key: ValueKey((sessionId, ref.watch(activeHostProvider), connection?.client)),
        sessionId: sessionId,
      );
    }
    final l10n = context.l10n;
    final groups = ref.watch(sessionArtifactsProvider(sessionId));
    final total = latestArtifacts(groups).length;
    final theme = Theme.of(context);
    return AppPage(
      title: l10n.featuresArtifactsTitle,
      subtitle: Text(
        total == 0 ? l10n.featuresArtifactsNoFiles : l10n.featuresArtifactsTotal(total),
        style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant),
      ),
      slivers: [
        if (groups.isEmpty)
          SliverToBoxAdapter(
            child: EmptyView(
              icon: AppIcons.artifacts,
              title: l10n.featuresArtifactsEmpty,
              message: l10n.featuresArtifactsEmptyHint,
              padding: const EdgeInsets.fromLTRB(32, 24, 32, 24),
            ),
          ),
        SliverList.list(
          children: [
            for (final (i, group) in groups.reversed.indexed)
              ListPageCard(
                margin: EdgeInsets.fromLTRB(16, i == 0 ? 0 : 24, 16, 0),
                title: group.delivered
                    ? l10n.featuresArtifactsDeliveredTurn(group.turn)
                    : l10n.featuresArtifactsGeneratedTurn(group.turn),
                children: [
                  for (final file in group.files)
                    ArtifactTile(
                      key: ValueKey('${group.endSeq}:${file.path}'),
                      sessionId: sessionId,
                      artifact: file.withImageSnapshot(),
                      dense: true,
                    ),
                ],
              ),
          ],
        ),
      ],
    );
  }
}

enum _NativeArtifactBusy { fetching, opening, saving, sharing, copying }

class _NativeArtifactEntry {
  _NativeArtifactEntry(this.path);

  final String path;
  _NativeArtifactBusy? busy;
  double? progress;
  String? note;
  bool failed = false;
  int token = 0;
  Timer? clearNote;

  void reset() {
    clearNote?.cancel();
    busy = null;
    progress = null;
    note = null;
    failed = false;
  }
}

/// Android owns the full delivered-files surface. Previews, share sheets and
/// file materialization stay in Dart and are entered from native rows.
class _NativeSessionArtifactsPage extends ConsumerStatefulWidget {
  const _NativeSessionArtifactsPage({super.key, required this.sessionId});

  final String sessionId;

  @override
  ConsumerState<_NativeSessionArtifactsPage> createState() => _NativeSessionArtifactsPageState();
}

class _NativeSessionArtifactsPageState extends ConsumerState<_NativeSessionArtifactsPage> {
  final _entries = <String, _NativeArtifactEntry>{};

  @override
  void dispose() {
    for (final entry in _entries.values) {
      entry.clearNote?.cancel();
    }
    super.dispose();
  }

  bool _sameHost(Object? owner) => mounted && identical(ref.read(activeConnectionProvider).value?.client, owner);

  _NativeArtifactEntry _entry(String id, String path) {
    final previous = _entries[id];
    if (previous?.path == path) return previous!;
    previous?.clearNote?.cancel();
    return _entries[id] = _NativeArtifactEntry(path);
  }

  Future<void> _run(
    String id,
    _NativeArtifactEntry entry,
    Object? owner,
    _NativeArtifactBusy busy,
    Future<String?> Function(ArtifactFiles files, void Function(double?) onProgress) action,
  ) async {
    if (entry.busy != null || !_sameHost(owner) || _entries[id] != entry) return;
    final token = ++entry.token;
    entry.clearNote?.cancel();
    setState(() {
      entry.busy = busy;
      entry.progress = null;
      entry.note = null;
      entry.failed = false;
    });
    try {
      final note = await action(ref.read(artifactFilesProvider), (progress) {
        if (!_sameHost(owner) || _entries[id] != entry || token != entry.token) return;
        setState(() {
          if (busy == _NativeArtifactBusy.saving) entry.busy = _NativeArtifactBusy.fetching;
          entry.progress = progress;
        });
      });
      if (!_sameHost(owner) || _entries[id] != entry || token != entry.token) return;
      setState(() => entry.reset());
      if (note == null) return;
      Feel.finished();
      setState(() {
        entry.note = note;
        entry.failed = false;
      });
      entry.clearNote = Timer(const Duration(seconds: 5), () {
        if (!mounted || token != entry.token) return;
        setState(() => entry.note = null);
      });
    } catch (e) {
      if (!_sameHost(owner) || _entries[id] != entry || token != entry.token) return;
      // Errors stay visible until a retry succeeds or the page is replaced.
      setState(() {
        entry.reset();
        entry.note = artifactErrorText(e);
        entry.failed = true;
      });
    }
  }

  Future<void> _preview(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) async {
    if (entry.busy != null || !_sameHost(owner) || _entries[id] != entry) return;
    final files = ref.read(artifactFilesProvider);
    if (artifactPreviewable(artifact, officeToPdf: files.canConvertOffice)) {
      await openPreview(context, ArtifactPreviewPage(sessionId: widget.sessionId, artifact: artifact));
    } else {
      await _open(id, artifact, entry, owner);
    }
  }

  Future<void> _open(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) =>
      _run(id, entry, owner, _NativeArtifactBusy.opening, (files, onProgress) async {
        await files.open(widget.sessionId, artifact, onProgress: onProgress);
        return null;
      });

  Future<void> _openWith(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) =>
      _run(id, entry, owner, _NativeArtifactBusy.opening, (files, onProgress) async {
        await files.open(widget.sessionId, artifact, chooser: true, onProgress: onProgress);
        return null;
      });

  Future<void> _save(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) =>
      _run(id, entry, owner, _NativeArtifactBusy.saving, (files, onProgress) async {
        final l10n = context.l10n;
        try {
          final where = await files.saveToDownloads(widget.sessionId, artifact, onProgress: onProgress);
          if (savedInChosenPlace(where)) return l10n.harmonySaved;
          return where.startsWith('Download/')
              ? l10n.chatSavedToDownloadsPath(where.substring('Download/'.length))
              : l10n.chatSavedToPath(where);
        } catch (e) {
          if (saveWindowDismissed(e)) return null;
          rethrow;
        }
      });

  Future<void> _share(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) =>
      _run(id, entry, owner, _NativeArtifactBusy.sharing, (files, onProgress) async {
        await shareArtifact(context, sessionId: widget.sessionId, artifact: artifact);
        return null;
      });

  Future<void> _copy(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) =>
      _run(id, entry, owner, _NativeArtifactBusy.copying, (files, onProgress) async {
        await copyPath(context, artifact.path);
        return null;
      });

  Future<void> _menu(String id, Artifact artifact, _NativeArtifactEntry entry, Object? owner) async {
    if (entry.busy != null || !_sameHost(owner) || _entries[id] != entry) return;
    final files = ref.read(artifactFilesProvider);
    final action = await showArtifactMenu(
      context,
      artifact: artifact,
      canFetch: files.canFetch,
      officeToPdf: files.canConvertOffice,
    );
    if (!_sameHost(owner) || _entries[id] != entry) return;
    switch (action) {
      case null:
        break;
      case ArtifactAction.preview:
        await _preview(id, artifact, entry, owner);
      case ArtifactAction.open:
        await _open(id, artifact, entry, owner);
      case ArtifactAction.openWith:
        await _openWith(id, artifact, entry, owner);
      case ArtifactAction.share:
        await _share(id, artifact, entry, owner);
      case ArtifactAction.save:
        await _save(id, artifact, entry, owner);
      case ArtifactAction.copyPath:
        await _copy(id, artifact, entry, owner);
    }
  }

  String _detail(BuildContext context, Artifact artifact, _NativeArtifactEntry entry) {
    final l10n = context.l10n;
    final entryNote = entry.note;
    if (entryNote != null) return entryNote;
    if (entry.busy case final busy?) {
      if (busy == _NativeArtifactBusy.saving) return l10n.chatSavingToDownloads;
      if (busy == _NativeArtifactBusy.fetching) {
        final percent = entry.progress;
        return percent == null || percent <= 0
            ? l10n.chatDownloading
            : l10n.chatDownloadingPercent((percent * 100).round());
      }
      return switch (busy) {
        _NativeArtifactBusy.opening => l10n.chatOpening,
        _NativeArtifactBusy.sharing => l10n.commonShare,
        _NativeArtifactBusy.copying => l10n.chatCopyPath,
        _ => artifact.description ?? artifact.mimeType.toUpperCase(),
      };
    }
    final description =
        artifact.description ??
        [artifact.typeLabel, if (artifact.bytes case final bytes?) formatBytes(bytes)].join(' · ');
    return description;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final connection = ref.watch(activeConnectionProvider).value;
    final owner = connection?.client;
    final groups = ref.watch(sessionArtifactsProvider(widget.sessionId));
    final total = latestArtifacts(groups).length;
    final data = NativeSettingsData(l10n);
    final currentIds = <String>{};
    final rows = <NativeRow>[];

    for (final group in groups.reversed) {
      final groupRows = <NativeRow>[];
      for (final (index, artifact) in group.files.indexed) {
        final id = 'artifact-${group.endSeq}-$index';
        currentIds.add(id);
        final entry = _entry(id, artifact.path);
        final file = artifact.withImageSnapshot();
        final color = artifactColor(context, file.kind).toARGB32();
        final enabled = entry.busy == null;
        groupRows.addAll([
          {
            'id': id,
            'kind': 'action',
            'title': file.name,
            'detail': _detail(context, file, entry),
            'detailColor': entry.failed ? DshColors.of(context).danger.toARGB32() : null,
            'icon': artifactIcon(file.kind).codePoint,
            'tint': color,
            'enabled': enabled,
            'semanticLabel': l10n.chatArtifactSemantics(
              file.name,
              [file.description ?? file.typeLabel, if (entry.note != null) entry.note!].join(', '),
            ),
          },
          {
            'id': '$id-actions',
            'kind': 'action',
            'title': l10n.chatMoreActions,
            'detail': file.name,
            'icon': AppIcons.more.codePoint,
            'enabled': enabled,
            'semanticLabel': '${file.name}, ${l10n.chatMoreActions}',
          },
        ]);
        if (enabled) {
          data.actions[id] = (value) {
            if (value == true) unawaited(_preview(id, file, entry, owner));
          };
          data.actions['$id-actions'] = (value) {
            if (value == true) unawaited(_menu(id, file, entry, owner));
          };
        }
      }
      if (groupRows.isNotEmpty) {
        rows.add(
          data.group(
            'artifact-turn-${group.endSeq}',
            group.delivered
                ? l10n.featuresArtifactsDeliveredTurn(group.turn)
                : l10n.featuresArtifactsGeneratedTurn(group.turn),
            groupRows,
          ),
        );
      }
    }
    if (rows.isEmpty) {
      rows.add(
        data.group('artifacts-empty', '', [
          {
            ...data.info('artifacts-empty', l10n.featuresArtifactsEmpty, l10n.featuresArtifactsEmptyHint),
            'icon': AppIcons.artifacts.codePoint,
          },
        ]),
      );
    }
    _entries.removeWhere((id, entry) {
      if (currentIds.contains(id)) return false;
      entry.clearNote?.cancel();
      return true;
    });
    return NativeSettingsPage(
      title: l10n.featuresArtifactsTitle,
      subtitle: total == 0 ? l10n.featuresArtifactsNoFiles : l10n.featuresArtifactsTotal(total),
      data: data,
      groups: rows,
      scope: (widget.sessionId, ref.watch(activeHostProvider), owner, groups),
    );
  }
}
