import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';

import '../../l10n/l10n.dart';
import '../../runtime/runtime_bridge.dart';
import '../../runtime/runtime_state.dart';
import '../../state/artifacts.dart';
import '../common/brief_notice.dart';
import '../phone/trace/phone_trace_page.dart';
import '../theme/app_icons.dart';
import 'settings_widgets.dart';

const _guardianName = 'dsh-pocket-guardian.zip';

/// Only export the bundled module. Installation and grants stay in KernelSU.
/// A missing asset is possible in a development build.
Future<String?> exportRootGuardian(
  FilesChannel files, {
  AssetBundle? bundle,
  Future<Directory> Function() cacheRoot = getTemporaryDirectory,
}) async {
  final ByteData data;
  try {
    data = await (bundle ?? rootBundle).load('assets/guardian/$_guardianName');
  } on FlutterError {
    return null;
  }
  if (data.lengthInBytes == 0) return null;
  final directory = await (await cacheRoot()).createTemp('guardian-');
  try {
    final file = File('${directory.path}/$_guardianName');
    await file.writeAsBytes(Uint8List.sublistView(data), flush: true);
    return await files.saveToDownloads(file.path, name: _guardianName, mime: 'application/zip');
  } finally {
    try {
      await directory.delete(recursive: true);
    } on FileSystemException {
      // The native save result still applies if the cache could not be cleared.
    }
  }
}

/// Root is optional; ordinary Direct/PRoot and tawcroot remain available
/// underneath. Changes apply only after a deliberate engine stop/start.
class DirectEngineSettings extends ConsumerStatefulWidget {
  const DirectEngineSettings({super.key});

  @override
  ConsumerState<DirectEngineSettings> createState() => _DirectEngineSettingsState();
}

class _DirectEngineSettingsState extends ConsumerState<DirectEngineSettings> {
  bool _saving = false;
  bool _exporting = false;

  @override
  Widget build(BuildContext context) {
    final runtime = ref.watch(localRuntimeProvider);
    final status = runtime.status;
    final l10n = context.l10n;
    final stopped = !status.phase.isBusy && status.phase != RuntimePhase.running;
    final canChange = runtime.loaded && stopped && !_saving;
    final enabled =
        canChange && !status.personalRootEnabled && (status.directEngineAvailable || status.directEngineEnabled);
    // Safe mode launches compatibly by design: not a sign the runtime needs it.
    // After Direct failed to launch, native reports the switch off until the
    // user turns it on again (a new try).
    final fallback = status.directEngineFallbackReason;
    final directFailed = fallback == 'directFailed';
    // A tawcroot start's fallback is the tawcroot switch's to explain.
    final runtimeNeedsCompatible =
        !status.tawcEngineEnabled &&
        fallback != null &&
        fallback != 'safeRecovery' &&
        !directFailed &&
        !fallback.startsWith('tawcroot');
    final tawcFailed = fallback == 'tawcrootFailed';
    final tawcEnabled =
        canChange && !status.personalRootEnabled && (status.tawcEngineAvailable || status.tawcEngineEnabled);
    final tawcHint = !status.tawcEngineAvailable
        ? l10n.phoneTawcUnavailable
        : tawcFailed && !status.tawcEngineEnabled
        ? l10n.phoneTawcFailedHint
        : status.tawcEngineEnabled && fallback != null && fallback != 'safeRecovery'
        ? l10n.phoneDirectCompatibleHint
        : !stopped
        ? l10n.phoneDirectStopFirst
        : status.inSafeMode
        ? l10n.phoneDirectSafeHint
        : l10n.phoneTawcHint;
    final hint = status.personalRootEnabled
        ? l10n.phonePersonalRootConfirm
        : !status.directEngineAvailable
        ? l10n.phoneDirectNeedsRuntime
        : directFailed && !status.directEngineEnabled
        ? l10n.phoneDirectFailedHint
        : runtimeNeedsCompatible
        ? l10n.phoneDirectCompatibleHint
        : !stopped
        ? l10n.phoneDirectStopFirst
        : status.inSafeMode
        ? l10n.phoneDirectSafeHint
        : l10n.phoneDirectHint;

    return SettingsSection(
      title: l10n.phoneDeveloperOptions,
      children: [
        SettingsTile(
          title: '${l10n.phoneControlTitle} · ${l10n.activityTraceTitle}',
          onTap: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const PhoneTracePage())),
        ),
        // Only after a direct launch failed: a fallback already runs compatibly
        // and the switch's hint says so.
        if (!status.personalRootEnabled &&
            status.directEngineEnabled &&
            status.launchSelectedMode == 'direct' &&
            status.launchFailureReason != null)
          SettingsTile(
            title: l10n.phoneReturnCompatible,
            subtitle: stopped ? null : l10n.phoneDirectStopFirst,
            onTap: enabled ? () => _change(false) : null,
          ),
        SettingsSwitchTile(
          key: const ValueKey('personal-root-enabled'),
          title: l10n.phonePersonalRootStart,
          subtitle: status.inSafeMode
              ? l10n.phoneDirectSafeHint
              : !stopped
              ? l10n.phoneDirectStopFirst
              : l10n.phonePersonalRootHint,
          value: status.personalRootEnabled,
          onChanged: canChange ? _changeRoot : null,
        ),
        SettingsTile(
          key: const ValueKey('export-root-guardian'),
          title: l10n.phoneGuardianExport,
          subtitle: l10n.phoneGuardianHint,
          trailing: _exporting
              ? const SizedBox.square(dimension: 18, child: CircularProgressIndicator(strokeWidth: 2))
              : const Icon(AppIcons.download, size: 18),
          onTap: _exporting ? null : _exportGuardian,
        ),
        SettingsSwitchTile(
          key: const ValueKey('ordinary-direct-enabled'),
          title: l10n.phoneDirectEngine,
          subtitle: hint,
          value: status.directEngineEnabled,
          onChanged: enabled ? _change : null,
        ),
        SettingsSwitchTile(
          title: l10n.phoneTawcEngine,
          subtitle: tawcHint,
          value: status.tawcEngineEnabled,
          onChanged: tawcEnabled ? _changeTawc : null,
        ),
      ],
    );
  }

  Future<void> _exportGuardian() async {
    if (_exporting) return;
    setState(() => _exporting = true);
    try {
      final where = await exportRootGuardian(ref.read(filesChannelProvider));
      if (!mounted) return;
      final l10n = context.l10n;
      showBriefNotice(context, where == null ? l10n.phoneGuardianMissing : l10n.chatSavedToPath(where));
    } catch (error) {
      if (mounted && !saveWindowDismissed(error)) showBriefNotice(context, context.l10n.phoneGuardianSaveFailed);
    } finally {
      if (mounted) setState(() => _exporting = false);
    }
  }

  Future<void> _changeTawc(bool value) async {
    setState(() => _saving = true);
    try {
      await ref.read(runtimeBridgeProvider).setTawcEngine(value);
    } catch (_) {
      if (mounted) showBriefNotice(context, context.l10n.phoneDirectChangeFailed);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _changeRoot(bool value) async {
    setState(() => _saving = true);
    try {
      await ref.read(runtimeBridgeProvider).setPersonalRoot(value);
    } catch (_) {
      if (mounted) showBriefNotice(context, context.l10n.phoneDirectChangeFailed);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _change(bool value) async {
    setState(() => _saving = true);
    try {
      await ref.read(runtimeBridgeProvider).setDirectEngine(value);
    } catch (_) {
      if (mounted) showBriefNotice(context, context.l10n.phoneDirectChangeFailed);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }
}
