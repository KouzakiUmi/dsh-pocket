import 'dart:async';
import 'dart:io';

import 'package:flutter/foundation.dart' show kIsWeb, mapEquals;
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

_EnginePanelViewState _deriveEnginePanelState(
  L10n l10n,
  LocalRuntimeState runtime, {
  required bool saving,
}) {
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

@visibleForTesting
Map<String, Object> nativeEnginePanelModel(
  BuildContext context,
  LocalRuntimeState runtime, {
  bool saving = false,
  bool exporting = false,
}) {
  final l10n = context.l10n;
  final colors = Theme.of(context).colorScheme;
  final status = runtime.status;
  final view = _deriveEnginePanelState(l10n, runtime, saving: saving);
  return {
    'fg': colors.onSurface.toARGB32(),
    'muted': colors.onSurfaceVariant.toARGB32(),
    'card': colors.surfaceContainerLowest.toARGB32(),
    'accent': colors.primary.toARGB32(),
    'selection': colors.primaryContainer.toARGB32(),
    'track': colors.outlineVariant.toARGB32(),
    'divider': colors.outlineVariant.toARGB32(),
    'developerTitle': l10n.phoneDeveloperOptions,
    'traceTitle': '${l10n.phoneControlTitle} · ${l10n.activityTraceTitle}',
    'currentModeTitle': l10n.phoneActualLaunchMode,
    'currentModeValue': view.currentModeValue,
    'currentModeHint': view.currentModeHint ?? '',
    'showReturnCompatible': view.showReturnCompatible,
    'returnCompatibleTitle': l10n.phoneReturnCompatible,
    'returnCompatibleHint': view.stopped ? '' : l10n.phoneDirectStopFirst,
    'returnCompatibleEnabled': view.enabled,
    'rootTitle': l10n.phonePersonalRootStart,
    'rootHint': view.rootHint,
    'rootValue': status.personalRootEnabled,
    'rootEnabled': view.canChange,
    'exportTitle': l10n.phoneGuardianExport,
    'exportHint': l10n.phoneGuardianHint,
    'exporting': exporting,
    'directTitle': l10n.phoneDirectEngine,
    'directHint': view.directHint,
    'directValue': status.directEngineEnabled,
    'directEnabled': view.enabled,
    'tawcTitle': l10n.phoneTawcEngine,
    'tawcHint': view.tawcHint,
    'tawcValue': status.tawcEngineEnabled,
    'tawcEnabled': view.tawcEnabled,
  };
}

@visibleForTesting
Future<void> applyNativeEnginePanelAction(
  BuildContext context,
  LocalRuntimeState runtime,
  MethodCall call, {
  bool saving = false,
  required bool exporting,
  required VoidCallback onOpenTrace,
  required Future<void> Function() onExportGuardian,
  required Future<void> Function(bool value) onChangeRoot,
  required Future<void> Function(bool value) onChangeDirect,
  required Future<void> Function(bool value) onChangeTawc,
}) async {
  final view = _deriveEnginePanelState(context.l10n, runtime, saving: saving);
  switch ((call.method, call.arguments)) {
    case ('openTrace', _):
      onOpenTrace();
    case ('returnCompatible', _):
      if (view.showReturnCompatible && view.enabled) await onChangeDirect(false);
    case ('root', final bool value):
      if (view.canChange) await onChangeRoot(value);
    case ('exportGuardian', _):
      if (!exporting) await onExportGuardian();
    case ('direct', final bool value):
      if (view.enabled) await onChangeDirect(value);
    case ('tawc', final bool value):
      if (view.tawcEnabled) await onChangeTawc(value);
    default:
      throw ArgumentError('Unexpected engine panel command ${call.method}');
  }
}

/// Root is optional; ordinary Direct/PRoot and tawcroot remain available
/// underneath. Changes apply only after a deliberate engine stop/start.
class DirectEngineSettings extends ConsumerStatefulWidget {
  const DirectEngineSettings({super.key});

  /// Test hook to force or disable the Android native engine panel on host runners.
  @visibleForTesting
  static bool? debugUseNativeOverride;

  static bool get _useNative => debugUseNativeOverride ?? (!kIsWeb && Platform.isAndroid);

  @override
  ConsumerState<DirectEngineSettings> createState() => _DirectEngineSettingsState();
}

class _DirectEngineSettingsState extends ConsumerState<DirectEngineSettings> {
  bool _saving = false;
  bool _exporting = false;
  bool _nativeFallback = false;

  @override
  Widget build(BuildContext context) {
    final runtime = ref.watch(localRuntimeProvider);
    final status = runtime.status;
    final l10n = context.l10n;
    final view = _deriveEnginePanelState(l10n, runtime, saving: _saving);

    if (DirectEngineSettings._useNative && !_nativeFallback) {
      return _NativeEnginePanel(
        model: nativeEnginePanelModel(context, runtime, saving: _saving, exporting: _exporting),
        onUnavailable: () {
          if (mounted) setState(() => _nativeFallback = true);
        },
        onAction: (call) => applyNativeEnginePanelAction(
          context,
          runtime,
          call,
          saving: _saving,
          exporting: _exporting,
          onOpenTrace: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const PhoneTracePage())),
          onExportGuardian: _exportGuardian,
          onChangeRoot: _changeRoot,
          onChangeDirect: _change,
          onChangeTawc: _changeTawc,
        ),
      );
    }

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
            onTap: view.enabled ? () => _change(false) : null,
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

class _NativeEnginePanel extends StatefulWidget {
  const _NativeEnginePanel({
    required this.model,
    required this.onAction,
    required this.onUnavailable,
  });

  final Map<String, Object> model;
  final Future<void> Function(MethodCall call) onAction;
  final VoidCallback onUnavailable;

  @override
  State<_NativeEnginePanel> createState() => _NativeEnginePanelState();
}

class _NativeEnginePanelState extends State<_NativeEnginePanel> {
  static const _name = 'dsh/native/engine';
  MethodChannel? _channel;
  late final Map<String, Object> _initialModel = widget.model;
  double _height = 560;
  Timer? _creationTimeout;

  @override
  void initState() {
    super.initState();
    _creationTimeout = Timer(const Duration(seconds: 4), () {
      if (mounted && _channel == null) widget.onUnavailable();
    });
  }

  void _created(int id) {
    if (!mounted) return;
    _creationTimeout?.cancel();
    _channel?.setMethodCallHandler(null);
    _channel = MethodChannel('$_name/$id')
      ..setMethodCallHandler((call) async {
        if (call.method == 'height') {
          if (call.arguments case final num h when mounted) {
            final next = h.toDouble().clamp(160.0, 2400.0);
            if ((next - _height).abs() >= 0.5) setState(() => _height = next);
          }
          return null;
        }
        await widget.onAction(call);
        return null;
      });
    if (!mapEquals(_initialModel, widget.model)) unawaited(_render());
  }

  Future<void> _render() async {
    try {
      await _channel?.invokeMethod<void>('render', widget.model);
    } on MissingPluginException {
      if (mounted) widget.onUnavailable();
    } on PlatformException {
      if (mounted) widget.onUnavailable();
    }
  }

  @override
  void didUpdateWidget(_NativeEnginePanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!mapEquals(oldWidget.model, widget.model)) unawaited(_render());
  }

  @override
  void dispose() {
    _creationTimeout?.cancel();
    _channel?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => SizedBox(
    height: _height,
    child: AndroidView(
      viewType: _name,
      creationParams: _initialModel,
      creationParamsCodec: const StandardMessageCodec(),
      onPlatformViewCreated: _created,
    ),
  );
}
