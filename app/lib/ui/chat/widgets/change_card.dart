import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../common/native_action_panel.dart' show nativeActionsProvider;
import '../../common/native_panel_host.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/app_icons.dart';
import '../../theme/theme.dart';
import '../diff_page.dart';
import '../turn_summary.dart';
import 'chat_card.dart';
import '../../common/brief_notice.dart';

/// 一轮结束时的**改动卡**:改了哪些文件、各自 +/−,是改动详情页的入口。
///
/// ```
/// ┌──────────────────────────────────────┐
/// │ ▤ 改动了 5 个文件              +31 −6 │  ChatCard 标题行
/// │ ▢ login_controller.dart  app/l… +18 −4│  每行 40,行间不画线
/// │ ▢ README.md  新建                  +6 │
/// │ ▢ CHANGELOG.md                  +1 −1 │
/// │ 查看改动            还有 2 个文件  ›  │  ChatCardFooter
/// └──────────────────────────────────────┘
/// ```
///
/// 最多列 [shownCount] 个文件;点文件直接打开那个文件,点底栏从第一个看起。
class ChangeCard extends ConsumerStatefulWidget {
  const ChangeCard({super.key, required this.files});

  final List<FileChange> files;

  /// 卡片上最多列几个文件。
  static const shownCount = 3;

  @override
  ConsumerState<ChangeCard> createState() => _ChangeCardState();
}

class _ChangeCardState extends ConsumerState<ChangeCard> {
  int _revision = 0;

  void _open(BuildContext context, int index) {
    Navigator.of(context).push(ChangeDiffPage.route(widget.files, initialIndex: index));
  }

  @override
  Widget build(BuildContext context) {
    final files = widget.files;
    if (files.isEmpty) return const SizedBox.shrink();
    final l10n = context.l10n;
    final added = files.fold(0, (sum, f) => sum + f.added);
    final removed = files.fold(0, (sum, f) => sum + f.removed);
    final shown = files.take(ChangeCard.shownCount).toList();
    final hidden = files.length - shown.length;

    final title = l10n.chatChangedFiles(files.length);
    final totals = files.length > 1 && files.every((file) => file.hasCompletePatch);
    final meta = hidden > 0 ? l10n.chatMoreFiles(hidden) : null;
    final footerSemantics = hidden > 0 ? l10n.chatViewMoreChanges(hidden) : l10n.chatViewChanges;
    if (ref.watch(nativeActionsProvider)) {
      final colors = Theme.of(context).colorScheme;
      final dsh = DshColors.of(context);
      final revision = ++_revision;
      final surface = nativeCardTheme(context, modelRadius: AppShape.radiusLg);
      return NativePanelHost(
        viewType: 'dsh/native/change_card',
        longPress: true,
        initialHeight: 88 + 40.0 * shown.length,
        autoResize: true,
        retryKey: const ValueKey('change-card-retry'),
        model: {
          'revision': revision,
          'card': surface?.fill ?? colors.surfaceContainerLow.toARGB32(),
          'cardStyle': ?surface?.style,
          ...nativeSettingsFont(context),
          'fg': colors.onSurface.toARGB32(),
          'muted': dsh.textTertiary.toARGB32(),
          'divider': colors.outlineVariant.toARGB32(),
          'accent': colors.primary.toARGB32(),
          'success': dsh.success.toARGB32(),
          'danger': dsh.danger.toARGB32(),
          'title': title,
          'icon': AppIcons.diff.codePoint,
          if (totals) ...{'added': added, 'removed': removed},
          'footer': l10n.chatViewChanges,
          'footerIcon': AppIcons.disclosure.codePoint,
          'footerSemantics': footerSemantics,
          'meta': ?meta,
          'rows': [
            for (final file in shown)
              {
                'name': file.fileName,
                'directory': file.directory,
                'created': file.created,
                'icon': (file.created ? AppIcons.fileNew : AppIcons.document).codePoint,
                if (file.created) 'suffix': l10n.chatNewFileSuffix,
                'semantics': _fileLabel(l10n, file),
                'added': file.added,
                'removed': file.removed,
                if (file.hunks.isEmpty) 'operation': ?file.operationWithoutHunks?.label,
              },
          ],
        },
        onAction: (call) async {
          if (!mounted) return;
          if (call.arguments case {'revision': int version, 'index': int index}) {
            if (version != revision || version != _revision || index < 0 || index >= shown.length) return;
            if (call.method == 'copy') {
              await copyPath(context, shown[index].path);
            } else if (call.method == 'open') {
              _open(context, index);
            }
          }
        },
      );
    }

    return ChatCard(
      icon: AppIcons.diff,
      title: title,
      // One file: its row already carries the counts.
      trailing: totals ? DiffCounts(added: added, removed: removed) : null,
      children: [
        for (final (i, file) in shown.indexed) _FileRow(file: file, onTap: () => _open(context, i)),
        ChatCardFooter(
          label: l10n.chatViewChanges,
          meta: meta,
          semanticsLabel: footerSemantics,
          onTap: () => _open(context, 0),
        ),
      ],
    );
  }
}

