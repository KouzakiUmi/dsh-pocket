// One instruction file an external agent reads (CLAUDE.md, AGENTS.md), read
// and written on the Host through the open session: the text in a mono
// field, one pinned 「保存」, as 添加 API Key is laid out.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart' hide SettingsSection;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_settings_state.dart';
import '../common/discard_guard.dart';
import '../common/smooth_size.dart';
import '../features/feature_widgets.dart';
import '../providers/provider_widgets.dart';
import '../settings/settings_widgets.dart';
import '../shell/page_frame.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'native_agent_instruction_file_page.dart';

/// `/w/app/CLAUDE.md` → `CLAUDE.md`.
String instructionFileName(String path) => path.split(RegExp(r'[/\\]')).where((p) => p.isNotEmpty).lastOrNull ?? path;

class AgentInstructionFilePage extends ConsumerWidget {
  const AgentInstructionFilePage({
    super.key,
    required this.backendId,
    required this.path,
    required this.exists,
    this.owner,
  });

  final Object? owner;

  static Route<void> route({
    required String backendId,
    required String path,
    required bool exists,
    required Object owner,
  }) => MaterialPageRoute<void>(
    builder: (_) => AgentInstructionFilePage(backendId: backendId, path: path, exists: exists, owner: owner),
  );

  final String backendId;
  final String path;

  /// False: the file is not there yet, and saving creates it.
  final bool exists;

  @override
  Widget build(BuildContext context, WidgetRef ref) => ref.watch(operatingSystemProvider) == 'android'
      ? NativeAgentInstructionFilePage(backendId: backendId, path: path, exists: exists, owner: owner)
      : _FlutterAgentInstructionFilePage(backendId: backendId, path: path, exists: exists, owner: owner);
}

/// The original Flutter presentation, unchanged on every non-Android host.
class _FlutterAgentInstructionFilePage extends ConsumerStatefulWidget {
  const _FlutterAgentInstructionFilePage({
    super.key,
    required this.backendId,
    required this.path,
    required this.exists,
    this.owner,
  });

  final Object? owner;
  final String backendId;
  final String path;
  final bool exists;

  @override
  ConsumerState<_FlutterAgentInstructionFilePage> createState() => _FlutterAgentInstructionFilePageState();
}

class _FlutterAgentInstructionFilePageState extends ConsumerState<_FlutterAgentInstructionFilePage> {
  final _text = TextEditingController();
  late final AgentChatController _controller;
  late final Object? _owner;

  /// What the Host has; the page is unsaved while the field differs.
  var _clean = '';
  late var _loading = widget.exists;
  Object? _loadError;
  var _saving = false;
  String? _error;

  bool get _owned =>
      mounted && _owner != null && identical(ref.read(agentInventoryOwnerProvider(widget.backendId)), _owner);

  @override
  void initState() {
    super.initState();
    _controller = ref.read(agentChatProvider.notifier);
    _owner = widget.owner ?? ref.read(agentInventoryOwnerProvider(widget.backendId));
    if (widget.exists) unawaited(_load());
  }

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    if (!_owned) return;
    setState(() {
      _loading = true;
      _loadError = null;
    });
    try {
      final text = await _controller.instructionFile(widget.path);
      if (!mounted) return;
      if (!_owned) {
        setState(() => _loading = false);
        return;
      }
      setState(() {
        _text.text = _clean = text;
        _loading = false;
      });
    } catch (error) {
      if (!mounted) return;
      if (!_owned) {
        setState(() => _loading = false);
        return;
      }
      setState(() {
        _loadError = error;
        _loading = false;
      });
    }
  }

  Future<void> _save() async {
    if (!_owned || _saving) return;
    final l10n = context.l10n;
    final route = ModalRoute.of(context);
    final text = _text.text;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _saving = true;
      _error = null;
    });
    try {
      await _controller.saveInstructionFile(widget.path, text);
      if (!mounted) return;
      if (!_owned) {
        setState(() => _saving = false);
        return;
      }
      Feel.finished();
      // A new file is there now.
      ref.invalidate(agentInventoryProvider(widget.backendId));
      _clean = text;
      final current = ModalRoute.of(context);
      if (route == null || !route.isActive || !route.isCurrent || !identical(current, route)) {
        setState(() => _saving = false);
        return;
      }
      Navigator.of(context).pop();
    } catch (error) {
      if (!mounted) return;
      if (!_owned) {
        setState(() => _saving = false);
        return;
      }
      setState(() {
        _saving = false;
        _error = agentOpUnsupported(error)
            ? l10n.agentInventoryUpdateHostHint
            : l10n.agentInstructionSaveFailed(error is DshException ? error.message : '$error');
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final owner = ref.watch(agentInventoryOwnerProvider(widget.backendId));
    final owned = owner != null && identical(owner, _owner);
    final errorText = owned ? _error : l10n.voiceScribeHostChanged;
    final title = instructionFileName(widget.path);
    if (_loading && owned) return AppPage.list(title: title, children: const [FeatureLoading()]);
    if (_loadError case final error? when owned) {
      return AppPage.list(
        title: title,
        children: [
          if (agentOpUnsupported(error))
            FeatureMessage(
              icon: AppIcons.checkUpdate,
              title: l10n.agentInventoryUpdateHost,
              body: l10n.agentInventoryUpdateHostHint,
            )
          else
            FeatureMessage.error(
              title: l10n.agentInstructionLoadFailed,
              error: error,
              onRetry: () => unawaited(_load()),
            ),
        ],
      );
    }

    final page = AppPage.list(
      title: title,
      children: [
        SettingsSection(
          children: [
            FormFieldGroup(
              children: [
                FormFieldBlock(
                  label: widget.path,
                  helper: widget.exists ? null : l10n.agentInstructionNew,
                  child: TextField(
                    controller: _text,
                    enabled: !_saving && owned,
                    minLines: 12,
                    maxLines: null,
                    keyboardType: TextInputType.multiline,
                    style: AppType.mono(size: 13.5, color: scheme.onSurface, height: 1.5),
                    autocorrect: false,
                    enableSuggestions: false,
                    decoration: InputDecoration(hintText: l10n.agentInstructionPlaceholder),
                  ),
                ),
              ],
            ),
          ],
        ),
        SmoothSize(
          duration: AppMotion.of(context, AppMotion.standard),
          curve: AppMotion.std,
          alignment: Alignment.topCenter,
          child: errorText == null
              ? const SizedBox(width: double.infinity)
              : Padding(
                  padding: const EdgeInsets.fromLTRB(24, 0, 24, 16),
                  child: Semantics(
                    liveRegion: true,
                    child: Text(
                      errorText,
                      style: theme.textTheme.bodySmall?.copyWith(color: DshColors.of(context).danger),
                    ),
                  ),
                ),
        ),
        const SizedBox(height: FormBottomBar.height),
      ],
    );

    return DiscardGuard(
      listenable: _text,
      isDirty: () => !_saving && _text.text != _clean,
      child: Stack(
        children: [
          page,
          Positioned(
            left: 0,
            right: 0,
            bottom: MediaQuery.viewInsetsOf(context).bottom,
            child: FormBottomBar(
              child: FilledButton(
                onPressed: _saving || !owned ? null : () => unawaited(_save()),
                child: owned && _saving
                    ? Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          SizedBox.square(
                            dimension: 16,
                            child: CircularProgressIndicator(strokeWidth: 2, color: scheme.onPrimary),
                          ),
                          const SizedBox(width: 10),
                          Text(l10n.agentApiKeySaving),
                        ],
                      )
                    : Text(l10n.commonSave),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
