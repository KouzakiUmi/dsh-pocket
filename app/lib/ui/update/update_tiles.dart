import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/update_state.dart';
import '../../update/checker.dart' show CheckFailure;
import '../../update/update_config.dart';
import '../common/app_dialog.dart';
import '../fx/metal/metal_badge.dart';
import '../settings/settings_widgets.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'update_sheet.dart';

/// 设置 → 关于: 「检查更新」 (marked when a new version is waiting) and the
/// daily automatic check switch. Plain rows, lined up with the [InfoRow]s.
class AppUpdateTiles extends ConsumerWidget {
  const AppUpdateTiles({super.key, this.tint});

  /// The group hue on the settings hub (rows get icons); null for plain rows.
  final int? tint;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final update = ref.watch(appUpdateProvider);
    // No way to check at all; HarmonyOS checks, and its sheet only offers a page.
    if (!update.checkable) return const SizedBox.shrink();
    final controller = ref.read(appUpdateProvider.notifier);
    final tint = this.tint;
    final l10n = context.l10n;
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        if (privateUpdates && update.installable) ...[
          SettingsTile(
            icon: tint == null ? null : AppIcons.lockActive,
            tint: tint ?? 0,
            title: l10n.privateUpdateAccess,
            subtitle: _accessLabel(ref, l10n),
            onTap: _accessAction(context, ref, update),
          ),
          const SizedBox(height: 2),
        ],
        SettingsTile(
          icon: tint == null ? null : AppIcons.checkUpdate,
          tint: tint ?? 0,
          spot: Spots.updateCheck,
          value: _value(context, update),
          onTap: update.check == UpdateCheckPhase.checking ? null : () => unawaited(checkForUpdates(context, ref)),
          chevron: update.check != UpdateCheckPhase.checking,
        ),
        const SizedBox(height: 2),
        SettingsSwitchTile(
          icon: tint == null ? null : AppIcons.autoUpdate,
          tint: tint ?? 0,
          spot: Spots.updateAuto,
          subtitle: l10n.updateAutoCheckDaily,
          value: update.autoCheck,
          onChanged: (v) => unawaited(controller.setAutoCheck(v)),
        ),
      ],
    );
  }

  static String? _accessLabel(WidgetRef ref, L10n l) => ref
      .watch(privateUpdateConfiguredProvider)
      .when(
        data: (saved) => saved ? l.privateUpdateSet : l.privateUpdateMissing,
        loading: () => null,
        error: (_, _) => l.privateUpdateReadError,
      );

  static VoidCallback? _accessAction(BuildContext context, WidgetRef ref, AppUpdateState update) =>
      update.busy || update.check == UpdateCheckPhase.checking
      ? null
      : () async {
          final saved = await showAppDialog<bool>(
            context: context,
            barrierDismissible: false,
            builder: (_) => const _ReleaseAccessDialog(),
          );
          if (saved == true && context.mounted) await checkForUpdates(context, ref);
        };

  static List<NativeRow> nativeRows(BuildContext context, WidgetRef ref, NativeSettingsData data) {
    final update = ref.watch(appUpdateProvider);
    if (!update.checkable) return [];
    final l = context.l10n;
    final checking = update.check == UpdateCheckPhase.checking;
    return [
      if (privateUpdates && update.installable)
        data.link(
          'private-access',
          l.privateUpdateAccess,
          _accessAction(context, ref, update),
          detail: _accessLabel(ref, l),
        ),
      data.link(
        Spots.updateCheck.id,
        Spots.updateCheck.title(l),
        checking ? null : () => unawaited(checkForUpdates(context, ref)),
        detail: checking ? l.commonInProgress : _status(l, update)?.$1,
        spot: Spots.updateCheck,
      ),
      data.toggle(
        Spots.updateAuto,
        l.updateAutoCheckDaily,
        update.autoCheck,
        ref.read(appUpdateProvider.notifier).setAutoCheck,
      ),
    ];
  }

  static (String, _StatusStyle)? _status(L10n l, AppUpdateState update) {
    if (update.hasUpdate) {
      return switch (update.task) {
        UpdateTaskPhase.downloading => (
          update.progress == null
              ? l.updateTileDownloading
              : l.updateTileDownloadingPercent((update.progress! * 100).floor()),
          _StatusStyle.plain,
        ),
        UpdateTaskPhase.verifying => (l.updateTileVerifying, _StatusStyle.plain),
        UpdateTaskPhase.ready || UpdateTaskPhase.needsPermission => (l.updateTileReady, _StatusStyle.badge),
        UpdateTaskPhase.installing => (l.updateTileInstalling, _StatusStyle.plain),
        _ when update.isSkipped => (l.updateTileSkipped(update.latest!.version.name), _StatusStyle.muted),
        _ => (l.updateTileNewVersion(update.latest!.version.name), _StatusStyle.badge),
      };
    }
    return switch (update.check) {
      UpdateCheckPhase.upToDate => (l.updateTileUpToDate, _StatusStyle.plain),
      UpdateCheckPhase.unavailable => (
        update.checkFailure == CheckFailure.rateLimited ? l.updateRateLimitedShort : l.updateTileUnavailable,
        _StatusStyle.muted,
      ),
      _ => null,
    };
  }

  Widget? _value(BuildContext context, AppUpdateState update) {
    if (update.check == UpdateCheckPhase.checking) {
      return const SizedBox.square(dimension: 16, child: CircularProgressIndicator(strokeWidth: 2));
    }
    return switch (_status(context.l10n, update)) {
      (final label, _StatusStyle.badge) => UpdateBadge(label),
      (final label, _StatusStyle.plain) => Text(label),
      (final label, _StatusStyle.muted) => Text(label, style: TextStyle(color: DshColors.of(context).textTertiary)),
      null => null,
    };
  }
}