String _fileLabel(L10n l10n, FileChange file) => file.hasCompletePatch
    ? l10n.chatFileChangeSemantics(file.shownPath, file.added, file.removed)
    : '${file.shownPath} · ${l10n.alpha4NoPatchHunks}';

/// 一行一个文件:文件名、目录(弱化、可省略)、+/−。
class _FileRow extends StatelessWidget {
  const _FileRow({required this.file, required this.onTap});

  final FileChange file;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final dsh = DshColors.of(context);
    final directory = file.directory;
    void copy() => copyPath(context, file.path);

    return Semantics(
      button: true,
      label: _fileLabel(l10n, file),
      excludeSemantics: true,
      onTap: onTap,
      onLongPress: copy,
      child: InkWell(
        onTap: onTap,
        onLongPress: copy,
        child: ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 40),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: ChatCard.inset),
            child: Row(
              children: [
                Icon(
                  file.created ? AppIcons.fileNew : AppIcons.document,
                  size: 20,
                  color: file.created ? dsh.success : dsh.textTertiary,
                ),
                const SizedBox(width: 8),
                // One line: the name, then the directory, which gives way
                // first when the line runs out.
                Expanded(
                  child: Text.rich(
                    TextSpan(
                      children: [
                        TextSpan(text: file.fileName),
                        if (file.created)
                          TextSpan(
                            text: l10n.chatNewFileSuffix,
                            style: theme.textTheme.labelSmall?.copyWith(color: dsh.success),
                          ),
                        if (directory.isNotEmpty)
                          TextSpan(
                            text: '  $directory',
                            style: AppType.mono(size: 11.5, height: 1.35, color: dsh.textTertiary),
                          ),
                      ],
                    ),
                    maxLines: 1,
                    softWrap: false,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.bodyMedium?.copyWith(height: 1.3, color: colors.onSurface),
                  ),
                ),
                const SizedBox(width: 8),
                if (file.operationWithoutHunks case final op? when file.hunks.isEmpty)
                  Text(op.label, style: theme.textTheme.labelSmall)
                else
                  DiffCounts(added: file.added, removed: file.removed),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// 等宽数字的 `+18 −4`;一侧为 0 时省掉那一侧(两侧都为 0 显示 `+0`)。
class DiffCounts extends StatelessWidget {
  const DiffCounts({super.key, required this.added, required this.removed});

  final int added;
  final int removed;

  @override
  Widget build(BuildContext context) {
    final dsh = DshColors.of(context);
    final mono = AppType.tabular(AppType.monoLabel(weight: FontWeight.w500));
    return Text.rich(
      TextSpan(
        children: [
          if (added > 0 || removed == 0)
            TextSpan(
              text: '+$added',
              style: mono.copyWith(color: dsh.success),
            ),
          if (removed > 0)
            TextSpan(
              text: '${added > 0 ? ' ' : ''}−$removed',
              style: mono.copyWith(color: dsh.danger),
            ),
        ],
      ),
    );
  }
}

/// 复制完整路径并给一句轻提示。
Future<void> copyPath(BuildContext context, String path) async {
  final l10n = context.l10n;
  final messenger = ScaffoldMessenger.maybeOf(context);
  await Clipboard.setData(ClipboardData(text: path));
  Feel.tick();
  messenger?.showBriefNotice(l10n.chatPathCopied);
}
