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
import 'native_settings_page.dart';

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

String _executionModeLabel(L10n l10n, String mode) => switch (mode) {
  'direct' => l10n.phoneLaunchDirect,
  'proot' => l10n.phoneLaunchCompatible,
  'tawcroot' => l10n.phoneLaunchTawcroot,
  'direct-chroot' => 'Root',
  'ohos-embedded' => l10n.harmonyLaunchEmbedded,
  _ => mode,
};

typedef _EnginePanelViewState = ({
  bool stopped,
  bool canChange,
  bool enabled,
  bool tawcEnabled,
  bool showReturnCompatible,
  String currentModeValue,
  String? currentModeHint,
  String rootHint,
  String directHint,
  String tawcHint,
});

_EnginePanelViewState _deriveEnginePanelState(L10n l10n, LocalRuntimeState runtime, {required bool saving}) {
  final status = runtime.status;
  final stopped = !status.phase.isBusy && status.phase != RuntimePhase.running;
  final canChange = runtime.loaded && stopped && !saving;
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
  final directHint = status.personalRootEnabled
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
  final rootHint = status.inSafeMode
      ? l10n.phoneDirectSafeHint
      : !stopped
      ? l10n.phoneDirectStopFirst
      : l10n.phonePersonalRootHint;
  final showReturnCompatible =
      !status.personalRootEnabled &&
      status.directEngineEnabled &&
      status.launchSelectedMode == 'direct' &&
      status.launchFailureReason != null;
  final currentModeValue = switch (status.currentExecutionMode) {
    final String mode => _executionModeLabel(l10n, mode),
    null => l10n.phoneLaunchNotObserved,
  };
  final currentModeHint = status.currentExecutionMode == null && status.launchSelectedMode != null
      ? '${l10n.phoneLastLaunchSelection}: ${_executionModeLabel(l10n, status.launchSelectedMode!)}'
      : null;

  return (
    stopped: stopped,
    canChange: canChange,
    enabled: enabled,
    tawcEnabled: tawcEnabled,
    showReturnCompatible: showReturnCompatible,
    currentModeValue: currentModeValue,
    currentModeHint: currentModeHint,
    rootHint: rootHint,
    directHint: directHint,
    tawcHint: tawcHint,
  );
}

/// Root is optional; ordinary Direct/PRoot and tawcroot remain available
/// underneath. Changes apply only after a deliberate engine stop/start.
class DirectEngineSettings extends ConsumerStatefulWidget {
  const DirectEngineSettings({super.key});

  @override
  ConsumerState<DirectEngineSettings> createState() => _DirectEngineSettingsState();
}

mixin EngineDiagnosticControls<T extends ConsumerStatefulWidget> on ConsumerState<T> {
  bool _saving = false;
  bool _exporting = false;

  NativeRow developerSettingsGroup(NativeSettingsData data) {
    final runtime = ref.watch(localRuntimeProvider);
    final l = data.l10n;
    final status = runtime.status;
    final view = _deriveEnginePanelState(l, runtime, saving: _saving);
    return data.group('developer', l.phoneDeveloperOptions, [
      data.link('engine-trace', '${l.phoneControlTitle} · ${l.activityTraceTitle}', _openTrace),
      data.info(
        'engine-current-mode',
        l.phoneActualLaunchMode,
        [view.currentModeValue, ?view.currentModeHint].join(' · '),
      ),
      if (view.showReturnCompatible)
        data.link(
          'return-compatible',
          l.phoneReturnCompatible,
          view.enabled ? () => _change(false, returnCompatible: true) : null,
          detail: view.stopped ? null : l.phoneDirectStopFirst,
        ),
      data.switchRow(
        'personal-root-enabled',
        l.phonePersonalRootStart,
        view.rootHint,
        status.personalRootEnabled,
        view.canChange ? _changeRoot : null,
      ),
      data.link(
        'export-root-guardian',
        l.phoneGuardianExport,
        _exporting ? null : _exportGuardian,
        detail: _exporting ? l.commonInProgress : l.phoneGuardianHint,
      ),
      data.switchRow(
        'direct-engine',
        l.phoneDirectEngine,
        view.directHint,
        status.directEngineEnabled,
        view.enabled ? _change : null,
      ),
      data.switchRow(
        'tawc-engine',
        l.phoneTawcEngine,
        view.tawcHint,
        status.tawcEngineEnabled,
        view.tawcEnabled ? _changeTawc : null,
      ),
    ]);
  }

  void _openTrace() => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const PhoneTracePage()));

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

  // Recheck at dispatch: the engine may have started since the last render.
  _EnginePanelViewState get _current =>
      _deriveEnginePanelState(context.l10n, ref.read(localRuntimeProvider), saving: _saving);

  Future<void> _changeTawc(bool value) async {
    if (_current.tawcEnabled) await _save((bridge) => bridge.setTawcEngine(value));
  }

  Future<void> _changeRoot(bool value) async {
    if (_current.canChange) await _save((bridge) => bridge.setPersonalRoot(value));
  }

  Future<void> _change(bool value, {bool returnCompatible = false}) async {
    final current = _current;
    if (!current.enabled || (returnCompatible && !current.showReturnCompatible)) return;
    await _save((bridge) => bridge.setDirectEngine(value));
  }

  Future<void> _save(Future<void> Function(RuntimeBridge) apply) async {
    setState(() => _saving = true);
    try {
      await apply(ref.read(runtimeBridgeProvider));
    } catch (_) {
      if (mounted) showBriefNotice(context, context.l10n.phoneDirectChangeFailed);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }
}

class _DirectEngineSettingsState extends ConsumerState<DirectEngineSettings> with EngineDiagnosticControls {
  @override
  Widget build(BuildContext context) {
    final runtime = ref.watch(localRuntimeProvider);
    final status = runtime.status;
    final l10n = context.l10n;
    final view = _deriveEnginePanelState(l10n, runtime, saving: _saving);

    return SettingsSection(
      title: l10n.phoneDeveloperOptions,
      children: [
        SettingsTile(
          title: '${l10n.phoneControlTitle} · ${l10n.activityTraceTitle}',
          onTap: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const PhoneTracePage())),
        ),
        SettingsTile(
          key: const ValueKey('engine-current-mode'),
          title: l10n.phoneActualLaunchMode,
          subtitle: view.currentModeHint,
          value: Text(view.currentModeValue),
        ),
        // Only after a direct launch failed: a fallback already runs compatibly
        // and the switch's hint says so.
        if (view.showReturnCompatible)
          SettingsTile(
            title: l10n.phoneReturnCompatible,
            subtitle: view.stopped ? null : l10n.phoneDirectStopFirst,
            onTap: view.enabled ? () => _change(false, returnCompatible: true) : null,
          ),
        SettingsSwitchTile(
          key: const ValueKey('personal-root-enabled'),
          title: l10n.phonePersonalRootStart,
          subtitle: view.rootHint,
          value: status.personalRootEnabled,
          onChanged: view.canChange ? _changeRoot : null,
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
          subtitle: view.directHint,
          value: status.directEngineEnabled,
          onChanged: view.enabled ? _change : null,
        ),
        SettingsSwitchTile(
          title: l10n.phoneTawcEngine,
          subtitle: view.tawcHint,
          value: status.tawcEngineEnabled,
          onChanged: view.tawcEnabled ? _changeTawc : null,
        ),
      ],
    );
  }
}