enum _StatusStyle { badge, plain, muted }

/// The "new version" mark: a dot and a short label on a tinted pill.
/// 「新版本」: a small pill of liquid metal (Libraries.dev Metal), the one on the page.
class UpdateBadge extends StatelessWidget {
  const UpdateBadge(this.text, {super.key});

  final String text;

  @override
  Widget build(BuildContext context) => MetalBadge(text: text);
}

/// A stored token is never prefixed into the input or passed through routes.
class _ReleaseAccessDialog extends ConsumerStatefulWidget {
  const _ReleaseAccessDialog();

  @override
  ConsumerState<_ReleaseAccessDialog> createState() => _ReleaseAccessDialogState();
}

class _ReleaseAccessDialogState extends ConsumerState<_ReleaseAccessDialog> {
  final _value = TextEditingController();
  bool _saving = false;
  String? _error;

  @override
  void dispose() {
    _value.dispose();
    super.dispose();
  }

  Future<void> _save({bool clear = false}) async {
    final text = _value.text.trim();
    if (!clear && (text.isEmpty || RegExp(r'[^a-zA-Z0-9_]').hasMatch(text))) {
      setState(() => _error = context.l10n.privateUpdateTokenInvalid);
      return;
    }
    setState(() => _saving = true);
    try {
      final storage = ref.read(privateUpdateStorageProvider);
      if (clear) {
        await storage.delete(key: privateUpdateAccessKey);
      } else {
        await storage.write(key: privateUpdateAccessKey, value: text);
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          _error = context.l10n.commonSaveFailedRetry;
          _saving = false;
        });
      }
      return;
    }
    if (!mounted) return;
    ref.invalidate(privateUpdateConfiguredProvider);
    _value.clear();
    Navigator.pop(context, !clear);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final configured = ref.watch(privateUpdateConfiguredProvider);
    return PopScope(
      canPop: !_saving,
      child: AlertDialog(
        scrollable: true,
        title: Text(l10n.privateUpdateAccess),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(updateRepo),
            const SizedBox(height: 8),
            Text(l10n.privateUpdateHelp),
            const SizedBox(height: 12),
            TextField(
              controller: _value,
              enabled: !_saving,
              obscureText: true,
              autocorrect: false,
              enableSuggestions: false,
              enableIMEPersonalizedLearning: false,
              decoration: InputDecoration(labelText: l10n.privateUpdateToken, errorText: _error, errorMaxLines: 3),
            ),
          ],
        ),
        actions: [
          if (configured.value == true || configured.hasError)
            TextButton(onPressed: _saving ? null : () => _save(clear: true), child: Text(l10n.commonClear)),
          TextButton(onPressed: _saving ? null : () => Navigator.pop(context), child: Text(l10n.commonCancel)),
          FilledButton(onPressed: _saving ? null : () => _save(), child: Text(l10n.commonSave)),
        ],
      ),
    );
  }
}
